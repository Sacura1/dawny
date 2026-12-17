//! Dawny's Nym core.
//!
//! Carries the wallet's HTTPS requests through the Nym mixnet. A [`Tunnel`] from
//! `nym-smolmix` gives us TCP sockets whose packets travel as Sphinx packets through the
//! mixnet to an IP Packet Router (the exit). On top of those sockets this crate runs TLS
//! (rustls, Mozilla roots) and HTTP/1.1 (hyper), so the exit only ever sees ciphertext.
//!
//! DNS is resolved over the same tunnel with DNS-over-HTTPS to Cloudflare (1.1.1.1), with
//! Google (8.8.8.8) as a fallback, so host names never touch the phone's resolver.
//!
//! Connections are kept alive and reused per host: opening one through the mixnet costs
//! several round trips, so reuse matters a lot for latency.
//!
//! The Kotlin side talks to this crate through four JNI functions on
//! `app.dawny.wallet.core.net.NymNative`: `connect`, `request`, `disconnect`, `isConnected`.

use std::collections::HashMap;
use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::panic::AssertUnwindSafe;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};

use bytes::Bytes;
use http_body_util::{BodyExt, Full};
use hyper::client::conn::http1::SendRequest;
use hyper_util::rt::TokioIo;
use nym_sdk::ipr_wrapper::ip_mix_stream::IpMixStream;
use nym_smolmix::Tunnel;
use rustls::pki_types::ServerName;
use tokio::io::{AsyncRead, AsyncWrite};
use tokio::runtime::Runtime;
use tokio_rustls::TlsConnector;

const MAX_BODY: usize = 8 * 1024 * 1024;
const DNS_MIN_TTL: u64 = 60;
const DNS_MAX_TTL: u64 = 900;

type Sender = SendRequest<Full<Bytes>>;

/// A live mixnet tunnel plus the state built on top of it.
pub struct Core {
    tunnel: Tunnel,
    exit: String,
    ipv4: String,
    ipv6: String,
    connect_ms: u128,
    pool: Mutex<HashMap<String, Vec<Sender>>>,
    dns: Mutex<HashMap<String, (IpAddr, Instant)>>,
}

/// Result of a request carried through the mixnet.
pub struct Response {
    pub status: u16,
    pub headers: Vec<(String, String)>,
    pub body: Vec<u8>,
}

fn runtime() -> &'static Runtime {
    static RT: OnceLock<Runtime> = OnceLock::new();
    RT.get_or_init(|| {
        tokio::runtime::Builder::new_multi_thread()
            .worker_threads(4)
            .enable_all()
            .thread_name("dawny-nym")
            .build()
            .expect("tokio runtime")
    })
}

fn slot() -> &'static Mutex<Option<Arc<Core>>> {
    static SLOT: OnceLock<Mutex<Option<Arc<Core>>>> = OnceLock::new();
    SLOT.get_or_init(|| Mutex::new(None))
}

fn connect_lock() -> &'static tokio::sync::Mutex<()> {
    static LOCK: OnceLock<tokio::sync::Mutex<()>> = OnceLock::new();
    LOCK.get_or_init(|| tokio::sync::Mutex::new(()))
}

fn current() -> Option<Arc<Core>> {
    slot().lock().ok()?.clone()
}

fn tls() -> &'static TlsConnector {
    static TLS: OnceLock<TlsConnector> = OnceLock::new();
    TLS.get_or_init(|| {
        let mut roots = rustls::RootCertStore::empty();
        roots.extend(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
        let provider = Arc::new(rustls::crypto::ring::default_provider());
        let mut config = rustls::ClientConfig::builder_with_provider(provider)
            .with_safe_default_protocol_versions()
            .expect("tls versions")
            .with_root_certificates(roots)
            .with_no_client_auth();
        config.alpn_protocols = vec![b"http/1.1".to_vec()];
        TlsConnector::from(Arc::new(config))
    })
}

/// DNS-over-HTTPS endpoints are reached by fixed address so resolving never recurses.
fn pinned_ip(host: &str) -> Option<IpAddr> {
    match host {
        "cloudflare-dns.com" => Some(IpAddr::V4(Ipv4Addr::new(1, 1, 1, 1))),
        "dns.google" => Some(IpAddr::V4(Ipv4Addr::new(8, 8, 8, 8))),
        _ => None,
    }
}

impl Core {
    fn info_json(&self) -> String {
        serde_json::json!({
            "exit": self.exit,
            "ipv4": self.ipv4,
            "ipv6": self.ipv6,
            "connectMs": self.connect_ms as u64,
        })
        .to_string()
    }

    fn take_pooled(&self, key: &str) -> Option<Sender> {
        let mut pool = self.pool.lock().ok()?;
        let list = pool.get_mut(key)?;
        while let Some(sender) = list.pop() {
            if !sender.is_closed() {
                return Some(sender);
            }
        }
        None
    }

    fn give_back(&self, key: String, sender: Sender) {
        if sender.is_closed() {
            return;
        }
        if let Ok(mut pool) = self.pool.lock() {
            let list = pool.entry(key).or_default();
            if list.len() < 4 {
                list.push(sender);
            }
        }
    }

    async fn open(&self, host: &str, port: u16, secure: bool) -> Result<Sender, String> {
        let ip = match pinned_ip(host) {
            Some(ip) => ip,
            None => self.resolve(host).await?,
        };
        let tcp = self
            .tunnel
            .tcp_connect(SocketAddr::new(ip, port))
            .await
            .map_err(|e| format!("Mixnet connection to {host} failed: {e}"))?;
        if secure {
            let name = ServerName::try_from(host.to_string())
                .map_err(|_| format!("Invalid host name {host}"))?;
            let stream = tls()
                .connect(name, tcp)
                .await
                .map_err(|e| format!("TLS with {host} failed: {e}"))?;
            handshake(stream).await
        } else {
            handshake(tcp).await
        }
    }

    /// Resolves a host name to an IPv4 address with DNS-over-HTTPS through the tunnel.
    async fn resolve(&self, host: &str) -> Result<IpAddr, String> {
        if let Ok(ip) = host.parse::<IpAddr>() {
            return Ok(ip);
        }
        if let Some((ip, until)) = self.dns.lock().ok().and_then(|m| m.get(host).copied()) {
            if Instant::now() < until {
                return Ok(ip);
            }
        }
        let mut last_error = String::from("no answer");
        for url in [
            format!("https://cloudflare-dns.com/dns-query?name={host}&type=A"),
            format!("https://dns.google/resolve?name={host}&type=A"),
        ] {
            let headers = vec![("Accept".to_string(), "application/dns-json".to_string())];
            match Box::pin(self.send("GET", &url, &headers, Vec::new())).await {
                Ok(response) if response.status == 200 => match parse_doh(&response.body) {
                    Some((ip, ttl)) => {
                        let ttl = ttl.clamp(DNS_MIN_TTL, DNS_MAX_TTL);
                        if let Ok(mut cache) = self.dns.lock() {
                            cache.insert(host.to_string(), (ip, Instant::now() + Duration::from_secs(ttl)));
                        }
                        return Ok(ip);
                    }
                    None => last_error = format!("{host} has no IPv4 address"),
                },
                Ok(response) => last_error = format!("DNS server answered HTTP {}", response.status),
                Err(e) => last_error = e,
            }
        }
        Err(format!("Couldn't resolve {host} over the mixnet: {last_error}"))
    }

    /// Sends one HTTP request through the tunnel, reusing a kept-alive connection when
    /// there is one.
    pub async fn send(
        &self,
        method: &str,
        url: &str,
        headers: &[(String, String)],
        body: Vec<u8>,
    ) -> Result<Response, String> {
        let parsed = url::Url::parse(url).map_err(|e| format!("Bad URL: {e}"))?;
        let secure = match parsed.scheme() {
            "https" => true,
            "http" => false,
            other => return Err(format!("Unsupported scheme {other}")),
        };
        let host = parsed.host_str().ok_or("URL has no host")?.to_string();
        let port = parsed.port_or_known_default().ok_or("URL has no port")?;
        let path = &parsed[url::Position::BeforePath..url::Position::AfterQuery];
        let path = if path.is_empty() { "/" } else { path };
        let host_header = match parsed.port() {
            Some(p) => format!("{host}:{p}"),
            None => host.clone(),
        };
        let key = format!("{host}:{port}:{secure}");
        let body = Bytes::from(body);

        let build = |body: Bytes| -> Result<hyper::Request<Full<Bytes>>, String> {
            let mut builder = hyper::Request::builder()
                .method(method)
                .uri(path)
                .header("Host", &host_header);
            let mut has_agent = false;
            for (name, value) in headers {
                let lower = name.to_ascii_lowercase();
                // Bodies are handed back as-is, so never ask for compression; hyper sets
                // the length and the connection headers itself.
                if matches!(lower.as_str(), "accept-encoding" | "content-length" | "connection" | "host") {
                    continue;
                }
                if lower == "user-agent" {
                    has_agent = true;
                }
                builder = builder.header(name.as_str(), value.as_str());
            }
            if !has_agent {
                builder = builder.header("User-Agent", "Dawny");
            }
            builder = builder.header("Content-Length", body.len());
            builder.body(Full::new(body)).map_err(|e| format!("Bad request: {e}"))
        };

        // A kept-alive connection may have been closed by the server in the meantime;
        // in that case retry once on a fresh connection.
        let mut attempts = 0;
        loop {
            attempts += 1;
            let pooled = self.take_pooled(&key);
            let reused = pooled.is_some();
            let mut sender = match pooled {
                Some(sender) => sender,
                None => self.open(&host, port, secure).await?,
            };
            let request = build(body.clone())?;
            let result = async {
                sender.ready().await.map_err(|e| e.to_string())?;
                sender.send_request(request).await.map_err(|e| e.to_string())
            }
            .await;
            let response = match result {
                Ok(response) => response,
                Err(_) if reused && attempts < 2 => continue,
                Err(e) => return Err(format!("Request to {host} failed: {e}")),
            };
            let status = response.status().as_u16();
            let headers = response
                .headers()
                .iter()
                .map(|(k, v)| (k.as_str().to_string(), String::from_utf8_lossy(v.as_bytes()).into_owned()))
                .collect::<Vec<_>>();
            let collected = response
                .into_body()
                .collect()
                .await
                .map_err(|e| format!("Reading the answer from {host} failed: {e}"))?
                .to_bytes();
            if collected.len() > MAX_BODY {
                return Err(format!("Answer from {host} is too large"));
            }
            self.give_back(key, sender);
            return Ok(Response { status, headers, body: collected.to_vec() });
        }
    }
}

async fn handshake<S>(stream: S) -> Result<Sender, String>
where
    S: AsyncRead + AsyncWrite + Unpin + Send + 'static,
{
    let (sender, connection) = hyper::client::conn::http1::handshake(TokioIo::new(stream))
        .await
        .map_err(|e| format!("HTTP handshake failed: {e}"))?;
    tokio::spawn(async move {
        let _ = connection.await;
    });
    Ok(sender)
}

/// Picks the first A record (and its TTL) out of a DNS JSON answer.
fn parse_doh(body: &[u8]) -> Option<(IpAddr, u64)> {
    let json: serde_json::Value = serde_json::from_slice(body).ok()?;
    json.get("Answer")?.as_array()?.iter().find_map(|answer| {
        if answer.get("type")?.as_u64()? != 1 {
            return None;
        }
        let ip = answer.get("data")?.as_str()?.parse::<Ipv4Addr>().ok()?;
        let ttl = answer.get("TTL").and_then(|t| t.as_u64()).unwrap_or(300);
        Some((IpAddr::V4(ip), ttl))
    })
}

/// Connects to the mixnet (or returns the live tunnel) and describes it as JSON.
pub async fn connect(timeout: Duration) -> Result<String, String> {
    let _guard = connect_lock().lock().await;
    if let Some(core) = current() {
        return Ok(core.info_json());
    }
    let started = Instant::now();
    let setup = async {
        let stream = IpMixStream::new()
            .await
            .map_err(|e| format!("Couldn't reach the Nym network: {e}"))?;
        let exit = stream.nym_address().to_string();
        let tunnel = Tunnel::from_stream(stream)
            .await
            .map_err(|e| format!("Couldn't open the mixnet tunnel: {e}"))?;
        Ok::<_, String>((tunnel, exit))
    };
    let (tunnel, exit) = tokio::time::timeout(timeout, setup)
        .await
        .map_err(|_| "Connecting to the Nym mixnet timed out".to_string())??;
    let ips = tunnel.allocated_ips();
    let core = Arc::new(Core {
        tunnel,
        exit,
        ipv4: ips.ipv4.to_string(),
        ipv6: ips.ipv6.to_string(),
        connect_ms: started.elapsed().as_millis(),
        pool: Mutex::new(HashMap::new()),
        dns: Mutex::new(HashMap::new()),
    });
    let info = core.info_json();
    if let Ok(mut slot) = slot().lock() {
        *slot = Some(core);
    }
    Ok(info)
}

/// Closes the tunnel, if any.
pub async fn disconnect() {
    let core = slot().lock().ok().and_then(|mut s| s.take());
    if let Some(core) = core {
        if let Ok(mut pool) = core.pool.lock() {
            pool.clear();
        }
        core.tunnel.shutdown().await;
    }
}

/// Sends a request through the live tunnel.
pub async fn request(
    method: &str,
    url: &str,
    headers: &[(String, String)],
    body: Vec<u8>,
    timeout: Duration,
) -> Result<Response, String> {
    let core = current().ok_or("The mixnet isn't connected")?;
    tokio::time::timeout(timeout, core.send(method, url, headers, body))
        .await
        .map_err(|_| format!("The mixnet request timed out after {}s", timeout.as_secs()))?
}

/// Starts, once, a local HTTP CONNECT proxy on 127.0.0.1 that carries the in-app
/// browser's connections through the tunnel, and returns its port. Only CONNECT is
/// accepted, so pages reach sites over TLS end to end and the exit sees ciphertext.
pub async fn start_proxy() -> Result<u16, String> {
    static PORT: tokio::sync::OnceCell<u16> = tokio::sync::OnceCell::const_new();
    PORT.get_or_try_init(|| async {
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0")
            .await
            .map_err(|e| format!("Couldn't open the browser proxy: {e}"))?;
        let port = listener.local_addr().map_err(|e| e.to_string())?.port();
        tokio::spawn(async move {
            loop {
                match listener.accept().await {
                    Ok((socket, _)) => {
                        tokio::spawn(async move {
                            if let Err(e) = proxy_connection(socket).await {
                                tracing::debug!("browser proxy: {e}");
                            }
                        });
                    }
                    Err(e) => {
                        tracing::warn!("browser proxy accept failed: {e}");
                        tokio::time::sleep(Duration::from_millis(200)).await;
                    }
                }
            }
        });
        Ok(port)
    })
    .await
    .copied()
}

async fn proxy_connection(mut client: tokio::net::TcpStream) -> Result<(), String> {
    use tokio::io::{AsyncReadExt, AsyncWriteExt};

    let mut head = Vec::with_capacity(1024);
    let mut chunk = [0u8; 1024];
    let end = loop {
        let n = client.read(&mut chunk).await.map_err(|e| e.to_string())?;
        if n == 0 {
            return Ok(());
        }
        head.extend_from_slice(&chunk[..n]);
        if let Some(i) = head.windows(4).position(|w| w == b"\r\n\r\n") {
            break i + 4;
        }
        if head.len() > 16 * 1024 {
            return Err("request head too large".into());
        }
    };
    let text = String::from_utf8_lossy(&head[..end]).into_owned();
    let mut parts = text.lines().next().unwrap_or_default().split_whitespace();
    let method = parts.next().unwrap_or_default();
    let target = parts.next().unwrap_or_default().to_string();
    if !method.eq_ignore_ascii_case("CONNECT") {
        let _ = client
            .write_all(b"HTTP/1.1 405 Method Not Allowed\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
            .await;
        return Ok(());
    }
    let Some(core) = current() else {
        let _ = client
            .write_all(b"HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
            .await;
        return Ok(());
    };
    let (host, port) = match target.rsplit_once(':') {
        Some((h, p)) => (h.trim_matches(|c| c == '[' || c == ']').to_string(), p.parse::<u16>().unwrap_or(443)),
        None => (target.clone(), 443),
    };
    let ip = match pinned_ip(&host) {
        Some(ip) => ip,
        None => match core.resolve(&host).await {
            Ok(ip) => ip,
            Err(e) => {
                let _ = client.write_all(b"HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n").await;
                return Err(e);
            }
        },
    };
    let mut upstream = match core.tunnel.tcp_connect(SocketAddr::new(ip, port)).await {
        Ok(stream) => stream,
        Err(e) => {
            let _ = client.write_all(b"HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n").await;
            return Err(e.to_string());
        }
    };
    client
        .write_all(b"HTTP/1.1 200 Connection Established\r\n\r\n")
        .await
        .map_err(|e| e.to_string())?;
    if head.len() > end {
        upstream.write_all(&head[end..]).await.map_err(|e| e.to_string())?;
    }
    tokio::io::copy_bidirectional(&mut client, &mut upstream)
        .await
        .map(|_| ())
        .map_err(|e| e.to_string())
}

fn init_logging() {
    static ONCE: OnceLock<()> = OnceLock::new();
    ONCE.get_or_init(|| {
        let builder = tracing_subscriber::fmt()
            .with_ansi(false)
            .with_target(true)
            .without_time()
            .with_max_level(tracing_subscriber::filter::LevelFilter::INFO);
        #[cfg(target_os = "android")]
        let _ = builder.with_writer(|| logcat::Writer).try_init();
        #[cfg(not(target_os = "android"))]
        let _ = builder.try_init();
    });
}

#[cfg(target_os = "android")]
mod logcat {
    use std::ffi::CString;
    use std::os::raw::{c_char, c_int};

    #[link(name = "log")]
    extern "C" {
        fn __android_log_write(prio: c_int, tag: *const c_char, text: *const c_char) -> c_int;
    }

    pub struct Writer;

    impl std::io::Write for Writer {
        fn write(&mut self, buf: &[u8]) -> std::io::Result<usize> {
            let text = String::from_utf8_lossy(buf).replace('\0', "");
            let text = text.trim_end();
            if !text.is_empty() {
                if let (Ok(tag), Ok(msg)) = (CString::new("DawnyNym"), CString::new(text)) {
                    unsafe {
                        __android_log_write(4, tag.as_ptr(), msg.as_ptr());
                    }
                }
            }
            Ok(buf.len())
        }

        fn flush(&mut self) -> std::io::Result<()> {
            Ok(())
        }
    }
}

mod jni_bridge {
    use super::*;
    use jni::objects::{JByteArray, JClass, JObjectArray, JString};
    use jni::sys::{jboolean, jbyteArray, jint, jstring, JNI_FALSE, JNI_TRUE};
    use jni::JNIEnv;

    fn throw(env: &mut JNIEnv, message: &str) {
        let _ = env.throw_new("java/io/IOException", message);
    }

    fn guarded<T>(f: impl FnOnce() -> Result<T, String>) -> Result<T, String> {
        match std::panic::catch_unwind(AssertUnwindSafe(f)) {
            Ok(result) => result,
            Err(_) => Err("The mixnet core hit an internal error".to_string()),
        }
    }

    #[no_mangle]
    pub extern "system" fn Java_app_dawny_wallet_core_net_NymNative_connect<'l>(
        mut env: JNIEnv<'l>,
        _class: JClass<'l>,
        timeout_ms: jint,
    ) -> jstring {
        init_logging();
        let timeout = Duration::from_millis(timeout_ms.max(1_000) as u64);
        match guarded(|| runtime().block_on(connect(timeout))) {
            Ok(info) => match env.new_string(info) {
                Ok(s) => s.into_raw(),
                Err(_) => std::ptr::null_mut(),
            },
            Err(e) => {
                throw(&mut env, &e);
                std::ptr::null_mut()
            }
        }
    }

    #[no_mangle]
    pub extern "system" fn Java_app_dawny_wallet_core_net_NymNative_disconnect<'l>(
        _env: JNIEnv<'l>,
        _class: JClass<'l>,
    ) {
        let _ = guarded(|| {
            runtime().block_on(disconnect());
            Ok(())
        });
    }

    #[no_mangle]
    pub extern "system" fn Java_app_dawny_wallet_core_net_NymNative_isConnected<'l>(
        _env: JNIEnv<'l>,
        _class: JClass<'l>,
    ) -> jboolean {
        if current().is_some() {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }

    #[no_mangle]
    pub extern "system" fn Java_app_dawny_wallet_core_net_NymNative_startProxy<'l>(
        mut env: JNIEnv<'l>,
        _class: JClass<'l>,
    ) -> jint {
        match guarded(|| runtime().block_on(start_proxy())) {
            Ok(port) => port as jint,
            Err(e) => {
                throw(&mut env, &e);
                0
            }
        }
    }

    /// Returns `[status u32][headers length u32][headers "name: value\n"...][body]`.
    #[no_mangle]
    pub extern "system" fn Java_app_dawny_wallet_core_net_NymNative_request<'l>(
        mut env: JNIEnv<'l>,
        _class: JClass<'l>,
        method: JString<'l>,
        url: JString<'l>,
        headers: JObjectArray<'l>,
        body: JByteArray<'l>,
        timeout_ms: jint,
    ) -> jbyteArray {
        let inputs = (|| -> Result<(String, String, Vec<(String, String)>, Vec<u8>), String> {
            let method: String = env.get_string(&method).map_err(|e| e.to_string())?.into();
            let url: String = env.get_string(&url).map_err(|e| e.to_string())?.into();
            let count = env.get_array_length(&headers).map_err(|e| e.to_string())?;
            let mut flat = Vec::with_capacity(count as usize);
            for i in 0..count {
                let item = env.get_object_array_element(&headers, i).map_err(|e| e.to_string())?;
                let value: String = env.get_string(&JString::from(item)).map_err(|e| e.to_string())?.into();
                flat.push(value);
            }
            let pairs = flat.chunks(2).filter(|c| c.len() == 2).map(|c| (c[0].clone(), c[1].clone())).collect();
            let bytes = if body.is_null() {
                Vec::new()
            } else {
                env.convert_byte_array(&body).map_err(|e| e.to_string())?
            };
            Ok((method, url, pairs, bytes))
        })();
        let (method, url, pairs, bytes) = match inputs {
            Ok(v) => v,
            Err(e) => {
                throw(&mut env, &e);
                return std::ptr::null_mut();
            }
        };
        let timeout = Duration::from_millis(timeout_ms.max(1_000) as u64);
        let result = guarded(|| runtime().block_on(request(&method, &url, &pairs, bytes, timeout)));
        match result {
            Ok(response) => {
                let mut head = String::new();
                for (k, v) in &response.headers {
                    head.push_str(k);
                    head.push_str(": ");
                    head.push_str(v);
                    head.push('\n');
                }
                let mut frame = Vec::with_capacity(8 + head.len() + response.body.len());
                frame.extend_from_slice(&(response.status as u32).to_be_bytes());
                frame.extend_from_slice(&(head.len() as u32).to_be_bytes());
                frame.extend_from_slice(head.as_bytes());
                frame.extend_from_slice(&response.body);
                match env.byte_array_from_slice(&frame) {
                    Ok(array) => array.into_raw(),
                    Err(_) => std::ptr::null_mut(),
                }
            }
            Err(e) => {
                throw(&mut env, &e);
                std::ptr::null_mut()
            }
        }
    }
}

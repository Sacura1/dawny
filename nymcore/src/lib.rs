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

#[cfg(target_os = "android")]
mod udp_block;

use std::collections::HashMap;
use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::panic::AssertUnwindSafe;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};

use bytes::Bytes;
use http_body_util::{BodyExt, Full};
use hyper::client::conn::http1::SendRequest;
use hyper_util::rt::TokioIo;
use nym_sdk::ipr_wrapper::IpMixStream;
use nym_smolmix::Tunnel;
use rustls::pki_types::ServerName;
use tokio::io::{AsyncRead, AsyncWrite};
use tokio::runtime::Runtime;
use tokio_rustls::TlsConnector;

const MAX_BODY: usize = 8 * 1024 * 1024;
// Lookups cost a mixnet round trip each, so keep answers a while: CDN addresses outlive
// their short TTLs by far.
const DNS_MIN_TTL: u64 = 300;
const DNS_MAX_TTL: u64 = 900;

type Sender = SendRequest<Full<Bytes>>;

/// A live mixnet tunnel plus the state built on top of it.
pub struct Core {
    tunnel: Tunnel,
    /// Opaque label of the wallet this tunnel serves (see [`connect`]); empty while it
    /// serves none yet.
    identity: std::sync::Mutex<String>,
    exit: String,
    ipv4: String,
    ipv6: String,
    connect_ms: u128,
    /// Idle kept-alive connections per host, with when each was last used.
    pool: Mutex<HashMap<String, Vec<(Sender, Instant)>>>,
    dns: Mutex<HashMap<String, (IpAddr, Instant)>>,
    /// One lookup per host at a time: parallel requests for the same host share it.
    lookups: Mutex<HashMap<String, Arc<tokio::sync::Mutex<()>>>>,
    /// UDP lookups in a row that got no answer. Some exits drop DNS over UDP; after a
    /// couple of misses this tunnel goes straight to DNS-over-HTTPS instead of waiting
    /// out every UDP lookup first.
    udp_dns_misses: AtomicU64,
    /// Hosts a resolver said have no IPv4 address, until when to keep believing it. Pages
    /// keep asking for such hosts; each lookup would cost a mixnet round trip.
    missing: Mutex<HashMap<String, Instant>>,
    /// Set when this tunnel is taken down, so browser connections on it end at once. The
    /// tunnel itself just goes silent, and a page would wait on it for minutes.
    closed: tokio::sync::watch::Sender<bool>,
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
    /// Resolves once this tunnel has been taken down.
    async fn until_closed(&self) {
        let _ = self.closed.subscribe().wait_for(|closed| *closed).await;
    }

    fn info_json(&self) -> String {
        serde_json::json!({
            "exit": self.exit,
            "ipv4": self.ipv4,
            "ipv6": self.ipv6,
            "connectMs": self.connect_ms as u64,
        })
        .to_string()
    }

    /// The most recently used idle connection to `key` that is still worth trying.
    /// Connections left idle too long are dropped: servers and the exit close them
    /// quietly, and a dead one costs a failed request.
    fn take_pooled(&self, key: &str, max_idle: Duration) -> Option<Sender> {
        let mut pool = self.pool.lock().ok()?;
        let list = pool.get_mut(key)?;
        while let Some((sender, used)) = list.pop() {
            if !sender.is_closed() && used.elapsed() < max_idle {
                return Some(sender);
            }
        }
        None
    }

    /// Forgets every idle connection to `key`, after one of them turned out to be dead:
    /// the others went idle at about the same time and are likely dead too.
    fn drop_pooled(&self, key: &str) {
        if let Ok(mut pool) = self.pool.lock() {
            pool.remove(key);
        }
    }

    fn give_back(&self, key: String, sender: Sender) {
        if sender.is_closed() {
            return;
        }
        if let Ok(mut pool) = self.pool.lock() {
            let list = pool.entry(key).or_default();
            if list.len() < 4 {
                list.push((sender, Instant::now()));
            }
        }
    }

    async fn open(&self, host: &str, port: u16, secure: bool) -> Result<Sender, String> {
        let started = Instant::now();
        let ip = match pinned_ip(host) {
            Some(ip) => ip,
            None => self.resolve(host).await?,
        };
        let resolved = started.elapsed();
        let tcp = self
            .tunnel
            .tcp_connect(SocketAddr::new(ip, port))
            .await
            .map_err(|e| format!("Mixnet connection to {host} failed: {e}"))?;
        let connected = started.elapsed();
        let sender = if secure {
            let name = ServerName::try_from(host.to_string())
                .map_err(|_| format!("Invalid host name {host}"))?;
            let stream = tls()
                .connect(name, tcp)
                .await
                .map_err(|e| format!("TLS with {host} failed: {e}"))?;
            handshake(stream).await?
        } else {
            handshake(tcp).await?
        };
        tracing::info!(
            "opened {host}:{port} in {} ms (dns {} ms, tcp {} ms, tls {} ms)",
            started.elapsed().as_millis(),
            resolved.as_millis(),
            (connected - resolved).as_millis(),
            (started.elapsed() - connected).as_millis(),
        );
        Ok(sender)
    }

    /// Resolves a host name to an IPv4 address with DNS-over-HTTPS through the tunnel.
    async fn resolve(&self, host: &str) -> Result<IpAddr, String> {
        if let Ok(ip) = host.parse::<IpAddr>() {
            return Ok(ip);
        }
        if let Some(ip) = self.cached(host) {
            return Ok(ip);
        }
        if self.known_missing(host) {
            return Err(format!("{host} has no IPv4 address"));
        }
        let gate = self
            .lookups
            .lock()
            .map_err(|_| "DNS cache unavailable".to_string())?
            .entry(host.to_string())
            .or_default()
            .clone();
        let _turn = gate.lock().await;
        if let Some(ip) = self.cached(host) {
            return Ok(ip);
        }
        if self.known_missing(host) {
            return Err(format!("{host} has no IPv4 address"));
        }
        let started = Instant::now();

        // Plain DNS over UDP inside the tunnel takes one round trip through the mixnet;
        // DNS-over-HTTPS needs a TCP and TLS handshake first, so it is only the fallback,
        // unless this exit has stopped answering UDP lookups. Either way the query leaves
        // from the exit gateway, never from the phone.
        if self.udp_dns_misses.load(Ordering::Relaxed) < UDP_DNS_MISSES_BEFORE_HTTPS {
            match self.resolve_udp(host).await {
                Ok(Some((ip, ttl))) => {
                    self.udp_dns_misses.store(0, Ordering::Relaxed);
                    self.remember(host, ip, ttl);
                    tracing::info!("resolved {host} over UDP in {} ms", started.elapsed().as_millis());
                    return Ok(ip);
                }
                // A real answer, just not an address: the lookup path works.
                Ok(None) => {
                    self.udp_dns_misses.store(0, Ordering::Relaxed);
                    self.remember_missing(host);
                    return Err(format!("{host} has no IPv4 address"));
                }
                Err(e) => {
                    let misses = self.udp_dns_misses.fetch_add(1, Ordering::Relaxed) + 1;
                    tracing::warn!("UDP lookup of {host} failed ({e}); trying DNS-over-HTTPS");
                    if misses == UDP_DNS_MISSES_BEFORE_HTTPS {
                        tracing::warn!("this exit isn't answering UDP lookups; using DNS-over-HTTPS from now on");
                    }
                }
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
                        self.remember(host, ip, ttl);
                        tracing::info!("resolved {host} over HTTPS in {} ms", started.elapsed().as_millis());
                        return Ok(ip);
                    }
                    None => {
                        self.remember_missing(host);
                        return Err(format!("{host} has no IPv4 address"));
                    }
                },
                Ok(response) => last_error = format!("DNS server answered HTTP {}", response.status),
                Err(e) => last_error = e,
            }
        }
        Err(format!("Couldn't resolve {host} over the mixnet: {last_error}"))
    }

    fn cached(&self, host: &str) -> Option<IpAddr> {
        let (ip, until) = self.dns.lock().ok()?.get(host).copied()?;
        (Instant::now() < until).then_some(ip)
    }

    fn known_missing(&self, host: &str) -> bool {
        self.missing
            .lock()
            .ok()
            .and_then(|m| m.get(host).copied())
            .is_some_and(|until| Instant::now() < until)
    }

    fn remember_missing(&self, host: &str) {
        if let Ok(mut m) = self.missing.lock() {
            m.insert(host.to_string(), Instant::now() + Duration::from_secs(DNS_MIN_TTL));
        }
    }

    fn remember(&self, host: &str, ip: IpAddr, ttl: u64) {
        let ttl = ttl.clamp(DNS_MIN_TTL, DNS_MAX_TTL);
        if let Ok(mut cache) = self.dns.lock() {
            cache.insert(host.to_string(), (ip, Instant::now() + Duration::from_secs(ttl)));
        }
    }

    /// Asks public resolvers for the host's A record with UDP datagrams through the
    /// tunnel. A reply the mixnet loses would otherwise cost the whole timeout, so if the
    /// first resolver hasn't answered after [`DNS_HEDGE`] the query goes to the second one
    /// too (and again to the first), and the first answer wins. Every query still leaves
    /// from the exit gateway.
    async fn resolve_udp(&self, host: &str) -> Result<Option<(IpAddr, u64)>, String> {
        let socket = self.tunnel.udp_socket().await.map_err(|e| e.to_string())?;
        let servers = [
            SocketAddr::new(IpAddr::V4(Ipv4Addr::new(1, 1, 1, 1)), 53),
            SocketAddr::new(IpAddr::V4(Ipv4Addr::new(8, 8, 8, 8)), 53),
        ];
        let id: u16 = rand::random();
        let query = dns_query(id, host)?;
        socket.send_to(&query, servers[0]).await.map_err(|e| e.to_string())?;

        let deadline = tokio::time::Instant::now() + UDP_DNS_TIMEOUT;
        let mut hedge = Some(tokio::time::Instant::now() + DNS_HEDGE);
        let mut buf = [0u8; 1500];
        loop {
            let wake = hedge.map_or(deadline, |at| at.min(deadline));
            match tokio::time::timeout_at(wake, socket.recv_from(&mut buf)).await {
                Ok(Ok((len, from))) => {
                    if !servers.contains(&from) {
                        continue;
                    }
                    match parse_dns(&buf[..len], id) {
                        DnsAnswer::Found(ip, ttl) => return Ok(Some((IpAddr::V4(ip), ttl))),
                        DnsAnswer::NoAddress => return Ok(None),
                        DnsAnswer::Other => continue,
                    }
                }
                Ok(Err(e)) => return Err(e.to_string()),
                Err(_) if hedge.is_some() && tokio::time::Instant::now() < deadline => {
                    hedge = None;
                    for server in servers.iter().rev() {
                        let _ = socket.send_to(&query, *server).await;
                    }
                }
                Err(_) => return Err("no DNS answer".to_string()),
            }
        }
    }

    /// Opens a kept-alive connection to the URL's host unless one is already pooled, so
    /// the first real request skips the DNS, TCP and TLS round trips.
    async fn warm(&self, url: &str) {
        let Ok(parsed) = url::Url::parse(url) else {
            return;
        };
        let secure = match parsed.scheme() {
            "https" => true,
            "http" => false,
            _ => return,
        };
        let (Some(host), Some(port)) = (parsed.host_str(), parsed.port_or_known_default()) else {
            return;
        };
        let key = format!("{host}:{port}:{secure}");
        let pooled = self
            .pool
            .lock()
            .map(|pool| {
                pool.get(&key)
                    .is_some_and(|list| list.iter().any(|(s, used)| !s.is_closed() && used.elapsed() < POOL_IDLE))
            })
            .unwrap_or(false);
        if pooled {
            return;
        }
        match tokio::time::timeout(OPEN_TIMEOUT, self.open(host, port, secure)).await {
            Ok(Ok(sender)) => self.give_back(key, sender),
            Ok(Err(e)) => tracing::info!("warming {host} failed: {e}"),
            Err(_) => tracing::info!("warming {host} timed out"),
        }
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
        // then the pool for this host is dropped and the request goes on a fresh
        // connection (never another pooled one, which is likely just as dead).
        // It may also have died without a word. A read is then asked again on a fresh
        // connection. Anything else might have arrived, so it is never sent twice; it only
        // uses a connection that was working moments ago.
        let read = method.eq_ignore_ascii_case("GET");
        let max_idle = if read { POOL_IDLE } else { POOL_IDLE_WRITES };
        let mut fresh_only = false;
        let mut stalls = 0;
        let request_started = Instant::now();
        loop {
            let pooled = if fresh_only { None } else { self.take_pooled(&key, max_idle) };
            let reused = pooled.is_some();
            let mut sender = match pooled {
                Some(sender) => sender,
                // A handshake that stalls (a lost packet in the tunnel) rarely recovers
                // in time; a fresh connection usually goes through.
                None => match tokio::time::timeout(OPEN_TIMEOUT, self.open(&host, port, secure)).await {
                    Ok(opened) => opened?,
                    Err(_) if stalls < 1 => {
                        stalls += 1;
                        tracing::warn!("connecting to {host} stalled; retrying on a new connection");
                        continue;
                    }
                    Err(_) => return Err(format!("Connecting to {host} through the mixnet timed out")),
                },
            };
            let request = build(body.clone())?;
            let exchange = async {
                sender.ready().await.map_err(|e| e.to_string())?;
                sender.send_request(request).await.map_err(|e| e.to_string())
            };
            let result = if reused && read {
                tokio::time::timeout(REUSED_SILENCE, exchange)
                    .await
                    .unwrap_or_else(|_| Err("no answer".to_string()))
            } else {
                exchange.await
            };
            let response = match result {
                Ok(response) => response,
                Err(e) if reused => {
                    tracing::info!("kept-alive connection to {host} is gone ({e}); using a new one");
                    self.drop_pooled(&key);
                    fresh_only = true;
                    continue;
                }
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
            tracing::info!(
                "{method} {host} -> {status}, {} bytes, {} ms{}",
                collected.len(),
                request_started.elapsed().as_millis(),
                if reused { " (kept-alive)" } else { "" },
            );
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

/// How long an idle kept-alive connection is reused. Opening a new one costs a few
/// seconds; a dead one costs a failed request.
const POOL_IDLE: Duration = Duration::from_secs(90);
/// The same for requests that must not be sent twice, such as a transaction.
const POOL_IDLE_WRITES: Duration = Duration::from_secs(25);
/// How long a reused connection may stay silent before a read moves to a new one.
const REUSED_SILENCE: Duration = Duration::from_secs(15);

/// Time for DNS, TCP and TLS to one host through the tunnel before trying a new connection.
const OPEN_TIMEOUT: Duration = Duration::from_secs(25);

/// Time to wait for a DNS answer over UDP through the mixnet, from either resolver.
const UDP_DNS_TIMEOUT: Duration = Duration::from_secs(8);
/// UDP lookups in a row without an answer before a tunnel switches to DNS-over-HTTPS.
const UDP_DNS_MISSES_BEFORE_HTTPS: u64 = 2;
/// No answer from the first resolver by then: ask both (see `resolve_udp`).
const DNS_HEDGE: Duration = Duration::from_millis(2500);

/// A standard recursive query for the host's A record.
fn dns_query(id: u16, host: &str) -> Result<Vec<u8>, String> {
    let mut out = Vec::with_capacity(32 + host.len());
    out.extend_from_slice(&id.to_be_bytes());
    out.extend_from_slice(&[0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0]);
    for label in host.trim_end_matches('.').split('.') {
        if label.is_empty() || label.len() > 63 {
            return Err(format!("Invalid host name {host}"));
        }
        out.push(label.len() as u8);
        out.extend_from_slice(label.as_bytes());
    }
    out.extend_from_slice(&[0, 0, 1, 0, 1]);
    Ok(out)
}

enum DnsAnswer {
    Found(Ipv4Addr, u64),
    NoAddress,
    /// Not an answer to our query (wrong id, truncated, garbled).
    Other,
}

/// Picks the first A record out of a DNS response to the query with this id.
fn parse_dns(msg: &[u8], id: u16) -> DnsAnswer {
    fn skip_name(msg: &[u8], mut at: usize) -> Option<usize> {
        loop {
            let len = *msg.get(at)? as usize;
            if len == 0 {
                return Some(at + 1);
            }
            if len & 0xC0 == 0xC0 {
                return Some(at + 2);
            }
            at += 1 + len;
        }
    }
    fn u16_at(msg: &[u8], at: usize) -> Option<u16> {
        Some(u16::from_be_bytes([*msg.get(at)?, *msg.get(at + 1)?]))
    }
    let parse = || -> Option<DnsAnswer> {
        if u16_at(msg, 0)? != id || msg.get(2)? & 0x80 == 0 {
            return Some(DnsAnswer::Other);
        }
        let flags = u16_at(msg, 2)?;
        if flags & 0x0200 != 0 {
            return Some(DnsAnswer::Other);
        }
        if flags & 0x000F != 0 {
            return Some(DnsAnswer::NoAddress);
        }
        let questions = u16_at(msg, 4)?;
        let answers = u16_at(msg, 6)?;
        let mut at = 12;
        for _ in 0..questions {
            at = skip_name(msg, at)? + 4;
        }
        for _ in 0..answers {
            at = skip_name(msg, at)?;
            let kind = u16_at(msg, at)?;
            let ttl = u32::from_be_bytes(msg.get(at + 4..at + 8)?.try_into().ok()?);
            let len = u16_at(msg, at + 8)? as usize;
            let data = msg.get(at + 10..at + 10 + len)?;
            if kind == 1 && len == 4 {
                return Some(DnsAnswer::Found(Ipv4Addr::new(data[0], data[1], data[2], data[3]), ttl as u64));
            }
            at += 10 + len;
        }
        Some(DnsAnswer::NoAddress)
    };
    parse().unwrap_or(DnsAnswer::Other)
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
/// How long one missing mixnet reply may hold back the packets behind it. All of the
/// tunnel's TCP connections share one ordered stream, so a gap stalls every one of
/// them. A reply the mixnet loses comes back, if ever, many seconds later, by when TCP
/// has already resent the data; so wait only for ordinary reordering, then move on.
static REORDER_WAIT_MS: AtomicU64 = AtomicU64::new(500);

/// The tunnel's stream is read one IP-packet frame at a time, so a frame that arrives after
/// its gap was skipped is still useful to TCP; see `dawny_tuning::set_deliver_late`.
static DELIVER_LATE: AtomicBool = AtomicBool::new(true);

pub fn set_deliver_late(on: bool) {
    DELIVER_LATE.store(on, Ordering::Relaxed);
}

/// Delayed ACKs for the tunnel's TCP: the mixnet client sends on Nym's steady Poisson
/// schedule, and a bare ACK takes a whole slot, plus more for the reply SURBs it carries.
/// ACKing every few segments instead of each one, or after a short wait, would leave those
/// slots for real data; the schedule itself, and so what an observer sees, is unchanged.
/// Not yet measured on a healthy network, so these stay at smoltcp's own defaults (ACK
/// each segment, 10 ms delay); `examples/bench.rs` compares settings.
static ACK_DELAY_MS: AtomicU64 = AtomicU64::new(10);
static ACK_EVERY: AtomicU64 = AtomicU64::new(1);

/// Reply SURBs attached to each message sent to the exit: Nym's stock 10. Fewer (3, so a
/// typical message fits one Sphinx packet) measured no better on a phone, so the stock
/// value stays.
static REPLY_SURBS: AtomicU64 = AtomicU64::new(10);

pub fn set_reply_surbs(n: u32) {
    REPLY_SURBS.store(n as u64, Ordering::Relaxed);
}

pub fn set_ack_tuning(delay: Duration, every_segments: u32) {
    ACK_DELAY_MS.store(delay.as_millis() as u64, Ordering::Relaxed);
    ACK_EVERY.store(every_segments as u64, Ordering::Relaxed);
}

pub fn set_reorder_wait(wait: Duration) {
    REORDER_WAIT_MS.store(wait.as_millis() as u64, Ordering::Relaxed);
}

/// Exit gateway each wallet's latest tunnel used, by wallet label, so wallets get
/// different exits.
fn exits_in_use() -> &'static Mutex<HashMap<String, String>> {
    static EXITS: OnceLock<Mutex<HashMap<String, String>>> = OnceLock::new();
    EXITS.get_or_init(|| Mutex::new(HashMap::new()))
}

/// Builds the tunnel for one wallet, `identity` being an opaque label for it. Each wallet
/// gets its own tunnel: a fresh Nym client (new keys, entry gateway and address inside the
/// mixnet) through an exit no other wallet of this app used last, so nothing seen in the
/// network ties two wallets together. A tunnel for another wallet is closed first;
/// [`request`] refuses to carry a wallet's request through another wallet's tunnel.
pub async fn connect(timeout: Duration, identity: &str) -> Result<String, String> {
    let _guard = connect_lock().lock().await;
    if let Some(core) = current() {
        let mut owner = core.identity.lock().map_err(|_| "Tunnel state is unusable".to_string())?;
        // A tunnel no wallet has used yet (opened before the first wallet existed) carried
        // nothing tied to any wallet, so the first one may take it over.
        if owner.as_str() == identity || owner.is_empty() {
            if owner.is_empty() && !identity.is_empty() {
                *owner = identity.to_string();
                if let (Some(gateway), Ok(mut exits)) = (core.exit.rsplit('@').next(), exits_in_use().lock()) {
                    exits.insert(identity.to_string(), gateway.to_string());
                }
            }
            return Ok(core.info_json());
        }
        drop(owner);
        disconnect().await;
    }
    let others: Vec<String> = exits_in_use()
        .lock()
        .map(|exits| exits.iter().filter(|(who, _)| who.as_str() != identity).map(|(_, exit)| exit.clone()).collect())
        .unwrap_or_default();
    nym_sdk::dawny_tuning::set_avoid_exits(others);
    nym_sdk::dawny_tuning::set_gap_wait(Duration::from_millis(REORDER_WAIT_MS.load(Ordering::Relaxed)));
    nym_sdk::dawny_tuning::set_deliver_late(DELIVER_LATE.load(Ordering::Relaxed));
    nym_sdk::dawny_tuning::set_reply_surbs(REPLY_SURBS.load(Ordering::Relaxed) as u32);
    smoltcp::dawny_ack::set(
        ACK_DELAY_MS.load(Ordering::Relaxed) as u32,
        ACK_EVERY.load(Ordering::Relaxed) as u32,
    );
    let started = Instant::now();
    let deadline = started + timeout;
    let mut last_error = "Connecting to the Nym mixnet timed out".to_string();

    // Exits differ a lot: some answer in seconds, some never pass traffic. Build through
    // two at once and keep whichever proves itself first; replace each one that fails,
    // and add one more if neither has finished after a while.
    let mut builds = tokio::task::JoinSet::new();
    let mut launched = 0;
    let mut hedged = false;
    while launched < RACE_WIDTH {
        launched += 1;
        builds.spawn(build_tunnel(launched));
    }
    let winner = loop {
        let now = Instant::now();
        if now >= deadline {
            break None;
        }
        let wait = if hedged {
            deadline - now
        } else {
            (started + HEDGE_AFTER).saturating_duration_since(now).min(deadline - now)
        };
        match tokio::time::timeout(wait, builds.join_next()).await {
            Err(_) => {
                // Hedge: nothing has finished yet, so try one more exit alongside.
                if !hedged && launched < MAX_EXIT_ATTEMPTS {
                    hedged = true;
                    launched += 1;
                    builds.spawn(build_tunnel(launched));
                } else {
                    hedged = true;
                }
            }
            Ok(None) => break None,
            Ok(Some(Ok(Ok(built)))) => break Some(built),
            Ok(Some(outcome)) => {
                last_error = match outcome {
                    Ok(Err(e)) => e,
                    Err(e) => format!("The mixnet core hit an internal error: {e}"),
                    Ok(Ok(_)) => unreachable!(),
                };
                let left = deadline.saturating_duration_since(Instant::now());
                if launched < MAX_EXIT_ATTEMPTS && left > Duration::from_secs(20) {
                    launched += 1;
                    builds.spawn(build_tunnel(launched));
                }
            }
        }
    };

    // Builds still running finish in the background and close themselves down, so no
    // half-built client is left sending cover traffic.
    tokio::spawn(async move {
        while let Some(outcome) = builds.join_next().await {
            if let Ok(Ok((tunnel, _))) = outcome {
                tunnel.shutdown().await;
            }
        }
    });

    let (tunnel, exit) = winner.ok_or(last_error)?;
    let ips = tunnel.allocated_ips();
    if let (Some(gateway), Ok(mut exits)) = (exit.rsplit('@').next(), exits_in_use().lock()) {
        exits.insert(identity.to_string(), gateway.to_string());
    }
    let core = Arc::new(Core {
        tunnel,
        identity: std::sync::Mutex::new(identity.to_string()),
        exit,
        ipv4: ips.ipv4.to_string(),
        ipv6: ips.ipv6.to_string(),
        connect_ms: started.elapsed().as_millis(),
        pool: Mutex::new(HashMap::new()),
        dns: Mutex::new(HashMap::new()),
        lookups: Mutex::new(HashMap::new()),
        udp_dns_misses: AtomicU64::new(0),
        missing: Mutex::new(HashMap::new()),
        closed: tokio::sync::watch::Sender::new(false),
    });
    tracing::info!("connected in {} ms ({launched} exits tried)", started.elapsed().as_millis());
    let info = core.info_json();
    if let Ok(mut slot) = slot().lock() {
        *slot = Some(core);
    }
    Ok(info)
}

/// Builds one tunnel through a randomly chosen exit and checks that it passes traffic.
/// Every failure path closes what it opened.
async fn build_tunnel(attempt: u32) -> Result<(Tunnel, String), String> {
    let stream = IpMixStream::new()
        .await
        .map_err(|e| format!("Couldn't reach the Nym network: {e}"))?;
    let exit = stream.exit_address().to_string();
    let tunnel = Tunnel::from_stream(stream)
        .await
        .map_err(|e| format!("Couldn't open the mixnet tunnel: {e}"))?;

    let probe = SocketAddr::new(IpAddr::V4(Ipv4Addr::new(1, 1, 1, 1)), 443);
    match tokio::time::timeout(PROBE_TIMEOUT, tunnel.tcp_connect(probe)).await {
        Ok(Ok(stream)) => {
            drop(stream);
            tracing::info!("exit {exit} passes traffic (attempt {attempt})");
            Ok((tunnel, exit))
        }
        outcome => {
            let why = match outcome {
                Ok(Err(e)) => e.to_string(),
                _ => "no answer".to_string(),
            };
            tracing::warn!("exit {exit} doesn't pass traffic ({why}); attempt {attempt} dropped");
            tunnel.shutdown().await;
            Err("The mixnet exit didn't pass traffic".to_string())
        }
    }
}

/// Exits built through at the same time when connecting.
const RACE_WIDTH: u32 = 2;
/// Most exits tried in one connect call.
const MAX_EXIT_ATTEMPTS: u32 = 5;
/// With no tunnel ready by then, one more exit joins the race.
const HEDGE_AFTER: Duration = Duration::from_secs(35);
/// Time for a TCP handshake through a fresh tunnel to prove the exit routes traffic.
const PROBE_TIMEOUT: Duration = Duration::from_secs(20);

/// The error [`request`] gives for a request made for a wallet whose tunnel isn't the live one.
pub const OTHER_WALLET: &str = "This wallet's private route isn't open; the request wasn't sent";

/// Closes the tunnel, if any.
pub async fn disconnect() {
    let core = slot().lock().ok().and_then(|mut s| s.take());
    if let Some(core) = core {
        core.closed.send_replace(true);
        if let Ok(mut pool) = core.pool.lock() {
            pool.clear();
        }
        core.tunnel.shutdown().await;
    }
}

/// Sends a request through the live tunnel. A request made for a wallet (`identity` not
/// empty) only goes through that wallet's tunnel; on another's it isn't sent at all.
pub async fn request(
    method: &str,
    url: &str,
    headers: &[(String, String)],
    body: Vec<u8>,
    timeout: Duration,
    identity: &str,
) -> Result<Response, String> {
    let core = current().ok_or("The mixnet isn't connected")?;
    let owner = core.identity.lock().map(|o| o.clone()).unwrap_or_default();
    if !identity.is_empty() && owner != identity {
        return Err(OTHER_WALLET.to_string());
    }
    let started = Instant::now();
    let result = tokio::select! {
        done = tokio::time::timeout(timeout, core.send(method, url, headers, body)) => done
            .map_err(|_| format!("The mixnet request timed out after {}s", timeout.as_secs()))
            .and_then(|r| r),
        // A tunnel that was taken down never answers; waiting on it only wastes time.
        _ = core.until_closed() => Err("The mixnet route was replaced".to_string()),
    };
    if let Err(e) = &result {
        let host = url::Url::parse(url).ok().and_then(|u| u.host_str().map(str::to_string));
        tracing::warn!(
            "{method} {} failed after {} ms: {e}",
            host.as_deref().unwrap_or("?"),
            started.elapsed().as_millis()
        );
    }
    result
}

/// Checks that the tunnel still carries traffic both ways, with one DNS round trip
/// through it. Exits sometimes stop answering without any error on our side; this is
/// how the app notices quickly and builds a new tunnel.
pub async fn probe(timeout: Duration) -> bool {
    let Some(core) = current() else {
        return false;
    };
    let started = Instant::now();
    // Any DNS answer proves the tunnel carries traffic both ways. Many exits never answer
    // DNS over UDP, though, so on no answer try what the tunnel was accepted with: a TCP
    // handshake through it. Judging by UDP alone replaced working tunnels, killing every
    // page loading through them.
    let udp_wait = (timeout / 2).min(Duration::from_secs(8));
    let mut alive = matches!(tokio::time::timeout(udp_wait, core.resolve_udp(PROBE_HOST)).await, Ok(Ok(_)));
    if !alive {
        let probe = SocketAddr::new(IpAddr::V4(Ipv4Addr::new(1, 1, 1, 1)), 443);
        let left = timeout.saturating_sub(started.elapsed());
        alive = matches!(tokio::time::timeout(left, core.tunnel.tcp_connect(probe)).await, Ok(Ok(_)));
    }
    tracing::info!(
        "tunnel probe: {} in {} ms",
        if alive { "alive" } else { "no answer" },
        started.elapsed().as_millis()
    );
    alive
}

/// Opens connections to the hosts the wallet calls first, in the background, as soon as
/// the tunnel is up (it starts while the lock screen shows). Returns at once.
pub fn prewarm(urls: Vec<String>) {
    let Some(core) = current() else {
        return;
    };
    for url in urls {
        let core = core.clone();
        runtime().spawn(async move { core.warm(&url).await });
    }
}

/// Looked up by [`probe`]; any always-resolvable name works.
const PROBE_HOST: &str = "cloudflare.com";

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

/// How long a browser request waits for the app to bring a new tunnel up.
const PROXY_RECONNECT_WAIT: Duration = Duration::from_secs(30);

/// Time for one browser connection's lookup and TCP handshake through the tunnel. A
/// handshake that stalls (a lost packet) rarely recovers; a fresh one usually goes through.
const PROXY_OPEN_TIMEOUT: Duration = Duration::from_secs(14);

/// The live tunnel, waiting up to `wait` while there is none (or only `not`, the one that failed).
async fn tunnel_within(wait: Duration, not: Option<&Arc<Core>>) -> Option<Arc<Core>> {
    let deadline = Instant::now() + wait;
    loop {
        if let Some(core) = current() {
            if not.map_or(true, |old| !Arc::ptr_eq(old, &core)) {
                return Some(core);
            }
        }
        if Instant::now() >= deadline {
            return None;
        }
        tokio::time::sleep(Duration::from_millis(250)).await;
    }
}

async fn open_upstream(core: &Core, host: &str, port: u16) -> Result<impl AsyncRead + AsyncWrite + Unpin, String> {
    let ip = match pinned_ip(host) {
        Some(ip) => ip,
        None => core.resolve(host).await?,
    };
    core.tunnel
        .tcp_connect(SocketAddr::new(ip, port))
        .await
        .map_err(|e| e.to_string())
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
    // Answer at once, then open the route. The browser gives a proxy about 10 s to accept a
    // tunnel, and the lookup and TCP handshake through the mixnet often take longer; its TLS
    // handshake, which waits for the route here, allows about 30 s. The browser's first bytes
    // stay unread in the socket until the route is up. If it can't be opened, the connection
    // is closed and the browser reports the failure.
    client
        .write_all(b"HTTP/1.1 200 Connection Established\r\n\r\n")
        .await
        .map_err(|e| e.to_string())?;
    // While the app replaces a dead tunnel, hold the request instead of failing it: pages
    // keep going after a short reconnect, and nothing ever goes direct.
    let Some(mut core) = tunnel_within(PROXY_RECONNECT_WAIT, None).await else {
        return Ok(());
    };
    let (host, port) = match target.rsplit_once(':') {
        Some((h, p)) => (h.trim_matches(|c| c == '[' || c == ']').to_string(), p.parse::<u16>().unwrap_or(443)),
        None => (target.clone(), 443),
    };
    let mut moved = false;
    let mut stalls = 0;
    let opening = Instant::now();
    let mut upstream = loop {
        let open = async {
            tokio::select! {
                opened = open_upstream(&core, &host, port) => opened,
                _ = core.until_closed() => Err("the mixnet route was replaced".to_string()),
            }
        };
        match tokio::time::timeout(PROXY_OPEN_TIMEOUT, open).await {
            Ok(Ok(stream)) => {
                let ms = opening.elapsed().as_millis();
                if ms > 5_000 {
                    tracing::info!("browser: {host} took {ms} ms to connect");
                }
                break stream;
            }
            Err(_) if stalls < 1 => {
                stalls += 1;
                tracing::warn!("browser: connecting to {host} stalled; retrying on a new connection");
                continue;
            }
            failed => {
                let e = match failed {
                    Ok(Err(e)) => e,
                    _ => format!("connecting to {host} through the mixnet timed out"),
                };
                // The tunnel this request used was torn down: try once more on the new one.
                let replaced = current().map_or(true, |now| !Arc::ptr_eq(&now, &core));
                if !moved && replaced {
                    if let Some(next) = tunnel_within(PROXY_RECONNECT_WAIT, Some(&core)).await {
                        moved = true;
                        stalls = 0;
                        core = next;
                        continue;
                    }
                }
                tracing::warn!("browser: couldn't reach {host} after {} ms: {e}", opening.elapsed().as_millis());
                return Err(e);
            }
        }
    };
    if head.len() > end {
        upstream.write_all(&head[end..]).await.map_err(|e| e.to_string())?;
    }
    tokio::select! {
        done = tokio::io::copy_bidirectional(&mut client, &mut upstream) => {
            done.map(|_| ()).map_err(|e| e.to_string())
        }
        // Closing the browser's side makes it retry or report the failure right away.
        _ = core.until_closed() => Err(format!("{host}: the mixnet route was replaced")),
    }
}

/// What reaches logcat. For packet-level debugging add
/// "nym_smolmix::bridge=debug,nym_sdk::ipr_wrapper=debug".
const LOG_FILTER: &str = "info";

fn init_logging() {
    static ONCE: OnceLock<()> = OnceLock::new();
    ONCE.get_or_init(|| {
        let builder = tracing_subscriber::fmt()
            .with_ansi(false)
            .with_target(true)
            .without_time()
            .with_env_filter(tracing_subscriber::EnvFilter::new(LOG_FILTER));
        #[cfg(target_os = "android")]
        let _ = builder.with_writer(|| logcat::Writer).try_init();
        #[cfg(not(target_os = "android"))]
        let _ = builder.try_init();

        // Android drops stderr, so send panic messages to logcat too.
        let previous = std::panic::take_hook();
        std::panic::set_hook(Box::new(move |info| {
            tracing::error!("panic: {info}");
            previous(info);
        }));

        // Several crates in the tree enable different rustls backends; with more than one
        // compiled in, rustls can't pick a default and panics. Choose ring explicitly.
        #[allow(deprecated)]
        let _ = rustls::crypto::ring::default_provider().install_default();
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
    use jni::objects::{JByteArray, JClass, JObject, JObjectArray, JString};
    use jni::sys::{jboolean, jbyteArray, jint, jstring, JNI_FALSE, JNI_TRUE};
    use jni::JNIEnv;

    fn throw(env: &mut JNIEnv, message: &str) {
        let _ = env.throw_new("java/io/IOException", message);
    }

    fn guarded<T>(f: impl FnOnce() -> Result<T, String>) -> Result<T, String> {
        match std::panic::catch_unwind(AssertUnwindSafe(f)) {
            Ok(result) => result,
            Err(payload) => {
                let detail = payload
                    .downcast_ref::<&str>()
                    .map(|s| s.to_string())
                    .or_else(|| payload.downcast_ref::<String>().cloned())
                    .unwrap_or_else(|| "unknown panic".to_string());
                Err(format!("The mixnet core hit an internal error: {detail}"))
            }
        }
    }

    #[no_mangle]
    pub extern "system" fn Java_app_dawny_wallet_core_net_NymNative_connect<'l>(
        mut env: JNIEnv<'l>,
        _class: JClass<'l>,
        timeout_ms: jint,
        identity: JString<'l>,
    ) -> jstring {
        init_logging();
        let timeout = Duration::from_millis(timeout_ms.max(1_000) as u64);
        let identity: String = match env.get_string(&identity) {
            Ok(s) => s.into(),
            Err(e) => {
                throw(&mut env, &e.to_string());
                return std::ptr::null_mut();
            }
        };
        match guarded(|| runtime().block_on(connect(timeout, &identity))) {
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
    pub extern "system" fn Java_app_dawny_wallet_core_net_NymNative_prewarm<'l>(
        mut env: JNIEnv<'l>,
        _class: JClass<'l>,
        urls: JObjectArray<'l>,
    ) {
        let list = (|| -> Result<Vec<String>, String> {
            let count = env.get_array_length(&urls).map_err(|e| e.to_string())?;
            let mut list = Vec::with_capacity(count as usize);
            for i in 0..count {
                let item = env.get_object_array_element(&urls, i).map_err(|e| e.to_string())?;
                list.push(env.get_string(&JString::from(item)).map_err(|e| e.to_string())?.into());
            }
            Ok(list)
        })();
        if let Ok(list) = list {
            let _ = guarded(|| {
                prewarm(list);
                Ok(())
            });
        }
    }

    #[no_mangle]
    pub extern "system" fn Java_app_dawny_wallet_core_net_NymNative_probe<'l>(
        _env: JNIEnv<'l>,
        _class: JClass<'l>,
        timeout_ms: jint,
    ) -> jboolean {
        let timeout = Duration::from_millis(timeout_ms.max(1_000) as u64);
        match guarded(|| Ok(runtime().block_on(probe(timeout)))) {
            Ok(true) => JNI_TRUE,
            _ => JNI_FALSE,
        }
    }

    /// Hands the app context to rustls-platform-verifier, which Nym's HTTP client uses to
    /// check certificates against Android's trust store. Must run before `connect`.
    #[no_mangle]
    pub extern "system" fn Java_app_dawny_wallet_core_net_NymNative_init<'l>(
        mut env: JNIEnv<'l>,
        _class: JClass<'l>,
        context: JObject<'l>,
    ) -> jboolean {
        init_logging();
        let raw_vm = match env.get_java_vm() {
            Ok(vm) => vm.get_java_vm_pointer(),
            Err(e) => {
                throw(&mut env, &format!("No Java VM: {e}"));
                return JNI_FALSE;
            }
        };
        // A separate local reference, owned by the jni 0.22 wrapper below.
        let raw_context = match env.new_local_ref(&context) {
            Ok(local) => local.into_raw(),
            Err(e) => {
                throw(&mut env, &format!("Couldn't reference the app context: {e}"));
                return JNI_FALSE;
            }
        };
        let result = guarded(|| {
            let vm = unsafe { jni022::JavaVM::from_raw(raw_vm as *mut jni022::sys::JavaVM) };
            vm.attach_current_thread(|env22: &mut jni022::Env| -> Result<(), jni022::errors::Error> {
                let context = unsafe {
                    jni022::objects::JObject::from_raw(env22, raw_context as jni022::sys::jobject)
                };
                #[cfg(target_os = "android")]
                return rustls_platform_verifier::android::init_with_env(env22, context);
                // Desktop builds (the benchmark) use the system verifier, which needs no setup.
                #[cfg(not(target_os = "android"))]
                {
                    let _ = context;
                    Ok(())
                }
            })
            .map_err(|e| format!("Couldn't set up certificate checks: {e}"))
        });
        match result {
            Ok(()) => JNI_TRUE,
            Err(e) => {
                tracing::error!("{e}");
                throw(&mut env, &e);
                JNI_FALSE
            }
        }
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
    pub extern "system" fn Java_app_dawny_wallet_core_net_NymNative_blockUdp<'l>(
        _env: JNIEnv<'l>,
        _class: JClass<'l>,
    ) -> jboolean {
        if crate::udp_block::install() {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }

    #[no_mangle]
    pub extern "system" fn Java_app_dawny_wallet_core_net_NymNative_udpBlocked<'l>(
        _env: JNIEnv<'l>,
        _class: JClass<'l>,
    ) -> jboolean {
        if crate::udp_block::refused() {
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
        identity: JString<'l>,
    ) -> jbyteArray {
        let inputs = (|| -> Result<(String, String, Vec<(String, String)>, Vec<u8>, String), String> {
            let identity: String = env.get_string(&identity).map_err(|e| e.to_string())?.into();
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
            Ok((method, url, pairs, bytes, identity))
        })();
        let (method, url, pairs, bytes, identity) = match inputs {
            Ok(v) => v,
            Err(e) => {
                throw(&mut env, &e);
                return std::ptr::null_mut();
            }
        };
        let timeout = Duration::from_millis(timeout_ms.max(1_000) as u64);
        let result = guarded(|| runtime().block_on(request(&method, &url, &pairs, bytes, timeout, &identity)));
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

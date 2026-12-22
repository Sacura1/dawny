//! Times page-like downloads through a fresh mixnet tunnel, to compare tunnel settings.
//! BENCH_GAP_MS=<ms>, BENCH_DROP_LATE=1, BENCH_SURBS=<n>, BENCH_ACK_MS=<ms> with
//! BENCH_ACK_EVERY=<segments>, BENCH_ROUNDS=<n>.

use std::time::{Duration, Instant};

const BIG: &str = "https://cdn.jsdelivr.net/npm/ethers@6.13.4/dist/ethers.umd.min.js";
const PAGE: &[&str] = &[
    "https://cdn.jsdelivr.net/npm/react@18.3.1/umd/react.production.min.js",
    "https://cdn.jsdelivr.net/npm/react-dom@18.3.1/umd/react-dom.production.min.js",
    "https://cdn.jsdelivr.net/npm/lodash@4.17.21/lodash.min.js",
    "https://cdn.jsdelivr.net/npm/bn.js@5.2.1/lib/bn.js",
    "https://cdnjs.cloudflare.com/ajax/libs/moment.js/2.30.1/moment.min.js",
    "https://cdnjs.cloudflare.com/ajax/libs/axios/1.7.7/axios.min.js",
    "https://cdnjs.cloudflare.com/ajax/libs/d3/7.9.0/d3.min.js",
    "https://cdnjs.cloudflare.com/ajax/libs/three.js/r128/three.min.js",
    "https://unpkg.com/vue@3.4.38/dist/vue.global.prod.js",
    "https://unpkg.com/preact@10.24.0/dist/preact.min.js",
    "https://unpkg.com/zustand@4.5.5/index.js",
    "https://cdn.jsdelivr.net/npm/chart.js@4.4.4/dist/chart.umd.min.js",
    "https://cdn.jsdelivr.net/npm/dayjs@1.11.13/dayjs.min.js",
    "https://cdn.jsdelivr.net/npm/bignumber.js@9.1.2/bignumber.min.js",
];

fn env_num(name: &str) -> Option<u64> {
    std::env::var(name).ok().and_then(|v| v.parse().ok())
}

async fn get(url: &str) -> Result<usize, String> {
    let headers = vec![
        ("accept-encoding".to_string(), "gzip, br".to_string()),
        ("cache-control".to_string(), "no-cache".to_string()),
    ];
    let r = dawny_nym::request("GET", url, &headers, Vec::new(), Duration::from_secs(120), "").await?;
    if r.status >= 400 {
        return Err(format!("HTTP {}", r.status));
    }
    Ok(r.body.len())
}

#[tokio::main(flavor = "multi_thread")]
async fn main() {
    let _ = tracing_subscriber::fmt()
        .with_ansi(false)
        .with_writer(std::io::stderr)
        .with_env_filter(tracing_subscriber::EnvFilter::from_default_env())
        .try_init();
    #[allow(deprecated)]
    let _ = rustls::crypto::ring::default_provider().install_default();
    if let Some(ms) = env_num("BENCH_GAP_MS") {
        dawny_nym::set_reorder_wait(Duration::from_millis(ms));
    }
    if std::env::var("BENCH_DROP_LATE").is_ok_and(|v| v == "1") {
        dawny_nym::set_deliver_late(false);
    }
    if let (Some(ms), Some(every)) = (env_num("BENCH_ACK_MS"), env_num("BENCH_ACK_EVERY")) {
        dawny_nym::set_ack_tuning(Duration::from_millis(ms), every as u32);
    }
    if std::env::var("BENCH_BUNDLE").is_ok_and(|v| v == "0") {
        nym_smolmix::set_bundling(false);
    }
    if let Some(n) = env_num("BENCH_SURBS") {
        dawny_nym::set_reply_surbs(n as u32);
    }
    let rounds = env_num("BENCH_ROUNDS").unwrap_or(2);
    println!(
        "config: bundle={:?} ack={:?}/{:?} gap_ms={:?} surbs={:?}",
        std::env::var("BENCH_BUNDLE").ok(),
        env_num("BENCH_ACK_MS"),
        env_num("BENCH_ACK_EVERY"),
        env_num("BENCH_GAP_MS"),
        env_num("BENCH_SURBS")
    );

    let t = Instant::now();
    match dawny_nym::connect(Duration::from_secs(150), "bench").await {
        Ok(_) => println!("connected in {:.1}s", t.elapsed().as_secs_f64()),
        Err(e) => {
            println!("connect failed: {e}");
            return;
        }
    }

    // BENCH_PROXY_SECS=<n>: serve the browser proxy for n seconds instead of downloading,
    // so a desktop Chromium can load real dApps through the tunnel.
    if let Some(secs) = env_num("BENCH_PROXY_SECS") {
        let port = dawny_nym::start_proxy().await.expect("proxy");
        println!("proxy port {port}");
        tokio::time::sleep(Duration::from_secs(secs)).await;
        dawny_nym::disconnect().await;
        return;
    }

    for round in 1..=rounds {
        let t = Instant::now();
        match get(BIG).await {
            Ok(n) => println!(
                "round {round} big: {} KB in {:.1}s = {:.0} KB/s",
                n / 1024,
                t.elapsed().as_secs_f64(),
                n as f64 / 1024.0 / t.elapsed().as_secs_f64()
            ),
            Err(e) => println!("round {round} big: failed after {:.1}s: {e}", t.elapsed().as_secs_f64()),
        }

        let t = Instant::now();
        let tasks: Vec<_> = PAGE
            .iter()
            .map(|u| {
                let started = Instant::now();
                tokio::spawn(async move { (get(u).await, started.elapsed().as_secs_f64()) })
            })
            .collect();
        let (mut bytes, mut failed) = (0usize, 0);
        let mut times = Vec::new();
        for task in tasks {
            match task.await {
                Ok((Ok(n), secs)) => {
                    bytes += n;
                    times.push(format!("{secs:.0}"));
                }
                _ => {
                    failed += 1;
                    times.push("x".into());
                }
            }
        }
        println!("  per file (s): {}", times.join(" "));
        println!(
            "round {round} page: {} files, {} KB in {:.1}s ({failed} failed)",
            PAGE.len(),
            bytes / 1024,
            t.elapsed().as_secs_f64()
        );
    }
    dawny_nym::disconnect().await;
    println!("total {:.1}s", t.elapsed().as_secs_f64());
}

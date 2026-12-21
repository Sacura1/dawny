//! Dawny patch: settings the app picks for its IP tunnel, set once before connecting.
//! Defaults match upstream nym-sdk 4.0.0. None of them touches the mixnet client's sending
//! schedule, cover traffic or mixing: those stay at Nym's defaults.

use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering};
use std::sync::Mutex;
use std::time::Duration;

static REPLY_SURBS: AtomicU32 = AtomicU32::new(10);
static GAP_WAIT_MS: AtomicU64 = AtomicU64::new(4_000);
static DELIVER_LATE: AtomicBool = AtomicBool::new(false);
static AVOID_EXITS: Mutex<Vec<String>> = Mutex::new(Vec::new());

/// Exit gateways (identity keys, base58) not to pick for the next tunnel, when others
/// are available.
pub fn set_avoid_exits(exits: Vec<String>) {
    if let Ok(mut list) = AVOID_EXITS.lock() {
        *list = exits;
    }
}

pub(crate) fn avoid_exits() -> Vec<String> {
    AVOID_EXITS.lock().map(|list| list.clone()).unwrap_or_default()
}

/// Reply SURBs attached to each message sent to the exit.
pub fn set_reply_surbs(n: u32) {
    REPLY_SURBS.store(n, Ordering::Relaxed);
}

/// How long a stream waits for a missing reply before skipping past it.
pub fn set_gap_wait(wait: Duration) {
    GAP_WAIT_MS.store(wait.as_millis() as u64, Ordering::Relaxed);
}

/// Hands messages that arrive after their gap was skipped to the reader instead of
/// dropping them. Only for streams read message by message (the IP tunnel), where each
/// message stands alone; a byte stream read with `AsyncRead` would be corrupted.
pub fn set_deliver_late(on: bool) {
    DELIVER_LATE.store(on, Ordering::Relaxed);
}

pub(crate) fn deliver_late() -> bool {
    DELIVER_LATE.load(Ordering::Relaxed)
}

pub(crate) fn reply_surbs() -> u32 {
    REPLY_SURBS.load(Ordering::Relaxed)
}

pub(crate) fn gap_wait() -> Duration {
    Duration::from_millis(GAP_WAIT_MS.load(Ordering::Relaxed))
}

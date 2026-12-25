// Copyright 2024-2026 - Nym Technologies SA <contact@nymtech.net>

use crate::error::SmolmixError;
use crate::outbox::Outbox;
use futures::channel::mpsc;
use futures::StreamExt;
use nym_ip_packet_requests::codec::MultiIpPacketCodec;
use nym_sdk::ipr_wrapper::IpMixStream;
use nym_sdk::Error as SdkError;
use std::time::Duration;
use tokio::sync::oneshot;
use tracing::{debug, error, info, trace, warn};

/// Delay before retrying a failed mixnet receive, so a transient error
/// cannot spin the event loop.
const RECEIVE_RETRY_DELAY: Duration = Duration::from_secs(1);

/// Dawny patch: outgoing IP packets are bundled into one mixnet message, as Nym's own VPN
/// client does, instead of one message each. Every message carries its own reply SURBs and
/// takes its own slots on the client's sending schedule, so sending each bare TCP ACK on
/// its own spent most of the upstream on ACKs and SURBs, and page loads with many
/// connections starved. The schedule, packet sizes and cover traffic are unchanged.
const BUNDLE_MAX: usize = nym_ip_packet_requests::codec::MAX_PACKET_SIZE;
/// How long a started bundle waits for more packets before it is sent.
const BUNDLE_WAIT: Duration = nym_ip_packet_requests::codec::BUFFER_TIMEOUT;

/// Dawny patch: how many of our packets may wait in the client's own queue, about half a
/// second of its sending rate. More stay in the [`Outbox`]; see there for why.
const CLIENT_QUEUE_MAX: usize = 24;
/// How often a full client queue is looked at again, and the least time between two
/// messages while packets wait: the client counts a message only after it was packed.
const QUEUE_RECHECK: Duration = Duration::from_millis(15);
/// How often a busy tunnel logs what it held back.
const STATS_EVERY: Duration = Duration::from_secs(10);

/// Asynchronous bridge between the smoltcp device and the Nym mixnet.
///
/// Runs as a background task, shuttling raw IP packets in both directions:
///
/// **Outgoing** (smoltcp → mixnet): receives packets from the device via channel,
/// bundles them with [`MultiIpPacketCodec`] (required by the IPR protocol), and
/// sends them through the mixnet.
///
/// **Incoming** (mixnet → smoltcp): polls the mixnet for packets and forwards
/// them to the device via channel for smoltcp consumption.
pub(crate) struct NymIprBridge {
    stream: IpMixStream,
    /// Receives outgoing packets from the device (smoltcp → bridge → mixnet).
    outgoing_rx: mpsc::UnboundedReceiver<Vec<u8>>,
    /// Sends incoming packets to the device (mixnet → bridge → smoltcp).
    ///
    /// Unbounded: backpressure is handled at the mixnet layer (IPR protocol),
    /// not here. If that changes, consider bounded channels with a drop policy.
    incoming_tx: mpsc::UnboundedSender<Vec<u8>>,
    shutdown_rx: oneshot::Receiver<()>,
}

/// Handle for signaling the bridge to shut down gracefully.
pub(crate) struct BridgeShutdownHandle {
    tx: Option<oneshot::Sender<()>>,
}

impl BridgeShutdownHandle {
    /// Signal the bridge to shut down gracefully.
    ///
    /// Sends a one-shot signal that breaks the bridge event loop. The bridge
    /// then calls `IpMixStream::disconnect()` before returning. Consumes
    /// `self`, so can only be called once.
    ///
    /// If the handle is dropped without calling `shutdown()`, the `Drop` impl
    /// sends the signal anyway.
    pub(crate) fn shutdown(mut self) {
        if let Some(tx) = self.tx.take() {
            let _ = tx.send(());
        }
    }
}

impl Drop for BridgeShutdownHandle {
    fn drop(&mut self) {
        if let Some(tx) = self.tx.take() {
            let _ = tx.send(());
        }
    }
}

impl NymIprBridge {
    /// Create a new bridge and its associated shutdown handle.
    ///
    /// Returns `(bridge, shutdown_handle)`.
    ///
    /// # Parameters
    /// - `stream`: the connected `IpMixStream` (owns the mixnet client)
    /// - `outgoing_rx`: receives raw IP packets from the smoltcp device
    /// - `incoming_tx`: sends raw IP packets to the smoltcp device
    pub(crate) fn new(
        stream: IpMixStream,
        outgoing_rx: mpsc::UnboundedReceiver<Vec<u8>>,
        incoming_tx: mpsc::UnboundedSender<Vec<u8>>,
    ) -> (Self, BridgeShutdownHandle) {
        let (shutdown_tx, shutdown_rx) = oneshot::channel();
        (
            Self {
                stream,
                outgoing_rx,
                incoming_tx,
                shutdown_rx,
            },
            BridgeShutdownHandle {
                tx: Some(shutdown_tx),
            },
        )
    }

    /// Runs the bridge event loop, then disconnects the mixnet client.
    ///
    /// Should be spawned via `tokio::spawn`. The loop exits when a shutdown
    /// signal is received or an unrecoverable error occurs; either way the
    /// disconnect below runs, so there is exactly one exit path.
    pub(crate) async fn run(mut self) -> Result<(), SmolmixError> {
        info!("Starting bridge");
        let result = self.event_loop().await;

        // disconnect() internally waits for all SDK tasks via TaskTracker.
        info!("Disconnecting from mixnet...");
        self.stream.disconnect().await;
        info!("Disconnected");
        result
    }

    /// Sends what waits in `outbox`, up to one message's worth, each packet in
    /// MultiIpPacketCodec framing, which the IPR unpacks.
    async fn send_bundle(&mut self, outbox: &mut Outbox, packets_sent: &mut u64) {
        let mut bundle: Vec<u8> = Vec::with_capacity(BUNDLE_MAX);
        let mut count = 0u64;
        loop {
            // The first packet always goes, whatever its size.
            let room = if count == 0 { usize::MAX } else { BUNDLE_MAX.saturating_sub(bundle.len() + 2) };
            let Some(packet) = outbox.pop(room) else { break };
            bundle.extend_from_slice(&MultiIpPacketCodec::bundle_one_packet(packet.into()));
            count += 1;
            if !crate::bridge::bundling() {
                break;
            }
        }
        if count == 0 {
            return;
        }
        trace!(len = bundle.len(), count, "Sending bundle to mixnet");
        if let Err(e) = self.stream.send_ip_packets(&bundle, !outbox.is_empty()).await {
            error!("Failed to send packet through mixnet: {e}");
        } else {
            *packets_sent += count;
            debug!(packets_sent = *packets_sent, "Packets sent");
        }
    }

    /// The select loop proper, split out of [`Self::run`] so an error can
    /// simply be returned instead of stashed in a flag for the disconnect
    /// code after the loop.
    ///
    /// # Cancel safety
    ///
    /// Every future raced here is cancel-safe. In particular
    /// `IpMixStream::handle_incoming()` has a single await point (a channel
    /// receive) and mutates no state before it resolves, so losing the race
    /// to another arm cannot drop a buffered packet. The pacing delay uses an
    /// absolute deadline, so a cancelled sleep waits to the same instant next
    /// iteration. It does not restart.
    async fn event_loop(&mut self) -> Result<(), SmolmixError> {
        let mut packets_sent: u64 = 0;
        let mut packets_received: u64 = 0;
        // A deadline set after a transient receive error. The delay is inside
        // the receive arm's own future, so it paces only the receive path:
        // outgoing packets and shutdown stay responsive in their arms while an
        // instantly-returning error cannot spin the loop. The deadline is
        // absolute, so outgoing traffic that cancels the sleep cannot push the
        // retry past RECEIVE_RETRY_DELAY.
        let mut retry_at: Option<tokio::time::Instant> = None;
        // Packets not handed to the client yet, and when to look at them next.
        let mut outbox = Outbox::default();
        let mut send_at = tokio::time::Instant::now();
        let mut stats_at = tokio::time::Instant::now() + STATS_EVERY;

        loop {
            if stats_at <= tokio::time::Instant::now() {
                stats_at = tokio::time::Instant::now() + STATS_EVERY;
                let stats = outbox.take_stats();
                if stats.longest > 20 || stats.repeats > 0 {
                    let (bytes, connections, most) = outbox.load();
                    info!(
                        "Held back: {} packets in, longest wait {}, {} repeats and {} old acks dropped, {} cleared; \
                         now {} waiting, {} KB on {} connections, {} KB on one; client queue {}, exit holds {} reply SURBs",
                        stats.packets, stats.longest, stats.repeats, stats.merged_acks, stats.cleared,
                        outbox.len(), bytes / 1024, connections, most / 1024,
                        self.stream.queued_packets(), self.stream.reply_surbs_left()
                    );
                }
            }
            tokio::select! {
                _ = &mut self.shutdown_rx => {
                    info!(packets_sent, packets_received, "Bridge received shutdown signal");
                    return Ok(());
                }

                // When the device drops its sender this arm yields `None`,
                // stops matching, and the bridge keeps relaying inbound
                // packets until told to shut down.
                Some(packet) = self.outgoing_rx.next() => {
                    let was_empty = outbox.is_empty();
                    outbox.push(packet);
                    // Take what is ready already, so a burst is seen as a whole.
                    #[allow(deprecated)]
                    while let Ok(Some(packet)) = self.outgoing_rx.try_next() {
                        outbox.push(packet);
                    }
                    if was_empty {
                        send_at = send_at.max(tokio::time::Instant::now() + BUNDLE_WAIT);
                    }
                }

                _ = tokio::time::sleep_until(send_at), if !outbox.is_empty() => {
                    if self.stream.queued_packets() < CLIENT_QUEUE_MAX {
                        self.send_bundle(&mut outbox, &mut packets_sent).await;
                    }
                    send_at = tokio::time::Instant::now() + QUEUE_RECHECK;
                }

                result = async {
                    if let Some(at) = retry_at {
                        tokio::time::sleep_until(at).await;
                    }
                    self.stream.handle_incoming().await
                } => {
                    retry_at = None;
                    match result {
                        Ok(packets) if !packets.is_empty() => {
                            trace!(count = packets.len(), "Received packets from mixnet");
                            for packet in packets {
                                if self.incoming_tx.unbounded_send(packet.to_vec()).is_err() {
                                    error!("Device channel closed");
                                    return Err(SmolmixError::ChannelClosed);
                                }
                                packets_received += 1;
                            }
                            debug!(packets_received, "Packets received");
                        }
                        Ok(_) => {} // empty batch, keep polling
                        Err(e @ (SdkError::IPRClientStreamClosed | SdkError::IprTunnelDisconnected)) => {
                            // The stream is gone and errors return instantly;
                            // retrying would busy-loop.
                            error!("Mixnet receive error, stopping bridge: {e}");
                            return Err(e.into());
                        }
                        Err(e) => {
                            warn!("Mixnet receive error: {e}");
                            retry_at = Some(tokio::time::Instant::now() + RECEIVE_RETRY_DELAY);
                        }
                    }
                }
            }
        }
    }
}

static BUNDLING: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(true);

/// Dawny patch: turns outgoing bundling off, for comparing the two in benchmarks.
pub fn set_bundling(on: bool) {
    BUNDLING.store(on, std::sync::atomic::Ordering::Relaxed);
}

pub(crate) fn bundling() -> bool {
    BUNDLING.load(std::sync::atomic::Ordering::Relaxed)
}

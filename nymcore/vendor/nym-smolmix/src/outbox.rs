//! Dawny patch: where outgoing IP packets wait while the mixnet client's own queue is full.
//!
//! The client sends at a constant rate, whatever is queued. A page that opens dozens of
//! connections can queue packets faster than that, and upstream passes them all straight on,
//! so the wait grew to 13 s: every answer came after its sender had given up, each side sent
//! its data again, and the repeats kept the queue full. Here packets are held back instead,
//! and while they wait:
//!
//! - data sent again replaces the copy that hasn't left yet, however it was cut up;
//! - only a connection's newest acknowledgement is kept;
//! - a reset clears what its connection still had queued;
//! - lookups, new connections and acknowledgements go first, then connections take turns.
//!
//! Nothing here changes the sending schedule, packet sizes or cover traffic.

use std::collections::VecDeque;

/// A connection: our port, the server's address and its port.
type Flow = (u16, [u8; 4], u16);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Kind {
    /// An acknowledgement with no data, and the number it acknowledges.
    Ack(u32),
    /// Data, or the start or end of a connection: sequence number, length and flags.
    Segment { seq: u32, len: usize, flags: u8 },
    /// Ends a connection at once.
    Reset,
    /// Anything that isn't TCP over IPv4.
    Other,
}

struct Waiting {
    packet: Vec<u8>,
    flow: Option<Flow>,
    kind: Kind,
}

impl Waiting {
    fn urgent(&self) -> bool {
        match self.kind {
            Kind::Segment { flags, .. } => flags & SYN != 0,
            _ => true,
        }
    }
}

/// What went through since the last [`Outbox::take_stats`].
#[derive(Debug, Default, Clone, Copy, PartialEq, Eq)]
pub struct Stats {
    pub packets: u64,
    /// Segments sent again while the first copy was still waiting.
    pub repeats: u64,
    /// Acknowledgements replaced by a newer one.
    pub merged_acks: u64,
    /// Packets of connections that were reset.
    pub cleared: u64,
    pub longest: usize,
}

#[derive(Default)]
pub struct Outbox {
    waiting: VecDeque<Waiting>,
    /// The connections that sent data last, oldest first.
    served: VecDeque<Flow>,
    stats: Stats,
}

const FIN: u8 = 0x01;
const SYN: u8 = 0x02;
const RST: u8 = 0x04;
/// Repeated acknowledgements tell a server that something was lost; it needs three.
const SAME_ACKS: usize = 3;
const SERVED_MAX: usize = 256;

impl Outbox {
    pub fn is_empty(&self) -> bool {
        self.waiting.is_empty()
    }

    pub fn len(&self) -> usize {
        self.waiting.len()
    }

    pub fn take_stats(&mut self) -> Stats {
        let stats = self.stats;
        self.stats = Stats { longest: self.waiting.len(), ..Stats::default() };
        stats
    }

    /// Bytes waiting in all, connections with data waiting, and the most one of them holds.
    pub fn load(&self) -> (usize, usize, usize) {
        let mut flows: std::collections::HashMap<Option<Flow>, usize> = Default::default();
        for w in self.waiting.iter().filter(|w| !w.urgent()) {
            *flows.entry(w.flow).or_default() += w.packet.len();
        }
        let all = self.waiting.iter().map(|w| w.packet.len()).sum();
        (all, flows.len(), flows.values().copied().max().unwrap_or(0))
    }

    pub fn push(&mut self, packet: Vec<u8>) {
        self.stats.packets += 1;
        let (flow, kind) = classify(&packet);
        match kind {
            Kind::Segment { .. } => {
                if let Some(old) = self.waiting.iter_mut().find(|w| w.flow == flow && w.kind == kind) {
                    old.packet = packet;
                    self.stats.repeats += 1;
                    return;
                }
                if self.waiting.iter().any(|w| w.flow == flow && covers(w.kind, kind)) {
                    self.stats.repeats += 1;
                    return;
                }
                // The new segment takes the place of the smaller ones it repeats.
                if let Some(at) = self.waiting.iter().position(|w| w.flow == flow && covers(kind, w.kind)) {
                    let before = self.waiting.len();
                    self.waiting.retain(|w| w.flow != flow || !covers(kind, w.kind));
                    self.stats.repeats += (before - self.waiting.len()) as u64;
                    self.waiting.insert(at, Waiting { packet, flow, kind });
                    return;
                }
            }
            Kind::Ack(number) => {
                let before = self.waiting.len();
                self.waiting.retain(|w| match w.kind {
                    // Sequence numbers wrap around, so compare the distance.
                    Kind::Ack(old) if w.flow == flow => (number.wrapping_sub(old) as i32) <= 0,
                    _ => true,
                });
                self.stats.merged_acks += (before - self.waiting.len()) as u64;
                let same = self.waiting.iter().filter(|w| w.flow == flow && w.kind == kind).count();
                if same >= SAME_ACKS {
                    self.stats.merged_acks += 1;
                    return;
                }
            }
            Kind::Reset => {
                let before = self.waiting.len();
                self.waiting.retain(|w| w.flow != flow);
                self.stats.cleared += (before - self.waiting.len()) as u64;
            }
            Kind::Other => {}
        }
        self.waiting.push_back(Waiting { packet, flow, kind });
        self.stats.longest = self.stats.longest.max(self.waiting.len());
    }

    /// The next packet to send, if it is at most `room` bytes. A connection's own data
    /// always leaves in order.
    pub fn pop(&mut self, room: usize) -> Option<Vec<u8>> {
        let next = self.next()?;
        if self.waiting[next].packet.len() > room {
            return None;
        }
        let sent = self.waiting.remove(next)?;
        if let (Kind::Segment { .. }, Some(flow)) = (sent.kind, sent.flow) {
            self.served.retain(|f| *f != flow);
            self.served.push_back(flow);
            if self.served.len() > SERVED_MAX {
                self.served.pop_front();
            }
        }
        Some(sent.packet)
    }

    fn next(&self) -> Option<usize> {
        if let Some(urgent) = self.waiting.iter().position(Waiting::urgent) {
            return Some(urgent);
        }
        // Data: the connection that has waited longest since its last turn.
        let mut best: Option<(usize, usize)> = None;
        for (at, w) in self.waiting.iter().enumerate() {
            let turn = w.flow.and_then(|flow| self.served.iter().position(|f| *f == flow)).map_or(0, |i| i + 1);
            if best.map_or(true, |(least, _)| turn < least) {
                best = Some((turn, at));
            }
        }
        best.map(|(_, at)| at)
    }
}

/// Whether segment `a` carries everything `b` does. Sequence numbers wrap around, so this
/// goes by their distance.
fn covers(a: Kind, b: Kind) -> bool {
    let (Kind::Segment { seq: a_seq, len: a_len, flags: a_flags }, Kind::Segment { seq: b_seq, len: b_len, flags: b_flags }) = (a, b) else {
        return false;
    };
    let offset = b_seq.wrapping_sub(a_seq) as i32;
    if a_len == 0 || b_len == 0 || (a_flags | b_flags) & SYN != 0 || offset < 0 {
        return false;
    }
    let (a_end, b_end) = (a_len, offset as usize + b_len);
    // The end-of-connection flag sits at the end of a segment's data.
    b_end <= a_end && (b_flags & FIN == 0 || (a_flags & FIN != 0 && a_end == b_end))
}

fn classify(packet: &[u8]) -> (Option<Flow>, Kind) {
    parse(packet).unwrap_or((None, Kind::Other))
}

fn parse(p: &[u8]) -> Option<(Option<Flow>, Kind)> {
    const TCP: u8 = 6;
    if p.len() < 20 || p[0] >> 4 != 4 || p[9] != TCP {
        return None;
    }
    let ip_header = (p[0] & 0x0f) as usize * 4;
    let total = (u16::from_be_bytes([p[2], p[3]]) as usize).min(p.len());
    let tcp = p.get(ip_header..total)?;
    if tcp.len() < 20 {
        return None;
    }
    let u16_at = |i: usize| u16::from_be_bytes([tcp[i], tcp[i + 1]]);
    let u32_at = |i: usize| u32::from_be_bytes([tcp[i], tcp[i + 1], tcp[i + 2], tcp[i + 3]]);
    let len = tcp.len().checked_sub((tcp[12] >> 4) as usize * 4)?;
    let flags = tcp[13] & (FIN | SYN | RST);
    let flow = (u16_at(0), [p[16], p[17], p[18], p[19]], u16_at(2));
    let kind = if flags & RST != 0 {
        Kind::Reset
    } else if len == 0 && flags == 0 {
        Kind::Ack(u32_at(8))
    } else {
        Kind::Segment { seq: u32_at(4), len, flags }
    };
    Some((Some(flow), kind))
}

#[cfg(test)]
mod tests {
    use super::*;

    const ALL: usize = 1500;

    fn tcp(port: u16, seq: u32, ack: u32, flags: u8, data: usize) -> Vec<u8> {
        let total = 40 + data;
        let mut p = vec![0u8; total];
        p[0] = 0x45;
        p[2..4].copy_from_slice(&(total as u16).to_be_bytes());
        p[9] = 6;
        p[16..20].copy_from_slice(&[1, 2, 3, 4]);
        p[20..22].copy_from_slice(&port.to_be_bytes());
        p[22..24].copy_from_slice(&443u16.to_be_bytes());
        p[24..28].copy_from_slice(&seq.to_be_bytes());
        p[28..32].copy_from_slice(&ack.to_be_bytes());
        p[32] = 5 << 4;
        p[33] = flags | 0x10;
        p
    }

    fn udp() -> Vec<u8> {
        let mut p = vec![0u8; 60];
        p[0] = 0x45;
        p[9] = 17;
        p
    }

    fn drain(outbox: &mut Outbox) -> Vec<Vec<u8>> {
        std::iter::from_fn(|| outbox.pop(ALL)).collect()
    }

    #[test]
    fn a_segment_sent_again_replaces_the_waiting_copy() {
        let mut o = Outbox::default();
        o.push(tcp(1, 100, 5, 0, 500));
        o.push(tcp(1, 600, 5, 0, 500));
        o.push(tcp(1, 100, 9, 0, 500));
        assert_eq!(drain(&mut o), vec![tcp(1, 100, 9, 0, 500), tcp(1, 600, 5, 0, 500)]);
        assert_eq!(o.take_stats().repeats, 1);
    }

    #[test]
    fn data_sent_again_in_other_pieces_is_recognised() {
        let mut o = Outbox::default();
        // Three small pieces, then the same bytes and more in one.
        o.push(tcp(1, u32::MAX - 49, 5, 0, 50));
        o.push(tcp(1, 0, 5, 0, 60));
        o.push(tcp(1, 60, 5, 0, 40));
        o.push(tcp(1, 100, 5, 0, 200));
        o.push(tcp(1, u32::MAX - 49, 6, 0, 150));
        // Part of what already waits.
        o.push(tcp(1, 150, 6, 0, 50));
        assert_eq!(drain(&mut o), vec![tcp(1, u32::MAX - 49, 6, 0, 150), tcp(1, 100, 5, 0, 200)]);
        assert_eq!(o.take_stats().repeats, 4);
    }

    #[test]
    fn new_data_other_connections_and_endings_are_kept() {
        let mut o = Outbox::default();
        o.push(tcp(1, 100, 5, 0, 500));
        o.push(tcp(1, 400, 5, 0, 500));
        o.push(tcp(2, 100, 5, 0, 500));
        o.push(tcp(1, 700, 5, FIN, 200));
        // Without the ending, this must not replace the segment that has it.
        o.push(tcp(1, 700, 5, 0, 900));
        assert_eq!(drain(&mut o).len(), 5);
    }

    #[test]
    fn only_the_newest_acknowledgement_waits_even_when_numbers_wrap() {
        let mut o = Outbox::default();
        o.push(tcp(1, 1, u32::MAX - 10, 0, 0));
        o.push(tcp(2, 1, 7, 0, 0));
        o.push(tcp(1, 1, 20, 0, 0));
        assert_eq!(drain(&mut o), vec![tcp(2, 1, 7, 0, 0), tcp(1, 1, 20, 0, 0)]);
    }

    #[test]
    fn three_equal_acknowledgements_still_report_a_loss() {
        let mut o = Outbox::default();
        (0..6).for_each(|_| o.push(tcp(1, 1, 50, 0, 0)));
        assert_eq!(drain(&mut o).len(), 3);
        assert_eq!(o.take_stats().merged_acks, 3);
    }

    #[test]
    fn a_reset_clears_its_own_connection_only() {
        let mut o = Outbox::default();
        o.push(tcp(1, 100, 5, 0, 500));
        o.push(tcp(2, 100, 5, 0, 500));
        o.push(tcp(1, 600, 5, RST, 0));
        assert_eq!(drain(&mut o), vec![tcp(1, 600, 5, RST, 0), tcp(2, 100, 5, 0, 500)]);
        assert_eq!(o.take_stats().cleared, 1);
    }

    #[test]
    fn lookups_and_new_connections_go_before_data() {
        let mut o = Outbox::default();
        o.push(tcp(1, 100, 5, 0, 1000));
        o.push(udp());
        o.push(tcp(2, 1, 0, SYN, 0));
        assert_eq!(drain(&mut o), vec![udp(), tcp(2, 1, 0, SYN, 0), tcp(1, 100, 5, 0, 1000)]);
    }

    #[test]
    fn connections_take_turns_and_each_stays_in_order() {
        let mut o = Outbox::default();
        for seq in [0u32, 100, 200] {
            o.push(tcp(1, seq, 5, 0, 100));
        }
        o.push(tcp(2, 0, 5, 0, 100));
        o.push(tcp(2, 100, 5, FIN, 100));
        assert_eq!(
            drain(&mut o),
            vec![
                tcp(1, 0, 5, 0, 100),
                tcp(2, 0, 5, 0, 100),
                tcp(1, 100, 5, 0, 100),
                tcp(2, 100, 5, FIN, 100),
                tcp(1, 200, 5, 0, 100),
            ]
        );
    }

    #[test]
    fn a_packet_that_does_not_fit_keeps_its_place() {
        let mut o = Outbox::default();
        o.push(tcp(1, 0, 5, 0, 1000));
        assert_eq!(o.pop(500), None);
        assert_eq!(o.pop(1040), Some(tcp(1, 0, 5, 0, 1000)));
        assert!(o.is_empty());
    }

    #[test]
    fn broken_packets_are_passed_on_unchanged() {
        let mut o = Outbox::default();
        let mut short = tcp(1, 0, 5, 0, 100);
        short.truncate(30);
        let odd = vec![0x45, 1, 2];
        o.push(short.clone());
        o.push(odd.clone());
        assert_eq!(drain(&mut o), vec![short, odd]);
    }
}

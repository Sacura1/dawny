#!/usr/bin/env python3
"""Sorts a recording of everything one Android app sent by where it went.

Recorded as root, for the app's user id, so it holds the app's packets and no others:

    iptables -I OUTPUT -m owner --uid-owner $APP_UID -j NFLOG --nflog-group 30
    ip6tables -I OUTPUT -m owner --uid-owner $APP_UID -j NFLOG --nflog-group 30
    tcpdump -i nflog:30 -w app.pcap

Nym's public list of nodes says which addresses belong to the mixnet:

    curl -o nodes.json 'https://validator.nymtech.net/api/v1/nym-nodes/described?page=0'

    python analyze_capture.py app.pcap nodes.json

A few nodes also answer on an address the list leaves out. Give such a node's host name as a
further argument: it counts only if the list has that name, and the name leads to the address.

Add --json for the same counts as JSON.

Prints host names and counts, never the phone's address.
"""
import collections
import json
import socket
import struct
import sys
import urllib.request

# How the app finds Nym before the mixnet is up.
NYM_DIRECTORY = (
    "validator.nymtech.net",
    # Mirrors of it, from Nym's own settings (nym-network-defaults, src/mainnet.rs).
    "cdn1.media-platform.net", "nym-frontdoor.global.ssl.fastly.net", "nym-frontdoor.vercel.app",
)
NAME_SERVICES = {
    "1.1.1.1", "1.0.0.1", "8.8.8.8", "8.8.4.4", "9.9.9.9", "149.112.112.112", "9.9.9.10", "149.112.112.10",
    "2606:4700:4700::1111", "2606:4700:4700::1001", "2001:4860:4860::8888", "2001:4860:4860::8844",
    "2620:fe::fe", "2620:fe::9", "2620:fe::10", "2620:fe::fe:10",
}
NAME_SERVICE_HOSTS = ("cloudflare-dns.com", "dns.google", "dns.quad9.net")


def packets(path):
    """IP packets from a pcap of an nflog interface."""
    data = open(path, "rb").read()
    end = "<" if data[:4] in (b"\xd4\xc3\xb2\xa1", b"\x4d\x3c\xb2\xa1") else ">"
    if struct.unpack(end + "I", data[20:24])[0] & 0xFFFF != 239:
        sys.exit("Not an nflog recording")
    at = 24
    while at + 16 <= len(data):
        length = struct.unpack(end + "I", data[at + 8:at + 12])[0]
        record = data[at + 16:at + 16 + length]
        at += 16 + length
        field = 4
        while field + 4 <= len(record):
            size, kind = struct.unpack("<HH", record[field:field + 4])
            if size < 4:
                break
            if kind & 0x7FFF == 9:
                yield record[field + 4:field + size]
            field += (size + 3) & ~3


def parse(packet):
    """(protocol, source port, destination, destination port, payload), or None."""
    version = packet[0] >> 4 if packet else 0
    if version == 4 and len(packet) >= 20:
        protocol, dst, rest = packet[9], socket.inet_ntop(socket.AF_INET, packet[16:20]), packet[(packet[0] & 15) * 4:]
    elif version == 6 and len(packet) >= 40:
        protocol, dst, rest = packet[6], socket.inet_ntop(socket.AF_INET6, packet[24:40]), packet[40:]
    else:
        return None
    if protocol == 6 and len(rest) >= 20:
        sport, dport = struct.unpack(">HH", rest[:4])
        return "TCP", sport, dst, dport, rest[(rest[12] >> 4) * 4:]
    if protocol == 17 and len(rest) >= 8:
        sport, dport = struct.unpack(">HH", rest[:4])
        return "UDP", sport, dst, dport, rest[8:]
    return "protocol %d" % protocol, 0, dst, 0, b""


def server_name(payload):
    """The host a TLS connection asks for, if this payload starts one."""
    try:
        if payload[0] != 22 or payload[5] != 1:
            return None
        at = 43 + 1 + payload[43]
        at += 2 + struct.unpack(">H", payload[at:at + 2])[0]
        at += 1 + payload[at]
        stop = at + 2 + struct.unpack(">H", payload[at:at + 2])[0]
        at += 2
        while at + 4 <= stop:
            kind, size = struct.unpack(">HH", payload[at:at + 4])
            if kind == 0:
                return payload[at + 9:at + 4 + size].decode("ascii", "replace")
            at += 4 + size
    except (IndexError, struct.error):
        pass
    return None


def addresses(name):
    for kind in ("A", "AAAA"):
        url = f"https://cloudflare-dns.com/dns-query?name={name}&type={kind}"
        with urllib.request.urlopen(urllib.request.Request(url, headers={"Accept": "application/dns-json"})) as answer:
            yield from (a["data"] for a in json.load(answer).get("Answer", []) if a["type"] in (1, 28))


def main(recording, nodes, names, as_json=False):
    mixnet, listed = set(), set()
    for node in json.load(open(nodes, encoding="utf8"))["data"]:
        host = node["description"]["host_information"]
        mixnet.update(host["ip_address"])
        listed.add(host["hostname"])
    for name in names:
        if name not in listed:
            sys.exit(f"{name} is not on Nym's list")
        mixnet.update(addresses(name))

    flows, known = {}, {}
    for raw in packets(recording):
        packet = parse(raw)
        if packet is None or packet[2] in ("127.0.0.1", "::1"):
            continue  # The app talking to itself: its browser to its own proxy.
        protocol, sport, dst, dport, payload = packet
        flow = flows.setdefault((protocol, sport, dst, dport), {"packets": 0, "bytes": 0, "name": None})
        flow["packets"] += 1
        flow["bytes"] += len(raw)
        flow["name"] = flow["name"] or server_name(payload)
        if flow["name"]:
            known[dst] = flow["name"]

    totals = collections.defaultdict(lambda: [0, 0, 0, collections.Counter()])
    for (protocol, _, dst, dport), flow in flows.items():
        # A connection already open when the recording began didn't give its name; others to
        # the same address did.
        name = flow["name"] or known.get(dst, "")
        if dst in mixnet:
            kind = "Nym nodes"
        elif name in NYM_DIRECTORY:
            kind = "Nym's directory"
        elif dst in NAME_SERVICES or name in NAME_SERVICE_HOSTS:
            kind = "Name services, encrypted" if dport in (443, 853) else "Name lookups in the clear"
        elif dport == 53:
            kind = "Name lookups in the clear"
        else:
            kind = "OTHER"
        total = totals[kind]
        total[0] += 1
        total[1] += flow["packets"]
        total[2] += flow["bytes"]
        # A node's address says nothing about the phone, but its name isn't useful either.
        total[3][(name or f"{protocol} {dst}") + f":{dport}" if kind != "Nym nodes" else f"port {dport}"] += 1

    others = totals["OTHER"][0] if "OTHER" in totals else 0
    clear = totals["Name lookups in the clear"][0] if "Name lookups in the clear" in totals else 0
    if as_json:
        print(json.dumps({
            "destinations": {
                kind: {"connections": count, "packets": sent, "kilobytes": round(size / 1024, 1), "hosts": dict(where.most_common())}
                for kind, (count, sent, size, where) in sorted(totals.items(), key=lambda item: -item[1][2])
            },
            "outsideTheMixnet": others + clear,
        }, indent=2))
        return
    print(f"{'Destination':<28}{'connections':>12}{'packets':>10}{'KB sent':>10}")
    for kind, (count, sent, size, where) in sorted(totals.items(), key=lambda item: -item[1][2]):
        print(f"{kind:<28}{count:>12}{sent:>10}{size / 1024:>10.1f}")
        for host, n in where.most_common(12):
            print(f"    {host} x{n}")
    print("\nOutside the mixnet and not part of reaching it:", others + clear)


if __name__ == "__main__":
    given = [a for a in sys.argv[1:] if a != "--json"]
    if len(given) < 2:
        sys.exit(__doc__)
    main(given[0], given[1], given[2:], as_json="--json" in sys.argv)

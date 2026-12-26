# Traffic recorded from outside the app

Dawny's log shows what Dawny knows it sent. These recordings show what Android says it sent: every packet from the app's user id, whichever part of the app made it and on any network interface.

They were made on 25 December 2026 with a test build of 0.2.7 on an Android 14 emulator, where root access makes this possible.

## How

The phone's firewall copied each packet the app sent to a recorder:

```sh
iptables -I OUTPUT -m owner --uid-owner $APP_UID -j NFLOG --nflog-group 30
ip6tables -I OUTPUT -m owner --uid-owner $APP_UID -j NFLOG --nflog-group 30
tcpdump -i nflog:30 -w app.pcap
```

The rule picks packets by Dawny's own user id. Something another app sends because of Dawny, such as Google Play services, wouldn't be in these three recordings.

[`analyze_capture.py`](analyze_capture.py) then sorted them by destination, using Nym's public list of its nodes and the server name each connection asked for. Traffic that stays on the phone, between the browser and Dawny's own proxy, is left out.

- **Nym nodes** carry everything the app does.
- **Nym's directory** is where the app gets the list of nodes. The host names other than `validator.nymtech.net` are mirrors of it, set in Nym's own code.
- **Name services** are used to find Nym's directory and nodes. The lookups are encrypted. The leak test's own direct request to `cloudflare-dns.com` is counted here too.

The same counts are in [`recordings.json`](recordings.json). The recordings themselves aren't published, because they contain the address of the network they were made on.

## 1. Everyday use

Opening the app, connecting, balances, prices, a price chart, a website in the browser, a question to the agent, and adding and switching to a second wallet. About 9 minutes. The agent's answer didn't arrive before the recording ended.

```
Destination                  connections   packets   KB sent
Nym nodes                              6     24851   32613.1
    port 9001 x6
Nym's directory                       22      1719      84.4
    validator.nymtech.net:443 x16
    cdn1.media-platform.net:443 x3
    nym-frontdoor.global.ssl.fastly.net:443 x3
Name services, encrypted              24       239      25.2
    dns.quad9.net:853 x8
    cloudflare-dns.com:443 x8
    dns.quad9.net:443 x4
    cloudflare-dns.com:853 x4

Outside the mixnet and not part of reaching it: 0
```

## 2. With Nym blocked

The firewall dropped everything sent to any of Nym's 884 nodes, while the rest of the internet still worked. The recording began a few seconds before the block. The balance was refreshed, a coin's page opened, and a website opened in the browser. Dawny showed "Waiting for the mixnet" and kept trying to reconnect. When the block was lifted it did, by itself.

```
Destination                  connections   packets   KB sent
Nym nodes                              5       396     628.6
    port 9001 x5
Nym's directory                        2      1214      50.8
    validator.nymtech.net:443 x2
Name services, encrypted              12        76       8.2
    TCP 1.1.1.1:853 x6
    dns.quad9.net:443 x4
    TCP 9.9.9.9:443 x2

Outside the mixnet and not part of reaching it: 0
```

## 3. A check on the recorder

The leak test makes direct requests on purpose, after asking. If the recorder missed direct traffic, it would miss these. It caught them.

```
Destination                  connections   packets   KB sent
Nym nodes                             13      5636    7694.2
    port 9001 x10
    port 9000 x3
Nym's directory                        8      1261      59.9
    validator.nymtech.net:443 x8
Name services, encrypted              12       101       8.8
    cloudflare-dns.com:443 x4
    TCP 149.112.112.112:853 x2
    TCP 9.9.9.9:853 x2
    TCP 149.112.112.112:443 x2
    TCP 1.1.1.1:443 x1
    TCP 9.9.9.9:443 x1
OTHER                                  1        13       1.2
    checkip.amazonaws.com:443 x1

Outside the mixnet and not part of reaching it: 1
```

`nym-exit.ch-8.spectredao.net` is a node on Nym's list that also answers on an address the list leaves out, so its name was given to the script.

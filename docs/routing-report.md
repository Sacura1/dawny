# Routing report

What Dawny sends, which way it goes, and how to check it yourself. The measurements are from a Samsung Galaxy S9 (Android 10) on Wi-Fi, running version 0.2.7 on 24 December 2026.

You can make your own: open the **Privacy** tab, run the leak test and the speed comparison, then tap the share icon.

## Every kind of request

| Request | Goes to | Route |
|---|---|---|
| Balances, fees and history | BNB Smart Chain and opBNB nodes | Mixnet |
| Sending a transaction | BNB Smart Chain and opBNB nodes | Mixnet |
| Prices and charts | CoinGecko, Binance market data | Mixnet |
| Token logos | GitHub | Mixnet |
| Agent messages | Dawny's agent service | Mixnet |
| Websites in the browser | The site and whatever it loads | Mixnet |
| Looking up website addresses | Public name services | Mixnet |
| Connecting to Nym | Entry gateway, Nym's directory, encrypted name lookups | Direct |
| Leak test and speed comparison | Cloudflare, BNB Chain nodes, CoinGecko, GitHub | Both, to compare |

### Why some requests are direct

- **Connecting to Nym.** The phone has to reach the mixnet before it can use it. The entry gateway and Nym's directory see the phone's address, but not what it asks for or from whom.
- **The two tests.** Comparing with a direct connection takes a direct request. They only run when you tap the button, ask for public data, and never mention a wallet.
- **When you allow it.** If the mixnet is down, you can choose to go direct for up to 10 minutes. Dawny never does this by itself, and it ends as soon as the mixnet is back.

## The address a website sees

Both requests went to the same Cloudflare page, which replies with the address it was contacted from.

| | Address seen |
|---|---|
| Without the mixnet | The phone's own address (left out here) |
| Through the mixnet | 217.60.194.67, the Nym exit |

## What stops a request going around the mixnet

- **One way out.** All of the wallet's requests go through a single class, `NetworkClient`. If the mixnet isn't connected, it holds the request or refuses it.
- **No UDP for the app.** WebRTC in a web page ignores the browser's proxy and would show the site your real address. Dawny has Android refuse these connections for the whole app ([`udp_block.rs`](../nymcore/src/udp_block.rs)).
- **No name lookups by the phone.** A page can ask the phone to look up another site's address, which your carrier would see. Dawny turns those lookups off ([`SystemLookups.kt`](../app/src/main/java/app/dawny/wallet/core/net/SystemLookups.kt)). They are only on during a test's direct request, or while you have allowed direct connections. Pages are paused during the tests.
- **One wallet per route.** The Nym core refuses a request for any wallet other than the one the route belongs to.
- **A record of everything.** The Privacy tab lists the wallet's requests and the sites each page contacts, with the route each one took.

The leak test checks these on your phone. All 8 checks passed in this run.

### Trying to break it

A test page tried to get around the mixnet, first without the block that stops each attempt and then with it. These ran on test builds just before 0.2.7.

| Attempt | Without the block | With it |
|---|---|---|
| WebRTC, from the page | Real address found | Nothing found |
| WebRTC, from a hidden frame | Real address found | Nothing found |
| Making the phone look up a name | Seen on the network | Not seen |

With the UDP block on, the page also tried WebRTC over TCP, WebTransport, WebSocket, preloading, images, `fetch` and video, aimed at a computer on the same Wi-Fi. The phone could reach that computer directly, but none of the page's attempts did.

The name lookup test ran on an Android 14 emulator, where all network traffic can be recorded. The others ran on the phone.

## Speed

Each request was sent three times each way. The table shows the middle result, with all three in brackets, in milliseconds. The first is usually slower because it opens a new connection.

| Request | Through the mixnet | Direct |
|---|---|---|
| BNB Smart Chain fee | **888** (3172, 888, 748) | **415** (2267, 398, 415) |
| BNB price | **1169** (7639, 769, 1169) | **199** (882, 199, 186) |
| Token logo | **1362** (4801, 1067, 1362) | **253** (803, 253, 232) |
| opBNB fee | **1181** (3618, 1181, 990) | No answer |

The direct opBNB request failed because the Wi-Fi's own name service couldn't find the address at the time. In a run 20 minutes earlier it took **976** (6203, 915, 976) through the mixnet and **465** (2387, 465, 451) direct.

## What a site can still see

The mixnet hides where a request comes from, not what is in it. A blockchain node still sees the wallet address you ask about, a site still sees what you do on it, and transactions are public on BNB Chain.

# Routing report

What Dawny sends, which way it goes, and how to check it yourself. The measurements are from a Samsung Galaxy S9 (Android 10) on Wi-Fi, running version 0.2.7 on 25 December 2026, unless a section says otherwise.

| Result | Device | Build |
|---|---|---|
| Leak test, wallet routes, speed | Galaxy S9, Android 10 | Test build of 0.2.7 |
| Transactions | Galaxy S9, Android 10 | Test builds of 0.2.7 |
| Web page attempts 1 and 2 | Galaxy S9, Android 10 | Test builds, see the notes there |
| Heavy websites | Galaxy S9, Android 10 | Test builds of 0.2.7 |
| Web page attempt 3 | Android 14 emulator | Test build, see the notes there |
| Packet recordings | Android 14 emulator | Test build of 0.2.7 |
| Google's scam-site check | Android 14 emulator | Test build, [`9d50778`](https://github.com/Sacura1/dawny/commit/9d50778) |
| Stress test (attempt 4) | The code, on a computer | [`9a65ca5`](https://github.com/Sacura1/dawny/commit/9a65ca5) |

The commit is shown where it was recorded.

You can make your own: open the **Privacy** tab, run the leak test and the speed comparison, then tap the share icon. It comes as text or as JSON.

## Every kind of request

| Request | Goes to | Route |
|---|---|---|
| Balances, fees and history on BNB Smart Chain | `bsc-dataseed.bnbchain.org`, or if it doesn't answer `bsc-dataseed1.defibit.io`, `bsc-dataseed1.ninicoin.io` | Mixnet |
| Balances, fees and history on opBNB | `opbnb-mainnet-rpc.bnbchain.org`, or if it doesn't answer `opbnb-rpc.publicnode.com` | Mixnet |
| Sending a transaction | The same nodes | Mixnet |
| Prices | `api.coingecko.com` | Mixnet |
| Price charts | `data-api.binance.vision`, `api.coingecko.com` | Mixnet |
| Token logos | `raw.githubusercontent.com` | Mixnet |
| Agent messages | Dawny's agent service on Cloudflare | Mixnet |
| Websites in the browser | The site and whatever it loads | Mixnet |
| Looking up website addresses | Public name services | Mixnet |
| Connecting to Nym | Entry gateway, Nym's directory, encrypted name lookups | Direct |
| Leak test | `cloudflare-dns.com`, `checkip.amazonaws.com` | Both, to compare |
| Leak test, looking up the exit | Nym's directory of nodes | Mixnet |
| Speed comparison | BNB Chain nodes, `api.coingecko.com`, `raw.githubusercontent.com` | Both, to compare |

### Why some requests are direct

- **Connecting to Nym.** The phone has to reach the mixnet before it can use it. The entry gateway and Nym's directory see the phone's address, but not what it asks for or from whom.
- **The two tests.** Comparing with a direct connection takes a direct request. They ask for public data and never mention a wallet. Dawny says what they show and asks you before each one.

## The address a website sees

Two services run by different companies were each asked which address they were contacted from, once directly and once through the mixnet.

| Asked | Without the mixnet | Through the mixnet |
|---|---|---|
| Cloudflare | The phone's own address (left out here) | 157.173.36.4, Portugal |
| Amazon | The phone's own address | 157.173.36.4 |

A different address alone could belong to any proxy. This one belongs to the Nym network: [Nym's public directory](https://mainnet-node-status-api.nymtech.cc/v2/gateways/22g32g1dJX6Cxof8KTns9zNmSXKU2NQYaPYLvEun1ABN) lists it as the address of the exit Dawny was using. The leak test makes this check itself, through the mixnet.

## Each wallet has its own route

The leak test ran on two wallets in the same app, from the same phone.

| | Exit | Address websites saw |
|---|---|---|
| Wallet 1 | [`22g32g1d…Eun1ABN`](https://mainnet-node-status-api.nymtech.cc/v2/gateways/22g32g1dJX6Cxof8KTns9zNmSXKU2NQYaPYLvEun1ABN) | 157.173.36.4, Portugal |
| Wallet 2 | [`5xJ7ZgHG…R9e6m4q`](https://mainnet-node-status-api.nymtech.cc/v2/gateways/5xJ7ZgHGnbwZX9VFMVjcK2j99374wEJfUgevZR9e6m4q) | 91.226.227.36, Netherlands |

Both times, the test also made a request for a different wallet on the open route. It was refused before anything was sent.

## What stops a request going around the mixnet

- **One way out.** All of the wallet's requests go through a single class, `NetworkClient`. If the mixnet isn't connected, it holds the request or refuses it. [Tests](../app/src/test/java/app/dawny/wallet/FailClosedTest.kt) send 40,000 requests while the connection is cut and restored over and over, and check that none goes direct.
- **No UDP for the app.** WebRTC in a web page ignores the browser's proxy and would show the site your real address. Dawny has Android refuse these connections for the whole app ([`udp_block.rs`](../nymcore/src/udp_block.rs)).
- **No name lookups by the phone.** A page can ask the phone to look up another site's address, which your carrier would see. Dawny turns those lookups off ([`SystemLookups.kt`](../app/src/main/java/app/dawny/wallet/core/net/SystemLookups.kt)). They are only on during a test's direct request. Pages are paused during the tests.
- **No scam-site check by Google.** Android's browser can warn about known scam sites. To do that, Google Play services checks suspicious pages with Google, outside the mixnet, and Google sees the phone's real address. Dawny turns this off, along with the browser's usage statistics. [How it was recorded](evidence/README.md#4-googles-scam-site-check).
- **One wallet per route.** The Nym core refuses a request for any wallet other than the one the route belongs to.
- **A record of everything.** The Privacy tab lists the wallet's requests and the sites each page contacts, with the route each one took.

The leak test checks these on your phone. All 9 checks passed on both wallets.

### Trying to break it

| | Attempt | Result |
|---|---|---|
| 1 | WebRTC, from a page | Real address not found |
| 2 | WebRTC, from a hidden frame in a page | Real address not found |
| 3 | A page making the phone look up a name | Nothing seen on the network |
| 4 | Sending 40,000 requests while the mixnet connection keeps dropping | None went direct |
| 5 | Asking for one wallet on another wallet's route | Refused |
| 6 | Blocking every Nym node while the rest of the internet works | Nothing sent anywhere else |

- **1 and 2** ran on the phone. The page also tried WebRTC over TCP, WebTransport, WebSocket, preloading, images, `fetch` and video, aimed at a computer on the same Wi-Fi. The phone could reach that computer directly, but none of the page's attempts did. With the protection switched off in a test build, the same page does find the address, so the test would catch a leak.
- **3** ran on an Android 14 emulator, where all network traffic can be recorded. Without the block, the lookup was seen on the network.
- **4** is a stress test of the code, not of a phone. The route, the wallet and the connection are read together, once per request, so a connection that drops halfway can't change where a request goes.
- **5** is refused twice: by the app, and by the Nym core behind it.
- **6** is the second recording below.

The wider set of page attempts in 1 and 2, and test 3, ran on test builds from just before 0.2.7.

## Recorded from outside the app

Dawny's own log can only show what Dawny knows about. So Android was set to copy every packet the app sent, by any means, and the copies were sorted by where they went. Recording every packet needs root access, so this part ran on an Android 14 emulator. The leak test, speed comparison and transactions ran on a real phone.

| Recording | To Nym | Finding Nym | Anywhere else |
|---|---|---|---|
| Everyday use, 9 minutes | 24,851 packets | 1,958 packets | **0** |
| Every Nym node blocked, 2 minutes | 396 packets, trying to reconnect | 1,290 packets | **0** |
| Leak test, as a check on the recorder | 5,636 packets | 1,362 packets | 1 connection, the test's own |

Everyday use was opening the app, balances, prices, a chart, a website, a question to the agent and a second wallet. The last recording shows the method works: the leak test makes a direct request on purpose, and the recorder caught it.

These recordings hold what Dawny itself sent. They wouldn't show something another app, such as Google Play services, sent because of Dawny. Google's scam-site check was recorded separately, across every app ([results](evidence/README.md#4-googles-scam-site-check)).

[How it was done, the full results and the script](evidence/README.md).

## Heavy websites stay on the mixnet

Nym sends packets at a steady rate, so an observer can't tell a busy phone from an idle one. A heavy site can ask for more than that rate carries, and its packets would pile up on the phone.

Dawny handles this without touching Nym's sending rate, packet sizes or cover traffic:

- **Packets wait in Dawny's own line** once Nym's is about half a second long. Data sent twice is dropped while it waits, and website lookups and new connections go first ([`outbox.rs`](../nymcore/vendor/nym-smolmix/src/outbox.rs)).
- **Resends allow for the mixnet's round trip**, so a normal answer isn't treated as lost.
- **Oversized blockchain reads are refused at once**, as many nodes do. The site then asks smaller questions. Transactions are never refused.

On a large exchange site, Nym's line stayed under 30 packets. In three of the four runs on a working route, the price arrived 25 to 40 seconds after the amount was typed, and matched the price on the blockchain. The fourth was still loading after 48 seconds.

## Transactions on BNB Chain

Four real transactions from the same phone, with the line Dawny's log has for each. Anyone can look them up.

| | Send BNB | Send BNB on opBNB | Move BNB to opBNB, on a website in the browser | Send USDT |
|---|---|---|---|---|
| Transaction | [`0xeb4cd66a…85bb5aa4`](https://bscscan.com/tx/0xeb4cd66a9e95c03fcc37ba7a1f875feb577a59730cf670bf65fdd73185bb5aa4) | [`0x18e1a2dd…1721c694`](https://opbnb.bscscan.com/tx/0x18e1a2dd1b7cecf0c97e078b86e8a1447f3112f5482e7406ee806a3c1721c694) | [`0x4cf68b03…ad62531f`](https://bscscan.com/tx/0x4cf68b037e86b4626179a5f92d9ca6eac4e0df667784a614215bb0d6ad62531f) | [`0x2c381fd9…4741cf66`](https://bscscan.com/tx/0x2c381fd9890f00e4d2d857cd859066c871dcb30f8ac84534c20f872c4741cf66) |
| Network and block | BNB Smart Chain, 141441223 | opBNB, 220411173 | BNB Smart Chain, 141449760 | BNB Smart Chain, 141462623 |
| Time (UTC) | 25 Dec 2026, 16:33:37 | 25 Dec 2026, 17:28:44 | 25 Dec 2026, 17:37:43 | 25 Dec 2026, 19:14:13 |
| Amount | 0.0005 BNB | 0.002 BNB | 0.0015 BNB | 0.1 USDT |
| Sent to | `bsc-dataseed.bnbchain.org` | `opbnb-mainnet-rpc.bnbchain.org` | `bsc-dataseed.bnbchain.org` | `bsc-dataseed.bnbchain.org` |
| Route in the log | Mixnet, 3912 ms | Mixnet, 769 ms | Mixnet, 3808 ms | Mixnet, 6786 ms |
| Exit | `AhBjxdqRM6BM6N1TTUSJN8mTfKwRp6HKbaJD3sV9yEJz` | `GTtg1mUX3dYC41FF5551d4pk9DPxycuVURCQMFevfYJa` | `FZAYbR7fR2RPR8gD2qVvic8ZXwgjbA6fHBaQn4FCHvLt` | `3vK8umDkMXeuFekzANTx96rzqeFrv6dkjMuKe97DrgN6` |
| Exit address | 185.246.188.209, Netherlands | 185.46.70.123, Netherlands | 137.74.171.154, France | 167.179.17.77, Cambodia |

For the first and third, the leak test passed on the same route a few minutes later, and that is where the exit address comes from. For the second and fourth, the address is the one Nym's directory lists for that exit.

The blockchain doesn't record the address a transaction was sent from, so an explorer shows that these happened, not how they got there. The log and the leak test show the route.

## Speed

Each request was sent 20 times each way, taking turns, after two to warm up. Times are in milliseconds. "95% within" means 19 of 20 answers were at least that fast.

| Request | Mixnet, middle | 95% within | Direct, middle | 95% within | Answered (mixnet / direct) |
|---|---|---|---|---|---|
| BNB Smart Chain fee | **1003** | 1113 | **316** | 342 | 20 / 20 |
| BNB Smart Chain token read | **871** | 1111 | **324** | 506 | 20 / 20 |
| opBNB fee | **1064** | 1575 | **236** | 259 | 20 / 20 |
| BNB price | **946** | 1328 | **194** | 288 | 11 / 11 |
| Token logo | **1825** | 2745 | **256** | 283 | 20 / 20 |

The first request to a service takes longer, because it opens a new connection: 3.5 to 6.4 seconds through the mixnet for opBNB, prices and logos, and 1.1 to 3.8 seconds directly.

CoinGecko limits how often it answers, and turned away 9 of the 20 price requests each way. The app asks far less often than the test does.

Sending a transaction isn't timed directly. Dawny never sends one outside the mixnet, not even to measure it.

## Limits

- **What you ask is still visible to whoever answers.** The mixnet hides where a request comes from, not what is in it. A blockchain node still sees the wallet address you ask about, a site still sees what you do on it, and transactions are public on BNB Chain.
- **Dawny doesn't warn about known scam sites.** Android's warning relies on the direct check with Google described above, so Dawny leaves it out. Check a site's address before connecting a wallet.
- **Your network can see that you use Nym.** It sees a connection to an entry gateway, not what goes through it.
- **Opening the app takes a few seconds longer.** Building a route took 7.5 to 8.9 seconds in these runs. On a slow connection it takes longer, because Nym sends a steady stream of cover traffic.
- **Exits are run by volunteers and some fail.** Dawny checks that an exit passes traffic before using it, and moves to another if it stops. Requests wait in the meantime.
- **The speed results are one phone on one network on one day.** Yours will differ, so the test is in the app.

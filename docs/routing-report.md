# Routing report

What Dawny sends, which way it goes, and how to check it yourself. The measurements are from a Samsung Galaxy S9 (Android 10) on Wi-Fi, on 30 December 2026, unless a section says otherwise.

| Result | Device | Date | Code |
|---|---|---|---|
| Leak test, wallet routes, speed, approval | Galaxy S9, Android 10 | 30 December 2026 | [`414e879`](https://github.com/Sacura1/dawny/commit/414e879) |
| Free transfers, agent record | Galaxy S9, Android 10 | 30 December 2026 | |
| Transactions | Galaxy S9, Android 10 | 25 December 2026 | |
| Web page attempts 1 and 2 | Galaxy S9, Android 10 | 30 December 2026 | [`414e879`](https://github.com/Sacura1/dawny/commit/414e879) |
| Web page attempt 3 | Android 14 emulator | 23 December 2026 | |
| Stress test (attempt 4) | The code, on a computer | 30 December 2026 | [`83eae48`](https://github.com/Sacura1/dawny/commit/83eae48) |
| Packet recordings | Android 14 emulator | 25 December 2026 | |
| Heavy websites | Galaxy S9, Android 10 | 25 December 2026 | |
| Google's scam-site check | Android 14 emulator | 26 December 2026 | [`9d50778`](https://github.com/Sacura1/dawny/commit/9d50778) |

The code is linked where the exact commit was recorded. Free transfers and the agent check reach Google Play with the next version. The leak test and speed results are also in [`leak-and-speed.json`](evidence/leak-and-speed.json), as the app exported them, without the phone's address.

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
| Agent messages | Dawny's service on Cloudflare | Mixnet |
| Checking the agent's record on BNB Chain | The BNB Smart Chain nodes above | Mixnet |
| Free USDT transfers | Dawny's service on Cloudflare, which passes them to NodeReal | Mixnet |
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
| Cloudflare | The phone's own address (left out here) | 77.90.35.21, Australia |
| Amazon | The phone's own address | 77.90.35.21 |

A different address alone could belong to any proxy. This one belongs to the Nym network: [Nym's public directory](https://mainnet-node-status-api.nymtech.cc/v2/gateways/FfJShD4GiNbVLgVUGw6VoGqAMHwqwRB78b4qTdKtmGEC) lists it as the address of the exit Dawny was using. The leak test makes this check itself, through the mixnet.

## Each wallet has its own route

The leak test ran on two wallets in the same app, from the same phone.

| | Exit | Address websites saw |
|---|---|---|
| Wallet 1 | [`FfJShD4G…dKtmGEC`](https://mainnet-node-status-api.nymtech.cc/v2/gateways/FfJShD4GiNbVLgVUGw6VoGqAMHwqwRB78b4qTdKtmGEC) | 77.90.35.21, Australia |
| Wallet 2 | [`7cfHShS4…wXzpfv`](https://mainnet-node-status-api.nymtech.cc/v2/gateways/7cfHShS4pSR8B8UQhGhaPBPTM2TuD94bn47u1YwXzpfv) | 185.254.197.120, Ukraine |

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

Token approvals were tried on 30 December 2026: [allowing PancakeSwap's router to spend 0.01 USDT](https://bscscan.com/tx/0x3e0a6bd6ecd49ed1d54dd4fb4a901a7486a7f36e312a7f438eacde9d193d095e), then [revoking it](https://bscscan.com/tx/0xea95328af56e310a18e81be88124801bec9f18b387c5470a079fae7f77e6c8c1) from Dawny's list. Both were sent through the mixnet.

### Free transfers

Two USDT transfers on BNB Smart Chain, on 30 December 2026, with the fee paid by Dawny. The second came from a wallet that had never held BNB.

| | From a wallet with BNB | From a wallet with no BNB |
|---|---|---|
| Transaction | [`0x02f8ecf0…d0de609c`](https://bscscan.com/tx/0x02f8ecf0a0aeba9545976e0d8f1bfab6577321ef0635339194c9c527d0de609c) | [`0x47573806…7797457f`](https://bscscan.com/tx/0x475738060f627c5dfa30ea2c517ee98993107b64dfb3f0c1afb997a37797457f) |
| Block | 142432012 | 142432308 |
| Time (UTC) | 20:30:32 | 20:32:45 |
| Amount | 0.05 USDT | 0.02 USDT |
| Fee paid by the wallet | 0 | 0 |
| Confirmed after | 3.6 seconds | 3.5 seconds |

With free transfers switched off in Settings, the app's log showed no request to Dawny's service, and the wallet with no BNB couldn't send.

### The agent's record

Dawny's agent was [registered](https://bscscan.com/tx/0x3fb0ae71965817b25ed2128dcb591bb94096df708330535fa2e8c530d0352440) from Dawny's own browser on 30 December 2026, as number 426268 in BNB Chain's agent registry (block 142436072).

| Test | Result |
|---|---|
| The app uses the service named in the record | "Verified on BNB Chain" shown, message answered |
| A test build pointed at a service the record doesn't name | Message not sent. The only request was the lookup on BNB Chain |

The blockchain doesn't record the address a transaction was sent from, so an explorer shows that these happened, not how they got there. The log and the leak test show the route.

## Speed

Each request was sent 20 times each way, taking turns, after two to warm up. Times are in milliseconds. "95% within" means 19 of 20 answers were at least that fast.

| Request | Mixnet, middle | 95% within | Direct, middle | 95% within | Answered (mixnet / direct) |
|---|---|---|---|---|---|
| BNB Smart Chain fee | **1190** | 1715 | **309** | 323 | 20 / 20 |
| BNB Smart Chain token read | **1067** | 1367 | **310** | 321 | 20 / 20 |
| opBNB fee | **1099** | 1280 | **227** | 241 | 20 / 20 |
| BNB price | **1150** | 2569 | **183** | 306 | 20 / 20 |
| Token logo | **1467** | 2939 | **187** | 201 | 20 / 20 |

The first request to a service takes longer, because it opens a new connection: 5.4 to 7.8 seconds through the mixnet, and 0.9 to 3.4 seconds directly.

CoinGecko limits how often it answers, so the test leaves 15 seconds between price requests.

Sending a transaction isn't timed directly. Dawny never sends one outside the mixnet, not even to measure it.

## Limits

- **What you ask is still visible to whoever answers.** The mixnet hides where a request comes from, not what is in it. A blockchain node still sees the wallet address you ask about, a site still sees what you do on it, and transactions are public on BNB Chain.
- **Free transfers pass through two more services.** Dawny's service and NodeReal see the transfer just before it becomes public, but not your IP address. The blockchain shows that the fee was sponsored. You can turn free transfers off.
- **Dawny doesn't warn about known scam sites.** Android's warning relies on the direct check with Google described above, so Dawny leaves it out. Check a site's address before connecting a wallet.
- **Your network can see that you use Nym.** It sees a connection to an entry gateway, not what goes through it.
- **Opening the app takes a few seconds longer.** Building a route took 7.4 and 9.3 seconds in these runs. On a slow connection it takes longer, because Nym sends a steady stream of cover traffic.
- **Exits are run by volunteers and some fail.** Dawny checks that an exit passes traffic before using it, and moves to another if it stops. Requests wait in the meantime.
- **The speed results are one phone on one network on one day.** Yours will differ, so the test is in the app.

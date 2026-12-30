# Dawny

A private, self-custody wallet for BNB Chain, for Android, with the Nym mixnet built in.

Every request Dawny makes travels through the [Nym mixnet](https://nym.com). The blockchain nodes, price services and websites it talks to never see your IP address, and they can't tell which wallets belong to the same person.

**[Get Dawny on Google Play](https://play.google.com/store/apps/details?id=app.dawny.wallet)** · [Website](https://dawnywallet.com) · [Demo video](https://youtu.be/c1GA3bepXz8) · [Routing report](docs/routing-report.md)

## What you can do with it

- Hold BNB, BEP-20 tokens and opBNB, with balances, prices, charts and history in one place.
- Send and receive with QR codes, clear fee estimates and a review step before anything is signed.
- Send USDT on BNB Smart Chain without paying a network fee.
- Keep several wallets, created fresh or restored from a recovery phrase.
- Use BNB Chain apps in the built-in browser.
- See which sites can spend your tokens, and revoke them.
- Ask the Dawny agent about your portfolio, or have it draft a transfer for you to approve.

## How Dawny keeps you private

### Every request goes through the mixnet

```mermaid
flowchart LR
    A[Your phone] --> B[Entry gateway]
    B --> C[Mix node]
    C --> D[Mix node]
    D --> E[Mix node]
    E --> F[Exit gateway]
    F --> G[BNB Chain, prices, websites]
```

Your phone wraps each request in layers of encryption and sends it through five hops run by independent operators. The mix nodes shuffle and delay packets, and cover traffic means your phone sends at a steady rate whether or not you are doing anything. No single hop knows both who you are and where your request is going. The services at the end see the exit gateway's address, never yours.

This covers everything: balance checks, gas estimates, transactions, prices, token logos, the agent, and every page in the built-in browser. Even website addresses are looked up inside the tunnel, so your mobile carrier or Wi-Fi provider doesn't see which sites you visit.

### If the mixnet is down, it waits

If the mixnet drops, Dawny waits and reconnects. Your wallet's requests are never sent around it, and no setting changes that.

### Your wallets can't be linked to each other

Most wallets check all your addresses from the same place at the same time, which tells anyone watching that they belong together. Dawny doesn't:

- **Each wallet has its own route.** Every wallet gets its own Nym identity, entry gateway and exit. Switching wallets closes one route and opens another, through an exit your other wallets aren't using.
- **Enforced at the lowest level.** The part of Dawny that talks to the mixnet refuses to send one wallet's requests on another wallet's route.
- **A separate browser for each wallet.** Each wallet has its own cookies, site storage and cache, so a site you use with two wallets sees two strangers.
- **Separate dApp connections.** Connecting a site to one wallet tells it nothing about your others.

### A browser that keeps quiet

Pages in the built-in browser load through the mixnet. Two things that normally let a page go around it, WebRTC and the phone's own website lookups, are refused by Android for the whole app. Known trackers and analytics scripts are blocked, and every connection request, signature and transaction asks you first.

Dawny doesn't show Android's red warning on known scam sites. To show it, Google Play services checks suspicious pages with Google outside the mixnet, and Google would see your real IP address. Dawny turns that check off to keep your browsing private, so make sure a site's address is right before you connect your wallet.

### An agent that doesn't see your addresses

The agent is optional. Before a message leaves your phone, wallet addresses are replaced with placeholders like `ADDRESS_1`, and swapped back when the reply arrives. The agent can only draft a transfer; nothing moves until you approve it with your passcode or fingerprint. Its service keeps no logs and needs no account.

### Check it yourself

The **Privacy** tab shows the live route (entry, mix nodes and exit), each wallet's route, and a log of every request Dawny has made: which host, why, and which way it went.

The **leak test** proves it on your own phone. It checks that:

1. the mixnet tunnel is up,
2. websites see the exit's address instead of yours,
3. website addresses are looked up inside the tunnel,
4. nothing has gone direct since the tunnel came up,
5. nothing can fall back to a direct connection,
6. websites in the browser can't open a connection that goes around the mixnet,
7. a request for another wallet is refused on the current wallet's route,
8. the exit is a node registered on the Nym network,

and it shows how long a request takes through the mixnet compared with going direct. The **speed comparison** does the same for requests the wallet really makes. Both have to send a few direct requests to compare with, so Dawny explains that and asks before it starts either one.

The [routing report](docs/routing-report.md) has the results from a real phone.

## How Dawny uses BNB Chain

Dawny is made for BNB Chain only, so nothing is adapted from another network.

- **BNB Smart Chain and opBNB.** Both work with the same wallet and address, with BSC Testnet for trying things out.
- **BNB Chain's own nodes.** Dawny asks the nodes BNB Chain runs first, and moves to a backup if one doesn't answer. Balances, fees and transactions all reach them through the mixnet.
- **BNB and BEP-20 tokens.** Common tokens are already listed, and you can add any other by its contract address.
- **BNB Chain apps.** The browser connects sites to your wallet on BNB Smart Chain and opBNB. You can swap, stake, or move BNB to opBNB without leaving Dawny.
- **Token approvals.** Dawny reads from the token's contract what each site can still spend, and revokes it with a transaction.
- **Free USDT transfers.** On BNB Smart Chain, Dawny can pay the network fee, so a wallet holding only USDT can still send it.
- **An agent with a public identity.** Dawny's agent is number 426268 in BNB Chain's agent registry (ERC-8004).

Free transfers and the agent's identity check arrive on Google Play with the next version.

### Free USDT transfers

A transfer normally needs BNB for the fee, even when you only hold USDT. Dawny covers it through NodeReal's MegaFuel, up to 5 transfers a day for each wallet while the day's budget lasts. Otherwise you pay the usual fee, and the review screen shows which one it is before you approve.

You still sign every transfer on your phone. It travels through the mixnet to Dawny's service, which passes it to NodeReal, so neither sees your IP address. They do see the transfer itself, which becomes public on the blockchain moments later. The blockchain also shows that the fee was sponsored. Each wallet uses its own anonymous ID, so free transfers don't link your wallets together. You can turn them off in Settings.

### An agent you can check

The agent's record on BNB Chain includes the address of the service that answers it. Before it sends a message, Dawny reads that record through the mixnet and compares it with the service it's about to contact:

- **They match:** the chat shows "Verified on BNB Chain". Tap it to see the record.
- **They don't match:** the message isn't sent.
- **The record can't be read:** you can still chat, without the label.

If the service ever had to be replaced, changing the record would stop the app from messaging the old one, without waiting for an update.

### Real transactions, sent through the mixnet

| What | Network | Transaction | Left the Nym network in |
|---|---|---|---|
| Send BNB | BNB Smart Chain | [`0xeb4cd66a…85bb5aa4`](https://bscscan.com/tx/0xeb4cd66a9e95c03fcc37ba7a1f875feb577a59730cf670bf65fdd73185bb5aa4) | Netherlands |
| Send BNB | opBNB | [`0x18e1a2dd…1721c694`](https://opbnb.bscscan.com/tx/0x18e1a2dd1b7cecf0c97e078b86e8a1447f3112f5482e7406ee806a3c1721c694) | Netherlands |
| Send USDT | BNB Smart Chain | [`0x2c381fd9…4741cf66`](https://bscscan.com/tx/0x2c381fd9890f00e4d2d857cd859066c871dcb30f8ac84534c20f872c4741cf66) | Cambodia |
| Move BNB to opBNB, on a website in Dawny's browser | BNB Smart Chain | [`0x4cf68b03…ad62531f`](https://bscscan.com/tx/0x4cf68b037e86b4626179a5f92d9ca6eac4e0df667784a614215bb0d6ad62531f) | France |

These four were made from one phone on 25 December 2026. The [routing report](docs/routing-report.md#transactions-on-bnb-chain) has the exit each one used.

More from the same phone on 30 December, all on BNB Smart Chain:

| What | Transaction |
|---|---|
| Let a site spend USDT, up to a limit | [`0x3e0a6bd6…193d095e`](https://bscscan.com/tx/0x3e0a6bd6ecd49ed1d54dd4fb4a901a7486a7f36e312a7f438eacde9d193d095e) |
| Revoke that approval | [`0xea95328a…77e6c8c1`](https://bscscan.com/tx/0xea95328af56e310a18e81be88124801bec9f18b387c5470a079fae7f77e6c8c1) |
| Free USDT transfer | [`0x02f8ecf0…d0de609c`](https://bscscan.com/tx/0x02f8ecf0a0aeba9545976e0d8f1bfab6577321ef0635339194c9c527d0de609c) |
| Free USDT transfer, from a wallet with no BNB | [`0x47573806…7797457f`](https://bscscan.com/tx/0x475738060f627c5dfa30ea2c517ee98993107b64dfb3f0c1afb997a37797457f) |
| Register Dawny's agent | [`0x3fb0ae71…d0352440`](https://bscscan.com/tx/0x3fb0ae71965817b25ed2128dcb591bb94096df708330535fa2e8c530d0352440) |

## What stays on your phone

- Recovery phrases and private keys, encrypted with your passcode and with a key in Android's hardware keystore. Every transaction is signed on the phone.
- Wallet names, addresses, tokens, settings, history and agent chats.

There are no accounts, no email sign-up, and no analytics, advertising or crash-reporting code. Android cloud backup is turned off for wallet data. See the [privacy policy](https://dawnywallet.com/privacy) for the full details.

## How the code is laid out

| Folder | What's in it |
|---|---|
| `app/` | The Android app (Kotlin, Jetpack Compose) |
| `nymcore/` | The Nym connection, written in Rust: the mixnet tunnel, encrypted web requests, website lookups and the local proxy the browser uses |
| `backend/` | The service behind the agent and free transfers, a small Cloudflare Worker ([details](backend/README.md)) |
| `site/` | The website, privacy policy and data deletion page |

All of the app's network traffic goes through one place, `NetworkClient` in [`Network.kt`](app/src/main/java/app/dawny/wallet/core/net/Network.kt), which hands it to the Nym core. Per-wallet routes are in [`WalletRoute.kt`](app/src/main/java/app/dawny/wallet/core/net/WalletRoute.kt) and [`Mixnet.kt`](app/src/main/java/app/dawny/wallet/core/net/Mixnet.kt). The leak test is [`LeakTest.kt`](app/src/main/java/app/dawny/wallet/core/net/LeakTest.kt).

## Building it yourself

### What you need

- JDK 17
- The Android SDK, with NDK 28
- Rust, with the Android targets:

  ```sh
  rustup target add aarch64-linux-android x86_64-linux-android
  ```

### 1. Build the Nym core

```sh
export ANDROID_NDK=/path/to/android-sdk/ndk/28.2.13676358
./nymcore/build-android.sh
```

This builds the core for 64-bit phones (`arm64-v8a`) and for emulators and Chromebooks (`x86_64`), and copies it into the app. The first build takes a while.

### 2. Build the app

```sh
./gradlew :app:assembleDebug
```

The APKs are in `app/build/outputs/apk/debug/`. To run the unit tests:

```sh
./gradlew :app:testDebugUnitTest
```

### 3. Turn on the agent and free transfers (optional)

Deploy the service in `backend/` (see its [README](backend/README.md)), then add its address to `local.properties`:

```properties
dawny.agentUrl=https://your-worker.example.workers.dev
```

Without it, the app works normally, with the agent and free transfers turned off. If you register your own agent on BNB Chain, add its number as `dawny.agentId`.

## License

Dawny is open source under the [Apache License 2.0](LICENSE). It includes work by others under their own licenses, listed in [NOTICE](NOTICE).

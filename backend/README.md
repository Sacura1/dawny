# Dawny agent service

A small Cloudflare Worker that answers Dawny Agent chats with **Claude Haiku 5.5**
(`claude-haiku-5-5`). It holds the Anthropic API key, so wallet users don't need one, and
gives every install a number of free messages a day. It also passes free USDT transfers to
NodeReal's MegaFuel, which pays their network fee.

## How it stays private

- **No accounts.** The app earns an anonymous token once by solving a small proof of work
  (about a second on a phone). The token is a random id signed by the service, not tied to
  a person or a device id. For free transfers the app uses a separate token for each wallet.
- **Reached through the mixnet.** The app sends every request through Nym, so the only
  address this service sees is a mixnet exit.
- **The agent doesn't see addresses.** The app swaps wallet addresses for placeholders such
  as `ADDRESS_1` before a message leaves the device.
- **A free transfer is only passed on.** This service and NodeReal see the sender, recipient
  and amount, which the blockchain then makes public. This service doesn't store them.
- **Nothing is logged.** Request logs are off. The service stores daily message and transfer
  counts per token (UTC), solved challenges until they expire, and the replies and privacy
  requests people choose to send, for up to 90 days.

## Limits

Set in `wrangler.jsonc`:

| Variable | Default | Meaning |
|---|---|---|
| `DAILY_MESSAGES` | 30 | Free messages per install per day |
| `GLOBAL_DAILY_MESSAGES` | 20000 | Cap for everyone together, so spend can't run away |
| `POW_BITS` | 20 | Proof-of-work difficulty for a new token |
| `MODEL` | `claude-haiku-5-5` | Model used for replies |
| `GAS_POLICIES` | BNB Smart Chain, USDT | NodeReal policy and covered tokens for each network |
| `GAS_DAILY_PER_WALLET` | 5 | Free transfers per wallet per day |
| `GAS_DAILY_TOTAL` | 200 | Free transfers per day for everyone together |
| `AGENT_ID` | 426268 | The agent's number in BNB Chain's registry |

At Haiku 5.5's price ($0.10 / $0.50 per million input/output tokens), a typical wallet
question costs a few hundredths of a cent, so the global cap bounds the worst day at a few
dollars.

## API

| Call | Purpose |
|---|---|
| `GET /v1/challenge` | `{challenge, bits, expiresAt}` |
| `POST /v1/token` `{challenge, nonce}` | `{token, dailyMessages}` once `sha256("challenge:nonce")` starts with `bits` zero bits |
| `GET /v1/credits` (Bearer token) | `{credits: {left, limit, resetAt}}` |
| `POST /v1/chat` (Bearer token) `{context, messages: [{role, text}]}` | `{text, transfer, credits}`; 429 `out_of_credits` when the day's messages are used |
| `POST /v1/gas/quote` (Bearer token) `{chainId, from, token, data, gas}` | `{sponsored, nonce}` |
| `POST /v1/gas/send` (Bearer token) `{raw}` | `{sent}`; 422 when it isn't covered, 504 when the outcome isn't known |
| `GET /.well-known/agent-registration.json` | The agent's public profile and number |

## The agent's identity

`agent/profile.json` is the agent's public profile. It's stored in BNB Chain's Identity
Registry (ERC-8004) at `0x8004A169FB4a3325136EB29fA0ceB6D2e539a432` on BNB Smart Chain, and
the app checks that it names the service it's about to message.

`node agent/calldata.mjs` prints the call that registers the profile, and
`node agent/calldata.mjs <number>` the one that updates it. Send it to the registry from the
wallet that owns, or will own, the agent.

## Deploy

1. Create a free Cloudflare account, then from this folder:
   ```
   npm install
   npx wrangler login
   ```
2. In `wrangler.jsonc`, set `routes` to your own domain or remove it, and clear `AGENT_ID`
   and `GAS_POLICIES` or use your own.
3. Add the secrets (each command prompts for the value). `NODEREAL_KEY` is only for free
   transfers:
   ```
   npx wrangler secret put ANTHROPIC_API_KEY
   npx wrangler secret put TOKEN_SECRET
   npx wrangler secret put NODEREAL_KEY
   ```
   The Anthropic key comes from the Claude Console (platform.claude.com, API keys). For
   `TOKEN_SECRET` use any long random string; changing it later signs everyone out of
   their free tokens, which the app handles by fetching a new one.
4. `npx wrangler deploy` prints the service URL, such as
   `https://dawny-agent.<your-subdomain>.workers.dev`.
5. Put that URL in the app's `local.properties` (or `~/.gradle/gradle.properties`):
   ```
   dawny.agentUrl=https://dawny-agent.<your-subdomain>.workers.dev
   ```
   and rebuild the app.

## Local check

```
cp .dev.vars.example .dev.vars   # fill in the values
npm run dev
node test/smoke.mjs http://localhost:8787
```

# Dawny agent service

A small Cloudflare Worker that answers Dawny Agent chats with **Claude Haiku 5.5**
(`claude-haiku-5-5`). It holds the Anthropic API key, so wallet users don't need one, and
gives every install a number of free messages a day.

## How it stays private

- **No accounts.** The app earns an anonymous token once by solving a small proof of work
  (about a second on a phone). The token is a random id signed by the service, not tied to
  a person, a device id or a wallet address.
- **Reached through the mixnet.** The app sends every request through Nym, so the only
  address this service sees is a mixnet exit.
- **Addresses stay on the phone.** The app swaps wallet addresses for placeholders such as
  `ADDRESS_1` before a message leaves the device.
- **Nothing is logged.** Request logs are off, and the only stored state is a message count
  per token for the current day (UTC), plus solved challenges until they expire.

## Limits

Set in `wrangler.jsonc`:

| Variable | Default | Meaning |
|---|---|---|
| `DAILY_MESSAGES` | 30 | Free messages per install per day |
| `GLOBAL_DAILY_MESSAGES` | 20000 | Cap for everyone together, so spend can't run away |
| `POW_BITS` | 20 | Proof-of-work difficulty for a new token |
| `MODEL` | `claude-haiku-5-5` | Model used for replies |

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

## Deploy

1. Create a free Cloudflare account, then from this folder:
   ```
   npm install
   npx wrangler login
   ```
2. Add the two secrets (each command prompts for the value):
   ```
   npx wrangler secret put ANTHROPIC_API_KEY
   npx wrangler secret put TOKEN_SECRET
   ```
   The Anthropic key comes from the Claude Console (platform.claude.com, API keys). For
   `TOKEN_SECRET` use any long random string; changing it later signs everyone out of
   their free tokens, which the app handles by fetching a new one.
3. `npx wrangler deploy` prints the service URL, such as
   `https://dawny-agent.<your-subdomain>.workers.dev`.
4. Put that URL in the app's `local.properties` (or `~/.gradle/gradle.properties`):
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

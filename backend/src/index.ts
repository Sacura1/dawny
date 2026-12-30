/**
 * Dawny agent service.
 *
 * Holds the Anthropic API key so wallet users don't need one, and gives each install a
 * number of free messages a day. Installs are anonymous: there is no account, only a
 * token that the app earns once by doing a small proof of work. The app reaches this
 * service through the Nym mixnet, so the only address seen here is a mixnet exit.
 *
 * It also passes sponsored transfers to the service that pays their network fee (gas.ts).
 *
 * Nothing is stored about what people ask or send. The only state is per-token counts for
 * the current day.
 */
import Anthropic from "@anthropic-ai/sdk";
import { Quota } from "./quota";
import { GasEnv, isTransferCall, policyFor, readTransfer, sponsorship, submit } from "./gas";
import { registration } from "./profile";
import { hmac, verifyHmac, leadingZeroBits, randomId, sha256 } from "./crypto";

export { Quota };

export interface Env extends GasEnv {
  ANTHROPIC_API_KEY: string;
  TOKEN_SECRET: string;
  QUOTA: DurableObjectNamespace<Quota>;
  MODEL?: string;
  DAILY_MESSAGES?: string;
  GLOBAL_DAILY_MESSAGES?: string;
  POW_BITS?: string;
  /** The agent's ID in BNB Chain's Identity Registry, once it has one. */
  AGENT_ID?: string;
  /** Lets the operator read privacy requests and reported replies. Optional. */
  ADMIN_TOKEN?: string;
}

const CHALLENGE_TTL_MS = 10 * 60 * 1000;
const MAX_MESSAGES = 40;
const MAX_MESSAGE_CHARS = 4_000;
const MAX_TOTAL_CHARS = 32_000;
const MAX_CONTEXT_CHARS = 6_000;

const INSTRUCTIONS = `You are Dawny Agent, the assistant inside Dawny, a non-custodial wallet for BNB Chain whose network traffic goes through the Nym mixnet.
You help the user understand their wallet, tokens and transactions, and you prepare transfers. You can never sign or send anything yourself.
When the user asks to send or transfer tokens, call draft_transfer. The app then shows the draft, and the user reviews it and approves it with their passcode.
Wallet addresses are replaced with placeholders like ADDRESS_1 before they reach you. Use placeholders exactly as written and never invent an address.
If the token, amount or recipient is missing or unclear, ask one short question instead of guessing.
Base balances and holdings only on the wallet context you are given. If you don't know a live figure, say so.
Don't tell the user what to buy, sell or hold.
Keep replies short: one to three sentences of plain text, no markdown, no emojis.`;

const DRAFT_TRANSFER: Anthropic.Tool = {
  name: "draft_transfer",
  description:
    "Prepare a token transfer for the user to review. This sends nothing: the user checks the details in the app and approves with their passcode.",
  strict: true,
  input_schema: {
    type: "object",
    properties: {
      token: { type: "string", description: "Token symbol from the user's token list, for example BNB or USDT" },
      amount: { type: "string", description: 'Amount in whole tokens, for example "50" or "0.25", or "max" for the whole balance' },
      recipient: {
        type: "string",
        description: "An address placeholder such as ADDRESS_1, or the exact name of one of the user's own wallets",
      },
    },
    required: ["token", "amount", "recipient"],
    additionalProperties: false,
  },
};

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    // Say which secret is missing (never its value) instead of failing somewhere deeper.
    const missing = (["TOKEN_SECRET", "ANTHROPIC_API_KEY"] as const).filter((name) => !env[name]);
    if (missing.length > 0) {
      return error(503, "not_configured", `The service is missing: ${missing.join(", ")}`);
    }
    try {
      // Privacy requests from the website: open to any origin, so the form can post here.
      if (url.pathname === "/v1/requests" && request.method === "OPTIONS") return cors(new Response(null, { status: 204 }));
      if (url.pathname === "/v1/requests" && request.method === "POST") return cors(await addRequest(request, env));
      if (url.pathname === "/v1/requests" && request.method === "GET") return await listRequests(request, env);
      if (url.pathname.startsWith("/v1/requests/") && request.method === "DELETE") return await removeRequest(request, env, url);
      if (request.method === "GET" && url.pathname === "/.well-known/agent-registration.json") {
        const profile = registration(env.AGENT_ID);
        return profile ? cors(json(profile)) : error(404, "not_found", "Not registered yet");
      }
      if (request.method === "GET" && url.pathname === "/v1/challenge") return await challenge(env);
      if (request.method === "POST" && url.pathname === "/v1/token") return await issueToken(request, env);
      if (request.method === "GET" && url.pathname === "/v1/credits") return await credits(request, env);
      if (request.method === "POST" && url.pathname === "/v1/chat") return await chat(request, env);
      if (request.method === "POST" && url.pathname === "/v1/gas/quote") return await gasQuote(request, env);
      if (request.method === "POST" && url.pathname === "/v1/gas/send") return await gasSend(request, env);
      if (request.method === "POST" && url.pathname === "/v1/reports") return await addReport(request, env);
      if (request.method === "GET" && url.pathname === "/v1/reports") return await listReports(request, env);
      if (url.pathname.startsWith("/v1/reports/") && request.method === "DELETE") return await removeReport(request, env, url);
      return error(404, "not_found", "Unknown endpoint");
    } catch (e) {
      if (e instanceof HttpError) {
        const response = error(e.status, e.code, e.message);
        return url.pathname === "/v1/requests" ? cors(response) : response;
      }
      // Log the kind of failure only, never the request.
      console.error("unhandled", e instanceof Error ? e.name : typeof e);
      return error(500, "internal", "Something went wrong");
    }
  },
} satisfies ExportedHandler<Env>;

// ---------------------------------------------------------------------------------------
// Privacy requests (data deletion and questions), sent from the website's form

const REQUEST_KINDS = ["deletion", "question"];
const REQUEST_KEEP_MS = 90 * 24 * 60 * 60 * 1000;
const REQUESTS_PER_DAY = 300;

async function addRequest(request: Request, env: Env): Promise<Response> {
  const input = await readJson(request);
  // Bots fill every field; people never see this one.
  if (typeof input.website === "string" && input.website.length > 0) return json({ id: randomId() }, 201);
  const kind = typeof input.kind === "string" && REQUEST_KINDS.includes(input.kind) ? input.kind : "";
  const contact = typeof input.contact === "string" ? input.contact.trim() : "";
  const wallet = typeof input.wallet === "string" ? input.wallet.trim() : "";
  const details = typeof input.details === "string" ? input.details.trim() : "";
  if (!kind) throw new HttpError(400, "bad_request", "Choose what the request is about");
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(contact) || contact.length > 200) {
    throw new HttpError(400, "bad_contact", "Enter an email address we can answer");
  }
  if (wallet && !/^0x[0-9a-fA-F]{40}$/.test(wallet)) throw new HttpError(400, "bad_wallet", "That isn't a wallet address");
  if (details.length > 2_000) throw new HttpError(400, "too_long", "Keep the details under 2,000 characters");
  const id = randomId();
  const stored = await quota(env).addRequest(
    { id, kind, contact, wallet: wallet || null, details: details || null },
    today(),
    REQUESTS_PER_DAY,
    REQUEST_KEEP_MS,
  );
  if (!stored) throw new HttpError(429, "busy", "Too many requests today. Please try again tomorrow.");
  return json({ id }, 201);
}

async function requireAdmin(request: Request, env: Env): Promise<void> {
  if (!env.ADMIN_TOKEN) throw new HttpError(503, "not_configured", "Set ADMIN_TOKEN to read requests and reports");
  const given = (request.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
  const [a, b] = await Promise.all([sha256(given), sha256(env.ADMIN_TOKEN)]);
  let diff = a.length ^ b.length;
  for (let i = 0; i < Math.min(a.length, b.length); i++) diff |= a[i] ^ b[i];
  if (diff !== 0) throw new HttpError(401, "unauthorized", "Wrong admin token");
}

async function listRequests(request: Request, env: Env): Promise<Response> {
  await requireAdmin(request, env);
  return json({ requests: await quota(env).listRequests() });
}

async function removeRequest(request: Request, env: Env, url: URL): Promise<Response> {
  await requireAdmin(request, env);
  const id = decodeURIComponent(url.pathname.slice("/v1/requests/".length));
  if (!(await quota(env).removeRequest(id))) throw new HttpError(404, "not_found", "No such request");
  return json({ removed: id });
}

function cors(response: Response): Response {
  const headers = new Headers(response.headers);
  headers.set("Access-Control-Allow-Origin", "*");
  headers.set("Access-Control-Allow-Methods", "POST, OPTIONS");
  headers.set("Access-Control-Allow-Headers", "Content-Type");
  headers.set("Access-Control-Max-Age", "86400");
  return new Response(response.body, { status: response.status, headers });
}

// ---------------------------------------------------------------------------------------
// Reported replies: people flag an answer from inside the app so it can be reviewed

const REPORT_REASONS = ["harmful", "wrong", "other"];
const REPORT_KEEP_MS = 90 * 24 * 60 * 60 * 1000;
const REPORTS_PER_INSTALL = 20;
const REPORTS_PER_DAY = 1_000;

async function addReport(request: Request, env: Env): Promise<Response> {
  const tokenId = await authenticate(request, env);
  const input = await readJson(request);
  const reason = typeof input.reason === "string" && REPORT_REASONS.includes(input.reason) ? input.reason : "";
  const reply = typeof input.reply === "string" ? input.reply.trim() : "";
  const question = typeof input.question === "string" ? input.question.trim() : "";
  const note = typeof input.note === "string" ? input.note.trim() : "";
  if (!reason) throw new HttpError(400, "bad_request", "Choose what's wrong with the reply");
  if (!reply) throw new HttpError(400, "bad_request", "Missing the reply being reported");
  if (reply.length > MAX_MESSAGE_CHARS || question.length > MAX_MESSAGE_CHARS || note.length > 1_000) {
    throw new HttpError(413, "too_long", "The report is too long");
  }
  const id = randomId();
  // The report isn't tied to the token: only its daily count is.
  const stored = await quota(env).addReport(
    { id, reason, reply, question: question || null, note: note || null },
    tokenId,
    today(),
    REPORTS_PER_INSTALL,
    REPORTS_PER_DAY,
    REPORT_KEEP_MS,
  );
  if (!stored) throw new HttpError(429, "busy", "Too many reports today. Please try again tomorrow.");
  return json({ id }, 201);
}

async function listReports(request: Request, env: Env): Promise<Response> {
  await requireAdmin(request, env);
  return json({ reports: await quota(env).listReports() });
}

async function removeReport(request: Request, env: Env, url: URL): Promise<Response> {
  await requireAdmin(request, env);
  const id = decodeURIComponent(url.pathname.slice("/v1/reports/".length));
  if (!(await quota(env).removeReport(id))) throw new HttpError(404, "not_found", "No such report");
  return json({ removed: id });
}

// ---------------------------------------------------------------------------------------
// Tokens

/** A signed, expiring puzzle. The app finds a nonce so that sha256(challenge:nonce) starts with POW_BITS zero bits. */
async function challenge(env: Env): Promise<Response> {
  const issued = Date.now();
  const nonce = randomId();
  const body = `${issued}.${nonce}`;
  const sig = await hmac(env.TOKEN_SECRET, `challenge.${body}`);
  return json({ challenge: `${body}.${sig}`, bits: powBits(env), expiresAt: issued + CHALLENGE_TTL_MS });
}

async function issueToken(request: Request, env: Env): Promise<Response> {
  const input = await readJson(request);
  const challenge = typeof input.challenge === "string" ? input.challenge : "";
  const nonce = typeof input.nonce === "string" ? input.nonce : "";
  const parts = challenge.split(".");
  if (parts.length !== 3 || nonce.length === 0 || nonce.length > 32) throw new HttpError(400, "bad_request", "Missing challenge or nonce");
  const [issued, id, sig] = parts;
  if (!(await verifyHmac(env.TOKEN_SECRET, `challenge.${issued}.${id}`, sig))) {
    throw new HttpError(400, "bad_challenge", "The challenge isn't valid");
  }
  const expiresAt = Number(issued) + CHALLENGE_TTL_MS;
  if (!Number.isFinite(expiresAt) || expiresAt < Date.now()) throw new HttpError(400, "expired_challenge", "The challenge expired");
  if (leadingZeroBits(await sha256(`${challenge}:${nonce}`)) < powBits(env)) {
    throw new HttpError(400, "bad_proof", "The proof of work doesn't check out");
  }
  // A solved challenge buys exactly one token.
  if (!(await quota(env).claimChallenge(challenge, expiresAt))) {
    throw new HttpError(409, "used_challenge", "This challenge was already used");
  }
  const tokenId = randomId();
  const token = `${tokenId}.${await hmac(env.TOKEN_SECRET, `token.${tokenId}`)}`;
  return json({ token, dailyMessages: dailyMessages(env) });
}

async function authenticate(request: Request, env: Env): Promise<string> {
  const header = request.headers.get("Authorization") ?? "";
  const token = header.startsWith("Bearer ") ? header.slice(7).trim() : "";
  const [id, sig] = token.split(".");
  if (!id || !sig || !(await verifyHmac(env.TOKEN_SECRET, `token.${id}`, sig))) {
    throw new HttpError(401, "bad_token", "Unknown or invalid token");
  }
  return id;
}

// ---------------------------------------------------------------------------------------
// Credits

async function credits(request: Request, env: Env): Promise<Response> {
  const tokenId = await authenticate(request, env);
  const used = await quota(env).used(tokenId, today());
  return json({ credits: creditInfo(env, used) });
}

function creditInfo(env: Env, used: number) {
  const limit = dailyMessages(env);
  return { left: Math.max(0, limit - used), limit, resetAt: nextReset() };
}

// ---------------------------------------------------------------------------------------
// Chat

interface ChatTurn {
  role: "user" | "assistant";
  text: string;
}

async function chat(request: Request, env: Env): Promise<Response> {
  const tokenId = await authenticate(request, env);
  const input = await readJson(request);
  const messages = conversation(input.messages);
  const context = typeof input.context === "string" ? input.context.slice(0, MAX_CONTEXT_CHARS) : "";

  const day = today();
  const store = quota(env);
  const spent = await store.consume(tokenId, day, dailyMessages(env), globalMessages(env));
  if (!spent.ok) {
    if (spent.reason === "user") {
      return json(
        { error: { code: "out_of_credits", message: "You've used today's free messages" }, credits: creditInfo(env, spent.used) },
        429,
      );
    }
    throw new HttpError(503, "busy", "The agent is at capacity today. Try again tomorrow.");
  }

  let reply: Anthropic.Message;
  try {
    const client = new Anthropic({ apiKey: env.ANTHROPIC_API_KEY, maxRetries: 1, timeout: 50_000 });
    reply = await client.messages.create({
      model: env.MODEL || "claude-haiku-5-5",
      max_tokens: 4096,
      // Short wallet answers: little thinking needed, and it keeps replies quick.
      output_config: { effort: "low" },
      system: [
        { type: "text", text: INSTRUCTIONS },
        { type: "text", text: `Wallet context, supplied by the app:\n${context || "(none)"}` },
      ],
      tools: [DRAFT_TRANSFER],
      messages: messages.map((m) => ({ role: m.role, content: m.text })),
    });
  } catch (e) {
    // The message didn't happen, so it doesn't count.
    await store.refund(tokenId, day);
    if (e instanceof Anthropic.RateLimitError) throw new HttpError(503, "busy", "The agent is busy. Try again in a moment.");
    if (e instanceof Anthropic.APIError) {
      console.error("anthropic", e.status ?? "connection");
      throw new HttpError(502, "upstream", "The agent couldn't answer right now");
    }
    throw e;
  }

  const left = creditInfo(env, spent.used);
  if (reply.stop_reason === "refusal") {
    return json({ text: "I can't help with that one.", transfer: null, credits: left });
  }
  const text = reply.content
    .filter((b): b is Anthropic.TextBlock => b.type === "text")
    .map((b) => b.text)
    .join("\n")
    .trim();
  const call = reply.content.find(
    (b): b is Anthropic.ToolUseBlock => b.type === "tool_use" && b.name === "draft_transfer",
  );
  const transfer = call ? transferFrom(call.input) : null;
  if (!text && !transfer) {
    await store.refund(tokenId, day);
    throw new HttpError(502, "empty", "The agent returned an empty answer");
  }
  return json({ text: text || null, transfer, credits: left });
}

/** Checks the history the app sends: alternating text turns, newest last, from the user. */
function conversation(raw: unknown): ChatTurn[] {
  if (!Array.isArray(raw)) throw new HttpError(400, "bad_request", "messages must be a list");
  const turns: ChatTurn[] = [];
  let total = 0;
  for (const item of raw.slice(-MAX_MESSAGES)) {
    const role = item?.role;
    const text = typeof item?.text === "string" ? item.text.trim() : "";
    if ((role !== "user" && role !== "assistant") || !text) continue;
    if (text.length > MAX_MESSAGE_CHARS) throw new HttpError(413, "too_long", "That message is too long");
    total += text.length;
    turns.push({ role, text });
  }
  if (total > MAX_TOTAL_CHARS) throw new HttpError(413, "too_long", "This conversation is too long. Start a new chat.");
  while (turns.length > 0 && turns[0].role !== "user") turns.shift();
  if (turns.length === 0 || turns[turns.length - 1].role !== "user") {
    throw new HttpError(400, "bad_request", "The conversation must end with a user message");
  }
  return turns;
}

function transferFrom(input: unknown): { token: string; amount: string; recipient: string } | null {
  if (!input || typeof input !== "object") return null;
  const { token, amount, recipient } = input as Record<string, unknown>;
  if (typeof token !== "string" || typeof amount !== "string" || typeof recipient !== "string") return null;
  return { token: token.trim(), amount: amount.trim(), recipient: recipient.trim() };
}

// ---------------------------------------------------------------------------------------
// Sponsored gas

const ADDRESS = /^0x[0-9a-fA-F]{40}$/;
/** Looking costs nothing from the deposit, so it gets more room than sending. */
const QUOTES_PER_TRANSFER = 10;

/** Would Dawny pay the fee for this transfer? The app asks before showing the review screen. */
async function gasQuote(request: Request, env: Env): Promise<Response> {
  const tokenId = await authenticate(request, env);
  const { chainId, from, token, data, gas } = await readJson(request);
  if (
    typeof chainId !== "number" ||
    typeof from !== "string" || !ADDRESS.test(from) ||
    typeof token !== "string" || !ADDRESS.test(token) ||
    typeof data !== "string" || !isTransferCall(data) ||
    typeof gas !== "string" || !/^0x[0-9a-f]{1,8}$/i.test(gas)
  ) {
    throw new HttpError(400, "bad_request", "That isn't a token transfer");
  }
  const no = () => json({ sponsored: false });
  const policy = policyFor(env, chainId, token);
  if (!policy) return no();
  const store = quota(env);
  const day = today();
  const perWallet = gasPerWallet(env);
  if (!(await store.take("gq", tokenId, day, perWallet * QUOTES_PER_TRANSFER, gasTotal(env) * QUOTES_PER_TRANSFER))) return no();
  if (!(await store.hasRoom("gs", tokenId, day, perWallet, gasTotal(env)))) return no();
  const offer = await sponsorship(env, policy, { chainId, from, token, data, gas: BigInt(gas) });
  return offer ? json({ sponsored: true, nonce: offer.nonce }) : no();
}

/** Passes on a transfer signed with a gas price of zero. */
async function gasSend(request: Request, env: Env): Promise<Response> {
  const tokenId = await authenticate(request, env);
  const { raw } = await readJson(request);
  const transfer = typeof raw === "string" ? readTransfer(raw) : null;
  const policy = transfer && policyFor(env, transfer.chainId, transfer.token);
  if (!transfer || !policy) throw new HttpError(422, "not_sponsored", "This transfer isn't covered");
  const store = quota(env);
  const day = today();
  if (!(await store.take("gs", tokenId, day, gasPerWallet(env), gasTotal(env)))) {
    throw new HttpError(422, "not_sponsored", "Today's covered transfers are used up");
  }
  const outcome = await submit(env, policy, transfer.chainId, raw as string);
  if (outcome.kind === "sent") return json({ sent: true });
  if (outcome.kind === "unknown") throw new HttpError(504, "unknown", "The sponsor didn't answer clearly");
  await store.giveBack("gs", tokenId, day);
  throw new HttpError(422, "refused", outcome.message || "The sponsor didn't take this transfer");
}

// ---------------------------------------------------------------------------------------
// Helpers

function quota(env: Env) {
  // One small object holds every count; it handles far more than this service will see.
  return env.QUOTA.get(env.QUOTA.idFromName("v1"));
}

const dailyMessages = (env: Env) => positive(env.DAILY_MESSAGES, 30);
const globalMessages = (env: Env) => positive(env.GLOBAL_DAILY_MESSAGES, 20_000);
const gasPerWallet = (env: Env) => positive(env.GAS_DAILY_PER_WALLET, 5);
const gasTotal = (env: Env) => positive(env.GAS_DAILY_TOTAL, 200);
const powBits = (env: Env) => Math.min(28, positive(env.POW_BITS, 20));

function positive(value: string | undefined, fallback: number): number {
  const n = Number(value);
  return Number.isFinite(n) && n > 0 ? Math.floor(n) : fallback;
}

function today(): string {
  return new Date().toISOString().slice(0, 10);
}

function nextReset(): number {
  const now = new Date();
  return Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate() + 1);
}

async function readJson(request: Request): Promise<Record<string, unknown>> {
  const length = Number(request.headers.get("Content-Length") ?? "0");
  if (length > 200_000) throw new HttpError(413, "too_long", "Request too large");
  try {
    const value = await request.json();
    if (value && typeof value === "object" && !Array.isArray(value)) return value as Record<string, unknown>;
  } catch {
    // fall through
  }
  throw new HttpError(400, "bad_request", "Expected a JSON object");
}

class HttpError extends Error {
  constructor(readonly status: number, readonly code: string, message: string) {
    super(message);
  }
}

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}

function error(status: number, code: string, message: string): Response {
  return json({ error: { code, message } }, status);
}

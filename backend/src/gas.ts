/**
 * Sponsored gas: Dawny pays the network fee for some token transfers.
 *
 * The app signs a transfer with a gas price of zero and this service passes it to
 * NodeReal's MegaFuel, which pays the fee from Dawny's deposit. The NodeReal key stays
 * here. The transfer is signed on the phone, so nothing in it can be changed on the way.
 *
 * Nothing about a transfer is stored or logged: only how many each anonymous token sent
 * today, which is what keeps one person from using up the deposit.
 */

export interface GasEnv {
  /** NodeReal API key. Without it no transfer is sponsored and the app charges the normal fee. */
  NODEREAL_KEY?: string;
  /** JSON: chain id -> { policy, tokens }. */
  GAS_POLICIES?: string;
  GAS_DAILY_PER_WALLET?: string;
  GAS_DAILY_TOTAL?: string;
  /** Only for tests: stands in for NodeReal. */
  GAS_API?: string;
}

interface Policy {
  policy: string;
  tokens: string[];
}

export interface Transfer {
  chainId: number;
  token: string;
  gas: bigint;
}

/** What the sponsor said about a signed transfer. */
export type Submitted =
  | { kind: "sent" }
  | { kind: "refused"; message: string }
  /** No clear answer: the sponsor may have it. */
  | { kind: "unknown" };

const TESTNETS = [97, 5611];
const TRANSFER = "a9059cbb";
/** A plain token transfer needs about 60,000. */
const MAX_GAS = 150_000n;
const TIMEOUT_MS = 12_000;

export function policyFor(env: GasEnv, chainId: number, token: string): Policy | null {
  if (!env.NODEREAL_KEY || !env.GAS_POLICIES) return null;
  let all: Record<string, Policy>;
  try {
    all = JSON.parse(env.GAS_POLICIES);
  } catch {
    return null;
  }
  const policy = Object.hasOwn(all, String(chainId)) ? all[String(chainId)] : undefined;
  return policy?.tokens.some((t) => t.toLowerCase() === token.toLowerCase()) ? policy : null;
}

/** `transfer(to, amount)` and nothing after it. */
export const isTransferCall = (data: string) => new RegExp(`^0x${TRANSFER}0{24}[0-9a-f]{104}$`, "i").test(data);

/** Whether the sponsor would pay for this transfer, and the nonce it expects. Null when it won't. */
export async function sponsorship(
  env: GasEnv,
  policy: Policy,
  tx: { chainId: number; from: string; token: string; data: string; gas: bigint },
): Promise<{ nonce: string } | null> {
  if (tx.gas <= 0n || tx.gas > MAX_GAS) return null;
  try {
    const [verdict, nonce] = await Promise.all([
      ask(env, policy, tx.chainId, "pm_isSponsorable", [
        { from: tx.from, to: tx.token, value: "0x0", data: tx.data, gas: `0x${tx.gas.toString(16)}` },
      ]),
      ask(env, policy, tx.chainId, "eth_getTransactionCount", [tx.from, "pending"]),
    ]);
    const result = verdict.result as Record<string, unknown> | null | undefined;
    const yes = result?.sponsorable === true || result?.Sponsorable === true;
    if (!yes || typeof nonce.result !== "string" || !/^0x[0-9a-f]{1,16}$/i.test(nonce.result)) return null;
    return { nonce: nonce.result };
  } catch {
    // Not reachable or not making sense: the app falls back to the normal fee.
    return null;
  }
}

export async function submit(env: GasEnv, policy: Policy, chainId: number, raw: string): Promise<Submitted> {
  try {
    const answer = await ask(env, policy, chainId, "eth_sendRawTransaction", [raw]);
    if (typeof answer.result === "string") return { kind: "sent" };
    if (answer.error) {
      const message = String(answer.error.message ?? "").slice(0, 200);
      if (/already known|known transaction/i.test(message)) return { kind: "sent" };
      return { kind: "refused", message };
    }
    return { kind: "unknown" };
  } catch (e) {
    // A 4xx was turned away at the door; anything else may have got through.
    if (e instanceof HttpStatus && e.status >= 400 && e.status < 500) return { kind: "refused", message: "" };
    return { kind: "unknown" };
  }
}

class HttpStatus extends Error {
  constructor(readonly status: number) {
    super(`HTTP ${status}`);
  }
}

async function ask(
  env: GasEnv,
  policy: Policy,
  chainId: number,
  method: string,
  params: unknown[],
): Promise<{ result?: unknown; error?: { message?: unknown } }> {
  const base = env.GAS_API || "https://open-platform-ap.nodereal.io";
  const network = TESTNETS.includes(chainId) ? "megafuel-testnet" : "megafuel";
  const response = await fetch(`${base}/${env.NODEREAL_KEY}/${network}/${chainId}`, {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-MegaFuel-Policy-Uuid": policy.policy },
    body: JSON.stringify({ jsonrpc: "2.0", id: 1, method, params }),
    signal: AbortSignal.timeout(TIMEOUT_MS),
  });
  if (!response.ok) throw new HttpStatus(response.status);
  return await response.json();
}

/**
 * Reads a signed transfer and returns it only if it is exactly what Dawny sponsors: a
 * plain token transfer with a gas price of zero that carries no BNB. Null for anything else.
 */
export function readTransfer(raw: string): Transfer | null {
  if (!/^0x([0-9a-f]{2}){1,1000}$/i.test(raw)) return null;
  const fields = decodeList(hexBytes(raw.slice(2)));
  if (!fields || fields.length !== 9) return null;
  const [, gasPrice, gas, to, value, data, v] = fields;
  if (gasPrice.length !== 0 || value.length !== 0 || to.length !== 20) return null;
  if (!isTransferCall(`0x${hex(data)}`)) return null;
  const gasLimit = number(gas);
  if (gasLimit <= 0n || gasLimit > MAX_GAS) return null;
  // EIP-155: v = chainId * 2 + 35 or 36. Anything lower isn't tied to one network.
  const signed = number(v);
  if (signed < 37n || signed > 1_000_000n) return null;
  return { chainId: Number((signed - 35n) / 2n), token: `0x${hex(to)}`, gas: gasLimit };
}

/** The items of one flat RLP list, or null if the bytes aren't exactly that. */
function decodeList(bytes: Uint8Array): Uint8Array[] | null {
  const outer = header(bytes, 0);
  if (!outer || !outer.list || outer.end !== bytes.length) return null;
  const items: Uint8Array[] = [];
  let at = outer.start;
  while (at < outer.end) {
    const item = header(bytes, at);
    if (!item || item.list || item.end > outer.end) return null;
    items.push(bytes.subarray(item.start, item.end));
    at = item.end;
  }
  return items;
}

function header(bytes: Uint8Array, at: number): { list: boolean; start: number; end: number } | null {
  if (at >= bytes.length) return null;
  const first = bytes[at];
  if (first < 0x80) return { list: false, start: at, end: at + 1 };
  const list = first >= 0xc0;
  const short = first - (list ? 0xc0 : 0x80);
  let start = at + 1;
  let length = short;
  if (short > 55) {
    const size = short - 55;
    if (size > 2 || start + size > bytes.length) return null;
    length = Number(number(bytes.subarray(start, start + size)));
    start += size;
  }
  const end = start + length;
  return end <= bytes.length ? { list, start, end } : null;
}

const hex = (bytes: Uint8Array) => Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
const number = (bytes: Uint8Array) => (bytes.length === 0 ? 0n : BigInt(`0x${hex(bytes)}`));
const hexBytes = (text: string) => Uint8Array.from(text.match(/../g) ?? [], (pair) => parseInt(pair, 16));

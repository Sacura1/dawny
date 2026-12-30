// Checks sponsored transfers against a stand-in for NodeReal. Start the service with:
//   npx wrangler dev --port 8787 --var NODEREAL_KEY:test-key --var GAS_API:http://127.0.0.1:8799
// then: node test/gas.mjs http://127.0.0.1:8787
import { createHash } from "node:crypto";
import { createServer } from "node:http";

const base = process.argv[2] ?? "http://127.0.0.1:8787";
const TOKEN = "0x55d398326f99059fF775485246999027B3197955";
const FROM = "0x1111111111111111111111111111111111111111";
const DATA = "0xa9059cbb" + "0".repeat(24) + "22".repeat(20) + "f".padStart(64, "0");

const seen = [];
let mode = "ok";
const sponsor = createServer((req, res) => {
  let body = "";
  req.on("data", (d) => (body += d));
  req.on("end", () => {
    const { method, params } = JSON.parse(body);
    seen.push({ url: req.url, policy: req.headers["x-megafuel-policy-uuid"], method, params });
    const reply = (value) => res.end(JSON.stringify({ jsonrpc: "2.0", id: 1, ...value }));
    if (mode === "down") return void res.writeHead(503).end("busy");
    if (method === "pm_isSponsorable") return reply({ result: { sponsorable: mode !== "no" } });
    if (method === "eth_getTransactionCount") return reply({ result: "0x7" });
    if (mode === "refuse") return reply({ error: { code: -32000, message: "nonce too low" } });
    reply({ result: "0x" + "ab".repeat(32) });
  });
});
await new Promise((done) => sponsor.listen(8799, "127.0.0.1", done));

const post = async (path, body, token) => {
  const res = await fetch(base + path, {
    method: "POST",
    headers: { "Content-Type": "application/json", ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: JSON.stringify(body),
  });
  return { status: res.status, body: await res.json() };
};
const check = (name, ok, detail) => {
  console.log(`${ok ? "PASS" : "FAIL"}  ${name}${ok ? "" : "  " + JSON.stringify(detail)}`);
  if (!ok) process.exitCode = 1;
};

async function newToken() {
  const { challenge, bits } = await (await fetch(base + "/v1/challenge")).json();
  for (let n = 0; ; n++) {
    const nonce = n.toString(36);
    const hash = createHash("sha256").update(`${challenge}:${nonce}`).digest();
    if (hash.readUInt32BE(0) >>> (32 - bits) === 0) return (await post("/v1/token", { challenge, nonce })).body.token;
  }
}

// A minimal signed legacy transaction; the signature itself is NodeReal's to check.
const item = (hex) => {
  const b = Buffer.from(hex, "hex");
  if (b.length === 1 && b[0] < 0x80) return b;
  return Buffer.concat([b.length < 56 ? Buffer.from([0x80 + b.length]) : Buffer.from([0xb8, b.length]), b]);
};
const num = (n) => (n === 0 ? "" : n.toString(16).padStart(n.toString(16).length + (n.toString(16).length % 2), "0"));
function signed({ gasPrice = 0, gas = 60000, to = TOKEN, value = 0, data = DATA, chainId = 56 } = {}) {
  const fields = [num(7), num(gasPrice), num(gas), to.slice(2), num(value), data.slice(2), num(chainId * 2 + 35), "11".repeat(32), "22".repeat(32)];
  const payload = Buffer.concat(fields.map(item));
  return "0x" + Buffer.concat([Buffer.from([0xf8, payload.length]), payload]).toString("hex");
}

const quote = { chainId: 56, from: FROM, token: TOKEN, data: DATA, gas: "0xea60" };
const token = await newToken();

let r = await post("/v1/gas/quote", quote);
check("quote needs a token", r.status === 401, r);
r = await post("/v1/gas/quote", quote, token);
check("transfer is covered, with the sponsor's nonce", r.body.sponsored === true && r.body.nonce === "0x7", r);
check("asked the right network with the policy", seen.length === 2 && seen.every((s) => s.url === "/test-key/megafuel/56" && s.policy?.startsWith("e65668ea")), seen);

const calls = seen.length;
r = await post("/v1/gas/quote", { ...quote, token: FROM }, token);
check("another token isn't covered", r.body.sponsored === false, r);
r = await post("/v1/gas/quote", { ...quote, chainId: 204 }, token);
check("a network without a policy isn't covered", r.body.sponsored === false, r);
r = await post("/v1/gas/quote", { ...quote, data: "0x095ea7b3" + DATA.slice(10) }, token);
check("an approval isn't covered", r.status === 400, r);
r = await post("/v1/gas/quote", { ...quote, gas: "0xffffff" }, token);
check("a huge gas limit isn't covered", r.body.sponsored === false, r);
check("none of those reached the sponsor", seen.length === calls, seen.slice(calls));

mode = "no";
r = await post("/v1/gas/quote", quote, token);
check("the sponsor can say no", r.body.sponsored === false, r);
mode = "down";
r = await post("/v1/gas/quote", quote, token);
check("a sponsor that's down means the normal fee", r.status === 200 && r.body.sponsored === false, r);

mode = "ok";
const before = seen.length;
for (const [name, tx] of [
  ["with a gas price", { gasPrice: 1 }],
  ["carrying BNB", { value: 1 }],
  ["to another contract", { to: FROM }],
  ["with other call data", { data: "0x095ea7b3" + DATA.slice(10) }],
  ["with extra call data", { data: DATA + "00" }],
  ["for another network", { chainId: 204 }],
  ["with a huge gas limit", { gas: 900000 }],
]) {
  r = await post("/v1/gas/send", { raw: signed(tx) }, token);
  check(`refuses a transaction ${name}`, r.status === 422 && r.body.error.code === "not_sponsored", r);
}
r = await post("/v1/gas/send", { raw: signed() + "00" }, token);
check("refuses trailing bytes", r.status === 422, r);
r = await post("/v1/gas/send", { raw: 5 }, token);
check("refuses something that isn't a transaction", r.status === 422, r);
check("none of those reached the sponsor either", seen.length === before, seen.slice(before));

mode = "refuse";
r = await post("/v1/gas/send", { raw: signed() }, token);
check("a refusal is passed on", r.status === 422 && r.body.error.code === "refused" && r.body.error.message === "nonce too low", r);
mode = "down";
r = await post("/v1/gas/send", { raw: signed() }, token);
check("no clear answer is never called a refusal", r.status === 504 && r.body.error.code === "unknown", r);
mode = "ok";
let sent = 0;
for (let i = 0; i < 6; i++) if ((await post("/v1/gas/send", { raw: signed() }, token)).status === 200) sent++;
check("stops at the wallet's daily limit (5, one used above)", sent === 4, sent);
check("the transfer is passed on unchanged", seen.at(-1).params[0] === signed(), seen.at(-1));
r = await post("/v1/gas/quote", quote, token);
check("no more offers after the limit", r.body.sponsored === false, r);
r = await post("/v1/gas/quote", quote, await newToken());
check("another wallet still has its own", r.body.sponsored === true, r);

sponsor.close();

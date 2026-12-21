// End-to-end check against a running service: `node test/smoke.mjs http://localhost:8787`
import { createHash } from "node:crypto";

const base = process.argv[2] ?? "http://localhost:8787";
const call = async (path, init = {}) => {
  const res = await fetch(base + path, init);
  return { status: res.status, body: await res.json() };
};
const post = (path, body, token) =>
  call(path, {
    method: "POST",
    headers: { "Content-Type": "application/json", ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: JSON.stringify(body),
  });

function zeroBits(buf) {
  let bits = 0;
  for (const b of buf) {
    if (b === 0) { bits += 8; continue; }
    return bits + Math.clz32(b) - 24;
  }
  return bits;
}

function solve(challenge, bits) {
  for (let n = 0; ; n++) {
    const nonce = n.toString(36);
    if (zeroBits(createHash("sha256").update(`${challenge}:${nonce}`).digest()) >= bits) return nonce;
  }
}

const check = (name, ok, detail) => {
  console.log(`${ok ? "PASS" : "FAIL"}  ${name}${ok ? "" : "  " + JSON.stringify(detail)}`);
  if (!ok) process.exitCode = 1;
};

const ch = await call("/v1/challenge");
check("challenge issued", ch.status === 200 && ch.body.bits > 0, ch);
const started = Date.now();
const nonce = solve(ch.body.challenge, ch.body.bits);
console.log(`      solved ${ch.body.bits} bits in ${Date.now() - started} ms`);

const bad = await post("/v1/token", { challenge: ch.body.challenge, nonce: "nope" });
check("wrong proof refused", bad.status === 400 && bad.body.error.code === "bad_proof", bad);

const tok = await post("/v1/token", { challenge: ch.body.challenge, nonce });
check("token issued", tok.status === 200 && typeof tok.body.token === "string", tok);
const token = tok.body.token;

const replay = await post("/v1/token", { challenge: ch.body.challenge, nonce });
check("challenge can't be reused", replay.status === 409, replay);

// Change the signature's first character, which always alters the decoded bytes.
const [issuedPart, idPart, sigPart] = ch.body.challenge.split(".");
const flipped = (sigPart[0] === "A" ? "B" : "A") + sigPart.slice(1);
const forged = await post("/v1/token", { challenge: `${issuedPart}.${idPart}.${flipped}`, nonce });
check("tampered challenge refused", forged.status === 400, forged);

const noAuth = await call("/v1/credits", { headers: { Authorization: "Bearer abc.def" } });
check("bad token refused", noAuth.status === 401, noAuth);

const before = await call("/v1/credits", { headers: { Authorization: `Bearer ${token}` } });
check("credits readable", before.status === 200 && before.body.credits.left === before.body.credits.limit, before);

const malformed = await post("/v1/chat", { messages: [{ role: "assistant", text: "hi" }] }, token);
check("conversation must end with the user", malformed.status === 400, malformed);

const reply = await post("/v1/chat", { context: "Active wallet: Main", messages: [{ role: "user", text: "What's in my wallet?" }] }, token);
console.log(`      chat -> ${reply.status} ${JSON.stringify(reply.body).slice(0, 200)}`);

const after = await call("/v1/credits", { headers: { Authorization: `Bearer ${token}` } });
if (reply.status === 200) {
  check("answer counted", after.body.credits.left === before.body.credits.left - 1, after);
} else {
  check("failed answer not counted", after.body.credits.left === before.body.credits.left, after);
}

const noReason = await post("/v1/reports", { reply: "Some answer" }, token);
check("report needs a reason", noReason.status === 400, noReason);
const unsigned = await post("/v1/reports", { reason: "harmful", reply: "Some answer" });
check("report needs a token", unsigned.status === 401, unsigned);
const report = await post("/v1/reports", { reason: "wrong", reply: "Some answer", question: "What's in my wallet?" }, token);
check("reply reported", report.status === 201 && typeof report.body.id === "string", report);
const peek = await call("/v1/reports", { headers: { Authorization: "Bearer not-the-admin" } });
check("reports need the admin token", peek.status === 401 || peek.status === 503, peek);

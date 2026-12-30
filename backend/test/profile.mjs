// Checks the agent's public profile. Start the service first, with an ID:
//   npx wrangler dev --port 8787 --var AGENT_ID:123
import { readFileSync } from "node:fs";
const base = process.argv[2] ?? "http://127.0.0.1:8787";
let failed = 0;
const check = (name, ok) => { console.log(`${ok ? "ok  " : "FAIL"} ${name}`); if (!ok) failed++; };
const saved = JSON.parse(readFileSync(new URL("../agent/profile.json", import.meta.url), "utf8"));
const response = await fetch(`${base}/.well-known/agent-registration.json`);
const profile = await response.json();
check("the profile is public", response.status === 200);
const { registrations, ...rest } = profile;
check("it's the same as the registered one", JSON.stringify(rest) === JSON.stringify(saved));
check("it names its ID and registry", registrations?.length === 1 && registrations[0].agentId === 123 &&
  registrations[0].agentRegistry === "eip155:56:0x8004A169FB4a3325136EB29fA0ceB6D2e539a432");
process.exit(failed ? 1 : 0);

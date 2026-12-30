// Prints the call that puts profile.json in BNB Chain's Identity Registry.
//   node agent/calldata.mjs            register a new agent
//   node agent/calldata.mjs <agentId>  update the profile of a registered one
import { readFileSync } from "node:fs";

const profile = JSON.parse(readFileSync(new URL("./profile.json", import.meta.url), "utf8"));
const id = process.argv[2];
if (id) {
  profile.registrations = [
    { agentId: Number(id), agentRegistry: "eip155:56:0x8004A169FB4a3325136EB29fA0ceB6D2e539a432" },
  ];
}
const uri = Buffer.from("data:application/json;base64," + Buffer.from(JSON.stringify(profile)).toString("base64"));
const word = (n) => BigInt(n).toString(16).padStart(64, "0");
const text = word(uri.length) + uri.toString("hex").padEnd(Math.ceil(uri.length / 32) * 64, "0");
// register(string) and setAgentURI(uint256,string)
console.log(id ? "0x0af28bd3" + word(id) + word(64) + text : "0xf2c298be" + word(32) + text);

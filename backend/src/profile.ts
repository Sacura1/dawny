/**
 * The agent's public profile on BNB Chain (ERC-8004). The same text is stored in the
 * Identity Registry, where the app reads it to check it's talking to the right service.
 */
import profile from "../agent/profile.json";

/** BNB Chain's Identity Registry on BNB Smart Chain. */
export const REGISTRY = "eip155:56:0x8004A169FB4a3325136EB29fA0ceB6D2e539a432";

/** The profile with its ID, which shows that this address belongs to the registered agent. */
export function registration(agentId: string | undefined): object | null {
  if (!agentId || !/^\d{1,15}$/.test(agentId)) return null;
  return { ...profile, registrations: [{ agentId: Number(agentId), agentRegistry: REGISTRY }] };
}

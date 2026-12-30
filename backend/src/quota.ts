import { DurableObject } from "cloudflare:workers";

/**
 * Message counts per token per day, and the solved challenges that are still fresh.
 * Durable Objects run one request at a time, so read-then-write here can't race.
 */
export class Quota extends DurableObject {
  private sql: SqlStorage;

  constructor(ctx: DurableObjectState, env: unknown) {
    super(ctx, env as never);
    this.sql = ctx.storage.sql;
    this.sql.exec("CREATE TABLE IF NOT EXISTS usage (k TEXT PRIMARY KEY, day TEXT NOT NULL, n INTEGER NOT NULL)");
    this.sql.exec("CREATE TABLE IF NOT EXISTS challenges (c TEXT PRIMARY KEY, exp INTEGER NOT NULL)");
    this.sql.exec(
      "CREATE TABLE IF NOT EXISTS requests (id TEXT PRIMARY KEY, created INTEGER NOT NULL, kind TEXT NOT NULL, contact TEXT NOT NULL, wallet TEXT, details TEXT)",
    );
    this.sql.exec(
      "CREATE TABLE IF NOT EXISTS reports (id TEXT PRIMARY KEY, created INTEGER NOT NULL, reason TEXT NOT NULL, reply TEXT NOT NULL, question TEXT, note TEXT)",
    );
  }

  /**
   * Stores a privacy request from the website. Requests older than [keepMs] are deleted
   * first; false when today's cap for everyone is reached.
   */
  addRequest(
    request: { id: string; kind: string; contact: string; wallet: string | null; details: string | null },
    day: string,
    dailyCap: number,
    keepMs: number,
  ): boolean {
    const now = Date.now();
    this.sql.exec("DELETE FROM requests WHERE created < ?", now - keepMs);
    if (this.count("r", day) >= dailyCap) return false;
    this.bump("r", day, 1);
    this.sql.exec(
      "INSERT INTO requests (id, created, kind, contact, wallet, details) VALUES (?, ?, ?, ?, ?, ?)",
      request.id,
      now,
      request.kind,
      request.contact,
      request.wallet,
      request.details,
    );
    return true;
  }

  listRequests(): Record<string, unknown>[] {
    return this.sql.exec("SELECT id, created, kind, contact, wallet, details FROM requests ORDER BY created DESC LIMIT 500").toArray();
  }

  /** Removes a request once it has been handled. */
  removeRequest(id: string): boolean {
    const found = this.sql.exec("SELECT 1 FROM requests WHERE id = ?", id).toArray().length > 0;
    this.sql.exec("DELETE FROM requests WHERE id = ?", id);
    return found;
  }

  /**
   * Stores a reported reply. Reports older than [keepMs] are deleted first; false when the
   * install or everyone together has reached today's cap. The token id is only counted,
   * never stored with the report.
   */
  addReport(
    report: { id: string; reason: string; reply: string; question: string | null; note: string | null },
    tokenId: string,
    day: string,
    perInstall: number,
    overall: number,
    keepMs: number,
  ): boolean {
    const now = Date.now();
    this.sql.exec("DELETE FROM reports WHERE created < ?", now - keepMs);
    if (this.count(`rp:${tokenId}`, day) >= perInstall || this.count("rp", day) >= overall) return false;
    this.bump(`rp:${tokenId}`, day, 1);
    this.bump("rp", day, 1);
    this.sql.exec(
      "INSERT INTO reports (id, created, reason, reply, question, note) VALUES (?, ?, ?, ?, ?, ?)",
      report.id,
      now,
      report.reason,
      report.reply,
      report.question,
      report.note,
    );
    return true;
  }

  listReports(): Record<string, unknown>[] {
    return this.sql.exec("SELECT id, created, reason, reply, question, note FROM reports ORDER BY created DESC LIMIT 500").toArray();
  }

  /** Removes a report once it has been reviewed. */
  removeReport(id: string): boolean {
    const found = this.sql.exec("SELECT 1 FROM reports WHERE id = ?", id).toArray().length > 0;
    this.sql.exec("DELETE FROM reports WHERE id = ?", id);
    return found;
  }

  /** True the first time a challenge is redeemed, false after that. */
  claimChallenge(challenge: string, expiresAt: number): boolean {
    this.sql.exec("DELETE FROM challenges WHERE exp < ?", Date.now());
    const seen = this.sql.exec("SELECT 1 FROM challenges WHERE c = ?", challenge).toArray();
    if (seen.length > 0) return false;
    this.sql.exec("INSERT INTO challenges (c, exp) VALUES (?, ?)", challenge, expiresAt);
    return true;
  }

  used(tokenId: string, day: string): number {
    return this.count(`u:${tokenId}`, day);
  }

  /** Counts one message, unless the token or everyone together is out for the day. */
  consume(
    tokenId: string,
    day: string,
    perToken: number,
    overall: number,
  ): { ok: true; used: number } | { ok: false; reason: "user" | "global"; used: number } {
    this.prune(day);
    const used = this.count(`u:${tokenId}`, day);
    if (used >= perToken) return { ok: false, reason: "user", used };
    if (this.count("g", day) >= overall) return { ok: false, reason: "global", used };
    this.bump(`u:${tokenId}`, day, 1);
    this.bump("g", day, 1);
    return { ok: true, used: used + 1 };
  }

  /** Gives back a message that didn't get an answer. */
  refund(tokenId: string, day: string): void {
    this.bump(`u:${tokenId}`, day, -1);
    this.bump("g", day, -1);
  }

  /** Whether [tokenId] and everyone together are both still under today's limits for [kind]. */
  hasRoom(kind: string, tokenId: string, day: string, perToken: number, overall: number): boolean {
    return this.count(`${kind}:${tokenId}`, day) < perToken && this.count(kind, day) < overall;
  }

  /** Counts one use of [kind], or returns false when there's no room left today. */
  take(kind: string, tokenId: string, day: string, perToken: number, overall: number): boolean {
    this.prune(day);
    if (!this.hasRoom(kind, tokenId, day, perToken, overall)) return false;
    this.bump(`${kind}:${tokenId}`, day, 1);
    this.bump(kind, day, 1);
    return true;
  }

  /** Returns a use that didn't happen. */
  giveBack(kind: string, tokenId: string, day: string): void {
    this.bump(`${kind}:${tokenId}`, day, -1);
    this.bump(kind, day, -1);
  }

  private count(key: string, day: string): number {
    const row = this.sql.exec("SELECT n FROM usage WHERE k = ? AND day = ?", key, day).toArray()[0];
    return row ? Number(row.n) : 0;
  }

  private bump(key: string, day: string, by: number): void {
    this.sql.exec(
      `INSERT INTO usage (k, day, n) VALUES (?, ?, MAX(0, ?))
       ON CONFLICT(k) DO UPDATE SET n = CASE WHEN day = excluded.day THEN MAX(0, n + ?) ELSE MAX(0, ?) END, day = excluded.day`,
      key,
      day,
      by,
      by,
      by,
    );
  }

  /** Yesterday's counts are worthless; drop them now and then. */
  private prune(day: string): void {
    if (Math.random() < 0.02) this.sql.exec("DELETE FROM usage WHERE day <> ?", day);
  }
}

/**
 * Founder code administration. Run by an operator, never by the API.
 *
 *   npm run founder-code -- status
 *   npm run founder-code -- provision --out /secure/place/founder-code.txt
 *   npm run founder-code -- revoke --confirm
 *
 * In a built container: node dist/premium/admin.js <command> ...
 *
 * It needs DATABASE_OWNER_URL (the owner role) and REDEMPTION_CODE_PEPPER (the
 * same value the API uses). Having those is what makes someone an administrator:
 * there is no HTTP endpoint for any of this.
 *
 * The code is written once, to a new file only the current OS user can read. It
 * is never printed, logged or stored; the database keeps only its HMAC.
 */
import { open, unlink } from "node:fs/promises";
import path from "node:path";
import pg from "pg";
import { decodePepper, generateFounderCode, hashCode, normalizeCode } from "./codes.ts";

export interface FounderCodeStatus {
  id: string;
  status: "available" | "redeemed" | "revoked";
  createdAt: Date;
  redeemedAt: Date | null;
  redeemedByUserId: string | null;
  revokedAt: Date | null;
}

export class AdminError extends Error {}

async function inTransaction<T>(pool: pg.Pool, fn: (client: pg.PoolClient) => Promise<T>): Promise<T> {
  const client = await pool.connect();
  try {
    await client.query("BEGIN");
    const result = await fn(client);
    await client.query("COMMIT");
    return result;
  } catch (error) {
    await client.query("ROLLBACK").catch(() => undefined);
    throw error;
  } finally {
    client.release();
  }
}

export async function founderCodeStatus(pool: pg.Pool): Promise<FounderCodeStatus[]> {
  const rows = await pool.query<{
    id: string;
    status: FounderCodeStatus["status"];
    created_at: Date;
    redeemed_at: Date | null;
    redeemed_by_user_id: string | null;
    revoked_at: Date | null;
  }>(
    `SELECT id, status, created_at, redeemed_at, redeemed_by_user_id, revoked_at
       FROM redemption_codes WHERE entitlement_type = 'founder_lifetime' ORDER BY created_at`,
  );
  return rows.rows.map((row) => ({
    id: row.id,
    status: row.status,
    createdAt: row.created_at,
    redeemedAt: row.redeemed_at,
    redeemedByUserId: row.redeemed_by_user_id,
    revokedAt: row.revoked_at,
  }));
}

/**
 * Creates the founder code, refusing if one that isn't revoked already exists.
 * The file is written before the transaction commits and removed if it fails, so
 * there is never a stored hash without a saved code, or the other way round.
 */
export async function provisionFounderCode(
  pool: pg.Pool,
  pepper: Buffer,
  outFile: string,
  generate: () => string = generateFounderCode,
): Promise<{ id: string; file: string }> {
  const file = path.resolve(outFile);
  let wroteFile = false;
  try {
    return await inTransaction(pool, async (client) => {
      // Serialise provisioning; the unique index is the final guard.
      await client.query("SELECT pg_advisory_xact_lock(hashtextextended('founder_code_provision', 0))");
      const existing = await client.query<{ id: string; status: string }>(
        "SELECT id, status FROM redemption_codes WHERE entitlement_type = 'founder_lifetime' AND status <> 'revoked'",
      );
      if (existing.rows[0]) {
        throw new AdminError(
          `A founder code already exists (id ${existing.rows[0].id}, ${existing.rows[0].status}). ` +
            "Revoke it first if you really need a new one.",
        );
      }
      const code = generate();
      const body = normalizeCode(code);
      if (!body) throw new AdminError("Generated code failed validation.");
      const inserted = await client.query<{ id: string }>(
        "INSERT INTO redemption_codes (code_hash, entitlement_type) VALUES ($1, 'founder_lifetime') RETURNING id",
        [hashCode(body, pepper)],
      );
      const id = inserted.rows[0]!.id;
      await client.query("INSERT INTO premium_audit_events (code_id, event) VALUES ($1, 'founder_code_provisioned')", [id]);
      // 'wx' refuses to overwrite an existing file; 0600 keeps it private to this OS user.
      const handle = await open(file, "wx", 0o600);
      wroteFile = true;
      try {
        await handle.writeFile(
          `${code}\n\n` +
            "Ascend founder lifetime code. Single use. Store it in a password manager,\n" +
            "then delete this file. It can't be recovered: the server keeps only a hash.\n",
        );
      } finally {
        await handle.close();
      }
      return { id, file };
    });
  } catch (error) {
    // Nothing was committed, so a written code would be useless: remove it.
    if (wroteFile) await unlink(file).catch(() => undefined);
    throw error;
  }
}

/**
 * Revokes the current founder code. If it was redeemed, the lifetime entitlement
 * it created is revoked too; this is the only path that can change one.
 */
export async function revokeFounderCode(pool: pg.Pool): Promise<{ id: string; entitlementRevoked: boolean } | null> {
  return inTransaction(pool, async (client) => {
    await client.query("SELECT set_config('ascend.founder_admin', 'on', true)");
    const code = await client.query<{ id: string; redeemed_by_user_id: string | null }>(
      `UPDATE redemption_codes SET status = 'revoked', revoked_at = now()
        WHERE entitlement_type = 'founder_lifetime' AND status <> 'revoked'
        RETURNING id, redeemed_by_user_id`,
    );
    const row = code.rows[0];
    if (!row) return null;
    await client.query("INSERT INTO premium_audit_events (code_id, event) VALUES ($1, 'founder_code_revoked')", [row.id]);
    const entitlement = await client.query<{ user_id: string }>(
      `UPDATE premium_entitlements SET status = 'revoked'
        WHERE redemption_code_id = $1 AND status = 'active' RETURNING user_id`,
      [row.id],
    );
    if (entitlement.rows[0]) {
      await client.query(
        "INSERT INTO premium_audit_events (user_id, code_id, event) VALUES ($1, $2, 'founder_entitlement_revoked')",
        [entitlement.rows[0].user_id, row.id],
      );
    }
    return { id: row.id, entitlementRevoked: entitlement.rows.length > 0 };
  });
}

async function main(argv: string[]) {
  const [command, ...rest] = argv;
  const ownerUrl = process.env.DATABASE_OWNER_URL;
  if (!ownerUrl) throw new AdminError("Set DATABASE_OWNER_URL (the owner role).");
  const pool = new pg.Pool({ connectionString: ownerUrl, max: 1 });
  try {
    if (command === "status") {
      const codes = await founderCodeStatus(pool);
      if (codes.length === 0) console.log("No founder code has been provisioned.");
      for (const code of codes) {
        console.log(
          `${code.id}  ${code.status}  created ${code.createdAt.toISOString()}` +
            (code.redeemedAt ? `  redeemed ${code.redeemedAt.toISOString()} by user ${code.redeemedByUserId ?? "(deleted)"}` : "") +
            (code.revokedAt ? `  revoked ${code.revokedAt.toISOString()}` : ""),
        );
      }
    } else if (command === "provision") {
      const pepper = decodePepper(process.env.REDEMPTION_CODE_PEPPER);
      if (!pepper) throw new AdminError("Set REDEMPTION_CODE_PEPPER to the same value the API uses (base64, 32+ bytes).");
      const outIndex = rest.indexOf("--out");
      const out = outIndex >= 0 ? rest[outIndex + 1] : undefined;
      if (!out) throw new AdminError("Give a new file to write the code to: provision --out <file>");
      const result = await provisionFounderCode(pool, pepper, out);
      console.log(`Founder code ${result.id} created and written to ${result.file} (readable only by you).`);
      console.log("Move it into a password manager and delete the file. It is not shown anywhere else.");
    } else if (command === "revoke") {
      if (!rest.includes("--confirm")) throw new AdminError("This revokes the founder code and any lifetime access it gave. Add --confirm.");
      const result = await revokeFounderCode(pool);
      console.log(
        result
          ? `Revoked founder code ${result.id}${result.entitlementRevoked ? " and the lifetime entitlement it created" : ""}.`
          : "There was no active founder code to revoke.",
      );
    } else {
      throw new AdminError("Usage: founder-code status | provision --out <file> | revoke --confirm");
    }
  } finally {
    await pool.end();
  }
}

if (import.meta.url === `file://${process.argv[1]}`) {
  main(process.argv.slice(2)).catch((error: unknown) => {
    console.error(error instanceof AdminError ? error.message : `Failed: ${(error as Error).message}`);
    process.exitCode = 1;
  });
}

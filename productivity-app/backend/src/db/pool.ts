import pg from "pg";

// Return DATE columns as 'YYYY-MM-DD' strings and TIME as 'HH:MM:SS' strings,
// never as JS Dates: local calendar values must not be shifted by the server's zone.
pg.types.setTypeParser(1082, (value) => value);
// int8 (count(*), sums) fits comfortably in a JS number for our value ranges.
pg.types.setTypeParser(20, (value) => Number.parseInt(value, 10));
pg.types.setTypeParser(1700, (value) => Number.parseFloat(value));

export type Client = pg.PoolClient;

export interface Database {
  /** Runtime pool: non-owner role, subject to row-level security. */
  api: pg.Pool;
  /** Owner pool: migrations and privileged jobs only. */
  owner: pg.Pool;
  close(): Promise<void>;
}

export function createDatabase(apiUrl: string, ownerUrl: string, max = 20): Database {
  const api = new pg.Pool({ connectionString: apiUrl, max, idleTimeoutMillis: 30_000, statement_timeout: 15_000 });
  const owner = new pg.Pool({ connectionString: ownerUrl, max: 4, idleTimeoutMillis: 30_000 });
  return {
    api,
    owner,
    async close() {
      await Promise.all([api.end(), owner.end()]);
    },
  };
}

export interface RlsIdentity {
  userId?: string | undefined;
  clerkUserId?: string | undefined;
}

/**
 * Runs `fn` in a transaction whose row-level-security context is the given user.
 * Every query that touches private data goes through here.
 */
export async function withUser<T>(pool: pg.Pool, identity: RlsIdentity, fn: (client: Client) => Promise<T>): Promise<T> {
  const client = await pool.connect();
  try {
    await client.query("BEGIN");
    await client.query("SELECT set_config('app.user_id', $1, true), set_config('app.clerk_user_id', $2, true)", [
      identity.userId ?? "",
      identity.clerkUserId ?? "",
    ]);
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

/** Privileged transaction (owner role). Only for jobs that must cross users. */
export async function withOwner<T>(pool: pg.Pool, fn: (client: Client) => Promise<T>): Promise<T> {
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

export function isUniqueViolation(error: unknown, constraint?: string): boolean {
  if (typeof error !== "object" || error === null) return false;
  const pgError = error as { code?: string; constraint?: string };
  return pgError.code === "23505" && (constraint === undefined || pgError.constraint === constraint);
}

import pg from "pg";
import { migrate } from "../src/db/migrate.ts";

/**
 * Recreates the test database from scratch and applies every migration, so
 * integration tests always run against the real schema, RLS policies and grants.
 * Needs TEST_DATABASE_OWNER_URL (a role with CREATEDB) and TEST_DATABASE_URL
 * (the non-owner runtime role). See docs/TESTING.md.
 */
export default async function setup() {
  const ownerUrl = process.env.TEST_DATABASE_OWNER_URL;
  if (!ownerUrl || !process.env.TEST_DATABASE_URL) {
    throw new Error("Set TEST_DATABASE_OWNER_URL and TEST_DATABASE_URL (see docs/TESTING.md)");
  }
  const url = new URL(ownerUrl);
  const name = url.pathname.slice(1);
  if (!/^[a-z_][a-z0-9_]*_test$/.test(name)) throw new Error("Refusing to recreate a database whose name doesn't end in _test");
  const admin = new URL(ownerUrl);
  admin.pathname = "/postgres";
  const client = new pg.Client({ connectionString: admin.toString() });
  await client.connect();
  await client.query(`DROP DATABASE IF EXISTS ${name} WITH (FORCE)`);
  await client.query(`CREATE DATABASE ${name}`);
  await client.end();
  await migrate(ownerUrl);
}

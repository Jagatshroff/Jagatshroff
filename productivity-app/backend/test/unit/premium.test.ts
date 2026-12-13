import { describe, expect, it } from "vitest";
import { CODE_BODY_LENGTH, decodePepper, generateFounderCode, hashCode, normalizeCode } from "../../src/premium/codes.ts";
import { combineEntitlements, type EntitlementRow } from "../../src/premium/entitlements.ts";

const pepper = Buffer.alloc(32, 7);
const NOW = new Date("2026-12-13T12:00:00Z");

describe("founder codes", () => {
  it("are long, random and formatted in readable groups", () => {
    const a = generateFounderCode();
    const b = generateFounderCode();
    expect(a).toMatch(/^ASCEND-FOUNDER-([0-9A-HJKMNP-TV-Z]{4}-){7}[0-9A-HJKMNP-TV-Z]{4}$/);
    expect(a).not.toBe(b);
    expect(normalizeCode(a)).toHaveLength(CODE_BODY_LENGTH);
  });

  it("normalises case, spacing, hyphens, the prefix and look-alike letters", () => {
    const code = generateFounderCode(() => Buffer.alloc(20, 0));
    const body = normalizeCode(code)!;
    expect(body).toBe("0".repeat(32));
    expect(normalizeCode(code.toLowerCase())).toBe(body);
    expect(normalizeCode(body)).toBe(body);
    expect(normalizeCode(` ascend founder ${"oooo ".repeat(8)}`)).toBe(body);
  });

  it("rejects anything that can't be a code", () => {
    expect(normalizeCode("")).toBeNull();
    expect(normalizeCode("ADMIN")).toBeNull();
    expect(normalizeCode("FOUNDER")).toBeNull();
    expect(normalizeCode("LIFETIME")).toBeNull();
    expect(normalizeCode("ASCEND-FOUNDER-UUUU")).toBeNull();
    expect(normalizeCode("x".repeat(500))).toBeNull();
  });

  it("hashes with the pepper, so the same code under another pepper doesn't match", () => {
    const body = normalizeCode(generateFounderCode())!;
    expect(hashCode(body, pepper)).toHaveLength(32);
    expect(hashCode(body, pepper).equals(hashCode(body, Buffer.alloc(32, 8)))).toBe(false);
  });

  it("requires a pepper of at least 32 bytes", () => {
    expect(decodePepper(undefined)).toBeNull();
    expect(decodePepper(Buffer.alloc(16).toString("base64"))).toBeNull();
    expect(decodePepper(Buffer.alloc(32).toString("base64"))).toHaveLength(32);
  });
});

describe("combining entitlements", () => {
  const play = (type: EntitlementRow["type"], status: EntitlementRow["status"], days: number): EntitlementRow => ({
    type,
    source: "google_play",
    status,
    expires_at: new Date(NOW.getTime() + days * 86_400_000),
  });
  const founder: EntitlementRow = { type: "founder_lifetime", source: "founder_code", status: "active", expires_at: null };

  it("gives nothing without an entitlement", () => {
    expect(combineEntitlements([], NOW).hasPremium).toBe(false);
  });

  it("founder lifetime wins and never expires", () => {
    const status = combineEntitlements([play("google_play_yearly", "active", 30), founder], new Date("2090-01-01"));
    expect(status).toMatchObject({ hasPremium: true, entitlementType: "founder_lifetime", source: "founder_code", expiresAt: null });
  });

  it("keeps founder access when every subscription has expired or was cancelled", () => {
    const status = combineEntitlements([play("google_play_monthly", "expired", -3), play("google_play_yearly", "revoked", 100), founder], NOW);
    expect(status.entitlementType).toBe("founder_lifetime");
  });

  it("counts a subscription only while it is active and unexpired", () => {
    expect(combineEntitlements([play("google_play_monthly", "active", 10)], NOW)).toMatchObject({ hasPremium: true, entitlementType: "google_play_monthly" });
    expect(combineEntitlements([play("google_play_monthly", "active", -1)], NOW).hasPremium).toBe(false);
    expect(combineEntitlements([play("google_play_yearly", "revoked", 100)], NOW).hasPremium).toBe(false);
  });

  it("picks the subscription that lasts longest", () => {
    const status = combineEntitlements([play("google_play_monthly", "active", 10), play("google_play_yearly", "active", 200)], NOW);
    expect(status.entitlementType).toBe("google_play_yearly");
  });

  it("ignores a revoked founder entitlement", () => {
    expect(combineEntitlements([{ ...founder, status: "revoked" }], NOW).hasPremium).toBe(false);
  });
});

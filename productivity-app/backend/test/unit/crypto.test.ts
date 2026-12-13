import { randomBytes } from "node:crypto";
import { describe, expect, it } from "vitest";
import { FieldCipher } from "../../src/lib/crypto.ts";

describe("field encryption", () => {
  const cipher = new FieldCipher(randomBytes(32).toString("base64"));

  it("round-trips text and never stores plaintext", () => {
    const sealed = cipher.encrypt("late-night scrolling", "user-a");
    expect(sealed.includes(Buffer.from("scrolling"))).toBe(false);
    expect(cipher.decrypt(sealed, "user-a")).toBe("late-night scrolling");
  });

  it("uses a fresh IV each time", () => {
    expect(cipher.encrypt("same", "u").equals(cipher.encrypt("same", "u"))).toBe(false);
  });

  it("fails when a ciphertext is moved to another user", () => {
    const sealed = cipher.encrypt("secret", "user-a");
    expect(() => cipher.decrypt(sealed, "user-b")).toThrow();
  });

  it("detects tampering", () => {
    const sealed = cipher.encrypt("secret", "user-a");
    sealed[sealed.length - 1] = sealed[sealed.length - 1]! ^ 1;
    expect(() => cipher.decrypt(sealed, "user-a")).toThrow();
  });

  it("rejects keys of the wrong size", () => {
    expect(() => new FieldCipher(randomBytes(16).toString("base64"))).toThrow();
  });
});

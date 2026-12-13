import { createHmac, randomBytes } from "node:crypto";

/**
 * Founder redemption codes.
 *
 * A code is 20 random bytes (160 bits) from the OS CSPRNG, written in Crockford
 * base32 (no I, L, O or U, so it reads aloud and types cleanly) and grouped:
 *
 *   ASCEND-FOUNDER-7K2M-Q9XD-...-H4TB   (8 groups of 4)
 *
 * Only an HMAC-SHA256 of the normalised body, keyed with a server-side pepper,
 * is stored. A copy of the database alone can't confirm a guess, and 160 bits
 * can't be guessed online anyway; a slow password hash would add nothing.
 */

const ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
const PREFIX = "ASCENDFOUNDER";
export const CODE_BODY_LENGTH = 32;
const BODY = /^[0-9A-HJKMNP-TV-Z]{32}$/;

function encode(bytes: Buffer): string {
  let bits = 0;
  let value = 0;
  let out = "";
  for (const byte of bytes) {
    value = (value << 8) | byte;
    bits += 8;
    while (bits >= 5) {
      out += ALPHABET[(value >>> (bits - 5)) & 31];
      bits -= 5;
    }
    value &= (1 << bits) - 1;
  }
  if (bits > 0) out += ALPHABET[(value << (5 - bits)) & 31];
  return out;
}

/** A new founder code, formatted for a person to copy. */
export function generateFounderCode(random: (size: number) => Buffer = randomBytes): string {
  const body = encode(random(20));
  const groups = body.match(/.{4}/g) ?? [];
  return `ASCEND-FOUNDER-${groups.join("-")}`;
}

/**
 * Turns whatever a person typed into the canonical body, or null when it can't
 * be a founder code. Case, spaces, hyphens and the prefix are optional, and the
 * look-alike letters O, I and L are read as 0, 1 and 1, as Crockford intends.
 */
export function normalizeCode(input: string): string | null {
  let value = input.normalize("NFKC").toUpperCase().replace(/[\s\-_]/g, "");
  if (value.startsWith(PREFIX)) value = value.slice(PREFIX.length);
  value = value.replace(/O/g, "0").replace(/[IL]/g, "1");
  return BODY.test(value) ? value : null;
}

export function hashCode(body: string, pepper: Buffer): Buffer {
  return createHmac("sha256", pepper).update(`founder:${body}`).digest();
}

/** Reads REDEMPTION_CODE_PEPPER (base64, at least 32 bytes). */
export function decodePepper(value: string | undefined): Buffer | null {
  if (!value) return null;
  const pepper = Buffer.from(value, "base64");
  return pepper.length >= 32 ? pepper : null;
}

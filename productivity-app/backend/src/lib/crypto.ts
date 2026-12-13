import { createCipheriv, createDecipheriv, randomBytes } from "node:crypto";

const VERSION = 1;

/**
 * AES-256-GCM for sensitive free text (Break the Cycle labels and notes).
 * Layout: version(1) | iv(12) | tag(16) | ciphertext. The user id is bound as
 * additional authenticated data, so a ciphertext copied to another user's row
 * fails to decrypt.
 */
export class FieldCipher {
  private readonly key: Buffer;

  constructor(base64Key: string) {
    this.key = Buffer.from(base64Key, "base64");
    if (this.key.length !== 32) throw new Error("field encryption key must be 32 bytes");
  }

  encrypt(plaintext: string, userId: string): Buffer {
    const iv = randomBytes(12);
    const cipher = createCipheriv("aes-256-gcm", this.key, iv);
    cipher.setAAD(Buffer.from(userId));
    const body = Buffer.concat([cipher.update(plaintext, "utf8"), cipher.final()]);
    return Buffer.concat([Buffer.from([VERSION]), iv, cipher.getAuthTag(), body]);
  }

  decrypt(payload: Buffer, userId: string): string {
    if (payload.length < 29 || payload[0] !== VERSION) throw new Error("unsupported ciphertext");
    const iv = payload.subarray(1, 13);
    const tag = payload.subarray(13, 29);
    const decipher = createDecipheriv("aes-256-gcm", this.key, iv);
    decipher.setAAD(Buffer.from(userId));
    decipher.setAuthTag(tag);
    return Buffer.concat([decipher.update(payload.subarray(29)), decipher.final()]).toString("utf8");
  }
}

import { generateKeyPairSync, randomBytes } from "node:crypto";
import { describe, expect, it } from "vitest";
import { InvalidSshKeyError, parseSshPublicKey } from "./ssh-keys.js";

function sshString(bytes: Buffer): Buffer {
  const len = Buffer.alloc(4);
  len.writeUInt32BE(bytes.length, 0);
  return Buffer.concat([len, bytes]);
}

function encodeOpenSshRsa(modulusBits: number): string {
  const { publicKey } = generateKeyPairSync("rsa", { modulusLength: modulusBits });
  const jwk = publicKey.export({ format: "jwk" }) as { e: string; n: string };
  const eRaw = Buffer.from(jwk.e, "base64url");
  const nRaw = Buffer.from(jwk.n, "base64url");
  const eMpint = (eRaw[0]! & 0x80) !== 0 ? Buffer.concat([Buffer.from([0]), eRaw]) : eRaw;
  const nMpint = (nRaw[0]! & 0x80) !== 0 ? Buffer.concat([Buffer.from([0]), nRaw]) : nRaw;
  const wire = Buffer.concat([
    sshString(Buffer.from("ssh-rsa")),
    sshString(eMpint),
    sshString(nMpint),
  ]);
  return `ssh-rsa ${wire.toString("base64")} test@hearth`;
}

function encodeOpenSshEd25519(rawKey: Buffer = randomBytes(32)): string {
  const wire = Buffer.concat([sshString(Buffer.from("ssh-ed25519")), sshString(rawKey)]);
  return `ssh-ed25519 ${wire.toString("base64")} dev@laptop`;
}

describe("parseSshPublicKey (H034)", () => {
  it("accepts valid ssh-ed25519 keys and normalizes comment away", () => {
    const raw = randomBytes(32);
    const input = encodeOpenSshEd25519(raw);
    const parsed = parseSshPublicKey(input);
    expect(parsed.algorithm).toBe("ssh-ed25519");
    expect(parsed.publicKey.startsWith("ssh-ed25519 ")).toBe(true);
    expect(parsed.publicKey).not.toContain("dev@laptop");
    expect(parsed.wireBytes.length).toBeGreaterThan(32);
  });

  it("accepts valid ssh-rsa keys with >= 2048 bits", () => {
    const input = encodeOpenSshRsa(2048);
    const parsed = parseSshPublicKey(input);
    expect(parsed.algorithm).toBe("ssh-rsa");
    expect(parsed.rsaBits).toBe(2048);
  });

  it("rejects weak ssh-rsa keys (< 2048 bits)", () => {
    const weak = encodeOpenSshRsa(1024);
    expect(() => parseSshPublicKey(weak)).toThrow(InvalidSshKeyError);
    try {
      parseSshPublicKey(weak);
    } catch (err) {
      expect((err as InvalidSshKeyError).code).toBe("WEAK_SSH_KEY");
    }
  });

  it("rejects DSA, ECDSA, private keys, options injection, multi-line, and malformed keys", () => {
    const validEd = encodeOpenSshEd25519();
    expect(() => parseSshPublicKey(`ssh-dss ${Buffer.from("abcd").toString("base64")}`)).toThrow(
      /Unsupported SSH key algorithm/,
    );
    expect(() =>
      parseSshPublicKey(`ecdsa-sha2-nistp256 ${Buffer.from("abcd").toString("base64")}`),
    ).toThrow(/Unsupported SSH key algorithm/);
    expect(() =>
      parseSshPublicKey(`-----BEGIN OPENSSH PRIVATE KEY-----\nabcd\n-----END OPENSSH PRIVATE KEY-----`),
    ).toThrow(/Private keys are forbidden/);
    expect(() => parseSshPublicKey(`command="/bin/sh",no-pty ${validEd}`)).toThrow(
      /Unsupported SSH key algorithm/,
    );
    expect(() => parseSshPublicKey(`${validEd}\n${validEd}`)).toThrow(/single line/);
    expect(() => parseSshPublicKey("ssh-ed25519 not-valid-base64!!!")).toThrow(/base64/);

    // Algorithm mismatch between text prefix and wire payload
    const wrongWire = Buffer.concat([sshString(Buffer.from("ssh-rsa")), sshString(randomBytes(32))]);
    expect(() => parseSshPublicKey(`ssh-ed25519 ${wrongWire.toString("base64")}`)).toThrow(
      /does not match/,
    );

    // Wrong ed25519 key length (31 bytes)
    const shortEd = Buffer.concat([sshString(Buffer.from("ssh-ed25519")), sshString(randomBytes(31))]);
    expect(() => parseSshPublicKey(`ssh-ed25519 ${shortEd.toString("base64")}`)).toThrow(
      /32 key bytes/,
    );
  });
});

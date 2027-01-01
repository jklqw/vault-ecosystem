import fs from 'node:fs';
import path from 'node:path';
import {
  SERVER_SIG_ALG,
  VaultCryptoV2,
  b64urlDecode,
  b64urlEncode,
  deriveArgon2idMaster,
  derivePassphraseKek,
  encKeypairFromSeeds,
  randomBytes,
  sha256Hex,
  signHttpServerResponse,
  signKeypairFromSeeds,
  utf8Decode,
  utf8Encode,
  type MemoirEnvelopeV1,
  type MemoirRecordV2,
} from '@jklqw/ecosystem-pqc';
import { describe, expect, it } from 'vitest';
import {
  MemoirDriveSyncBridge,
  buildCanonicalMemoirRecordV2,
  createMemoirVaultV2,
  decryptMemoirAttachmentV2,
  decryptMemoirMemoryAuto,
  decryptMemoirMemoryV2,
  encryptEnvelope,
  encryptMemoirAttachmentV2,
  encryptMemoirMemoryV2,
  generateDek,
  normalizeMemoirMood,
  recoverMemoirVaultV2,
  unlockMemoirVaultV2,
} from '../src/index.js';

const KAT_PATH = path.resolve(__dirname, '../../../../../shared/pqc-kat-vectors.json');

describe('@memoir/crypto Phase 4 — Hybrid PQC v2, v1 Dual-Read & Drive mem/ Sync Bridge', () => {
  it('verifies shared/pqc-kat-vectors.json oracle vectors (Argon2id, Mode A, Mode B, zero WASM)', async () => {
    const kat = JSON.parse(fs.readFileSync(KAT_PATH, 'utf-8'));

    const master = deriveArgon2idMaster(
      kat.argon2id.passphrase_utf8,
      b64urlDecode(kat.argon2id.salt_b64u),
      {
        memoryKiB: kat.argon2id.memory_kib,
        iterations: kat.argon2id.time_cost,
        parallelism: kat.argon2id.parallelism,
        hashLen: kat.argon2id.hash_len,
      },
    );
    expect(b64urlEncode(master)).toBe(kat.argon2id.expected_master_b64u);
    expect(b64urlEncode(derivePassphraseKek(master, b64urlDecode(kat.argon2id.salt_b64u)))).toBe(
      kat.argon2id.expected_passphrase_kek_b64u,
    );

    const encKp = encKeypairFromSeeds(
      b64urlDecode(kat.keys.user_enc.x25519_priv_b64u),
      b64urlDecode(kat.keys.user_enc.ml_kem_1024_seed_b64u),
    );
    const signKp = signKeypairFromSeeds(
      b64urlDecode(kat.keys.user_sign.ed25519_priv_b64u),
      b64urlDecode(kat.keys.user_sign.ml_dsa_87_seed_b64u),
    );
    const vault = new VaultCryptoV2();
    vault.unlockWithRawKeys(
      kat.keys.vault_id,
      b64urlDecode(kat.keys.dek_root_b64u),
      encKp.priv,
      signKp.priv,
    );

    const modeAPlain = await vault.decryptEnvelopeModeA(kat.encrypted_envelope_v2_mode_a.envelope);
    expect(b64urlEncode(modeAPlain)).toBe(
      kat.encrypted_envelope_v2_mode_a.plaintext_epoch_key_b64u,
    );

    vault.registerEpochKey(
      kat.encrypted_envelope_v2_mode_b.envelope.keyId,
      b64urlDecode(kat.keys.epoch_key_b64u),
    );
    const modeBPlain = await vault.decryptEnvelopeModeB(kat.encrypted_envelope_v2_mode_b.envelope);
    expect(JSON.parse(utf8Decode(modeBPlain))).toEqual(
      kat.encrypted_envelope_v2_mode_b.plaintext_json,
    );
  }, 30_000);

  it('creates/unlocks/recovers v2 vault, encrypts Mode B memories + Mode A attachments, and dual-reads v1', async () => {
    const { vault, bootstrap, recoveryKeyFormatted, activeEpochId, wrappedEpochEnvelope } =
      await createMemoirVaultV2('Memoir-PQC-Vault-Pass-2026!');

    expect(bootstrap.schemaVersion).toBe(2);
    expect(bootstrap.kdf.algorithm).toBe('ARGON2ID');
    expect(recoveryKeyFormatted.replace(/-/g, '')).toHaveLength(53);

    const record = buildCanonicalMemoirRecordV2({
      id: 'mem_001',
      entryDate: '2026-12-25T08:00:00.000Z',
      title: 'Morning Reflection',
      bodyMarkdown: 'Quiet snow outside the window.',
      mood: 'آرام',
      tags: ['winter', 'calm'],
      attachmentIds: ['att_1'],
      rev: 2,
      deviceId: 'memoir_web_1',
    });
    expect(record.dayKey).toBe('2026-12-25');
    expect(record.mood).toBe('peaceful');
    expect(record.schemaVersion).toBe(2);

    const envV2 = await encryptMemoirMemoryV2(vault, record, activeEpochId);
    expect(envV2.v).toBe(2);
    expect(envV2.alg).toBe('PQC-EPOCH-AES-256-GCM');

    // Mode A attachment encryption
    const rawFile = randomBytes(4096);
    const encAtt = await encryptMemoirAttachmentV2(vault, 'att_1', rawFile);
    expect(encAtt.wrappedFileKeyEnvelope.alg).toBe('ML-KEM-1024+X25519+AES-256-GCM');

    // Unlock via passphrase and via recovery key
    const unlockedByPass = await unlockMemoirVaultV2('Memoir-PQC-Vault-Pass-2026!', bootstrap, {
      [activeEpochId]: wrappedEpochEnvelope,
    });
    expect(await decryptMemoirMemoryV2(unlockedByPass, envV2)).toEqual(record);
    expect(
      await decryptMemoirAttachmentV2(
        unlockedByPass,
        'att_1',
        encAtt.fileCiphertextBytes,
        encAtt.fileNonce,
        encAtt.wrappedFileKeyEnvelope,
      ),
    ).toEqual(rawFile);

    const unlockedByRecovery = await recoverMemoirVaultV2(recoveryKeyFormatted, bootstrap, {
      [activeEpochId]: wrappedEpochEnvelope,
    });
    expect(await decryptMemoirMemoryAuto(envV2, { vaultV2: unlockedByRecovery })).toEqual(record);

    // Dual-read legacy MEMOIR v1 (256B-padded) envelope
    const v1Dek = await generateDek();
    const v1DekRaw = new Uint8Array(await crypto.subtle.exportKey('raw', v1Dek));
    const v1Plain = JSON.stringify({
      title: 'Old v1 Entry',
      bodyMarkdown: 'Encrypted under MEMOIR v1 with 256B padding.',
      mood: 'grateful',
      tags: ['legacy'],
    });
    const v1EnvRaw = await encryptEnvelope(
      v1Plain,
      v1Dek,
      'memoir:v1|memory|user:u1|id:legacy_1',
      true,
    );
    const v1Env: MemoirEnvelopeV1 = {
      envelopeVersion: 1,
      algorithm: 'AES-256-GCM',
      userId: 'u1',
      memoryId: 'legacy_1',
      nonce: v1EnvRaw.nonce,
      ciphertext: v1EnvRaw.ciphertext,
    };
    const migrated = await decryptMemoirMemoryAuto(v1Env, {
      memoirV1DekRaw: v1DekRaw,
      fallbackMeta: {
        id: 'legacy_1',
        entryDate: '2025-05-10T10:00:00.000Z',
        updatedAt: '2025-05-10T10:05:00.000Z',
      },
    });
    expect(migrated.title).toBe('Old v1 Entry');
    expect(migrated.dayKey).toBe('2025-05-10');
    expect(migrated.mood).toBe('grateful');
    expect(migrated.schemaVersion).toBe(2);
    expect(normalizeMemoirMood('متمرکز')).toBe('focused');
  }, 30_000);

  it('performs bidirectional LWW sync across Drive mem/ blobs with hybrid server signatures', async () => {
    const serverKp = signKeypairFromSeeds(randomBytes(32), randomBytes(32));
    const store = new Map<
      string,
      { data: Uint8Array; etag: string; dataType: string; blobKind: string; updatedAt: string; sha: string }
    >();
    let seq = 1;

    const sign = (method: string, pathWithQuery: string, body: Uint8Array) => {
      const ts = new Date().toISOString();
      return signHttpServerResponse(method, pathWithQuery, ts, body, serverKp.priv) as unknown as Record<string, string>;
    };

    const fetchImpl: typeof fetch = async (input, init) => {
      const url = new URL(typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url);
      const method = (init?.method ?? 'GET').toUpperCase();
      const pathWithQuery = `${url.pathname}${url.search}`;
      const hdrs = new Headers(init?.headers);

      if (url.pathname.startsWith('/api/v1/blobs/')) {
        const blobId = url.pathname.slice('/api/v1/blobs/'.length);
        if (method === 'GET') {
          const item = store.get(blobId);
          if (!item) return new Response(new Uint8Array(0), { status: 404, headers: sign(method, pathWithQuery, new Uint8Array(0)) });
          return new Response(item.data, {
            status: 200,
            headers: {
              ETag: item.etag,
              'X-Vault-Data-Type': item.dataType,
              'X-Blob-Kind': item.blobKind,
              'X-Ciphertext-SHA256': item.sha,
              ...sign(method, pathWithQuery, item.data),
            },
          });
        }
        if (method === 'PUT') {
          const existing = store.get(blobId);
          if (hdrs.get('If-Match') && existing && hdrs.get('If-Match') !== existing.etag) {
            const b = utf8Encode('conflict');
            return new Response(b, { status: 412, headers: sign(method, pathWithQuery, b) });
          }
          const body = init?.body instanceof Uint8Array
            ? init.body
            : new Uint8Array(await new Response(init?.body).arrayBuffer());
          const sha = sha256Hex(body);
          if (hdrs.get('X-Ciphertext-SHA256') !== sha) {
            const b = utf8Encode('HASH_MISMATCH');
            return new Response(b, { status: 422, headers: sign(method, pathWithQuery, b) });
          }
          const etag = `"e_${seq++}"`;
          store.set(blobId, {
            data: body,
            etag,
            dataType: hdrs.get('X-Vault-Data-Type') ?? 'memoir',
            blobKind: hdrs.get('X-Blob-Kind') ?? 'record',
            updatedAt: new Date().toISOString(),
            sha,
          });
          return new Response(new Uint8Array(0), { status: 200, headers: { ETag: etag, ...sign(method, pathWithQuery, new Uint8Array(0)) } });
        }
      }
      return new Response(utf8Encode('not found'), { status: 404 });
    };

    const { vault: vaultA, bootstrap } = await createMemoirVaultV2('Shared-Cross-Device-Pass!');
    const bridgeA = new MemoirDriveSyncBridge({
      driveBaseUrl: 'https://drive.local',
      getAuthToken: () => 'jwt',
      fetchImpl,
      serverPublicKey: serverKp.pub,
      strictServerSignature: true,
    });

    const recA = buildCanonicalMemoirRecordV2({
      id: 'shared_mem_1',
      entryDate: '2026-12-26T09:00:00.000Z',
      title: 'Initial From Web',
      bodyMarkdown: 'Synced to Drive mem/',
      mood: 'reflective',
      rev: 1,
      deviceId: 'memoir_web',
      updatedAt: '2026-12-26T09:00:00.000Z',
    });

    const syncA = await bridgeA.syncMemories({
      vault: vaultA,
      localRecords: [recA],
      saveRemoteRecord: () => {},
    });
    expect(syncA.pushed).toBe(1);

    // Android / second device pulls and updates with higher rev/updatedAt
    const vaultB = await unlockMemoirVaultV2('Shared-Cross-Device-Pass!', bootstrap);
    const bridgeB = new MemoirDriveSyncBridge({
      driveBaseUrl: 'https://drive.local',
      getAuthToken: () => 'jwt',
      fetchImpl,
      serverPublicKey: serverKp.pub,
      strictServerSignature: true,
    });
    const receivedByB: MemoirRecordV2[] = [];
    const syncB1 = await bridgeB.syncMemories({
      vault: vaultB,
      localRecords: [],
      saveRemoteRecord: (r) => receivedByB.push(r),
    });
    expect(syncB1.pulled).toBe(1);
    expect(receivedByB[0]).toEqual(recA);

    const recBUpdated: MemoirRecordV2 = {
      ...recA,
      title: 'Edited on Android',
      updatedAt: '2026-12-26T10:00:00.000Z',
      rev: 2,
      deviceId: 'android_1',
    };
    const syncB2 = await bridgeB.syncMemories({
      vault: vaultB,
      localRecords: [recBUpdated],
      saveRemoteRecord: () => {},
    });
    expect(syncB2.pushed).toBe(1);

    const receivedByA: MemoirRecordV2[] = [];
    const syncA2 = await bridgeA.syncMemories({
      vault: vaultA,
      localRecords: [recA],
      saveRemoteRecord: (r) => receivedByA.push(r),
    });
    expect(syncA2.pulled).toBe(1);
    expect(receivedByA[0]!.title).toBe('Edited on Android');
    expect(receivedByA[0]!.rev).toBe(2);
  }, 30_000);
});

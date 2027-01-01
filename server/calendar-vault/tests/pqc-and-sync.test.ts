import fs from 'node:fs';
import path from 'node:path';
import {
  SERVER_SIG_ALG,
  b64StdEncode,
  b64urlDecode,
  b64urlEncode,
  deriveArgon2idMaster,
  deriveLegacyV1DomainKey,
  derivePassphraseKek,
  derivePbkdf2LegacyMaster,
  encKeypairFromSeeds,
  randomBytes,
  sha256Hex,
  signHttpServerResponse,
  signKeypairFromSeeds,
  utf8Decode,
  utf8Encode,
  aesGcmEncrypt,
  type EncryptedEnvelopeV1,
  type VaultBootstrapV2,
} from '@jklqw/ecosystem-pqc';
import { describe, expect, it } from 'vitest';
import { HttpDriveAdapter } from '../src/adapters/httpDriveAdapter';
import { HttpMemoirAdapter } from '../src/adapters/httpMemoirAdapter';
import { VaultCryptoEngine } from '../src/core/crypto/engine';
import type {
  CalendarEvent,
  EncryptedEnvelope,
  VaultExportBundleV1,
} from '../src/core/domain/types';
import type { LocalVaultStore } from '../src/core/storage/vaultDb';
import { VaultController } from '../src/core/vault/vaultController';
import { LocalMockMemoirAdapter } from '../src/adapters/localMockMemoir';

const KAT_PATH = path.resolve(__dirname, '../../../shared/pqc-kat-vectors.json');

class InMemoryVaultStore {
  private meta = new Map<string, unknown>();
  private envelopes = new Map<string, EncryptedEnvelope>();

  async getMeta<T>(key: string): Promise<T | null> {
    return (this.meta.get(key) as T | undefined) ?? null;
  }
  async setMeta<T>(key: string, value: T): Promise<void> {
    this.meta.set(key, value);
  }
  async putEnvelope(envelope: EncryptedEnvelope): Promise<void> {
    this.envelopes.set(envelope.id, envelope);
  }
  async getEnvelope(id: string): Promise<EncryptedEnvelope | null> {
    return this.envelopes.get(id) ?? null;
  }
  async getAllEnvelopes(): Promise<EncryptedEnvelope[]> {
    return Array.from(this.envelopes.values());
  }
  async clearAll(): Promise<void> {
    this.meta.clear();
    this.envelopes.clear();
  }
}

/**
 * In-memory Drive Phase 2 server simulator supporting:
 * - unencoded `/` in `/api/v1/blobs/{blob_id:path}`
 * - `/api/v1/vault/bootstrap` & `/api/v1/vault/server-public-key`
 * - `ETag`/`If-Match` `412` conflict check
 * - `X-Ciphertext-SHA256` wire integrity validation (`422`)
 * - `HYBRID-MLDSA87-ED25519` response signatures on every `/api/v1/vault/*` & `/api/v1/blobs*` response
 */
function createMockDriveServer(serverSignPriv: ReturnType<typeof signKeypairFromSeeds>['priv']) {
  const blobs = new Map<string, { data: Uint8Array; etag: string; dataType: string; blobKind: string; updatedAt: string; wireSha256: string }>();
  let bootstrap: { data: Uint8Array; etag: string } | null = null;
  let seq = 1;
  const requests: Array<{ method: string; rawUrl: string }> = [];
  let injectOnceConflictOnManifestPut = false;

  const signHeaders = (method: string, pathWithQuery: string, body: Uint8Array): Record<string, string> => {
    const ts = new Date().toISOString();
    return signHttpServerResponse(method, pathWithQuery, ts, body, serverSignPriv) as unknown as Record<string, string>;
  };

  const fetchImpl: typeof fetch = async (input, init) => {
    const rawUrl = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url;
    const url = new URL(rawUrl);
    const method = (init?.method ?? 'GET').toUpperCase();
    const pathWithQuery = `${url.pathname}${url.search}`;
    requests.push({ method, rawUrl });

    const reqHeaders = new Headers(init?.headers);

    if (url.pathname === '/api/v1/vault/server-public-key' && method === 'GET') {
      const body = utf8Encode(
        JSON.stringify({
          alg: SERVER_SIG_ALG,
          kid: serverSignPriv.kid,
          ed25519PublicKey: b64urlEncode(serverSignPriv.ed25519Public),
          mlDsa87PublicKey: b64urlEncode(serverSignPriv.mlDsa87Public),
        })
      );
      return new Response(body, {
        status: 200,
        headers: { 'Content-Type': 'application/json', ...signHeaders(method, pathWithQuery, body) },
      });
    }

    if (url.pathname === '/api/v1/vault/bootstrap') {
      if (method === 'GET') {
        if (!bootstrap) {
          const empty = new Uint8Array(0);
          return new Response(empty, { status: 404, headers: signHeaders(method, pathWithQuery, empty) });
        }
        return new Response(bootstrap.data, {
          status: 200,
          headers: {
            'Content-Type': 'application/json',
            ETag: bootstrap.etag,
            ...signHeaders(method, pathWithQuery, bootstrap.data),
          },
        });
      }
      if (method === 'PUT') {
        const ifMatch = reqHeaders.get('If-Match');
        if (ifMatch && bootstrap && ifMatch !== bootstrap.etag) {
          const body = utf8Encode(JSON.stringify({ detail: 'SYNC_CONFLICT' }));
          return new Response(body, { status: 412, headers: signHeaders(method, pathWithQuery, body) });
        }
        const body = init?.body instanceof Uint8Array
          ? init.body
          : typeof init?.body === 'string'
            ? utf8Encode(init.body)
            : new Uint8Array(await new Response(init?.body).arrayBuffer());
        const etag = `"boot_${seq++}"`;
        bootstrap = { data: body, etag };
        const resp = utf8Encode(JSON.stringify({ ok: true }));
        return new Response(resp, {
          status: 200,
          headers: { ETag: etag, ...signHeaders(method, pathWithQuery, resp) },
        });
      }
    }

    if (url.pathname === '/api/v1/blobs' && method === 'GET') {
      const prefix = url.searchParams.get('prefix') ?? '';
      const items = [];
      for (const [blobId, entry] of blobs.entries()) {
        if (!blobId.startsWith(prefix)) continue;
        items.push({
          blobId,
          dataType: entry.dataType,
          blobKind: entry.blobKind,
          ciphertextSha256: entry.wireSha256,
          etag: entry.etag,
          updatedAt: entry.updatedAt,
          sizeBytes: entry.data.byteLength,
        });
      }
      const body = utf8Encode(JSON.stringify(items));
      return new Response(body, {
        status: 200,
        headers: { 'Content-Type': 'application/json', ...signHeaders(method, pathWithQuery, body) },
      });
    }

    if (url.pathname.startsWith('/api/v1/blobs/')) {
      // Enforce unencoded `/` separators (matching Drive Phase 2 contract)
      const blobId = url.pathname.slice('/api/v1/blobs/'.length);
      if (blobId.includes('%2F') || blobId.includes('%2f')) {
        const body = utf8Encode(JSON.stringify({ detail: 'INVALID_BLOB_PATH: encoded slash' }));
        return new Response(body, { status: 400, headers: signHeaders(method, pathWithQuery, body) });
      }
      const validRe = /^(cal|mem|sbd|gal|cnt|sms|call|bmk|ai)\/(manifest|rec_[0-9a-f]{32}|chunk_[0-9a-f]{24}_[0-9]+)\.enc$/;
      if (!validRe.test(blobId)) {
        const body = utf8Encode(JSON.stringify({ detail: 'INVALID_BLOB_PATH' }));
        return new Response(body, { status: 400, headers: signHeaders(method, pathWithQuery, body) });
      }

      if (method === 'GET') {
        const entry = blobs.get(blobId);
        if (!entry) {
          const empty = new Uint8Array(0);
          return new Response(empty, { status: 404, headers: signHeaders(method, pathWithQuery, empty) });
        }
        return new Response(entry.data, {
          status: 200,
          headers: {
            'Content-Type': 'application/octet-stream',
            ETag: entry.etag,
            'X-Vault-Data-Type': entry.dataType,
            'X-Blob-Kind': entry.blobKind,
            'X-Ciphertext-SHA256': entry.wireSha256,
            ...signHeaders(method, pathWithQuery, entry.data),
          },
        });
      }

      if (method === 'PUT') {
        if (injectOnceConflictOnManifestPut && blobId === 'cal/manifest.enc') {
          injectOnceConflictOnManifestPut = false;
          const body = utf8Encode(JSON.stringify({ detail: 'SYNC_CONFLICT' }));
          return new Response(body, { status: 412, headers: signHeaders(method, pathWithQuery, body) });
        }
        const existing = blobs.get(blobId);
        const ifMatch = reqHeaders.get('If-Match');
        if (ifMatch && existing && ifMatch !== existing.etag) {
          const body = utf8Encode(JSON.stringify({ detail: 'SYNC_CONFLICT' }));
          return new Response(body, { status: 412, headers: signHeaders(method, pathWithQuery, body) });
        }
        const body = init?.body instanceof Uint8Array
          ? init.body
          : new Uint8Array(await new Response(init?.body).arrayBuffer());
        const expectedSha = reqHeaders.get('X-Ciphertext-SHA256') ?? '';
        const actualSha = sha256Hex(body);
        if (expectedSha !== actualSha) {
          const err = utf8Encode(JSON.stringify({ detail: 'HASH_MISMATCH' }));
          return new Response(err, { status: 422, headers: signHeaders(method, pathWithQuery, err) });
        }
        const etag = `"blob_${seq++}"`;
        blobs.set(blobId, {
          data: body,
          etag,
          dataType: reqHeaders.get('X-Vault-Data-Type') ?? 'calendar',
          blobKind: reqHeaders.get('X-Blob-Kind') ?? 'record',
          updatedAt: new Date().toISOString(),
          wireSha256: actualSha,
        });
        const resp = new Uint8Array(0);
        return new Response(resp, {
          status: 200,
          headers: { ETag: etag, ...signHeaders(method, pathWithQuery, resp) },
        });
      }
    }

    const notFound = utf8Encode('not found');
    return new Response(notFound, { status: 404 });
  };

  return {
    fetchImpl,
    requests,
    blobs,
    triggerNextManifestConflict: () => {
      injectOnceConflictOnManifestPut = true;
    },
  };
}

describe('calendar-vault Phase 4 — Hybrid PQC v2 & Drive/MEMOIR Sync', () => {
  it('verifies shared/pqc-kat-vectors.json end-to-end through VaultCryptoEngine', async () => {
    const kat = JSON.parse(fs.readFileSync(KAT_PATH, 'utf-8'));

    // 1. Argon2id & PassphraseKEK
    const master = deriveArgon2idMaster(
      kat.argon2id.passphrase_utf8,
      b64urlDecode(kat.argon2id.salt_b64u),
      {
        memoryKiB: kat.argon2id.memory_kib,
        iterations: kat.argon2id.time_cost,
        parallelism: kat.argon2id.parallelism,
        hashLen: kat.argon2id.hash_len,
      }
    );
    expect(b64urlEncode(master)).toBe(kat.argon2id.expected_master_b64u);
    const kek = derivePassphraseKek(master, b64urlDecode(kat.argon2id.salt_b64u));
    expect(b64urlEncode(kek)).toBe(kat.argon2id.expected_passphrase_kek_b64u);

    // 2. Unlock VaultCryptoEngine with oracle seeds and decrypt Mode A & Mode B envelopes
    const encKp = encKeypairFromSeeds(
      b64urlDecode(kat.keys.user_enc.x25519_priv_b64u),
      b64urlDecode(kat.keys.user_enc.ml_kem_1024_seed_b64u)
    );
    const signKp = signKeypairFromSeeds(
      b64urlDecode(kat.keys.user_sign.ed25519_priv_b64u),
      b64urlDecode(kat.keys.user_sign.ml_dsa_87_seed_b64u)
    );
    expect(encKp.pub.kid).toBe(kat.keys.user_enc.kid);
    expect(signKp.pub.kid).toBe(kat.keys.user_sign.kid);

    const engine = new VaultCryptoEngine();
    engine.v2.unlockWithRawKeys(
      kat.keys.vault_id,
      b64urlDecode(kat.keys.dek_root_b64u),
      encKp.priv,
      signKp.priv
    );

    const modeAEnv = kat.encrypted_envelope_v2_mode_a.envelope;
    const modeAPlain = await engine.decryptEnvelopeBytesAuto(modeAEnv);
    expect(b64urlEncode(modeAPlain)).toBe(
      kat.encrypted_envelope_v2_mode_a.plaintext_epoch_key_b64u
    );

    const modeBEnv = kat.encrypted_envelope_v2_mode_b.envelope;
    const epochKey = b64urlDecode(kat.keys.epoch_key_b64u);
    engine.v2.registerEpochKey(modeBEnv.keyId, epochKey);
    const modeBPlain = await engine.decryptEnvelope<unknown>('ecosystem:calendar:data:v2', modeBEnv);
    expect(modeBPlain).toEqual(kat.encrypted_envelope_v2_mode_b.plaintext_json);

    // Blinded blob ID parity
    const sample = kat.hkdf_sha3_256.blind_id.samples[0];
    expect(engine.deriveBlindBlobId(sample.record_id, sample.prefix)).toBe(sample.blob_id);
  });

  it('dual-reads and migrates legacy v1 PBKDF2 .zkcal.json backup into Hybrid PQC v2', async () => {
    const passphrase = 'Legacy-Calendar-Pass-2025!';
    const salt = randomBytes(32);
    const vaultId = 'vault_legacy_001';
    const legacyMaster = await derivePbkdf2LegacyMaster(passphrase, salt, 600_000);
    const verifierKey = deriveLegacyV1DomainKey(legacyMaster, 'verifier');
    const calKey = deriveLegacyV1DomainKey(legacyMaster, 'calendar');

    const verifierIv = randomBytes(12);
    const verifierCt = await aesGcmEncrypt(
      verifierKey,
      verifierIv,
      utf8Encode(JSON.stringify({ magic: 'ZK_CALENDAR_OK', vaultId })),
      utf8Encode('v1|verifier|vault-verifier')
    );
    const verifier: EncryptedEnvelopeV1 = {
      v: 1,
      id: 'vault-verifier',
      namespace: 'verifier',
      iv: b64StdEncode(verifierIv),
      ciphertext: b64StdEncode(verifierCt),
      updatedAt: '2026-01-01T00:00:00.000Z',
    };

    const legacyEvent: CalendarEvent = {
      id: 'ev_legacy_1',
      kind: 'event',
      title: 'Legacy Jalali Event',
      description: 'Migrated from PBKDF2 v1',
      dayKey: '2026-12-20',
      allDay: false,
      startTime: '09:30',
      endTime: '11:00',
      color: '#6366f1',
      tags: ['migration'],
      recurrence: { freq: 'WEEKLY', interval: 1 },
      memoirLinks: [
        { memoirEntryId: 'mem_legacy_1', dayKey: '2026-12-20', relation: 'REFLECTION', titleHint: 'Old log' },
      ],
      createdAt: '2026-01-01T00:00:00.000Z',
      updatedAt: '2026-01-02T00:00:00.000Z',
      deletedAt: null,
      rev: 3,
      deviceId: 'old_web',
    };
    const evIv = randomBytes(12);
    const evCt = await aesGcmEncrypt(
      calKey,
      evIv,
      utf8Encode(JSON.stringify(legacyEvent)),
      utf8Encode(`v1|calendar|${legacyEvent.id}`)
    );
    const evEnv: EncryptedEnvelopeV1 = {
      v: 1,
      id: legacyEvent.id,
      namespace: 'calendar',
      iv: b64StdEncode(evIv),
      ciphertext: b64StdEncode(evCt),
      updatedAt: legacyEvent.updatedAt,
    };

    const bundleV1: VaultExportBundleV1 = {
      format: 'zk-calendar-vault-backup',
      version: 1,
      exportedAt: '2026-01-02T00:00:00.000Z',
      vaultId,
      saltBase64: b64StdEncode(salt),
      kdf: { algorithm: 'PBKDF2-SHA256', iterations: 600_000 },
      verifier,
      envelopes: [evEnv],
    };

    const engine = new VaultCryptoEngine();
    const store = new InMemoryVaultStore() as unknown as LocalVaultStore;
    const drive = {
      adapterName: 'noop',
      listBlobs: async () => [],
      getBlob: async () => null,
      putBlob: async () => ({ etag: '"1"' }),
      deleteBlob: async () => {},
    };
    const memoir = new LocalMockMemoirAdapter(engine);
    const controller = new VaultController(engine, store, drive, memoir);

    const migratedCount = await controller.importEncryptedBackup(JSON.stringify(bundleV1), passphrase);
    expect(migratedCount).toBe(1);
    expect(engine.isV2Unlocked).toBe(true);

    const events = controller.getEvents();
    expect(events).toHaveLength(1);
    expect(events[0]!.title).toBe('Legacy Jalali Event');
    expect(events[0]!.recurrence).toEqual({ freq: 'WEEKLY', interval: 1 });
    expect(events[0]!.memoirLinks).toEqual(legacyEvent.memoirLinks);

    // Migrated local envelope is now v=2 Mode B!
    const storedEnvs = await store.getAllEnvelopes();
    const migratedEnv = storedEnvs.find((e) => e.id === 'ev_legacy_1');
    expect(migratedEnv?.v).toBe(2);
    if (migratedEnv?.v === 2) {
      expect(migratedEnv.alg).toBe('PQC-EPOCH-AES-256-GCM');
    }

    // Exported backup is now v2 with Argon2id + ML-KEM-1024/ML-DSA-87 bootstrap
    const exportedV2 = JSON.parse(await controller.exportEncryptedBackup()) as {
      version: number;
      bootstrap: VaultBootstrapV2;
    };
    expect(exportedV2.version).toBe(2);
    expect(exportedV2.bootstrap.kdf.algorithm).toBe('ARGON2ID');
  });

  it('syncs cal/ (events + tasks + recurrence + memoirLinks) & mem/ round-trip via Drive Phase 2 contract', async () => {
    const serverSignKp = signKeypairFromSeeds(randomBytes(32), randomBytes(32));
    const mockServer = createMockDriveServer(serverSignKp.priv);

    // Device A: creates v2 vault, uploads bootstrap, pushes event + task + MEMOIR reflection
    const engineA = new VaultCryptoEngine();
    const storeA = new InMemoryVaultStore() as unknown as LocalVaultStore;
    const driveA = new HttpDriveAdapter({
      baseUrl: 'https://drive.local',
      getAuthToken: () => 'jwt-user-a',
      fetchImpl: mockServer.fetchImpl,
      strictServerSignature: true,
    });
    await driveA.fetchServerPublicKey();

    const memoirA = new HttpMemoirAdapter(
      {
        driveBaseUrl: 'https://drive.local',
        getDriveAuthToken: () => 'jwt-user-a',
        fetchImpl: mockServer.fetchImpl,
        strictServerSignature: true,
        serverPublicKey: serverSignKp.pub,
        deviceId: 'cal_device_a',
      },
      engineA
    );
    const controllerA = new VaultController(engineA, storeA, driveA, memoirA);
    const { recoveryKey } = await controllerA.initializeVault('Strong-Ecosystem-Pass-2026!');
    expect(recoveryKey.replace(/-/g, '')).toHaveLength(53);

    const createdMemoir = await controllerA.createMemoirEntryForDay({
      dayKey: '2026-12-25',
      title: 'Winter Solstice Reflection',
      excerpt: 'Peaceful quiet morning with tea.',
      mood: 'آرام',
    });
    expect(createdMemoir.mood).toBe('peaceful');

    const ev = await controllerA.createEvent({
      title: 'Architecture Review',
      description: 'Cross-device PQC verification',
      dayKey: '2026-12-25',
      allDay: false,
      startTime: '14:00',
      endTime: '15:30',
      recurrence: { freq: 'MONTHLY', interval: 1 },
      memoirLinks: [
        {
          memoirEntryId: createdMemoir.entryId,
          dayKey: '2026-12-25',
          relation: 'REFLECTION',
          titleHint: createdMemoir.titlePreview,
        },
      ],
    });
    const task = await controllerA.createTask({
      title: 'Verify Drive ETag retry',
      dayKey: '2026-12-25',
      priority: 3,
      linkedEventId: ev.id,
      memoirLinks: [
        {
          memoirEntryId: createdMemoir.entryId,
          dayKey: '2026-12-25',
          relation: 'DAILY_LOG',
        },
      ],
    });

    // Trigger one 412 conflict on cal/manifest.enc PUT to prove automatic retry works
    mockServer.triggerNextManifestConflict();
    const reportA = await controllerA.syncWithDrive();
    expect(reportA.pushed).toBe(2);

    // Ensure nonexistent /api/v1/memories/envelopes is NEVER called
    expect(mockServer.requests.some((r) => r.rawUrl.includes('/memories/envelopes'))).toBe(false);
    // Ensure all blob paths used unencoded `/` (query param `?prefix=cal%2F` is expected)
    expect(
      mockServer.requests.some((r) => new URL(r.rawUrl).pathname.includes('%2F'))
    ).toBe(false);

    // Device B: fresh store, pulls bootstrap from Drive, unlocks, pulls cal/ and mem/
    const engineB = new VaultCryptoEngine();
    const storeB = new InMemoryVaultStore() as unknown as LocalVaultStore;
    const driveB = new HttpDriveAdapter({
      baseUrl: 'https://drive.local',
      getAuthToken: () => 'jwt-user-a',
      fetchImpl: mockServer.fetchImpl,
      strictServerSignature: true,
    });
    await driveB.fetchServerPublicKey();
    const memoirB = new HttpMemoirAdapter(
      {
        driveBaseUrl: 'https://drive.local',
        getDriveAuthToken: () => 'jwt-user-a',
        fetchImpl: mockServer.fetchImpl,
        strictServerSignature: true,
        serverPublicKey: serverSignKp.pub,
        deviceId: 'cal_device_b',
      },
      engineB
    );
    const controllerB = new VaultController(engineB, storeB, driveB, memoirB);
    const bootOutcome = await controllerB.syncRemoteBootstrap('Strong-Ecosystem-Pass-2026!');
    expect(bootOutcome).toBe('pulled');

    const reportB = await controllerB.syncWithDrive();
    expect(reportB.pulled).toBe(2);

    const eventsB = controllerB.getEvents();
    const tasksB = controllerB.getTasks();
    expect(eventsB).toHaveLength(1);
    expect(tasksB).toHaveLength(1);
    expect(eventsB[0]!.recurrence).toEqual({ freq: 'MONTHLY', interval: 1 });
    expect(eventsB[0]!.memoirLinks[0]!.memoirEntryId).toBe(createdMemoir.entryId);
    expect(tasksB[0]!.id).toBe(task.id);
    expect(tasksB[0]!.rev).toBe(1);
    expect(tasksB[0]!.deviceId).toBe(ev.deviceId);
    expect(tasksB[0]!.memoirLinks[0]!.relation).toBe('DAILY_LOG');

    const memoirsB = await controllerB.getMemoirSummaries('2026-12-01', '2026-12-31');
    expect(memoirsB).toHaveLength(1);
    expect(memoirsB[0]!.entryId).toBe(createdMemoir.entryId);
    expect(memoirsB[0]!.titlePreview).toBe('Winter Solstice Reflection');
    expect(memoirsB[0]!.mood).toBe('peaceful');

    // Recovery key also unlocks the synced bootstrap
    engineB.lock();
    await controllerB.unlockWithRecoveryKey(recoveryKey);
    expect(controllerB.getEvents()).toHaveLength(1);
  });
});

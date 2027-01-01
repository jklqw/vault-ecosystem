import { describe, expect, it } from 'vitest';
import {
  DriveBlobSyncClient,
  HashMismatchError,
  SERVER_SIG_ALG,
  ServerSignatureError,
  VaultCryptoV2,
  aesGcmEncrypt,
  b64StdEncode,
  b64urlEncode,
  decryptLegacyMemoirV1Envelope,
  deriveLegacyV1DomainKey,
  derivePbkdf2LegacyMaster,
  generateSigningKeypair,
  randomBytes,
  sha256Hex,
  signHttpServerResponse,
  utf8Decode,
  utf8Encode,
  type EncryptedEnvelopeV1,
  type MemoirEnvelopeV1,
  type SyncableRecordBase,
} from '../src/index.js';

interface TestCalendarEvent extends SyncableRecordBase {
  kind: 'event';
  title: string;
  dayKey: string;
}

/** In-memory fake Drive server supporting ETag/If-Match, SHA-256 verification, and hybrid signing. */
function createMockDriveServer(opts: {
  serverPriv?: ReturnType<typeof generateSigningKeypair>['priv'];
  corruptGetSha?: boolean;
  corruptSignature?: boolean;
  injectConflictOnce?: boolean;
} = {}) {
  const blobs = new Map<string, { data: Uint8Array; etag: string; dataType: string; blobKind: string; updatedAt: string }>();
  let bootstrap: { data: Uint8Array; etag: string } | null = null;
  let seq = 0;
  let conflictInjected = false;

  const makeHeaders = (
    method: string,
    pathWithQuery: string,
    body: Uint8Array,
    extra: Record<string, string> = {}
  ) => {
    const h: Record<string, string> = { ...extra };
    if (opts.serverPriv) {
      const sigHeaders = signHttpServerResponse(
        method,
        pathWithQuery,
        '2026-12-31T22:00:00Z',
        body,
        opts.serverPriv
      );
      h['X-Server-Alg'] = sigHeaders['X-Server-Alg'];
      h['X-Server-Timestamp'] = sigHeaders['X-Server-Timestamp'];
      h['X-Server-Signature'] = opts.corruptSignature
        ? sigHeaders['X-Server-Signature'].slice(0, -2) + 'AA'
        : sigHeaders['X-Server-Signature'];
    }
    return h;
  };

  const fetchImpl: typeof fetch = async (input, init) => {
    const url = new URL(typeof input === 'string' ? input : input.toString());
    const pathWithQuery = url.pathname + url.search;
    const method = (init?.method ?? 'GET').toUpperCase();
    const reqHeaders = new Headers(init?.headers);

    if (url.pathname === '/api/v1/vault/server-public-key' && method === 'GET' && opts.serverPriv) {
      const body = utf8Encode(
        JSON.stringify({
          alg: SERVER_SIG_ALG,
          kid: opts.serverPriv.kid,
          ed25519PublicKey: b64urlEncode(opts.serverPriv.ed25519Public),
          mlDsa87PublicKey: b64urlEncode(opts.serverPriv.mlDsa87Public),
        })
      );
      return new Response(body, { status: 200, headers: { 'Content-Type': 'application/json' } });
    }

    if (url.pathname === '/api/v1/vault/bootstrap') {
      if (method === 'GET') {
        if (!bootstrap) return new Response(null, { status: 404 });
        return new Response(bootstrap.data, {
          status: 200,
          headers: makeHeaders(method, pathWithQuery, bootstrap.data, {
            ETag: bootstrap.etag,
            'Content-Type': 'application/json',
          }),
        });
      }
      if (method === 'PUT') {
        const ifMatch = reqHeaders.get('If-Match');
        if (bootstrap && ifMatch && ifMatch !== bootstrap.etag) {
          return new Response(JSON.stringify({ code: 'SYNC_CONFLICT' }), { status: 412 });
        }
        const raw = init?.body as Uint8Array;
        const expectedSha = reqHeaders.get('X-Ciphertext-SHA256');
        if (expectedSha && sha256Hex(raw) !== expectedSha) {
          return new Response(JSON.stringify({ code: 'HASH_MISMATCH' }), { status: 422 });
        }
        seq += 1;
        bootstrap = { data: raw.slice(), etag: `"boot-${seq}"` };
        const respBody = utf8Encode('{}');
        return new Response(respBody, {
          status: 200,
          headers: makeHeaders(method, pathWithQuery, respBody, { ETag: bootstrap.etag }),
        });
      }
    }

    if (url.pathname === '/api/v1/blobs' && method === 'GET') {
      const prefix = url.searchParams.get('prefix') ?? '';
      const list = Array.from(blobs.entries())
        .filter(([id]) => id.startsWith(prefix))
        .map(([blobId, v]) => ({
          blobId,
          dataType: v.dataType,
          blobKind: v.blobKind,
          ciphertextSha256: sha256Hex(v.data),
          etag: v.etag,
          updatedAt: v.updatedAt,
          sizeBytes: v.data.byteLength,
        }));
      const body = utf8Encode(JSON.stringify(list));
      return new Response(body, {
        status: 200,
        headers: makeHeaders(method, pathWithQuery, body, { 'Content-Type': 'application/json' }),
      });
    }

    if (url.pathname.startsWith('/api/v1/blobs/')) {
      const blobId = url.pathname.slice('/api/v1/blobs/'.length);
      if (method === 'GET') {
        const existing = blobs.get(blobId);
        if (!existing) return new Response(null, { status: 404 });
        const wireSha = opts.corruptGetSha ? '0'.repeat(64) : sha256Hex(existing.data);
        return new Response(existing.data, {
          status: 200,
          headers: makeHeaders(method, pathWithQuery, existing.data, {
            ETag: existing.etag,
            'X-Vault-Data-Type': existing.dataType,
            'X-Ciphertext-SHA256': wireSha,
          }),
        });
      }
      if (method === 'PUT') {
        if (opts.injectConflictOnce && blobId.endsWith('/manifest.enc') && !conflictInjected) {
          conflictInjected = true;
          return new Response(JSON.stringify({ code: 'SYNC_CONFLICT' }), { status: 412 });
        }
        const existing = blobs.get(blobId);
        const ifMatch = reqHeaders.get('If-Match');
        if (existing && ifMatch && ifMatch !== existing.etag) {
          return new Response(JSON.stringify({ code: 'SYNC_CONFLICT' }), { status: 412 });
        }
        const raw = init?.body as Uint8Array;
        const expectedSha = reqHeaders.get('X-Ciphertext-SHA256');
        if (expectedSha && sha256Hex(raw) !== expectedSha) {
          return new Response(JSON.stringify({ code: 'HASH_MISMATCH' }), { status: 422 });
        }
        seq += 1;
        const etag = `"blob-${seq}"`;
        blobs.set(blobId, {
          data: raw.slice(),
          etag,
          dataType: reqHeaders.get('X-Vault-Data-Type') ?? 'unknown',
          blobKind: reqHeaders.get('X-Blob-Kind') ?? 'record',
          updatedAt: new Date().toISOString(),
        });
        const respBody = utf8Encode('{}');
        return new Response(respBody, {
          status: 201,
          headers: makeHeaders(method, pathWithQuery, respBody, { ETag: etag }),
        });
      }
      if (method === 'DELETE') {
        blobs.delete(blobId);
        const empty = new Uint8Array(0);
        return new Response(empty, {
          status: 204,
          headers: makeHeaders(method, pathWithQuery, empty),
        });
      }
    }

    return new Response('Not Found', { status: 404 });
  };

  return { fetchImpl, blobs };
}

describe('VaultCryptoV2 & DriveBlobSyncClient', () => {
  it('creates vault, locks, unlocks with passphrase & recovery key, and supports Mode A/B + signing', async () => {
    const vault = new VaultCryptoV2();
    const { bootstrap, recoveryKeyFormatted } = await vault.createVault('MyPqcVault!2026', {
      argon2Params: { memoryKiB: 8192, iterations: 1, parallelism: 1 }, // fast unit test params
    });

    expect(vault.isUnlocked).toBe(true);
    expect(recoveryKeyFormatted.replace(/-/g, '').length).toBe(53);

    const epoch = await vault.createEpoch('ep_test_1');
    const modeBEnv = await vault.encryptEnvelopeModeB(
      'calendar',
      'evt_1',
      utf8Encode(JSON.stringify({ title: 'Quantum Sync' })),
      epoch.epochId,
      undefined,
      { sign: true }
    );
    const modeAEnv = await vault.encryptEnvelopeModeA(
      'manifest',
      'wrap_1',
      utf8Encode('secret-key-wrap'),
      undefined,
      undefined,
      { sign: true }
    );
    const signerPub = vault.signingPublicKey;

    vault.lock();
    expect(vault.isUnlocked).toBe(false);

    // Wrong passphrase fails
    await expect(vault.unlockWithPassphrase('WrongPass!', bootstrap)).rejects.toThrow();

    // Passphrase unlock succeeds
    await vault.unlockWithPassphrase('MyPqcVault!2026', bootstrap);
    const loadedEpoch = await vault.loadEpochFromEnvelope(epoch.wrappedEnvelope);
    expect(loadedEpoch.byteLength).toBe(32);

    const ptB = await vault.decryptEnvelopeAuto(modeBEnv, { expectedSignerPub: signerPub });
    expect(JSON.parse(utf8Decode(ptB))).toEqual({ title: 'Quantum Sync' });
    const ptA = await vault.decryptEnvelopeAuto(modeAEnv, { expectedSignerPub: signerPub });
    expect(utf8Decode(ptA)).toBe('secret-key-wrap');

    // Tampered ciphertext fails hash/auth check
    await expect(
      vault.decryptEnvelopeModeB({ ...modeBEnv, ciphertextSha256: 'f'.repeat(64) })
    ).rejects.toThrow();

    // Recovery unlock succeeds
    vault.lock();
    await vault.unlockWithRecoveryKey(recoveryKeyFormatted, bootstrap);
    expect(vault.isUnlocked).toBe(true);
  });

  it('dual-reads legacy v1 calendar-vault and MEMOIR v1 envelopes', async () => {
    // Legacy calendar-vault / Android v1
    const salt = randomBytes(32);
    const legacyMaster = await derivePbkdf2LegacyMaster('legacy-pass', salt, 1000);
    const calDomainKey = deriveLegacyV1DomainKey(legacyMaster, 'calendar');
    const iv = randomBytes(12);
    const ctTag = await aesGcmEncrypt(
      calDomainKey,
      iv,
      utf8Encode(JSON.stringify({ id: 'old_1', title: 'Legacy Event' })),
      utf8Encode('v1|calendar|old_1')
    );
    const legacyEnv: EncryptedEnvelopeV1 = {
      v: 1,
      id: 'old_1',
      namespace: 'calendar',
      iv: b64StdEncode(iv),
      ciphertext: b64StdEncode(ctTag),
      ciphertextSha256: sha256Hex(ctTag),
      updatedAt: '2026-01-01T00:00:00.000Z',
    };

    const vault = new VaultCryptoV2();
    const plain = await vault.decryptEnvelopeAuto(legacyEnv, { legacyV1MasterKey: legacyMaster });
    expect(JSON.parse(utf8Decode(plain))).toEqual({ id: 'old_1', title: 'Legacy Event' });

    // Legacy MEMOIR v1 (256-byte padded block)
    const dek = randomBytes(32);
    const msgBytes = utf8Encode(JSON.stringify({ title: 'Old Diary', bodyMarkdown: 'Hello' }));
    const totalLen = Math.ceil((4 + msgBytes.byteLength) / 256) * 256;
    const padded = new Uint8Array(totalLen);
    new DataView(padded.buffer).setUint32(0, msgBytes.byteLength, false);
    padded.set(msgBytes, 4);
    const mNonce = randomBytes(12);
    const mCt = await aesGcmEncrypt(
      dek,
      mNonce,
      padded,
      utf8Encode('memoir:v1|memory|user:u1|id:m1')
    );
    const memoirV1: MemoirEnvelopeV1 = {
      envelopeVersion: 1,
      algorithm: 'AES-256-GCM',
      userId: 'u1',
      memoryId: 'm1',
      nonce: b64urlEncode(mNonce),
      ciphertext: b64urlEncode(mCt),
    };
    const mPlain = await decryptLegacyMemoirV1Envelope(memoirV1, dek);
    expect(JSON.parse(utf8Decode(mPlain))).toEqual({ title: 'Old Diary', bodyMarkdown: 'Hello' });
  });

  it('syncs bootstrap & modules with DriveBlobSyncClient, handles 412 retry, hash mismatch, and signature checks', async () => {
    const serverSign = generateSigningKeypair();
    const mock = createMockDriveServer({
      serverPriv: serverSign.priv,
      injectConflictOnce: true,
    });

    const client = new DriveBlobSyncClient({
      baseUrl: 'https://drive.local',
      getAuthToken: () => 'jwt-test-token',
      fetchImpl: mock.fetchImpl,
      strictServerSignature: true,
    });
    await client.fetchServerPublicKey();

    const vault = new VaultCryptoV2();
    const { bootstrap } = await vault.createVault('SyncPass!123', {
      argon2Params: { memoryKiB: 8192, iterations: 1, parallelism: 1 },
    });

    const { etag } = await client.putBootstrap(bootstrap);
    expect(etag).toBe('"boot-1"');
    const fetchedBoot = await client.getBootstrap();
    expect(fetchedBoot?.bootstrap.vaultId).toBe(bootstrap.vaultId);

    const localEvent: TestCalendarEvent = {
      id: 'evt_sync_1',
      kind: 'event',
      title: 'PQC Launch',
      dayKey: '2026-12-31',
      createdAt: '2026-12-31T20:00:00.000Z',
      updatedAt: '2026-12-31T20:00:00.000Z',
      deletedAt: null,
      rev: 1,
      deviceId: 'web_1',
    };

    // First manifest PUT gets 412 -> automatically retries and succeeds
    const pulled: TestCalendarEvent[] = [];
    const report = await client.syncModule({
      crypto: vault,
      namespace: 'calendar',
      prefix: 'cal',
      localRecords: [localEvent],
      saveRemoteRecord: (r) => pulled.push(r),
    });
    expect(report.pushed).toBe(1);
    expect(pulled.length).toBe(0);

    // Second device unlocks from Drive bootstrap & pulls event
    const vault2 = new VaultCryptoV2();
    await vault2.unlockWithPassphrase('SyncPass!123', fetchedBoot!.bootstrap);
    const pulled2: TestCalendarEvent[] = [];
    const report2 = await client.syncModule({
      crypto: vault2,
      namespace: 'calendar',
      prefix: 'cal',
      localRecords: [],
      saveRemoteRecord: (r) => pulled2.push(r),
    });
    expect(report2.pulled).toBe(1);
    expect(pulled2[0]?.title).toBe('PQC Launch');

    // Corrupt X-Ciphertext-SHA256 must throw HashMismatchError
    const badShaMock = createMockDriveServer({ serverPriv: serverSign.priv, corruptGetSha: true });
    const badShaClient = new DriveBlobSyncClient({
      baseUrl: 'https://drive.local',
      getAuthToken: () => 'jwt',
      fetchImpl: badShaMock.fetchImpl,
      serverPublicKey: serverSign.pub,
      strictServerSignature: true,
    });
    const raw = utf8Encode('opaque');
    await badShaClient.putBlob('cal/rec_' + 'a'.repeat(32) + '.enc', raw, {
      dataType: 'calendar',
      blobKind: 'record',
    });
    await expect(badShaClient.getBlob('cal/rec_' + 'a'.repeat(32) + '.enc')).rejects.toBeInstanceOf(
      HashMismatchError
    );

    // Corrupt X-Server-Signature must throw ServerSignatureError
    const badSigMock = createMockDriveServer({ serverPriv: serverSign.priv, corruptSignature: true });
    const badSigClient = new DriveBlobSyncClient({
      baseUrl: 'https://drive.local',
      getAuthToken: () => 'jwt',
      fetchImpl: badSigMock.fetchImpl,
      serverPublicKey: serverSign.pub,
      strictServerSignature: true,
    });
    await expect(badSigClient.listBlobs('cal/')).rejects.toBeInstanceOf(ServerSignatureError);
  });
});

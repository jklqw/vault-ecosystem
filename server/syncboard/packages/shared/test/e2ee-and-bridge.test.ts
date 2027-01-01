import {
  VaultCryptoV2,
  encKeypairFromSeeds,
  randomBytes,
  sha256Hex,
  signHttpServerResponse,
  signKeypairFromSeeds,
  utf8Encode,
} from '@jklqw/ecosystem-pqc';
import { describe, expect, it } from 'vitest';
import {
  SyncBoardDriveBridge,
  buildCanonicalSyncBoardDocV2,
  decodeEncryptedWsFrame,
  decryptBoardAsset,
  decryptBoardUpdate,
  defaultSbdEpochId,
  encodeEncryptedWsFrame,
  encryptBoardAsset,
  encryptBoardUpdate,
  generateBoardKey,
  parseEncPublicKey,
  serializeEncPublicKey,
  unwrapBoardKeyForMember,
  wrapBoardKeyForMember,
  type AnySyncBoardNamespaceRecord,
  type SyncBoardDocRecordV2,
  type SyncBoardFolderRecordV2,
} from '../src/index.js';

describe('@syncboard/shared Phase 5 — Hybrid PQC E2EE & Drive sbd/ Bridge', () => {
  it('wraps/unwraps BoardKey per member via ML-KEM-1024+X25519 Mode A and encrypts Yjs updates & assets', async () => {
    const aliceEnc = encKeypairFromSeeds(randomBytes(32), randomBytes(64));
    const bobEnc = encKeypairFromSeeds(randomBytes(32), randomBytes(64));
    const boardId = 'board_e2ee_001';
    const boardKey = generateBoardKey();

    // Serialize/parse public key round-trip
    const bobPub = parseEncPublicKey(serializeEncPublicKey(bobEnc.pub));
    expect(bobPub.kid).toBe(bobEnc.pub.kid);

    const aliceWrap = await wrapBoardKeyForMember(boardKey, boardId, aliceEnc.pub);
    const bobWrap = await wrapBoardKeyForMember(boardKey, boardId, bobPub);

    expect(await unwrapBoardKeyForMember(aliceWrap, aliceEnc.priv)).toEqual(boardKey);
    expect(await unwrapBoardKeyForMember(bobWrap, bobEnc.priv)).toEqual(boardKey);

    // Wrong member cannot unwrap Bob's wrappedBoardKey
    await expect(unwrapBoardKeyForMember(bobWrap, aliceEnc.priv)).rejects.toThrow();

    // Encrypted Yjs update framing + round-trip + tamper rejection
    const rawUpdate = utf8Encode('fake-yjs-crdt-update-bytes');
    const env = await encryptBoardUpdate(boardId, rawUpdate, boardKey, 'upd_1');
    const wsFrame = encodeEncryptedWsFrame(env);
    expect(wsFrame[0]).toBe(4); // WS_MESSAGE.ENCRYPTED_UPDATE

    const decodedEnv = decodeEncryptedWsFrame(wsFrame);
    expect(decodedEnv).not.toBeNull();
    expect(await decryptBoardUpdate(decodedEnv!, boardKey, boardId)).toEqual(rawUpdate);
    await expect(decryptBoardUpdate(decodedEnv!, boardKey, 'wrong_board')).rejects.toThrow();

    // Encrypted asset round-trip (direct BoardKey and Mode A-wrapped FileKey)
    const rawAsset = randomBytes(1024);
    const encDirect = await encryptBoardAsset(boardId, 'asset_1', rawAsset, boardKey);
    expect(
      await decryptBoardAsset(
        boardId,
        'asset_1',
        encDirect.ciphertextBytes,
        encDirect.iv,
        boardKey,
      ),
    ).toEqual(rawAsset);

    const encModeA = await encryptBoardAsset(boardId, 'asset_2', rawAsset, boardKey, bobEnc.pub);
    expect(encModeA.wrappedFileKeyJson).toBeDefined();
    expect(
      await decryptBoardAsset(boardId, 'asset_2', encModeA.ciphertextBytes, encModeA.iv, boardKey, {
        wrappedFileKeyJson: encModeA.wrappedFileKeyJson,
        recipientEncPriv: bobEnc.priv,
      }),
    ).toEqual(rawAsset);
  });

  it('syncs sbd/ docs & folders with ep_sbd_ epoch scoping while preserving launcher_layout', async () => {
    const serverKp = signKeypairFromSeeds(randomBytes(32), randomBytes(32));
    const store = new Map<
      string,
      { data: Uint8Array; etag: string; sha: string; dataType: string; blobKind: string }
    >();
    let seq = 1;

    const sign = (method: string, pathWithQuery: string, body: Uint8Array) => {
      const ts = new Date().toISOString();
      return signHttpServerResponse(
        method,
        pathWithQuery,
        ts,
        body,
        serverKp.priv,
      ) as unknown as Record<string, string>;
    };

    const fetchImpl: typeof fetch = async (input, init) => {
      const url = new URL(
        typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url,
      );
      const method = (init?.method ?? 'GET').toUpperCase();
      const pathWithQuery = `${url.pathname}${url.search}`;
      const hdrs = new Headers(init?.headers);

      if (url.pathname.startsWith('/api/v1/blobs/')) {
        const blobId = url.pathname.slice('/api/v1/blobs/'.length);
        if (blobId.includes('%2F')) {
          return new Response(utf8Encode('encoded slash'), { status: 400 });
        }
        if (method === 'GET') {
          const item = store.get(blobId);
          if (!item)
            return new Response(new Uint8Array(0), {
              status: 404,
              headers: sign(method, pathWithQuery, new Uint8Array(0)),
            });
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
          const body =
            init?.body instanceof Uint8Array
              ? init.body
              : new Uint8Array(await new Response(init?.body).arrayBuffer());
          const sha = sha256Hex(body);
          if (hdrs.get('X-Ciphertext-SHA256') !== sha) {
            return new Response(utf8Encode('HASH_MISMATCH'), {
              status: 422,
              headers: sign(method, pathWithQuery, utf8Encode('HASH_MISMATCH')),
            });
          }
          const etag = `"s_${seq++}"`;
          store.set(blobId, {
            data: body,
            etag,
            sha,
            dataType: hdrs.get('X-Vault-Data-Type') ?? 'syncboard',
            blobKind: hdrs.get('X-Blob-Kind') ?? 'record',
          });
          return new Response(new Uint8Array(0), {
            status: 200,
            headers: { ETag: etag, ...sign(method, pathWithQuery, new Uint8Array(0)) },
          });
        }
      }
      return new Response(utf8Encode('not found'), { status: 404 });
    };

    const vault = new VaultCryptoV2();
    const { bootstrap } = await vault.createVault('SyncBoard-Drive-Pass-2026!', {
      argon2Params: { memoryKiB: 1024, iterations: 1, parallelism: 1, hashLen: 32 },
    });

    const bridge = new SyncBoardDriveBridge({
      driveBaseUrl: 'https://drive.local',
      getAuthToken: () => 'jwt',
      fetchImpl,
      serverPublicKey: serverKp.pub,
      strictServerSignature: true,
    });

    const doc = buildCanonicalSyncBoardDocV2({
      id: 'doc_1',
      title: 'Design Notes',
      docType: 'MARKDOWN',
      content: '# Hello Android',
      folderPath: '/Engineering/Specs',
      deviceId: 'syncboard_web',
    });
    const folder: SyncBoardFolderRecordV2 = {
      id: 'fld_1',
      kind: 'drive_folder',
      name: 'Engineering',
      parentPath: '/',
      createdAt: new Date().toISOString(),
      updatedAt: new Date().toISOString(),
      deletedAt: null,
      rev: 1,
      deviceId: 'syncboard_web',
    };
    const androidLauncher: AnySyncBoardNamespaceRecord = {
      id: 'launcher_default',
      kind: 'launcher_layout',
      grid: [1, 2, 3],
      createdAt: new Date().toISOString(),
      updatedAt: new Date().toISOString(),
      deletedAt: null,
      rev: 1,
      deviceId: 'android_1',
    };

    const pushed = await bridge.syncNamespace({
      vault,
      localRecords: [doc, folder, androidLauncher],
    });
    expect(pushed.pushed).toBe(3);
    expect(pushed.manifest.activeEpochId.startsWith('ep_sbd_')).toBe(true);
    expect(pushed.manifest.activeEpochId).toBe(defaultSbdEpochId());
    expect(Object.keys(pushed.manifest.records)).toContain('launcher_default');

    // Second device pulls and verifies doc/folder decoded + launcher_layout ignored cleanly
    const vault2 = new VaultCryptoV2();
    await vault2.unlockWithPassphrase('SyncBoard-Drive-Pass-2026!', bootstrap);
    const pulled = await bridge.syncNamespace({ vault: vault2, localRecords: [] });
    expect(pulled.pulled).toBe(3);
    expect(pulled.documents).toHaveLength(1);
    expect((pulled.documents[0] as SyncBoardDocRecordV2).title).toBe('Design Notes');
    expect(pulled.folders).toHaveLength(1);
    expect(pulled.ignoredCount).toBe(1);
    // Remote launcher_layout MUST remain in manifest
    expect(Object.keys(pulled.manifest.records)).toContain('launcher_default');
  });
});

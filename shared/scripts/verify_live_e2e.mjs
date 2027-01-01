#!/usr/bin/env node
/**
 * Live E2E Interoperability Driver (Node 22+ / TypeScript compiled SDKs).
 *
 * Exercises a live ephemeral Drive/backend FastAPI server across:
 *   - `@jklqw/ecosystem-pqc` (VaultCryptoV2, DriveBlobSyncClient, ServerSignatureVerifier)
 *   - `@memoir/crypto` (`buildCanonicalMemoirRecordV2`, `MemoirDriveSyncBridge`)
 *   - `@syncboard/shared` (`buildCanonicalSyncBoardDocV2`, `SyncBoardDriveBridge`)
 *   - Canonical Calendar v2 event + task records (`cal/`)
 *
 * Verifies:
 *   - Register/Login JWT auth & `GET /api/v1/vault/server-public-key`
 *   - `PUT/GET /api/v1/vault/bootstrap` + passphrase & 53-char recovery key unlock on 2nd device
 *   - Mode B blobs with Mode A-wrapped module-scoped epochs (`ep_mem_`, `ep_cal_`, `ep_sbd_`)
 *   - `If-Match` stale ETag -> `412 Precondition Failed`
 *   - Tampered `X-Ciphertext-SHA256` -> `422`
 *   - `HYBRID-MLDSA87-ED25519` response signature verification on every `/api/v1/vault/*` & `/api/v1/blobs*` call
 *   - Cross-client `SyncBoardDriveBridge` pulls Markdown doc while ignoring Android `launcher_layout`
 *
 * Emits `/tmp/e2e_drive_transcript.json` for independent Python (`pqc_vault`) verification.
 */

import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const MONO_ROOT = path.resolve(__dirname, "../..");

const {
  DriveBlobSyncClient,
  VaultCryptoV2,
  b64urlEncode,
  sha256Hex,
  utf8Encode,
  utf8Decode,
  verifyHttpServerResponse,
} = await import(path.join(MONO_ROOT, "server/packages/ecosystem-pqc-ts/dist/esm/index.js"));

const { MemoirDriveSyncBridge, buildCanonicalMemoirRecordV2 } = await import(
  path.join(MONO_ROOT, "server/memoir/packages/crypto/dist/v2.js")
);

const { SyncBoardDriveBridge, buildCanonicalSyncBoardDocV2 } = await import(
  path.join(MONO_ROOT, "server/syncboard/packages/shared/dist/esm/index.js")
);

const DRIVE_URL = (process.env.DRIVE_URL || "http://127.0.0.1:18765").replace(/\/+$/, "");
const TRANSCRIPT_PATH = process.env.E2E_TRANSCRIPT_PATH || "/tmp/e2e_drive_transcript.json";

const TEST_EMAIL = `e2e-${Date.now()}@example.com`;
const TEST_PASSWORD = "E2E!StrongPassword#2027";
const VAULT_PASSPHRASE = "ecosystem-e2e-passphrase-2027";

const signedExchanges = [];
let serverPubJson = null;

async function recordingFetch(input, init) {
  const urlStr = typeof input === "string" ? input : input.url;
  const method = (init?.method || (typeof input !== "string" ? input.method : "GET")).toUpperCase();
  const parsedUrl = new URL(urlStr);
  const pathWithQuery = `${parsedUrl.pathname}${parsedUrl.search}`;

  const res = await globalThis.fetch(input, init);
  const rawBytes = new Uint8Array(await res.arrayBuffer());

  if (
    pathWithQuery.startsWith("/api/v1/vault/") ||
    pathWithQuery.startsWith("/api/v1/blobs")
  ) {
    const alg = res.headers.get("x-server-alg");
    const ts = res.headers.get("x-server-timestamp");
    const sig = res.headers.get("x-server-signature");
    if (alg || ts || sig) {
      signedExchanges.push({
        method,
        pathWithQuery,
        status: res.status,
        bodyB64u: b64urlEncode(rawBytes),
        headers: {
          "X-Server-Alg": alg || "",
          "X-Server-Timestamp": ts || "",
          "X-Server-Signature": sig || "",
        },
      });
    }
  }

  // Reconstruct a fresh Response so downstream callers can read body normally.
  const outHeaders = new Headers(res.headers);
  const isNullBodyStatus = res.status === 204 || res.status === 205 || res.status === 304;
  return new Response(isNullBodyStatus ? null : rawBytes, {
    status: res.status,
    statusText: res.statusText,
    headers: outHeaders,
  });
}

async function main() {
  console.log(`[live-e2e] Target Drive server: ${DRIVE_URL}`);

  // 1. Register & Login on real Drive backend
  const regRes = await fetch(`${DRIVE_URL}/api/v1/auth/register`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      email: TEST_EMAIL,
      full_name: "Ecosystem E2E User",
      password: TEST_PASSWORD,
    }),
  });
  assert.equal(regRes.status, 201, `register failed: ${regRes.status} ${await regRes.text()}`);

  const loginRes = await fetch(`${DRIVE_URL}/api/v1/auth/login`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ email: TEST_EMAIL, password: TEST_PASSWORD }),
  });
  assert.equal(loginRes.status, 200, `login failed: ${loginRes.status}`);
  const { access_token: jwt } = await loginRes.json();
  assert.ok(jwt, "expected JWT access_token");

  // 2. Fetch server hybrid PQC public key & construct strict-verifying client
  const anonClient = new DriveBlobSyncClient({
    baseUrl: DRIVE_URL,
    getAuthToken: () => jwt,
    fetchImpl: recordingFetch,
    strictServerSignature: false,
  });
  serverPubJson = await anonClient.fetchServerPublicKey();
  assert.equal(serverPubJson.alg, "HYBRID-MLDSA87-ED25519");
  assert.ok(serverPubJson.ed25519PublicKey && serverPubJson.mlDsa87PublicKey);

  // Also verify the server-public-key response signature itself in TS
  const serverPubKeyObj = {
    kid: serverPubJson.kid,
    ed25519Public: new Uint8Array(Buffer.from(serverPubJson.ed25519PublicKey, "base64url")),
    mlDsa87Public: new Uint8Array(Buffer.from(serverPubJson.mlDsa87PublicKey, "base64url")),
  };
  for (const ex of signedExchanges) {
    const ok = verifyHttpServerResponse(
      ex.method,
      ex.pathWithQuery,
      {
        alg: ex.headers["X-Server-Alg"],
        timestamp: ex.headers["X-Server-Timestamp"],
        signature: ex.headers["X-Server-Signature"],
      },
      Buffer.from(ex.bodyB64u, "base64url"),
      serverPubKeyObj,
    );
    assert.ok(ok, `Initial server signature verification failed for ${ex.method} ${ex.pathWithQuery}`);
  }

  const client = new DriveBlobSyncClient({
    baseUrl: DRIVE_URL,
    getAuthToken: () => jwt,
    fetchImpl: recordingFetch,
    serverPublicKey: serverPubKeyObj,
    strictServerSignature: true,
  });

  // 3. Create v2 Hybrid PQC vault, upload bootstrap, unlock on simulated 2nd device (passphrase + recovery)
  const device1 = new VaultCryptoV2();
  const { bootstrap, recoveryKeyFormatted } = await device1.createVault(VAULT_PASSPHRASE);
  const { etag: bootEtag } = await client.putBootstrap(bootstrap);
  assert.ok(bootEtag, "expected bootstrap ETag");

  const fetchedBoot = await client.getBootstrap();
  assert.ok(fetchedBoot, "expected fetched bootstrap");
  assert.equal(fetchedBoot.bootstrap.vaultId, bootstrap.vaultId);

  const device2Pass = new VaultCryptoV2();
  await device2Pass.unlockWithPassphrase(VAULT_PASSPHRASE, fetchedBoot.bootstrap);
  assert.equal(device2Pass.encryptionPublicKey.kid, device1.encryptionPublicKey.kid);

  const device2Rec = new VaultCryptoV2();
  await device2Rec.unlockWithRecoveryKey(recoveryKeyFormatted, fetchedBoot.bootstrap);
  assert.equal(device2Rec.encryptionPublicKey.kid, device1.encryptionPublicKey.kid);
  console.log("[live-e2e] Bootstrap upload/fetch + passphrase & recovery unlock OK");

  // 4. Push canonical v2 records across MEMOIR (`mem/`), Calendar (`cal/`), SyncBoard (`sbd/`)
  const now = "2027-01-01T09:00:00.000Z";
  const dayKey = "2027-01-01";

  const memoirRecord = buildCanonicalMemoirRecordV2({
    id: "mem-e2e-001",
    entryDate: now,
    dayKey,
    title: "Cross-Platform PQC Reflection",
    bodyMarkdown: "Synced via **ML-KEM-1024 + X25519** across Drive, Android, MEMOIR, and Calendar.",
    mood: "grateful",
    tags: ["pqc", "e2e"],
    rev: 1,
    deviceId: "device-node-1",
    createdAt: now,
    updatedAt: now,
  });

  const memoirBridge = new MemoirDriveSyncBridge({
    driveBaseUrl: DRIVE_URL,
    getAuthToken: () => jwt,
    fetchImpl: recordingFetch,
    serverPublicKey: serverPubKeyObj,
    strictServerSignature: true,
  });
  const memPush = await memoirBridge.syncMemories({
    vault: device1,
    localRecords: [memoirRecord],
    saveRemoteRecord: () => {},
    epochId: "ep_mem_2027_01_01",
  });
  assert.equal(memPush.pushed, 1, "expected 1 MEMOIR record pushed");

  const calEvent = {
    id: "cal-evt-e2e-001",
    kind: "event",
    title: "PQC Key Rotation Review",
    notes: "Quarterly ecosystem audit",
    dayKey,
    startTime: "2027-01-01T10:00:00.000Z",
    endTime: "2027-01-01T11:00:00.000Z",
    allDay: false,
    color: "#38bdf8",
    tags: ["security"],
    memoirLinks: [memoirRecord.id],
    recurrence: { freq: "MONTHLY", interval: 3 },
    createdAt: now,
    updatedAt: now,
    deletedAt: null,
    rev: 1,
    deviceId: "device-node-1",
  };
  const calTask = {
    id: "cal-tsk-e2e-001",
    kind: "task",
    title: "Rotate Drive server SPKI pin",
    notes: "Verify Android release build",
    dayKey,
    allDay: true,
    color: "#22c55e",
    tags: ["ops"],
    completed: false,
    priority: "high",
    memoirLinks: [],
    createdAt: now,
    updatedAt: now,
    deletedAt: null,
    rev: 1,
    deviceId: "device-node-1",
  };

  const calPush = await client.syncModule({
    crypto: device1,
    namespace: "calendar",
    prefix: "cal",
    localRecords: [calEvent, calTask],
    saveRemoteRecord: () => {},
    epochId: "ep_cal_2027_01_01",
  });
  assert.equal(calPush.pushed, 2, "expected 2 Calendar records pushed");

  const sbdDoc = buildCanonicalSyncBoardDocV2({
    id: "sbd-doc-e2e-001",
    title: "Ecosystem Architecture.md",
    docType: "MARKDOWN",
    content: "# SUPER PQC Architecture\n\nVerified end-to-end across Python, TS, Kotlin, and Go.",
    folderPath: "/docs",
    sourceAppHint: "syncboard-web",
    createdAt: now,
    updatedAt: now,
    rev: 1,
    deviceId: "device-node-1",
  });
  const androidLauncherLayout = {
    id: "android-launcher-layout-v1",
    kind: "launcher_layout",
    gridCols: 4,
    pages: [{ apps: ["ir.jklqw.vaultsync"] }],
    createdAt: now,
    updatedAt: now,
    deletedAt: null,
    rev: 1,
    deviceId: "android-pixel-9",
  };

  const sbdBridge = new SyncBoardDriveBridge({
    driveBaseUrl: DRIVE_URL,
    getAuthToken: () => jwt,
    fetchImpl: recordingFetch,
    serverPublicKey: serverPubKeyObj,
    strictServerSignature: true,
  });
  const sbdPush = await sbdBridge.syncNamespace({
    vault: device1,
    localRecords: [sbdDoc, androidLauncherLayout],
    epochId: "ep_sbd_2027_01_01",
  });
  assert.equal(sbdPush.pushed, 2, "expected 2 sbd records pushed (doc + launcher_layout)");
  console.log("[live-e2e] Pushed mem/ (1), cal/ (2), sbd/ (2 incl. launcher_layout) OK");

  // 5. Verify live Drive server rejects stale If-Match (412) and tampered X-Ciphertext-SHA256 (422)
  const memManifestRaw = await client.getBlob("mem/manifest.enc");
  assert.ok(memManifestRaw, "expected mem/manifest.enc on Drive");

  const staleRes = await recordingFetch(`${DRIVE_URL}/api/v1/blobs/mem/manifest.enc`, {
    method: "PUT",
    headers: {
      Authorization: `Bearer ${jwt}`,
      "Content-Type": "application/octet-stream",
      "X-Vault-Data-Type": "manifest",
      "X-Blob-Kind": "manifest",
      "X-Ciphertext-SHA256": await sha256Hex(memManifestRaw.data),
      "If-Match": '"00000000000000000000000000000000"',
    },
    body: memManifestRaw.data,
  });
  assert.equal(staleRes.status, 412, `expected 412 on stale If-Match, got ${staleRes.status}`);

  const tamperedShaRes = await recordingFetch(`${DRIVE_URL}/api/v1/blobs/mem/manifest.enc`, {
    method: "PUT",
    headers: {
      Authorization: `Bearer ${jwt}`,
      "Content-Type": "application/octet-stream",
      "X-Vault-Data-Type": "manifest",
      "X-Blob-Kind": "manifest",
      "X-Ciphertext-SHA256": "f".repeat(64),
    },
    body: memManifestRaw.data,
  });
  assert.equal(tamperedShaRes.status, 422, `expected 422 on tampered X-Ciphertext-SHA256, got ${tamperedShaRes.status}`);
  console.log("[live-e2e] Drive server enforced If-Match (412) & X-Ciphertext-SHA256 (422) OK");

  // 6. Cross-client pull on fresh simulated device 2 (verifies launcher_layout ignored!)
  const pulledMemories = [];
  await memoirBridge.syncMemories({
    vault: device2Pass,
    localRecords: [],
    saveRemoteRecord: (r) => pulledMemories.push(r),
    epochId: "ep_mem_2027_01_01",
  });
  assert.equal(pulledMemories.length, 1);
  assert.deepEqual(pulledMemories[0], memoirRecord);

  const pulledCal = [];
  await client.syncModule({
    crypto: device2Rec,
    namespace: "calendar",
    prefix: "cal",
    localRecords: [],
    saveRemoteRecord: (r) => pulledCal.push(r),
    epochId: "ep_cal_2027_01_01",
  });
  assert.equal(pulledCal.length, 2);
  assert.ok(pulledCal.some((r) => r.id === calEvent.id && r.kind === "event"));
  assert.ok(pulledCal.some((r) => r.id === calTask.id && r.kind === "task"));

  const sbdPull = await sbdBridge.syncNamespace({
    vault: device2Pass,
    localRecords: [],
    epochId: "ep_sbd_2027_01_01",
  });
  assert.equal(sbdPull.documents.length, 1);
  assert.equal(sbdPull.documents[0].title, sbdDoc.title);
  assert.equal(sbdPull.ignoredCount, 1, "expected Android launcher_layout to be preserved & ignored");
  console.log("[live-e2e] Device 2 cross-module decrypt + SyncBoard launcher_layout ignore OK");

  // 7. Capture exact raw blobs from live Drive server for independent Python (`pqc_vault`) verification
  const memBlobId = device1.deriveBlindBlobId("mem", memoirRecord.id);
  const calEvtBlobId = device1.deriveBlindBlobId("cal", calEvent.id);
  const calTskBlobId = device1.deriveBlindBlobId("cal", calTask.id);
  const sbdDocBlobId = device1.deriveBlindBlobId("sbd", sbdDoc.id);

  const calManifestRaw = await client.getBlob("cal/manifest.enc");
  const sbdManifestRaw = await client.getBlob("sbd/manifest.enc");
  const memBlobRaw = await client.getBlob(memBlobId);
  const calEvtBlobRaw = await client.getBlob(calEvtBlobId);
  const calTskBlobRaw = await client.getBlob(calTskBlobId);
  const sbdDocBlobRaw = await client.getBlob(sbdDocBlobId);

  assert.ok(calManifestRaw && sbdManifestRaw && memBlobRaw && calEvtBlobRaw && calTskBlobRaw && sbdDocBlobRaw);

  // Confirm ciphertextSha256 (raw AEAD ct||tag) != wireSha256 (raw JSON bytes)
  const memEnv = JSON.parse(utf8Decode(memBlobRaw.data));
  assert.notEqual(memEnv.ciphertextSha256, memBlobRaw.wireSha256, "ciphertextSha256 must differ from wireSha256");

  const transcript = {
    serverPublicKey: serverPubJson,
    passphrase: VAULT_PASSPHRASE,
    recoveryKeyFormatted,
    bootstrap: fetchedBoot.bootstrap,
    signedExchanges,
    blobs: {
      memManifest: utf8Decode(memManifestRaw.data),
      calManifest: utf8Decode(calManifestRaw.data),
      sbdManifest: utf8Decode(sbdManifestRaw.data),
      memRecord: { blobId: memBlobId, wireJson: utf8Decode(memBlobRaw.data), expectedId: memoirRecord.id, expectedTitle: memoirRecord.title },
      calEvent: { blobId: calEvtBlobId, wireJson: utf8Decode(calEvtBlobRaw.data), expectedId: calEvent.id, expectedTitle: calEvent.title },
      calTask: { blobId: calTskBlobId, wireJson: utf8Decode(calTskBlobRaw.data), expectedId: calTask.id, expectedTitle: calTask.title },
      sbdDoc: { blobId: sbdDocBlobId, wireJson: utf8Decode(sbdDocBlobRaw.data), expectedId: sbdDoc.id, expectedTitle: sbdDoc.title },
    },
  };
  fs.writeFileSync(TRANSCRIPT_PATH, JSON.stringify(transcript, null, 2), "utf8");
  console.log(`[live-e2e] Wrote ${signedExchanges.length} signed HTTP exchanges + raw Drive blobs to ${TRANSCRIPT_PATH}`);
}

main().catch((err) => {
  console.error("[live-e2e] FAILED:", err);
  process.exit(1);
});

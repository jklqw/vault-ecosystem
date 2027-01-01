package ir.jklqw.vaultsync.core.sync

import ir.jklqw.vaultsync.core.crypto.HybridPqCryptoEngine
import ir.jklqw.vaultsync.core.crypto.KeyDomain
import ir.jklqw.vaultsync.core.crypto.VaultCryptoEngine
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.model.BlobKind
import ir.jklqw.vaultsync.core.model.BlobUploadDescriptor
import ir.jklqw.vaultsync.core.model.EncryptedEnvelope
import ir.jklqw.vaultsync.core.model.ManifestEntry
import ir.jklqw.vaultsync.core.model.SyncManifest
import ir.jklqw.vaultsync.core.model.SyncModule
import ir.jklqw.vaultsync.core.model.SyncReport
import ir.jklqw.vaultsync.core.network.DriveTransport
import ir.jklqw.vaultsync.core.storage.EncryptedVaultDb
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.time.Instant

/**
 * Multi-module Zero-Knowledge Drive Sync Engine:
 * - Encrypts on device -> tags explicit `dataType` + computes `SHA-256(uploadedBytes)` -> uploads
 * - Verifies remote `ciphertextSha256` on pull before decrypting & persisting locally
 * - Syncs chunked encrypted gallery media blobs (`gal/chunk_<id>.enc`) with per-chunk SHA-256
 * - Deterministic LWW conflict resolution (`updatedAt -> rev -> deviceId`) + Tombstone deletes
 */
class DriveSyncEngine(
    private val crypto: VaultCryptoEngine,
    private val db: EncryptedVaultDb,
    private val transportProvider: () -> DriveTransport
) {
    fun syncAllModules(vaultId: String, modules: List<SyncModule> = SyncModule.entries): SyncReport {
        if (!crypto.isUnlocked) {
            throw IllegalStateException("Vault must be unlocked to sync encrypted Drive manifests.")
        }

        val transport = transportProvider()
        var totalPushed = 0
        var totalPulled = 0
        var totalChunks = 0
        var totalConflicts = 0
        var totalHashes = 0
        var totalBlobs = 0

        for (module in modules) {
            if (module == SyncModule.GALLERY) {
                val uploadedChunks = syncGalleryChunks(transport)
                totalChunks += uploadedChunks
                totalHashes += uploadedChunks
            }
            val res = syncModuleWithRetry(vaultId, module, transport)
            totalPushed += res.pushed
            totalPulled += res.pulled
            totalConflicts += res.conflicts
            totalHashes += res.hashesVerified
            totalBlobs += res.remoteBlobs
        }

        return SyncReport(
            pushed = totalPushed,
            pulled = totalPulled,
            chunksUploaded = totalChunks,
            conflictsResolved = totalConflicts,
            hashesVerified = totalHashes,
            syncedAt = Instant.now().toString(),
            modulesSynced = modules.size,
            remoteBlobCount = totalBlobs
        )
    }

    /**
     * Uploads encrypted 1 MB gallery chunks stored under namespace `gallery_chunk` with explicit
     * `dataType = "gallery"`, `blobKind = CHUNK`, and per-chunk `X-Ciphertext-SHA256`.
     */
    private fun syncGalleryChunks(transport: DriveTransport): Int {
        val localChunks = db.getEnvelopesByNamespace("gallery_chunk")
        if (localChunks.isEmpty()) return 0

        val existingRemote = transport.listBlobs("gal/chunk_", dataTypeFilter = "gallery")
            .map { it.blobId }.toHashSet()

        var uploaded = 0
        for (chunkEnv in localChunks) {
            val blobId = "gal/chunk_${chunkEnv.id}.enc"
            if (blobId in existingRemote) continue

            val wireBytes = chunkEnv.toJson().toString().toByteArray(StandardCharsets.UTF_8)
            val wireSha256 = ZeroKnowledgeCrypto.toHex(ZeroKnowledgeCrypto.sha256(wireBytes))
            val parts = chunkEnv.id.split("_")
            val chunkIdx = parts.lastOrNull()?.toIntOrNull()

            transport.putBlob(
                blobId = blobId,
                data = wireBytes,
                descriptor = BlobUploadDescriptor(
                    dataType = SyncModule.GALLERY.namespace,
                    blobKind = BlobKind.CHUNK,
                    ciphertextSha256 = wireSha256,
                    chunkIndex = chunkIdx
                )
            )
            uploaded += 1
        }
        return uploaded
    }

    private data class ModulePassResult(
        val pushed: Int,
        val pulled: Int,
        val conflicts: Int,
        val hashesVerified: Int,
        val remoteBlobs: Int
    )

    private fun syncModuleWithRetry(
        vaultId: String,
        module: SyncModule,
        transport: DriveTransport
    ): ModulePassResult {
        repeat(2) { attempt ->
            try {
                return performModuleSyncPass(vaultId, module, transport)
            } catch (e: Exception) {
                val isConflict = e.message?.contains("SYNC_CONFLICT") == true
                if (!isConflict || attempt == 1) throw e
            }
        }
        throw IllegalStateException("Sync retry exhausted for ${module.namespace}")
    }

    private fun performModuleSyncPass(
        vaultId: String,
        module: SyncModule,
        transport: DriveTransport
    ): ModulePassResult {
        var pushed = 0
        var pulled = 0
        var conflicts = 0
        var hashesVerified = 0

        val manifestBlobId = "${module.drivePrefix}/manifest.enc"
        val remoteManifestBlob = transport.getBlob(manifestBlobId)
        var remoteManifest: SyncManifest? = null
        var remoteManifestEtag: String? = null
        val pqcEngine = crypto as? HybridPqCryptoEngine
        val remoteEpochsObj = JSONObject()
        var activeEpochId = pqcEngine?.currentActiveEpochId ?: HybridPqCryptoEngine.DEFAULT_EPOCH_ID

        if (remoteManifestBlob != null) {
            remoteManifestEtag = remoteManifestBlob.etag
            hashesVerified += 1
            val env = EncryptedEnvelope.fromJson(
                JSONObject(String(remoteManifestBlob.data, StandardCharsets.UTF_8))
            )
            val json = crypto.decryptJsonEnvelope(KeyDomain.DRIVE_SYNC, env)
            val epochs = json.optJSONObject("epochs")
            if (pqcEngine != null && epochs != null) {
                val eKeys = epochs.keys()
                while (eKeys.hasNext()) {
                    val ekId = eKeys.next()
                    val wrappedObj = epochs.getJSONObject(ekId)
                    remoteEpochsObj.put(ekId, wrappedObj)
                    runCatching { pqcEngine.loadEpochFromModeAEnvelope(EncryptedEnvelope.fromJson(wrappedObj)) }
                }
                activeEpochId = json.optString("activeEpochId", activeEpochId)
            }
            remoteManifest = SyncManifest.fromJson(json)
        }
        if (pqcEngine != null && !remoteEpochsObj.has(activeEpochId)) {
            val epKey = pqcEngine.getEpochKey(activeEpochId)
                ?: pqcEngine.randomBytes(32).also { pqcEngine.registerEpochKey(activeEpochId, it) }
            remoteEpochsObj.put(activeEpochId, pqcEngine.wrapEpochKeyModeA(activeEpochId, epKey).toJson())
        }

        val localEnvelopes = db.getEnvelopesByNamespace(module.namespace)
        val localMap = LinkedHashMap<String, Pair<EncryptedEnvelope, JSONObject>>()
        for (env in localEnvelopes) {
            val payload = crypto.decryptJsonEnvelope(module.domain, env)
            localMap[env.id] = env to payload
        }

        val remoteEntries = remoteManifest?.records ?: emptyMap()
        val allIds = LinkedHashSet<String>().apply {
            addAll(localMap.keys)
            addAll(remoteEntries.keys)
        }
        val merged = LinkedHashMap<String, ManifestEntry>()

        for (recordId in allIds) {
            val localItem = localMap[recordId]
            val remoteMeta = remoteEntries[recordId]
            val blobId = remoteMeta?.blobId
                ?: crypto.deriveBlindBlobId(module.drivePrefix, recordId)
            require(ZK_BLOB_ID_RE.matches(blobId)) { "Invalid Drive ZK blobId: $blobId" }

            if (localItem != null && remoteMeta == null) {
                val (env, rec) = localItem
                val wireBytes = env.toJson().toString().toByteArray(StandardCharsets.UTF_8)
                val wireSha256 = ZeroKnowledgeCrypto.toHex(ZeroKnowledgeCrypto.sha256(wireBytes))
                transport.putBlob(
                    blobId = blobId,
                    data = wireBytes,
                    descriptor = BlobUploadDescriptor(
                        dataType = module.namespace,
                        blobKind = BlobKind.RECORD,
                        ciphertextSha256 = wireSha256
                    )
                )
                pushed += 1
                hashesVerified += 1
                merged[recordId] = ManifestEntry(
                    recordId = recordId,
                    blobId = blobId,
                    dataType = module.namespace,
                    ciphertextSha256 = wireSha256,
                    updatedAt = rec.optString("updatedAt", env.updatedAt),
                    rev = rec.optInt("rev", 1),
                    deleted = !rec.isNull("deletedAt") && rec.optString("deletedAt").isNotEmpty()
                )
            } else if (localItem == null && remoteMeta != null) {
                val remoteBlob = transport.getBlob(remoteMeta.blobId)
                if (remoteBlob != null) {
                    verifyManifestHashIfPresent(remoteBlob.data, remoteMeta.ciphertextSha256, remoteMeta.blobId)
                    val remoteEnv = EncryptedEnvelope.fromJson(
                        JSONObject(String(remoteBlob.data, StandardCharsets.UTF_8))
                    )
                    crypto.decryptJsonEnvelope(module.domain, remoteEnv)
                    db.putEnvelope(remoteEnv)
                    pulled += 1
                    hashesVerified += 1
                    merged[recordId] = remoteMeta
                }
            } else if (localItem != null && remoteMeta != null) {
                val (localEnv, localRec) = localItem
                val localUpdated = localRec.optString("updatedAt", localEnv.updatedAt)
                val localRev = localRec.optInt("rev", 1)

                if (localUpdated == remoteMeta.updatedAt && localRev == remoteMeta.rev) {
                    merged[recordId] = remoteMeta
                    continue
                }

                val remoteBlob = transport.getBlob(remoteMeta.blobId)
                if (remoteBlob == null) {
                    val wireBytes = localEnv.toJson().toString().toByteArray(StandardCharsets.UTF_8)
                    val wireSha256 = ZeroKnowledgeCrypto.toHex(ZeroKnowledgeCrypto.sha256(wireBytes))
                    transport.putBlob(
                        blobId = blobId,
                        data = wireBytes,
                        descriptor = BlobUploadDescriptor(
                            dataType = module.namespace,
                            blobKind = BlobKind.RECORD,
                            ciphertextSha256 = wireSha256
                        )
                    )
                    pushed += 1
                    hashesVerified += 1
                    merged[recordId] = ManifestEntry(
                        recordId = recordId,
                        blobId = blobId,
                        dataType = module.namespace,
                        ciphertextSha256 = wireSha256,
                        updatedAt = localUpdated,
                        rev = localRev,
                        deleted = !localRec.isNull("deletedAt") && localRec.optString("deletedAt").isNotEmpty()
                    )
                    continue
                }

                verifyManifestHashIfPresent(remoteBlob.data, remoteMeta.ciphertextSha256, remoteMeta.blobId)
                val remoteEnv = EncryptedEnvelope.fromJson(
                    JSONObject(String(remoteBlob.data, StandardCharsets.UTF_8))
                )
                val remoteRec = crypto.decryptJsonEnvelope(module.domain, remoteEnv)
                val cmp = compareRecords(localRec, remoteRec)
                conflicts += 1
                hashesVerified += 1

                if (cmp >= 0) {
                    val wireBytes = localEnv.toJson().toString().toByteArray(StandardCharsets.UTF_8)
                    val wireSha256 = ZeroKnowledgeCrypto.toHex(ZeroKnowledgeCrypto.sha256(wireBytes))
                    transport.putBlob(
                        blobId = blobId,
                        data = wireBytes,
                        descriptor = BlobUploadDescriptor(
                            dataType = module.namespace,
                            blobKind = BlobKind.RECORD,
                            ciphertextSha256 = wireSha256
                        ),
                        expectedEtag = remoteBlob.etag
                    )
                    pushed += 1
                    merged[recordId] = ManifestEntry(
                        recordId = recordId,
                        blobId = blobId,
                        dataType = module.namespace,
                        ciphertextSha256 = wireSha256,
                        updatedAt = localUpdated,
                        rev = localRev,
                        deleted = !localRec.isNull("deletedAt") && localRec.optString("deletedAt").isNotEmpty()
                    )
                } else {
                    db.putEnvelope(remoteEnv)
                    pulled += 1
                    merged[recordId] = remoteMeta
                }
            }
        }

        if (merged.isNotEmpty() || remoteManifest != null) {
            val now = Instant.now().toString()
            val nextManifest = SyncManifest(
                schemaVersion = if (pqcEngine != null) 2 else 1,
                vaultId = vaultId,
                module = module.namespace,
                updatedAt = now,
                records = merged
            )
            val manifestPayload = nextManifest.toJson().apply {
                if (pqcEngine != null) {
                    put("activeEpochId", activeEpochId)
                    put("epochs", remoteEpochsObj)
                }
            }
            val manifestEnv = crypto.encryptJsonEnvelope(
                domain = KeyDomain.DRIVE_SYNC,
                namespace = "manifest",
                id = "manifest",
                payload = manifestPayload,
                updatedAt = now
            )
            val manifestBytes = manifestEnv.toJson().toString().toByteArray(StandardCharsets.UTF_8)
            val manifestHash = HybridPqCryptoEngine.sha256Hex(manifestBytes)
            transport.putBlob(
                blobId = manifestBlobId,
                data = manifestBytes,
                descriptor = BlobUploadDescriptor(
                    dataType = "manifest",
                    blobKind = BlobKind.MANIFEST,
                    ciphertextSha256 = manifestHash
                ),
                expectedEtag = remoteManifestEtag
            )
            hashesVerified += 1
        }

        val remoteCount = transport.listBlobs("${module.drivePrefix}/").size
        return ModulePassResult(pushed, pulled, conflicts, hashesVerified, remoteCount)
    }

    private fun verifyManifestHashIfPresent(bytes: ByteArray, expectedHex: String, blobId: String) {
        if (expectedHex.isBlank()) return
        val actual = ZeroKnowledgeCrypto.toHex(ZeroKnowledgeCrypto.sha256(bytes))
        if (!actual.equals(expectedHex, ignoreCase = true)) {
            throw SecurityException("MANIFEST_HASH_MISMATCH: Tampered or corrupted blob $blobId")
        }
    }

    private fun compareRecords(a: JSONObject, b: JSONObject): Int {
        val aUp = a.optString("updatedAt", "")
        val bUp = b.optString("updatedAt", "")
        if (aUp != bUp) return aUp.compareTo(bUp)
        val aRev = a.optInt("rev", 1)
        val bRev = b.optInt("rev", 1)
        if (aRev != bRev) return aRev.compareTo(bRev)
        return a.optString("deviceId", "").compareTo(b.optString("deviceId", ""))
    }

    companion object {
        /** Matches Drive Phase 2 strict ZK blob path regex (`ECOSYSTEM_PQC_SPEC.md` §10.2). */
        val ZK_BLOB_ID_RE = Regex(
            "^(cal|mem|sbd|gal|cnt|sms|call|bmk|ai)/(manifest|rec_[0-9a-f]{32}|chunk_[0-9a-f]{24}_[0-9]+)\\.enc$"
        )
    }
}

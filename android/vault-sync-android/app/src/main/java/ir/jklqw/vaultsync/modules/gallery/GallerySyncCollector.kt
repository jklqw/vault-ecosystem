package ir.jklqw.vaultsync.modules.gallery

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import ir.jklqw.vaultsync.core.crypto.VaultCryptoEngine
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.model.GalleryAssetSummary
import ir.jklqw.vaultsync.core.model.GalleryQualityPreset
import ir.jklqw.vaultsync.core.model.SyncModule
import ir.jklqw.vaultsync.core.storage.EncryptedVaultDb
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * Collects device photos & videos from MediaStore, applies the user's `GalleryQualityPreset`
 * + optional EXIF/GPS stripping, encrypts payloads with AES-256-GCM under `ecosystem:gallery:data:v1`,
 * and automatically chunks media larger than 1 MB into independently encrypted & SHA-256 hashed blobs.
 */
class GallerySyncCollector(
    private val context: Context,
    private val crypto: VaultCryptoEngine,
    private val db: EncryptedVaultDb
) {
    private val processor = GalleryMediaProcessor(context)

    fun collectAndEncrypt(
        deviceId: String,
        quality: GalleryQualityPreset,
        stripExif: Boolean,
        maxItems: Int = 50
    ): Int {
        var syncedCount = 0
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_ADDED,
            MediaStore.Files.FileColumns.MEDIA_TYPE
        )
        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
        val selectionArgs = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
        )
        val uri = MediaStore.Files.getContentUri("external")

        context.contentResolver.query(
            uri,
            projection,
            selection,
            selectionArgs,
            "${MediaStore.Files.FileColumns.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED)
            val typeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)

            while (cursor.moveToNext() && syncedCount < maxItems) {
                val mediaId = cursor.getLong(idCol)
                val name = cursor.getString(nameCol) ?: "media_$mediaId"
                val mime = cursor.getString(mimeCol) ?: "application/octet-stream"
                val size = cursor.getLong(sizeCol)
                val dateAddedSec = cursor.getLong(dateCol)
                val mediaType = cursor.getInt(typeCol)

                // Guard against loading massive >40 MB videos into RAM inside pure Kotlin collector
                // (Hardware streaming transcode for huge videos is documented in ANTIGRAVITY_HANDOFF.md)
                if (size > MAX_IN_MEMORY_MEDIA_BYTES) continue

                val itemUri = if (mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) {
                    ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, mediaId)
                } else {
                    ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, mediaId)
                }

                val processed = try {
                    processor.processMedia(itemUri, mime, size, quality, stripExif)
                } catch (_: Exception) {
                    null
                } ?: continue

                val recordId = "media_${processed.contentSha256.take(24)}"
                val now = Instant.now().toString()

                val chunkIds = JSONArray()
                var inlineB64: String? = null

                if (processed.bytesToEncrypt.size <= INLINE_THRESHOLD_BYTES) {
                    inlineB64 = ZeroKnowledgeCrypto.toBase64(processed.bytesToEncrypt)
                } else {
                    // Split into 1 MB chunks; each chunk gets its own AES-256-GCM envelope & SHA-256
                    val bytes = processed.bytesToEncrypt
                    var offset = 0
                    var idx = 0
                    while (offset < bytes.size) {
                        val end = minOf(offset + CHUNK_SIZE_BYTES, bytes.size)
                        val slice = bytes.copyOfRange(offset, end)
                        val chunkId = "${processed.contentSha256.take(24)}_$idx"
                        val chunkEnv = crypto.encryptBytesEnvelope(
                            domain = SyncModule.GALLERY.domain,
                            namespace = "gallery_chunk",
                            id = chunkId,
                            plaintext = slice,
                            updatedAt = now
                        )
                        db.putEnvelope(chunkEnv)
                        chunkIds.put("gal/chunk_$chunkId.enc")
                        offset = end
                        idx += 1
                    }
                }

                val payload = JSONObject()
                    .put("id", recordId)
                    .put("kind", "gallery_asset")
                    .put("displayName", name)
                    .put("mimeType", processed.outputMimeType)
                    .put("originalSizeBytes", processed.originalSizeBytes)
                    .put("uploadedSizeBytes", processed.bytesToEncrypt.size.toLong())
                    .put("qualityPreset", quality.name)
                    .put("exifStripped", processed.exifStripped)
                    .put("sha256", processed.contentSha256)
                    .put("capturedAt", Instant.ofEpochSecond(dateAddedSec).toString())
                    .put("thumbnailBase64", processed.thumbnailBase64 ?: JSONObject.NULL)
                    .put("inlinePayloadBase64", inlineB64 ?: JSONObject.NULL)
                    .put("chunkBlobIds", chunkIds)
                    .put("createdAt", now)
                    .put("updatedAt", now)
                    .put("deletedAt", JSONObject.NULL)
                    .put("rev", 1)
                    .put("deviceId", deviceId)

                val env = crypto.encryptJsonEnvelope(
                    domain = SyncModule.GALLERY.domain,
                    namespace = SyncModule.GALLERY.namespace,
                    id = recordId,
                    payload = payload,
                    updatedAt = now
                )
                db.putEnvelope(env)
                syncedCount += 1
            }
        }
        return syncedCount
    }

    fun listEncryptedGallery(): List<GalleryAssetSummary> {
        if (!crypto.isUnlocked) return emptyList()
        return db.getEnvelopesByNamespace(SyncModule.GALLERY.namespace).mapNotNull { env ->
            try {
                val o = crypto.decryptJsonEnvelope(SyncModule.GALLERY.domain, env)
                if (!o.isNull("deletedAt") && o.optString("deletedAt").isNotEmpty()) return@mapNotNull null
                val preset = runCatching {
                    GalleryQualityPreset.valueOf(o.optString("qualityPreset", "HIGH"))
                }.getOrDefault(GalleryQualityPreset.HIGH)
                val chunks = o.optJSONArray("chunkBlobIds")?.length() ?: 0
                GalleryAssetSummary(
                    id = o.getString("id"),
                    displayName = o.optString("displayName"),
                    mimeType = o.optString("mimeType", "image/jpeg"),
                    originalSizeBytes = o.optLong("originalSizeBytes", 0L),
                    uploadedSizeBytes = o.optLong("uploadedSizeBytes", 0L),
                    qualityPreset = preset,
                    exifStripped = o.optBoolean("exifStripped", false),
                    contentSha256 = o.optString("sha256"),
                    chunkCount = chunks,
                    thumbnailBase64 = if (o.isNull("thumbnailBase64")) null else o.optString("thumbnailBase64"),
                    capturedAt = o.optString("capturedAt"),
                    updatedAt = o.optString("updatedAt")
                )
            } catch (_: Exception) {
                null
            }
        }.sortedByDescending { it.capturedAt }
    }

    /**
     * Fetches, SHA-256-verifies, decrypts, and reassembles a gallery asset's raw bytes.
     * Supports both inline payloads (<= 1 MB) and chunked remote blobs (`gal/chunk_<sha24>_<idx>.enc`).
     */
    fun downloadGalleryAssetBytes(
        assetId: String,
        transport: ir.jklqw.vaultsync.core.network.DriveTransport
    ): ByteArray? {
        if (!crypto.isUnlocked) return null
        val env = db.getEnvelope(SyncModule.GALLERY.namespace, assetId) ?: return null
        val obj = crypto.decryptJsonEnvelope(SyncModule.GALLERY.domain, env)
        val inline = if (obj.isNull("inlinePayloadBase64")) "" else obj.optString("inlinePayloadBase64", "")
        if (inline.isNotBlank()) {
            return runCatching {
                ir.jklqw.vaultsync.core.crypto.HybridPqCryptoEngine.b64urlDecode(inline)
            }.getOrElse { ZeroKnowledgeCrypto.fromBase64(inline) }
        }
        val chunksArr = obj.optJSONArray("chunkBlobIds") ?: return null
        if (chunksArr.length() == 0) return null
        val out = java.io.ByteArrayOutputStream()
        for (i in 0 until chunksArr.length()) {
            val chunkBlobId = chunksArr.getString(i)
            val localChunkId = chunkBlobId.removePrefix("gal/chunk_").removeSuffix(".enc")
            val chunkEnv = db.getEnvelope("gallery_chunk", localChunkId) ?: run {
                val remote = transport.getBlob(chunkBlobId) ?: return null
                val remoteEnv = ir.jklqw.vaultsync.core.model.EncryptedEnvelope.fromJson(
                    JSONObject(String(remote.data, java.nio.charset.StandardCharsets.UTF_8))
                )
                db.putEnvelope(remoteEnv)
                remoteEnv
            }
            val chunkPlain = crypto.decryptBytesEnvelope(SyncModule.GALLERY.domain, chunkEnv)
            out.write(chunkPlain)
        }
        val assembled = out.toByteArray()
        val expectedSha = obj.optString("sha256", "")
        if (expectedSha.isNotBlank()) {
            val actualSha = ir.jklqw.vaultsync.core.crypto.HybridPqCryptoEngine.sha256Hex(assembled)
            if (!ir.jklqw.vaultsync.core.crypto.HybridPqCryptoEngine.constantTimeEqualsAscii(actualSha, expectedSha.lowercase())) {
                throw SecurityException("GALLERY_ASSET_HASH_MISMATCH: Reassembled bytes corrupted for $assetId")
            }
        }
        return assembled
    }

    companion object {
        private const val INLINE_THRESHOLD_BYTES = 1024 * 1024 // 1 MB inline threshold
        private const val CHUNK_SIZE_BYTES = 1024 * 1024       // 1 MB encrypted chunk size
        private const val MAX_IN_MEMORY_MEDIA_BYTES = 40L * 1024L * 1024L
    }
}

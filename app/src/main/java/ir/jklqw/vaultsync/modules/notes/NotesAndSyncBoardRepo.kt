package ir.jklqw.vaultsync.modules.notes

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.model.MemoirEntry
import ir.jklqw.vaultsync.core.model.SyncBoardDocType
import ir.jklqw.vaultsync.core.model.SyncBoardDocument
import ir.jklqw.vaultsync.core.model.SyncModule
import ir.jklqw.vaultsync.core.storage.EncryptedVaultDb
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Unified repository for:
 * 1. MEMOIR entries (daily diary keyed by DayKey "YYYY-MM-DD", encrypted under `ecosystem:memoir:bridge:v1`
 *    so they synchronize seamlessly with `calendar-vault` and `jklqw/MEMOIR`).
 * 2. SyncBoard documents (Docs, Sheets, Markdown, plus SAF document import from main device apps).
 */
class NotesAndSyncBoardRepo(
    private val context: Context,
    private val crypto: ZeroKnowledgeCrypto,
    private val db: EncryptedVaultDb
) {
    fun saveMemoirEntry(
        title: String,
        body: String,
        mood: String,
        dayKey: String = LocalDate.now().toString(),
        deviceId: String
    ): MemoirEntry {
        val entryId = "mem_${UUID.randomUUID()}"
        val now = Instant.now().toString()
        val payload = JSONObject()
            .put("id", entryId)
            .put("entryId", entryId)
            .put("dayKey", dayKey)
            .put("titlePreview", title.trim())
            .put("excerpt", body.trim().take(160))
            .put("body", body.trim())
            .put("mood", mood)
            .put("createdAt", now)
            .put("updatedAt", now)
            .put("deletedAt", JSONObject.NULL)
            .put("rev", 1)
            .put("deviceId", deviceId)

        val env = crypto.encryptJsonEnvelope(
            domain = SyncModule.MEMOIR.domain,
            namespace = SyncModule.MEMOIR.namespace,
            id = entryId,
            payload = payload,
            updatedAt = now
        )
        db.putEnvelope(env)
        return MemoirEntry(entryId, dayKey, title.trim(), body.trim(), mood, now, 1)
    }

    fun listMemoirEntries(): List<MemoirEntry> {
        if (!crypto.isUnlocked) return emptyList()
        return db.getEnvelopesByNamespace(SyncModule.MEMOIR.namespace).mapNotNull { env ->
            try {
                val o = crypto.decryptJsonEnvelope(SyncModule.MEMOIR.domain, env)
                if (!o.isNull("deletedAt") && o.optString("deletedAt").isNotEmpty()) return@mapNotNull null
                MemoirEntry(
                    entryId = o.optString("entryId", o.getString("id")),
                    dayKey = o.optString("dayKey"),
                    titlePreview = o.optString("titlePreview"),
                    body = o.optString("body", o.optString("excerpt")),
                    mood = o.optString("mood", "آرام"),
                    updatedAt = o.optString("updatedAt"),
                    rev = o.optInt("rev", 1)
                )
            } catch (_: Exception) {
                null
            }
        }
    }

    fun saveSyncBoardDocument(
        title: String,
        type: SyncBoardDocType,
        content: String,
        mimeType: String = defaultMime(type),
        sourceAppHint: String = "VaultSync",
        deviceId: String
    ): SyncBoardDocument {
        val id = "sbd_${UUID.randomUUID()}"
        val now = Instant.now().toString()
        val payload = JSONObject()
            .put("id", id)
            .put("kind", "syncboard_doc")
            .put("title", title.trim())
            .put("docType", type.name)
            .put("content", content)
            .put("mimeType", mimeType)
            .put("sourceAppHint", sourceAppHint)
            .put("createdAt", now)
            .put("updatedAt", now)
            .put("deletedAt", JSONObject.NULL)
            .put("rev", 1)
            .put("deviceId", deviceId)

        val env = crypto.encryptJsonEnvelope(
            domain = SyncModule.SYNCBOARD.domain,
            namespace = SyncModule.SYNCBOARD.namespace,
            id = id,
            payload = payload,
            updatedAt = now
        )
        db.putEnvelope(env)
        return SyncBoardDocument(id, title.trim(), type, content, mimeType, sourceAppHint, now, 1)
    }

    /**
     * Imports a file downloaded or exported by external apps on the device (Docs, Sheets/CSV, Markdown)
     * via Android Storage Access Framework (SAF) and stores it encrypted in SyncBoard for Drive sync.
     */
    fun importExternalDocument(uri: Uri, deviceId: String): SyncBoardDocument {
        var displayName = "imported_document"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c ->
                if (c.moveToFirst()) {
                    displayName = c.getString(0) ?: displayName
                }
            }

        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Cannot read selected file.")

        val lower = displayName.lowercase()
        val docType = when {
            lower.endsWith(".md") || lower.endsWith(".markdown") -> SyncBoardDocType.MARKDOWN
            lower.endsWith(".csv") || lower.endsWith(".xlsx") || lower.endsWith(".ods") -> SyncBoardDocType.SHEET
            lower.endsWith(".txt") || lower.endsWith(".docx") || lower.endsWith(".rtf") -> SyncBoardDocType.DOC
            else -> SyncBoardDocType.IMPORTED_FILE
        }

        val isText = mime.startsWith("text/") ||
            lower.endsWith(".md") || lower.endsWith(".txt") || lower.endsWith(".csv") || lower.endsWith(".json")

        val content = if (isText) {
            String(rawBytes, StandardCharsets.UTF_8)
        } else {
            "base64:${ZeroKnowledgeCrypto.toBase64(rawBytes)}"
        }

        return saveSyncBoardDocument(
            title = displayName,
            type = docType,
            content = content,
            mimeType = mime,
            sourceAppHint = "Android SAF Import",
            deviceId = deviceId
        )
    }

    fun listSyncBoardDocuments(): List<SyncBoardDocument> {
        if (!crypto.isUnlocked) return emptyList()
        return db.getEnvelopesByNamespace(SyncModule.SYNCBOARD.namespace).mapNotNull { env ->
            try {
                val o = crypto.decryptJsonEnvelope(SyncModule.SYNCBOARD.domain, env)
                if (!o.isNull("deletedAt") && o.optString("deletedAt").isNotEmpty()) return@mapNotNull null
                val type = runCatching {
                    SyncBoardDocType.valueOf(o.optString("docType", "MARKDOWN"))
                }.getOrDefault(SyncBoardDocType.MARKDOWN)
                SyncBoardDocument(
                    id = o.getString("id"),
                    title = o.optString("title"),
                    type = type,
                    content = o.optString("content"),
                    mimeType = o.optString("mimeType", defaultMime(type)),
                    sourceAppHint = o.optString("sourceAppHint", "VaultSync"),
                    updatedAt = o.optString("updatedAt"),
                    rev = o.optInt("rev", 1)
                )
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun defaultMime(type: SyncBoardDocType): String = when (type) {
        SyncBoardDocType.MARKDOWN -> "text/markdown"
        SyncBoardDocType.SHEET -> "text/csv"
        SyncBoardDocType.DOC -> "text/plain"
        SyncBoardDocType.IMPORTED_FILE -> "application/octet-stream"
    }
}

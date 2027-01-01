package ir.jklqw.vaultsync.core.model

import ir.jklqw.vaultsync.core.crypto.KeyDomain
import org.json.JSONArray
import org.json.JSONObject

/**
 * Unified 9 modules synchronized between this Android device and the Zero-Knowledge Drive.
 * Each module declares an explicit `namespace` (sent as `X-Vault-Data-Type` to Drive so the server
 * knows the data type for quotas/routing without ever seeing plaintext contents).
 */
enum class SyncModule(
    val namespace: String,
    val drivePrefix: String,
    val domain: KeyDomain,
    val titleFa: String,
    val subtitleFa: String
) {
    GALLERY(
        namespace = "gallery",
        drivePrefix = "gal",
        domain = KeyDomain.GALLERY,
        titleFa = "گالری و رسانه",
        subtitleFa = "عکس‌ها و ویدیوها با انتخاب کیفیت، حذف EXIF و آپلود تیکه‌ای"
    ),
    CALENDAR(
        namespace = "calendar",
        drivePrefix = "cal",
        domain = KeyDomain.CALENDAR,
        titleFa = "تقویم و برنامه‌ریزی",
        subtitleFa = "هماهنگ با تقویم گوشی، فایل .ics و وب‌اپ calendar-vault"
    ),
    CONTACTS(
        namespace = "contacts",
        drivePrefix = "cnt",
        domain = KeyDomain.CONTACTS,
        titleFa = "مخاطبین",
        subtitleFa = "دفترچه تلفن، T9 هوشمند و خروجی/ورودی vCard (.vcf)"
    ),
    SMS(
        namespace = "sms",
        drivePrefix = "sms",
        domain = KeyDomain.SMS,
        titleFa = "پیامک‌ها (SMS)",
        subtitleFa = "مدیریت پیش‌فرض پیامک + رمزنگاری خطی [ZK1] و آرشیو"
    ),
    AI_CHAT(
        namespace = "aichat",
        drivePrefix = "ai",
        domain = KeyDomain.AI_CHAT,
        titleFa = "چت‌های هوش مصنوعی",
        subtitleFa = "گفتگوهای مستقل با AI سایت شما (رمزنگاری سرتاسری)"
    ),
    CALLS(
        namespace = "calls",
        drivePrefix = "call",
        domain = KeyDomain.CALLS,
        titleFa = "تماس‌ها (Dialer)",
        subtitleFa = "مدیریت تماس‌ها + تاریخچه و یادداشت رمزنگاری‌شده"
    ),
    BOOKMARKS(
        namespace = "bookmarks",
        drivePrefix = "bmk",
        domain = KeyDomain.BOOKMARKS,
        titleFa = "بوکمارک‌ها",
        subtitleFa = "لینک‌های ذخیره‌شده و اشتراک‌گذاری از مرورگر"
    ),
    MEMOIR(
        namespace = "memoir",
        drivePrefix = "mem",
        domain = KeyDomain.MEMOIR_BRIDGE,
        titleFa = "خاطرات (MEMOIR)",
        subtitleFa = "ثبت روزانه با DayKey هماهنگ با MEMOIR و تقویم"
    ),
    SYNCBOARD(
        namespace = "syncboard",
        drivePrefix = "sbd",
        domain = KeyDomain.SYNCBOARD,
        titleFa = "نوت و SyncBoard",
        subtitleFa = "Docs، Sheets، Markdown و فایل‌های ایمپورت‌شده"
    ),
}

/**
 * Gallery compression / quality presets selected by the user before encryption & Drive upload.
 */
enum class GalleryQualityPreset(
    val titleFa: String,
    val subtitleFa: String,
    val maxDimensionPx: Int,
    val jpegQuality: Int
) {
    ORIGINAL(
        titleFa = "اصلی (Original)",
        subtitleFa = "بدون افت کیفیت • آپلود تیکه‌ای (Chunked) برای فایل‌های بزرگ",
        maxDimensionPx = 0,
        jpegQuality = 100
    ),
    HIGH(
        titleFa = "بالا (High)",
        subtitleFa = "حداکثر 2560px • کیفیت JPEG 88% • تعادل عالی وضوح و حجم",
        maxDimensionPx = 2560,
        jpegQuality = 88
    ),
    BALANCED(
        titleFa = "متعادل (Balanced)",
        subtitleFa = "حداکثر 1600px • کیفیت JPEG 76% • صرفه‌جویی بالا در فضا",
        maxDimensionPx = 1600,
        jpegQuality = 76
    ),
    DATA_SAVER(
        titleFa = "کم‌حجم (Saver)",
        subtitleFa = "حداکثر 1080px • کیفیت JPEG 60% • مناسب اینترنت همراه",
        maxDimensionPx = 1080,
        jpegQuality = 60
    )
}

enum class BlobKind(val wireValue: String) {
    RECORD("record"),
    MANIFEST("manifest"),
    CHUNK("chunk")
}

/**
 * Explicit metadata header descriptor sent to Drive alongside encrypted bytes so the server:
 * 1. Knows the exact `dataType` (gallery, calendar, sms, ...) for quota/storage organization
 * 2. Verifies `SHA256(receivedCiphertextBytes) == ciphertextSha256` before accepting the upload
 */
data class BlobUploadDescriptor(
    val dataType: String,
    val blobKind: BlobKind,
    val ciphertextSha256: String,
    val chunkIndex: Int? = null,
    val totalChunks: Int? = null
)

/**
 * Exact wire format shared with `calendar-vault` (Web) and `jklqw/Drive`.
 * Includes `dataType` and `ciphertextSha256` for server-side type routing & integrity checks,
 * while remaining 100% backwards-compatible with v1 envelopes that omit those optional fields.
 */
data class EncryptedEnvelope(
    val v: Int = 1,
    val id: String,
    val namespace: String,
    val iv: String,
    val ciphertext: String,
    val updatedAt: String,
    val dataType: String = namespace,
    val ciphertextSha256: String = "",
    val alg: String = DEFAULT_ALG,
    val kemCiphertext: String = "",
    val keyId: String = ""
) {
    fun toJson(): JSONObject {
        val obj = JSONObject()
            .put("v", v)
            .put("id", id)
            .put("namespace", namespace)
            .put("dataType", dataType)
            .put("iv", iv)
            .put("ciphertext", ciphertext)
            .put("ciphertextSha256", ciphertextSha256)
            .put("updatedAt", updatedAt)
        if (alg.isNotBlank() && alg != DEFAULT_ALG) {
            obj.put("alg", alg)
        }
        if (kemCiphertext.isNotBlank()) {
            obj.put("kemCiphertext", kemCiphertext)
        }
        if (keyId.isNotBlank()) {
            obj.put("keyId", keyId)
        }
        return obj
    }

    companion object {
        const val DEFAULT_ALG = "AES-256-GCM"

        fun fromJson(obj: JSONObject): EncryptedEnvelope {
            val ns = obj.getString("namespace")
            return EncryptedEnvelope(
                v = obj.getInt("v"),
                id = obj.getString("id"),
                namespace = ns,
                iv = obj.getString("iv"),
                ciphertext = obj.getString("ciphertext"),
                updatedAt = obj.getString("updatedAt"),
                dataType = obj.optString("dataType", ns),
                ciphertextSha256 = obj.optString("ciphertextSha256", ""),
                alg = obj.optString("alg", DEFAULT_ALG).ifBlank { DEFAULT_ALG },
                kemCiphertext = obj.optString("kemCiphertext", ""),
                keyId = obj.optString("keyId", "")
            )
        }
    }
}

data class ManifestEntry(
    val recordId: String,
    val blobId: String,
    val dataType: String,
    val ciphertextSha256: String,
    val updatedAt: String,
    val rev: Int,
    val deleted: Boolean,
    val wireSha256: String = ciphertextSha256,
    val keyId: String = ""
) {
    fun toJson(): JSONObject = JSONObject()
        .put("recordId", recordId)
        .put("blobId", blobId)
        .put("dataType", dataType)
        .put("wireSha256", wireSha256.ifBlank { ciphertextSha256 })
        .put("ciphertextSha256", ciphertextSha256)
        .put("updatedAt", updatedAt)
        .put("rev", rev)
        .put("deleted", deleted)
        .apply {
            if (keyId.isNotBlank()) put("keyId", keyId)
        }

    companion object {
        fun fromJson(obj: JSONObject): ManifestEntry {
            val ctSha = obj.optString("ciphertextSha256", "")
            val wireSha = obj.optString("wireSha256", ctSha)
            return ManifestEntry(
                recordId = obj.getString("recordId"),
                blobId = obj.getString("blobId"),
                dataType = obj.optString("dataType", "unknown"),
                ciphertextSha256 = ctSha,
                updatedAt = obj.getString("updatedAt"),
                rev = obj.getInt("rev"),
                deleted = obj.optBoolean("deleted", false),
                wireSha256 = wireSha,
                keyId = obj.optString("keyId", "")
            )
        }
    }
}

data class SyncManifest(
    val schemaVersion: Int = 1,
    val vaultId: String,
    val module: String,
    val updatedAt: String,
    val records: Map<String, ManifestEntry>
) {
    fun toJson(): JSONObject {
        val mapObj = JSONObject()
        records.forEach { (k, v) -> mapObj.put(k, v.toJson()) }
        return JSONObject()
            .put("schemaVersion", schemaVersion)
            .put("vaultId", vaultId)
            .put("module", module)
            .put("updatedAt", updatedAt)
            .put("records", mapObj)
    }

    companion object {
        fun fromJson(obj: JSONObject): SyncManifest {
            val recordsObj = obj.optJSONObject("records") ?: JSONObject()
            val map = LinkedHashMap<String, ManifestEntry>()
            val keys = recordsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = ManifestEntry.fromJson(recordsObj.getJSONObject(k))
            }
            return SyncManifest(
                schemaVersion = obj.optInt("schemaVersion", 1),
                vaultId = obj.getString("vaultId"),
                module = obj.optString("module", "calendar"),
                updatedAt = obj.getString("updatedAt"),
                records = map
            )
        }
    }
}

data class SyncReport(
    val pushed: Int,
    val pulled: Int,
    val chunksUploaded: Int,
    val conflictsResolved: Int,
    val hashesVerified: Int,
    val syncedAt: String,
    val modulesSynced: Int,
    val remoteBlobCount: Int
)

data class GalleryAssetSummary(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val originalSizeBytes: Long,
    val uploadedSizeBytes: Long,
    val qualityPreset: GalleryQualityPreset,
    val exifStripped: Boolean,
    val contentSha256: String,
    val chunkCount: Int,
    val thumbnailBase64: String?,
    val capturedAt: String,
    val updatedAt: String
)

enum class SyncBoardDocType(val label: String) {
    DOC("Docs"),
    SHEET("Sheets"),
    MARKDOWN("Markdown"),
    IMPORTED_FILE("Imported")
}

data class SyncBoardDocument(
    val id: String,
    val title: String,
    val type: SyncBoardDocType,
    val content: String,
    val mimeType: String,
    val sourceAppHint: String,
    val updatedAt: String,
    val rev: Int,
    val folderPath: String = "/",
    val sizeBytes: Long = 0L
)

data class VaultDriveFolder(
    val id: String,
    val name: String,
    val parentPath: String,
    val updatedAt: String,
    val rev: Int = 1
) {
    val fullPath: String
        get() = if (parentPath == "/") "/$name" else "${parentPath.trimEnd('/')}/$name"
}

data class DriveTransferRecord(
    val id: String,
    val title: String,
    val direction: String, // "UPLOAD" | "SYNC" | "EXPORT"
    val status: String,    // "DONE" | "FAILED" | "RUNNING"
    val detail: String,
    val timestampMs: Long
)

data class MemoirEntry(
    val entryId: String,
    val dayKey: String,
    val titlePreview: String,
    val body: String,
    val mood: String,
    val updatedAt: String,
    val rev: Int
)

data class BookmarkItem(
    val id: String,
    val title: String,
    val url: String,
    val tags: List<String>,
    val updatedAt: String,
    val rev: Int
)

data class ContactVaultEntry(
    val id: String,
    val displayName: String,
    val phones: List<String>,
    val emails: List<String>,
    val updatedAt: String
)

data class CalendarVaultEntry(
    val id: String,
    val title: String,
    val description: String,
    val dayKey: String,
    val allDay: Boolean,
    val startTime: String,
    val endTime: String,
    val updatedAt: String,
    val kind: String = "event",
    val completed: Boolean = false,
    val priority: Int = 2,
    val recurrenceJson: String? = null,
    val memoirLinksJson: String? = null
)

data class SmsVaultEntry(
    val id: String,
    val address: String,
    val body: String,
    val isOutgoing: Boolean,
    val isWireEncrypted: Boolean,
    val timestampMs: Long,
    val updatedAt: String,
    val attachmentType: String? = null,
    val attachmentPath: String? = null,
    val attachmentLabel: String? = null,
    val attachmentDurationSec: Int = 0,
    val attachmentPreviewBase64: String? = null
)

data class CallVaultEntry(
    val id: String,
    val number: String,
    val displayName: String,
    val callType: String,
    val durationSec: Long,
    val encryptedNote: String,
    val timestampMs: Long,
    val updatedAt: String
)

data class AiChatMessage(
    val id: String,
    val role: String,
    val content: String,
    val timestampMs: Long,
    val attachmentType: String? = null,
    val attachmentPath: String? = null,
    val attachmentLabel: String? = null,
    val attachmentDurationSec: Int = 0,
    val attachmentPreviewBase64: String? = null
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("role", role)
        .put("content", content)
        .put("timestampMs", timestampMs)
        .apply {
            if (!attachmentType.isNullOrBlank()) put("attachmentType", attachmentType)
            if (!attachmentPath.isNullOrBlank()) put("attachmentPath", attachmentPath)
            if (!attachmentLabel.isNullOrBlank()) put("attachmentLabel", attachmentLabel)
            if (attachmentDurationSec > 0) put("attachmentDurationSec", attachmentDurationSec)
            if (!attachmentPreviewBase64.isNullOrBlank()) put("attachmentPreviewBase64", attachmentPreviewBase64)
        }

    companion object {
        fun fromJson(obj: JSONObject): AiChatMessage = AiChatMessage(
            id = obj.getString("id"),
            role = obj.getString("role"),
            content = obj.getString("content"),
            timestampMs = obj.optLong("timestampMs", 0L),
            attachmentType = obj.optString("attachmentType").takeIf { it.isNotBlank() },
            attachmentPath = obj.optString("attachmentPath").takeIf { it.isNotBlank() },
            attachmentLabel = obj.optString("attachmentLabel").takeIf { it.isNotBlank() },
            attachmentDurationSec = obj.optInt("attachmentDurationSec", 0),
            attachmentPreviewBase64 = obj.optString("attachmentPreviewBase64").takeIf { it.isNotBlank() }
        )
    }
}

data class PendingChatAttachment(
    val type: String, // "image", "voice", "file"
    val localPath: String,
    val label: String,
    val durationSec: Int = 0,
    val previewBase64: String? = null
)

fun formatAttachmentPreview(type: String?, label: String?, text: String, durationSec: Int = 0): String {
    if (text.isNotBlank()) return text
    return when (type) {
        "image" -> "Photo"
        "voice" -> if (durationSec > 0) "Voice message (${durationSec}s)" else "Voice message"
        "file" -> label?.takeIf { it.isNotBlank() } ?: "Attachment"
        else -> ""
    }
}

data class AiChatThread(
    val id: String,
    val title: String,
    val model: String,
    val systemPrompt: String,
    val messages: List<AiChatMessage>,
    val lastMessageAtMs: Long,
    val createdAt: String,
    val updatedAt: String,
    val rev: Int
)

sealed class MessengerThreadItem {
    abstract val threadKey: String
    abstract val title: String
    abstract val preview: String
    abstract val lastTimestampMs: Long
    abstract val messageCount: Int

    data class SmsThread(
        val address: String,
        val displayTitle: String = address,
        val messages: List<SmsVaultEntry>,
        val hasWireEncrypted: Boolean,
        override val lastTimestampMs: Long
    ) : MessengerThreadItem() {
        override val threadKey: String = "sms:$address"
        override val title: String = displayTitle.ifBlank { address }
        override val preview: String = messages.lastOrNull()?.let {
            formatAttachmentPreview(it.attachmentType, it.attachmentLabel, it.body, it.attachmentDurationSec)
        }.orEmpty()
        override val messageCount: Int = messages.size
    }

    data class AiThread(
        val thread: AiChatThread
    ) : MessengerThreadItem() {
        override val threadKey: String = "ai:${thread.id}"
        override val title: String = thread.title
        override val preview: String = thread.messages.lastOrNull()?.let {
            formatAttachmentPreview(it.attachmentType, it.attachmentLabel, it.content, it.attachmentDurationSec)
        } ?: thread.model
        override val lastTimestampMs: Long = thread.lastMessageAtMs
        override val messageCount: Int = thread.messages.size
    }
}

data class InstalledAppRule(
    val packageName: String,
    val label: String,
    val bypassFirewall: Boolean
)

fun JSONArray.toStringList(): List<String> {
    val out = ArrayList<String>(length())
    for (i in 0 until length()) {
        out.add(optString(i))
    }
    return out
}

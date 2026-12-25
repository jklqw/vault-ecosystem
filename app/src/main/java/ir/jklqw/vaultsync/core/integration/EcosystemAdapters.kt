package ir.jklqw.vaultsync.core.integration

import ir.jklqw.vaultsync.core.model.DriveFileManagerLogic
import ir.jklqw.vaultsync.core.model.MemoirEntry
import ir.jklqw.vaultsync.core.model.SyncBoardDocType
import ir.jklqw.vaultsync.core.model.SyncBoardDocument
import ir.jklqw.vaultsync.core.model.VaultDriveFolder
import ir.jklqw.vaultsync.core.network.AllowedServerConfig
import ir.jklqw.vaultsync.core.network.DriveTransport
import ir.jklqw.vaultsync.core.network.PinnedHttpsDriveTransport
import org.json.JSONObject

/**
 * Centralized protocol & endpoint constants for connecting VaultSync Android to the
 * self-hosted Drive, SyncBoard, and MEMOIR ecosystem.
 */
object EcosystemEndpointDefaults {
    const val DRIVE_BLOBS_PATH = "/api/v1/blobs"
    const val AI_CHAT_PATH = "/api/v1/ai/chat"

    const val HEADER_DATA_TYPE = "X-Vault-Data-Type"
    const val HEADER_BLOB_KIND = "X-Blob-Kind"
    const val HEADER_CIPHERTEXT_SHA256 = "X-Ciphertext-SHA256"
    const val HEADER_CHUNK_INDEX = "X-Chunk-Index"
    const val HEADER_CHUNK_TOTAL = "X-Chunk-Total"
    const val HEADER_SERVER_SIG = "X-Server-Signature"
    const val HEADER_SERVER_TS = "X-Server-Timestamp"
    const val HEADER_SERVER_ALG = "X-Server-Alg"
}

/**
 * Bidirectional JSON mapper for MEMOIR entries inside `mem/rec_<hmac>.enc`.
 *
 * Integration Agents: If your web `MEMOIR` app uses different JSON keys (e.g. `date` instead of
 * `dayKey`, or `content` instead of `body`), replace [EcosystemIntegrationRegistry.memoirPayloadMapper]
 * without modifying UI or database code.
 */
interface MemoirPayloadMapper {
    fun toPayloadJson(
        entryId: String,
        dayKey: String,
        title: String,
        body: String,
        mood: String,
        nowIso: String,
        deviceId: String,
        rev: Int = 1
    ): JSONObject

    fun fromPayloadJson(obj: JSONObject): MemoirEntry?
}

object DefaultMemoirPayloadMapper : MemoirPayloadMapper {
    override fun toPayloadJson(
        entryId: String,
        dayKey: String,
        title: String,
        body: String,
        mood: String,
        nowIso: String,
        deviceId: String,
        rev: Int
    ): JSONObject = JSONObject()
        .put("id", entryId)
        .put("entryId", entryId)
        .put("dayKey", dayKey)
        .put("titlePreview", title.trim())
        .put("excerpt", body.trim().take(160))
        .put("body", body.trim())
        .put("mood", mood)
        .put("createdAt", nowIso)
        .put("updatedAt", nowIso)
        .put("deletedAt", JSONObject.NULL)
        .put("rev", rev)
        .put("deviceId", deviceId)

    override fun fromPayloadJson(obj: JSONObject): MemoirEntry? {
        if (!obj.isNull("deletedAt") && obj.optString("deletedAt").isNotEmpty()) return null
        return MemoirEntry(
            entryId = obj.optString("entryId", obj.getString("id")),
            dayKey = obj.optString("dayKey", obj.optString("date", "")),
            titlePreview = obj.optString("titlePreview", obj.optString("title", "")),
            body = obj.optString("body", obj.optString("content", obj.optString("excerpt", ""))),
            mood = obj.optString("mood", "آرام"),
            updatedAt = obj.optString("updatedAt"),
            rev = obj.optInt("rev", 1)
        )
    }
}

/**
 * Bidirectional JSON mapper for SyncBoard documents and Drive folders inside `sbd/rec_<hmac>.enc`.
 *
 * Integration Agents: If your web `SyncBoard` app uses a different schema (e.g. ProseMirror/BlockNote
 * blocks, custom board metadata, or different folder keys), replace
 * [EcosystemIntegrationRegistry.syncBoardPayloadMapper].
 */
interface SyncBoardPayloadMapper {
    fun documentToPayloadJson(
        id: String,
        title: String,
        type: SyncBoardDocType,
        content: String,
        mimeType: String,
        sourceAppHint: String,
        folderPath: String,
        sizeBytes: Long,
        nowIso: String,
        deviceId: String,
        rev: Int = 1
    ): JSONObject

    fun documentFromPayloadJson(obj: JSONObject, defaultMimeResolver: (SyncBoardDocType) -> String): SyncBoardDocument?

    fun folderToPayloadJson(
        id: String,
        name: String,
        parentPath: String,
        nowIso: String,
        deviceId: String,
        rev: Int = 1
    ): JSONObject

    fun folderFromPayloadJson(obj: JSONObject): VaultDriveFolder?
}

object DefaultSyncBoardPayloadMapper : SyncBoardPayloadMapper {
    override fun documentToPayloadJson(
        id: String,
        title: String,
        type: SyncBoardDocType,
        content: String,
        mimeType: String,
        sourceAppHint: String,
        folderPath: String,
        sizeBytes: Long,
        nowIso: String,
        deviceId: String,
        rev: Int
    ): JSONObject = JSONObject()
        .put("id", id)
        .put("kind", "syncboard_doc")
        .put("title", title.trim())
        .put("docType", type.name)
        .put("content", content)
        .put("mimeType", mimeType)
        .put("sourceAppHint", sourceAppHint)
        .put("folderPath", DriveFileManagerLogic.normalizePath(folderPath))
        .put("sizeBytes", sizeBytes)
        .put("createdAt", nowIso)
        .put("updatedAt", nowIso)
        .put("deletedAt", JSONObject.NULL)
        .put("rev", rev)
        .put("deviceId", deviceId)

    override fun documentFromPayloadJson(
        obj: JSONObject,
        defaultMimeResolver: (SyncBoardDocType) -> String
    ): SyncBoardDocument? {
        if (!obj.isNull("deletedAt") && obj.optString("deletedAt").isNotEmpty()) return null
        val kind = obj.optString("kind", "syncboard_doc")
        if (kind == "drive_folder" || kind == "launcher_layout") return null
        val type = runCatching {
            SyncBoardDocType.valueOf(obj.optString("docType", "MARKDOWN"))
        }.getOrDefault(SyncBoardDocType.MARKDOWN)
        val content = obj.optString("content")
        val sizeBytes = obj.optLong("sizeBytes", 0L).let { s ->
            if (s > 0L) s else content.toByteArray(Charsets.UTF_8).size.toLong()
        }
        return SyncBoardDocument(
            id = obj.getString("id"),
            title = obj.optString("title"),
            type = type,
            content = content,
            mimeType = obj.optString("mimeType", defaultMimeResolver(type)),
            sourceAppHint = obj.optString("sourceAppHint", "VaultSync"),
            updatedAt = obj.optString("updatedAt"),
            rev = obj.optInt("rev", 1),
            folderPath = DriveFileManagerLogic.normalizePath(obj.optString("folderPath", "/")),
            sizeBytes = sizeBytes
        )
    }

    override fun folderToPayloadJson(
        id: String,
        name: String,
        parentPath: String,
        nowIso: String,
        deviceId: String,
        rev: Int
    ): JSONObject = JSONObject()
        .put("id", id)
        .put("kind", "drive_folder")
        .put("name", name)
        .put("parentPath", DriveFileManagerLogic.normalizePath(parentPath))
        .put("createdAt", nowIso)
        .put("updatedAt", nowIso)
        .put("deletedAt", JSONObject.NULL)
        .put("rev", rev)
        .put("deviceId", deviceId)

    override fun folderFromPayloadJson(obj: JSONObject): VaultDriveFolder? {
        if (!obj.isNull("deletedAt") && obj.optString("deletedAt").isNotEmpty()) return null
        if (obj.optString("kind") != "drive_folder") return null
        return VaultDriveFolder(
            id = obj.getString("id"),
            name = obj.optString("name", "Folder"),
            parentPath = DriveFileManagerLogic.normalizePath(obj.optString("parentPath", "/")),
            updatedAt = obj.optString("updatedAt"),
            rev = obj.optInt("rev", 1)
        )
    }
}

/**
 * Single-point Ecosystem Integration Registry for connecting VaultSync Android to real
 * Drive, SyncBoard, and MEMOIR backends.
 */
object EcosystemIntegrationRegistry {
    @Volatile
    var remoteDriveTransportFactory: ((() -> AllowedServerConfig) -> DriveTransport) = { cfgProvider ->
        PinnedHttpsDriveTransport(cfgProvider)
    }

    @Volatile
    var memoirPayloadMapper: MemoirPayloadMapper = DefaultMemoirPayloadMapper

    @Volatile
    var syncBoardPayloadMapper: SyncBoardPayloadMapper = DefaultSyncBoardPayloadMapper

    fun createRemoteDriveTransport(configProvider: () -> AllowedServerConfig): DriveTransport =
        remoteDriveTransportFactory(configProvider)

    fun resetToDefaults() {
        remoteDriveTransportFactory = { cfgProvider -> PinnedHttpsDriveTransport(cfgProvider) }
        memoirPayloadMapper = DefaultMemoirPayloadMapper
        syncBoardPayloadMapper = DefaultSyncBoardPayloadMapper
    }
}

package ir.jklqw.vaultsync.modules.bookmarks

import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.model.BookmarkItem
import ir.jklqw.vaultsync.core.model.SyncModule
import ir.jklqw.vaultsync.core.model.toStringList
import ir.jklqw.vaultsync.core.storage.EncryptedVaultDb
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/**
 * Encrypted Bookmark vault supporting direct Share-from-Browser intents and Drive sync.
 */
class BookmarkManager(
    private val crypto: ZeroKnowledgeCrypto,
    private val db: EncryptedVaultDb
) {
    fun addBookmark(title: String, url: String, tags: List<String>, deviceId: String): BookmarkItem {
        val id = "bmk_${UUID.randomUUID()}"
        val now = Instant.now().toString()
        val cleanTitle = title.trim().ifEmpty { url.trim() }
        val cleanUrl = url.trim()

        val payload = JSONObject()
            .put("id", id)
            .put("kind", "bookmark")
            .put("title", cleanTitle)
            .put("url", cleanUrl)
            .put("tags", JSONArray(tags))
            .put("createdAt", now)
            .put("updatedAt", now)
            .put("deletedAt", JSONObject.NULL)
            .put("rev", 1)
            .put("deviceId", deviceId)

        val env = crypto.encryptJsonEnvelope(
            domain = SyncModule.BOOKMARKS.domain,
            namespace = SyncModule.BOOKMARKS.namespace,
            id = id,
            payload = payload,
            updatedAt = now
        )
        db.putEnvelope(env)
        return BookmarkItem(id, cleanTitle, cleanUrl, tags, now, 1)
    }

    fun listBookmarks(): List<BookmarkItem> {
        if (!crypto.isUnlocked) return emptyList()
        return db.getEnvelopesByNamespace(SyncModule.BOOKMARKS.namespace).mapNotNull { env ->
            try {
                val o = crypto.decryptJsonEnvelope(SyncModule.BOOKMARKS.domain, env)
                if (!o.isNull("deletedAt") && o.optString("deletedAt").isNotEmpty()) return@mapNotNull null
                BookmarkItem(
                    id = o.getString("id"),
                    title = o.optString("title"),
                    url = o.optString("url"),
                    tags = o.optJSONArray("tags")?.toStringList() ?: emptyList(),
                    updatedAt = o.optString("updatedAt"),
                    rev = o.optInt("rev", 1)
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

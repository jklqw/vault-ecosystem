package ir.jklqw.vaultsync.modules.ai

import ir.jklqw.vaultsync.core.crypto.VaultCryptoEngine
import ir.jklqw.vaultsync.core.model.AiChatMessage
import ir.jklqw.vaultsync.core.model.AiChatThread
import ir.jklqw.vaultsync.core.model.PendingChatAttachment
import ir.jklqw.vaultsync.core.model.SyncModule
import ir.jklqw.vaultsync.core.storage.EncryptedVaultDb
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/**
 * Manages isolated AI chat threads that appear alongside SMS conversations inside Messenger.
 * Every thread is stored as an AES-256-GCM encrypted envelope under `ecosystem:ai-chat:data:v1`
 * and synced transparently to Drive (`ai/rec_<hmac>.enc`).
 */
class AiChatVaultManager(
    private val crypto: VaultCryptoEngine,
    private val db: EncryptedVaultDb,
    private val gatewayProvider: () -> AiGatewayClient
) {

    fun createThread(
        title: String,
        model: String,
        systemPrompt: String,
        deviceId: String
    ): AiChatThread {
        val now = Instant.now().toString()
        val nowMs = System.currentTimeMillis()
        val thread = AiChatThread(
            id = "ai_${UUID.randomUUID()}",
            title = title.trim().ifBlank { model.ifBlank { "gemini-2.5-flash" } },
            model = model.ifBlank { "gemini-2.5-flash" },
            systemPrompt = systemPrompt.trim(),
            messages = emptyList(),
            lastMessageAtMs = nowMs,
            createdAt = now,
            updatedAt = now,
            rev = 1
        )
        persistThread(thread, deletedAt = null, deviceId = deviceId)
        return thread
    }

    fun sendMessage(
        threadId: String,
        userText: String,
        deviceId: String,
        attachment: PendingChatAttachment? = null
    ): AiChatThread {
        val existing = getThread(threadId)
            ?: throw IllegalStateException("Conversation not found: $threadId")

        val normalizedText = userText.trim()
        val userMsg = AiChatMessage(
            id = "msg_${UUID.randomUUID()}",
            role = "user",
            content = normalizedText,
            timestampMs = System.currentTimeMillis(),
            attachmentType = attachment?.type,
            attachmentPath = attachment?.localPath,
            attachmentLabel = attachment?.label,
            attachmentDurationSec = attachment?.durationSec ?: 0,
            attachmentPreviewBase64 = attachment?.previewBase64
        )
        val afterUserMessages = existing.messages + userMsg
        val autoTitle = existing.title.ifBlank { existing.model }

        // Persist user message immediately before network call
        val pendingThread = existing.copy(
            title = autoTitle,
            messages = afterUserMessages,
            lastMessageAtMs = userMsg.timestampMs,
            updatedAt = Instant.now().toString(),
            rev = existing.rev + 1
        )
        persistThread(pendingThread, deletedAt = null, deviceId = deviceId)

        // Build clean history for model gateway (include attachment descriptor when text is empty)
        val gatewayHistory = afterUserMessages.map { m ->
            if (m.content.isBlank() && !m.attachmentType.isNullOrBlank()) {
                val note = when (m.attachmentType) {
                    "image" -> "[Attached photo: ${m.attachmentLabel ?: "image"}]"
                    "voice" -> "[Voice message: ${m.attachmentDurationSec}s]"
                    else -> "[Attached file: ${m.attachmentLabel ?: "file"}]"
                }
                m.copy(content = note)
            } else m
        }

        // Query pinned website AI gateway (or local mock when offline)
        val completion = gatewayProvider().complete(
            threadId = pendingThread.id,
            model = pendingThread.model,
            systemPrompt = pendingThread.systemPrompt,
            history = gatewayHistory
        )

        val aiMsg = AiChatMessage(
            id = "msg_${UUID.randomUUID()}",
            role = "assistant",
            content = completion.replyText,
            timestampMs = System.currentTimeMillis()
        )
        val completedThread = pendingThread.copy(
            model = completion.modelUsed,
            messages = afterUserMessages + aiMsg,
            lastMessageAtMs = aiMsg.timestampMs,
            updatedAt = Instant.now().toString(),
            rev = pendingThread.rev + 1
        )
        persistThread(completedThread, deletedAt = null, deviceId = deviceId)
        return completedThread
    }

    fun deleteThread(threadId: String, deviceId: String) {
        val existing = getThread(threadId) ?: return
        val now = Instant.now().toString()
        val tomb = existing.copy(updatedAt = now, rev = existing.rev + 1)
        persistThread(tomb, deletedAt = now, deviceId = deviceId)
    }

    fun getThread(threadId: String): AiChatThread? {
        if (!crypto.isUnlocked) return null
        val env = db.getEnvelope(SyncModule.AI_CHAT.namespace, threadId) ?: return null
        return decodeThread(env)
    }

    fun listThreads(): List<AiChatThread> {
        if (!crypto.isUnlocked) return emptyList()
        return db.getEnvelopesByNamespace(SyncModule.AI_CHAT.namespace)
            .mapNotNull { decodeThread(it) }
            .sortedByDescending { it.lastMessageAtMs }
    }

    private fun decodeThread(env: ir.jklqw.vaultsync.core.model.EncryptedEnvelope): AiChatThread? {
        return try {
            val o = crypto.decryptJsonEnvelope(SyncModule.AI_CHAT.domain, env)
            if (!o.isNull("deletedAt") && o.optString("deletedAt").isNotEmpty()) return null
            val arr = o.optJSONArray("messages") ?: JSONArray()
            val msgs = ArrayList<AiChatMessage>(arr.length())
            for (i in 0 until arr.length()) {
                msgs.add(AiChatMessage.fromJson(arr.getJSONObject(i)))
            }
            AiChatThread(
                id = o.getString("id"),
                title = o.optString("title", "AI Chat"),
                model = o.optString("model", "ecosystem-default"),
                systemPrompt = o.optString("systemPrompt", ""),
                messages = msgs,
                lastMessageAtMs = o.optLong("lastMessageAtMs", 0L),
                createdAt = o.optString("createdAt"),
                updatedAt = o.optString("updatedAt"),
                rev = o.optInt("rev", 1)
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun persistThread(thread: AiChatThread, deletedAt: String?, deviceId: String) {
        val msgsArr = JSONArray()
        // Strip local filesystem attachmentPath before encrypting/syncing to Drive.
        thread.messages.forEach { msg ->
            val obj = msg.toJson()
            obj.remove("attachmentPath")
            msgsArr.put(obj)
        }
        val payload = JSONObject()
            .put("id", thread.id)
            .put("kind", "ai_chat_thread")
            .put("title", thread.title)
            .put("model", thread.model)
            .put("systemPrompt", thread.systemPrompt)
            .put("messages", msgsArr)
            .put("lastMessageAtMs", thread.lastMessageAtMs)
            .put("createdAt", thread.createdAt)
            .put("updatedAt", thread.updatedAt)
            .put("deletedAt", deletedAt ?: JSONObject.NULL)
            .put("rev", thread.rev)
            .put("deviceId", deviceId)

        val env = crypto.encryptJsonEnvelope(
            domain = SyncModule.AI_CHAT.domain,
            namespace = SyncModule.AI_CHAT.namespace,
            id = thread.id,
            payload = payload,
            updatedAt = thread.updatedAt
        )
        db.putEnvelope(env)
    }
}

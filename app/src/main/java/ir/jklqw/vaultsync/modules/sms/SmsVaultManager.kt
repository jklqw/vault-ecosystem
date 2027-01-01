package ir.jklqw.vaultsync.modules.sms

import android.content.Context
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import ir.jklqw.vaultsync.core.crypto.VaultCryptoEngine
import ir.jklqw.vaultsync.core.model.PendingChatAttachment
import ir.jklqw.vaultsync.core.model.SmsVaultEntry
import ir.jklqw.vaultsync.core.model.SyncModule
import ir.jklqw.vaultsync.core.storage.EncryptedVaultDb
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/**
 * Manages SMS sending, E2EE SMS wire encryption (`[ZK1:...]`), and encrypted vault archiving.
 */
class SmsVaultManager(
    private val context: Context,
    private val crypto: VaultCryptoEngine,
    private val db: EncryptedVaultDb
) {
    fun collectDeviceSms(deviceId: String, peerSharedSecret: String = "", maxItems: Int = 200): Int {
        var count = 0
        context.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(
                Telephony.Sms._ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.TYPE,
                Telephony.Sms.DATE
            ),
            null,
            null,
            "${Telephony.Sms.DATE} DESC"
        )?.use { c ->
            val idCol = c.getColumnIndexOrThrow(Telephony.Sms._ID)
            val addrCol = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val bodyCol = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val typeCol = c.getColumnIndexOrThrow(Telephony.Sms.TYPE)
            val dateCol = c.getColumnIndexOrThrow(Telephony.Sms.DATE)

            while (c.moveToNext() && count < maxItems) {
                val smsId = c.getLong(idCol)
                val address = c.getString(addrCol).orEmpty()
                val rawBody = c.getString(bodyCol).orEmpty()
                val type = c.getInt(typeCol)
                val ts = c.getLong(dateCol)

                val isWireEncrypted = (rawBody.startsWith("[ZK1:") || rawBody.startsWith("[ZK2:")) && rawBody.endsWith("]")
                val decryptedBody = if (isWireEncrypted && peerSharedSecret.isNotBlank()) {
                    crypto.decryptSmsWirePayload(peerSharedSecret, rawBody) ?: rawBody
                } else {
                    rawBody
                }

                saveEncryptedSmsRecord(
                    id = "sms_$smsId",
                    address = address,
                    body = decryptedBody,
                    isOutgoing = type == Telephony.Sms.MESSAGE_TYPE_SENT,
                    isWireEncrypted = isWireEncrypted,
                    timestampMs = ts,
                    deviceId = deviceId
                )
                count += 1
            }
        }
        return count
    }

    fun sendSms(
        destination: String,
        plaintextMessage: String,
        encryptOnWire: Boolean,
        peerSharedSecret: String,
        deviceId: String,
        attachment: PendingChatAttachment? = null,
        subscriptionId: Int? = null
    ): SmsVaultEntry {
        val textToSend = when {
            plaintextMessage.isNotBlank() -> plaintextMessage
            attachment?.type == "image" -> "[Photo: ${attachment.label}]"
            attachment?.type == "voice" -> "[Voice message: ${attachment.durationSec}s]"
            attachment != null -> "[File: ${attachment.label}]"
            else -> ""
        }

        val wireBody = if (encryptOnWire && peerSharedSecret.isNotBlank()) {
            crypto.encryptSmsWirePayload(peerSharedSecret, textToSend)
        } else {
            textToSend
        }

        // Send over cellular only when SMS text exists and destination looks dialable; media-only messages are archived locally too
        if (textToSend.isNotBlank()) {
            runCatching {
                val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val baseMgr = context.getSystemService(SmsManager::class.java)
                    if (subscriptionId != null && subscriptionId >= 0) {
                        baseMgr.createForSubscriptionId(subscriptionId)
                    } else baseMgr
                } else {
                    @Suppress("DEPRECATION")
                    if (subscriptionId != null && subscriptionId >= 0) {
                        SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
                    } else {
                        SmsManager.getDefault()
                    }
                }
                val parts = smsManager.divideMessage(wireBody)
                if (parts.size > 1) {
                    smsManager.sendMultipartTextMessage(destination, null, parts, null, null)
                } else {
                    smsManager.sendTextMessage(destination, null, wireBody, null, null)
                }
            }.onFailure { err ->
                if (attachment == null) throw err
            }
        }

        val ts = System.currentTimeMillis()
        val id = "sms_out_${UUID.randomUUID()}"
        saveEncryptedSmsRecord(
            id = id,
            address = destination,
            body = plaintextMessage,
            isOutgoing = true,
            isWireEncrypted = encryptOnWire && peerSharedSecret.isNotBlank(),
            timestampMs = ts,
            deviceId = deviceId,
            attachment = attachment
        )

        return SmsVaultEntry(
            id = id,
            address = destination,
            body = plaintextMessage,
            isOutgoing = true,
            isWireEncrypted = encryptOnWire && peerSharedSecret.isNotBlank(),
            timestampMs = ts,
            updatedAt = Instant.now().toString(),
            attachmentType = attachment?.type,
            attachmentPath = attachment?.localPath,
            attachmentLabel = attachment?.label,
            attachmentDurationSec = attachment?.durationSec ?: 0,
            attachmentPreviewBase64 = attachment?.previewBase64
        )
    }

    fun saveEncryptedSmsRecord(
        id: String,
        address: String,
        body: String,
        isOutgoing: Boolean,
        isWireEncrypted: Boolean,
        timestampMs: Long,
        deviceId: String,
        attachment: PendingChatAttachment? = null
    ) {
        if (!crypto.isUnlocked) return
        val now = Instant.now().toString()
        val payload = JSONObject()
            .put("id", id)
            .put("kind", "sms")
            .put("address", address)
            .put("body", body)
            .put("isOutgoing", isOutgoing)
            .put("isWireEncrypted", isWireEncrypted)
            .put("timestampMs", timestampMs)
            .put("createdAt", now)
            .put("updatedAt", now)
            .put("deletedAt", JSONObject.NULL)
            .put("rev", 1)
            .put("deviceId", deviceId)
            .apply {
                if (attachment != null) {
                    put("attachmentType", attachment.type)
                    // Never leak device-local filesystem attachmentPath into synced encrypted envelopes.
                    put("attachmentLabel", attachment.label)
                    if (attachment.durationSec > 0) put("attachmentDurationSec", attachment.durationSec)
                    if (!attachment.previewBase64.isNullOrBlank()) put("attachmentPreviewBase64", attachment.previewBase64)
                }
            }

        val env = crypto.encryptJsonEnvelope(
            domain = SyncModule.SMS.domain,
            namespace = SyncModule.SMS.namespace,
            id = id,
            payload = payload,
            updatedAt = now
        )
        db.putEnvelope(env)
    }

    fun listEncryptedSms(): List<SmsVaultEntry> {
        if (!crypto.isUnlocked) return emptyList()
        return db.getEnvelopesByNamespace(SyncModule.SMS.namespace).mapNotNull { env ->
            try {
                val o = crypto.decryptJsonEnvelope(SyncModule.SMS.domain, env)
                if (!o.isNull("deletedAt") && o.optString("deletedAt").isNotEmpty()) return@mapNotNull null
                SmsVaultEntry(
                    id = o.getString("id"),
                    address = o.optString("address"),
                    body = o.optString("body"),
                    isOutgoing = o.optBoolean("isOutgoing"),
                    isWireEncrypted = o.optBoolean("isWireEncrypted"),
                    timestampMs = o.optLong("timestampMs"),
                    updatedAt = o.optString("updatedAt"),
                    attachmentType = o.optString("attachmentType").takeIf { it.isNotBlank() },
                    attachmentPath = o.optString("attachmentPath").takeIf { it.isNotBlank() },
                    attachmentLabel = o.optString("attachmentLabel").takeIf { it.isNotBlank() },
                    attachmentDurationSec = o.optInt("attachmentDurationSec", 0),
                    attachmentPreviewBase64 = o.optString("attachmentPreviewBase64").takeIf { it.isNotBlank() }
                )
            } catch (_: Exception) {
                null
            }
        }.sortedByDescending { it.timestampMs }
    }
}

package ir.jklqw.vaultsync.modules.calls

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.CallLog
import android.telecom.TelecomManager
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.model.CallVaultEntry
import ir.jklqw.vaultsync.core.model.SyncModule
import ir.jklqw.vaultsync.core.storage.EncryptedVaultDb
import org.json.JSONObject
import java.time.Instant

/**
 * Manages encrypted Call Log synchronization, encrypted per-call private notes,
 * and placing calls through Android TelecomManager (Default Dialer role).
 */
class CallVaultManager(
    private val context: Context,
    private val crypto: ZeroKnowledgeCrypto,
    private val db: EncryptedVaultDb
) {
    fun collectCallLogs(deviceId: String, maxItems: Int = 200): Int {
        var count = 0
        context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(
                CallLog.Calls._ID,
                CallLog.Calls.NUMBER,
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.TYPE,
                CallLog.Calls.DURATION,
                CallLog.Calls.DATE
            ),
            null,
            null,
            "${CallLog.Calls.DATE} DESC"
        )?.use { c ->
            val idCol = c.getColumnIndexOrThrow(CallLog.Calls._ID)
            val numCol = c.getColumnIndexOrThrow(CallLog.Calls.NUMBER)
            val nameCol = c.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME)
            val typeCol = c.getColumnIndexOrThrow(CallLog.Calls.TYPE)
            val durCol = c.getColumnIndexOrThrow(CallLog.Calls.DURATION)
            val dateCol = c.getColumnIndexOrThrow(CallLog.Calls.DATE)

            while (c.moveToNext() && count < maxItems) {
                val callId = c.getLong(idCol)
                val number = c.getString(numCol).orEmpty()
                val name = c.getString(nameCol).orEmpty()
                val typeStr = when (c.getInt(typeCol)) {
                    CallLog.Calls.INCOMING_TYPE -> "INCOMING"
                    CallLog.Calls.OUTGOING_TYPE -> "OUTGOING"
                    CallLog.Calls.MISSED_TYPE -> "MISSED"
                    CallLog.Calls.REJECTED_TYPE -> "REJECTED"
                    else -> "OTHER"
                }
                val duration = c.getLong(durCol)
                val ts = c.getLong(dateCol)

                saveEncryptedCallRecord(
                    id = "call_$callId",
                    number = number,
                    displayName = name,
                    callType = typeStr,
                    durationSec = duration,
                    encryptedNote = "",
                    timestampMs = ts,
                    deviceId = deviceId
                )
                count += 1
            }
        }
        return count
    }

    fun saveEncryptedCallRecord(
        id: String,
        number: String,
        displayName: String,
        callType: String,
        durationSec: Long,
        encryptedNote: String,
        timestampMs: Long,
        deviceId: String
    ) {
        if (!crypto.isUnlocked) return
        val now = Instant.now().toString()
        val payload = JSONObject()
            .put("id", id)
            .put("kind", "call_log")
            .put("number", number)
            .put("displayName", displayName)
            .put("callType", callType)
            .put("durationSec", durationSec)
            .put("encryptedNote", encryptedNote)
            .put("timestampMs", timestampMs)
            .put("createdAt", now)
            .put("updatedAt", now)
            .put("deletedAt", JSONObject.NULL)
            .put("rev", 1)
            .put("deviceId", deviceId)

        val env = crypto.encryptJsonEnvelope(
            domain = SyncModule.CALLS.domain,
            namespace = SyncModule.CALLS.namespace,
            id = id,
            payload = payload,
            updatedAt = now
        )
        db.putEnvelope(env)
    }

    fun listEncryptedCalls(): List<CallVaultEntry> {
        if (!crypto.isUnlocked) return emptyList()
        return db.getEnvelopesByNamespace(SyncModule.CALLS.namespace).mapNotNull { env ->
            try {
                val o = crypto.decryptJsonEnvelope(SyncModule.CALLS.domain, env)
                if (!o.isNull("deletedAt") && o.optString("deletedAt").isNotEmpty()) return@mapNotNull null
                CallVaultEntry(
                    id = o.getString("id"),
                    number = o.optString("number"),
                    displayName = o.optString("displayName"),
                    callType = o.optString("callType"),
                    durationSec = o.optLong("durationSec"),
                    encryptedNote = o.optString("encryptedNote"),
                    timestampMs = o.optLong("timestampMs"),
                    updatedAt = o.optString("updatedAt")
                )
            } catch (_: Exception) {
                null
            }
        }.sortedByDescending { it.timestampMs }
    }

    @SuppressLint("MissingPermission")
    fun placeCall(phoneNumber: String) {
        val tm = context.getSystemService(TelecomManager::class.java)
        val uri = Uri.fromParts("tel", phoneNumber.trim(), null)
        tm.placeCall(uri, Bundle())
    }
}

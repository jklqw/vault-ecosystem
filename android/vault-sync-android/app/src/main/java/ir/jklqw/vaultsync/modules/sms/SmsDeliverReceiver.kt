package ir.jklqw.vaultsync.modules.sms

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import ir.jklqw.vaultsync.VaultSyncApp
import ir.jklqw.vaultsync.core.sync.SyncWorker
import java.util.UUID

/**
 * Default SMS App receiver (`SMS_DELIVER`).
 * Persists incoming SMS into Android's Telephony provider and immediately archives it
 * encrypted inside the local Zero-Knowledge Vault when unlocked.
 */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (messages.isEmpty()) return

        val sender = messages.first().originatingAddress.orEmpty()
        val fullBody = messages.joinToString("") { it.messageBody.orEmpty() }
        val ts = messages.first().timestampMillis

        try {
            val values = ContentValues().apply {
                put(Telephony.Sms.ADDRESS, sender)
                put(Telephony.Sms.BODY, fullBody)
                put(Telephony.Sms.DATE, ts)
                put(Telephony.Sms.READ, 0)
            }
            context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
        } catch (_: Exception) {
        }

        val app = context.applicationContext as? VaultSyncApp ?: return
        if (app.vaultManager.isUnlocked) {
            app.vaultManager.smsManager.saveEncryptedSmsRecord(
                id = "sms_in_${UUID.randomUUID()}",
                address = sender,
                body = fullBody,
                isOutgoing = false,
                isWireEncrypted = fullBody.startsWith("[ZK1:") && fullBody.endsWith("]"),
                timestampMs = ts,
                deviceId = app.vaultManager.getOrCreateDeviceId()
            )
            SyncWorker.enqueueImmediateWhenOnline(context)
        }
    }
}

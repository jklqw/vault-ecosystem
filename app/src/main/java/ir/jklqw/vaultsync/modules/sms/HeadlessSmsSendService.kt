package ir.jklqw.vaultsync.modules.sms

import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.telephony.SmsManager

/**
 * Required `RESPOND_VIA_MESSAGE` service to qualify for Android `RoleManager.ROLE_SMS`.
 */
class HeadlessSmsSendService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "android.intent.action.RESPOND_VIA_MESSAGE") {
            val uri = intent.data
            val destination = uri?.schemeSpecificPart?.substringBefore("?").orEmpty()
            val message = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            if (destination.isNotBlank() && message.isNotBlank()) {
                val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    getSystemService(SmsManager::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    SmsManager.getDefault()
                }
                smsManager.sendTextMessage(destination, null, message, null, null)
            }
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

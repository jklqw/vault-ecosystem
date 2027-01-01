package ir.jklqw.vaultsync.modules.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Required receiver component to qualify for Android `RoleManager.ROLE_SMS`.
 */
class MmsWapPushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // MMS WAP push hook; encrypted attachment handling can be wired here.
    }
}

package ir.jklqw.vaultsync.modules.calls

import android.telecom.Call
import android.telecom.CallScreeningService

/**
 * Screens incoming calls locally without querying any third-party spam lookup API.
 */
class VaultCallScreeningService : CallScreeningService() {
    override fun onScreenCall(callDetails: Call.Details) {
        val response = CallResponse.Builder()
            .setDisallowCall(false)
            .setRejectCall(false)
            .setSkipCallLog(false)
            .setSkipNotification(false)
            .build()
        respondToCall(callDetails, response)
    }
}

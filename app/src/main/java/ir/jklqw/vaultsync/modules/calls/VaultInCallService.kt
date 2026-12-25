package ir.jklqw.vaultsync.modules.calls

import android.telecom.Call
import android.telecom.InCallService
import ir.jklqw.vaultsync.VaultSyncApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class ActiveCallUiState(
    val number: String,
    val stateLabel: String
)

/**
 * Default Dialer InCallService (`ROLE_DIALER`).
 * Manages active cellular calls directly inside VaultSync and logs call metadata encrypted.
 */
class VaultInCallService : InCallService() {

    private var currentCall: Call? = null
    private var callStartMs: Long = 0L

    private val callCallback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            updateCallState(call, state)
        }
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        activeService = this
        currentCall = call
        callStartMs = System.currentTimeMillis()
        call.registerCallback(callCallback)
        updateCallState(call, call.details.state)
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        call.unregisterCallback(callCallback)
        val number = call.details.handle?.schemeSpecificPart.orEmpty()
        val durationSec = ((System.currentTimeMillis() - callStartMs) / 1000L).coerceAtLeast(0L)

        val app = applicationContext as? VaultSyncApp
        if (app != null && app.vaultManager.isUnlocked && number.isNotBlank()) {
            app.vaultManager.callManager.saveEncryptedCallRecord(
                id = "call_live_${UUID.randomUUID()}",
                number = number,
                displayName = call.details.callerDisplayName.orEmpty(),
                callType = "MANAGED_CALL",
                durationSec = durationSec,
                encryptedNote = "",
                timestampMs = callStartMs,
                deviceId = app.vaultManager.getOrCreateDeviceId()
            )
        }

        if (currentCall === call) {
            currentCall = null
            _activeCall.value = null
        }
    }

    private fun updateCallState(call: Call, state: Int) {
        val number = call.details.handle?.schemeSpecificPart ?: "Unknown"
        val label = when (state) {
            Call.STATE_RINGING -> "RINGING"
            Call.STATE_DIALING -> "DIALING"
            Call.STATE_ACTIVE -> "ACTIVE"
            Call.STATE_HOLDING -> "HOLDING"
            Call.STATE_DISCONNECTED -> "DISCONNECTED"
            else -> "CONNECTING"
        }
        _activeCall.value = ActiveCallUiState(number = number, stateLabel = label)
    }

    companion object {
        @Volatile
        private var activeService: VaultInCallService? = null

        private val _activeCall = MutableStateFlow<ActiveCallUiState?>(null)
        val activeCall: StateFlow<ActiveCallUiState?> = _activeCall.asStateFlow()

        fun answerActiveCall() {
            activeService?.currentCall?.answer(0)
        }

        fun hangupActiveCall() {
            activeService?.currentCall?.disconnect()
        }
    }
}

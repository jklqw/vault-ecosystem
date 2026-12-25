package ir.jklqw.vaultsync.core.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant

enum class TrafficVerdict {
    ALLOWED,
    BLOCKED,
    SIGNATURE_OK,
    SIGNATURE_WARN
}

data class TrafficAuditEntry(
    val timestamp: String,
    val layer: String,       // "VPN_FIREWALL" | "PINNED_CLIENT"
    val destination: String, // IP:port or Host
    val protocol: String,
    val verdict: TrafficVerdict,
    val detail: String
)

/**
 * In-memory ring buffer recording every allowed/blocked packet and HTTP call.
 * Used alongside PCAPdroid / NetGuard / Exodus Privacy to prove zero unauthorized connections.
 */
object TrafficAuditLog {
    private const val MAX_ENTRIES = 250
    private val _entries = MutableStateFlow<List<TrafficAuditEntry>>(emptyList())
    val entries: StateFlow<List<TrafficAuditEntry>> = _entries.asStateFlow()

    private val _blockedCount = MutableStateFlow(0)
    val blockedCount: StateFlow<Int> = _blockedCount.asStateFlow()

    private val _allowedCount = MutableStateFlow(0)
    val allowedCount: StateFlow<Int> = _allowedCount.asStateFlow()

    @Synchronized
    fun record(
        layer: String,
        destination: String,
        protocol: String,
        verdict: TrafficVerdict,
        detail: String
    ) {
        val entry = TrafficAuditEntry(
            timestamp = Instant.now().toString().substring(11, 19),
            layer = layer,
            destination = destination,
            protocol = protocol,
            verdict = verdict,
            detail = detail
        )
        val current = _entries.value
        val updated = ArrayList<TrafficAuditEntry>(minOf(current.size + 1, MAX_ENTRIES))
        updated.add(entry)
        for (i in 0 until minOf(current.size, MAX_ENTRIES - 1)) {
            updated.add(current[i])
        }
        _entries.value = updated

        when (verdict) {
            TrafficVerdict.BLOCKED -> _blockedCount.value += 1
            TrafficVerdict.ALLOWED, TrafficVerdict.SIGNATURE_OK -> _allowedCount.value += 1
            TrafficVerdict.SIGNATURE_WARN -> Unit
        }
    }

    @Synchronized
    fun clear() {
        _entries.value = emptyList()
        _blockedCount.value = 0
        _allowedCount.value = 0
    }
}

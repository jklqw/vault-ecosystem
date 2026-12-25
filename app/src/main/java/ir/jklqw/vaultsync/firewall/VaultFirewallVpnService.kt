package ir.jklqw.vaultsync.firewall

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.IpPrefix
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import ir.jklqw.vaultsync.core.network.ServerConfigStore
import ir.jklqw.vaultsync.core.network.TrafficAuditLog
import ir.jklqw.vaultsync.core.network.TrafficVerdict
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.FileInputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local Zero-Knowledge Traffic Restrictor built on Android VpnService (inspired by NetGuard / RethinkDNS).
 *
 * - Captures IPv4 (0.0.0.0/0) and IPv6 (::/0) traffic into a local blackhole TUN interface
 * - Parses IP headers AND RFC 1035 DNS domain queries so blocked tracker domains are visible in Audit Log
 * - Supports APP_ONLY mode (restricts VaultSync strictly) and ALL_APPS mode with Per-App Bypass list
 * - Protects VaultSync's own pinned sockets ONLY via `protectIfAllowed(socket, resolvedIp, allowedIps)`
 */
class VaultFirewallVpnService : VpnService() {

    private var tunInterface: ParcelFileDescriptor? = null
    private var readerThread: Thread? = null
    private val running = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopFirewall()
            stopSelf()
            return START_NOT_STICKY
        }

        val allAppsMode = intent?.getBooleanExtra(EXTRA_ALL_APPS, false)
            ?: ServerConfigStore(this).load().firewallModeAllApps

        startForegroundNotification(allAppsMode)
        startFirewall(allAppsMode)
        return START_STICKY
    }

    override fun onDestroy() {
        stopFirewall()
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onDestroy()
    }

    override fun onRevoke() {
        stopFirewall()
        stopSelf()
        super.onRevoke()
    }

    private fun startFirewall(allAppsMode: Boolean) {
        stopFirewall()

        val cfg = ServerConfigStore(this).load()
        val builder = Builder()
            .setSession("VaultSync Strict Traffic Restrictor")
            .setMtu(1500)
            .addAddress("10.255.255.2", 32)
            .addAddress("fd00:dead:beef::2", 128)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)

        if (!allAppsMode) {
            try {
                builder.addAllowedApplication(packageName)
            } catch (_: Exception) {
            }
        } else {
            // NetGuard-style per-app bypass: explicitly exempted user apps skip the blackhole TUN,
            // while VaultSync itself ALWAYS stays inside the strict TUN + protectIfAllowed() policy.
            cfg.firewallBypassPackages
                .filter { it != packageName }
                .forEach { pkg ->
                    try {
                        builder.addDisallowedApplication(pkg)
                    } catch (_: Exception) {
                    }
                }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                cfg.allowedIps.forEach { ipStr ->
                    try {
                        val addr = InetAddress.getByName(ipStr)
                        val prefixLen = when (addr) {
                            is Inet4Address -> 32
                            is Inet6Address -> 128
                            else -> null
                        }
                        if (prefixLen != null) {
                            builder.excludeRoute(IpPrefix(addr, prefixLen))
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        }

        tunInterface = builder.establish()
        if (tunInterface == null) {
            _isRunning.value = false
            return
        }

        running.set(true)
        _isRunning.value = true
        _modeAllApps.value = allAppsMode

        TrafficAuditLog.record(
            layer = "VPN_FIREWALL",
            destination = if (allAppsMode) "ALL_APPS (bypass=${cfg.firewallBypassPackages.size})" else packageName,
            protocol = "TUN",
            verdict = TrafficVerdict.ALLOWED,
            detail = "Firewall active. Allowed IPs: ${cfg.allowedIps.joinToString()}"
        )

        val fd = tunInterface!!.fileDescriptor
        readerThread = Thread({
            val input = FileInputStream(fd)
            val packet = ByteArray(32767)
            while (running.get()) {
                val len = try {
                    input.read(packet)
                } catch (_: Exception) {
                    break
                }
                if (len <= 0) continue

                val parsed = IpPacketParser.parse(packet, len)
                if (parsed != null) {
                    val dstLabel = when {
                        parsed.dnsQueryDomain != null -> "${parsed.dnsQueryDomain} (via ${parsed.destIp}:53)"
                        parsed.destPort > 0 -> "${parsed.destIp}:${parsed.destPort}"
                        else -> parsed.destIp
                    }
                    TrafficAuditLog.record(
                        layer = "VPN_FIREWALL",
                        destination = dstLabel,
                        protocol = parsed.protocolName,
                        verdict = TrafficVerdict.BLOCKED,
                        detail = if (parsed.dnsQueryDomain != null) {
                            "Blocked DNS lookup to non-allowlisted domain"
                        } else {
                            "Blocked unauthorized outbound IPv${parsed.version} packet"
                        }
                    )
                }
            }
        }, "VaultFirewallSinkThread").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopFirewall() {
        running.set(false)
        _isRunning.value = false
        try {
            tunInterface?.close()
        } catch (_: Exception) {
        }
        tunInterface = null
        readerThread?.interrupt()
        readerThread = null
    }

    private fun startForegroundNotification(allAppsMode: Boolean) {
        val channelId = "vault_firewall_channel"
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "VaultSync Traffic Firewall",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }
        val modeText = if (allAppsMode) {
            "فایروال سراسری فعال: بستن سرورهای غیرمجاز + رصد DNS"
        } else {
            "فایروال برنامه فعال: اتصال فقط به سرورهای مجاز شما"
        }
        val notification = Notification.Builder(this, channelId)
            .setContentTitle("VaultSync Traffic Restrictor")
            .setContentText(modeText)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .build()

        startForeground(NOTIFICATION_ID, notification)
    }

    companion object {
        const val ACTION_START = "ir.jklqw.vaultsync.firewall.START"
        const val ACTION_STOP = "ir.jklqw.vaultsync.firewall.STOP"
        const val EXTRA_ALL_APPS = "extra_all_apps"
        private const val NOTIFICATION_ID = 7001

        @Volatile
        private var activeInstance: VaultFirewallVpnService? = null

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _modeAllApps = MutableStateFlow(false)
        val modeAllApps: StateFlow<Boolean> = _modeAllApps.asStateFlow()

        fun protectIfAllowed(socket: Socket, resolvedIp: String, allowedIps: Set<String>): Boolean {
            if (resolvedIp !in allowedIps) {
                TrafficAuditLog.record(
                    layer = "VPN_FIREWALL",
                    destination = resolvedIp,
                    protocol = "TCP",
                    verdict = TrafficVerdict.BLOCKED,
                    detail = "Denied VpnService.protect(): IP not in allowlist."
                )
                return false
            }
            val service = activeInstance ?: return true
            val ok = service.protect(socket)
            if (ok) {
                TrafficAuditLog.record(
                    layer = "VPN_FIREWALL",
                    destination = resolvedIp,
                    protocol = "TLS",
                    verdict = TrafficVerdict.ALLOWED,
                    detail = "Protected pinned socket to allowlisted server IP."
                )
            }
            return ok
        }

        fun start(context: Context, allAppsMode: Boolean) {
            val intent = Intent(context, VaultFirewallVpnService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ALL_APPS, allAppsMode)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, VaultFirewallVpnService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}

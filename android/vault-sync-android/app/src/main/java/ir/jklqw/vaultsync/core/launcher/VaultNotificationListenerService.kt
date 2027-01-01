package ir.jklqw.vaultsync.core.launcher

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Strictly local, RAM-only NotificationListenerService (0 disk writes, 0 network, 0 trackers).
 * Opt-in via Settings -> Notification Access to display live notification dots & latest title preview
 * on launcher app icons.
 */
class VaultNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        _connected.value = true
        refreshActiveBadges()
        LiveMediaController.refreshFromSessions(this)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        _connected.value = false
        _badges.value = emptyMap()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        refreshActiveBadges()
        LiveMediaController.refreshFromSessions(this)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        refreshActiveBadges()
        LiveMediaController.refreshFromSessions(this)
    }

    private fun refreshActiveBadges() {
        val list = runCatching { activeNotifications }.getOrNull() ?: return
        val grouped = LinkedHashMap<String, MutableList<StatusBarNotification>>()
        for (sbn in list) {
            if (sbn.isOngoing) continue
            val pkg = sbn.packageName ?: continue
            grouped.getOrPut(pkg) { mutableListOf() }.add(sbn)
        }
        val map = LinkedHashMap<String, PackageNotificationBadge>(grouped.size)
        grouped.forEach { (pkg, items) ->
            val latest = items.maxByOrNull { it.postTime }
            val title = latest?.notification?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            map[pkg] = PackageNotificationBadge(
                packageName = pkg,
                count = items.size,
                latestTitle = title.take(64)
            )
        }
        _badges.value = map
    }

    companion object {
        private val _connected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _connected.asStateFlow()

        private val _badges = MutableStateFlow<Map<String, PackageNotificationBadge>>(emptyMap())
        val badges: StateFlow<Map<String, PackageNotificationBadge>> = _badges.asStateFlow()
    }
}

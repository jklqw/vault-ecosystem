package ir.jklqw.vaultsync.core.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalTime

/**
 * Native Android `LauncherApps` repository (0 external libraries, 0 trackers):
 * - Enumerates all launchable apps across Personal & Work profiles
 * - Observes live package installs, removals, and updates via `LauncherApps.Callback`
 * - Caches crisp rendered `ImageBitmap` icons in an LRU cache
 * - Tracks purely local launch counts for the App Drawer "Frequently Used" strip
 */
class InstalledAppsRepository(context: Context) {

    private val appContext = context.applicationContext
    private val launcherApps = appContext.getSystemService(LauncherApps::class.java)
    private val userManager = appContext.getSystemService(UserManager::class.java)
    private val usagePrefs = appContext.getSharedPreferences("zk_launcher_usage", Context.MODE_PRIVATE)

    private val _apps = MutableStateFlow<List<LauncherAppEntry>>(emptyList())
    val apps: StateFlow<List<LauncherAppEntry>> = _apps.asStateFlow()

    private val iconCache = LruCache<String, ImageBitmap>(180)
    private var callbackRegistered = false

    private val pkgCallback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String?, user: UserHandle?) {
            evictPackageIcons(packageName)
            reloadApps()
        }

        override fun onPackageAdded(packageName: String?, user: UserHandle?) {
            reloadApps()
        }

        override fun onPackageChanged(packageName: String?, user: UserHandle?) {
            evictPackageIcons(packageName)
            reloadApps()
        }

        override fun onPackagesAvailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) {
            reloadApps()
        }

        override fun onPackagesUnavailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) {
            reloadApps()
        }
    }

    fun startObserving() {
        if (!callbackRegistered) {
            runCatching {
                launcherApps?.registerCallback(pkgCallback)
                callbackRegistered = true
            }
        }
        reloadApps()
    }

    fun stopObserving() {
        if (callbackRegistered) {
            runCatching { launcherApps?.unregisterCallback(pkgCallback) }
            callbackRegistered = false
        }
    }

    fun reloadApps(): List<LauncherAppEntry> {
        val la = launcherApps ?: return emptyList()
        val um = userManager
        val selfHandle = Process.myUserHandle()
        val profiles = runCatching { um?.userProfiles }.getOrNull().orEmpty().ifEmpty { listOf(selfHandle) }
        val result = ArrayList<LauncherAppEntry>(80)

        for (profile in profiles) {
            val serial = runCatching { um?.getSerialNumberForUser(profile) }.getOrNull() ?: 0L
            val isWork = profile != selfHandle
            val activities = runCatching { la.getActivityList(null, profile) }.getOrNull().orEmpty()
            for (info in activities) {
                val pkg = info.componentName.packageName
                // Do not clutter App Drawer with VaultSync itself
                if (pkg == appContext.packageName) continue
                val act = info.componentName.className
                val key = "$pkg/$act#$serial"
                val count = usagePrefs.getInt("cnt_$key", 0)
                val lastMs = usagePrefs.getLong("ts_$key", 0L)
                val slots = listOf(
                    usagePrefs.getInt("slot0_$key", 0),
                    usagePrefs.getInt("slot1_$key", 0),
                    usagePrefs.getInt("slot2_$key", 0),
                    usagePrefs.getInt("slot3_$key", 0)
                )
                val appLabel = info.label?.toString()?.trim()?.ifBlank { pkg } ?: pkg
                val androidCat = runCatching { info.applicationInfo.category }.getOrDefault(AppCategoryEngine.ANDROID_CAT_UNDEFINED)
                result.add(
                    LauncherAppEntry(
                        packageName = pkg,
                        activityName = act,
                        label = appLabel,
                        userSerial = serial,
                        isWorkProfile = isWork,
                        launchCount = count,
                        lastLaunchedMs = lastMs,
                        category = AppCategoryEngine.classify(pkg, appLabel, androidCat),
                        slotCounts = slots
                    )
                )
            }
        }

        val sorted = result.sortedBy { it.label.lowercase() }
        _apps.value = sorted
        return sorted
    }

    fun loadIcon(entry: LauncherAppEntry, sizePx: Int = 112): ImageBitmap? {
        iconCache.get(entry.componentKey)?.let { return it }
        val la = launcherApps ?: return null
        val userHandle = resolveUserHandle(entry.userSerial)
        val drawable = try {
            val list = la.getActivityList(entry.packageName, userHandle)
            val match = list.firstOrNull { it.componentName.className == entry.activityName } ?: list.firstOrNull()
            match?.getBadgedIcon(0)
        } catch (_: Exception) {
            null
        } ?: runCatching { appContext.packageManager.getApplicationIcon(entry.packageName) }.getOrNull()
            ?: return null

        val bmp = drawableToBitmap(drawable, sizePx).asImageBitmap()
        iconCache.put(entry.componentKey, bmp)
        return bmp
    }

    fun launchApp(entry: LauncherAppEntry): Boolean {
        val la = launcherApps ?: return false
        val userHandle = resolveUserHandle(entry.userSerial)
        val component = ComponentName(entry.packageName, entry.activityName)
        val ok = runCatching {
            la.startMainActivity(component, userHandle, null, null)
            true
        }.getOrElse {
            runCatching {
                val launchIntent = appContext.packageManager.getLaunchIntentForPackage(entry.packageName)
                    ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (launchIntent != null) {
                    appContext.startActivity(launchIntent)
                    true
                } else false
            }.getOrDefault(false)
        }
        if (ok) {
            recordLaunch(entry.componentKey)
        }
        return ok
    }

    fun loadAppShortcuts(entry: LauncherAppEntry): List<LauncherShortcutEntry> {
        val la = launcherApps ?: return emptyList()
        if (!la.hasShortcutHostPermission()) return emptyList()
        val userHandle = resolveUserHandle(entry.userSerial)
        return try {
            val query = LauncherApps.ShortcutQuery()
                .setPackage(entry.packageName)
                .setQueryFlags(
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                )
            la.getShortcuts(query, userHandle).orEmpty().take(5).map { s ->
                LauncherShortcutEntry(
                    id = s.id,
                    packageName = s.`package`,
                    shortLabel = (s.shortLabel ?: s.longLabel ?: s.id).toString(),
                    userSerial = entry.userSerial
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun launchShortcut(shortcut: LauncherShortcutEntry): Boolean {
        val la = launcherApps ?: return false
        if (!la.hasShortcutHostPermission()) return false
        val userHandle = resolveUserHandle(shortcut.userSerial)
        return runCatching {
            la.startShortcut(shortcut.packageName, shortcut.id, null, null, userHandle)
            true
        }.getOrDefault(false)
    }

    fun openAppInfo(entry: LauncherAppEntry) {
        val la = launcherApps
        val userHandle = resolveUserHandle(entry.userSerial)
        val component = ComponentName(entry.packageName, entry.activityName)
        val opened = runCatching {
            la?.startAppDetailsActivity(component, userHandle, null, null)
            la != null
        }.getOrDefault(false)
        if (!opened) {
            runCatching {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", entry.packageName, null)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                appContext.startActivity(intent)
            }
        }
    }

    fun requestUninstall(entry: LauncherAppEntry) {
        runCatching {
            val intent = Intent(Intent.ACTION_DELETE).apply {
                data = Uri.fromParts("package", entry.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        }
    }

    private fun recordLaunch(componentKey: String) {
        val nextCnt = usagePrefs.getInt("cnt_$componentKey", 0) + 1
        val now = System.currentTimeMillis()
        val slot = SmartAppOrganizer.hourToTimeSlot(LocalTime.now().hour)
        val slotKey = "slot${slot}_$componentKey"
        val nextSlotCnt = usagePrefs.getInt(slotKey, 0) + 1
        usagePrefs.edit()
            .putInt("cnt_$componentKey", nextCnt)
            .putLong("ts_$componentKey", now)
            .putInt(slotKey, nextSlotCnt)
            .apply()
        _apps.value = _apps.value.map { app ->
            if (app.componentKey == componentKey) {
                val updatedSlots = app.slotCounts.toMutableList().let { list ->
                    while (list.size < 4) list.add(0)
                    list[slot] = nextSlotCnt
                    list.toList()
                }
                app.copy(launchCount = nextCnt, lastLaunchedMs = now, slotCounts = updatedSlots)
            } else app
        }
    }

    private fun resolveUserHandle(serial: Long): UserHandle {
        val um = userManager ?: return Process.myUserHandle()
        return runCatching { um.getUserForSerialNumber(serial) }.getOrNull() ?: Process.myUserHandle()
    }

    private fun evictPackageIcons(packageName: String?) {
        if (packageName.isNullOrBlank()) return
        val snapshot = iconCache.snapshot()
        snapshot.keys.filter { it.startsWith("$packageName/") }.forEach { iconCache.remove(it) }
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            val src = drawable.bitmap
            if (src.width <= sizePx && src.height <= sizePx) return src
            return Bitmap.createScaledBitmap(src, sizePx, sizePx, true)
        }
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bmp
    }
}

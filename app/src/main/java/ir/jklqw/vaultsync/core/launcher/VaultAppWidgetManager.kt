package ir.jklqw.vaultsync.core.launcher

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject

data class HostedAndroidWidgetInfo(
    val appWidgetId: Int,
    val providerPackage: String,
    val label: String,
    val heightDp: Int = 180
) {
    fun nextHeightDp(): Int = when {
        heightDp < 200 -> 240
        heightDp < 290 -> 320
        else -> 160
    }

    fun toJson(): JSONObject = JSONObject()
        .put("appWidgetId", appWidgetId)
        .put("providerPackage", providerPackage)
        .put("label", label)
        .put("heightDp", heightDp)

    companion object {
        fun fromJson(o: JSONObject): HostedAndroidWidgetInfo = HostedAndroidWidgetInfo(
            appWidgetId = o.getInt("appWidgetId"),
            providerPackage = o.optString("providerPackage"),
            label = o.optString("label", "Android Widget"),
            heightDp = o.optInt("heightDp", 180).coerceIn(120, 420)
        )
    }
}

/**
 * Pure Android `AppWidgetHost` manager enabling VaultSync Launcher to host standard third-party
 * Android home screen widgets inside the Overview dashboard.
 */
class VaultAppWidgetManager(context: Context) {

    private val appContext = context.applicationContext
    private val appWidgetManager: AppWidgetManager? = runCatching {
        AppWidgetManager.getInstance(appContext)
    }.getOrNull()
    private val host = AppWidgetHost(appContext, HOST_ID)
    private val prefs = appContext.getSharedPreferences("zk_hosted_android_widgets", Context.MODE_PRIVATE)

    fun startListening() {
        runCatching { host.startListening() }
    }

    fun stopListening() {
        runCatching { host.stopListening() }
    }

    fun allocateWidgetId(): Int = host.allocateAppWidgetId()

    fun deleteWidgetId(appWidgetId: Int) {
        runCatching { host.deleteAppWidgetId(appWidgetId) }
        val updated = loadHostedWidgets().filterNot { it.appWidgetId == appWidgetId }
        saveHostedWidgets(updated)
    }

    fun buildPickWidgetIntent(appWidgetId: Int): Intent =
        Intent(AppWidgetManager.ACTION_APPWIDGET_PICK).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        }

    fun getProviderInfo(appWidgetId: Int): AppWidgetProviderInfo? =
        runCatching { appWidgetManager?.getAppWidgetInfo(appWidgetId) }.getOrNull()

    fun persistWidget(appWidgetId: Int): List<HostedAndroidWidgetInfo> {
        val info = getProviderInfo(appWidgetId)
        val pkg = info?.provider?.packageName.orEmpty()
        val label = runCatching { info?.loadLabel(appContext.packageManager) }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: pkg.ifBlank { "Android Widget" }
        val cur = loadHostedWidgets().filterNot { it.appWidgetId == appWidgetId }
        val next = cur + HostedAndroidWidgetInfo(
            appWidgetId = appWidgetId,
            providerPackage = pkg,
            label = label,
            heightDp = (info?.minHeight ?: 180).coerceIn(140, 300)
        )
        saveHostedWidgets(next)
        return next
    }

    fun cycleWidgetHeight(appWidgetId: Int): List<HostedAndroidWidgetInfo> {
        val next = loadHostedWidgets().map { w ->
            if (w.appWidgetId == appWidgetId) w.copy(heightDp = w.nextHeightDp()) else w
        }
        saveHostedWidgets(next)
        return next
    }

    fun createHostView(context: Context, widgetInfo: HostedAndroidWidgetInfo): AppWidgetHostView? {
        val provider = getProviderInfo(widgetInfo.appWidgetId) ?: return null
        return runCatching {
            host.createView(context, widgetInfo.appWidgetId, provider).apply {
                setAppWidget(widgetInfo.appWidgetId, provider)
                val opts = Bundle().apply {
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 280)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 380)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, widgetInfo.heightDp)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, widgetInfo.heightDp)
                }
                updateAppWidgetOptions(opts)
            }
        }.getOrNull()
    }

    fun loadHostedWidgets(): List<HostedAndroidWidgetInfo> {
        val raw = prefs.getString(KEY_WIDGETS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<HostedAndroidWidgetInfo>(arr.length())
            for (i in 0 until arr.length()) {
                val item = HostedAndroidWidgetInfo.fromJson(arr.getJSONObject(i))
                // Keep only widgets whose provider still exists on the device
                if (getProviderInfo(item.appWidgetId) != null) {
                    list.add(item)
                }
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveHostedWidgets(widgets: List<HostedAndroidWidgetInfo>) {
        val arr = JSONArray()
        widgets.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_WIDGETS, arr.toString()).apply()
    }

    companion object {
        private const val HOST_ID = 0x56534C
        private const val KEY_WIDGETS = "hosted_widgets_v1"
    }
}

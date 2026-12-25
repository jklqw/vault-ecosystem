package ir.jklqw.vaultsync.core.launcher

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

sealed class HomeItem {
    abstract val id: String

    data class AppPin(
        override val id: String,
        val componentKey: String,
        val packageName: String,
        val activityName: String,
        val label: String,
        val userSerial: Long = 0L
    ) : HomeItem() {
        fun toLauncherEntry(): LauncherAppEntry = LauncherAppEntry(
            packageName = packageName,
            activityName = activityName,
            label = label,
            userSerial = userSerial
        )

        fun toJson(): JSONObject = JSONObject()
            .put("kind", "app")
            .put("id", id)
            .put("componentKey", componentKey)
            .put("packageName", packageName)
            .put("activityName", activityName)
            .put("label", label)
            .put("userSerial", userSerial)

        companion object {
            fun fromEntry(entry: LauncherAppEntry): AppPin = AppPin(
                id = "pin_${UUID.randomUUID().toString().take(8)}",
                componentKey = entry.componentKey,
                packageName = entry.packageName,
                activityName = entry.activityName,
                label = entry.label,
                userSerial = entry.userSerial
            )

            fun fromJson(o: JSONObject): AppPin = AppPin(
                id = o.optString("id").ifBlank { "pin_${UUID.randomUUID().toString().take(8)}" },
                componentKey = o.optString("componentKey"),
                packageName = o.optString("packageName"),
                activityName = o.optString("activityName"),
                label = o.optString("label"),
                userSerial = o.optLong("userSerial", 0L)
            )
        }
    }

    data class AppFolder(
        override val id: String,
        val title: String,
        val apps: List<AppPin>
    ) : HomeItem() {
        fun toJson(): JSONObject {
            val arr = JSONArray()
            apps.forEach { arr.put(it.toJson()) }
            return JSONObject()
                .put("kind", "folder")
                .put("id", id)
                .put("title", title)
                .put("apps", arr)
        }

        companion object {
            fun fromJson(o: JSONObject): AppFolder {
                val arr = o.optJSONArray("apps") ?: JSONArray()
                val list = ArrayList<AppPin>(arr.length())
                for (i in 0 until arr.length()) {
                    list.add(AppPin.fromJson(arr.getJSONObject(i)))
                }
                return AppFolder(
                    id = o.optString("id").ifBlank { "fld_${UUID.randomUUID().toString().take(8)}" },
                    title = o.optString("title", "Folder"),
                    apps = list
                )
            }
        }
    }

    fun toItemJson(): JSONObject = when (this) {
        is AppPin -> toJson()
        is AppFolder -> toJson()
    }

    companion object {
        fun fromJson(o: JSONObject): HomeItem? = when (o.optString("kind")) {
            "app" -> AppPin.fromJson(o)
            "folder" -> AppFolder.fromJson(o)
            else -> null
        }
    }
}

data class HomeAppPage(
    val id: String,
    val title: String,
    val items: List<HomeItem> = emptyList()
) {
    fun toJson(): JSONObject {
        val arr = JSONArray()
        items.forEach { arr.put(it.toItemJson()) }
        return JSONObject()
            .put("id", id)
            .put("title", title)
            .put("items", arr)
    }

    companion object {
        fun fromJson(o: JSONObject): HomeAppPage {
            val arr = o.optJSONArray("items") ?: JSONArray()
            val list = ArrayList<HomeItem>(arr.length())
            for (i in 0 until arr.length()) {
                HomeItem.fromJson(arr.getJSONObject(i))?.let { list.add(it) }
            }
            return HomeAppPage(
                id = o.optString("id").ifBlank { "page_${UUID.randomUUID().toString().take(8)}" },
                title = o.optString("title", "Apps"),
                items = list
            )
        }
    }
}

data class LauncherWorkspaceConfig(
    val pages: List<HomeAppPage>
) {
    fun toJsonString(): String {
        val arr = JSONArray()
        pages.forEach { arr.put(it.toJson()) }
        return JSONObject()
            .put("version", 1)
            .put("pages", arr)
            .toString()
    }

    companion object {
        fun defaultConfig(): LauncherWorkspaceConfig = LauncherWorkspaceConfig(
            pages = listOf(HomeAppPage(id = "page_apps_1", title = "Apps", items = emptyList()))
        )

        fun fromJsonString(raw: String?): LauncherWorkspaceConfig {
            if (raw.isNullOrBlank()) return defaultConfig()
            return try {
                val root = JSONObject(raw)
                val arr = root.optJSONArray("pages") ?: return defaultConfig()
                val list = ArrayList<HomeAppPage>(arr.length())
                for (i in 0 until arr.length()) {
                    list.add(HomeAppPage.fromJson(arr.getJSONObject(i)))
                }
                if (list.isEmpty()) defaultConfig() else LauncherWorkspaceConfig(list)
            } catch (_: Exception) {
                defaultConfig()
            }
        }
    }
}

/**
 * Pure Kotlin state transitions for Multi-Page Home Launcher, Pinned Apps & App Folders (JUnit testable).
 */
object HomeWorkspaceLogic {

    fun allPinnedKeys(config: LauncherWorkspaceConfig): Set<String> {
        val out = HashSet<String>()
        config.pages.forEach { page ->
            page.items.forEach { item ->
                when (item) {
                    is HomeItem.AppPin -> out.add(item.componentKey)
                    is HomeItem.AppFolder -> item.apps.forEach { out.add(it.componentKey) }
                }
            }
        }
        return out
    }

    fun addPage(config: LauncherWorkspaceConfig, title: String = "Page ${config.pages.size + 1}"): LauncherWorkspaceConfig {
        if (config.pages.size >= 6) return config
        val page = HomeAppPage(
            id = "page_${UUID.randomUUID().toString().take(8)}",
            title = title.trim().ifBlank { "Page ${config.pages.size + 1}" }
        )
        return config.copy(pages = config.pages + page)
    }

    fun removePage(config: LauncherWorkspaceConfig, pageIndex: Int): LauncherWorkspaceConfig {
        if (config.pages.size <= 1 || pageIndex !in config.pages.indices) return config
        return config.copy(pages = config.pages.filterIndexed { i, _ -> i != pageIndex })
    }

    fun pinApp(config: LauncherWorkspaceConfig, pageIndex: Int, app: LauncherAppEntry): LauncherWorkspaceConfig {
        val safeIdx = pageIndex.coerceIn(0, config.pages.lastIndex)
        val pin = HomeItem.AppPin.fromEntry(app)
        return config.copy(
            pages = config.pages.mapIndexed { idx, p ->
                if (idx == safeIdx) p.copy(items = p.items + pin) else p
            }
        )
    }

    fun removeItem(config: LauncherWorkspaceConfig, pageIndex: Int, itemId: String): LauncherWorkspaceConfig {
        if (pageIndex !in config.pages.indices) return config
        return config.copy(
            pages = config.pages.mapIndexed { idx, p ->
                if (idx == pageIndex) p.copy(items = p.items.filterNot { it.id == itemId }) else p
            }
        )
    }

    fun createFolder(
        config: LauncherWorkspaceConfig,
        pageIndex: Int,
        title: String,
        initialApp: LauncherAppEntry? = null
    ): LauncherWorkspaceConfig {
        val safeIdx = pageIndex.coerceIn(0, config.pages.lastIndex)
        val folder = HomeItem.AppFolder(
            id = "fld_${UUID.randomUUID().toString().take(8)}",
            title = title.trim().ifBlank { "Folder" },
            apps = if (initialApp != null) listOf(HomeItem.AppPin.fromEntry(initialApp)) else emptyList()
        )
        return config.copy(
            pages = config.pages.mapIndexed { idx, p ->
                if (idx == safeIdx) p.copy(items = p.items + folder) else p
            }
        )
    }

    fun addAppToFolder(
        config: LauncherWorkspaceConfig,
        pageIndex: Int,
        folderId: String,
        app: LauncherAppEntry
    ): LauncherWorkspaceConfig {
        if (pageIndex !in config.pages.indices) return config
        return config.copy(
            pages = config.pages.mapIndexed { idx, p ->
                if (idx != pageIndex) p
                else p.copy(
                    items = p.items.map { item ->
                        if (item is HomeItem.AppFolder && item.id == folderId) {
                            if (item.apps.any { it.componentKey == app.componentKey }) item
                            else item.copy(apps = item.apps + HomeItem.AppPin.fromEntry(app))
                        } else item
                    }
                )
            }
        )
    }

    fun removeAppFromFolder(
        config: LauncherWorkspaceConfig,
        pageIndex: Int,
        folderId: String,
        componentKey: String
    ): LauncherWorkspaceConfig {
        if (pageIndex !in config.pages.indices) return config
        return config.copy(
            pages = config.pages.mapIndexed { idx, p ->
                if (idx != pageIndex) p
                else p.copy(
                    items = p.items.map { item ->
                        if (item is HomeItem.AppFolder && item.id == folderId) {
                            item.copy(apps = item.apps.filterNot { it.componentKey == componentKey })
                        } else item
                    }
                )
            }
        )
    }

    fun renameFolder(
        config: LauncherWorkspaceConfig,
        pageIndex: Int,
        folderId: String,
        newTitle: String
    ): LauncherWorkspaceConfig {
        val clean = newTitle.trim()
        if (clean.isEmpty() || pageIndex !in config.pages.indices) return config
        return config.copy(
            pages = config.pages.mapIndexed { idx, p ->
                if (idx != pageIndex) p
                else p.copy(
                    items = p.items.map { item ->
                        if (item is HomeItem.AppFolder && item.id == folderId) item.copy(title = clean)
                        else item
                    }
                )
            }
        )
    }

    /**
     * Moves an existing pinned app on a page into a folder on that same page.
     */
    fun movePinIntoFolder(
        config: LauncherWorkspaceConfig,
        pageIndex: Int,
        pinId: String,
        folderId: String
    ): LauncherWorkspaceConfig {
        if (pageIndex !in config.pages.indices) return config
        val page = config.pages[pageIndex]
        val pin = page.items.filterIsInstance<HomeItem.AppPin>().firstOrNull { it.id == pinId } ?: return config
        return config.copy(
            pages = config.pages.mapIndexed { idx, p ->
                if (idx != pageIndex) p
                else {
                    val nextItems = p.items
                        .filterNot { it.id == pinId }
                        .map { item ->
                            if (item is HomeItem.AppFolder && item.id == folderId) {
                                if (item.apps.any { it.componentKey == pin.componentKey }) item
                                else item.copy(apps = item.apps + pin)
                            } else item
                        }
                    p.copy(items = nextItems)
                }
            }
        )
    }

    fun reorderItems(
        config: LauncherWorkspaceConfig,
        pageIndex: Int,
        fromItemId: String,
        toItemId: String
    ): LauncherWorkspaceConfig {
        if (fromItemId == toItemId || pageIndex !in config.pages.indices) return config
        val page = config.pages[pageIndex]
        val fromIdx = page.items.indexOfFirst { it.id == fromItemId }
        val toIdx = page.items.indexOfFirst { it.id == toItemId }
        if (fromIdx < 0 || toIdx < 0) return config
        val mutable = page.items.toMutableList()
        val moved = mutable.removeAt(fromIdx)
        mutable.add(toIdx, moved)
        return config.copy(
            pages = config.pages.mapIndexed { idx, p ->
                if (idx == pageIndex) p.copy(items = mutable) else p
            }
        )
    }

    /**
     * Merges a dragged pinned app directly onto another pinned app on the same page,
     * automatically creating a One UI App Folder containing both apps at the target slot.
     */
    fun mergePinsIntoNewFolder(
        config: LauncherWorkspaceConfig,
        pageIndex: Int,
        draggedPinId: String,
        targetPinId: String,
        folderTitle: String = "Folder"
    ): LauncherWorkspaceConfig {
        if (draggedPinId == targetPinId || pageIndex !in config.pages.indices) return config
        val page = config.pages[pageIndex]
        val dragged = page.items.filterIsInstance<HomeItem.AppPin>().firstOrNull { it.id == draggedPinId } ?: return config
        val target = page.items.filterIsInstance<HomeItem.AppPin>().firstOrNull { it.id == targetPinId } ?: return config
        val folder = HomeItem.AppFolder(
            id = "fld_${UUID.randomUUID().toString().take(8)}",
            title = folderTitle.trim().ifBlank { "Folder" },
            apps = if (dragged.componentKey == target.componentKey) listOf(target) else listOf(target, dragged)
        )
        val nextItems = page.items.mapNotNull { item ->
            when (item.id) {
                draggedPinId -> null
                targetPinId -> folder
                else -> item
            }
        }
        return config.copy(
            pages = config.pages.mapIndexed { idx, p ->
                if (idx == pageIndex) p.copy(items = nextItems) else p
            }
        )
    }

    fun renamePage(
        config: LauncherWorkspaceConfig,
        pageIndex: Int,
        newTitle: String
    ): LauncherWorkspaceConfig {
        val clean = newTitle.trim()
        if (clean.isEmpty() || pageIndex !in config.pages.indices) return config
        return config.copy(
            pages = config.pages.mapIndexed { idx, p ->
                if (idx == pageIndex) p.copy(title = clean) else p
            }
        )
    }

    fun movePage(
        config: LauncherWorkspaceConfig,
        fromIndex: Int,
        toIndex: Int
    ): LauncherWorkspaceConfig {
        if (fromIndex == toIndex || fromIndex !in config.pages.indices || toIndex !in config.pages.indices) return config
        val mutable = config.pages.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return config.copy(pages = mutable)
    }
}

package ir.jklqw.vaultsync.core.launcher

import android.content.Context

/**
 * Local-only persistence for `StableTreeMemory` (hysteresis sets + sticky slot order)
 * so the Huffman Subtree App Drawer preserves spatial muscle memory across restarts.
 */
class HuffmanTreeStabilityStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): StableTreeMemory {
        val rootKeys = prefs.getString(KEY_ROOT_HEROES, "").orEmpty()
            .split("|").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val fldKeys = prefs.getString(KEY_FOLDER_HEROES, "").orEmpty()
            .split("|").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val fldOrder = prefs.getString(KEY_FOLDER_ORDER, "").orEmpty()
            .split("|").map { it.trim() }.filter { it.isNotEmpty() }
        val appOrder = prefs.getString(KEY_APP_ORDER, "").orEmpty()
            .split("|").map { it.trim() }.filter { it.isNotEmpty() }
        return StableTreeMemory(
            promotedRootKeys = rootKeys,
            promotedFolderHeroKeys = fldKeys,
            stickyFolderOrder = fldOrder,
            stickyAppOrder = appOrder
        )
    }

    fun save(memory: StableTreeMemory) {
        prefs.edit()
            .putString(KEY_ROOT_HEROES, memory.promotedRootKeys.joinToString("|"))
            .putString(KEY_FOLDER_HEROES, memory.promotedFolderHeroKeys.joinToString("|"))
            .putString(KEY_FOLDER_ORDER, memory.stickyFolderOrder.joinToString("|"))
            .putString(KEY_APP_ORDER, memory.stickyAppOrder.take(120).joinToString("|"))
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "zk_huffman_stability_v1"
        private const val KEY_ROOT_HEROES = "root_heroes"
        private const val KEY_FOLDER_HEROES = "folder_heroes"
        private const val KEY_FOLDER_ORDER = "folder_order"
        private const val KEY_APP_ORDER = "app_order"
    }
}

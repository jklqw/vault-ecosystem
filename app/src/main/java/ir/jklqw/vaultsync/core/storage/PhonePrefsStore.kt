package ir.jklqw.vaultsync.core.storage

import android.content.Context

class PhonePrefsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "zk_phone_prefs",
        Context.MODE_PRIVATE
    )

    fun loadFavoriteIds(): Set<String> =
        prefs.getStringSet(KEY_FAVS, emptySet())?.toSet() ?: emptySet()

    fun saveFavoriteIds(ids: Set<String>) {
        prefs.edit().putStringSet(KEY_FAVS, ids).apply()
    }

    companion object {
        private const val KEY_FAVS = "favorite_contact_ids_v1"
    }
}

package ir.jklqw.vaultsync.core.storage

import android.content.Context
import org.json.JSONObject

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

    fun loadSpeedDials(): Map<String, String> {
        val raw = prefs.getString(KEY_SPEED_DIALS, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(raw)
            val map = LinkedHashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k).trim()
                if (k.length == 1 && k[0] in '2'..'9' && v.isNotEmpty()) {
                    map[k] = v
                }
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun saveSpeedDials(map: Map<String, String>) {
        val obj = JSONObject()
        map.forEach { (digit, number) ->
            if (digit.length == 1 && digit[0] in '2'..'9' && number.isNotBlank()) {
                obj.put(digit, number.trim())
            }
        }
        prefs.edit().putString(KEY_SPEED_DIALS, obj.toString()).apply()
    }

    companion object {
        private const val KEY_FAVS = "favorite_contact_ids_v1"
        private const val KEY_SPEED_DIALS = "speed_dial_map_v1"
    }
}

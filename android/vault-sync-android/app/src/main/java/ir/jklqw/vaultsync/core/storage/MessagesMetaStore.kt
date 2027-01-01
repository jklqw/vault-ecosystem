package ir.jklqw.vaultsync.core.storage

import android.content.Context
import ir.jklqw.vaultsync.core.model.MessagesMetaState

class MessagesMetaStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "zk_messages_meta",
        Context.MODE_PRIVATE
    )

    fun load(): MessagesMetaState =
        MessagesMetaState.fromJsonString(prefs.getString(KEY_META, null))

    fun save(state: MessagesMetaState) {
        prefs.edit().putString(KEY_META, state.toJsonString()).apply()
    }

    companion object {
        private const val KEY_META = "messages_meta_v1"
    }
}

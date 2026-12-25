package ir.jklqw.vaultsync.core.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import ir.jklqw.vaultsync.core.model.EncryptedEnvelope
import org.json.JSONObject

/**
 * Pure Android SQLite storage holding ONLY `EncryptedEnvelope` ciphertext rows and vault metadata.
 * No plaintext events, SMS, contacts, notes, or photos are ever written to SQLite.
 */
class EncryptedVaultDb(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE envelopes (
                id TEXT NOT NULL,
                namespace TEXT NOT NULL,
                updated_at TEXT NOT NULL,
                envelope_json TEXT NOT NULL,
                PRIMARY KEY (namespace, id)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_env_ns_updated ON envelopes(namespace, updated_at)")

        db.execSQL(
            """
            CREATE TABLE vault_meta (
                meta_key TEXT PRIMARY KEY,
                meta_value TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Forward-compatible schema migrations go here
    }

    fun getMeta(key: String): String? {
        readableDatabase.query(
            "vault_meta",
            arrayOf("meta_value"),
            "meta_key = ?",
            arrayOf(key),
            null,
            null,
            null
        ).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    fun setMeta(key: String, value: String) {
        val cv = ContentValues().apply {
            put("meta_key", key)
            put("meta_value", value)
        }
        writableDatabase.insertWithOnConflict("vault_meta", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun putEnvelope(envelope: EncryptedEnvelope) {
        val cv = ContentValues().apply {
            put("id", envelope.id)
            put("namespace", envelope.namespace)
            put("updated_at", envelope.updatedAt)
            put("envelope_json", envelope.toJson().toString())
        }
        writableDatabase.insertWithOnConflict("envelopes", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getEnvelope(namespace: String, id: String): EncryptedEnvelope? {
        readableDatabase.query(
            "envelopes",
            arrayOf("envelope_json"),
            "namespace = ? AND id = ?",
            arrayOf(namespace, id),
            null,
            null,
            null
        ).use { c ->
            return if (c.moveToFirst()) {
                EncryptedEnvelope.fromJson(JSONObject(c.getString(0)))
            } else {
                null
            }
        }
    }

    fun getEnvelopesByNamespace(namespace: String): List<EncryptedEnvelope> {
        val out = ArrayList<EncryptedEnvelope>()
        readableDatabase.query(
            "envelopes",
            arrayOf("envelope_json"),
            "namespace = ?",
            arrayOf(namespace),
            null,
            null,
            "updated_at DESC"
        ).use { c ->
            while (c.moveToNext()) {
                out.add(EncryptedEnvelope.fromJson(JSONObject(c.getString(0))))
            }
        }
        return out
    }

    fun getAllEnvelopes(): List<EncryptedEnvelope> {
        val out = ArrayList<EncryptedEnvelope>()
        readableDatabase.query(
            "envelopes",
            arrayOf("envelope_json"),
            null,
            null,
            null,
            null,
            "updated_at DESC"
        ).use { c ->
            while (c.moveToNext()) {
                out.add(EncryptedEnvelope.fromJson(JSONObject(c.getString(0))))
            }
        }
        return out
    }

    fun countByNamespace(): Map<String, Int> {
        val counts = HashMap<String, Int>()
        readableDatabase.rawQuery(
            "SELECT namespace, COUNT(*) FROM envelopes GROUP BY namespace",
            null
        ).use { c ->
            while (c.moveToNext()) {
                counts[c.getString(0)] = c.getInt(1)
            }
        }
        return counts
    }

    fun clearAll() {
        writableDatabase.delete("envelopes", null, null)
        writableDatabase.delete("vault_meta", null, null)
    }

    companion object {
        private const val DB_NAME = "zk_unified_vault.db"
        private const val DB_VERSION = 1
    }
}

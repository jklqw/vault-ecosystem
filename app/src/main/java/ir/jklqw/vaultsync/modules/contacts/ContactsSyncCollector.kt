package ir.jklqw.vaultsync.modules.contacts

import android.content.Context
import android.provider.ContactsContract
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.model.ContactVaultEntry
import ir.jklqw.vaultsync.core.model.SyncModule
import ir.jklqw.vaultsync.core.model.toStringList
import ir.jklqw.vaultsync.core.storage.EncryptedVaultDb
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/**
 * Reads phone contacts (names, phone numbers, emails) from ContactsContract
 * and encrypts every contact record under `ecosystem:contacts:data:v1`.
 */
class ContactsSyncCollector(
    private val context: Context,
    private val crypto: ZeroKnowledgeCrypto,
    private val db: EncryptedVaultDb
) {
    fun collectAndEncrypt(deviceId: String, maxItems: Int = 500): Int {
        var count = 0
        val resolver = context.contentResolver

        resolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(
                ContactsContract.Contacts._ID,
                ContactsContract.Contacts.DISPLAY_NAME_PRIMARY
            ),
            null,
            null,
            "${ContactsContract.Contacts.DISPLAY_NAME_PRIMARY} ASC"
        )?.use { c ->
            val idCol = c.getColumnIndexOrThrow(ContactsContract.Contacts._ID)
            val nameCol = c.getColumnIndexOrThrow(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY)

            while (c.moveToNext() && count < maxItems) {
                val contactId = c.getString(idCol)
                val name = c.getString(nameCol)?.trim().orEmpty()
                if (name.isEmpty()) continue

                val phones = JSONArray()
                resolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                    "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
                    arrayOf(contactId),
                    null
                )?.use { pc ->
                    val numCol = pc.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    while (pc.moveToNext()) {
                        pc.getString(numCol)?.trim()?.takeIf { it.isNotEmpty() }?.let { phones.put(it) }
                    }
                }

                val emails = JSONArray()
                resolver.query(
                    ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
                    "${ContactsContract.CommonDataKinds.Email.CONTACT_ID} = ?",
                    arrayOf(contactId),
                    null
                )?.use { ec ->
                    val emCol = ec.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Email.ADDRESS)
                    while (ec.moveToNext()) {
                        ec.getString(emCol)?.trim()?.takeIf { it.isNotEmpty() }?.let { emails.put(it) }
                    }
                }

                val recordId = "contact_$contactId"
                val now = Instant.now().toString()
                val payload = JSONObject()
                    .put("id", recordId)
                    .put("kind", "contact")
                    .put("displayName", name)
                    .put("phones", phones)
                    .put("emails", emails)
                    .put("createdAt", now)
                    .put("updatedAt", now)
                    .put("deletedAt", JSONObject.NULL)
                    .put("rev", 1)
                    .put("deviceId", deviceId)

                val env = crypto.encryptJsonEnvelope(
                    domain = SyncModule.CONTACTS.domain,
                    namespace = SyncModule.CONTACTS.namespace,
                    id = recordId,
                    payload = payload,
                    updatedAt = now
                )
                db.putEnvelope(env)
                count += 1
            }
        }
        return count
    }


    fun addLocalContact(
        displayName: String,
        phone: String,
        email: String = "",
        deviceId: String
    ): ContactVaultEntry {
        val cleanName = displayName.trim().ifBlank { phone.trim() }
        val cleanPhone = phone.trim()
        val cleanEmail = email.trim()
        val recordId = "contact_local_${UUID.randomUUID().toString().take(10)}"
        val now = Instant.now().toString()
        val phones = JSONArray().apply { if (cleanPhone.isNotEmpty()) put(cleanPhone) }
        val emails = JSONArray().apply { if (cleanEmail.isNotEmpty()) put(cleanEmail) }
        val payload = JSONObject()
            .put("id", recordId)
            .put("kind", "contact")
            .put("displayName", cleanName)
            .put("phones", phones)
            .put("emails", emails)
            .put("createdAt", now)
            .put("updatedAt", now)
            .put("deletedAt", JSONObject.NULL)
            .put("rev", 1)
            .put("deviceId", deviceId)

        val env = crypto.encryptJsonEnvelope(
            domain = SyncModule.CONTACTS.domain,
            namespace = SyncModule.CONTACTS.namespace,
            id = recordId,
            payload = payload,
            updatedAt = now
        )
        db.putEnvelope(env)
        return ContactVaultEntry(
            id = recordId,
            displayName = cleanName,
            phones = if (cleanPhone.isNotEmpty()) listOf(cleanPhone) else emptyList(),
            emails = if (cleanEmail.isNotEmpty()) listOf(cleanEmail) else emptyList(),
            updatedAt = now
        )
    }

    fun listEncryptedContacts(): List<ContactVaultEntry> {
        if (!crypto.isUnlocked) return emptyList()
        return db.getEnvelopesByNamespace(SyncModule.CONTACTS.namespace).mapNotNull { env ->
            try {
                val o = crypto.decryptJsonEnvelope(SyncModule.CONTACTS.domain, env)
                if (!o.isNull("deletedAt") && o.optString("deletedAt").isNotEmpty()) return@mapNotNull null
                ContactVaultEntry(
                    id = o.getString("id"),
                    displayName = o.optString("displayName"),
                    phones = o.optJSONArray("phones")?.toStringList() ?: emptyList(),
                    emails = o.optJSONArray("emails")?.toStringList() ?: emptyList(),
                    updatedAt = o.optString("updatedAt")
                )
            } catch (_: Exception) {
                null
            }
        }.sortedBy { it.displayName.lowercase() }
    }
}

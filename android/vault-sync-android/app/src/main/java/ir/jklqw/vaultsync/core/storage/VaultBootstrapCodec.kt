package ir.jklqw.vaultsync.core.storage

import ir.jklqw.vaultsync.core.crypto.VaultCryptoEngine
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.model.EncryptedEnvelope
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * Exports & imports the exact `.zkcal.json` / `.zkvault.json` encrypted vault backup bundle
 * shared with `calendar-vault` (Web) so Android and Web can initialize with the EXACT same
 * `vaultId`, `saltBase64`, `kdf`, and `verifier`.
 */
object VaultBootstrapCodec {

    fun exportEncryptedBundle(
        vaultId: String,
        saltBase64: String,
        kdfAlgorithm: String,
        kdfIterations: Int?,
        verifier: EncryptedEnvelope,
        envelopes: List<EncryptedEnvelope>
    ): String {
        val envArr = JSONArray()
        envelopes.forEach { envArr.put(it.toJson()) }
        val kdfObj = JSONObject().put("algorithm", kdfAlgorithm)
        if (kdfIterations != null) kdfObj.put("iterations", kdfIterations)

        val root = JSONObject()
            .put("format", "zk-calendar-vault-backup")
            .put("version", 1)
            .put("exportedAt", Instant.now().toString())
            .put("vaultId", vaultId)
            .put("saltBase64", saltBase64)
            .put("kdf", kdfObj)
            .put("verifier", verifier.toJson())
            .put("envelopes", envArr)

        return root.toString(2)
    }

    data class ImportedBundle(
        val vaultId: String,
        val saltBase64: String,
        val verifier: EncryptedEnvelope,
        val envelopes: List<EncryptedEnvelope>
    )

    fun parseAndVerifyBundle(
        jsonText: String,
        passphrase: String,
        crypto: VaultCryptoEngine
    ): ImportedBundle {
        val root = JSONObject(jsonText)
        val format = root.optString("format", "")
        if (format != "zk-calendar-vault-backup" || root.optInt("version", 0) != 1) {
            throw IllegalArgumentException("فرمت فایل پشتیبان یا bootstrap معتبر نیست.")
        }

        val vaultId = root.getString("vaultId")
        val saltBase64 = root.getString("saltBase64")
        val verifier = EncryptedEnvelope.fromJson(root.getJSONObject("verifier"))

        val testEngine = crypto.createNewInstance()
        testEngine.unlockWithPassphrase(passphrase, ZeroKnowledgeCrypto.fromBase64(saltBase64))
        testEngine.verifyPassphraseEnvelope(verifier)
        testEngine.lock()

        val arr = root.optJSONArray("envelopes") ?: JSONArray()
        val envs = ArrayList<EncryptedEnvelope>(arr.length())
        for (i in 0 until arr.length()) {
            envs.add(EncryptedEnvelope.fromJson(arr.getJSONObject(i)))
        }
        return ImportedBundle(vaultId, saltBase64, verifier, envs)
    }
}

package ir.jklqw.vaultsync.core.crypto

import android.util.Base64
import ir.jklqw.vaultsync.core.model.EncryptedEnvelope
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Domain separation identifiers (HKDF info).
 * Calendar, Drive, Verifier, and Memoir Bridge strings match `calendar-vault/src/core/crypto/engine.ts`
 * byte-for-byte so Web and Android share the exact same encrypted Drive vault.
 */
enum class KeyDomain(val info: String) {
    VAULT_VERIFIER("ecosystem:vault:verifier:v1"),
    CALENDAR("ecosystem:calendar:data:v1"),
    DRIVE_SYNC("ecosystem:drive:sync:v1"),
    MEMOIR_BRIDGE("ecosystem:memoir:bridge:v1"),
    GALLERY("ecosystem:gallery:data:v1"),
    CONTACTS("ecosystem:contacts:data:v1"),
    SMS("ecosystem:sms:data:v1"),
    CALLS("ecosystem:calls:data:v1"),
    BOOKMARKS("ecosystem:bookmarks:data:v1"),
    SYNCBOARD("ecosystem:syncboard:data:v1"),
    AI_CHAT("ecosystem:ai-chat:data:v1"),
}

interface MasterKdfProvider {
    val algorithm: String
    val iterations: Int?
    fun deriveMasterKeyBytes(passphrase: String, salt: ByteArray): ByteArray
}

/**
 * Native Android JCA PBKDF2-HMAC-SHA256 (600,000 iterations), zero external dependencies.
 * Matches `WebCryptoPbkdf2Provider` in `calendar-vault`.
 * Can be swapped with an Argon2id provider to match MEMOIR if configured.
 */
object Pbkdf2Sha256KdfProvider : MasterKdfProvider {
    override val algorithm: String = "PBKDF2-SHA256"
    override val iterations: Int = 600_000

    override fun deriveMasterKeyBytes(passphrase: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}

/**
 * Pure Kotlin Zero-Knowledge cryptographic engine:
 * - RFC 5869 HKDF-SHA256 (identical to Web Crypto API HKDF)
 * - AES-256-GCM with 96-bit random IV and AAD = "v1|<namespace>|<id>"
 * - HMAC-SHA256 blinded filenames so Drive never observes UUIDs or record types
 * - Volatile RAM-only key material wiped explicitly on lock()
 */
class ZeroKnowledgeCrypto(
    override val kdf: MasterKdfProvider = Pbkdf2Sha256KdfProvider
) : VaultCryptoEngine {
    private val secureRandom = SecureRandom()
    private val hkdfSalt = "jklqw-zero-knowledge-ecosystem-v1".toByteArray(StandardCharsets.UTF_8)
    private val blindIdInfo = "ecosystem:drive:blind-id:v1".toByteArray(StandardCharsets.UTF_8)

    @Volatile
    private var prkRoot: ByteArray? = null

    private val domainKeyCache = HashMap<KeyDomain, ByteArray>()
    private var blindIdKeyBytes: ByteArray? = null

    override val isUnlocked: Boolean
        get() = prkRoot != null

    @Synchronized
    override fun unlockWithPassphrase(passphrase: String, salt: ByteArray) {
        val masterBytes = kdf.deriveMasterKeyBytes(passphrase, salt)
        try {
            unlockWithRawMasterKey(masterBytes)
        } finally {
            masterBytes.fill(0)
        }
    }

    @Synchronized
    override fun unlockWithRawMasterKey(masterBytes: ByteArray) {
        require(masterBytes.size == 32) { "Master key must be exactly 32 bytes (256-bit)." }
        clearKeyMaterialLocked()
        prkRoot = hkdfExtract(hkdfSalt, masterBytes)
    }

    @Synchronized
    override fun lock() {
        clearKeyMaterialLocked()
    }

    private fun clearKeyMaterialLocked() {
        prkRoot?.fill(0)
        prkRoot = null
        domainKeyCache.values.forEach { it.fill(0) }
        domainKeyCache.clear()
        blindIdKeyBytes?.fill(0)
        blindIdKeyBytes = null
    }

    @Synchronized
    override fun getActiveDomains(): List<String> = domainKeyCache.keys.map { it.info }

    @Synchronized
    private fun getDomainKeyBytes(domain: KeyDomain): ByteArray {
        val root = prkRoot ?: throw IllegalStateException("Vault is locked.")
        return domainKeyCache.getOrPut(domain) {
            hkdfExpand(root, domain.info.toByteArray(StandardCharsets.UTF_8), 32)
        }
    }

    @Synchronized
    private fun getBlindIdKey(): ByteArray {
        val root = prkRoot ?: throw IllegalStateException("Vault is locked.")
        return blindIdKeyBytes ?: hkdfExpand(root, blindIdInfo, 32).also {
            blindIdKeyBytes = it
        }
    }

    override fun randomBytes(length: Int): ByteArray {
        val buf = ByteArray(length)
        secureRandom.nextBytes(buf)
        return buf
    }

    /**
     * Generates deterministic blinded Drive blob path: "<prefix>/rec_<32-hex>.enc"
     * For calendar (`prefix = "cal"`), matches `calendar-vault` byte-for-byte.
     */
    override fun deriveBlindBlobId(prefix: String, recordId: String): String {
        val key = getBlindIdKey()
        val mac = hmacSha256(key, "record:$recordId".toByteArray(StandardCharsets.UTF_8))
        val hex32 = toHex(mac).take(32)
        return "$prefix/rec_$hex32.enc"
    }

    override fun createVerifierEnvelope(vaultId: String): EncryptedEnvelope {
        val payload = JSONObject()
            .put("magic", "ZK_CALENDAR_OK")
            .put("vaultId", vaultId)
        return encryptJsonEnvelope(
            domain = KeyDomain.VAULT_VERIFIER,
            namespace = "verifier",
            id = "vault-verifier",
            payload = payload,
            updatedAt = Instant.now().toString()
        )
    }

    override fun verifyPassphraseEnvelope(envelope: EncryptedEnvelope): String {
        val payload = decryptJsonEnvelope(KeyDomain.VAULT_VERIFIER, envelope)
        val magic = payload.optString("magic", "")
        if (magic != "ZK_CALENDAR_OK") {
            throw SecurityException("Invalid vault verifier payload.")
        }
        return payload.getString("vaultId")
    }

    override fun encryptJsonEnvelope(
        domain: KeyDomain,
        namespace: String,
        id: String,
        payload: JSONObject,
        updatedAt: String
    ): EncryptedEnvelope {
        val plaintext = payload.toString().toByteArray(StandardCharsets.UTF_8)
        return encryptBytesEnvelope(domain, namespace, id, plaintext, updatedAt)
    }

    override fun decryptJsonEnvelope(
        domain: KeyDomain,
        envelope: EncryptedEnvelope
    ): JSONObject {
        val plain = decryptBytesEnvelope(domain, envelope)
        return JSONObject(String(plain, StandardCharsets.UTF_8))
    }

    override fun encryptBytesEnvelope(
        domain: KeyDomain,
        namespace: String,
        id: String,
        plaintext: ByteArray,
        updatedAt: String
    ): EncryptedEnvelope {
        val keyBytes = getDomainKeyBytes(domain)
        val iv = randomBytes(12)
        val aad = buildAad(1, namespace, id)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)

        val ctHash = toHex(sha256(ciphertext))
        return EncryptedEnvelope(
            v = 1,
            id = id,
            namespace = namespace,
            iv = toBase64(iv),
            ciphertext = toBase64(ciphertext),
            updatedAt = updatedAt,
            dataType = namespace,
            ciphertextSha256 = ctHash
        )
    }

    override fun decryptBytesEnvelope(
        domain: KeyDomain,
        envelope: EncryptedEnvelope
    ): ByteArray {
        require(envelope.v == 1) { "Unsupported envelope version: ${envelope.v}" }
        val keyBytes = getDomainKeyBytes(domain)
        val iv = fromBase64(envelope.iv)
        val ciphertext = fromBase64(envelope.ciphertext)
        if (envelope.ciphertextSha256.isNotBlank()) {
            val actualHash = toHex(sha256(ciphertext))
            if (!actualHash.equals(envelope.ciphertextSha256, ignoreCase = true)) {
                throw SecurityException("CORRUPT_ENVELOPE: Ciphertext SHA-256 mismatch.")
            }
        }
        val aad = buildAad(envelope.v, envelope.namespace, envelope.id)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }

    /**
     * Encrypts an SMS text payload using a shared passphrase/key for end-to-end encrypted SMS transport:
     * Wire format: "[ZK1:<base64(iv12 || ciphertext || tag16)>]"
     */
    override fun encryptSmsWirePayload(peerSharedSecret: String, message: String): String {
        val key = sha256("zk-sms-v1:$peerSharedSecret".toByteArray(StandardCharsets.UTF_8))
        val iv = randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD("ZK1_SMS".toByteArray(StandardCharsets.UTF_8))
        val ct = cipher.doFinal(message.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(iv.size + ct.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ct, 0, combined, iv.size, ct.size)
        return "[ZK1:${toBase64(combined)}]"
    }

    override fun decryptSmsWirePayload(peerSharedSecret: String, wireBody: String): String? {
        if (!wireBody.startsWith("[ZK1:") || !wireBody.endsWith("]")) return null
        val b64 = wireBody.substring(5, wireBody.length - 1)
        return try {
            val combined = fromBase64(b64)
            if (combined.size <= 28) return null
            val iv = combined.copyOfRange(0, 12)
            val ct = combined.copyOfRange(12, combined.size)
            val key = sha256("zk-sms-v1:$peerSharedSecret".toByteArray(StandardCharsets.UTF_8))
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD("ZK1_SMS".toByteArray(StandardCharsets.UTF_8))
            String(cipher.doFinal(ct), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    override fun createNewInstance(): VaultCryptoEngine = ZeroKnowledgeCrypto(kdf)

    private fun buildAad(version: Int, namespace: String, id: String): ByteArray =
        "v$version|$namespace|$id".toByteArray(StandardCharsets.UTF_8)

    companion object {
        fun hkdfExtract(salt: ByteArray, ikm: ByteArray): ByteArray {
            val actualSalt = if (salt.isEmpty()) ByteArray(32) else salt
            return hmacSha256(actualSalt, ikm)
        }

        fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
            val n = (length + 31) / 32
            require(n <= 255) { "HKDF length too large" }
            val out = ByteArray(length)
            var t = ByteArray(0)
            var offset = 0
            for (i in 1..n) {
                val input = ByteArray(t.size + info.size + 1)
                System.arraycopy(t, 0, input, 0, t.size)
                System.arraycopy(info, 0, input, t.size, info.size)
                input[input.size - 1] = i.toByte()
                t = hmacSha256(prk, input)
                val copyLen = minOf(t.size, length - offset)
                System.arraycopy(t, 0, out, offset, copyLen)
                offset += copyLen
            }
            return out
        }

        fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key, "HmacSHA256"))
            return mac.doFinal(data)
        }

        fun sha256(data: ByteArray): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(data)

        fun toBase64(bytes: ByteArray): String =
            Base64.encodeToString(bytes, Base64.NO_WRAP)

        fun fromBase64(b64: String): ByteArray =
            Base64.decode(b64, Base64.NO_WRAP)

        fun toHex(bytes: ByteArray): String =
            bytes.joinToString("") { "%02x".format(it) }
    }
}

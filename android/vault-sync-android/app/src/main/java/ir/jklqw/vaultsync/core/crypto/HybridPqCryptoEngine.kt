package ir.jklqw.vaultsync.core.crypto

import ir.jklqw.vaultsync.core.model.EncryptedEnvelope
import org.bouncycastle.crypto.digests.SHA3Digest
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.modes.GCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bouncycastle.pqc.crypto.mldsa.MLDSAKeyGenerationParameters
import org.bouncycastle.pqc.crypto.mldsa.MLDSAKeyPairGenerator
import org.bouncycastle.pqc.crypto.mldsa.MLDSAParameters
import org.bouncycastle.pqc.crypto.mldsa.MLDSAPrivateKeyParameters
import org.bouncycastle.pqc.crypto.mldsa.MLDSAPublicKeyParameters
import org.bouncycastle.pqc.crypto.mldsa.MLDSASigner
import org.bouncycastle.pqc.crypto.mlkem.MLKEMExtractor
import org.bouncycastle.pqc.crypto.mlkem.MLKEMGenerator
import org.bouncycastle.pqc.crypto.mlkem.MLKEMKeyGenerationParameters
import org.bouncycastle.pqc.crypto.mlkem.MLKEMKeyPairGenerator
import org.bouncycastle.pqc.crypto.mlkem.MLKEMParameters
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPrivateKeyParameters
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPublicKeyParameters
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64

/**
 * Argon2id master KDF provider using BouncyCastle lightweight API directly
 * (no Android JCA provider collisions, works on minSdk 26 and host JVM unit tests).
 */
object Argon2idKdfProvider : MasterKdfProvider {
    override val algorithm: String = "ARGON2ID"
    override val iterations: Int = HybridPqCryptoEngine.ARGON2ID_TIME_COST

    override fun deriveMasterKeyBytes(passphrase: String, salt: ByteArray): ByteArray =
        HybridPqCryptoEngine.deriveArgon2idMaster(passphrase, salt)
}

/**
 * Normative `ECOSYSTEM_PQC_SPEC.md` v2.0.0 Hybrid Post-Quantum Crypto Engine:
 * - Master KDF: Argon2id (65536 KiB, t=3, p=1, 32B out, 32B salt)
 * - Hybrid KEM: ML-KEM-1024 (FIPS 203) + X25519 (RFC 7748) + HKDF-SHA3-256 combiner
 * - Hybrid Sig: ML-DSA-87 (FIPS 204) + Ed25519 (RFC 8032), PQCV v1 4700B wire format
 * - Envelope v2: Mode A (`ML-KEM-1024+X25519+AES-256-GCM`) & Mode B (`PQC-EPOCH-AES-256-GCM`)
 * - Strict Base64URL without padding (`java.util.Base64.getUrlEncoder().withoutPadding()`)
 * - Dual-read fallback for legacy v1 envelopes via [ZeroKnowledgeCrypto]
 * - Uses BouncyCastle lightweight API exclusively (safe on minSdk 26 & host JVM tests)
 */
class HybridPqCryptoEngine(
    override val kdf: MasterKdfProvider = Argon2idKdfProvider,
    private val legacyFallback: ZeroKnowledgeCrypto = ZeroKnowledgeCrypto(Pbkdf2Sha256KdfProvider)
) : VaultCryptoEngine {

    private val secureRandom = SecureRandom()

    @Volatile
    private var vaultId: String? = null

    @Volatile
    private var dekRoot: ByteArray? = null

    @Volatile
    private var blindIdKey: ByteArray? = null

    @Volatile
    private var encKeyPair: HybridEncKeyPair? = null

    @Volatile
    private var signKeyPair: HybridSignKeyPair? = null

    private val epochKeys = HashMap<String, ByteArray>()

    @Volatile
    private var activeEpochId: String = DEFAULT_EPOCH_ID

    override val isUnlocked: Boolean
        get() = dekRoot != null

    val currentEncPublicKey: HybridEncPublicKey?
        get() = encKeyPair?.pub

    val currentSignPublicKey: HybridSignPublicKey?
        get() = signKeyPair?.pub

    val currentVaultId: String?
        get() = vaultId

    val currentActiveEpochId: String
        get() = activeEpochId

    @Synchronized
    override fun unlockWithPassphrase(passphrase: String, salt: ByteArray) {
        val master = kdf.deriveMasterKeyBytes(passphrase, salt)
        try {
            // When unlocked purely with passphrase+salt (no remote bootstrap bundle yet),
            // derive deterministic DEK_root & portable PQC seeds from the Argon2id master
            // so local-first vault init/unlock works seamlessly without breaking v1 callers.
            val derivedDek = hkdfSha3_256(master, salt, INFO_LOCAL_DEK_ROOT.toByteArray(StandardCharsets.UTF_8), 32)
            unlockWithRawMasterKey(derivedDek)
            // Keep legacy v1 key ready for dual-read of old PBKDF2/v1 records.
            legacyFallback.unlockWithPassphrase(passphrase, salt)
        } finally {
            master.fill(0)
        }
    }

    @Synchronized
    override fun unlockWithRawMasterKey(masterBytes: ByteArray) {
        require(masterBytes.size == 32) { "DEK_root must be exactly 32 bytes." }
        clearKeyMaterialLocked()
        val dekCopy = masterBytes.copyOf()
        dekRoot = dekCopy
        blindIdKey = deriveBlindIdKey(dekCopy)

        val saltV2 = ECOSYSTEM_HKDF_SALT_V2.toByteArray(StandardCharsets.UTF_8)
        val xPriv = hkdfSha3_256(dekCopy, saltV2, "jklqw:zk:v2:local-enc-x25519".toByteArray(StandardCharsets.UTF_8), 32)
        val mlKemSeed = hkdfSha3_256(dekCopy, saltV2, "jklqw:zk:v2:local-enc-mlkem1024".toByteArray(StandardCharsets.UTF_8), 64)
        val edPriv = hkdfSha3_256(dekCopy, saltV2, "jklqw:zk:v2:local-sign-ed25519".toByteArray(StandardCharsets.UTF_8), 32)
        val mlDsaSeed = hkdfSha3_256(dekCopy, saltV2, "jklqw:zk:v2:local-sign-mldsa87".toByteArray(StandardCharsets.UTF_8), 32)
        encKeyPair = encKeypairFromSeeds(xPriv, mlKemSeed)
        signKeyPair = signKeypairFromSeeds(edPriv, mlDsaSeed)
        xPriv.fill(0); mlKemSeed.fill(0); edPriv.fill(0); mlDsaSeed.fill(0)

        val defaultEpoch = hkdfSha3_256(dekCopy, saltV2, "jklqw:zk:v2:local-default-epoch".toByteArray(StandardCharsets.UTF_8), 32)
        epochKeys[DEFAULT_EPOCH_ID] = defaultEpoch
        activeEpochId = DEFAULT_EPOCH_ID
        legacyFallback.unlockWithRawMasterKey(dekCopy)
    }

    @Synchronized
    fun unlockWithBootstrapKeys(
        vaultId: String,
        dekRootBytes: ByteArray,
        encPair: HybridEncKeyPair,
        signPair: HybridSignKeyPair
    ) {
        clearKeyMaterialLocked()
        require(dekRootBytes.size == 32) { "DEK_root must be 32 bytes." }
        this.vaultId = vaultId
        val copy = dekRootBytes.copyOf()
        dekRoot = copy
        blindIdKey = deriveBlindIdKey(copy)
        encKeyPair = encPair
        signKeyPair = signPair
        val defaultEpoch = hkdfSha3_256(
            copy,
            ECOSYSTEM_HKDF_SALT_V2.toByteArray(StandardCharsets.UTF_8),
            "jklqw:zk:v2:local-default-epoch".toByteArray(StandardCharsets.UTF_8),
            32
        )
        epochKeys[DEFAULT_EPOCH_ID] = defaultEpoch
        activeEpochId = DEFAULT_EPOCH_ID
    }

    @Synchronized
    fun unlockWithBootstrapPassphrase(passphrase: String, bootstrapJson: JSONObject) {
        val vId = bootstrapJson.getString("vaultId")
        val kdfObj = bootstrapJson.getJSONObject("kdf")
        val kdfSalt = b64urlDecode(kdfObj.getString("salt"))
        val mem = kdfObj.optInt("memoryKiB", ARGON2ID_MEMORY_KIB)
        val iters = kdfObj.optInt("iterations", ARGON2ID_TIME_COST)
        val par = kdfObj.optInt("parallelism", ARGON2ID_PARALLELISM)
        val hashLen = kdfObj.optInt("hashLen", ARGON2ID_HASH_LEN)
        val master = deriveArgon2idMaster(passphrase, kdfSalt, mem, iters, par, hashLen)
        val kek = derivePassphraseKek(master, kdfSalt)
        master.fill(0)
        try {
            val dek = aesGcmDecrypt(
                kek,
                b64urlDecode(bootstrapJson.getString("wrappedDekNonce")),
                b64urlDecode(bootstrapJson.getString("wrappedDek")),
                "jklqw:zk:v2|dek-wrap|$vId".toByteArray(StandardCharsets.UTF_8)
            )
            finishBootstrapUnlock(vId, dek, bootstrapJson)
        } finally {
            kek.fill(0)
        }
    }

    @Synchronized
    fun unlockWithBootstrapRecoveryKey(recoveryKeyFormatted: String, bootstrapJson: JSONObject) {
        val vId = bootstrapJson.getString("vaultId")
        val recObj = bootstrapJson.getJSONObject("recovery")
        val rawRec = decodeRecoveryKey(recoveryKeyFormatted)
        val recKek = deriveRecoveryKek(rawRec, b64urlDecode(recObj.getString("salt")))
        rawRec.fill(0)
        try {
            val dek = aesGcmDecrypt(
                recKek,
                b64urlDecode(recObj.getString("nonce")),
                b64urlDecode(recObj.getString("wrappedDek")),
                "jklqw:zk:v2|recovery-wrap|$vId".toByteArray(StandardCharsets.UTF_8)
            )
            finishBootstrapUnlock(vId, dek, bootstrapJson)
        } finally {
            recKek.fill(0)
        }
    }

    private fun finishBootstrapUnlock(vId: String, dek: ByteArray, bootstrapJson: JSONObject) {
        val kbBytes = aesGcmDecrypt(
            dek,
            b64urlDecode(bootstrapJson.getString("wrappedKeyBundleNonce")),
            b64urlDecode(bootstrapJson.getString("wrappedKeyBundle")),
            "jklqw:zk:v2|keybundle|$vId".toByteArray(StandardCharsets.UTF_8)
        )
        val kb = JSONObject(String(kbBytes, StandardCharsets.UTF_8))
        val encPrivObj = kb.getJSONObject("encPriv")
        val signPrivObj = kb.getJSONObject("signPriv")
        val encPair = encKeypairFromSeeds(
            b64urlDecode(encPrivObj.getString("x25519")),
            b64urlDecode(encPrivObj.getString("mlKem1024Seed"))
        )
        val signPair = signKeypairFromSeeds(
            b64urlDecode(signPrivObj.getString("ed25519")),
            b64urlDecode(signPrivObj.getString("mlDsa87Seed"))
        )
        val pubKeys = bootstrapJson.getJSONObject("publicKeys")
        require(encPair.pub.kid == pubKeys.getString("encKid")) { "Encryption KID mismatch." }
        require(signPair.pub.kid == pubKeys.getString("signKid")) { "Signing KID mismatch." }
        unlockWithBootstrapKeys(vId, dek, encPair, signPair)
    }

    /** Creates a new v2 bootstrap JSON matching `ECOSYSTEM_PQC_SPEC.md` §10.1 and Drive Phase 2. */
    @Synchronized
    fun createBootstrapJson(
        vaultId: String,
        passphrase: String,
        argon2MemKiB: Int = ARGON2ID_MEMORY_KIB,
        argon2Iters: Int = ARGON2ID_TIME_COST,
        argon2Par: Int = ARGON2ID_PARALLELISM
    ): Pair<JSONObject, String> {
        val kdfSalt = randomBytes(ARGON2ID_SALT_LEN)
        val recSalt = randomBytes(32)
        val recRaw = randomBytes(32)
        val recFormatted = encodeRecoveryKey(recRaw)
        val recFp = recoveryKeyFingerprint(recRaw)
        val newDek = randomBytes(32)
        val encPair = generateEncryptionKeypair()
        val signPair = generateSigningKeypair()

        val master = deriveArgon2idMaster(passphrase, kdfSalt, argon2MemKiB, argon2Iters, argon2Par, 32)
        val pwKek = derivePassphraseKek(master, kdfSalt)
        master.fill(0)
        val recKek = deriveRecoveryKek(recRaw, recSalt)
        recRaw.fill(0)

        val wDekNonce = randomBytes(12)
        val wDek = aesGcmEncrypt(pwKek, wDekNonce, newDek, "jklqw:zk:v2|dek-wrap|$vaultId".toByteArray(StandardCharsets.UTF_8))
        pwKek.fill(0)

        val rDekNonce = randomBytes(12)
        val rDek = aesGcmEncrypt(recKek, rDekNonce, newDek, "jklqw:zk:v2|recovery-wrap|$vaultId".toByteArray(StandardCharsets.UTF_8))
        recKek.fill(0)

        val keyBundle = JSONObject()
            .put("v", 2)
            .put("encAlg", "ML-KEM-1024+X25519")
            .put("signAlg", "ML-DSA-87+Ed25519")
            .put("encKid", encPair.pub.kid)
            .put("signKid", signPair.pub.kid)
            .put(
                "encPriv", JSONObject()
                    .put("x25519", b64urlEncode(encPair.priv.x25519Private))
                    .put("mlKem1024Seed", b64urlEncode(encPair.priv.mlKem1024Seed))
            )
            .put(
                "signPriv", JSONObject()
                    .put("ed25519", b64urlEncode(signPair.priv.ed25519Private))
                    .put("mlDsa87Seed", b64urlEncode(signPair.priv.mlDsa87Seed))
            )
        val wKbNonce = randomBytes(12)
        val wKb = aesGcmEncrypt(
            newDek, wKbNonce, keyBundle.toString().toByteArray(StandardCharsets.UTF_8),
            "jklqw:zk:v2|keybundle|$vaultId".toByteArray(StandardCharsets.UTF_8)
        )

        val boot = JSONObject()
            .put("schemaVersion", 2)
            .put("vaultId", vaultId)
            .put(
                "kdf", JSONObject()
                    .put("algorithm", "ARGON2ID")
                    .put("memoryKiB", argon2MemKiB)
                    .put("iterations", argon2Iters)
                    .put("parallelism", argon2Par)
                    .put("hashLen", 32)
                    .put("salt", b64urlEncode(kdfSalt))
            )
            .put("wrappedDek", b64urlEncode(wDek))
            .put("wrappedDekNonce", b64urlEncode(wDekNonce))
            .put(
                "recovery", JSONObject()
                    .put("salt", b64urlEncode(recSalt))
                    .put("fingerprint", recFp)
                    .put("wrappedDek", b64urlEncode(rDek))
                    .put("nonce", b64urlEncode(rDekNonce))
            )
            .put(
                "publicKeys", JSONObject()
                    .put("encAlg", "ML-KEM-1024+X25519")
                    .put("encKid", encPair.pub.kid)
                    .put("x25519", b64urlEncode(encPair.pub.x25519Public))
                    .put("mlKem1024", b64urlEncode(encPair.pub.mlKem1024Public))
                    .put("signAlg", "ML-DSA-87+Ed25519")
                    .put("signKid", signPair.pub.kid)
                    .put("ed25519", b64urlEncode(signPair.pub.ed25519Public))
                    .put("mlDsa87", b64urlEncode(signPair.pub.mlDsa87Public))
            )
            .put("wrappedKeyBundle", b64urlEncode(wKb))
            .put("wrappedKeyBundleNonce", b64urlEncode(wKbNonce))
            .put("updatedAt", Instant.now().toString())

        unlockWithBootstrapKeys(vaultId, newDek, encPair, signPair)
        newDek.fill(0)
        return boot to recFormatted
    }

    @Synchronized
    fun registerEpochKey(epochId: String, key32: ByteArray) {
        require(key32.size == 32) { "EpochKey must be 32 bytes." }
        epochKeys[epochId] = key32.copyOf()
        activeEpochId = epochId
    }

    @Synchronized
    fun getEpochKey(epochId: String): ByteArray? = epochKeys[epochId]

    @Synchronized
    fun wrapEpochKeyModeA(epochId: String, epochKey: ByteArray, updatedAt: String = Instant.now().toString()): EncryptedEnvelope {
        val pair = encKeyPair ?: throw IllegalStateException("Vault is locked.")
        return encryptEnvelopeV2ModeA("manifest", epochId, epochKey, pair.pub, updatedAt)
    }

    @Synchronized
    fun loadEpochFromModeAEnvelope(envelope: EncryptedEnvelope): ByteArray {
        val pair = encKeyPair ?: throw IllegalStateException("Vault is locked.")
        val raw = decryptEnvelopeV2ModeA(envelope, pair.priv)
        require(raw.size == 32) { "EpochKey must be 32 bytes." }
        epochKeys[envelope.id] = raw
        activeEpochId = envelope.id
        return raw
    }

    @Synchronized
    override fun lock() {
        clearKeyMaterialLocked()
        legacyFallback.lock()
    }

    private fun clearKeyMaterialLocked() {
        dekRoot?.fill(0); dekRoot = null
        blindIdKey?.fill(0); blindIdKey = null
        encKeyPair?.priv?.zeroize(); encKeyPair = null
        signKeyPair?.priv?.zeroize(); signKeyPair = null
        epochKeys.values.forEach { it.fill(0) }
        epochKeys.clear()
        vaultId = null
    }

    override fun getActiveDomains(): List<String> = MODULE_DOMAIN_INFO_V2.values.distinct()

    override fun randomBytes(length: Int): ByteArray = ByteArray(length).also { secureRandom.nextBytes(it) }

    override fun deriveBlindBlobId(prefix: String, recordId: String): String {
        val k = blindIdKey ?: throw IllegalStateException("Vault is locked.")
        return deriveBlindedBlobId(k, prefix, recordId)
    }

    override fun createVerifierEnvelope(vaultId: String): EncryptedEnvelope {
        val payload = JSONObject().put("magic", "ZK_CALENDAR_OK").put("vaultId", vaultId)
        val pair = encKeyPair ?: throw IllegalStateException("Vault is locked.")
        return encryptEnvelopeV2ModeA(
            "verifier", "vault-verifier",
            payload.toString().toByteArray(StandardCharsets.UTF_8),
            pair.pub, Instant.now().toString()
        )
    }

    override fun verifyPassphraseEnvelope(envelope: EncryptedEnvelope): String {
        val bytes = if (envelope.v == 2) {
            decryptBytesEnvelope(KeyDomain.VAULT_VERIFIER, envelope)
        } else {
            legacyFallback.decryptBytesEnvelope(KeyDomain.VAULT_VERIFIER, envelope)
        }
        val payload = JSONObject(String(bytes, StandardCharsets.UTF_8))
        if (payload.optString("magic") != "ZK_CALENDAR_OK") {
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
    ): EncryptedEnvelope = encryptBytesEnvelope(
        domain, namespace, id, payload.toString().toByteArray(StandardCharsets.UTF_8), updatedAt
    )

    override fun decryptJsonEnvelope(domain: KeyDomain, envelope: EncryptedEnvelope): JSONObject =
        JSONObject(String(decryptBytesEnvelope(domain, envelope), StandardCharsets.UTF_8))

    override fun encryptBytesEnvelope(
        domain: KeyDomain,
        namespace: String,
        id: String,
        plaintext: ByteArray,
        updatedAt: String
    ): EncryptedEnvelope {
        val dek = dekRoot ?: throw IllegalStateException("Vault is locked.")
        return if (namespace == "manifest" || namespace == "verifier") {
            val pair = encKeyPair ?: throw IllegalStateException("Vault is locked.")
            encryptEnvelopeV2ModeA(namespace, id, plaintext, pair.pub, updatedAt)
        } else {
            val epId = activeEpochId
            val epKey = epochKeys[epId] ?: throw IllegalStateException("Missing epoch key: $epId")
            encryptEnvelopeV2ModeB(namespace, id, plaintext, epId, epKey, dek, updatedAt)
        }
    }

    override fun decryptBytesEnvelope(domain: KeyDomain, envelope: EncryptedEnvelope): ByteArray {
        if (envelope.v == 1) {
            return legacyFallback.decryptBytesEnvelope(domain, envelope)
        }
        require(envelope.v == 2) { "Unsupported envelope version: ${envelope.v}" }
        return when (envelope.alg) {
            ALG_MODE_A -> {
                val pair = encKeyPair ?: throw IllegalStateException("Vault is locked.")
                decryptEnvelopeV2ModeA(envelope, pair.priv)
            }
            ALG_MODE_B -> {
                val dek = dekRoot ?: throw IllegalStateException("Vault is locked.")
                val epKey = epochKeys[envelope.keyId]
                    ?: throw IllegalStateException("Missing EpochKey for keyId: ${envelope.keyId}")
                decryptEnvelopeV2ModeB(envelope, epKey, dek)
            }
            else -> throw SecurityException("Unsupported v2 envelope algorithm: ${envelope.alg}")
        }
    }

    /**
     * Upgraded SMS wire protocol `[ZK2:<b64url(salt16 || iv12 || ct || tag16)>]` using
     * per-message salt + HKDF-SHA3-256. Decrypt retains `[ZK1:...]` fallback.
     */
    override fun encryptSmsWirePayload(peerSharedSecret: String, message: String): String {
        val salt = randomBytes(16)
        val iv = randomBytes(12)
        val key = hkdfSha3_256(
            peerSharedSecret.toByteArray(StandardCharsets.UTF_8),
            salt,
            "zk-sms-v2".toByteArray(StandardCharsets.UTF_8),
            32
        )
        val ct = aesGcmEncrypt(key, iv, message.toByteArray(StandardCharsets.UTF_8), "ZK2_SMS".toByteArray(StandardCharsets.UTF_8))
        key.fill(0)
        return "[ZK2:${b64urlEncode(concat(salt, iv, ct))}]"
    }

    override fun decryptSmsWirePayload(peerSharedSecret: String, wireBody: String): String? {
        if (wireBody.startsWith("[ZK1:") && wireBody.endsWith("]")) {
            return legacyFallback.decryptSmsWirePayload(peerSharedSecret, wireBody)
        }
        if (!wireBody.startsWith("[ZK2:") || !wireBody.endsWith("]")) return null
        return try {
            val raw = b64urlDecode(wireBody.substring(5, wireBody.length - 1))
            if (raw.size <= 44) return null
            val salt = raw.copyOfRange(0, 16)
            val iv = raw.copyOfRange(16, 28)
            val ct = raw.copyOfRange(28, raw.size)
            val key = hkdfSha3_256(
                peerSharedSecret.toByteArray(StandardCharsets.UTF_8),
                salt,
                "zk-sms-v2".toByteArray(StandardCharsets.UTF_8),
                32
            )
            val pt = aesGcmDecrypt(key, iv, ct, "ZK2_SMS".toByteArray(StandardCharsets.UTF_8))
            key.fill(0)
            String(pt, StandardCharsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    override fun createNewInstance(): VaultCryptoEngine = HybridPqCryptoEngine(kdf)

    // =========================================================================
    // Pure-JVM Static Primitives (zero android.*, zero org.json.*)
    // =========================================================================
    data class HybridEncPublicKey(
        val kid: String,
        val x25519Public: ByteArray,
        val mlKem1024Public: ByteArray
    )

    data class HybridEncPrivateKey(
        val kid: String,
        val x25519Private: ByteArray,
        val x25519Public: ByteArray,
        val mlKem1024Seed: ByteArray,
        val mlKem1024Params: MLKEMPrivateKeyParameters,
        val mlKem1024Public: ByteArray
    ) {
        fun zeroize() {
            x25519Private.fill(0)
            mlKem1024Seed.fill(0)
        }
    }

    data class HybridEncKeyPair(val priv: HybridEncPrivateKey, val pub: HybridEncPublicKey)

    data class HybridSignPublicKey(
        val kid: String,
        val ed25519Public: ByteArray,
        val mlDsa87Public: ByteArray
    )

    data class HybridSignPrivateKey(
        val kid: String,
        val ed25519Private: ByteArray,
        val ed25519Public: ByteArray,
        val mlDsa87Seed: ByteArray,
        val mlDsa87Params: MLDSAPrivateKeyParameters,
        val mlDsa87Public: ByteArray
    ) {
        fun zeroize() {
            ed25519Private.fill(0)
            mlDsa87Seed.fill(0)
        }
    }

    data class HybridSignKeyPair(val priv: HybridSignPrivateKey, val pub: HybridSignPublicKey)

    companion object {
        const val ALG_MODE_A = "ML-KEM-1024+X25519+AES-256-GCM"
        const val ALG_MODE_B = "PQC-EPOCH-AES-256-GCM"
        const val SERVER_SIG_ALG = "HYBRID-MLDSA87-ED25519"

        const val ARGON2ID_MEMORY_KIB = 65536
        const val ARGON2ID_TIME_COST = 3
        const val ARGON2ID_PARALLELISM = 1
        const val ARGON2ID_HASH_LEN = 32
        const val ARGON2ID_SALT_LEN = 32

        const val ECOSYSTEM_HKDF_SALT_V2 = "jklqw-zero-knowledge-ecosystem-v2"
        const val INFO_PASSPHRASE_KEK = "jklqw:zk:v2:passphrase-kek"
        const val INFO_RECOVERY_KEK = "jklqw:zk:v2:recovery-kek"
        const val INFO_BLIND_ID_V2 = "ecosystem:drive:blind-id:v2"
        private const val INFO_LOCAL_DEK_ROOT = "jklqw:zk:v2:local-dek-root"
        const val DEFAULT_EPOCH_ID = "ep_local_v2"

        const val DOMAIN_KEM = "PQC-VAULT-v1-HYBRID-KEM"
        const val DOMAIN_SIG = "PQC-VAULT-v1-HYBRID-SIG"
        const val DOMAIN_SEAL = "PQC-VAULT-v1-SEALED-MSG"

        private val PQCV_MAGIC = byteArrayOf(0x50, 0x51, 0x43, 0x56)
        private const val PQCV_VERSION = 1
        private const val PQCV_MODE_MESSAGE = 1
        private const val PQCV_MODE_STREAM_FILE = 2
        private const val PQCV_MODE_SEALED_MESSAGE = 3

        private const val CROCKFORD_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        private const val MOD37_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ*~$=U"

        val MODULE_DOMAIN_INFO_V2: Map<String, String> = mapOf(
            "verifier" to "ecosystem:vault:verifier:v2",
            "manifest" to "ecosystem:drive:sync:v2",
            "calendar" to "ecosystem:calendar:data:v2",
            "memoir" to "ecosystem:memoir:bridge:v2",
            "syncboard" to "ecosystem:syncboard:data:v2",
            "gallery" to "ecosystem:gallery:data:v2",
            "gallery_chunk" to "ecosystem:gallery:data:v2",
            "contacts" to "ecosystem:contacts:data:v2",
            "sms" to "ecosystem:sms:data:v2",
            "calls" to "ecosystem:calls:data:v2",
            "bookmarks" to "ecosystem:bookmarks:data:v2",
            "aichat" to "ecosystem:ai-chat:data:v2"
        )

        // Strict RFC 4648 §5 Base64URL without padding (pure JVM, works API 26+ & unit tests)
        fun b64urlEncode(bytes: ByteArray): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        fun b64urlDecode(value: String): ByteArray {
            require(value.isNotEmpty() && !value.contains('=') && value.none { it.isWhitespace() }) {
                "Base64URL value must be non-empty, unpadded, and contain no whitespace."
            }
            return Base64.getUrlDecoder().decode(value)
        }

        fun toHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

        fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

        fun sha256Hex(data: ByteArray): String = toHex(sha256(data))

        fun sha3_256(data: ByteArray): ByteArray {
            val d = SHA3Digest(256)
            d.update(data, 0, data.size)
            return ByteArray(32).also { d.doFinal(it, 0) }
        }

        fun sha3_512(data: ByteArray): ByteArray {
            val d = SHA3Digest(512)
            d.update(data, 0, data.size)
            return ByteArray(64).also { d.doFinal(it, 0) }
        }

        fun hkdfSha3_256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int = 32): ByteArray {
            val gen = HKDFBytesGenerator(SHA3Digest(256))
            gen.init(HKDFParameters(ikm, salt, info))
            return ByteArray(length).also { gen.generateBytes(it, 0, length) }
        }

        fun hmacSha3_256(key: ByteArray, data: ByteArray): ByteArray {
            val mac = HMac(SHA3Digest(256))
            mac.init(KeyParameter(key))
            mac.update(data, 0, data.size)
            return ByteArray(mac.macSize).also { mac.doFinal(it, 0) }
        }

        fun deriveArgon2idMaster(
            passphrase: String,
            salt: ByteArray,
            memoryKiB: Int = ARGON2ID_MEMORY_KIB,
            iterations: Int = ARGON2ID_TIME_COST,
            parallelism: Int = ARGON2ID_PARALLELISM,
            hashLen: Int = ARGON2ID_HASH_LEN
        ): ByteArray {
            require(salt.size == ARGON2ID_SALT_LEN) { "Argon2id salt must be $ARGON2ID_SALT_LEN bytes." }
            val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withMemoryAsKB(memoryKiB)
                .withIterations(iterations)
                .withParallelism(parallelism)
                .withSalt(salt)
                .build()
            val gen = Argon2BytesGenerator()
            gen.init(params)
            val pwBytes = passphrase.toByteArray(StandardCharsets.UTF_8)
            return try {
                ByteArray(hashLen).also { gen.generateBytes(pwBytes, it) }
            } finally {
                pwBytes.fill(0)
            }
        }

        fun derivePassphraseKek(passphraseMaster: ByteArray, kdfSalt: ByteArray): ByteArray =
            hkdfSha3_256(passphraseMaster, kdfSalt, INFO_PASSPHRASE_KEK.toByteArray(StandardCharsets.UTF_8), 32)

        fun deriveRecoveryKek(recoveryRaw: ByteArray, recoverySalt: ByteArray): ByteArray =
            hkdfSha3_256(recoveryRaw, recoverySalt, INFO_RECOVERY_KEK.toByteArray(StandardCharsets.UTF_8), 32)

        fun deriveBlindIdKey(dekRoot: ByteArray): ByteArray =
            hkdfSha3_256(
                dekRoot,
                ECOSYSTEM_HKDF_SALT_V2.toByteArray(StandardCharsets.UTF_8),
                INFO_BLIND_ID_V2.toByteArray(StandardCharsets.UTF_8),
                32
            )

        fun deriveModeBRecordKey(epochKey: ByteArray, dekRoot: ByteArray, namespace: String): ByteArray {
            val info = MODULE_DOMAIN_INFO_V2[namespace]
                ?: throw IllegalArgumentException("Unknown namespace: $namespace")
            return hkdfSha3_256(
                concat(epochKey, dekRoot),
                ECOSYSTEM_HKDF_SALT_V2.toByteArray(StandardCharsets.UTF_8),
                info.toByteArray(StandardCharsets.UTF_8),
                32
            )
        }

        fun deriveBlindedBlobId(blindIdKey: ByteArray, prefix: String, recordId: String): String {
            val mac = hmacSha3_256(blindIdKey, "record:$recordId".toByteArray(StandardCharsets.UTF_8))
            return "$prefix/rec_${toHex(mac).take(32)}.enc"
        }

        fun encodeRecoveryKey(rawBytes: ByteArray): String {
            require(rawBytes.size == 32) { "Recovery key entropy must be 32 bytes." }
            var bits = 0
            var bitCount = 0
            val sb = StringBuilder(53)
            for (b in rawBytes) {
                bits = (bits shl 8) or (b.toInt() and 0xff)
                bitCount += 8
                while (bitCount >= 5) {
                    bitCount -= 5
                    sb.append(CROCKFORD_ALPHABET[(bits ushr bitCount) and 0x1f])
                }
            }
            if (bitCount > 0) {
                sb.append(CROCKFORD_ALPHABET[(bits shl (5 - bitCount)) and 0x1f])
            }
            var acc = 0
            for (i in 0 until sb.length) {
                acc = (acc * 32 + CROCKFORD_ALPHABET.indexOf(sb[i])) % 37
            }
            sb.append(MOD37_ALPHABET[acc])
            val flat = sb.toString()
            return (0 until flat.length step 4).joinToString("-") { flat.substring(it, minOf(it + 4, flat.length)) }
        }

        fun decodeRecoveryKey(formatted: String): ByteArray {
            val norm = formatted.replace("-", "").replace(" ", "").uppercase()
                .replace('I', '1').replace('L', '1').replace('O', '0')
            require(norm.length == 53) { "Recovery key must contain 53 characters." }
            val payload = norm.substring(0, 52)
            val check = norm[52]
            var acc = 0
            var bits = 0
            var bitCount = 0
            val out = ByteArrayOutputStream(32)
            for (ch in payload) {
                val idx = CROCKFORD_ALPHABET.indexOf(ch)
                require(idx >= 0) { "Invalid Crockford Base32 character: $ch" }
                acc = (acc * 32 + idx) % 37
                bits = (bits shl 5) or idx
                bitCount += 5
                while (bitCount >= 8) {
                    bitCount -= 8
                    out.write((bits ushr bitCount) and 0xff)
                }
            }
            require(MOD37_ALPHABET[acc] == check) { "Recovery key checksum mismatch." }
            return out.toByteArray()
        }

        fun recoveryKeyFingerprint(rawBytes: ByteArray): String =
            b64urlEncode(sha256(rawBytes)).take(12)

        fun computeKid(prefix: String, p1: ByteArray, p2: ByteArray): String {
            val data = concat(prefix.toByteArray(StandardCharsets.US_ASCII), uint32Be(p1.size), p1, uint32Be(p2.size), p2)
            return toHex(sha3_256(data)).take(16)
        }

        fun encKeypairFromSeeds(x25519Priv32: ByteArray, mlKemSeed64: ByteArray): HybridEncKeyPair {
            require(x25519Priv32.size == 32 && mlKemSeed64.size == 64) { "Invalid encryption seed lengths." }
            val xPriv = X25519PrivateKeyParameters(x25519Priv32, 0)
            val xPub = xPriv.generatePublicKey().encoded

            val gen = MLKEMKeyPairGenerator()
            gen.init(MLKEMKeyGenerationParameters(SecureRandom(), MLKEMParameters.ml_kem_1024))
            val kp = gen.internalGenerateKeyPair(mlKemSeed64.copyOfRange(0, 32), mlKemSeed64.copyOfRange(32, 64))
            val pqPriv = kp.private as MLKEMPrivateKeyParameters
            val pqPub = (kp.public as MLKEMPublicKeyParameters).encoded
            val kid = computeKid("enc:", xPub, pqPub)
            return HybridEncKeyPair(
                HybridEncPrivateKey(kid, x25519Priv32.copyOf(), xPub, mlKemSeed64.copyOf(), pqPriv, pqPub),
                HybridEncPublicKey(kid, xPub, pqPub)
            )
        }

        fun generateEncryptionKeypair(): HybridEncKeyPair {
            val rng = SecureRandom()
            return encKeypairFromSeeds(
                ByteArray(32).also { rng.nextBytes(it) },
                ByteArray(64).also { rng.nextBytes(it) }
            )
        }

        fun signKeypairFromSeeds(ed25519Priv32: ByteArray, mlDsaSeed32: ByteArray): HybridSignKeyPair {
            require(ed25519Priv32.size == 32 && mlDsaSeed32.size == 32) { "Invalid signing seed lengths." }
            val edPriv = Ed25519PrivateKeyParameters(ed25519Priv32, 0)
            val edPub = edPriv.generatePublicKey().encoded
            val pqPriv = MLDSAPrivateKeyParameters(MLDSAParameters.ml_dsa_87, mlDsaSeed32)
            val pqPub = pqPriv.publicKeyParameters.encoded
            val kid = computeKid("sig:", edPub, pqPub)
            return HybridSignKeyPair(
                HybridSignPrivateKey(kid, ed25519Priv32.copyOf(), edPub, mlDsaSeed32.copyOf(), pqPriv, pqPub),
                HybridSignPublicKey(kid, edPub, pqPub)
            )
        }

        fun generateSigningKeypair(): HybridSignKeyPair {
            val rng = SecureRandom()
            return signKeypairFromSeeds(
                ByteArray(32).also { rng.nextBytes(it) },
                ByteArray(32).also { rng.nextBytes(it) }
            )
        }

        fun deriveHybridKemKey(
            ssPqc: ByteArray,
            ssClassic: ByteArray,
            salt: ByteArray,
            ephX25519Pk: ByteArray,
            recipientX25519Pk: ByteArray,
            mlKemCt: ByteArray,
            recipientMlKemPk: ByteArray
        ): ByteArray {
            val ikm = concat(ssPqc, ssClassic)
            val info = concat(
                DOMAIN_KEM.toByteArray(StandardCharsets.US_ASCII),
                ephX25519Pk,
                recipientX25519Pk,
                sha3_256(mlKemCt),
                sha3_256(recipientMlKemPk)
            )
            return hkdfSha3_256(ikm, salt, info, 32)
        }

        fun aesGcmEncrypt(key32: ByteArray, iv12: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray {
            val cipher = GCMBlockCipher.newInstance(AESEngine.newInstance())
            cipher.init(true, AEADParameters(KeyParameter(key32), 128, iv12, aad))
            val out = ByteArray(cipher.getOutputSize(plaintext.size))
            val len = cipher.processBytes(plaintext, 0, plaintext.size, out, 0)
            val finalLen = cipher.doFinal(out, len)
            return out.copyOf(len + finalLen)
        }

        fun aesGcmDecrypt(key32: ByteArray, iv12: ByteArray, ctWithTag: ByteArray, aad: ByteArray): ByteArray {
            val cipher = GCMBlockCipher.newInstance(AESEngine.newInstance())
            cipher.init(false, AEADParameters(KeyParameter(key32), 128, iv12, aad))
            val out = ByteArray(cipher.getOutputSize(ctWithTag.size))
            val len = cipher.processBytes(ctWithTag, 0, ctWithTag.size, out, 0)
            val finalLen = cipher.doFinal(out, len)
            return out.copyOf(len + finalLen)
        }

        fun signHybrid(data: ByteArray, signPriv: HybridSignPrivateKey): ByteArray {
            val digest = concat(DOMAIN_SIG.toByteArray(StandardCharsets.US_ASCII), sha3_512(data))
            val edSigner = Ed25519Signer()
            edSigner.init(true, Ed25519PrivateKeyParameters(signPriv.ed25519Private, 0))
            edSigner.update(digest, 0, digest.size)
            val sigEd = edSigner.generateSignature()

            val pqSigner = MLDSASigner()
            pqSigner.init(true, signPriv.mlDsa87Params)
            pqSigner.update(digest, 0, digest.size)
            val sigPq = pqSigner.generateSignature()

            return concat(PQCV_MAGIC, byteArrayOf(PQCV_VERSION.toByte()), uint16Be(sigEd.size), uint16Be(sigPq.size), sigEd, sigPq)
        }

        fun verifyHybrid(data: ByteArray, signature: ByteArray, signPub: HybridSignPublicKey): Boolean {
            return try {
                if (signature.size < 9) return false
                if (!signature.copyOfRange(0, 4).contentEquals(PQCV_MAGIC)) return false
                val ver = signature[4].toInt() and 0xff
                val lenEd = readUint16Be(signature, 5)
                val lenPq = readUint16Be(signature, 7)
                if (ver != PQCV_VERSION || signature.size != 9 + lenEd + lenPq) return false
                val sigEd = signature.copyOfRange(9, 9 + lenEd)
                val sigPq = signature.copyOfRange(9 + lenEd, signature.size)
                val digest = concat(DOMAIN_SIG.toByteArray(StandardCharsets.US_ASCII), sha3_512(data))

                val edVerifier = Ed25519Signer()
                edVerifier.init(false, Ed25519PublicKeyParameters(signPub.ed25519Public, 0))
                edVerifier.update(digest, 0, digest.size)
                if (!edVerifier.verifySignature(sigEd)) return false

                val pqVerifier = MLDSASigner()
                pqVerifier.init(false, MLDSAPublicKeyParameters(MLDSAParameters.ml_dsa_87, signPub.mlDsa87Public))
                pqVerifier.update(digest, 0, digest.size)
                pqVerifier.verifySignature(sigPq)
            } catch (_: Exception) {
                false
            }
        }

        fun pqcvEncryptMessage(plaintext: ByteArray, recipientPub: HybridEncPublicKey, aad: ByteArray = ByteArray(0)): ByteArray =
            pqcvEncryptWithMode(plaintext, recipientPub, PQCV_MODE_MESSAGE, aad)

        fun pqcvDecryptMessage(envelope: ByteArray, recipientPriv: HybridEncPrivateKey, aad: ByteArray = ByteArray(0)): ByteArray =
            pqcvDecryptWithMode(envelope, recipientPriv, PQCV_MODE_MESSAGE, aad)

        fun pqcvSeal(plaintext: ByteArray, recipientPub: HybridEncPublicKey, senderPriv: HybridSignPrivateKey, aad: ByteArray = ByteArray(0)): ByteArray {
            val binding = concat(DOMAIN_SEAL.toByteArray(StandardCharsets.US_ASCII), recipientPub.kid.toByteArray(StandardCharsets.US_ASCII), sha3_256(aad), sha3_256(plaintext))
            val sig = signHybrid(binding, senderPriv)
            val inner = concat(uint32Be(sig.size), sig, plaintext)
            return pqcvEncryptWithMode(inner, recipientPub, PQCV_MODE_SEALED_MESSAGE, aad)
        }

        fun pqcvOpenSealed(envelope: ByteArray, recipientPriv: HybridEncPrivateKey, senderPub: HybridSignPublicKey, aad: ByteArray = ByteArray(0)): ByteArray {
            val inner = pqcvDecryptWithMode(envelope, recipientPriv, PQCV_MODE_SEALED_MESSAGE, aad)
            require(inner.size >= 4) { "Malformed sealed payload." }
            val sigLen = readUint32Be(inner, 0)
            require(inner.size >= 4 + sigLen) { "Truncated signature in sealed payload." }
            val sig = inner.copyOfRange(4, 4 + sigLen)
            val plaintext = inner.copyOfRange(4 + sigLen, inner.size)
            val binding = concat(DOMAIN_SEAL.toByteArray(StandardCharsets.US_ASCII), recipientPriv.kid.toByteArray(StandardCharsets.US_ASCII), sha3_256(aad), sha3_256(plaintext))
            if (!verifyHybrid(binding, sig, senderPub)) {
                throw SecurityException("Sender hybrid signature verification failed.")
            }
            return plaintext
        }

        fun pqcvDecryptStream(archive: ByteArray, recipientPriv: HybridEncPrivateKey): ByteArray {
            require(archive.size >= 80 && archive.copyOfRange(0, 4).contentEquals(PQCV_MAGIC)) { "Invalid stream header." }
            val ver = archive[4].toInt() and 0xff
            val mode = archive[5].toInt() and 0xff
            require(ver == PQCV_VERSION && mode == PQCV_MODE_STREAM_FILE) { "Not a PQCV stream archive." }
            val salt = archive.copyOfRange(6, 38)
            val noncePrefix = archive.copyOfRange(38, 46)
            val ephPub = archive.copyOfRange(46, 78)
            val kemCtLen = readUint16Be(archive, 78)
            val headerEnd = 80 + kemCtLen
            val mlKemCt = archive.copyOfRange(80, headerEnd)
            val headerHash = sha3_256(archive.copyOfRange(0, headerEnd))
            val symKey = decapsulate(recipientPriv, salt, ephPub, mlKemCt)

            val out = ByteArrayOutputStream()
            var offset = headerEnd
            var idx = 0
            var finished = false
            while (offset < archive.size) {
                require(offset + 5 <= archive.size) { "Corrupted chunk metadata." }
                val ctLen = readUint32Be(archive, offset)
                val isLast = archive[offset + 4].toInt() and 0xff
                offset += 5
                require(offset + ctLen <= archive.size) { "Truncated chunk payload." }
                val ctChunk = archive.copyOfRange(offset, offset + ctLen)
                offset += ctLen
                val chunkNonce = concat(noncePrefix, uint32Be(idx))
                val chunkAad = concat(headerHash, uint32Be(idx), byteArrayOf(isLast.toByte()))
                out.write(aesGcmDecrypt(symKey, chunkNonce, ctChunk, chunkAad))
                if (isLast == 1) {
                    require(offset == archive.size) { "Unexpected trailing bytes after final chunk." }
                    finished = true
                    break
                }
                idx += 1
            }
            require(finished) { "Encrypted stream truncated before final chunk." }
            return out.toByteArray()
        }

        private fun encapsulate(recipientPub: HybridEncPublicKey): Triple<ByteArray, ByteArray, ByteArray> {
            val rng = SecureRandom()
            val salt = ByteArray(32).also { rng.nextBytes(it) }
            val ephPrivRaw = ByteArray(32).also { rng.nextBytes(it) }
            val ephPriv = X25519PrivateKeyParameters(ephPrivRaw, 0)
            val ephPub = ephPriv.generatePublicKey().encoded
            val ssClassic = ByteArray(32)
            ephPriv.generateSecret(X25519PublicKeyParameters(recipientPub.x25519Public, 0), ssClassic, 0)

            val kemGen = MLKEMGenerator(rng)
            val encap = kemGen.generateEncapsulated(MLKEMPublicKeyParameters(MLKEMParameters.ml_kem_1024, recipientPub.mlKem1024Public))
            val mlKemCt = encap.encapsulation
            val ssPqc = encap.secret
            val symKey = deriveHybridKemKey(ssPqc, ssClassic, salt, ephPub, recipientPub.x25519Public, mlKemCt, recipientPub.mlKem1024Public)
            return Triple(symKey, concat(salt, ephPub, mlKemCt), mlKemCt)
        }

        private fun decapsulate(recipientPriv: HybridEncPrivateKey, salt: ByteArray, ephPub: ByteArray, mlKemCt: ByteArray): ByteArray {
            val xPriv = X25519PrivateKeyParameters(recipientPriv.x25519Private, 0)
            val ssClassic = ByteArray(32)
            xPriv.generateSecret(X25519PublicKeyParameters(ephPub, 0), ssClassic, 0)
            val ssPqc = MLKEMExtractor(recipientPriv.mlKem1024Params).extractSecret(mlKemCt)
            return deriveHybridKemKey(ssPqc, ssClassic, salt, ephPub, recipientPriv.x25519Public, mlKemCt, recipientPriv.mlKem1024Public)
        }

        private fun pqcvEncryptWithMode(plaintext: ByteArray, recipientPub: HybridEncPublicKey, mode: Int, aad: ByteArray): ByteArray {
            val (symKey, composite, mlKemCt) = encapsulate(recipientPub)
            val salt = composite.copyOfRange(0, 32)
            val ephPub = composite.copyOfRange(32, 64)
            val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val header = concat(PQCV_MAGIC, byteArrayOf(PQCV_VERSION.toByte(), mode.toByte()), salt, nonce, ephPub, uint16Be(mlKemCt.size), mlKemCt)
            return concat(header, aesGcmEncrypt(symKey, nonce, plaintext, concat(header, aad)))
        }

        private fun pqcvDecryptWithMode(envelope: ByteArray, recipientPriv: HybridEncPrivateKey, expectedMode: Int, aad: ByteArray): ByteArray {
            require(envelope.size >= 84 && envelope.copyOfRange(0, 4).contentEquals(PQCV_MAGIC)) { "Invalid PQCV header." }
            val ver = envelope[4].toInt() and 0xff
            val mode = envelope[5].toInt() and 0xff
            require(ver == PQCV_VERSION && mode == expectedMode) { "Unsupported PQCV version/mode." }
            val salt = envelope.copyOfRange(6, 38)
            val nonce = envelope.copyOfRange(38, 50)
            val ephPub = envelope.copyOfRange(50, 82)
            val kemCtLen = readUint16Be(envelope, 82)
            val headerEnd = 84 + kemCtLen
            val mlKemCt = envelope.copyOfRange(84, headerEnd)
            val header = envelope.copyOfRange(0, headerEnd)
            val ct = envelope.copyOfRange(headerEnd, envelope.size)
            val symKey = decapsulate(recipientPriv, salt, ephPub, mlKemCt)
            return aesGcmDecrypt(symKey, nonce, ct, concat(header, aad))
        }

        fun buildEnvelopeV2Aad(namespace: String, id: String, alg: String, keyId: String): ByteArray =
            "v2|$namespace|$id|$alg|$keyId".toByteArray(StandardCharsets.UTF_8)

        fun encryptEnvelopeV2ModeA(
            namespace: String,
            id: String,
            plaintext: ByteArray,
            recipientPub: HybridEncPublicKey,
            updatedAt: String
        ): EncryptedEnvelope {
            val (symKey, kemComposite, _) = encapsulate(recipientPub)
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val aad = buildEnvelopeV2Aad(namespace, id, ALG_MODE_A, recipientPub.kid)
            val ctTag = aesGcmEncrypt(symKey, iv, plaintext, aad)
            symKey.fill(0)
            return EncryptedEnvelope(
                v = 2,
                id = id,
                namespace = namespace,
                iv = b64urlEncode(iv),
                ciphertext = b64urlEncode(ctTag),
                updatedAt = updatedAt,
                dataType = namespace,
                ciphertextSha256 = sha256Hex(ctTag),
                alg = ALG_MODE_A,
                kemCiphertext = b64urlEncode(kemComposite),
                keyId = recipientPub.kid
            )
        }

        fun decryptEnvelopeV2ModeA(envelope: EncryptedEnvelope, recipientPriv: HybridEncPrivateKey): ByteArray {
            require(envelope.v == 2 && envelope.alg == ALG_MODE_A) { "Not a Mode A envelope." }
            val kemRaw = b64urlDecode(envelope.kemCiphertext)
            require(kemRaw.size == 32 + 32 + 1568) { "Invalid kemCiphertext length: ${kemRaw.size}" }
            val salt = kemRaw.copyOfRange(0, 32)
            val ephPub = kemRaw.copyOfRange(32, 64)
            val mlKemCt = kemRaw.copyOfRange(64, kemRaw.size)
            val iv = b64urlDecode(envelope.iv)
            val ctTag = b64urlDecode(envelope.ciphertext)
            if (envelope.ciphertextSha256.isNotBlank() && !constantTimeEqualsAscii(sha256Hex(ctTag), envelope.ciphertextSha256.lowercase())) {
                throw SecurityException("CORRUPT_ENVELOPE: Mode A ciphertextSha256 mismatch.")
            }
            val symKey = decapsulate(recipientPriv, salt, ephPub, mlKemCt)
            return try {
                aesGcmDecrypt(symKey, iv, ctTag, buildEnvelopeV2Aad(envelope.namespace, envelope.id, ALG_MODE_A, envelope.keyId))
            } finally {
                symKey.fill(0)
            }
        }

        fun encryptEnvelopeV2ModeB(
            namespace: String,
            id: String,
            plaintext: ByteArray,
            epochId: String,
            epochKey: ByteArray,
            dekRoot: ByteArray,
            updatedAt: String
        ): EncryptedEnvelope {
            val recordKey = deriveModeBRecordKey(epochKey, dekRoot, namespace)
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val aad = buildEnvelopeV2Aad(namespace, id, ALG_MODE_B, epochId)
            val ctTag = aesGcmEncrypt(recordKey, iv, plaintext, aad)
            recordKey.fill(0)
            return EncryptedEnvelope(
                v = 2,
                id = id,
                namespace = namespace,
                iv = b64urlEncode(iv),
                ciphertext = b64urlEncode(ctTag),
                updatedAt = updatedAt,
                dataType = namespace,
                ciphertextSha256 = sha256Hex(ctTag),
                alg = ALG_MODE_B,
                kemCiphertext = "",
                keyId = epochId
            )
        }

        fun decryptEnvelopeV2ModeB(envelope: EncryptedEnvelope, epochKey: ByteArray, dekRoot: ByteArray): ByteArray {
            require(envelope.v == 2 && envelope.alg == ALG_MODE_B) { "Not a Mode B envelope." }
            val iv = b64urlDecode(envelope.iv)
            val ctTag = b64urlDecode(envelope.ciphertext)
            if (envelope.ciphertextSha256.isNotBlank() && !constantTimeEqualsAscii(sha256Hex(ctTag), envelope.ciphertextSha256.lowercase())) {
                throw SecurityException("CORRUPT_ENVELOPE: Mode B ciphertextSha256 mismatch.")
            }
            val recordKey = deriveModeBRecordKey(epochKey, dekRoot, envelope.namespace)
            return try {
                aesGcmDecrypt(recordKey, iv, ctTag, buildEnvelopeV2Aad(envelope.namespace, envelope.id, ALG_MODE_B, envelope.keyId))
            } finally {
                recordKey.fill(0)
            }
        }

        fun constantTimeEqualsAscii(a: String, b: String): Boolean =
            MessageDigest.isEqual(a.toByteArray(StandardCharsets.US_ASCII), b.toByteArray(StandardCharsets.US_ASCII))

        fun concat(vararg arrays: ByteArray): ByteArray {
            var total = 0
            for (a in arrays) total += a.size
            val out = ByteArray(total)
            var off = 0
            for (a in arrays) {
                System.arraycopy(a, 0, out, off, a.size)
                off += a.size
            }
            return out
        }

        fun uint16Be(v: Int): ByteArray = byteArrayOf(((v ushr 8) and 0xff).toByte(), (v and 0xff).toByte())
        fun readUint16Be(b: ByteArray, off: Int): Int = ((b[off].toInt() and 0xff) shl 8) or (b[off + 1].toInt() and 0xff)
        fun uint32Be(v: Int): ByteArray = byteArrayOf(((v ushr 24) and 0xff).toByte(), ((v ushr 16) and 0xff).toByte(), ((v ushr 8) and 0xff).toByte(), (v and 0xff).toByte())
        fun readUint32Be(b: ByteArray, off: Int): Int = ((b[off].toInt() and 0xff) shl 24) or ((b[off + 1].toInt() and 0xff) shl 16) or ((b[off + 2].toInt() and 0xff) shl 8) or (b[off + 3].toInt() and 0xff)
    }
}

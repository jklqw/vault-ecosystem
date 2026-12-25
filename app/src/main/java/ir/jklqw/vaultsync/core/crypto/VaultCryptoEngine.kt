package ir.jklqw.vaultsync.core.crypto

import ir.jklqw.vaultsync.core.model.EncryptedEnvelope
import org.json.JSONObject

/**
 * Pluggable Zero-Knowledge Cryptographic Engine abstraction (PQC-ready).
 *
 * Every repository, sync engine, and bootstrap codec in VaultSync depends on this interface
 * rather than a concrete cipher implementation. To replace the default PBKDF2 + HKDF + AES-256-GCM
 * cryptography (e.g., with Argon2id, XChaCha20-Poly1305, or a shared ecosystem Hybrid Post-Quantum
 * ML-KEM-768/1024 + X25519 + AEAD implementation), implement this interface and register your
 * factory in [VaultCryptoRegistry.engineFactory].
 */
interface VaultCryptoEngine {
    val kdf: MasterKdfProvider
    val isUnlocked: Boolean

    fun unlockWithPassphrase(passphrase: String, salt: ByteArray)
    fun unlockWithRawMasterKey(masterBytes: ByteArray)
    fun lock()

    fun getActiveDomains(): List<String>
    fun randomBytes(length: Int): ByteArray

    /**
     * Deterministically maps `(prefix, recordId)` -> blinded Drive blob path (e.g., `mem/rec_<hex>.enc`).
     */
    fun deriveBlindBlobId(prefix: String, recordId: String): String

    fun createVerifierEnvelope(vaultId: String): EncryptedEnvelope
    fun verifyPassphraseEnvelope(envelope: EncryptedEnvelope): String

    fun encryptJsonEnvelope(
        domain: KeyDomain,
        namespace: String,
        id: String,
        payload: JSONObject,
        updatedAt: String
    ): EncryptedEnvelope

    fun decryptJsonEnvelope(
        domain: KeyDomain,
        envelope: EncryptedEnvelope
    ): JSONObject

    fun encryptBytesEnvelope(
        domain: KeyDomain,
        namespace: String,
        id: String,
        plaintext: ByteArray,
        updatedAt: String
    ): EncryptedEnvelope

    fun decryptBytesEnvelope(
        domain: KeyDomain,
        envelope: EncryptedEnvelope
    ): ByteArray

    fun encryptSmsWirePayload(peerSharedSecret: String, message: String): String
    fun decryptSmsWirePayload(peerSharedSecret: String, wireBody: String): String?

    /**
     * Creates a fresh, locked instance using the same KDF/cipher suite (used by [VaultBootstrapCodec]
     * when verifying an imported `.zkcal.json` bundle without disturbing the active session keys).
     */
    fun createNewInstance(): VaultCryptoEngine
}

/**
 * Single-point Cryptography Registry.
 *
 * Integration Agents: Swap the entire app's encryption backend (including Hybrid PQC) in ONE place
 * by setting [engineFactory], or swap only [kdfProvider] when keeping HKDF-SHA256 + AES-256-GCM.
 */
object VaultCryptoRegistry {
    @Volatile
    var kdfProvider: MasterKdfProvider = Pbkdf2Sha256KdfProvider

    @Volatile
    var engineFactory: () -> VaultCryptoEngine = { ZeroKnowledgeCrypto(kdfProvider) }

    fun createEngine(): VaultCryptoEngine = engineFactory()

    fun resetToDefault() {
        kdfProvider = Pbkdf2Sha256KdfProvider
        engineFactory = { ZeroKnowledgeCrypto(kdfProvider) }
    }
}

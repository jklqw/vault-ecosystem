package ir.jklqw.vaultsync.core.crypto

import android.os.Build
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Verifies cryptographic signatures emitted by our own Drive server on HTTP responses.
 * Header contract:
 *   X-Server-Signature: <Base64(signature)>
 *   X-Server-Timestamp: <ISO-8601 or epoch string>
 *   X-Server-Alg: ECDSA-P256 | ED25519
 *
 * Canonical signed message:
 *   "<METHOD>|<PATH>|<TIMESTAMP>|<SHA256_HEX(BODY)>"
 *
 * Even though all synced payloads are already zero-knowledge encrypted (AES-256-GCM),
 * checking the server signature adds an extra defense-in-depth layer against rogue endpoints.
 */
object ServerSignatureVerifier {

    data class VerificationResult(
        val verified: Boolean,
        val detail: String
    )

    fun verifyResponseSignature(
        publicKeyBase64: String,
        algorithmHeader: String?,
        signatureBase64: String?,
        timestampHeader: String?,
        method: String,
        path: String,
        bodyBytes: ByteArray
    ): VerificationResult {
        if (publicKeyBase64.isBlank()) {
            return VerificationResult(false, "Server public key is not configured.")
        }
        if (signatureBase64.isNullOrBlank()) {
            return VerificationResult(false, "Missing X-Server-Signature header.")
        }

        val alg = (algorithmHeader ?: "ECDSA-P256").uppercase()
        val bodyHashHex = ZeroKnowledgeCrypto.toHex(ZeroKnowledgeCrypto.sha256(bodyBytes))
        val canonical = "$method|$path|${timestampHeader.orEmpty()}|$bodyHashHex"
            .toByteArray(StandardCharsets.UTF_8)

        return try {
            val pubBytes = ZeroKnowledgeCrypto.fromBase64(publicKeyBase64.trim())
            val sigBytes = ZeroKnowledgeCrypto.fromBase64(signatureBase64.trim())

            val (keyAlg, sigAlg) = when (alg) {
                "ED25519" -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        return VerificationResult(
                            false,
                            "Ed25519 requires Android 13+; configure ECDSA-P256 for API 26+."
                        )
                    }
                    "Ed25519" to "Ed25519"
                }
                else -> "EC" to "SHA256withECDSA"
            }

            val publicKey = KeyFactory.getInstance(keyAlg)
                .generatePublic(X509EncodedKeySpec(pubBytes))
            val verifier = Signature.getInstance(sigAlg)
            verifier.initVerify(publicKey)
            verifier.update(canonical)
            val ok = verifier.verify(sigBytes)
            if (ok) {
                VerificationResult(true, "Valid $alg server signature.")
            } else {
                VerificationResult(false, "Invalid $alg signature mismatch.")
            }
        } catch (e: Exception) {
            VerificationResult(false, "Signature verification error: ${e.message}")
        }
    }
}

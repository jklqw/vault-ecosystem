package ir.jklqw.vaultsync.core.crypto

import android.os.Build
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Verifies cryptographic signatures emitted by the Drive server on HTTP responses.
 * Primary v2 contract:
 *   X-Server-Alg: HYBRID-MLDSA87-ED25519
 *   X-Server-Timestamp: <ISO-8601 UTC or epoch string>
 *   X-Server-Signature: <Base64URL no-pad of PQCV v1 4700B signature>
 *
 * Canonical signed message:
 *   "<METHOD>|<PATH_WITH_QUERY>|<TIMESTAMP>|<SHA256_HEX(BODY)>"
 *
 * Retains legacy ECDSA-P256 / ED25519 fallback when explicitly configured.
 */
object ServerSignatureVerifier {

    data class VerificationResult(
        val verified: Boolean,
        val detail: String
    )

    fun verifyHybridResponseSignature(
        serverPub: HybridPqCryptoEngine.HybridSignPublicKey,
        algorithmHeader: String?,
        signatureBase64Url: String?,
        timestampHeader: String?,
        method: String,
        pathWithQuery: String,
        bodyBytes: ByteArray
    ): VerificationResult {
        if (!algorithmHeader.equals(HybridPqCryptoEngine.SERVER_SIG_ALG, ignoreCase = false)) {
            return VerificationResult(false, "Expected X-Server-Alg=${HybridPqCryptoEngine.SERVER_SIG_ALG}, got $algorithmHeader")
        }
        if (signatureBase64Url.isNullOrBlank()) {
            return VerificationResult(false, "Missing X-Server-Signature header.")
        }
        val bodyHashHex = HybridPqCryptoEngine.sha256Hex(bodyBytes)
        val canonical = "${method.uppercase()}|$pathWithQuery|${timestampHeader.orEmpty()}|$bodyHashHex"
            .toByteArray(StandardCharsets.UTF_8)
        return try {
            val sigBytes = HybridPqCryptoEngine.b64urlDecode(signatureBase64Url.trim())
            val ok = HybridPqCryptoEngine.verifyHybrid(canonical, sigBytes, serverPub)
            if (ok) {
                VerificationResult(true, "Valid ${HybridPqCryptoEngine.SERVER_SIG_ALG} server signature.")
            } else {
                VerificationResult(false, "Invalid ${HybridPqCryptoEngine.SERVER_SIG_ALG} signature mismatch.")
            }
        } catch (e: Exception) {
            VerificationResult(false, "Hybrid signature verification error: ${e.message}")
        }
    }

    /** Parses Drive's `GET /api/v1/vault/server-public-key` JSON payload into a hybrid public key. */
    fun parseServerPublicKeyJson(jsonText: String): HybridPqCryptoEngine.HybridSignPublicKey? {
        return try {
            val o = JSONObject(jsonText)
            if (o.optString("alg") != HybridPqCryptoEngine.SERVER_SIG_ALG) return null
            val edPub = HybridPqCryptoEngine.b64urlDecode(o.getString("ed25519PublicKey"))
            val pqPub = HybridPqCryptoEngine.b64urlDecode(o.getString("mlDsa87PublicKey"))
            val kid = o.optString("kid").ifBlank { HybridPqCryptoEngine.computeKid("sig:", edPub, pqPub) }
            HybridPqCryptoEngine.HybridSignPublicKey(kid, edPub, pqPub)
        } catch (_: Exception) {
            null
        }
    }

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

        // Support JSON hybrid public key from `/api/v1/vault/server-public-key`
        if (algorithmHeader == HybridPqCryptoEngine.SERVER_SIG_ALG || publicKeyBase64.trimStart().startsWith("{")) {
            val hybridPub = parseServerPublicKeyJson(publicKeyBase64)
                ?: return VerificationResult(false, "Invalid hybrid server public key JSON.")
            return verifyHybridResponseSignature(
                serverPub = hybridPub,
                algorithmHeader = algorithmHeader,
                signatureBase64Url = signatureBase64,
                timestampHeader = timestampHeader,
                method = method,
                pathWithQuery = path,
                bodyBytes = bodyBytes
            )
        }

        val alg = (algorithmHeader ?: "ECDSA-P256").uppercase()
        val bodyHashHex = HybridPqCryptoEngine.sha256Hex(bodyBytes)
        val canonical = "${method.uppercase()}|$path|${timestampHeader.orEmpty()}|$bodyHashHex"
            .toByteArray(StandardCharsets.UTF_8)

        return try {
            val pubBytes = ZeroKnowledgeCrypto.fromBase64(publicKeyBase64.trim())
            val sigBytes = ZeroKnowledgeCrypto.fromBase64(signatureBase64.trim())

            val (keyAlg, sigAlg) = when (alg) {
                "ED25519" -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        return VerificationResult(
                            false,
                            "Ed25519 requires Android 13+; use ${HybridPqCryptoEngine.SERVER_SIG_ALG} (API 26+)."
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

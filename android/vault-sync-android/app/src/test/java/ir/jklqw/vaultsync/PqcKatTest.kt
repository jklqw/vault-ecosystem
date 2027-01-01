package ir.jklqw.vaultsync

import ir.jklqw.vaultsync.core.crypto.HybridPqCryptoEngine
import ir.jklqw.vaultsync.core.crypto.ServerSignatureVerifier
import ir.jklqw.vaultsync.core.model.EncryptedEnvelope
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * Pure-JVM cross-language KAT verification test suite against `shared/pqc-kat-vectors.json`.
 * Verifies byte-for-byte parity across Python (pqc_vault), TypeScript (@jklqw/ecosystem-pqc), and Android (BouncyCastle 1.80.2).
 * Uses zero Android framework stubs and zero org.json.
 */
class PqcKatTest {

    private fun loadKat(): Map<String, Any?> {
        val candidates = listOf(
            File("../../../shared/pqc-kat-vectors.json"),
            File("../../shared/pqc-kat-vectors.json"),
            File("../shared/pqc-kat-vectors.json"),
            File("/home/vbnm/Projects/vault-ecosystem/shared/pqc-kat-vectors.json")
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Missing shared/pqc-kat-vectors.json (checked: ${candidates.map { it.path }})")
        @Suppress("UNCHECKED_CAST")
        return MiniJsonParser(file.readText(StandardCharsets.UTF_8)).parse() as Map<String, Any?>
    }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.obj(key: String): Map<String, Any?> = this[key] as Map<String, Any?>
    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.arr(key: String): List<Any?> = this[key] as List<Any?>
    private fun Map<String, Any?>.str(key: String): String = this[key] as String
    private fun Map<String, Any?>.num(key: String): Long = (this[key] as Number).toLong()

    private fun envelopeFromMap(m: Map<String, Any?>): EncryptedEnvelope = EncryptedEnvelope(
        v = m.num("v").toInt(),
        id = m.str("id"),
        namespace = m.str("namespace"),
        iv = m.str("iv"),
        ciphertext = m.str("ciphertext"),
        updatedAt = m.str("updatedAt"),
        dataType = m["dataType"] as? String ?: m.str("namespace"),
        ciphertextSha256 = m["ciphertextSha256"] as? String ?: "",
        alg = m["alg"] as? String ?: EncryptedEnvelope.DEFAULT_ALG,
        kemCiphertext = m["kemCiphertext"] as? String ?: "",
        keyId = m["keyId"] as? String ?: ""
    )

    @Test
    fun keysAndPortableSeedsMatchOracle() {
        val kat = loadKat()
        assertEquals(2L, kat.num("schema_version"))
        assertEquals("base64url-no-padding", kat.str("encoding"))

        val k = kat.obj("keys")
        val ue = k.obj("user_enc")
        val encPair = HybridPqCryptoEngine.encKeypairFromSeeds(
            HybridPqCryptoEngine.b64urlDecode(ue.str("x25519_priv_b64u")),
            HybridPqCryptoEngine.b64urlDecode(ue.str("ml_kem_1024_seed_b64u"))
        )
        assertEquals(ue.str("kid"), encPair.pub.kid)
        assertEquals(ue.str("x25519_pub_b64u"), HybridPqCryptoEngine.b64urlEncode(encPair.pub.x25519Public))
        assertEquals(ue.str("ml_kem_1024_pub_b64u"), HybridPqCryptoEngine.b64urlEncode(encPair.pub.mlKem1024Public))
        assertEquals(1568, encPair.pub.mlKem1024Public.size)

        val us = k.obj("user_sign")
        val signPair = HybridPqCryptoEngine.signKeypairFromSeeds(
            HybridPqCryptoEngine.b64urlDecode(us.str("ed25519_priv_b64u")),
            HybridPqCryptoEngine.b64urlDecode(us.str("ml_dsa_87_seed_b64u"))
        )
        assertEquals(us.str("kid"), signPair.pub.kid)
        assertEquals(us.str("ed25519_pub_b64u"), HybridPqCryptoEngine.b64urlEncode(signPair.pub.ed25519Public))
        assertEquals(us.str("ml_dsa_87_pub_b64u"), HybridPqCryptoEngine.b64urlEncode(signPair.pub.mlDsa87Public))
        assertEquals(2592, signPair.pub.mlDsa87Public.size)

        val ss = k.obj("server_sign")
        val srvPair = HybridPqCryptoEngine.signKeypairFromSeeds(
            HybridPqCryptoEngine.b64urlDecode(ss.str("ed25519_priv_b64u")),
            HybridPqCryptoEngine.b64urlDecode(ss.str("ml_dsa_87_seed_b64u"))
        )
        assertEquals(ss.str("kid"), srvPair.pub.kid)
        assertEquals(HybridPqCryptoEngine.SERVER_SIG_ALG, ss.str("alg"))
    }

    @Test
    fun argon2idMasterAndPassphraseKekMatchOracle() {
        val kat = loadKat()
        val a = kat.obj("argon2id")
        val salt = HybridPqCryptoEngine.b64urlDecode(a.str("salt_b64u"))
        assertEquals(32, salt.size)

        val master = HybridPqCryptoEngine.deriveArgon2idMaster(
            passphrase = a.str("passphrase_utf8"),
            salt = salt,
            memoryKiB = a.num("memory_kib").toInt(),
            iterations = a.num("time_cost").toInt(),
            parallelism = a.num("parallelism").toInt(),
            hashLen = a.num("hash_len").toInt()
        )
        assertEquals(a.str("expected_master_b64u"), HybridPqCryptoEngine.b64urlEncode(master))

        val kek = HybridPqCryptoEngine.derivePassphraseKek(master, salt)
        assertEquals(a.str("expected_passphrase_kek_b64u"), HybridPqCryptoEngine.b64urlEncode(kek))
    }

    @Test
    fun hkdfRecoveryWrapsBlindedIdsAndAll12ModuleKeysMatchOracle() {
        val kat = loadKat()
        val k = kat.obj("keys")
        val h = kat.obj("hkdf_sha3_256")
        val dekRoot = HybridPqCryptoEngine.b64urlDecode(k.str("dek_root_b64u"))
        val epochKey = HybridPqCryptoEngine.b64urlDecode(k.str("epoch_key_b64u"))
        val pwKek = HybridPqCryptoEngine.b64urlDecode(kat.obj("argon2id").str("expected_passphrase_kek_b64u"))

        // Recovery key (53-char Crockford Base32 + Mod-37)
        val rec = h.obj("recovery")
        val recRaw = HybridPqCryptoEngine.b64urlDecode(rec.str("raw_b64u"))
        assertEquals(rec.str("formatted_53char"), HybridPqCryptoEngine.encodeRecoveryKey(recRaw))
        assertArrayEquals(recRaw, HybridPqCryptoEngine.decodeRecoveryKey(rec.str("formatted_53char")))
        assertArrayEquals(recRaw, HybridPqCryptoEngine.decodeRecoveryKey(rec.str("formatted_53char").lowercase().replace("-", " ")))
        assertEquals(rec.str("fingerprint"), HybridPqCryptoEngine.recoveryKeyFingerprint(recRaw))

        val recKek = HybridPqCryptoEngine.deriveRecoveryKek(recRaw, HybridPqCryptoEngine.b64urlDecode(rec.str("salt_b64u")))
        assertEquals(rec.str("expected_recovery_kek_b64u"), HybridPqCryptoEngine.b64urlEncode(recKek))

        // Key wraps
        val kw = h.obj("key_wraps")
        val unwrappedDekPw = HybridPqCryptoEngine.aesGcmDecrypt(
            pwKek,
            HybridPqCryptoEngine.b64urlDecode(kw.str("wrapped_dek_nonce_b64u")),
            HybridPqCryptoEngine.b64urlDecode(kw.str("wrapped_dek_b64u")),
            kw.str("wrapped_dek_aad_utf8").toByteArray(StandardCharsets.UTF_8)
        )
        assertArrayEquals(dekRoot, unwrappedDekPw)

        val unwrappedDekRec = HybridPqCryptoEngine.aesGcmDecrypt(
            recKek,
            HybridPqCryptoEngine.b64urlDecode(kw.str("recovery_wrapped_dek_nonce_b64u")),
            HybridPqCryptoEngine.b64urlDecode(kw.str("recovery_wrapped_dek_b64u")),
            kw.str("recovery_wrapped_dek_aad_utf8").toByteArray(StandardCharsets.UTF_8)
        )
        assertArrayEquals(dekRoot, unwrappedDekRec)

        val unwrappedKb = HybridPqCryptoEngine.aesGcmDecrypt(
            dekRoot,
            HybridPqCryptoEngine.b64urlDecode(kw.str("wrapped_key_bundle_nonce_b64u")),
            HybridPqCryptoEngine.b64urlDecode(kw.str("wrapped_key_bundle_b64u")),
            kw.str("wrapped_key_bundle_aad_utf8").toByteArray(StandardCharsets.UTF_8)
        )
        val kbText = String(unwrappedKb, StandardCharsets.UTF_8)
        assertTrue(kbText.contains(k.obj("user_enc").str("kid")))

        // Blinded IDs
        val bi = h.obj("blind_id")
        val kBlind = HybridPqCryptoEngine.deriveBlindIdKey(dekRoot)
        assertEquals(bi.str("k_blind_b64u"), HybridPqCryptoEngine.b64urlEncode(kBlind))
        for (sampleAny in bi.arr("samples")) {
            @Suppress("UNCHECKED_CAST")
            val sample = sampleAny as Map<String, Any?>
            assertEquals(
                sample.str("blob_id"),
                HybridPqCryptoEngine.deriveBlindedBlobId(kBlind, sample.str("prefix"), sample.str("record_id"))
            )
        }

        // All 12 module Mode B record keys
        val expectedKeys = h.obj("expected_mode_b_record_keys_b64u")
        assertEquals(12, expectedKeys.size)
        for ((ns, expVal) in expectedKeys) {
            val derived = HybridPqCryptoEngine.deriveModeBRecordKey(epochKey, dekRoot, ns)
            assertEquals("Mismatch for namespace $ns", expVal as String, HybridPqCryptoEngine.b64urlEncode(derived))
        }
    }

    @Test
    fun hybridKemPqcvV1MessageSealedAndStreamMatchOracle() {
        val kat = loadKat()
        val k = kat.obj("keys")
        val encPair = HybridPqCryptoEngine.encKeypairFromSeeds(
            HybridPqCryptoEngine.b64urlDecode(k.obj("user_enc").str("x25519_priv_b64u")),
            HybridPqCryptoEngine.b64urlDecode(k.obj("user_enc").str("ml_kem_1024_seed_b64u"))
        )
        val signPair = HybridPqCryptoEngine.signKeypairFromSeeds(
            HybridPqCryptoEngine.b64urlDecode(k.obj("user_sign").str("ed25519_priv_b64u")),
            HybridPqCryptoEngine.b64urlDecode(k.obj("user_sign").str("ml_dsa_87_seed_b64u"))
        )
        val v = kat.obj("hybrid_kem_pqcv_v1")

        // Combiner & Message mode
        val m = v.obj("message_mode")
        val symKey = HybridPqCryptoEngine.deriveHybridKemKey(
            ssPqc = HybridPqCryptoEngine.b64urlDecode(m.str("ss_ml_kem_1024_b64u")),
            ssClassic = HybridPqCryptoEngine.b64urlDecode(m.str("ss_x25519_b64u")),
            salt = HybridPqCryptoEngine.b64urlDecode(m.str("salt_b64u")),
            ephX25519Pk = HybridPqCryptoEngine.b64urlDecode(m.str("eph_x25519_pub_b64u")),
            recipientX25519Pk = encPair.pub.x25519Public,
            mlKemCt = HybridPqCryptoEngine.b64urlDecode(m.str("ml_kem_1024_ct_b64u")),
            recipientMlKemPk = encPair.pub.mlKem1024Public
        )
        assertEquals(m.str("sym_key_b64u"), HybridPqCryptoEngine.b64urlEncode(symKey))

        val ptMsg = HybridPqCryptoEngine.pqcvDecryptMessage(
            HybridPqCryptoEngine.b64urlDecode(m.str("envelope_b64u")),
            encPair.priv,
            m.str("aad_utf8").toByteArray(StandardCharsets.UTF_8)
        )
        assertEquals(m.str("plaintext_utf8"), String(ptMsg, StandardCharsets.UTF_8))

        // Sealed mode
        val s = v.obj("sealed_mode")
        val ptSealed = HybridPqCryptoEngine.pqcvOpenSealed(
            HybridPqCryptoEngine.b64urlDecode(s.str("envelope_b64u")),
            encPair.priv,
            signPair.pub,
            s.str("aad_utf8").toByteArray(StandardCharsets.UTF_8)
        )
        assertEquals(s.str("plaintext_utf8"), String(ptSealed, StandardCharsets.UTF_8))

        // Fresh seal/open round-trip
        val freshSealed = HybridPqCryptoEngine.pqcvSeal("android-seal-ok".toByteArray(), encPair.pub, signPair.priv, "aad".toByteArray())
        assertEquals("android-seal-ok", String(HybridPqCryptoEngine.pqcvOpenSealed(freshSealed, encPair.priv, signPair.pub, "aad".toByteArray())))

        // Stream file mode
        val sf = v.obj("stream_file_mode")
        val archive = HybridPqCryptoEngine.b64urlDecode(sf.str("archive_b64u"))
        assertEquals(sf.str("archive_sha256"), HybridPqCryptoEngine.sha256Hex(archive))
        val restored = HybridPqCryptoEngine.pqcvDecryptStream(archive, encPair.priv)
        assertEquals(sf.str("plaintext_sha256"), HybridPqCryptoEngine.sha256Hex(restored))
        assertEquals(sf.str("plaintext_b64u"), HybridPqCryptoEngine.b64urlEncode(restored))
    }

    @Test
    fun encryptedEnvelopeV2ModeAAndModeBMatchOracle() {
        val kat = loadKat()
        val k = kat.obj("keys")
        val dekRoot = HybridPqCryptoEngine.b64urlDecode(k.str("dek_root_b64u"))
        val encPair = HybridPqCryptoEngine.encKeypairFromSeeds(
            HybridPqCryptoEngine.b64urlDecode(k.obj("user_enc").str("x25519_priv_b64u")),
            HybridPqCryptoEngine.b64urlDecode(k.obj("user_enc").str("ml_kem_1024_seed_b64u"))
        )

        // Mode A
        val ma = kat.obj("encrypted_envelope_v2_mode_a")
        val envA = envelopeFromMap(ma.obj("envelope"))
        assertFalse(envA.kemCiphertext.contains("="))
        assertEquals(1632, HybridPqCryptoEngine.b64urlDecode(envA.kemCiphertext).size)
        assertNotEquals(ma.str("wire_sha256"), envA.ciphertextSha256)
        assertEquals(ma.str("wire_sha256"), HybridPqCryptoEngine.sha256Hex(ma.str("wire_json_utf8").toByteArray(StandardCharsets.UTF_8)))

        val epochKey = HybridPqCryptoEngine.decryptEnvelopeV2ModeA(envA, encPair.priv)
        assertEquals(ma.str("plaintext_epoch_key_b64u"), HybridPqCryptoEngine.b64urlEncode(epochKey))

        // Mode B
        val mb = kat.obj("encrypted_envelope_v2_mode_b")
        val envB = envelopeFromMap(mb.obj("envelope"))
        assertEquals("", envB.kemCiphertext)
        assertNotEquals(mb.str("wire_sha256"), envB.ciphertextSha256)
        assertEquals(mb.str("wire_sha256"), HybridPqCryptoEngine.sha256Hex(mb.str("wire_json_utf8").toByteArray(StandardCharsets.UTF_8)))

        val ptB = HybridPqCryptoEngine.decryptEnvelopeV2ModeB(envB, epochKey, dekRoot)
        assertTrue(String(ptB, StandardCharsets.UTF_8).contains("Post-Quantum Milestone"))

        // Fresh Mode A & Mode B round-trips
        val freshA = HybridPqCryptoEngine.encryptEnvelopeV2ModeA("manifest", "ep_new", epochKey, encPair.pub, "2027-01-01T00:00:00Z")
        assertArrayEquals(epochKey, HybridPqCryptoEngine.decryptEnvelopeV2ModeA(freshA, encPair.priv))
        val freshB = HybridPqCryptoEngine.encryptEnvelopeV2ModeB("calendar", "evt_1", "hello".toByteArray(), "ep_new", epochKey, dekRoot, "2027-01-01T00:00:00Z")
        assertEquals("hello", String(HybridPqCryptoEngine.decryptEnvelopeV2ModeB(freshB, epochKey, dekRoot)))
    }

    @Test
    fun hybridSignatureHttpResponseAndSmsZk2RoundTrip() {
        val kat = loadKat()
        val k = kat.obj("keys")
        val signPair = HybridPqCryptoEngine.signKeypairFromSeeds(
            HybridPqCryptoEngine.b64urlDecode(k.obj("user_sign").str("ed25519_priv_b64u")),
            HybridPqCryptoEngine.b64urlDecode(k.obj("user_sign").str("ml_dsa_87_seed_b64u"))
        )
        val srvPair = HybridPqCryptoEngine.signKeypairFromSeeds(
            HybridPqCryptoEngine.b64urlDecode(k.obj("server_sign").str("ed25519_priv_b64u")),
            HybridPqCryptoEngine.b64urlDecode(k.obj("server_sign").str("ml_dsa_87_seed_b64u"))
        )

        val sigKat = kat.obj("hybrid_signature")
        val gen = sigKat.obj("general")
        val msg = gen.str("message_utf8").toByteArray(StandardCharsets.UTF_8)
        val sigBytes = HybridPqCryptoEngine.b64urlDecode(gen.str("signature_b64u"))
        assertEquals(4700, sigBytes.size)
        assertTrue(HybridPqCryptoEngine.verifyHybrid(msg, sigBytes, signPair.pub))
        assertFalse(HybridPqCryptoEngine.verifyHybrid(msg + byteArrayOf(1), sigBytes, signPair.pub))

        // Fresh sign/verify round-trip
        val freshSig = HybridPqCryptoEngine.signHybrid(msg, signPair.priv)
        assertEquals(4700, freshSig.size)
        assertTrue(HybridPqCryptoEngine.verifyHybrid(msg, freshSig, signPair.pub))

        // HTTP server response signature
        val http = sigKat.obj("http_server_response")
        val hdrs = http.obj("headers")
        val body = http.str("body_utf8").toByteArray(StandardCharsets.UTF_8)
        val okRes = ServerSignatureVerifier.verifyHybridResponseSignature(
            serverPub = srvPair.pub,
            algorithmHeader = hdrs.str("X-Server-Alg"),
            signatureBase64Url = hdrs.str("X-Server-Signature"),
            timestampHeader = hdrs.str("X-Server-Timestamp"),
            method = http.str("method"),
            pathWithQuery = http.str("path_with_query"),
            bodyBytes = body
        )
        assertTrue(okRes.detail, okRes.verified)

        val badRes = ServerSignatureVerifier.verifyHybridResponseSignature(
            serverPub = srvPair.pub,
            algorithmHeader = hdrs.str("X-Server-Alg"),
            signatureBase64Url = hdrs.str("X-Server-Signature"),
            timestampHeader = hdrs.str("X-Server-Timestamp"),
            method = http.str("method"),
            pathWithQuery = http.str("path_with_query"),
            bodyBytes = body + byteArrayOf(0x20)
        )
        assertFalse(badRes.verified)

        // SMS [ZK2] wire encryption round-trip
        val engine = HybridPqCryptoEngine()
        val wire = engine.encryptSmsWirePayload("shared-peer-secret", "Quantum SMS!")
        assertTrue(wire.startsWith("[ZK2:"))
        assertEquals("Quantum SMS!", engine.decryptSmsWirePayload("shared-peer-secret", wire))
        assertNotNull(HybridPqCryptoEngine.b64urlDecode(wire.substring(5, wire.length - 1)))
    }

    /** Minimal RFC 8259 JSON parser for pure-JVM unit tests (no org.json dependency). */
    private class MiniJsonParser(private val s: String) {
        private var pos = 0

        fun parse(): Any? {
            skipWs()
            return parseValue()
        }

        private fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        private fun parseValue(): Any? {
            skipWs()
            return when (val c = s[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { pos += 4; true }
                'f' -> { pos += 5; false }
                'n' -> { pos += 4; null }
                else -> if (c == '-' || c.isDigit()) parseNumber() else error("Unexpected '$c' at $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (s[pos] == '}') { pos++; return map }
            while (true) {
                skipWs()
                val k = parseString()
                skipWs()
                require(s[pos++] == ':')
                map[k] = parseValue()
                skipWs()
                val ch = s[pos++]
                if (ch == '}') return map
                require(ch == ',')
            }
        }

        private fun parseArray(): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (s[pos] == ']') { pos++; return list }
            while (true) {
                list.add(parseValue())
                skipWs()
                val ch = s[pos++]
                if (ch == ']') return list
                require(ch == ',')
            }
        }

        private fun parseString(): String {
            require(s[pos++] == '"')
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    when (val e = s[pos++]) {
                        '"', '\\', '/' -> sb.append(e)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            sb.append(s.substring(pos, pos + 4).toInt(16).toChar())
                            pos += 4
                        }
                        else -> error("Invalid escape \\$e")
                    }
                } else {
                    sb.append(c)
                }
            }
            error("Unterminated string")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (s[pos] == '-') pos++
            while (pos < s.length && s[pos].isDigit()) pos++
            var isFloat = false
            if (pos < s.length && s[pos] == '.') { isFloat = true; pos++; while (pos < s.length && s[pos].isDigit()) pos++ }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                isFloat = true; pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                while (pos < s.length && s[pos].isDigit()) pos++
            }
            val token = s.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLong()
        }
    }
}

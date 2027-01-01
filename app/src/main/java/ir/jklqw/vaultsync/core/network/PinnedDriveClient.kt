package ir.jklqw.vaultsync.core.network

import android.content.Context
import ir.jklqw.vaultsync.core.crypto.HybridPqCryptoEngine
import ir.jklqw.vaultsync.core.crypto.ServerSignatureVerifier
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.model.BlobUploadDescriptor
import ir.jklqw.vaultsync.firewall.VaultFirewallVpnService
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class DriveBlobMeta(
    val blobId: String,
    val dataType: String,
    val blobKind: String,
    val ciphertextSha256: String,
    val etag: String,
    val updatedAt: String,
    val sizeBytes: Long
)

data class DriveBlobResult(
    val data: ByteArray,
    val etag: String,
    val dataType: String,
    val ciphertextSha256: String
)

interface DriveTransport {
    val name: String
    fun listBlobs(prefix: String, dataTypeFilter: String? = null): List<DriveBlobMeta>
    fun getBlob(blobId: String): DriveBlobResult?
    fun putBlob(
        blobId: String,
        data: ByteArray,
        descriptor: BlobUploadDescriptor,
        expectedEtag: String? = null
    ): String
    fun deleteBlob(blobId: String, expectedEtag: String? = null)
    fun fetchServerPublicKeyJson(): String? = null
    fun getVaultBootstrap(): Pair<String, String>? = null
    fun putVaultBootstrap(bootstrapJson: String, expectedEtag: String? = null): String = ""
}

/**
 * Local offline-safe Drive simulator storing encrypted blobs under `filesDir/mock_drive`.
 * Mirrors the real server's contract:
 * - Verifies `SHA256(data) == descriptor.ciphertextSha256` on PUT (rejects corrupted payloads!)
 * - Stores explicit `dataType`, `blobKind`, and `ciphertextSha256` in sidecar metadata
 * - Verifies integrity on GET before returning bytes to the client
 */
class LocalMockDriveTransport(context: Context) : DriveTransport {
    override val name: String = "LocalMockDrive (SHA-256 Verified Local Sandbox)"
    private val rootDir = File(context.applicationContext.filesDir, "mock_drive").apply { mkdirs() }

    private fun blobFile(blobId: String): File = File(rootDir, blobId.replace("/", "__"))
    private fun metaFile(blobId: String): File = File(rootDir, "${blobId.replace("/", "__")}.meta.json")

    override fun listBlobs(prefix: String, dataTypeFilter: String?): List<DriveBlobMeta> {
        val out = ArrayList<DriveBlobMeta>()
        val files = rootDir.listFiles() ?: return out
        for (f in files) {
            if (!f.name.endsWith(".meta.json")) continue
            val meta = JSONObject(f.readText(StandardCharsets.UTF_8))
            val blobId = meta.getString("blobId")
            val dt = meta.optString("dataType", "unknown")
            if (!blobId.startsWith(prefix)) continue
            if (dataTypeFilter != null && dt != dataTypeFilter) continue
            out.add(
                DriveBlobMeta(
                    blobId = blobId,
                    dataType = dt,
                    blobKind = meta.optString("blobKind", "record"),
                    ciphertextSha256 = meta.optString("ciphertextSha256", ""),
                    etag = meta.getString("etag"),
                    updatedAt = meta.getString("updatedAt"),
                    sizeBytes = meta.getLong("sizeBytes")
                )
            )
        }
        return out.sortedBy { it.blobId }
    }

    override fun getBlob(blobId: String): DriveBlobResult? {
        val bf = blobFile(blobId)
        val mf = metaFile(blobId)
        if (!bf.exists() || !mf.exists()) return null
        val meta = JSONObject(mf.readText(StandardCharsets.UTF_8))
        val data = bf.readBytes()
        val expectedHash = meta.optString("ciphertextSha256", "")
        if (expectedHash.isNotBlank()) {
            val actual = ZeroKnowledgeCrypto.toHex(ZeroKnowledgeCrypto.sha256(data))
            if (!actual.equals(expectedHash, ignoreCase = true)) {
                throw SecurityException("CORRUPT_BLOB: Local Drive SHA-256 mismatch for $blobId")
            }
        }
        return DriveBlobResult(
            data = data,
            etag = meta.getString("etag"),
            dataType = meta.optString("dataType", "unknown"),
            ciphertextSha256 = expectedHash
        )
    }

    override fun putBlob(
        blobId: String,
        data: ByteArray,
        descriptor: BlobUploadDescriptor,
        expectedEtag: String?
    ): String {
        // Server-side integrity check: verify client-provided SHA-256 matches exact received bytes
        val computedHash = ZeroKnowledgeCrypto.toHex(ZeroKnowledgeCrypto.sha256(data))
        if (!computedHash.equals(descriptor.ciphertextSha256, ignoreCase = true)) {
            throw SecurityException("HASH_MISMATCH: Server rejected corrupted upload for $blobId")
        }

        val mf = metaFile(blobId)
        if (expectedEtag != null && mf.exists()) {
            val existing = JSONObject(mf.readText(StandardCharsets.UTF_8)).getString("etag")
            if (existing != expectedEtag) {
                throw IllegalStateException("SYNC_CONFLICT: ETag mismatch on Drive.")
            }
        }

        val newEtag = "etag_${UUID.randomUUID().toString().take(12)}"
        blobFile(blobId).writeBytes(data)
        val meta = JSONObject()
            .put("blobId", blobId)
            .put("dataType", descriptor.dataType)
            .put("blobKind", descriptor.blobKind.wireValue)
            .put("ciphertextSha256", computedHash)
            .put("etag", newEtag)
            .put("updatedAt", Instant.now().toString())
            .put("sizeBytes", data.size.toLong())
        if (descriptor.chunkIndex != null) meta.put("chunkIndex", descriptor.chunkIndex)
        if (descriptor.totalChunks != null) meta.put("totalChunks", descriptor.totalChunks)
        mf.writeText(meta.toString(), StandardCharsets.UTF_8)
        return newEtag
    }

    override fun deleteBlob(blobId: String, expectedEtag: String?) {
        val mf = metaFile(blobId)
        if (expectedEtag != null && mf.exists()) {
            val existing = JSONObject(mf.readText(StandardCharsets.UTF_8)).getString("etag")
            if (existing != expectedEtag) {
                throw IllegalStateException("SYNC_CONFLICT: ETag mismatch on Drive.")
            }
        }
        blobFile(blobId).delete()
        mf.delete()
    }
}

/**
 * Strictly pinned HTTPS Drive client with explicit `X-Vault-Data-Type` + `X-Ciphertext-SHA256`
 * integrity protocol and 4 network barriers:
 * 1. HTTPS-only + allowedHosts + no redirects
 * 2. DNS IP allowlist + VpnService.protectIfAllowed
 * 3. TLS Certificate SPKI SHA-256 Pinning
 * 4. Server Response Cryptographic Signature (`X-Server-Signature`)
 */
class PinnedHttpsDriveTransport(
    private val configProvider: () -> AllowedServerConfig
) : DriveTransport {

    override val name: String = "PinnedHttpsDrive (TLS Pin + SHA-256 + Server Sig)"

    private data class HttpResp(
        val code: Int,
        val bytes: ByteArray,
        val etag: String,
        val dataType: String,
        val ciphertextSha256: String
    )

    override fun listBlobs(prefix: String, dataTypeFilter: String?): List<DriveBlobMeta> {
        val encPrefix = URLEncoder.encode(prefix, "UTF-8")
        val typeQuery = if (dataTypeFilter != null) {
            "&dataType=${URLEncoder.encode(dataTypeFilter, "UTF-8")}"
        } else ""
        val resp = execute("GET", "/api/v1/blobs?prefix=$encPrefix$typeQuery", null, null, null)
        if (resp.code !in 200..299) throw IllegalStateException("Drive listBlobs failed (${resp.code})")
        val arr = JSONArray(String(resp.bytes, StandardCharsets.UTF_8))
        val out = ArrayList<DriveBlobMeta>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                DriveBlobMeta(
                    blobId = o.getString("blobId"),
                    dataType = o.optString("dataType", "unknown"),
                    blobKind = o.optString("blobKind", "record"),
                    ciphertextSha256 = o.optString("ciphertextSha256", ""),
                    etag = o.optString("etag", ""),
                    updatedAt = o.optString("updatedAt", ""),
                    sizeBytes = o.optLong("sizeBytes", 0L)
                )
            )
        }
        return out
    }

    override fun getBlob(blobId: String): DriveBlobResult? {
        val safePath = encodeBlobPathSegments(blobId)
        val resp = execute("GET", "/api/v1/blobs/$safePath", null, null, null)
        if (resp.code == 404) return null
        if (resp.code !in 200..299) throw IllegalStateException("Drive getBlob failed (${resp.code})")

        // Client-side integrity verification against server-declared wire SHA-256 header
        if (resp.ciphertextSha256.isNotBlank()) {
            val actualHash = HybridPqCryptoEngine.sha256Hex(resp.bytes)
            if (!HybridPqCryptoEngine.constantTimeEqualsAscii(actualHash, resp.ciphertextSha256.lowercase())) {
                TrafficAuditLog.record(
                    "PINNED_CLIENT", blobId, "SHA256", TrafficVerdict.BLOCKED,
                    "Downloaded blob hash mismatch! Possible corruption or tampering."
                )
                throw SecurityException("CORRUPT_BLOB: Downloaded SHA-256 mismatch for $blobId")
            }
        }

        return DriveBlobResult(
            data = resp.bytes,
            etag = resp.etag,
            dataType = resp.dataType,
            ciphertextSha256 = resp.ciphertextSha256
        )
    }

    override fun putBlob(
        blobId: String,
        data: ByteArray,
        descriptor: BlobUploadDescriptor,
        expectedEtag: String?
    ): String {
        val safePath = encodeBlobPathSegments(blobId)
        val resp = execute("PUT", "/api/v1/blobs/$safePath", data, descriptor, expectedEtag)
        if (resp.code == 412) throw IllegalStateException("SYNC_CONFLICT: ETag mismatch on Drive.")
        if (resp.code == 400 || resp.code == 422) {
            throw SecurityException("HASH_MISMATCH: Drive rejected blob integrity hash (${resp.code}).")
        }
        if (resp.code !in 200..299) throw IllegalStateException("Drive putBlob failed (${resp.code})")
        return resp.etag
    }

    override fun deleteBlob(blobId: String, expectedEtag: String?) {
        val safePath = encodeBlobPathSegments(blobId)
        val resp = execute("DELETE", "/api/v1/blobs/$safePath", null, null, expectedEtag)
        if (resp.code == 412) throw IllegalStateException("SYNC_CONFLICT: ETag mismatch on Drive.")
        if (resp.code !in 200..299 && resp.code != 404) {
            throw IllegalStateException("Drive deleteBlob failed (${resp.code})")
        }
    }

    override fun fetchServerPublicKeyJson(): String? {
        val resp = execute("GET", "/api/v1/vault/server-public-key", null, null, null)
        if (resp.code !in 200..299) return null
        return String(resp.bytes, StandardCharsets.UTF_8)
    }

    override fun getVaultBootstrap(): Pair<String, String>? {
        val resp = execute("GET", "/api/v1/vault/bootstrap", null, null, null)
        if (resp.code == 404) return null
        if (resp.code !in 200..299) throw IllegalStateException("getVaultBootstrap failed (${resp.code})")
        return String(resp.bytes, StandardCharsets.UTF_8) to resp.etag
    }

    override fun putVaultBootstrap(bootstrapJson: String, expectedEtag: String?): String {
        val body = bootstrapJson.toByteArray(StandardCharsets.UTF_8)
        val wireSha = HybridPqCryptoEngine.sha256Hex(body)
        val resp = execute(
            "PUT",
            "/api/v1/vault/bootstrap",
            body,
            BlobUploadDescriptor(
                dataType = "manifest",
                blobKind = ir.jklqw.vaultsync.core.model.BlobKind.MANIFEST,
                ciphertextSha256 = wireSha
            ),
            expectedEtag,
            contentTypeOverride = "application/json"
        )
        if (resp.code == 412) throw IllegalStateException("SYNC_CONFLICT: ETag mismatch on bootstrap.")
        if (resp.code == 400 || resp.code == 422) {
            throw SecurityException("Bootstrap rejected (${resp.code})")
        }
        if (resp.code !in 200..299) throw IllegalStateException("putVaultBootstrap failed (${resp.code})")
        return resp.etag
    }

    private fun encodeBlobPathSegments(blobId: String): String =
        blobId.split("/").joinToString("/") { seg ->
            URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
        }

    private fun execute(
        method: String,
        path: String,
        body: ByteArray?,
        descriptor: BlobUploadDescriptor?,
        expectedEtag: String?,
        contentTypeOverride: String? = null
    ): HttpResp {
        val cfg = configProvider()
        val url = URL("${cfg.driveBaseUrl.trimEnd('/')}$path")

        if (!url.protocol.equals("https", ignoreCase = true)) {
            TrafficAuditLog.record("PINNED_CLIENT", url.toString(), "HTTP", TrafficVerdict.BLOCKED, "Rejected non-HTTPS URL.")
            throw SecurityException("Cleartext HTTP is strictly forbidden.")
        }
        val host = url.host.lowercase()
        if (host !in cfg.allowedHosts) {
            TrafficAuditLog.record("PINNED_CLIENT", host, "TLS", TrafficVerdict.BLOCKED, "Host not in allowedHosts policy.")
            throw SecurityException("Blocked connection to unauthorized host: $host")
        }

        val resolvedAddrs = InetAddress.getAllByName(host)
        val allowedAddr = resolvedAddrs.firstOrNull { addr ->
            val ip = addr.hostAddress.orEmpty()
            cfg.allowedIps.isEmpty() || ip in cfg.allowedIps
        } ?: run {
            val found = resolvedAddrs.joinToString { it.hostAddress.orEmpty() }
            TrafficAuditLog.record("PINNED_CLIENT", "$host ($found)", "DNS", TrafficVerdict.BLOCKED, "Resolved IP not allowlisted.")
            throw SecurityException("Blocked connection: resolved IP ($found) is not allowlisted.")
        }

        val targetIp = allowedAddr.hostAddress.orEmpty()
        val conn = (url.openConnection() as HttpsURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = false
            sslSocketFactory = createPinnedProtectedSocketFactory(cfg, allowedAddr, targetIp)
            if (cfg.authToken.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer ${cfg.authToken}")
            }
            if (expectedEtag != null) {
                setRequestProperty("If-Match", expectedEtag)
            }
            if (descriptor != null) {
                setRequestProperty("X-Vault-Data-Type", descriptor.dataType)
                setRequestProperty("X-Blob-Kind", descriptor.blobKind.wireValue)
                setRequestProperty("X-Ciphertext-SHA256", descriptor.ciphertextSha256)
                if (descriptor.chunkIndex != null) {
                    setRequestProperty("X-Chunk-Index", descriptor.chunkIndex.toString())
                }
                if (descriptor.totalChunks != null) {
                    setRequestProperty("X-Chunk-Total", descriptor.totalChunks.toString())
                }
            }
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", contentTypeOverride ?: "application/octet-stream")
                setFixedLengthStreamingMode(body.size)
            }
        }

        try {
            if (body != null) {
                conn.outputStream.use { it.write(body) }
            }

            val code = conn.responseCode

            if (cfg.spkiSha256Pins.isNotEmpty()) {
                val matched = conn.serverCertificates.any { cert ->
                    val x509 = cert as? X509Certificate ?: return@any false
                    val spkiHash = ZeroKnowledgeCrypto.toBase64(
                        ZeroKnowledgeCrypto.sha256(x509.publicKey.encoded)
                    )
                    spkiHash in cfg.spkiSha256Pins
                }
                if (!matched) {
                    TrafficAuditLog.record("PINNED_CLIENT", "$host ($targetIp)", "TLS", TrafficVerdict.BLOCKED, "TLS SPKI pin mismatch!")
                    throw SecurityException("TLS Certificate Pinning verification failed for $host.")
                }
            }

            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respBytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            val etag = conn.getHeaderField("ETag").orEmpty()
            val respType = conn.getHeaderField("X-Vault-Data-Type").orEmpty()
            val respSha = conn.getHeaderField("X-Ciphertext-SHA256").orEmpty()

            val verifyKeyMaterial = cfg.serverSignPublicKeyJson.ifBlank { cfg.serverPublicKeyBase64 }
            if (verifyKeyMaterial.isNotBlank()) {
                val sigResult = ServerSignatureVerifier.verifyResponseSignature(
                    publicKeyBase64 = verifyKeyMaterial,
                    algorithmHeader = conn.getHeaderField("X-Server-Alg"),
                    signatureBase64 = conn.getHeaderField("X-Server-Signature"),
                    timestampHeader = conn.getHeaderField("X-Server-Timestamp"),
                    method = method,
                    path = path,
                    bodyBytes = respBytes
                )
                TrafficAuditLog.record(
                    "PINNED_CLIENT",
                    "$host$path",
                    "SIG",
                    when {
                        sigResult.verified -> TrafficVerdict.SIGNATURE_OK
                        cfg.strictSignatureCheck -> TrafficVerdict.BLOCKED
                        else -> TrafficVerdict.SIGNATURE_WARN
                    },
                    sigResult.detail
                )
                if (!sigResult.verified && cfg.strictSignatureCheck) {
                    throw SecurityException("Strict server signature verification failed: ${sigResult.detail}")
                }
            }

            val typeTag = descriptor?.dataType?.let { " [$it]" } ?: ""
            TrafficAuditLog.record(
                "PINNED_CLIENT", "$host ($targetIp)", "HTTPS", TrafficVerdict.ALLOWED,
                "$method $path$typeTag -> HTTP $code (${respBytes.size} B)"
            )
            return HttpResp(code, respBytes, etag, respType, respSha)
        } finally {
            conn.disconnect()
        }
    }

    private fun createPinnedProtectedSocketFactory(
        cfg: AllowedServerConfig,
        pinnedAddress: InetAddress,
        targetIp: String
    ): SSLSocketFactory {
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, null, null)
        val delegate = sslContext.socketFactory

        return object : SSLSocketFactory() {
            override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
            override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

            private fun openProtectedRawSocket(port: Int): Socket {
                val raw = Socket()
                if (!VaultFirewallVpnService.protectIfAllowed(raw, targetIp, cfg.allowedIps)) {
                    raw.close()
                    throw SecurityException("Firewall refused socket protection for $targetIp")
                }
                raw.connect(InetSocketAddress(pinnedAddress, port), 15_000)
                return raw
            }

            override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket =
                delegate.createSocket(s, host, port, autoClose)
            override fun createSocket(host: String, port: Int): Socket =
                (delegate.createSocket(openProtectedRawSocket(port), host, port, true) as SSLSocket)
            override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
                createSocket(host, port)
            override fun createSocket(host: InetAddress, port: Int): Socket =
                createSocket(host.hostName, port)
            override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
                createSocket(address.hostName, port)
        }
    }
}

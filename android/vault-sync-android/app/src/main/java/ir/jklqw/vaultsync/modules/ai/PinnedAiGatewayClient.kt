package ir.jklqw.vaultsync.modules.ai

import ir.jklqw.vaultsync.core.crypto.ServerSignatureVerifier
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.model.AiChatMessage
import ir.jklqw.vaultsync.core.network.AllowedServerConfig
import ir.jklqw.vaultsync.core.network.TrafficAuditLog
import ir.jklqw.vaultsync.core.network.TrafficVerdict
import ir.jklqw.vaultsync.firewall.VaultFirewallVpnService
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class AiCompletionResponse(
    val replyText: String,
    val modelUsed: String
)

interface AiGatewayClient {
    fun complete(
        threadId: String,
        model: String,
        systemPrompt: String,
        history: List<AiChatMessage>
    ): AiCompletionResponse
}

/**
 * Offline zero-network AI simulator active while `useLocalMockAi = true`.
 * Lets you test multiple separate AI threads inside Messenger with 0 bytes sent.
 */
class LocalMockAiGatewayClient : AiGatewayClient {
    override fun complete(
        threadId: String,
        model: String,
        systemPrompt: String,
        history: List<AiChatMessage>
    ): AiCompletionResponse {
        val lastUserMsg = history.lastOrNull { it.role == "user" }?.content.orEmpty()
        val reply = buildString {
            append("[پاسخ آزمایشی AI سایت • حالت آفلاین]\n")
            append("پیام شما در این ترد مستقل (${threadId.take(10)}) دریافت و رمزنگاری شد:\n")
            append("«${lastUserMsg.take(180)}»\n\n")
            append("برای اتصال به AI واقعی سایت خودتان، در تب Drive آدرس سرور AI و IP مجاز را تنظیم کرده و گزینه حالت آفلاین AI را خاموش کنید.")
        }
        return AiCompletionResponse(replyText = reply, modelUsed = "$model (mock)")
    }
}

/**
 * Strictly pinned HTTPS client to YOUR OWN website's AI chat API.
 * Enforces the exact same 4 barriers as `PinnedHttpsDriveTransport`:
 * 1. HTTPS-only + allowedHosts + no redirects
 * 2. DNS IP allowlist + VpnService.protectIfAllowed
 * 3. TLS SPKI SHA-256 certificate pinning
 * 4. Optional X-Server-Signature verification
 *
 * Expected JSON Request (`POST <aiBaseUrl><aiEndpointPath>`):
 * {
 *   "threadId": "ai_...",
 *   "model": "ecosystem-default",
 *   "messages": [{ "role": "system"|"user"|"assistant", "content": "..." }]
 * }
 *
 * Expected JSON Response (supports both custom `{ "reply": "..." }` and OpenAI-compatible
 * `{ "choices": [{ "message": { "content": "..." } }] }`):
 */
class PinnedHttpsAiGatewayClient(
    private val configProvider: () -> AllowedServerConfig
) : AiGatewayClient {

    override fun complete(
        threadId: String,
        model: String,
        systemPrompt: String,
        history: List<AiChatMessage>
    ): AiCompletionResponse {
        val cfg = configProvider()
        val path = if (cfg.aiEndpointPath.startsWith("/")) cfg.aiEndpointPath else "/${cfg.aiEndpointPath}"
        val url = URL("${cfg.aiBaseUrl.trimEnd('/')}$path")

        if (!url.protocol.equals("https", ignoreCase = true)) {
            TrafficAuditLog.record("PINNED_AI", url.toString(), "HTTP", TrafficVerdict.BLOCKED, "Non-HTTPS AI URL blocked.")
            throw SecurityException("AI Gateway must use HTTPS.")
        }

        val host = url.host.lowercase()
        if (host !in cfg.allowedHosts) {
            TrafficAuditLog.record("PINNED_AI", host, "TLS", TrafficVerdict.BLOCKED, "AI host not in allowedHosts.")
            throw SecurityException("Blocked AI request to unauthorized host: $host")
        }

        val resolvedAddrs = InetAddress.getAllByName(host)
        val allowedAddr = resolvedAddrs.firstOrNull { addr ->
            val ip = addr.hostAddress.orEmpty()
            cfg.allowedIps.isEmpty() || ip in cfg.allowedIps
        } ?: run {
            val found = resolvedAddrs.joinToString { it.hostAddress.orEmpty() }
            TrafficAuditLog.record("PINNED_AI", "$host ($found)", "DNS", TrafficVerdict.BLOCKED, "AI IP not allowlisted.")
            throw SecurityException("Blocked AI request: resolved IP ($found) is not allowlisted.")
        }

        val messagesArr = JSONArray()
        if (systemPrompt.isNotBlank()) {
            messagesArr.put(JSONObject().put("role", "system").put("content", systemPrompt))
        }
        history.forEach { msg ->
            messagesArr.put(JSONObject().put("role", msg.role).put("content", msg.content))
        }

        val reqBody = JSONObject()
            .put("threadId", threadId)
            .put("model", model.ifBlank { cfg.aiModelName })
            .put("messages", messagesArr)
            .toString()
            .toByteArray(StandardCharsets.UTF_8)

        val targetIp = allowedAddr.hostAddress.orEmpty()
        val conn = (url.openConnection() as HttpsURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = false
            doOutput = true
            sslSocketFactory = createProtectedSocketFactory(cfg, allowedAddr, targetIp)
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (cfg.authToken.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer ${cfg.authToken}")
            }
            setFixedLengthStreamingMode(reqBody.size)
        }

        try {
            conn.outputStream.use { it.write(reqBody) }
            val code = conn.responseCode

            if (cfg.spkiSha256Pins.isNotEmpty()) {
                val matched = conn.serverCertificates.any { cert ->
                    val x509 = cert as? X509Certificate ?: return@any false
                    val pin = ZeroKnowledgeCrypto.toBase64(ZeroKnowledgeCrypto.sha256(x509.publicKey.encoded))
                    pin in cfg.spkiSha256Pins
                }
                if (!matched) {
                    TrafficAuditLog.record("PINNED_AI", "$host ($targetIp)", "TLS", TrafficVerdict.BLOCKED, "TLS pin mismatch.")
                    throw SecurityException("TLS Certificate Pinning failed for AI host $host.")
                }
            }

            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respBytes = stream?.use { it.readBytes() } ?: ByteArray(0)

            if (cfg.serverPublicKeyBase64.isNotBlank()) {
                val sigRes = ServerSignatureVerifier.verifyResponseSignature(
                    publicKeyBase64 = cfg.serverPublicKeyBase64,
                    algorithmHeader = conn.getHeaderField("X-Server-Alg"),
                    signatureBase64 = conn.getHeaderField("X-Server-Signature"),
                    timestampHeader = conn.getHeaderField("X-Server-Timestamp"),
                    method = "POST",
                    path = path,
                    bodyBytes = respBytes
                )
                TrafficAuditLog.record(
                    "PINNED_AI",
                    "$host$path",
                    "SIG",
                    when {
                        sigRes.verified -> TrafficVerdict.SIGNATURE_OK
                        cfg.strictSignatureCheck -> TrafficVerdict.BLOCKED
                        else -> TrafficVerdict.SIGNATURE_WARN
                    },
                    sigRes.detail
                )
                if (!sigRes.verified && cfg.strictSignatureCheck) {
                    throw SecurityException("Strict AI server signature check failed: ${sigRes.detail}")
                }
            }

            if (code !in 200..299) {
                throw IllegalStateException("AI Gateway returned HTTP $code")
            }

            TrafficAuditLog.record("PINNED_AI", "$host ($targetIp)", "HTTPS", TrafficVerdict.ALLOWED, "POST $path -> HTTP $code")

            val json = JSONObject(String(respBytes, StandardCharsets.UTF_8))
            val reply = when {
                json.has("reply") -> json.getString("reply")
                json.has("content") -> json.getString("content")
                json.has("choices") -> {
                    val choices = json.getJSONArray("choices")
                    if (choices.length() > 0) {
                        choices.getJSONObject(0).getJSONObject("message").getString("content")
                    } else ""
                }
                else -> json.toString()
            }
            val modelUsed = json.optString("model", model)
            return AiCompletionResponse(replyText = reply, modelUsed = modelUsed)
        } finally {
            conn.disconnect()
        }
    }

    private fun createProtectedSocketFactory(
        cfg: AllowedServerConfig,
        pinnedAddress: InetAddress,
        targetIp: String
    ): SSLSocketFactory {
        val ctx = SSLContext.getInstance("TLS").apply { init(null, null, null) }
        val delegate = ctx.socketFactory
        return object : SSLSocketFactory() {
            override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
            override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

            private fun openRaw(port: Int): Socket {
                val raw = Socket()
                if (!VaultFirewallVpnService.protectIfAllowed(raw, targetIp, cfg.allowedIps)) {
                    raw.close()
                    throw SecurityException("Firewall refused AI socket for $targetIp")
                }
                raw.connect(InetSocketAddress(pinnedAddress, port), 20_000)
                return raw
            }

            override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket =
                delegate.createSocket(s, host, port, autoClose)
            override fun createSocket(host: String, port: Int): Socket =
                (delegate.createSocket(openRaw(port), host, port, true) as SSLSocket)
            override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
                createSocket(host, port)
            override fun createSocket(host: InetAddress, port: Int): Socket =
                createSocket(host.hostName, port)
            override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
                createSocket(address.hostName, port)
        }
    }
}

package ir.jklqw.vaultsync

import ir.jklqw.vaultsync.core.network.ReleaseConfigResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64

class ReleaseConfigResolverTest {

    private val samplePubJson =
        """{"alg":"HYBRID-MLDSA87-ED25519","kid":"0123456789abcdef","ed25519PublicKey":"AAAA","mlDsa87PublicKey":"BBBB"}"""
    private val samplePubB64u: String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(samplePubJson.toByteArray(StandardCharsets.UTF_8))

    @Test
    fun debugAndUnconfiguredReleaseStaySandboxSafe() {
        val debugCfg = ReleaseConfigResolver.resolveDefaults(
            isDebug = true,
            prodDriveUrl = "https://drive.example.com",
            prodAiUrl = "",
            prodAllowedHostsCsv = "drive.example.com",
            prodSpkiPinsCsv = "pin1=",
            prodServerPubKeyB64u = samplePubB64u,
            prodStrictSig = true,
            prodAuthBoundBio = true
        )
        assertTrue(debugCfg.useLocalMockDrive)
        assertFalse(debugCfg.strictSignatureCheck)
        assertFalse(debugCfg.authBoundBiometric)

        val unconfiguredRelease = ReleaseConfigResolver.resolveDefaults(
            isDebug = false,
            prodDriveUrl = "",
            prodAiUrl = "",
            prodAllowedHostsCsv = "",
            prodSpkiPinsCsv = "",
            prodServerPubKeyB64u = "",
            prodStrictSig = false,
            prodAuthBoundBio = false
        )
        assertTrue(unconfiguredRelease.useLocalMockDrive)
        assertFalse(unconfiguredRelease.strictSignatureCheck)
    }

    @Test
    fun configuredReleaseDecodesServerPubKeyAndEnablesStrictDefaults() {
        val cfg = ReleaseConfigResolver.resolveDefaults(
            isDebug = false,
            prodDriveUrl = "https://drive.prod.example/",
            prodAiUrl = "https://ai.prod.example/",
            prodAllowedHostsCsv = "drive.prod.example, AI.PROD.EXAMPLE",
            prodSpkiPinsCsv = "pinPrimary==, pinBackup==",
            prodServerPubKeyB64u = samplePubB64u,
            prodStrictSig = true,
            prodAuthBoundBio = true
        )
        assertFalse(cfg.useLocalMockDrive)
        assertEquals("https://drive.prod.example", cfg.driveBaseUrl)
        assertEquals("https://ai.prod.example", cfg.aiBaseUrl)
        assertEquals(setOf("drive.prod.example", "ai.prod.example"), cfg.allowedHosts)
        assertEquals(setOf("pinPrimary==", "pinBackup=="), cfg.spkiSha256Pins)
        assertEquals("0123456789abcdef", cfg.serverKeyKid)
        assertEquals(samplePubJson, cfg.serverSignPublicKeyJson)
        assertTrue(cfg.strictSignatureCheck)
        assertTrue(cfg.authBoundBiometric)
    }

    @Test
    fun invalidPubKeyBundleFailsClosedWithoutCrashing() {
        assertNull(ReleaseConfigResolver.decodeServerPubKeyB64u("!!!not-base64!!!"))
        assertNull(
            ReleaseConfigResolver.decodeServerPubKeyB64u(
                Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"BAD\"}".toByteArray())
            )
        )
        assertNotNull(ReleaseConfigResolver.decodeServerPubKeyB64u(samplePubB64u))

        val cfg = ReleaseConfigResolver.resolveDefaults(
            isDebug = false,
            prodDriveUrl = "https://drive.prod.example",
            prodAiUrl = "",
            prodAllowedHostsCsv = "drive.prod.example",
            prodSpkiPinsCsv = "",
            prodServerPubKeyB64u = "not-valid-bundle",
            prodStrictSig = true,
            prodAuthBoundBio = true
        )
        assertEquals("", cfg.serverSignPublicKeyJson)
        assertEquals("", cfg.serverKeyKid)
        assertFalse(cfg.strictSignatureCheck)
    }
}

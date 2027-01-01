package ir.jklqw.vaultsync.core.crypto

import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore wrapper + Native Biometric / Passkey / Device Credential Prompt.
 * - Zero third-party dependencies, 0 trackers, 100% local on-device.
 * - Wraps the Master Passphrase inside AndroidKeyStore AES-256-GCM so when the user unlocks
 *   their phone with Fingerprint / Face / Passkey (`ACTION_USER_PRESENT`), the VaultSync Launcher
 *   unlocks automatically without prompting for a separate password.
 */
class BiometricPasskeyStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hasEnrolledPassphrase(): Boolean =
        !prefs.getString(KEY_CIPHER, null).isNullOrBlank() &&
            !prefs.getString(KEY_IV, null).isNullOrBlank()

    fun isDeviceSecure(): Boolean {
        val km = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return km.isDeviceSecure
    }

    fun isKeyguardLocked(): Boolean {
        val km = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return km.isKeyguardLocked
    }

    fun savePassphrase(passphrase: String): Boolean {
        val clean = passphrase.trim()
        if (clean.length < 6) return false
        return try {
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val encrypted = cipher.doFinal(clean.toByteArray(Charsets.UTF_8))
            val iv = cipher.iv
            prefs.edit()
                .putString(KEY_CIPHER, Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .putString(KEY_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                .apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun unwrapPassphrase(): String? {
        val encB64 = prefs.getString(KEY_CIPHER, null) ?: return null
        val ivB64 = prefs.getString(KEY_IV, null) ?: return null
        return try {
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            val plain = cipher.doFinal(Base64.decode(encB64, Base64.NO_WRAP))
            String(plain, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun clear() {
        prefs.edit().clear().apply()
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
            ks.load(null)
            if (ks.containsAlias(KEY_ALIAS)) {
                ks.deleteEntry(KEY_ALIAS)
            }
        }
    }

    fun saveEncryptedSecret(secretKey: String, value: String): Boolean {
        val clean = value.trim()
        if (clean.isEmpty()) {
            prefs.edit().remove("${secretKey}_ct").remove("${secretKey}_iv").apply()
            return true
        }
        return try {
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val encrypted = cipher.doFinal(clean.toByteArray(Charsets.UTF_8))
            prefs.edit()
                .putString("${secretKey}_ct", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .putString("${secretKey}_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun readEncryptedSecret(secretKey: String): String {
        val encB64 = prefs.getString("${secretKey}_ct", null) ?: return ""
        val ivB64 = prefs.getString("${secretKey}_iv", null) ?: return ""
        return try {
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(encB64, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    fun authenticateAndUnwrap(
        activityContext: Context,
        title: String = "Unlock VaultSync",
        subtitle: String = "Use Fingerprint, Face, or Device Passkey",
        authBound: Boolean = false,
        onSuccess: (passphrase: String) -> Unit,
        onError: (String) -> Unit
    ) {
        if (!hasEnrolledPassphrase()) {
            onError("Unlock once with your Master Passphrase to enroll Fingerprint/Passkey.")
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            val unwrapped = unwrapPassphrase()
            if (unwrapped != null) onSuccess(unwrapped) else onError("Biometric unlock unavailable.")
            return
        }

        try {
            val executor = activityContext.mainExecutor
            val builder = BiometricPrompt.Builder(activityContext)
                .setTitle(title)
                .setSubtitle(subtitle)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or
                        BiometricManager.Authenticators.BIOMETRIC_WEAK or
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                @Suppress("DEPRECATION")
                builder.setDeviceCredentialAllowed(true)
            } else {
                builder.setNegativeButton("Cancel", executor) { _, _ -> }
            }

            val prompt = builder.build()
            val signal = CancellationSignal()
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    val authedCipher = result?.cryptoObject?.cipher
                    val pass = if (authBound && authedCipher != null) {
                        val encB64 = prefs.getString(KEY_CIPHER_AUTH, null)
                        if (encB64 != null) {
                            runCatching {
                                String(authedCipher.doFinal(Base64.decode(encB64, Base64.NO_WRAP)), Charsets.UTF_8)
                            }.getOrNull()
                        } else unwrapPassphrase()
                    } else unwrapPassphrase()
                    if (pass != null) onSuccess(pass)
                    else onError("Keystore key invalidated. Please enter Master Passphrase once.")
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    val msg = errString?.toString().orEmpty()
                    if (errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.BIOMETRIC_ERROR_CANCELED &&
                        msg.isNotBlank()
                    ) {
                        onError(msg)
                    }
                }
            }
            val authIvB64 = if (authBound) prefs.getString(KEY_IV_AUTH, null) else null
            if (authBound && authIvB64 != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val cipher = runCatching {
                    val key = getOrCreateAuthBoundKey()
                    Cipher.getInstance(TRANSFORMATION).apply {
                        init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, Base64.decode(authIvB64, Base64.NO_WRAP)))
                    }
                }.getOrNull()
                if (cipher != null) {
                    prompt.authenticate(BiometricPrompt.CryptoObject(cipher), signal, executor, callback)
                    return
                }
            }
            prompt.authenticate(signal, executor, callback)
        } catch (e: Exception) {
            onError("Biometric prompt failed: ${e.message}")
        }
    }

    fun saveAuthBoundPassphrase(passphrase: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val clean = passphrase.trim()
        if (clean.length < 6) return false
        return try {
            val key = getOrCreateAuthBoundKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val encrypted = cipher.doFinal(clean.toByteArray(Charsets.UTF_8))
            prefs.edit()
                .putString(KEY_CIPHER_AUTH, Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .putString(KEY_IV_AUTH, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun getOrCreateAuthBoundKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS_AUTH, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS_AUTH,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(
                0,
                KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL
            )
        }
        kg.init(builder.build())
        return kg.generateKey()
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        kg.init(spec)
        return kg.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "vaultsync_biometric_passkey_v1"
        private const val KEY_ALIAS_AUTH = "vaultsync_biometric_auth_bound_v2"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "zk_biometric_passkey_store"
        private const val KEY_CIPHER = "wrapped_cipher_v1"
        private const val KEY_IV = "wrapped_iv_v1"
        private const val KEY_CIPHER_AUTH = "wrapped_cipher_auth_v2"
        private const val KEY_IV_AUTH = "wrapped_iv_auth_v2"
    }
}

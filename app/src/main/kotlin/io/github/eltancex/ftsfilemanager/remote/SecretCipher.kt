package io.github.eltancex.ftsfilemanager.remote

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

interface SecretVault {
    fun encrypt(plainText: String): String
    fun decrypt(cipherText: String): String
}

/**
 * Hardware/TEE-backed AES-256-GCM credential vault using AndroidKeyStore.
 * Secrets are never stored in plaintext inside `fts_remote_profiles.json`.
 */
class AndroidKeyStoreSecretVault(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : SecretVault {
    private val lock = Any()

    override fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        synchronized(lock) {
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
            val ivB64 = Base64.getEncoder().encodeToString(iv)
            val dataB64 = Base64.getEncoder().encodeToString(encrypted)
            return "$PREFIX$ivB64:$dataB64"
        }
    }

    override fun decrypt(cipherText: String): String {
        if (cipherText.isEmpty()) return ""
        if (!cipherText.startsWith(PREFIX)) return ""
        synchronized(lock) {
            return runCatching {
                val payload = cipherText.removePrefix(PREFIX)
                val sep = payload.indexOf(':')
                if (sep <= 0) return ""
                val iv = Base64.getDecoder().decode(payload.substring(0, sep))
                val data = Base64.getDecoder().decode(payload.substring(sep + 1))
                val key = getOrCreateKey()
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                String(cipher.doFinal(data), StandardCharsets.UTF_8)
            }.getOrDefault("")
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "fts_remote_credentials_aes256_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val PREFIX = "gcm1:"
    }
}

/**
 * Pure JCA AES-256-GCM implementation for JVM unit tests (where AndroidKeyStore is absent).
 */
class SoftwareAesGcmSecretVault(
    rawKeyBytes: ByteArray = ByteArray(32) { idx -> (idx * 7 + 13).toByte() },
) : SecretVault {
    private val key: SecretKey = SecretKeySpec(rawKeyBytes.copyOf(32), "AES")
    private val random = SecureRandom()

    override fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
        return "gcm1:${Base64.getEncoder().encodeToString(iv)}:${Base64.getEncoder().encodeToString(encrypted)}"
    }

    override fun decrypt(cipherText: String): String {
        if (cipherText.isEmpty() || !cipherText.startsWith("gcm1:")) return ""
        return runCatching {
            val body = cipherText.removePrefix("gcm1:")
            val sep = body.indexOf(':')
            if (sep <= 0) return ""
            val iv = Base64.getDecoder().decode(body.substring(0, sep))
            val data = Base64.getDecoder().decode(body.substring(sep + 1))
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), StandardCharsets.UTF_8)
        }.getOrDefault("")
    }
}

package com.example.security

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object SecureStorage {

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "golddesk_master_aes_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_LENGTH_BYTES = 12
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val ENCRYPTED_PREFIX = "GDENC1:"

    private val lock = Any()
    @Volatile
    private var robolectricTestKey: SecretKey? = null
    @Volatile
    private var cachedKeyStoreKey: SecretKey? = null

    private fun isRobolectricEnvironment(): Boolean =
        Build.FINGERPRINT.equals("robolectric", ignoreCase = true) ||
            Build.HARDWARE.equals("robolectric", ignoreCase = true)

    private fun getOrCreateKey(): SecretKey {
        if (isRobolectricEnvironment()) {
            robolectricTestKey?.let { return it }
            synchronized(lock) {
                robolectricTestKey?.let { return it }
                val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
                val created = SecretKeySpec(raw, "AES")
                robolectricTestKey = created
                return created
            }
        }
        cachedKeyStoreKey?.let { return it }
        synchronized(lock) {
            cachedKeyStoreKey?.let { return it }
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
            if (existing != null) {
                cachedKeyStoreKey = existing
                return existing
            }

            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
            keyGen.init(spec)
            return keyGen.generateKey().also { cachedKeyStoreKey = it }
        }
    }

    fun isEncryptedValue(value: String?): Boolean =
        !value.isNullOrEmpty() && value.startsWith(ENCRYPTED_PREFIX)

    fun encryptString(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val payload = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, payload, 0, iv.size)
        System.arraycopy(ciphertext, 0, payload, iv.size, ciphertext.size)
        return ENCRYPTED_PREFIX + Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    fun decryptString(storedValue: String): String? {
        if (!isEncryptedValue(storedValue)) return storedValue
        return try {
            val encoded = storedValue.removePrefix(ENCRYPTED_PREFIX)
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            if (payload.size <= GCM_IV_LENGTH_BYTES + 16) return null
            val iv = payload.copyOfRange(0, GCM_IV_LENGTH_BYTES)
            val ciphertext = payload.copyOfRange(GCM_IV_LENGTH_BYTES, payload.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), spec)
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun putEncryptedString(editor: SharedPreferences.Editor, key: String, plaintext: String) {
        editor.putString(key, encryptString(plaintext))
    }

    /**
     * Reads a preference value transparently (decrypting GDENC1 payloads or returning legacy plaintext
     * along with a flag indicating migration to encrypted storage is needed).
     */
    fun getDecryptedStringWithMigrationFlag(prefs: SharedPreferences, key: String): Pair<String?, Boolean> {
        val raw = prefs.getString(key, null) ?: return null to false
        if (isEncryptedValue(raw)) {
            return decryptString(raw) to false
        }
        return raw to true
    }

    fun writeEncryptedFile(file: File, plaintext: String) {
        val encrypted = encryptString(plaintext)
        file.parentFile?.let { if (!it.exists()) it.mkdirs() }
        file.writeText(encrypted, Charsets.UTF_8)
    }

    fun readEncryptedFile(file: File): String? {
        if (!file.exists()) return null
        val content = try {
            file.readText(Charsets.UTF_8)
        } catch (_: Exception) {
            return null
        }
        return decryptString(content)
    }
}

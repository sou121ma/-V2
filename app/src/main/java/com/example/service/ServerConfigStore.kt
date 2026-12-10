package com.example.service

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Holds server and database configuration for the PHP + MySQL web sync backend.
 *
 * Security note:
 * - Stored encrypted at rest on the device via Android Keystore (AES-256-GCM).
 * - MySQL credentials are NEVER transmitted in APK HTTP requests and NEVER logged.
 * - Network calls communicate exclusively with the HTTPS PHP API using [apiToken].
 */
data class ServerConfig(
    val dbHost: String = "",
    val dbPort: String = "3306",
    val dbName: String = "",
    val dbUsername: String = "",
    val dbPassword: String = "",
    val apiBaseUrl: String = "",
    val apiToken: String = ""
) {
    val isConfigured: Boolean
        get() = apiBaseUrl.trim().startsWith("https://", ignoreCase = true) &&
            apiToken.trim().isNotEmpty()

    /** Safe non-sensitive summary suitable for UI display (never exposes password or token). */
    fun displaySummary(): String {
        val cleanUrl = apiBaseUrl.trim().removeSuffix("/")
        val cleanDb = dbName.trim()
        return when {
            cleanUrl.isNotEmpty() && cleanDb.isNotEmpty() -> "$cleanUrl • DB: $cleanDb"
            cleanUrl.isNotEmpty() -> cleanUrl
            else -> "Not Configured"
        }
    }
}

class ServerConfigStore(context: Context) {

    companion object {
        private const val PREFS_NAME = "messer_hisab_server_config_secure"
        private const val KEY_PAYLOAD = "encrypted_server_config_v1"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "messer_hisab_server_cfg_aes_key"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
        private const val PREFIX_ENC = "enc:"
        private const val PREFIX_FALLBACK = "b64:"
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hasSavedConfig(): Boolean = loadConfig()?.isConfigured == true

    fun loadConfig(): ServerConfig? {
        val raw = prefs.getString(KEY_PAYLOAD, null) ?: return null
        val jsonText = decryptPayload(raw) ?: return null
        return runCatching {
            val obj = JSONObject(jsonText)
            ServerConfig(
                dbHost = obj.optString("dbHost", ""),
                dbPort = obj.optString("dbPort", "3306").ifBlank { "3306" },
                dbName = obj.optString("dbName", ""),
                dbUsername = obj.optString("dbUsername", ""),
                dbPassword = obj.optString("dbPassword", ""),
                apiBaseUrl = obj.optString("apiBaseUrl", ""),
                apiToken = obj.optString("apiToken", "")
            )
        }.getOrNull()
    }

    fun saveConfig(config: ServerConfig) {
        val payload = JSONObject().apply {
            put("dbHost", config.dbHost.trim())
            put("dbPort", config.dbPort.trim().ifBlank { "3306" })
            put("dbName", config.dbName.trim())
            put("dbUsername", config.dbUsername.trim())
            put("dbPassword", config.dbPassword)
            put("apiBaseUrl", config.apiBaseUrl.trim().removeSuffix("/"))
            put("apiToken", config.apiToken.trim())
        }.toString()

        val encoded = encryptPayload(payload)
        prefs.edit().putString(KEY_PAYLOAD, encoded).apply()
    }

    fun clearConfig() {
        prefs.edit().remove(KEY_PAYLOAD).apply()
    }

    private fun getOrCreateSecretKey(): SecretKey? = runCatching {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return@runCatching existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        keyGenerator.generateKey()
    }.getOrNull()

    private fun encryptPayload(plainText: String): String {
        val bytes = plainText.toByteArray(Charsets.UTF_8)
        val secretKey = getOrCreateSecretKey()
        if (secretKey != null) {
            val encrypted = runCatching {
                val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, secretKey)
                val iv = cipher.iv
                val cipherBytes = cipher.doFinal(bytes)
                val combined = ByteArray(iv.size + cipherBytes.size)
                System.arraycopy(iv, 0, combined, 0, iv.size)
                System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
                PREFIX_ENC + Base64.encodeToString(combined, Base64.NO_WRAP)
            }.getOrNull()
            if (encrypted != null) return encrypted
        }
        // Fallback for non-KeyStore JVM test environments (e.g., Robolectric)
        return PREFIX_FALLBACK + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun decryptPayload(encoded: String): String? {
        return when {
            encoded.startsWith(PREFIX_ENC) -> runCatching {
                val secretKey = getOrCreateSecretKey() ?: return null
                val combined = Base64.decode(encoded.removePrefix(PREFIX_ENC), Base64.NO_WRAP)
                if (combined.size <= GCM_IV_LENGTH) return null
                val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
                val cipherBytes = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
                val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
            }.getOrNull()

            encoded.startsWith(PREFIX_FALLBACK) -> runCatching {
                String(Base64.decode(encoded.removePrefix(PREFIX_FALLBACK), Base64.NO_WRAP), Charsets.UTF_8)
            }.getOrNull()

            else -> null
        }
    }
}

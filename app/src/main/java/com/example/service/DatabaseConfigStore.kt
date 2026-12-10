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
 * Holds Aiven MySQL connection settings for direct TLS database sync.
 *
 * Only five fields are required from the user:
 * 1. Database Name
 * 2. Host Name
 * 3. Port
 * 4. Username
 * 5. Password
 *
 * Optional [caCertPem] supports custom Aiven CA certificate verification (`ca.pem`).
 * When omitted, [pinnedServerCertSha256] pins the server's TLS certificate fingerprint on first
 * verified TLS connection so subsequent connections stay protected against unexpected cert changes.
 */
data class DatabaseConfig(
    val databaseName: String = "",
    val hostName: String = "",
    val port: String = "3306",
    val username: String = "",
    val password: String = "",
    val caCertPem: String = "",
    val pinnedServerCertSha256: String = ""
) {
    val parsedPort: Int?
        get() = port.trim().toIntOrNull()?.takeIf { it in 1..65535 }

    val isConfigured: Boolean
        get() = databaseName.trim().isNotEmpty() &&
            hostName.trim().isNotEmpty() &&
            parsedPort != null &&
            username.trim().isNotEmpty() &&
            password.isNotEmpty()

    /** Safe non-sensitive summary for UI display (never exposes password or credentials). */
    fun displaySummary(): String {
        val cleanDb = databaseName.trim()
        val cleanHost = hostName.trim()
        val cleanPort = port.trim()
        return when {
            cleanDb.isNotEmpty() && cleanHost.isNotEmpty() && cleanPort.isNotEmpty() ->
                "$cleanDb @ $cleanHost:$cleanPort"
            cleanHost.isNotEmpty() -> cleanHost
            else -> "Not Configured"
        }
    }
}

class DatabaseConfigStore(context: Context) {

    companion object {
        private const val PREFS_NAME = "messer_hisab_aiven_db_config_secure"
        private const val KEY_PAYLOAD = "encrypted_db_config_v2"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "messer_hisab_aiven_db_aes_key"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
        private const val PREFIX_ENC = "enc:"
        private const val PREFIX_FALLBACK = "b64:"
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hasSavedConfig(): Boolean = loadConfig()?.isConfigured == true

    fun loadConfig(): DatabaseConfig? {
        val raw = prefs.getString(KEY_PAYLOAD, null) ?: return null
        val jsonText = decryptPayload(raw) ?: return null
        return runCatching {
            val obj = JSONObject(jsonText)
            DatabaseConfig(
                databaseName = obj.optString("databaseName", ""),
                hostName = obj.optString("hostName", ""),
                port = obj.optString("port", "3306").ifBlank { "3306" },
                username = obj.optString("username", ""),
                password = obj.optString("password", ""),
                caCertPem = obj.optString("caCertPem", ""),
                pinnedServerCertSha256 = obj.optString("pinnedServerCertSha256", "")
            )
        }.getOrNull()
    }

    fun saveConfig(config: DatabaseConfig) {
        val existing = loadConfig()
        val sameEndpoint = existing != null &&
            existing.hostName.trim().equals(config.hostName.trim(), ignoreCase = true) &&
            existing.port.trim() == config.port.trim()

        val effectivePin = when {
            config.pinnedServerCertSha256.isNotBlank() -> config.pinnedServerCertSha256.trim()
            sameEndpoint -> existing?.pinnedServerCertSha256.orEmpty()
            else -> ""
        }

        val payload = JSONObject().apply {
            put("databaseName", config.databaseName.trim())
            put("hostName", config.hostName.trim())
            put("port", config.port.trim())
            put("username", config.username.trim())
            put("password", config.password)
            put("caCertPem", config.caCertPem.trim())
            put("pinnedServerCertSha256", effectivePin)
        }.toString()

        prefs.edit().putString(KEY_PAYLOAD, encryptPayload(payload)).apply()
    }

    fun updatePinnedFingerprint(hostName: String, port: String, sha256Hex: String) {
        val existing = loadConfig() ?: return
        if (existing.hostName.trim().equals(hostName.trim(), ignoreCase = true) &&
            existing.port.trim() == port.trim()
        ) {
            saveConfig(existing.copy(pinnedServerCertSha256 = sha256Hex))
        }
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

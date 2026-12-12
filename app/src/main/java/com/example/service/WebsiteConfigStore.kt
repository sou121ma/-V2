package com.example.service

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class WebsiteConfig(
    val adminPanelUrl: String = "",
    val apiToken: String = "",
    val adminUsername: String = "",
    val adminPassword: String = ""
) {
    val isUrlConfigured: Boolean
        get() = WebsiteUrlValidator.validate(adminPanelUrl) is WebsiteUrlValidationResult.Valid

    val normalizedApiToken: String
        get() = WebsiteUrlValidator.normalizeApiToken(apiToken)

    val hasApiToken: Boolean
        get() = normalizedApiToken.isNotEmpty()

    val hasAutoUploadCredentials: Boolean
        get() = adminUsername.trim().isNotEmpty() && adminPassword.isNotEmpty()

    val hasAnyDirectUploadAuth: Boolean
        get() = hasApiToken || hasAutoUploadCredentials

    val resolvedUploadEndpointUrl: String
        get() = if (isUrlConfigured) WebsiteUrlValidator.resolveUploadEndpointUrl(adminPanelUrl) else ""

    val resolvedAdminPanelUrl: String
        get() = if (isUrlConfigured) WebsiteUrlValidator.resolveAdminBaseUrl(adminPanelUrl) else ""

    val isHttps: Boolean
        get() = adminPanelUrl.trim().lowercase().startsWith("https://")
}

sealed class WebsiteUrlValidationResult {
    data class Valid(val normalizedUrl: String, val isHttps: Boolean) : WebsiteUrlValidationResult()
    data class Invalid(val errorMessage: String) : WebsiteUrlValidationResult()
}

object WebsiteUrlValidator {

    private val HOST_REGEX = Regex("^[A-Za-z0-9.-]+$")

    /**
     * Validates that [rawUrl] is a clean, well-formed HTTP or HTTPS URL.
     * Rejects non-HTTP(S) schemes, whitespace/control chars, missing hosts, and invalid domains.
     */
    fun validate(rawUrl: String): WebsiteUrlValidationResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return WebsiteUrlValidationResult.Invalid("সঠিক Website Admin URL দিন।")
        }
        if (trimmed.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) {
            return WebsiteUrlValidationResult.Invalid("সঠিক Website Admin URL দিন। (URL-এ কোনো স্পেস থাকা যাবে না)")
        }

        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return WebsiteUrlValidationResult.Invalid("সঠিক Website Admin URL দিন।")
        }

        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") {
            return WebsiteUrlValidationResult.Invalid("সঠিক Website Admin URL দিন। (https:// দিয়ে শুরু হওয়া উচিত)")
        }

        val host = uri.host?.trim().orEmpty()
        if (host.isEmpty() || !HOST_REGEX.matches(host) || host.startsWith(".") || host.endsWith(".") || host.contains("..")) {
            return WebsiteUrlValidationResult.Invalid("সঠিক Website Admin URL দিন।")
        }

        val isLocalOrIp = host.equals("localhost", ignoreCase = true) ||
            host.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$"))
        if (!isLocalOrIp && !host.contains(".")) {
            return WebsiteUrlValidationResult.Invalid("সঠিক Website Admin URL দিন।")
        }

        if (uri.port != -1 && uri.port !in 1..65535) {
            return WebsiteUrlValidationResult.Invalid("সঠিক Website Admin URL দিন।")
        }

        // Prevent credentials from ever being embedded inside the URL
        if (!uri.userInfo.isNullOrEmpty()) {
            return WebsiteUrlValidationResult.Invalid("URL-এর মধ্যে username বা password দেওয়া যাবে না।")
        }

        return WebsiteUrlValidationResult.Valid(
            normalizedUrl = trimmed,
            isHttps = scheme == "https"
        )
    }

    /**
     * Resolves the Admin Panel base directory URL (always ending with `/`) and upload.php endpoint.
     */
    fun resolveAdminBaseUrl(adminPanelUrl: String): String {
        val trimmed = adminPanelUrl.trim().substringBefore("?").substringBefore("#")
        return when {
            trimmed.endsWith("/index.php", ignoreCase = true) ->
                trimmed.removeSuffix("index.php")
            trimmed.endsWith("/upload.php", ignoreCase = true) ->
                trimmed.removeSuffix("upload.php")
            trimmed.endsWith("/") -> trimmed
            else -> "$trimmed/"
        }
    }

    fun resolveUploadEndpointUrl(adminPanelUrl: String): String {
        val trimmed = adminPanelUrl.trim().substringBefore("?").substringBefore("#")
        if (trimmed.endsWith("/upload.php", ignoreCase = true)) {
            return trimmed
        }
        return resolveAdminBaseUrl(trimmed) + "upload.php"
    }

    /**
     * Normalizes a pasted API Token or `Bearer <token>` header value to the clean raw token string.
     */
    fun normalizeApiToken(rawToken: String): String {
        val trimmed = rawToken.trim()
        if (trimmed.isEmpty()) return ""
        val withoutBearer = if (trimmed.startsWith("Bearer ", ignoreCase = true)) {
            trimmed.substring(7).trim()
        } else {
            trimmed
        }
        return withoutBearer.replace(Regex("\\s+"), "")
    }
}

/**
 * Permanently stores the configured Website Admin URL and optional encrypted admin login
 * credentials using SharedPreferences + Android Keystore AES-256-GCM.
 */
class WebsiteConfigStore(context: Context) {

    companion object {
        private const val PREFS_NAME = "messer_hisab_website_config_v22"
        private const val LEGACY_DB_PREFS_NAME = "messer_hisab_aiven_db_config_secure"
        private const val KEY_ADMIN_URL = "website_admin_panel_url"
        private const val KEY_ENCRYPTED_CREDS = "encrypted_admin_creds_v1"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "messer_hisab_website_cfg_aes_key"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
        private const val PREFIX_ENC = "enc:"
        private const val PREFIX_FALLBACK = "b64:"
    }

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        // Clean up deprecated Aiven database credentials from earlier versions if present
        runCatching {
            appContext.getSharedPreferences(LEGACY_DB_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply()
        }
    }

    fun hasSavedUrl(): Boolean = loadConfig()?.isUrlConfigured == true

    fun loadConfig(): WebsiteConfig? {
        val url = prefs.getString(KEY_ADMIN_URL, null)?.trim().orEmpty()
        if (url.isEmpty()) return null

        var apiToken = ""
        var username = ""
        var password = ""
        val encryptedCreds = prefs.getString(KEY_ENCRYPTED_CREDS, null)
        if (!encryptedCreds.isNullOrBlank()) {
            val decrypted = decryptPayload(encryptedCreds)
            if (!decrypted.isNullOrBlank()) {
                runCatching {
                    val obj = JSONObject(decrypted)
                    apiToken = WebsiteUrlValidator.normalizeApiToken(obj.optString("apiToken", ""))
                    username = obj.optString("username", "")
                    password = obj.optString("password", "")
                }
            }
        }

        return WebsiteConfig(
            adminPanelUrl = url,
            apiToken = apiToken,
            adminUsername = username,
            adminPassword = password
        )
    }

    fun saveConfig(config: WebsiteConfig) {
        val editor = prefs.edit()
        editor.putString(KEY_ADMIN_URL, config.adminPanelUrl.trim())
        val cleanToken = config.normalizedApiToken
        if (cleanToken.isNotEmpty() || config.hasAutoUploadCredentials) {
            val payload = JSONObject().apply {
                if (cleanToken.isNotEmpty()) {
                    put("apiToken", cleanToken)
                }
                if (config.hasAutoUploadCredentials) {
                    put("username", config.adminUsername.trim())
                    put("password", config.adminPassword)
                }
            }.toString()
            editor.putString(KEY_ENCRYPTED_CREDS, encryptPayload(payload))
        } else {
            editor.remove(KEY_ENCRYPTED_CREDS)
        }
        editor.apply()
    }

    fun clearConfig() {
        prefs.edit()
            .remove(KEY_ADMIN_URL)
            .remove(KEY_ENCRYPTED_CREDS)
            .apply()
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
        // Fallback for non-KeyStore JVM unit-test environments (Robolectric)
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

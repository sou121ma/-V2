package com.example.service

import android.util.Log
import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

enum class SyncFailureType {
    CONNECTION,
    UPLOAD
}

class WebSyncException(
    val failureType: SyncFailureType,
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

/**
 * Handles HTTPS communication with the self-hosted PHP + MySQL backend.
 *
 * Security invariants:
 * - Strictly enforces HTTPS URLs.
 * - Authenticates requests via API token (Authorization: Bearer + X-API-Token).
 * - NEVER sends MySQL host/user/password credentials over the network or writes them to logs.
 * - Validates JSON backup structure and size before uploading.
 */
class WebSyncRepository(
    private val httpClient: OkHttpClient = defaultClient()
) {

    companion object {
        const val FIXED_BACKUP_FILE_NAME = "MesserHisab_Backup.json"
        const val MAX_BACKUP_BYTES = 10 * 1024 * 1024 // 10 MB
        private const val TAG = "WebSyncRepository"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        /**
         * Normalizes a user-supplied PHP API base URL to the exact endpoint script.
         * Accepts inputs like:
         *  - https://example.com/mess2
         *  - https://example.com/mess2/php
         *  - https://example.com/mess2/php/upload.php
         */
        fun resolveEndpointUrl(rawBaseUrl: String, scriptName: String): Result<String> {
            val trimmed = rawBaseUrl.trim()
            if (trimmed.isEmpty()) {
                return Result.failure(
                    WebSyncException(SyncFailureType.CONNECTION, "PHP API / Server URL is required.")
                )
            }
            if (!trimmed.startsWith("https://", ignoreCase = true)) {
                return Result.failure(
                    WebSyncException(
                        SyncFailureType.CONNECTION,
                        "HTTPS is required for secure server communication (use https://)."
                    )
                )
            }
            val parsed = trimmed.toHttpUrlOrNull()
                ?: return Result.failure(
                    WebSyncException(SyncFailureType.CONNECTION, "Invalid PHP API / Server URL.")
                )
            if (parsed.scheme != "https") {
                return Result.failure(
                    WebSyncException(SyncFailureType.CONNECTION, "HTTPS is required.")
                )
            }

            var base = trimmed.substringBefore("?").substringBefore("#").trimEnd('/')
            val knownScripts = listOf("/upload.php", "/test-connection.php", "/get-backup.php")
            for (suffix in knownScripts) {
                if (base.endsWith(suffix, ignoreCase = true)) {
                    base = base.dropLast(suffix.length)
                    break
                }
            }

            val endpoint = if (base.endsWith("/php", ignoreCase = true)) {
                "$base/$scriptName"
            } else {
                "$base/php/$scriptName"
            }

            if (endpoint.toHttpUrlOrNull() == null) {
                return Result.failure(
                    WebSyncException(SyncFailureType.CONNECTION, "Invalid server endpoint URL.")
                )
            }
            return Result.success(endpoint)
        }

        /**
         * Validates that [jsonContent] is a well-formed MesserHisab backup JSON within size limits.
         */
        fun validateJsonBeforeUpload(jsonContent: String): Result<JSONObject> {
            val bytes = jsonContent.toByteArray(Charsets.UTF_8)
            if (bytes.isEmpty()) {
                return Result.failure(
                    WebSyncException(SyncFailureType.UPLOAD, "Backup JSON is empty.")
                )
            }
            if (bytes.size > MAX_BACKUP_BYTES) {
                return Result.failure(
                    WebSyncException(SyncFailureType.UPLOAD, "Backup JSON exceeds 10 MB limit.")
                )
            }
            return try {
                val obj = JSONObject(jsonContent)
                if (obj.optString("app") != BackupRestoreService.APP_SIGNATURE) {
                    return Result.failure(
                        WebSyncException(SyncFailureType.UPLOAD, "Invalid backup signature.")
                    )
                }
                val requiredArrays = listOf(
                    "teamMembers",
                    "mealPeriods",
                    "marketExpenses",
                    "mealEntries",
                    "mealParticipants"
                )
                for (key in requiredArrays) {
                    if (!obj.has(key) || obj.optJSONArray(key) == null) {
                        return Result.failure(
                            WebSyncException(SyncFailureType.UPLOAD, "Backup JSON is missing $key.")
                        )
                    }
                }
                Result.success(obj)
            } catch (e: Exception) {
                Result.failure(
                    WebSyncException(SyncFailureType.UPLOAD, "Invalid JSON backup format.", e)
                )
            }
        }
    }

    /**
     * Calls the PHP `test-connection.php` endpoint over HTTPS using the API token.
     * MySQL credentials remain strictly on the server inside `php/config.php` and are never sent.
     */
    suspend fun testConnection(config: ServerConfig): Result<String> = withContext(Dispatchers.IO) {
        try {
            val token = config.apiToken.trim()
            if (token.isEmpty()) {
                return@withContext Result.failure(
                    WebSyncException(SyncFailureType.CONNECTION, "API Token is required.")
                )
            }

            val endpoint = resolveEndpointUrl(config.apiBaseUrl, "test-connection.php")
                .getOrElse { return@withContext Result.failure(it) }

            val request = Request.Builder()
                .url(endpoint)
                .get()
                .header("Accept", "application/json")
                .header("Authorization", "Bearer $token")
                .header("X-API-Token", token)
                .header("X-App-Version", BuildConfig.VERSION_NAME.ifBlank { "2.0.0" })
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyText = response.body?.string().orEmpty()
                val parsed = runCatching { JSONObject(bodyText) }.getOrNull()
                val serverMessage = parsed?.optString("message").orEmpty().ifBlank { null }

                if (response.isSuccessful && parsed?.optBoolean("success", false) == true) {
                    Result.success(serverMessage ?: "Server & MySQL connection successful.")
                } else {
                    val reason = when (response.code) {
                        401, 403 -> serverMessage ?: "Authentication failed. Check your API Token."
                        404 -> "API endpoint not found (test-connection.php)."
                        else -> serverMessage ?: "Server returned HTTP ${response.code}."
                    }
                    Result.failure(WebSyncException(SyncFailureType.CONNECTION, reason))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SocketTimeoutException) {
            Log.w(TAG, "Test connection timed out")
            Result.failure(WebSyncException(SyncFailureType.CONNECTION, "Connection timed out.", e))
        } catch (e: UnknownHostException) {
            Log.w(TAG, "Server host unreachable")
            Result.failure(WebSyncException(SyncFailureType.CONNECTION, "Server host unreachable.", e))
        } catch (e: ConnectException) {
            Log.w(TAG, "Unable to connect to server")
            Result.failure(WebSyncException(SyncFailureType.CONNECTION, "Unable to connect to server.", e))
        } catch (e: SSLException) {
            Log.w(TAG, "TLS/SSL handshake failed")
            Result.failure(WebSyncException(SyncFailureType.CONNECTION, "HTTPS SSL verification failed.", e))
        } catch (e: IOException) {
            Log.w(TAG, "Network I/O error during connection test")
            Result.failure(WebSyncException(SyncFailureType.CONNECTION, "Network error while connecting.", e))
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error during connection test")
            Result.failure(WebSyncException(SyncFailureType.CONNECTION, "Connection failed.", e))
        }
    }

    /**
     * Validates and uploads the latest JSON backup to the configured PHP `upload.php` API over HTTPS.
     * PHP validates the token and filename (`MesserHisab_Backup.json`) and replaces the single
     * active backup record in MySQL (never creating duplicate backup rows).
     */
    suspend fun uploadLatestBackupJson(
        config: ServerConfig,
        jsonContent: String
    ): Result<Long> = withContext(Dispatchers.IO) {
        try {
            val token = config.apiToken.trim()
            if (token.isEmpty()) {
                return@withContext Result.failure(
                    WebSyncException(SyncFailureType.UPLOAD, "API Token is missing.")
                )
            }

            val endpoint = resolveEndpointUrl(config.apiBaseUrl, "upload.php")
                .getOrElse { return@withContext Result.failure(it) }

            val backupJsonObj = validateJsonBeforeUpload(jsonContent)
                .getOrElse { return@withContext Result.failure(it) }

            val envelope = JSONObject().apply {
                put("filename", FIXED_BACKUP_FILE_NAME)
                put("backup", backupJsonObj)
            }.toString()

            val requestBody = envelope.toRequestBody(JSON_MEDIA_TYPE)
            val request = Request.Builder()
                .url(endpoint)
                .post(requestBody)
                .header("Accept", "application/json")
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Authorization", "Bearer $token")
                .header("X-API-Token", token)
                .header("X-Backup-Filename", FIXED_BACKUP_FILE_NAME)
                .header("X-App-Version", BuildConfig.VERSION_NAME.ifBlank { "2.0.0" })
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyText = response.body?.string().orEmpty()
                val parsed = runCatching { JSONObject(bodyText) }.getOrNull()
                val serverMessage = parsed?.optString("message").orEmpty().ifBlank { null }

                if (response.isSuccessful && parsed?.optBoolean("success", false) == true) {
                    Result.success(System.currentTimeMillis())
                } else {
                    val reason = when (response.code) {
                        401, 403 -> serverMessage ?: "Unauthorized upload. Verify your API Token."
                        404 -> "Upload endpoint not found (upload.php)."
                        413 -> "Backup payload is too large for the server."
                        else -> serverMessage ?: "Server returned HTTP ${response.code}."
                    }
                    Log.w(TAG, "Backup upload rejected with HTTP ${response.code}")
                    Result.failure(WebSyncException(SyncFailureType.UPLOAD, reason))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SocketTimeoutException) {
            Log.w(TAG, "Backup upload timed out")
            Result.failure(WebSyncException(SyncFailureType.CONNECTION, "Connection timed out.", e))
        } catch (e: UnknownHostException) {
            Log.w(TAG, "Server host unreachable during upload")
            Result.failure(WebSyncException(SyncFailureType.CONNECTION, "Server unreachable.", e))
        } catch (e: ConnectException) {
            Log.w(TAG, "Connection refused during upload")
            Result.failure(WebSyncException(SyncFailureType.CONNECTION, "Could not connect to server.", e))
        } catch (e: SSLException) {
            Log.w(TAG, "SSL verification error during upload")
            Result.failure(WebSyncException(SyncFailureType.CONNECTION, "HTTPS SSL error.", e))
        } catch (e: IOException) {
            Log.w(TAG, "Network error during upload")
            Result.failure(WebSyncException(SyncFailureType.CONNECTION, "Network connection error.", e))
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected upload failure")
            Result.failure(WebSyncException(SyncFailureType.UPLOAD, "Upload failed.", e))
        }
    }
}

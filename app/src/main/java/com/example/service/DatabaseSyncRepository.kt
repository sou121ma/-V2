package com.example.service

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

enum class SyncFailureType {
    CONNECTION,
    UPLOAD
}

class DatabaseSyncException(
    val failureType: SyncFailureType,
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

/**
 * Manages direct TLS connections from Android to the shared Aiven MySQL database.
 *
 * Responsibilities:
 * - Connects directly over TLS using the 5 Aiven credentials (DB name, host, port, username, password).
 * - Automatically initializes the single-record `app_backups` table when permissions allow.
 * - Validates backup JSON structure and size before upload.
 * - Performs a parameterized UPSERT for `id = 1` / `MesserHisab_Backup.json` so only one active
 *   backup record ever exists in MySQL.
 * - Never writes database passwords or credentials to logs.
 */
class DatabaseSyncRepository(
    private val context: Context? = null,
    private val configStore: DatabaseConfigStore? = null
) {

    companion object {
        const val FIXED_BACKUP_FILE_NAME = "MesserHisab_Backup.json"
        const val FIXED_BACKUP_ID = 1
        const val MAX_BACKUP_BYTES = 10 * 1024 * 1024 // 10 MB
        private const val TAG = "DatabaseSyncRepository"
        private const val BUNDLED_AIVEN_CA_ASSET = "aiven_ca.pem"

        const val CREATE_TABLE_SQL = """
            CREATE TABLE IF NOT EXISTS `app_backups` (
                `id` INT NOT NULL PRIMARY KEY,
                `backup_filename` VARCHAR(255) NOT NULL,
                `backup_json` LONGTEXT NOT NULL,
                `updated_at` TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                UNIQUE KEY `uniq_backup_filename` (`backup_filename`)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
        """

        const val UPSERT_BACKUP_SQL = """
            INSERT INTO `app_backups` (`id`, `backup_filename`, `backup_json`, `updated_at`)
            VALUES (1, ?, ?, CURRENT_TIMESTAMP)
            ON DUPLICATE KEY UPDATE
                `backup_filename` = VALUES(`backup_filename`),
                `backup_json` = VALUES(`backup_json`),
                `updated_at` = CURRENT_TIMESTAMP
        """

        /**
         * Validates that [config] has all 5 required Aiven MySQL fields properly filled.
         */
        fun validateConfig(config: DatabaseConfig): Result<Unit> {
            if (config.databaseName.trim().isEmpty()) {
                return Result.failure(
                    DatabaseSyncException(SyncFailureType.CONNECTION, "Database Name is required.")
                )
            }
            if (config.hostName.trim().isEmpty()) {
                return Result.failure(
                    DatabaseSyncException(SyncFailureType.CONNECTION, "Host Name is required.")
                )
            }
            if (config.parsedPort == null) {
                return Result.failure(
                    DatabaseSyncException(SyncFailureType.CONNECTION, "Valid Port (1-65535) is required.")
                )
            }
            if (config.username.trim().isEmpty()) {
                return Result.failure(
                    DatabaseSyncException(SyncFailureType.CONNECTION, "Username is required.")
                )
            }
            if (config.password.isEmpty()) {
                return Result.failure(
                    DatabaseSyncException(SyncFailureType.CONNECTION, "Password is required.")
                )
            }
            return Result.success(Unit)
        }

        /**
         * Validates that [jsonContent] is a well-formed MesserHisab backup JSON within size limits.
         */
        fun validateJsonBeforeUpload(jsonContent: String): Result<JSONObject> {
            val bytes = jsonContent.toByteArray(Charsets.UTF_8)
            if (bytes.isEmpty()) {
                return Result.failure(
                    DatabaseSyncException(SyncFailureType.UPLOAD, "Backup JSON is empty.")
                )
            }
            if (bytes.size > MAX_BACKUP_BYTES) {
                return Result.failure(
                    DatabaseSyncException(SyncFailureType.UPLOAD, "Backup JSON exceeds 10 MB limit.")
                )
            }
            return try {
                val obj = JSONObject(jsonContent)
                if (obj.optString("app") != BackupRestoreService.APP_SIGNATURE) {
                    return Result.failure(
                        DatabaseSyncException(SyncFailureType.UPLOAD, "Invalid backup signature.")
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
                            DatabaseSyncException(SyncFailureType.UPLOAD, "Backup JSON is missing $key.")
                        )
                    }
                }
                Result.success(obj)
            } catch (e: Exception) {
                Result.failure(
                    DatabaseSyncException(SyncFailureType.UPLOAD, "Invalid JSON backup format.", e)
                )
            }
        }
    }

    private fun resolveEffectiveCaPem(config: DatabaseConfig): String? {
        val userPem = config.caCertPem.trim()
        if (userPem.isNotEmpty()) return userPem
        val appContext = context ?: return null
        return runCatching {
            appContext.assets.open(BUNDLED_AIVEN_CA_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun openTlsClient(config: DatabaseConfig): AivenMySqlClient {
        val port = config.parsedPort
            ?: throw DatabaseSyncException(SyncFailureType.CONNECTION, "Valid Port (1-65535) is required.")
        val caPem = resolveEffectiveCaPem(config)
        val client = AivenMySqlClient.connect(
            host = config.hostName.trim(),
            port = port,
            database = config.databaseName.trim(),
            username = config.username.trim(),
            password = config.password,
            caCertPem = caPem,
            pinnedServerCertSha256 = config.pinnedServerCertSha256.trim().takeIf { it.isNotEmpty() }
        )
        // Pin server TLS certificate fingerprint on first verified connection when no CA PEM was supplied
        if (caPem.isNullOrBlank() &&
            config.pinnedServerCertSha256.isBlank() &&
            !client.discoveredServerCertSha256.isNullOrBlank()
        ) {
            configStore?.updatePinnedFingerprint(
                hostName = config.hostName,
                port = config.port,
                sha256Hex = client.discoveredServerCertSha256
            )
        }
        return client
    }

    private fun ensureBackupTableExists(client: AivenMySqlClient) {
        try {
            client.executeSimpleQuery(CREATE_TABLE_SQL.trimIndent())
        } catch (e: MySqlProtocolException) {
            // 1142 (ER_TABLEACCESS_DENIED_ERROR) / 1044 (ER_DBACCESS_DENIED_ERROR):
            // Restricted app DB user may only have SELECT/INSERT/UPDATE on a pre-created table.
            if (e.errorCode != 1142 && e.errorCode != 1044) {
                throw e
            }
        }
    }

    /**
     * Tests direct TLS connectivity to Aiven MySQL and initializes `app_backups` if permissions allow.
     */
    suspend fun testConnection(config: DatabaseConfig): Result<String> = withContext(Dispatchers.IO) {
        validateConfig(config).onFailure { return@withContext Result.failure(it) }
        try {
            openTlsClient(config).use { client ->
                client.executeSimpleQuery("SELECT 1")
                ensureBackupTableExists(client)
                Result.success("Connected over TLS to MySQL (${client.serverVersion}).")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(mapException(e, defaultType = SyncFailureType.CONNECTION))
        }
    }

    /**
     * Validates [jsonContent], connects directly over TLS to Aiven MySQL, ensures `app_backups`
     * exists, and UPSERTs the single active backup row (`id = 1`, `MesserHisab_Backup.json`).
     */
    suspend fun uploadLatestBackupJson(
        config: DatabaseConfig,
        jsonContent: String
    ): Result<Long> = withContext(Dispatchers.IO) {
        validateConfig(config).onFailure { return@withContext Result.failure(it) }
        validateJsonBeforeUpload(jsonContent).onFailure { return@withContext Result.failure(it) }

        try {
            openTlsClient(config).use { client ->
                ensureBackupTableExists(client)
                client.executePreparedUpdate(
                    sql = UPSERT_BACKUP_SQL.trimIndent(),
                    stringParams = listOf(FIXED_BACKUP_FILE_NAME, jsonContent)
                )
                Result.success(System.currentTimeMillis())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(mapException(e, defaultType = SyncFailureType.UPLOAD))
        }
    }

    private fun mapException(e: Exception, defaultType: SyncFailureType): DatabaseSyncException {
        if (e is DatabaseSyncException) return e
        return when (e) {
            is SocketTimeoutException -> {
                Log.w(TAG, "Aiven MySQL connection timed out")
                DatabaseSyncException(SyncFailureType.CONNECTION, "Connection timed out.", e)
            }
            is UnknownHostException -> {
                Log.w(TAG, "Aiven MySQL host unreachable")
                DatabaseSyncException(SyncFailureType.CONNECTION, "Database host unreachable.", e)
            }
            is ConnectException -> {
                Log.w(TAG, "Unable to connect to Aiven MySQL")
                DatabaseSyncException(SyncFailureType.CONNECTION, "Could not connect to database host/port.", e)
            }
            is SSLException -> {
                Log.w(TAG, "TLS handshake failed with Aiven MySQL")
                DatabaseSyncException(
                    SyncFailureType.CONNECTION,
                    e.message?.takeIf { it.isNotBlank() } ?: "TLS verification failed.",
                    e
                )
            }
            is MySqlProtocolException -> {
                Log.w(TAG, "MySQL error code ${e.errorCode}")
                val isAuthOrConnError = e.errorCode in setOf(1044, 1045, 1049, 2002, 2003, 2013)
                val safeMsg = when (e.errorCode) {
                    1045 -> "Access denied. Check username and password."
                    1049 -> "Unknown database name."
                    1142 -> "Database user lacks required table permissions."
                    1146 -> "Backup table app_backups does not exist."
                    else -> e.message.ifBlank { "MySQL error (${e.errorCode})." }
                }
                DatabaseSyncException(
                    if (isAuthOrConnError) SyncFailureType.CONNECTION else defaultType,
                    safeMsg,
                    e
                )
            }
            is IOException -> {
                Log.w(TAG, "Network I/O error communicating with Aiven MySQL")
                DatabaseSyncException(SyncFailureType.CONNECTION, "Network error while communicating with database.", e)
            }
            else -> {
                Log.e(TAG, "Unexpected database sync error")
                DatabaseSyncException(defaultType, "Database operation failed.", e)
            }
        }
    }
}

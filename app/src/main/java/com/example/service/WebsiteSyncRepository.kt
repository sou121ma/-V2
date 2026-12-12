package com.example.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.UUID
import javax.net.ssl.SSLException

sealed class WebsiteUploadResult {
    data class Uploaded(
        val uploadedAt: Long,
        val serverMessage: String
    ) : WebsiteUploadResult()

    data class ManualUploadRequired(
        val reason: String
    ) : WebsiteUploadResult()

    data class AuthFailed(
        val reason: String
    ) : WebsiteUploadResult()

    data class UploadFailed(
        val reason: String
    ) : WebsiteUploadResult()
}

/**
 * Handles local fixed-name JSON backup creation (`MesserHisab_Backup.json`),
 * optional authenticated upload to the website's PHP Admin Panel (`upload.php`),
 * and safe fallback to manual browser upload when automatic upload is not supported
 * (for example, when admin login isn't saved in-app or free PHP hosting requires a
 * browser verification cookie).
 *
 * Security guarantees:
 * - Never embeds passwords in URLs or writes credentials to Logcat.
 * - Uses existing PHP session + CSRF token flow without bypassing Admin Panel security.
 * - Never reports upload success until the server returns HTTP 2xx with `"success": true`.
 * - Preserves all previous local backups and saves `MesserHisab_Backup.json` atomically.
 */
class WebsiteSyncRepository(
    private val context: Context
) {

    companion object {
        const val FIXED_BACKUP_FILE_NAME = "MesserHisab_Backup.json"
        const val MAX_BACKUP_BYTES = 10 * 1024 * 1024 // 10 MB
        private const val TAG = "WebsiteSyncRepository"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val MAX_HTML_READ_BYTES = 256 * 1024

        private val CSRF_INPUT_PATTERNS = listOf(
            Regex("""<input[^>]*name=["']csrf_token["'][^>]*value=["']([A-Za-z0-9_-]{16,128})["']""", RegexOption.IGNORE_CASE),
            Regex("""<input[^>]*value=["']([A-Za-z0-9_-]{16,128})["'][^>]*name=["']csrf_token["']""", RegexOption.IGNORE_CASE)
        )

        /**
         * Validates that [jsonContent] is a complete, well-formed MesserHisab backup JSON within size limits.
         */
        fun validateJsonBeforeUpload(jsonContent: String): Result<JSONObject> {
            val bytes = jsonContent.toByteArray(Charsets.UTF_8)
            if (bytes.isEmpty()) {
                return Result.failure(IllegalArgumentException("Backup JSON ফাইলটি খালি।"))
            }
            if (bytes.size > MAX_BACKUP_BYTES) {
                return Result.failure(IllegalArgumentException("Backup JSON 10 MB সীমার বেশি।"))
            }
            return try {
                val obj = JSONObject(jsonContent)
                if (obj.optString("app") != BackupRestoreService.APP_SIGNATURE) {
                    return Result.failure(IllegalArgumentException("Invalid MesserHisab backup signature."))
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
                        return Result.failure(IllegalArgumentException("Backup JSON-এ প্রয়োজনীয় অংশ ($key) অনুপস্থিত।"))
                    }
                }
                Result.success(obj)
            } catch (e: Exception) {
                Result.failure(IllegalArgumentException("অবৈধ JSON ফরম্যাট।", e))
            }
        }

        internal fun extractCsrfToken(html: String): String? {
            for (pattern in CSRF_INPUT_PATTERNS) {
                val match = pattern.find(html)
                if (match != null) {
                    return match.groupValues[1]
                }
            }
            return null
        }

        internal fun looksLikeHostingAntiBotChallenge(html: String): Boolean {
            val lower = html.lowercase()
            return lower.contains("__test=") ||
                lower.contains("aes.js") ||
                lower.contains("slowaes") ||
                lower.contains("this site requires javascript to work") ||
                lower.contains("checking your browser")
        }
    }

    /**
     * Checks whether the device currently has an active internet-capable network.
     */
    fun hasInternetConnection(): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    /**
     * Atomically writes the latest `MesserHisab_Backup.json` to the app's standard `files/backups/`
     * directory without deleting any previous timestamped local backup files.
     */
    suspend fun saveLocalWebBackup(jsonContent: String): Result<File> = withContext(Dispatchers.IO) {
        validateJsonBeforeUpload(jsonContent).onFailure { return@withContext Result.failure(it) }
        try {
            val backupsDir = File(context.filesDir, "backups")
            if (!backupsDir.exists() && !backupsDir.mkdirs()) {
                return@withContext Result.failure(IOException("Backup ফোল্ডার তৈরি করা যায়নি।"))
            }
            val targetFile = File(backupsDir, FIXED_BACKUP_FILE_NAME)
            val tempFile = File(backupsDir, ".${FIXED_BACKUP_FILE_NAME}.tmp.${UUID.randomUUID()}")
            tempFile.writeText(jsonContent, Charsets.UTF_8)

            if (!tempFile.renameTo(targetFile)) {
                // Fallback copy if atomic rename over existing file is restricted on device FS
                targetFile.writeText(jsonContent, Charsets.UTF_8)
                tempFile.delete()
            }
            Result.success(targetFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save local web backup file", e)
            Result.failure(IOException("Backup ফাইল সেভ করা যায়নি: ${e.localizedMessage ?: "Error"}", e))
        }
    }

    /**
     * Attempts secure programmatic upload to the configured PHP Admin Panel upload endpoint.
     *
     * Priority order:
     * 1. Direct API Token upload (`X-API-Token` + `Authorization: Bearer`) when an API Token is configured.
     * 2. PHP Admin Session + CSRF login upload when Admin Username & Password are configured.
     * 3. Safe fallback to [WebsiteUploadResult.ManualUploadRequired] when neither is configured or
     *    when free PHP hosting requires browser JS verification.
     */
    suspend fun attemptAutomaticUpload(
        config: WebsiteConfig,
        jsonContent: String
    ): WebsiteUploadResult = withContext(Dispatchers.IO) {
        val urlCheck = WebsiteUrlValidator.validate(config.adminPanelUrl)
        if (urlCheck is WebsiteUrlValidationResult.Invalid) {
            return@withContext WebsiteUploadResult.UploadFailed(urlCheck.errorMessage)
        }
        val validUrl = (urlCheck as WebsiteUrlValidationResult.Valid).normalizedUrl

        validateJsonBeforeUpload(jsonContent).onFailure { err ->
            return@withContext WebsiteUploadResult.UploadFailed(err.message ?: "Backup JSON সঠিক নয়।")
        }

        if (!config.hasAnyDirectUploadAuth) {
            return@withContext WebsiteUploadResult.ManualUploadRequired(
                "সরাসরি upload-এর জন্য Settings থেকে API Token অথবা Admin Login সেট করুন। তৈরি হওয়া $FIXED_BACKUP_FILE_NAME ফাইলটি Admin Panel-এ গিয়ে upload করতে পারেন।"
            )
        }

        val adminBaseUrl = WebsiteUrlValidator.resolveAdminBaseUrl(validUrl)
        val uploadEndpointUrl = WebsiteUrlValidator.resolveUploadEndpointUrl(validUrl)

        try {
            // Path A: Direct API Token / Bearer Upload (preferred single-request upload to upload.php)
            if (config.hasApiToken) {
                val tokenResp = executeTokenMultipartUpload(
                    url = uploadEndpointUrl,
                    apiToken = config.normalizedApiToken,
                    jsonContent = jsonContent
                )

                if (looksLikeHostingAntiBotChallenge(tokenResp.body)) {
                    return@withContext WebsiteUploadResult.ManualUploadRequired(
                        "Free PHP hosting-এ browser verification প্রয়োজন। Admin Panel-এ গিয়ে manually upload করুন।"
                    )
                }

                if (tokenResp.statusCode == 404 || tokenResp.statusCode == 405) {
                    return@withContext WebsiteUploadResult.ManualUploadRequired(
                        "Upload endpoint পাওয়া যায়নি (HTTP ${tokenResp.statusCode})। Upload Endpoint URL যাচাই করুন।"
                    )
                }

                val parsedTokenJson = runCatching { JSONObject(tokenResp.body.trim()) }.getOrNull()
                if (tokenResp.statusCode in 200..299 && parsedTokenJson?.optBoolean("success", false) == true) {
                    val msg = parsedTokenJson.optString("titleBn")
                        .ifBlank { "Backup successfully uploaded to website." }
                    return@withContext WebsiteUploadResult.Uploaded(
                        uploadedAt = System.currentTimeMillis(),
                        serverMessage = msg
                    )
                }

                if (tokenResp.statusCode == 401 || tokenResp.statusCode == 403) {
                    // If admin username+password are also configured, try session login before failing
                    if (!config.hasAutoUploadCredentials) {
                        val serverErr = parsedTokenJson?.optString("message")?.takeIf { it.isNotBlank() }
                        return@withContext WebsiteUploadResult.AuthFailed(
                            serverErr ?: "API Token সঠিক নয় অথবা Website Admin Panel-এ Enable Token চালু নেই।"
                        )
                    }
                } else {
                    val serverErr = parsedTokenJson?.optString("message")?.takeIf { it.isNotBlank() }
                    if (serverErr != null) {
                        return@withContext WebsiteUploadResult.UploadFailed("সার্ভার ত্রুটি: $serverErr")
                    }
                    if (tokenResp.statusCode >= 500) {
                        return@withContext WebsiteUploadResult.UploadFailed(
                            "Website server error (HTTP ${tokenResp.statusCode})।"
                        )
                    }
                    if (!config.hasAutoUploadCredentials) {
                        return@withContext WebsiteUploadResult.ManualUploadRequired(
                            "সার্ভার থেকে স্বয়ংক্রিয় upload নিশ্চিত হয়নি (HTTP ${tokenResp.statusCode})। Admin Panel-এ গিয়ে manually upload করুন।"
                        )
                    }
                }
            }

            // Path B: PHP Admin Session + CSRF Login Upload
            if (!config.hasAutoUploadCredentials) {
                return@withContext WebsiteUploadResult.ManualUploadRequired(
                    "সার্ভার থেকে স্বয়ংক্রিয় upload সম্পন্ন হয়নি। Admin Panel-এ গিয়ে manually upload করুন।"
                )
            }
            val cookies = linkedMapOf<String, String>()
            val loginPageResp = executeGet(adminBaseUrl, cookies)
            if (loginPageResp.statusCode == 404 || loginPageResp.statusCode == 405) {
                return@withContext WebsiteUploadResult.ManualUploadRequired(
                    "Admin Panel upload endpoint পাওয়া যায়নি (HTTP ${loginPageResp.statusCode})।"
                )
            }
            if (loginPageResp.statusCode >= 500) {
                return@withContext WebsiteUploadResult.UploadFailed(
                    "Website server সাময়িকভাবে unavailable (HTTP ${loginPageResp.statusCode})।"
                )
            }
            if (looksLikeHostingAntiBotChallenge(loginPageResp.body)) {
                return@withContext WebsiteUploadResult.ManualUploadRequired(
                    "Free PHP hosting-এ browser verification প্রয়োজন। Admin Panel-এ গিয়ে manually upload করুন।"
                )
            }

            // Detect first-run setup screen (no password configured on website yet)
            if (loginPageResp.body.contains("""name="action" value="setup"""")) {
                return@withContext WebsiteUploadResult.ManualUploadRequired(
                    "Website Admin Panel-এ প্রথমে password setup সম্পূর্ণ করুন, তারপর upload করুন।"
                )
            }

            val initialCsrf = extractCsrfToken(loginPageResp.body)
                ?: return@withContext WebsiteUploadResult.ManualUploadRequired(
                    "এই hosting-এ automatic upload সমর্থিত নয়। Admin Panel খুলে manually upload করুন।"
                )

            // If not already logged into Backup Manager, submit PHP session login form
            val uploadCsrf: String = if (loginPageResp.body.contains("id=\"backupUploadForm\"")) {
                initialCsrf
            } else {
                val formFields = listOf(
                    "csrf_token" to initialCsrf,
                    "action" to "login",
                    "username" to config.adminUsername.trim(),
                    "password" to config.adminPassword
                )
                val loginPostResp = executeFormPost(adminBaseUrl, formFields, cookies)

                if (looksLikeHostingAntiBotChallenge(loginPostResp.body)) {
                    return@withContext WebsiteUploadResult.ManualUploadRequired(
                        "Free PHP hosting-এ browser verification প্রয়োজন। Admin Panel-এ গিয়ে manually upload করুন।"
                    )
                }

                // Successful login returns 303/302 redirect to `./` (or directly renders backupUploadForm)
                val isRedirect = loginPostResp.statusCode in 300..399
                val postBodyHasForm = loginPostResp.body.contains("id=\"backupUploadForm\"")

                if (!isRedirect && !postBodyHasForm) {
                    val lowerBody = loginPostResp.body.lowercase()
                    if (lowerBody.contains("invalid username or password") ||
                        lowerBody.contains("too many failed attempts")
                    ) {
                        return@withContext WebsiteUploadResult.AuthFailed(
                            "Admin username বা password সঠিক নয়। Website URL Configuration থেকে যাচাই করুন অথবা manually upload করুন।"
                        )
                    }
                    return@withContext WebsiteUploadResult.ManualUploadRequired(
                        "Admin Panel লগইন নিশ্চিত করা যায়নি। Browser-এ Admin Panel খুলে upload করুন।"
                    )
                }

                if (postBodyHasForm) {
                    extractCsrfToken(loginPostResp.body)
                        ?: return@withContext WebsiteUploadResult.ManualUploadRequired(
                            "Upload security token পাওয়া যায়নি। Browser-এ manually upload করুন।"
                        )
                } else {
                    val authedPageResp = executeGet(adminBaseUrl, cookies)
                    if (!authedPageResp.body.contains("id=\"backupUploadForm\"")) {
                        return@withContext WebsiteUploadResult.AuthFailed(
                            "Admin Panel authentication ব্যর্থ হয়েছে। Manually upload করুন।"
                        )
                    }
                    extractCsrfToken(authedPageResp.body)
                        ?: return@withContext WebsiteUploadResult.ManualUploadRequired(
                            "Upload security token পাওয়া যায়নি। Browser-এ manually upload করুন।"
                        )
                }
            }

            // Step 2: Multipart upload of MesserHisab_Backup.json to upload.php with CSRF token & session cookie
            val uploadResp = executeMultipartUpload(
                url = uploadEndpointUrl,
                csrfToken = uploadCsrf,
                jsonContent = jsonContent,
                cookies = cookies
            )

            if (looksLikeHostingAntiBotChallenge(uploadResp.body)) {
                return@withContext WebsiteUploadResult.ManualUploadRequired(
                    "Free PHP hosting-এ browser verification প্রয়োজন। Admin Panel-এ গিয়ে manually upload করুন।"
                )
            }

            if (uploadResp.statusCode == 404 || uploadResp.statusCode == 405) {
                return@withContext WebsiteUploadResult.ManualUploadRequired(
                    "Upload endpoint পাওয়া যায়নি (HTTP ${uploadResp.statusCode})। Admin Panel-এ গিয়ে manually upload করুন।"
                )
            }

            if (uploadResp.statusCode == 401 || uploadResp.statusCode == 403) {
                return@withContext WebsiteUploadResult.AuthFailed(
                    "Admin Panel authentication ব্যর্থ হয়েছে (HTTP ${uploadResp.statusCode})।"
                )
            }

            val parsedJson = runCatching { JSONObject(uploadResp.body.trim()) }.getOrNull()
            if (uploadResp.statusCode in 200..299 && parsedJson?.optBoolean("success", false) == true) {
                val msg = parsedJson.optString("titleBn").ifBlank { "Backup successfully uploaded to website." }
                return@withContext WebsiteUploadResult.Uploaded(
                    uploadedAt = System.currentTimeMillis(),
                    serverMessage = msg
                )
            }

            val serverError = parsedJson?.optString("message")?.takeIf { it.isNotBlank() }
            if (serverError != null) {
                return@withContext WebsiteUploadResult.UploadFailed("সার্ভার ত্রুটি: $serverError")
            }

            if (uploadResp.statusCode >= 500) {
                return@withContext WebsiteUploadResult.UploadFailed(
                    "Website server error (HTTP ${uploadResp.statusCode})।"
                )
            }

            WebsiteUploadResult.ManualUploadRequired(
                "সার্ভার থেকে স্বয়ংক্রিয় upload নিশ্চিত হয়নি (HTTP ${uploadResp.statusCode})। Admin Panel-এ গিয়ে manually upload করুন।"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: SocketTimeoutException) {
            Log.w(TAG, "Website upload timed out")
            WebsiteUploadResult.UploadFailed("Upload timeout হয়েছে। আবার চেষ্টা করুন অথবা manually upload করুন।")
        } catch (e: UnknownHostException) {
            Log.w(TAG, "Website host unreachable")
            WebsiteUploadResult.UploadFailed("Website-এ সংযোগ করা যায়নি। URL ও ইন্টারনেট সংযোগ পরীক্ষা করুন।")
        } catch (e: ConnectException) {
            Log.w(TAG, "Could not connect to website")
            WebsiteUploadResult.UploadFailed("Website server-এ সংযোগ করা যায়নি।")
        } catch (e: SSLException) {
            Log.w(TAG, "TLS handshake failed with website")
            WebsiteUploadResult.UploadFailed("HTTPS নিরাপত্তা যাচাই (SSL/TLS) ব্যর্থ হয়েছে।")
        } catch (e: IOException) {
            Log.w(TAG, "I/O error communicating with website")
            WebsiteUploadResult.UploadFailed("নেটওয়ার্ক ত্রুটির কারণে upload সম্পন্ন হয়নি।")
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error during website upload")
            WebsiteUploadResult.UploadFailed("Backup upload করা যায়নি। আবার চেষ্টা করুন অথবা manually upload করুন।")
        }
    }

    private data class HttpResponse(
        val statusCode: Int,
        val contentType: String,
        val body: String
    )

    private fun executeGet(urlStr: String, cookies: MutableMap<String, String>): HttpResponse {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("Accept", "text/html,application/json;q=0.9,*/*;q=0.8")
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("User-Agent", "MesserHisabAndroid/2.3")
            applyCookieHeader(this, cookies)
        }
        return readHttpResponse(conn, cookies)
    }

    private fun executeFormPost(
        urlStr: String,
        fields: List<Pair<String, String>>,
        cookies: MutableMap<String, String>
    ): HttpResponse {
        val encodedBody = fields.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }.toByteArray(Charsets.UTF_8)

        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("Content-Length", encodedBody.size.toString())
            setRequestProperty("Accept", "text/html,application/json;q=0.9,*/*;q=0.8")
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("User-Agent", "MesserHisabAndroid/2.3")
            applyCookieHeader(this, cookies)
        }
        conn.outputStream.use { out ->
            out.write(encodedBody)
            out.flush()
        }
        return readHttpResponse(conn, cookies)
    }

    private fun executeTokenMultipartUpload(
        url: String,
        apiToken: String,
        jsonContent: String
    ): HttpResponse {
        val boundary = "----MesserHisabBoundary${UUID.randomUUID().toString().replace("-", "")}"
        val crlf = "\r\n"
        val bodyBytes = ByteArrayOutputStream().apply {
            write("--$boundary$crlf".toByteArray(Charsets.UTF_8))
            write(
                "Content-Disposition: form-data; name=\"backup_file\"; filename=\"$FIXED_BACKUP_FILE_NAME\"$crlf"
                    .toByteArray(Charsets.UTF_8)
            )
            write("Content-Type: application/json; charset=UTF-8$crlf$crlf".toByteArray(Charsets.UTF_8))
            write(jsonContent.toByteArray(Charsets.UTF_8))
            write(crlf.toByteArray(Charsets.UTF_8))
            write("--$boundary--$crlf".toByteArray(Charsets.UTF_8))
        }.toByteArray()

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Content-Length", bodyBytes.size.toString())
            setRequestProperty("Accept", "application/json")
            setRequestProperty("X-API-Token", apiToken)
            setRequestProperty("Authorization", "Bearer $apiToken")
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("User-Agent", "MesserHisabAndroid/2.3")
        }

        conn.outputStream.use { out ->
            out.write(bodyBytes)
            out.flush()
        }
        return readHttpResponse(conn, linkedMapOf())
    }

    private fun executeMultipartUpload(
        url: String,
        csrfToken: String,
        jsonContent: String,
        cookies: MutableMap<String, String>
    ): HttpResponse {
        val boundary = "----MesserHisabBoundary${UUID.randomUUID().toString().replace("-", "")}"
        val crlf = "\r\n"
        val bodyBytes = ByteArrayOutputStream().apply {
            write("--$boundary$crlf".toByteArray(Charsets.UTF_8))
            write("Content-Disposition: form-data; name=\"csrf_token\"$crlf$crlf".toByteArray(Charsets.UTF_8))
            write(csrfToken.toByteArray(Charsets.UTF_8))
            write(crlf.toByteArray(Charsets.UTF_8))

            write("--$boundary$crlf".toByteArray(Charsets.UTF_8))
            write(
                "Content-Disposition: form-data; name=\"backup_file\"; filename=\"$FIXED_BACKUP_FILE_NAME\"$crlf"
                    .toByteArray(Charsets.UTF_8)
            )
            write("Content-Type: application/json; charset=UTF-8$crlf$crlf".toByteArray(Charsets.UTF_8))
            write(jsonContent.toByteArray(Charsets.UTF_8))
            write(crlf.toByteArray(Charsets.UTF_8))

            write("--$boundary--$crlf".toByteArray(Charsets.UTF_8))
        }.toByteArray()

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Content-Length", bodyBytes.size.toString())
            setRequestProperty("Accept", "application/json")
            setRequestProperty("X-CSRF-Token", csrfToken)
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("User-Agent", "MesserHisabAndroid/2.3")
            applyCookieHeader(this, cookies)
        }

        conn.outputStream.use { out ->
            out.write(bodyBytes)
            out.flush()
        }
        return readHttpResponse(conn, cookies)
    }

    private fun applyCookieHeader(conn: HttpURLConnection, cookies: Map<String, String>) {
        if (cookies.isNotEmpty()) {
            val cookieHeader = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
            conn.setRequestProperty("Cookie", cookieHeader)
        }
    }

    private fun readHttpResponse(
        conn: HttpURLConnection,
        cookies: MutableMap<String, String>
    ): HttpResponse {
        return try {
            val status = conn.responseCode
            // Capture Set-Cookie headers
            conn.headerFields.forEach { (key, values) ->
                if (key != null && key.equals("Set-Cookie", ignoreCase = true) && values != null) {
                    for (header in values) {
                        val firstPart = header.substringBefore(';').trim()
                        val eqIdx = firstPart.indexOf('=')
                        if (eqIdx > 0) {
                            val name = firstPart.substring(0, eqIdx).trim()
                            val value = firstPart.substring(eqIdx + 1).trim()
                            if (name.isNotEmpty()) {
                                cookies[name] = value
                            }
                        }
                    }
                }
            }
            val stream = if (status in 200..399) conn.inputStream else conn.errorStream
            val body = if (stream != null) {
                stream.use { input ->
                    val buffer = ByteArrayOutputStream()
                    val chunk = ByteArray(4096)
                    var total = 0
                    while (total < MAX_HTML_READ_BYTES) {
                        val read = input.read(chunk)
                        if (read <= 0) break
                        val toWrite = minOf(read, MAX_HTML_READ_BYTES - total)
                        buffer.write(chunk, 0, toWrite)
                        total += toWrite
                    }
                    buffer.toString(Charsets.UTF_8.name())
                }
            } else {
                ""
            }
            HttpResponse(
                statusCode = status,
                contentType = conn.contentType.orEmpty(),
                body = body
            )
        } finally {
            conn.disconnect()
        }
    }
}

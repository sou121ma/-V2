package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.repository.MessRepository
import com.example.data.repository.OperationResult
import com.example.service.BackupRestoreService
import com.example.service.WebsiteConfig
import com.example.service.WebsiteConfigStore
import com.example.service.WebsiteSyncRepository
import com.example.service.WebsiteUploadResult
import com.example.service.WebsiteUrlValidationResult
import com.example.service.WebsiteUrlValidator
import com.example.util.DateUtils
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.math.BigDecimal
import java.net.InetSocketAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WebsiteSyncV22Test {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repo: MessRepository
    private lateinit var backupService: BackupRestoreService
    private lateinit var configStore: WebsiteConfigStore
    private lateinit var syncRepository: WebsiteSyncRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = MessRepository(db)
        backupService = BackupRestoreService(db)
        configStore = WebsiteConfigStore(context).also { it.clearConfig() }
        syncRepository = WebsiteSyncRepository(context)
    }

    @After
    fun tearDown() {
        configStore.clearConfig()
        db.close()
    }

    @Test
    fun `app version is 2_2 and branding and backup filename match spec`() {
        assertEquals("2.2", BuildConfig.VERSION_NAME)
        assertEquals(5, BuildConfig.VERSION_CODE)
        assertEquals("মেসের হিসাব V2", context.getString(R.string.app_name))
        assertEquals("MesserHisab_Backup.json", WebsiteSyncRepository.FIXED_BACKUP_FILE_NAME)
    }

    @Test
    fun `website url validator validates https http and rejects unsafe urls`() {
        val httpsOk = WebsiteUrlValidator.validate("https://sou121ma.thsite.top/mess2/admin/")
        assertTrue(httpsOk is WebsiteUrlValidationResult.Valid)
        assertTrue((httpsOk as WebsiteUrlValidationResult.Valid).isHttps)

        val httpOk = WebsiteUrlValidator.validate("http://127.0.0.1:8080/mess2/admin")
        assertTrue(httpOk is WebsiteUrlValidationResult.Valid)
        assertFalse((httpOk as WebsiteUrlValidationResult.Valid).isHttps)

        assertEquals(
            "https://sou121ma.thsite.top/mess2/admin/",
            WebsiteUrlValidator.resolveAdminBaseUrl("https://sou121ma.thsite.top/mess2/admin")
        )
        assertEquals(
            "https://sou121ma.thsite.top/mess2/admin/upload.php",
            WebsiteUrlValidator.resolveUploadEndpointUrl("https://sou121ma.thsite.top/mess2/admin")
        )

        val invalidUrls = listOf(
            "",
            "   ",
            "sou121ma.thsite.top/mess2/admin",
            "ftp://example.com/admin",
            "javascript:alert(1)",
            "https://example.com/has space",
            "https://user:pass@example.com/admin",
            "https://nodot"
        )
        invalidUrls.forEach { bad ->
            assertTrue("Expected invalid URL: $bad", WebsiteUrlValidator.validate(bad) is WebsiteUrlValidationResult.Invalid)
        }
    }

    @Test
    fun `website config store persists edits and clears url cleanly`() {
        assertFalse(configStore.hasSavedUrl())
        assertNull(configStore.loadConfig())

        val initial = WebsiteConfig(
            adminPanelUrl = "https://sou121ma.thsite.top/mess2/admin/",
            adminUsername = "admin",
            adminPassword = "secret-password"
        )
        configStore.saveConfig(initial)

        val loaded = configStore.loadConfig()
        assertNotNull(loaded)
        assertEquals("https://sou121ma.thsite.top/mess2/admin/", loaded!!.adminPanelUrl)
        assertEquals("admin", loaded.adminUsername)
        assertEquals("secret-password", loaded.adminPassword)
        assertTrue(loaded.isUrlConfigured)
        assertTrue(loaded.hasAutoUploadCredentials)

        // Update / replace URL without credentials
        configStore.saveConfig(WebsiteConfig(adminPanelUrl = "https://custom.example.org/panel/"))
        val updated = configStore.loadConfig()!!
        assertEquals("https://custom.example.org/panel/", updated.adminPanelUrl)
        assertFalse(updated.hasAutoUploadCredentials)

        // Clear URL
        configStore.clearConfig()
        assertFalse(configStore.hasSavedUrl())
        assertNull(configStore.loadConfig())
    }

    @Test
    fun `saveLocalWebBackup writes fixed MesserHisab_Backup json without deleting previous backups`() = runTest {
        repo.saveUserProfile("Soumajit Maity", "7585081578")
        val memberRes = repo.addMembers(listOf("Suraj" to BigDecimal("100"), "Soumajit" to BigDecimal.ZERO))
        assertTrue(memberRes is OperationResult.Success)
        val memberIds = (memberRes as OperationResult.Success).data

        val start = DateUtils.utcMidnight(2026, 11, 1)
        val end = DateUtils.utcMidnight(2026, 11, 31)
        val periodId = (repo.createPeriod("December 2026", start, end) as OperationResult.Success).data
        repo.saveMarketExpense(0L, periodId, "সবজি বাজার", BigDecimal("420"), memberIds[0], start, "")
        repo.saveDailyMeals(periodId, start, memberIds, listOf(memberIds[0]))

        val backupsDir = File(context.filesDir, "backups").apply { mkdirs() }
        val previousLocalBackup = File(backupsDir, "MesserHisab_Backup_old.json").apply {
            writeText("{\"legacy\":true}")
        }

        val json = backupService.exportBackupJson()
        val savedResult = syncRepository.saveLocalWebBackup(json)
        assertTrue(savedResult.isSuccess)

        val savedFile = savedResult.getOrThrow()
        assertEquals("MesserHisab_Backup.json", savedFile.name)
        assertTrue(savedFile.exists())
        assertTrue(previousLocalBackup.exists()) // Old local backup untouched!

        val parsed = JSONObject(savedFile.readText())
        assertEquals("MesserHisab", parsed.getString("app"))
        assertEquals(2, parsed.getJSONArray("teamMembers").length())
        assertEquals(1, parsed.getJSONArray("mealPeriods").length())
        assertEquals(1, parsed.getJSONArray("marketExpenses").length())
        assertEquals(2, parsed.getJSONArray("mealEntries").length())
        previousLocalBackup.delete()
    }

    @Test
    fun `automatic upload falls back safely when no credentials saved or hosting requires browser check`() = runTest {
        val validJson = backupService.exportBackupJson()

        // Case 1: Only URL saved, no admin password in app -> safe ManualUploadRequired
        val noCredResult = syncRepository.attemptAutomaticUpload(
            config = WebsiteConfig(adminPanelUrl = "https://sou121ma.thsite.top/mess2/admin/"),
            jsonContent = validJson
        )
        assertTrue(noCredResult is WebsiteUploadResult.ManualUploadRequired)

        // Case 2: Free hosting JS anti-bot challenge -> safe ManualUploadRequired
        val challengeServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        challengeServer.createContext("/mess2/admin/") { exchange ->
            val html = "<html><body><script src=\"/aes.js\"></script>This site requires Javascript to work __test=123</body></html>"
            val bytes = html.toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html; charset=UTF-8")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        challengeServer.start()
        try {
            val port = challengeServer.address.port
            val result = syncRepository.attemptAutomaticUpload(
                config = WebsiteConfig(
                    adminPanelUrl = "http://127.0.0.1:$port/mess2/admin/",
                    adminUsername = "admin",
                    adminPassword = "pass"
                ),
                jsonContent = validJson
            )
            assertTrue(result is WebsiteUploadResult.ManualUploadRequired)
        } finally {
            challengeServer.stop(0)
        }
    }

    @Test
    fun `automatic upload succeeds with valid csrf login and multipart upload and handles failures honestly`() = runTest {
        repo.saveUserProfile("Soumajit Maity", "7585081578")
        val validJson = backupService.exportBackupJson()

        var capturedUploadBody = ""
        var capturedCsrfHeader = ""
        var capturedCookie = ""
        var rejectUploadWith400 = false

        val loginCsrf = "0123456789abcdef0123456789abcdef"
        val uploadCsrf = "fedcba9876543210fedcba9876543210"
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        server.createContext("/mess2/admin/") { exchange ->
            val cookieHeader = exchange.requestHeaders.getFirst("Cookie").orEmpty()
            if (exchange.requestMethod == "GET") {
                if (cookieHeader.contains("PHPSESSID=authed_session")) {
                    val html = """<form id="backupUploadForm"><input type="hidden" name="csrf_token" value="$uploadCsrf"></form>"""
                    val bytes = html.toByteArray()
                    exchange.responseHeaders.add("Content-Type", "text/html; charset=UTF-8")
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                } else {
                    val html = """<form method="post"><input type="hidden" name="csrf_token" value="$loginCsrf"><input type="hidden" name="action" value="login"></form>"""
                    val bytes = html.toByteArray()
                    exchange.responseHeaders.add("Set-Cookie", "PHPSESSID=guest_session; Path=/; HttpOnly")
                    exchange.responseHeaders.add("Content-Type", "text/html; charset=UTF-8")
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
            } else if (exchange.requestMethod == "POST") {
                val formBody = exchange.requestBody.bufferedReader().readText()
                if (formBody.contains("username=admin") && formBody.contains("password=correctpass") && formBody.contains("csrf_token=$loginCsrf")) {
                    exchange.responseHeaders.add("Set-Cookie", "PHPSESSID=authed_session; Path=/; HttpOnly")
                    exchange.responseHeaders.add("Location", "./")
                    exchange.sendResponseHeaders(303, -1)
                    exchange.responseBody.close()
                } else {
                    val html = "<div>Invalid username or password.</div>"
                    val bytes = html.toByteArray()
                    exchange.responseHeaders.add("Content-Type", "text/html; charset=UTF-8")
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
            }
        }

        server.createContext("/mess2/admin/upload.php") { exchange ->
            capturedCsrfHeader = exchange.requestHeaders.getFirst("X-CSRF-Token").orEmpty()
            capturedCookie = exchange.requestHeaders.getFirst("Cookie").orEmpty()
            capturedUploadBody = exchange.requestBody.bufferedReader().readText()

            if (rejectUploadWith400) {
                val errJson = """{"success":false,"message":"Invalid backup schema"}"""
                val bytes = errJson.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(400, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            } else if (capturedCookie.contains("PHPSESSID=authed_session") && capturedCsrfHeader == uploadCsrf) {
                val okJson = """{"success":true,"titleBn":"Backup successfully uploaded to website."}"""
                val bytes = okJson.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            } else {
                val errJson = """{"success":false,"message":"Unauthorized"}"""
                val bytes = errJson.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(401, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }

        server.start()
        try {
            val port = server.address.port
            val adminUrl = "http://127.0.0.1:$port/mess2/admin/"

            // 1. Valid credentials -> Uploaded
            val successRes = syncRepository.attemptAutomaticUpload(
                config = WebsiteConfig(adminUrl, "admin", "correctpass"),
                jsonContent = validJson
            )
            assertTrue("Expected Uploaded, got $successRes", successRes is WebsiteUploadResult.Uploaded)
            assertEquals(uploadCsrf, capturedCsrfHeader)
            assertTrue(capturedUploadBody.contains("""filename="MesserHisab_Backup.json""""))
            assertTrue(capturedUploadBody.contains("Soumajit Maity"))

            // 2. Wrong password -> AuthFailed (never fakes success)
            val authFailRes = syncRepository.attemptAutomaticUpload(
                config = WebsiteConfig(adminUrl, "admin", "wrongpass"),
                jsonContent = validJson
            )
            assertTrue("Expected AuthFailed, got $authFailRes", authFailRes is WebsiteUploadResult.AuthFailed)

            // 3. Server rejects JSON with 400 -> UploadFailed
            rejectUploadWith400 = true
            val serverRejectRes = syncRepository.attemptAutomaticUpload(
                config = WebsiteConfig(adminUrl, "admin", "correctpass"),
                jsonContent = validJson
            )
            assertTrue("Expected UploadFailed, got $serverRejectRes", serverRejectRes is WebsiteUploadResult.UploadFailed)
        } finally {
            server.stop(0)
        }
    }
}

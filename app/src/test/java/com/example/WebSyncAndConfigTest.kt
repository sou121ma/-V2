package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.service.ServerConfig
import com.example.service.ServerConfigStore
import com.example.service.SyncFailureType
import com.example.service.WebSyncException
import com.example.service.WebSyncRepository
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WebSyncAndConfigTest {

    @Test
    fun appVersionIs2_0_0() {
        assertEquals("2.0.0", BuildConfig.VERSION_NAME)
        assertEquals(3, BuildConfig.VERSION_CODE)
    }

    @Test
    fun fixedBackupFilenameMatchesMesserHisabBackupJson() {
        assertEquals("MesserHisab_Backup.json", WebSyncRepository.FIXED_BACKUP_FILE_NAME)
    }

    @Test
    fun serverConfigStoreRoundTripAndSummaryDoesNotLeakSecrets() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = ServerConfigStore(context)
        store.clearConfig()
        assertFalse(store.hasSavedConfig())
        assertNull(store.loadConfig())

        val config = ServerConfig(
            dbHost = "127.0.0.1",
            dbPort = "3306",
            dbName = "messer_hisab",
            dbUsername = "mess_db_user",
            dbPassword = "SuperSecretMySqlPassword!99",
            apiBaseUrl = "https://example.com/mess2/",
            apiToken = "TopSecretApiToken1234567890"
        )
        store.saveConfig(config)

        assertTrue(store.hasSavedConfig())
        val loaded = store.loadConfig()
        assertNotNull(loaded)
        assertEquals("127.0.0.1", loaded!!.dbHost)
        assertEquals("3306", loaded.dbPort)
        assertEquals("messer_hisab", loaded.dbName)
        assertEquals("mess_db_user", loaded.dbUsername)
        assertEquals("SuperSecretMySqlPassword!99", loaded.dbPassword)
        assertEquals("https://example.com/mess2", loaded.apiBaseUrl)
        assertEquals("TopSecretApiToken1234567890", loaded.apiToken)

        val summary = loaded.displaySummary()
        assertFalse(summary.contains("SuperSecretMySqlPassword"))
        assertFalse(summary.contains("TopSecretApiToken"))

        store.clearConfig()
        assertFalse(store.hasSavedConfig())
    }

    @Test
    fun resolveEndpointUrlEnforcesHttpsAndNormalizesPaths() {
        assertTrue(WebSyncRepository.resolveEndpointUrl("", "upload.php").isFailure)
        assertTrue(WebSyncRepository.resolveEndpointUrl("http://example.com/mess2", "upload.php").isFailure)

        assertEquals(
            "https://example.com/mess2/php/upload.php",
            WebSyncRepository.resolveEndpointUrl("https://example.com/mess2", "upload.php").getOrThrow()
        )
        assertEquals(
            "https://example.com/mess2/php/upload.php",
            WebSyncRepository.resolveEndpointUrl("https://example.com/mess2/php/", "upload.php").getOrThrow()
        )
        assertEquals(
            "https://example.com/mess2/php/test-connection.php",
            WebSyncRepository.resolveEndpointUrl("https://example.com/mess2/php/upload.php", "test-connection.php").getOrThrow()
        )
    }

    @Test
    fun validateJsonBeforeUploadChecksSignatureAndRequiredArrays() {
        assertTrue(WebSyncRepository.validateJsonBeforeUpload("").isFailure)
        assertTrue(WebSyncRepository.validateJsonBeforeUpload("{invalid").isFailure)
        assertTrue(WebSyncRepository.validateJsonBeforeUpload("""{"app":"OtherApp"}""").isFailure)

        val validJson = """
            {
              "app": "MesserHisab",
              "schemaVersion": 2,
              "teamMembers": [],
              "mealPeriods": [],
              "marketExpenses": [],
              "mealEntries": [],
              "mealParticipants": []
            }
        """.trimIndent()
        assertTrue(WebSyncRepository.validateJsonBeforeUpload(validJson).isSuccess)
    }

    @Test
    fun uploadRequestNeverSendsMySqlCredentialsOverNetwork() = runTest {
        var capturedUrl = ""
        var capturedAuth = ""
        var capturedFilename = ""
        var capturedBody = ""

        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedUrl = req.url.toString()
                capturedAuth = req.header("Authorization").orEmpty()
                capturedFilename = req.header("X-Backup-Filename").orEmpty()
                val buf = Buffer()
                req.body?.writeTo(buf)
                capturedBody = buf.readUtf8()

                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        """{"success":true,"message":"Backup uploaded successfully"}"""
                            .toResponseBody("application/json".toMediaType())
                    )
                    .build()
            }
            .build()

        val repo = WebSyncRepository(mockClient)
        val config = ServerConfig(
            dbHost = "10.0.0.5",
            dbPort = "3306",
            dbName = "messer_hisab",
            dbUsername = "secret_mysql_user",
            dbPassword = "secret_mysql_password_xyz",
            apiBaseUrl = "https://mess.example.com/mess2",
            apiToken = "valid_api_token_abc"
        )
        val validJson = """
            {
              "app": "MesserHisab",
              "schemaVersion": 2,
              "teamMembers": [],
              "mealPeriods": [],
              "marketExpenses": [],
              "mealEntries": [],
              "mealParticipants": []
            }
        """.trimIndent()

        val result = repo.uploadLatestBackupJson(config, validJson)
        assertTrue(result.isSuccess)
        assertEquals("https://mess.example.com/mess2/php/upload.php", capturedUrl)
        assertEquals("Bearer valid_api_token_abc", capturedAuth)
        assertEquals("MesserHisab_Backup.json", capturedFilename)
        assertTrue(capturedBody.contains("MesserHisab_Backup.json"))
        // Strictly ensure MySQL credentials never leave the device in HTTP requests
        assertFalse(capturedBody.contains("secret_mysql_password_xyz"))
        assertFalse(capturedBody.contains("secret_mysql_user"))
        assertFalse(capturedBody.contains("10.0.0.5"))
    }

    @Test
    fun unauthorizedUploadReturnsUploadFailure() = runTest {
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(401)
                    .message("Unauthorized")
                    .body(
                        """{"success":false,"code":"UNAUTHORIZED","message":"Invalid token"}"""
                            .toResponseBody("application/json".toMediaType())
                    )
                    .build()
            }
            .build()

        val repo = WebSyncRepository(mockClient)
        val config = ServerConfig(
            apiBaseUrl = "https://mess.example.com/mess2",
            apiToken = "wrong_token"
        )
        val validJson = """
            {
              "app": "MesserHisab",
              "schemaVersion": 2,
              "teamMembers": [],
              "mealPeriods": [],
              "marketExpenses": [],
              "mealEntries": [],
              "mealParticipants": []
            }
        """.trimIndent()

        val result = repo.uploadLatestBackupJson(config, validJson)
        assertTrue(result.isFailure)
        val ex = result.exceptionOrNull() as? WebSyncException
        assertNotNull(ex)
        assertEquals(SyncFailureType.UPLOAD, ex!!.failureType)
    }
}

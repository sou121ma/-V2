package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.service.AivenMySqlClient
import com.example.service.DatabaseConfig
import com.example.service.DatabaseConfigStore
import com.example.service.DatabaseSyncRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AivenMySqlSyncTest {

    @Test
    fun appVersionAndNameMatchV2_1Spec() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("2.1", BuildConfig.VERSION_NAME)
        assertEquals(4, BuildConfig.VERSION_CODE)
        assertEquals("মেসের হিসাব V2", context.getString(R.string.app_name))
        assertEquals("MesserHisab_Backup.json", DatabaseSyncRepository.FIXED_BACKUP_FILE_NAME)
    }

    @Test
    fun databaseConfigStoreRoundTripAndSummaryHidesSecrets() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = DatabaseConfigStore(context)
        store.clearConfig()
        assertFalse(store.hasSavedConfig())
        assertNull(store.loadConfig())

        val config = DatabaseConfig(
            databaseName = "defaultdb",
            hostName = "mysql-test.aivencloud.com",
            port = "18452",
            username = "avnadmin",
            password = "UltraSecretAivenPassword!42"
        )
        store.saveConfig(config)

        assertTrue(store.hasSavedConfig())
        val loaded = store.loadConfig()
        assertNotNull(loaded)
        assertEquals("defaultdb", loaded!!.databaseName)
        assertEquals("mysql-test.aivencloud.com", loaded.hostName)
        assertEquals("18452", loaded.port)
        assertEquals("avnadmin", loaded.username)
        assertEquals("UltraSecretAivenPassword!42", loaded.password)

        val summary = loaded.displaySummary()
        assertEquals("defaultdb @ mysql-test.aivencloud.com:18452", summary)
        assertFalse(summary.contains("UltraSecretAivenPassword"))
        assertFalse(summary.contains("avnadmin"))

        store.clearConfig()
        assertFalse(store.hasSavedConfig())
    }

    @Test
    fun validateConfigChecksAllFiveRequiredFields() {
        assertTrue(DatabaseSyncRepository.validateConfig(DatabaseConfig()).isFailure)
        assertTrue(
            DatabaseSyncRepository.validateConfig(
                DatabaseConfig(
                    databaseName = "defaultdb",
                    hostName = "host.aivencloud.com",
                    port = "99999",
                    username = "avnadmin",
                    password = "pw"
                )
            ).isFailure
        )
        assertTrue(
            DatabaseSyncRepository.validateConfig(
                DatabaseConfig(
                    databaseName = "defaultdb",
                    hostName = "host.aivencloud.com",
                    port = "12345",
                    username = "avnadmin",
                    password = "pw"
                )
            ).isSuccess
        )
    }

    @Test
    fun validateJsonBeforeUploadRejectsInvalidAndAcceptsMesserHisabSchema() {
        assertTrue(DatabaseSyncRepository.validateJsonBeforeUpload("").isFailure)
        assertTrue(DatabaseSyncRepository.validateJsonBeforeUpload("{broken").isFailure)
        assertTrue(DatabaseSyncRepository.validateJsonBeforeUpload("""{"app":"Other"}""").isFailure)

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
        assertTrue(DatabaseSyncRepository.validateJsonBeforeUpload(validJson).isSuccess)
    }

    @Test
    fun endToEndDirectTlsMySqlUploadReplacesSingleRecordAndVerifiesCaCert() = runTest {
        val certBundle = generateTestTlsMaterial()
        val storedRows = ConcurrentHashMap<Int, Pair<String, String>>()
        var tableInitialized = false

        val serverSocket = ServerSocket(0)
        val port = serverSocket.localPort
        val executor = Executors.newCachedThreadPool()

        val running = java.util.concurrent.atomic.AtomicBoolean(true)

        executor.submit {
            while (running.get()) {
                val rawClient = try {
                    serverSocket.accept()
                } catch (_: Exception) {
                    break
                }
                executor.submit {
                    handleMockAivenMySqlClient(
                        plainSocket = rawClient,
                        sslContext = certBundle.serverSslContext,
                        expectedUser = "avnadmin",
                        expectedPassword = "TestAivenPassword!1",
                        onCreateTable = { tableInitialized = true },
                        onUpsert = { filename, json ->
                            // Enforce single active record id = 1
                            storedRows[1] = filename to json
                        }
                    )
                }
            }
        }

        try {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val store = DatabaseConfigStore(context)
            store.clearConfig()
            val repo = DatabaseSyncRepository(context, store)

            val config = DatabaseConfig(
                databaseName = "defaultdb",
                hostName = "127.0.0.1",
                port = port.toString(),
                username = "avnadmin",
                password = "TestAivenPassword!1",
                caCertPem = certBundle.caPem
            )
            store.saveConfig(config)

            // 1. Test TLS database connection & table initialization
            val connRes = repo.testConnection(config)
            assertTrue("Expected TLS connection success, got: ${connRes.exceptionOrNull()}", connRes.isSuccess)
            assertTrue("Expected app_backups table initialization", tableInitialized)

            // 2. First upload (with Bengali UTF-8 text)
            val firstBackupJson = """
                {
                  "app": "MesserHisab",
                  "schemaVersion": 2,
                  "userProfile": {"name": "সৌমজিৎ", "mobileNumber": "9876543210"},
                  "teamMembers": [{"id": 1, "name": "রাহুল"}],
                  "mealPeriods": [],
                  "marketExpenses": [],
                  "mealEntries": [],
                  "mealParticipants": []
                }
            """.trimIndent()
            val upload1 = repo.uploadLatestBackupJson(config, firstBackupJson)
            assertTrue("First upload failed: ${upload1.exceptionOrNull()}", upload1.isSuccess)
            assertEquals(1, storedRows.size)
            assertEquals("MesserHisab_Backup.json", storedRows[1]?.first)
            assertEquals(firstBackupJson, storedRows[1]?.second)

            // 3. Second upload replaces the exact same single record (never creates duplicates)
            val secondBackupJson = """
                {
                  "app": "MesserHisab",
                  "schemaVersion": 2,
                  "userProfile": {"name": "সৌমজিৎ V2", "mobileNumber": "9876543210"},
                  "teamMembers": [{"id": 1, "name": "রাহুল"}, {"id": 2, "name": "অমিত"}],
                  "mealPeriods": [],
                  "marketExpenses": [],
                  "mealEntries": [],
                  "mealParticipants": []
                }
            """.trimIndent()
            val upload2 = repo.uploadLatestBackupJson(config, secondBackupJson)
            assertTrue("Second upload failed: ${upload2.exceptionOrNull()}", upload2.isSuccess)
            assertEquals(1, storedRows.size)
            assertEquals("MesserHisab_Backup.json", storedRows[1]?.first)
            assertEquals(secondBackupJson, storedRows[1]?.second)

            // 4. Wrong password is rejected cleanly
            val badAuth = repo.testConnection(config.copy(password = "WrongPassword"))
            assertTrue(badAuth.isFailure)

            // 5. Connection without CA cert pins server fingerprint on first handshake & rejects mismatch
            val noCaConfig = config.copy(caCertPem = "", pinnedServerCertSha256 = "")
            store.saveConfig(noCaConfig)
            val tofuRes = repo.testConnection(noCaConfig)
            assertTrue("TOFU TLS connection failed: ${tofuRes.exceptionOrNull()}", tofuRes.isSuccess)
            val savedAfterTofu = store.loadConfig()
            assertTrue("Expected server fingerprint to be pinned", !savedAfterTofu?.pinnedServerCertSha256.isNullOrBlank())

            val mismatchRes = repo.testConnection(
                noCaConfig.copy(pinnedServerCertSha256 = "0000000000000000000000000000000000000000000000000000000000000000")
            )
            assertTrue("Expected TLS fingerprint mismatch to fail", mismatchRes.isFailure)
        } finally {
            running.set(false)
            runCatching { serverSocket.close() }
            executor.shutdownNow()
            certBundle.tempKeystore.delete()
        }
    }

    private data class TestTlsMaterial(
        val serverSslContext: SSLContext,
        val caPem: String,
        val tempKeystore: File
    )

    private fun generateTestTlsMaterial(): TestTlsMaterial {
        val ksFile = File.createTempFile("aiven_mock_mysql_", ".p12")
        ksFile.delete()
        val keytool = ProcessBuilder(
            "keytool", "-genkeypair",
            "-alias", "mysqlmock",
            "-keyalg", "RSA",
            "-keysize", "2048",
            "-validity", "30",
            "-storetype", "PKCS12",
            "-keystore", ksFile.absolutePath,
            "-storepass", "changeit",
            "-keypass", "changeit",
            "-dname", "CN=127.0.0.1, O=AivenMockTest",
            "-ext", "SAN=IP:127.0.0.1,DNS:localhost"
        ).redirectErrorStream(true).start()
        val exitCode = keytool.waitFor()
        if (exitCode != 0) {
            val out = keytool.inputStream.bufferedReader().readText()
            error("keytool failed ($exitCode): $out")
        }

        val ks = KeyStore.getInstance("PKCS12")
        ksFile.inputStream().use { ks.load(it, "changeit".toCharArray()) }

        val cert = ks.getCertificate("mysqlmock")
        val pemBody = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(cert.encoded)
        val pem = "-----BEGIN CERTIFICATE-----\n$pemBody\n-----END CERTIFICATE-----\n"

        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, "changeit".toCharArray())
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(kmf.keyManagers, null, null)

        return TestTlsMaterial(ctx, pem, ksFile)
    }

    private fun handleMockAivenMySqlClient(
        plainSocket: java.net.Socket,
        sslContext: SSLContext,
        expectedUser: String,
        expectedPassword: String,
        onCreateTable: () -> Unit,
        onUpsert: (String, String) -> Unit
    ) {
        try {
            plainSocket.soTimeout = 10_000
            var input: InputStream = BufferedInputStream(plainSocket.getInputStream())
            var output: OutputStream = BufferedOutputStream(plainSocket.getOutputStream())

            val scramble = ByteArray(20) { (it + 1).toByte() }
            // Initial Handshake v10 advertising CLIENT_SSL + caching_sha2_password
            val hs = ByteArrayOutputStream()
            hs.write(10) // protocol 10
            hs.write("8.0.36-aiven-mock".toByteArray())
            hs.write(0)
            hs.write(byteArrayOf(1, 0, 0, 0)) // conn id
            hs.write(scramble, 0, 8)
            hs.write(0) // filler
            val caps = 0x00000001 or 0x00000004 or 0x00000008 or 0x00000200 or
                0x00000800 or 0x00002000 or 0x00008000 or 0x00080000 or 0x00200000
            hs.write(caps and 0xFF)
            hs.write((caps shr 8) and 0xFF)
            hs.write(45) // utf8mb4
            hs.write(byteArrayOf(2, 0)) // status
            hs.write((caps shr 16) and 0xFF)
            hs.write((caps shr 24) and 0xFF)
            hs.write(21) // auth_plugin_data_len
            hs.write(ByteArray(10))
            hs.write(scramble, 8, 12)
            hs.write(0)
            hs.write("caching_sha2_password".toByteArray())
            hs.write(0)
            writeRawPacket(output, 0, hs.toByteArray())

            // Read SSLRequest (seq 1)
            val sslReq = readRawPacket(input)
            assertEquals(1, sslReq.first)

            // Upgrade socket to TLS server side
            val sslSocket = sslContext.socketFactory.createSocket(
                plainSocket,
                plainSocket.inetAddress.hostAddress,
                plainSocket.port,
                true
            ) as SSLSocket
            sslSocket.useClientMode = false
            sslSocket.startHandshake()

            input = BufferedInputStream(sslSocket.getInputStream())
            output = BufferedOutputStream(sslSocket.getOutputStream())

            // Read HandshakeResponse41 (seq 2)
            val hr = readRawPacket(input)
            val hrPayload = hr.second
            var pos = 32 // skip caps(4), maxPacket(4), charset(1), reserved(23)
            val userStart = pos
            while (pos < hrPayload.size && hrPayload[pos].toInt() != 0) pos++
            val user = String(hrPayload, userStart, pos - userStart, Charsets.UTF_8)
            pos++ // skip NUL

            // Challenge client with caching_sha2_password Full Auth (0x01, 0x04) over TLS
            writeRawPacket(output, hr.first + 1, byteArrayOf(0x01, 0x04))
            val pwPkt = readRawPacket(input)
            val receivedPw = String(
                pwPkt.second,
                0,
                (pwPkt.second.size - 1).coerceAtLeast(0),
                Charsets.UTF_8
            )

            if (user != expectedUser || receivedPw != expectedPassword) {
                writeErrPacket(output, pwPkt.first + 1, 1045, "Access denied for user '$user'")
                sslSocket.close()
                return
            }

            // Send OK_Packet
            writeOkPacket(output, pwPkt.first + 1)

            // Command loop
            while (true) {
                val cmdPkt = try {
                    readRawPacket(input)
                } catch (_: Exception) {
                    break
                }
                val payload = cmdPkt.second
                if (payload.isEmpty()) break
                when (payload[0].toInt() and 0xFF) {
                    0x01 -> break // COM_QUIT
                    0x03 -> { // COM_QUERY
                        val sql = String(payload, 1, payload.size - 1, Charsets.UTF_8).trim()
                        if (sql.startsWith("CREATE TABLE", ignoreCase = true)) {
                            onCreateTable()
                            writeOkPacket(output, cmdPkt.first + 1)
                        } else if (sql.startsWith("SELECT", ignoreCase = true)) {
                            // 1 column result set: colCount=1, colDef, EOF, row("1"), EOF
                            writeRawPacket(output, cmdPkt.first + 1, byteArrayOf(1))
                            writeRawPacket(output, cmdPkt.first + 2, byteArrayOf(3, 'd'.code.toByte(), 'e'.code.toByte(), 'f'.code.toByte()))
                            writeRawPacket(output, cmdPkt.first + 3, byteArrayOf(0xFE.toByte(), 0, 0, 2, 0))
                            writeRawPacket(output, cmdPkt.first + 4, byteArrayOf(1, '1'.code.toByte()))
                            writeRawPacket(output, cmdPkt.first + 5, byteArrayOf(0xFE.toByte(), 0, 0, 2, 0))
                        } else {
                            writeOkPacket(output, cmdPkt.first + 1)
                        }
                    }
                    0x16 -> { // COM_STMT_PREPARE
                        val prepOk = ByteArray(12)
                        prepOk[0] = 0x00
                        prepOk[1] = 1 // stmt_id = 1
                        prepOk[5] = 0 // num_columns = 0
                        prepOk[7] = 2 // num_params = 2
                        writeRawPacket(output, cmdPkt.first + 1, prepOk)
                        writeRawPacket(output, cmdPkt.first + 2, byteArrayOf(3, 'd'.code.toByte(), 'e'.code.toByte(), 'f'.code.toByte()))
                        writeRawPacket(output, cmdPkt.first + 3, byteArrayOf(3, 'd'.code.toByte(), 'e'.code.toByte(), 'f'.code.toByte()))
                        writeRawPacket(output, cmdPkt.first + 4, byteArrayOf(0xFE.toByte(), 0, 0, 2, 0))
                    }
                    0x17 -> { // COM_STMT_EXECUTE
                        // Header: cmd(1) + stmtId(4) + flags(1) + iterCount(4) + nullBitmap(1) + newParamsBind(1) + 2*type(4) = 16
                        var p = 16
                        val (len1, next1) = readLenEncInt(payload, p)
                        val filename = String(payload, next1, len1.toInt(), Charsets.UTF_8)
                        p = next1 + len1.toInt()
                        val (len2, next2) = readLenEncInt(payload, p)
                        val json = String(payload, next2, len2.toInt(), Charsets.UTF_8)
                        onUpsert(filename, json)
                        writeOkPacket(output, cmdPkt.first + 1)
                    }
                    0x19 -> { // COM_STMT_CLOSE (no response)
                    }
                    else -> writeOkPacket(output, cmdPkt.first + 1)
                }
            }
            sslSocket.close()
        } catch (_: Exception) {
            runCatching { plainSocket.close() }
        }
    }

    private fun readLenEncInt(data: ByteArray, offset: Int): Pair<Long, Int> {
        val first = data[offset].toInt() and 0xFF
        return when {
            first < 251 -> first.toLong() to (offset + 1)
            first == 0xFC -> {
                val v = (data[offset + 1].toInt() and 0xFF) or ((data[offset + 2].toInt() and 0xFF) shl 8)
                v.toLong() to (offset + 3)
            }
            first == 0xFD -> {
                val v = (data[offset + 1].toInt() and 0xFF) or
                    ((data[offset + 2].toInt() and 0xFF) shl 8) or
                    ((data[offset + 3].toInt() and 0xFF) shl 16)
                v.toLong() to (offset + 4)
            }
            else -> error("Unexpected 8-byte lenenc int in test")
        }
    }

    private fun readRawPacket(input: InputStream): Pair<Int, ByteArray> {
        val hdr = ByteArray(4)
        var off = 0
        while (off < 4) {
            val r = input.read(hdr, off, 4 - off)
            if (r < 0) throw java.io.EOFException()
            off += r
        }
        val len = (hdr[0].toInt() and 0xFF) or
            ((hdr[1].toInt() and 0xFF) shl 8) or
            ((hdr[2].toInt() and 0xFF) shl 16)
        val seq = hdr[3].toInt() and 0xFF
        val body = ByteArray(len)
        off = 0
        while (off < len) {
            val r = input.read(body, off, len - off)
            if (r < 0) throw java.io.EOFException()
            off += r
        }
        return seq to body
    }

    private fun writeRawPacket(output: OutputStream, seq: Int, payload: ByteArray) {
        output.write(payload.size and 0xFF)
        output.write((payload.size shr 8) and 0xFF)
        output.write((payload.size shr 16) and 0xFF)
        output.write(seq and 0xFF)
        output.write(payload)
        output.flush()
    }

    private fun writeOkPacket(output: OutputStream, seq: Int) {
        writeRawPacket(output, seq, byteArrayOf(0x00, 0x00, 0x00, 0x02, 0x00, 0x00, 0x00))
    }

    private fun writeErrPacket(output: OutputStream, seq: Int, code: Int, message: String) {
        val out = ByteArrayOutputStream()
        out.write(0xFF)
        out.write(code and 0xFF)
        out.write((code shr 8) and 0xFF)
        out.write("#28000".toByteArray())
        out.write(message.toByteArray(Charsets.UTF_8))
        writeRawPacket(output, seq, out.toByteArray())
    }
}

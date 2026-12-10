package com.example.service

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

class MySqlProtocolException(
    val errorCode: Int,
    override val message: String,
    cause: Throwable? = null
) : IOException(message, cause)

/**
 * Pure-Kotlin MySQL 8.0+ / MariaDB native wire protocol client over mandatory TLS.
 *
 * Designed specifically for Android compatibility with Aiven MySQL:
 * - Zero desktop JDBC dependencies (no javax.naming / java.lang.management crashes on ART).
 * - Mandatory TLS upgrade (`SSLRequest` -> TLS 1.2/1.3 `SSLSocket` with SNI).
 * - Supports Aiven CA PEM verification (`ca.pem`) and TOFU SHA-256 certificate pinning fallback.
 * - Full `caching_sha2_password` (fast + TLS full auth) and `mysql_native_password` support.
 * - Binary prepared statements (`COM_STMT_PREPARE` + `COM_STMT_EXECUTE`) for safe parameterized SQL.
 */
class AivenMySqlClient private constructor(
    private var socket: Socket,
    private var input: BufferedInputStream,
    private var output: BufferedOutputStream,
    val serverVersion: String,
    val discoveredServerCertSha256: String?
) : Closeable {

    companion object {
        private const val MAX_SINGLE_PACKET_PAYLOAD = 0xFFFFFF
        private const val DEFAULT_CHARSET_UTF8MB4 = 45 // utf8mb4_general_ci

        // MySQL Capability Flags
        private const val CLIENT_LONG_PASSWORD = 0x00000001
        private const val CLIENT_LONG_FLAG = 0x00000004
        private const val CLIENT_CONNECT_WITH_DB = 0x00000008
        private const val CLIENT_PROTOCOL_41 = 0x00000200
        private const val CLIENT_SSL = 0x00000800
        private const val CLIENT_TRANSACTIONS = 0x00002000
        private const val CLIENT_SECURE_CONNECTION = 0x00008000
        private const val CLIENT_PLUGIN_AUTH = 0x00080000
        private const val CLIENT_PLUGIN_AUTH_LENENC_CLIENT_DATA = 0x00200000

        // MySQL Commands
        private const val COM_QUIT = 0x01
        private const val COM_QUERY = 0x03
        private const val COM_STMT_PREPARE = 0x16
        private const val COM_STMT_EXECUTE = 0x17
        private const val COM_STMT_CLOSE = 0x19

        // MySQL Field Types
        private const val MYSQL_TYPE_VAR_STRING = 0xFD

        private const val PLUGIN_CACHING_SHA2 = "caching_sha2_password"
        private const val PLUGIN_NATIVE = "mysql_native_password"

        /**
         * Opens a mandatory TLS-encrypted MySQL session to Aiven MySQL.
         */
        fun connect(
            host: String,
            port: Int,
            database: String,
            username: String,
            password: String,
            caCertPem: String? = null,
            pinnedServerCertSha256: String? = null,
            connectTimeoutMs: Int = 15_000,
            readTimeoutMs: Int = 30_000
        ): AivenMySqlClient {
            val cleanHost = host.trim()
            val cleanDb = database.trim()
            val cleanUser = username.trim()

            val plainSocket = Socket()
            plainSocket.soTimeout = readTimeoutMs
            plainSocket.tcpNoDelay = true
            plainSocket.connect(InetSocketAddress(cleanHost, port), connectTimeoutMs)

            var activeSocket: Socket = plainSocket
            try {
                var input = BufferedInputStream(plainSocket.getInputStream(), 65536)
                var output = BufferedOutputStream(plainSocket.getOutputStream(), 65536)

                // 1. Read Initial Handshake Packet (v10)
                val handshakePacket = readPacket(input)
                val handshake = parseInitialHandshake(handshakePacket.payload)

                if ((handshake.capabilities and CLIENT_SSL) == 0) {
                    throw SSLException("MySQL server does not advertise TLS/SSL support.")
                }

                var clientCapabilities = CLIENT_LONG_PASSWORD or
                    CLIENT_LONG_FLAG or
                    CLIENT_PROTOCOL_41 or
                    CLIENT_SSL or
                    CLIENT_TRANSACTIONS or
                    CLIENT_SECURE_CONNECTION or
                    CLIENT_PLUGIN_AUTH

                if (cleanDb.isNotEmpty()) {
                    clientCapabilities = clientCapabilities or CLIENT_CONNECT_WITH_DB
                }
                if ((handshake.capabilities and CLIENT_PLUGIN_AUTH_LENENC_CLIENT_DATA) != 0) {
                    clientCapabilities = clientCapabilities or CLIENT_PLUGIN_AUTH_LENENC_CLIENT_DATA
                }

                // 2. Send SSLRequest packet (seq = 1)
                var seq = (handshakePacket.sequenceId + 1) and 0xFF
                writePacket(output, seq, buildSslRequest(clientCapabilities))
                seq = (seq + 1) and 0xFF

                // 3. Upgrade TCP socket to TLS (SSLSocket) with Aiven CA verification or TOFU pinning
                val tlsResult = buildSslContext(
                    caCertPem = caCertPem,
                    pinnedServerCertSha256 = pinnedServerCertSha256
                )
                val sslSocket = tlsResult.sslContext.socketFactory.createSocket(
                    plainSocket,
                    cleanHost,
                    port,
                    true
                ) as SSLSocket
                activeSocket = sslSocket
                sslSocket.soTimeout = readTimeoutMs
                sslSocket.enabledProtocols = sslSocket.supportedProtocols
                    .filter { it == "TLSv1.3" || it == "TLSv1.2" }
                    .toTypedArray()
                    .ifEmpty { sslSocket.enabledProtocols }

                // Configure SNI hostname for Aiven MySQL virtual hosts
                runCatching {
                    val params = sslSocket.sslParameters
                    if (!isIpLiteral(cleanHost)) {
                        params.serverNames = listOf(SNIHostName(cleanHost))
                    }
                    // When verifying with an explicit Aiven CA cert, also enforce hostname verification
                    if (!caCertPem.isNullOrBlank()) {
                        params.endpointIdentificationAlgorithm = "HTTPS"
                    }
                    sslSocket.sslParameters = params
                }

                sslSocket.startHandshake()

                val leafCertSha256 = runCatching {
                    val peerCert = sslSocket.session.peerCertificates.firstOrNull() as? X509Certificate
                    peerCert?.let { sha256Hex(it.encoded) }
                }.getOrNull()

                input = BufferedInputStream(sslSocket.getInputStream(), 65536)
                output = BufferedOutputStream(sslSocket.getOutputStream(), 65536)

                // 4. Send HandshakeResponse41 inside encrypted TLS tunnel
                val initialPlugin = handshake.authPluginName.ifBlank { PLUGIN_CACHING_SHA2 }
                val authResp = computeAuthResponse(initialPlugin, password, handshake.scramble)
                val handshakeResponse = buildHandshakeResponse41(
                    capabilities = clientCapabilities,
                    username = cleanUser,
                    authResponse = authResp,
                    database = cleanDb,
                    authPluginName = initialPlugin
                )
                writePacket(output, seq, handshakeResponse)
                seq = (seq + 1) and 0xFF

                // 5. Complete authentication handshake loop (OK / AuthMoreData / AuthSwitchRequest / ERR)
                var currentPlugin = initialPlugin
                var authenticated = false
                var authRounds = 0
                while (!authenticated) {
                    if (++authRounds > 8) {
                        throw MySqlProtocolException(1045, "Authentication handshake exceeded maximum rounds.")
                    }
                    val resp = readPacket(input)
                    seq = (resp.sequenceId + 1) and 0xFF
                    if (resp.payload.isEmpty()) {
                        throw MySqlProtocolException(2013, "Empty authentication response from MySQL server.")
                    }
                    when (val header = resp.payload[0].toInt() and 0xFF) {
                        0x00 -> authenticated = true
                        0xFF -> throw parseErrPacket(resp.payload)
                        0xFE -> {
                            // AuthSwitchRequest: 0xFE + plugin_name\0 + auth_plugin_data
                            val switchReq = parseAuthSwitchRequest(resp.payload)
                            currentPlugin = switchReq.pluginName
                            val switchResp = computeAuthResponse(currentPlugin, password, switchReq.scramble)
                            writePacket(output, seq, switchResp)
                            seq = (seq + 1) and 0xFF
                        }
                        0x01 -> {
                            // AuthMoreData (caching_sha2_password)
                            val status = if (resp.payload.size > 1) resp.payload[1].toInt() and 0xFF else 0
                            when (status) {
                                0x03 -> {
                                    // Fast auth succeeded; next packet is OK_Packet
                                }
                                0x04 -> {
                                    // Full auth required: since we are inside TLS, send password + NUL
                                    val pwBytes = password.toByteArray(Charsets.UTF_8)
                                    val fullAuthPayload = ByteArray(pwBytes.size + 1)
                                    System.arraycopy(pwBytes, 0, fullAuthPayload, 0, pwBytes.size)
                                    writePacket(output, seq, fullAuthPayload)
                                    seq = (seq + 1) and 0xFF
                                }
                                else -> {
                                    throw MySqlProtocolException(
                                        1045,
                                        "Unsupported authentication challenge (0x${status.toString(16)}) for $currentPlugin."
                                    )
                                }
                            }
                        }
                        else -> {
                            throw MySqlProtocolException(
                                2013,
                                "Unexpected packet header 0x${header.toString(16)} during authentication."
                            )
                        }
                    }
                }

                val client = AivenMySqlClient(
                    socket = sslSocket,
                    input = input,
                    output = output,
                    serverVersion = handshake.serverVersion,
                    discoveredServerCertSha256 = leafCertSha256
                )
                // Ensure UTF-8mb4 connection charset for Bengali text fidelity
                client.executeSimpleQuery("SET NAMES utf8mb4")
                return client
            } catch (e: Exception) {
                runCatching { activeSocket.close() }
                runCatching { plainSocket.close() }
                throw e
            }
        }

        private data class HandshakeInfo(
            val serverVersion: String,
            val capabilities: Int,
            val scramble: ByteArray,
            val authPluginName: String
        )

        private data class AuthSwitchInfo(
            val pluginName: String,
            val scramble: ByteArray
        )

        private data class Packet(
            val sequenceId: Int,
            val payload: ByteArray
        )

        private data class SslContextHolder(
            val sslContext: SSLContext
        )

        private fun parseInitialHandshake(payload: ByteArray): HandshakeInfo {
            var pos = 0
            if (payload.isEmpty()) throw MySqlProtocolException(2013, "Empty MySQL handshake packet.")
            val protocolVersion = payload[pos++].toInt() and 0xFF
            if (protocolVersion == 0xFF) throw parseErrPacket(payload)
            if (protocolVersion != 10) {
                throw MySqlProtocolException(2013, "Unsupported MySQL protocol version: $protocolVersion")
            }

            val versionStart = pos
            while (pos < payload.size && payload[pos].toInt() != 0) pos++
            val serverVersion = String(payload, versionStart, pos - versionStart, Charsets.UTF_8)
            pos++ // skip NUL

            pos += 4 // connection_id
            val saltPart1 = payload.copyOfRange(pos, (pos + 8).coerceAtMost(payload.size))
            pos += 8
            pos += 1 // filler 0x00

            var capLow = 0
            if (pos + 2 <= payload.size) {
                capLow = readUInt16LE(payload, pos)
                pos += 2
            }

            var capHigh = 0
            var authPluginDataLen = 0
            if (pos < payload.size) {
                pos += 1 // character_set
                pos += 2 // status_flags
                if (pos + 2 <= payload.size) {
                    capHigh = readUInt16LE(payload, pos)
                    pos += 2
                }
                if (pos < payload.size) {
                    authPluginDataLen = payload[pos++].toInt() and 0xFF
                }
                pos += 10 // reserved 10 zero bytes
            }

            val capabilities = capLow or (capHigh shl 16)
            val saltOut = ByteArrayOutputStream()
            saltOut.write(saltPart1)

            if ((capabilities and CLIENT_SECURE_CONNECTION) != 0 && pos < payload.size) {
                val part2Len = maxOf(13, authPluginDataLen - 8).coerceAtMost(payload.size - pos)
                val part2 = payload.copyOfRange(pos, pos + part2Len)
                pos += part2Len
                // Strip trailing NUL byte (MySQL scramble is 20 bytes: 8 + 12)
                val usefulLen = if (part2.isNotEmpty() && part2.last().toInt() == 0) part2.size - 1 else part2.size
                saltOut.write(part2, 0, usefulLen.coerceAtMost(12))
            }

            var authPluginName = ""
            if ((capabilities and CLIENT_PLUGIN_AUTH) != 0 && pos < payload.size) {
                val start = pos
                while (pos < payload.size && payload[pos].toInt() != 0) pos++
                authPluginName = String(payload, start, pos - start, Charsets.UTF_8)
            }

            return HandshakeInfo(
                serverVersion = serverVersion,
                capabilities = capabilities,
                scramble = saltOut.toByteArray(),
                authPluginName = authPluginName
            )
        }

        private fun parseAuthSwitchRequest(payload: ByteArray): AuthSwitchInfo {
            var pos = 1 // skip 0xFE
            val start = pos
            while (pos < payload.size && payload[pos].toInt() != 0) pos++
            val pluginName = String(payload, start, pos - start, Charsets.UTF_8)
            if (pos < payload.size) pos++ // skip NUL

            val remaining = if (pos < payload.size) payload.copyOfRange(pos, payload.size) else ByteArray(0)
            val cleanScramble = if (remaining.isNotEmpty() && remaining.last().toInt() == 0) {
                remaining.copyOfRange(0, remaining.size - 1)
            } else {
                remaining
            }
            return AuthSwitchInfo(pluginName, cleanScramble)
        }

        private fun buildSslRequest(capabilities: Int): ByteArray {
            val out = ByteArrayOutputStream(32)
            writeUInt32LE(out, capabilities)
            writeUInt32LE(out, 0x01000000) // max packet size (16 MB)
            out.write(DEFAULT_CHARSET_UTF8MB4)
            out.write(ByteArray(23))
            return out.toByteArray()
        }

        private fun buildHandshakeResponse41(
            capabilities: Int,
            username: String,
            authResponse: ByteArray,
            database: String,
            authPluginName: String
        ): ByteArray {
            val out = ByteArrayOutputStream(128)
            writeUInt32LE(out, capabilities)
            writeUInt32LE(out, 0x01000000) // max packet size (16 MB)
            out.write(DEFAULT_CHARSET_UTF8MB4)
            out.write(ByteArray(23))
            out.write(username.toByteArray(Charsets.UTF_8))
            out.write(0)
            writeLengthEncodedInt(out, authResponse.size.toLong())
            out.write(authResponse)
            if ((capabilities and CLIENT_CONNECT_WITH_DB) != 0) {
                out.write(database.toByteArray(Charsets.UTF_8))
                out.write(0)
            }
            if ((capabilities and CLIENT_PLUGIN_AUTH) != 0) {
                out.write(authPluginName.toByteArray(Charsets.UTF_8))
                out.write(0)
            }
            return out.toByteArray()
        }

        internal fun computeAuthResponse(pluginName: String, password: String, scramble: ByteArray): ByteArray {
            if (password.isEmpty()) return ByteArray(0)
            val pwBytes = password.toByteArray(Charsets.UTF_8)
            return when (pluginName) {
                PLUGIN_NATIVE -> {
                    val sha1 = MessageDigest.getInstance("SHA-1")
                    val stage1 = sha1.digest(pwBytes)
                    sha1.reset()
                    val stage2 = sha1.digest(stage1)
                    sha1.reset()
                    sha1.update(scramble)
                    sha1.update(stage2)
                    val combined = sha1.digest()
                    xorBytes(stage1, combined)
                }
                else -> {
                    // caching_sha2_password: XOR(SHA256(pw), SHA256(SHA256(SHA256(pw)) || scramble))
                    val sha256 = MessageDigest.getInstance("SHA-256")
                    val stage1 = sha256.digest(pwBytes)
                    sha256.reset()
                    val stage2 = sha256.digest(stage1)
                    sha256.reset()
                    sha256.update(stage2)
                    sha256.update(scramble)
                    val combined = sha256.digest()
                    xorBytes(stage1, combined)
                }
            }
        }

        private fun xorBytes(a: ByteArray, b: ByteArray): ByteArray {
            val len = minOf(a.size, b.size)
            val result = ByteArray(len)
            for (i in 0 until len) {
                result[i] = (a[i].toInt() xor b[i].toInt()).toByte()
            }
            return result
        }

        /**
         * Builds TLS SSLContext:
         * 1. If Aiven CA PEM is provided, strictly verifies the server certificate chain against it.
         * 2. Otherwise, checks Android's default system CAs; for Aiven's project-scoped CA certificates,
         *    validates certificate dates and enforces SHA-256 leaf-certificate pinning (TOFU).
         */
        private fun buildSslContext(
            caCertPem: String?,
            pinnedServerCertSha256: String?
        ): SslContextHolder {
            val cleanPem = caCertPem?.trim().orEmpty()
            val trustManager: X509TrustManager = if (cleanPem.isNotEmpty()) {
                buildPemTrustManager(cleanPem)
            } else {
                val defaultTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
                defaultTmf.init(null as KeyStore?)
                val systemTm = defaultTmf.trustManagers.filterIsInstance<X509TrustManager>().first()
                buildTofuAwareTrustManager(systemTm, pinnedServerCertSha256?.trim().orEmpty())
            }

            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, arrayOf(trustManager), SecureRandom())
            return SslContextHolder(ctx)
        }

        private fun buildPemTrustManager(caCertPem: String): X509TrustManager {
            val certFactory = CertificateFactory.getInstance("X.509")
            val certs = certFactory.generateCertificates(
                ByteArrayInputStream(caCertPem.toByteArray(Charsets.UTF_8))
            )
            if (certs.isEmpty()) {
                throw CertificateException("Provided Aiven CA certificate PEM is empty or invalid.")
            }
            val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
            certs.forEachIndexed { index, cert ->
                keyStore.setCertificateEntry("aiven_ca_$index", cert)
            }
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(keyStore)
            return tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
        }

        private fun buildTofuAwareTrustManager(
            systemTrustManager: X509TrustManager,
            pinnedSha256: String
        ): X509TrustManager {
            return object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    systemTrustManager.checkClientTrusted(chain, authType)
                }

                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    if (chain.isNullOrEmpty()) {
                        throw CertificateException("Server presented no TLS certificate.")
                    }
                    // Always enforce certificate validity period on the server leaf certificate
                    val leaf = chain[0]
                    leaf.checkValidity()

                    // Try standard system CA verification first
                    val systemValid = runCatching {
                        systemTrustManager.checkServerTrusted(chain, authType)
                    }.isSuccess
                    if (systemValid) return

                    // For Aiven project-scoped CA certificates when user did not supply ca.pem:
                    // Enforce SHA-256 fingerprint pinning once pinned on first verified handshake.
                    val actualSha256 = sha256Hex(leaf.encoded)
                    if (pinnedSha256.isNotEmpty() && !pinnedSha256.equals(actualSha256, ignoreCase = true)) {
                        throw CertificateException(
                            "Server TLS certificate fingerprint changed unexpectedly. " +
                                "Update Database Configuration or provide the Aiven CA certificate."
                        )
                    }
                }

                override fun getAcceptedIssuers(): Array<X509Certificate> = systemTrustManager.acceptedIssuers
            }
        }

        private fun sha256Hex(data: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(data)
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                sb.append(String.format("%02x", b.toInt() and 0xFF))
            }
            return sb.toString()
        }

        private fun isIpLiteral(host: String): Boolean {
            return host.matches(Regex("""^\d{1,3}(\.\d{1,3}){3}$""")) || host.contains(":")
        }

        private fun readPacket(input: InputStream): Packet {
            val out = ByteArrayOutputStream()
            var lastSeq = 0
            while (true) {
                val header = readExact(input, 4)
                val length = (header[0].toInt() and 0xFF) or
                    ((header[1].toInt() and 0xFF) shl 8) or
                    ((header[2].toInt() and 0xFF) shl 16)
                lastSeq = header[3].toInt() and 0xFF
                if (length > 0) {
                    val chunk = readExact(input, length)
                    out.write(chunk)
                }
                if (length < MAX_SINGLE_PACKET_PAYLOAD) break
            }
            return Packet(lastSeq, out.toByteArray())
        }

        private fun writePacket(output: OutputStream, startSequenceId: Int, payload: ByteArray) {
            var offset = 0
            var seq = startSequenceId and 0xFF
            while (true) {
                val chunkLen = minOf(payload.size - offset, MAX_SINGLE_PACKET_PAYLOAD)
                output.write(chunkLen and 0xFF)
                output.write((chunkLen shr 8) and 0xFF)
                output.write((chunkLen shr 16) and 0xFF)
                output.write(seq)
                if (chunkLen > 0) {
                    output.write(payload, offset, chunkLen)
                }
                offset += chunkLen
                seq = (seq + 1) and 0xFF
                if (chunkLen < MAX_SINGLE_PACKET_PAYLOAD) break
            }
            output.flush()
        }

        private fun readExact(input: InputStream, count: Int): ByteArray {
            val buf = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val read = input.read(buf, offset, count - offset)
                if (read < 0) throw EOFException("Unexpected end of stream from MySQL server.")
                offset += read
            }
            return buf
        }

        private fun parseErrPacket(payload: ByteArray): MySqlProtocolException {
            val errCode = if (payload.size >= 3) readUInt16LE(payload, 1) else 0
            var msgOffset = 3
            if (payload.size >= 9 && payload[3].toInt() == '#'.code) {
                msgOffset = 9 // skip '#' + 5-byte SQLSTATE
            }
            val msg = if (msgOffset < payload.size) {
                String(payload, msgOffset, payload.size - msgOffset, Charsets.UTF_8)
            } else {
                "MySQL server error ($errCode)"
            }
            return MySqlProtocolException(errCode, msg)
        }

        private fun isEofPacket(payload: ByteArray): Boolean {
            return payload.isNotEmpty() && (payload[0].toInt() and 0xFF) == 0xFE && payload.size < 9
        }

        private fun readUInt16LE(data: ByteArray, offset: Int): Int {
            return (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)
        }

        private fun readUInt32LE(data: ByteArray, offset: Int): Int {
            return (data[offset].toInt() and 0xFF) or
                ((data[offset + 1].toInt() and 0xFF) shl 8) or
                ((data[offset + 2].toInt() and 0xFF) shl 16) or
                ((data[offset + 3].toInt() and 0xFF) shl 24)
        }

        private fun writeUInt32LE(out: OutputStream, value: Int) {
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
            out.write((value shr 16) and 0xFF)
            out.write((value shr 24) and 0xFF)
        }

        internal fun writeLengthEncodedInt(out: OutputStream, value: Long) {
            when {
                value < 251L -> out.write(value.toInt())
                value < 65536L -> {
                    out.write(0xFC)
                    out.write((value and 0xFF).toInt())
                    out.write(((value shr 8) and 0xFF).toInt())
                }
                value < 16777216L -> {
                    out.write(0xFD)
                    out.write((value and 0xFF).toInt())
                    out.write(((value shr 8) and 0xFF).toInt())
                    out.write(((value shr 16) and 0xFF).toInt())
                }
                else -> {
                    out.write(0xFE)
                    for (shift in 0..56 step 8) {
                        out.write(((value shr shift) and 0xFF).toInt())
                    }
                }
            }
        }

        private fun readLengthEncodedInt(data: ByteArray, offset: Int): Long {
            val first = data[offset].toInt() and 0xFF
            return when {
                first < 251 -> first.toLong()
                first == 0xFC -> readUInt16LE(data, offset + 1).toLong()
                first == 0xFD -> (data[offset + 1].toInt() and 0xFF).toLong() or
                    ((data[offset + 2].toInt() and 0xFF).toLong() shl 8) or
                    ((data[offset + 3].toInt() and 0xFF).toLong() shl 16)
                else -> {
                    var res = 0L
                    for (i in 0 until 8) {
                        res = res or ((data[offset + 1 + i].toInt() and 0xFF).toLong() shl (i * 8))
                    }
                    res
                }
            }
        }
    }

    /**
     * Executes a simple SQL statement (DDL or simple SELECT like `SELECT 1`) and drains any result set.
     */
    fun executeSimpleQuery(sql: String) {
        val sqlBytes = sql.toByteArray(Charsets.UTF_8)
        val cmd = ByteArray(1 + sqlBytes.size)
        cmd[0] = COM_QUERY.toByte()
        System.arraycopy(sqlBytes, 0, cmd, 1, sqlBytes.size)
        writePacket(output, 0, cmd)

        val first = readPacket(input).payload
        if (first.isEmpty()) throw MySqlProtocolException(2013, "Empty query response.")
        when (first[0].toInt() and 0xFF) {
            0x00 -> return // OK_Packet
            0xFF -> throw parseErrPacket(first)
            else -> {
                // Text ResultSet: columnCount -> N column defs -> EOF -> rows -> EOF
                val colCount = readLengthEncodedInt(first, 0).toInt()
                repeat(colCount) { readPacket(input) }
                val colEof = readPacket(input).payload
                if (colEof.isNotEmpty() && (colEof[0].toInt() and 0xFF) == 0xFF) {
                    throw parseErrPacket(colEof)
                }
                while (true) {
                    val row = readPacket(input).payload
                    if (row.isEmpty() || isEofPacket(row)) break
                    if ((row[0].toInt() and 0xFF) == 0xFF) throw parseErrPacket(row)
                }
            }
        }
    }

    /**
     * Executes a parameterized SQL INSERT/UPDATE statement using MySQL binary prepared statements
     * (`COM_STMT_PREPARE` + `COM_STMT_EXECUTE` + `COM_STMT_CLOSE`) to prevent SQL injection and
     * guarantee lossless UTF-8 encoding for large JSON payloads.
     */
    fun executePreparedUpdate(sql: String, stringParams: List<String>) {
        // 1. COM_STMT_PREPARE
        val sqlBytes = sql.toByteArray(Charsets.UTF_8)
        val prepareCmd = ByteArray(1 + sqlBytes.size)
        prepareCmd[0] = COM_STMT_PREPARE.toByte()
        System.arraycopy(sqlBytes, 0, prepareCmd, 1, sqlBytes.size)
        writePacket(output, 0, prepareCmd)

        val prepareOk = readPacket(input).payload
        if (prepareOk.isEmpty()) throw MySqlProtocolException(2013, "Empty prepare response.")
        if ((prepareOk[0].toInt() and 0xFF) == 0xFF) throw parseErrPacket(prepareOk)
        if ((prepareOk[0].toInt() and 0xFF) != 0x00 || prepareOk.size < 12) {
            throw MySqlProtocolException(2013, "Invalid COM_STMT_PREPARE response.")
        }

        val statementId = readUInt32LE(prepareOk, 1)
        val numColumns = readUInt16LE(prepareOk, 5)
        val numParams = readUInt16LE(prepareOk, 7)

        // Drain parameter metadata + EOF
        if (numParams > 0) {
            repeat(numParams) { readPacket(input) }
            readPacket(input) // EOF
        }
        // Drain column metadata + EOF
        if (numColumns > 0) {
            repeat(numColumns) { readPacket(input) }
            readPacket(input) // EOF
        }

        try {
            if (numParams != stringParams.size) {
                throw MySqlProtocolException(
                    1210,
                    "Prepared statement parameter mismatch (expected $numParams, got ${stringParams.size})."
                )
            }

            // 2. COM_STMT_EXECUTE
            val execOut = ByteArrayOutputStream(256 + stringParams.sumOf { it.length })
            execOut.write(COM_STMT_EXECUTE)
            writeUInt32LE(execOut, statementId)
            execOut.write(0x00) // CURSOR_TYPE_NO_CURSOR
            writeUInt32LE(execOut, 1) // iteration_count = 1

            if (numParams > 0) {
                val nullBitmapLen = (numParams + 7) / 8
                execOut.write(ByteArray(nullBitmapLen)) // all parameters non-null
                execOut.write(0x01) // new_params_bind_flag = 1

                repeat(numParams) {
                    execOut.write(MYSQL_TYPE_VAR_STRING)
                    execOut.write(0x00) // signed flag
                }
                for (param in stringParams) {
                    val paramBytes = param.toByteArray(Charsets.UTF_8)
                    writeLengthEncodedInt(execOut, paramBytes.size.toLong())
                    execOut.write(paramBytes)
                }
            }

            writePacket(output, 0, execOut.toByteArray())
            val execResp = readPacket(input).payload
            if (execResp.isEmpty()) throw MySqlProtocolException(2013, "Empty execute response.")
            if ((execResp[0].toInt() and 0xFF) == 0xFF) throw parseErrPacket(execResp)
        } finally {
            // 3. COM_STMT_CLOSE (no response expected from server)
            runCatching {
                val closeOut = ByteArrayOutputStream(5)
                closeOut.write(COM_STMT_CLOSE)
                writeUInt32LE(closeOut, statementId)
                writePacket(output, 0, closeOut.toByteArray())
            }
        }
    }

    override fun close() {
        runCatching {
            writePacket(output, 0, byteArrayOf(COM_QUIT.toByte()))
        }
        runCatching { socket.close() }
    }
}

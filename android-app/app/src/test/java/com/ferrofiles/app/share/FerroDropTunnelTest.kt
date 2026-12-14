package com.ferrofiles.app.share

import com.ferrofiles.app.remote.RemoteProtocol
import com.ferrofiles.app.remote.RemoteServerConfig
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class FerroDropTunnelTest {

    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("ferro_tunnel_test_").toFile()
    }

    @After
    fun tearDown() {
        tempRoot.deleteRecursively()
    }

    @Test
    fun stripAnsiEscapes_removesCsiOscEscAndNormalizesLineEndings() {
        val colored = "\u001B[2J\u001B[H\u001B[1;32mConnected!\u001B[0m\r\n" +
            "\u001B[38;5;39mURL:\u001B[0m " +
            "\u001B]8;;https://rnx-abc.a.free.pinggy.link\u0007" +
            "https://rnx-abc.a.free.pinggy.link" +
            "\u001B]8;;\u0007\r" +
            "\u001B[?25lDone"

        val stripped = stripAnsiEscapes(colored)
        assertEquals(
            "Connected!\nURL: https://rnx-abc.a.free.pinggy.link\nDone",
            stripped
        )
        assertEquals("Clean", FerroDropTunnelManager.stripAnsiEscapes("\u001B[31mClean\u001B[0m"))
        assertEquals("", stripAnsiEscapes(""))
    }

    @Test
    fun extractPinggyPublicUrl_prefersHttpsOverHttpAcrossAnsiBanner() {
        val banner = """
            ${"\u001B"}[2J${"\u001B"}[H${"\u001B"}[36mAllocated port 0 for remote forward.${"\u001B"}[0m
            ${"\u001B"}[33mhttp://rnzab-12-34-56-78.a.free.pinggy.link${"\u001B"}[0m
            ${"\u001B"}[1;32mhttps://${"\u001B"}[0;32mrnzab-12-34-56-78.a.free.pinggy.link${"\u001B"}[0m
            Dashboard: https://dashboard.pinggy.io/tunnel/123
        """.trimIndent()

        assertEquals(
            "https://rnzab-12-34-56-78.a.free.pinggy.link",
            extractPinggyPublicUrl(banner)
        )

        val customSubdomain = "Your tunnel: \u001B[1;35mhttps://ferro-drop.pro.pinggy.link/ \u001B[0m"
        assertEquals(
            "https://ferro-drop.pro.pinggy.link",
            FerroDropTunnelManager.extractPinggyPublicUrl(customSubdomain)
        )

        // Live 2026 Pinggy TUI banner variants (.free.pinggy.net & .run.pinggy-free.link with cursor escapes / box chars)
        val live2026Banner = "UpgradetoPinggyProto│https://dashboard.pinggy.io│" +
            "\u001B[12;5Hhttps://hzutg-204-51-40-19.free.pinggy.net\u001B[13;5H" +
            "https://qdirp-204-51-40-19.run.pinggy-free.link\u001B[15;1HPress`h`forkeybindings"
        assertEquals(
            "https://hzutg-204-51-40-19.free.pinggy.net",
            extractPinggyPublicUrl(live2026Banner)
        )

        val runFreeOnly = "URL:│https://qdirp-204-51-40-19.run.pinggy-free.link│"
        assertEquals(
            "https://qdirp-204-51-40-19.run.pinggy-free.link",
            extractPinggyPublicUrl(runFreeOnly)
        )

        // Plain http:// only must not match https:// regex
        assertNull(extractPinggyPublicUrl("http://rnzab-12-34-56-78.a.free.pinggy.link"))
        // Unrelated pinggy.io link or spoofed suffix must not match
        assertNull(extractPinggyPublicUrl("https://dashboard.pinggy.io"))
        assertNull(extractPinggyPublicUrl("https://fake.pinggy.link.attacker.example"))
        assertNull(extractPinggyPublicUrl("   "))
    }

    @Test
    fun buildPinggyUsername_formatsFreeAndProTokensWithHttpsFlag() {
        assertEquals("x:https+free", buildPinggyUsername(null, forceHttps = true))
        assertEquals("x:https+free", buildPinggyUsername("", forceHttps = true))
        assertEquals("x:https+free", buildPinggyUsername("   ", forceHttps = true))
        assertEquals("free", buildPinggyUsername(null, forceHttps = false))

        assertEquals("proToken99+x:https", buildPinggyUsername("  proToken99  ", forceHttps = true))
        assertEquals("proToken99", buildPinggyUsername("  proToken99  ", forceHttps = false))
        assertEquals("abc+x:https", FerroDropTunnelManager.buildPinggyUsername("abc"))
    }

    @Test
    fun sanitizeTunnelHostAndPort_parsesPrefixesPortsAndRejectsSpaces() {
        assertEquals(
            "vps.ferrofiles.dev" to 2222,
            sanitizeTunnelHostAndPort("sftp://ubuntu@vps.ferrofiles.dev:2222/var/www", 22)
        )
        assertEquals(
            "192.168.10.50" to 2200,
            sanitizeTunnelHostAndPort("SSH://root@192.168.10.50:2200", 22)
        )
        assertEquals(
            "my-vps.example.org" to 22,
            sanitizeTunnelHostAndPort("  my-vps.example.org  ", 22)
        )
        assertEquals(
            "2001:db8::1" to 2222,
            sanitizeTunnelHostAndPort("[2001:db8::1]:2222", 22)
        )
        assertEquals(
            "2001:db8::1" to 22,
            sanitizeTunnelHostAndPort("[2001:db8::1]", 22)
        )

        val badInputs = listOf(
            "",
            "   ",
            "my vps.com",
            "sftp://bad host.example.com:22",
            "vps.example.com:0",
            "vps.example.com:70000",
            "vps.example.com:notaport"
        )
        for (bad in badInputs) {
            try {
                sanitizeTunnelHostAndPort(bad, 22)
                fail("Expected IllegalArgumentException for '$bad'")
            } catch (_: IllegalArgumentException) {
                // Expected
            }
        }
    }

    @Test
    fun extractCustomTunnelUrl_formatsCleanEndpointUrl() {
        assertEquals(
            "http://vps.example.com:8765",
            extractCustomTunnelUrl("vps.example.com", 8765)
        )
        assertEquals(
            "http://vps.example.com:8765",
            extractCustomTunnelUrl("sftp://admin@vps.example.com:2222/uploads", 8765)
        )
        assertEquals(
            "http://[2001:db8::1]:8765",
            extractCustomTunnelUrl("2001:db8::1", 8765)
        )
        assertEquals(
            "http://vps.example.com",
            extractCustomTunnelUrl("vps.example.com", 80, useHttps = false)
        )
        assertEquals(
            "https://vps.example.com",
            extractCustomTunnelUrl("vps.example.com", 443, useHttps = true)
        )
        assertEquals(
            "https://vps.example.com:8443",
            FerroDropTunnelManager.extractCustomTunnelUrl("vps.example.com", 8443, useHttps = true)
        )
    }

    @Test
    fun tunnelManager_validatesInputsBeforeConnecting() {
        val manager = FerroDropTunnelManager()
        assertFalse(manager.isActive())
        manager.stopTunnel() // No-op when idle

        val errors = CopyOnWriteArrayList<String>()
        val listener = object : TunnelListener {
            override fun onError(message: String) {
                errors.add(message)
            }
        }

        manager.startPinggyTunnel(localPort = 0, listener = listener)
        assertEquals(1, errors.size)
        assertFalse(manager.isActive())

        val webDavCfg = RemoteServerConfig(
            id = "wd-1",
            name = "Nextcloud",
            protocol = RemoteProtocol.WEBDAV,
            hostOrEndpoint = "https://cloud.example.com/dav",
            port = 443,
            username = "alice"
        )
        manager.startCustomSshTunnel(localPort = 8765, config = webDavCfg, listener = listener)
        assertEquals(2, errors.size)

        val badSpaceSftp = RemoteServerConfig(
            id = "sftp-bad",
            name = "Bad VPS",
            protocol = RemoteProtocol.SFTP,
            hostOrEndpoint = "my bad vps.com",
            port = 22,
            username = "root"
        )
        manager.startCustomSshTunnel(localPort = 8765, config = badSpaceSftp, listener = listener)
        assertEquals(3, errors.size)
        assertFalse(manager.isActive())
    }

    @Test
    fun cloudDropHelpers_formatFolderPathsDeduplicateAndEncodeWebDavUrls() {
        val folderName = buildCloudDropFolderName(1_700_000_000_000L)
        assertTrue(folderName.matches(Regex("""FerroFilesDrop_\d{8}_\d{6}""")))

        assertEquals(
            "/FerroFilesDrop_20261214_120000",
            buildCloudDropFolderPath("/", "FerroFilesDrop_20261214_120000")
        )
        assertEquals(
            "/uploads/FerroFilesDrop_20261214_120000",
            buildCloudDropFolderPath("/uploads/", "FerroFilesDrop_20261214_120000")
        )
        assertEquals(
            "uploads/FerroFilesDrop_20261214_120000",
            buildCloudDropFolderPath("uploads", "FerroFilesDrop_20261214_120000")
        )

        val used = linkedSetOf<String>()
        assertEquals("foto.jpg", deduplicateCloudFileName("../../foto.jpg", used))
        assertEquals("foto (1).jpg", deduplicateCloudFileName("foto.jpg", used))

        val webDavCfg = RemoteServerConfig(
            id = "dav-1",
            name = "Cloud",
            protocol = RemoteProtocol.WEBDAV,
            hostOrEndpoint = "https://cloud.example.com/remote.php/dav/files/alice/",
            port = 443,
            username = "",
            secret = ""
        )
        assertEquals(
            "https://cloud.example.com/remote.php/dav/files/alice/FerroDrop/laporan%20%281%29.pdf",
            buildWebDavFileUrl(webDavCfg, "/FerroDrop/laporan (1).pdf")
        )

        val sftpCfg = webDavCfg.copy(protocol = RemoteProtocol.SFTP, hostOrEndpoint = "vps.example.com", port = 22)
        assertNull(buildWebDavFileUrl(sftpCfg, "/FerroDrop/laporan.pdf"))
        assertTrue(FerroDropCloudDrop.supportsProtocol(RemoteProtocol.SFTP))
        assertTrue(FerroDropCloudDrop.supportsProtocol(RemoteProtocol.WEBDAV))
        assertFalse(FerroDropCloudDrop.supportsProtocol(RemoteProtocol.S3))
    }

    @Test
    fun cloudDrop_uploadQueueToWebDav_createsMkcolAndFallsBackToCleanPrefix() = runBlocking {
        val file1 = File(tempRoot, "catatan rapat.txt").apply {
            writeText("Ringkasan batch 9 FerroFiles.")
        }
        val file2 = File(tempRoot, "foto.bin").apply {
            writeBytes(ByteArray(32_768) { idx -> (idx and 0xFF).toByte() })
        }
        val items = listOf(
            SharedDropItem("1", file1.name, file1.absolutePath, file1.length()),
            SharedDropItem("2", file2.name, file2.absolutePath, file2.length())
        )

        // 1. Mock WebDAV server allowing MKCOL (201 Created)
        MockWebDavServer(allowMkcol = true).use { dav ->
            dav.start()
            val config = RemoteServerConfig(
                id = "dav-ok",
                name = "Local WebDAV",
                protocol = RemoteProtocol.WEBDAV,
                hostOrEndpoint = dav.baseUrl,
                port = dav.port,
                username = "",
                secret = "",
                basePath = "/drop"
            )

            val progressEvents = mutableListOf<Triple<Int, Int, String>>()
            val res = FerroDropCloudDrop.uploadQueueToRemote(config, items) { done, total, name ->
                progressEvents.add(Triple(done, total, name))
            }

            assertTrue(res.isSuccess)
            val summary = res.getOrThrow()
            assertEquals(2, summary.uploadedCount)
            assertTrue(summary.remoteFolderPath.startsWith("/drop/FerroFilesDrop_"))
            assertNotNull(summary.remoteFolderUrl)
            assertTrue(summary.remoteFolderUrl!!.startsWith(dav.baseUrl))
            assertTrue(dav.mkcolPaths.any { it.startsWith("/drop/FerroFilesDrop_") })

            val firstUpload = summary.uploadedFiles[0]
            assertTrue(firstUpload.remotePath.endsWith("/catatan rapat.txt"))
            assertTrue(firstUpload.webDavUrl!!.endsWith("/catatan%20rapat.txt"))
            assertEquals(
                file1.readText(),
                dav.uploadedPayloads[firstUpload.remotePath]?.toString(StandardCharsets.UTF_8)
            )
            assertTrue(progressEvents.any { it.first == 2 && it.second == 2 && it.third == "foto.bin" })
        }

        // 2. Mock WebDAV server rejecting MKCOL (403 Forbidden) -> clean filename prefix fallback
        MockWebDavServer(allowMkcol = false).use { davNoMkcol ->
            davNoMkcol.start()
            val config = RemoteServerConfig(
                id = "dav-nomkcol",
                name = "ReadOnly Root WebDAV",
                protocol = RemoteProtocol.WEBDAV,
                hostOrEndpoint = davNoMkcol.baseUrl,
                port = davNoMkcol.port,
                username = "",
                secret = "",
                basePath = "/drop"
            )

            val res = FerroDropCloudDrop.uploadQueueToRemote(config, items)
            assertTrue(res.isSuccess)
            val summary = res.getOrThrow()
            assertEquals("/drop", summary.remoteFolderPath)
            assertEquals(2, summary.uploadedCount)
            val firstPath = summary.uploadedFiles[0].remotePath
            assertTrue(firstPath.matches(Regex("""/drop/FerroFilesDrop_\d{8}_\d{6}_catatan rapat\.txt""")))
            assertEquals(
                file1.readText(),
                davNoMkcol.uploadedPayloads[firstPath]?.toString(StandardCharsets.UTF_8)
            )
        }
    }

    private class MockWebDavServer(private val allowMkcol: Boolean) : AutoCloseable {
        private val socket = ServerSocket(0)
        private val running = AtomicBoolean(true)
        private var acceptThread: Thread? = null

        val port: Int get() = socket.localPort
        val baseUrl: String get() = "http://127.0.0.1:$port"
        val mkcolPaths = CopyOnWriteArrayList<String>()
        val uploadedPayloads = ConcurrentHashMap<String, ByteArray>()
        val requestCount = AtomicInteger(0)

        fun start() {
            acceptThread = Thread({
                while (running.get() && !socket.isClosed) {
                    try {
                        val client = socket.accept()
                        handle(client)
                    } catch (_: Throwable) {
                        if (!running.get()) break
                    }
                }
            }, "MockWebDav-Accept").apply {
                isDaemon = true
                start()
            }
        }

        private fun handle(client: Socket) {
            client.use { s ->
                s.soTimeout = 5000
                val input = BufferedInputStream(s.getInputStream())
                val headerBytes = ByteArrayOutputStream()
                var matched = 0
                while (true) {
                    val b = input.read()
                    if (b == -1) break
                    headerBytes.write(b)
                    val arr = headerBytes.toByteArray()
                    val n = arr.size
                    if (n >= 4 && arr[n - 4] == '\r'.code.toByte() && arr[n - 3] == '\n'.code.toByte() &&
                        arr[n - 2] == '\r'.code.toByte() && arr[n - 1] == '\n'.code.toByte()
                    ) {
                        matched = n
                        break
                    }
                }
                if (matched == 0) return

                val headerText = String(headerBytes.toByteArray(), StandardCharsets.ISO_8859_1)
                val lines = headerText.split("\r\n")
                val requestLine = lines.firstOrNull().orEmpty()
                val parts = requestLine.split(' ')
                val method = parts.getOrNull(0)?.uppercase(Locale.US).orEmpty()
                val rawTarget = parts.getOrNull(1).orEmpty()
                val decodedTarget = percentDecodeUtf8(rawTarget)

                var contentLength = 0
                var chunked = false
                for (line in lines.drop(1)) {
                    val colon = line.indexOf(':')
                    if (colon <= 0) continue
                    val k = line.substring(0, colon).trim().lowercase(Locale.US)
                    val v = line.substring(colon + 1).trim()
                    if (k == "content-length") contentLength = v.toIntOrNull() ?: 0
                    if (k == "transfer-encoding" && v.contains("chunked", ignoreCase = true)) chunked = true
                }

                val body = when {
                    chunked -> readChunkedBody(input)
                    contentLength > 0 -> readExact(input, contentLength)
                    else -> ByteArray(0)
                }

                requestCount.incrementAndGet()
                val statusLine = when (method) {
                    "MKCOL" -> {
                        mkcolPaths.add(decodedTarget)
                        if (allowMkcol) "HTTP/1.1 201 Created" else "HTTP/1.1 403 Forbidden"
                    }
                    "PUT" -> {
                        uploadedPayloads[decodedTarget] = body
                        "HTTP/1.1 201 Created"
                    }
                    else -> "HTTP/1.1 200 OK"
                }

                val out = s.getOutputStream()
                out.write("$statusLine\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                out.flush()
            }
        }

        private fun readExact(input: BufferedInputStream, len: Int): ByteArray {
            val buf = ByteArray(len)
            var off = 0
            while (off < len) {
                val r = input.read(buf, off, len - off)
                if (r == -1) break
                off += r
            }
            return if (off == len) buf else buf.copyOf(off)
        }

        private fun readChunkedBody(input: BufferedInputStream): ByteArray {
            val out = ByteArrayOutputStream()
            while (true) {
                val sizeLine = readLineCrlf(input) ?: break
                val size = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: break
                if (size == 0) {
                    readLineCrlf(input)
                    break
                }
                out.write(readExact(input, size))
                readLineCrlf(input)
            }
            return out.toByteArray()
        }

        private fun readLineCrlf(input: BufferedInputStream): String? {
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b == -1) return if (sb.isEmpty()) null else sb.toString()
                if (b == '\n'.code) {
                    return sb.toString().trimEnd('\r')
                }
                sb.append(b.toChar())
            }
        }

        override fun close() {
            running.set(false)
            runCatching { socket.close() }
            acceptThread?.interrupt()
        }
    }
}

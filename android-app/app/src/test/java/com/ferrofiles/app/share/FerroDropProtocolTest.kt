package com.ferrofiles.app.share

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipInputStream

class FerroDropProtocolTest {

    private lateinit var tempRoot: File
    private lateinit var shareDir: File
    private lateinit var dropDir: File
    private var activeServer: FerroDropServer? = null

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("ferrodrop_test_").toFile()
        shareDir = File(tempRoot, "share").apply { mkdirs() }
        dropDir = File(tempRoot, "drop").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        activeServer?.stop()
        activeServer = null
        tempRoot.deleteRecursively()
    }

    @Test
    fun sanitizeUploadFilename_blocksTraversalControlAndEdgeNames() {
        assertEquals("passwd", sanitizeUploadFilename("../../etc/passwd"))
        assertEquals("hosts", sanitizeUploadFilename("..\\..\\Windows\\System32\\drivers\\etc\\hosts"))
        assertEquals("secret.txt", sanitizeUploadFilename("%2e%2e%2f%2e%2e%2fsecret.txt"))
        assertEquals("shadow", sanitizeUploadFilename("%2e%2e%5c%2e%2e%5cshadow"))
        assertEquals("received_file", sanitizeUploadFilename(""))
        assertEquals("received_file", sanitizeUploadFilename("   "))
        assertEquals("received_file", sanitizeUploadFilename("."))
        assertEquals("received_file", sanitizeUploadFilename(".."))
        assertEquals("received_file", sanitizeUploadFilename("..."))
        assertEquals("received_file", sanitizeUploadFilename("../../"))
        assertEquals("env", sanitizeUploadFilename(".env"))
        assertEquals("hidden.pdf", sanitizeUploadFilename("..hidden.pdf"))
        assertEquals("badfile.png", sanitizeUploadFilename("bad\u0000file\r\n\t.png"))
        assertEquals("my_file_name__.txt", sanitizeUploadFilename("my..file<name>?.txt"))
        assertEquals("C++ Notes + Photo (1).pdf", sanitizeUploadFilename("C++%20Notes%20+%20Photo%20(1).pdf"))
    }

    @Test
    fun ensureUniqueFile_appendsIncrementingSuffixOnCollisions() {
        val f1 = ensureUniqueFile(dropDir, "photo.jpg").apply { writeText("1") }
        val f2 = ensureUniqueFile(dropDir, "photo.jpg").apply { writeText("2") }
        val f3 = ensureUniqueFile(dropDir, "../photo.jpg").apply { writeText("3") }

        assertEquals("photo.jpg", f1.name)
        assertEquals("photo (1).jpg", f2.name)
        assertEquals("photo (2).jpg", f3.name)
    }

    @Test
    fun parseHttpRange_handlesStandardPartialOpenSuffixAndInvalidRanges() {
        assertEquals(HttpRangeResult.None, parseHttpRange(null, 1000L))
        assertEquals(HttpRangeResult.None, parseHttpRange("   ", 1000L))

        val first100 = parseHttpRange("bytes=0-99", 1000L)
        assertTrue(first100 is HttpRangeResult.Satisfiable)
        assertEquals(0L, (first100 as HttpRangeResult.Satisfiable).start)
        assertEquals(99L, first100.endInclusive)
        assertEquals(100L, first100.length)

        val openEnded = parseHttpRange("bytes=100-", 1000L)
        assertEquals(HttpRangeResult.Satisfiable(100L, 999L), openEnded)
        assertEquals(900L, (openEnded as HttpRangeResult.Satisfiable).length)

        val clamped = parseHttpRange("bytes=900-5000", 1000L)
        assertEquals(HttpRangeResult.Satisfiable(900L, 999L), clamped)

        val suffix = parseHttpRange("bytes=-150", 1000L)
        assertEquals(HttpRangeResult.Satisfiable(850L, 999L), suffix)

        assertEquals(HttpRangeResult.Unsatisfiable, parseHttpRange("bytes=200-100", 1000L))
        assertEquals(HttpRangeResult.Unsatisfiable, parseHttpRange("bytes=1000-", 1000L))
        assertEquals(HttpRangeResult.Unsatisfiable, parseHttpRange("bytes=abc-def", 1000L))
        assertEquals(HttpRangeResult.Unsatisfiable, parseHttpRange("bytes=-", 1000L))
        assertEquals(HttpRangeResult.Unsatisfiable, parseHttpRange("items=0-10", 1000L))
        assertEquals(HttpRangeResult.Unsatisfiable, parseHttpRange("bytes=0-1,2-3", 1000L))
        assertEquals(HttpRangeResult.Unsatisfiable, parseHttpRange("bytes=0-0", 0L))
    }

    @Test
    fun isAuthorizedPin_validatesQueryHeaderCookieAndDisabledMode() {
        assertTrue(isAuthorizedPin(pinEnabled = false, expectedPin = "4821"))
        assertFalse(isAuthorizedPin(pinEnabled = true, expectedPin = "4821"))
        assertFalse(isAuthorizedPin(pinEnabled = true, expectedPin = "4821", queryPin = "0000"))
        assertTrue(isAuthorizedPin(pinEnabled = true, expectedPin = "4821", queryPin = "4821"))
        assertTrue(isAuthorizedPin(pinEnabled = true, expectedPin = "4821", headerPin = "4821"))
        assertTrue(
            isAuthorizedPin(
                pinEnabled = true,
                expectedPin = "4821",
                cookieHeader = "session=abc; ferro_pin=4821; mode=dark"
            )
        )
        assertFalse(
            isAuthorizedPin(
                pinEnabled = true,
                expectedPin = "4821",
                cookieHeader = "ferro_pin=9999"
            )
        )
    }

    @Test
    fun buildManifestJson_outputsProtocolFieldsAndEscapesQuotes() {
        val json = buildManifestJson(
            deviceName = "Pixel \"Pro\"",
            pinRequired = true,
            files = listOf(
                SharedDropItem(
                    id = "item-1",
                    name = "resep \"soto\".pdf",
                    path = "/tmp/resep.pdf",
                    sizeBytes = 2048L,
                    mimeType = "application/pdf",
                    category = "Docs"
                )
            )
        )
        assertTrue(json.contains("\"server\":\"ferrodrop/1\""))
        assertTrue(json.contains("\"deviceName\":\"Pixel \\\"Pro\\\"\""))
        assertTrue(json.contains("\"pinRequired\":true"))
        assertTrue(json.contains("\"name\":\"resep \\\"soto\\\".pdf\""))
        assertTrue(json.contains("\"downloadUrl\":\"/download/item-1\""))
    }

    @Test
    fun loopbackHttpRoundTrip_manifestRangeZipUploadMultipartAndPin401() {
        val payloadA = ByteArray(140_000) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
        val payloadB = "Halo FerroDrop iOS & Desktop!\nBaris kedua.".toByteArray(StandardCharsets.UTF_8)

        val fileA = File(shareDir, "clip_140kb.bin").apply { writeBytes(payloadA) }
        val fileB = File(shareDir, "catatan.txt").apply { writeBytes(payloadB) }

        val receivedList = CopyOnWriteArrayList<ReceivedDropFile>()
        val server = FerroDropServer(
            dropDirectory = dropDir,
            deviceName = "FerroTestDevice",
            preferredPort = 0,
            initialPinEnabled = false,
            initialPinCode = "7392",
            listener = object : FerroDropServerListener {
                override fun onFileReceived(file: ReceivedDropFile) {
                    receivedList.add(file)
                }
            }
        )
        activeServer = server

        server.setSharedFiles(
            listOf(
                SharedDropItem("idA", fileA.name, fileA.absolutePath, fileA.length()),
                SharedDropItem("idB", fileB.name, fileB.absolutePath, fileB.length())
            )
        )
        val port = server.start()
        assertTrue(port > 0)

        val base = "http://127.0.0.1:$port"

        // 1. GET /api/v1/manifest
        val manifestResp = httpGet("$base/api/v1/manifest")
        assertEquals(200, manifestResp.status)
        val manifestText = manifestResp.body.toString(StandardCharsets.UTF_8)
        assertTrue(manifestText.contains("\"server\":\"ferrodrop/1\""))
        assertTrue(manifestText.contains("clip_140kb.bin"))
        assertTrue(manifestText.contains("catatan.txt"))

        // 2. GET /download/{id} full + Range 206 + invalid 416
        val fullDl = httpGet("$base/download/idA")
        assertEquals(200, fullDl.status)
        assertArrayEquals(payloadA, fullDl.body)

        val partialStart = httpGet("$base/download/idA", headers = mapOf("Range" to "bytes=0-99"))
        assertEquals(206, partialStart.status)
        assertEquals("bytes 0-99/${payloadA.size}", partialStart.contentRange)
        assertArrayEquals(payloadA.copyOfRange(0, 100), partialStart.body)

        val partialMid = httpGet("$base/download/idA", headers = mapOf("Range" to "bytes=70000-"))
        assertEquals(206, partialMid.status)
        assertArrayEquals(payloadA.copyOfRange(70000, payloadA.size), partialMid.body)

        val outOfBounds = httpGet("$base/download/idA", headers = mapOf("Range" to "bytes=9999999-"))
        assertEquals(416, outOfBounds.status)

        // 3. GET /download-all.zip streaming ZIP
        val zipResp = httpGet("$base/download-all.zip")
        assertEquals(200, zipResp.status)
        val extracted = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zipResp.body)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                extracted[entry.name] = zis.readBytes()
                zis.closeEntry()
            }
        }
        assertArrayEquals(payloadA, extracted["clip_140kb.bin"])
        assertArrayEquals(payloadB, extracted["catatan.txt"])

        // 4. POST /api/upload raw streaming with traversal attempt in X-File-Name
        val uploadPayload = ByteArray(90_000) { idx -> ((idx xor 0x5A) and 0xFF).toByte() }
        val rawUpload = httpPost(
            url = "$base/api/upload",
            headers = mapOf(
                "X-File-Name" to "../../evil%20photo.bin",
                "Content-Type" to "application/octet-stream"
            ),
            body = uploadPayload
        )
        assertEquals(200, rawUpload.status)
        val savedRaw = File(dropDir, "evil photo.bin")
        assertTrue(savedRaw.exists())
        assertArrayEquals(uploadPayload, savedRaw.readBytes())
        assertTrue(receivedList.any { it.name == "evil photo.bin" })

        // 5. POST /api/upload multipart/form-data spanning > 64KB chunk boundary
        val multiPayload = ByteArray(85_123) { idx -> ((idx * 13 + 3) and 0xFF).toByte() }
        val boundary = "----FerroDropTestBoundary9876"
        val multipartBytes = buildMultipartBody(boundary, "multi_upload.dat", multiPayload)
        val multiResp = httpPost(
            url = "$base/api/upload",
            headers = mapOf("Content-Type" to "multipart/form-data; boundary=$boundary"),
            body = multipartBytes
        )
        assertEquals(200, multiResp.status)
        val savedMulti = File(dropDir, "multi_upload.dat")
        assertTrue(savedMulti.exists())
        assertArrayEquals(multiPayload, savedMulti.readBytes())

        // 6. Enable PIN -> enforce 401 Unauthorized across protected endpoints
        server.updatePinConfig(enabled = true, code = "7392")

        val gateHtml = httpGet("$base/")
        assertEquals(200, gateHtml.status)
        assertTrue(gateHtml.body.toString(StandardCharsets.UTF_8).contains("Terkunci PIN"))

        assertEquals(401, httpGet("$base/api/v1/manifest").status)
        assertEquals(401, httpGet("$base/api/v1/manifest", headers = mapOf("X-Ferro-Pin" to "0000")).status)
        assertEquals(401, httpGet("$base/download/idB").status)
        assertEquals(401, httpGet("$base/download-all.zip").status)
        assertEquals(
            401,
            httpPost(
                url = "$base/api/upload",
                headers = mapOf("X-File-Name" to "blocked.txt"),
                body = "nope".toByteArray()
            ).status
        )
        assertEquals(
            401,
            httpPost(
                url = "$base/upload",
                headers = mapOf("X-File-Name" to "blocked2.txt"),
                body = "nope".toByteArray()
            ).status
        )

        // Authorized via X-Ferro-Pin, ?pin=, and POST /api/auth + Cookie
        assertEquals(200, httpGet("$base/api/v1/manifest", headers = mapOf("X-Ferro-Pin" to "7392")).status)
        assertEquals(200, httpGet("$base/download/idB?pin=7392").status)

        val authResp = httpPost("$base/api/auth", headers = mapOf("X-Ferro-Pin" to "7392"), body = ByteArray(0))
        assertEquals(200, authResp.status)
        val cookiePair = authResp.setCookie?.substringBefore(';') ?: ""
        assertTrue(cookiePair.contains("ferro_pin=7392"))
        assertEquals(200, httpGet("$base/api/v1/manifest", headers = mapOf("Cookie" to cookiePair)).status)
    }

    @Test
    fun preferredPortBusy_fallsBackCleanlyToEphemeralPort() {
        ServerSocket(0).use { occupied ->
            val busyPort = occupied.localPort
            val server = FerroDropServer(
                dropDirectory = dropDir,
                deviceName = "FallbackTest",
                preferredPort = busyPort
            )
            activeServer = server
            val bound = server.start()
            assertTrue(bound > 0)
            assertNotEquals(busyPort, bound)
        }
    }

    @Test
    fun ferroDropClient_sendFilesToPeer_succeedsAndEnforcesPin401() {
        val payloadBin = ByteArray(135_000) { idx -> ((idx * 17 + 5) and 0xFF).toByte() }
        val payloadTxt = "Kirim peer-to-peer langsung via FerroDropClient!".toByteArray(StandardCharsets.UTF_8)

        val f1 = File(shareDir, "peer_video.bin").apply { writeBytes(payloadBin) }
        val f2 = File(shareDir, "catatan peer.txt").apply { writeBytes(payloadTxt) }

        val server = FerroDropServer(
            dropDirectory = dropDir,
            deviceName = "PeerReceiver",
            preferredPort = 0,
            initialPinEnabled = false,
            initialPinCode = "5619"
        )
        activeServer = server
        val port = server.start()
        val peerUrl = "http://127.0.0.1:$port"

        val progressSnapshots = mutableListOf<Triple<Int, Int, String>>()
        val openResult = FerroDropClient.sendFilesToPeer(
            peerUrl = peerUrl,
            files = listOf(f1, f2)
        ) { done, total, name ->
            progressSnapshots.add(Triple(done, total, name))
        }

        assertTrue(openResult is SendResult.Success)
        val successOpen = openResult as SendResult.Success
        assertEquals(2, successOpen.sentCount)
        assertEquals(payloadBin.size.toLong() + payloadTxt.size.toLong(), successOpen.bytesSent)
        assertTrue(progressSnapshots.any { it.first == 2 && it.second == 2 && it.third == "catatan peer.txt" })
        assertArrayEquals(payloadBin, File(dropDir, "peer_video.bin").readBytes())
        assertArrayEquals(payloadTxt, File(dropDir, "catatan peer.txt").readBytes())

        // Enable PIN on receiver -> missing or wrong PIN must yield PinRequired (HTTP 401)
        server.updatePinConfig(enabled = true, code = "5619")

        val noPinResult = FerroDropClient.sendFilesToPeer(peerUrl = peerUrl, files = listOf(f1), pin = null)
        assertTrue(noPinResult is SendResult.PinRequired)

        val wrongPinResult = FerroDropClient.sendFilesToPeer(peerUrl = peerUrl, files = listOf(f1), pin = "0000")
        assertTrue(wrongPinResult is SendResult.PinRequired)

        val validPinResult = FerroDropClient.sendFilesToPeer(peerUrl = peerUrl, files = listOf(f1), pin = "5619")
        assertTrue(validPinResult is SendResult.Success)
        assertArrayEquals(payloadBin, File(dropDir, "peer_video (1).bin").readBytes())

        // Direct large POST /api/upload without pre-flight must still receive clean 401 (no TCP RST)
        val directLarge401 = httpPost(
            url = "$peerUrl/api/upload",
            headers = mapOf("X-File-Name" to "large_blocked.bin"),
            body = payloadBin
        )
        assertEquals(401, directLarge401.status)
    }

    private data class HttpTestResponse(
        val status: Int,
        val body: ByteArray,
        val contentRange: String?,
        val setCookie: String?
    )

    private fun httpGet(url: String, headers: Map<String, String> = emptyMap()): HttpTestResponse {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 10000
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return readHttpResponse(conn)
    }

    private fun httpPost(
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray
    ): HttpTestResponse {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 5000
            readTimeout = 10000
            setFixedLengthStreamingMode(body.size)
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            outputStream.use { it.write(body) }
        }
        return readHttpResponse(conn)
    }

    private fun readHttpResponse(conn: HttpURLConnection): HttpTestResponse {
        return try {
            val code = conn.responseCode
            val stream = if (code >= 400) conn.errorStream else conn.inputStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            HttpTestResponse(
                status = code,
                body = bytes,
                contentRange = conn.getHeaderField("Content-Range"),
                setCookie = conn.getHeaderField("Set-Cookie")
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun buildMultipartBody(boundary: String, fileName: String, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val head = "--$boundary\r\n" +
            "Content-Disposition: form-data; name=\"file\"; filename=\"$fileName\"\r\n" +
            "Content-Type: application/octet-stream\r\n\r\n"
        out.write(head.toByteArray(StandardCharsets.UTF_8))
        out.write(content)
        out.write("\r\n--$boundary--\r\n".toByteArray(StandardCharsets.UTF_8))
        return out.toByteArray()
    }
}

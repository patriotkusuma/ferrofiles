package com.ferrofiles.app.share

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class SmartDropOrchestratorTest {

    private lateinit var tempRoot: File
    private lateinit var shareDir: File
    private lateinit var dropDir: File
    private lateinit var destDir: File
    private var activeServer: FerroDropServer? = null

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("ferro_smart_drop_test_").toFile()
        shareDir = File(tempRoot, "share").apply { mkdirs() }
        dropDir = File(tempRoot, "drop").apply { mkdirs() }
        destDir = File(tempRoot, "dest").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        activeServer?.stop()
        activeServer = null
        tempRoot.deleteRecursively()
    }

    @Test
    fun smartDropPayload_encodeAndDecodeRoundTripOmitsNulls() {
        val fullPayload = SmartDropPayload(
            version = 1,
            sessionId = "a1b2c3d4",
            deviceName = "Pixel 9 \"Pro\" \\ Desk",
            pin = "4821",
            lanUrls = listOf("http://192.168.1.40:8765", "http://10.0.0.15:8765"),
            hotspotSsid = "AndroidShare_99",
            hotspotPassword = "pass;with:special\"chars",
            hotspotUrl = "http://192.168.49.1:8765",
            tunnelUrl = "https://demo-123.free.pinggy.net",
            bleActive = true
        )

        val encoded = encodeSmartDropQr(fullPayload)
        assertTrue(encoded.startsWith("FERRODROP1:{"))
        assertFalse(encoded.contains('\n'))

        val decoded = decodeSmartDropQr(encoded)
        assertEquals(SmartDropParseResult.SmartPayload(fullPayload), decoded)

        val minimal = SmartDropPayload(
            sessionId = "ff00aa11",
            deviceName = "Redmi",
            lanUrls = listOf("http://192.168.0.12:8765")
        )
        val minimalEncoded = encodeSmartDropQr(minimal)
        assertFalse(minimalEncoded.contains("\"pin\""))
        assertFalse(minimalEncoded.contains("\"hotspotSsid\""))
        assertFalse(minimalEncoded.contains("\"hotspotPassword\""))
        assertFalse(minimalEncoded.contains("\"hotspotUrl\""))
        assertFalse(minimalEncoded.contains("\"tunnelUrl\""))
        assertFalse(minimalEncoded.contains("null"))
        assertEquals(SmartDropParseResult.SmartPayload(minimal), decodeSmartDropQr(minimalEncoded))
    }

    @Test
    fun decodeSmartDropQr_parsesHttpPinUrlsWifiQrAndRejectsUnsupported() {
        assertEquals(
            SmartDropParseResult.WebUrl("http://192.168.1.25:8765", "7392"),
            decodeSmartDropQr("http://192.168.1.25:8765/?pin=7392")
        )
        assertEquals(
            SmartDropParseResult.WebUrl("http://192.168.1.25:8765", "7392"),
            decodeSmartDropQr("http://192.168.1.25:8765?pin=7392")
        )
        assertEquals(
            SmartDropParseResult.WebUrl("https://rnx.free.pinggy.net", null),
            decodeSmartDropQr("https://rnx.free.pinggy.net")
        )
        assertEquals(
            SmartDropParseResult.WebUrl("https://rnx.free.pinggy.net/share?mode=1&view=list", "4410"),
            decodeSmartDropQr("https://rnx.free.pinggy.net/share?mode=1&pin=4410&view=list")
        )
        assertEquals(
            SmartDropParseResult.WebUrl("https://rnx.free.pinggy.net", "5501"),
            decodeSmartDropQr("https://rnx.free.pinggy.net\nPIN: 5501")
        )

        // WIFI: QR with both S-first and T-first order + escaped characters
        assertEquals(
            SmartDropParseResult.WifiCredentials("Ferro;Hotspot:1", """p\w,"9"""),
            decodeSmartDropQr("""WIFI:S:Ferro\;Hotspot\:1;T:WPA;P:p\\w\,\"9;;""")
        )
        val generatedWifiQr = buildWifiQrPayload("My:AP;Home", """a\b;c,d"e:f""")
        assertEquals(
            SmartDropParseResult.WifiCredentials("My:AP;Home", """a\b;c,d"e:f"""),
            decodeSmartDropQr(generatedWifiQr)
        )
        assertEquals(
            SmartDropParseResult.WifiCredentials("GuestOpen", ""),
            decodeSmartDropQr("WIFI:T:nopass;S:GuestOpen;;")
        )

        // Unsupported inputs must not throw
        assertTrue(decodeSmartDropQr("") is SmartDropParseResult.Unsupported)
        assertTrue(decodeSmartDropQr("FERRODROP1:{not-json") is SmartDropParseResult.Unsupported)
        assertTrue(decodeSmartDropQr("FERRODROP1:{\"deviceName\":\"NoSid\"}") is SmartDropParseResult.Unsupported)
        assertTrue(decodeSmartDropQr("ftp://example.com/file.zip") is SmartDropParseResult.Unsupported)
        assertTrue(decodeSmartDropQr("WIFI:T:WPA;;") is SmartDropParseResult.Unsupported)
        assertTrue(decodeSmartDropQr("random qr text") is SmartDropParseResult.Unsupported)
    }

    @Test
    fun bleProximityHelpers_encodeCommandsValidateConstantTimeAndDecodeReplies() {
        val sid = "9f8e7d6c"
        val cmd = buildBleCommand("REQ_HOTSPOT", sid)
        assertEquals("REQ_HOTSPOT:9f8e7d6c", String(cmd, StandardCharsets.UTF_8))

        // Constant-time sessionId validation
        assertEquals("REQ_HOTSPOT", parseBleCommand(cmd, sid))
        assertEquals("REQ_TUNNEL", parseBleCommand(buildBleCommand("REQ_TUNNEL", sid), sid))
        assertEquals("STATUS", parseBleCommand(buildBleCommand("STATUS", sid), sid))

        assertNull(parseBleCommand(cmd, "9f8e7d6d"))
        assertNull(parseBleCommand(cmd, "9f8e7d6"))
        assertNull(parseBleCommand(cmd, "9f8e7d6c0"))
        assertNull(parseBleCommand("REQ_HOTSPOT".toByteArray(), sid))
        assertNull(parseBleCommand(ByteArray(0), sid))
        assertNull(parseBleCommand(":$sid".toByteArray(), sid))

        // BLE ServiceData length fits <= 8 bytes so 2B + 16B UUID + 8B data = 26B <= 31B scan response
        val serviceData = buildBleServiceDataBytes(sid)
        assertEquals(8, serviceData.size)
        assertTrue(matchesBleServiceData(serviceData, sid))
        assertFalse(matchesBleServiceData(serviceData, "00000000"))
        assertFalse(matchesBleServiceData(null, sid))

        // Reply round-trip including escaped pipe characters and empty open password
        val hotspotReply = encodeBleReply("HOTSPOT", "Ferro|AP", "sec\\ret|1", "http://192.168.49.1:8765")
        assertEquals(
            BleReply.Hotspot("Ferro|AP", "sec\\ret|1", "http://192.168.49.1:8765"),
            decodeBleReply(hotspotReply)
        )
        assertEquals(
            "HOTSPOT|SimpleAP||http://192.168.49.1:8765",
            encodeBleReply("HOTSPOT", "SimpleAP", "", "http://192.168.49.1:8765")
        )
        assertEquals(
            BleReply.Hotspot("SimpleAP", "", "http://192.168.49.1:8765"),
            decodeBleReply("HOTSPOT|SimpleAP||http://192.168.49.1:8765")
        )
        assertEquals("LAN|http://192.168.1.10:8765", encodeBleReply("LAN", "http://192.168.1.10:8765"))
        assertEquals(BleReply.Lan("http://192.168.1.10:8765"), decodeBleReply("LAN|http://192.168.1.10:8765"))
        assertEquals("BUSY", encodeBleReply("BUSY"))
        assertEquals(BleReply.Busy, decodeBleReply("BUSY"))
        assertEquals("ERR|Hotspot gagal", encodeBleReply("ERR", "Hotspot gagal"))
        assertEquals(BleReply.Error("Hotspot gagal"), decodeBleReply("ERR|Hotspot gagal"))
    }

    @Test
    fun ferroDropClient_fetchManifestAndDownloadFile_enforcesPinSanitizesNamesAndUsesFactory() {
        val largePayload = ByteArray(140_000) { idx -> ((idx * 29 + 3) and 0xFF).toByte() }
        val textPayload = "Halo Smart Drop Receiver!".toByteArray(StandardCharsets.UTF_8)
        val file1 = File(shareDir, "clip_big.bin").apply { writeBytes(largePayload) }
        val file2 = File(shareDir, "note.txt").apply { writeBytes(textPayload) }

        val server = FerroDropServer(
            dropDirectory = dropDir,
            deviceName = "SenderPhone",
            preferredPort = 0,
            initialPinEnabled = true,
            initialPinCode = "7392"
        )
        activeServer = server
        server.setSharedFiles(
            listOf(
                SharedDropItem("id-big", "../../evil_name.bin", file1.absolutePath, file1.length()),
                SharedDropItem("id-txt", file2.name, file2.absolutePath, file2.length())
            )
        )
        val port = server.start()
        val peerUrl = "http://127.0.0.1:$port"

        val factoryCalls = AtomicInteger(0)
        val trackedFactory: (URL) -> HttpURLConnection = { url ->
            factoryCalls.incrementAndGet()
            url.openConnection() as HttpURLConnection
        }

        // 1. Missing/wrong PIN must return PinRequired on both manifest & download
        assertEquals(
            FerroDropClient.HeadProbeResult.PinRequired,
            FerroDropClient.probeManifestHead(peerUrl, pin = null, connectionFactory = trackedFactory, timeoutMs = 500)
        )
        assertTrue(
            FerroDropClient.fetchManifestFromPeer(peerUrl, pin = "0000", connectionFactory = trackedFactory)
                is ManifestResult.PinRequired
        )
        assertTrue(
            FerroDropClient.downloadFileFromPeer(
                peerUrl = peerUrl,
                file = PeerRemoteFile("id-txt", "note.txt", textPayload.size.toLong(), "text/plain"),
                destDir = destDir,
                pin = null,
                connectionFactory = trackedFactory
            ) is DownloadResult.PinRequired
        )

        // 2. Valid PIN returns manifest + files
        assertEquals(
            FerroDropClient.HeadProbeResult.Authorized,
            FerroDropClient.probeManifestHead(peerUrl, pin = "7392", connectionFactory = trackedFactory, timeoutMs = 500)
        )
        val manifestRes = FerroDropClient.fetchManifestFromPeer(
            peerUrl = peerUrl,
            pin = "7392",
            connectionFactory = trackedFactory
        )
        assertTrue(manifestRes is ManifestResult.Success)
        val manifest = (manifestRes as ManifestResult.Success).manifest
        assertEquals("SenderPhone", manifest.deviceName)
        assertTrue(manifest.pinRequired)
        assertEquals(2, manifest.files.size)

        val progressUpdates = mutableListOf<Pair<Long, Long>>()
        val dlBig = FerroDropClient.downloadFileFromPeer(
            peerUrl = peerUrl,
            file = manifest.files[0],
            destDir = destDir,
            pin = "7392",
            connectionFactory = trackedFactory
        ) { read, total ->
            progressUpdates.add(read to total)
        }
        assertTrue(dlBig is DownloadResult.Success)
        val savedBig = (dlBig as DownloadResult.Success).files.single()
        // Filename sanitized against traversal
        assertEquals("evil_name.bin", savedBig.name)
        assertEquals(destDir.canonicalFile, File(savedBig.path).canonicalFile.parentFile)
        assertArrayEquals(largePayload, File(savedBig.path).readBytes())
        assertTrue(progressUpdates.isNotEmpty())
        assertEquals(largePayload.size.toLong(), progressUpdates.last().first)

        // Second download of same sanitized name produces unique file
        val dlBigSecond = FerroDropClient.downloadFileFromPeer(
            peerUrl = peerUrl,
            file = manifest.files[0],
            destDir = destDir,
            pin = "7392",
            connectionFactory = trackedFactory
        )
        assertTrue(dlBigSecond is DownloadResult.Success)
        assertEquals("evil_name (1).bin", (dlBigSecond as DownloadResult.Success).files.single().name)

        // connectionFactory was actually invoked for every scoped request
        assertTrue(factoryCalls.get() >= 6)
    }

    @Test
    fun ferroDropClient_downloadFileFromPeer_deletesPartialTempFileOnTruncatedStream() {
        val truncServer = ServerSocket(0)
        val worker = Thread {
            runCatching {
                truncServer.accept().use { sock ->
                    sock.getInputStream()
                    val head = (
                        "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: application/octet-stream\r\n" +
                            "Content-Length: 50000\r\n" +
                            "Connection: close\r\n\r\n"
                        ).toByteArray(StandardCharsets.US_ASCII)
                    sock.getOutputStream().write(head)
                    sock.getOutputStream().write(ByteArray(1024) { 0x42 })
                    sock.getOutputStream().flush()
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val res = FerroDropClient.downloadFileFromPeer(
                peerUrl = "http://127.0.0.1:${truncServer.localPort}",
                file = PeerRemoteFile("broken", "incomplete.bin", 50000L, "application/octet-stream"),
                destDir = destDir
            )
            assertTrue(res is DownloadResult.Error)
            val leftovers = destDir.listFiles().orEmpty()
            assertTrue("Expected zero temp or final files, found ${leftovers.map { it.name }}", leftovers.isEmpty())
        } finally {
            runCatching { truncServer.close() }
            worker.join(1000)
        }
    }

    @Test
    fun smartTransferOrchestrator_plansTransportOrderAndScopedConnectionLifecycle() {
        val fullPayload = SmartDropPayload(
            sessionId = "12345678",
            deviceName = "Sender",
            lanUrls = listOf("http://192.168.1.50:8765/", "ftp://ignored", "http://192.168.1.50:8765"),
            hotspotSsid = "AndroidShare_12",
            hotspotPassword = "secret",
            hotspotUrl = "http://192.168.49.1:8765",
            tunnelUrl = "https://abc.free.pinggy.net",
            bleActive = true
        )
        val fullPlan = planTransportOrder(fullPayload, bleReady = true)
        assertEquals(3, fullPlan.size)
        assertEquals(
            TransportPlanStep.LanProbe(listOf("http://192.168.1.50:8765")),
            fullPlan[0]
        )
        assertEquals(
            TransportPlanStep.DirectHotspotJoin("AndroidShare_12", "secret", "http://192.168.49.1:8765"),
            fullPlan[1]
        )
        assertEquals(
            TransportPlanStep.TunnelProbe("https://abc.free.pinggy.net"),
            fullPlan[2]
        )

        val blePayload = SmartDropPayload(
            sessionId = "12345678",
            deviceName = "Sender",
            lanUrls = listOf("http://192.168.1.50:8765"),
            tunnelUrl = "https://abc.free.pinggy.net",
            bleActive = true
        )
        val bleOnPlan = planTransportOrder(blePayload, bleReady = true)
        assertEquals(
            listOf(
                TransportPlanStep.LanProbe(listOf("http://192.168.1.50:8765")),
                TransportPlanStep.BleHotspotProbe("12345678"),
                TransportPlanStep.TunnelProbe("https://abc.free.pinggy.net")
            ),
            bleOnPlan
        )

        val bleOffPlan = planTransportOrder(blePayload, bleReady = false)
        assertEquals(
            listOf(
                TransportPlanStep.LanProbe(listOf("http://192.168.1.50:8765")),
                TransportPlanStep.TunnelProbe("https://abc.free.pinggy.net")
            ),
            bleOffPlan
        )

        // payloadFromWebUrl classifies private IP vs public tunnel URL
        val lanWeb = payloadFromWebUrl("http://192.168.1.20:8765/", pin = "1234")
        assertEquals(listOf("http://192.168.1.20:8765"), lanWeb.lanUrls)
        assertNull(lanWeb.tunnelUrl)
        assertEquals("1234", lanWeb.pin)

        val tunnelWeb = payloadFromWebUrl("https://xyz.free.pinggy.net", pin = null)
        assertTrue(tunnelWeb.lanUrls.isEmpty())
        assertEquals("https://xyz.free.pinggy.net", tunnelWeb.tunnelUrl)

        // ScopedPeerConnection close() invokes cleanup exactly once
        val cleanups = AtomicInteger(0)
        val conn = ScopedPeerConnection(
            kind = ResolvedTransportKind.HOTSPOT_LURING,
            baseUrl = "http://192.168.49.1:8765",
            pin = "1234",
            hotspotSsid = "AndroidShare_12",
            connectionFactory = null,
            cleanupAction = { cleanups.incrementAndGet() }
        )
        conn.close()
        conn.close()
        assertEquals(1, cleanups.get())
    }

    @Test
    fun hotspotCandidatesAndTransportFixes_handleDynamicGatewayInterfacesAndDeadFirstUrl() {
        // 1. Live DHCP gatewayIp (e.g. Samsung/Xiaomi AndroidShare random subnet) beats stale hotspotUrl & drops loopback
        assertEquals(
            listOf("http://10.122.9.160:9123", "http://192.168.0.178:9123"),
            buildHotspotCandidateUrls(
                hotspotUrl = "http://192.168.0.178:9123",
                gatewayIp = "10.122.9.160"
            )
        )
        assertEquals(
            listOf("http://172.20.114.40:8765"),
            buildHotspotCandidateUrls(
                hotspotUrl = "http://127.0.0.1:8765",
                gatewayIp = "172.20.114.40"
            )
        )
        // Missing gatewayIp adds common Android/OEM AP fallback gateways using port from lanUrls
        assertEquals(
            listOf(
                "http://192.168.43.1:9900",
                "http://192.168.49.1:9900",
                "http://172.20.10.1:9900"
            ),
            buildHotspotCandidateUrls(
                hotspotUrl = "",
                gatewayIp = null,
                fallbackPortUrls = listOf("http://192.168.0.10:9900")
            )
        )

        // 2. DirectHotspotJoin still plans cleanly even when hotspotUrl hasn't resolved yet
        val earlyHotspotPayload = SmartDropPayload(
            sessionId = "deadbeef",
            deviceName = "Samsung",
            hotspotSsid = "AndroidShare_9347",
            hotspotPassword = "pass",
            hotspotUrl = ""
        )
        val earlyPlan = planTransportOrder(earlyHotspotPayload, bleReady = true)
        assertEquals(
            listOf(TransportPlanStep.DirectHotspotJoin("AndroidShare_9347", "pass", "")),
            earlyPlan
        )

        // 3. Hotspot interface matcher covers real OEM names (Xiaomi wlan1, Samsung swlan0, ap_br)
        assertTrue(isHotspotCandidateAddress("wlan1", "172.20.114.40"))
        assertTrue(isHotspotCandidateAddress("ap_br_wlan2", "192.168.43.1"))
        assertTrue(isHotspotCandidateAddress("swlan0", "10.122.9.160"))
        assertFalse(isHotspotCandidateAddress("wlan0", "192.168.0.178"))
        assertTrue(isHotspotCandidateAddress("eth0", "192.168.43.1", isSiteLocal = true))

        // 4. BLE GATT retry heuristic retries transient 133/drops, not deterministic errors
        assertTrue(BleProximityManager.shouldRetryBleGatt("Koneksi BLE GATT terputus (status 133)."))
        assertTrue(BleProximityManager.shouldRetryBleGatt("Discovery layanan BLE gagal (status 8)."))
        assertFalse(BleProximityManager.shouldRetryBleGatt("Sesi Smart Share sudah berhenti."))

        // 5. Concurrent batch probe succeeds even when first candidate URL points to an unreachable closed port
        val closedPort = ServerSocket(0).use { it.localPort }
        val server = FerroDropServer(
            dropDirectory = dropDir,
            deviceName = "BatchPeer",
            preferredPort = 0,
            initialPinEnabled = false
        )
        activeServer = server
        val livePort = server.start()
        val liveUrl = "http://127.0.0.1:$livePort"
        val outcome = runBlocking {
            SmartTransferOrchestrator.probeEndpointBatch(
                kind = ResolvedTransportKind.HOTSPOT_LURING,
                targets = listOf(
                    "http://127.0.0.1:$closedPort" to null,
                    liveUrl to null
                ),
                effectivePin = null,
                hotspotSsid = "AndroidShare_9347",
                cleanupAction = null,
                timeoutMs = 1_500
            )
        }
        assertTrue("Expected Connected outcome when dead URL + live URL probed concurrently", outcome is SmartConnectOutcome.Connected)
        assertEquals(liveUrl, (outcome as SmartConnectOutcome.Connected).connection.baseUrl)
        outcome.connection.close()
    }

    @Test
    fun bidirectionalSessionPairConfirmationThumbnailsAndBlePair_workEndToEnd() {
        val sampleFile = File(shareDir, "photo.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val expectedThumb = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x42, 0xFF.toByte(), 0xD9.toByte())
        val pairRequests = mutableListOf<PairRequestRecord>()
        val cancelledIds = mutableListOf<String>()

        val server = FerroDropServer(
            dropDirectory = dropDir,
            deviceName = "SamsungHost",
            preferredPort = 0,
            initialPinEnabled = true,
            initialPinCode = "9182",
            listener = object : FerroDropServerListener {
                override fun onIncomingPairRequest(request: PairRequestRecord) {
                    pairRequests.add(request)
                }

                override fun onPairRequestCancelled(requestId: String) {
                    cancelledIds.add(requestId)
                }
            },
            thumbnailProvider = { item ->
                if (item.id == "img-1") expectedThumb else null
            }
        )
        activeServer = server
        val item = SharedDropItem("img-1", sampleFile.name, sampleFile.absolutePath, sampleFile.length())
        server.setSharedFiles(listOf(item))
        val port = server.start()
        val baseUrl = "http://127.0.0.1:$port"

        // 1. Thumbnail endpoint obeys PIN gate and streams JPEG bytes when authorized
        assertNull(FerroDropClient.fetchThumbnailBytes(baseUrl, "img-1", pin = null))
        assertArrayEquals(expectedThumb, FerroDropClient.fetchThumbnailBytes(baseUrl, "img-1", pin = "9182"))
        assertNull(FerroDropClient.fetchThumbnailBytes(baseUrl, "missing-id", pin = "9182"))

        // 2. Interactive Pair Request stays PENDING without leaking PIN until host approves
        assertTrue(
            FerroDropClient.sendPairRequest(
                peerUrl = baseUrl,
                requestId = "req-1",
                requesterName = "PocoM3",
                transportLabel = "Wi-Fi LAN"
            )
        )
        assertEquals(1, pairRequests.size)
        assertEquals("PocoM3", pairRequests[0].requesterName)
        assertTrue(FerroDropClient.pollPairStatus(baseUrl, "req-1") is PairPollResult.Pending)

        server.approvePairRequest("req-1", "FERRODROP1:{}")
        val approved = FerroDropClient.pollPairStatus(baseUrl, "req-1")
        assertTrue(approved is PairPollResult.Approved)
        assertEquals("9182", (approved as PairPollResult.Approved).pin)
        assertEquals("SamsungHost", approved.deviceName)

        // Rejected pair request never reveals PIN
        assertTrue(FerroDropClient.sendPairRequest(baseUrl, "req-2", "Stranger"))
        server.rejectPairRequest("req-2")
        assertTrue(FerroDropClient.pollPairStatus(baseUrl, "req-2") is PairPollResult.Rejected)

        // Cancelled pair request notifies listener and expires cleanly
        assertTrue(FerroDropClient.sendPairRequest(baseUrl, "req-cancel", "Caller"))
        FerroDropClient.sendPairCancel(baseUrl, "req-cancel")
        val cancelPoll = FerroDropClient.pollPairStatus(baseUrl, "req-cancel")
        assertTrue(cancelPoll is PairPollResult.Rejected)
        assertEquals(listOf("req-cancel"), cancelledIds)

        // 3. Bidirectional session sync exchanges client files, host offers, and pull requests
        val clientShared = SharedDropItem("cli-1", "clip.mp4", sampleFile.absolutePath, 1024L, "video/mp4", "Video")
        val sync1 = FerroDropClient.syncSessionWithHost(
            peerUrl = baseUrl,
            clientId = "client-uuid-1",
            deviceName = "PocoM3",
            transportLabel = "Hotspot Luring",
            sharedFiles = listOf(clientShared),
            pin = "9182"
        )
        assertEquals("SamsungHost", sync1?.serverName)
        assertEquals(1, sync1?.hostFiles?.size)
        assertTrue(sync1?.pullFileIds?.isEmpty() == true)

        val clients = server.getConnectedClientsSnapshot()
        assertEquals(1, clients.size)
        assertEquals("PocoM3", clients[0].deviceName)
        assertEquals("clip.mp4", clients[0].sharedFiles.single().name)

        // Host offers new files + requests client's clip.mp4
        server.bumpHostOffer(3)
        assertTrue(server.queueClientPull("client-uuid-1", "cli-1"))
        val sync2 = FerroDropClient.syncSessionWithHost(
            peerUrl = baseUrl,
            clientId = "client-uuid-1",
            deviceName = "PocoM3",
            transportLabel = "Hotspot Luring",
            sharedFiles = listOf(clientShared),
            pin = "9182"
        )
        assertEquals(3, sync2?.offerFilesCount)
        assertTrue((sync2?.offerSeq ?: 0L) >= 1L)
        assertEquals(listOf("cli-1"), sync2?.pullFileIds)

        // 4. BLE REQ_PAIR + INFO + PIN-bearing HOTSPOT codec preserves constant-time sessionId check
        val pairCmd = buildBleCommand(BleProximityManager.VERB_REQ_PAIR, "abcd1234", "Samsung A35")
        assertEquals("REQ_PAIR" to "Samsung A35", parseBleCommandWithArg(pairCmd, "abcd1234"))
        assertNull(parseBleCommandWithArg(pairCmd, "abcd1235"))
        assertTrue(isBleProbeCommand(buildBleCommand(BleProximityManager.VERB_PROBE, "0")))

        val infoEncoded = encodeBleReply("INFO", "Samsung A35", "abcd1234", "http://192.168.0.5:8765")
        assertEquals(
            BleReply.Info("Samsung A35", "abcd1234", "http://192.168.0.5:8765"),
            decodeBleReply(infoEncoded)
        )
        val hotspotWithPin = encodeBleReply("HOTSPOT", "AndroidShare_9", "pw", "http://10.122.9.160:8765", "9182")
        assertEquals(
            BleReply.Hotspot("AndroidShare_9", "pw", "http://10.122.9.160:8765", pin = "9182"),
            decodeBleReply(hotspotWithPin)
        )
    }
}

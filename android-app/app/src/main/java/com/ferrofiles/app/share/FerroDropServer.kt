package com.ferrofiles.app.share

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class SharedDropItem(
    val id: String,
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val mimeType: String = inferMimeType(name),
    val category: String = inferCategoryLabel(name, mimeType)
)

data class ReceivedDropFile(
    val id: String,
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val mimeType: String,
    val receivedAtEpochMs: Long
)

data class LanInterfaceAddress(
    val interfaceName: String,
    val ipAddress: String,
    val priority: Int,
    val isSiteLocal: Boolean
)

data class FerroDropPeer(
    val serviceName: String,
    val displayName: String,
    val host: String,
    val port: Int,
    val url: String,
    val platform: String = "android"
)

sealed class SendResult {
    data class Success(val sentCount: Int, val bytesSent: Long = 0L) : SendResult()
    data class PinRequired(val message: String = "PIN diperlukan oleh perangkat tujuan") : SendResult()
    data class Error(val message: String) : SendResult()
}

data class PeerRemoteFile(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String
)

data class PeerManifest(
    val deviceName: String,
    val pinRequired: Boolean,
    val files: List<PeerRemoteFile>
)

sealed class ManifestResult {
    data class Success(val manifest: PeerManifest) : ManifestResult()
    data class PinRequired(val message: String = "PIN diperlukan oleh perangkat sumber") : ManifestResult()
    data class Error(val message: String) : ManifestResult()
}

sealed class DownloadResult {
    data class Success(val files: List<ReceivedDropFile>) : DownloadResult()
    data class PinRequired(val message: String = "PIN diperlukan oleh perangkat sumber") : DownloadResult()
    data class Error(val message: String) : DownloadResult()
}

enum class PairDecision { PENDING, APPROVED, REJECTED, EXPIRED }

data class PairRequestRecord(
    val requestId: String,
    val requesterName: String,
    val requesterUrl: String,
    val transportLabel: String,
    val sessionId: String,
    val createdAtMs: Long,
    @Volatile var decision: PairDecision = PairDecision.PENDING,
    @Volatile var approvedPin: String? = null,
    @Volatile var approvedSmartQr: String? = null,
    @Volatile var serverName: String = ""
)

data class ConnectedClientSnapshot(
    val clientId: String,
    val deviceName: String,
    val transportLabel: String,
    val sharedFiles: List<PeerRemoteFile>,
    val pendingPullIds: List<String>,
    val lastSeenMs: Long
)

data class SessionSyncResponse(
    val serverName: String,
    val hostFiles: List<PeerRemoteFile>,
    val offerSeq: Long,
    val offerFilesCount: Int,
    val pullFileIds: List<String>,
    val disconnected: Boolean
)

sealed class PairPollResult {
    data object Pending : PairPollResult()
    data class Approved(
        val deviceName: String,
        val pin: String?,
        val smartQr: String?
    ) : PairPollResult()
    data class Rejected(val reason: String) : PairPollResult()
    data class Error(val message: String) : PairPollResult()
}

sealed class HttpRangeResult {
    data object None : HttpRangeResult()
    data class Satisfiable(val start: Long, val endInclusive: Long) : HttpRangeResult() {
        val length: Long get() = (endInclusive - start) + 1L
    }
    data object Unsatisfiable : HttpRangeResult()
}

interface FerroDropServerListener {
    fun onActiveConnectionsChanged(count: Int) {}
    fun onBytesTransferred(totalSent: Long, totalReceived: Long) {}
    fun onFileReceived(file: ReceivedDropFile) {}
    fun onIncomingPairRequest(request: PairRequestRecord) {}
    fun onPairRequestCancelled(requestId: String) {}
    fun onConnectedClientsChanged(clients: List<ConnectedClientSnapshot>) {}
    fun onServerError(message: String) {}
}

/**
 * Pure JVM/Kotlin streaming HTTP server for cross-platform LAN & Hotspot file sharing
 * (Android <-> iPhone Safari / iPad / Windows / Mac / Linux / future iOS FerroDrop client).
 *
 * Uses 64 KB streaming buffers for downloads (`206 Partial Content` Range support),
 * streaming multi-file `.zip` bundles, thumbnails, pair confirmations, and bidirectional session sync.
 */
class FerroDropServer(
    private val dropDirectory: File,
    private val deviceName: String = "FerroFiles Device",
    private val preferredPort: Int = DEFAULT_PORT,
    initialPinEnabled: Boolean = false,
    initialPinCode: String = generatePin(),
    private val listener: FerroDropServerListener? = null,
    private val thumbnailProvider: ((SharedDropItem) -> ByteArray?)? = null
) {

    @Volatile
    var pinEnabled: Boolean = initialPinEnabled
        private set

    @Volatile
    var pinCode: String = initialPinCode
        private set

    private val sharedItems = CopyOnWriteArrayList<SharedDropItem>()
    private val pairRequests = ConcurrentHashMap<String, PairRequestRecord>()
    private val connectedClients = ConcurrentHashMap<String, MutableConnectedClient>()
    private val sessionLock = Any()
    private val hostOfferSeq = AtomicLong(0L)
    @Volatile
    private var hostOfferFilesCount: Int = 0
    private val uploadLock = Any()
    private val running = AtomicBoolean(false)
    private val activeConnectionsCounter = AtomicInteger(0)
    private val bytesSentCounter = AtomicLong(0L)
    private val bytesReceivedCounter = AtomicLong(0L)

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptThread: Thread? = null

    @Volatile
    private var workerPool: ExecutorService? = null

    @Volatile
    var boundPort: Int = 0
        private set

    val isRunning: Boolean
        get() = running.get()

    val activeConnections: Int
        get() = activeConnectionsCounter.get()

    val bytesSent: Long
        get() = bytesSentCounter.get()

    val bytesReceived: Long
        get() = bytesReceivedCounter.get()

    fun updatePinConfig(enabled: Boolean, code: String = pinCode) {
        pinEnabled = enabled
        if (code.isNotBlank()) {
            pinCode = code
        }
    }

    fun setPin(enabled: Boolean, code: String = pinCode) {
        updatePinConfig(enabled, code)
    }

    fun setSharedFiles(items: List<SharedDropItem>) {
        sharedItems.clear()
        sharedItems.addAll(items)
    }

    fun getSharedFiles(): List<SharedDropItem> = sharedItems.toList()

    fun approvePairRequest(requestId: String, smartQr: String? = null): PairRequestRecord? {
        val rec = pairRequests[requestId] ?: return null
        rec.approvedPin = if (pinEnabled) pinCode else null
        rec.approvedSmartQr = smartQr
        rec.serverName = deviceName
        rec.decision = PairDecision.APPROVED
        return rec
    }

    fun rejectPairRequest(requestId: String): PairRequestRecord? {
        val rec = pairRequests[requestId] ?: return null
        rec.decision = PairDecision.REJECTED
        return rec
    }

    fun cancelPairRequest(requestId: String) {
        val rec = pairRequests[requestId]
        if (rec != null && rec.decision == PairDecision.PENDING) {
            rec.decision = PairDecision.EXPIRED
        }
        listener?.onPairRequestCancelled(requestId)
    }

    fun bumpHostOffer(filesCount: Int): Long {
        hostOfferFilesCount = filesCount.coerceAtLeast(1)
        return hostOfferSeq.incrementAndGet()
    }

    fun queueClientPull(clientId: String, fileId: String): Boolean {
        synchronized(sessionLock) {
            val client = connectedClients[clientId] ?: return false
            if (fileId !in client.pendingPullFileIds) {
                client.pendingPullFileIds.add(fileId)
            }
            notifyClientsLocked()
            return true
        }
    }

    fun disconnectConnectedClient(clientId: String) {
        synchronized(sessionLock) {
            val client = connectedClients[clientId] ?: return
            client.disconnected = true
            notifyClientsLocked()
        }
    }

    fun getConnectedClientsSnapshot(): List<ConnectedClientSnapshot> {
        synchronized(sessionLock) {
            pruneStaleClientsLocked(System.currentTimeMillis())
            return buildClientsSnapshotLocked()
        }
    }

    private data class MutableConnectedClient(
        val clientId: String,
        var deviceName: String,
        var transportLabel: String,
        var sharedFiles: List<PeerRemoteFile>,
        val pendingPullFileIds: MutableList<String>,
        var lastSeenMs: Long,
        var disconnected: Boolean = false
    )

    private fun pruneStaleClientsLocked(nowMs: Long) {
        val it = connectedClients.entries.iterator()
        while (it.hasNext()) {
            val e = it.next().value
            if (nowMs - e.lastSeenMs > CLIENT_STALE_TIMEOUT_MS) {
                it.remove()
            }
        }
    }

    private fun buildClientsSnapshotLocked(): List<ConnectedClientSnapshot> =
        connectedClients.values
            .filter { !it.disconnected }
            .sortedBy { it.deviceName.lowercase(Locale.US) }
            .map {
                ConnectedClientSnapshot(
                    clientId = it.clientId,
                    deviceName = it.deviceName,
                    transportLabel = it.transportLabel,
                    sharedFiles = it.sharedFiles,
                    pendingPullIds = it.pendingPullFileIds.toList(),
                    lastSeenMs = it.lastSeenMs
                )
            }

    private fun notifyClientsLocked() {
        val snap = buildClientsSnapshotLocked()
        listener?.onConnectedClientsChanged(snap)
    }

    @Synchronized
    fun start(): Int {
        if (running.get() && boundPort > 0) return boundPort

        dropDirectory.mkdirs()

        val socket = bindServerSocket(preferredPort)
        serverSocket = socket
        boundPort = socket.localPort

        val pool = Executors.newCachedThreadPool { r ->
            Thread(r, "FerroDrop-Worker").apply { isDaemon = true }
        }
        workerPool = pool
        running.set(true)

        val thread = Thread({
            while (running.get() && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    pool.execute { handleClient(client) }
                } catch (e: SocketException) {
                    if (running.get()) {
                        listener?.onServerError(e.message ?: "Socket accept interrupted")
                    }
                    break
                } catch (e: IOException) {
                    if (running.get()) {
                        listener?.onServerError(e.message ?: "Server accept failure")
                    }
                }
            }
        }, "FerroDrop-Accept").apply { isDaemon = true }
        acceptThread = thread
        thread.start()

        return boundPort
    }

    @Synchronized
    fun stop() {
        running.set(false)
        boundPort = 0
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread?.interrupt()
        acceptThread = null
        workerPool?.shutdownNow()
        workerPool = null
        activeConnectionsCounter.set(0)
        listener?.onActiveConnectionsChanged(0)
    }

    fun primaryLanUrl(preferHotspot: Boolean = false): String {
        val port = boundPort
        if (port <= 0) return ""
        return selectPrimaryUrl(detectLanIpv4Addresses(preferHotspot), port, preferHotspot)
    }

    fun allLanUrls(preferHotspot: Boolean = false): List<String> {
        val port = boundPort
        if (port <= 0) return emptyList()
        val detected = detectLanIpv4Addresses(preferHotspot).map { "http://${it.ipAddress}:$port" }.distinct()
        return detected.ifEmpty { listOf("http://127.0.0.1:$port") }
    }

    private fun bindServerSocket(preferred: Int): ServerSocket {
        if (preferred > 0) {
            try {
                return ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(preferred))
                }
            } catch (_: IOException) {
                // Preferred port busy or restricted — fall back to ephemeral port
            }
        }
        return ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(0))
        }
    }

    private fun handleClient(socket: Socket) {
        val count = activeConnectionsCounter.incrementAndGet()
        listener?.onActiveConnectionsChanged(count)
        try {
            socket.soTimeout = SOCKET_TIMEOUT_MS
            socket.tcpNoDelay = true
            val input = BufferedByteStream(socket.getInputStream(), IO_BUFFER_SIZE)
            val output = BufferedOutputStream(socket.getOutputStream(), IO_BUFFER_SIZE)

            val request = parseHttpRequestHead(input) ?: return
            val unconsumedBodyRejected = routeRequest(request, input, output)
            output.flush()
            if (unconsumedBodyRejected) {
                runCatching { socket.shutdownOutput() }
                drainUnconsumedPayloadQuietly(socket, input, request)
            }
        } catch (_: IOException) {
            // Client disconnected or network drop during transfer
        } catch (e: Exception) {
            listener?.onServerError(e.message ?: "Unexpected request failure")
        } finally {
            runCatching { socket.close() }
            val remaining = activeConnectionsCounter.decrementAndGet().coerceAtLeast(0)
            listener?.onActiveConnectionsChanged(remaining)
        }
    }

    /**
     * Returns `true` when a request with a body was rejected early without reading its payload
     * (so `handleClient` can gracefully `shutdownOutput` + drain instead of triggering TCP RST).
     */
    private fun routeRequest(
        req: ParsedHttpRequest,
        input: BufferedByteStream,
        output: OutputStream
    ): Boolean {
        val method = req.method.uppercase(Locale.US)
        val path = req.path
        val queryPin = req.queryParams["pin"]
        val headerPin = req.headers["x-ferro-pin"]
        val cookieHeader = req.headers["cookie"]
        val hasIncomingBody = (req.headers["content-length"]?.trim()?.toLongOrNull() ?: 0L) > 0L ||
            req.headers["transfer-encoding"].orEmpty().contains("chunked", ignoreCase = true)
        val authorized = isAuthorizedPin(
            pinEnabled = pinEnabled,
            expectedPin = pinCode,
            queryPin = queryPin,
            headerPin = headerPin,
            cookieHeader = cookieHeader
        )

        if (path == "/favicon.ico") {
            sendSimpleResponse(output, 204, "No Content", "text/plain", ByteArray(0))
            return false
        }

        if (path == "/" || path == "/index.html") {
            if (method != "GET" && method != "HEAD") {
                sendJsonError(output, 405, "Method Not Allowed", "Method not allowed")
                return hasIncomingBody
            }
            if (!authorized) {
                val html = renderPinGateHtml(deviceName).toByteArray(StandardCharsets.UTF_8)
                sendHtmlResponse(output, html, setCookiePin = null, headOnly = method == "HEAD")
                return false
            }
            val cookieToSet = if (pinEnabled && !queryPin.isNullOrBlank()) pinCode else null
            val html = renderDashboardHtml(
                deviceName = deviceName,
                pinEnabled = pinEnabled,
                initialFiles = currentAccessibleItems()
            ).toByteArray(StandardCharsets.UTF_8)
            sendHtmlResponse(output, html, setCookiePin = cookieToSet, headOnly = method == "HEAD")
            return false
        }

        // Nearby pairing request/poll is explicitly exempt from PIN before interactive confirmation:
        // PIN & Smart QR payload are ONLY revealed AFTER user confirms on the receiving device UI.
        if (path == "/api/v1/pair/request" && method == "POST") {
            handlePairRequest(req, input, output)
            return false
        }
        if (path.startsWith("/api/v1/pair/status/") && (method == "GET" || method == "HEAD")) {
            val requestId = percentDecodeUtf8(path.removePrefix("/api/v1/pair/status/").substringBefore('/'))
            handlePairStatus(requestId, output, headOnly = method == "HEAD")
            return false
        }
        if (path.startsWith("/api/v1/pair/cancel/") && method == "POST") {
            val requestId = percentDecodeUtf8(path.removePrefix("/api/v1/pair/cancel/").substringBefore('/'))
            drainRequestBodyQuietly(req, input)
            cancelPairRequest(requestId)
            val ack = """{"ok":true}""".toByteArray(StandardCharsets.UTF_8)
            sendSimpleResponse(output, 200, "OK", "application/json; charset=utf-8", ack)
            return false
        }

        // Enforce mandatory 401 gate on all API, download, and upload routes
        if (!authorized) {
            sendUnauthorizedJson(output, headOnly = method == "HEAD")
            return hasIncomingBody
        }

        when {
            path == "/api/auth" && method == "POST" -> {
                drainRequestBodyQuietly(req, input)
                val body = """{"ok":true}""".toByteArray(StandardCharsets.UTF_8)
                val headers = buildList {
                    if (pinEnabled) {
                        add("Set-Cookie: $PIN_COOKIE_NAME=$pinCode; Path=/; SameSite=Lax")
                    }
                }
                sendSimpleResponse(output, 200, "OK", "application/json; charset=utf-8", body, headers)
                return false
            }

            path == "/api/v1/manifest" && (method == "GET" || method == "HEAD") -> {
                val items = currentAccessibleItems()
                val json = buildManifestJson(
                    deviceName = deviceName,
                    pinRequired = pinEnabled,
                    files = items,
                    serverVersion = SERVER_VERSION
                ).toByteArray(StandardCharsets.UTF_8)
                sendSimpleResponse(
                    output = output,
                    status = 200,
                    reason = "OK",
                    contentType = "application/json; charset=utf-8",
                    body = json,
                    extraHeaders = listOf("Cache-Control: no-store"),
                    headOnly = method == "HEAD"
                )
                return false
            }

            path.startsWith("/download/") && (method == "GET" || method == "HEAD") -> {
                val rawId = path.removePrefix("/download/").substringBefore('/')
                val decodedId = percentDecodeUtf8(rawId)
                handleDownload(decodedId, req, output, headOnly = method == "HEAD")
                return false
            }

            (path.startsWith("/thumbnail/") || path.startsWith("/api/v1/thumbnail/")) &&
                (method == "GET" || method == "HEAD") -> {
                val rawId = if (path.startsWith("/api/v1/thumbnail/")) {
                    path.removePrefix("/api/v1/thumbnail/")
                } else {
                    path.removePrefix("/thumbnail/")
                }.substringBefore('/')
                handleThumbnail(percentDecodeUtf8(rawId), output, headOnly = method == "HEAD")
                return false
            }

            path == "/api/v1/session/sync" && method == "POST" -> {
                handleSessionSync(req, input, output)
                return false
            }

            path == "/download-all.zip" && method == "GET" -> {
                handleDownloadAllZip(output)
                return false
            }

            (path == "/api/upload" || path == "/upload") && method == "POST" -> {
                handleUpload(req, input, output)
                return false
            }

            else -> {
                sendJsonError(output, 404, "Not Found", "Endpoint not found", headOnly = method == "HEAD")
                return hasIncomingBody
            }
        }
    }

    private fun drainUnconsumedPayloadQuietly(
        socket: Socket,
        input: BufferedByteStream,
        req: ParsedHttpRequest
    ) {
        runCatching {
            socket.soTimeout = 150
            val declaredLen = req.headers["content-length"]?.trim()?.toLongOrNull() ?: 262_144L
            var remaining = declaredLen.coerceAtMost(262_144L)
            val scratch = ByteArray(8192)
            while (remaining > 0L) {
                val toRead = minOf(scratch.size.toLong(), remaining).toInt()
                val read = input.read(scratch, 0, toRead)
                if (read <= 0) break
                remaining -= read
            }
        }
    }

    private fun currentAccessibleItems(): List<SharedDropItem> =
        sharedItems.mapNotNull { item ->
            val f = File(item.path)
            if (f.exists() && f.isFile && f.canRead()) {
                item.copy(sizeBytes = f.length())
            } else {
                null
            }
        }

    private fun handleDownload(
        id: String,
        req: ParsedHttpRequest,
        output: OutputStream,
        headOnly: Boolean
    ) {
        val item = sharedItems.firstOrNull { it.id == id }
        if (item == null) {
            sendJsonError(output, 404, "Not Found", "Shared file not found")
            return
        }
        val file = File(item.path)
        if (!file.exists() || !file.isFile || !file.canRead()) {
            sendJsonError(output, 404, "Not Found", "File unavailable on device")
            return
        }

        val fileSize = file.length()
        val range = parseHttpRange(req.headers["range"], fileSize)
        val asciiFallback = sanitizeAsciiHeaderFilename(item.name)
        val utf8Encoded = percentEncodeRfc5987(item.name)
        val disposition = "attachment; filename=\"$asciiFallback\"; filename*=UTF-8''$utf8Encoded"

        when (range) {
            HttpRangeResult.Unsatisfiable -> {
                val headers = buildString {
                    append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                    append("Content-Range: bytes */$fileSize\r\n")
                    append("Content-Length: 0\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(headers.toByteArray(StandardCharsets.US_ASCII))
            }

            is HttpRangeResult.Satisfiable -> {
                val headers = buildString {
                    append("HTTP/1.1 206 Partial Content\r\n")
                    append("Content-Type: ${item.mimeType}\r\n")
                    append("Content-Length: ${range.length}\r\n")
                    append("Content-Range: bytes ${range.start}-${range.endInclusive}/$fileSize\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    append("Content-Disposition: $disposition\r\n")
                    append("Cache-Control: no-store\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(headers.toByteArray(StandardCharsets.US_ASCII))
                if (!headOnly) {
                    streamFileRange(file, range.start, range.length, output)
                }
            }

            HttpRangeResult.None -> {
                val headers = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: ${item.mimeType}\r\n")
                    append("Content-Length: $fileSize\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    append("Content-Disposition: $disposition\r\n")
                    append("Cache-Control: no-store\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(headers.toByteArray(StandardCharsets.US_ASCII))
                if (!headOnly) {
                    streamFileRange(file, 0L, fileSize, output)
                }
            }
        }
    }

    private fun readSmallRequestBodyUtf8(req: ParsedHttpRequest, input: BufferedByteStream): String {
        val isChunked = req.headers["transfer-encoding"].orEmpty().contains("chunked", ignoreCase = true)
        val contentLength = req.headers["content-length"]?.trim()?.toLongOrNull() ?: 0L
        val stream = when {
            isChunked -> ChunkedBodyStream(input)
            contentLength > 0L -> BoundedBodyStream(input, contentLength.coerceAtMost(262_144L))
            else -> return ""
        }
        val out = ByteArrayOutputStream(1024)
        val buf = ByteArray(4096)
        var total = 0
        while (total < 262_144) {
            val r = stream.read(buf, 0, minOf(buf.size, 262_144 - total))
            if (r <= 0) break
            out.write(buf, 0, r)
            total += r
        }
        return String(out.toByteArray(), StandardCharsets.UTF_8)
    }

    private fun handlePairRequest(
        req: ParsedHttpRequest,
        input: BufferedByteStream,
        output: OutputStream
    ) {
        val body = readSmallRequestBodyUtf8(req, input)
        val obj = FerroJson.parseObjectOrNull(body) ?: emptyMap()
        val now = System.currentTimeMillis()
        pairRequests.entries.removeIf { (_, r) -> now - r.createdAtMs > PAIR_REQUEST_TTL_MS }

        val requestId = (obj["requestId"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: UUID.randomUUID().toString()
        val requesterName = (obj["requesterName"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Perangkat FerroDrop"
        val requesterUrl = (obj["requesterUrl"] as? String)?.trim().orEmpty()
        val transportLabel = (obj["transportLabel"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Wi-Fi / LAN"
        val sessionId = (obj["sessionId"] as? String)?.trim().orEmpty()

        val record = PairRequestRecord(
            requestId = requestId,
            requesterName = requesterName,
            requesterUrl = requesterUrl,
            transportLabel = transportLabel,
            sessionId = sessionId,
            createdAtMs = now
        )
        pairRequests[requestId] = record
        listener?.onIncomingPairRequest(record)

        val respJson = buildString {
            append("{\"ok\":true,\"status\":\"PENDING\",")
            append("\"requestId\":\"").append(escapeJson(requestId)).append("\",")
            append("\"deviceName\":\"").append(escapeJson(deviceName)).append("\"}")
        }.toByteArray(StandardCharsets.UTF_8)
        sendSimpleResponse(output, 202, "Accepted", "application/json; charset=utf-8", respJson)
    }

    private fun handlePairStatus(requestId: String, output: OutputStream, headOnly: Boolean) {
        val rec = pairRequests[requestId]
        val now = System.currentTimeMillis()
        val decision = when {
            rec == null -> PairDecision.EXPIRED
            now - rec.createdAtMs > PAIR_REQUEST_TTL_MS && rec.decision == PairDecision.PENDING -> {
                rec.decision = PairDecision.EXPIRED
                PairDecision.EXPIRED
            }
            else -> rec.decision
        }
        val json = buildString {
            append('{')
            append("\"status\":\"").append(decision.name).append('"')
            if (rec != null) {
                append(",\"deviceName\":\"").append(escapeJson(rec.serverName.ifBlank { deviceName })).append('"')
            }
            if (decision == PairDecision.APPROVED && rec != null) {
                if (!rec.approvedPin.isNullOrBlank()) {
                    append(",\"pin\":\"").append(escapeJson(rec.approvedPin!!)).append('"')
                }
                if (!rec.approvedSmartQr.isNullOrBlank()) {
                    append(",\"smartQr\":\"").append(escapeJson(rec.approvedSmartQr!!)).append('"')
                }
            }
            append('}')
        }.toByteArray(StandardCharsets.UTF_8)
        sendSimpleResponse(
            output = output,
            status = if (rec == null) 404 else 200,
            reason = if (rec == null) "Not Found" else "OK",
            contentType = "application/json; charset=utf-8",
            body = json,
            headOnly = headOnly
        )
    }

    private fun handleThumbnail(id: String, output: OutputStream, headOnly: Boolean) {
        val item = sharedItems.firstOrNull { it.id == id }
        if (item == null) {
            sendJsonError(output, 404, "Not Found", "Item not found", headOnly = headOnly)
            return
        }
        val jpegBytes = runCatching { thumbnailProvider?.invoke(item) }.getOrNull()
        if (jpegBytes == null || jpegBytes.isEmpty()) {
            sendJsonError(output, 404, "Not Found", "Thumbnail unavailable", headOnly = headOnly)
            return
        }
        sendSimpleResponse(
            output = output,
            status = 200,
            reason = "OK",
            contentType = "image/jpeg",
            body = jpegBytes,
            extraHeaders = listOf("Cache-Control: private, max-age=300"),
            headOnly = headOnly
        )
    }

    private fun handleSessionSync(
        req: ParsedHttpRequest,
        input: BufferedByteStream,
        output: OutputStream
    ) {
        val body = readSmallRequestBodyUtf8(req, input)
        val obj = FerroJson.parseObjectOrNull(body) ?: emptyMap()
        val now = System.currentTimeMillis()
        val clientId = (obj["clientId"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: UUID.randomUUID().toString()
        val clientName = (obj["deviceName"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: "FerroDrop Peer"
        val transportLabel = (obj["transportLabel"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Wi-Fi / LAN"
        val clientFiles = parseRemoteFilesList(obj["sharedFiles"])

        val pullToDispatch: List<String>
        val wasDisconnected: Boolean
        synchronized(sessionLock) {
            pruneStaleClientsLocked(now)
            val existing = connectedClients[clientId]
            if (existing == null) {
                connectedClients[clientId] = MutableConnectedClient(
                    clientId = clientId,
                    deviceName = clientName,
                    transportLabel = transportLabel,
                    sharedFiles = clientFiles,
                    pendingPullFileIds = mutableListOf(),
                    lastSeenMs = now
                )
                pullToDispatch = emptyList()
                wasDisconnected = false
            } else {
                existing.deviceName = clientName
                existing.transportLabel = transportLabel
                existing.sharedFiles = clientFiles
                existing.lastSeenMs = now
                pullToDispatch = existing.pendingPullFileIds.toList()
                existing.pendingPullFileIds.clear()
                wasDisconnected = existing.disconnected
                if (wasDisconnected) {
                    connectedClients.remove(clientId)
                }
            }
            notifyClientsLocked()
        }

        val items = currentAccessibleItems()
        val json = buildString(512) {
            append('{')
            append("\"serverName\":\"").append(escapeJson(deviceName)).append("\",")
            append("\"offerSeq\":").append(hostOfferSeq.get()).append(',')
            append("\"offerFilesCount\":").append(hostOfferFilesCount).append(',')
            append("\"disconnected\":").append(wasDisconnected).append(',')
            append("\"pullFileIds\":[")
            pullToDispatch.forEachIndexed { idx, pid ->
                if (idx > 0) append(',')
                append('"').append(escapeJson(pid)).append('"')
            }
            append("],\"hostFiles\":[")
            items.forEachIndexed { idx, item ->
                if (idx > 0) append(',')
                append('{')
                append("\"id\":\"").append(escapeJson(item.id)).append("\",")
                append("\"name\":\"").append(escapeJson(item.name)).append("\",")
                append("\"size\":").append(item.sizeBytes).append(',')
                append("\"mimeType\":\"").append(escapeJson(item.mimeType)).append('"')
                append('}')
            }
            append("]}")
        }.toByteArray(StandardCharsets.UTF_8)
        sendSimpleResponse(
            output = output,
            status = 200,
            reason = "OK",
            contentType = "application/json; charset=utf-8",
            body = json,
            extraHeaders = listOf("Cache-Control: no-store")
        )
    }

    private fun streamFileRange(
        file: File,
        offset: Long,
        length: Long,
        output: OutputStream
    ) {
        if (length <= 0L) return
        val buffer = ByteArray(IO_BUFFER_SIZE)
        var remaining = length
        var pendingNotifyBytes = 0L

        RandomAccessFile(file, "r").use { raf ->
            if (offset > 0L) raf.seek(offset)
            while (remaining > 0L) {
                val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                val read = raf.read(buffer, 0, toRead)
                if (read == -1) break
                output.write(buffer, 0, read)
                remaining -= read
                val totalSent = bytesSentCounter.addAndGet(read.toLong())
                pendingNotifyBytes += read
                if (pendingNotifyBytes >= PROGRESS_NOTIFY_THRESHOLD_BYTES) {
                    pendingNotifyBytes = 0L
                    listener?.onBytesTransferred(totalSent, bytesReceivedCounter.get())
                }
            }
        }
        output.flush()
        if (pendingNotifyBytes > 0L) {
            listener?.onBytesTransferred(bytesSentCounter.get(), bytesReceivedCounter.get())
        }
    }

    private fun handleDownloadAllZip(output: OutputStream) {
        val items = currentAccessibleItems()
        if (items.isEmpty()) {
            sendJsonError(output, 404, "Not Found", "No shared files queued")
            return
        }

        val headers = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: application/zip\r\n")
            append("Content-Disposition: attachment; filename=\"FerroDrop_Files.zip\"\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(headers.toByteArray(StandardCharsets.US_ASCII))

        val countingOut = CountingOutputStream(output) { delta ->
            val sent = bytesSentCounter.addAndGet(delta)
            listener?.onBytesTransferred(sent, bytesReceivedCounter.get())
        }

        val usedNames = HashSet<String>()
        val buffer = ByteArray(IO_BUFFER_SIZE)
        val zos = ZipOutputStream(BufferedOutputStream(countingOut, IO_BUFFER_SIZE))
        zos.setLevel(1)

        try {
            for (item in items) {
                val file = File(item.path)
                if (!file.exists() || !file.isFile || !file.canRead()) continue
                val entryName = uniqueZipEntryName(sanitizeUploadFilename(item.name), usedNames)
                val entry = ZipEntry(entryName).apply {
                    time = file.lastModified()
                }
                zos.putNextEntry(entry)
                FileInputStream(file).use { fis ->
                    while (true) {
                        val read = fis.read(buffer)
                        if (read <= 0) break
                        zos.write(buffer, 0, read)
                    }
                }
                zos.closeEntry()
            }
            zos.finish()
            zos.flush()
            countingOut.flushDelta()
            output.flush()
        } finally {
            // Do not close underlying socket stream here; handleClient closes socket in finally
        }
    }

    private fun handleUpload(
        req: ParsedHttpRequest,
        input: BufferedByteStream,
        output: OutputStream
    ) {
        dropDirectory.mkdirs()

        val contentType = req.headers["content-type"].orEmpty()
        val transferEncoding = req.headers["transfer-encoding"].orEmpty().lowercase(Locale.US)
        val isChunked = transferEncoding.contains("chunked")
        val contentLength = req.headers["content-length"]?.trim()?.toLongOrNull()

        if (!isChunked && (contentLength == null || contentLength < 0L)) {
            sendJsonError(output, 411, "Length Required", "Content-Length required")
            return
        }

        val bodyStream = if (isChunked) {
            ChunkedBodyStream(input)
        } else {
            BoundedBodyStream(input, contentLength ?: 0L)
        }

        val received = mutableListOf<ReceivedDropFile>()
        try {
            if (contentType.lowercase(Locale.US).startsWith("multipart/form-data")) {
                val boundary = extractMultipartBoundary(contentType)
                if (boundary.isNullOrBlank()) {
                    sendJsonError(output, 400, "Bad Request", "Missing multipart boundary")
                    return
                }
                received.addAll(streamMultipartBody(bodyStream, boundary))
            } else {
                val rawName = req.headers["x-file-name"]
                    ?: req.queryParams["filename"]
                    ?: req.queryParams["name"]
                    ?: "upload_${System.currentTimeMillis()}.bin"
                val saved = streamRawBodyToFile(bodyStream, rawName)
                if (saved != null) {
                    received.add(saved)
                }
            }
        } catch (e: IncompleteUploadException) {
            sendJsonError(output, 400, "Bad Request", e.message ?: "Incomplete upload payload")
            return
        } catch (e: IOException) {
            sendJsonError(output, 500, "Internal Server Error", e.message ?: "Upload write failure")
            return
        }

        if (received.isEmpty()) {
            sendJsonError(output, 400, "Bad Request", "No file payload received")
            return
        }

        val filesJson = received.joinToString(",") { f ->
            """{"id":"${escapeJson(f.id)}","name":"${escapeJson(f.name)}","path":"${escapeJson(f.path)}","size":${f.sizeBytes},"mimeType":"${escapeJson(f.mimeType)}"}"""
        }
        val json = """{"ok":true,"files":[$filesJson]}""".toByteArray(StandardCharsets.UTF_8)
        sendSimpleResponse(output, 200, "OK", "application/json; charset=utf-8", json)
    }

    private fun streamRawBodyToFile(
        bodyStream: BufferedByteStream,
        rawName: String
    ): ReceivedDropFile? {
        val sanitizedName = sanitizeUploadFilename(rawName)
        val tempFile = File(dropDirectory, ".part_${UUID.randomUUID()}")
        val buffer = ByteArray(IO_BUFFER_SIZE)
        var written = 0L
        var pendingNotify = 0L

        try {
            FileOutputStream(tempFile).use { fos ->
                while (true) {
                    val read = bodyStream.read(buffer, 0, buffer.size)
                    if (read == -1) break
                    fos.write(buffer, 0, read)
                    written += read
                    val totalRecv = bytesReceivedCounter.addAndGet(read.toLong())
                    pendingNotify += read
                    if (pendingNotify >= PROGRESS_NOTIFY_THRESHOLD_BYTES) {
                        pendingNotify = 0L
                        listener?.onBytesTransferred(bytesSentCounter.get(), totalRecv)
                    }
                }
                fos.flush()
            }
        } catch (t: Throwable) {
            runCatching { tempFile.delete() }
            throw t
        }

        if (pendingNotify > 0L) {
            listener?.onBytesTransferred(bytesSentCounter.get(), bytesReceivedCounter.get())
        }

        return finalizeUploadedTempFile(tempFile, sanitizedName, written)
    }

    private fun streamMultipartBody(
        bodyStream: BufferedByteStream,
        boundary: String
    ): List<ReceivedDropFile> {
        val results = mutableListOf<ReceivedDropFile>()
        val initialBoundary = "--$boundary"
        val endBoundary = "--$boundary--"
        val partDelimiter = "\r\n--$boundary".toByteArray(StandardCharsets.ISO_8859_1)

        // Advance to opening boundary line
        var lineCount = 0
        var firstBoundaryReached = false
        while (lineCount < 64) {
            val line = bodyStream.readLineCrlf(MAX_HEADER_BYTES) ?: break
            lineCount++
            if (line == endBoundary) return results
            if (line == initialBoundary) {
                firstBoundaryReached = true
                break
            }
        }
        if (!firstBoundaryReached) {
            throw IncompleteUploadException("Invalid multipart preamble")
        }

        val chunkBuffer = ByteArray(IO_BUFFER_SIZE)
        var isLastPart = false
        while (true) {
            val partHeaders = mutableMapOf<String, String>()
            var headerBytes = 0
            while (true) {
                val hLine = bodyStream.readLineCrlf(MAX_HEADER_BYTES)
                    ?: throw IncompleteUploadException("Unexpected EOF inside multipart headers")
                headerBytes += hLine.length
                if (headerBytes > MAX_HEADER_BYTES) {
                    throw IncompleteUploadException("Multipart headers too large")
                }
                if (hLine.isEmpty()) break
                val colon = hLine.indexOf(':')
                if (colon > 0) {
                    val k = hLine.substring(0, colon).trim().lowercase(Locale.US)
                    val v = hLine.substring(colon + 1).trim()
                    partHeaders[k] = v
                }
            }

            val disposition = partHeaders["content-disposition"].orEmpty()
            val rawFileName = extractMultipartFilename(disposition)

            if (!rawFileName.isNullOrEmpty()) {
                val sanitized = sanitizeUploadFilename(rawFileName)
                val tempFile = File(dropDirectory, ".part_${UUID.randomUUID()}")
                var fileSize = 0L
                var pendingNotify = 0L

                try {
                    FileOutputStream(tempFile).use { fos ->
                        isLastPart = copyUntilMultipartDelimiter(
                            stream = bodyStream,
                            delimiter = partDelimiter,
                            scratch = chunkBuffer
                        ) { bytes, off, len ->
                            fos.write(bytes, off, len)
                            fileSize += len
                            val totalRecv = bytesReceivedCounter.addAndGet(len.toLong())
                            pendingNotify += len
                            if (pendingNotify >= PROGRESS_NOTIFY_THRESHOLD_BYTES) {
                                pendingNotify = 0L
                                listener?.onBytesTransferred(bytesSentCounter.get(), totalRecv)
                            }
                        }
                        fos.flush()
                    }
                } catch (t: Throwable) {
                    runCatching { tempFile.delete() }
                    throw t
                }

                if (pendingNotify > 0L) {
                    listener?.onBytesTransferred(bytesSentCounter.get(), bytesReceivedCounter.get())
                }

                results.add(finalizeUploadedTempFile(tempFile, sanitized, fileSize))
                if (isLastPart) break
            } else {
                // Non-file form field or empty file slot: drain cleanly until next delimiter
                isLastPart = copyUntilMultipartDelimiter(
                    stream = bodyStream,
                    delimiter = partDelimiter,
                    scratch = chunkBuffer
                ) { _, _, _ -> }
                if (isLastPart) break
            }
        }

        return results
    }

    /**
     * Streams bytes from [stream] to [sink] until [delimiter] (`\r\n--boundary`) is matched.
     * Returns `true` if the delimiter is followed by `--` (final multipart boundary),
     * `false` if followed by `\r\n` (more parts follow).
     */
    private fun copyUntilMultipartDelimiter(
        stream: BufferedByteStream,
        delimiter: ByteArray,
        scratch: ByteArray,
        sink: (ByteArray, Int, Int) -> Unit
    ): Boolean {
        val window = ByteArray(maxOf(scratch.size + delimiter.size + 4, delimiter.size * 4))
        var valid = 0

        while (true) {
            if (valid < window.size) {
                val read = stream.read(window, valid, window.size - valid)
                if (read == -1) {
                    throw IncompleteUploadException("Multipart upload terminated before closing boundary")
                }
                valid += read
            }

            val matchIdx = indexOfBytes(window, valid, delimiter)
            if (matchIdx >= 0) {
                if (matchIdx > 0) {
                    sink(window, 0, matchIdx)
                }
                val afterDelim = matchIdx + delimiter.size
                while (valid < afterDelim + 2) {
                    val extra = stream.read(window, valid, window.size - valid)
                    if (extra == -1) {
                        throw IncompleteUploadException("Truncated multipart boundary suffix")
                    }
                    valid += extra
                }
                val b0 = window[afterDelim].toInt().toChar()
                val b1 = window[afterDelim + 1].toInt().toChar()
                val consumed = afterDelim + 2
                val leftover = valid - consumed
                if (leftover > 0) {
                    stream.unread(window, consumed, leftover)
                }
                return when {
                    b0 == '-' && b1 == '-' -> true
                    b0 == '\r' && b1 == '\n' -> false
                    else -> throw IncompleteUploadException("Malformed multipart boundary suffix")
                }
            }

            val keepTail = minOf(valid, delimiter.size - 1)
            val flushLen = valid - keepTail
            if (flushLen > 0) {
                sink(window, 0, flushLen)
                System.arraycopy(window, flushLen, window, 0, keepTail)
                valid = keepTail
            }
        }
    }

    private fun finalizeUploadedTempFile(
        tempFile: File,
        sanitizedName: String,
        sizeBytes: Long
    ): ReceivedDropFile {
        val finalFile = synchronized(uploadLock) {
            val target = ensureUniqueFile(dropDirectory, sanitizedName)
            val canonicalParent = target.canonicalFile.parentFile
            val canonicalDrop = dropDirectory.canonicalFile
            if (canonicalParent != canonicalDrop) {
                runCatching { tempFile.delete() }
                throw IOException("Blocked path traversal target")
            }
            if (!tempFile.renameTo(target)) {
                tempFile.copyTo(target, overwrite = false)
                tempFile.delete()
            }
            target
        }

        val item = ReceivedDropFile(
            id = UUID.randomUUID().toString(),
            name = finalFile.name,
            path = finalFile.absolutePath,
            sizeBytes = if (finalFile.exists()) finalFile.length() else sizeBytes,
            mimeType = inferMimeType(finalFile.name),
            receivedAtEpochMs = System.currentTimeMillis()
        )
        listener?.onFileReceived(item)
        return item
    }

    private fun drainRequestBodyQuietly(req: ParsedHttpRequest, input: BufferedByteStream) {
        val len = req.headers["content-length"]?.trim()?.toLongOrNull() ?: 0L
        if (len in 1L..65536L) {
            val bounded = BoundedBodyStream(input, len)
            val buf = ByteArray(1024)
            while (bounded.read(buf, 0, buf.size) != -1) {
                // drain small auth body
            }
        }
    }

    private fun parseHttpRequestHead(input: BufferedByteStream): ParsedHttpRequest? {
        val requestLine = input.readLineCrlf(MAX_HEADER_BYTES) ?: return null
        if (requestLine.isBlank()) return null

        val parts = requestLine.split(' ', limit = 3)
        if (parts.size < 2) return null

        val method = parts[0].trim()
        val rawTarget = parts[1].trim()
        val qIdx = rawTarget.indexOf('?')
        val rawPath = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
        val queryString = if (qIdx >= 0) rawTarget.substring(qIdx + 1) else ""

        val headers = LinkedHashMap<String, String>()
        var totalHeaderChars = requestLine.length
        while (true) {
            val line = input.readLineCrlf(MAX_HEADER_BYTES) ?: break
            totalHeaderChars += line.length
            if (totalHeaderChars > MAX_HEADER_BYTES) {
                throw IOException("HTTP headers exceed maximum limit")
            }
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase(Locale.US)
                val value = line.substring(colon + 1).trim()
                headers[key] = if (key == "cookie" && headers.containsKey(key)) {
                    "${headers[key]}; $value"
                } else {
                    value
                }
            }
        }

        return ParsedHttpRequest(
            method = method,
            path = rawPath,
            queryParams = parseQueryString(queryString),
            headers = headers
        )
    }

    private fun sendHtmlResponse(
        output: OutputStream,
        htmlBytes: ByteArray,
        setCookiePin: String?,
        headOnly: Boolean
    ) {
        val extras = buildList {
            add("Cache-Control: no-store")
            if (!setCookiePin.isNullOrBlank()) {
                add("Set-Cookie: $PIN_COOKIE_NAME=$setCookiePin; Path=/; SameSite=Lax")
            }
        }
        sendSimpleResponse(
            output = output,
            status = 200,
            reason = "OK",
            contentType = "text/html; charset=utf-8",
            body = htmlBytes,
            extraHeaders = extras,
            headOnly = headOnly
        )
    }

    private fun sendUnauthorizedJson(output: OutputStream, headOnly: Boolean = false) {
        val body = """{"ok":false,"pinRequired":true,"error":"Unauthorized: valid 4-digit PIN required"}"""
            .toByteArray(StandardCharsets.UTF_8)
        sendSimpleResponse(
            output = output,
            status = 401,
            reason = "Unauthorized",
            contentType = "application/json; charset=utf-8",
            body = body,
            extraHeaders = listOf("WWW-Authenticate: FerroPin realm=\"FerroDrop\""),
            headOnly = headOnly
        )
    }

    private fun sendJsonError(
        output: OutputStream,
        status: Int,
        reason: String,
        message: String,
        headOnly: Boolean = false
    ) {
        val body = """{"ok":false,"error":"${escapeJson(message)}"}"""
            .toByteArray(StandardCharsets.UTF_8)
        sendSimpleResponse(output, status, reason, "application/json; charset=utf-8", body, headOnly = headOnly)
    }

    private fun sendSimpleResponse(
        output: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        body: ByteArray,
        extraHeaders: List<String> = emptyList(),
        headOnly: Boolean = false
    ) {
        val head = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            if (status != 204) {
                append("Content-Type: $contentType\r\n")
                append("Content-Length: ${body.size}\r\n")
            }
            for (h in extraHeaders) {
                append("$h\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
        output.write(head.toByteArray(StandardCharsets.US_ASCII))
        if (!headOnly && status != 204 && body.isNotEmpty()) {
            output.write(body)
        }
        output.flush()
    }

    private data class ParsedHttpRequest(
        val method: String,
        val path: String,
        val queryParams: Map<String, String>,
        val headers: Map<String, String>
    )

    private class IncompleteUploadException(message: String) : IOException(message)

    /**
     * Single unified buffered byte stream used for HTTP header lines, raw bodies,
     * chunked framing, and multipart boundary scanning without over-read data loss.
     */
    private open class BufferedByteStream(
        private val raw: InputStream?,
        capacity: Int = IO_BUFFER_SIZE
    ) {
        protected var buf = ByteArray(capacity.coerceAtLeast(16))
        protected var pos = 0
        protected var limit = 0
        protected var eof = false

        open fun read(dest: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (pos < limit) {
                val available = limit - pos
                val toCopy = minOf(available, len)
                System.arraycopy(buf, pos, dest, off, toCopy)
                pos += toCopy
                return toCopy
            }
            if (eof || raw == null) return -1
            if (len >= buf.size) {
                val r = raw.read(dest, off, len)
                if (r == -1) eof = true
                return r
            }
            val filled = fill()
            if (filled <= 0) return -1
            val toCopy = minOf(filled, len)
            System.arraycopy(buf, pos, dest, off, toCopy)
            pos += toCopy
            return toCopy
        }

        open fun readByte(): Int {
            if (pos >= limit) {
                if (eof || fill() <= 0) return -1
            }
            return buf[pos++].toInt() and 0xFF
        }

        fun unread(data: ByteArray, off: Int, len: Int) {
            if (len <= 0) return
            val remaining = limit - pos
            val needed = len + remaining
            if (needed > buf.size) {
                val newBuf = ByteArray(maxOf(buf.size * 2, needed))
                if (remaining > 0) System.arraycopy(buf, pos, newBuf, len, remaining)
                System.arraycopy(data, off, newBuf, 0, len)
                buf = newBuf
                pos = 0
                limit = needed
            } else if (pos >= len) {
                pos -= len
                System.arraycopy(data, off, buf, pos, len)
            } else {
                System.arraycopy(buf, pos, buf, len, remaining)
                System.arraycopy(data, off, buf, 0, len)
                pos = 0
                limit = needed
            }
        }

        fun readLineCrlf(maxChars: Int): String? {
            val out = ByteArrayOutputStream(128)
            var count = 0
            var sawAny = false
            while (true) {
                val b = readByte()
                if (b == -1) {
                    return if (!sawAny) null else String(out.toByteArray(), StandardCharsets.UTF_8)
                }
                sawAny = true
                if (b == '\n'.code) {
                    val bytes = out.toByteArray()
                    val end = if (bytes.isNotEmpty() && bytes[bytes.size - 1] == '\r'.code.toByte()) {
                        bytes.size - 1
                    } else {
                        bytes.size
                    }
                    return String(bytes, 0, end, StandardCharsets.UTF_8)
                }
                out.write(b)
                count++
                if (count > maxChars) {
                    throw IOException("HTTP line exceeds $maxChars bytes")
                }
            }
        }

        private fun fill(): Int {
            if (eof || raw == null) return -1
            pos = 0
            limit = 0
            val r = raw.read(buf, 0, buf.size)
            if (r == -1) {
                eof = true
                return -1
            }
            limit = r
            return r
        }
    }

    private class BoundedBodyStream(
        private val upstream: BufferedByteStream,
        private val contentLength: Long
    ) : BufferedByteStream(null, 64) {
        private var remaining = contentLength

        override fun read(dest: ByteArray, off: Int, len: Int): Int {
            if (pos < limit) {
                val available = limit - pos
                val toCopy = minOf(available, len)
                System.arraycopy(buf, pos, dest, off, toCopy)
                pos += toCopy
                return toCopy
            }
            if (remaining <= 0L) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            val r = upstream.read(dest, off, toRead)
            if (r == -1) {
                throw IncompleteUploadException("Connection closed before Content-Length ($contentLength) finished")
            }
            remaining -= r
            return r
        }

        override fun readByte(): Int {
            val one = ByteArray(1)
            val r = read(one, 0, 1)
            return if (r == -1) -1 else (one[0].toInt() and 0xFF)
        }
    }

    private class ChunkedBodyStream(
        private val upstream: BufferedByteStream
    ) : BufferedByteStream(null, 64) {
        private var chunkRemaining = 0L
        private var finished = false

        override fun read(dest: ByteArray, off: Int, len: Int): Int {
            if (pos < limit) {
                val available = limit - pos
                val toCopy = minOf(available, len)
                System.arraycopy(buf, pos, dest, off, toCopy)
                pos += toCopy
                return toCopy
            }
            if (finished) return -1
            if (chunkRemaining == 0L) {
                val sizeLine = upstream.readLineCrlf(1024)
                    ?: throw IncompleteUploadException("Truncated chunked stream")
                val hexPart = sizeLine.substringBefore(';').trim()
                val nextSize = hexPart.toLongOrNull(16)
                    ?: throw IncompleteUploadException("Invalid chunk size: $hexPart")
                if (nextSize == 0L) {
                    // Drain optional trailing headers until empty line
                    while (true) {
                        val trailer = upstream.readLineCrlf(1024) ?: break
                        if (trailer.isEmpty()) break
                    }
                    finished = true
                    return -1
                }
                chunkRemaining = nextSize
            }
            val toRead = minOf(len.toLong(), chunkRemaining).toInt()
            val r = upstream.read(dest, off, toRead)
            if (r == -1) throw IncompleteUploadException("Unexpected EOF inside chunk")
            chunkRemaining -= r
            if (chunkRemaining == 0L) {
                val crlf = upstream.readLineCrlf(64)
                    ?: throw IncompleteUploadException("Missing CRLF after chunk")
                if (crlf.isNotEmpty()) throw IncompleteUploadException("Corrupt chunk terminator")
            }
            return r
        }

        override fun readByte(): Int {
            val one = ByteArray(1)
            val r = read(one, 0, 1)
            return if (r == -1) -1 else (one[0].toInt() and 0xFF)
        }
    }

    private class CountingOutputStream(
        private val delegate: OutputStream,
        private val onFlushThreshold: (Long) -> Unit
    ) : OutputStream() {
        private var pending = 0L

        override fun write(b: Int) {
            delegate.write(b)
            pending++
            if (pending >= PROGRESS_NOTIFY_THRESHOLD_BYTES) flushDelta()
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            pending += len
            if (pending >= PROGRESS_NOTIFY_THRESHOLD_BYTES) flushDelta()
        }

        fun flushDelta() {
            if (pending > 0L) {
                val delta = pending
                pending = 0L
                onFlushThreshold(delta)
            }
        }

        override fun flush() {
            delegate.flush()
            flushDelta()
        }
    }

    companion object {
        const val DEFAULT_PORT = 8765
        const val SERVER_VERSION = "ferrodrop/1"
        const val SERVICE_TYPE = "_ferrodrop._tcp."
        const val PIN_COOKIE_NAME = "ferro_pin"
        const val IO_BUFFER_SIZE = 65536
        private const val SOCKET_TIMEOUT_MS = 60_000
        private const val MAX_HEADER_BYTES = 65536
        private const val PROGRESS_NOTIFY_THRESHOLD_BYTES = 262144L
        private const val MAX_FILENAME_LENGTH = 200
        private const val PAIR_REQUEST_TTL_MS = 120_000L
        private const val CLIENT_STALE_TIMEOUT_MS = 14_000L

        private val secureRandom = SecureRandom()

        fun generatePin(): String =
            String.format(Locale.US, "%04d", secureRandom.nextInt(10000))

        private fun indexOfBytes(haystack: ByteArray, length: Int, needle: ByteArray): Int {
            if (needle.isEmpty() || length < needle.size) return -1
            val limit = length - needle.size
            val first = needle[0]
            var i = 0
            while (i <= limit) {
                if (haystack[i] == first) {
                    var j = 1
                    while (j < needle.size && haystack[i + j] == needle[j]) {
                        j++
                    }
                    if (j == needle.size) return i
                }
                i++
            }
            return -1
        }
    }
}

/**
 * Pure JVM/Kotlin streaming HTTP client for direct device-to-device transfers
 * against another FerroDrop peer (`GET /api/v1/manifest`, `GET /download/{id}`, `POST /api/upload`).
 */
object FerroDropClient {

    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val MANIFEST_CONNECT_TIMEOUT_MS = 4_000
    private const val MANIFEST_READ_TIMEOUT_MS = 8_000
    private const val MIN_TIMEOUT_MS = 350

    sealed class HeadProbeResult {
        data object Authorized : HeadProbeResult()
        data object PinRequired : HeadProbeResult()
        data class Unreachable(val reason: String) : HeadProbeResult()
    }

    private fun openConn(
        url: URL,
        connectionFactory: ((URL) -> HttpURLConnection)?
    ): HttpURLConnection = connectionFactory?.invoke(url) ?: (url.openConnection() as HttpURLConnection)

    fun probeManifestHead(
        peerUrl: String,
        pin: String? = null,
        connectionFactory: ((URL) -> HttpURLConnection)? = null,
        timeoutMs: Int = 400
    ): HeadProbeResult {
        val baseUrl = peerUrl.trim().trimEnd('/')
        if (baseUrl.isBlank()) return HeadProbeResult.Unreachable("URL kosong")
        val clampedTimeout = timeoutMs.coerceIn(MIN_TIMEOUT_MS, 15_000)
        var conn: HttpURLConnection? = null
        return try {
            conn = openConn(URL("$baseUrl/api/v1/manifest"), connectionFactory).apply {
                requestMethod = "HEAD"
                useCaches = false
                instanceFollowRedirects = false
                connectTimeout = clampedTimeout
                readTimeout = clampedTimeout
                setRequestProperty("Connection", "close")
                if (!pin.isNullOrBlank()) {
                    setRequestProperty("X-Ferro-Pin", pin.trim())
                }
            }
            val code = conn.responseCode
            when (code) {
                HttpURLConnection.HTTP_OK -> {
                    runCatching { conn.inputStream?.close() }
                    HeadProbeResult.Authorized
                }
                HttpURLConnection.HTTP_UNAUTHORIZED -> {
                    runCatching { conn.errorStream?.close() }
                    HeadProbeResult.PinRequired
                }
                else -> {
                    runCatching { conn.errorStream?.close() }
                    HeadProbeResult.Unreachable("HTTP $code")
                }
            }
        } catch (e: IOException) {
            HeadProbeResult.Unreachable(e.message ?: "Tidak dapat dijangkau")
        } catch (t: Throwable) {
            HeadProbeResult.Unreachable(t.message ?: "URL tidak valid")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    fun fetchManifestFromPeer(
        peerUrl: String,
        pin: String? = null,
        connectionFactory: ((URL) -> HttpURLConnection)? = null,
        connectTimeoutMs: Int = MANIFEST_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = MANIFEST_READ_TIMEOUT_MS
    ): ManifestResult {
        val baseUrl = peerUrl.trim().trimEnd('/')
        if (baseUrl.isBlank()) {
            return ManifestResult.Error("URL perangkat tujuan tidak valid")
        }
        val clampedConnect = connectTimeoutMs.coerceIn(MIN_TIMEOUT_MS, 15_000)
        val clampedRead = readTimeoutMs.coerceIn(MIN_TIMEOUT_MS, 30_000)

        var conn: HttpURLConnection? = null
        return try {
            conn = openConn(URL("$baseUrl/api/v1/manifest"), connectionFactory).apply {
                requestMethod = "GET"
                useCaches = false
                connectTimeout = clampedConnect
                readTimeout = clampedRead
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Connection", "close")
                if (!pin.isNullOrBlank()) {
                    setRequestProperty("X-Ferro-Pin", pin.trim())
                }
            }

            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                runCatching { conn.errorStream?.close() }
                return ManifestResult.PinRequired()
            }
            if (code !in 200..299) {
                val errText = runCatching {
                    conn.errorStream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }
                }.getOrNull().orEmpty()
                return ManifestResult.Error(errText.ifBlank { "Gagal memuat daftar file (HTTP $code)" })
            }

            val body = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            val root = FerroJson.parseObjectOrNull(body)
                ?: return ManifestResult.Error("Format manifest perangkat tidak valid")

            val deviceName = (root["deviceName"] as? String)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "FerroDrop Peer"
            val pinRequired = (root["pinRequired"] as? Boolean) ?: false
            val filesList = (root["files"] as? List<*>).orEmpty().mapNotNull { entry ->
                @Suppress("UNCHECKED_CAST")
                val obj = entry as? Map<String, Any?> ?: return@mapNotNull null
                val id = (obj["id"] as? String)?.trim().orEmpty()
                val name = (obj["name"] as? String)?.trim().orEmpty()
                if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
                val sizeBytes = (obj["size"] as? Number)?.toLong()
                    ?: (obj["sizeBytes"] as? Number)?.toLong()
                    ?: 0L
                val mime = (obj["mimeType"] as? String)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: inferMimeType(name)
                PeerRemoteFile(
                    id = id,
                    name = name,
                    sizeBytes = sizeBytes.coerceAtLeast(0L),
                    mimeType = mime
                )
            }

            ManifestResult.Success(
                PeerManifest(
                    deviceName = deviceName,
                    pinRequired = pinRequired,
                    files = filesList
                )
            )
        } catch (e: IOException) {
            ManifestResult.Error("Gagal terhubung ke perangkat: ${e.message ?: "IO error"}")
        } catch (t: Throwable) {
            ManifestResult.Error("Gagal membaca manifest: ${t.message ?: "Kesalahan tidak diketahui"}")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    fun downloadFileFromPeer(
        peerUrl: String,
        file: PeerRemoteFile,
        destDir: File,
        pin: String? = null,
        connectionFactory: ((URL) -> HttpURLConnection)? = null,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
        onBytes: (Long, Long) -> Unit = { _, _ -> }
    ): DownloadResult {
        val baseUrl = peerUrl.trim().trimEnd('/')
        if (baseUrl.isBlank()) {
            return DownloadResult.Error("URL perangkat tujuan tidak valid")
        }
        if (file.id.isBlank()) {
            return DownloadResult.Error("ID file tidak valid")
        }

        val clampedConnect = connectTimeoutMs.coerceIn(MIN_TIMEOUT_MS, 30_000)
        val clampedRead = readTimeoutMs.coerceIn(1_000, 60_000)
        destDir.mkdirs()

        var conn: HttpURLConnection? = null
        var tempFile: File? = null
        return try {
            val endpoint = URL("$baseUrl/download/${percentEncodeSegment(file.id)}")
            conn = openConn(endpoint, connectionFactory).apply {
                requestMethod = "GET"
                useCaches = false
                connectTimeout = clampedConnect
                readTimeout = clampedRead
                setRequestProperty("Connection", "close")
                if (!pin.isNullOrBlank()) {
                    setRequestProperty("X-Ferro-Pin", pin.trim())
                }
            }

            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                runCatching { conn.errorStream?.close() }
                return DownloadResult.PinRequired()
            }
            if (code !in 200..299) {
                val errText = runCatching {
                    conn.errorStream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }
                }.getOrNull().orEmpty()
                return DownloadResult.Error("Gagal mengunduh ${file.name}: ${errText.ifBlank { "HTTP $code" }}")
            }

            val headerLen = conn.contentLengthLong
            val expectedTotal = if (headerLen > 0L) headerLen else file.sizeBytes.coerceAtLeast(0L)
            val part = File(destDir, ".part_${UUID.randomUUID()}")
            tempFile = part

            val buffer = ByteArray(FerroDropServer.IO_BUFFER_SIZE)
            var downloaded = 0L
            conn.inputStream.use { input ->
                FileOutputStream(part).use { fos ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        fos.write(buffer, 0, read)
                        downloaded += read
                        onBytes(downloaded, expectedTotal)
                    }
                    fos.flush()
                }
            }

            if (headerLen > 0L && downloaded != headerLen) {
                runCatching { part.delete() }
                return DownloadResult.Error("Unduhan ${file.name} terputus ($downloaded/$headerLen bytes)")
            }

            val safeName = sanitizeUploadFilename(file.name)
            val target = ensureUniqueFile(destDir, safeName)
            if (target.canonicalFile.parentFile != destDir.canonicalFile) {
                runCatching { part.delete() }
                return DownloadResult.Error("Nama file tujuan tidak valid")
            }
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = false)
                part.delete()
            }
            tempFile = null

            val saved = ReceivedDropFile(
                id = UUID.randomUUID().toString(),
                name = target.name,
                path = target.absolutePath,
                sizeBytes = target.length(),
                mimeType = file.mimeType.ifBlank { inferMimeType(target.name) },
                receivedAtEpochMs = System.currentTimeMillis()
            )
            DownloadResult.Success(listOf(saved))
        } catch (e: IOException) {
            runCatching { tempFile?.delete() }
            DownloadResult.Error("Gagal mengunduh ${file.name}: ${e.message ?: "IO error"}")
        } catch (t: Throwable) {
            runCatching { tempFile?.delete() }
            DownloadResult.Error("Gagal mengunduh ${file.name}: ${t.message ?: "Kesalahan tidak diketahui"}")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    fun sendFilesToPeer(
        peerUrl: String,
        files: List<File>,
        pin: String? = null,
        connectionFactory: ((URL) -> HttpURLConnection)? = null,
        onProgress: (done: Int, total: Int, currentName: String) -> Unit = { _, _, _ -> }
    ): SendResult {
        val baseUrl = peerUrl.trim().trimEnd('/')
        if (baseUrl.isBlank()) {
            return SendResult.Error("URL perangkat tujuan tidak valid")
        }
        val validFiles = files.filter { it.exists() && it.isFile && it.canRead() }
        if (validFiles.isEmpty()) {
            return SendResult.Error("Tidak ada file valid dalam antrean untuk dikirim")
        }

        // Pre-flight PIN check avoids streaming large payloads before learning 401 Unauthorized
        preflightCheckPin(baseUrl, pin, connectionFactory)?.let { return it }

        val total = validFiles.size
        val buffer = ByteArray(FerroDropServer.IO_BUFFER_SIZE)
        var totalSent = 0L

        validFiles.forEachIndexed { index, file ->
            onProgress(index, total, file.name)
            val endpoint = URL("$baseUrl/api/upload")
            var conn: HttpURLConnection? = null
            try {
                conn = openConn(endpoint, connectionFactory).apply {
                    requestMethod = "POST"
                    doOutput = true
                    useCaches = false
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setFixedLengthStreamingMode(file.length())
                    setRequestProperty("X-File-Name", percentEncodeSegment(file.name))
                    setRequestProperty("Content-Type", "application/octet-stream")
                    setRequestProperty("Connection", "close")
                    if (!pin.isNullOrBlank()) {
                        setRequestProperty("X-Ferro-Pin", pin.trim())
                    }
                }

                try {
                    conn.outputStream.use { out ->
                        FileInputStream(file).use { fis ->
                            while (true) {
                                val read = fis.read(buffer)
                                if (read == -1) break
                                out.write(buffer, 0, read)
                            }
                            out.flush()
                        }
                    }
                } catch (writeEx: IOException) {
                    val statusAfterEarlyClose = runCatching { conn.responseCode }.getOrDefault(-1)
                    if (statusAfterEarlyClose == HttpURLConnection.HTTP_UNAUTHORIZED) {
                        runCatching { conn.errorStream?.close() }
                        return SendResult.PinRequired()
                    }
                    throw writeEx
                }

                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                    runCatching { conn.errorStream?.close() }
                    return SendResult.PinRequired()
                }
                if (code !in 200..299) {
                    val errText = runCatching {
                        conn.errorStream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }
                    }.getOrNull().orEmpty()
                    val detail = errText.ifBlank { "HTTP $code" }
                    return SendResult.Error("Gagal mengirim ${file.name}: $detail")
                }
                runCatching { conn.inputStream?.use { it.readBytes() } }
                totalSent += file.length()
                onProgress(index + 1, total, file.name)
            } catch (e: IOException) {
                return SendResult.Error("Koneksi ke perangkat gagal: ${e.message ?: "IO error"}")
            } finally {
                runCatching { conn?.disconnect() }
            }
        }

        return SendResult.Success(sentCount = validFiles.size, bytesSent = totalSent)
    }

    private fun preflightCheckPin(
        baseUrl: String,
        pin: String?,
        connectionFactory: ((URL) -> HttpURLConnection)?
    ): SendResult? {
        return when (probeManifestHead(baseUrl, pin, connectionFactory, timeoutMs = CONNECT_TIMEOUT_MS)) {
            HeadProbeResult.PinRequired -> SendResult.PinRequired()
            HeadProbeResult.Authorized, is HeadProbeResult.Unreachable -> null
        }
    }

    fun fetchThumbnailBytes(
        peerUrl: String,
        fileId: String,
        pin: String? = null,
        connectionFactory: ((URL) -> HttpURLConnection)? = null,
        timeoutMs: Int = 3_000
    ): ByteArray? {
        val baseUrl = peerUrl.trim().trimEnd('/')
        if (baseUrl.isBlank() || fileId.isBlank()) return null
        val clamped = timeoutMs.coerceIn(MIN_TIMEOUT_MS, 10_000)
        var conn: HttpURLConnection? = null
        return try {
            conn = openConn(URL("$baseUrl/api/v1/thumbnail/${percentEncodeSegment(fileId)}"), connectionFactory).apply {
                requestMethod = "GET"
                useCaches = false
                connectTimeout = clamped
                readTimeout = clamped
                setRequestProperty("Connection", "close")
                if (!pin.isNullOrBlank()) {
                    setRequestProperty("X-Ferro-Pin", pin.trim())
                }
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { it.readBytes() }
            } else {
                runCatching { conn.errorStream?.close() }
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    fun sendPairRequest(
        peerUrl: String,
        requestId: String,
        requesterName: String,
        requesterUrl: String = "",
        transportLabel: String = "Wi-Fi LAN",
        sessionId: String = "",
        connectionFactory: ((URL) -> HttpURLConnection)? = null,
        timeoutMs: Int = 4_000
    ): Boolean {
        val baseUrl = peerUrl.trim().trimEnd('/')
        if (baseUrl.isBlank()) return false
        val bodyBytes = buildString {
            append('{')
            append("\"requestId\":\"").append(escapeJson(requestId)).append("\",")
            append("\"requesterName\":\"").append(escapeJson(requesterName)).append("\",")
            append("\"requesterUrl\":\"").append(escapeJson(requesterUrl)).append("\",")
            append("\"transportLabel\":\"").append(escapeJson(transportLabel)).append("\",")
            append("\"sessionId\":\"").append(escapeJson(sessionId)).append('"')
            append('}')
        }.toByteArray(StandardCharsets.UTF_8)

        var conn: HttpURLConnection? = null
        return try {
            conn = openConn(URL("$baseUrl/api/v1/pair/request"), connectionFactory).apply {
                requestMethod = "POST"
                doOutput = true
                useCaches = false
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Connection", "close")
                setFixedLengthStreamingMode(bodyBytes.size)
            }
            conn.outputStream.use { it.write(bodyBytes) }
            conn.responseCode in 200..299
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    fun pollPairStatus(
        peerUrl: String,
        requestId: String,
        connectionFactory: ((URL) -> HttpURLConnection)? = null,
        timeoutMs: Int = 3_000
    ): PairPollResult {
        val baseUrl = peerUrl.trim().trimEnd('/')
        if (baseUrl.isBlank() || requestId.isBlank()) {
            return PairPollResult.Error("Parameter pair status tidak valid")
        }
        var conn: HttpURLConnection? = null
        return try {
            conn = openConn(URL("$baseUrl/api/v1/pair/status/${percentEncodeSegment(requestId)}"), connectionFactory).apply {
                requestMethod = "GET"
                useCaches = false
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Connection", "close")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code == 404) return PairPollResult.Rejected("Permintaan koneksi kedaluwarsa")
            if (code !in 200..299) return PairPollResult.Error("HTTP $code")
            val obj = FerroJson.parseObjectOrNull(text) ?: return PairPollResult.Error("Respons tidak valid")
            when ((obj["status"] as? String).orEmpty().uppercase(Locale.US)) {
                "APPROVED" -> PairPollResult.Approved(
                    deviceName = (obj["deviceName"] as? String)?.takeIf { it.isNotBlank() } ?: "FerroDrop Peer",
                    pin = (obj["pin"] as? String)?.takeIf { it.isNotBlank() },
                    smartQr = (obj["smartQr"] as? String)?.takeIf { it.isNotBlank() }
                )
                "REJECTED" -> PairPollResult.Rejected("Perangkat tujuan menolak permintaan koneksi.")
                "EXPIRED" -> PairPollResult.Rejected("Konfirmasi koneksi melewati batas waktu.")
                else -> PairPollResult.Pending
            }
        } catch (t: Throwable) {
            PairPollResult.Error(t.message ?: "Gagal mengecek status konfirmasi")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    fun sendPairCancel(
        peerUrl: String,
        requestId: String,
        connectionFactory: ((URL) -> HttpURLConnection)? = null,
        timeoutMs: Int = 2_000
    ) {
        val baseUrl = peerUrl.trim().trimEnd('/')
        if (baseUrl.isBlank() || requestId.isBlank()) return
        var conn: HttpURLConnection? = null
        try {
            conn = openConn(URL("$baseUrl/api/v1/pair/cancel/${percentEncodeSegment(requestId)}"), connectionFactory).apply {
                requestMethod = "POST"
                doOutput = true
                useCaches = false
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Connection", "close")
                setFixedLengthStreamingMode(2)
            }
            conn.outputStream.use { it.write("{}".toByteArray(StandardCharsets.UTF_8)) }
            runCatching { conn.responseCode }
        } catch (_: Throwable) {
            // Best-effort cancel notification
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    fun syncSessionWithHost(
        peerUrl: String,
        clientId: String,
        deviceName: String,
        transportLabel: String,
        sharedFiles: List<SharedDropItem>,
        pin: String? = null,
        connectionFactory: ((URL) -> HttpURLConnection)? = null,
        timeoutMs: Int = 3_500
    ): SessionSyncResponse? {
        val baseUrl = peerUrl.trim().trimEnd('/')
        if (baseUrl.isBlank()) return null
        val bodyBytes = buildString(512) {
            append('{')
            append("\"clientId\":\"").append(escapeJson(clientId)).append("\",")
            append("\"deviceName\":\"").append(escapeJson(deviceName)).append("\",")
            append("\"transportLabel\":\"").append(escapeJson(transportLabel)).append("\",")
            append("\"sharedFiles\":[")
            sharedFiles.forEachIndexed { idx, item ->
                if (idx > 0) append(',')
                append('{')
                append("\"id\":\"").append(escapeJson(item.id)).append("\",")
                append("\"name\":\"").append(escapeJson(item.name)).append("\",")
                append("\"size\":").append(item.sizeBytes).append(',')
                append("\"mimeType\":\"").append(escapeJson(item.mimeType)).append('"')
                append('}')
            }
            append("]}")
        }.toByteArray(StandardCharsets.UTF_8)

        var conn: HttpURLConnection? = null
        return try {
            conn = openConn(URL("$baseUrl/api/v1/session/sync"), connectionFactory).apply {
                requestMethod = "POST"
                doOutput = true
                useCaches = false
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Connection", "close")
                if (!pin.isNullOrBlank()) {
                    setRequestProperty("X-Ferro-Pin", pin.trim())
                }
                setFixedLengthStreamingMode(bodyBytes.size)
            }
            conn.outputStream.use { it.write(bodyBytes) }
            if (conn.responseCode !in 200..299) {
                runCatching { conn.errorStream?.close() }
                return null
            }
            val text = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            val obj = FerroJson.parseObjectOrNull(text) ?: return null
            val pullIds = (obj["pullFileIds"] as? List<*>).orEmpty()
                .mapNotNull { it as? String }
                .filter { it.isNotBlank() }
            SessionSyncResponse(
                serverName = (obj["serverName"] as? String)?.takeIf { it.isNotBlank() } ?: "FerroDrop Peer",
                hostFiles = parseRemoteFilesList(obj["hostFiles"]),
                offerSeq = (obj["offerSeq"] as? Number)?.toLong() ?: 0L,
                offerFilesCount = (obj["offerFilesCount"] as? Number)?.toInt() ?: 0,
                pullFileIds = pullIds,
                disconnected = (obj["disconnected"] as? Boolean) ?: false
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }
}

private fun parseRemoteFilesList(raw: Any?): List<PeerRemoteFile> =
    (raw as? List<*>).orEmpty().mapNotNull { entry ->
        @Suppress("UNCHECKED_CAST")
        val obj = entry as? Map<String, Any?> ?: return@mapNotNull null
        val id = (obj["id"] as? String)?.trim().orEmpty()
        val name = (obj["name"] as? String)?.trim().orEmpty()
        if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
        val sizeBytes = (obj["size"] as? Number)?.toLong()
            ?: (obj["sizeBytes"] as? Number)?.toLong()
            ?: 0L
        val mime = (obj["mimeType"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: inferMimeType(name)
        PeerRemoteFile(
            id = id,
            name = name,
            sizeBytes = sizeBytes.coerceAtLeast(0L),
            mimeType = mime
        )
    }

/**
 * Strictly sanitizes an incoming upload filename against path traversal, NUL/control bytes,
 * URL-encoded traversal, leading dots, and FAT32/exFAT illegal characters.
 */
fun sanitizeUploadFilename(rawName: String?): String {
    if (rawName.isNullOrBlank()) return "received_file"

    val decoded = percentDecodeUtf8(rawName)
    val noControls = buildString(decoded.length) {
        for (ch in decoded) {
            if (ch != '\u0000' && ch.code >= 0x20 && ch.code != 0x7F) {
                append(ch)
            }
        }
    }.trim()

    if (noControls.isEmpty()) return "received_file"

    // Strip any UNIX or Windows directory components
    val baseSegment = noControls
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .trim()

    if (baseSegment.isEmpty() || baseSegment.all { it == '.' || it.isWhitespace() }) {
        return "received_file"
    }

    // Strip leading dots/spaces, collapse internal ".." sequences, replace reserved FAT chars
    var cleaned = baseSegment
        .trimStart('.', ' ')
        .replace(Regex("\\.{2,}"), "_")
        .replace(Regex("[<>:\"/\\\\|?*]"), "_")
        .trimEnd('.', ' ')
        .trim()

    if (cleaned.isEmpty() || cleaned == "." || cleaned == ".." || cleaned.all { it == '.' }) {
        return "received_file"
    }

    if (cleaned.length > 200) {
        val dot = cleaned.lastIndexOf('.')
        cleaned = if (dot in 1 until cleaned.length - 1) {
            val ext = cleaned.substring(dot).take(16)
            cleaned.substring(0, (200 - ext.length).coerceAtLeast(1)) + ext
        } else {
            cleaned.take(200)
        }
    }

    return cleaned
}

/**
 * Resolves filename collisions inside [directory] by appending `(1)`, `(2)`, etc.
 */
fun ensureUniqueFile(directory: File, sanitizedName: String): File {
    directory.mkdirs()
    val safeName = sanitizeUploadFilename(sanitizedName)
    var candidate = File(directory, safeName)
    if (!candidate.exists()) return candidate

    val dotIdx = safeName.lastIndexOf('.')
    val base = if (dotIdx > 0) safeName.substring(0, dotIdx) else safeName
    val ext = if (dotIdx > 0) safeName.substring(dotIdx) else ""
    var counter = 1
    while (candidate.exists()) {
        candidate = File(directory, "$base ($counter)$ext")
        counter++
    }
    return candidate
}

/**
 * Parses an HTTP `Range` header against [fileSize] per RFC 9110 §14.1.2.
 */
fun parseHttpRange(rangeHeader: String?, fileSize: Long): HttpRangeResult {
    if (rangeHeader.isNullOrBlank()) return HttpRangeResult.None
    if (fileSize <= 0L) return HttpRangeResult.Unsatisfiable

    val trimmed = rangeHeader.trim()
    if (!trimmed.startsWith("bytes=", ignoreCase = true)) {
        return HttpRangeResult.Unsatisfiable
    }

    val spec = trimmed.substring(6).trim()
    if (spec.isEmpty() || spec.contains(',')) {
        return HttpRangeResult.Unsatisfiable
    }

    val dashIdx = spec.indexOf('-')
    if (dashIdx < 0) return HttpRangeResult.Unsatisfiable

    val startPart = spec.substring(0, dashIdx).trim()
    val endPart = spec.substring(dashIdx + 1).trim()

    return when {
        startPart.isEmpty() && endPart.isEmpty() -> HttpRangeResult.Unsatisfiable
        startPart.isEmpty() -> {
            // Suffix byte range: bytes=-500
            val suffixLength = endPart.toLongOrNull() ?: return HttpRangeResult.Unsatisfiable
            if (suffixLength <= 0L) return HttpRangeResult.Unsatisfiable
            val start = (fileSize - suffixLength).coerceAtLeast(0L)
            HttpRangeResult.Satisfiable(start, fileSize - 1L)
        }
        endPart.isEmpty() -> {
            // Open-ended range: bytes=100-
            val start = startPart.toLongOrNull() ?: return HttpRangeResult.Unsatisfiable
            if (start < 0L || start >= fileSize) return HttpRangeResult.Unsatisfiable
            HttpRangeResult.Satisfiable(start, fileSize - 1L)
        }
        else -> {
            // Closed range: bytes=0-99
            val start = startPart.toLongOrNull() ?: return HttpRangeResult.Unsatisfiable
            val end = endPart.toLongOrNull() ?: return HttpRangeResult.Unsatisfiable
            if (start < 0L || end < start || start >= fileSize) return HttpRangeResult.Unsatisfiable
            HttpRangeResult.Satisfiable(start, end.coerceAtMost(fileSize - 1L))
        }
    }
}

/**
 * Validates whether an incoming request is authorized when PIN protection is enabled.
 * Accepts `?pin=`, `X-Ferro-Pin`, or `Cookie: ferro_pin=...`.
 */
fun isAuthorizedPin(
    pinEnabled: Boolean,
    expectedPin: String,
    queryPin: String? = null,
    headerPin: String? = null,
    cookieHeader: String? = null
): Boolean {
    if (!pinEnabled) return true
    if (expectedPin.isBlank()) return false

    val cookiePin = extractCookieValue(cookieHeader, FerroDropServer.PIN_COOKIE_NAME)
    val candidates = listOfNotNull(
        queryPin?.trim()?.takeIf { it.isNotEmpty() },
        headerPin?.trim()?.takeIf { it.isNotEmpty() },
        cookiePin?.trim()?.takeIf { it.isNotEmpty() }
    )
    return candidates.any { constantTimeEquals(it, expectedPin) }
}

/**
 * Pure Kotlin JSON builder for `/api/v1/manifest` (native iOS & Web client contract).
 */
fun buildManifestJson(
    deviceName: String,
    pinRequired: Boolean,
    files: List<SharedDropItem>,
    serverVersion: String = FerroDropServer.SERVER_VERSION
): String {
    val totalBytes = files.sumOf { it.sizeBytes.coerceAtLeast(0L) }
    val sb = StringBuilder(512)
    sb.append('{')
    sb.append("\"server\":\"").append(escapeJson(serverVersion)).append("\",")
    sb.append("\"protocolVersion\":1,")
    sb.append("\"deviceName\":\"").append(escapeJson(deviceName)).append("\",")
    sb.append("\"pinRequired\":").append(pinRequired).append(',')
    sb.append("\"fileCount\":").append(files.size).append(',')
    sb.append("\"totalSizeBytes\":").append(totalBytes).append(',')
    sb.append("\"uploadUrl\":\"/api/upload\",")
    sb.append("\"downloadAllUrl\":\"/download-all.zip\",")
    sb.append("\"files\":[")
    files.forEachIndexed { index, item ->
        if (index > 0) sb.append(',')
        sb.append('{')
        sb.append("\"id\":\"").append(escapeJson(item.id)).append("\",")
        sb.append("\"name\":\"").append(escapeJson(item.name)).append("\",")
        sb.append("\"size\":").append(item.sizeBytes).append(',')
        sb.append("\"mimeType\":\"").append(escapeJson(item.mimeType)).append("\",")
        sb.append("\"category\":\"").append(escapeJson(item.category)).append("\",")
        sb.append("\"downloadUrl\":\"/download/").append(escapeJson(percentEncodeSegment(item.id))).append('"')
        sb.append('}')
    }
    sb.append("]}")
    return sb.toString()
}

/**
 * Detects active IPv4 LAN / Hotspot addresses, prioritizing Wi-Fi and Hotspot interfaces
 * (`wlan`, `ap`, `swlan`, `softap`, `p2p`, `rndis`, any non-loopback site-local IPv4).
 *
 * When [preferHotspot] is `true`, hotspot/AP interfaces (`ap`, `swlan`, `softap`, `p2p`,
 * `wlan1`, `wlan2`) and hotspot gateway IPs ending with `.1` (`192.168.*.1` / site-local `.1`)
 * are promoted to priority `-1`.
 */
fun detectLanIpv4Addresses(preferHotspot: Boolean = false): List<LanInterfaceAddress> {
    val results = mutableListOf<LanInterfaceAddress>()
    val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
        .getOrDefault(emptyList())

    for (iface in interfaces) {
        val up = runCatching { iface.isUp }.getOrDefault(false)
        val loopback = runCatching { iface.isLoopback }.getOrDefault(false)
        if (!up || loopback) continue

        val nameLower = iface.name.orEmpty().lowercase(Locale.US)
        if (nameLower.startsWith("lo") ||
            nameLower.startsWith("rmnet") ||
            nameLower.startsWith("ccmni") ||
            nameLower.startsWith("pdp") ||
            nameLower.startsWith("tun") ||
            nameLower.startsWith("tap") ||
            nameLower.startsWith("ppp") ||
            nameLower.startsWith("dummy")
        ) {
            continue
        }

        val addrs = runCatching { iface.inetAddresses.toList() }.getOrDefault(emptyList())
        for (addr in addrs) {
            if (addr !is Inet4Address) continue
            if (addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isMulticastAddress) continue
            val host = addr.hostAddress ?: continue
            val siteLocal = addr.isSiteLocalAddress
            val effectivePriority = computeLanPriority(
                interfaceName = iface.name.orEmpty(),
                ipAddress = host,
                isSiteLocal = siteLocal,
                preferHotspot = preferHotspot
            )
            results.add(
                LanInterfaceAddress(
                    interfaceName = iface.name.orEmpty(),
                    ipAddress = host,
                    priority = effectivePriority,
                    isSiteLocal = siteLocal
                )
            )
        }
    }

    return prioritizeLanAddresses(results, preferHotspot)
}

/**
 * Selects the primary `http://<ip>:<port>` URL from [urls], honoring [preferHotspot] priority.
 * Pure JVM-testable helper.
 */
fun selectPrimaryUrl(
    urls: List<LanInterfaceAddress>,
    port: Int,
    preferHotspot: Boolean = false
): String {
    if (port <= 0) return ""
    val first = prioritizeLanAddresses(urls, preferHotspot).firstOrNull()?.ipAddress ?: "127.0.0.1"
    return "http://$first:$port"
}

private fun prioritizeLanAddresses(
    addresses: List<LanInterfaceAddress>,
    preferHotspot: Boolean
): List<LanInterfaceAddress> {
    if (addresses.isEmpty()) return emptyList()
    return addresses
        .map { item ->
            val recomputed = computeLanPriority(
                interfaceName = item.interfaceName,
                ipAddress = item.ipAddress,
                isSiteLocal = item.isSiteLocal,
                preferHotspot = preferHotspot
            )
            if (recomputed == item.priority) item else item.copy(priority = recomputed)
        }
        .distinctBy { it.ipAddress }
        .sortedWith(
            compareBy<LanInterfaceAddress> { it.priority }
                .thenByDescending { preferHotspot && isHotspotGatewayIpv4(it.ipAddress, it.isSiteLocal) }
                .thenBy { it.interfaceName }
        )
}

private fun computeLanPriority(
    interfaceName: String,
    ipAddress: String,
    isSiteLocal: Boolean,
    preferHotspot: Boolean,
    fallbackOtherPriority: Int = 4
): Int {
    val nameLower = interfaceName.lowercase(Locale.US)
    val isHotspotIface = isHotspotInterfaceName(nameLower)
    val isGatewayIp = isHotspotGatewayIpv4(ipAddress, isSiteLocal)
    val basePriority = when {
        preferHotspot && (isHotspotIface || isGatewayIp) -> -1
        nameLower.startsWith("wlan") -> 0
        isHotspotIface -> 1
        nameLower.startsWith("rndis") || nameLower.startsWith("usb") -> 2
        nameLower.startsWith("eth") || nameLower.startsWith("en") -> 3
        else -> fallbackOtherPriority.coerceAtLeast(4)
    }
    return if (isSiteLocal) basePriority else basePriority + 10
}

/**
 * Checks whether [interfaceName] or [ipAddress] looks like an Android SoftAP / Hotspot interface.
 * Pure JVM-testable helper shared by server discovery and service IP readiness loops.
 */
fun isHotspotCandidateAddress(
    interfaceName: String,
    ipAddress: String,
    isSiteLocal: Boolean = true
): Boolean = isHotspotInterfaceName(interfaceName.lowercase(Locale.US)) ||
    isHotspotGatewayIpv4(ipAddress, isSiteLocal)

private fun isHotspotInterfaceName(nameLower: String): Boolean {
    if (nameLower.startsWith("ap") ||
        nameLower.startsWith("swlan") ||
        nameLower.startsWith("softap") ||
        nameLower.startsWith("p2p") ||
        nameLower.startsWith("wlan_ap") ||
        nameLower.startsWith("wifi-ap") ||
        nameLower.startsWith("tether")
    ) {
        return true
    }
    if (nameLower.startsWith("wlan") && nameLower.length > 4) {
        val index = nameLower.substring(4).toIntOrNull()
        if (index != null && index >= 1) return true
    }
    return false
}

private fun isHotspotGatewayIpv4(ipAddress: String, isSiteLocal: Boolean): Boolean =
    ipAddress.endsWith(".1") && (ipAddress.startsWith("192.168.") || isSiteLocal)

fun inferMimeType(fileName: String): String {
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
    return MIME_TYPES[ext] ?: "application/octet-stream"
}

fun inferCategoryLabel(fileName: String, mimeType: String = inferMimeType(fileName)): String {
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
    return when {
        mimeType.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "raw", "dng") -> "Image"
        mimeType.startsWith("video/") || ext in setOf("mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v") -> "Video"
        mimeType.startsWith("audio/") || ext in setOf("mp3", "flac", "aac", "ogg", "opus", "wav", "m4a") -> "Audio"
        ext in setOf("apk", "apks", "xapk") -> "APK"
        ext in setOf("zip", "rar", "7z", "tar", "tgz", "gz", "bz2", "xz", "zst", "jar", "cbz") -> "Archive"
        ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "json", "xml", "csv", "log", "rtf") -> "Docs"
        else -> "File"
    }
}

private fun constantTimeEquals(a: String, b: String): Boolean =
    MessageDigest.isEqual(
        a.toByteArray(StandardCharsets.UTF_8),
        b.toByteArray(StandardCharsets.UTF_8)
    )

private fun extractCookieValue(cookieHeader: String?, targetName: String): String? {
    if (cookieHeader.isNullOrBlank()) return null
    val pairs = cookieHeader.split(';')
    for (pair in pairs) {
        val eq = pair.indexOf('=')
        if (eq <= 0) continue
        val key = pair.substring(0, eq).trim()
        if (key == targetName) {
            return pair.substring(eq + 1).trim().trim('"')
        }
    }
    return null
}

private fun parseQueryString(query: String): Map<String, String> {
    if (query.isBlank()) return emptyMap()
    val map = LinkedHashMap<String, String>()
    for (pair in query.split('&')) {
        if (pair.isEmpty()) continue
        val eq = pair.indexOf('=')
        val k = if (eq >= 0) percentDecodeUtf8(pair.substring(0, eq)) else percentDecodeUtf8(pair)
        val v = if (eq >= 0) percentDecodeUtf8(pair.substring(eq + 1)) else ""
        if (k.isNotEmpty()) map[k] = v
    }
    return map
}

internal fun percentDecodeUtf8(input: String): String {
    if (!input.contains('%')) return input
    val out = ByteArrayOutputStream(input.length)
    var i = 0
    while (i < input.length) {
        val c = input[i]
        if (c == '%' && i + 2 < input.length) {
            val hi = hexDigit(input[i + 1])
            val lo = hexDigit(input[i + 2])
            if (hi >= 0 && lo >= 0) {
                out.write((hi shl 4) or lo)
                i += 3
                continue
            }
        }
        val utf8 = c.toString().toByteArray(StandardCharsets.UTF_8)
        out.write(utf8)
        i++
    }
    return String(out.toByteArray(), StandardCharsets.UTF_8)
}

private fun hexDigit(c: Char): Int = when (c) {
    in '0'..'9' -> c - '0'
    in 'a'..'f' -> c - 'a' + 10
    in 'A'..'F' -> c - 'A' + 10
    else -> -1
}

private fun percentEncodeSegment(value: String): String {
    val bytes = value.toByteArray(StandardCharsets.UTF_8)
    val sb = StringBuilder(bytes.size)
    for (b in bytes) {
        val u = b.toInt() and 0xFF
        val ch = u.toChar()
        if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '-' || ch == '_' || ch == '.' || ch == '~') {
            sb.append(ch)
        } else {
            sb.append(String.format(Locale.US, "%%%02X", u))
        }
    }
    return sb.toString()
}

private fun percentEncodeRfc5987(value: String): String = percentEncodeSegment(value)

private fun sanitizeAsciiHeaderFilename(name: String): String =
    buildString(name.length) {
        for (ch in name) {
            if (ch.code in 0x20..0x7E && ch != '"' && ch != '\\') {
                append(ch)
            } else {
                append('_')
            }
        }
    }.ifBlank { "file" }

private fun uniqueZipEntryName(desired: String, used: MutableSet<String>): String {
    if (used.add(desired)) return desired
    val dot = desired.lastIndexOf('.')
    val base = if (dot > 0) desired.substring(0, dot) else desired
    val ext = if (dot > 0) desired.substring(dot) else ""
    var n = 1
    while (true) {
        val candidate = "$base ($n)$ext"
        if (used.add(candidate)) return candidate
        n++
    }
}

private fun extractMultipartBoundary(contentType: String): String? {
    val parts = contentType.split(';')
    for (part in parts) {
        val trimmed = part.trim()
        if (trimmed.startsWith("boundary=", ignoreCase = true)) {
            return trimmed.substring(9).trim().trim('"').ifBlank { null }
        }
    }
    return null
}

private fun extractMultipartFilename(disposition: String): String? {
    val parts = disposition.split(';')
    var fallbackName: String? = null
    for (part in parts) {
        val trimmed = part.trim()
        if (trimmed.startsWith("filename*=", ignoreCase = true)) {
            val raw = trimmed.substring(10).trim().trim('"')
            val utfPrefixIdx = raw.indexOf("''")
            val encoded = if (utfPrefixIdx >= 0) raw.substring(utfPrefixIdx + 2) else raw
            return percentDecodeUtf8(encoded)
        }
        if (trimmed.startsWith("filename=", ignoreCase = true)) {
            fallbackName = trimmed.substring(9).trim().trim('"')
        }
    }
    return fallbackName
}

private fun escapeJson(s: String): String {
    val sb = StringBuilder(s.length + 8)
    for (ch in s) {
        when (ch) {
            '"' -> sb.append("\\\"")
            '\\' -> sb.append("\\\\")
            '\b' -> sb.append("\\b")
            '\u000C' -> sb.append("\\f")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            else -> if (ch.code < 0x20) {
                sb.append(String.format(Locale.US, "\\u%04x", ch.code))
            } else {
                sb.append(ch)
            }
        }
    }
    return sb.toString()
}

private fun escapeHtml(s: String): String =
    s.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

private val MIME_TYPES = mapOf(
    "jpg" to "image/jpeg",
    "jpeg" to "image/jpeg",
    "png" to "image/png",
    "gif" to "image/gif",
    "webp" to "image/webp",
    "heic" to "image/heic",
    "heif" to "image/heif",
    "svg" to "image/svg+xml",
    "mp4" to "video/mp4",
    "m4v" to "video/x-m4v",
    "mov" to "video/quicktime",
    "mkv" to "video/x-matroska",
    "webm" to "video/webm",
    "avi" to "video/x-msvideo",
    "3gp" to "video/3gpp",
    "mp3" to "audio/mpeg",
    "m4a" to "audio/mp4",
    "aac" to "audio/aac",
    "wav" to "audio/wav",
    "flac" to "audio/flac",
    "ogg" to "audio/ogg",
    "opus" to "audio/opus",
    "pdf" to "application/pdf",
    "txt" to "text/plain; charset=utf-8",
    "md" to "text/markdown; charset=utf-8",
    "csv" to "text/csv; charset=utf-8",
    "json" to "application/json; charset=utf-8",
    "xml" to "application/xml; charset=utf-8",
    "html" to "text/html; charset=utf-8",
    "zip" to "application/zip",
    "7z" to "application/x-7z-compressed",
    "rar" to "application/vnd.rar",
    "tar" to "application/x-tar",
    "gz" to "application/gzip",
    "apk" to "application/vnd.android.package-archive",
    "doc" to "application/msword",
    "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "xls" to "application/vnd.ms-excel",
    "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "ppt" to "application/vnd.ms-powerpoint",
    "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation"
)

private fun renderPinGateHtml(deviceName: String): String {
    val safeDevice = escapeHtml(deviceName)
    return """<!DOCTYPE html>
<html lang="id">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover" />
<title>FerroDrop • Masukkan PIN</title>
<style>
  :root{--bg:#0b0e17;--card:rgba(255,255,255,.08);--border:rgba(255,255,255,.16);--orange:#ff6b35;--blue:#38bdf8;--text:#f8fafc;--muted:#94a3b8}
  *{box-sizing:border-box}
  body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;padding:24px;background:radial-gradient(circle at 15% 15%,rgba(255,107,53,.24),transparent 45%),radial-gradient(circle at 85% 82%,rgba(56,189,248,.22),transparent 48%),var(--bg);color:var(--text);font-family:-apple-system,BlinkMacSystemFont,"SF Pro Display","Segoe UI",Roboto,sans-serif}
  .card{width:100%;max-width:380px;background:var(--card);backdrop-filter:blur(20px);-webkit-backdrop-filter:blur(20px);border:1px solid var(--border);border-radius:24px;padding:28px 24px;box-shadow:0 24px 60px rgba(0,0,0,.45);text-align:center}
  .pill{display:inline-flex;align-items:center;gap:6px;padding:5px 12px;border-radius:999px;background:rgba(255,107,53,.16);border:1px solid rgba(255,107,53,.4);color:#ffd8ca;font-size:12px;font-weight:600;margin-bottom:14px}
  h1{margin:0 0 6px;font-size:22px;font-weight:700}
  p{margin:0 0 22px;color:var(--muted);font-size:14px;line-height:1.45}
  input{width:100%;padding:14px 16px;border-radius:14px;border:1px solid var(--border);background:rgba(15,23,42,.7);color:var(--text);font-size:26px;font-weight:700;letter-spacing:10px;text-align:center;outline:none}
  input:focus{border-color:var(--orange)}
  button{margin-top:16px;width:100%;padding:14px;border:0;border-radius:14px;background:linear-gradient(135deg,var(--orange),#ff8555);color:#fff;font-size:15px;font-weight:700;cursor:pointer}
  .err{margin-top:12px;min-height:20px;color:#fca5a5;font-size:13px}
</style>
</head>
<body>
  <form class="card" id="pinForm">
    <div class="pill">FerroDrop • Terkunci PIN</div>
    <h1>$safeDevice</h1>
    <p>Masukkan 4 digit PIN yang tampil di layar Android untuk mengakses dan mengirim file.</p>
    <input id="pinInput" type="password" inputmode="numeric" pattern="[0-9]*" maxlength="4" autocomplete="one-time-code" placeholder="••••" autofocus required />
    <button type="submit" id="unlockBtn">Buka Akses</button>
    <div class="err" id="errMsg"></div>
  </form>
  <script>
    const form = document.getElementById('pinForm');
    const pinInput = document.getElementById('pinInput');
    const errMsg = document.getElementById('errMsg');
    form.addEventListener('submit', async (e) => {
      e.preventDefault();
      errMsg.textContent = '';
      const pin = pinInput.value.trim();
      if (!pin) return;
      try {
        const res = await fetch('/api/auth', { method: 'POST', headers: { 'X-Ferro-Pin': pin } });
        if (res.ok) {
          try { sessionStorage.setItem('ferro_pin', pin); } catch (_) {}
          window.location.replace('/?pin=' + encodeURIComponent(pin));
        } else {
          errMsg.textContent = 'PIN tidak cocok. Periksa kembali angka di perangkat Android.';
          pinInput.select();
        }
      } catch (err) {
        errMsg.textContent = 'Gagal terhubung ke perangkat Android.';
      }
    });
  </script>
</body>
</html>"""
}

private fun renderDashboardHtml(
    deviceName: String,
    pinEnabled: Boolean,
    initialFiles: List<SharedDropItem>
): String {
    val safeDevice = escapeHtml(deviceName)
    val manifestBootstrap = buildManifestJson(deviceName, pinEnabled, initialFiles)
        .replace("</", "<\\/")
    return """<!DOCTYPE html>
<html lang="id">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover" />
<title>FerroDrop • $safeDevice</title>
<style>
  :root{--bg:#0b0e17;--card:rgba(255,255,255,.08);--card2:rgba(255,255,255,.05);--border:rgba(255,255,255,.15);--orange:#ff6b35;--blue:#38bdf8;--emerald:#10b981;--text:#f8fafc;--muted:#94a3b8}
  *{box-sizing:border-box}
  body{margin:0;min-height:100vh;padding:20px 16px 48px;background:radial-gradient(circle at 12% 10%,rgba(255,107,53,.24),transparent 42%),radial-gradient(circle at 88% 76%,rgba(56,189,248,.22),transparent 46%),var(--bg);color:var(--text);font-family:-apple-system,BlinkMacSystemFont,"SF Pro Display","Segoe UI",Roboto,sans-serif}
  .wrap{max-width:760px;margin:0 auto;display:grid;gap:16px}
  .hero,.panel{background:var(--card);backdrop-filter:blur(18px);-webkit-backdrop-filter:blur(18px);border:1px solid var(--border);border-radius:22px;padding:20px}
  .hero-top{display:flex;flex-wrap:wrap;justify-content:space-between;align-items:center;gap:12px}
  .brand{display:flex;align-items:center;gap:12px}
  .logo{width:42px;height:42px;border-radius:13px;background:linear-gradient(135deg,var(--orange),#ff8f5c);display:grid;place-items:center;font-weight:800;font-size:18px;box-shadow:0 8px 20px rgba(255,107,53,.35)}
  .title{font-size:19px;font-weight:700;margin:0}
  .sub{font-size:13px;color:var(--muted);margin:2px 0 0}
  .status{display:inline-flex;align-items:center;gap:7px;padding:6px 12px;border-radius:999px;background:rgba(16,185,129,.14);border:1px solid rgba(16,185,129,.35);color:#a7f3d0;font-size:12px;font-weight:600}
  .dot{width:8px;height:8px;border-radius:50%;background:var(--emerald)}
  .panel-head{display:flex;flex-wrap:wrap;justify-content:space-between;align-items:center;gap:10px;margin-bottom:14px}
  .panel-title{margin:0;font-size:16px;font-weight:700}
  .actions{display:flex;gap:8px;flex-wrap:wrap}
  .btn{display:inline-flex;align-items:center;justify-content:center;gap:7px;padding:10px 15px;border-radius:12px;border:1px solid var(--border);background:var(--card2);color:var(--text);font-size:13px;font-weight:600;text-decoration:none;cursor:pointer}
  .btn-primary{background:linear-gradient(135deg,var(--orange),#ff8352);border-color:transparent;color:#fff}
  .btn-blue{background:rgba(56,189,248,.18);border-color:rgba(56,189,248,.4);color:#e0f2fe}
  .list{display:grid;gap:10px}
  .item{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:12px 14px;border-radius:16px;background:var(--card2);border:1px solid rgba(255,255,255,.09)}
  .item-meta{min-width:0;flex:1}
  .item-name{font-size:14px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
  .item-sub{display:flex;align-items:center;gap:8px;margin-top:4px;font-size:12px;color:var(--muted)}
  .cat{padding:2px 8px;border-radius:999px;background:rgba(56,189,248,.16);color:#bae6fd;font-size:11px;font-weight:600}
  .empty{padding:22px;border-radius:16px;border:1px dashed var(--border);text-align:center;color:var(--muted);font-size:13px}
  .dropzone{border:2px dashed rgba(56,189,248,.45);background:rgba(56,189,248,.06);border-radius:18px;padding:24px 16px;text-align:center;transition:.18s ease}
  .dropzone.drag{border-color:var(--orange);background:rgba(255,107,53,.12)}
  .dropzone p{margin:8px 0 14px;color:var(--muted);font-size:13px;line-height:1.45}
  .queue{margin-top:14px;display:grid;gap:9px}
  .qrow{padding:11px 13px;border-radius:14px;background:rgba(15,23,42,.55);border:1px solid rgba(255,255,255,.08)}
  .qtop{display:flex;justify-content:space-between;gap:10px;font-size:13px;font-weight:600}
  .bar{height:7px;border-radius:999px;background:rgba(255,255,255,.1);overflow:hidden;margin-top:8px}
  .bar>div{height:100%;width:0%;background:linear-gradient(90deg,var(--orange),var(--blue));transition:width .1s linear}
  .qstat{margin-top:5px;font-size:11px;color:var(--muted)}
</style>
</head>
<body>
<div class="wrap">
  <section class="hero">
    <div class="hero-top">
      <div class="brand">
        <div class="logo">F</div>
        <div>
          <h1 class="title">FerroDrop • $safeDevice</h1>
          <p class="sub">Offline Wi-Fi LAN • iPhone Safari, Android, Windows, Mac &amp; Linux</p>
        </div>
      </div>
      <div class="status"><span class="dot"></span>Terhubung Lokal</div>
    </div>
  </section>

  <section class="panel">
    <div class="panel-head">
      <h2 class="panel-title">Kirim dari Android (<span id="fileCount">0</span>)</h2>
      <div class="actions">
        <button class="btn" type="button" id="refreshBtn">Muat Ulang</button>
        <a class="btn btn-primary" id="zipBtn" href="/download-all.zip">Download All (.zip)</a>
      </div>
    </div>
    <div class="list" id="sharedList"></div>
  </section>

  <section class="panel">
    <div class="panel-head">
      <h2 class="panel-title">Terima ke Android</h2>
      <span class="sub">Disimpan ke Downloads/FerroFiles Drop</span>
    </div>
    <div class="dropzone" id="dropzone">
      <strong>Pilih Foto, Video, atau Dokumen</strong>
      <p>Di iPhone/iPad ketuk tombol di bawah untuk memilih dari Photo Library atau Files. Di PC/Mac dapat langsung Drag &amp; Drop.</p>
      <input type="file" id="filePicker" multiple hidden />
      <button type="button" class="btn btn-blue" id="pickBtn">Pilih File untuk Dikirim</button>
    </div>
    <div class="queue" id="uploadQueue"></div>
  </section>
</div>

<script>
const BOOTSTRAP = $manifestBootstrap;
const sharedList = document.getElementById('sharedList');
const fileCount = document.getElementById('fileCount');
const zipBtn = document.getElementById('zipBtn');
const refreshBtn = document.getElementById('refreshBtn');
const dropzone = document.getElementById('dropzone');
const filePicker = document.getElementById('filePicker');
const pickBtn = document.getElementById('pickBtn');
const uploadQueue = document.getElementById('uploadQueue');

const urlParams = new URLSearchParams(window.location.search);
const urlPin = urlParams.get('pin');
if (urlPin) { try { sessionStorage.setItem('ferro_pin', urlPin); } catch (_) {} }
function activePin() {
  try { return urlPin || sessionStorage.getItem('ferro_pin') || ''; } catch (_) { return urlPin || ''; }
}
function fmtBytes(n) {
  if (!n || n <= 0) return '0 B';
  const u = ['B','KB','MB','GB','TB'];
  const i = Math.min(Math.floor(Math.log(n) / Math.log(1024)), u.length - 1);
  return (i === 0 ? n : (n / Math.pow(1024, i)).toFixed(1)) + ' ' + u[i];
}
function esc(s) {
  return String(s).replace(/[&<>"']/g, m => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[m]));
}
function renderFiles(files) {
  fileCount.textContent = files.length;
  zipBtn.style.display = files.length > 0 ? 'inline-flex' : 'none';
  if (!files.length) {
    sharedList.innerHTML = '<div class="empty">Belum ada file yang dibagikan dari Android. Anda tetap bisa langsung mengirim file ke Android di bawah.</div>';
    return;
  }
  const pin = activePin();
  const suffix = pin ? ('?pin=' + encodeURIComponent(pin)) : '';
  zipBtn.href = '/download-all.zip' + suffix;
  sharedList.innerHTML = files.map(f =>
    '<div class="item">' +
      '<div class="item-meta">' +
        '<div class="item-name">' + esc(f.name) + '</div>' +
        '<div class="item-sub"><span class="cat">' + esc(f.category || 'File') + '</span><span>' + fmtBytes(f.size) + '</span></div>' +
      '</div>' +
      '<a class="btn btn-primary" href="' + esc(f.downloadUrl + suffix) + '">Download</a>' +
    '</div>'
  ).join('');
}
async function refreshManifest() {
  const headers = {};
  const pin = activePin();
  if (pin) headers['X-Ferro-Pin'] = pin;
  const res = await fetch('/api/v1/manifest', { headers });
  if (res.status === 401) { window.location.reload(); return; }
  if (res.ok) {
    const data = await res.json();
    renderFiles(data.files || []);
  }
}
function uploadOne(file) {
  const row = document.createElement('div');
  row.className = 'qrow';
  row.innerHTML = '<div class="qtop"><span>' + esc(file.name) + '</span><span class="pct">0%</span></div>' +
    '<div class="bar"><div class="fill"></div></div>' +
    '<div class="qstat">Menunggu... (' + fmtBytes(file.size) + ')</div>';
  uploadQueue.prepend(row);
  const pct = row.querySelector('.pct');
  const fill = row.querySelector('.fill');
  const stat = row.querySelector('.qstat');

  return new Promise((resolve) => {
    const xhr = new XMLHttpRequest();
    xhr.open('POST', '/api/upload', true);
    xhr.setRequestHeader('X-File-Name', encodeURIComponent(file.name));
    xhr.setRequestHeader('Content-Type', file.type || 'application/octet-stream');
    const pin = activePin();
    if (pin) xhr.setRequestHeader('X-Ferro-Pin', pin);

    xhr.upload.onprogress = (ev) => {
      if (ev.lengthComputable && ev.total > 0) {
        const p = Math.min(100, Math.round((ev.loaded / ev.total) * 100));
        pct.textContent = p + '%';
        fill.style.width = p + '%';
        stat.textContent = fmtBytes(ev.loaded) + ' / ' + fmtBytes(ev.total);
      }
    };
    xhr.onload = () => {
      if (xhr.status >= 200 && xhr.status < 300) {
        pct.textContent = 'Selesai';
        fill.style.width = '100%';
        stat.textContent = 'Tersimpan di Android (' + fmtBytes(file.size) + ')';
      } else if (xhr.status === 401) {
        pct.textContent = '401';
        stat.textContent = 'PIN kedaluwarsa atau salah. Muat ulang halaman.';
      } else {
        pct.textContent = 'Gagal';
        stat.textContent = 'Server menolak unggahan (' + xhr.status + ')';
      }
      resolve();
    };
    xhr.onerror = () => {
      pct.textContent = 'Error';
      stat.textContent = 'Koneksi terputus saat mengunggah';
      resolve();
    };
    xhr.send(file);
  });
}
async function enqueueFiles(fileList) {
  for (const file of Array.from(fileList || [])) {
    await uploadOne(file);
  }
}
pickBtn.addEventListener('click', () => filePicker.click());
filePicker.addEventListener('change', () => {
  enqueueFiles(filePicker.files);
  filePicker.value = '';
});
dropzone.addEventListener('dragover', (e) => { e.preventDefault(); dropzone.classList.add('drag'); });
dropzone.addEventListener('dragleave', () => dropzone.classList.remove('drag'));
dropzone.addEventListener('drop', (e) => {
  e.preventDefault();
  dropzone.classList.remove('drag');
  if (e.dataTransfer && e.dataTransfer.files) enqueueFiles(e.dataTransfer.files);
});
refreshBtn.addEventListener('click', () => refreshManifest());
renderFiles(BOOTSTRAP.files || []);
</script>
</body>
</html>"""
}

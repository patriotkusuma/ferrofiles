package com.ferrofiles.app.share

import android.content.Context
import com.ferrofiles.app.remote.RemoteConfigStore
import com.ferrofiles.app.remote.RemoteProtocol
import com.ferrofiles.app.remote.RemoteServerConfig
import com.ferrofiles.app.remote.SftpClient
import com.ferrofiles.app.remote.WebDavClient
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.SftpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.Properties
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class CloudDropUploadedFile(
    val name: String,
    val localPath: String,
    val remotePath: String,
    val sizeBytes: Long,
    val webDavUrl: String? = null
)

data class CloudDropSummary(
    val serverId: String,
    val serverName: String,
    val protocol: RemoteProtocol,
    val remoteFolderPath: String,
    val remoteFolderUrl: String?,
    val uploadedCount: Int,
    val totalBytes: Long,
    val uploadedFiles: List<CloudDropUploadedFile>
)

/**
 * Async Cloud/SFTP/WebDAV Drop uploader used when the receiver is offline.
 * Reuses saved [RemoteConfigStore] profiles along with [SftpClient.uploadStream]
 * and [WebDavClient.uploadStream].
 */
object FerroDropCloudDrop {

    private const val STREAM_BUFFER_BYTES = 64 * 1024
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000

    fun supportsProtocol(protocol: RemoteProtocol): Boolean =
        protocol == RemoteProtocol.SFTP || protocol == RemoteProtocol.WEBDAV

    fun loadSupportedServers(context: Context): List<RemoteServerConfig> =
        RemoteConfigStore.loadAll(context).filter { supportsProtocol(it.protocol) }

    suspend fun uploadQueueToRemote(
        config: RemoteServerConfig,
        items: List<SharedDropItem>,
        onProgress: (done: Int, total: Int, currentName: String) -> Unit = { _, _, _ -> }
    ): Result<CloudDropSummary> = withContext(Dispatchers.IO) {
        try {
            require(supportsProtocol(config.protocol)) {
                "Protokol ${config.protocol.label} belum mendukung upload langsung; gunakan SFTP atau WebDAV."
            }
            require(items.isNotEmpty()) {
                "Antrean file untuk diunggah kosong."
            }

            val verifiedPairs = items.map { item ->
                val localFile = File(item.path)
                require(localFile.exists() && localFile.isFile && localFile.canRead()) {
                    "File tidak dapat dibaca: ${item.name}"
                }
                item to localFile
            }

            val folderName = buildCloudDropFolderName()
            val normalizedBase = normalizeRemoteBasePath(
                rawBasePath = config.basePath,
                ensureLeadingSlash = config.protocol == RemoteProtocol.WEBDAV
            )
            val desiredFolderPath = buildCloudDropFolderPath(normalizedBase, folderName)

            val target = when (config.protocol) {
                RemoteProtocol.SFTP -> {
                    val createdFolder = ensureSftpDropFolder(
                        config = config,
                        desiredFolderPath = desiredFolderPath,
                        normalizedBase = normalizedBase,
                        folderName = folderName
                    )
                    PreparedDropTarget(
                        folderPath = createdFolder,
                        fileNamePrefix = ""
                    )
                }

                RemoteProtocol.WEBDAV -> {
                    prepareWebDavDropTarget(
                        config = config,
                        desiredFolderPath = desiredFolderPath,
                        normalizedBase = normalizedBase,
                        folderName = folderName
                    )
                }

                else -> error("Unsupported protocol ${config.protocol}")
            }

            val total = verifiedPairs.size
            val usedNames = LinkedHashSet<String>(total)
            val uploaded = ArrayList<CloudDropUploadedFile>(total)
            var totalBytes = 0L

            verifiedPairs.forEachIndexed { index, (item, localFile) ->
                currentCoroutineContext().ensureActive()
                val safeName = deduplicateCloudFileName(item.name, usedNames)
                onProgress(index, total, safeName)

                val remoteFileName = if (target.fileNamePrefix.isEmpty()) {
                    safeName
                } else {
                    "${target.fileNamePrefix}$safeName"
                }
                val remotePath = joinRemotePath(target.folderPath, remoteRemoteLeaf(remoteFileName))

                val uploadResult = localFile.inputStream().buffered(STREAM_BUFFER_BYTES).use { stream ->
                    when (config.protocol) {
                        RemoteProtocol.SFTP -> SftpClient.uploadStream(config, remotePath, stream)
                        RemoteProtocol.WEBDAV -> WebDavClient.uploadStream(
                            config = config,
                            remoteDestPath = encodeWebDavPath(remotePath),
                            inputStream = stream
                        )
                        else -> Result.failure(IllegalStateException("Unsupported protocol"))
                    }
                }
                uploadResult.getOrThrow()

                val fileLength = localFile.length().coerceAtLeast(item.sizeBytes)
                totalBytes += fileLength
                val clickableUrl = buildWebDavFileUrl(config, remotePath)

                uploaded.add(
                    CloudDropUploadedFile(
                        name = safeName,
                        localPath = localFile.absolutePath,
                        remotePath = remotePath,
                        sizeBytes = fileLength,
                        webDavUrl = clickableUrl
                    )
                )
                onProgress(index + 1, total, safeName)
            }

            val folderUrl = if (config.protocol == RemoteProtocol.WEBDAV) {
                val baseFolderUrl = buildWebDavFileUrl(config, target.folderPath)
                if (baseFolderUrl != null && target.fileNamePrefix.isEmpty() && !baseFolderUrl.endsWith("/")) {
                    "$baseFolderUrl/"
                } else {
                    baseFolderUrl
                }
            } else {
                null
            }

            Result.success(
                CloudDropSummary(
                    serverId = config.id,
                    serverName = config.name.ifBlank { config.protocol.label },
                    protocol = config.protocol,
                    remoteFolderPath = target.folderPath,
                    remoteFolderUrl = folderUrl,
                    uploadedCount = uploaded.size,
                    totalBytes = totalBytes,
                    uploadedFiles = uploaded
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun remoteRemoteLeaf(name: String): String = name.trimStart('/')

    private data class PreparedDropTarget(
        val folderPath: String,
        val fileNamePrefix: String
    )

    private fun ensureSftpDropFolder(
        config: RemoteServerConfig,
        desiredFolderPath: String,
        normalizedBase: String,
        folderName: String
    ): String {
        val (host, port) = sanitizeTunnelHostAndPort(config.hostOrEndpoint, config.port)
        val jsch = JSch()
        val secretTrimmed = config.secret.trim()
        val isPemKey = secretTrimmed.startsWith("-----BEGIN ")
        if (isPemKey) {
            jsch.addIdentity(
                "ferrofiles_cloud_key",
                secretTrimmed.toByteArray(StandardCharsets.UTF_8),
                null,
                null
            )
        }

        val session = jsch.getSession(config.username.trim(), host, port).apply {
            if (!isPemKey && config.secret.isNotEmpty()) {
                setPassword(config.secret)
            }
            setConfig(
                Properties().apply {
                    put("StrictHostKeyChecking", "no")
                }
            )
        }
        session.connect(CONNECT_TIMEOUT_MS)
        try {
            val channel = session.openChannel("sftp") as ChannelSftp
            channel.connect(CONNECT_TIMEOUT_MS)
            try {
                return try {
                    mkdirsSftp(channel, desiredFolderPath)
                    desiredFolderPath
                } catch (e: SftpException) {
                    // Fallback if basePath was default "/" on a non-chrooted SSH server
                    if (e.id == ChannelSftp.SSH_FX_PERMISSION_DENIED && normalizedBase == "/") {
                        val home = runCatching { channel.pwd() }.getOrNull()?.trimEnd('/')
                        if (!home.isNullOrBlank() && home != "/") {
                            val homeTarget = joinRemotePath(home, folderName)
                            mkdirsSftp(channel, homeTarget)
                            homeTarget
                        } else {
                            throw e
                        }
                    } else {
                        throw e
                    }
                }
            } finally {
                channel.disconnect()
            }
        } finally {
            session.disconnect()
        }
    }

    private fun mkdirsSftp(channel: ChannelSftp, remoteDirPath: String) {
        val isAbsolute = remoteDirPath.startsWith("/")
        val segments = remoteDirPath.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.isEmpty()) return

        var current = if (isAbsolute) "" else "."
        for (segment in segments) {
            current = when (current) {
                "" -> "/$segment"
                "." -> segment
                else -> "$current/$segment"
            }
            val attrs = runCatching { channel.stat(current) }.getOrNull()
            if (attrs == null) {
                try {
                    channel.mkdir(current)
                } catch (mkdirEx: SftpException) {
                    val verify = runCatching { channel.stat(current) }.getOrNull()
                    if (verify == null || !verify.isDir) {
                        throw mkdirEx
                    }
                }
            } else check(attrs.isDir) {
                "Path remote bukan direktori: $current"
            }
        }
    }

    private fun prepareWebDavDropTarget(
        config: RemoteServerConfig,
        desiredFolderPath: String,
        normalizedBase: String,
        folderName: String
    ): PreparedDropTarget {
        val authHeader = buildWebDavBasicAuthHeader(config)
        val segments = desiredFolderPath.split('/').filter { it.isNotEmpty() }
        var partial = ""
        for (i in 0 until (segments.size - 1)) {
            partial = "$partial/${segments[i]}"
            executeWebDavMkcol(config, partial, authHeader)
        }

        val mkcolCode = executeWebDavMkcol(config, desiredFolderPath, authHeader)
        if (mkcolCode in 200..299) {
            return PreparedDropTarget(folderPath = desiredFolderPath, fileNamePrefix = "")
        }
        if (mkcolCode == 405 && probeWebDavCollectionExists(config, desiredFolderPath, authHeader)) {
            return PreparedDropTarget(folderPath = desiredFolderPath, fileNamePrefix = "")
        }

        // Server disallowed MKCOL (e.g. 403/501/405 without collection): fall back to clean filename prefix
        return PreparedDropTarget(
            folderPath = normalizedBase,
            fileNamePrefix = "${folderName}_"
        )
    }

    private fun executeWebDavMkcol(
        config: RemoteServerConfig,
        remoteDirPath: String,
        authHeader: String?
    ): Int {
        val urlStr = buildWebDavFileUrl(config, remoteDirPath) ?: return -1
        return executeWebDavCustomMethod(
            method = "MKCOL",
            urlStr = urlStr,
            authHeader = authHeader,
            extraHeaders = emptyMap(),
            bodyBytes = null
        )
    }

    private fun probeWebDavCollectionExists(
        config: RemoteServerConfig,
        remoteDirPath: String,
        authHeader: String?
    ): Boolean {
        val urlStr = buildWebDavFileUrl(config, remoteDirPath) ?: return false
        val propfindBody = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:resourcetype/></d:propfind>"""
            .toByteArray(StandardCharsets.UTF_8)
        return runCatching {
            val code = executeWebDavCustomMethod(
                method = "PROPFIND",
                urlStr = urlStr,
                authHeader = authHeader,
                extraHeaders = mapOf(
                    "Depth" to "0",
                    "Content-Type" to "application/xml; charset=utf-8"
                ),
                bodyBytes = propfindBody
            )
            code in 200..299
        }.getOrDefault(false)
    }

    private fun executeWebDavCustomMethod(
        method: String,
        urlStr: String,
        authHeader: String?,
        extraHeaders: Map<String, String>,
        bodyBytes: ByteArray?
    ): Int {
        val url = URL(urlStr)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            authHeader?.let { setRequestProperty("Authorization", it) }
            extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            conn.requestMethod = method
            if (bodyBytes != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(bodyBytes) }
            }
            conn.responseCode
        } catch (_: ProtocolException) {
            // Desktop JDK (and some Android HttpURLConnection builds) reject WebDAV verbs like MKCOL/PROPFIND
            executeRawHttpMethod(
                method = method,
                url = url,
                authHeader = authHeader,
                extraHeaders = extraHeaders,
                bodyBytes = bodyBytes
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun executeRawHttpMethod(
        method: String,
        url: URL,
        authHeader: String?,
        extraHeaders: Map<String, String>,
        bodyBytes: ByteArray?
    ): Int {
        val isHttps = url.protocol.equals("https", ignoreCase = true)
        val host = url.host
        val port = if (url.port > 0) url.port else if (isHttps) 443 else 80
        val path = buildString {
            append(url.path.ifEmpty { "/" })
            if (!url.query.isNullOrEmpty()) {
                append('?').append(url.query)
            }
        }
        val formattedHost = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        val hostHeader = if (url.port > 0) "$formattedHost:${url.port}" else formattedHost

        val plainSocket = Socket()
        plainSocket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        val socket: Socket = if (isHttps) {
            val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(plainSocket, host, port, true) as SSLSocket
            ssl.sslParameters = ssl.sslParameters.apply {
                endpointIdentificationAlgorithm = "HTTPS"
            }
            ssl.startHandshake()
            ssl
        } else {
            plainSocket
        }

        return socket.use { s ->
            s.soTimeout = READ_TIMEOUT_MS
            val requestHeader = buildString {
                append("$method $path HTTP/1.1\r\n")
                append("Host: $hostHeader\r\n")
                authHeader?.let { append("Authorization: $it\r\n") }
                extraHeaders.forEach { (k, v) -> append("$k: $v\r\n") }
                if (bodyBytes != null) {
                    append("Content-Length: ${bodyBytes.size}\r\n")
                }
                append("Connection: close\r\n\r\n")
            }.toByteArray(StandardCharsets.ISO_8859_1)

            val out = s.getOutputStream()
            out.write(requestHeader)
            if (bodyBytes != null) {
                out.write(bodyBytes)
            }
            out.flush()

            val input = BufferedInputStream(s.getInputStream())
            val statusLine = readAsciiLine(input) ?: return -1
            val parts = statusLine.split(' ')
            parts.getOrNull(1)?.toIntOrNull() ?: -1
        }
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val sb = StringBuilder(64)
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
        }
    }

    private fun buildWebDavBasicAuthHeader(config: RemoteServerConfig): String? {
        if (config.username.isBlank() && config.secret.isBlank()) return null
        val creds = "${config.username}:${config.secret}".toByteArray(StandardCharsets.UTF_8)
        return "Basic ${Base64.getEncoder().encodeToString(creds)}"
    }
}

fun buildCloudDropFolderName(epochMs: Long = System.currentTimeMillis()): String {
    val formatter = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
    return "FerroFilesDrop_${formatter.format(Date(epochMs))}"
}

fun normalizeRemoteBasePath(
    rawBasePath: String,
    ensureLeadingSlash: Boolean = true
): String {
    val cleaned = rawBasePath.trim().replace('\\', '/').trimEnd('/')
    if (cleaned.isEmpty() || cleaned == "/") return "/"
    return if (ensureLeadingSlash && !cleaned.startsWith("/")) "/$cleaned" else cleaned
}

fun joinRemotePath(parentPath: String, childSegment: String): String {
    val child = childSegment.trim().trim('/')
    val parent = parentPath.trim().replace('\\', '/')
    if (parent.isEmpty() || parent == "/") {
        return if (child.isEmpty()) "/" else "/$child"
    }
    val cleanParent = parent.trimEnd('/')
    return if (child.isEmpty()) cleanParent else "$cleanParent/$child"
}

fun buildCloudDropFolderPath(
    basePath: String,
    folderName: String = buildCloudDropFolderName()
): String = joinRemotePath(normalizeRemoteBasePath(basePath, ensureLeadingSlash = false), folderName)

fun deduplicateCloudFileName(
    rawName: String,
    usedNames: MutableSet<String>
): String {
    val safeName = sanitizeUploadFilename(rawName)
    if (usedNames.add(safeName)) return safeName
    val dotIdx = safeName.lastIndexOf('.')
    val base = if (dotIdx > 0) safeName.substring(0, dotIdx) else safeName
    val ext = if (dotIdx > 0) safeName.substring(dotIdx) else ""
    var n = 1
    while (true) {
        val candidate = "$base ($n)$ext"
        if (usedNames.add(candidate)) return candidate
        n++
    }
}

fun encodeWebDavPath(remotePath: String): String {
    val normalized = if (remotePath.startsWith("/")) remotePath else "/$remotePath"
    val segments = normalized.split('/')
    return segments.joinToString("/") { seg ->
        if (seg.isEmpty()) "" else encodeUriSegment(seg)
    }.ifEmpty { "/" }
}

fun buildWebDavFileUrl(
    config: RemoteServerConfig,
    remotePath: String
): String? {
    if (config.protocol != RemoteProtocol.WEBDAV) return null
    val base = config.hostOrEndpoint.trim().trimEnd('/')
    if (base.isEmpty()) return null
    return "$base${encodeWebDavPath(remotePath)}"
}

private fun encodeUriSegment(value: String): String {
    val bytes = value.toByteArray(StandardCharsets.UTF_8)
    val sb = StringBuilder(bytes.size)
    for (b in bytes) {
        val u = b.toInt() and 0xFF
        val ch = u.toChar()
        if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' ||
            ch == '-' || ch == '_' || ch == '.' || ch == '~'
        ) {
            sb.append(ch)
        } else {
            sb.append(String.format(Locale.US, "%%%02X", u))
        }
    }
    return sb.toString()
}

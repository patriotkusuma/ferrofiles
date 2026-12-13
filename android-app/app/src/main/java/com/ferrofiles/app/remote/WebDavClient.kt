package com.ferrofiles.app.remote

import android.util.Base64
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

object WebDavClient {

    private fun buildAuthHeader(config: RemoteServerConfig): String? {
        if (config.username.isBlank() && config.secret.isBlank()) return null
        val creds = "${config.username}:${config.secret}".toByteArray(Charsets.UTF_8)
        return "Basic ${Base64.encodeToString(creds, Base64.NO_WRAP)}"
    }

    private fun resolveUrl(config: RemoteServerConfig, remotePath: String): String {
        val base = config.hostOrEndpoint.trimEnd('/')
        val cleanPath = if (remotePath.startsWith("/")) remotePath else "/$remotePath"
        return "$base$cleanPath"
    }

    suspend fun listDirectory(config: RemoteServerConfig, remotePath: String): Result<List<RemoteFileEntry>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val targetUrl = resolveUrl(config, remotePath)
                val basePrefix = runCatching { URL(config.hostOrEndpoint).path.trimEnd('/') }.getOrDefault("")
                val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "PROPFIND"
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    setRequestProperty("Depth", "1")
                    setRequestProperty("Content-Type", "application/xml; charset=utf-8")
                    buildAuthHeader(config)?.let { setRequestProperty("Authorization", it) }
                    doOutput = true
                }
                try {
                    conn.outputStream.use { out ->
                        out.write(
                            """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:allprop/></d:propfind>"""
                                .toByteArray(Charsets.UTF_8)
                        )
                    }
                    val code = conn.responseCode
                    check(code in 200..299) { "WebDAV PROPFIND HTTP $code" }
                    val entries = conn.inputStream.use { parsePropfind(it, remotePath, basePrefix) }
                    entries.sortedWith(compareBy<RemoteFileEntry> { !it.isDirectory }.thenBy { it.name.lowercase() })
                } finally {
                    conn.disconnect()
                }
            }
        }

    suspend fun downloadFile(
        config: RemoteServerConfig,
        remotePath: String,
        localDestFile: File
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(resolveUrl(config, remotePath)).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 30_000
                buildAuthHeader(config)?.let { setRequestProperty("Authorization", it) }
            }
            try {
                check(conn.responseCode in 200..299) { "WebDAV GET HTTP ${conn.responseCode}" }
                localDestFile.parentFile?.mkdirs()
                conn.inputStream.use { input ->
                    localDestFile.outputStream().buffered().use { out ->
                        input.copyTo(out)
                    }
                }
                localDestFile
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun uploadStream(
        config: RemoteServerConfig,
        remoteDestPath: String,
        inputStream: InputStream
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            inputStream.use { input ->
                val conn = (URL(resolveUrl(config, remoteDestPath)).openConnection() as HttpURLConnection).apply {
                    requestMethod = "PUT"
                    connectTimeout = 10_000
                    readTimeout = 30_000
                    doOutput = true
                    buildAuthHeader(config)?.let { setRequestProperty("Authorization", it) }
                }
                try {
                    conn.outputStream.buffered().use { out ->
                        input.copyTo(out)
                    }
                    check(conn.responseCode in 200..299) { "WebDAV PUT HTTP ${conn.responseCode}" }
                } finally {
                    conn.disconnect()
                }
            }
        }
    }

    private fun parsePropfind(
        input: InputStream,
        requestedPath: String,
        basePrefix: String
    ): List<RemoteFileEntry> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(input, "UTF-8")

        val results = mutableListOf<RemoteFileEntry>()
        var inResponse = false
        var href = ""
        var isDir = false
        var contentLength = 0L

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.lowercase()) {
                        "response" -> {
                            inResponse = true
                            href = ""
                            isDir = false
                            contentLength = 0L
                        }
                        "href" -> if (inResponse) href = parser.nextText().trim()
                        "collection" -> if (inResponse) isDir = true
                        "getcontentlength" -> if (inResponse) {
                            contentLength = parser.nextText().trim().toLongOrNull() ?: 0L
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("response", ignoreCase = true) && inResponse) {
                        inResponse = false
                        val rawPath = runCatching { URL(href).path }.getOrElse { href }
                        val decodedPath = runCatching { URLDecoder.decode(rawPath, "UTF-8") }.getOrElse { rawPath }
                        val normalizedReq = requestedPath.trimEnd('/').ifEmpty { "/" }
                        var normalizedEntry = decodedPath.trimEnd('/').ifEmpty { "/" }
                        if (basePrefix.isNotEmpty() && normalizedEntry.startsWith(basePrefix)) {
                            normalizedEntry = normalizedEntry.removePrefix(basePrefix).ifEmpty { "/" }
                        }
                        if (normalizedEntry != normalizedReq && normalizedEntry.isNotEmpty()) {
                            val name = normalizedEntry.substringAfterLast('/').ifEmpty { normalizedEntry }
                            results.add(
                                RemoteFileEntry(
                                    name = name,
                                    path = normalizedEntry,
                                    isDirectory = isDir,
                                    sizeBytes = contentLength,
                                    modifiedMs = 0L
                                )
                            )
                        }
                    }
                }
            }
            event = parser.next()
        }
        return results
    }
}

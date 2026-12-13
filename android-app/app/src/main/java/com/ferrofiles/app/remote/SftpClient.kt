package com.ferrofiles.app.remote

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.Properties
import java.util.Vector

object SftpClient {

    private fun sanitizeHostAndPort(rawHost: String, defaultPort: Int): Pair<String, Int> {
        var cleaned = rawHost.trim()
        if (cleaned.startsWith("sftp://", ignoreCase = true)) {
            cleaned = cleaned.substring(7)
        } else if (cleaned.startsWith("ssh://", ignoreCase = true)) {
            cleaned = cleaned.substring(6)
        }
        cleaned = cleaned.substringBefore('/').substringAfterLast('@').trim()
        require(cleaned.isNotEmpty()) { "SFTP host cannot be empty" }
        require(!cleaned.any { it.isWhitespace() }) {
            "Invalid SFTP host \"$rawHost\": hostname cannot contain spaces"
        }
        if (!cleaned.startsWith("[") && cleaned.count { it == ':' } == 1) {
            val parts = cleaned.split(':')
            val hostPart = parts[0].trim()
            val portPart = parts[1].trim().toIntOrNull()
            if (hostPart.isNotEmpty() && portPart != null) {
                return hostPart to portPart
            }
        }
        return cleaned to defaultPort
    }

    private fun openSession(config: RemoteServerConfig): Session {
        val (host, port) = sanitizeHostAndPort(config.hostOrEndpoint, config.port)
        val jsch = JSch()
        val secretTrimmed = config.secret.trim()
        val isPemKey = secretTrimmed.startsWith("-----BEGIN ")
        if (isPemKey) {
            jsch.addIdentity("ferrofiles_key", secretTrimmed.toByteArray(Charsets.UTF_8), null, null)
        }
        val session = jsch.getSession(config.username.trim(), host, port)
        if (!isPemKey && config.secret.isNotEmpty()) {
            session.setPassword(config.secret)
        }
        val props = Properties().apply {
            put("StrictHostKeyChecking", "no")
        }
        session.setConfig(props)
        session.connect(10_000)
        return session
    }

    suspend fun listDirectory(config: RemoteServerConfig, remotePath: String): Result<List<RemoteFileEntry>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val session = openSession(config)
                try {
                    val channel = session.openChannel("sftp") as ChannelSftp
                    channel.connect(10_000)
                    try {
                        @Suppress("UNCHECKED_CAST")
                        val raw = channel.ls(remotePath) as Vector<ChannelSftp.LsEntry>
                        raw.filter { it.filename != "." && it.filename != ".." }
                            .map { entry ->
                                val full = if (remotePath.endsWith("/")) {
                                    "$remotePath${entry.filename}"
                                } else {
                                    "$remotePath/${entry.filename}"
                                }
                                RemoteFileEntry(
                                    name = entry.filename,
                                    path = full,
                                    isDirectory = entry.attrs.isDir,
                                    sizeBytes = entry.attrs.size,
                                    modifiedMs = entry.attrs.mTime.toLong() * 1000L
                                )
                            }
                            .sortedWith(compareBy<RemoteFileEntry> { !it.isDirectory }.thenBy { it.name.lowercase() })
                    } finally {
                        channel.disconnect()
                    }
                } finally {
                    session.disconnect()
                }
            }
        }

    suspend fun downloadFile(
        config: RemoteServerConfig,
        remotePath: String,
        localDestFile: File
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val session = openSession(config)
            try {
                val channel = session.openChannel("sftp") as ChannelSftp
                channel.connect(10_000)
                try {
                    localDestFile.parentFile?.mkdirs()
                    localDestFile.outputStream().buffered().use { out ->
                        channel.get(remotePath, out)
                    }
                    localDestFile
                } finally {
                    channel.disconnect()
                }
            } finally {
                session.disconnect()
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
                val session = openSession(config)
                try {
                    val channel = session.openChannel("sftp") as ChannelSftp
                    channel.connect(10_000)
                    try {
                        channel.put(input, remoteDestPath)
                    } finally {
                        channel.disconnect()
                    }
                } finally {
                    session.disconnect()
                }
            }
        }
    }
}

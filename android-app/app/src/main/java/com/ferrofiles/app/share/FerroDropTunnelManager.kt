package com.ferrofiles.app.share

import com.ferrofiles.app.remote.RemoteProtocol
import com.ferrofiles.app.remote.RemoteServerConfig
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.Properties
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

enum class TunnelProvider(val label: String, val isPublicFree: Boolean) {
    PINGGY_FREE("Pinggy Public Tunnel", true),
    CUSTOM_SSH("Custom SSH VPS Tunnel", false)
}

interface TunnelListener {
    fun onConnecting() {}
    fun onConnected(url: String, providerLabel: String, isPublicFree: Boolean) {}
    fun onError(message: String) {}
    fun onClosed(reason: String) {}
}

/**
 * Manages cross-network SSH reverse tunnels via JSch (`com.github.mwiede:jsch`)
 * to expose the local FerroDrop HTTP server beyond the local LAN/Hotspot.
 *
 * Supports:
 * - [TunnelProvider.PINGGY_FREE]: Zero-config public HTTPS tunnel over `a.pinggy.io:443` (or Pro token).
 * - [TunnelProvider.CUSTOM_SSH]: Reverse port forwarding (`-R`) to a saved [RemoteProtocol.SFTP] VPS.
 */
class FerroDropTunnelManager {

    private val stateLock = Any()
    private val generationCounter = AtomicLong(0L)
    private val active = AtomicBoolean(false)

    @Volatile
    private var currentSession: Session? = null

    @Volatile
    private var currentChannel: ChannelShell? = null

    @Volatile
    private var currentStopLatch: CountDownLatch? = null

    @Volatile
    private var currentListener: TunnelListener? = null

    @Volatile
    private var currentProvider: TunnelProvider? = null

    @Volatile
    private var currentUrl: String? = null

    @Volatile
    private var workerThread: Thread? = null

    @Volatile
    private var readerThread: Thread? = null

    fun isActive(): Boolean {
        val session = currentSession
        return active.get() && session != null && session.isConnected
    }

    fun activeUrl(): String? = if (isActive()) currentUrl else null

    fun activeProvider(): TunnelProvider? = if (isActive()) currentProvider else null

    fun startPinggyTunnel(
        localPort: Int,
        token: String? = null,
        listener: TunnelListener
    ) {
        if (localPort !in 1..65535) {
            listener.onError("Port server lokal FerroDrop tidak valid ($localPort).")
            return
        }

        val generation = resetAndStartNewGeneration(TunnelProvider.PINGGY_FREE, listener)
        val stopLatch = CountDownLatch(1)
        currentStopLatch = stopLatch
        listener.onConnecting()

        val thread = Thread({
            runPinggyTunnelLoop(
                generation = generation,
                localPort = localPort,
                token = token,
                stopLatch = stopLatch,
                listener = listener
            )
        }, "FerroDrop-Pinggy-Tunnel-$generation").apply { isDaemon = true }
        workerThread = thread
        thread.start()
    }

    fun startCustomSshTunnel(
        localPort: Int,
        config: RemoteServerConfig,
        remotePort: Int = DEFAULT_CUSTOM_REMOTE_PORT,
        listener: TunnelListener
    ) {
        if (localPort !in 1..65535) {
            listener.onError("Port server lokal FerroDrop tidak valid ($localPort).")
            return
        }
        if (config.protocol != RemoteProtocol.SFTP) {
            listener.onError("Server tunnel harus menggunakan protokol SFTP (SSH).")
            return
        }
        if (remotePort !in 0..65535) {
            listener.onError("Port remote tunnel tidak valid ($remotePort).")
            return
        }

        val parsedEndpoint = try {
            sanitizeTunnelHostAndPort(config.hostOrEndpoint, config.port)
        } catch (e: IllegalArgumentException) {
            listener.onError(e.message ?: "Alamat host SSH tidak valid.")
            return
        }
        val username = config.username.trim()
        if (username.isEmpty()) {
            listener.onError("Username SSH VPS tidak boleh kosong.")
            return
        }

        val generation = resetAndStartNewGeneration(TunnelProvider.CUSTOM_SSH, listener)
        val stopLatch = CountDownLatch(1)
        currentStopLatch = stopLatch
        listener.onConnecting()

        val thread = Thread({
            runCustomSshTunnelLoop(
                generation = generation,
                localPort = localPort,
                config = config,
                host = parsedEndpoint.first,
                sshPort = parsedEndpoint.second,
                username = username,
                remotePort = remotePort,
                stopLatch = stopLatch,
                listener = listener
            )
        }, "FerroDrop-CustomSSH-Tunnel-$generation").apply { isDaemon = true }
        workerThread = thread
        thread.start()
    }

    fun stopTunnel() {
        val listenerToNotify: TunnelListener?
        val hadSession: Boolean
        synchronized(stateLock) {
            hadSession = active.get() || currentSession != null || currentChannel != null || currentListener != null
            generationCounter.incrementAndGet()
            active.set(false)
            listenerToNotify = currentListener
            currentListener = null
            currentProvider = null
            currentUrl = null
            currentStopLatch?.countDown()
            currentStopLatch = null
            closeSessionAndChannelLocked()
            readerThread?.interrupt()
            readerThread = null
            workerThread?.interrupt()
            workerThread = null
        }
        if (hadSession) {
            listenerToNotify?.onClosed("Tunnel dihentikan")
        }
    }

    private fun resetAndStartNewGeneration(
        provider: TunnelProvider,
        listener: TunnelListener
    ): Long {
        val previousListener: TunnelListener?
        val hadPrevious: Boolean
        val newGeneration: Long
        synchronized(stateLock) {
            hadPrevious = active.get() || currentSession != null || currentChannel != null || currentListener != null
            previousListener = currentListener
            newGeneration = generationCounter.incrementAndGet()
            active.set(false)
            currentStopLatch?.countDown()
            currentStopLatch = null
            closeSessionAndChannelLocked()
            readerThread?.interrupt()
            readerThread = null
            workerThread?.interrupt()
            workerThread = null

            currentListener = listener
            currentProvider = provider
            currentUrl = null
        }
        if (hadPrevious) {
            previousListener?.onClosed("Tunnel digantikan oleh koneksi baru")
        }
        return newGeneration
    }

    private fun runPinggyTunnelLoop(
        generation: Long,
        localPort: Int,
        token: String?,
        stopLatch: CountDownLatch,
        listener: TunnelListener
    ) {
        val isPublicFree = token.isNullOrBlank()
        val providerLabel = if (isPublicFree) "Pinggy Public (Gratis)" else "Pinggy Pro"
        val username = buildPinggyUsername(token = token, forceHttps = true)

        var session: Session? = null
        var channel: ChannelShell? = null

        try {
            val jsch = JSch()
            session = jsch.getSession(username, PINGGY_HOST, PINGGY_PORT).apply {
                setPassword("")
                userInfo = NonInteractiveAuthUserInfo(password = "")
                setConfig(
                    Properties().apply {
                        put("StrictHostKeyChecking", "no")
                        put("PreferredAuthentications", "publickey,keyboard-interactive,password")
                    }
                )
                serverAliveInterval = KEEPALIVE_INTERVAL_MS
                serverAliveCountMax = KEEPALIVE_COUNT_MAX
            }

            if (!attachIfCurrent(generation, session, null)) {
                runCatching { session.disconnect() }
                return
            }

            session.connect(CONNECT_TIMEOUT_MS)
            if (isStale(generation)) {
                cleanupGeneration(generation)
                return
            }

            session.setPortForwardingR(0, "127.0.0.1", localPort)

            channel = (session.openChannel("shell") as ChannelShell).apply {
                setPty(true)
                setPtyType("xterm", 120, 40, 0, 0)
            }
            if (!attachIfCurrent(generation, session, channel)) {
                runCatching { channel.disconnect() }
                runCatching { session.disconnect() }
                return
            }

            val stdout = channel.inputStream
            channel.connect(CONNECT_TIMEOUT_MS)

            val urlLatch = CountDownLatch(1)
            val eofLatch = CountDownLatch(1)
            val discoveredUrl = AtomicReference<String?>(null)
            val connectedNotified = AtomicBoolean(false)
            val closedNotified = AtomicBoolean(false)

            val streamThread = Thread({
                val buffer = ByteArray(4096)
                val bannerBuf = StringBuilder(2048)
                try {
                    while (!Thread.currentThread().isInterrupted &&
                        !isStale(generation) &&
                        session.isConnected &&
                        !channel.isClosed
                    ) {
                        val read = stdout.read(buffer)
                        if (read == -1) break
                        if (read > 0 && discoveredUrl.get() == null) {
                            val chunk = String(buffer, 0, read, StandardCharsets.UTF_8)
                            bannerBuf.append(chunk)
                            if (bannerBuf.length > MAX_BANNER_BUFFER_CHARS) {
                                bannerBuf.delete(0, bannerBuf.length - TRIMMED_BANNER_BUFFER_CHARS)
                            }
                            val found = extractPinggyPublicUrl(bannerBuf.toString())
                            if (found != null) {
                                discoveredUrl.set(found)
                                urlLatch.countDown()
                            }
                        }
                    }
                } catch (_: IOException) {
                    // Normal when stopTunnel() closes channel/session
                } finally {
                    urlLatch.countDown()
                    eofLatch.countDown()
                    if (!isStale(generation) &&
                        connectedNotified.get() &&
                        closedNotified.compareAndSet(false, true)
                    ) {
                        cleanupGeneration(generation)
                        listener.onClosed("Koneksi Pinggy tunnel ditutup")
                    }
                }
            }, "FerroDrop-Pinggy-Reader-$generation").apply { isDaemon = true }

            synchronized(stateLock) {
                if (isStale(generation)) {
                    runCatching { channel.disconnect() }
                    runCatching { session.disconnect() }
                    return
                }
                readerThread = streamThread
            }
            streamThread.start()

            urlLatch.await(URL_WAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (isStale(generation)) {
                cleanupGeneration(generation)
                return
            }

            val publicUrl = discoveredUrl.get()
            if (publicUrl == null) {
                cleanupGeneration(generation)
                val reason = if (eofLatch.count == 0L) {
                    "Pinggy menutup sesi sebelum memberikan URL publik. Periksa koneksi internet atau token Pro."
                } else {
                    "Pinggy tidak mengembalikan URL publik dalam 20 detik."
                }
                listener.onError(reason)
                return
            }

            synchronized(stateLock) {
                if (isStale(generation)) {
                    cleanupGeneration(generation)
                    return
                }
                currentUrl = publicUrl
                active.set(true)
            }
            connectedNotified.set(true)
            listener.onConnected(publicUrl, providerLabel, isPublicFree)

            // Wait cleanly until stream closes or stopTunnel() triggers stopLatch
            while (!isStale(generation) && session.isConnected && !channel.isClosed) {
                if (eofLatch.await(1_000L, TimeUnit.MILLISECONDS) ||
                    stopLatch.await(0L, TimeUnit.MILLISECONDS)
                ) {
                    break
                }
            }

            if (!isStale(generation) && closedNotified.compareAndSet(false, true)) {
                cleanupGeneration(generation)
                listener.onClosed("Koneksi Pinggy tunnel terputus")
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            cleanupGeneration(generation)
        } catch (e: Exception) {
            cleanupGeneration(generation)
            if (!isStale(generation)) {
                listener.onError(formatTunnelError("Pinggy", e))
            }
        }
    }

    private fun runCustomSshTunnelLoop(
        generation: Long,
        localPort: Int,
        config: RemoteServerConfig,
        host: String,
        sshPort: Int,
        username: String,
        remotePort: Int,
        stopLatch: CountDownLatch,
        listener: TunnelListener
    ) {
        try {
            val jsch = JSch()
            val secretTrimmed = config.secret.trim()
            val isPemKey = secretTrimmed.startsWith("-----BEGIN ")
            if (isPemKey) {
                jsch.addIdentity(
                    "ferrofiles_tunnel_key",
                    secretTrimmed.toByteArray(StandardCharsets.UTF_8),
                    null,
                    null
                )
            }

            val session = jsch.getSession(username, host, sshPort).apply {
                if (!isPemKey && config.secret.isNotEmpty()) {
                    setPassword(config.secret)
                }
                userInfo = NonInteractiveAuthUserInfo(
                    password = if (isPemKey) "" else config.secret
                )
                setConfig(
                    Properties().apply {
                        put("StrictHostKeyChecking", "no")
                        put(
                            "PreferredAuthentications",
                            if (isPemKey) {
                                "publickey,keyboard-interactive,password"
                            } else {
                                "password,keyboard-interactive,publickey"
                            }
                        )
                    }
                )
                serverAliveInterval = KEEPALIVE_INTERVAL_MS
                serverAliveCountMax = KEEPALIVE_COUNT_MAX
            }

            if (!attachIfCurrent(generation, session, null)) {
                runCatching { session.disconnect() }
                return
            }

            session.connect(CONNECT_TIMEOUT_MS)
            if (isStale(generation)) {
                cleanupGeneration(generation)
                return
            }

            val boundPort = bindCustomRemoteForwarding(session, remotePort, localPort)
            val tunnelUrl = extractCustomTunnelUrl(host = host, boundPort = boundPort)
            val label = config.name.trim().ifBlank { host }.let { "SSH VPS • $it" }

            synchronized(stateLock) {
                if (isStale(generation)) {
                    cleanupGeneration(generation)
                    return
                }
                currentUrl = tunnelUrl
                active.set(true)
            }
            listener.onConnected(tunnelUrl, label, false)

            while (!isStale(generation) && session.isConnected) {
                if (stopLatch.await(1_500L, TimeUnit.MILLISECONDS)) {
                    break
                }
            }

            if (!isStale(generation)) {
                cleanupGeneration(generation)
                listener.onClosed("Koneksi SSH VPS tunnel terputus")
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            cleanupGeneration(generation)
        } catch (e: Exception) {
            cleanupGeneration(generation)
            if (!isStale(generation)) {
                listener.onError(formatTunnelError("SSH VPS", e))
            }
        }
    }

    private fun bindCustomRemoteForwarding(
        session: Session,
        requestedPort: Int,
        localPort: Int
    ): Int {
        var lastError: JSchException? = null
        val candidates = buildList {
            add("*" to requestedPort)
            if (requestedPort != 0) add("*" to 0)
            add(null to requestedPort)
            if (requestedPort != 0) add(null to 0)
        }

        var succeeded = false
        for ((bindAddress, rport) in candidates) {
            try {
                if (bindAddress != null) {
                    session.setPortForwardingR(bindAddress, rport, "127.0.0.1", localPort)
                } else {
                    session.setPortForwardingR(rport, "127.0.0.1", localPort)
                }
                succeeded = true
                break
            } catch (e: JSchException) {
                lastError = e
            }
        }

        if (!succeeded) {
            throw lastError ?: JSchException("Gagal membuka remote port forwarding SSH")
        }

        val registered = runCatching { session.portForwardingR }.getOrNull()
        val parsedPort = registered
            ?.firstOrNull()
            ?.substringBefore(':')
            ?.toIntOrNull()
            ?.takeIf { it in 1..65535 }

        return parsedPort
            ?: requestedPort.takeIf { it in 1..65535 }
            ?: throw JSchException("Server SSH tidak mengembalikan port tunnel yang valid")
    }

    private fun attachIfCurrent(
        generation: Long,
        session: Session,
        channel: ChannelShell?
    ): Boolean = synchronized(stateLock) {
        if (isStale(generation)) return false
        currentSession = session
        if (channel != null) {
            currentChannel = channel
        }
        true
    }

    private fun isStale(generation: Long): Boolean = generationCounter.get() != generation

    private fun cleanupGeneration(generation: Long) {
        synchronized(stateLock) {
            if (generationCounter.get() == generation) {
                active.set(false)
                currentListener = null
                currentProvider = null
                currentUrl = null
                currentStopLatch?.countDown()
                currentStopLatch = null
                closeSessionAndChannelLocked()
            }
        }
    }

    private fun closeSessionAndChannelLocked() {
        val ch = currentChannel
        currentChannel = null
        val sess = currentSession
        currentSession = null
        runCatching { ch?.disconnect() }
        runCatching { sess?.disconnect() }
    }

    private fun formatTunnelError(providerName: String, error: Throwable): String {
        val msg = error.localizedMessage?.trim().orEmpty()
        return if (msg.isNotEmpty()) {
            "Gagal membuka tunnel $providerName: $msg"
        } else {
            "Gagal membuka tunnel $providerName"
        }
    }

    private class NonInteractiveAuthUserInfo(
        private val password: String
    ) : UserInfo, UIKeyboardInteractive {
        override fun getPassphrase(): String = ""
        override fun getPassword(): String = password
        override fun promptPassword(message: String?): Boolean = true
        override fun promptPassphrase(message: String?): Boolean = false
        override fun promptYesNo(message: String?): Boolean = true
        override fun showMessage(message: String?) {}
        override fun promptKeyboardInteractive(
            destination: String?,
            name: String?,
            instruction: String?,
            prompt: Array<out String>?,
            echo: BooleanArray?
        ): Array<String> {
            val count = prompt?.size ?: 0
            return if (count <= 0) emptyArray() else Array(count) { password }
        }
    }

    companion object {
        const val PINGGY_HOST = "a.pinggy.io"
        const val PINGGY_PORT = 443
        const val DEFAULT_CUSTOM_REMOTE_PORT = 8765
        const val CONNECT_TIMEOUT_MS = 15_000
        const val URL_WAIT_TIMEOUT_MS = 20_000L
        const val KEEPALIVE_INTERVAL_MS = 25_000
        const val KEEPALIVE_COUNT_MAX = 3

        private const val MAX_BANNER_BUFFER_CHARS = 32_768
        private const val TRIMMED_BANNER_BUFFER_CHARS = 16_384

        @JvmStatic
        fun stripAnsiEscapes(raw: String): String =
            com.ferrofiles.app.share.stripAnsiEscapes(raw)

        @JvmStatic
        fun extractPinggyPublicUrl(bannerText: String): String? =
            com.ferrofiles.app.share.extractPinggyPublicUrl(bannerText)

        @JvmStatic
        fun buildPinggyUsername(token: String? = null, forceHttps: Boolean = true): String =
            com.ferrofiles.app.share.buildPinggyUsername(token, forceHttps)

        @JvmStatic
        fun sanitizeTunnelHostAndPort(rawHost: String, defaultPort: Int = 22): Pair<String, Int> =
            com.ferrofiles.app.share.sanitizeTunnelHostAndPort(rawHost, defaultPort)

        @JvmStatic
        fun extractCustomTunnelUrl(
            host: String,
            boundPort: Int,
            useHttps: Boolean = false
        ): String = com.ferrofiles.app.share.extractCustomTunnelUrl(host, boundPort, useHttps)
    }
}

private val ANSI_OSC_REGEX = Regex("""\u001B\][^\u0007\u001B]*(?:\u0007|\u001B\\)""")
private val ANSI_SGR_REGEX = Regex("""\u001B\[[0-9;:?]*m""")
private val ANSI_CSI_NON_SGR_REGEX = Regex("""(?:\u001B\[|\u009B)[0-?]*[ -/]*[@-ln-z~]""")
private val ANSI_CSI_REGEX = Regex("""(?:\u001B\[|\u009B)[0-?]*[ -/]*[@-~]""")
private val ANSI_ESC_SEQUENCE_REGEX = Regex("""\u001B(?:[@-Z\\-_]|[()][A-Za-z0-9])""")
private val PINGGY_HTTPS_URL_REGEX = Regex(
    """https://[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*\.(?:pinggy-free\.link|pinggy\.link|pinggy\.net|pinggy\.online)(?=$|[^a-zA-Z0-9.-])""",
    RegexOption.IGNORE_CASE
)

/**
 * Strips ANSI CSI/OSC/ESC terminal control sequences and normalizes CR/CRLF line breaks
 * so Pinggy SSH PTY banners can be parsed cleanly on the JVM.
 */
fun stripAnsiEscapes(raw: String): String {
    if (raw.isEmpty()) return ""
    return raw
        .replace(ANSI_OSC_REGEX, "")
        .replace(ANSI_CSI_REGEX, "")
        .replace(ANSI_ESC_SEQUENCE_REGEX, "")
        .replace("\r\n", "\n")
        .replace('\r', '\n')
}

/**
 * Extracts the HTTPS public Pinggy tunnel URL (`*.pinggy.net`, `*.pinggy-free.link`,
 * `*.pinggy.link`, `*.pinggy.online`) from a raw or ANSI-colored Pinggy PTY banner,
 * preserving SGR styling inside URLs while inserting boundaries on cursor-move escapes
 * and ignoring plain `http://` links or `dashboard.pinggy.io`.
 */
fun extractPinggyPublicUrl(bannerText: String): String? {
    if (bannerText.isBlank()) return null
    val normalized = bannerText
        .replace(ANSI_OSC_REGEX, " ")
        .replace(ANSI_SGR_REGEX, "")
        .replace(ANSI_CSI_NON_SGR_REGEX, " ")
        .replace(ANSI_ESC_SEQUENCE_REGEX, " ")
        .replace("\r\n", "\n")
        .replace('\r', '\n')
    val match = PINGGY_HTTPS_URL_REGEX.find(normalized) ?: return null
    return "https://" + match.value.substring(8)
}

/**
 * Builds the SSH username passed to `a.pinggy.io:443`.
 * Blank token -> `"x:https+free"` (when [forceHttps] is true) or `"free"`.
 * Non-blank token -> `"${token.trim()}+x:https"` (when [forceHttps] is true) or `token.trim()`.
 */
fun buildPinggyUsername(token: String? = null, forceHttps: Boolean = true): String {
    val cleanToken = token?.trim().orEmpty()
    return if (cleanToken.isEmpty()) {
        if (forceHttps) "x:https+free" else "free"
    } else {
        if (forceHttps) "$cleanToken+x:https" else cleanToken
    }
}

/**
 * Sanitizes an SSH/SFTP host string (stripping `sftp://` / `ssh://`, `user@`, and `/path`,
 * rejecting spaces, and extracting an optional `:port`) with `SftpClient`-compatible rules.
 */
fun sanitizeTunnelHostAndPort(rawHost: String, defaultPort: Int = 22): Pair<String, Int> {
    require(defaultPort in 1..65535) { "Invalid SSH port: $defaultPort" }
    var cleaned = rawHost.trim()
    if (cleaned.startsWith("sftp://", ignoreCase = true)) {
        cleaned = cleaned.substring(7)
    } else if (cleaned.startsWith("ssh://", ignoreCase = true)) {
        cleaned = cleaned.substring(6)
    }
    cleaned = cleaned.substringBefore('/').substringAfterLast('@').trim()
    require(cleaned.isNotEmpty()) { "SSH host cannot be empty" }
    require(!cleaned.any { it.isWhitespace() }) {
        "Invalid SSH host \"$rawHost\": hostname cannot contain spaces"
    }

    if (cleaned.startsWith("[")) {
        val closeIdx = cleaned.indexOf(']')
        require(closeIdx > 1) { "Invalid bracketed SSH host \"$rawHost\"" }
        val ipv6Host = cleaned.substring(1, closeIdx).trim()
        require(ipv6Host.isNotEmpty()) { "SSH host cannot be empty" }
        val remainder = cleaned.substring(closeIdx + 1).trim()
        if (remainder.isEmpty()) return ipv6Host to defaultPort
        require(remainder.startsWith(":")) { "Invalid SSH host \"$rawHost\"" }
        val parsedPort = remainder.substring(1).trim().toIntOrNull()
        require(parsedPort != null && parsedPort in 1..65535) {
            "Invalid SSH port in \"$rawHost\""
        }
        return ipv6Host to parsedPort
    }

    if (cleaned.count { it == ':' } == 1) {
        val parts = cleaned.split(':')
        val hostPart = parts[0].trim()
        val portPart = parts[1].trim().toIntOrNull()
        require(hostPart.isNotEmpty()) { "SSH host cannot be empty" }
        require(portPart != null && portPart in 1..65535) {
            "Invalid SSH port in \"$rawHost\""
        }
        return hostPart to portPart
    }

    return cleaned to defaultPort
}

/**
 * Builds the reachable FerroDrop URL exposed by a Custom SSH VPS reverse tunnel.
 */
fun extractCustomTunnelUrl(
    host: String,
    boundPort: Int,
    useHttps: Boolean = false
): String {
    require(boundPort in 1..65535) { "Invalid bound tunnel port: $boundPort" }
    val cleanHost = sanitizeTunnelHostAndPort(host, 22).first
    val formattedHost = if (cleanHost.contains(':') && !cleanHost.startsWith("[")) {
        "[$cleanHost]"
    } else {
        cleanHost
    }
    val scheme = if (useHttps) "https" else "http"
    return if ((useHttps && boundPort == 443) || (!useHttps && boundPort == 80)) {
        "$scheme://$formattedHost"
    } else {
        "$scheme://$formattedHost:$boundPort"
    }
}

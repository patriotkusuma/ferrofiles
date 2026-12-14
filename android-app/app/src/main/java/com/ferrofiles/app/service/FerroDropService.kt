package com.ferrofiles.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ferrofiles.app.MainActivity
import com.ferrofiles.app.R
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.remote.RemoteServerConfig
import com.ferrofiles.app.share.CloudDropSummary
import com.ferrofiles.app.share.FerroDropClient
import com.ferrofiles.app.share.FerroDropCloudDrop
import com.ferrofiles.app.share.FerroDropPeer
import com.ferrofiles.app.share.FerroDropServer
import com.ferrofiles.app.share.FerroDropServerListener
import com.ferrofiles.app.share.FerroDropTunnelManager
import com.ferrofiles.app.share.HotspotCredentials
import com.ferrofiles.app.share.OfflineHotspotManager
import com.ferrofiles.app.share.ReceivedDropFile
import com.ferrofiles.app.share.SendResult
import com.ferrofiles.app.share.SharedDropItem
import com.ferrofiles.app.share.TunnelListener
import com.ferrofiles.app.share.detectLanIpv4Addresses
import com.ferrofiles.app.share.inferCategoryLabel
import com.ferrofiles.app.share.inferMimeType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class FerroDropState(
    val isRunning: Boolean = false,
    val url: String = "",
    val alternateUrls: List<String> = emptyList(),
    val port: Int = 0,
    val pinEnabled: Boolean = false,
    val pinCode: String = FerroDropServer.generatePin(),
    val sharedFiles: List<SharedDropItem> = emptyList(),
    val receivedFiles: List<ReceivedDropFile> = emptyList(),
    val activeConnections: Int = 0,
    val bytesSent: Long = 0L,
    val bytesReceived: Long = 0L,
    val lastError: String? = null,
    val dropDirectoryPath: String = "",
    val nearbyPeers: List<FerroDropPeer> = emptyList(),
    val isDiscoveringPeers: Boolean = false,
    val isSendingToPeer: Boolean = false,
    val sendProgressText: String? = null,
    val peerSendStatus: String? = null,
    val pendingPinPeer: FerroDropPeer? = null,
    // Mode Luring (Offline Hotspot AP)
    val isHotspotRunning: Boolean = false,
    val hotspotSsid: String = "",
    val hotspotPassword: String = "",
    val hotspotWifiQr: String = "",
    val hotspotError: String? = null,
    // Mode Internet (JSch Reverse Tunnel)
    val tunnelState: String = "IDLE",
    val tunnelUrl: String = "",
    val tunnelProviderLabel: String = "",
    val tunnelIsPublicFree: Boolean = false,
    val tunnelError: String? = null,
    // Async Cloud / SFTP / WebDAV Drop
    val isCloudUploading: Boolean = false,
    val cloudProgressText: String = "",
    val cloudLastSummary: CloudDropSummary? = null,
    val cloudError: String? = null
)

/**
 * Foreground Service keeping the FerroDrop HTTP server & mDNS (`_ferrodrop._tcp.`)
 * advertising/discovery active across app switches and screen locks.
 */
class FerroDropService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var nsdManager: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null
    private val nsdRegistered = AtomicBoolean(false)
    private var multicastLock: WifiManager.MulticastLock? = null
    private var incrementalScanJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        appContextRef = applicationContext
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                shutdownServerAndStop(startId)
                return START_NOT_STICKY
            }

            ACTION_REFRESH_NOTIFICATION -> {
                val cur = _state.value
                if (cur.isRunning) {
                    updateOngoingNotification(cur)
                }
                return START_NOT_STICKY
            }

            ACTION_START, null -> {
                promoteForeground("Menyiapkan server Wi-Fi LAN...")
                serviceScope.launch {
                    startServerInternal()
                }
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun startServerInternal() {
        val dropDir = resolveDropDirectory(applicationContext)
        loadExistingReceivedFiles(dropDir)

        val current = activeServer
        val preferHotspot = _state.value.isHotspotRunning
        if (current != null && current.isRunning) {
            current.setSharedFiles(_state.value.sharedFiles)
            current.setPin(_state.value.pinEnabled, _state.value.pinCode)
            val urls = current.allLanUrls(preferHotspot = preferHotspot)
            val primary = current.primaryLanUrl(preferHotspot = preferHotspot)
            _state.update {
                it.copy(
                    isRunning = true,
                    url = primary,
                    alternateUrls = urls.drop(1),
                    port = current.boundPort,
                    lastError = null,
                    dropDirectoryPath = dropDir.absolutePath
                )
            }
            updateOngoingNotification(_state.value)
            return
        }

        val listener = object : FerroDropServerListener {
            override fun onActiveConnectionsChanged(count: Int) {
                _state.update { it.copy(activeConnections = count) }
            }

            override fun onBytesTransferred(totalSent: Long, totalReceived: Long) {
                _state.update {
                    it.copy(
                        bytesSent = totalSent + clientBytesSentCounter.get(),
                        bytesReceived = totalReceived
                    )
                }
            }

            override fun onFileReceived(file: ReceivedDropFile) {
                _state.update { prev ->
                    val updated = listOf(file) + prev.receivedFiles.filterNot { it.path == file.path }
                    prev.copy(receivedFiles = updated)
                }
                MediaScannerConnection.scanFile(
                    applicationContext,
                    arrayOf(file.path),
                    arrayOf(file.mimeType),
                    null
                )
                scheduleIncrementalIndexRefresh(dropDir)
                updateOngoingNotification(_state.value)
            }

            override fun onServerError(message: String) {
                _state.update { it.copy(lastError = message) }
            }
        }

        val snapshot = _state.value
        val deviceLabel = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android Device"
        val server = FerroDropServer(
            dropDirectory = dropDir,
            deviceName = deviceLabel,
            preferredPort = FerroDropServer.DEFAULT_PORT,
            initialPinEnabled = snapshot.pinEnabled,
            initialPinCode = snapshot.pinCode,
            listener = listener
        ).apply {
            setSharedFiles(snapshot.sharedFiles)
        }

        try {
            val port = server.start()
            activeServer = server
            val preferHotspot = _state.value.isHotspotRunning
            val urls = server.allLanUrls(preferHotspot = preferHotspot)
            val primary = server.primaryLanUrl(preferHotspot = preferHotspot)

            _state.update {
                it.copy(
                    isRunning = true,
                    url = primary,
                    alternateUrls = urls.drop(1),
                    port = port,
                    activeConnections = 0,
                    lastError = null,
                    dropDirectoryPath = dropDir.absolutePath
                )
            }

            registerMdnsService(port, deviceLabel)
            updateOngoingNotification(_state.value)
        } catch (t: Throwable) {
            runCatching { server.stop() }
            activeServer = null
            _state.update {
                it.copy(
                    isRunning = false,
                    url = "",
                    alternateUrls = emptyList(),
                    port = 0,
                    lastError = t.localizedMessage ?: "Gagal memulai server FerroDrop"
                )
            }
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun scheduleIncrementalIndexRefresh(dropDir: File) {
        incrementalScanJob?.cancel()
        incrementalScanJob = serviceScope.launch {
            delay(INDEX_REFRESH_DEBOUNCE_MS)
            runCatching {
                FerroCoreBridge.scanStorage(dropDir.absolutePath)
            }
        }
    }

    private fun shutdownServerAndStop(startId: Int? = null) {
        incrementalScanJob?.cancel()
        incrementalScanJob = null
        hotspotIpRefreshJob?.cancel()
        hotspotIpRefreshJob = null
        hotspotManager.stopHotspot()
        tunnelRequestGen.incrementAndGet()
        tunnelManager.stopTunnel()
        unregisterMdnsService()
        releaseMulticastLock()
        activeServer?.stop()
        activeServer = null
        _state.update {
            it.copy(
                isRunning = false,
                url = "",
                alternateUrls = emptyList(),
                port = 0,
                activeConnections = 0,
                isHotspotRunning = false,
                hotspotSsid = "",
                hotspotPassword = "",
                hotspotWifiQr = "",
                hotspotError = null,
                tunnelState = "IDLE",
                tunnelUrl = "",
                tunnelProviderLabel = "",
                tunnelIsPublicFree = false,
                tunnelError = null
            )
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (startId != null) {
            stopSelfResult(startId)
        } else {
            stopSelf()
        }
    }

    private fun registerMdnsService(port: Int, deviceModel: String) {
        unregisterMdnsService()
        acquireMulticastLock()

        val manager = getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        nsdManager = manager

        val cleanModel = deviceModel.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifBlank { "Device" }
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "FerroFiles-$cleanModel"
            serviceType = FerroDropServer.SERVICE_TYPE
            setPort(port)
            runCatching { setAttribute("platform", "android") }
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                nsdRegistered.set(true)
                registeredServiceName = info.serviceName
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                nsdRegistered.set(false)
                registeredServiceName = null
            }

            override fun onServiceUnregistered(arg0: NsdServiceInfo) {
                nsdRegistered.set(false)
                registeredServiceName = null
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                nsdRegistered.set(false)
                registeredServiceName = null
            }
        }
        nsdListener = listener
        runCatching {
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun unregisterMdnsService() {
        val manager = nsdManager
        val listener = nsdListener
        if (manager != null && listener != null && nsdRegistered.getAndSet(false)) {
            runCatching { manager.unregisterService(listener) }
        }
        nsdListener = null
        registeredServiceName = null
    }

    private fun acquireMulticastLock() {
        runCatching {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return
            if (multicastLock == null) {
                multicastLock = wifi.createMulticastLock("FerroDropMdnsLock").apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld == false) {
                multicastLock?.acquire()
            }
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
        multicastLock = null
    }

    private fun promoteForeground(detail: String) {
        val notif = buildNotification(
            title = "FerroDrop Aktif",
            content = detail
        )
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, notif, fgsType)
    }

    private fun updateOngoingNotification(state: FerroDropState) {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val title = when {
            state.tunnelState == "ACTIVE" && state.tunnelUrl.isNotBlank() ->
                "FerroDrop • Internet Tunnel Aktif"
            state.isHotspotRunning && state.hotspotSsid.isNotBlank() ->
                "FerroDrop • Hotspot Luring (${state.hotspotSsid})"
            state.url.isNotBlank() ->
                "FerroDrop Aktif • ${state.url}"
            else ->
                "FerroDrop Aktif"
        }
        val pinInfo = if (state.pinEnabled) " • PIN ${state.pinCode}" else ""
        val tunnelDetail = if (state.tunnelState == "ACTIVE" && state.tunnelUrl.isNotBlank()) {
            "${state.tunnelUrl} • "
        } else {
            ""
        }
        val content = "$tunnelDetail${state.sharedFiles.size} dibagikan • ${state.receivedFiles.size} diterima$pinInfo"
        mgr.notify(NOTIF_ID, buildNotification(title = title, content = content))
    }

    private fun buildNotification(title: String, content: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FerroDropService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    private fun ensureNotificationChannel() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "FerroDrop Wi-Fi Share",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps cross-platform Wi-Fi Drop HTTP & mDNS server active"
        }
        mgr.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        incrementalScanJob?.cancel()
        incrementalScanJob = null
        hotspotIpRefreshJob?.cancel()
        hotspotIpRefreshJob = null
        hotspotManager.stopHotspot()
        tunnelRequestGen.incrementAndGet()
        tunnelManager.stopTunnel()
        unregisterMdnsService()
        releaseMulticastLock()
        activeServer?.stop()
        activeServer = null
        serviceScope.cancel()
        _state.update {
            it.copy(
                isRunning = false,
                url = "",
                alternateUrls = emptyList(),
                port = 0,
                activeConnections = 0,
                isHotspotRunning = false,
                hotspotSsid = "",
                hotspotPassword = "",
                hotspotWifiQr = "",
                hotspotError = null,
                tunnelState = "IDLE",
                tunnelUrl = "",
                tunnelProviderLabel = "",
                tunnelIsPublicFree = false,
                tunnelError = null
            )
        }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "ferrofiles_ferrodrop"
        private const val NOTIF_ID = 4402
        private const val INDEX_REFRESH_DEBOUNCE_MS = 1200L

        private const val ACTION_START = "com.ferrofiles.app.action.FERRODROP_START"
        private const val ACTION_STOP = "com.ferrofiles.app.action.FERRODROP_STOP"
        private const val ACTION_REFRESH_NOTIFICATION = "com.ferrofiles.app.action.FERRODROP_REFRESH_NOTIF"

        @Volatile
        private var activeServer: FerroDropServer? = null

        @Volatile
        private var appContextRef: Context? = null

        @Volatile
        private var registeredServiceName: String? = null

        private val companionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val clientBytesSentCounter = AtomicLong(0L)
        private val hotspotManager = OfflineHotspotManager()
        private val tunnelManager = FerroDropTunnelManager()
        private val tunnelRequestGen = AtomicLong(0L)
        private var hotspotIpRefreshJob: Job? = null
        private var cloudUploadJob: Job? = null

        // Serialized mDNS peer discovery state
        private var discoveryNsdManager: NsdManager? = null
        private var discoveryListener: NsdManager.DiscoveryListener? = null
        private var discoveryMulticastLock: WifiManager.MulticastLock? = null
        private val isDiscoveringFlag = AtomicBoolean(false)
        private val isResolvingFlag = AtomicBoolean(false)
        private val resolveQueue = ArrayDeque<NsdServiceInfo>()
        private val resolveLock = Any()

        private val _state = MutableStateFlow(FerroDropState())
        val state: StateFlow<FerroDropState> = _state.asStateFlow()

        fun start(context: Context, initialFiles: List<FerroFileEntry> = emptyList()) {
            appContextRef = context.applicationContext
            val dropDir = resolveDropDirectory(context)
            _state.update { prev ->
                val merged = mergeSharedItems(prev.sharedFiles, entriesToDropItems(initialFiles))
                prev.copy(
                    sharedFiles = merged,
                    dropDirectoryPath = prev.dropDirectoryPath.ifBlank { dropDir.absolutePath },
                    lastError = null
                )
            }
            activeServer?.setSharedFiles(_state.value.sharedFiles)
            loadExistingReceivedFiles(dropDir)

            val intent = Intent(context, FerroDropService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FerroDropService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }

        fun startPeerDiscovery(context: Context) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            if (isDiscoveringFlag.getAndSet(true)) return

            acquireDiscoveryMulticastLock(appCtx)
            val manager = appCtx.getSystemService(Context.NSD_SERVICE) as? NsdManager
            if (manager == null) {
                isDiscoveringFlag.set(false)
                releaseDiscoveryMulticastLock()
                _state.update { it.copy(isDiscoveringPeers = false, lastError = "NsdManager tidak tersedia") }
                return
            }
            discoveryNsdManager = manager

            synchronized(resolveLock) {
                resolveQueue.clear()
                isResolvingFlag.set(false)
            }
            _state.update { it.copy(isDiscoveringPeers = true, nearbyPeers = emptyList()) }

            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {
                    _state.update { it.copy(isDiscoveringPeers = true) }
                }

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    val type = serviceInfo.serviceType.orEmpty()
                    if (!type.contains("_ferrodrop._tcp")) return
                    val ownName = registeredServiceName
                    if (ownName != null && serviceInfo.serviceName == ownName) return

                    synchronized(resolveLock) {
                        if (resolveQueue.none { it.serviceName == serviceInfo.serviceName }) {
                            resolveQueue.addLast(serviceInfo)
                        }
                    }
                    pumpNextResolve()
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    val lostName = serviceInfo.serviceName ?: return
                    synchronized(resolveLock) {
                        resolveQueue.removeAll { it.serviceName == lostName }
                    }
                    _state.update { prev ->
                        prev.copy(nearbyPeers = prev.nearbyPeers.filterNot { it.serviceName == lostName })
                    }
                }

                override fun onDiscoveryStopped(serviceType: String) {
                    isDiscoveringFlag.set(false)
                    releaseDiscoveryMulticastLock()
                    _state.update { it.copy(isDiscoveringPeers = false) }
                }

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    isDiscoveringFlag.set(false)
                    releaseDiscoveryMulticastLock()
                    _state.update {
                        it.copy(
                            isDiscoveringPeers = false,
                            lastError = "Gagal memindai perangkat sekitar (NSD error $errorCode)"
                        )
                    }
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    isDiscoveringFlag.set(false)
                    releaseDiscoveryMulticastLock()
                    _state.update { it.copy(isDiscoveringPeers = false) }
                }
            }
            discoveryListener = listener

            runCatching {
                manager.discoverServices(FerroDropServer.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            }.onFailure { err ->
                isDiscoveringFlag.set(false)
                discoveryListener = null
                releaseDiscoveryMulticastLock()
                _state.update {
                    it.copy(
                        isDiscoveringPeers = false,
                        lastError = err.localizedMessage ?: "Gagal memulai radar FerroDrop"
                    )
                }
            }
        }

        fun stopPeerDiscovery() {
            val manager = discoveryNsdManager
            val listener = discoveryListener
            isDiscoveringFlag.set(false)
            synchronized(resolveLock) {
                resolveQueue.clear()
                isResolvingFlag.set(false)
            }
            if (manager != null && listener != null) {
                runCatching { manager.stopServiceDiscovery(listener) }
            }
            discoveryListener = null
            releaseDiscoveryMulticastLock()
            _state.update { it.copy(isDiscoveringPeers = false) }
        }

        @Suppress("DEPRECATION")
        private fun pumpNextResolve() {
            val manager = discoveryNsdManager ?: return
            val nextInfo: NsdServiceInfo
            synchronized(resolveLock) {
                if (!isDiscoveringFlag.get() || isResolvingFlag.get() || resolveQueue.isEmpty()) return
                nextInfo = resolveQueue.removeFirst()
                isResolvingFlag.set(true)
            }

            runCatching {
                manager.resolveService(nextInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        synchronized(resolveLock) { isResolvingFlag.set(false) }
                        pumpNextResolve()
                    }

                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        handleResolvedPeer(resolved)
                        synchronized(resolveLock) { isResolvingFlag.set(false) }
                        pumpNextResolve()
                    }
                })
            }.onFailure {
                synchronized(resolveLock) { isResolvingFlag.set(false) }
                pumpNextResolve()
            }
        }

        private fun handleResolvedPeer(resolved: NsdServiceInfo) {
            val hostAddr = extractBestPeerHost(resolved) ?: return
            val port = resolved.port
            if (port <= 0) return

            val svcName = resolved.serviceName.orEmpty().ifBlank { "FerroDrop-$hostAddr" }
            if (registeredServiceName != null && svcName == registeredServiceName) return

            val localPort = _state.value.port
            val selfIps = detectLanIpv4Addresses().map { it.ipAddress }.toHashSet()
            if (localPort > 0 && port == localPort && (hostAddr in selfIps || hostAddr == "127.0.0.1")) {
                return
            }

            val formattedHost = if (hostAddr.contains(':')) "[$hostAddr]" else hostAddr
            val attrPlatform = runCatching {
                resolved.attributes["platform"]?.toString(Charsets.UTF_8)?.trim()?.lowercase(Locale.US)
            }.getOrNull()
            val platform = when {
                !attrPlatform.isNullOrBlank() -> attrPlatform
                svcName.contains("iphone", ignoreCase = true) ||
                    svcName.contains("ipad", ignoreCase = true) ||
                    svcName.contains("ios", ignoreCase = true) -> "ios"
                svcName.contains("mac", ignoreCase = true) -> "mac"
                else -> "android"
            }
            val displayName = svcName.removePrefix("FerroFiles-").trim().ifBlank { svcName }
            val peer = FerroDropPeer(
                serviceName = svcName,
                displayName = displayName,
                host = hostAddr,
                port = port,
                url = "http://$formattedHost:$port",
                platform = platform
            )

            _state.update { prev ->
                val updated = (prev.nearbyPeers.filterNot { it.serviceName == peer.serviceName } + peer)
                    .sortedBy { it.displayName.lowercase(Locale.US) }
                prev.copy(nearbyPeers = updated)
            }
        }

        @Suppress("DEPRECATION")
        private fun extractBestPeerHost(resolved: NsdServiceInfo): String? {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val addrs = resolved.hostAddresses
                val ipv4 = addrs.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                val nonLoopback = addrs.firstOrNull { !it.isLoopbackAddress }
                val picked = ipv4 ?: nonLoopback ?: addrs.firstOrNull()
                if (picked != null) {
                    val raw = picked.hostAddress
                    if (!raw.isNullOrBlank()) {
                        return if (picked is Inet6Address) raw.substringBefore('%') else raw
                    }
                }
            }
            val legacy = resolved.host ?: return null
            val raw = legacy.hostAddress ?: return null
            return if (legacy is Inet6Address) raw.substringBefore('%') else raw
        }

        private fun acquireDiscoveryMulticastLock(context: Context) {
            runCatching {
                val wifi = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
                if (discoveryMulticastLock == null) {
                    discoveryMulticastLock = wifi.createMulticastLock("FerroDropDiscoveryLock").apply {
                        setReferenceCounted(false)
                    }
                }
                if (discoveryMulticastLock?.isHeld == false) {
                    discoveryMulticastLock?.acquire()
                }
            }
        }

        private fun releaseDiscoveryMulticastLock() {
            runCatching {
                if (discoveryMulticastLock?.isHeld == true) {
                    discoveryMulticastLock?.release()
                }
            }
            discoveryMulticastLock = null
        }

        fun sendQueueToPeer(peer: FerroDropPeer, pin: String? = null) {
            val queue = _state.value.sharedFiles
            if (queue.isEmpty()) {
                _state.update { it.copy(peerSendStatus = "Antrean kirim kosong. Tambahkan file terlebih dahulu.") }
                return
            }
            if (_state.value.isSendingToPeer) return

            val files = queue.map { File(it.path) }
            _state.update {
                it.copy(
                    isSendingToPeer = true,
                    pendingPinPeer = null,
                    peerSendStatus = null,
                    sendProgressText = "Menghubungkan ke ${peer.displayName}..."
                )
            }

            companionScope.launch {
                val result = FerroDropClient.sendFilesToPeer(
                    peerUrl = peer.url,
                    files = files,
                    pin = pin
                ) { done, total, currentName ->
                    _state.update {
                        it.copy(sendProgressText = "Mengirim $done/$total: $currentName")
                    }
                }

                when (result) {
                    is SendResult.Success -> {
                        val totalClientSent = clientBytesSentCounter.addAndGet(result.bytesSent)
                        val serverSent = activeServer?.bytesSent ?: 0L
                        _state.update {
                            it.copy(
                                isSendingToPeer = false,
                                sendProgressText = null,
                                pendingPinPeer = null,
                                bytesSent = serverSent + totalClientSent,
                                peerSendStatus = "Berhasil mengirim ${result.sentCount} file ke ${peer.displayName}"
                            )
                        }
                    }

                    is SendResult.PinRequired -> {
                        _state.update {
                            it.copy(
                                isSendingToPeer = false,
                                sendProgressText = null,
                                pendingPinPeer = peer,
                                peerSendStatus = if (pin.isNullOrBlank()) null else "PIN tidak cocok untuk ${peer.displayName}"
                            )
                        }
                    }

                    is SendResult.Error -> {
                        _state.update {
                            it.copy(
                                isSendingToPeer = false,
                                sendProgressText = null,
                                peerSendStatus = result.message
                            )
                        }
                    }
                }
            }
        }

        fun dismissPinPrompt() {
            _state.update { it.copy(pendingPinPeer = null) }
        }

        fun clearPeerSendStatus() {
            _state.update { it.copy(peerSendStatus = null) }
        }

        fun addFiles(entries: List<FerroFileEntry>) {
            val items = entriesToDropItems(entries)
            if (items.isEmpty()) return
            addSharedItems(items)
        }

        fun addFilePaths(paths: List<String>) {
            val items = paths.mapNotNull { path ->
                val file = File(path)
                if (!file.exists() || !file.isFile) return@mapNotNull null
                val mime = inferMimeType(file.name)
                SharedDropItem(
                    id = stableIdForPath(file.absolutePath),
                    name = file.name,
                    path = file.absolutePath,
                    sizeBytes = file.length(),
                    mimeType = mime,
                    category = inferCategoryLabel(file.name, mime)
                )
            }
            addSharedItems(items)
        }

        fun addSharedItems(items: List<SharedDropItem>) {
            if (items.isEmpty()) return
            _state.update { prev ->
                prev.copy(sharedFiles = mergeSharedItems(prev.sharedFiles, items))
            }
            syncServerAndNotification()
        }

        fun removeFile(id: String) {
            _state.update { prev ->
                prev.copy(sharedFiles = prev.sharedFiles.filterNot { it.id == id })
            }
            syncServerAndNotification()
        }

        fun clearQueue() {
            _state.update { prev ->
                prev.copy(sharedFiles = emptyList())
            }
            syncServerAndNotification()
        }

        fun regeneratePin() {
            val nextPin = FerroDropServer.generatePin()
            _state.update { prev ->
                prev.copy(pinCode = nextPin)
            }
            activeServer?.setPin(_state.value.pinEnabled, nextPin)
            notifyRefreshIfRunning()
        }

        fun togglePin(enabled: Boolean = !_state.value.pinEnabled) {
            val tunnelBusy = _state.value.tunnelState == "ACTIVE" || _state.value.tunnelState == "CONNECTING"
            val currentPin = _state.value.pinCode.ifBlank { FerroDropServer.generatePin() }
            if (!enabled && tunnelBusy) {
                _state.update { prev ->
                    prev.copy(
                        pinEnabled = true,
                        pinCode = currentPin,
                        peerSendStatus = "PIN 4-digit wajib aktif saat Internet Tunnel menyala"
                    )
                }
                activeServer?.setPin(true, currentPin)
                notifyRefreshIfRunning()
                return
            }
            _state.update { prev ->
                prev.copy(pinEnabled = enabled, pinCode = currentPin)
            }
            activeServer?.setPin(enabled, currentPin)
            notifyRefreshIfRunning()
        }

        fun startOfflineHotspot(context: Context) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            _state.update { it.copy(hotspotError = null) }

            companionScope.launch {
                val port = ensureServerRunningAndAwaitPort(appCtx)
                if (port == null || port <= 0) {
                    _state.update {
                        it.copy(
                            isHotspotRunning = false,
                            hotspotError = "Server lokal FerroDrop belum siap. Coba nyalakan kembali."
                        )
                    }
                    return@launch
                }

                hotspotManager.startHotspot(
                    context = appCtx,
                    listener = object : OfflineHotspotManager.HotspotListener {
                        override fun onHotspotStarted(credentials: HotspotCredentials) {
                            _state.update {
                                it.copy(
                                    isHotspotRunning = true,
                                    hotspotSsid = credentials.ssid,
                                    hotspotPassword = credentials.passphrase,
                                    hotspotWifiQr = credentials.wifiQrPayload,
                                    hotspotError = null
                                )
                            }
                            refreshServerUrls(preferHotspot = true)
                            hotspotIpRefreshJob?.cancel()
                            hotspotIpRefreshJob = companionScope.launch {
                                delay(600)
                                if (_state.value.isHotspotRunning) {
                                    refreshServerUrls(preferHotspot = true)
                                }
                                val foundHotspotIp = detectLanIpv4Addresses(preferHotspot = true)
                                    .any { it.priority < 0 }
                                if (!foundHotspotIp && _state.value.isHotspotRunning) {
                                    delay(1200)
                                    if (_state.value.isHotspotRunning) {
                                        refreshServerUrls(preferHotspot = true)
                                    }
                                }
                            }
                        }

                        override fun onHotspotStopped(reason: String?) {
                            hotspotIpRefreshJob?.cancel()
                            hotspotIpRefreshJob = null
                            _state.update {
                                it.copy(
                                    isHotspotRunning = false,
                                    hotspotSsid = "",
                                    hotspotPassword = "",
                                    hotspotWifiQr = ""
                                )
                            }
                            refreshServerUrls(preferHotspot = false)
                        }

                        override fun onHotspotFailed(message: String, reasonCode: Int?) {
                            hotspotIpRefreshJob?.cancel()
                            hotspotIpRefreshJob = null
                            _state.update {
                                it.copy(
                                    isHotspotRunning = false,
                                    hotspotSsid = "",
                                    hotspotPassword = "",
                                    hotspotWifiQr = "",
                                    hotspotError = message
                                )
                            }
                            refreshServerUrls(preferHotspot = false)
                        }
                    }
                )
            }
        }

        fun stopOfflineHotspot() {
            hotspotIpRefreshJob?.cancel()
            hotspotIpRefreshJob = null
            hotspotManager.stopHotspot()
            _state.update {
                it.copy(
                    isHotspotRunning = false,
                    hotspotSsid = "",
                    hotspotPassword = "",
                    hotspotWifiQr = "",
                    hotspotError = null
                )
            }
            refreshServerUrls(preferHotspot = false)
        }

        fun startPinggyTunnel(context: Context, customToken: String? = null) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            val reqGen = tunnelRequestGen.incrementAndGet()
            val enforcedPin = enforcePinEnabledBeforeTunnel()

            _state.update {
                it.copy(
                    tunnelState = "CONNECTING",
                    tunnelUrl = "",
                    tunnelProviderLabel = if (customToken.isNullOrBlank()) "Pinggy Public (Gratis)" else "Pinggy Pro",
                    tunnelIsPublicFree = customToken.isNullOrBlank(),
                    tunnelError = null
                )
            }

            companionScope.launch {
                val port = ensureServerRunningAndAwaitPort(appCtx)
                if (reqGen != tunnelRequestGen.get()) return@launch
                if (port == null || port <= 0) {
                    _state.update {
                        it.copy(
                            tunnelState = "ERROR",
                            tunnelUrl = "",
                            tunnelError = "Gagal memulai server lokal FerroDrop untuk tunnel"
                        )
                    }
                    return@launch
                }
                activeServer?.setPin(true, enforcedPin)
                tunnelManager.startPinggyTunnel(
                    localPort = port,
                    token = customToken?.trim()?.takeIf { it.isNotEmpty() },
                    listener = createTunnelListener(reqGen)
                )
            }
        }

        fun startCustomSshTunnel(
            context: Context,
            config: RemoteServerConfig,
            remotePort: Int = FerroDropTunnelManager.DEFAULT_CUSTOM_REMOTE_PORT
        ) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            val reqGen = tunnelRequestGen.incrementAndGet()
            val enforcedPin = enforcePinEnabledBeforeTunnel()
            val label = config.name.trim().ifBlank { config.hostOrEndpoint }.let { "SSH VPS • $it" }

            _state.update {
                it.copy(
                    tunnelState = "CONNECTING",
                    tunnelUrl = "",
                    tunnelProviderLabel = label,
                    tunnelIsPublicFree = false,
                    tunnelError = null
                )
            }

            companionScope.launch {
                val port = ensureServerRunningAndAwaitPort(appCtx)
                if (reqGen != tunnelRequestGen.get()) return@launch
                if (port == null || port <= 0) {
                    _state.update {
                        it.copy(
                            tunnelState = "ERROR",
                            tunnelUrl = "",
                            tunnelError = "Gagal memulai server lokal FerroDrop untuk tunnel SSH"
                        )
                    }
                    return@launch
                }
                activeServer?.setPin(true, enforcedPin)
                tunnelManager.startCustomSshTunnel(
                    localPort = port,
                    config = config,
                    remotePort = remotePort,
                    listener = createTunnelListener(reqGen)
                )
            }
        }

        fun stopTunnel() {
            tunnelRequestGen.incrementAndGet()
            tunnelManager.stopTunnel()
            _state.update {
                it.copy(
                    tunnelState = "IDLE",
                    tunnelUrl = "",
                    tunnelProviderLabel = "",
                    tunnelIsPublicFree = false,
                    tunnelError = null
                )
            }
            notifyRefreshIfRunning()
        }

        fun uploadQueueToCloud(config: RemoteServerConfig) {
            val items = _state.value.sharedFiles
            if (items.isEmpty()) {
                _state.update {
                    it.copy(
                        isCloudUploading = false,
                        cloudProgressText = "",
                        cloudError = "Antrean kirim kosong. Tambahkan file terlebih dahulu."
                    )
                }
                return
            }
            if (_state.value.isCloudUploading) return

            _state.update {
                it.copy(
                    isCloudUploading = true,
                    cloudProgressText = "Menghubungkan ke ${config.name.ifBlank { config.protocol.label }}...",
                    cloudLastSummary = null,
                    cloudError = null
                )
            }

            cloudUploadJob = companionScope.launch {
                val result = FerroDropCloudDrop.uploadQueueToRemote(
                    config = config,
                    items = items
                ) { done, total, currentName ->
                    _state.update {
                        it.copy(cloudProgressText = "Mengunggah $done/$total: $currentName")
                    }
                }
                result.fold(
                    onSuccess = { summary ->
                        _state.update {
                            it.copy(
                                isCloudUploading = false,
                                cloudProgressText = "",
                                cloudLastSummary = summary,
                                cloudError = null
                            )
                        }
                    },
                    onFailure = { err ->
                        _state.update {
                            it.copy(
                                isCloudUploading = false,
                                cloudProgressText = "",
                                cloudError = err.localizedMessage?.takeIf { m -> m.isNotBlank() }
                                    ?: "Gagal mengunggah antrean ke server remote"
                            )
                        }
                    }
                )
            }
        }

        private fun enforcePinEnabledBeforeTunnel(): String {
            val activePin = _state.value.pinCode.ifBlank { FerroDropServer.generatePin() }
            _state.update { prev ->
                prev.copy(pinEnabled = true, pinCode = activePin)
            }
            activeServer?.setPin(true, activePin)
            notifyRefreshIfRunning()
            return activePin
        }

        private suspend fun ensureServerRunningAndAwaitPort(context: Context): Int? {
            val existing = activeServer
            if (existing != null && existing.isRunning && existing.boundPort > 0) {
                return existing.boundPort
            }
            start(context)
            repeat(100) {
                val srv = activeServer
                if (srv != null && srv.isRunning && srv.boundPort > 0) {
                    return srv.boundPort
                }
                delay(50)
            }
            return activeServer?.takeIf { it.isRunning && it.boundPort > 0 }?.boundPort
        }

        private fun refreshServerUrls(preferHotspot: Boolean) {
            val srv = activeServer ?: return
            if (!srv.isRunning || srv.boundPort <= 0) return
            val urls = srv.allLanUrls(preferHotspot = preferHotspot)
            val primary = srv.primaryLanUrl(preferHotspot = preferHotspot)
            _state.update {
                it.copy(
                    url = primary,
                    alternateUrls = urls.drop(1),
                    port = srv.boundPort
                )
            }
            notifyRefreshIfRunning()
        }

        private fun createTunnelListener(requestGeneration: Long): TunnelListener =
            object : TunnelListener {
                override fun onConnecting() {
                    if (requestGeneration != tunnelRequestGen.get()) return
                    _state.update {
                        it.copy(
                            tunnelState = "CONNECTING",
                            tunnelError = null
                        )
                    }
                    notifyRefreshIfRunning()
                }

                override fun onConnected(url: String, providerLabel: String, isPublicFree: Boolean) {
                    if (requestGeneration != tunnelRequestGen.get()) return
                    _state.update {
                        it.copy(
                            tunnelState = "ACTIVE",
                            tunnelUrl = url,
                            tunnelProviderLabel = providerLabel,
                            tunnelIsPublicFree = isPublicFree,
                            tunnelError = null
                        )
                    }
                    notifyRefreshIfRunning()
                }

                override fun onError(message: String) {
                    if (requestGeneration != tunnelRequestGen.get()) return
                    _state.update {
                        it.copy(
                            tunnelState = "ERROR",
                            tunnelUrl = "",
                            tunnelError = message
                        )
                    }
                    notifyRefreshIfRunning()
                }

                override fun onClosed(reason: String) {
                    if (requestGeneration != tunnelRequestGen.get()) return
                    _state.update { prev ->
                        val keepError = prev.tunnelState == "ERROR"
                        prev.copy(
                            tunnelState = if (keepError) "ERROR" else "IDLE",
                            tunnelUrl = "",
                            tunnelProviderLabel = if (keepError) prev.tunnelProviderLabel else "",
                            tunnelIsPublicFree = if (keepError) prev.tunnelIsPublicFree else false
                        )
                    }
                    notifyRefreshIfRunning()
                }
            }

        fun refreshReceivedFiles(context: Context? = appContextRef) {
            val dropDir = resolveDropDirectory(context)
            _state.update { it.copy(dropDirectoryPath = dropDir.absolutePath) }
            loadExistingReceivedFiles(dropDir)
        }

        fun resolveDropDirectory(context: Context? = appContextRef): File {
            val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val preferred = File(publicDownloads, "FerroFiles Drop")
            if ((preferred.exists() || preferred.mkdirs()) && preferred.canWrite()) {
                return preferred
            }
            val fallbackBase = context?.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: context?.filesDir
                ?: publicDownloads
            return File(fallbackBase, "FerroFiles Drop").apply { mkdirs() }
        }

        private fun loadExistingReceivedFiles(dropDir: File) {
            if (!dropDir.exists() || !dropDir.isDirectory) return
            val existingOnDisk = dropDir.listFiles()
                ?.asSequence()
                ?.filter { it.isFile && !it.name.startsWith(".part_") && !it.name.startsWith(".") }
                ?.sortedByDescending { it.lastModified() }
                ?.map { f ->
                    ReceivedDropFile(
                        id = stableIdForPath(f.absolutePath),
                        name = f.name,
                        path = f.absolutePath,
                        sizeBytes = f.length(),
                        mimeType = inferMimeType(f.name),
                        receivedAtEpochMs = f.lastModified()
                    )
                }
                ?.toList()
                ?: emptyList()

            if (existingOnDisk.isNotEmpty()) {
                _state.update { prev ->
                    val merged = (prev.receivedFiles + existingOnDisk)
                        .distinctBy { it.path }
                        .sortedByDescending { it.receivedAtEpochMs }
                    prev.copy(receivedFiles = merged)
                }
            }
        }

        private fun syncServerAndNotification() {
            activeServer?.setSharedFiles(_state.value.sharedFiles)
            notifyRefreshIfRunning()
        }

        private fun notifyRefreshIfRunning() {
            val ctx = appContextRef ?: return
            if (_state.value.isRunning) {
                val intent = Intent(ctx, FerroDropService::class.java).apply {
                    action = ACTION_REFRESH_NOTIFICATION
                }
                runCatching { ctx.startService(intent) }
            }
        }

        private fun entriesToDropItems(entries: List<FerroFileEntry>): List<SharedDropItem> =
            entries
                .filter { !it.isDirectory }
                .mapNotNull { entry ->
                    val file = File(entry.path)
                    if (!file.exists() || !file.isFile) return@mapNotNull null
                    val mime = entry.mimeType.ifBlank { inferMimeType(entry.name) }
                    SharedDropItem(
                        id = stableIdForPath(file.absolutePath),
                        name = entry.name.ifBlank { file.name },
                        path = file.absolutePath,
                        sizeBytes = if (entry.sizeBytes > 0L) entry.sizeBytes else file.length(),
                        mimeType = mime,
                        category = inferCategoryLabel(entry.name, mime)
                    )
                }

        private fun mergeSharedItems(
            current: List<SharedDropItem>,
            incoming: List<SharedDropItem>
        ): List<SharedDropItem> {
            if (incoming.isEmpty()) return current
            val byPath = LinkedHashMap<String, SharedDropItem>()
            current.forEach { byPath[it.path] = it }
            incoming.forEach { byPath[it.path] = it }
            return byPath.values.toList()
        }

        private fun stableIdForPath(path: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(path.toByteArray(Charsets.UTF_8))
            return digest.take(8).joinToString("") { "%02x".format(it) }
        }
    }
}

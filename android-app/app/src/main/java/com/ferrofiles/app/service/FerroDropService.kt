package com.ferrofiles.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Log
import android.util.LruCache
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ferrofiles.app.MainActivity
import com.ferrofiles.app.R
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.remote.RemoteServerConfig
import com.ferrofiles.app.share.BleControlHandler
import com.ferrofiles.app.share.BleHotspotResponse
import com.ferrofiles.app.share.BleProximityManager
import com.ferrofiles.app.share.BleProximityResult
import com.ferrofiles.app.share.CloudDropSummary
import com.ferrofiles.app.share.ConnectedClientSnapshot
import com.ferrofiles.app.share.DownloadResult
import com.ferrofiles.app.share.FerroDropClient
import com.ferrofiles.app.share.FerroDropCloudDrop
import com.ferrofiles.app.share.FerroDropPeer
import com.ferrofiles.app.share.FerroDropServer
import com.ferrofiles.app.share.FerroDropServerListener
import com.ferrofiles.app.share.FerroDropTunnelManager
import com.ferrofiles.app.share.HotspotCredentials
import com.ferrofiles.app.share.HotspotJoinResult
import com.ferrofiles.app.share.ManifestResult
import com.ferrofiles.app.share.OfflineHotspotManager
import com.ferrofiles.app.share.PairPollResult
import com.ferrofiles.app.share.PairRequestRecord
import com.ferrofiles.app.share.PeerRemoteFile
import com.ferrofiles.app.share.ReceivedDropFile
import com.ferrofiles.app.share.ResolvedTransportKind
import com.ferrofiles.app.share.ScopedPeerConnection
import com.ferrofiles.app.share.SendResult
import com.ferrofiles.app.share.SharedDropItem
import com.ferrofiles.app.share.SmartConnectOutcome
import com.ferrofiles.app.share.SmartDropParseResult
import com.ferrofiles.app.share.SmartDropPayload
import com.ferrofiles.app.share.SmartTransferOrchestrator
import com.ferrofiles.app.share.TunnelListener
import com.ferrofiles.app.share.buildHotspotCandidateUrls
import com.ferrofiles.app.share.decodeSmartDropQr
import com.ferrofiles.app.share.detectLanIpv4Addresses
import com.ferrofiles.app.share.encodeSmartDropQr
import com.ferrofiles.app.share.ensureUniqueFile
import com.ferrofiles.app.share.generateSmartSessionId
import com.ferrofiles.app.share.inferCategoryLabel
import com.ferrofiles.app.share.inferMimeType
import com.ferrofiles.app.share.isHotspotCandidateAddress
import com.ferrofiles.app.share.payloadFromWebUrl
import com.ferrofiles.app.share.sanitizeUploadFilename
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class ConnectedPeerUiState(
    val deviceName: String,
    val transportKind: ResolvedTransportKind,
    val baseUrl: String,
    val pinRequired: Boolean,
    val pinUsed: String?,
    val files: List<PeerRemoteFile>,
    val isBusy: Boolean = false,
    val progressText: String = "",
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val manualWifiFallback: SmartConnectOutcome.ManualWifiFallbackRequired? = null,
    val needsPinPrompt: Boolean = false,
    val incomingOfferCount: Int = 0,
    val incomingOfferSeq: Long = 0L
)

data class NearbyBlePeer(
    val address: String,
    val deviceName: String,
    val rssi: Int,
    val sessionIdHint: String? = null,
    val lanUrlHint: String? = null
)

data class IncomingPairRequestUiState(
    val id: String,
    val requesterName: String,
    val transportLabel: String,
    val isBle: Boolean
)

data class ConnectedClientUiState(
    val clientId: String,
    val deviceName: String,
    val transportLabel: String,
    val sharedFiles: List<PeerRemoteFile>,
    val pendingPullIds: List<String> = emptyList(),
    val statusMessage: String? = null
)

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
    val nearbyBlePeers: List<NearbyBlePeer> = emptyList(),
    val isDiscoveringPeers: Boolean = false,
    val isScanningBlePeers: Boolean = false,
    val isSendingToPeer: Boolean = false,
    val sendProgressText: String? = null,
    val peerSendStatus: String? = null,
    val pendingPinPeer: FerroDropPeer? = null,
    val incomingPairRequest: IncomingPairRequestUiState? = null,
    val outgoingPairStep: String = "",
    val connectedClients: List<ConnectedClientUiState> = emptyList(),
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
    val cloudError: String? = null,
    // Batch 10 Smart Auto Mode (BLE + Smart QR + Auto AP/Tunnel + Receiver)
    val smartAutoEnabled: Boolean = false,
    val smartSessionId: String = "",
    val smartBleActive: Boolean = false,
    val smartBleStatus: String = "",
    val smartQrString: String = "",
    val isWifiConnected: Boolean = false,
    val hasInternet: Boolean = false,
    val smartAutoIncludeTunnel: Boolean = true,
    val smartConnectStep: String = "",
    val connectedPeer: ConnectedPeerUiState? = null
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
                ).withSyncedSmartQr()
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
                        bytesReceived = totalReceived + clientBytesReceivedCounter.get()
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

            override fun onIncomingPairRequest(request: PairRequestRecord) {
                Log.d("FerroDrop", "Incoming HTTP pair request id=${request.requestId} from=${request.requesterName}")
                _state.update {
                    it.copy(
                        incomingPairRequest = IncomingPairRequestUiState(
                            id = request.requestId,
                            requesterName = request.requesterName,
                            transportLabel = request.transportLabel,
                            isBle = false
                        )
                    )
                }
            }

            override fun onPairRequestCancelled(requestId: String) {
                Log.d("FerroDrop", "Incoming pair cancelled/expired id=$requestId")
                _state.update { cur ->
                    if (cur.incomingPairRequest?.id == requestId) cur.copy(incomingPairRequest = null) else cur
                }
            }

            override fun onConnectedClientsChanged(clients: List<ConnectedClientSnapshot>) {
                _state.update { prev ->
                    prev.copy(
                        connectedClients = clients.map { c ->
                            ConnectedClientUiState(
                                clientId = c.clientId,
                                deviceName = c.deviceName,
                                transportLabel = c.transportLabel,
                                sharedFiles = c.sharedFiles,
                                pendingPullIds = c.pendingPullIds
                            )
                        }
                    )
                }
            }

            override fun onServerError(message: String) {
                _state.update { it.copy(lastError = message) }
            }
        }

        val snapshot = _state.value
        val deviceLabel = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android Device"
        val appCtxForThumbs = applicationContext
        val server = FerroDropServer(
            dropDirectory = dropDir,
            deviceName = deviceLabel,
            preferredPort = FerroDropServer.DEFAULT_PORT,
            initialPinEnabled = snapshot.pinEnabled,
            initialPinCode = snapshot.pinCode,
            listener = listener,
            thumbnailProvider = { item -> buildCachedThumbnailJpeg(appCtxForThumbs, item) }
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
                ).withSyncedSmartQr()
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
        smartAutoGeneration.incrementAndGet()
        smartConnectGeneration.incrementAndGet()
        smartConnectJob?.cancel()
        smartConnectJob = null
        smartDownloadJob?.cancel()
        smartDownloadJob = null
        bleProximityManager.stop()
        closeActiveScopedConnection()
        lastSmartPayload = null
        hotspotManager.stopHotspot()
        tunnelRequestGen.incrementAndGet()
        tunnelManager.stopTunnel()
        notifyTunnelWaiters()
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
                tunnelError = null,
                smartAutoEnabled = false,
                smartSessionId = "",
                smartBleActive = false,
                smartBleStatus = "",
                smartQrString = "",
                smartConnectStep = "",
                connectedPeer = null,
                incomingPairRequest = null,
                outgoingPairStep = "",
                connectedClients = emptyList()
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
            state.smartAutoEnabled ->
                "FerroDrop • Smart Auto Aktif"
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
        smartAutoGeneration.incrementAndGet()
        smartConnectGeneration.incrementAndGet()
        smartConnectJob?.cancel()
        smartConnectJob = null
        smartDownloadJob?.cancel()
        smartDownloadJob = null
        bleProximityManager.stop()
        closeActiveScopedConnection()
        lastSmartPayload = null
        hotspotManager.stopHotspot()
        tunnelRequestGen.incrementAndGet()
        tunnelManager.stopTunnel()
        notifyTunnelWaiters()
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
                tunnelError = null,
                smartAutoEnabled = false,
                smartSessionId = "",
                smartBleActive = false,
                smartBleStatus = "",
                smartQrString = "",
                smartConnectStep = "",
                connectedPeer = null,
                incomingPairRequest = null,
                outgoingPairStep = "",
                connectedClients = emptyList()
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
        private val clientBytesReceivedCounter = AtomicLong(0L)
        private val hotspotManager = OfflineHotspotManager()
        private val tunnelManager = FerroDropTunnelManager()
        private val bleProximityManager = BleProximityManager()
        private val tunnelRequestGen = AtomicLong(0L)
        private val smartAutoGeneration = AtomicLong(0L)
        private val smartConnectGeneration = AtomicLong(0L)
        private val tunnelWaitLatches = CopyOnWriteArrayList<CountDownLatch>()
        private var hotspotIpRefreshJob: Job? = null
        private var cloudUploadJob: Job? = null
        private var smartConnectJob: Job? = null
        private var smartDownloadJob: Job? = null
        private var sessionSyncJob: Job? = null
        private var bleScanJob: Job? = null
        private var outgoingPairJob: Job? = null
        private val outgoingPairGeneration = AtomicLong(0L)
        private val localClientId: String = UUID.randomUUID().toString()
        @Volatile
        private var dismissedOfferSeq: Long = 0L

        private val thumbByteCache = object : LruCache<String, ByteArray>(4 * 1024 * 1024) {
            override fun sizeOf(key: String, value: ByteArray): Int = value.size
        }

        private class PendingBlePairHolder(
            val id: String,
            val latch: CountDownLatch = CountDownLatch(1),
            val approved: AtomicBoolean = AtomicBoolean(false),
            val resolved: AtomicBoolean = AtomicBoolean(false)
        )
        @Volatile
        private var pendingBlePair: PendingBlePairHolder? = null

        @Volatile
        private var activeScopedConnection: ScopedPeerConnection? = null

        @Volatile
        private var lastSmartPayload: SmartDropPayload? = null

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
            if (activeServer?.getConnectedClientsSnapshot()?.isNotEmpty() == true) {
                activeServer?.bumpHostOffer(items.size)
            }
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
                prev.copy(pinCode = nextPin).withSyncedSmartQr()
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
                    ).withSyncedSmartQr()
                }
                activeServer?.setPin(true, currentPin)
                notifyRefreshIfRunning()
                return
            }
            _state.update { prev ->
                prev.copy(pinEnabled = enabled, pinCode = currentPin).withSyncedSmartQr()
            }
            activeServer?.setPin(enabled, currentPin)
            notifyRefreshIfRunning()
        }

        fun startOfflineHotspot(context: Context) {
            startOfflineHotspotInternal(context)
        }

        private fun startOfflineHotspotInternal(
            context: Context,
            onStartedReady: ((HotspotCredentials, String) -> Unit)? = null,
            onFailure: ((String) -> Unit)? = null
        ) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            _state.update { it.copy(hotspotError = null) }

            companionScope.launch {
                val port = ensureServerRunningAndAwaitPort(appCtx)
                if (port == null || port <= 0) {
                    val errMsg = "Server lokal FerroDrop belum siap. Coba nyalakan kembali."
                    _state.update {
                        it.copy(
                            isHotspotRunning = false,
                            hotspotError = errMsg
                        ).withSyncedSmartQr()
                    }
                    onFailure?.invoke(errMsg)
                    return@launch
                }

                val preHotspotIps = detectLanIpv4Addresses(preferHotspot = false)
                    .map { it.ipAddress }
                    .toHashSet()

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
                                ).withSyncedSmartQr()
                            }
                            hotspotIpRefreshJob?.cancel()
                            hotspotIpRefreshJob = companionScope.launch {
                                repeat(30) {
                                    if (!_state.value.isHotspotRunning) return@launch
                                    val addrs = detectLanIpv4Addresses(preferHotspot = true)
                                    val hotspotAddr = addrs.firstOrNull { addr ->
                                        addr.priority < 0 ||
                                            isHotspotCandidateAddress(
                                                addr.interfaceName,
                                                addr.ipAddress,
                                                addr.isSiteLocal
                                            ) ||
                                            addr.ipAddress !in preHotspotIps
                                    }
                                    if (hotspotAddr != null) {
                                        refreshServerUrls(preferHotspot = true)
                                        val primary = activeServer?.primaryLanUrl(preferHotspot = true).orEmpty()
                                        val resolvedUrl = if (primary.contains(hotspotAddr.ipAddress)) {
                                            primary
                                        } else {
                                            "http://${hotspotAddr.ipAddress}:$port"
                                        }
                                        Log.d("FerroDrop", "Hotspot AP ready ssid=${credentials.ssid} iface=${hotspotAddr.interfaceName} url=$resolvedUrl")
                                        onStartedReady?.invoke(credentials, resolvedUrl)
                                        return@launch
                                    }
                                    delay(200)
                                }
                                if (_state.value.isHotspotRunning) {
                                    refreshServerUrls(preferHotspot = true)
                                    val fallbackUrl = activeServer?.primaryLanUrl(preferHotspot = true)
                                        ?.takeUnless { isLoopbackServerUrl(it) }
                                        .orEmpty()
                                    Log.w("FerroDrop", "Hotspot AP IP wait elapsed; fallbackUrl=$fallbackUrl")
                                    onStartedReady?.invoke(credentials, fallbackUrl)
                                } else {
                                    onFailure?.invoke("Hotspot Luring berhenti sebelum siap.")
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
                                ).withSyncedSmartQr()
                            }
                            refreshServerUrls(preferHotspot = false)
                            onFailure?.invoke(reason ?: "Hotspot Luring dihentikan.")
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
                                ).withSyncedSmartQr()
                            }
                            refreshServerUrls(preferHotspot = false)
                            onFailure?.invoke(message)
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
                ).withSyncedSmartQr()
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
                ).withSyncedSmartQr()
            }
            notifyTunnelWaiters()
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
                prev.copy(pinEnabled = true, pinCode = activePin).withSyncedSmartQr()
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
                ).withSyncedSmartQr()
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
                        ).withSyncedSmartQr()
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
                        ).withSyncedSmartQr()
                    }
                    notifyTunnelWaiters()
                    notifyRefreshIfRunning()
                }

                override fun onError(message: String) {
                    if (requestGeneration != tunnelRequestGen.get()) return
                    _state.update {
                        it.copy(
                            tunnelState = "ERROR",
                            tunnelUrl = "",
                            tunnelError = message
                        ).withSyncedSmartQr()
                    }
                    notifyTunnelWaiters()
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
                        ).withSyncedSmartQr()
                    }
                    notifyTunnelWaiters()
                    notifyRefreshIfRunning()
                }
            }

        private fun notifyTunnelWaiters() {
            tunnelWaitLatches.forEach { it.countDown() }
        }

        fun setSmartAutoIncludeTunnel(context: Context, includeTunnel: Boolean) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            _state.update {
                it.copy(smartAutoIncludeTunnel = includeTunnel).withSyncedSmartQr()
            }
            if (!_state.value.smartAutoEnabled) return

            if (includeTunnel && _state.value.hasInternet) {
                togglePin(true)
                val ts = _state.value.tunnelState
                if (ts != "ACTIVE" && ts != "CONNECTING") {
                    startPinggyTunnel(appCtx)
                }
            } else if (!includeTunnel) {
                val ts = _state.value.tunnelState
                if (ts == "ACTIVE" || ts == "CONNECTING") {
                    stopTunnel()
                }
            }
        }

        fun startSmartAuto(context: Context) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            val gen = smartAutoGeneration.incrementAndGet()
            val sessionId = generateSmartSessionId()
            val (wifiConnected, internetAvailable) = inspectNetworkCapabilities(appCtx)
            val includeTunnel = _state.value.smartAutoIncludeTunnel

            _state.update {
                it.copy(
                    smartAutoEnabled = true,
                    smartSessionId = sessionId,
                    smartBleActive = false,
                    smartBleStatus = "Menyiapkan Smart Auto...",
                    isWifiConnected = wifiConnected,
                    hasInternet = internetAvailable
                ).withSyncedSmartQr()
            }

            companionScope.launch {
                val port = ensureServerRunningAndAwaitPort(appCtx)
                if (gen != smartAutoGeneration.get()) return@launch
                if (port == null || port <= 0) {
                    _state.update {
                        it.copy(
                            smartAutoEnabled = false,
                            smartSessionId = "",
                            smartBleActive = false,
                            smartBleStatus = "",
                            smartQrString = "",
                            lastError = "Gagal memulai server lokal FerroDrop."
                        )
                    }
                    return@launch
                }

                _state.update { it.withSyncedSmartQr() }

                if (!wifiConnected && !internetAvailable && !_state.value.isHotspotRunning) {
                    startOfflineHotspotInternal(appCtx)
                } else if (internetAvailable && includeTunnel) {
                    togglePin(true)
                    val ts = _state.value.tunnelState
                    if (ts != "ACTIVE" && ts != "CONNECTING") {
                        startPinggyTunnel(appCtx)
                    }
                }

                startBleAdvertisingIfReady(appCtx, sessionId, gen)
            }
        }

        fun stopSmartAuto() {
            smartAutoGeneration.incrementAndGet()
            bleProximityManager.stop()
            _state.update {
                it.copy(
                    smartAutoEnabled = false,
                    smartSessionId = "",
                    smartBleActive = false,
                    smartBleStatus = "",
                    smartQrString = ""
                )
            }
            notifyRefreshIfRunning()
        }

        fun refreshSmartBleIfEnabled(context: Context) {
            val appCtx = context.applicationContext
            val st = _state.value
            if (!st.smartAutoEnabled || st.smartSessionId.isBlank() || st.smartBleActive) return
            startBleAdvertisingIfReady(appCtx, st.smartSessionId, smartAutoGeneration.get())
        }

        private fun startBleAdvertisingIfReady(
            appCtx: Context,
            sessionId: String,
            gen: Long
        ) {
            if (gen != smartAutoGeneration.get()) return
            val hasPerms = BleProximityManager.hasSenderBlePermissions(appCtx)
            val btOn = BleProximityManager.isBluetoothReady(appCtx)
            if (!hasPerms || !btOn) {
                val msg = when {
                    !hasPerms -> "Izin Bluetooth belum diberikan (Wi-Fi/QR/Tunnel tetap aktif)"
                    else -> "Bluetooth nonaktif (Wi-Fi/QR/Tunnel tetap aktif)"
                }
                _state.update {
                    it.copy(
                        smartBleActive = false,
                        smartBleStatus = msg
                    ).withSyncedSmartQr()
                }
                return
            }

            bleProximityManager.startAdvertisingAndGatt(
                context = appCtx,
                sessionId = sessionId,
                handler = createBleControlHandler(appCtx, gen)
            )
        }

        private fun createBleControlHandler(appCtx: Context, smartGen: Long): BleControlHandler =
            object : BleControlHandler {
                override fun onAdvertisingStarted() {
                    if (smartGen != smartAutoGeneration.get()) return
                    _state.update {
                        it.copy(
                            smartBleActive = true,
                            smartBleStatus = "BLE Radar aktif & siap ditemukan"
                        ).withSyncedSmartQr()
                    }
                }

                override fun onAdvertisingFailed(reason: String) {
                    if (smartGen != smartAutoGeneration.get()) return
                    _state.update {
                        it.copy(
                            smartBleActive = false,
                            smartBleStatus = reason
                        ).withSyncedSmartQr()
                    }
                }

                override fun onRequestHotspot(): BleHotspotResponse {
                    if (smartGen != smartAutoGeneration.get()) {
                        return BleHotspotResponse.Error("Sesi Smart Share sudah berhenti.")
                    }
                    val existingCreds = hotspotManager.currentCredentials()
                    if (hotspotManager.isHotspotActive() && existingCreds != null) {
                        val port = runBlocking { ensureServerRunningAndAwaitPort(appCtx) }
                        if (port == null || port <= 0) {
                            return BleHotspotResponse.Error("Server lokal FerroDrop belum siap.")
                        }
                        runBlocking {
                            repeat(15) {
                                val hasHotspotAddr = detectLanIpv4Addresses(preferHotspot = true)
                                    .any { it.priority < 0 }
                                if (hasHotspotAddr || !hotspotManager.isHotspotActive()) return@repeat
                                delay(200)
                            }
                        }
                        refreshServerUrls(preferHotspot = true)
                        val url = activeServer?.primaryLanUrl(preferHotspot = true)
                            ?.takeUnless { isLoopbackServerUrl(it) }
                            .orEmpty()
                        Log.d("FerroDrop", "BLE REQ_HOTSPOT active ssid=${existingCreds.ssid} url=$url")
                        return BleHotspotResponse.Hotspot(existingCreds.ssid, existingCreds.passphrase, url)
                    }

                    val latch = CountDownLatch(1)
                    val replyRef = AtomicReference<BleHotspotResponse?>(null)
                    startOfflineHotspotInternal(
                        context = appCtx,
                        onStartedReady = { creds, url ->
                            replyRef.compareAndSet(
                                null,
                                BleHotspotResponse.Hotspot(
                                    creds.ssid,
                                    creds.passphrase,
                                    url.takeUnless { isLoopbackServerUrl(it) }.orEmpty()
                                )
                            )
                            latch.countDown()
                        },
                        onFailure = { message ->
                            replyRef.compareAndSet(null, BleHotspotResponse.Error(message))
                            latch.countDown()
                        }
                    )
                    val completed = runCatching { latch.await(12, TimeUnit.SECONDS) }.getOrDefault(false)
                    return if (completed) {
                        replyRef.get() ?: BleHotspotResponse.Error("Gagal menyiapkan Hotspot Luring.")
                    } else {
                        BleHotspotResponse.Error("Waktu tunggu menyalakan Hotspot Luring habis.")
                    }
                }

                override fun onRequestTunnel(): BleHotspotResponse {
                    if (smartGen != smartAutoGeneration.get()) {
                        return BleHotspotResponse.Error("Sesi Smart Share sudah berhenti.")
                    }
                    val cur = _state.value
                    if (cur.tunnelState == "ACTIVE" && cur.tunnelUrl.isNotBlank()) {
                        return BleHotspotResponse.Lan(cur.tunnelUrl)
                    }
                    val (_, internetNow) = inspectNetworkCapabilities(appCtx)
                    if (!internetNow) {
                        return BleHotspotResponse.Error("Pengirim tidak memiliki koneksi internet.")
                    }

                    val latch = CountDownLatch(1)
                    tunnelWaitLatches.add(latch)
                    try {
                        if (_state.value.tunnelState != "CONNECTING" && _state.value.tunnelState != "ACTIVE") {
                            startPinggyTunnel(appCtx)
                        }
                        val afterStart = _state.value
                        if (afterStart.tunnelState == "ACTIVE" && afterStart.tunnelUrl.isNotBlank()) {
                            return BleHotspotResponse.Lan(afterStart.tunnelUrl)
                        }
                        runCatching { latch.await(9, TimeUnit.SECONDS) }
                        val latest = _state.value
                        return when {
                            latest.tunnelState == "ACTIVE" && latest.tunnelUrl.isNotBlank() ->
                                BleHotspotResponse.Lan(latest.tunnelUrl)
                            !latest.tunnelError.isNullOrBlank() ->
                                BleHotspotResponse.Error(latest.tunnelError)
                            else ->
                                BleHotspotResponse.Error("Internet Tunnel belum siap.")
                        }
                    } finally {
                        tunnelWaitLatches.remove(latch)
                    }
                }

                override fun onStatusRequest(): BleHotspotResponse {
                    val creds = hotspotManager.currentCredentials()
                    if (hotspotManager.isHotspotActive() && creds != null) {
                        val url = activeServer?.primaryLanUrl(preferHotspot = true).orEmpty()
                        if (url.isNotBlank()) {
                            return BleHotspotResponse.Hotspot(creds.ssid, creds.passphrase, url)
                        }
                    }
                    val st = _state.value
                    if (st.isRunning && st.url.isNotBlank()) {
                        return BleHotspotResponse.Lan(st.url)
                    }
                    return BleHotspotResponse.Busy
                }

                override fun onProbeInfo(): BleHotspotResponse {
                    val deviceLabel = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android Device"
                    val st = _state.value
                    val lanUrl = st.url.takeIf { st.isRunning && !isLoopbackServerUrl(it) }.orEmpty()
                    return BleHotspotResponse.Info(
                        deviceName = deviceLabel,
                        sessionId = st.smartSessionId,
                        lanUrl = lanUrl
                    )
                }

                override fun onPairRequest(requesterName: String): BleHotspotResponse {
                    if (smartGen != smartAutoGeneration.get()) {
                        return BleHotspotResponse.Error("Sesi Smart Share sudah berhenti.")
                    }
                    val holder = PendingBlePairHolder(id = "ble-${UUID.randomUUID()}")
                    pendingBlePair = holder
                    _state.update {
                        it.copy(
                            incomingPairRequest = IncomingPairRequestUiState(
                                id = holder.id,
                                requesterName = requesterName,
                                transportLabel = "Bluetooth Sekitar / Hotspot",
                                isBle = true
                            )
                        )
                    }
                    val responded = runCatching { holder.latch.await(90, TimeUnit.SECONDS) }.getOrDefault(false)
                    if (pendingBlePair?.id == holder.id) {
                        pendingBlePair = null
                        _state.update { cur ->
                            if (cur.incomingPairRequest?.id == holder.id) cur.copy(incomingPairRequest = null) else cur
                        }
                    }
                    if (!responded || !holder.approved.get()) {
                        return BleHotspotResponse.Error("Permintaan koneksi ditolak atau batas waktu habis.")
                    }

                    val approvedPin = _state.value.let { if (it.pinEnabled) it.pinCode else null }
                    val existingCreds = hotspotManager.currentCredentials()
                    if (hotspotManager.isHotspotActive() && existingCreds != null) {
                        runBlocking { ensureServerRunningAndAwaitPort(appCtx) }
                        refreshServerUrls(preferHotspot = true)
                        val url = activeServer?.primaryLanUrl(preferHotspot = true)
                            ?.takeUnless { isLoopbackServerUrl(it) }
                            .orEmpty()
                        return BleHotspotResponse.Hotspot(
                            ssid = existingCreds.ssid,
                            password = existingCreds.passphrase,
                            url = url,
                            approvedPin = approvedPin
                        )
                    }

                    val hsLatch = CountDownLatch(1)
                    val replyRef = AtomicReference<BleHotspotResponse?>(null)
                    startOfflineHotspotInternal(
                        context = appCtx,
                        onStartedReady = { creds, url ->
                            replyRef.compareAndSet(
                                null,
                                BleHotspotResponse.Hotspot(
                                    ssid = creds.ssid,
                                    password = creds.passphrase,
                                    url = url.takeUnless { isLoopbackServerUrl(it) }.orEmpty(),
                                    approvedPin = approvedPin
                                )
                            )
                            hsLatch.countDown()
                        },
                        onFailure = { message ->
                            val fallbackLan = _state.value.url.takeUnless { isLoopbackServerUrl(it) }.orEmpty()
                            if (fallbackLan.isNotBlank()) {
                                replyRef.compareAndSet(null, BleHotspotResponse.Lan(fallbackLan, approvedPin))
                            } else {
                                replyRef.compareAndSet(null, BleHotspotResponse.Error(message))
                            }
                            hsLatch.countDown()
                        }
                    )
                    val completed = runCatching { hsLatch.await(12, TimeUnit.SECONDS) }.getOrDefault(false)
                    return if (completed) {
                        replyRef.get() ?: BleHotspotResponse.Error("Gagal menyiapkan koneksi setelah konfirmasi.")
                    } else {
                        BleHotspotResponse.Error("Waktu tunggu menyalakan Hotspot habis.")
                    }
                }
            }

        private fun inspectNetworkCapabilities(context: Context): Pair<Boolean, Boolean> {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false to false
            val active = cm.activeNetwork
            val caps = if (active != null) cm.getNetworkCapabilities(active) else null
            val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            return isWifi to hasInternet
        }

        private fun isLoopbackServerUrl(raw: String): Boolean {
            val lower = raw.trim().lowercase(Locale.US)
            return lower.contains("://127.0.0.1") ||
                lower.contains("://localhost") ||
                lower.contains("://0.0.0.0") ||
                lower.contains("://[::1]")
        }

        private fun FerroDropState.withSyncedSmartQr(): FerroDropState {
            if (!smartAutoEnabled || smartSessionId.isBlank()) {
                return if (smartQrString.isEmpty()) this else copy(smartQrString = "")
            }
            val deviceLabel = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android Device"
            val allUrls = (listOf(url) + alternateUrls)
                .map { it.trim().trimEnd('/') }
                .filter { it.isNotBlank() && !isLoopbackServerUrl(it) }
                .distinct()
            val hotspotReady = isHotspotRunning && hotspotSsid.isNotBlank()
            val hotspotEndpoint = if (hotspotReady) {
                url.trim().trimEnd('/').takeIf { it.isNotBlank() && !isLoopbackServerUrl(it) }
            } else {
                null
            }
            val lanUrls = if (hotspotEndpoint != null && allUrls.size > 1) {
                allUrls.filterNot { it == hotspotEndpoint }
            } else {
                allUrls
            }
            val activeTunnel = if (tunnelState == "ACTIVE" && tunnelUrl.isNotBlank()) tunnelUrl else null
            val payload = SmartDropPayload(
                version = 1,
                sessionId = smartSessionId,
                deviceName = deviceLabel,
                pin = if (pinEnabled && pinCode.isNotBlank()) pinCode else null,
                lanUrls = lanUrls,
                hotspotSsid = if (hotspotReady) hotspotSsid else null,
                hotspotPassword = if (hotspotReady) hotspotPassword else null,
                hotspotUrl = hotspotEndpoint,
                tunnelUrl = activeTunnel,
                bleActive = smartBleActive
            )
            return copy(smartQrString = encodeSmartDropQr(payload))
        }

        fun connectFromScannedQr(
            context: Context,
            rawQr: String,
            pinOverride: String? = null
        ) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            val gen = smartConnectGeneration.incrementAndGet()
            smartConnectJob?.cancel()
            smartConnectJob = null
            smartDownloadJob?.cancel()
            smartDownloadJob = null
            closeActiveScopedConnection()

            when (val parsed = decodeSmartDropQr(rawQr)) {
                is SmartDropParseResult.SmartPayload -> {
                    connectSmartPayloadInternal(appCtx, gen, parsed.payload, pinOverride)
                }

                is SmartDropParseResult.WebUrl -> {
                    val payload = payloadFromWebUrl(parsed.url, parsed.pin)
                    connectSmartPayloadInternal(
                        appCtx,
                        gen,
                        payload,
                        pinOverride ?: parsed.pin
                    )
                }

                is SmartDropParseResult.WifiCredentials -> {
                    connectWifiCredentialsInternal(appCtx, gen, parsed.ssid, parsed.password)
                }

                is SmartDropParseResult.Unsupported -> {
                    lastSmartPayload = null
                    _state.update {
                        it.copy(
                            smartConnectStep = "",
                            connectedPeer = ConnectedPeerUiState(
                                deviceName = "QR Tidak Didukung",
                                transportKind = ResolvedTransportKind.LAN,
                                baseUrl = "",
                                pinRequired = false,
                                pinUsed = null,
                                files = emptyList(),
                                errorMessage = "Format QR / tautan tidak dikenali. Gunakan QR FerroDrop, Wi-Fi, atau link http(s)."
                            )
                        )
                    }
                }
            }
        }

        fun retryConnectedPeerWithPin(context: Context, pin: String) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            val cleanPin = pin.trim()
            if (cleanPin.isEmpty()) return

            val existingConn = activeScopedConnection
            val currentPeer = _state.value.connectedPeer
            val gen = smartConnectGeneration.get()

            if (existingConn != null && existingConn.baseUrl.isNotBlank() && currentPeer != null) {
                smartConnectJob?.cancel()
                _state.update {
                    it.copy(
                        smartConnectStep = "Memverifikasi PIN...",
                        connectedPeer = currentPeer.copy(
                            isBusy = true,
                            needsPinPrompt = false,
                            errorMessage = null,
                            progressText = "Memverifikasi PIN..."
                        )
                    )
                }
                smartConnectJob = companionScope.launch {
                    val manifestRes = FerroDropClient.fetchManifestFromPeer(
                        peerUrl = existingConn.baseUrl,
                        pin = cleanPin,
                        connectionFactory = existingConn.connectionFactory
                    )
                    if (gen != smartConnectGeneration.get()) return@launch
                    when (manifestRes) {
                        is ManifestResult.Success -> {
                            val updatedConn = ScopedPeerConnection(
                                kind = existingConn.kind,
                                baseUrl = existingConn.baseUrl,
                                pin = cleanPin,
                                hotspotSsid = existingConn.hotspotSsid,
                                connectionFactory = existingConn.connectionFactory,
                                cleanupAction = { existingConn.close() }
                            )
                            activeScopedConnection = updatedConn
                            _state.update {
                                it.copy(
                                    smartConnectStep = "",
                                    connectedPeer = ConnectedPeerUiState(
                                        deviceName = manifestRes.manifest.deviceName.ifBlank { currentPeer.deviceName },
                                        transportKind = updatedConn.kind,
                                        baseUrl = updatedConn.baseUrl,
                                        pinRequired = manifestRes.manifest.pinRequired,
                                        pinUsed = cleanPin,
                                        files = manifestRes.manifest.files,
                                        statusMessage = "Terhubung via ${updatedConn.kind.label} • ${manifestRes.manifest.files.size} file siap"
                                    )
                                )
                            }
                            startClientSessionSyncLoop(appCtx, updatedConn, gen)
                        }

                        is ManifestResult.PinRequired -> {
                            _state.update { st ->
                                st.copy(
                                    smartConnectStep = "",
                                    connectedPeer = st.connectedPeer?.copy(
                                        isBusy = false,
                                        progressText = "",
                                        needsPinPrompt = true,
                                        errorMessage = "PIN tidak cocok. Coba masukkan kembali."
                                    )
                                )
                            }
                        }

                        is ManifestResult.Error -> {
                            _state.update { st ->
                                st.copy(
                                    smartConnectStep = "",
                                    connectedPeer = st.connectedPeer?.copy(
                                        isBusy = false,
                                        progressText = "",
                                        needsPinPrompt = false,
                                        errorMessage = manifestRes.message
                                    )
                                )
                            }
                        }
                    }
                }
                return
            }

            val payload = lastSmartPayload ?: return
            val nextGen = smartConnectGeneration.incrementAndGet()
            closeActiveScopedConnection()
            connectSmartPayloadInternal(appCtx, nextGen, payload, cleanPin)
        }

        fun dismissConnectedPeerPinPrompt() {
            val peer = _state.value.connectedPeer ?: return
            if (peer.files.isEmpty() && peer.pinUsed.isNullOrBlank()) {
                disconnectConnectedPeer()
            } else {
                _state.update { st ->
                    st.copy(connectedPeer = st.connectedPeer?.copy(needsPinPrompt = false))
                }
            }
        }

        fun retryConnectedPeerAfterManualWifi(context: Context) {
            val payload = lastSmartPayload ?: return
            val appCtx = context.applicationContext
            appContextRef = appCtx
            val gen = smartConnectGeneration.incrementAndGet()
            smartConnectJob?.cancel()
            smartDownloadJob?.cancel()
            closeActiveScopedConnection()
            connectSmartPayloadInternal(appCtx, gen, payload, payload.pin)
        }

        fun refreshConnectedPeerManifest() {
            val conn = activeScopedConnection ?: return
            if (conn.baseUrl.isBlank()) return
            val gen = smartConnectGeneration.get()
            _state.update { st ->
                st.copy(
                    connectedPeer = st.connectedPeer?.copy(
                        isBusy = true,
                        errorMessage = null,
                        progressText = "Memperbarui daftar file..."
                    )
                )
            }
            companionScope.launch {
                val res = FerroDropClient.fetchManifestFromPeer(
                    peerUrl = conn.baseUrl,
                    pin = conn.pin,
                    connectionFactory = conn.connectionFactory
                )
                if (gen != smartConnectGeneration.get()) return@launch
                when (res) {
                    is ManifestResult.Success -> {
                        _state.update { st ->
                            st.copy(
                                connectedPeer = st.connectedPeer?.copy(
                                    deviceName = res.manifest.deviceName.ifBlank { st.connectedPeer.deviceName },
                                    pinRequired = res.manifest.pinRequired,
                                    files = res.manifest.files,
                                    isBusy = false,
                                    progressText = "",
                                    errorMessage = null,
                                    statusMessage = "Daftar file diperbarui (${res.manifest.files.size} file)"
                                )
                            )
                        }
                    }

                    is ManifestResult.PinRequired -> {
                        _state.update { st ->
                            st.copy(
                                connectedPeer = st.connectedPeer?.copy(
                                    isBusy = false,
                                    progressText = "",
                                    needsPinPrompt = true
                                )
                            )
                        }
                    }

                    is ManifestResult.Error -> {
                        _state.update { st ->
                            st.copy(
                                connectedPeer = st.connectedPeer?.copy(
                                    isBusy = false,
                                    progressText = "",
                                    errorMessage = res.message
                                )
                            )
                        }
                    }
                }
            }
        }

        fun downloadSingleFromConnectedPeer(context: Context, file: PeerRemoteFile) {
            downloadFilesFromConnectedPeer(context, listOf(file))
        }

        fun downloadAllFromConnectedPeer(context: Context) {
            val files = _state.value.connectedPeer?.files.orEmpty()
            if (files.isEmpty()) return
            downloadFilesFromConnectedPeer(context, files)
        }

        private fun downloadFilesFromConnectedPeer(
            context: Context,
            targets: List<PeerRemoteFile>
        ) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            val conn = activeScopedConnection ?: return
            val peer = _state.value.connectedPeer ?: return
            if (conn.baseUrl.isBlank() || targets.isEmpty() || peer.isBusy) return

            val gen = smartConnectGeneration.get()
            val dropDir = resolveDropDirectory(appCtx)

            _state.update { st ->
                st.copy(
                    connectedPeer = st.connectedPeer?.copy(
                        isBusy = true,
                        errorMessage = null,
                        statusMessage = null,
                        progressText = "Menyiapkan unduhan ${targets.size} file..."
                    )
                )
            }

            smartDownloadJob = companionScope.launch {
                var completedCount = 0
                val totalCount = targets.size
                for ((index, remoteFile) in targets.withIndex()) {
                    if (gen != smartConnectGeneration.get()) return@launch
                    val res = FerroDropClient.downloadFileFromPeer(
                        peerUrl = conn.baseUrl,
                        file = remoteFile,
                        destDir = dropDir,
                        pin = conn.pin,
                        connectionFactory = conn.connectionFactory
                    ) { read, total ->
                        if (gen != smartConnectGeneration.get()) return@downloadFileFromPeer
                        val pct = if (total > 0L) ((read * 100L) / total).toInt().coerceIn(0, 100) else -1
                        val progressLabel = if (pct >= 0) {
                            "Mengunduh ${index + 1}/$totalCount: ${remoteFile.name} ($pct%)"
                        } else {
                            "Mengunduh ${index + 1}/$totalCount: ${remoteFile.name}"
                        }
                        _state.update { st ->
                            st.copy(connectedPeer = st.connectedPeer?.copy(progressText = progressLabel))
                        }
                    }

                    if (gen != smartConnectGeneration.get()) return@launch
                    when (res) {
                        is DownloadResult.Success -> {
                            completedCount += res.files.size
                            val addedBytes = res.files.sumOf { it.sizeBytes.coerceAtLeast(0L) }
                            val totalClientRecv = clientBytesReceivedCounter.addAndGet(addedBytes)
                            val serverRecv = activeServer?.bytesReceived ?: 0L
                            _state.update { prev ->
                                val merged = (res.files + prev.receivedFiles)
                                    .distinctBy { it.path }
                                    .sortedByDescending { it.receivedAtEpochMs }
                                prev.copy(
                                    receivedFiles = merged,
                                    bytesReceived = serverRecv + totalClientRecv
                                )
                            }
                            if (res.files.isNotEmpty()) {
                                MediaScannerConnection.scanFile(
                                    appCtx,
                                    res.files.map { it.path }.toTypedArray(),
                                    res.files.map { it.mimeType }.toTypedArray(),
                                    null
                                )
                            }
                        }

                        is DownloadResult.PinRequired -> {
                            _state.update { st ->
                                st.copy(
                                    connectedPeer = st.connectedPeer?.copy(
                                        isBusy = false,
                                        progressText = "",
                                        needsPinPrompt = true,
                                        errorMessage = "PIN diperlukan atau telah berubah."
                                    )
                                )
                            }
                            return@launch
                        }

                        is DownloadResult.Error -> {
                            _state.update { st ->
                                st.copy(
                                    connectedPeer = st.connectedPeer?.copy(
                                        isBusy = false,
                                        progressText = "",
                                        errorMessage = res.message
                                    )
                                )
                            }
                            return@launch
                        }
                    }
                }

                if (completedCount > 0) {
                    runCatching { FerroCoreBridge.scanStorage(dropDir.absolutePath) }
                }
                _state.update { st ->
                    st.copy(
                        connectedPeer = st.connectedPeer?.copy(
                            isBusy = false,
                            progressText = "",
                            errorMessage = null,
                            statusMessage = "Berhasil mengunduh $completedCount file ke Downloads/FerroFiles Drop"
                        )
                    )
                }
            }
        }

        fun sendQueueToConnectedPeer(context: Context) {
            appContextRef = context.applicationContext
            val conn = activeScopedConnection ?: return
            val peer = _state.value.connectedPeer ?: return
            val queue = _state.value.sharedFiles
            if (conn.baseUrl.isBlank() || peer.isBusy) return
            if (queue.isEmpty()) {
                _state.update { st ->
                    st.copy(
                        connectedPeer = st.connectedPeer?.copy(
                            errorMessage = "Antrean kirim kosong. Tambahkan file terlebih dahulu."
                        )
                    )
                }
                return
            }

            val gen = smartConnectGeneration.get()
            val files = queue.map { File(it.path) }
            _state.update { st ->
                st.copy(
                    connectedPeer = st.connectedPeer?.copy(
                        isBusy = true,
                        errorMessage = null,
                        statusMessage = null,
                        progressText = "Mengirim ${files.size} file ke ${peer.deviceName}..."
                    )
                )
            }

            smartDownloadJob = companionScope.launch {
                val res = FerroDropClient.sendFilesToPeer(
                    peerUrl = conn.baseUrl,
                    files = files,
                    pin = conn.pin,
                    connectionFactory = conn.connectionFactory
                ) { done, total, currentName ->
                    if (gen != smartConnectGeneration.get()) return@sendFilesToPeer
                    _state.update { st ->
                        st.copy(
                            connectedPeer = st.connectedPeer?.copy(
                                progressText = "Mengirim $done/$total: $currentName"
                            )
                        )
                    }
                }
                if (gen != smartConnectGeneration.get()) return@launch
                when (res) {
                    is SendResult.Success -> {
                        val totalClientSent = clientBytesSentCounter.addAndGet(res.bytesSent)
                        val serverSent = activeServer?.bytesSent ?: 0L
                        _state.update { st ->
                            st.copy(
                                bytesSent = serverSent + totalClientSent,
                                connectedPeer = st.connectedPeer?.copy(
                                    isBusy = false,
                                    progressText = "",
                                    errorMessage = null,
                                    statusMessage = "Berhasil mengirim ${res.sentCount} file ke ${peer.deviceName}"
                                )
                            )
                        }
                    }

                    is SendResult.PinRequired -> {
                        _state.update { st ->
                            st.copy(
                                connectedPeer = st.connectedPeer?.copy(
                                    isBusy = false,
                                    progressText = "",
                                    needsPinPrompt = true,
                                    errorMessage = "PIN diperlukan untuk mengirim ke ${peer.deviceName}"
                                )
                            )
                        }
                    }

                    is SendResult.Error -> {
                        _state.update { st ->
                            st.copy(
                                connectedPeer = st.connectedPeer?.copy(
                                    isBusy = false,
                                    progressText = "",
                                    errorMessage = res.message
                                )
                            )
                        }
                    }
                }
            }
        }

        fun disconnectConnectedPeer() {
            smartConnectGeneration.incrementAndGet()
            smartConnectJob?.cancel()
            smartConnectJob = null
            smartDownloadJob?.cancel()
            smartDownloadJob = null
            closeActiveScopedConnection()
            lastSmartPayload = null
            _state.update {
                it.copy(
                    smartConnectStep = "",
                    connectedPeer = null
                )
            }
        }

        private fun connectSmartPayloadInternal(
            appCtx: Context,
            gen: Long,
            payload: SmartDropPayload,
            pinOverride: String?
        ) {
            lastSmartPayload = payload
            _state.update {
                it.copy(
                    smartConnectStep = "Menganalisis jalur koneksi tercepat...",
                    connectedPeer = null
                )
            }
            smartConnectJob = companionScope.launch {
                try {
                    val outcome = SmartTransferOrchestrator.resolveAndConnect(
                        context = appCtx,
                        payload = payload,
                        pinOverride = pinOverride
                    ) { step ->
                        Log.d("FerroDrop", "SmartConnect step: $step")
                        if (gen == smartConnectGeneration.get()) {
                            _state.update { it.copy(smartConnectStep = step) }
                        }
                    }
                    Log.d("FerroDrop", "SmartConnect outcome=${outcome::class.simpleName} peer=${payload.deviceName}")

                    if (gen != smartConnectGeneration.get()) {
                        when (outcome) {
                            is SmartConnectOutcome.Connected -> outcome.connection.close()
                            is SmartConnectOutcome.PinRequired -> outcome.connection.close()
                            else -> Unit
                        }
                        return@launch
                    }

                    when (outcome) {
                        is SmartConnectOutcome.Connected -> {
                            val conn = outcome.connection
                            activeScopedConnection = conn
                            _state.update {
                                it.copy(smartConnectStep = "Mengambil daftar file dari ${payload.deviceName.ifBlank { conn.baseUrl }}...")
                            }
                            when (val manifestRes = FerroDropClient.fetchManifestFromPeer(
                                peerUrl = conn.baseUrl,
                                pin = conn.pin,
                                connectionFactory = conn.connectionFactory
                            )) {
                                is ManifestResult.Success -> {
                                    if (gen != smartConnectGeneration.get()) return@launch
                                    val displayName = manifestRes.manifest.deviceName
                                        .ifBlank { payload.deviceName.ifBlank { "FerroDrop Peer" } }
                                    dismissedOfferSeq = 0L
                                    _state.update {
                                        it.copy(
                                            smartConnectStep = "",
                                            connectedPeer = ConnectedPeerUiState(
                                                deviceName = displayName,
                                                transportKind = conn.kind,
                                                baseUrl = conn.baseUrl,
                                                pinRequired = manifestRes.manifest.pinRequired,
                                                pinUsed = conn.pin,
                                                files = manifestRes.manifest.files,
                                                statusMessage = "Terhubung via ${conn.kind.label} • ${manifestRes.manifest.files.size} file siap"
                                            )
                                        )
                                    }
                                    startClientSessionSyncLoop(appCtx, conn, gen)
                                }

                                is ManifestResult.PinRequired -> {
                                    if (gen != smartConnectGeneration.get()) return@launch
                                    _state.update {
                                        it.copy(
                                            smartConnectStep = "",
                                            connectedPeer = ConnectedPeerUiState(
                                                deviceName = payload.deviceName.ifBlank { conn.baseUrl },
                                                transportKind = conn.kind,
                                                baseUrl = conn.baseUrl,
                                                pinRequired = true,
                                                pinUsed = null,
                                                files = emptyList(),
                                                needsPinPrompt = true,
                                                errorMessage = if (!conn.pin.isNullOrBlank()) {
                                                    "PIN tidak cocok. Silakan masukkan kembali."
                                                } else {
                                                    null
                                                }
                                            )
                                        )
                                    }
                                }

                                is ManifestResult.Error -> {
                                    if (gen != smartConnectGeneration.get()) return@launch
                                    closeActiveScopedConnection()
                                    _state.update {
                                        it.copy(
                                            smartConnectStep = "",
                                            connectedPeer = ConnectedPeerUiState(
                                                deviceName = payload.deviceName.ifBlank { "FerroDrop Peer" },
                                                transportKind = conn.kind,
                                                baseUrl = conn.baseUrl,
                                                pinRequired = false,
                                                pinUsed = null,
                                                files = emptyList(),
                                                errorMessage = manifestRes.message
                                            )
                                        )
                                    }
                                }
                            }
                        }

                        is SmartConnectOutcome.PinRequired -> {
                            activeScopedConnection = outcome.connection
                            _state.update {
                                it.copy(
                                    smartConnectStep = "",
                                    connectedPeer = ConnectedPeerUiState(
                                        deviceName = payload.deviceName.ifBlank { outcome.baseUrl },
                                        transportKind = outcome.kind,
                                        baseUrl = outcome.baseUrl,
                                        pinRequired = true,
                                        pinUsed = null,
                                        files = emptyList(),
                                        statusMessage = outcome.message,
                                        needsPinPrompt = true
                                    )
                                )
                            }
                        }

                        is SmartConnectOutcome.ManualWifiFallbackRequired -> {
                            _state.update {
                                it.copy(
                                    smartConnectStep = "",
                                    connectedPeer = ConnectedPeerUiState(
                                        deviceName = payload.deviceName.ifBlank { outcome.ssid },
                                        transportKind = ResolvedTransportKind.HOTSPOT_LURING,
                                        baseUrl = outcome.url,
                                        pinRequired = false,
                                        pinUsed = null,
                                        files = emptyList(),
                                        errorMessage = outcome.reason,
                                        manualWifiFallback = outcome
                                    )
                                )
                            }
                        }

                        is SmartConnectOutcome.Error -> {
                            _state.update {
                                it.copy(
                                    smartConnectStep = "",
                                    connectedPeer = ConnectedPeerUiState(
                                        deviceName = payload.deviceName.ifBlank { "FerroDrop Peer" },
                                        transportKind = ResolvedTransportKind.LAN,
                                        baseUrl = "",
                                        pinRequired = false,
                                        pinUsed = null,
                                        files = emptyList(),
                                        errorMessage = outcome.message
                                    )
                                )
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    if (gen == smartConnectGeneration.get()) {
                        _state.update {
                            it.copy(
                                smartConnectStep = "",
                                connectedPeer = ConnectedPeerUiState(
                                    deviceName = payload.deviceName.ifBlank { "FerroDrop Peer" },
                                    transportKind = ResolvedTransportKind.LAN,
                                    baseUrl = "",
                                    pinRequired = false,
                                    pinUsed = null,
                                    files = emptyList(),
                                    errorMessage = t.localizedMessage ?: "Gagal menyambungkan Smart Auto."
                                )
                            )
                        }
                    }
                }
            }
        }

        private fun connectWifiCredentialsInternal(
            appCtx: Context,
            gen: Long,
            ssid: String,
            password: String
        ) {
            _state.update {
                it.copy(
                    smartConnectStep = "Menyambungkan ke Wi-Fi $ssid...",
                    connectedPeer = null
                )
            }
            smartConnectJob = companionScope.launch {
                when (val join = SmartTransferOrchestrator.connectToHotspotNetwork(appCtx, ssid, password)) {
                    is HotspotJoinResult.Connected -> {
                        if (gen != smartConnectGeneration.get()) {
                            join.cleanupAction()
                            return@launch
                        }
                        val candidateUrls = buildHotspotCandidateUrls(
                            hotspotUrl = null,
                            gatewayIp = join.gatewayIp
                        )
                        var matchedUrl: String? = null
                        var requiresPin = false
                        probeLoop@ for (attempt in 0 until 4) {
                            for (candidate in candidateUrls) {
                                when (FerroDropClient.probeManifestHead(candidate, null, join.connectionFactory, 1_200)) {
                                    FerroDropClient.HeadProbeResult.Authorized -> {
                                        matchedUrl = candidate
                                        requiresPin = false
                                        break@probeLoop
                                    }
                                    FerroDropClient.HeadProbeResult.PinRequired -> {
                                        matchedUrl = candidate
                                        requiresPin = true
                                        break@probeLoop
                                    }
                                    is FerroDropClient.HeadProbeResult.Unreachable -> Unit
                                }
                            }
                            if (attempt < 3) delay(400)
                        }
                        if (gen != smartConnectGeneration.get()) {
                            join.cleanupAction()
                            return@launch
                        }
                        val conn = ScopedPeerConnection(
                            kind = ResolvedTransportKind.HOTSPOT_LURING,
                            baseUrl = matchedUrl.orEmpty(),
                            pin = null,
                            hotspotSsid = join.ssid,
                            connectionFactory = join.connectionFactory,
                            cleanupAction = join.cleanupAction
                        )
                        activeScopedConnection = conn
                        if (matchedUrl == null) {
                            _state.update {
                                it.copy(
                                    smartConnectStep = "",
                                    connectedPeer = ConnectedPeerUiState(
                                        deviceName = join.ssid,
                                        transportKind = ResolvedTransportKind.HOTSPOT_LURING,
                                        baseUrl = "",
                                        pinRequired = false,
                                        pinUsed = null,
                                        files = emptyList(),
                                        statusMessage = "Tersambung ke Wi-Fi ${join.ssid}. Pindai QR FerroDrop untuk membuka file."
                                    )
                                )
                            }
                            return@launch
                        }
                        if (requiresPin) {
                            _state.update {
                                it.copy(
                                    smartConnectStep = "",
                                    connectedPeer = ConnectedPeerUiState(
                                        deviceName = join.ssid,
                                        transportKind = ResolvedTransportKind.HOTSPOT_LURING,
                                        baseUrl = matchedUrl,
                                        pinRequired = true,
                                        pinUsed = null,
                                        files = emptyList(),
                                        needsPinPrompt = true
                                    )
                                )
                            }
                            return@launch
                        }
                        when (val manifestRes = FerroDropClient.fetchManifestFromPeer(matchedUrl, null, join.connectionFactory)) {
                            is ManifestResult.Success -> {
                                _state.update {
                                    it.copy(
                                        smartConnectStep = "",
                                        connectedPeer = ConnectedPeerUiState(
                                            deviceName = manifestRes.manifest.deviceName.ifBlank { join.ssid },
                                            transportKind = ResolvedTransportKind.HOTSPOT_LURING,
                                            baseUrl = matchedUrl,
                                            pinRequired = manifestRes.manifest.pinRequired,
                                            pinUsed = null,
                                            files = manifestRes.manifest.files,
                                            statusMessage = "Terhubung via Hotspot Auto • ${manifestRes.manifest.files.size} file siap"
                                        )
                                    )
                                }
                                startClientSessionSyncLoop(appCtx, conn, gen)
                            }
                            is ManifestResult.PinRequired -> {
                                _state.update {
                                    it.copy(
                                        smartConnectStep = "",
                                        connectedPeer = ConnectedPeerUiState(
                                            deviceName = join.ssid,
                                            transportKind = ResolvedTransportKind.HOTSPOT_LURING,
                                            baseUrl = matchedUrl,
                                            pinRequired = true,
                                            pinUsed = null,
                                            files = emptyList(),
                                            needsPinPrompt = true
                                        )
                                    )
                                }
                            }
                            is ManifestResult.Error -> {
                                _state.update {
                                    it.copy(
                                        smartConnectStep = "",
                                        connectedPeer = ConnectedPeerUiState(
                                            deviceName = join.ssid,
                                            transportKind = ResolvedTransportKind.HOTSPOT_LURING,
                                            baseUrl = matchedUrl,
                                            pinRequired = false,
                                            pinUsed = null,
                                            files = emptyList(),
                                            errorMessage = manifestRes.message
                                        )
                                    )
                                }
                            }
                        }
                    }

                    is HotspotJoinResult.ManualFallbackRequired -> {
                        if (gen != smartConnectGeneration.get()) return@launch
                        _state.update {
                            it.copy(
                                smartConnectStep = "",
                                connectedPeer = ConnectedPeerUiState(
                                    deviceName = join.ssid,
                                    transportKind = ResolvedTransportKind.HOTSPOT_LURING,
                                    baseUrl = "",
                                    pinRequired = false,
                                    pinUsed = null,
                                    files = emptyList(),
                                    errorMessage = join.reason,
                                    manualWifiFallback = SmartConnectOutcome.ManualWifiFallbackRequired(
                                        ssid = join.ssid,
                                        password = join.password,
                                        url = "",
                                        reason = join.reason
                                    )
                                )
                            )
                        }
                    }

                    is HotspotJoinResult.Failed -> {
                        if (gen != smartConnectGeneration.get()) return@launch
                        _state.update {
                            it.copy(
                                smartConnectStep = "",
                                connectedPeer = ConnectedPeerUiState(
                                    deviceName = ssid,
                                    transportKind = ResolvedTransportKind.HOTSPOT_LURING,
                                    baseUrl = "",
                                    pinRequired = false,
                                    pinUsed = null,
                                    files = emptyList(),
                                    errorMessage = join.reason
                                )
                            )
                        }
                    }
                }
            }
        }

        private fun closeActiveScopedConnection() {
            sessionSyncJob?.cancel()
            sessionSyncJob = null
            val conn = activeScopedConnection
            activeScopedConnection = null
            runCatching { conn?.close() }
        }

        fun ensureNearbyPresenceReady(context: Context) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            if (!_state.value.isRunning) {
                start(appCtx)
            }
            if (!isDiscoveringFlag.get()) {
                startPeerDiscovery(appCtx)
            }
            if (!_state.value.smartAutoEnabled &&
                BleProximityManager.hasSenderBlePermissions(appCtx) &&
                BleProximityManager.isBluetoothReady(appCtx)
            ) {
                // Turn on passive Smart Share BLE beacon without blocking Wi-Fi or hotspot
                val sid = _state.value.smartSessionId.ifBlank { generateSmartSessionId() }
                val gen = smartAutoGeneration.incrementAndGet()
                val (wifiConnected, internetAvailable) = inspectNetworkCapabilities(appCtx)
                _state.update {
                    it.copy(
                        smartAutoEnabled = true,
                        smartSessionId = sid,
                        isWifiConnected = wifiConnected,
                        hasInternet = internetAvailable
                    ).withSyncedSmartQr()
                }
                companionScope.launch {
                    val port = ensureServerRunningAndAwaitPort(appCtx)
                    if (port != null && port > 0 && gen == smartAutoGeneration.get()) {
                        startBleAdvertisingIfReady(appCtx, sid, gen)
                    }
                }
            }
            scanNearbyBleOnce(appCtx)
        }

        fun scanNearbyBleOnce(context: Context) {
            val appCtx = context.applicationContext
            if (!BleProximityManager.hasScannerBlePermissions(appCtx) ||
                !BleProximityManager.isBluetoothReady(appCtx)
            ) {
                return
            }
            if (bleScanJob?.isActive == true) return
            bleScanJob = companionScope.launch {
                _state.update { it.copy(isScanningBlePeers = true) }
                try {
                    val found = BleProximityManager.scanNearbyFerroDevices(appCtx, scanDurationMs = 2_400L)
                    val selfLan = _state.value.url.trim().trimEnd('/')
                    val selfSid = _state.value.smartSessionId
                    val mapped = found.filter { peer ->
                        (selfSid.isBlank() || peer.sessionIdHint != selfSid) &&
                            (selfLan.isBlank() || peer.lanUrlHint?.trim()?.trimEnd('/') != selfLan)
                    }.map { d ->
                        NearbyBlePeer(
                            address = d.address,
                            deviceName = d.deviceName,
                            rssi = d.rssi,
                            sessionIdHint = d.sessionIdHint,
                            lanUrlHint = d.lanUrlHint
                        )
                    }
                    _state.update { it.copy(nearbyBlePeers = mapped) }
                } finally {
                    _state.update { it.copy(isScanningBlePeers = false) }
                }
            }
        }

        fun respondToIncomingPairRequest(context: Context, accept: Boolean) {
            val appCtx = context.applicationContext
            val req = _state.value.incomingPairRequest ?: return
            _state.update { it.copy(incomingPairRequest = null) }
            if (req.isBle) {
                val holder = pendingBlePair
                if (holder != null && holder.id == req.id) {
                    holder.approved.set(accept)
                    holder.resolved.set(true)
                    holder.latch.countDown()
                }
            } else {
                if (accept) {
                    if (!_state.value.isRunning) start(appCtx)
                    activeServer?.approvePairRequest(req.id, _state.value.smartQrString)
                    Handler(Looper.getMainLooper()).post {
                        Toast.makeText(appCtx, "Koneksi disetujui • menunggu ${req.requesterName}", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    activeServer?.rejectPairRequest(req.id)
                }
            }
        }

        @Volatile
        private var outgoingPairTargetUrl: String = ""
        @Volatile
        private var outgoingPairRequestId: String = ""

        fun cancelOutgoingPair() {
            val urlToCancel = outgoingPairTargetUrl
            val reqToCancel = outgoingPairRequestId
            outgoingPairTargetUrl = ""
            outgoingPairRequestId = ""
            outgoingPairGeneration.incrementAndGet()
            outgoingPairJob?.cancel()
            outgoingPairJob = null
            _state.update { it.copy(outgoingPairStep = "") }
            if (urlToCancel.isNotBlank() && reqToCancel.isNotBlank()) {
                companionScope.launch { FerroDropClient.sendPairCancel(urlToCancel, reqToCancel) }
            }
        }

        fun initiatePairWithLanPeer(context: Context, peer: FerroDropPeer) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            val pairGen = outgoingPairGeneration.incrementAndGet()
            outgoingPairJob?.cancel()
            val reqId = "pair-${UUID.randomUUID()}"
            val callerName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android Device"
            outgoingPairTargetUrl = peer.url
            outgoingPairRequestId = reqId

            Log.d("FerroDrop", "Initiating HTTP pair reqId=$reqId to=${peer.url} name=${peer.displayName}")
            _state.update {
                it.copy(
                    outgoingPairStep = "Menunggu konfirmasi di ${peer.displayName} (90d)...",
                    lastError = null
                )
            }
            outgoingPairJob = companionScope.launch {
                val sent = FerroDropClient.sendPairRequest(
                    peerUrl = peer.url,
                    requestId = reqId,
                    requesterName = callerName,
                    requesterUrl = _state.value.url,
                    transportLabel = "Wi-Fi LAN",
                    sessionId = _state.value.smartSessionId
                )
                if (pairGen != outgoingPairGeneration.get()) return@launch
                if (!sent) {
                    outgoingPairTargetUrl = ""
                    outgoingPairRequestId = ""
                    Log.w("FerroDrop", "sendPairRequest failed to=${peer.url}")
                    _state.update {
                        it.copy(
                            outgoingPairStep = "",
                            lastError = "Tidak dapat mengirim permintaan konfirmasi ke ${peer.displayName}."
                        )
                    }
                    return@launch
                }

                var consecutiveErrors = 0
                val maxAttempts = 180 // 90 seconds (180 x 500ms)
                for (attempt in 0 until maxAttempts) {
                    if (pairGen != outgoingPairGeneration.get()) return@launch
                    if (attempt % 2 == 0) {
                        val remSec = ((maxAttempts - attempt) * 500L / 1000L).coerceAtLeast(1L)
                        _state.update {
                            it.copy(outgoingPairStep = "Menunggu konfirmasi di ${peer.displayName} (${remSec}d)...")
                        }
                    }
                    when (val poll = FerroDropClient.pollPairStatus(peer.url, reqId)) {
                        is PairPollResult.Approved -> {
                            Log.d("FerroDrop", "Pair APPROVED reqId=$reqId dev=${poll.deviceName}")
                            outgoingPairTargetUrl = ""
                            outgoingPairRequestId = ""
                            _state.update { it.copy(outgoingPairStep = "") }
                            val connGen = smartConnectGeneration.incrementAndGet()
                            smartConnectJob?.cancel()
                            smartDownloadJob?.cancel()
                            closeActiveScopedConnection()
                            val payload = SmartDropPayload(
                                version = 1,
                                sessionId = "pair-$reqId",
                                deviceName = poll.deviceName,
                                pin = poll.pin,
                                lanUrls = listOf(peer.url)
                            )
                            connectSmartPayloadInternal(appCtx, connGen, payload, poll.pin)
                            return@launch
                        }
                        is PairPollResult.Rejected -> {
                            Log.w("FerroDrop", "Pair REJECTED reqId=$reqId reason=${poll.reason}")
                            outgoingPairTargetUrl = ""
                            outgoingPairRequestId = ""
                            _state.update { it.copy(outgoingPairStep = "", lastError = poll.reason) }
                            return@launch
                        }
                        is PairPollResult.Error -> {
                            consecutiveErrors++
                            Log.w("FerroDrop", "Pair poll transient error ($consecutiveErrors): ${poll.message}")
                            if (consecutiveErrors >= 6) {
                                outgoingPairTargetUrl = ""
                                outgoingPairRequestId = ""
                                _state.update { it.copy(outgoingPairStep = "", lastError = poll.message) }
                                return@launch
                            }
                            delay(500)
                        }
                        PairPollResult.Pending -> {
                            consecutiveErrors = 0
                            delay(500)
                        }
                    }
                }
                outgoingPairTargetUrl = ""
                outgoingPairRequestId = ""
                Log.w("FerroDrop", "Pair poll timed out reqId=$reqId after 90s")
                FerroDropClient.sendPairCancel(peer.url, reqId)
                _state.update {
                    it.copy(
                        outgoingPairStep = "",
                        lastError = "Konfirmasi di ${peer.displayName} melewati batas waktu (90 detik)."
                    )
                }
            }
        }

        fun initiatePairWithBlePeer(context: Context, blePeer: NearbyBlePeer) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            val pairGen = outgoingPairGeneration.incrementAndGet()
            outgoingPairJob?.cancel()
            val callerName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android Device"
            val sid = blePeer.sessionIdHint.orEmpty()
            if (sid.isBlank()) {
                _state.update {
                    it.copy(lastError = "Sesi perangkat ${blePeer.deviceName} belum siap. Scan ulang sebentar.")
                }
                return
            }

            _state.update {
                it.copy(
                    outgoingPairStep = "Menunggu konfirmasi di ${blePeer.deviceName}...",
                    lastError = null
                )
            }
            outgoingPairJob = companionScope.launch {
                val res = BleProximityManager.requestPairOverBle(
                    context = appCtx,
                    deviceAddress = blePeer.address,
                    sessionId = sid,
                    requesterName = callerName
                )
                if (pairGen != outgoingPairGeneration.get()) return@launch
                _state.update { it.copy(outgoingPairStep = "") }

                when (res) {
                    is BleProximityResult.NearbyHotspot -> {
                        val payload = SmartDropPayload(
                            version = 1,
                            sessionId = sid,
                            deviceName = blePeer.deviceName,
                            pin = res.approvedPin,
                            lanUrls = listOfNotNull(blePeer.lanUrlHint),
                            hotspotSsid = res.ssid,
                            hotspotPassword = res.password,
                            hotspotUrl = res.url
                        )
                        val connGen = smartConnectGeneration.incrementAndGet()
                        smartConnectJob?.cancel()
                        smartDownloadJob?.cancel()
                        closeActiveScopedConnection()
                        connectSmartPayloadInternal(appCtx, connGen, payload, res.approvedPin)
                    }
                    is BleProximityResult.NearbyLan -> {
                        val payload = SmartDropPayload(
                            version = 1,
                            sessionId = sid,
                            deviceName = blePeer.deviceName,
                            pin = res.approvedPin,
                            lanUrls = listOf(res.url)
                        )
                        val connGen = smartConnectGeneration.incrementAndGet()
                        smartConnectJob?.cancel()
                        smartDownloadJob?.cancel()
                        closeActiveScopedConnection()
                        connectSmartPayloadInternal(appCtx, connGen, payload, res.approvedPin)
                    }
                    is BleProximityResult.NearbyButHotspotFailed -> {
                        _state.update { it.copy(lastError = res.reason) }
                    }
                    BleProximityResult.NotNearby -> {
                        _state.update { it.copy(lastError = "${blePeer.deviceName} sudah di luar jangkauan Bluetooth.") }
                    }
                    is BleProximityResult.BluetoothUnavailable -> {
                        _state.update { it.copy(lastError = res.reason) }
                    }
                }
            }
        }

        private fun startClientSessionSyncLoop(
            appCtx: Context,
            conn: ScopedPeerConnection,
            gen: Long
        ) {
            sessionSyncJob?.cancel()
            val myName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android Device"
            sessionSyncJob = companionScope.launch {
                while (gen == smartConnectGeneration.get() && activeScopedConnection === conn) {
                    val sync = FerroDropClient.syncSessionWithHost(
                        peerUrl = conn.baseUrl,
                        clientId = localClientId,
                        deviceName = myName,
                        transportLabel = conn.kind.label,
                        sharedFiles = _state.value.sharedFiles,
                        pin = conn.pin,
                        connectionFactory = conn.connectionFactory
                    )
                    if (gen != smartConnectGeneration.get() || activeScopedConnection !== conn) break
                    if (sync != null) {
                        if (sync.disconnected) {
                            disconnectConnectedPeer()
                            break
                        }
                        _state.update { st ->
                            val curPeer = st.connectedPeer ?: return@update st
                            val hasNewOffer = sync.offerSeq > dismissedOfferSeq && sync.offerFilesCount > 0 && sync.offerSeq > curPeer.incomingOfferSeq
                            val nextOfferCount = when {
                                sync.offerSeq <= dismissedOfferSeq -> 0
                                hasNewOffer -> sync.offerFilesCount
                                else -> curPeer.incomingOfferCount
                            }
                            val nextOfferSeq = maxOf(curPeer.incomingOfferSeq, sync.offerSeq)
                            st.copy(
                                connectedPeer = curPeer.copy(
                                    deviceName = sync.serverName.ifBlank { curPeer.deviceName },
                                    files = sync.hostFiles,
                                    incomingOfferCount = nextOfferCount,
                                    incomingOfferSeq = nextOfferSeq
                                )
                            )
                        }

                        if (sync.pullFileIds.isNotEmpty()) {
                            val queue = _state.value.sharedFiles
                            val toSend = queue.filter { it.id in sync.pullFileIds }.map { File(it.path) }
                            if (toSend.isNotEmpty()) {
                                val res = FerroDropClient.sendFilesToPeer(
                                    peerUrl = conn.baseUrl,
                                    files = toSend,
                                    pin = conn.pin,
                                    connectionFactory = conn.connectionFactory
                                ) { done, total, currentName ->
                                    _state.update { st ->
                                        st.copy(
                                            connectedPeer = st.connectedPeer?.copy(
                                                progressText = "Mengirim permintaan $done/$total: $currentName"
                                            )
                                        )
                                    }
                                }
                                if (res is SendResult.Success) {
                                    val sent = clientBytesSentCounter.addAndGet(res.bytesSent)
                                    val srvSent = activeServer?.bytesSent ?: 0L
                                    _state.update { st ->
                                        st.copy(
                                            bytesSent = srvSent + sent,
                                            connectedPeer = st.connectedPeer?.copy(
                                                progressText = "",
                                                statusMessage = "Terkirim ${res.sentCount} file ke ${sync.serverName}"
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                    delay(1_200L)
                }
            }
        }

        fun dismissHostOfferBanner(offerSeq: Long) {
            dismissedOfferSeq = maxOf(dismissedOfferSeq, offerSeq)
            _state.update { st ->
                st.copy(
                    connectedPeer = st.connectedPeer?.copy(
                        incomingOfferCount = 0
                    )
                )
            }
        }

        fun sendPickedUrisToConnectedPeer(context: Context, uris: List<Uri>) {
            val appCtx = context.applicationContext
            if (uris.isEmpty()) return
            val conn = activeScopedConnection ?: return
            val peer = _state.value.connectedPeer ?: return
            if (conn.baseUrl.isBlank() || peer.isBusy) return
            val gen = smartConnectGeneration.get()

            _state.update { st ->
                st.copy(
                    connectedPeer = st.connectedPeer?.copy(
                        isBusy = true,
                        errorMessage = null,
                        progressText = "Menyiapkan ${uris.size} file..."
                    )
                )
            }
            smartDownloadJob = companionScope.launch {
                val prepared = resolveUrisToSharedItems(appCtx, uris)
                if (prepared.isEmpty()) {
                    _state.update { st ->
                        st.copy(
                            connectedPeer = st.connectedPeer?.copy(
                                isBusy = false,
                                progressText = "",
                                errorMessage = "Gagal membaca file terpilih."
                            )
                        )
                    }
                    return@launch
                }
                _state.update { prev ->
                    val merged = mergeSharedItems(prev.sharedFiles, prepared)
                    prev.copy(sharedFiles = merged)
                }
                syncServerAndNotification()

                val files = prepared.map { File(it.path) }
                val res = FerroDropClient.sendFilesToPeer(
                    peerUrl = conn.baseUrl,
                    files = files,
                    pin = conn.pin,
                    connectionFactory = conn.connectionFactory
                ) { done, total, currentName ->
                    if (gen != smartConnectGeneration.get()) return@sendFilesToPeer
                    _state.update { st ->
                        st.copy(
                            connectedPeer = st.connectedPeer?.copy(
                                progressText = "Mengirim $done/$total: $currentName"
                            )
                        )
                    }
                }
                if (gen != smartConnectGeneration.get()) return@launch
                when (res) {
                    is SendResult.Success -> {
                        val totalClientSent = clientBytesSentCounter.addAndGet(res.bytesSent)
                        val serverSent = activeServer?.bytesSent ?: 0L
                        _state.update { st ->
                            st.copy(
                                bytesSent = serverSent + totalClientSent,
                                connectedPeer = st.connectedPeer?.copy(
                                    isBusy = false,
                                    progressText = "",
                                    errorMessage = null,
                                    statusMessage = "Berhasil mengirim ${res.sentCount} file ke ${peer.deviceName}"
                                )
                            )
                        }
                    }
                    is SendResult.PinRequired -> {
                        _state.update { st ->
                            st.copy(
                                connectedPeer = st.connectedPeer?.copy(
                                    isBusy = false,
                                    progressText = "",
                                    needsPinPrompt = true,
                                    errorMessage = "PIN diperlukan."
                                )
                            )
                        }
                    }
                    is SendResult.Error -> {
                        _state.update { st ->
                            st.copy(
                                connectedPeer = st.connectedPeer?.copy(
                                    isBusy = false,
                                    progressText = "",
                                    errorMessage = res.message
                                )
                            )
                        }
                    }
                }
            }
        }

        fun sendPickedUrisAsHost(context: Context, uris: List<Uri>) {
            val appCtx = context.applicationContext
            if (uris.isEmpty()) return
            companionScope.launch {
                val prepared = resolveUrisToSharedItems(appCtx, uris)
                if (prepared.isEmpty()) return@launch
                _state.update { prev ->
                    val merged = mergeSharedItems(prev.sharedFiles, prepared)
                    prev.copy(
                        sharedFiles = merged,
                        peerSendStatus = "${prepared.size} file siap & dikirim ke perangkat terhubung"
                    )
                }
                syncServerAndNotification()
                activeServer?.bumpHostOffer(prepared.size)
            }
        }

        fun sendExistingQueueAsHostOffer() {
            val count = _state.value.sharedFiles.size
            if (count <= 0) return
            activeServer?.bumpHostOffer(count)
            _state.update {
                it.copy(peerSendStatus = "Menawarkan $count file dari antrean ke perangkat terhubung")
            }
        }

        fun requestPullFromConnectedClient(clientId: String, file: PeerRemoteFile) {
            val queued = activeServer?.queueClientPull(clientId, file.id) == true
            if (queued) {
                _state.update {
                    it.copy(peerSendStatus = "Meminta ${file.name} dari perangkat terhubung...")
                }
            }
        }

        fun disconnectClientFromHost(clientId: String) {
            activeServer?.disconnectConnectedClient(clientId)
        }

        fun downloadRemoteFileForPreview(
            context: Context,
            file: PeerRemoteFile,
            onReady: (String, String) -> Unit
        ) {
            val appCtx = context.applicationContext
            val conn = activeScopedConnection ?: return
            if (conn.baseUrl.isBlank()) return
            val previewDir = File(appCtx.cacheDir, "ferrodrop_preview").apply { mkdirs() }
            val safeName = sanitizeUploadFilename(file.name)
            val cached = File(previewDir, "${file.id}_$safeName")
            if (cached.exists() && cached.isFile && (file.sizeBytes <= 0L || cached.length() == file.sizeBytes)) {
                onReady(cached.absolutePath, file.mimeType)
                return
            }
            val gen = smartConnectGeneration.get()
            _state.update { st ->
                st.copy(
                    connectedPeer = st.connectedPeer?.copy(
                        isBusy = true,
                        progressText = "Menyiapkan preview ${file.name}..."
                    )
                )
            }
            smartDownloadJob = companionScope.launch(Dispatchers.Main) {
                val res = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    val tempTargetDir = File(previewDir, file.id).apply { mkdirs() }
                    tempTargetDir.listFiles()?.forEach { runCatching { it.delete() } }
                    FerroDropClient.downloadFileFromPeer(
                        peerUrl = conn.baseUrl,
                        file = file,
                        destDir = tempTargetDir,
                        pin = conn.pin,
                        connectionFactory = conn.connectionFactory
                    )
                }
                if (gen != smartConnectGeneration.get()) return@launch
                when (res) {
                    is DownloadResult.Success -> {
                        val saved = res.files.firstOrNull()
                        _state.update { st ->
                            st.copy(connectedPeer = st.connectedPeer?.copy(isBusy = false, progressText = ""))
                        }
                        if (saved != null) {
                            onReady(saved.path, file.mimeType)
                        }
                    }
                    is DownloadResult.PinRequired -> {
                        _state.update { st ->
                            st.copy(
                                connectedPeer = st.connectedPeer?.copy(
                                    isBusy = false,
                                    progressText = "",
                                    needsPinPrompt = true
                                )
                            )
                        }
                    }
                    is DownloadResult.Error -> {
                        _state.update { st ->
                            st.copy(
                                connectedPeer = st.connectedPeer?.copy(
                                    isBusy = false,
                                    progressText = "",
                                    errorMessage = res.message
                                )
                            )
                        }
                    }
                }
            }
        }

        fun fetchRemoteThumbnailBytes(fileId: String): ByteArray? {
            val conn = activeScopedConnection ?: return null
            if (conn.baseUrl.isBlank()) return null
            val cacheKey = "remote:${conn.baseUrl}:$fileId"
            thumbByteCache.get(cacheKey)?.let { return it }
            val bytes = FerroDropClient.fetchThumbnailBytes(
                peerUrl = conn.baseUrl,
                fileId = fileId,
                pin = conn.pin,
                connectionFactory = conn.connectionFactory
            )
            if (bytes != null && bytes.isNotEmpty()) {
                thumbByteCache.put(cacheKey, bytes)
            }
            return bytes
        }

        private fun resolveUrisToSharedItems(context: Context, uris: List<Uri>): List<SharedDropItem> {
            val outDir = File(context.cacheDir, "ferrodrop_outgoing").apply { mkdirs() }
            val resolver = context.contentResolver
            val result = mutableListOf<SharedDropItem>()
            for (uri in uris) {
                val (rawName, sizeHint) = runCatching {
                    resolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                            val n = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                            val s = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                            n to s
                        } else null
                    }
                }.getOrNull() ?: (null to 0L)

                val displayName = sanitizeUploadFilename(
                    rawName?.takeIf { it.isNotBlank() }
                        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                        ?: "file_${System.currentTimeMillis()}"
                )
                val targetFile = ensureUniqueFile(outDir, displayName)
                val copiedOk = runCatching {
                    resolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(targetFile).use { output ->
                            val buf = ByteArray(65536)
                            while (true) {
                                val r = input.read(buf)
                                if (r <= 0) break
                                output.write(buf, 0, r)
                            }
                        }
                    } != null
                }.getOrDefault(false)
                if (copiedOk && targetFile.exists() && targetFile.length() > 0L) {
                    val mime = resolver.getType(uri)?.takeIf { it.isNotBlank() }
                        ?: inferMimeType(displayName)
                    result.add(
                        SharedDropItem(
                            id = stableIdForPath(targetFile.absolutePath),
                            name = displayName,
                            path = targetFile.absolutePath,
                            sizeBytes = if (sizeHint > 0L) sizeHint else targetFile.length(),
                            mimeType = mime,
                            category = inferCategoryLabel(displayName, mime)
                        )
                    )
                } else {
                    runCatching { targetFile.delete() }
                }
            }
            return result
        }

        private fun buildCachedThumbnailJpeg(context: Context, item: SharedDropItem): ByteArray? {
            val file = File(item.path)
            if (!file.exists() || !file.isFile || !file.canRead()) return null
            val key = "${file.absolutePath}:${file.lastModified()}"
            thumbByteCache.get(key)?.let { return it }

            val category = inferCategoryLabel(item.name, item.mimeType)
            val generated = when (category) {
                "Image" -> encodeImageThumbJpeg(file)
                "Video" -> encodeVideoThumbJpeg(file)
                else -> null
            }
            if (generated != null && generated.isNotEmpty()) {
                thumbByteCache.put(key, generated)
            }
            return generated
        }

        private fun encodeImageThumbJpeg(file: File): ByteArray? {
            var bmp: Bitmap? = null
            return try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                var sample = 1
                while (bounds.outWidth / sample > 240 || bounds.outHeight / sample > 240) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
                val out = ByteArrayOutputStream(8192)
                bmp.compress(Bitmap.CompressFormat.JPEG, 76, out)
                out.toByteArray()
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { bmp?.recycle() }
            }
        }

        private fun encodeVideoThumbJpeg(file: File): ByteArray? {
            val retriever = MediaMetadataRetriever()
            var rawBmp: Bitmap? = null
            var scaledBmp: Bitmap? = null
            return try {
                retriever.setDataSource(file.absolutePath)
                rawBmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        0L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        220,
                        220
                    )
                } else {
                    retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
                val src = rawBmp ?: return null
                val maxDim = maxOf(src.width, src.height)
                val finalBmp = if (maxDim > 220) {
                    val ratio = 220f / maxDim.toFloat()
                    scaledBmp = Bitmap.createScaledBitmap(
                        src,
                        (src.width * ratio).toInt().coerceAtLeast(1),
                        (src.height * ratio).toInt().coerceAtLeast(1),
                        true
                    )
                    scaledBmp!!
                } else {
                    src
                }
                val out = ByteArrayOutputStream(8192)
                finalBmp.compress(Bitmap.CompressFormat.JPEG, 74, out)
                out.toByteArray()
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
                runCatching { scaledBmp?.recycle() }
                if (rawBmp !== scaledBmp) runCatching { rawBmp?.recycle() }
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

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
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.share.FerroDropServer
import com.ferrofiles.app.share.FerroDropServerListener
import com.ferrofiles.app.share.ReceivedDropFile
import com.ferrofiles.app.share.SharedDropItem
import com.ferrofiles.app.share.inferCategoryLabel
import com.ferrofiles.app.share.inferMimeType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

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
    val dropDirectoryPath: String = ""
)

/**
 * Foreground Service keeping the FerroDrop HTTP server & mDNS (`_ferrodrop._tcp.`)
 * discovery active across app switches and screen locks.
 */
class FerroDropService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var nsdManager: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null
    private val nsdRegistered = AtomicBoolean(false)
    private var multicastLock: WifiManager.MulticastLock? = null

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
        if (current != null && current.isRunning) {
            current.setSharedFiles(_state.value.sharedFiles)
            current.updatePinConfig(_state.value.pinEnabled, _state.value.pinCode)
            val urls = current.allLanUrls()
            val primary = current.primaryLanUrl()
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
                _state.update { it.copy(bytesSent = totalSent, bytesReceived = totalReceived) }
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
            val urls = server.allLanUrls()
            val primary = server.primaryLanUrl()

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

    private fun shutdownServerAndStop(startId: Int? = null) {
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
                activeConnections = 0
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
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                nsdRegistered.set(true)
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                nsdRegistered.set(false)
            }

            override fun onServiceUnregistered(arg0: NsdServiceInfo) {
                nsdRegistered.set(false)
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                nsdRegistered.set(false)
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
        val title = if (state.url.isNotBlank()) {
            "FerroDrop Aktif • ${state.url}"
        } else {
            "FerroDrop Aktif"
        }
        val pinInfo = if (state.pinEnabled) " • PIN ${state.pinCode}" else ""
        val content = "${state.sharedFiles.size} dibagikan • ${state.receivedFiles.size} diterima$pinInfo"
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
                activeConnections = 0
            )
        }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "ferrofiles_ferrodrop"
        private const val NOTIF_ID = 4402

        private const val ACTION_START = "com.ferrofiles.app.action.FERRODROP_START"
        private const val ACTION_STOP = "com.ferrofiles.app.action.FERRODROP_STOP"
        private const val ACTION_REFRESH_NOTIFICATION = "com.ferrofiles.app.action.FERRODROP_REFRESH_NOTIF"

        @Volatile
        private var activeServer: FerroDropServer? = null

        @Volatile
        private var appContextRef: Context? = null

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
            activeServer?.updatePinConfig(_state.value.pinEnabled, nextPin)
            notifyRefreshIfRunning()
        }

        fun togglePin(enabled: Boolean = !_state.value.pinEnabled) {
            val currentPin = _state.value.pinCode.ifBlank { FerroDropServer.generatePin() }
            _state.update { prev ->
                prev.copy(pinEnabled = enabled, pinCode = currentPin)
            }
            activeServer?.updatePinConfig(enabled, currentPin)
            notifyRefreshIfRunning()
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

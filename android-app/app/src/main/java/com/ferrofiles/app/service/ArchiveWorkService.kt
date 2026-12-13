package com.ferrofiles.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ferrofiles.app.MainActivity
import com.ferrofiles.app.R
import com.ferrofiles.app.core.ArchiveCompressionLevel
import com.ferrofiles.app.core.ArchiveConflictMode
import com.ferrofiles.app.core.ArchiveExtractResult
import com.ferrofiles.app.core.ArchiveFormat
import com.ferrofiles.app.core.ArchiveSplitResult
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.ui.components.formatBytes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class ArchiveJobUiState(
    val jobId: String,
    val title: String,
    val isCompress: Boolean,
    val processedBytes: Long,
    val totalBytes: Long,
    val processedEntries: Int,
    val totalEntries: Int,
    val currentItem: String,
    val isCancelling: Boolean = false,
    val isRunning: Boolean = true
) {
    val progressFraction: Float?
        get() = if (totalBytes > 0L) {
            (processedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else null
}

/**
 * Foreground Service executing long-running archive compression (including Split Volumes)
 * and extraction via Rust Core, polling `getArchiveProgress(jobId)` every 200ms and exposing
 * live cancellation & UI progress state.
 */
class ArchiveWorkService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobCount = AtomicInteger(0)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                val jobId = intent.getStringExtra(EXTRA_JOB_ID).orEmpty()
                if (jobId.isNotEmpty()) {
                    _jobState.value = _jobState.value?.let {
                        if (it.jobId == jobId) it.copy(isCancelling = true) else it
                    }
                    serviceScope.launch {
                        FerroCoreBridge.cancelArchiveJob(jobId)
                    }
                }
                if (activeJobCount.get() == 0) {
                    stopSelfResult(startId)
                }
                return START_NOT_STICKY
            }

            ACTION_EXTRACT -> {
                val jobId = intent.getStringExtra(EXTRA_JOB_ID) ?: UUID.randomUUID().toString()
                val archivePath = intent.getStringExtra(EXTRA_ARCHIVE_PATH).orEmpty()
                val destDir = intent.getStringExtra(EXTRA_DEST_DIR).orEmpty()
                val selectedPaths = intent.getStringArrayListExtra(EXTRA_SELECTED_PATHS).orEmpty()
                val password = intent.getStringExtra(EXTRA_PASSWORD).orEmpty()
                val conflictName = intent.getStringExtra(EXTRA_CONFLICT_MODE) ?: ArchiveConflictMode.OVERWRITE.name
                val conflictMode = runCatching { ArchiveConflictMode.valueOf(conflictName) }
                    .getOrDefault(ArchiveConflictMode.OVERWRITE)

                val title = File(archivePath).name.ifBlank { "Archive" }
                promoteForeground(jobId, "Extracting $title", 0, 0, true)
                _jobState.value = ArchiveJobUiState(
                    jobId = jobId,
                    title = title,
                    isCompress = false,
                    processedBytes = 0L,
                    totalBytes = 0L,
                    processedEntries = 0,
                    totalEntries = 0,
                    currentItem = "Preparing extraction..."
                )

                activeJobCount.incrementAndGet()
                serviceScope.launch {
                    val poller = launchProgressPoller(jobId, title, isCompress = false)
                    val res = FerroCoreBridge.extractArchiveJob(
                        archivePath = archivePath,
                        destDir = destDir,
                        selectedPaths = selectedPaths,
                        password = password,
                        conflictMode = conflictMode,
                        jobId = jobId
                    )
                    poller.cancel()
                    if (res.isSuccess) _completionTick.value += 1
                    extractWaiters.remove(jobId)?.complete(res)
                    finishJob(jobId, startId)
                }
                return START_NOT_STICKY
            }

            ACTION_COMPRESS -> {
                val jobId = intent.getStringExtra(EXTRA_JOB_ID) ?: UUID.randomUUID().toString()
                val paths = intent.getStringArrayListExtra(EXTRA_SOURCE_PATHS).orEmpty()
                val destPath = intent.getStringExtra(EXTRA_DEST_PATH).orEmpty()
                val formatName = intent.getStringExtra(EXTRA_FORMAT) ?: ArchiveFormat.ZIP.name
                val format = runCatching { ArchiveFormat.valueOf(formatName) }.getOrDefault(ArchiveFormat.ZIP)
                val levelName = intent.getStringExtra(EXTRA_LEVEL) ?: ArchiveCompressionLevel.NORMAL.name
                val level = runCatching { ArchiveCompressionLevel.valueOf(levelName) }
                    .getOrDefault(ArchiveCompressionLevel.NORMAL)
                val password = intent.getStringExtra(EXTRA_PASSWORD).orEmpty()
                val splitBytes = intent.getLongExtra(EXTRA_SPLIT_BYTES, 0L)
                val deleteOriginals = intent.getBooleanExtra(EXTRA_DELETE_ORIGINALS, false)

                val title = File(destPath).name.ifBlank { "Archive" }
                promoteForeground(jobId, "Compressing $title", 0, 0, true)
                _jobState.value = ArchiveJobUiState(
                    jobId = jobId,
                    title = title,
                    isCompress = true,
                    processedBytes = 0L,
                    totalBytes = 0L,
                    processedEntries = 0,
                    totalEntries = paths.size,
                    currentItem = "Preparing archive..."
                )

                activeJobCount.incrementAndGet()
                serviceScope.launch {
                    val poller = launchProgressPoller(jobId, title, isCompress = true)
                    val res = FerroCoreBridge.compressArchiveSplit(
                        paths = paths,
                        destPath = destPath,
                        format = format,
                        level = level,
                        password = password,
                        splitBytes = splitBytes,
                        jobId = jobId
                    )
                    if (res.isSuccess && deleteOriginals) {
                        FerroCoreBridge.deletePermanently(paths)
                    }
                    poller.cancel()
                    if (res.isSuccess) _completionTick.value += 1
                    compressWaiters.remove(jobId)?.complete(res)
                    finishJob(jobId, startId)
                }
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun CoroutineScope.launchProgressPoller(
        jobId: String,
        title: String,
        isCompress: Boolean
    ) = launch {
        while (isActive) {
            val info = FerroCoreBridge.getArchiveProgress(jobId)
            if (info != null) {
                val currentCancelling = _jobState.value?.isCancelling == true || info.cancelled
                val ui = ArchiveJobUiState(
                    jobId = jobId,
                    title = title,
                    isCompress = isCompress,
                    processedBytes = info.processedBytes,
                    totalBytes = info.totalBytes,
                    processedEntries = info.processedEntries,
                    totalEntries = info.totalEntries,
                    currentItem = info.currentItem,
                    isCancelling = currentCancelling,
                    isRunning = !info.done
                )
                _jobState.value = ui
                val pct = ui.progressFraction?.let { (it * 100).toInt().coerceIn(0, 100) } ?: 0
                val label = if (isCompress) "Compressing $title" else "Extracting $title"
                val detail = if (currentCancelling) {
                    "Cancelling..."
                } else if (info.totalBytes > 0L) {
                    "$pct% • ${formatBytes(info.processedBytes)} / ${formatBytes(info.totalBytes)}"
                } else {
                    info.currentItem.ifBlank { "Working..." }
                }
                updateNotification(jobId, label, detail, pct, info.totalBytes <= 0L)
            }
            delay(200L)
        }
    }

    private fun finishJob(jobId: String, startId: Int) {
        if (_jobState.value?.jobId == jobId) {
            _jobState.value = null
        }
        if (activeJobCount.decrementAndGet() <= 0) {
            activeJobCount.set(0)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelfResult(startId)
        }
    }

    private fun promoteForeground(
        jobId: String,
        title: String,
        progressPct: Int,
        maxPct: Int,
        indeterminate: Boolean
    ) {
        val notif = buildNotification(jobId, title, "Starting...", progressPct, maxPct, indeterminate)
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, notif, fgsType)
    }

    private fun updateNotification(
        jobId: String,
        title: String,
        content: String,
        progressPct: Int,
        indeterminate: Boolean
    ) {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        mgr.notify(NOTIF_ID, buildNotification(jobId, title, content, progressPct, 100, indeterminate))
    }

    private fun buildNotification(
        jobId: String,
        title: String,
        content: String,
        progressPct: Int,
        maxPct: Int,
        indeterminate: Boolean
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = PendingIntent.getService(
            this,
            jobId.hashCode(),
            Intent(this, ArchiveWorkService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_JOB_ID, jobId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .setProgress(maxPct, progressPct, indeterminate)
            .addAction(0, "Cancel", cancelIntent)
            .build()
    }

    private fun ensureNotificationChannel() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Archive Operations",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Progress notifications for archive compression and extraction"
        }
        mgr.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "ferrofiles_archive_ops"
        private const val NOTIF_ID = 4401

        private const val ACTION_EXTRACT = "com.ferrofiles.app.action.ARCHIVE_EXTRACT"
        private const val ACTION_COMPRESS = "com.ferrofiles.app.action.ARCHIVE_COMPRESS"
        private const val ACTION_CANCEL = "com.ferrofiles.app.action.ARCHIVE_CANCEL"

        private const val EXTRA_JOB_ID = "job_id"
        private const val EXTRA_ARCHIVE_PATH = "archive_path"
        private const val EXTRA_DEST_DIR = "dest_dir"
        private const val EXTRA_SELECTED_PATHS = "selected_paths"
        private const val EXTRA_PASSWORD = "password"
        private const val EXTRA_CONFLICT_MODE = "conflict_mode"

        private const val EXTRA_SOURCE_PATHS = "source_paths"
        private const val EXTRA_DEST_PATH = "dest_path"
        private const val EXTRA_FORMAT = "format"
        private const val EXTRA_LEVEL = "level"
        private const val EXTRA_SPLIT_BYTES = "split_bytes"
        private const val EXTRA_DELETE_ORIGINALS = "delete_originals"

        private val _jobState = MutableStateFlow<ArchiveJobUiState?>(null)
        val jobState: StateFlow<ArchiveJobUiState?> = _jobState.asStateFlow()

        private val _completionTick = MutableStateFlow(0)
        val completionTick: StateFlow<Int> = _completionTick.asStateFlow()

        private val extractWaiters = ConcurrentHashMap<String, CompletableDeferred<Result<ArchiveExtractResult>>>()
        private val compressWaiters = ConcurrentHashMap<String, CompletableDeferred<Result<ArchiveSplitResult>>>()

        fun enqueueExtract(
            context: Context,
            archivePath: String,
            destDir: String,
            selectedPaths: List<String> = emptyList(),
            password: String = "",
            conflictMode: ArchiveConflictMode = ArchiveConflictMode.OVERWRITE
        ): Pair<String, CompletableDeferred<Result<ArchiveExtractResult>>> {
            val jobId = UUID.randomUUID().toString()
            val deferred = CompletableDeferred<Result<ArchiveExtractResult>>()
            extractWaiters[jobId] = deferred

            val intent = Intent(context, ArchiveWorkService::class.java).apply {
                action = ACTION_EXTRACT
                putExtra(EXTRA_JOB_ID, jobId)
                putExtra(EXTRA_ARCHIVE_PATH, archivePath)
                putExtra(EXTRA_DEST_DIR, destDir)
                putStringArrayListExtra(EXTRA_SELECTED_PATHS, ArrayList(selectedPaths))
                putExtra(EXTRA_PASSWORD, password)
                putExtra(EXTRA_CONFLICT_MODE, conflictMode.name)
            }
            ContextCompat.startForegroundService(context, intent)
            return jobId to deferred
        }

        fun enqueueCompress(
            context: Context,
            sourcePaths: List<String>,
            destPath: String,
            format: ArchiveFormat,
            level: ArchiveCompressionLevel,
            password: String = "",
            splitBytes: Long = 0L,
            deleteOriginals: Boolean = false
        ): Pair<String, CompletableDeferred<Result<ArchiveSplitResult>>> {
            val jobId = UUID.randomUUID().toString()
            val deferred = CompletableDeferred<Result<ArchiveSplitResult>>()
            compressWaiters[jobId] = deferred

            val intent = Intent(context, ArchiveWorkService::class.java).apply {
                action = ACTION_COMPRESS
                putExtra(EXTRA_JOB_ID, jobId)
                putStringArrayListExtra(EXTRA_SOURCE_PATHS, ArrayList(sourcePaths))
                putExtra(EXTRA_DEST_PATH, destPath)
                putExtra(EXTRA_FORMAT, format.name)
                putExtra(EXTRA_LEVEL, level.name)
                putExtra(EXTRA_PASSWORD, password)
                putExtra(EXTRA_SPLIT_BYTES, splitBytes)
                putExtra(EXTRA_DELETE_ORIGINALS, deleteOriginals)
            }
            ContextCompat.startForegroundService(context, intent)
            return jobId to deferred
        }

        fun cancelJob(context: Context, jobId: String) {
            _jobState.value = _jobState.value?.let {
                if (it.jobId == jobId) it.copy(isCancelling = true) else it
            }
            FerroCoreBridge.cancelArchiveJob(jobId)
            val intent = Intent(context, ArchiveWorkService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_JOB_ID, jobId)
            }
            runCatching { context.startService(intent) }
        }
    }
}

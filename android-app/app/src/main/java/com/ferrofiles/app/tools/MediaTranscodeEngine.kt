package com.ferrofiles.app.tools

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.core.FerroFileEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class MediaTranscodeTarget(
    val label: String,
    val outputExtension: String,
    val mimeType: String,
    val targetHeightPx: Int?,
    val removeVideo: Boolean
) {
    VIDEO_TO_MP4_720P(
        label = "Kompres Video 720p • MP4",
        outputExtension = "mp4",
        mimeType = "video/mp4",
        targetHeightPx = 720,
        removeVideo = false
    ),
    VIDEO_TO_MP4_480P(
        label = "Kompres Video 480p • Ringan WA",
        outputExtension = "mp4",
        mimeType = "video/mp4",
        targetHeightPx = 480,
        removeVideo = false
    ),
    VIDEO_TO_AUDIO_M4A(
        label = "Ekstrak Audio • .m4a AAC",
        outputExtension = "m4a",
        mimeType = "audio/mp4",
        targetHeightPx = null,
        removeVideo = true
    ),
    AUDIO_TO_M4A(
        label = "Convert ke .m4a (AAC)",
        outputExtension = "m4a",
        mimeType = "audio/mp4",
        targetHeightPx = null,
        removeVideo = true
    );

    companion object {
        fun fromConvertFormat(format: ConvertTargetFormat): MediaTranscodeTarget? = when (format) {
            ConvertTargetFormat.VIDEO_TO_MP4_720P -> VIDEO_TO_MP4_720P
            ConvertTargetFormat.VIDEO_TO_MP4_480P -> VIDEO_TO_MP4_480P
            ConvertTargetFormat.VIDEO_TO_AUDIO_M4A -> VIDEO_TO_AUDIO_M4A
            ConvertTargetFormat.AUDIO_TO_M4A -> AUDIO_TO_M4A
            else -> null
        }
    }
}

object MediaTranscodeEngine {

    val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "mov", "webm", "3gp", "m4v", "avi")
    val AUDIO_EXTENSIONS = setOf("mp3", "wav", "flac", "ogg", "aac", "opus", "amr", "wma")

    fun isTranscodableVideo(extensionOrName: String): Boolean {
        val ext = extractLowerExtension(extensionOrName)
        return ext in VIDEO_EXTENSIONS
    }

    fun isTranscodableAudio(extensionOrName: String): Boolean {
        val ext = extractLowerExtension(extensionOrName)
        return ext in AUDIO_EXTENSIONS
    }

    private fun extractLowerExtension(extensionOrName: String): String {
        val clean = extensionOrName.trim().lowercase()
        if (clean.isEmpty()) return ""
        val name = clean.substringAfterLast('/').substringAfterLast('\\')
        return if ('.' in name) name.substringAfterLast('.') else name
    }

    fun buildDefaultOutputFileName(
        sourceStem: String,
        target: MediaTranscodeTarget
    ): String {
        val cleanStem = FileConvertEngine.sanitizeOutputStem(sourceStem, fallback = "media")
        val suffix = when (target) {
            MediaTranscodeTarget.VIDEO_TO_MP4_720P -> "_720p"
            MediaTranscodeTarget.VIDEO_TO_MP4_480P -> "_480p"
            MediaTranscodeTarget.VIDEO_TO_AUDIO_M4A -> ""
            MediaTranscodeTarget.AUDIO_TO_M4A -> ""
        }
        return "$cleanStem$suffix.${target.outputExtension}"
    }

    suspend fun transcodeBatch(
        context: Context,
        entries: List<FerroFileEntry>,
        target: MediaTranscodeTarget,
        outputDir: String,
        customOutputStem: String? = null,
        onProgress: suspend (done: Int, total: Int, currentName: String) -> Unit = { _, _, _ -> }
    ): ConvertBatchResult = withContext(Dispatchers.IO) {
        val validEntries = entries.filter { !it.isDirectory }
        if (validEntries.isEmpty()) {
            return@withContext ConvertBatchResult(
                succeededCount = 0,
                failedCount = 0,
                outputPaths = emptyList(),
                outputDirectory = outputDir,
                errors = listOf("Tidak ada file media yang dipilih.")
            )
        }

        val destDir = File(outputDir).apply { if (!exists()) mkdirs() }
        val outputPaths = mutableListOf<String>()
        val errors = mutableListOf<String>()
        var succeededCount = 0
        var failedCount = 0
        val total = validEntries.size

        for ((index, entry) in validEntries.withIndex()) {
            currentCoroutineContext().ensureActive()
            onProgress(index, total, entry.name)
            val srcFile = File(entry.path)
            if (!srcFile.exists() || !srcFile.isFile) {
                failedCount++
                errors.add("${entry.name}: File tidak ditemukan")
                continue
            }

            val stemOverride = if (total == 1 && !customOutputStem.isNullOrBlank()) {
                customOutputStem
            } else {
                null
            }

            val res = runCatching {
                transcodeSingleFile(
                    context = context.applicationContext,
                    srcFile = srcFile,
                    target = target,
                    destDir = destDir,
                    customStem = stemOverride,
                    onItemPercent = { pct ->
                        onProgress(index, total, "${entry.name} ($pct%)")
                    }
                )
            }

            res.onSuccess { outFile ->
                succeededCount++
                outputPaths.add(outFile.absolutePath)
            }.onFailure { err ->
                failedCount++
                errors.add("${entry.name}: ${err.localizedMessage ?: "Transkode gagal"}")
            }
        }

        onProgress(total, total, "")

        if (outputPaths.isNotEmpty()) {
            runCatching {
                MediaScannerConnection.scanFile(
                    context.applicationContext,
                    outputPaths.toTypedArray(),
                    null,
                    null
                )
            }
            runCatching { FerroCoreBridge.scanStorage(destDir.absolutePath) }
        }

        ConvertBatchResult(
            succeededCount = succeededCount,
            failedCount = failedCount,
            outputPaths = outputPaths,
            outputDirectory = destDir.absolutePath,
            errors = errors
        )
    }

    @OptIn(UnstableApi::class)
    suspend fun transcodeSingleFile(
        context: Context,
        srcFile: File,
        target: MediaTranscodeTarget,
        destDir: File,
        customStem: String? = null,
        onItemPercent: suspend (Int) -> Unit = {}
    ): File {
        if (!destDir.exists()) destDir.mkdirs()
        val rawStem = customStem ?: srcFile.nameWithoutExtension.ifBlank { srcFile.name }
        val desiredName = if (customStem != null) {
            "${FileConvertEngine.sanitizeOutputStem(rawStem, "media")}.${target.outputExtension}"
        } else {
            buildDefaultOutputFileName(rawStem, target)
        }
        val finalDest = MediaCompressEngine.ensureUniqueFile(destDir, desiredName)
        val tempFile = File(destDir, ".ferro_tmp_${System.nanoTime()}.${target.outputExtension}")

        val appContext = context.applicationContext
        val handlerThread = HandlerThread("ferro-transformer-${System.nanoTime()}").apply { start() }
        val looper = handlerThread.looper
        val handler = Handler(looper)
        val progressFlow = MutableStateFlow(0)

        try {
            coroutineScope {
                val progressJob = launch {
                    progressFlow.collect { pct ->
                        if (pct > 0) {
                            onItemPercent(pct)
                        }
                    }
                }
                try {
                    suspendCancellableCoroutine<Unit> { continuation ->
                        var progressPollRunnable: Runnable? = null
                        var transformerRef: Transformer? = null
                        var finished = false

                        fun cleanupAndQuit() {
                            progressPollRunnable?.let { handler.removeCallbacks(it) }
                            handlerThread.quitSafely()
                        }

                        val builder = Transformer.Builder(appContext)
                            .setLooper(looper)
                            .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        if (!target.removeVideo) {
                            builder.setVideoMimeType(MimeTypes.VIDEO_H264)
                        }

                        builder.addListener(
                            object : Transformer.Listener {
                                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                    if (finished) return
                                    finished = true
                                    cleanupAndQuit()
                                    if (continuation.isActive) {
                                        continuation.resume(Unit)
                                    }
                                }

                                override fun onError(
                                    composition: Composition,
                                    exportResult: ExportResult,
                                    exportException: ExportException
                                ) {
                                    if (finished) return
                                    finished = true
                                    cleanupAndQuit()
                                    if (tempFile.exists()) tempFile.delete()
                                    if (continuation.isActive) {
                                        continuation.resumeWithException(exportException)
                                    }
                                }
                            }
                        )

                        val transformer = builder.build()
                        transformerRef = transformer

                        val mediaItem = MediaItem.fromUri(Uri.fromFile(srcFile))
                        val itemBuilder = EditedMediaItem.Builder(mediaItem)
                            .setRemoveVideo(target.removeVideo)
                        if (!target.removeVideo && target.targetHeightPx != null) {
                            val videoEffects: List<Effect> = listOf(
                                Presentation.createForHeight(target.targetHeightPx)
                            )
                            itemBuilder.setEffects(Effects(emptyList(), videoEffects))
                        }
                        val editedItem = itemBuilder.build()

                        val progressHolder = ProgressHolder()
                        val poller = object : Runnable {
                            override fun run() {
                                if (finished) return
                                val state = runCatching { transformer.getProgress(progressHolder) }
                                    .getOrDefault(Transformer.PROGRESS_STATE_UNAVAILABLE)
                                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                                    progressFlow.value = progressHolder.progress.coerceIn(0, 99)
                                }
                                handler.postDelayed(this, 200L)
                            }
                        }
                        progressPollRunnable = poller

                        continuation.invokeOnCancellation {
                            handler.post {
                                if (!finished) {
                                    finished = true
                                    runCatching { transformerRef?.cancel() }
                                    cleanupAndQuit()
                                    if (tempFile.exists()) tempFile.delete()
                                }
                            }
                        }

                        handler.post {
                            if (!continuation.isActive) {
                                finished = true
                                cleanupAndQuit()
                                return@post
                            }
                            runCatching {
                                transformer.start(editedItem, tempFile.absolutePath)
                                handler.postDelayed(poller, 200L)
                            }.onFailure { err ->
                                finished = true
                                cleanupAndQuit()
                                if (tempFile.exists()) tempFile.delete()
                                if (continuation.isActive) {
                                    continuation.resumeWithException(err)
                                }
                            }
                        }
                    }
                } finally {
                    progressJob.cancel()
                }
            }

            check(tempFile.exists() && tempFile.length() > 0L) {
                "Berkas hasil transkode kosong atau gagal dibuat"
            }
            val safeFinalDest = MediaCompressEngine.ensureUniqueFile(destDir, finalDest.name)
            if (!tempFile.renameTo(safeFinalDest)) {
                tempFile.copyTo(safeFinalDest, overwrite = false)
                tempFile.delete()
            }
            onItemPercent(100)
            return safeFinalDest
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
            handlerThread.quitSafely()
        }
    }
}

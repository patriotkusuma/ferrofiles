package com.ferrofiles.app.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.os.Build
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.core.FerroNative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class CompressTargetFormat(
    val extension: String,
    val label: String,
    val mimeType: String
) {
    JPEG("jpg", "JPG", "image/jpeg"),
    WEBP("webp", "WebP", "image/webp")
}

enum class CompressPreset(
    val label: String,
    val chipLabel: String,
    val summary: String,
    val defaultFormat: CompressTargetFormat,
    val defaultQuality: Int,
    val defaultMaxDimensionPx: Int?
) {
    WA_SOCIAL(
        label = "WA & Sosmed",
        chipLabel = "WA Hemat",
        summary = "JPEG 75% • maks 1600px",
        defaultFormat = CompressTargetFormat.JPEG,
        defaultQuality = 75,
        defaultMaxDimensionPx = 1600
    ),
    BALANCED(
        label = "Seimbang",
        chipLabel = "Seimbang",
        summary = "WebP 84% • maks 2048px",
        defaultFormat = CompressTargetFormat.WEBP,
        defaultQuality = 84,
        defaultMaxDimensionPx = 2048
    ),
    ULTRA_SMALL(
        label = "Ultra Hemat",
        chipLabel = "Ultra Hemat",
        summary = "WebP 60% • maks 1280px",
        defaultFormat = CompressTargetFormat.WEBP,
        defaultQuality = 60,
        defaultMaxDimensionPx = 1280
    ),
    CUSTOM(
        label = "Kustom",
        chipLabel = "Kustom",
        summary = "Atur format, kualitas & resolusi",
        defaultFormat = CompressTargetFormat.WEBP,
        defaultQuality = 82,
        defaultMaxDimensionPx = 2048
    )
}

data class CompressOptions(
    val preset: CompressPreset = CompressPreset.BALANCED,
    val targetFormat: CompressTargetFormat = preset.defaultFormat,
    val quality: Int = preset.defaultQuality,
    val maxDimensionPx: Int? = preset.defaultMaxDimensionPx,
    val stripMetadata: Boolean = false,
    val replaceOriginal: Boolean = false
)

data class CompressBatchResult(
    val succeededCount: Int,
    val failedCount: Int,
    val totalOriginalBytes: Long,
    val totalCompressedBytes: Long,
    val outputPaths: List<String>,
    val errors: List<String> = emptyList()
) {
    val savedBytes: Long
        get() = (totalOriginalBytes - totalCompressedBytes).coerceAtLeast(0L)

    val savingsPercent: Int
        get() = MediaCompressEngine.calculateSavingsPercent(totalOriginalBytes, totalCompressedBytes)
}

object MediaCompressEngine {

    val SUPPORTED_IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp")

    val MAX_DIMENSION_CHOICES: List<Int?> = listOf(null, 2560, 2048, 1600, 1080)

    const val MIN_QUALITY = 25
    const val MAX_QUALITY = 98

    private val imageBoundsCache = ConcurrentHashMap<String, Pair<Int, Int>>()

    @Suppress("DEPRECATION")
    private val SAFE_EXIF_TAGS = arrayOf(
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME,
        ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
        ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_ISO_SPEED_RATINGS,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FLASH,
        ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_ARTIST,
        ExifInterface.TAG_COPYRIGHT,
        ExifInterface.TAG_SOFTWARE,
        ExifInterface.TAG_USER_COMMENT,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_DATESTAMP
    )

    fun isCompressibleImage(extensionOrFileName: String): Boolean {
        val clean = extensionOrFileName.trim().lowercase()
        if (clean.isEmpty()) return false
        val name = clean.substringAfterLast('/').substringAfterLast('\\')
        val ext = if ('.' in name) name.substringAfterLast('.') else name
        return ext in SUPPORTED_IMAGE_EXTENSIONS
    }

    fun isCompressibleImage(entry: FerroFileEntry): Boolean =
        !entry.isDirectory && isCompressibleImage(entry.extension.ifBlank { entry.name })

    fun computeSampleSize(srcWidth: Int, srcHeight: Int, reqMaxDim: Int?): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || reqMaxDim == null || reqMaxDim <= 0) return 1
        val maxSrc = maxOf(srcWidth, srcHeight)
        var inSampleSize = 1
        while ((maxSrc / (inSampleSize * 2)) >= reqMaxDim) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    fun computeScaledDimensions(srcWidth: Int, srcHeight: Int, maxDim: Int?): Pair<Int, Int> {
        if (srcWidth <= 0 || srcHeight <= 0) {
            return srcWidth.coerceAtLeast(0) to srcHeight.coerceAtLeast(0)
        }
        if (maxDim == null || maxDim <= 0) return srcWidth to srcHeight
        val longest = maxOf(srcWidth, srcHeight)
        if (longest <= maxDim) return srcWidth to srcHeight
        return if (srcWidth >= srcHeight) {
            val scaledH = (srcHeight * (maxDim.toDouble() / srcWidth.toDouble()))
                .roundToInt()
                .coerceIn(1, maxDim)
            maxDim to scaledH
        } else {
            val scaledW = (srcWidth * (maxDim.toDouble() / srcHeight.toDouble()))
                .roundToInt()
                .coerceIn(1, maxDim)
            scaledW to maxDim
        }
    }

    fun calculateSavingsPercent(originalBytes: Long, compressedBytes: Long): Int {
        if (originalBytes <= 0L || compressedBytes >= originalBytes) return 0
        return (((originalBytes - compressedBytes) * 100.0) / originalBytes.toDouble())
            .roundToInt()
            .coerceIn(0, 100)
    }

    /**
     * Fast non-decoding estimator for compressed output size across one or multiple image entries.
     * When [context] is non-null and files are readable, inspects image bounds cheaply with
     * `inJustDecodeBounds = true` (cached per path/size/mtime); otherwise falls back to a
     * deterministic resolution + format + quality heuristic (safe for JVM unit tests).
     */
    fun estimateCompressedBytes(
        entries: List<FerroFileEntry>,
        options: CompressOptions,
        context: Context? = null
    ): Long {
        val candidates = entries.filter { isCompressibleImage(it) }
        if (candidates.isEmpty()) return 0L

        val clampedQ = options.quality.coerceIn(MIN_QUALITY, MAX_QUALITY)
        val qNorm = (clampedQ - MIN_QUALITY).toDouble() / (MAX_QUALITY - MIN_QUALITY).toDouble()
        val baseQualityCurve = 0.20 + 0.88 * qNorm.pow(1.45)
        val formatCurve = when (options.targetFormat) {
            CompressTargetFormat.JPEG -> baseQualityCurve
            CompressTargetFormat.WEBP -> baseQualityCurve * 0.74
        }

        var totalEstimated = 0L
        for (entry in candidates) {
            val file = File(entry.path)
            val origBytes = when {
                entry.sizeBytes > 0L -> entry.sizeBytes
                context != null && file.isFile -> file.length()
                else -> 0L
            }
            if (origBytes <= 0L) continue

            val ext = entry.extension.ifBlank { entry.name.substringAfterLast('.', "") }.lowercase()
            val inputFormatFactor = when (ext) {
                "bmp" -> 0.18
                "png" -> 0.42
                "heic", "heif" -> 1.08
                else -> 1.0
            }

            val bounds = if (context != null) readCachedImageBounds(file, entry) else null
            val scaleFactor = if (options.maxDimensionPx == null || options.maxDimensionPx <= 0) {
                1.0
            } else if (bounds != null && bounds.first > 0 && bounds.second > 0) {
                val (srcW, srcH) = bounds
                val (dstW, dstH) = computeScaledDimensions(srcW, srcH, options.maxDimensionPx)
                val areaRatio = (dstW.toDouble() * dstH.toDouble()) / (srcW.toDouble() * srcH.toDouble())
                areaRatio.pow(0.88).coerceIn(0.08, 1.0)
            } else {
                val assumedLongEdge = when {
                    ext == "bmp" -> 2400.0
                    ext == "png" -> (origBytes / 1024.0).coerceIn(1200.0, 4000.0)
                    origBytes >= 3_000_000L -> 4000.0
                    origBytes >= 1_000_000L -> 3000.0
                    origBytes >= 350_000L -> 2200.0
                    else -> 1600.0
                }
                val edgeRatio = (options.maxDimensionPx.toDouble() / assumedLongEdge).coerceIn(0.15, 1.0)
                (edgeRatio * edgeRatio).pow(0.88).coerceIn(0.08, 1.0)
            }

            val metadataOverhead = if (options.stripMetadata && origBytes > 40_000L) {
                minOf(24_000L, (origBytes * 0.02).roundToLong())
            } else {
                0L
            }

            val rawEstimate = (origBytes.toDouble() * inputFormatFactor * scaleFactor * formatCurve).roundToLong() - metadataOverhead
            val minFloor = minOf(origBytes, 1024L).coerceAtLeast(1L)
            val maxCeiling = (origBytes * 1.10).roundToLong().coerceAtLeast(minFloor)
            totalEstimated += rawEstimate.coerceIn(minFloor, maxCeiling)
        }
        return totalEstimated
    }

    private fun readCachedImageBounds(file: File, entry: FerroFileEntry): Pair<Int, Int>? {
        if (!file.isFile || !file.canRead()) return null
        val cacheKey = "${entry.path}|${entry.sizeBytes}|${entry.mtimeEpochSec}"
        imageBoundsCache[cacheKey]?.let { return it }
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            if (opts.outWidth > 0 && opts.outHeight > 0) {
                (opts.outWidth to opts.outHeight).also { imageBoundsCache[cacheKey] = it }
            } else {
                null
            }
        }.getOrNull()
    }

    fun ensureUniqueFile(dir: File, desiredName: String): File {
        var candidate = File(dir, desiredName)
        if (!candidate.exists()) return candidate
        val dotIdx = desiredName.lastIndexOf('.')
        val stem = if (dotIdx > 0) desiredName.substring(0, dotIdx) else desiredName
        val ext = if (dotIdx > 0) desiredName.substring(dotIdx) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "$stem ($counter)$ext")
            counter++
        }
        return candidate
    }

    fun buildCompressedOutputFile(
        sourceFile: File,
        targetFormat: CompressTargetFormat,
        replaceOriginal: Boolean
    ): File {
        val parent = sourceFile.parentFile ?: File(".")
        val stem = sourceFile.nameWithoutExtension.ifBlank { sourceFile.name.ifBlank { "image" } }
        val ext = targetFormat.extension
        if (replaceOriginal) {
            val srcExt = sourceFile.extension.lowercase()
            val sameContainer = (targetFormat == CompressTargetFormat.JPEG && (srcExt == "jpg" || srcExt == "jpeg")) ||
                srcExt == ext
            if (sameContainer) return sourceFile
            val candidate = File(parent, "$stem.$ext")
            return if (candidate.exists() && candidate.absolutePath != sourceFile.absolutePath) {
                ensureUniqueFile(parent, "$stem.$ext")
            } else {
                candidate
            }
        }
        return ensureUniqueFile(parent, "${stem}_compressed.$ext")
    }

    suspend fun compressBatch(
        context: Context,
        entries: List<FerroFileEntry>,
        options: CompressOptions,
        onProgress: suspend (done: Int, total: Int, currentName: String) -> Unit = { _, _, _ -> }
    ): CompressBatchResult = withContext(Dispatchers.IO) {
        val candidates = entries.filter { isCompressibleImage(it) }
        val total = candidates.size
        if (total == 0) {
            return@withContext CompressBatchResult(
                succeededCount = 0,
                failedCount = 0,
                totalOriginalBytes = 0L,
                totalCompressedBytes = 0L,
                outputPaths = emptyList(),
                errors = listOf("Tidak ada gambar yang didukung untuk dikompres.")
            )
        }

        val clampedQuality = options.quality.coerceIn(MIN_QUALITY, MAX_QUALITY)
        val outputPaths = mutableListOf<String>()
        val removedOriginals = mutableListOf<String>()
        val touchedParentDirs = linkedSetOf<String>()
        val errors = mutableListOf<String>()
        var succeededCount = 0
        var failedCount = 0
        var totalOriginalBytes = 0L
        var totalCompressedBytes = 0L

        for ((index, entry) in candidates.withIndex()) {
            currentCoroutineContext().ensureActive()
            onProgress(index, total, entry.name)

            val srcFile = File(entry.path)
            if (!srcFile.exists() || !srcFile.isFile || srcFile.length() <= 0L) {
                failedCount++
                errors.add("${entry.name}: File tidak ditemukan atau kosong")
                continue
            }

            val originalLen = srcFile.length()
            val res = runCatching {
                compressSingleFile(
                    srcFile = srcFile,
                    options = options.copy(quality = clampedQuality)
                )
            }

            res.onSuccess { outcome ->
                succeededCount++
                totalOriginalBytes += originalLen
                totalCompressedBytes += outcome.compressedBytes
                outputPaths.add(outcome.outputFile.absolutePath)
                outcome.outputFile.parentFile?.absolutePath?.let { touchedParentDirs.add(it) }
                if (outcome.removedOriginalPath != null) {
                    removedOriginals.add(outcome.removedOriginalPath)
                }
            }.onFailure { err ->
                failedCount++
                errors.add("${entry.name}: ${err.localizedMessage ?: "Gagal mengompres"}")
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
            if (removedOriginals.isNotEmpty() && FerroCoreBridge.isNativeEngineActive()) {
                runCatching {
                    FerroNative.removePathsFromIndex(JSONArray(removedOriginals).toString())
                }
            }
            for (dirPath in touchedParentDirs) {
                runCatching { FerroCoreBridge.scanStorage(dirPath) }
            }
        }

        CompressBatchResult(
            succeededCount = succeededCount,
            failedCount = failedCount,
            totalOriginalBytes = totalOriginalBytes,
            totalCompressedBytes = totalCompressedBytes,
            outputPaths = outputPaths,
            errors = errors
        )
    }

    private data class SingleCompressOutcome(
        val outputFile: File,
        val compressedBytes: Long,
        val removedOriginalPath: String?
    )

    private fun compressSingleFile(
        srcFile: File,
        options: CompressOptions
    ): SingleCompressOutcome {
        val parentDir = srcFile.parentFile ?: File(".")
        if (!parentDir.exists()) parentDir.mkdirs()

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(srcFile.absolutePath, boundsOpts)
        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight
        require(srcW > 0 && srcH > 0) { "Format gambar tidak dapat didekode" }

        val orientation = readExifOrientation(srcFile)
        val initialSample = computeSampleSize(srcW, srcH, options.maxDimensionPx)
        var decoded = decodeWithOomFallback(srcFile, initialSample)
            ?: error("Memori tidak cukup atau gambar rusak")

        var working: Bitmap? = null
        var scaled: Bitmap? = null
        var flattened: Bitmap? = null
        val tempFile = File(parentDir, ".ferro_cmp_${System.nanoTime()}.${options.targetFormat.extension}")

        try {
            working = applyExifOrientation(decoded, orientation)
            if (working !== decoded) {
                decoded.recycle()
            }
            val current = working

            val (targetW, targetH) = computeScaledDimensions(
                srcWidth = current.width,
                srcHeight = current.height,
                maxDim = options.maxDimensionPx
            )
            scaled = if (targetW != current.width || targetH != current.height) {
                Bitmap.createScaledBitmap(current, targetW, targetH, true)
            } else {
                current
            }
            if (scaled !== current) {
                current.recycle()
            }

            val encodeTarget = if (scaled.hasAlpha() && options.targetFormat == CompressTargetFormat.JPEG) {
                Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888).also { bmp ->
                    val canvas = Canvas(bmp)
                    canvas.drawColor(Color.WHITE)
                    canvas.drawBitmap(scaled, 0f, 0f, null)
                    flattened = bmp
                }
            } else {
                scaled
            }

            @Suppress("DEPRECATION")
            val compressFormat = when (options.targetFormat) {
                CompressTargetFormat.JPEG -> Bitmap.CompressFormat.JPEG
                CompressTargetFormat.WEBP -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Bitmap.CompressFormat.WEBP_LOSSY
                    } else {
                        Bitmap.CompressFormat.WEBP
                    }
                }
            }

            val ok = tempFile.outputStream().buffered().use { out ->
                encodeTarget.compress(compressFormat, options.quality, out)
            }
            check(ok && tempFile.exists() && tempFile.length() > 0L) {
                "Gagal menulis berkas hasil kompresi"
            }

            if (!options.stripMetadata && options.targetFormat == CompressTargetFormat.JPEG) {
                copySafeExifTagsToJpeg(srcFile, tempFile)
            }

            val plannedDest = buildCompressedOutputFile(
                sourceFile = srcFile,
                targetFormat = options.targetFormat,
                replaceOriginal = options.replaceOriginal
            )
            val finalDest = if (options.replaceOriginal) {
                plannedDest
            } else {
                ensureUniqueFile(parentDir, plannedDest.name)
            }

            var removedOrigPath: String? = null
            if (options.replaceOriginal && finalDest.absolutePath == srcFile.absolutePath) {
                if (!tempFile.renameTo(finalDest)) {
                    tempFile.copyTo(finalDest, overwrite = true)
                    tempFile.delete()
                }
            } else {
                val safeDest = if (finalDest.exists()) {
                    ensureUniqueFile(parentDir, finalDest.name)
                } else {
                    finalDest
                }
                if (!tempFile.renameTo(safeDest)) {
                    tempFile.copyTo(safeDest, overwrite = false)
                    tempFile.delete()
                }
                if (options.replaceOriginal && safeDest.absolutePath != srcFile.absolutePath) {
                    if (srcFile.delete()) {
                        removedOrigPath = srcFile.absolutePath
                    }
                }
                return SingleCompressOutcome(
                    outputFile = safeDest,
                    compressedBytes = safeDest.length(),
                    removedOriginalPath = removedOrigPath
                )
            }

            return SingleCompressOutcome(
                outputFile = finalDest,
                compressedBytes = finalDest.length(),
                removedOriginalPath = null
            )
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
            flattened?.let { if (!it.isRecycled) it.recycle() }
            scaled?.let { if (!it.isRecycled) it.recycle() }
            working?.let { if (!it.isRecycled) it.recycle() }
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    private fun decodeWithOomFallback(file: File, initialSampleSize: Int): Bitmap? {
        var sample = initialSampleSize.coerceAtLeast(1)
        repeat(4) {
            try {
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                return BitmapFactory.decodeFile(file.absolutePath, opts)
            } catch (_: OutOfMemoryError) {
                sample *= 2
            }
        }
        return null
    }

    internal fun readExifOrientation(file: File): Int = runCatching {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    internal fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    private fun copySafeExifTagsToJpeg(srcFile: File, dstJpegFile: File) {
        runCatching {
            val srcExif = ExifInterface(srcFile.absolutePath)
            val dstExif = ExifInterface(dstJpegFile.absolutePath)
            var copiedAny = false
            for (tag in SAFE_EXIF_TAGS) {
                val value = srcExif.getAttribute(tag)
                if (!value.isNullOrEmpty()) {
                    dstExif.setAttribute(tag, value)
                    copiedAny = true
                }
            }
            dstExif.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL.toString()
            )
            dstExif.saveAttributes()
        }
    }
}

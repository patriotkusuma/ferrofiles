package com.ferrofiles.app.ui.tools

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.tools.CompressBatchResult
import com.ferrofiles.app.tools.CompressOptions
import com.ferrofiles.app.tools.CompressPreset
import com.ferrofiles.app.tools.CompressTargetFormat
import com.ferrofiles.app.tools.ConvertBatchResult
import com.ferrofiles.app.tools.ConvertTargetFormat
import com.ferrofiles.app.tools.FileConvertEngine
import com.ferrofiles.app.tools.MediaCompressEngine
import com.ferrofiles.app.ui.components.FerroGlassCard
import com.ferrofiles.app.ui.components.formatBytes
import com.ferrofiles.app.ui.theme.EmeraldAccent
import com.ferrofiles.app.ui.theme.LocalFerroTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhotoCompressDialog(
    targets: List<FerroFileEntry>,
    onDismiss: () -> Unit,
    onCompleted: (List<String>) -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalFerroTheme.current
    val scope = rememberCoroutineScope()

    val imageTargets = remember(targets) {
        targets.filter { MediaCompressEngine.isCompressibleImage(it) }
    }
    val totalInputBytes = remember(imageTargets) {
        imageTargets.sumOf { it.sizeBytes.coerceAtLeast(0L) }
    }

    var preset by remember { mutableStateOf(CompressPreset.WA_SOCIAL) }
    var targetFormat by remember { mutableStateOf(CompressPreset.WA_SOCIAL.defaultFormat) }
    var quality by remember { mutableIntStateOf(CompressPreset.WA_SOCIAL.defaultQuality) }
    var maxDimensionPx by remember { mutableStateOf(CompressPreset.WA_SOCIAL.defaultMaxDimensionPx) }
    var stripMetadata by remember { mutableStateOf(false) }
    var replaceOriginal by remember { mutableStateOf(false) }

    val estimatedBytes = remember(imageTargets, preset, targetFormat, quality, maxDimensionPx, stripMetadata) {
        MediaCompressEngine.estimateCompressedBytes(
            entries = imageTargets,
            options = CompressOptions(
                preset = preset,
                targetFormat = targetFormat,
                quality = quality,
                maxDimensionPx = maxDimensionPx,
                stripMetadata = stripMetadata,
                replaceOriginal = replaceOriginal
            ),
            context = context
        )
    }
    val estimatedSavingsPct = remember(totalInputBytes, estimatedBytes) {
        MediaCompressEngine.calculateSavingsPercent(totalInputBytes, estimatedBytes)
    }

    var isRunning by remember { mutableStateOf(false) }
    var progressDone by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(0) }
    var currentFileName by remember { mutableStateOf("") }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var batchResult by remember { mutableStateOf<CompressBatchResult?>(null) }
    var cancelledNotice by remember { mutableStateOf(false) }

    val finishAction = {
        val res = batchResult
        if (res != null && res.succeededCount > 0) {
            onCompleted(res.outputPaths)
        } else {
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (!isRunning) {
                finishAction()
            }
        },
        containerColor = tokens.dialogSurface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        icon = {
            Icon(
                imageVector = if (batchResult != null) Icons.Default.CheckCircle else Icons.Default.Compress,
                contentDescription = null,
                tint = if (batchResult != null && (batchResult?.succeededCount ?: 0) > 0) {
                    EmeraldAccent
                } else {
                    MaterialTheme.colorScheme.primary
                }
            )
        },
        title = {
            Text(
                text = when {
                    batchResult != null -> "Hasil Kompresi Foto"
                    isRunning -> "Mengompres Foto..."
                    else -> "Kompres Foto (${imageTargets.size})"
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (imageTargets.isEmpty()) {
                    FerroGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Pilih minimal 1 gambar (JPG, PNG, WebP, HEIC, HEIF, atau BMP) untuk dikompres.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                } else if (isRunning) {
                    FerroGlassCard(
                        selected = true,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val total = progressTotal.coerceAtLeast(1)
                            val fraction = (progressDone.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Memproses $progressDone / $total foto",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${(fraction * 100f).roundToInt()}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier.fillMaxWidth(),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = tokens.cardBorder
                            )
                            if (currentFileName.isNotBlank()) {
                                Text(
                                    text = currentFileName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                } else if (batchResult != null) {
                    val res = batchResult!!
                    FerroGlassCard(
                        selected = res.succeededCount > 0,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (res.succeededCount > 0) {
                                    "${formatBytes(res.totalOriginalBytes)} → ${formatBytes(res.totalCompressedBytes)} • Hemat ${res.savingsPercent}%"
                                } else {
                                    "Kompresi gagal untuk semua file"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (res.succeededCount > 0) EmeraldAccent else MaterialTheme.colorScheme.error
                            )
                            if (res.succeededCount > 0) {
                                Text(
                                    text = "${res.succeededCount} foto selesai • Ruang dihemat ${formatBytes(res.savedBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                res.outputPaths.firstOrNull()?.let { firstPath ->
                                    Text(
                                        text = "Lokasi: ${File(firstPath).parent.orEmpty()}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (res.failedCount > 0) {
                                Text(
                                    text = "${res.failedCount} gagal: ${res.errors.take(2).joinToString("; ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                } else {
                    FerroGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = if (imageTargets.size == 1) {
                                    imageTargets.first().name
                                } else {
                                    "${imageTargets.size} foto dipilih"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Ukuran total asal: ${formatBytes(totalInputBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (totalInputBytes > 0L && estimatedBytes > 0L) {
                                Spacer(Modifier.height(4.dp))
                                val estimateLabel = if (estimatedSavingsPct > 0) {
                                    "Est. ~${formatBytes(estimatedBytes)} (Hemat ~$estimatedSavingsPct%)"
                                } else {
                                    "Est. ~${formatBytes(estimatedBytes)}"
                                }
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (estimatedSavingsPct > 0) {
                                        EmeraldAccent.copy(alpha = 0.16f)
                                    } else {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (estimatedSavingsPct > 0) {
                                            EmeraldAccent.copy(alpha = 0.45f)
                                        } else {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                                        }
                                    )
                                ) {
                                    Text(
                                        text = estimateLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (estimatedSavingsPct > 0) {
                                            EmeraldAccent
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        },
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (cancelledNotice) {
                        Text(
                            text = "Kompresi dibatalkan.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    SectionLabel("Preset Kompresi")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CompressPreset.entries.forEach { item ->
                            val selected = preset == item
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    preset = item
                                    if (item != CompressPreset.CUSTOM) {
                                        targetFormat = item.defaultFormat
                                        quality = item.defaultQuality
                                        maxDimensionPx = item.defaultMaxDimensionPx
                                    }
                                },
                                label = { Text(item.chipLabel) },
                                shape = RoundedCornerShape(50),
                                colors = toolChipColors(),
                                border = toolChipBorder(selected)
                            )
                        }
                    }
                    Text(
                        text = preset.summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )

                    SectionLabel("Format Target")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CompressTargetFormat.entries.forEach { fmt ->
                            val selected = targetFormat == fmt
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    targetFormat = fmt
                                    preset = CompressPreset.CUSTOM
                                },
                                label = { Text(fmt.label) },
                                shape = RoundedCornerShape(50),
                                colors = toolChipColors(),
                                border = toolChipBorder(selected)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SectionLabel("Kualitas Gambar")
                        Text(
                            text = "$quality%",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = quality.toFloat(),
                        onValueChange = { value ->
                            quality = value.roundToInt().coerceIn(
                                MediaCompressEngine.MIN_QUALITY,
                                MediaCompressEngine.MAX_QUALITY
                            )
                            preset = CompressPreset.CUSTOM
                        },
                        valueRange = MediaCompressEngine.MIN_QUALITY.toFloat()..MediaCompressEngine.MAX_QUALITY.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = tokens.cardBorder
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    SectionLabel("Resolusi Maksimal")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        MediaCompressEngine.MAX_DIMENSION_CHOICES.forEach { dim ->
                            val selected = maxDimensionPx == dim
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    maxDimensionPx = dim
                                    preset = CompressPreset.CUSTOM
                                },
                                label = { Text(if (dim == null) "Asli" else "${dim}px") },
                                shape = RoundedCornerShape(50),
                                colors = toolChipColors(),
                                border = toolChipBorder(selected)
                            )
                        }
                    }

                    ToolSwitchRow(
                        title = "Hapus EXIF/Lokasi",
                        subtitle = "Bersihkan koordinat GPS & info kamera",
                        checked = stripMetadata,
                        onCheckedChange = { stripMetadata = it }
                    )

                    ToolSwitchRow(
                        title = "Timpa file asli",
                        subtitle = if (replaceOriginal) {
                            "Perhatian: file sumber akan diganti permanen"
                        } else {
                            "Aman: simpan salinan (<nama>_compressed)"
                        },
                        checked = replaceOriginal,
                        warnWhenActive = true,
                        onCheckedChange = { replaceOriginal = it }
                    )
                }
            }
        },
        confirmButton = {
            when {
                imageTargets.isEmpty() -> {
                    Button(onClick = onDismiss) {
                        Text("Tutup")
                    }
                }
                isRunning -> Unit
                batchResult != null -> {
                    Button(
                        onClick = finishAction,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text("Selesai")
                    }
                }
                else -> {
                    Button(
                        onClick = {
                            cancelledNotice = false
                            isRunning = true
                            progressDone = 0
                            progressTotal = imageTargets.size
                            currentFileName = imageTargets.firstOrNull()?.name.orEmpty()
                            val options = CompressOptions(
                                preset = preset,
                                targetFormat = targetFormat,
                                quality = quality,
                                maxDimensionPx = maxDimensionPx,
                                stripMetadata = stripMetadata,
                                replaceOriginal = replaceOriginal
                            )
                            activeJob = scope.launch {
                                try {
                                    val res = MediaCompressEngine.compressBatch(
                                        context = context,
                                        entries = imageTargets,
                                        options = options,
                                        onProgress = { done, total, currentName ->
                                            progressDone = done
                                            progressTotal = total
                                            if (currentName.isNotBlank()) {
                                                currentFileName = currentName
                                            }
                                        }
                                    )
                                    batchResult = res
                                } catch (_: CancellationException) {
                                    cancelledNotice = true
                                } finally {
                                    isRunning = false
                                    activeJob = null
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text("Kompres Sekarang")
                    }
                }
            }
        },
        dismissButton = {
            when {
                isRunning -> {
                    TextButton(
                        onClick = { activeJob?.cancel() }
                    ) {
                        Text("Batalkan", color = MaterialTheme.colorScheme.error)
                    }
                }
                batchResult == null && imageTargets.isNotEmpty() -> {
                    TextButton(onClick = onDismiss) {
                        Text("Batal")
                    }
                }
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileConvertDialog(
    targets: List<FerroFileEntry>,
    currentDir: String,
    onDismiss: () -> Unit,
    onCompleted: (List<String>) -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalFerroTheme.current
    val scope = rememberCoroutineScope()

    val fileTargets = remember(targets) { targets.filter { !it.isDirectory } }
    val availableFormats = remember(fileTargets) {
        FileConvertEngine.availableTargetsFor(fileTargets)
    }
    val totalBytes = remember(fileTargets) {
        fileTargets.sumOf { it.sizeBytes.coerceAtLeast(0L) }
    }

    var selectedFormat by remember(availableFormats) {
        mutableStateOf(availableFormats.firstOrNull())
    }
    val defaultCustomBase = remember(fileTargets, selectedFormat) {
        val firstStem = File(fileTargets.firstOrNull()?.path.orEmpty()).nameWithoutExtension.ifBlank { "output" }
        when (selectedFormat) {
            ConvertTargetFormat.IMAGES_TO_PDF -> "${firstStem}_merged"
            ConvertTargetFormat.JSON_PRETTY -> "${firstStem}_pretty"
            ConvertTargetFormat.JSON_MINIFY -> "${firstStem}_minified"
            ConvertTargetFormat.VIDEO_TO_MP4_720P -> "${firstStem}_720p"
            ConvertTargetFormat.VIDEO_TO_MP4_480P -> "${firstStem}_480p"
            else -> firstStem
        }
    }
    var customOutputName by remember(defaultCustomBase) { mutableStateOf(defaultCustomBase) }

    var isRunning by remember { mutableStateOf(false) }
    var progressDone by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(0) }
    var currentFileName by remember { mutableStateOf("") }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var convertResult by remember { mutableStateOf<ConvertBatchResult?>(null) }
    var cancelledNotice by remember { mutableStateOf(false) }

    val showCustomNameField = selectedFormat != null && (
        selectedFormat!!.isMergeIntoSingleOutput || fileTargets.size == 1
        ) && selectedFormat != ConvertTargetFormat.PDF_TO_PNG &&
        selectedFormat != ConvertTargetFormat.PDF_TO_JPG

    val finishAction = {
        val res = convertResult
        if (res != null && res.succeededCount > 0) {
            onCompleted(res.outputPaths)
        } else {
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (!isRunning) {
                finishAction()
            }
        },
        containerColor = tokens.dialogSurface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        icon = {
            Icon(
                imageVector = if (convertResult != null) Icons.Default.CheckCircle else Icons.Default.SwapHoriz,
                contentDescription = null,
                tint = if (convertResult != null && (convertResult?.succeededCount ?: 0) > 0) {
                    EmeraldAccent
                } else {
                    MaterialTheme.colorScheme.primary
                }
            )
        },
        title = {
            Text(
                text = when {
                    convertResult != null -> "Hasil Konversi File"
                    isRunning -> "Mengonversi File..."
                    else -> "Konversi File (${fileTargets.size})"
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FerroGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val summaryTitle = if (fileTargets.size == 1) {
                            fileTargets.first().name
                        } else {
                            val preview = fileTargets.take(2).joinToString(", ") { it.name }
                            val extra = (fileTargets.size - 2).coerceAtLeast(0)
                            if (extra > 0) "$preview (+$extra lainnya)" else preview
                        }
                        Text(
                            text = summaryTitle.ifBlank { "Tidak ada file terpilih" },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${fileTargets.size} file • ${formatBytes(totalBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (availableFormats.isEmpty()) {
                    FerroGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Pilih file dalam satu kelompok yang kompatibel: Gambar (JPG/PNG/WebP/HEIC/BMP), Video (MP4/MKV/MOV/WebM/AVI/3GP/M4V), Audio (MP3/WAV/FLAC/OGG/AAC/Opus/AMR/WMA), PDF, Teks/Kode (TXT/MD/JSON/CSV/TSV/XML/YAML), atau HTML.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                } else if (isRunning) {
                    FerroGlassCard(
                        selected = true,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val total = progressTotal.coerceAtLeast(1)
                            val subPct = Regex("""\((\d{1,3})%\)""").find(currentFileName)
                                ?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 100)
                            val fraction = if (subPct != null) {
                                ((progressDone.toFloat() + (subPct / 100f)) / total.toFloat()).coerceIn(0f, 1f)
                            } else {
                                (progressDone.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Memproses $progressDone / $total",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${(fraction * 100f).roundToInt()}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier.fillMaxWidth(),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = tokens.cardBorder
                            )
                            if (currentFileName.isNotBlank()) {
                                Text(
                                    text = currentFileName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                } else if (convertResult != null) {
                    val res = convertResult!!
                    FerroGlassCard(
                        selected = res.succeededCount > 0,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (res.succeededCount > 0) {
                                    "Konversi Selesai • ${res.outputPaths.size} file dibuat"
                                } else {
                                    "Konversi gagal"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (res.succeededCount > 0) EmeraldAccent else MaterialTheme.colorScheme.error
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = res.outputDirectory,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            res.outputPaths.take(4).forEach { path ->
                                Text(
                                    text = "• ${File(path).name}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (res.outputPaths.size > 4) {
                                Text(
                                    text = "+${res.outputPaths.size - 4} file lainnya",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (res.failedCount > 0) {
                                Text(
                                    text = "${res.failedCount} gagal: ${res.errors.take(2).joinToString("; ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                } else {
                    if (cancelledNotice) {
                        Text(
                            text = "Konversi dibatalkan.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    SectionLabel("Format Tujuan")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        availableFormats.forEach { format ->
                            val selected = selectedFormat == format
                            FilterChip(
                                selected = selected,
                                onClick = { selectedFormat = format },
                                label = { Text(format.shortLabel) },
                                shape = RoundedCornerShape(50),
                                colors = toolChipColors(),
                                border = toolChipBorder(selected)
                            )
                        }
                    }

                    selectedFormat?.let { fmt ->
                        Text(
                            text = fmt.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    if (showCustomNameField && selectedFormat != null) {
                        val ext = selectedFormat!!.outputExtension
                        val cleanPreview = FileConvertEngine.sanitizeOutputStem(
                            rawName = if (customOutputName.trim().endsWith(".$ext", ignoreCase = true)) {
                                customOutputName.trim().dropLast(ext.length + 1)
                            } else {
                                customOutputName
                            },
                            fallback = "output"
                        )
                        OutlinedTextField(
                            value = customOutputName,
                            onValueChange = { customOutputName = it },
                            label = {
                                Text(
                                    if (selectedFormat!!.isMergeIntoSingleOutput) {
                                        "Nama File PDF Gabungan"
                                    } else {
                                        "Nama File Output"
                                    }
                                )
                            },
                            supportingText = {
                                Text(
                                    text = "Output: $cleanPreview.$ext",
                                    color = MaterialTheme.colorScheme.primary
                                )
                            },
                            singleLine = true,
                            colors = toolFieldColors(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Text(
                        text = "Simpan ke: $currentDir",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        confirmButton = {
            when {
                availableFormats.isEmpty() -> {
                    Button(onClick = onDismiss) {
                        Text("Tutup")
                    }
                }
                isRunning -> Unit
                convertResult != null -> {
                    Button(
                        onClick = finishAction,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text("Selesai")
                    }
                }
                else -> {
                    val chosen = selectedFormat
                    Button(
                        enabled = chosen != null && (!showCustomNameField || customOutputName.isNotBlank()),
                        onClick = {
                            val fmt = chosen ?: return@Button
                            cancelledNotice = false
                            isRunning = true
                            progressDone = 0
                            progressTotal = fileTargets.size
                            currentFileName = fileTargets.firstOrNull()?.name.orEmpty()
                            activeJob = scope.launch {
                                try {
                                    val res = FileConvertEngine.convertBatch(
                                        context = context,
                                        entries = fileTargets,
                                        target = fmt,
                                        outputDir = currentDir,
                                        customOutputName = if (showCustomNameField) customOutputName else null,
                                        onProgress = { done, total, currentName ->
                                            progressDone = done
                                            progressTotal = total
                                            if (currentName.isNotBlank()) {
                                                currentFileName = currentName
                                            }
                                        }
                                    )
                                    convertResult = res
                                } catch (_: CancellationException) {
                                    cancelledNotice = true
                                } finally {
                                    isRunning = false
                                    activeJob = null
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text("Konversi")
                    }
                }
            }
        },
        dismissButton = {
            when {
                isRunning -> {
                    TextButton(onClick = { activeJob?.cancel() }) {
                        Text("Batalkan", color = MaterialTheme.colorScheme.error)
                    }
                }
                convertResult == null && availableFormats.isNotEmpty() -> {
                    TextButton(onClick = onDismiss) {
                        Text("Batal")
                    }
                }
            }
        }
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface
    )
}

@Composable
private fun ToolSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    warnWhenActive: Boolean = false,
    onCheckedChange: (Boolean) -> Unit
) {
    val tokens = LocalFerroTheme.current
    FerroGlassCard(
        selected = checked && warnWhenActive,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable { onCheckedChange(!checked) }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (warnWhenActive && checked) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .size(18.dp)
                        .padding(end = 2.dp)
                )
                Spacer(Modifier.width(6.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (warnWhenActive && checked) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                    checkedTrackColor = if (warnWhenActive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    uncheckedBorderColor = tokens.cardBorder
                )
            )
        }
    }
}

@Composable
private fun toolChipColors() = FilterChipDefaults.filterChipColors(
    containerColor = LocalFerroTheme.current.cardSurface,
    labelColor = MaterialTheme.colorScheme.onSurface,
    selectedContainerColor = MaterialTheme.colorScheme.primary,
    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
)

@Composable
private fun toolChipBorder(selected: Boolean): BorderStroke = BorderStroke(
    width = if (selected) 1.5.dp else 1.dp,
    color = if (selected) MaterialTheme.colorScheme.primary else LocalFerroTheme.current.cardBorder
)

@Composable
private fun toolFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = MaterialTheme.colorScheme.onSurface,
    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
    focusedLabelColor = MaterialTheme.colorScheme.primary,
    unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
    cursorColor = MaterialTheme.colorScheme.primary
)

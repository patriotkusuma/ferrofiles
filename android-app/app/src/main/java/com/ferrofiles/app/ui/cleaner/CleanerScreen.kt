package com.ferrofiles.app.ui.cleaner

import android.os.Environment
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import com.ferrofiles.app.core.DuplicateGroup
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.core.FileCategory
import com.ferrofiles.app.core.isArchiveFile
import com.ferrofiles.app.tools.FileConvertEngine
import com.ferrofiles.app.tools.MediaCompressEngine
import com.ferrofiles.app.ui.components.FerroGlassCard
import com.ferrofiles.app.ui.components.FileExtensionIcon
import com.ferrofiles.app.ui.components.formatBytes
import com.ferrofiles.app.ui.theme.LocalFerroTheme
import com.ferrofiles.app.ui.tools.FileConvertDialog
import com.ferrofiles.app.ui.tools.PhotoCompressDialog
import kotlinx.coroutines.launch
import java.io.File

private const val DUP_FAST_THRESHOLD_BYTES = 100L * 1024L
private const val DUP_DEEP_THRESHOLD_BYTES = 1024L

/**
 * Storage Cleanup & Duplicate Detector (PRD §3.3):
 * 1. Large Files (>50 MB) with multi-select, thumbnail preview, Share, Trash & Delete Forever.
 * 2. Duplicate Files (2-stage BLAKE3, fast >=100 KB / deep >=1 KB) with Keep Newest/Oldest, preview, Share & Delete.
 * 3. Junk & Empty Folders (.tmp, .log, .bak, empty dirs) with multi-select, preview, Share & Delete.
 * Each tab loads lazily & caches results so switching sub-tabs incurs zero delay.
 */
@Composable
fun CleanerScreen(
    onOpenMedia: (List<FerroFileEntry>, Int) -> Unit = { _, _ -> },
    onOpenDocument: (FerroFileEntry) -> Unit = {},
    onOpenArchive: (FerroFileEntry) -> Unit = {},
    onOpenFerroDrop: (List<FerroFileEntry>) -> Unit = {},
    bottomContentPadding: Dp = 0.dp
) {
    val context = LocalContext.current
    val tokens = LocalFerroTheme.current
    val scope = rememberCoroutineScope()
    var selectedSubTab by remember { mutableIntStateOf(0) }
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var dupMinSizeBytes by remember { mutableLongStateOf(DUP_FAST_THRESHOLD_BYTES) }

    var largeFiles by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }
    var duplicateGroups by remember { mutableStateOf<List<DuplicateGroup>>(emptyList()) }
    var junkFiles by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }

    var isLoadingLarge by remember { mutableStateOf(false) }
    var isLoadingDups by remember { mutableStateOf(false) }
    var isLoadingJunk by remember { mutableStateOf(false) }

    var largeLoadedTick by remember { mutableIntStateOf(-1) }
    var dupsLoadedKey by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    var junkLoadedTick by remember { mutableIntStateOf(-1) }

    val selectedLargePaths = remember { mutableStateListOf<String>() }
    val selectedDupPaths = remember { mutableStateListOf<String>() }
    val selectedJunkPaths = remember { mutableStateListOf<String>() }

    var pendingPermanentDelete by remember { mutableStateOf<List<String>>(emptyList()) }
    var compressTargets by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }
    var convertTargets by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }

    LaunchedEffect(selectedSubTab, refreshTrigger, dupMinSizeBytes) {
        when (selectedSubTab) {
            0 -> if (largeLoadedTick != refreshTrigger) {
                isLoadingLarge = true
                largeFiles = FerroCoreBridge.getLargeFiles()
                largeLoadedTick = refreshTrigger
                isLoadingLarge = false
            }
            1 -> {
                val targetKey = refreshTrigger to dupMinSizeBytes
                if (dupsLoadedKey != targetKey) {
                    isLoadingDups = true
                    duplicateGroups = FerroCoreBridge.findDuplicates(minSizeBytes = dupMinSizeBytes)
                    dupsLoadedKey = targetKey
                    isLoadingDups = false
                }
            }
            else -> if (junkLoadedTick != refreshTrigger) {
                isLoadingJunk = true
                junkFiles = FerroCoreBridge.findJunkFiles()
                junkLoadedTick = refreshTrigger
                isLoadingJunk = false
            }
        }
    }

    val activeSelectedPaths = when (selectedSubTab) {
        0 -> selectedLargePaths
        1 -> selectedDupPaths
        else -> selectedJunkPaths
    }

    BackHandler(
        enabled = compressTargets.isNotEmpty() ||
            convertTargets.isNotEmpty() ||
            pendingPermanentDelete.isNotEmpty() ||
            activeSelectedPaths.isNotEmpty()
    ) {
        when {
            compressTargets.isNotEmpty() -> compressTargets = emptyList()
            convertTargets.isNotEmpty() -> convertTargets = emptyList()
            pendingPermanentDelete.isNotEmpty() -> pendingPermanentDelete = emptyList()
            else -> activeSelectedPaths.clear()
        }
    }

    val pruneDeletedPaths: (List<String>) -> Unit = { removed ->
        val removedSet = removed.toHashSet()
        largeFiles = largeFiles.filterNot { it.path in removedSet }
        duplicateGroups = duplicateGroups.mapNotNull { g ->
            val kept = g.files.filterNot { it.path in removedSet }
            if (kept.size > 1) g.copy(files = kept) else null
        }
        junkFiles = junkFiles.filterNot { it.path in removedSet }
        selectedLargePaths.removeAll { it in removedSet }
        selectedDupPaths.removeAll { it in removedSet }
        selectedJunkPaths.removeAll { it in removedSet }
    }

    val executeTrash: (List<String>) -> Unit = { paths ->
        if (paths.isNotEmpty()) {
            scope.launch {
                FerroCoreBridge.moveToTrash(paths)
                    .onSuccess { count ->
                        pruneDeletedPaths(paths)
                        Toast.makeText(context, "Moved $count item(s) to trash", Toast.LENGTH_SHORT).show()
                    }
                    .onFailure { err ->
                        Toast.makeText(context, "Trash failed: ${err.localizedMessage}", Toast.LENGTH_SHORT).show()
                    }
            }
        }
    }

    val openPreview: (FerroFileEntry, List<FerroFileEntry>) -> Unit = { item, pool ->
        when {
            item.isDirectory -> {
                Toast.makeText(context, "Empty folder: ${item.path}", Toast.LENGTH_SHORT).show()
            }
            item.category == FileCategory.IMAGE ||
                item.category == FileCategory.VIDEO ||
                item.category == FileCategory.AUDIO -> {
                val queue = pool.filter {
                    !it.isDirectory &&
                        (it.category == FileCategory.IMAGE ||
                            it.category == FileCategory.VIDEO ||
                            it.category == FileCategory.AUDIO)
                }
                val idx = queue.indexOfFirst { it.path == item.path }.coerceAtLeast(0)
                onOpenMedia(queue.ifEmpty { listOf(item) }, idx)
            }
            isArchiveFile(item) -> onOpenArchive(item)
            else -> onOpenDocument(item)
        }
    }

    val togglePath: (MutableList<String>, String) -> Unit = { list, path ->
        if (path in list) list.remove(path) else list.add(path)
    }

    val totalReclaimable = duplicateGroups.sumOf { it.reclaimableBytes }

    Column(modifier = Modifier.fillMaxSize()) {
        // 3-way Segmented Pill Tab Selector + Rescan button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(50),
                color = tokens.cardSurface,
                border = BorderStroke(1.dp, tokens.cardBorder)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    CleanerSegmentTab(
                        selected = selectedSubTab == 0,
                        onClick = { selectedSubTab = 0 },
                        icon = Icons.Default.DeleteSweep,
                        label = "Large",
                        modifier = Modifier.weight(1f)
                    )
                    CleanerSegmentTab(
                        selected = selectedSubTab == 1,
                        onClick = { selectedSubTab = 1 },
                        icon = Icons.Default.ContentCopy,
                        label = "Duplicates",
                        modifier = Modifier.weight(1f)
                    )
                    CleanerSegmentTab(
                        selected = selectedSubTab == 2,
                        onClick = { selectedSubTab = 2 },
                        icon = Icons.Default.CleaningServices,
                        label = "Junk",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = tokens.cardSurface,
                border = BorderStroke(1.dp, tokens.cardBorder),
                modifier = Modifier.size(42.dp)
            ) {
                IconButton(onClick = {
                    largeLoadedTick = -1
                    dupsLoadedKey = null
                    junkLoadedTick = -1
                    refreshTrigger++
                }) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Rescan Cleaner",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Active Tab Selection Action Bar (Share / Move to Trash / Delete Forever)
        val activePool: List<FerroFileEntry> = when (selectedSubTab) {
            0 -> largeFiles
            1 -> duplicateGroups.flatMap { it.files }
            else -> junkFiles
        }
        val activeSelectedEntries = remember(activePool, activeSelectedPaths.size, selectedSubTab) {
            val picked = activeSelectedPaths.toHashSet()
            activePool.filter { it.path in picked }
        }
        if (activeSelectedPaths.isNotEmpty()) {
            val selectedBytes = activeSelectedEntries.sumOf { it.sizeBytes }
            FerroGlassCard(
                selected = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.padding(end = 8.dp)) {
                        Text(
                            text = "${activeSelectedPaths.size} selected",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (selectedBytes > 0L) {
                            Text(
                                text = formatBytes(selectedBytes),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = {
                            FerroCoreBridge.shareFiles(context, activeSelectedEntries)
                        }) {
                            Icon(Icons.Default.Share, contentDescription = "Share Selected")
                        }
                        if (activeSelectedEntries.any { !it.isDirectory }) {
                            IconButton(onClick = {
                                onOpenFerroDrop(activeSelectedEntries.filter { !it.isDirectory })
                                activeSelectedPaths.clear()
                            }) {
                                Icon(Icons.Default.WifiTethering, contentDescription = "Wi-Fi Drop")
                            }
                        }
                        if (activeSelectedEntries.any { MediaCompressEngine.isCompressibleImage(it) }) {
                            IconButton(onClick = {
                                compressTargets = activeSelectedEntries.filter { MediaCompressEngine.isCompressibleImage(it) }
                            }) {
                                Icon(Icons.Default.Compress, contentDescription = "Compress Foto")
                            }
                        }
                        if (FileConvertEngine.availableTargetsFor(activeSelectedEntries).isNotEmpty()) {
                            IconButton(onClick = {
                                convertTargets = activeSelectedEntries
                            }) {
                                Icon(Icons.Default.SwapHoriz, contentDescription = "Convert File")
                            }
                        }
                        IconButton(onClick = {
                            executeTrash(activeSelectedPaths.toList())
                        }) {
                            Icon(Icons.Default.Delete, contentDescription = "Move to Trash")
                        }
                        IconButton(onClick = {
                            pendingPermanentDelete = activeSelectedPaths.toList()
                        }) {
                            Icon(
                                Icons.Default.DeleteForever,
                                contentDescription = "Delete Forever",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    IconButton(onClick = { activeSelectedPaths.clear() }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear selection")
                    }
                }
            }
        }

        when (selectedSubTab) {
            0 -> {
                if (isLoadingLarge && largeFiles.isEmpty()) {
                    CleanerLoadingCard(label = "Scanning files > 50 MB...")
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = bottomContentPadding + 16.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Files > 50 MB (${largeFiles.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.weight(1f)
                                )
                                if (largeFiles.isNotEmpty()) {
                                    TextButton(onClick = {
                                        if (selectedLargePaths.size >= largeFiles.size) {
                                            selectedLargePaths.clear()
                                        } else {
                                            val cur = selectedLargePaths.toHashSet()
                                            largeFiles.forEach { if (it.path !in cur) selectedLargePaths.add(it.path) }
                                        }
                                    }) {
                                        Icon(Icons.Default.SelectAll, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (selectedLargePaths.size >= largeFiles.size) "Clear" else "Select All")
                                    }
                                }
                            }
                        }
                        if (largeFiles.isEmpty()) {
                            item {
                                FerroGlassCard(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        text = "No files larger than 50 MB detected in accessible storage.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(18.dp)
                                    )
                                }
                            }
                        } else {
                            items(largeFiles, key = { it.path }) { file ->
                                val isChecked = file.path in selectedLargePaths
                                CleanerSelectableItemCard(
                                    entry = file,
                                    subtitle = file.path,
                                    badgeText = formatBytes(file.sizeBytes),
                                    isChecked = isChecked,
                                    onToggleSelect = { togglePath(selectedLargePaths, file.path) },
                                    onPreview = { openPreview(file, largeFiles) }
                                )
                            }
                        }
                    }
                }
            }

            1 -> {
                if (isLoadingDups && duplicateGroups.isEmpty()) {
                    CleanerLoadingCard(label = "Analyzing 2-stage BLAKE3 duplicates...")
                } else {
                    val allDupEntries = remember(duplicateGroups) { duplicateGroups.flatMap { it.files } }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = bottomContentPadding + 16.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FilterChip(
                                    selected = dupMinSizeBytes == DUP_FAST_THRESHOLD_BYTES,
                                    onClick = { dupMinSizeBytes = DUP_FAST_THRESHOLD_BYTES },
                                    label = { Text(">= 100 KB (Fast)") },
                                    shape = RoundedCornerShape(50),
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = tokens.cardSurface,
                                        labelColor = MaterialTheme.colorScheme.onSurface,
                                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = dupMinSizeBytes == DUP_FAST_THRESHOLD_BYTES,
                                        borderColor = tokens.cardBorder,
                                        selectedBorderColor = MaterialTheme.colorScheme.primary
                                    )
                                )
                                FilterChip(
                                    selected = dupMinSizeBytes == DUP_DEEP_THRESHOLD_BYTES,
                                    onClick = { dupMinSizeBytes = DUP_DEEP_THRESHOLD_BYTES },
                                    label = { Text(">= 1 KB (Deep)") },
                                    shape = RoundedCornerShape(50),
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = tokens.cardSurface,
                                        labelColor = MaterialTheme.colorScheme.onSurface,
                                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = dupMinSizeBytes == DUP_DEEP_THRESHOLD_BYTES,
                                        borderColor = tokens.cardBorder,
                                        selectedBorderColor = MaterialTheme.colorScheme.primary
                                    )
                                )
                                if (isLoadingDups) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                }
                            }
                        }

                        item {
                            FerroGlassCard(
                                selected = true,
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(18.dp)) {
                                    Text(
                                        text = "Estimated Reclaimable Space",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = formatBytes(totalReclaimable),
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    if (duplicateGroups.isNotEmpty()) {
                                        Spacer(Modifier.height(12.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    selectedDupPaths.clear()
                                                    duplicateGroups.forEach { g ->
                                                        val newest = g.files.maxByOrNull { it.mtimeEpochSec }?.path
                                                        g.files.filter { it.path != newest }.forEach { selectedDupPaths.add(it.path) }
                                                    }
                                                },
                                                shape = RoundedCornerShape(50),
                                                colors = ButtonDefaults.outlinedButtonColors(
                                                    contentColor = MaterialTheme.colorScheme.onSurface
                                                ),
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text("Keep Newest", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    selectedDupPaths.clear()
                                                    duplicateGroups.forEach { g ->
                                                        val oldest = g.files.minByOrNull { it.mtimeEpochSec }?.path
                                                        g.files.filter { it.path != oldest }.forEach { selectedDupPaths.add(it.path) }
                                                    }
                                                },
                                                shape = RoundedCornerShape(50),
                                                colors = ButtonDefaults.outlinedButtonColors(
                                                    contentColor = MaterialTheme.colorScheme.onSurface
                                                ),
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text("Keep Oldest", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                        if (selectedDupPaths.isNotEmpty()) {
                                            Spacer(Modifier.height(8.dp))
                                            Button(
                                                onClick = { executeTrash(selectedDupPaths.toList()) },
                                                shape = RoundedCornerShape(50),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = MaterialTheme.colorScheme.error,
                                                    contentColor = MaterialTheme.colorScheme.onError
                                                ),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Trash ${selectedDupPaths.size} Selected")
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (duplicateGroups.isEmpty()) {
                            item {
                                FerroGlassCard(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        text = "No duplicate files detected at this threshold.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(18.dp)
                                    )
                                }
                            }
                        } else {
                            items(duplicateGroups, key = { it.groupId }) { group ->
                                FerroGlassCard(
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(14.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "${group.files.size} copies • ${formatBytes(group.fileSizeBytes)} each",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(50),
                                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                            ) {
                                                Text(
                                                    text = "Save ${formatBytes(group.reclaimableBytes)}",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                                )
                                            }
                                        }
                                        Spacer(Modifier.height(10.dp))
                                        group.files.forEach { file ->
                                            val isChecked = file.path in selectedDupPaths
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .clickable { openPreview(file, allDupEntries) }
                                                    .padding(vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Checkbox(
                                                    checked = isChecked,
                                                    onCheckedChange = { checked ->
                                                        if (checked) {
                                                            if (!isChecked) selectedDupPaths.add(file.path)
                                                        } else {
                                                            selectedDupPaths.remove(file.path)
                                                        }
                                                    }
                                                )
                                                CleanerItemVisual(entry = file, boxSize = 40.dp, iconSize = 20.dp)
                                                Spacer(Modifier.width(10.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = file.name,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = file.path,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                IconButton(onClick = { openPreview(file, allDupEntries) }) {
                                                    Icon(
                                                        imageVector = Icons.Default.Visibility,
                                                        contentDescription = "Preview",
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                if (isLoadingJunk && junkFiles.isEmpty()) {
                    CleanerLoadingCard(label = "Scanning junk (.tmp, .log, .bak) & empty folders...")
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = bottomContentPadding + 16.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Junk & Empty Folders (${junkFiles.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.weight(1f)
                                )
                                if (junkFiles.isNotEmpty()) {
                                    TextButton(onClick = {
                                        if (selectedJunkPaths.size >= junkFiles.size) {
                                            selectedJunkPaths.clear()
                                        } else {
                                            val cur = selectedJunkPaths.toHashSet()
                                            junkFiles.forEach { if (it.path !in cur) selectedJunkPaths.add(it.path) }
                                        }
                                    }) {
                                        Icon(Icons.Default.SelectAll, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (selectedJunkPaths.size >= junkFiles.size) "Clear" else "Select All")
                                    }
                                    Button(
                                        onClick = { executeTrash(junkFiles.map { it.path }) },
                                        shape = RoundedCornerShape(50),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                    ) {
                                        Text("Clean All")
                                    }
                                }
                            }
                        }
                        if (junkFiles.isEmpty()) {
                            item {
                                FerroGlassCard(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        text = "No junk files or empty folders detected.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(18.dp)
                                    )
                                }
                            }
                        } else {
                            items(junkFiles, key = { it.path }) { item ->
                                val isChecked = item.path in selectedJunkPaths
                                val subtitle = if (item.isDirectory) {
                                    "Empty Folder • ${item.path}"
                                } else {
                                    "${formatBytes(item.sizeBytes)} • ${item.path}"
                                }
                                CleanerSelectableItemCard(
                                    entry = item,
                                    subtitle = subtitle,
                                    badgeText = if (item.isDirectory) "DIR" else formatBytes(item.sizeBytes),
                                    isChecked = isChecked,
                                    onToggleSelect = { togglePath(selectedJunkPaths, item.path) },
                                    onPreview = { openPreview(item, junkFiles) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (pendingPermanentDelete.isNotEmpty()) {
        val targets = pendingPermanentDelete
        AlertDialog(
            onDismissRequest = { pendingPermanentDelete = emptyList() },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("Delete ${targets.size} item(s) permanently?") },
            text = {
                Text("Selected files/folders will be permanently erased from storage and cannot be restored from Trash.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            FerroCoreBridge.deletePermanently(targets)
                                .onSuccess { count ->
                                    pruneDeletedPaths(targets)
                                    pendingPermanentDelete = emptyList()
                                    Toast.makeText(context, "Permanently deleted $count item(s)", Toast.LENGTH_SHORT).show()
                                }
                                .onFailure { err ->
                                    Toast.makeText(context, "Delete failed: ${err.localizedMessage}", Toast.LENGTH_SHORT).show()
                                }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Delete Forever")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingPermanentDelete = emptyList() }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (compressTargets.isNotEmpty()) {
        PhotoCompressDialog(
            targets = compressTargets,
            onDismiss = { compressTargets = emptyList() },
            onCompleted = {
                compressTargets = emptyList()
                activeSelectedPaths.clear()
                largeLoadedTick = -1
                dupsLoadedKey = null
                junkLoadedTick = -1
                refreshTrigger++
            }
        )
    }

    if (convertTargets.isNotEmpty()) {
        val outDir = remember(convertTargets) {
            File(convertTargets.firstOrNull()?.path.orEmpty()).parent
                ?: Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
        }
        FileConvertDialog(
            targets = convertTargets,
            currentDir = outDir,
            onDismiss = { convertTargets = emptyList() },
            onCompleted = {
                convertTargets = emptyList()
                activeSelectedPaths.clear()
                largeLoadedTick = -1
                dupsLoadedKey = null
                junkLoadedTick = -1
                refreshTrigger++
            }
        )
    }
}

@Composable
private fun CleanerLoadingCard(label: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        FerroGlassCard(shape = RoundedCornerShape(20.dp)) {
            Row(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun CleanerSelectableItemCard(
    entry: FerroFileEntry,
    subtitle: String,
    badgeText: String,
    isChecked: Boolean,
    onToggleSelect: () -> Unit,
    onPreview: () -> Unit
) {
    FerroGlassCard(
        selected = isChecked,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onPreview)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = isChecked,
                onCheckedChange = { onToggleSelect() }
            )
            CleanerItemVisual(entry = entry, boxSize = 44.dp, iconSize = 22.dp)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(6.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            if (!entry.isDirectory) {
                IconButton(
                    onClick = onPreview,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Visibility,
                        contentDescription = "Preview",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CleanerItemVisual(
    entry: FerroFileEntry,
    boxSize: Dp,
    iconSize: Dp
) {
    val context = LocalContext.current
    val hasMediaThumb = !entry.isDirectory &&
        (entry.category == FileCategory.IMAGE || entry.category == FileCategory.VIDEO)
    if (hasMediaThumb) {
        val req = remember(entry.path, entry.mtimeEpochSec, context) {
            ImageRequest.Builder(context)
                .data(File(entry.path))
                .size(200, 200)
                .precision(Precision.INEXACT)
                .crossfade(false)
                .memoryCacheKey("cln_${entry.path}_${entry.mtimeEpochSec}_200")
                .diskCacheKey("cln_${entry.path}_${entry.mtimeEpochSec}_200")
                .build()
        }
        Box(
            modifier = Modifier
                .size(boxSize)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = req,
                contentDescription = entry.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (entry.category == FileCategory.VIDEO) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier
                        .size(16.dp)
                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50))
                )
            }
        }
    } else {
        FileExtensionIcon(entry = entry, boxSize = boxSize, iconSize = iconSize)
    }
}

@Composable
private fun CleanerSegmentTab(
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier
) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        label = "cleanerTabBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "cleanerTabText"
    )
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

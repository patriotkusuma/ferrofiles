package com.ferrofiles.app.ui.gallery

import android.media.MediaMetadataRetriever
import android.os.Environment
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import com.ferrofiles.app.bridge.WhatsAppShareHelper
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.core.FileCategory
import com.ferrofiles.app.core.SmartAlbum
import com.ferrofiles.app.tools.FileConvertEngine
import com.ferrofiles.app.tools.MediaCompressEngine
import com.ferrofiles.app.ui.components.FerroGlassCard
import com.ferrofiles.app.ui.player.formatDurationMs
import com.ferrofiles.app.ui.theme.LocalFerroTheme
import com.ferrofiles.app.ui.tools.FileConvertDialog
import com.ferrofiles.app.ui.tools.PhotoCompressDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private sealed interface TimelineGridRow {
    data class DateHeader(val title: String) : TimelineGridRow
    data class MediaItem(val entry: FerroFileEntry, val mediaIndex: Int) : TimelineGridRow
}

private val galleryVideoDurationLru = LruCache<String, Long>(512)
private val galleryVideoMetaDispatcher = Dispatchers.IO.limitedParallelism(2)

/**
 * Gallery Mode (PRD §4):
 * - Timeline View with Date Headers ("Today", "Yesterday", "December 2026")
 * - Smart Albums (Camera, WhatsApp Images, WhatsApp Video, Screenshots, Downloads)
 * - Grid Density Selector (3 / 4 / 5 columns) + Pinch-to-Zoom
 * - Fast Date Scrubber with floating date pill
 * - Coil 3 hardware-accelerated downsampling + VideoFrameDecoder + Disk/Memory cache
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen(
    onOpenMedia: (List<FerroFileEntry>, Int) -> Unit,
    onOpenFerroDrop: (List<FerroFileEntry>) -> Unit = {},
    bottomContentPadding: Dp = 0.dp
) {
    val context = LocalContext.current
    val tokens = LocalFerroTheme.current
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()

    var albums by remember { mutableStateOf<List<SmartAlbum>>(emptyList()) }
    var selectedAlbumId by remember { mutableStateOf<String?>("timeline") }
    var mediaItems by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }
    var gridColumns by remember { mutableIntStateOf(3) }
    var refreshTick by remember { mutableIntStateOf(0) }

    val selectedPaths = remember { mutableStateListOf<String>() }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showWhatsAppDialog by remember { mutableStateOf(false) }
    var compressTargets by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }
    var convertTargets by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }

    var scrubberHeightPx by remember { mutableFloatStateOf(1f) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    BackHandler(enabled = compressTargets.isNotEmpty() || convertTargets.isNotEmpty() || selectedPaths.isNotEmpty()) {
        when {
            compressTargets.isNotEmpty() -> compressTargets = emptyList()
            convertTargets.isNotEmpty() -> convertTargets = emptyList()
            else -> selectedPaths.clear()
        }
    }

    LaunchedEffect(refreshTick) {
        albums = FerroCoreBridge.getSmartAlbums()
    }

    LaunchedEffect(selectedAlbumId, refreshTick) {
        val currentAlbumId = selectedAlbumId
        mediaItems = if (currentAlbumId == "timeline" || currentAlbumId == null) {
            FerroCoreBridge.getTimelineMedia(limit = 400)
        } else {
            val folderHint = albums.firstOrNull { it.id == currentAlbumId }?.folderHint.orEmpty()
            FerroCoreBridge.getSmartAlbumMedia(currentAlbumId, folderHint, limit = 400)
        }
    }

    val timelineRows = remember(mediaItems) {
        buildTimelineRows(mediaItems)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Gallery & Albums",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f)
            )
            listOf(3, 4, 5).forEach { cols ->
                val isSelected = gridColumns == cols
                FilterChip(
                    selected = isSelected,
                    onClick = { gridColumns = cols },
                    label = {
                        Text(
                            text = "${cols}x",
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    shape = RoundedCornerShape(50),
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = tokens.cardSurface,
                        labelColor = MaterialTheme.colorScheme.onSurface,
                        iconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = isSelected,
                        borderColor = tokens.cardBorder,
                        selectedBorderColor = MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier.padding(start = 6.dp)
                )
            }
        }

        // Smart Album Strip + All Timeline Card
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "timeline") {
                val isSelected = selectedAlbumId == "timeline"
                FerroGlassCard(
                    selected = isSelected,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .width(138.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { selectedAlbumId = "timeline" }
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(74.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.PhotoLibrary,
                                contentDescription = "All Timeline",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "All Timeline",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                        Text(
                            text = "Chronological",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            items(albums, key = { it.id }) { album ->
                val isSelected = selectedAlbumId == album.id
                FerroGlassCard(
                    selected = isSelected,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .width(154.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { selectedAlbumId = album.id }
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(74.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (album.coverPath != null) {
                                val coverRequest = remember(album.coverPath, context) {
                                    ImageRequest.Builder(context)
                                        .data(File(album.coverPath))
                                        .size(240, 240)
                                        .precision(Precision.INEXACT)
                                        .crossfade(false)
                                        .memoryCacheKey("album_${album.coverPath}_240")
                                        .diskCacheKey("album_${album.coverPath}_240")
                                        .build()
                                }
                                AsyncImage(
                                    model = coverRequest,
                                    contentDescription = album.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.PhotoLibrary,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = album.title,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${album.itemCount} items",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        val activeTitle = if (selectedAlbumId == "timeline") {
            "Timeline (${mediaItems.size})"
        } else {
            val album = albums.firstOrNull { it.id == selectedAlbumId }
            "${album?.title ?: "Album"} (${mediaItems.size})"
        }
        Text(
            text = activeTitle,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )

        if (mediaItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = bottomContentPadding),
                contentAlignment = Alignment.Center
            ) {
                FerroGlassCard(
                    modifier = Modifier.padding(horizontal = 32.dp),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.PhotoLibrary,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(34.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "No media found here",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Check storage permissions or pick another Smart Album above.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        var cumulativeZoom = 1f
                        detectTransformGestures { _, _, zoom, _ ->
                            if (zoom != 1f) {
                                cumulativeZoom *= zoom
                                if (cumulativeZoom > 1.25f) {
                                    gridColumns = (gridColumns - 1).coerceIn(3, 5)
                                    cumulativeZoom = 1f
                                } else if (cumulativeZoom < 0.80f) {
                                    gridColumns = (gridColumns + 1).coerceIn(3, 5)
                                    cumulativeZoom = 1f
                                }
                            }
                        }
                    }
            ) {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(gridColumns),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 22.dp,
                        top = 6.dp,
                        bottom = bottomContentPadding + 16.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    itemsIndexed(
                        items = timelineRows,
                        key = { idx, row ->
                            when (row) {
                                is TimelineGridRow.DateHeader -> "hdr_${idx}_${row.title}"
                                is TimelineGridRow.MediaItem -> row.entry.path
                            }
                        },
                        span = { _, row ->
                            when (row) {
                                is TimelineGridRow.DateHeader -> GridItemSpan(gridColumns)
                                is TimelineGridRow.MediaItem -> GridItemSpan(1)
                            }
                        },
                        contentType = { _, row ->
                            when (row) {
                                is TimelineGridRow.DateHeader -> "date_header"
                                is TimelineGridRow.MediaItem -> {
                                    if (row.entry.category == FileCategory.VIDEO) "video_tile" else "image_tile"
                                }
                            }
                        }
                    ) { _, row ->
                        when (row) {
                            is TimelineGridRow.DateHeader -> {
                                Text(
                                    text = row.title,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)
                                )
                            }

                            is TimelineGridRow.MediaItem -> {
                                val item = row.entry
                                val isChecked = item.path in selectedPaths
                                val imageRequest = remember(item.path, item.mtimeEpochSec, context) {
                                    ImageRequest.Builder(context)
                                        .data(File(item.path))
                                        .size(280, 280)
                                        .precision(Precision.INEXACT)
                                        .crossfade(false)
                                        .memoryCacheKey("${item.path}_${item.mtimeEpochSec}_280")
                                        .diskCacheKey("${item.path}_${item.mtimeEpochSec}_280")
                                        .build()
                                }
                                Box(
                                    modifier = Modifier
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(tokens.cardSurface)
                                        .then(
                                            if (isChecked) {
                                                Modifier.border(
                                                    2.5.dp,
                                                    MaterialTheme.colorScheme.primary,
                                                    RoundedCornerShape(10.dp)
                                                )
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .combinedClickable(
                                            onClick = {
                                                if (selectedPaths.isNotEmpty()) {
                                                    if (isChecked) selectedPaths.remove(item.path)
                                                    else selectedPaths.add(item.path)
                                                } else {
                                                    onOpenMedia(mediaItems, row.mediaIndex)
                                                }
                                            },
                                            onLongClick = {
                                                if (isChecked) selectedPaths.remove(item.path)
                                                else selectedPaths.add(item.path)
                                            }
                                        )
                                ) {
                                    AsyncImage(
                                        model = imageRequest,
                                        contentDescription = item.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    if (selectedPaths.isNotEmpty()) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(5.dp)
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (isChecked) MaterialTheme.colorScheme.primary
                                                    else Color.Black.copy(alpha = 0.45f)
                                                )
                                                .border(1.5.dp, Color.White, CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (isChecked) {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = "Selected",
                                                    tint = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (item.category == FileCategory.VIDEO) {
                                        val cacheKey = "${item.path}_${item.mtimeEpochSec}"
                                        val durMs by produceState(
                                            initialValue = item.durationMs ?: galleryVideoDurationLru.get(cacheKey),
                                            key1 = cacheKey
                                        ) {
                                            if (value == null) {
                                                val extracted = withContext(galleryVideoMetaDispatcher) {
                                                    extractVideoDurationMs(item.path)
                                                }
                                                if (extracted != null && extracted > 0L) {
                                                    galleryVideoDurationLru.put(cacheKey, extracted)
                                                    value = extracted
                                                }
                                            }
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(50),
                                            color = Color.Black.copy(alpha = 0.72f),
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(5.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.PlayArrow,
                                                    contentDescription = "Video",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(12.dp)
                                                )
                                                if (durMs != null && durMs > 0L) {
                                                    Spacer(Modifier.width(2.dp))
                                                    Text(
                                                        text = formatDurationMs(durMs),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = Color.White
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

                // Fast Date Scrubber on right edge
                if (timelineRows.size > 12) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .fillMaxHeight()
                            .padding(top = 12.dp, bottom = bottomContentPadding + 24.dp, end = 4.dp)
                            .width(28.dp)
                            .onSizeChanged { scrubberHeightPx = it.height.toFloat().coerceAtLeast(1f) }
                            .pointerInput(timelineRows.size) {
                                detectVerticalDragGestures(
                                    onDragStart = { offset ->
                                        isScrubbing = true
                                        scrubFraction = (offset.y / scrubberHeightPx).coerceIn(0f, 1f)
                                        val targetIdx = (scrubFraction * timelineRows.lastIndex).roundToInt()
                                        scope.launch { gridState.scrollToItem(targetIdx) }
                                    },
                                    onVerticalDrag = { change, _ ->
                                        change.consume()
                                        scrubFraction = (change.position.y / scrubberHeightPx).coerceIn(0f, 1f)
                                        val targetIdx = (scrubFraction * timelineRows.lastIndex).roundToInt()
                                        scope.launch { gridState.scrollToItem(targetIdx) }
                                    },
                                    onDragEnd = { isScrubbing = false },
                                    onDragCancel = { isScrubbing = false }
                                )
                            }
                    ) {
                        val thumbOffsetPx = (scrubFraction * (scrubberHeightPx - 80f)).coerceAtLeast(0f).roundToInt()
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (isScrubbing) MaterialTheme.colorScheme.primary else tokens.cardBorder,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset { IntOffset(0, thumbOffsetPx) }
                                .size(width = 6.dp, height = 42.dp)
                        ) {}

                        if (isScrubbing) {
                            val currentIdx = (scrubFraction * timelineRows.lastIndex).roundToInt().coerceIn(0, timelineRows.lastIndex)
                            val dateLabel = when (val row = timelineRows[currentIdx]) {
                                is TimelineGridRow.DateHeader -> row.title
                                is TimelineGridRow.MediaItem -> formatDateBucket(row.entry.mtimeEpochSec)
                            }
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset { IntOffset(-42, thumbOffsetPx) }
                            ) {
                                Text(
                                    text = dateLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                if (selectedPaths.isNotEmpty()) {
                    val selectedEntries = remember(mediaItems, selectedPaths.size) {
                        val pickedSet = selectedPaths.toHashSet()
                        mediaItems.filter { it.path in pickedSet }
                    }
                    FerroGlassCard(
                        selected = true,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = bottomContentPadding + 14.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${selectedPaths.size}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(end = 6.dp)
                            )
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = {
                                    val allSet = selectedPaths.toHashSet()
                                    if (allSet.size >= mediaItems.size) {
                                        selectedPaths.clear()
                                    } else {
                                        mediaItems.forEach { if (it.path !in allSet) selectedPaths.add(it.path) }
                                    }
                                }) {
                                    Icon(Icons.Default.SelectAll, contentDescription = "Select All")
                                }
                                if (selectedEntries.isNotEmpty()) {
                                    IconButton(onClick = {
                                        onOpenFerroDrop(selectedEntries)
                                        selectedPaths.clear()
                                    }) {
                                        Icon(Icons.Default.WifiTethering, contentDescription = "Wi-Fi Drop")
                                    }
                                }
                                if (selectedEntries.any { MediaCompressEngine.isCompressibleImage(it) }) {
                                    IconButton(onClick = {
                                        compressTargets = selectedEntries.filter { MediaCompressEngine.isCompressibleImage(it) }
                                    }) {
                                        Icon(Icons.Default.Compress, contentDescription = "Compress Foto")
                                    }
                                }
                                if (FileConvertEngine.availableTargetsFor(selectedEntries).isNotEmpty()) {
                                    IconButton(onClick = {
                                        convertTargets = selectedEntries
                                    }) {
                                        Icon(Icons.Default.SwapHoriz, contentDescription = "Convert File")
                                    }
                                }
                                IconButton(onClick = {
                                    FerroCoreBridge.shareFiles(context, selectedEntries)
                                }) {
                                    Icon(Icons.Default.Share, contentDescription = "Share")
                                }
                                IconButton(onClick = {
                                    showWhatsAppDialog = true
                                }) {
                                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send to WhatsApp")
                                }
                                IconButton(onClick = {
                                    showDeleteDialog = true
                                }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Delete",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                            IconButton(onClick = { selectedPaths.clear() }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear selection")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showWhatsAppDialog && selectedPaths.isNotEmpty()) {
        val targets = remember(mediaItems, selectedPaths.size) {
            val picked = selectedPaths.toHashSet()
            mediaItems.filter { it.path in picked }
        }
        AlertDialog(
            onDismissRequest = { showWhatsAppDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("Send to WhatsApp (${targets.size})") },
            text = { Text("Choose how WhatsApp receives these files.") },
            confirmButton = {
                Button(
                    onClick = {
                        showWhatsAppDialog = false
                        WhatsAppShareHelper.sendToWhatsApp(context, targets, WhatsAppShareHelper.SendMode.AS_MEDIA)
                    }
                ) {
                    Text("As Media")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { showWhatsAppDialog = false }) { Text("Cancel") }
                    OutlinedButton(
                        onClick = {
                            showWhatsAppDialog = false
                            WhatsAppShareHelper.sendToWhatsApp(context, targets, WhatsAppShareHelper.SendMode.AS_DOCUMENT)
                        }
                    ) {
                        Text("As Document")
                    }
                }
            }
        )
    }

    if (showDeleteDialog && selectedPaths.isNotEmpty()) {
        val toRemove = selectedPaths.toList()
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("Delete ${toRemove.size} media item(s)?") },
            text = { Text("Move selected media to .ferrofiles_trash or delete permanently.") },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            FerroCoreBridge.moveToTrash(toRemove)
                                .onSuccess { count ->
                                    val removedSet = toRemove.toHashSet()
                                    mediaItems = mediaItems.filterNot { it.path in removedSet }
                                    selectedPaths.clear()
                                    showDeleteDialog = false
                                    refreshTick++
                                    Toast.makeText(context, "Moved $count item(s) to trash", Toast.LENGTH_SHORT).show()
                                }
                                .onFailure {
                                    Toast.makeText(context, "Trash failed: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
                                }
                        }
                    }
                ) {
                    Text("Move to Trash")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { showDeleteDialog = false }) { Text("Cancel") }
                    TextButton(
                        onClick = {
                            scope.launch {
                                FerroCoreBridge.deletePermanently(toRemove)
                                    .onSuccess { count ->
                                        val removedSet = toRemove.toHashSet()
                                        mediaItems = mediaItems.filterNot { it.path in removedSet }
                                        selectedPaths.clear()
                                        showDeleteDialog = false
                                        refreshTick++
                                        Toast.makeText(context, "Deleted $count item(s)", Toast.LENGTH_SHORT).show()
                                    }
                                    .onFailure {
                                        Toast.makeText(context, "Delete failed: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
                                    }
                            }
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("Delete Forever")
                    }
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
                selectedPaths.clear()
                refreshTick++
            }
        )
    }

    if (convertTargets.isNotEmpty()) {
        val outDir = remember(convertTargets) {
            File(convertTargets.firstOrNull()?.path.orEmpty()).parent
                ?: Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES).absolutePath
        }
        FileConvertDialog(
            targets = convertTargets,
            currentDir = outDir,
            onDismiss = { convertTargets = emptyList() },
            onCompleted = {
                convertTargets = emptyList()
                selectedPaths.clear()
                refreshTick++
            }
        )
    }
}

private fun buildTimelineRows(items: List<FerroFileEntry>): List<TimelineGridRow> {
    if (items.isEmpty()) return emptyList()
    val rows = mutableListOf<TimelineGridRow>()
    var lastBucket: String? = null
    items.forEachIndexed { index, entry ->
        val bucket = formatDateBucket(entry.mtimeEpochSec)
        if (bucket != lastBucket) {
            rows.add(TimelineGridRow.DateHeader(bucket))
            lastBucket = bucket
        }
        rows.add(TimelineGridRow.MediaItem(entry, index))
    }
    return rows
}

private fun formatDateBucket(epochSec: Long): String {
    if (epochSec <= 0L) return "Unknown Date"
    val cal = Calendar.getInstance()
    val todayYear = cal.get(Calendar.YEAR)
    val todayDay = cal.get(Calendar.DAY_OF_YEAR)

    val itemCal = Calendar.getInstance().apply { timeInMillis = epochSec * 1000L }
    val itemYear = itemCal.get(Calendar.YEAR)
    val itemDay = itemCal.get(Calendar.DAY_OF_YEAR)

    return when {
        itemYear == todayYear && itemDay == todayDay -> "Today"
        itemYear == todayYear && itemDay == todayDay - 1 -> "Yesterday"
        else -> SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(Date(epochSec * 1000L))
    }
}

private fun extractVideoDurationMs(path: String): Long? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(path)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
    } catch (_: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

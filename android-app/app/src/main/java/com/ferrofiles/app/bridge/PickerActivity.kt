package com.ferrofiles.app.bridge

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.util.LruCache
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.core.FileCategory
import com.ferrofiles.app.core.SmartAlbum
import com.ferrofiles.app.core.SortField
import com.ferrofiles.app.core.StoragePermissionHelper
import com.ferrofiles.app.ui.components.FerroGlassCard
import com.ferrofiles.app.ui.components.FileExtensionIcon
import com.ferrofiles.app.ui.components.formatBytes
import com.ferrofiles.app.ui.player.formatDurationMs
import com.ferrofiles.app.ui.theme.FerroBackground
import com.ferrofiles.app.ui.theme.FerroFilesTheme
import com.ferrofiles.app.ui.theme.LocalFerroTheme
import com.ferrofiles.app.ui.theme.ThemePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val pickerVideoDurationLru = LruCache<String, Long>(256)
private val pickerVideoMetaDispatcher = Dispatchers.IO.limitedParallelism(2)

private enum class PickerMode {
    GALLERY,
    FILES
}

private enum class PickerMediaFilter {
    ALL_MEDIA,
    IMAGES_ONLY,
    VIDEOS_ONLY
}

/**
 * Direct Intent Handler for `ACTION_GET_CONTENT` and `ACTION_PICK` (PRD §6.1).
 * Supports both Media Gallery Grid (images/videos via `vnd.android.cursor.dir/...`) and
 * File/Folder + FTS5 Search picking, returning zero-copy `content://` URIs via FileProvider.
 */
class PickerActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FerroCoreBridge.init(this)

        val allowMultiple = intent?.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false) ?: false
        val resolvedType = intent?.resolveType(this) ?: intent?.type.orEmpty()
        val extraMimeTypes = intent?.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList().orEmpty()
        val allTypes = (listOf(resolvedType) + extraMimeTypes)
            .filter { it.isNotBlank() }
            .map { it.lowercase() }

        val wantsImages = allTypes.any { it.startsWith("image/") || it == "vnd.android.cursor.dir/image" }
        val wantsVideos = allTypes.any { it.startsWith("video/") || it == "vnd.android.cursor.dir/video" }
        val wantsAudio = allTypes.any { it.startsWith("audio/") || it == "vnd.android.cursor.dir/audio" }

        val mediaFilter = when {
            wantsImages && !wantsVideos -> PickerMediaFilter.IMAGES_ONLY
            wantsVideos && !wantsImages -> PickerMediaFilter.VIDEOS_ONLY
            else -> PickerMediaFilter.ALL_MEDIA
        }

        val initialMode = if (wantsImages || wantsVideos) PickerMode.GALLERY else PickerMode.FILES
        val initialCategory = when {
            wantsImages && !wantsVideos -> FileCategory.IMAGE
            wantsVideos && !wantsImages -> FileCategory.VIDEO
            wantsAudio && !wantsImages && !wantsVideos -> FileCategory.AUDIO
            else -> FileCategory.ALL
        }

        setContent {
            val savedTheme = remember { ThemePreferences.load(this) }
            FerroFilesTheme(themeMode = savedTheme) {
                FerroBackground {
                    PickerScreen(
                        allowMultiple = allowMultiple,
                        initialMode = initialMode,
                        mediaFilter = mediaFilter,
                        initialCategory = initialCategory,
                        onCancel = {
                            setResult(Activity.RESULT_CANCELED)
                            finish()
                        },
                        onConfirmSelection = { selected ->
                            returnSelectedUris(selected)
                        }
                    )
                }
            }
        }
    }

    private fun returnSelectedUris(selected: List<FerroFileEntry>) {
        if (selected.isEmpty()) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }

        val uris: List<Uri> = selected.mapNotNull { entry ->
            val file = File(entry.path)
            if (file.exists()) {
                runCatching { WhatsAppShareHelper.getUriForFile(this, file) }.getOrNull()
            } else null
        }

        if (uris.isEmpty()) {
            Toast.makeText(this, "Selected file is not shareable via FileProvider", Toast.LENGTH_SHORT).show()
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }

        val resultIntent = Intent().apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (uris.size == 1) {
                data = uris.first()
                clipData = ClipData.newRawUri(null, uris.first())
            } else {
                data = uris.first()
                val clip = ClipData.newRawUri(null, uris.first())
                uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
                clipData = clip
            }
        }

        setResult(Activity.RESULT_OK, resultIntent)
        finish()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickerScreen(
    allowMultiple: Boolean,
    initialMode: PickerMode,
    mediaFilter: PickerMediaFilter,
    initialCategory: FileCategory,
    onCancel: () -> Unit,
    onConfirmSelection: (List<FerroFileEntry>) -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalFerroTheme.current
    val rootPath = remember { Environment.getExternalStorageDirectory().absolutePath }
    val downloadsPath = remember {
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
    }
    val hasAccess = remember { StoragePermissionHelper.hasFullFilesAccess(context) }

    var pickerMode by remember { mutableStateOf(initialMode) }

    // Gallery mode state
    var albums by remember { mutableStateOf<List<SmartAlbum>>(emptyList()) }
    var selectedAlbumId by remember { mutableStateOf("all") }
    var galleryItems by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }

    // Files / Folders mode state
    var query by remember { mutableStateOf("") }
    var browseRecent by remember { mutableStateOf(true) }
    var currentDir by remember { mutableStateOf(rootPath) }
    var selectedCategory by remember { mutableStateOf(initialCategory) }
    var fileItems by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }

    val selected = remember { mutableStateListOf<FerroFileEntry>() }

    BackHandler {
        when {
            pickerMode == PickerMode.FILES && query.isNotBlank() -> query = ""
            pickerMode == PickerMode.FILES && !browseRecent && currentDir != rootPath -> {
                currentDir = File(currentDir).parent?.takeIf {
                    it == rootPath || it.startsWith("$rootPath/")
                } ?: rootPath
            }
            pickerMode == PickerMode.GALLERY && selectedAlbumId != "all" -> selectedAlbumId = "all"
            selected.isNotEmpty() -> selected.clear()
            else -> onCancel()
        }
    }

    LaunchedEffect(Unit) {
        if (hasAccess) {
            launch { FerroCoreBridge.scanStorage() }
        }
        albums = FerroCoreBridge.getSmartAlbums()
    }

    LaunchedEffect(pickerMode, selectedAlbumId, mediaFilter) {
        if (pickerMode != PickerMode.GALLERY) return@LaunchedEffect
        val raw = if (selectedAlbumId == "all") {
            FerroCoreBridge.getTimelineMedia(limit = 400)
        } else {
            val folderHint = albums.firstOrNull { it.id == selectedAlbumId }?.folderHint.orEmpty()
            FerroCoreBridge.getSmartAlbumMedia(selectedAlbumId, folderHint, limit = 400)
        }
        galleryItems = when (mediaFilter) {
            PickerMediaFilter.IMAGES_ONLY -> raw.filter { it.category == FileCategory.IMAGE }
            PickerMediaFilter.VIDEOS_ONLY -> raw.filter { it.category == FileCategory.VIDEO }
            PickerMediaFilter.ALL_MEDIA -> raw
        }
    }

    LaunchedEffect(pickerMode, query, browseRecent, currentDir, selectedCategory) {
        if (pickerMode != PickerMode.FILES) return@LaunchedEffect
        fileItems = when {
            query.isNotBlank() -> {
                FerroCoreBridge.searchFts5(query = query, categoryFilter = selectedCategory)
            }
            browseRecent -> {
                FerroCoreBridge.getRecentFiles(limit = 120).filter {
                    selectedCategory == FileCategory.ALL || it.category == selectedCategory
                }
            }
            else -> {
                FerroCoreBridge.listDirectory(
                    path = currentDir,
                    showHidden = false,
                    sortField = SortField.MTIME_DESC,
                    categoryFilter = selectedCategory,
                    limit = 250
                )
            }
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                    navigationIconContentColor = MaterialTheme.colorScheme.onBackground
                ),
                title = {
                    Text(
                        text = when {
                            allowMultiple && selected.isNotEmpty() -> "Selected (${selected.size})"
                            allowMultiple -> "Pick Media / Files"
                            pickerMode == PickerMode.GALLERY -> "FerroFiles Gallery"
                            else -> "FerroFiles Picker"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Default.Close, contentDescription = "Cancel")
                    }
                },
                actions = {
                    if (selected.isNotEmpty()) {
                        Button(
                            onClick = { onConfirmSelection(selected.toList()) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Attach (${selected.size})")
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Segmented Mode Switch: Gallery vs Files / Folders
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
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
                    PickerModeSegment(
                        selected = pickerMode == PickerMode.GALLERY,
                        onClick = { pickerMode = PickerMode.GALLERY },
                        icon = Icons.Default.PhotoLibrary,
                        label = "Gallery",
                        modifier = Modifier.weight(1f)
                    )
                    PickerModeSegment(
                        selected = pickerMode == PickerMode.FILES,
                        onClick = { pickerMode = PickerMode.FILES },
                        icon = Icons.Default.Folder,
                        label = "Files / Folders",
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (!hasAccess) {
                FerroGlassCard(
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "Grant storage permission in FerroFiles if media or folders do not appear.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            if (pickerMode == PickerMode.GALLERY) {
                // Smart Album Filter Chips: All, Camera, WhatsApp Images, WhatsApp Video, Screenshots, Downloads
                val visibleAlbums = remember(albums, mediaFilter) {
                    albums.filter { alb ->
                        when (mediaFilter) {
                            PickerMediaFilter.IMAGES_ONLY -> alb.id != "wa_video"
                            PickerMediaFilter.VIDEOS_ONLY -> alb.id != "wa_images" && alb.id != "screenshots"
                            PickerMediaFilter.ALL_MEDIA -> true
                        }
                    }
                }

                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item(key = "all") {
                        val isSelected = selectedAlbumId == "all"
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedAlbumId = "all" },
                            label = { Text("All") },
                            shape = RoundedCornerShape(50),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = tokens.cardSurface,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isSelected,
                                borderColor = tokens.cardBorder,
                                selectedBorderColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                    items(visibleAlbums, key = { it.id }) { album ->
                        val isSelected = selectedAlbumId == album.id
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedAlbumId = album.id },
                            label = { Text("${album.title} (${album.itemCount})") },
                            shape = RoundedCornerShape(50),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = tokens.cardSurface,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isSelected,
                                borderColor = tokens.cardBorder,
                                selectedBorderColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                }

                if (galleryItems.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        FerroGlassCard(
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Text(
                                text = "No photos or videos found in this album.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(20.dp)
                            )
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        items(
                            items = galleryItems,
                            key = { it.path },
                            contentType = { if (it.category == FileCategory.VIDEO) "video_tile" else "image_tile" }
                        ) { item ->
                            val isChecked = selected.any { it.path == item.path }
                            val imageRequest = remember(item.path, item.mtimeEpochSec, context) {
                                ImageRequest.Builder(context)
                                    .data(File(item.path))
                                    .size(240, 240)
                                    .precision(Precision.INEXACT)
                                    .crossfade(false)
                                    .memoryCacheKey("picker_${item.path}_${item.mtimeEpochSec}_240")
                                    .diskCacheKey("picker_${item.path}_${item.mtimeEpochSec}_240")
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
                                    .clickable {
                                        if (!allowMultiple) {
                                            onConfirmSelection(listOf(item))
                                        } else if (isChecked) {
                                            selected.removeAll { it.path == item.path }
                                        } else {
                                            selected.add(item)
                                        }
                                    }
                            ) {
                                AsyncImage(
                                    model = imageRequest,
                                    contentDescription = item.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )

                                if (item.category == FileCategory.VIDEO) {
                                    val cacheKey = "${item.path}_${item.mtimeEpochSec}"
                                    val durMs by produceState(
                                        initialValue = item.durationMs ?: pickerVideoDurationLru.get(cacheKey),
                                        key1 = cacheKey
                                    ) {
                                        if (value == null) {
                                            val extracted = withContext(pickerVideoMetaDispatcher) {
                                                extractPickerVideoDurationMs(item.path)
                                            }
                                            if (extracted != null && extracted > 0L) {
                                                pickerVideoDurationLru.put(cacheKey, extracted)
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

                                if (allowMultiple) {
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
                            }
                        }
                    }
                }
            } else {
                // FILES / FOLDERS + FTS5 SEARCH MODE
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    placeholder = { Text("Instant FTS5 search (e.g. KTP, invoice, .pdf)") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                        focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        focusedLeadingIconColor = MaterialTheme.colorScheme.primary,
                        unfocusedLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = tokens.cardBorder,
                        cursorColor = MaterialTheme.colorScheme.primary
                    )
                )

                // Quick Folder Shortcuts (Recent, Internal, Downloads)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        FilterChip(
                            selected = browseRecent,
                            onClick = { browseRecent = true },
                            label = { Text("Recent") },
                            shape = RoundedCornerShape(50),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = tokens.cardSurface,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = browseRecent,
                                borderColor = tokens.cardBorder,
                                selectedBorderColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                    item {
                        val isInternal = !browseRecent && currentDir == rootPath
                        FilterChip(
                            selected = isInternal,
                            onClick = {
                                browseRecent = false
                                currentDir = rootPath
                            },
                            label = { Text("Internal") },
                            shape = RoundedCornerShape(50),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = tokens.cardSurface,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isInternal,
                                borderColor = tokens.cardBorder,
                                selectedBorderColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                    item {
                        val isDownloads = !browseRecent && currentDir == downloadsPath
                        FilterChip(
                            selected = isDownloads,
                            onClick = {
                                browseRecent = false
                                currentDir = downloadsPath
                            },
                            label = { Text("Downloads") },
                            shape = RoundedCornerShape(50),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = tokens.cardSurface,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isDownloads,
                                borderColor = tokens.cardBorder,
                                selectedBorderColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                    items(FileCategory.entries) { category ->
                        val isSelected = selectedCategory == category
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedCategory = category },
                            label = { Text(category.label) },
                            shape = RoundedCornerShape(50),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = tokens.cardSurface,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                                selectedContainerColor = MaterialTheme.colorScheme.secondary,
                                selectedLabelColor = MaterialTheme.colorScheme.onSecondary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isSelected,
                                borderColor = tokens.cardBorder,
                                selectedBorderColor = MaterialTheme.colorScheme.secondary
                            )
                        )
                    }
                }

                if (!browseRecent && query.isBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (currentDir != rootPath) {
                            IconButton(
                                onClick = {
                                    currentDir = File(currentDir).parent?.takeIf {
                                        it == rootPath || it.startsWith("$rootPath/")
                                    } ?: rootPath
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Up",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            text = currentDir,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(fileItems, key = { it.path }) { entry ->
                        val isChecked = selected.any { it.path == entry.path }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (entry.isDirectory) {
                                        browseRecent = false
                                        query = ""
                                        currentDir = entry.path
                                    } else if (!allowMultiple) {
                                        onConfirmSelection(listOf(entry))
                                    } else if (isChecked) {
                                        selected.removeAll { it.path == entry.path }
                                    } else {
                                        selected.add(entry)
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FileExtensionIcon(entry = entry)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (entry.isDirectory) "Folder" else "${formatBytes(entry.sizeBytes)} • ${entry.path}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (allowMultiple && !entry.isDirectory) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { checked ->
                                        if (checked) {
                                            if (!isChecked) selected.add(entry)
                                        } else {
                                            selected.removeAll { it.path == entry.path }
                                        }
                                    }
                                )
                            } else if (isChecked) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerModeSegment(
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier
) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        label = "pickerModeBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "pickerModeFg"
    )
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(6.dp))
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

private fun extractPickerVideoDurationMs(path: String): Long? {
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

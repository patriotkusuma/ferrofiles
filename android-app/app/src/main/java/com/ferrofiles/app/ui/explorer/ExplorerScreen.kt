package com.ferrofiles.app.ui.explorer

import android.os.Environment
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import com.ferrofiles.app.bridge.WhatsAppShareHelper
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.core.FileCategory
import com.ferrofiles.app.core.ScanSummaryStats
import com.ferrofiles.app.core.SortField
import com.ferrofiles.app.core.TrashItem
import com.ferrofiles.app.core.isArchiveFile
import com.ferrofiles.app.security.VaultKeyManager
import com.ferrofiles.app.service.ArchiveWorkService
import com.ferrofiles.app.tools.FileConvertEngine
import com.ferrofiles.app.tools.MediaCompressEngine
import com.ferrofiles.app.ui.archive.CreateArchiveDialog
import com.ferrofiles.app.ui.archive.SmartExtractDialog
import com.ferrofiles.app.ui.components.FerroGlassCard
import com.ferrofiles.app.ui.components.FileExtensionIcon
import com.ferrofiles.app.ui.components.formatBytes
import com.ferrofiles.app.ui.components.formatEpochSec
import com.ferrofiles.app.ui.storage.StorageVolumeHelper
import com.ferrofiles.app.ui.theme.LocalFerroTheme
import com.ferrofiles.app.ui.tools.FileConvertDialog
import com.ferrofiles.app.ui.tools.PhotoCompressDialog
import kotlinx.coroutines.launch
import java.io.File

private data class ExplorerTab(
    val id: Int,
    val title: String,
    val path: String
)

private val ExplorerTabsSaver = listSaver<SnapshotStateList<ExplorerTab>, String>(
    save = { list ->
        list.flatMap { listOf(it.id.toString(), it.title, it.path) }
    },
    restore = { saved ->
        val restored = mutableStateListOf<ExplorerTab>()
        var i = 0
        while (i + 2 < saved.size) {
            val id = saved[i].toIntOrNull() ?: (i / 3 + 1)
            val title = saved[i + 1]
            val path = saved[i + 2]
            restored.add(ExplorerTab(id, title, path))
            i += 3
        }
        if (restored.isEmpty()) {
            restored.add(
                ExplorerTab(
                    id = 1,
                    title = "Internal",
                    path = Environment.getExternalStorageDirectory().absolutePath
                )
            )
        }
        restored
    }
)

private data class ClipboardState(
    val paths: List<String>,
    val isCut: Boolean
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ExplorerScreen(
    isOverlayActive: Boolean = false,
    onOpenMedia: (List<FerroFileEntry>, Int) -> Unit,
    onOpenDocument: (FerroFileEntry) -> Unit,
    onOpenArchive: (FerroFileEntry) -> Unit = {},
    onOpenRemote: () -> Unit = {},
    onOpenVault: () -> Unit = {},
    onOpenFerroDrop: (List<FerroFileEntry>) -> Unit = {},
    isFerroDropPickMode: Boolean = false,
    onFinishFerroDropPick: (List<FerroFileEntry>) -> Unit = {},
    onCancelFerroDropPick: () -> Unit = {},
    navigateRequest: Pair<String, Int>? = null,
    openTrashRequest: Int = 0,
    onConsumeNavRequest: () -> Unit = {},
    onConsumeTrashRequest: () -> Unit = {},
    bottomContentPadding: Dp = 0.dp
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isWideScreen = configuration.screenWidthDp >= 600
    val tokens = LocalFerroTheme.current
    val scope = rememberCoroutineScope()
    val rootPath = remember { Environment.getExternalStorageDirectory().absolutePath }
    val downloadsPath = remember {
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
    }
    val mountedVolumes = remember { StorageVolumeHelper.getMountedVolumes(context) }

    val tabs = rememberSaveable(saver = ExplorerTabsSaver) {
        mutableStateListOf(
            ExplorerTab(1, "Internal", rootPath),
            ExplorerTab(2, "Downloads", downloadsPath)
        )
    }
    var activeTabIndex by rememberSaveable { mutableIntStateOf(0) }
    var nextTabId by rememberSaveable { mutableIntStateOf(3) }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf(FileCategory.ALL) }
    var sortField by rememberSaveable { mutableStateOf(SortField.NAME_ASC) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showCreateMenu by remember { mutableStateOf(false) }
    var showVolumeMenu by remember { mutableStateOf(false) }
    var isGridView by rememberSaveable { mutableStateOf(false) }
    var isDualPane by remember(isWideScreen) { mutableStateOf(isWideScreen) }
    var showHidden by rememberSaveable { mutableStateOf(false) }
    var refreshTrigger by remember { mutableIntStateOf(0) }

    var entries by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }
    var secondaryPath by rememberSaveable { mutableStateOf(downloadsPath) }
    var secondaryEntries by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }
    val selectedPaths = remember { mutableStateListOf<String>() }
    val quickPickCache = remember { mutableStateMapOf<String, FerroFileEntry>() }
    var clipboard by remember { mutableStateOf<ClipboardState?>(null) }
    var scanStats by remember { mutableStateOf<ScanSummaryStats?>(null) }
    var isScanning by remember { mutableStateOf(false) }

    // Dialog states
    var whatsAppTargets by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var showBatchRenameDialog by remember { mutableStateOf(false) }
    var showTrashDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<FerroFileEntry?>(null) }
    var deleteTargets by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }
    var propertiesTarget by remember { mutableStateOf<FerroFileEntry?>(null) }
    var smartExtractTarget by remember { mutableStateOf<Pair<FerroFileEntry, String>?>(null) }
    var createArchiveRequest by remember { mutableStateOf<Pair<List<String>, String>?>(null) }
    var compressTargets by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }
    var convertTargets by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }
    var convertTargetDir by remember { mutableStateOf("") }

    val activeTab = tabs.getOrElse(activeTabIndex) { tabs.first() }
    val currentVolume = remember(activeTab.path, mountedVolumes) {
        mountedVolumes.firstOrNull {
            activeTab.path == it.mountPath || activeTab.path.startsWith(it.mountPath + "/")
        }
    }
    val currentVolumeRoot = currentVolume?.mountPath ?: rootPath
    val secondaryVolumeRoot = remember(secondaryPath, mountedVolumes) {
        mountedVolumes.firstOrNull {
            secondaryPath == it.mountPath || secondaryPath.startsWith(it.mountPath + "/")
        }?.mountPath ?: rootPath
    }

    // Smart Back navigation inside Explorer
    val hasOpenDialog = whatsAppTargets.isNotEmpty() || showNewFolderDialog || showNewFileDialog ||
        showBatchRenameDialog || showTrashDialog ||
        renameTarget != null || deleteTargets.isNotEmpty() || propertiesTarget != null ||
        smartExtractTarget != null || createArchiveRequest != null ||
        compressTargets.isNotEmpty() || convertTargets.isNotEmpty()

    BackHandler(enabled = !isOverlayActive && (hasOpenDialog || searchQuery.isNotBlank() || selectedPaths.isNotEmpty() || activeTab.path != currentVolumeRoot)) {
        when {
            whatsAppTargets.isNotEmpty() -> whatsAppTargets = emptyList()
            showNewFolderDialog -> showNewFolderDialog = false
            showNewFileDialog -> showNewFileDialog = false
            showBatchRenameDialog -> showBatchRenameDialog = false
            showTrashDialog -> showTrashDialog = false
            renameTarget != null -> renameTarget = null
            deleteTargets.isNotEmpty() -> deleteTargets = emptyList()
            propertiesTarget != null -> propertiesTarget = null
            smartExtractTarget != null -> smartExtractTarget = null
            createArchiveRequest != null -> createArchiveRequest = null
            compressTargets.isNotEmpty() -> compressTargets = emptyList()
            convertTargets.isNotEmpty() -> convertTargets = emptyList()
            searchQuery.isNotBlank() -> searchQuery = ""
            selectedPaths.isNotEmpty() -> selectedPaths.clear()
            activeTab.path != currentVolumeRoot -> {
                val parent = File(activeTab.path).parent?.takeIf {
                    it == currentVolumeRoot || it.startsWith(currentVolumeRoot + "/")
                } ?: currentVolumeRoot
                tabs[activeTabIndex] = activeTab.copy(
                    path = parent,
                    title = if (parent == currentVolumeRoot) {
                        currentVolume?.label ?: "Internal"
                    } else {
                        File(parent).name.ifEmpty { "Internal" }
                    }
                )
            }
        }
    }

    BackHandler(enabled = !isOverlayActive && !hasOpenDialog && isFerroDropPickMode) {
        selectedPaths.clear()
        quickPickCache.clear()
        onCancelFerroDropPick()
    }

    LaunchedEffect(isFerroDropPickMode) {
        if (!isFerroDropPickMode) {
            quickPickCache.clear()
        }
    }

    val archiveCompletionTick by ArchiveWorkService.completionTick.collectAsState()
    LaunchedEffect(archiveCompletionTick) {
        if (archiveCompletionTick > 0) {
            refreshTrigger++
        }
    }

    LaunchedEffect(refreshTrigger) {
        scanStats = FerroCoreBridge.getScanSummaryStats()
    }

    LaunchedEffect(navigateRequest) {
        val req = navigateRequest ?: return@LaunchedEffect
        val targetPath = req.first
        val volLabel = mountedVolumes.firstOrNull { it.mountPath == targetPath }?.label
            ?: File(targetPath).name.ifEmpty { "Internal" }
        tabs[activeTabIndex] = activeTab.copy(path = targetPath, title = volLabel)
        selectedPaths.clear()
        searchQuery = ""
        onConsumeNavRequest()
    }

    LaunchedEffect(openTrashRequest) {
        if (openTrashRequest > 0) {
            showTrashDialog = true
            onConsumeTrashRequest()
        }
    }

    LaunchedEffect(isDualPane, secondaryPath, showHidden, sortField, selectedCategory, refreshTrigger) {
        if (isDualPane) {
            secondaryEntries = FerroCoreBridge.listDirectory(
                path = secondaryPath,
                showHidden = showHidden,
                sortField = sortField,
                categoryFilter = selectedCategory
            )
        }
    }

    LaunchedEffect(activeTab.path, searchQuery, selectedCategory, sortField, showHidden, refreshTrigger) {
        entries = if (searchQuery.isNotBlank()) {
            FerroCoreBridge.searchFts5(
                query = searchQuery,
                rootPath = activeTab.path,
                categoryFilter = selectedCategory
            )
        } else {
            FerroCoreBridge.listDirectory(
                path = activeTab.path,
                showHidden = showHidden,
                sortField = sortField,
                categoryFilter = selectedCategory
            )
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Volume Switcher + Multi-Tab Bar (PRD §3.1)
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item {
                Box {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = tokens.cardSurface,
                        border = BorderStroke(1.dp, tokens.cardBorder),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { showVolumeMenu = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (currentVolume?.isRemovable == true) Icons.Default.SdStorage else Icons.Default.Smartphone,
                                contentDescription = "Switch Volume",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = currentVolume?.label ?: "Volumes",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = showVolumeMenu,
                        onDismissRequest = { showVolumeMenu = false },
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        mountedVolumes.forEach { vol ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(vol.label, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            text = "${formatBytes(vol.freeBytes)} free • ${vol.mountPath}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (vol.isRemovable) Icons.Default.SdStorage else Icons.Default.Smartphone,
                                        contentDescription = null
                                    )
                                },
                                colors = MenuDefaults.itemColors(
                                    textColor = MaterialTheme.colorScheme.onSurface,
                                    leadingIconColor = MaterialTheme.colorScheme.primary
                                ),
                                onClick = {
                                    showVolumeMenu = false
                                    tabs[activeTabIndex] = activeTab.copy(
                                        path = vol.mountPath,
                                        title = vol.label
                                    )
                                    selectedPaths.clear()
                                }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Remote & Cloud Storage") },
                            leadingIcon = { Icon(Icons.Default.Cloud, contentDescription = null) },
                            colors = MenuDefaults.itemColors(
                                textColor = MaterialTheme.colorScheme.onSurface,
                                leadingIconColor = MaterialTheme.colorScheme.primary
                            ),
                            onClick = {
                                showVolumeMenu = false
                                onOpenRemote()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Private Vault (XChaCha20)") },
                            leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                            colors = MenuDefaults.itemColors(
                                textColor = MaterialTheme.colorScheme.onSurface,
                                leadingIconColor = MaterialTheme.colorScheme.primary
                            ),
                            onClick = {
                                showVolumeMenu = false
                                onOpenVault()
                            }
                        )
                    }
                }
            }
            items(tabs.size) { index ->
                val tab = tabs[index]
                val isSelected = index == activeTabIndex
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                    } else {
                        tokens.cardSurface
                    },
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else tokens.cardBorder
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable {
                            activeTabIndex = index
                            selectedPaths.clear()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(
                            start = 14.dp,
                            end = if (tabs.size > 1) 8.dp else 14.dp,
                            top = 7.dp,
                            bottom = 7.dp
                        ),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tab.title,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                        if (tabs.size > 1) {
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close tab",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(15.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        tabs.removeAt(index)
                                        if (activeTabIndex >= tabs.size) {
                                            activeTabIndex = tabs.lastIndex
                                        }
                                    }
                            )
                        }
                    }
                }
            }
            item {
                Surface(
                    shape = CircleShape,
                    color = tokens.cardSurface,
                    border = BorderStroke(1.dp, tokens.cardBorder),
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable {
                            val id = nextTabId++
                            tabs.add(ExplorerTab(id, "Tab $id", rootPath))
                            activeTabIndex = tabs.lastIndex
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "New Tab",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        // Row 1: Wide Search Bar + Create (+) + View Toggle (List/Grid)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (activeTab.path != currentVolumeRoot && searchQuery.isBlank()) {
                Surface(
                    shape = CircleShape,
                    color = tokens.cardSurface,
                    border = BorderStroke(1.dp, tokens.cardBorder),
                    modifier = Modifier.size(42.dp)
                ) {
                    IconButton(onClick = {
                        val parent = File(activeTab.path).parent?.takeIf {
                            it == currentVolumeRoot || it.startsWith(currentVolumeRoot + "/")
                        } ?: currentVolumeRoot
                        tabs[activeTabIndex] = activeTab.copy(
                            path = parent,
                            title = if (parent == currentVolumeRoot) {
                                currentVolume?.label ?: "Internal"
                            } else {
                                File(parent).name.ifEmpty { "Internal" }
                            }
                        )
                        selectedPaths.clear()
                    }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Up",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                shape = RoundedCornerShape(28.dp),
                color = tokens.pillFieldSurface,
                border = BorderStroke(1.dp, tokens.cardBorder)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Search FTS5...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Clear",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .clickable { searchQuery = "" }
                        )
                    }
                }
            }

            // Create New Folder / File menu
            Box {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    modifier = Modifier.size(42.dp)
                ) {
                    IconButton(onClick = { showCreateMenu = true }) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "New Folder or File",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                DropdownMenu(
                    expanded = showCreateMenu,
                    onDismissRequest = { showCreateMenu = false },
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    DropdownMenuItem(
                        text = { Text("New Folder") },
                        leadingIcon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null) },
                        colors = MenuDefaults.itemColors(
                            textColor = MaterialTheme.colorScheme.onSurface,
                            leadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        onClick = {
                            showCreateMenu = false
                            showNewFolderDialog = true
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("New File (.txt / .md)") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null) },
                        colors = MenuDefaults.itemColors(
                            textColor = MaterialTheme.colorScheme.onSurface,
                            leadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        onClick = {
                            showCreateMenu = false
                            showNewFileDialog = true
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Trash Bin (.ferrofiles_trash)") },
                        leadingIcon = { Icon(Icons.Default.DeleteSweep, contentDescription = null) },
                        colors = MenuDefaults.itemColors(
                            textColor = MaterialTheme.colorScheme.onSurface,
                            leadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        onClick = {
                            showCreateMenu = false
                            showTrashDialog = true
                        }
                    )
                }
            }

            Surface(
                shape = CircleShape,
                color = tokens.cardSurface,
                border = BorderStroke(1.dp, tokens.cardBorder),
                modifier = Modifier.size(42.dp)
            ) {
                IconButton(onClick = { isGridView = !isGridView }) {
                    Icon(
                        imageVector = if (isGridView) Icons.AutoMirrored.Filled.ViewList else Icons.Default.GridView,
                        contentDescription = if (isGridView) "Switch to List View" else "Switch to Grid View",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Row 2: Compact Scrollable Tools Row (Sort, Hidden, Dual-Pane, Rescan)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item {
                Box {
                    FilterChip(
                        selected = false,
                        onClick = { showSortMenu = true },
                        leadingIcon = {
                            Icon(
                                Icons.AutoMirrored.Filled.Sort,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text("Sort: ${sortField.label}", maxLines = 1) },
                        shape = RoundedCornerShape(50),
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = tokens.cardSurface,
                            labelColor = MaterialTheme.colorScheme.onSurface,
                            iconColor = MaterialTheme.colorScheme.primary
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = false,
                            borderColor = tokens.cardBorder
                        )
                    )
                    DropdownMenu(
                        expanded = showSortMenu,
                        onDismissRequest = { showSortMenu = false },
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        SortField.entries.forEach { field ->
                            DropdownMenuItem(
                                text = { Text(field.label) },
                                colors = MenuDefaults.itemColors(
                                    textColor = MaterialTheme.colorScheme.onSurface
                                ),
                                onClick = {
                                    sortField = field
                                    showSortMenu = false
                                }
                            )
                        }
                    }
                }
            }

            item {
                FilterChip(
                    selected = showHidden,
                    onClick = { showHidden = !showHidden },
                    leadingIcon = {
                        Icon(
                            imageVector = if (showHidden) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("Hidden", maxLines = 1) },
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
                        selected = showHidden,
                        borderColor = tokens.cardBorder,
                        selectedBorderColor = MaterialTheme.colorScheme.primary
                    )
                )
            }

            item {
                FilterChip(
                    selected = isDualPane,
                    onClick = { isDualPane = !isDualPane },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.ViewColumn,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("Dual-Pane", maxLines = 1) },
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
                        selected = isDualPane,
                        borderColor = tokens.cardBorder,
                        selectedBorderColor = MaterialTheme.colorScheme.primary
                    )
                )
            }

            item {
                FilterChip(
                    selected = isScanning,
                    enabled = !isScanning,
                    onClick = {
                        isScanning = true
                        scope.launch {
                            FerroCoreBridge.scanStorage()
                            scanStats = FerroCoreBridge.getScanSummaryStats()
                            isScanning = false
                            refreshTrigger++
                            Toast.makeText(context, "Rescan complete", Toast.LENGTH_SHORT).show()
                        }
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text(if (isScanning) "Scanning..." else "Rescan", maxLines = 1) },
                    shape = RoundedCornerShape(50),
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = tokens.cardSurface,
                        labelColor = MaterialTheme.colorScheme.onSurface,
                        iconColor = MaterialTheme.colorScheme.primary,
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = !isScanning,
                        selected = isScanning,
                        borderColor = tokens.cardBorder,
                        selectedBorderColor = MaterialTheme.colorScheme.primary
                    )
                )
            }
        }

        // Category Filter Chips
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(FileCategory.entries) { category ->
                val isSelected = selectedCategory == category
                FilterChip(
                    selected = isSelected,
                    onClick = { selectedCategory = category },
                    label = {
                        Text(
                            text = category.label,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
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
                    )
                )
            }
        }

        // Clipboard / Paste Bar
        val activeClipboard = clipboard
        if (activeClipboard != null) {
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
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (activeClipboard.isCut) Icons.Default.ContentCut else Icons.Default.ContentCopy,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${activeClipboard.paths.size} item(s) ${if (activeClipboard.isCut) "to move" else "copied"}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                val res = if (activeClipboard.isCut) {
                                    FerroCoreBridge.moveEntries(activeClipboard.paths, activeTab.path)
                                } else {
                                    FerroCoreBridge.copyEntries(activeClipboard.paths, activeTab.path)
                                }
                                res.onSuccess { count ->
                                    Toast.makeText(context, "Pasted $count item(s)", Toast.LENGTH_SHORT).show()
                                    clipboard = null
                                    refreshTrigger++
                                }.onFailure { err ->
                                    Toast.makeText(context, "Paste failed: ${err.localizedMessage}", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Paste", fontWeight = FontWeight.SemiBold)
                    }
                    IconButton(onClick = { clipboard = null }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear clipboard")
                    }
                }
            }
        }

        if (isFerroDropPickMode) {
            val pickedFiles = selectedPaths.mapNotNull { path ->
                quickPickCache[path] ?: entries.firstOrNull { it.path == path }
            }.filter { !it.isDirectory }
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
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.WifiTethering,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Mode Pilih FerroDrop • ${pickedFiles.size} file",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            selectedPaths.clear()
                            quickPickCache.clear()
                            onCancelFerroDropPick()
                        }
                    ) {
                        Text("Batal")
                    }
                    Button(
                        onClick = {
                            selectedPaths.clear()
                            quickPickCache.clear()
                            onFinishFerroDropPick(pickedFiles)
                        },
                        enabled = pickedFiles.isNotEmpty(),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("Kirim (${pickedFiles.size})")
                    }
                }
            }
        }

        // Multi-select Action Bar
        if (selectedPaths.isNotEmpty() && !isFerroDropPickMode) {
            val selectedEntries = entries.filter { it.path in selectedPaths }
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
                            FerroCoreBridge.shareFiles(context, selectedEntries)
                        }) {
                            Icon(Icons.Default.Share, contentDescription = "Share")
                        }
                        IconButton(onClick = {
                            whatsAppTargets = selectedEntries
                        }) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send to WhatsApp")
                        }
                        if (selectedEntries.any { !it.isDirectory }) {
                            IconButton(onClick = {
                                onOpenFerroDrop(selectedEntries.filter { !it.isDirectory })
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
                                convertTargetDir = activeTab.path
                                convertTargets = selectedEntries
                            }) {
                                Icon(Icons.Default.SwapHoriz, contentDescription = "Convert File")
                            }
                        }
                        IconButton(onClick = {
                            clipboard = ClipboardState(selectedPaths.toList(), isCut = false)
                            selectedPaths.clear()
                        }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy")
                        }
                        IconButton(onClick = {
                            clipboard = ClipboardState(selectedPaths.toList(), isCut = true)
                            selectedPaths.clear()
                        }) {
                            Icon(Icons.Default.ContentCut, contentDescription = "Move")
                        }
                        IconButton(onClick = {
                            showBatchRenameDialog = true
                        }) {
                            Icon(Icons.Default.DriveFileRenameOutline, contentDescription = "Batch Rename")
                        }
                        IconButton(onClick = {
                            createArchiveRequest = selectedPaths.toList() to activeTab.path
                        }) {
                            Icon(Icons.Default.FolderZip, contentDescription = "Create Archive")
                        }
                        IconButton(onClick = {
                            deleteTargets = selectedEntries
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

        // Breadcrumb current path + Scan Stats / Rescan
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = activeTab.path,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            scanStats?.let { st ->
                Text(
                    text = "${st.totalFiles} indexed",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
            }
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = "Rescan index",
                tint = if (isScanning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !isScanning) {
                        isScanning = true
                        scope.launch {
                            FerroCoreBridge.scanStorage()
                            scanStats = FerroCoreBridge.getScanSummaryStats()
                            isScanning = false
                            refreshTrigger++
                            Toast.makeText(context, "Rescan complete", Toast.LENGTH_SHORT).show()
                        }
                    }
            )
        }

        val onEntryClick: (FerroFileEntry) -> Unit = { entry ->
            if (isFerroDropPickMode) {
                if (entry.isDirectory) {
                    tabs[activeTabIndex] = activeTab.copy(
                        path = entry.path,
                        title = entry.name.ifEmpty { "Folder" }
                    )
                } else {
                    if (entry.path in selectedPaths) {
                        selectedPaths.remove(entry.path)
                        quickPickCache.remove(entry.path)
                    } else {
                        quickPickCache[entry.path] = entry
                        selectedPaths.add(entry.path)
                    }
                }
            } else if (selectedPaths.isNotEmpty()) {
                if (entry.path in selectedPaths) selectedPaths.remove(entry.path) else selectedPaths.add(entry.path)
            } else if (entry.isDirectory) {
                tabs[activeTabIndex] = activeTab.copy(
                    path = entry.path,
                    title = entry.name.ifEmpty { "Folder" }
                )
            } else if (entry.category == FileCategory.IMAGE || entry.category == FileCategory.VIDEO || entry.category == FileCategory.AUDIO) {
                val mediaQueue = entries.filter {
                    !it.isDirectory && (it.category == FileCategory.IMAGE || it.category == FileCategory.VIDEO || it.category == FileCategory.AUDIO)
                }
                val idx = mediaQueue.indexOfFirst { it.path == entry.path }.coerceAtLeast(0)
                onOpenMedia(mediaQueue.ifEmpty { listOf(entry) }, idx)
            } else if (isArchiveFile(entry)) {
                onOpenArchive(entry)
            } else {
                onOpenDocument(entry)
            }
        }

        val onEntryLongClick: (FerroFileEntry) -> Unit = { entry ->
            if (!isFerroDropPickMode || !entry.isDirectory) {
                if (entry.path in selectedPaths) {
                    selectedPaths.remove(entry.path)
                    quickPickCache.remove(entry.path)
                } else {
                    if (isFerroDropPickMode) quickPickCache[entry.path] = entry
                    selectedPaths.add(entry.path)
                }
            }
        }

        if (isDualPane) {
            // DUAL-PANE SPLIT VIEW: 2 independent folder panels side-by-side with cross-pane copy/move
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Left Pane (Primary)
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (activeTab.path != currentVolumeRoot) {
                            IconButton(
                                onClick = {
                                    val parent = File(activeTab.path).parent?.takeIf {
                                        it == currentVolumeRoot || it.startsWith(currentVolumeRoot + "/")
                                    } ?: currentVolumeRoot
                                    tabs[activeTabIndex] = activeTab.copy(
                                        path = parent,
                                        title = File(parent).name.ifEmpty { "Internal" }
                                    )
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Up",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Text(
                            text = File(activeTab.path).name.ifEmpty { currentVolume?.label ?: "Internal" },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        val activeCb = clipboard
                        if (activeCb != null) {
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        val res = if (activeCb.isCut) {
                                            FerroCoreBridge.moveEntries(activeCb.paths, activeTab.path)
                                        } else {
                                            FerroCoreBridge.copyEntries(activeCb.paths, activeTab.path)
                                        }
                                        res.onSuccess { count ->
                                            Toast.makeText(context, "Pasted $count item(s) to left pane", Toast.LENGTH_SHORT).show()
                                            clipboard = null
                                            refreshTrigger++
                                        }.onFailure { err ->
                                            Toast.makeText(context, "Paste failed: ${err.localizedMessage}", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text("Paste", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 2.dp, bottom = bottomContentPadding + 16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(entries, key = { "left_${it.path}" }) { entry ->
                            val isSelected = entry.path in selectedPaths
                            var showPaneMenu by remember { mutableStateOf(false) }
                            FerroGlassCard(
                                selected = isSelected,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .combinedClickable(
                                        onClick = { onEntryClick(entry) },
                                        onLongClick = { onEntryLongClick(entry) }
                                    )
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FileExtensionIcon(entry = entry, boxSize = 32.dp, iconSize = 18.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.name,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (!entry.isDirectory) {
                                            Text(
                                                text = formatBytes(entry.sizeBytes),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Box {
                                        IconButton(
                                            onClick = { showPaneMenu = true },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.MoreVert,
                                                contentDescription = "Actions",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        EntryActionDropdown(
                                            expanded = showPaneMenu,
                                            entry = entry,
                                            onDismiss = { showPaneMenu = false },
                                            onOpen = { onEntryClick(entry) },
                                            onRename = { renameTarget = entry },
                                            onCopy = { clipboard = ClipboardState(listOf(entry.path), isCut = false) },
                                            onMove = { clipboard = ClipboardState(listOf(entry.path), isCut = true) },
                                            onShare = { FerroCoreBridge.shareFiles(context, listOf(entry)) },
                                            onWhatsApp = { whatsAppTargets = listOf(entry) },
                                            onWifiShare = { onOpenFerroDrop(listOf(entry)) },
                                            onCompressPhoto = { compressTargets = listOf(entry) },
                                            onConvertFile = {
                                                convertTargetDir = activeTab.path
                                                convertTargets = listOf(entry)
                                            },
                                            onProperties = { propertiesTarget = entry },
                                            onCreateArchive = { createArchiveRequest = listOf(entry.path) to activeTab.path },
                                            onBrowseArchive = { onOpenArchive(entry) },
                                            onSmartExtract = { smartExtractTarget = entry to activeTab.path },
                                            onMoveToVault = {
                                                val vaultDir = VaultKeyManager.getVaultDir(context)
                                                val keyHex = VaultKeyManager.getOrCreateVaultKeyHex(context)
                                                scope.launch {
                                                    FerroCoreBridge.vaultEncryptFile(entry.path, vaultDir, keyHex, deleteSource = true)
                                                        .onSuccess {
                                                            Toast.makeText(context, "Moved to Private Vault", Toast.LENGTH_SHORT).show()
                                                            refreshTrigger++
                                                        }
                                                        .onFailure {
                                                            Toast.makeText(context, "Vault failed: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
                                                        }
                                                }
                                            },
                                            onDelete = { deleteTargets = listOf(entry) },
                                            dualPaneTargetLabel = "Right Pane",
                                            onCopyToOtherPane = {
                                                scope.launch {
                                                    FerroCoreBridge.copyEntries(listOf(entry.path), secondaryPath)
                                                        .onSuccess {
                                                            Toast.makeText(context, "Copied to right pane", Toast.LENGTH_SHORT).show()
                                                            refreshTrigger++
                                                        }
                                                        .onFailure {
                                                            Toast.makeText(context, "Copy failed: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
                                                        }
                                                }
                                            },
                                            onMoveToOtherPane = {
                                                scope.launch {
                                                    FerroCoreBridge.moveEntries(listOf(entry.path), secondaryPath)
                                                        .onSuccess {
                                                            Toast.makeText(context, "Moved to right pane", Toast.LENGTH_SHORT).show()
                                                            refreshTrigger++
                                                        }
                                                        .onFailure {
                                                            Toast.makeText(context, "Move failed: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
                                                        }
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Right Pane (Secondary)
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (secondaryPath != secondaryVolumeRoot) {
                            IconButton(
                                onClick = {
                                    secondaryPath = File(secondaryPath).parent?.takeIf {
                                        it == secondaryVolumeRoot || it.startsWith(secondaryVolumeRoot + "/")
                                    } ?: secondaryVolumeRoot
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Up",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Text(
                            text = File(secondaryPath).name.ifEmpty { "Internal" },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        val activeCb = clipboard
                        if (activeCb != null) {
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        val res = if (activeCb.isCut) {
                                            FerroCoreBridge.moveEntries(activeCb.paths, secondaryPath)
                                        } else {
                                            FerroCoreBridge.copyEntries(activeCb.paths, secondaryPath)
                                        }
                                        res.onSuccess { count ->
                                            Toast.makeText(context, "Pasted $count item(s) to right pane", Toast.LENGTH_SHORT).show()
                                            clipboard = null
                                            refreshTrigger++
                                        }.onFailure { err ->
                                            Toast.makeText(context, "Paste failed: ${err.localizedMessage}", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text("Paste", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 2.dp, bottom = bottomContentPadding + 16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(secondaryEntries, key = { "right_${it.path}" }) { entry ->
                            var showPaneMenu by remember { mutableStateOf(false) }
                            val openRightEntry: () -> Unit = {
                                if (entry.isDirectory) {
                                    secondaryPath = entry.path
                                } else if (entry.category == FileCategory.IMAGE || entry.category == FileCategory.VIDEO || entry.category == FileCategory.AUDIO) {
                                    onOpenMedia(listOf(entry), 0)
                                } else if (isArchiveFile(entry)) {
                                    onOpenArchive(entry)
                                } else {
                                    onOpenDocument(entry)
                                }
                            }
                            FerroGlassCard(
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { openRightEntry() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FileExtensionIcon(entry = entry, boxSize = 32.dp, iconSize = 18.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.name,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (!entry.isDirectory) {
                                            Text(
                                                text = formatBytes(entry.sizeBytes),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Box {
                                        IconButton(
                                            onClick = { showPaneMenu = true },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.MoreVert,
                                                contentDescription = "Actions",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        EntryActionDropdown(
                                            expanded = showPaneMenu,
                                            entry = entry,
                                            onDismiss = { showPaneMenu = false },
                                            onOpen = openRightEntry,
                                            onRename = { renameTarget = entry },
                                            onCopy = { clipboard = ClipboardState(listOf(entry.path), isCut = false) },
                                            onMove = { clipboard = ClipboardState(listOf(entry.path), isCut = true) },
                                            onShare = { FerroCoreBridge.shareFiles(context, listOf(entry)) },
                                            onWhatsApp = { whatsAppTargets = listOf(entry) },
                                            onWifiShare = { onOpenFerroDrop(listOf(entry)) },
                                            onCompressPhoto = { compressTargets = listOf(entry) },
                                            onConvertFile = {
                                                convertTargetDir = secondaryPath
                                                convertTargets = listOf(entry)
                                            },
                                            onProperties = { propertiesTarget = entry },
                                            onCreateArchive = { createArchiveRequest = listOf(entry.path) to secondaryPath },
                                            onBrowseArchive = { onOpenArchive(entry) },
                                            onSmartExtract = { smartExtractTarget = entry to secondaryPath },
                                            onMoveToVault = {
                                                val vaultDir = VaultKeyManager.getVaultDir(context)
                                                val keyHex = VaultKeyManager.getOrCreateVaultKeyHex(context)
                                                scope.launch {
                                                    FerroCoreBridge.vaultEncryptFile(entry.path, vaultDir, keyHex, deleteSource = true)
                                                        .onSuccess {
                                                            Toast.makeText(context, "Moved to Private Vault", Toast.LENGTH_SHORT).show()
                                                            refreshTrigger++
                                                        }
                                                        .onFailure {
                                                            Toast.makeText(context, "Vault failed: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
                                                        }
                                                }
                                            },
                                            onDelete = { deleteTargets = listOf(entry) },
                                            dualPaneTargetLabel = "Left Pane",
                                            onCopyToOtherPane = {
                                                scope.launch {
                                                    FerroCoreBridge.copyEntries(listOf(entry.path), activeTab.path)
                                                        .onSuccess {
                                                            Toast.makeText(context, "Copied to left pane", Toast.LENGTH_SHORT).show()
                                                            refreshTrigger++
                                                        }
                                                        .onFailure {
                                                            Toast.makeText(context, "Copy failed: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
                                                        }
                                                }
                                            },
                                            onMoveToOtherPane = {
                                                scope.launch {
                                                    FerroCoreBridge.moveEntries(listOf(entry.path), activeTab.path)
                                                        .onSuccess {
                                                            Toast.makeText(context, "Moved to left pane", Toast.LENGTH_SHORT).show()
                                                            refreshTrigger++
                                                        }
                                                        .onFailure {
                                                            Toast.makeText(context, "Move failed: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
                                                        }
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else if (entries.isEmpty()) {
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
                    Text(
                        text = if (searchQuery.isBlank()) "Folder is empty or permission needed" else "No matches for \"$searchQuery\"",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp)
                    )
                }
            }
        } else if (!isGridView) {
            // LIST VIEW: Material Icons mapped by extension, NO thumbnails (PRD §3.1)
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = bottomContentPadding + 16.dp
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(
                    items = entries,
                    key = { it.path },
                    contentType = {
                        if (!it.isDirectory && (it.category == FileCategory.IMAGE || it.category == FileCategory.VIDEO)) {
                            "media_tile"
                        } else {
                            "file_tile"
                        }
                    }
                ) { entry ->
                    val isSelected = entry.path in selectedPaths
                    var showItemMenu by remember { mutableStateOf(false) }

                    FerroGlassCard(
                        selected = isSelected,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .combinedClickable(
                                onClick = { onEntryClick(entry) },
                                onLongClick = { onEntryLongClick(entry) }
                            )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FileExtensionIcon(entry = entry)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(2.dp))
                                val meta = if (entry.isDirectory) {
                                    "Folder • ${formatEpochSec(entry.mtimeEpochSec)}"
                                } else {
                                    "${formatBytes(entry.sizeBytes)} • ${formatEpochSec(entry.mtimeEpochSec)}"
                                }
                                Text(
                                    text = meta,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(end = 8.dp)
                                )
                            } else {
                                Box {
                                    IconButton(onClick = { showItemMenu = true }) {
                                        Icon(
                                            imageVector = Icons.Default.MoreVert,
                                            contentDescription = "More actions",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    EntryActionDropdown(
                                        expanded = showItemMenu,
                                        entry = entry,
                                        onDismiss = { showItemMenu = false },
                                        onOpen = { onEntryClick(entry) },
                                        onRename = { renameTarget = entry },
                                        onCopy = { clipboard = ClipboardState(listOf(entry.path), isCut = false) },
                                        onMove = { clipboard = ClipboardState(listOf(entry.path), isCut = true) },
                                        onShare = { FerroCoreBridge.shareFiles(context, listOf(entry)) },
                                        onWhatsApp = { whatsAppTargets = listOf(entry) },
                                        onWifiShare = { onOpenFerroDrop(listOf(entry)) },
                                        onCompressPhoto = { compressTargets = listOf(entry) },
                                        onConvertFile = {
                                            convertTargetDir = activeTab.path
                                            convertTargets = listOf(entry)
                                        },
                                        onProperties = { propertiesTarget = entry },
                                        onCreateArchive = { createArchiveRequest = listOf(entry.path) to activeTab.path },
                                        onBrowseArchive = { onOpenArchive(entry) },
                                        onSmartExtract = { smartExtractTarget = entry to activeTab.path },
                                        onMoveToVault = {
                                            val vaultDir = VaultKeyManager.getVaultDir(context)
                                            val keyHex = VaultKeyManager.getOrCreateVaultKeyHex(context)
                                            scope.launch {
                                                FerroCoreBridge.vaultEncryptFile(entry.path, vaultDir, keyHex, deleteSource = true)
                                                    .onSuccess {
                                                        Toast.makeText(context, "Moved to Private Vault", Toast.LENGTH_SHORT).show()
                                                        refreshTrigger++
                                                    }
                                                    .onFailure {
                                                        Toast.makeText(context, "Vault failed: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
                                                    }
                                            }
                                        },
                                        onDelete = { deleteTargets = listOf(entry) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // GRID VIEW: Thumbnail for media + Material Icon fallback for .md, .pdf, .zip, etc. (PRD §3.1)
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 114.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = bottomContentPadding + 16.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(
                    items = entries,
                    key = { it.path },
                    contentType = {
                        if (!it.isDirectory && (it.category == FileCategory.IMAGE || it.category == FileCategory.VIDEO)) {
                            "media_tile"
                        } else {
                            "file_tile"
                        }
                    }
                ) { entry ->
                    val isSelected = entry.path in selectedPaths
                    val hasThumbnail = !entry.isDirectory &&
                        (entry.category == FileCategory.IMAGE || entry.category == FileCategory.VIDEO)
                    var showItemMenu by remember { mutableStateOf(false) }

                    FerroGlassCard(
                        selected = isSelected,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .combinedClickable(
                                onClick = { onEntryClick(entry) },
                                onLongClick = { onEntryLongClick(entry) }
                            )
                    ) {
                        Column(
                            modifier = Modifier.padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (hasThumbnail) {
                                    val imageRequest = remember(entry.path, entry.mtimeEpochSec, context) {
                                        ImageRequest.Builder(context)
                                            .data(File(entry.path))
                                            .size(240, 240)
                                            .precision(Precision.INEXACT)
                                            .crossfade(false)
                                            .memoryCacheKey("exp_${entry.path}_${entry.mtimeEpochSec}_240")
                                            .diskCacheKey("exp_${entry.path}_${entry.mtimeEpochSec}_240")
                                            .build()
                                    }
                                    AsyncImage(
                                        model = imageRequest,
                                        contentDescription = entry.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    FileExtensionIcon(
                                        entry = entry,
                                        boxSize = 56.dp,
                                        iconSize = 30.dp
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f),
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .clickable { showItemMenu = true }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Default.MoreVert,
                                                contentDescription = "More actions",
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    EntryActionDropdown(
                                        expanded = showItemMenu,
                                        entry = entry,
                                        onDismiss = { showItemMenu = false },
                                        onOpen = { onEntryClick(entry) },
                                        onRename = { renameTarget = entry },
                                        onCopy = { clipboard = ClipboardState(listOf(entry.path), isCut = false) },
                                        onMove = { clipboard = ClipboardState(listOf(entry.path), isCut = true) },
                                        onShare = { FerroCoreBridge.shareFiles(context, listOf(entry)) },
                                        onWhatsApp = { whatsAppTargets = listOf(entry) },
                                        onWifiShare = { onOpenFerroDrop(listOf(entry)) },
                                        onCompressPhoto = { compressTargets = listOf(entry) },
                                        onConvertFile = {
                                            convertTargetDir = activeTab.path
                                            convertTargets = listOf(entry)
                                        },
                                        onProperties = { propertiesTarget = entry },
                                        onCreateArchive = { createArchiveRequest = listOf(entry.path) to activeTab.path },
                                        onBrowseArchive = { onOpenArchive(entry) },
                                        onSmartExtract = { smartExtractTarget = entry to activeTab.path },
                                        onMoveToVault = {
                                            val vaultDir = VaultKeyManager.getVaultDir(context)
                                            val keyHex = VaultKeyManager.getOrCreateVaultKeyHex(context)
                                            scope.launch {
                                                FerroCoreBridge.vaultEncryptFile(entry.path, vaultDir, keyHex, deleteSource = true)
                                                    .onSuccess {
                                                        Toast.makeText(context, "Moved to Private Vault", Toast.LENGTH_SHORT).show()
                                                        refreshTrigger++
                                                    }
                                                    .onFailure {
                                                        Toast.makeText(context, "Vault failed: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
                                                    }
                                            }
                                        },
                                        onDelete = { deleteTargets = listOf(entry) }
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = entry.name,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    // --- Dialogs ---

    if (showNewFolderDialog) {
        TextInputDialog(
            title = "New Folder",
            label = "Folder name",
            initialValue = "",
            confirmLabel = "Create",
            onDismiss = { showNewFolderDialog = false },
            onConfirm = { name ->
                scope.launch {
                    FerroCoreBridge.createFolder(activeTab.path, name)
                        .onSuccess {
                            showNewFolderDialog = false
                            refreshTrigger++
                        }
                        .onFailure {
                            Toast.makeText(context, it.localizedMessage ?: "Error", Toast.LENGTH_SHORT).show()
                        }
                }
            }
        )
    }

    if (showNewFileDialog) {
        TextInputDialog(
            title = "New File",
            label = "File name (e.g. notes.md)",
            initialValue = "notes.txt",
            confirmLabel = "Create",
            onDismiss = { showNewFileDialog = false },
            onConfirm = { name ->
                scope.launch {
                    FerroCoreBridge.createFile(activeTab.path, name)
                        .onSuccess {
                            showNewFileDialog = false
                            refreshTrigger++
                        }
                        .onFailure {
                            Toast.makeText(context, it.localizedMessage ?: "Error", Toast.LENGTH_SHORT).show()
                        }
                }
            }
        )
    }

    val targetToRename = renameTarget
    if (targetToRename != null) {
        TextInputDialog(
            title = "Rename",
            label = "New name",
            initialValue = targetToRename.name,
            confirmLabel = "Rename",
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                scope.launch {
                    FerroCoreBridge.renameEntry(targetToRename.path, newName)
                        .onSuccess {
                            renameTarget = null
                            refreshTrigger++
                        }
                        .onFailure {
                            Toast.makeText(context, it.localizedMessage ?: "Rename failed", Toast.LENGTH_SHORT).show()
                        }
                }
            }
        )
    }

    if (deleteTargets.isNotEmpty()) {
        val targets = deleteTargets
        AlertDialog(
            onDismissRequest = { deleteTargets = emptyList() },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("Delete ${targets.size} item(s)?") },
            text = {
                Text(
                    text = if (targets.size == 1) {
                        "Choose whether to move \"${targets.first().name}\" to .ferrofiles_trash or delete permanently."
                    } else {
                        "Choose whether to move ${targets.size} items to .ferrofiles_trash or delete permanently."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            FerroCoreBridge.moveToTrash(targets.map { it.path })
                                .onSuccess {
                                    Toast.makeText(context, "Moved $it item(s) to trash", Toast.LENGTH_SHORT).show()
                                    deleteTargets = emptyList()
                                    selectedPaths.clear()
                                    refreshTrigger++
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
                    TextButton(onClick = { deleteTargets = emptyList() }) {
                        Text("Cancel")
                    }
                    TextButton(
                        onClick = {
                            scope.launch {
                                FerroCoreBridge.deletePermanently(targets.map { it.path })
                                    .onSuccess {
                                        Toast.makeText(context, "Deleted $it item(s)", Toast.LENGTH_SHORT).show()
                                        deleteTargets = emptyList()
                                        selectedPaths.clear()
                                        refreshTrigger++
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

    val propEntry = propertiesTarget
    if (propEntry != null) {
        var sha256 by remember(propEntry.path) { mutableStateOf(if (propEntry.isDirectory) "N/A (Folder)" else "Calculating...") }
        LaunchedEffect(propEntry.path) {
            if (!propEntry.isDirectory) {
                sha256 = runCatching {
                    FerroCoreBridge.computeSha256(File(propEntry.path))
                }.getOrElse { "Unavailable" }
            }
        }
        AlertDialog(
            onDismissRequest = { propertiesTarget = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("Properties") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PropertyRow("Name", propEntry.name)
                    PropertyRow("Path", propEntry.path)
                    PropertyRow("Type", if (propEntry.isDirectory) "Directory" else propEntry.mimeType)
                    if (!propEntry.isDirectory) {
                        PropertyRow("Size", "${formatBytes(propEntry.sizeBytes)} (${propEntry.sizeBytes} B)")
                    }
                    PropertyRow("Modified", formatEpochSec(propEntry.mtimeEpochSec))
                    PropertyRow("SHA-256", sha256, monospace = true)
                }
            },
            confirmButton = {
                TextButton(onClick = { propertiesTarget = null }) {
                    Text("Close")
                }
            }
        )
    }

    if (showBatchRenameDialog && selectedPaths.isNotEmpty()) {
        BatchRenameDialog(
            count = selectedPaths.size,
            onDismiss = { showBatchRenameDialog = false },
            onConfirm = { prefix, suffix, findText, replaceText, startNum ->
                scope.launch {
                    FerroCoreBridge.batchRename(
                        paths = selectedPaths.toList(),
                        prefix = prefix,
                        suffix = suffix,
                        findText = findText,
                        replaceText = replaceText,
                        startNumber = startNum
                    ).onSuccess { count ->
                        Toast.makeText(context, "Renamed $count item(s)", Toast.LENGTH_SHORT).show()
                        showBatchRenameDialog = false
                        selectedPaths.clear()
                        refreshTrigger++
                    }.onFailure {
                        Toast.makeText(context, "Batch rename failed: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }

    if (showTrashDialog) {
        TrashViewerDialog(
            onDismiss = { showTrashDialog = false },
            onChanged = { refreshTrigger++ }
        )
    }

    if (whatsAppTargets.isNotEmpty()) {
        val selectedEntries = whatsAppTargets
        AlertDialog(
            onDismissRequest = { whatsAppTargets = emptyList() },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("Send to WhatsApp") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Choose how to send ${selectedEntries.size} selected item(s):")
                    OutlinedButton(
                        onClick = {
                            whatsAppTargets = emptyList()
                            WhatsAppShareHelper.sendToWhatsApp(
                                context = context,
                                entries = selectedEntries,
                                mode = WhatsAppShareHelper.SendMode.AS_MEDIA
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Text("Send as Media (Standard Compression)")
                    }
                    OutlinedButton(
                        onClick = {
                            whatsAppTargets = emptyList()
                            WhatsAppShareHelper.sendToWhatsApp(
                                context = context,
                                entries = selectedEntries,
                                mode = WhatsAppShareHelper.SendMode.AS_DOCUMENT
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Text("Send as Document (Original Quality)")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { whatsAppTargets = emptyList() }) {
                    Text("Cancel")
                }
            }
        )
    }

    val extractPair = smartExtractTarget
    if (extractPair != null) {
        val (targetArchive, defaultParent) = extractPair
        val otherPanePath = if (isDualPane) {
            if (defaultParent == activeTab.path) secondaryPath else activeTab.path
        } else null
        SmartExtractDialog(
            archiveEntry = targetArchive,
            defaultParentDir = defaultParent,
            dualPaneOtherPath = otherPanePath,
            onDismiss = { smartExtractTarget = null },
            onExtracted = {
                smartExtractTarget = null
                refreshTrigger++
            }
        )
    }

    val createReq = createArchiveRequest
    if (createReq != null) {
        val (srcPaths, destDir) = createReq
        CreateArchiveDialog(
            sourcePaths = srcPaths,
            destDir = destDir,
            onDismiss = { createArchiveRequest = null },
            onCreated = {
                createArchiveRequest = null
                selectedPaths.clear()
                refreshTrigger++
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
                refreshTrigger++
            }
        )
    }

    if (convertTargets.isNotEmpty()) {
        FileConvertDialog(
            targets = convertTargets,
            currentDir = convertTargetDir.ifBlank { activeTab.path },
            onDismiss = { convertTargets = emptyList() },
            onCompleted = {
                convertTargets = emptyList()
                selectedPaths.clear()
                refreshTrigger++
            }
        )
    }
}

@Composable
private fun EntryActionDropdown(
    expanded: Boolean,
    entry: FerroFileEntry,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onShare: () -> Unit,
    onWhatsApp: () -> Unit,
    onWifiShare: () -> Unit = {},
    onCompressPhoto: () -> Unit = {},
    onConvertFile: () -> Unit = {},
    onProperties: () -> Unit,
    onCreateArchive: () -> Unit,
    onBrowseArchive: () -> Unit,
    onSmartExtract: () -> Unit,
    onMoveToVault: () -> Unit,
    onDelete: () -> Unit,
    dualPaneTargetLabel: String? = null,
    onCopyToOtherPane: (() -> Unit)? = null,
    onMoveToOtherPane: (() -> Unit)? = null
) {
    val itemColors = MenuDefaults.itemColors(
        textColor = MaterialTheme.colorScheme.onSurface,
        leadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant
    )
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        DropdownMenuItem(
            text = { Text("Open") },
            colors = itemColors,
            onClick = { onDismiss(); onOpen() }
        )
        if (dualPaneTargetLabel != null && onCopyToOtherPane != null && onMoveToOtherPane != null) {
            DropdownMenuItem(
                text = { Text("Copy to $dualPaneTargetLabel") },
                leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                colors = itemColors,
                onClick = { onDismiss(); onCopyToOtherPane() }
            )
            DropdownMenuItem(
                text = { Text("Move to $dualPaneTargetLabel") },
                leadingIcon = { Icon(Icons.Default.SwapHoriz, contentDescription = null) },
                colors = itemColors,
                onClick = { onDismiss(); onMoveToOtherPane() }
            )
        }
        DropdownMenuItem(
            text = { Text("Rename") },
            leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, contentDescription = null) },
            colors = itemColors,
            onClick = { onDismiss(); onRename() }
        )
        DropdownMenuItem(
            text = { Text("Copy") },
            leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
            colors = itemColors,
            onClick = { onDismiss(); onCopy() }
        )
        DropdownMenuItem(
            text = { Text("Move (Cut)") },
            leadingIcon = { Icon(Icons.Default.ContentCut, contentDescription = null) },
            colors = itemColors,
            onClick = { onDismiss(); onMove() }
        )
        if (!entry.isDirectory) {
            DropdownMenuItem(
                text = { Text("Share") },
                leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                colors = itemColors,
                onClick = { onDismiss(); onShare() }
            )
            DropdownMenuItem(
                text = { Text("Send to WhatsApp") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null) },
                colors = itemColors,
                onClick = { onDismiss(); onWhatsApp() }
            )
            DropdownMenuItem(
                text = { Text("Wi-Fi Share (QR)") },
                leadingIcon = { Icon(Icons.Default.WifiTethering, contentDescription = null) },
                colors = itemColors,
                onClick = { onDismiss(); onWifiShare() }
            )
            if (MediaCompressEngine.isCompressibleImage(entry)) {
                DropdownMenuItem(
                    text = { Text("Compress Foto") },
                    leadingIcon = { Icon(Icons.Default.Compress, contentDescription = null) },
                    colors = itemColors,
                    onClick = { onDismiss(); onCompressPhoto() }
                )
            }
            if (FileConvertEngine.availableTargetsFor(listOf(entry)).isNotEmpty()) {
                DropdownMenuItem(
                    text = { Text("Convert File") },
                    leadingIcon = { Icon(Icons.Default.SwapHoriz, contentDescription = null) },
                    colors = itemColors,
                    onClick = { onDismiss(); onConvertFile() }
                )
            }
        }
        DropdownMenuItem(
            text = { Text("Properties") },
            leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
            colors = itemColors,
            onClick = { onDismiss(); onProperties() }
        )
        DropdownMenuItem(
            text = { Text("Create Archive (ZIP/7z/TAR)") },
            leadingIcon = { Icon(Icons.Default.FolderZip, contentDescription = null) },
            colors = itemColors,
            onClick = { onDismiss(); onCreateArchive() }
        )
        if (isArchiveFile(entry)) {
            DropdownMenuItem(
                text = { Text("Browse Archive") },
                leadingIcon = { Icon(Icons.Default.FolderZip, contentDescription = null) },
                colors = itemColors,
                onClick = { onDismiss(); onBrowseArchive() }
            )
            DropdownMenuItem(
                text = { Text("Smart Extract...") },
                leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                colors = itemColors,
                onClick = { onDismiss(); onSmartExtract() }
            )
        }
        if (!entry.isDirectory) {
            DropdownMenuItem(
                text = { Text("Move to Private Vault") },
                leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                colors = itemColors,
                onClick = { onDismiss(); onMoveToVault() }
            )
        }
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
            leadingIcon = {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            onClick = { onDismiss(); onDelete() }
        )
    }
}

@Composable
private fun TextInputDialog(
    title: String,
    label: String,
    initialValue: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                    focusedLabelColor = MaterialTheme.colorScheme.primary,
                    unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                    cursorColor = MaterialTheme.colorScheme.primary
                )
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(value) },
                enabled = value.isNotBlank()
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun PropertyRow(label: String, value: String, monospace: Boolean = false) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = if (monospace) {
                MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.bodyMedium
            },
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun BatchRenameDialog(
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: (prefix: String, suffix: String, findText: String, replaceText: String, startNumber: Int) -> Unit
) {
    var prefix by remember { mutableStateOf("") }
    var suffix by remember { mutableStateOf("") }
    var findText by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }
    var startNumText by remember { mutableStateOf("1") }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = MaterialTheme.colorScheme.onSurface,
        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
        focusedLabelColor = MaterialTheme.colorScheme.primary,
        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        focusedBorderColor = MaterialTheme.colorScheme.primary,
        unfocusedBorderColor = MaterialTheme.colorScheme.outline,
        cursorColor = MaterialTheme.colorScheme.primary
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text("Batch Rename ($count items)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = prefix,
                    onValueChange = { prefix = it },
                    label = { Text("Prefix (optional)") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = suffix,
                    onValueChange = { suffix = it },
                    label = { Text("Suffix (optional)") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = findText,
                        onValueChange = { findText = it },
                        label = { Text("Find") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = replaceText,
                        onValueChange = { replaceText = it },
                        label = { Text("Replace") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = startNumText,
                    onValueChange = { startNumText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Start Number (blank = none)") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val startNum = startNumText.toIntOrNull() ?: -1
                    onConfirm(prefix, suffix, findText, replaceText, startNum)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text("Rename All")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun TrashViewerDialog(
    onDismiss: () -> Unit,
    onChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var trashItems by remember { mutableStateOf<List<TrashItem>>(emptyList()) }
    var reloadKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(reloadKey) {
        trashItems = FerroCoreBridge.listTrash()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text("Trash Bin (${trashItems.size})") },
        text = {
            if (trashItems.isEmpty()) {
                Text("Trash is empty.")
            } else {
                LazyColumn(
                    modifier = Modifier.height(300.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(trashItems, key = { it.trashPath }) { item ->
                        FerroGlassCard(
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = File(item.originalPath).name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${formatBytes(item.sizeBytes)} • ${item.originalPath}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            FerroCoreBridge.restoreTrash(item)
                                                .onSuccess {
                                                    Toast.makeText(context, "Restored", Toast.LENGTH_SHORT).show()
                                                    reloadKey++
                                                    onChanged()
                                                }
                                                .onFailure {
                                                    Toast.makeText(context, "Restore failed: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
                                                }
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.RestoreFromTrash,
                                        contentDescription = "Restore",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            FerroCoreBridge.deletePermanently(listOf(item.trashPath))
                                                .onSuccess {
                                                    Toast.makeText(context, "Deleted permanently", Toast.LENGTH_SHORT).show()
                                                    reloadKey++
                                                    onChanged()
                                                }
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "Delete Forever",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

package com.ferrofiles.app.ui.archive

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ferrofiles.app.core.ArchiveEntryInfo
import com.ferrofiles.app.core.ArchivePasswordRequiredException
import com.ferrofiles.app.core.ArchiveTestResult
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.core.FerroCoreBridge.toFerroEntry
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.core.FileCategory
import com.ferrofiles.app.ui.components.FerroGlassCard
import com.ferrofiles.app.ui.components.formatBytes
import com.ferrofiles.app.ui.components.materialIconForName
import com.ferrofiles.app.ui.theme.FerroBackground
import com.ferrofiles.app.ui.theme.LocalFerroTheme
import kotlinx.coroutines.launch
import java.io.File

private sealed interface PendingPasswordAction {
    data object ReloadListing : PendingPasswordAction
    data class PreviewEntry(val entry: ArchiveEntryInfo) : PendingPasswordAction
    data object TestIntegrity : PendingPasswordAction
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ArchiveViewerScreen(
    archiveEntry: FerroFileEntry,
    dualPaneOtherPath: String? = null,
    onOpenMedia: (List<FerroFileEntry>, Int) -> Unit,
    onOpenDocument: (FerroFileEntry) -> Unit,
    onExtracted: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalFerroTheme.current
    val scope = rememberCoroutineScope()

    var allEntries by remember(archiveEntry.path) { mutableStateOf<List<ArchiveEntryInfo>>(emptyList()) }
    var currentFolder by remember(archiveEntry.path) { mutableStateOf("") }
    var password by remember(archiveEntry.path) { mutableStateOf("") }
    var reloadKey by remember { mutableIntStateOf(0) }

    var isLoading by remember { mutableStateOf(true) }
    var isPreviewLoading by remember { mutableStateOf(false) }
    var isTesting by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }

    var showPasswordDialog by remember { mutableStateOf(false) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var pendingPasswordAction by remember { mutableStateOf<PendingPasswordAction>(PendingPasswordAction.ReloadListing) }

    val selectedPaths = remember { mutableStateListOf<String>() }
    var showExtractDialog by remember { mutableStateOf(false) }
    var extractSelectedOnly by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<ArchiveTestResult?>(null) }

    val openPreview: (ArchiveEntryInfo, String) -> Unit = { target, pwd ->
        isPreviewLoading = true
        scope.launch {
            val res = FerroCoreBridge.extractArchiveSinglePreview(archiveEntry.path, target.internalPath, pwd)
            isPreviewLoading = false
            res.onSuccess { cachedPath ->
                val cachedFile = File(cachedPath)
                val entry = cachedFile.toFerroEntry()
                if (entry.category == FileCategory.IMAGE ||
                    entry.category == FileCategory.VIDEO ||
                    entry.category == FileCategory.AUDIO
                ) {
                    onOpenMedia(listOf(entry), 0)
                } else {
                    onOpenDocument(entry)
                }
            }.onFailure { err ->
                if (err is ArchivePasswordRequiredException) {
                    pendingPasswordAction = PendingPasswordAction.PreviewEntry(target)
                    passwordError = if (pwd.isNotEmpty()) "Incorrect password" else null
                    showPasswordDialog = true
                } else {
                    Toast.makeText(
                        context,
                        "Preview failed: ${err.localizedMessage}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    val runIntegrityTest: (String) -> Unit = { pwd ->
        isTesting = true
        scope.launch {
            val res = FerroCoreBridge.testArchive(archiveEntry.path, pwd)
            isTesting = false
            res.onSuccess { result ->
                testResult = result
            }.onFailure { err ->
                if (err is ArchivePasswordRequiredException) {
                    pendingPasswordAction = PendingPasswordAction.TestIntegrity
                    passwordError = if (pwd.isNotEmpty()) "Incorrect password" else null
                    showPasswordDialog = true
                } else {
                    Toast.makeText(
                        context,
                        "Test failed: ${err.localizedMessage}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    LaunchedEffect(archiveEntry.path, reloadKey) {
        isLoading = true
        loadError = null
        val res = FerroCoreBridge.listArchiveEntries(archiveEntry.path, password)
        isLoading = false
        res.onSuccess { list ->
            allEntries = list
        }.onFailure { err ->
            if (err is ArchivePasswordRequiredException) {
                pendingPasswordAction = PendingPasswordAction.ReloadListing
                passwordError = if (password.isNotEmpty()) "Incorrect password" else null
                showPasswordDialog = true
            } else {
                loadError = err.localizedMessage ?: "Failed to read archive"
            }
        }
    }

    val visibleEntries = remember(allEntries, currentFolder) {
        buildArchiveFolderSlice(allEntries, currentFolder)
    }

    BackHandler {
        when {
            showExtractDialog -> showExtractDialog = false
            showPasswordDialog -> showPasswordDialog = false
            testResult != null -> testResult = null
            selectedPaths.isNotEmpty() -> selectedPaths.clear()
            currentFolder.isNotEmpty() -> {
                val idx = currentFolder.lastIndexOf('/')
                currentFolder = if (idx > 0) currentFolder.substring(0, idx) else ""
            }
            else -> onBack()
        }
    }

    FerroBackground {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        titleContentColor = MaterialTheme.colorScheme.onBackground,
                        navigationIconContentColor = MaterialTheme.colorScheme.onBackground,
                        actionIconContentColor = MaterialTheme.colorScheme.onBackground
                    ),
                    navigationIcon = {
                        IconButton(onClick = {
                            if (currentFolder.isNotEmpty()) {
                                val idx = currentFolder.lastIndexOf('/')
                                currentFolder = if (idx > 0) currentFolder.substring(0, idx) else ""
                            } else {
                                onBack()
                            }
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = archiveEntry.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${allEntries.size} entries • ${formatBytes(archiveEntry.sizeBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            enabled = !isTesting,
                            onClick = { runIntegrityTest(password) }
                        ) {
                            Icon(
                                imageVector = Icons.Default.VerifiedUser,
                                contentDescription = "Test Archive Integrity",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(
                            onClick = {
                                extractSelectedOnly = false
                                showExtractDialog = true
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = "Extract All",
                                tint = MaterialTheme.colorScheme.onBackground
                            )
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
                // Breadcrumbs inside archive
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item {
                        BreadcrumbChip(
                            label = "Root",
                            selected = currentFolder.isEmpty(),
                            onClick = { currentFolder = "" }
                        )
                    }
                    if (currentFolder.isNotEmpty()) {
                        val parts = currentFolder.split('/')
                        items(parts.size) { index ->
                            val targetPath = parts.take(index + 1).joinToString("/")
                            BreadcrumbChip(
                                label = parts[index],
                                selected = index == parts.lastIndex,
                                onClick = { currentFolder = targetPath }
                            )
                        }
                    }
                }

                // Multi-select bar inside archive
                if (selectedPaths.isNotEmpty()) {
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
                            Text(
                                text = "${selectedPaths.size} selected",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    extractSelectedOnly = true
                                    showExtractDialog = true
                                },
                                shape = RoundedCornerShape(50),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                )
                            ) {
                                Text("Extract Selected", fontWeight = FontWeight.SemiBold)
                            }
                            IconButton(onClick = { selectedPaths.clear() }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear selection")
                            }
                        }
                    }
                }

                if (isPreviewLoading || isTesting) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isTesting) "Testing archive integrity..." else "Extracting file preview to cache...",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                when {
                    isLoading -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    loadError != null -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            FerroGlassCard(
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Column(
                                    modifier = Modifier.padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.FolderZip,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(36.dp)
                                    )
                                    Text(
                                        text = loadError.orEmpty(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        TextButton(onClick = {
                                            pendingPasswordAction = PendingPasswordAction.ReloadListing
                                            showPasswordDialog = true
                                        }) {
                                            Text("Enter Password")
                                        }
                                        Button(onClick = { reloadKey++ }) {
                                            Text("Retry")
                                        }
                                    }
                                }
                            }
                        }
                    }
                    visibleEntries.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            FerroGlassCard(
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Text(
                                    text = "This archive folder is empty.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(20.dp)
                                )
                            }
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(visibleEntries, key = { it.internalPath }) { item ->
                                val isSelected = item.internalPath in selectedPaths
                                val (icon, tint) = materialIconForName(item.name, item.isDir)

                                FerroGlassCard(
                                    selected = isSelected,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .combinedClickable(
                                            onClick = {
                                                if (selectedPaths.isNotEmpty()) {
                                                    if (isSelected) selectedPaths.remove(item.internalPath)
                                                    else selectedPaths.add(item.internalPath)
                                                } else if (item.isDir) {
                                                    currentFolder = item.internalPath.trimEnd('/')
                                                } else if (item.isEncrypted && password.isEmpty()) {
                                                    pendingPasswordAction = PendingPasswordAction.PreviewEntry(item)
                                                    passwordError = null
                                                    showPasswordDialog = true
                                                } else {
                                                    openPreview(item, password)
                                                }
                                            },
                                            onLongClick = {
                                                if (isSelected) selectedPaths.remove(item.internalPath)
                                                else selectedPaths.add(item.internalPath)
                                            }
                                        )
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(42.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(tint.copy(alpha = 0.16f))
                                                .border(1.dp, tint.copy(alpha = 0.25f), RoundedCornerShape(12.dp)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = null,
                                                tint = tint,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = item.name,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (item.isEncrypted) {
                                                    Spacer(Modifier.width(6.dp))
                                                    Icon(
                                                        imageVector = Icons.Default.Lock,
                                                        contentDescription = "Encrypted",
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(2.dp))
                                            val subtitle = if (item.isDir) {
                                                "Folder"
                                            } else if (item.compressedSizeBytes > 0L) {
                                                "${formatBytes(item.sizeBytes)} • Packed ${formatBytes(item.compressedSizeBytes)}"
                                            } else {
                                                formatBytes(item.sizeBytes)
                                            }
                                            Text(
                                                text = subtitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (isSelected) {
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
        }
    }

    if (showPasswordDialog) {
        ArchivePasswordDialog(
            archiveName = archiveEntry.name,
            initialPassword = password,
            errorMessage = passwordError,
            onDismiss = {
                showPasswordDialog = false
                passwordError = null
            },
            onConfirm = { newPwd ->
                password = newPwd
                passwordError = null
                showPasswordDialog = false
                when (val action = pendingPasswordAction) {
                    PendingPasswordAction.ReloadListing -> reloadKey++
                    is PendingPasswordAction.PreviewEntry -> openPreview(action.entry, newPwd)
                    PendingPasswordAction.TestIntegrity -> runIntegrityTest(newPwd)
                }
            }
        )
    }

    if (showExtractDialog) {
        val defaultDir = File(archiveEntry.path).parentFile?.absolutePath ?: ""
        SmartExtractDialog(
            archiveEntry = archiveEntry,
            defaultParentDir = defaultDir,
            selectedInternalPaths = if (extractSelectedOnly) selectedPaths.toList() else emptyList(),
            initialPassword = password,
            dualPaneOtherPath = dualPaneOtherPath,
            onDismiss = { showExtractDialog = false },
            onExtracted = {
                showExtractDialog = false
                selectedPaths.clear()
                onExtracted()
            }
        )
    }

    val integrity = testResult
    if (integrity != null) {
        AlertDialog(
            onDismissRequest = { testResult = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            icon = {
                Icon(
                    imageVector = Icons.Default.VerifiedUser,
                    contentDescription = null,
                    tint = if (integrity.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
            },
            title = { Text(if (integrity.ok) "Integrity Check Passed" else "Integrity Check Failed") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = integrity.message,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text("Tested entries: ${integrity.testedEntries}")
                    Text("Uncompressed size: ${formatBytes(integrity.totalBytes)}")
                    Text("Encrypted entries: ${integrity.encryptedEntries}")
                }
            },
            confirmButton = {
                TextButton(onClick = { testResult = null }) {
                    Text("Close")
                }
            }
        )
    }
}

@Composable
private fun BreadcrumbChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val tokens = LocalFerroTheme.current
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.20f) else tokens.cardSurface,
        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else tokens.cardBorder),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

private fun buildArchiveFolderSlice(
    allEntries: List<ArchiveEntryInfo>,
    currentFolder: String
): List<ArchiveEntryInfo> {
    val prefix = if (currentFolder.isEmpty()) "" else "${currentFolder.trim('/')}/"
    val dirs = LinkedHashMap<String, ArchiveEntryInfo>()
    val files = mutableListOf<ArchiveEntryInfo>()

    allEntries.forEach { entry ->
        val normalized = entry.internalPath.replace('\\', '/').trimStart('/')
        if (prefix.isNotEmpty() && !normalized.startsWith(prefix)) return@forEach

        val rel = normalized.removePrefix(prefix).trimEnd('/')
        if (rel.isEmpty()) return@forEach

        val slashIdx = rel.indexOf('/')
        if (slashIdx >= 0) {
            val childDirName = rel.substring(0, slashIdx)
            val childDirPath = "$prefix$childDirName"
            if (!dirs.containsKey(childDirPath)) {
                dirs[childDirPath] = ArchiveEntryInfo(
                    internalPath = "$childDirPath/",
                    name = childDirName,
                    isDir = true,
                    sizeBytes = 0L,
                    compressedSizeBytes = 0L,
                    isEncrypted = entry.isEncrypted,
                    modifiedEpochSec = entry.modifiedEpochSec
                )
            }
        } else if (entry.isDir) {
            val childDirPath = "$prefix$rel"
            dirs[childDirPath] = entry.copy(
                internalPath = "$childDirPath/",
                name = rel
            )
        } else {
            files.add(entry.copy(name = rel))
        }
    }

    val sortedDirs = dirs.values.sortedBy { it.name.lowercase() }
    val sortedFiles = files.sortedBy { it.name.lowercase() }
    return sortedDirs + sortedFiles
}

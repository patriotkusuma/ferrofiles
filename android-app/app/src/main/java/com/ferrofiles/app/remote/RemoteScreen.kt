package com.ferrofiles.app.remote

import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ferrofiles.app.ui.components.FerroGlassCard
import com.ferrofiles.app.ui.components.formatBytes
import com.ferrofiles.app.ui.theme.FerroBackground
import com.ferrofiles.app.ui.theme.LocalFerroTheme
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalFerroTheme.current
    val scope = rememberCoroutineScope()

    var servers by remember { mutableStateOf(RemoteConfigStore.loadAll(context)) }
    var activeServer by remember { mutableStateOf<RemoteServerConfig?>(null) }
    var remotePath by remember { mutableStateOf("/") }
    var remoteEntries by remember { mutableStateOf<List<RemoteFileEntry>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showServerDialog by remember { mutableStateOf(false) }
    var editingServer by remember { mutableStateOf<RemoteServerConfig?>(null) }
    var selectedBridgeInfo by remember { mutableStateOf<RemoteServerConfig?>(null) }
    var reloadCounter by remember { mutableIntStateOf(0) }

    val baseRoot = activeServer?.basePath?.ifBlank { "/" } ?: "/"

    BackHandler {
        when {
            showServerDialog -> {
                showServerDialog = false
                editingServer = null
            }
            selectedBridgeInfo != null -> selectedBridgeInfo = null
            activeServer != null && remotePath != baseRoot && remotePath != "/" -> {
                remotePath = parentRemotePath(remotePath, baseRoot)
            }
            activeServer != null -> {
                activeServer = null
                remoteEntries = emptyList()
                errorMessage = null
            }
            else -> onBack()
        }
    }

    val uploadPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val srv = activeServer ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            scope.launch {
                val fileName = resolveDisplayName(context, uri)
                val destPath = if (remotePath.endsWith("/")) "$remotePath$fileName" else "$remotePath/$fileName"
                val stream = context.contentResolver.openInputStream(uri)
                if (stream == null) {
                    Toast.makeText(context, "Cannot read selected file", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val res = when (srv.protocol) {
                    RemoteProtocol.SFTP -> SftpClient.uploadStream(srv, destPath, stream)
                    RemoteProtocol.WEBDAV -> WebDavClient.uploadStream(srv, destPath, stream)
                    else -> Result.failure(IllegalStateException("Bridge configured; use native endpoint sync"))
                }
                res.onSuccess {
                    Toast.makeText(context, "Uploaded $fileName", Toast.LENGTH_SHORT).show()
                    // Refresh
                    isLoading = true
                    val listRes = when (srv.protocol) {
                        RemoteProtocol.SFTP -> SftpClient.listDirectory(srv, remotePath)
                        RemoteProtocol.WEBDAV -> WebDavClient.listDirectory(srv, remotePath)
                        else -> Result.success(emptyList())
                    }
                    isLoading = false
                    listRes.onSuccess { remoteEntries = it }
                }.onFailure {
                    Toast.makeText(context, "Upload failed: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    LaunchedEffect(activeServer, remotePath, reloadCounter) {
        val srv = activeServer ?: return@LaunchedEffect
        isLoading = true
        errorMessage = null
        val res = when (srv.protocol) {
            RemoteProtocol.SFTP -> SftpClient.listDirectory(srv, remotePath)
            RemoteProtocol.WEBDAV -> WebDavClient.listDirectory(srv, remotePath)
            else -> Result.success(emptyList())
        }
        isLoading = false
        res.onSuccess { remoteEntries = it }
            .onFailure { errorMessage = it.localizedMessage ?: "Connection failed" }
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
                    title = {
                        Text(
                            text = activeServer?.name ?: "Remote & Cloud Storage",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            if (activeServer != null && remotePath != baseRoot && remotePath != "/") {
                                remotePath = parentRemotePath(remotePath, baseRoot)
                            } else if (activeServer != null) {
                                activeServer = null
                                remoteEntries = emptyList()
                                errorMessage = null
                            } else {
                                onBack()
                            }
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        if (activeServer != null && (activeServer?.protocol == RemoteProtocol.SFTP || activeServer?.protocol == RemoteProtocol.WEBDAV)) {
                            IconButton(onClick = { uploadPicker.launch(arrayOf("*/*")) }) {
                                Icon(Icons.Default.Upload, contentDescription = "Upload file")
                            }
                        } else {
                            IconButton(onClick = {
                                editingServer = null
                                showServerDialog = true
                            }) {
                                Icon(Icons.Default.Add, contentDescription = "Add Remote Server")
                            }
                        }
                    }
                )
            }
        ) { padding ->
            if (activeServer == null) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        FerroGlassCard(
                            selected = true,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Security,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "Local Rust Core remains 100% offline. Internet is only used when you connect to an SFTP, WebDAV, or Cloud server. Credentials are encrypted via Android Keystore.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    if (servers.isEmpty()) {
                        item {
                            FerroGlassCard(
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Cloud,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(40.dp)
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        text = "No Remote Connections",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "Connect SFTP, WebDAV / Nextcloud, Google Drive, OneDrive, Dropbox, or S3.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.height(14.dp))
                                    Button(
                                        onClick = {
                                            editingServer = null
                                            showServerDialog = true
                                        },
                                        shape = RoundedCornerShape(50),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        )
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = null)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Add Connection")
                                    }
                                }
                            }
                        }
                    } else {
                        items(servers, key = { it.id }) { srv ->
                            FerroGlassCard(
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable {
                                        if (srv.protocol == RemoteProtocol.SFTP || srv.protocol == RemoteProtocol.WEBDAV) {
                                            remotePath = srv.basePath.ifBlank { "/" }
                                            activeServer = srv
                                        } else {
                                            selectedBridgeInfo = srv
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Cloud,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = srv.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "${srv.protocol.label} • ${srv.hostOrEndpoint}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            editingServer = srv
                                            showServerDialog = true
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Edit,
                                            contentDescription = "Edit",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            val updated = servers.filterNot { it.id == srv.id }
                                            servers = updated
                                            RemoteConfigStore.saveAll(context, updated)
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Remove",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                val srv = activeServer!!
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                ) {
                    Text(
                        text = "${srv.protocol.label} • $remotePath",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                    when {
                        isLoading -> {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                        errorMessage != null -> {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                FerroGlassCard(
                                    shape = RoundedCornerShape(20.dp),
                                    modifier = Modifier.padding(24.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(18.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Text(
                                            text = "Connection Error",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = errorMessage.orEmpty(),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    editingServer = srv
                                                    showServerDialog = true
                                                },
                                                shape = RoundedCornerShape(50),
                                                colors = ButtonDefaults.outlinedButtonColors(
                                                    contentColor = MaterialTheme.colorScheme.onSurface
                                                ),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Edit,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text("Edit Settings", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            Button(
                                                onClick = { reloadCounter++ },
                                                shape = RoundedCornerShape(50),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = MaterialTheme.colorScheme.primary,
                                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                                ),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Refresh,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text("Retry", maxLines = 1)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(remoteEntries, key = { it.path }) { item ->
                                    FerroGlassCard(
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable {
                                                if (item.isDirectory) {
                                                    remotePath = item.path
                                                }
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = if (item.isDirectory) Icons.Default.Folder else Icons.AutoMirrored.Filled.InsertDriveFile,
                                                contentDescription = null,
                                                tint = if (item.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Spacer(Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = item.name,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (!item.isDirectory) {
                                                    Text(
                                                        text = formatBytes(item.sizeBytes),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                            if (!item.isDirectory) {
                                                IconButton(
                                                    onClick = {
                                                        val dlDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                                                        val dest = File(dlDir, item.name)
                                                        scope.launch {
                                                            val dlRes = when (srv.protocol) {
                                                                RemoteProtocol.SFTP -> SftpClient.downloadFile(srv, item.path, dest)
                                                                RemoteProtocol.WEBDAV -> WebDavClient.downloadFile(srv, item.path, dest)
                                                                else -> Result.failure(IllegalStateException("Unsupported"))
                                                            }
                                                            dlRes.onSuccess {
                                                                Toast.makeText(context, "Downloaded to Downloads/${it.name}", Toast.LENGTH_SHORT).show()
                                                            }.onFailure {
                                                                Toast.makeText(context, "Download failed: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
                                                            }
                                                        }
                                                    }
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Download,
                                                        contentDescription = "Download",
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
        }
    }

    if (showServerDialog) {
        RemoteServerDialog(
            editing = editingServer,
            onDismiss = {
                showServerDialog = false
                editingServer = null
            },
            onSave = { cfg ->
                val updated = if (editingServer != null) {
                    servers.map { if (it.id == cfg.id) cfg else it }
                } else {
                    servers + cfg
                }
                servers = updated
                RemoteConfigStore.saveAll(context, updated)
                if (activeServer?.id == cfg.id) {
                    activeServer = cfg
                    remotePath = cfg.basePath.ifBlank { "/" }
                    reloadCounter++
                }
                showServerDialog = false
                editingServer = null
            }
        )
    }

    val bridgeSrv = selectedBridgeInfo
    if (bridgeSrv != null) {
        AlertDialog(
            onDismissRequest = { selectedBridgeInfo = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text(bridgeSrv.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Protocol: ${bridgeSrv.protocol.label}",
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text("Endpoint / Bucket: ${bridgeSrv.hostOrEndpoint}")
                    if (bridgeSrv.username.isNotBlank()) {
                        Text("Account / Key ID: ${bridgeSrv.username}")
                    }
                    Text("Base Path: ${bridgeSrv.basePath}")
                    Text(
                        text = "Credentials are encrypted at rest via Android Keystore (AES/GCM/NoPadding).",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            },
            confirmButton = {
                if (bridgeSrv.hostOrEndpoint.startsWith("http://") || bridgeSrv.hostOrEndpoint.startsWith("https://")) {
                    Button(
                        onClick = {
                            selectedBridgeInfo = null
                            remotePath = bridgeSrv.basePath.ifBlank { "/" }
                            activeServer = bridgeSrv.copy(protocol = RemoteProtocol.WEBDAV)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text("Open WebDAV Bridge")
                    }
                } else {
                    TextButton(onClick = { selectedBridgeInfo = null }) {
                        Text("OK")
                    }
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = {
                        val srvToEdit = bridgeSrv
                        selectedBridgeInfo = null
                        editingServer = srvToEdit
                        showServerDialog = true
                    }) {
                        Text("Edit")
                    }
                    if (bridgeSrv.hostOrEndpoint.startsWith("http://") || bridgeSrv.hostOrEndpoint.startsWith("https://")) {
                        TextButton(onClick = { selectedBridgeInfo = null }) {
                            Text("Close")
                        }
                    }
                }
            }
        )
    }
}

@Composable
private fun RemoteServerDialog(
    editing: RemoteServerConfig?,
    onDismiss: () -> Unit,
    onSave: (RemoteServerConfig) -> Unit
) {
    val tokens = LocalFerroTheme.current
    var protocol by remember(editing?.id) { mutableStateOf(editing?.protocol ?: RemoteProtocol.SFTP) }
    var name by remember(editing?.id) { mutableStateOf(editing?.name.orEmpty()) }
    var host by remember(editing?.id) { mutableStateOf(editing?.hostOrEndpoint.orEmpty()) }
    var port by remember(editing?.id) { mutableStateOf((editing?.port ?: 22).toString()) }
    var username by remember(editing?.id) { mutableStateOf(editing?.username.orEmpty()) }
    var secret by remember(editing?.id) { mutableStateOf(editing?.secret.orEmpty()) }
    var basePath by remember(editing?.id) { mutableStateOf(editing?.basePath ?: "/") }
    var showSecret by remember(editing?.id) { mutableStateOf(false) }

    val uriKeyboard = KeyboardOptions(
        keyboardType = KeyboardType.Uri,
        autoCorrectEnabled = false,
        capitalization = KeyboardCapitalization.None
    )
    val noAutoCorrectText = KeyboardOptions(
        keyboardType = KeyboardType.Text,
        autoCorrectEnabled = false,
        capitalization = KeyboardCapitalization.None
    )

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = MaterialTheme.colorScheme.onSurface,
        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
        focusedLabelColor = MaterialTheme.colorScheme.primary,
        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        focusedBorderColor = MaterialTheme.colorScheme.primary,
        unfocusedBorderColor = MaterialTheme.colorScheme.outline,
        cursorColor = MaterialTheme.colorScheme.primary
    )

    val cleanHost = host.trim()
    val hasHostSpaces = cleanHost.any { it.isWhitespace() }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text(if (editing != null) "Edit Remote / Cloud" else "Add Remote / Cloud") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(RemoteProtocol.entries) { proto ->
                        val isSelected = protocol == proto
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                protocol = proto
                                if (editing == null) {
                                    port = when (proto) {
                                        RemoteProtocol.SFTP -> "22"
                                        RemoteProtocol.WEBDAV -> "443"
                                        else -> "443"
                                    }
                                }
                            },
                            label = { Text(proto.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = tokens.cardSurface,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            )
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Display Name") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = host,
                    onValueChange = { raw ->
                        if (protocol == RemoteProtocol.SFTP) {
                            val parsed = parseSftpInput(raw)
                            host = parsed.host
                            parsed.port?.let { port = it }
                            parsed.username?.let { if (username.isBlank()) username = it }
                            parsed.basePath?.let { if (basePath == "/") basePath = it }
                        } else if (protocol == RemoteProtocol.WEBDAV) {
                            host = raw.filterNot { it.isWhitespace() }
                        } else {
                            host = raw
                        }
                    },
                    label = {
                        Text(
                            when (protocol) {
                                RemoteProtocol.SFTP -> "Host / IP (no spaces)"
                                RemoteProtocol.WEBDAV -> "WebDAV URL (https://...)"
                                else -> "Endpoint / Bucket / Account"
                            }
                        )
                    },
                    isError = hasHostSpaces,
                    supportingText = if (hasHostSpaces) {
                        { Text("Host cannot contain spaces", color = MaterialTheme.colorScheme.error) }
                    } else null,
                    keyboardOptions = uriKeyboard,
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it.filter { c -> c.isDigit() } },
                        label = { Text("Port") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.weight(0.35f)
                    )
                    OutlinedTextField(
                        value = basePath,
                        onValueChange = { basePath = it },
                        label = { Text("Base Path") },
                        keyboardOptions = uriKeyboard,
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.weight(0.65f)
                    )
                }
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it.filterNot { ch -> ch == '\n' || ch == '\r' } },
                    label = { Text("Username / Key ID") },
                    keyboardOptions = noAutoCorrectText,
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = {
                        Text(
                            if (protocol == RemoteProtocol.SFTP) "Password / SSH Private Key"
                            else "Password / OAuth Token"
                        )
                    },
                    visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showSecret = !showSecret }) {
                            Icon(
                                imageVector = if (showSecret) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showSecret) "Hide secret" else "Show secret",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        capitalization = KeyboardCapitalization.None
                    ),
                    maxLines = 3,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val normalizedHost = if (protocol == RemoteProtocol.SFTP) {
                        parseSftpInput(host).host
                    } else {
                        host.trim()
                    }
                    val defaultPort = if (protocol == RemoteProtocol.SFTP) 22 else 443
                    val cfg = RemoteServerConfig(
                        id = editing?.id ?: UUID.randomUUID().toString(),
                        name = name.trim().ifBlank { protocol.label },
                        protocol = protocol,
                        hostOrEndpoint = normalizedHost,
                        port = port.toIntOrNull() ?: defaultPort,
                        username = username.trim(),
                        secret = secret,
                        basePath = basePath.trim().ifBlank { "/" }
                    )
                    onSave(cfg)
                },
                enabled = cleanHost.isNotEmpty() && !hasHostSpaces,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text(if (editing != null) "Update" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

private data class ParsedSftpInput(
    val host: String,
    val port: String? = null,
    val username: String? = null,
    val basePath: String? = null
)

private fun parseSftpInput(raw: String): ParsedSftpInput {
    var text = raw.filterNot { it.isWhitespace() }
    var extractedUser: String? = null
    var extractedPort: String? = null
    var extractedPath: String? = null

    val hasScheme = text.startsWith("sftp://", ignoreCase = true) || text.startsWith("ssh://", ignoreCase = true)
    if (text.startsWith("sftp://", ignoreCase = true)) {
        text = text.substring(7)
    } else if (text.startsWith("ssh://", ignoreCase = true)) {
        text = text.substring(6)
    }

    val slashIdx = text.indexOf('/')
    if (slashIdx >= 0) {
        val pathPart = text.substring(slashIdx)
        if (pathPart.length > 1) extractedPath = pathPart
        text = text.substring(0, slashIdx)
    }

    val atIdx = text.lastIndexOf('@')
    if (atIdx > 0) {
        extractedUser = text.substring(0, atIdx).takeIf { it.isNotEmpty() }
        text = text.substring(atIdx + 1)
    }

    if (!text.startsWith("[") && text.count { it == ':' } == 1) {
        val colonIdx = text.indexOf(':')
        val hostPart = text.substring(0, colonIdx)
        val portDigits = text.substring(colonIdx + 1).filter { it.isDigit() }
        if (portDigits.isNotEmpty() || hasScheme) {
            text = hostPart
            if (portDigits.isNotEmpty()) extractedPort = portDigits
        }
    }

    return ParsedSftpInput(
        host = text,
        port = extractedPort,
        username = extractedUser,
        basePath = extractedPath
    )
}

private fun parentRemotePath(path: String, fallbackRoot: String): String {
    val trimmed = path.trimEnd('/')
    if (trimmed.isEmpty() || trimmed == "/") return "/"
    val idx = trimmed.lastIndexOf('/')
    return if (idx <= 0) fallbackRoot.ifBlank { "/" } else trimmed.substring(0, idx)
}

private fun resolveDisplayName(context: android.content.Context, uri: Uri): String {
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = c.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
    }
    return uri.lastPathSegment
        ?.substringAfterLast('/')
        ?.substringAfterLast(':')
        ?.takeIf { it.isNotBlank() }
        ?: "upload_${System.currentTimeMillis()}"
}

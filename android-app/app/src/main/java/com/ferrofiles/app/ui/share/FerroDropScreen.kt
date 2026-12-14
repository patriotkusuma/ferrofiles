package com.ferrofiles.app.ui.share

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LaptopMac
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PhoneIphone
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ferrofiles.app.service.FerroDropService
import com.ferrofiles.app.service.FerroDropState
import com.ferrofiles.app.share.FerroDropPeer
import com.ferrofiles.app.share.ReceivedDropFile
import com.ferrofiles.app.share.SharedDropItem
import com.ferrofiles.app.ui.components.FerroGlassCard
import com.ferrofiles.app.ui.components.formatBytes
import com.ferrofiles.app.ui.components.materialIconForName
import com.ferrofiles.app.ui.theme.EmeraldAccent
import com.ferrofiles.app.ui.theme.FerroBackground
import com.ferrofiles.app.ui.theme.LocalFerroTheme
import com.ferrofiles.app.ui.theme.RoseAccent
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FerroDropScreen(
    onBack: () -> Unit,
    onPickMoreFiles: () -> Unit = {},
    onOpenReceivedFolder: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val tokens = LocalFerroTheme.current
    val state by FerroDropService.state.collectAsStateWithLifecycle()

    BackHandler {
        if (state.pendingPinPeer != null) {
            FerroDropService.dismissPinPrompt()
        } else {
            onBack()
        }
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedUrl by remember(state.url) { mutableStateOf(state.url) }

    LaunchedEffect(Unit) {
        FerroDropService.refreshReceivedFiles(context)
    }

    LaunchedEffect(state.peerSendStatus) {
        val status = state.peerSendStatus ?: return@LaunchedEffect
        Toast.makeText(context, status, Toast.LENGTH_SHORT).show()
        FerroDropService.clearPeerSendStatus()
    }

    DisposableEffect(Unit) {
        onDispose {
            FerroDropService.stopPeerDiscovery()
        }
    }

    val activeUrl = selectedUrl.ifBlank { state.url }
    val allUrls = remember(state.url, state.alternateUrls) {
        (listOf(state.url) + state.alternateUrls).filter { it.isNotBlank() }.distinct()
    }
    val qrPayload = remember(activeUrl, state.pinEnabled, state.pinCode) {
        if (activeUrl.isBlank()) {
            ""
        } else if (state.pinEnabled && state.pinCode.isNotBlank()) {
            "$activeUrl/?pin=${state.pinCode}"
        } else {
            activeUrl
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
                        navigationIconContentColor = MaterialTheme.colorScheme.onBackground
                    ),
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali")
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = "FerroDrop • Cross-Platform Share",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = tokens.pillFieldSurface,
                                border = BorderStroke(1.dp, tokens.cardBorder),
                                modifier = Modifier.padding(top = 3.dp)
                            ) {
                                Text(
                                    text = "Android • iOS • Windows • Mac • Offline LAN",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                )
            }
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    ServerControlAndQrCard(
                        state = state,
                        activeUrl = activeUrl,
                        allUrls = allUrls,
                        qrPayload = qrPayload,
                        onSelectUrl = { selectedUrl = it },
                        onToggleServer = {
                            if (state.isRunning) {
                                FerroDropService.stop(context)
                            } else {
                                FerroDropService.start(context)
                            }
                        },
                        onCopyUrl = { urlToCopy ->
                            clipboard.setText(AnnotatedString(urlToCopy))
                            Toast.makeText(context, "URL disalin: $urlToCopy", Toast.LENGTH_SHORT).show()
                        },
                        onTogglePin = { enabled -> FerroDropService.togglePin(enabled) },
                        onRegeneratePin = { FerroDropService.regeneratePin() }
                    )
                }

                if (!state.lastError.isNullOrBlank()) {
                    item {
                        FerroGlassCard(shape = RoundedCornerShape(16.dp)) {
                            Text(
                                text = state.lastError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = RoseAccent,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                }

                item {
                    TransferCountersRow(state = state)
                }

                item {
                    NearbyPeersRadarCard(
                        state = state,
                        onToggleScan = {
                            if (state.isDiscoveringPeers) {
                                FerroDropService.stopPeerDiscovery()
                            } else {
                                FerroDropService.startPeerDiscovery(context)
                            }
                        },
                        onSendToPeer = { peer ->
                            FerroDropService.sendQueueToPeer(peer)
                        }
                    )
                }

                item {
                    DropSectionTabs(
                        selectedTab = selectedTab,
                        sharedCount = state.sharedFiles.size,
                        receivedCount = state.receivedFiles.size,
                        onSelectTab = { selectedTab = it }
                    )
                }

                if (selectedTab == 0) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = onPickMoreFiles,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Tambah File")
                            }
                            if (state.sharedFiles.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = { FerroDropService.clearQueue() },
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, tokens.cardBorder)
                                ) {
                                    Icon(
                                        Icons.Default.DeleteSweep,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Kosongkan")
                                }
                            }
                        }
                    }

                    if (state.sharedFiles.isEmpty()) {
                        item {
                            FerroGlassCard(shape = RoundedCornerShape(18.dp)) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = "Belum ada file dalam antrean kirim",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "Ketuk + Tambah File untuk membagikan foto, video, atau dokumen ke iPhone, iPad, Mac, atau Windows.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    } else {
                        items(state.sharedFiles, key = { it.id }) { item ->
                            SharedDropFileRow(
                                item = item,
                                onRemove = { FerroDropService.removeFile(item.id) }
                            )
                        }
                    }
                } else {
                    item {
                        val dropFolder = state.dropDirectoryPath.ifBlank {
                            FerroDropService.resolveDropDirectory(context).absolutePath
                        }
                        FerroGlassCard(shape = RoundedCornerShape(16.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Folder Penyimpanan",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = dropFolder,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Button(
                                    onClick = { onOpenReceivedFolder(dropFolder) },
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Icon(
                                        Icons.Default.FolderOpen,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Buka Folder Terima", fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    if (state.receivedFiles.isEmpty()) {
                        item {
                            FerroGlassCard(shape = RoundedCornerShape(18.dp)) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = "Belum ada file diterima",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "Buka tautan di Safari iPhone atau browser PC untuk mengirim file masuk langsung ke Downloads/FerroFiles Drop.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    } else {
                        items(state.receivedFiles, key = { it.path }) { received ->
                            ReceivedDropFileRow(
                                file = received,
                                onOpenFolder = {
                                    val dir = state.dropDirectoryPath.ifBlank {
                                        FerroDropService.resolveDropDirectory(context).absolutePath
                                    }
                                    onOpenReceivedFolder(dir)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    val pinPeer = state.pendingPinPeer
    if (pinPeer != null) {
        PeerPinPromptDialog(
            peer = pinPeer,
            onDismiss = { FerroDropService.dismissPinPrompt() },
            onConfirm = { enteredPin ->
                FerroDropService.sendQueueToPeer(pinPeer, enteredPin)
            }
        )
    }
}

@Composable
private fun NearbyPeersRadarCard(
    state: FerroDropState,
    onToggleScan: () -> Unit,
    onSendToPeer: (FerroDropPeer) -> Unit
) {
    val tokens = LocalFerroTheme.current
    FerroGlassCard(shape = RoundedCornerShape(20.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Perangkat Terdekat (FerroDrop Radar)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (state.isDiscoveringPeers) {
                            "Memindai mDNS _ferrodrop._tcp di jaringan lokal..."
                        } else {
                            "Kirim langsung ke perangkat Android / iOS terdekat"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = onToggleScan,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        1.dp,
                        if (state.isDiscoveringPeers) RoseAccent.copy(alpha = 0.6f) else tokens.cardBorder
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = if (state.isDiscoveringPeers) Icons.Default.Stop else Icons.Default.Search,
                        contentDescription = null,
                        tint = if (state.isDiscoveringPeers) RoseAccent else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (state.isDiscoveringPeers) "Stop" else "Scan",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (state.isDiscoveringPeers) RoseAccent else MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (state.isSendingToPeer) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(50)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = tokens.cardBorder
                    )
                    state.sendProgressText?.let { text ->
                        Text(
                            text = text,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (state.nearbyPeers.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = tokens.pillFieldSurface,
                    border = BorderStroke(1.dp, tokens.cardBorder)
                ) {
                    Text(
                        text = if (state.isDiscoveringPeers) {
                            "Menunggu perangkat lain mengaktifkan FerroDrop di Wi-Fi / Hotspot yang sama..."
                        } else {
                            "Ketuk Scan untuk menemukan perangkat FerroDrop terdekat."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp)
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.nearbyPeers.forEach { peer ->
                        val peerIcon = when (peer.platform.lowercase(Locale.US)) {
                            "ios" -> Icons.Default.PhoneIphone
                            "mac" -> Icons.Default.LaptopMac
                            else -> Icons.Default.PhoneAndroid
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = tokens.pillFieldSurface,
                            border = BorderStroke(1.dp, tokens.cardBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = peerIcon,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = peer.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f)
                                        ) {
                                            Text(
                                                text = peer.platform.uppercase(Locale.US),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.secondary,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = "${peer.host}:${peer.port}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Button(
                                    onClick = { onSendToPeer(peer) },
                                    enabled = state.sharedFiles.isNotEmpty() && !state.isSendingToPeer,
                                    shape = RoundedCornerShape(11.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Send,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = "Kirim Antrean (${state.sharedFiles.size})",
                                        fontSize = 11.sp,
                                        maxLines = 1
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

@Composable
private fun PeerPinPromptDialog(
    peer: FerroDropPeer,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val tokens = LocalFerroTheme.current
    var pinInput by remember(peer.serviceName) { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.dialogSurface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        icon = {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("Masukkan PIN • ${peer.displayName}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Perangkat tujuan dilindungi kunci PIN 4 digit. Masukkan PIN yang tampil di layar ${peer.displayName}.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(4)
                        pinInput = digits
                    },
                    label = { Text("PIN 4-Digit") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = tokens.cardBorder
                    )
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(pinInput) },
                enabled = pinInput.length == 4
            ) {
                Text("Kirim")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal")
            }
        }
    )
}

@Composable
private fun ServerControlAndQrCard(
    state: FerroDropState,
    activeUrl: String,
    allUrls: List<String>,
    qrPayload: String,
    onSelectUrl: (String) -> Unit,
    onToggleServer: () -> Unit,
    onCopyUrl: (String) -> Unit,
    onTogglePin: (Boolean) -> Unit,
    onRegeneratePin: () -> Unit
) {
    val tokens = LocalFerroTheme.current

    FerroGlassCard(shape = RoundedCornerShape(22.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (state.isRunning) EmeraldAccent.copy(alpha = 0.16f)
                                else MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.WifiTethering,
                            contentDescription = null,
                            tint = if (state.isRunning) EmeraldAccent else MaterialTheme.colorScheme.primary
                        )
                    }
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (state.isRunning) EmeraldAccent
                                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                    )
                            )
                            Text(
                                text = if (state.isRunning) "Wi-Fi Drop Aktif" else "Server Nonaktif",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = if (state.isRunning) {
                                "mDNS _ferrodrop._tcp • Port ${state.port}"
                            } else {
                                "Siap berbagi offline di Wi-Fi atau Hotspot"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Button(
                    onClick = onToggleServer,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.isRunning) RoseAccent else MaterialTheme.colorScheme.primary,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PowerSettingsNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (state.isRunning) "Matikan Server" else "Aktifkan Wi-Fi Drop",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                }
            }

            if (state.isRunning && activeUrl.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = tokens.pillFieldSurface,
                    border = BorderStroke(1.dp, tokens.cardBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Buka di Safari iPhone / Browser PC",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = activeUrl,
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = { onCopyUrl(activeUrl) },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, tokens.cardBorder),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription = "Salin URL",
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text("Salin", fontSize = 12.sp)
                        }
                    }
                }

                if (allUrls.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        allUrls.forEach { candidate ->
                            FilterChip(
                                selected = candidate == activeUrl,
                                onClick = { onSelectUrl(candidate) },
                                label = {
                                    Text(
                                        text = candidate.removePrefix("http://"),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                    selectedLabelColor = MaterialTheme.colorScheme.primary
                                )
                            )
                        }
                    }
                }

                if (qrPayload.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, tokens.cardBorder)
                        ) {
                            QrCodeCanvas(
                                payload = qrPayload,
                                modifier = Modifier
                                    .padding(10.dp)
                                    .size(144.dp)
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Pindai QR dengan Kamera iPhone",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (state.pinEnabled) {
                                    "QR sudah menyertakan PIN otomatis untuk akses cepat tanpa mengetik ulang."
                                } else {
                                    "Langsung terbuka di Safari / browser tanpa kabel atau aplikasi tambahan."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // 4-Digit PIN Security Pill
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = tokens.pillFieldSurface,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (state.pinEnabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else tokens.cardBorder
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (state.pinEnabled) Icons.Default.Lock else Icons.Default.LockOpen,
                                contentDescription = null,
                                tint = if (state.pinEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Column {
                                Text(
                                    text = "Kunci PIN 4-Digit",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (state.pinEnabled) "Wajib PIN untuk akses & transfer" else "Akses LAN langsung tanpa PIN",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = state.pinEnabled,
                            onCheckedChange = onTogglePin
                        )
                    }

                    if (state.pinEnabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                            ) {
                                Text(
                                    text = "PIN: ${state.pinCode}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 3.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                )
                            }
                            OutlinedButton(
                                onClick = onRegeneratePin,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, tokens.cardBorder),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = "Acak PIN Baru",
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text("Acak PIN", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QrCodeCanvas(
    payload: String,
    modifier: Modifier = Modifier
) {
    val matrix: BitMatrix? = remember(payload) {
        runCatching {
            QRCodeWriter().encode(
                payload,
                BarcodeFormat.QR_CODE,
                0,
                0,
                mapOf(
                    EncodeHintType.MARGIN to 1,
                    EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M
                )
            )
        }.getOrNull()
    }

    Canvas(modifier = modifier) {
        drawRect(color = Color.White, size = size)
        val qr = matrix ?: return@Canvas
        val cols = qr.width
        val rows = qr.height
        if (cols <= 0 || rows <= 0) return@Canvas

        val cellW = size.width / cols.toFloat()
        val cellH = size.height / rows.toFloat()
        val darkColor = Color(0xFF0B0E17)

        for (y in 0 until rows) {
            for (x in 0 until cols) {
                if (qr.get(x, y)) {
                    drawRect(
                        color = darkColor,
                        topLeft = Offset(x * cellW, y * cellH),
                        size = Size(cellW + 0.6f, cellH + 0.6f)
                    )
                }
            }
        }
    }
}

@Composable
private fun TransferCountersRow(state: FerroDropState) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        CounterTile(
            label = "Dikirim",
            value = formatBytes(state.bytesSent),
            modifier = Modifier.weight(1f)
        )
        CounterTile(
            label = "Diterima",
            value = formatBytes(state.bytesReceived),
            modifier = Modifier.weight(1f)
        )
        CounterTile(
            label = "Koneksi Aktif",
            value = state.activeConnections.toString(),
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun CounterTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    FerroGlassCard(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DropSectionTabs(
    selectedTab: Int,
    sharedCount: Int,
    receivedCount: Int,
    onSelectTab: (Int) -> Unit
) {
    val tokens = LocalFerroTheme.current
    FerroGlassCard(shape = RoundedCornerShape(16.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            DropTabPill(
                title = "File Dibagikan ($sharedCount)",
                selected = selectedTab == 0,
                activeColor = MaterialTheme.colorScheme.primary,
                borderColor = tokens.cardBorderSelected,
                onClick = { onSelectTab(0) },
                modifier = Modifier.weight(1f)
            )
            DropTabPill(
                title = "File Diterima ($receivedCount)",
                selected = selectedTab == 1,
                activeColor = MaterialTheme.colorScheme.primary,
                borderColor = tokens.cardBorderSelected,
                onClick = { onSelectTab(1) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun DropTabPill(
    title: String,
    selected: Boolean,
    activeColor: Color,
    borderColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (selected) activeColor.copy(alpha = 0.22f) else Color.Transparent)
            .then(if (selected) Modifier.border(1.dp, borderColor, shape) else Modifier)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) activeColor else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SharedDropFileRow(
    item: SharedDropItem,
    onRemove: () -> Unit
) {
    val (icon, tint) = materialIconForName(item.name, isDirectory = false)
    FerroGlassCard(shape = RoundedCornerShape(16.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(tint.copy(alpha = 0.16f))
                    .border(1.dp, tint.copy(alpha = 0.28f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${formatBytes(item.sizeBytes)} • ${item.category}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onRemove) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Hapus dari antrean",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ReceivedDropFileRow(
    file: ReceivedDropFile,
    onOpenFolder: () -> Unit
) {
    val (icon, tint) = materialIconForName(file.name, isDirectory = false)
    val timeText = remember(file.receivedAtEpochMs) {
        if (file.receivedAtEpochMs > 0L) {
            SimpleDateFormat("HH:mm • dd MMM", Locale.getDefault()).format(Date(file.receivedAtEpochMs))
        } else {
            ""
        }
    }

    FerroGlassCard(shape = RoundedCornerShape(16.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenFolder)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(tint.copy(alpha = 0.16f))
                    .border(1.dp, tint.copy(alpha = 0.28f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append(formatBytes(file.sizeBytes))
                        if (timeText.isNotEmpty()) {
                            append(" • ")
                            append(timeText)
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onOpenFolder) {
                Icon(
                    imageVector = Icons.Default.FolderOpen,
                    contentDescription = "Buka Folder",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

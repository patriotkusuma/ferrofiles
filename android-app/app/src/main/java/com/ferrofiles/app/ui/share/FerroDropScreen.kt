package com.ferrofiles.app.ui.share

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LaptopMac
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PhoneIphone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Wifi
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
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
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.core.FerroCoreBridge.toFerroEntry
import com.ferrofiles.app.remote.RemoteConfigStore
import com.ferrofiles.app.remote.RemoteProtocol
import com.ferrofiles.app.remote.RemoteServerConfig
import com.ferrofiles.app.service.ConnectedClientUiState
import com.ferrofiles.app.service.ConnectedPeerUiState
import com.ferrofiles.app.service.FerroDropService
import com.ferrofiles.app.service.FerroDropState
import com.ferrofiles.app.service.NearbyBlePeer
import com.ferrofiles.app.share.BleProximityManager
import com.ferrofiles.app.share.CloudDropSummary
import com.ferrofiles.app.share.FerroDropCloudDrop
import com.ferrofiles.app.share.FerroDropPeer
import com.ferrofiles.app.share.FerroDropTunnelManager
import com.ferrofiles.app.share.OfflineHotspotManager
import com.ferrofiles.app.share.PeerRemoteFile
import com.ferrofiles.app.share.ReceivedDropFile
import com.ferrofiles.app.share.ResolvedTransportKind
import com.ferrofiles.app.share.SharedDropItem
import com.ferrofiles.app.share.SmartDropParseResult
import com.ferrofiles.app.share.decodeSmartDropQr
import com.ferrofiles.app.share.inferCategoryLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FerroDropScreen(
    onBack: () -> Unit,
    onPickMoreFiles: () -> Unit = {},
    onOpenReceivedFolder: (String) -> Unit = {},
    onPreviewLocalFile: (String, String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val tokens = LocalFerroTheme.current
    val state by FerroDropService.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        FerroDropService.ensureNearbyPresenceReady(context)
    }

    LaunchedEffect(
        state.smartConnectStep,
        state.outgoingPairStep,
        state.incomingPairRequest,
        state.connectedPeer?.isBusy
    ) {
        while (true) {
            delay(8_500L)
            if (state.smartConnectStep.isBlank() &&
                state.outgoingPairStep.isBlank() &&
                state.incomingPairRequest == null &&
                state.connectedClients.isEmpty() &&
                state.connectedPeer?.isBusy != true
            ) {
                FerroDropService.scanNearbyBleOnce(context)
            }
        }
    }

    val clientQuickPickLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            FerroDropService.sendPickedUrisToConnectedPeer(context, uris)
        }
    }

    val hostQuickPickLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            FerroDropService.sendPickedUrisAsHost(context, uris)
        }
    }

    var showQrScanner by remember { mutableStateOf(false) }
    var pendingScannedQrForBle by remember { mutableStateOf<String?>(null) }

    BackHandler {
        when {
            showQrScanner -> showQrScanner = false
            state.connectedPeer?.needsPinPrompt == true -> FerroDropService.dismissConnectedPeerPinPrompt()
            state.pendingPinPeer != null -> FerroDropService.dismissPinPrompt()
            else -> onBack()
        }
    }

    var selectedMode by remember {
        mutableIntStateOf(
            when {
                state.smartAutoEnabled ||
                    state.smartConnectStep.isNotBlank() ||
                    state.connectedPeer != null -> 0
                state.tunnelState == "ACTIVE" || state.tunnelState == "CONNECTING" -> 3
                state.isHotspotRunning -> 2
                else -> 0
            }
        )
    }
    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedUrl by remember(state.url) { mutableStateOf(state.url) }

    val smartSenderPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // Gracefully start Smart Auto even if user denies BT and only grants Wi-Fi/Location
        FerroDropService.startSmartAuto(context)
    }

    val smartScannerBleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val raw = pendingScannedQrForBle
        pendingScannedQrForBle = null
        if (!raw.isNullOrBlank()) {
            FerroDropService.connectFromScannedQr(context, raw)
        }
    }

    val hotspotPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = OfflineHotspotManager.hasHotspotPermission(context) ||
            (grants.isNotEmpty() && grants.values.all { it })
        if (granted) {
            FerroDropService.startOfflineHotspot(context)
        } else {
            Toast.makeText(
                context,
                "Izin diperlukan untuk menyalakan Hotspot Luring, atau gunakan Hotspot Portabel.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    val launchSmartAutoWithPermissions: () -> Unit = {
        val needed = (
            BleProximityManager.requiredSenderBlePermissions().toList() +
                OfflineHotspotManager.requiredHotspotPermissions().toList()
            ).distinct().filter { perm ->
            ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isNotEmpty()) {
            smartSenderPermissionLauncher.launch(needed.toTypedArray())
        } else {
            FerroDropService.startSmartAuto(context)
        }
    }

    val handleScannedQr: (String) -> Unit = { raw ->
        showQrScanner = false
        selectedMode = 0
        val parsed = decodeSmartDropQr(raw)
        val needsScannerBlePrompt = parsed is SmartDropParseResult.SmartPayload &&
            parsed.payload.bleActive &&
            !BleProximityManager.hasScannerBlePermissions(context)
        if (needsScannerBlePrompt) {
            pendingScannedQrForBle = raw
            smartScannerBleLauncher.launch(BleProximityManager.requiredScannerBlePermissions())
        } else {
            FerroDropService.connectFromScannedQr(context, raw)
        }
    }

    val savedSftpServers = remember(selectedMode) {
        RemoteConfigStore.loadAll(context).filter { it.protocol == RemoteProtocol.SFTP }
    }
    val cloudDropServers = remember(selectedMode) {
        FerroDropCloudDrop.loadSupportedServers(context)
    }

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
                                    text = "Smart Auto • LAN • Hotspot Luring • Internet",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { showQrScanner = true }) {
                            Icon(
                                imageVector = Icons.Default.QrCodeScanner,
                                contentDescription = "Scan QR Perangkat Lain",
                                tint = MaterialTheme.colorScheme.primary
                            )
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
                    TransferModeSelectorStrip(
                        selectedMode = selectedMode,
                        isSmartActive = state.smartAutoEnabled || state.connectedPeer != null,
                        isLanActive = state.isRunning,
                        isHotspotActive = state.isHotspotRunning,
                        isTunnelActive = state.tunnelState == "ACTIVE" || state.tunnelState == "CONNECTING",
                        onSelectMode = { selectedMode = it }
                    )
                }

                when (selectedMode) {
                    0 -> {
                        item {
                            SmartAutoModeSection(
                                state = state,
                                activeUrl = activeUrl,
                                browserQrPayload = if (state.tunnelState == "ACTIVE" && state.tunnelUrl.isNotBlank()) {
                                    state.tunnelUrl
                                } else {
                                    qrPayload
                                },
                                onToggleSmartAuto = {
                                    if (state.smartAutoEnabled) {
                                        FerroDropService.stopSmartAuto()
                                    } else {
                                        launchSmartAutoWithPermissions()
                                    }
                                },
                                onOpenQrScanner = { showQrScanner = true },
                                onTogglePrepareTunnel = { include ->
                                    FerroDropService.setSmartAutoIncludeTunnel(context, include)
                                },
                                onTogglePin = { enabled -> FerroDropService.togglePin(enabled) },
                                onRegeneratePin = { FerroDropService.regeneratePin() },
                                onCopyText = { label, text ->
                                    clipboard.setText(AnnotatedString(text))
                                    Toast.makeText(context, "$label disalin", Toast.LENGTH_SHORT).show()
                                },
                                onRefreshPeer = { FerroDropService.refreshConnectedPeerManifest() },
                                onDownloadSingle = { file ->
                                    FerroDropService.downloadSingleFromConnectedPeer(context, file)
                                },
                                onDownloadAll = { FerroDropService.downloadAllFromConnectedPeer(context) },
                                onSendQueueToConnectedPeer = {
                                    FerroDropService.sendQueueToConnectedPeer(context)
                                },
                                onPickAndSendFilesAsClient = {
                                    clientQuickPickLauncher.launch(arrayOf("*/*"))
                                },
                                onPickFromExplorerAsClient = onPickMoreFiles,
                                onPreviewRemote = { remoteFile ->
                                    FerroDropService.downloadRemoteFileForPreview(
                                        context = context,
                                        file = remoteFile,
                                        onReady = { localPath, mime ->
                                            onPreviewLocalFile(localPath, mime)
                                        }
                                    )
                                },
                                onDismissOffer = { offerSeq ->
                                    FerroDropService.dismissHostOfferBanner(offerSeq)
                                },
                                onOpenWifiSettings = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }.onFailure {
                                        Toast.makeText(
                                            context,
                                            "Tidak dapat membuka Pengaturan Wi-Fi",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                },
                                onRetryManualWifi = {
                                    FerroDropService.retryConnectedPeerAfterManualWifi(context)
                                },
                                onDisconnectPeer = { FerroDropService.disconnectConnectedPeer() }
                            )
                        }
                    }

                    1 -> {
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
                    }

                    2 -> {
                        item {
                            OfflineHotspotModeSection(
                                state = state,
                                activeUrl = activeUrl,
                                allUrls = allUrls,
                                onSelectUrl = { selectedUrl = it },
                                onRequestStartHotspot = {
                                    if (OfflineHotspotManager.hasHotspotPermission(context)) {
                                        FerroDropService.startOfflineHotspot(context)
                                    } else {
                                        hotspotPermissionLauncher.launch(
                                            OfflineHotspotManager.requiredHotspotPermissions()
                                        )
                                    }
                                },
                                onStopHotspot = { FerroDropService.stopOfflineHotspot() },
                                onCopyText = { label, text ->
                                    clipboard.setText(AnnotatedString(text))
                                    Toast.makeText(context, "$label disalin", Toast.LENGTH_SHORT).show()
                                },
                                onOpenHotspotSettings = {
                                    runCatching {
                                        context.startActivity(
                                            OfflineHotspotManager.openTetherOrWirelessSettingsIntent(context)
                                        )
                                    }.onFailure {
                                        Toast.makeText(
                                            context,
                                            "Tidak dapat membuka Pengaturan Hotspot",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                },
                                onOpenLocationSettings = {
                                    runCatching {
                                        context.startActivity(
                                            OfflineHotspotManager.openLocationSettingsIntent()
                                        )
                                    }.onFailure {
                                        Toast.makeText(
                                            context,
                                            "Tidak dapat membuka Pengaturan Lokasi",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                },
                                onSystemShare = {
                                    val entries = state.sharedFiles.mapNotNull { item ->
                                        val file = File(item.path)
                                        if (file.exists() && file.isFile) file.toFerroEntry() else null
                                    }
                                    if (entries.isEmpty()) {
                                        Toast.makeText(
                                            context,
                                            "Tambahkan file ke antrean terlebih dahulu",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        FerroCoreBridge.shareFiles(context, entries)
                                    }
                                },
                                onTogglePin = { enabled -> FerroDropService.togglePin(enabled) },
                                onRegeneratePin = { FerroDropService.regeneratePin() }
                            )
                        }
                    }

                    else -> {
                        item {
                            InternetModeSection(
                                state = state,
                                savedSftpServers = savedSftpServers,
                                cloudDropServers = cloudDropServers,
                                onStartPinggy = { token ->
                                    FerroDropService.startPinggyTunnel(context, token)
                                },
                                onStartCustomSsh = { cfg, remotePort ->
                                    FerroDropService.startCustomSshTunnel(context, cfg, remotePort)
                                },
                                onStopTunnel = { FerroDropService.stopTunnel() },
                                onRegeneratePin = { FerroDropService.regeneratePin() },
                                onUploadCloud = { cfg -> FerroDropService.uploadQueueToCloud(cfg) },
                                onCopyText = { label, text ->
                                    clipboard.setText(AnnotatedString(text))
                                    Toast.makeText(context, "$label disalin", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }
                    }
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

                if (state.connectedClients.isNotEmpty()) {
                    item {
                        ConnectedClientsHostCard(
                            clients = state.connectedClients,
                            sharedCount = state.sharedFiles.size,
                            peerSendStatus = state.peerSendStatus,
                            onPickAndSendFiles = { hostQuickPickLauncher.launch(arrayOf("*/*")) },
                            onPickFromExplorer = onPickMoreFiles,
                            onSendExistingQueue = { FerroDropService.sendExistingQueueAsHostOffer() },
                            onRequestClientFile = { clientId, remoteFile ->
                                FerroDropService.requestPullFromConnectedClient(clientId, remoteFile)
                            },
                            onDisconnectClient = { clientId ->
                                FerroDropService.disconnectClientFromHost(clientId)
                            }
                        )
                    }
                }

                if (selectedMode == 0 || selectedMode == 1) {
                    item {
                        NearbyPeersRadarCard(
                            state = state,
                            onToggleScan = {
                                if (state.isDiscoveringPeers) {
                                    FerroDropService.stopPeerDiscovery()
                                } else {
                                    FerroDropService.startPeerDiscovery(context)
                                    FerroDropService.scanNearbyBleOnce(context)
                                }
                            },
                            onScanBle = { FerroDropService.scanNearbyBleOnce(context) },
                            onPairLanPeer = { peer -> FerroDropService.initiatePairWithLanPeer(context, peer) },
                            onPairBlePeer = { blePeer -> FerroDropService.initiatePairWithBlePeer(context, blePeer) },
                            onCancelPair = { FerroDropService.cancelOutgoingPair() },
                            onSendToPeer = { peer -> FerroDropService.sendQueueToPeer(peer) }
                        )
                    }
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
                                onPreview = { onPreviewLocalFile(item.path, item.mimeType) },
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
                                onPreview = { onPreviewLocalFile(received.path, received.mimeType) },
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
        PinEntryDialog(
            dialogKey = pinPeer.serviceName,
            title = "Masukkan PIN • ${pinPeer.displayName}",
            subtitle = "Perangkat tujuan dilindungi kunci PIN 4 digit. Masukkan PIN yang tampil di layar ${pinPeer.displayName}.",
            confirmLabel = "Kirim",
            onDismiss = { FerroDropService.dismissPinPrompt() },
            onConfirm = { enteredPin ->
                FerroDropService.sendQueueToPeer(pinPeer, enteredPin)
            }
        )
    }

    val smartPeerNeedingPin = state.connectedPeer?.takeIf { it.needsPinPrompt }
    if (smartPeerNeedingPin != null) {
        PinEntryDialog(
            dialogKey = smartPeerNeedingPin.baseUrl.ifBlank { smartPeerNeedingPin.deviceName },
            title = "Masukkan PIN • ${smartPeerNeedingPin.deviceName}",
            subtitle = "Perangkat pengirim dilindungi PIN 4 digit. Masukkan PIN yang tampil di layar pengirim.",
            confirmLabel = "Hubungkan",
            errorText = smartPeerNeedingPin.errorMessage,
            onDismiss = { FerroDropService.dismissConnectedPeerPinPrompt() },
            onConfirm = { enteredPin ->
                FerroDropService.retryConnectedPeerWithPin(context, enteredPin)
            }
        )
    }

    if (showQrScanner) {
        SmartQrScannerSheet(
            onDismiss = { showQrScanner = false },
            onQrDetected = handleScannedQr
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectedClientsHostCard(
    clients: List<ConnectedClientUiState>,
    sharedCount: Int,
    peerSendStatus: String?,
    onPickAndSendFiles: () -> Unit,
    onPickFromExplorer: () -> Unit,
    onSendExistingQueue: () -> Unit,
    onRequestClientFile: (String, PeerRemoteFile) -> Unit,
    onDisconnectClient: (String) -> Unit
) {
    val tokens = LocalFerroTheme.current
    FerroGlassCard(shape = RoundedCornerShape(22.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            clients.forEachIndexed { idx, client ->
                if (idx > 0) Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(EmeraldAccent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.PhoneAndroid, contentDescription = null, tint = EmeraldAccent)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = client.deviceName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Terhubung (${client.transportLabel}) • Saling kirim siap",
                            style = MaterialTheme.typography.labelSmall,
                            color = EmeraldAccent
                        )
                    }
                    OutlinedButton(
                        onClick = { onDisconnectClient(client.clientId) },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, RoseAccent.copy(alpha = 0.55f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text("Putuskan", fontSize = 11.sp, color = RoseAccent)
                    }
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onPickAndSendFiles,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Pilih & Kirim File", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onPickFromExplorer,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, tokens.cardBorder),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Pilih di Explorer", fontSize = 12.sp)
                    }
                    if (sharedCount > 0) {
                        OutlinedButton(
                            onClick = onSendExistingQueue,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.55f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text("Kirim Antrean ($sharedCount)", fontSize = 12.sp, color = EmeraldAccent)
                        }
                    }
                }

                if (!peerSendStatus.isNullOrBlank()) {
                    Text(
                        text = peerSendStatus,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (client.sharedFiles.isNotEmpty()) {
                    Text(
                        text = "File yang dibagikan ${client.deviceName} (${client.sharedFiles.size}):",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        client.sharedFiles.forEach { remote ->
                            val (icon, tint) = materialIconForName(remote.name, isDirectory = false)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = tokens.pillFieldSurface,
                                border = BorderStroke(1.dp, tokens.cardBorder)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(tint.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = remote.name,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = formatBytes(remote.sizeBytes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Button(
                                        onClick = { onRequestClientFile(client.clientId, remote) },
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
                                    ) {
                                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Ambil", fontSize = 11.sp)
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

@Composable
private fun NearbyPeersRadarCard(
    state: FerroDropState,
    onToggleScan: () -> Unit,
    onScanBle: () -> Unit,
    onPairLanPeer: (FerroDropPeer) -> Unit,
    onPairBlePeer: (NearbyBlePeer) -> Unit,
    onCancelPair: () -> Unit,
    onSendToPeer: (FerroDropPeer) -> Unit
) {
    val tokens = LocalFerroTheme.current
    val totalFound = state.nearbyPeers.size + state.nearbyBlePeers.size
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
                        text = "Pengguna Sekitar ($totalFound)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (state.isDiscoveringPeers || state.isScanningBlePeers) {
                            "Mendeteksi otomatis perangkat di Wi-Fi LAN & Bluetooth sekitar..."
                        } else {
                            "Ketuk Hubungkan pada perangkat untuk konfirmasi dua arah"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = onScanBle,
                        enabled = !state.isScanningBlePeers,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, tokens.cardBorder),
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bluetooth,
                            contentDescription = "Scan BLE",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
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
            }

            if (state.outgoingPairStep.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = state.outgoingPairStep,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onCancelPair) {
                                Text("Batal", fontSize = 11.sp, color = RoseAccent)
                            }
                        }
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(50)),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = tokens.cardBorder
                        )
                    }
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

            if (totalFound == 0) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = tokens.pillFieldSurface,
                    border = BorderStroke(1.dp, tokens.cardBorder)
                ) {
                    Text(
                        text = if (state.isDiscoveringPeers || state.isScanningBlePeers) {
                            "Mencari pengguna FerroDrop terdekat di Wi-Fi & Bluetooth..."
                        } else {
                            "Buka FerroDrop di HP lain lalu ketuk Scan / Bluetooth untuk mendeteksi pengguna sekitar."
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
                                    .clickable(enabled = state.outgoingPairStep.isBlank()) {
                                        onPairLanPeer(peer)
                                    }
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
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = EmeraldAccent.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = "Wi-Fi LAN",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = EmeraldAccent,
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
                                    onClick = { onPairLanPeer(peer) },
                                    enabled = state.outgoingPairStep.isBlank(),
                                    shape = RoundedCornerShape(11.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text("Hubungkan", fontSize = 11.sp, maxLines = 1)
                                }
                                if (state.sharedFiles.isNotEmpty()) {
                                    OutlinedButton(
                                        onClick = { onSendToPeer(peer) },
                                        enabled = !state.isSendingToPeer,
                                        shape = RoundedCornerShape(11.dp),
                                        border = BorderStroke(1.dp, tokens.cardBorder),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.Send,
                                            contentDescription = "Kirim langsung",
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    state.nearbyBlePeers.forEach { blePeer ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = tokens.pillFieldSurface,
                            border = BorderStroke(1.dp, tokens.cardBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = state.outgoingPairStep.isBlank()) {
                                        onPairBlePeer(blePeer)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Bluetooth,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = blePeer.deviceName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f)
                                        ) {
                                            Text(
                                                text = "Bluetooth",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.secondary,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = "Sinyal ${blePeer.rssi} dBm • siap konfirmasi Hotspot/LAN",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Button(
                                    onClick = { onPairBlePeer(blePeer) },
                                    enabled = state.outgoingPairStep.isBlank(),
                                    shape = RoundedCornerShape(11.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text("Hubungkan", fontSize = 11.sp, maxLines = 1)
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
private fun PinEntryDialog(
    dialogKey: Any,
    title: String,
    subtitle: String,
    confirmLabel: String,
    errorText: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val tokens = LocalFerroTheme.current
    var pinInput by remember(dialogKey) { mutableStateOf("") }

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
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall
                )
                if (!errorText.isNullOrBlank()) {
                    Text(
                        text = errorText,
                        style = MaterialTheme.typography.labelSmall,
                        color = RoseAccent
                    )
                }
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
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SmartAutoModeSection(
    state: FerroDropState,
    activeUrl: String,
    browserQrPayload: String,
    onToggleSmartAuto: () -> Unit,
    onOpenQrScanner: () -> Unit,
    onTogglePrepareTunnel: (Boolean) -> Unit,
    onTogglePin: (Boolean) -> Unit,
    onRegeneratePin: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onRefreshPeer: () -> Unit,
    onDownloadSingle: (PeerRemoteFile) -> Unit,
    onDownloadAll: () -> Unit,
    onSendQueueToConnectedPeer: () -> Unit,
    onPickAndSendFilesAsClient: () -> Unit,
    onPickFromExplorerAsClient: () -> Unit,
    onPreviewRemote: (PeerRemoteFile) -> Unit,
    onDismissOffer: (Long) -> Unit,
    onOpenWifiSettings: () -> Unit,
    onRetryManualWifi: () -> Unit,
    onDisconnectPeer: () -> Unit
) {
    val tokens = LocalFerroTheme.current
    val tunnelBusy = state.tunnelState == "ACTIVE" || state.tunnelState == "CONNECTING"
    var qrViewMode by remember { mutableIntStateOf(0) } // 0 = Smart QR, 1 = Browser URL QR

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (state.smartAutoEnabled) EmeraldAccent.copy(alpha = 0.16f)
                                else MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = if (state.smartAutoEnabled) EmeraldAccent else MaterialTheme.colorScheme.primary
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Otomatis (Smart Auto Transfer)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (state.smartAutoEnabled) {
                                "1 QR pintar aktif • pilih Wi-Fi LAN, Hotspot, BLE, atau Tunnel otomatis"
                            } else {
                                "Kirim & terima lintas jaringan tanpa atur IP atau hotspot manual"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onToggleSmartAuto,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.smartAutoEnabled) RoseAccent else MaterialTheme.colorScheme.primary,
                            contentColor = if (state.smartAutoEnabled) Color.White else MaterialTheme.colorScheme.onPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 11.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = if (state.smartAutoEnabled) Icons.Default.Stop else Icons.Default.PowerSettingsNew,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (state.smartAutoEnabled) "Matikan Smart" else "Aktifkan Smart Share",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    OutlinedButton(
                        onClick = onOpenQrScanner,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 11.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.QrCodeScanner,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Scan QR Perangkat Lain",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Switcher toggle: prepareTunnel ("Siapkan Tunnel Jarak Jauh")
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = tokens.pillFieldSurface,
                    border = BorderStroke(1.dp, tokens.cardBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Public,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Column {
                                Text(
                                    text = "Siapkan Tunnel Jarak Jauh",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Buka jalur HTTPS publik otomatis saat online (PIN wajib aktif)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = state.smartAutoIncludeTunnel,
                            onCheckedChange = onTogglePrepareTunnel
                        )
                    }
                }

                if (state.smartAutoEnabled) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SmartPathwayChip(
                            label = "Wi-Fi LAN",
                            active = state.isRunning && state.url.isNotBlank()
                        )
                        SmartPathwayChip(
                            label = "BLE Radar",
                            active = state.smartBleActive
                        )
                        SmartPathwayChip(
                            label = "Hotspot AP",
                            active = state.isHotspotRunning
                        )
                        SmartPathwayChip(
                            label = if (state.tunnelState == "CONNECTING") "Internet Tunnel..." else "Internet Tunnel",
                            active = state.tunnelState == "ACTIVE",
                            connecting = state.tunnelState == "CONNECTING"
                        )
                    }

                    if (state.smartBleStatus.isNotBlank() && !state.smartBleActive) {
                        Text(
                            text = state.smartBleStatus,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (!state.hotspotError.isNullOrBlank()) {
                        Text(
                            text = state.hotspotError.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = RoseAccent
                        )
                    }

                    // Smart QR Switcher: Smart QR (App <-> App) vs Kamera / Browser
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = qrViewMode == 0,
                            onClick = { qrViewMode = 0 },
                            label = { Text("Smart QR (App ↔ App)", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            )
                        )
                        FilterChip(
                            selected = qrViewMode == 1,
                            onClick = { qrViewMode = 1 },
                            label = { Text("Kamera / Browser", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }

                    val shownQr = if (qrViewMode == 0) state.smartQrString else browserQrPayload
                    val shownLink = when {
                        qrViewMode == 0 -> state.smartQrString
                        state.tunnelState == "ACTIVE" && state.tunnelUrl.isNotBlank() -> state.tunnelUrl
                        else -> activeUrl
                    }

                    if (shownQr.isNotBlank()) {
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
                                    payload = shownQr,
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
                                    text = if (qrViewMode == 0) {
                                        "Pindai di Tab Smart Auto"
                                    } else {
                                        "Pindai via Kamera iPhone / PC"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (qrViewMode == 0) {
                                        "Membawa jalur LAN, BLE Radar, Hotspot Luring & Tunnel dalam satu kode."
                                    } else if (state.pinEnabled) {
                                        "Buka langsung di Safari/browser. Gunakan PIN ${state.pinCode} bila diminta."
                                    } else {
                                        "Langsung terbuka di Safari iPhone atau browser laptop tanpa instal aplikasi."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (shownLink.isNotBlank()) {
                                    OutlinedButton(
                                        onClick = {
                                            val label = if (qrViewMode == 0) "Smart QR" else "Link FerroDrop"
                                            onCopyText(label, shownLink)
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, tokens.cardBorder),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.ContentCopy,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            text = if (qrViewMode == 0) "Salin Kode" else "Salin Link",
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }
                    }

                    PinSecurityPill(
                        pinEnabled = state.pinEnabled,
                        pinCode = state.pinCode,
                        lockedByTunnel = tunnelBusy,
                        onTogglePin = onTogglePin,
                        onRegeneratePin = onRegeneratePin
                    )
                }
            }
        }

        if (state.smartConnectStep.isNotBlank() || state.connectedPeer != null) {
            ConnectedPeerCard(
                smartConnectStep = state.smartConnectStep,
                peer = state.connectedPeer,
                sharedCount = state.sharedFiles.size,
                onRefresh = onRefreshPeer,
                onDownloadSingle = onDownloadSingle,
                onDownloadAll = onDownloadAll,
                onSendQueue = onSendQueueToConnectedPeer,
                onPickAndSend = onPickAndSendFilesAsClient,
                onPickFromExplorer = onPickFromExplorerAsClient,
                onPreviewRemote = onPreviewRemote,
                onDismissOffer = onDismissOffer,
                onCopyText = onCopyText,
                onOpenWifiSettings = onOpenWifiSettings,
                onRetryManualWifi = onRetryManualWifi,
                onDisconnect = onDisconnectPeer
            )
        }
    }
}

@Composable
private fun SmartPathwayChip(
    label: String,
    active: Boolean,
    connecting: Boolean = false
) {
    val tokens = LocalFerroTheme.current
    val fg = when {
        active -> EmeraldAccent
        connecting -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val bg = when {
        active -> EmeraldAccent.copy(alpha = 0.14f)
        connecting -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        else -> tokens.pillFieldSurface
    }
    val border = when {
        active -> EmeraldAccent.copy(alpha = 0.45f)
        connecting -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        else -> tokens.cardBorder
    }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
        border = BorderStroke(1.dp, border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(fg.copy(alpha = if (active || connecting) 1f else 0.4f))
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (active || connecting) FontWeight.Bold else FontWeight.Medium,
                color = fg
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectedPeerCard(
    smartConnectStep: String,
    peer: ConnectedPeerUiState?,
    sharedCount: Int,
    onRefresh: () -> Unit,
    onDownloadSingle: (PeerRemoteFile) -> Unit,
    onDownloadAll: () -> Unit,
    onSendQueue: () -> Unit,
    onPickAndSend: () -> Unit,
    onPickFromExplorer: () -> Unit,
    onPreviewRemote: (PeerRemoteFile) -> Unit,
    onDismissOffer: (Long) -> Unit,
    onCopyText: (String, String) -> Unit,
    onOpenWifiSettings: () -> Unit,
    onRetryManualWifi: () -> Unit,
    onDisconnect: () -> Unit
) {
    val tokens = LocalFerroTheme.current
    FerroGlassCard(shape = RoundedCornerShape(22.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (smartConnectStep.isNotBlank() && peer == null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Menghubungkan Smart Auto...",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    OutlinedButton(
                        onClick = onDisconnect,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, RoseAccent.copy(alpha = 0.55f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text("Batal", fontSize = 12.sp, color = RoseAccent)
                    }
                }
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(50)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = tokens.cardBorder
                )
                Text(
                    text = smartConnectStep,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                return@Column
            }

            if (peer == null) return@Column

            val transportBadge = when (peer.transportKind) {
                ResolvedTransportKind.LAN -> "LAN Wi-Fi"
                ResolvedTransportKind.HOTSPOT_LURING -> "Hotspot Auto (0 Kuota)"
                ResolvedTransportKind.INTERNET_TUNNEL -> "Internet Tunnel"
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(EmeraldAccent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.PhoneAndroid,
                        contentDescription = null,
                        tint = EmeraldAccent
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = peer.deviceName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = EmeraldAccent.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = transportBadge,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = EmeraldAccent,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    if (peer.baseUrl.isNotBlank()) {
                        Text(
                            text = peer.baseUrl,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (peer.baseUrl.isNotBlank()) {
                    IconButton(onClick = onRefresh, enabled = !peer.isBusy) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Perbarui daftar file"
                        )
                    }
                }
                OutlinedButton(
                    onClick = onDisconnect,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, RoseAccent.copy(alpha = 0.55f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text("Putuskan", fontSize = 12.sp, color = RoseAccent)
                }
            }

            if (peer.isBusy) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(50)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = tokens.cardBorder
                    )
                    if (peer.progressText.isNotBlank()) {
                        Text(
                            text = peer.progressText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (!peer.statusMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = EmeraldAccent.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.40f))
                ) {
                    Text(
                        text = peer.statusMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = EmeraldAccent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp)
                    )
                }
            }

            if (!peer.errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = RoseAccent.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, RoseAccent.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = peer.errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = RoseAccent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp)
                    )
                }
            }

            val fallback = peer.manualWifiFallback
            if (fallback != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = tokens.pillFieldSurface,
                    border = BorderStroke(1.dp, tokens.cardBorder)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Sambung Wi-Fi Hotspot Secara Manual",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "SSID: ${fallback.ssid}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold
                                )
                                if (fallback.password.isNotEmpty()) {
                                    Text(
                                        text = "Password: ${fallback.password}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            if (fallback.password.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = { onCopyText("Password Wi-Fi", fallback.password) },
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, tokens.cardBorder),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Salin Sandi", fontSize = 11.sp)
                                }
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onOpenWifiSettings,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, tokens.cardBorder)
                            ) {
                                Icon(Icons.Default.Wifi, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Buka Pengaturan Wi-Fi", fontSize = 12.sp)
                            }
                            if (fallback.url.isNotBlank()) {
                                Button(
                                    onClick = onRetryManualWifi,
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("Sudah Tersambung, Lanjutkan", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            if (peer.baseUrl.isNotBlank()) {
                if (peer.incomingOfferCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = EmeraldAccent.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${peer.deviceName} mengirim ${peer.incomingOfferCount} file baru",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = EmeraldAccent
                                )
                                Text(
                                    text = "Ketuk Terima & Unduh atau pilih file di daftar bawah.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Button(
                                onClick = {
                                    onDismissOffer(peer.incomingOfferSeq)
                                    onDownloadAll()
                                },
                                enabled = !peer.isBusy && peer.files.isNotEmpty(),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text("Terima & Unduh", fontSize = 11.sp)
                            }
                            IconButton(
                                onClick = { onDismissOffer(peer.incomingOfferSeq) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Tutup", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onDownloadAll,
                        enabled = peer.files.isNotEmpty() && !peer.isBusy,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "Unduh Semua (${peer.files.size})",
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        onClick = onPickAndSend,
                        enabled = !peer.isBusy,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondary,
                            contentColor = MaterialTheme.colorScheme.onSecondary
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Pilih & Kirim", fontSize = 12.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onPickFromExplorer,
                        enabled = !peer.isBusy,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, tokens.cardBorder),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Dari Explorer", fontSize = 12.sp, maxLines = 1)
                    }
                    if (sharedCount > 0) {
                        OutlinedButton(
                            onClick = onSendQueue,
                            enabled = !peer.isBusy,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp)
                        ) {
                            Text(
                                text = "Kirim Antrean ($sharedCount)",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1
                            )
                        }
                    }
                }

                if (peer.files.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = tokens.pillFieldSurface,
                        border = BorderStroke(1.dp, tokens.cardBorder)
                    ) {
                        Text(
                            text = "Pengirim belum membagikan file di antrean. Ketuk 'Pilih & Kirim' untuk langsung mengirim balik ke ${peer.deviceName}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp)
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        peer.files.forEach { remoteFile ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = tokens.pillFieldSurface,
                                border = BorderStroke(1.dp, tokens.cardBorder)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !peer.isBusy) { onPreviewRemote(remoteFile) }
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    RemoteDropThumbnail(
                                        fileId = remoteFile.id,
                                        fileName = remoteFile.name,
                                        mimeType = remoteFile.mimeType,
                                        cacheKey = "${peer.baseUrl}:${remoteFile.id}:${peer.pinUsed}"
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = remoteFile.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${formatBytes(remoteFile.sizeBytes)} • Ketuk untuk preview",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = { onPreviewRemote(remoteFile) },
                                        enabled = !peer.isBusy,
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Visibility,
                                            contentDescription = "Preview",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Button(
                                        onClick = { onDownloadSingle(remoteFile) },
                                        enabled = !peer.isBusy,
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Download,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text("Unduh", fontSize = 11.sp)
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
    val tunnelBusy = state.tunnelState == "ACTIVE" || state.tunnelState == "CONNECTING"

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
                        contentColor = if (state.isRunning) Color.White else MaterialTheme.colorScheme.onPrimary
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

            PinSecurityPill(
                pinEnabled = state.pinEnabled,
                pinCode = state.pinCode,
                lockedByTunnel = tunnelBusy,
                onTogglePin = onTogglePin,
                onRegeneratePin = onRegeneratePin
            )
        }
    }
}

@Composable
private fun TransferModeSelectorStrip(
    selectedMode: Int,
    isSmartActive: Boolean,
    isLanActive: Boolean,
    isHotspotActive: Boolean,
    isTunnelActive: Boolean,
    onSelectMode: (Int) -> Unit
) {
    FerroGlassCard(shape = RoundedCornerShape(18.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ModeSelectorPill(
                label = "Otomatis (Smart)",
                icon = Icons.Default.AutoAwesome,
                selected = selectedMode == 0,
                hasActiveTransport = isSmartActive,
                onClick = { onSelectMode(0) }
            )
            ModeSelectorPill(
                label = "LAN / Wi-Fi",
                icon = Icons.Default.Wifi,
                selected = selectedMode == 1,
                hasActiveTransport = isLanActive && !isHotspotActive && !isTunnelActive,
                onClick = { onSelectMode(1) }
            )
            ModeSelectorPill(
                label = "Luring (Hotspot)",
                icon = Icons.Default.WifiTethering,
                selected = selectedMode == 2,
                hasActiveTransport = isHotspotActive,
                onClick = { onSelectMode(2) }
            )
            ModeSelectorPill(
                label = "Internet",
                icon = Icons.Default.Public,
                selected = selectedMode == 3,
                hasActiveTransport = isTunnelActive,
                onClick = { onSelectMode(3) }
            )
        }
    }
}

@Composable
private fun ModeSelectorPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    hasActiveTransport: Boolean,
    onClick: () -> Unit
) {
    val tokens = LocalFerroTheme.current
    val shape = RoundedCornerShape(13.dp)
    val bgColor = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
    } else {
        tokens.pillFieldSurface
    }
    val borderColor = if (selected) tokens.cardBorderSelected else tokens.cardBorder
    val fgColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        modifier = Modifier
            .clip(shape)
            .background(bgColor)
            .border(1.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fgColor,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = fgColor,
            maxLines = 1
        )
        if (hasActiveTransport) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(EmeraldAccent)
            )
        }
    }
}

@Composable
private fun PinSecurityPill(
    pinEnabled: Boolean,
    pinCode: String,
    lockedByTunnel: Boolean,
    onTogglePin: (Boolean) -> Unit,
    onRegeneratePin: () -> Unit
) {
    val tokens = LocalFerroTheme.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = tokens.pillFieldSurface,
        border = BorderStroke(
            width = 1.dp,
            color = if (pinEnabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else tokens.cardBorder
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (pinEnabled) Icons.Default.Lock else Icons.Default.LockOpen,
                        contentDescription = null,
                        tint = if (pinEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "Kunci PIN 4-Digit",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = when {
                                lockedByTunnel -> "Terkunci wajib aktif saat Internet Tunnel menyala"
                                pinEnabled -> "Wajib PIN untuk akses & transfer"
                                else -> "Akses langsung tanpa PIN"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = pinEnabled,
                    enabled = !lockedByTunnel,
                    onCheckedChange = onTogglePin
                )
            }

            if (pinEnabled) {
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
                            text = "PIN: $pinCode",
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OfflineHotspotModeSection(
    state: FerroDropState,
    activeUrl: String,
    allUrls: List<String>,
    onSelectUrl: (String) -> Unit,
    onRequestStartHotspot: () -> Unit,
    onStopHotspot: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onOpenHotspotSettings: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    onSystemShare: () -> Unit,
    onTogglePin: (Boolean) -> Unit,
    onRegeneratePin: () -> Unit
) {
    val tokens = LocalFerroTheme.current
    val tunnelBusy = state.tunnelState == "ACTIVE" || state.tunnelState == "CONNECTING"
    val dropQrPayload = remember(activeUrl, state.pinEnabled, state.pinCode) {
        if (activeUrl.isBlank()) {
            ""
        } else if (state.pinEnabled && state.pinCode.isNotBlank()) {
            "$activeUrl/?pin=${state.pinCode}"
        } else {
            activeUrl
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                                    if (state.isHotspotRunning) EmeraldAccent.copy(alpha = 0.16f)
                                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.WifiTethering,
                                contentDescription = null,
                                tint = if (state.isHotspotRunning) EmeraldAccent else MaterialTheme.colorScheme.primary
                            )
                        }
                        Column {
                            Text(
                                text = "Mode Luring (Tanpa Router & Kuota)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (state.isHotspotRunning) {
                                    "Hotspot Luring aktif • Port ${state.port}"
                                } else {
                                    "Buat Wi-Fi lokal langsung dari HP untuk kirim file offline"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Button(
                    onClick = {
                        if (state.isHotspotRunning) onStopHotspot() else onRequestStartHotspot()
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.isHotspotRunning) RoseAccent else MaterialTheme.colorScheme.primary,
                        contentColor = if (state.isHotspotRunning) Color.White else MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = if (state.isHotspotRunning) Icons.Default.Stop else Icons.Default.WifiTethering,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (state.isHotspotRunning) "Matikan Hotspot" else "Nyalakan Hotspot Offline",
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (!state.hotspotError.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = RoseAccent.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, RoseAccent.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = state.hotspotError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = RoseAccent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp)
                        )
                    }
                }

                PinSecurityPill(
                    pinEnabled = state.pinEnabled,
                    pinCode = state.pinCode,
                    lockedByTunnel = tunnelBusy,
                    onTogglePin = onTogglePin,
                    onRegeneratePin = onRegeneratePin
                )
            }
        }

        if (state.isHotspotRunning) {
            // Card 1: Scan Wi-Fi Luring (WIFI:T:WPA;...)
            FerroGlassCard(shape = RoundedCornerShape(22.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "1. Scan Wi-Fi Luring",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (state.hotspotWifiQr.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = Color.White,
                                border = BorderStroke(1.dp, tokens.cardBorder)
                            ) {
                                QrCodeCanvas(
                                    payload = state.hotspotWifiQr,
                                    modifier = Modifier
                                        .padding(10.dp)
                                        .size(136.dp)
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = tokens.pillFieldSurface,
                                border = BorderStroke(1.dp, tokens.cardBorder)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "SSID Wi-Fi",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = state.hotspotSsid.ifBlank { "-" },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "Password WPA2",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = state.hotspotPassword.ifBlank { "(Tanpa Password)" },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }

                            if (state.hotspotPassword.isNotBlank()) {
                                OutlinedButton(
                                    onClick = { onCopyText("Password Wi-Fi", state.hotspotPassword) },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, tokens.cardBorder),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Salin Password", fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    Text(
                        text = "Scan pakai kamera iPhone / HP lain / pilih Wi-Fi di Laptop",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Card 2: Scan Buka FerroDrop (http://192.168.x.1:8765)
            FerroGlassCard(shape = RoundedCornerShape(22.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "2. Scan Buka FerroDrop",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    if (activeUrl.isNotBlank()) {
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
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = activeUrl,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                OutlinedButton(
                                    onClick = { onCopyText("URL FerroDrop", activeUrl) },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, tokens.cardBorder),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text("Salin", fontSize = 12.sp)
                                }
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

                    if (dropQrPayload.isNotBlank()) {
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
                                    payload = dropQrPayload,
                                    modifier = Modifier
                                        .padding(10.dp)
                                        .size(136.dp)
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Buka Halaman Kirim/Terima",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (state.pinEnabled) {
                                        "Setelah tersambung ke Wi-Fi Hotspot di atas, scan QR ini (PIN otomatis terisi)."
                                    } else {
                                        "Setelah tersambung ke Wi-Fi Hotspot di atas, scan QR ini di Safari / browser."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // Quick Fallback & OS Helper Card
        FerroGlassCard(shape = RoundedCornerShape(18.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Akses Cepat & Alternatif Luring",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onOpenHotspotSettings,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, tokens.cardBorder)
                    ) {
                        Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Pengaturan Hotspot", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onOpenLocationSettings,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, tokens.cardBorder)
                    ) {
                        Icon(Icons.Default.LocationOn, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Aktifkan Lokasi", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onSystemShare,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, tokens.cardBorder)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Share Sistem / Bluetooth", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InternetModeSection(
    state: FerroDropState,
    savedSftpServers: List<RemoteServerConfig>,
    cloudDropServers: List<RemoteServerConfig>,
    onStartPinggy: (String?) -> Unit,
    onStartCustomSsh: (RemoteServerConfig, Int) -> Unit,
    onStopTunnel: () -> Unit,
    onRegeneratePin: () -> Unit,
    onUploadCloud: (RemoteServerConfig) -> Unit,
    onCopyText: (String, String) -> Unit
) {
    val tokens = LocalFerroTheme.current
    var showTokenInput by remember { mutableStateOf(false) }
    var pinggyToken by remember { mutableStateOf("") }
    var customRemotePortText by remember {
        mutableStateOf(FerroDropTunnelManager.DEFAULT_CUSTOM_REMOTE_PORT.toString())
    }

    val isConnecting = state.tunnelState == "CONNECTING"
    val isTunnelActive = state.tunnelState == "ACTIVE" && state.tunnelUrl.isNotBlank()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Mandatory 4-Digit Security Pill
        FerroGlassCard(shape = RoundedCornerShape(18.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "PIN 4-Digit Terkunci Aktif saat Tunnel Internet menyala",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }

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

        // Card A — Tunnel HTTPS Instan (Pinggy)
        FerroGlassCard(shape = RoundedCornerShape(22.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isTunnelActive) EmeraldAccent.copy(alpha = 0.16f)
                                else MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Public,
                            contentDescription = null,
                            tint = if (isTunnelActive) EmeraldAccent else MaterialTheme.colorScheme.primary
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Tunnel HTTPS Instan (Pinggy)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Bagikan file lintas internet langsung dari HP tanpa port forwarding",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Collapsible optional Pinggy Pro token
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showTokenInput = !showTokenInput }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Default.Key,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Token Pinggy Pro (Opsional)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(
                        imageVector = if (showTokenInput) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (showTokenInput) {
                    OutlinedTextField(
                        value = pinggyToken,
                        onValueChange = { pinggyToken = it },
                        label = { Text("Token Pinggy Pro (kosongkan untuk mode gratis)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = MaterialTheme.colorScheme.onSurface,
                            unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = tokens.cardBorder
                        )
                    )
                }

                if (isConnecting) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(50)),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = tokens.cardBorder
                        )
                        Text(
                            text = "Membuka koneksi SSH reverse tunnel...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        OutlinedButton(
                            onClick = onStopTunnel,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, RoseAccent.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = null, tint = RoseAccent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Batalkan", color = RoseAccent)
                        }
                    }
                } else {
                    Button(
                        onClick = {
                            if (isTunnelActive) {
                                onStopTunnel()
                            } else {
                                onStartPinggy(pinggyToken.trim().takeIf { it.isNotEmpty() })
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isTunnelActive) RoseAccent else MaterialTheme.colorScheme.primary,
                            contentColor = if (isTunnelActive) Color.White else MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = if (isTunnelActive) Icons.Default.Stop else Icons.Default.Link,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isTunnelActive) "Putuskan Tunnel" else "Buat Link Internet Publik",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                if (!state.tunnelError.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = RoseAccent.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, RoseAccent.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = state.tunnelError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = RoseAccent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp)
                        )
                    }
                }

                if (isTunnelActive) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = tokens.pillFieldSurface,
                        border = BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.5f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = EmeraldAccent.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = state.tunnelProviderLabel.ifBlank { "Tunnel Aktif" },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = EmeraldAccent,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                                if (state.tunnelIsPublicFree) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f)
                                    ) {
                                        Text(
                                            text = "Masa aktif gratis: 60 menit",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }

                            Text(
                                text = state.tunnelUrl,
                                style = MaterialTheme.typography.bodyLarge,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = Color.White,
                                    border = BorderStroke(1.dp, tokens.cardBorder)
                                ) {
                                    // Security: Public tunnel QR intentionally omits ?pin=
                                    QrCodeCanvas(
                                        payload = state.tunnelUrl,
                                        modifier = Modifier
                                            .padding(8.dp)
                                            .size(120.dp)
                                    )
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { onCopyText("URL Publik", state.tunnelUrl) },
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, tokens.cardBorder),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(
                                            Icons.Default.ContentCopy,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("Salin URL", fontSize = 12.sp)
                                    }
                                    Button(
                                        onClick = {
                                            onCopyText(
                                                "Link & PIN",
                                                "${state.tunnelUrl}\nPIN: ${state.pinCode}"
                                            )
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(
                                            Icons.Default.VpnKey,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("Salin Link + PIN", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Card B — Tunnel SSH VPS Sendiri
        FerroGlassCard(shape = RoundedCornerShape(20.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Tunnel SSH VPS Sendiri",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Gunakan profil SFTP/SSH tersimpan untuk reverse port forwarding ke VPS Anda.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = customRemotePortText,
                    onValueChange = { raw ->
                        customRemotePortText = raw.filter { it.isDigit() }.take(5)
                    },
                    label = { Text("Remote Port VPS (default 8765)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = tokens.cardBorder
                    )
                )

                val parsedRemotePort = customRemotePortText.toIntOrNull()?.takeIf { it in 1..65535 }
                    ?: FerroDropTunnelManager.DEFAULT_CUSTOM_REMOTE_PORT

                if (savedSftpServers.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = tokens.pillFieldSurface,
                        border = BorderStroke(1.dp, tokens.cardBorder)
                    ) {
                        Text(
                            text = "Belum ada server SFTP/SSH tersimpan. Tambahkan profil SFTP di tab Storage -> Remote Server.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp)
                        )
                    }
                } else {
                    savedSftpServers.forEach { server ->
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
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = server.name.ifBlank { server.hostOrEndpoint },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${server.username}@${server.hostOrEndpoint}:${server.port}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Button(
                                    onClick = { onStartCustomSsh(server, parsedRemotePort) },
                                    enabled = !isConnecting,
                                    shape = RoundedCornerShape(11.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)
                                ) {
                                    Text("Buka Tunnel", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Card C — Kirim Asinkron ke Server Cloud/SFTP
        FerroGlassCard(shape = RoundedCornerShape(20.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudUpload,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "Kirim Asinkron ke Server Cloud/SFTP",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Penerima sedang offline? Unggah antrean ke SFTP atau WebDAV.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (state.isCloudUploading) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(50)),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = tokens.cardBorder
                        )
                        if (state.cloudProgressText.isNotBlank()) {
                            Text(
                                text = state.cloudProgressText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (!state.cloudError.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = RoseAccent.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, RoseAccent.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = state.cloudError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = RoseAccent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp)
                        )
                    }
                }

                val summary = state.cloudLastSummary
                if (summary != null) {
                    CloudDropSummaryCard(
                        summary = summary,
                        onCopyUrl = { url -> onCopyText("Link WebDAV", url) }
                    )
                }

                if (cloudDropServers.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = tokens.pillFieldSurface,
                        border = BorderStroke(1.dp, tokens.cardBorder)
                    ) {
                        Text(
                            text = "Belum ada profil SFTP atau WebDAV tersimpan. Tambahkan di menu Storage -> Remote Server.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp)
                        )
                    }
                } else {
                    cloudDropServers.forEach { server ->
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
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = server.name.ifBlank { server.hostOrEndpoint },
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
                                                text = server.protocol.name,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.secondary,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = server.hostOrEndpoint,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Button(
                                    onClick = { onUploadCloud(server) },
                                    enabled = state.sharedFiles.isNotEmpty() && !state.isCloudUploading,
                                    shape = RoundedCornerShape(11.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        text = "Upload Antrean (${state.sharedFiles.size} file)",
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
private fun CloudDropSummaryCard(
    summary: CloudDropSummary,
    onCopyUrl: (String) -> Unit
) {
    val tokens = LocalFerroTheme.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = EmeraldAccent.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = EmeraldAccent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Terunggah ${summary.uploadedCount} file (${formatBytes(summary.totalBytes)}) ke ${summary.serverName}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = EmeraldAccent
                )
            }
            Text(
                text = "Folder: ${summary.remoteFolderPath}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface
            )
            val webDavUrl = summary.remoteFolderUrl
            if (!webDavUrl.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = webDavUrl,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = { onCopyUrl(webDavUrl) },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, tokens.cardBorder),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text("Salin Link", fontSize = 11.sp)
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
private fun LocalDropThumbnail(
    path: String,
    fileName: String,
    mimeType: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val (icon, tint) = materialIconForName(fileName, isDirectory = false)
    val category = remember(fileName, mimeType) { inferCategoryLabel(fileName, mimeType) }
    val isVisualMedia = category == "Image" || category == "Video"
    val shape = RoundedCornerShape(11.dp)

    Box(
        modifier = modifier
            .size(46.dp)
            .clip(shape)
            .background(tint.copy(alpha = 0.16f))
            .border(1.dp, tint.copy(alpha = 0.28f), shape),
        contentAlignment = Alignment.Center
    ) {
        if (isVisualMedia) {
            val imageReq = remember(path, context) {
                ImageRequest.Builder(context)
                    .data(File(path))
                    .size(160)
                    .build()
            }
            AsyncImage(
                model = imageReq,
                contentDescription = fileName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (category == "Video") {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        } else {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(23.dp))
        }
    }
}

@Composable
private fun RemoteDropThumbnail(
    fileId: String,
    fileName: String,
    mimeType: String,
    cacheKey: String,
    modifier: Modifier = Modifier
) {
    val (icon, tint) = materialIconForName(fileName, isDirectory = false)
    val category = remember(fileName, mimeType) { inferCategoryLabel(fileName, mimeType) }
    val isVisualMedia = category == "Image" || category == "Video"
    val bitmap by produceState<ImageBitmap?>(initialValue = null, cacheKey, isVisualMedia) {
        if (!isVisualMedia) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            val bytes = FerroDropService.fetchRemoteThumbnailBytes(fileId)
            if (bytes != null && bytes.isNotEmpty()) {
                runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
            } else {
                null
            }
        }
    }

    val shape = RoundedCornerShape(11.dp)
    Box(
        modifier = modifier
            .size(46.dp)
            .clip(shape)
            .background(tint.copy(alpha = 0.16f))
            .border(1.dp, tint.copy(alpha = 0.28f), shape),
        contentAlignment = Alignment.Center
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = fileName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (category == "Video") {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        } else {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun SharedDropFileRow(
    item: SharedDropItem,
    onPreview: () -> Unit,
    onRemove: () -> Unit
) {
    FerroGlassCard(shape = RoundedCornerShape(16.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onPreview)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LocalDropThumbnail(
                path = item.path,
                fileName = item.name,
                mimeType = item.mimeType
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${formatBytes(item.sizeBytes)} • ${item.category} • Ketuk preview",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onPreview) {
                Icon(
                    imageVector = Icons.Default.Visibility,
                    contentDescription = "Preview",
                    tint = MaterialTheme.colorScheme.primary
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
    onPreview: () -> Unit,
    onOpenFolder: () -> Unit
) {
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
                .clickable(onClick = onPreview)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LocalDropThumbnail(
                path = file.path,
                fileName = file.name,
                mimeType = file.mimeType
            )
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
            IconButton(onClick = onPreview) {
                Icon(
                    imageVector = Icons.Default.Visibility,
                    contentDescription = "Preview",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            IconButton(onClick = onOpenFolder) {
                Icon(
                    imageVector = Icons.Default.FolderOpen,
                    contentDescription = "Buka Folder",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

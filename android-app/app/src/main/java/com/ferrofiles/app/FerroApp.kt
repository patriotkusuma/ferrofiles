package com.ferrofiles.app

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.core.FileCategory
import com.ferrofiles.app.core.StoragePermissionHelper
import com.ferrofiles.app.core.isArchiveFile
import com.ferrofiles.app.remote.RemoteScreen
import com.ferrofiles.app.security.BiometricHelper
import com.ferrofiles.app.security.VaultKeyManager
import com.ferrofiles.app.service.ArchiveWorkService
import com.ferrofiles.app.service.FerroDropService
import com.ferrofiles.app.share.inferCategoryLabel
import com.ferrofiles.app.share.inferMimeType
import java.io.File
import com.ferrofiles.app.ui.archive.ArchiveViewerScreen
import com.ferrofiles.app.ui.cleaner.CleanerScreen
import com.ferrofiles.app.ui.components.FerroGlassCard
import com.ferrofiles.app.ui.components.MiniPlayerBar
import com.ferrofiles.app.ui.components.formatBytes
import com.ferrofiles.app.ui.explorer.ExplorerScreen
import com.ferrofiles.app.ui.gallery.GalleryScreen
import com.ferrofiles.app.ui.player.MediaPlayerScreen
import com.ferrofiles.app.ui.share.FerroDropScreen
import com.ferrofiles.app.ui.storage.StorageScreen
import com.ferrofiles.app.ui.storage.StorageVolumeHelper
import com.ferrofiles.app.ui.theme.FerroBackground
import com.ferrofiles.app.ui.theme.FerroThemeMode
import com.ferrofiles.app.ui.theme.LocalFerroTheme
import com.ferrofiles.app.ui.theme.ThemePickerBottomSheet
import com.ferrofiles.app.ui.vault.VaultScreen
import com.ferrofiles.app.ui.viewer.DocumentPreviewScreen
import kotlinx.coroutines.launch

private enum class TopDestination(val label: String, val icon: ImageVector) {
    EXPLORER("Explorer", Icons.Default.Folder),
    GALLERY("Gallery", Icons.Default.PhotoLibrary),
    CLEANER("Cleaner", Icons.Default.CleaningServices),
    STORAGE("Storage", Icons.Default.PieChart)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FerroApp(
    currentTheme: FerroThemeMode = FerroThemeMode.MOLTEN_GLASS,
    onSelectTheme: (FerroThemeMode) -> Unit = {},
    incomingViewEntry: FerroFileEntry? = null,
    onConsumeIncomingView: () -> Unit = {}
) {
    val context = LocalContext.current
    val tokens = LocalFerroTheme.current
    var hasPermission by remember { mutableStateOf(StoragePermissionHelper.hasFullFilesAccess(context)) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showThemePicker by remember { mutableStateOf(false) }
    var showVaultScreen by remember { mutableStateOf(false) }
    var showRemoteScreen by remember { mutableStateOf(false) }
    var showFerroDropScreen by rememberSaveable { mutableStateOf(false) }
    var isFerroDropPickMode by rememberSaveable { mutableStateOf(false) }
    var isAppLocked by remember { mutableStateOf(VaultKeyManager.isAppLockEnabled(context)) }

    var activeMediaQueue by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }
    var activeMediaIndex by remember { mutableIntStateOf(0) }
    var activeDocEntry by remember { mutableStateOf<FerroFileEntry?>(null) }
    var activeArchiveEntry by remember { mutableStateOf<FerroFileEntry?>(null) }
    var miniPlayerTrack by remember { mutableStateOf<FerroFileEntry?>(null) }
    var isMiniPlayerPlaying by remember { mutableStateOf(false) }

    val archiveJobState by ArchiveWorkService.jobState.collectAsState()
    val ferroDropState by FerroDropService.state.collectAsState()

    val openLocalFileEntry: (FerroFileEntry) -> Unit = { entry ->
        when {
            isArchiveFile(entry) -> activeArchiveEntry = entry
            entry.category == FileCategory.IMAGE ||
                entry.category == FileCategory.VIDEO ||
                entry.category == FileCategory.AUDIO -> {
                if (entry.category == FileCategory.AUDIO) {
                    miniPlayerTrack = entry
                    isMiniPlayerPlaying = true
                }
                activeMediaQueue = listOf(entry)
                activeMediaIndex = 0
            }
            else -> activeDocEntry = entry
        }
    }

    LaunchedEffect(incomingViewEntry) {
        val incoming = incomingViewEntry ?: return@LaunchedEffect
        openLocalFileEntry(incoming)
        onConsumeIncomingView()
    }

    val runtimePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasPermission = StoragePermissionHelper.hasFullFilesAccess(context)
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            FerroCoreBridge.scanStorage()
        }
    }

    LaunchedEffect(isAppLocked) {
        if (isAppLocked) {
            val activity = context as? FragmentActivity
            if (activity != null) {
                BiometricHelper.authenticate(
                    activity = activity,
                    title = "Unlock FerroFiles",
                    subtitle = "Authenticate to access your files",
                    onSuccess = { isAppLocked = false },
                    onError = {}
                )
            } else {
                isAppLocked = false
            }
        }
    }

    if (isAppLocked) {
        FerroBackground {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                FerroGlassCard(
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.padding(24.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "FerroFiles Locked",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = {
                                val activity = context as? FragmentActivity
                                if (activity != null) {
                                    BiometricHelper.authenticate(
                                        activity = activity,
                                        title = "Unlock FerroFiles",
                                        subtitle = "Authenticate to access your files",
                                        onSuccess = { isAppLocked = false },
                                        onError = {}
                                    )
                                } else {
                                    isAppLocked = false
                                }
                            },
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Icon(Icons.Default.Fingerprint, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Unlock")
                        }
                    }
                }
            }
        }
        return
    }

    val onOpenMedia: (List<FerroFileEntry>, Int) -> Unit = { queue, index ->
        val tapped = queue.getOrNull(index)
        if (tapped != null && tapped.category == FileCategory.AUDIO) {
            miniPlayerTrack = tapped
            isMiniPlayerPlaying = true
        }
        activeMediaQueue = queue
        activeMediaIndex = index
    }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    val mountedVolumes = remember(hasPermission) { StorageVolumeHelper.getMountedVolumes(context) }
    var explorerNavRequest by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var openTrashRequest by remember { mutableIntStateOf(0) }
    var navCounter by remember { mutableIntStateOf(0) }

    val openFerroDropWith: (List<FerroFileEntry>) -> Unit = { entries ->
        val shareable = entries.filter { !it.isDirectory }
        if (FerroDropService.state.value.isRunning) {
            if (shareable.isNotEmpty()) {
                FerroDropService.addFiles(shareable)
            }
        } else {
            FerroDropService.start(context, shareable)
        }
        showFerroDropScreen = true
    }

    val hasScreenOverlay = showFerroDropScreen ||
        showVaultScreen ||
        showRemoteScreen ||
        activeArchiveEntry != null ||
        activeDocEntry != null ||
        activeMediaQueue.isNotEmpty()
    val hasAnyOverlay = hasScreenOverlay || showThemePicker || drawerState.isOpen

    val flavorLabel = if (BuildConfig.HAS_ALL_FILES_ACCESS) "Full" else "Play"
    val engineLabel = if (FerroCoreBridge.isNativeEngineActive()) "Rust Native" else "JVM Fallback"

    val drawerItemColors = NavigationDrawerItemDefaults.colors(
        selectedContainerColor = tokens.cardSurfaceSelected,
        unselectedContainerColor = Color.Transparent,
        selectedIconColor = MaterialTheme.colorScheme.primary,
        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        selectedTextColor = MaterialTheme.colorScheme.onSurface,
        unselectedTextColor = MaterialTheme.colorScheme.onSurface
    )

    Box(modifier = Modifier.fillMaxSize()) {
        BackHandler(enabled = !hasAnyOverlay && selectedTab != 0) {
            selectedTab = 0
        }

        ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = tokens.dialogSurface,
                drawerContentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.widthIn(max = 310.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 16.dp)
                ) {
                    // Drawer Brand Header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ferrofiles_logo_mark),
                            contentDescription = "FerroFiles Logo",
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "FerroFiles",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "$flavorLabel • $engineLabel",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        color = tokens.cardBorder
                    )

                    Text(
                        text = "Local Storage",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                    )
                    mountedVolumes.forEach { vol ->
                        NavigationDrawerItem(
                            selected = false,
                            onClick = {
                                drawerScope.launch { drawerState.close() }
                                isFerroDropPickMode = false
                                selectedTab = 0
                                explorerNavRequest = vol.mountPath to ++navCounter
                            },
                            icon = {
                                Icon(
                                    imageVector = if (vol.isRemovable) Icons.Default.SdStorage else Icons.Default.Smartphone,
                                    contentDescription = null
                                )
                            },
                            label = {
                                Column {
                                    Text(vol.label, fontWeight = FontWeight.Medium)
                                    Text(
                                        text = "${formatBytes(vol.freeBytes)} free",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            colors = drawerItemColors,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
                        )
                    }
                    NavigationDrawerItem(
                        selected = false,
                        onClick = {
                            drawerScope.launch { drawerState.close() }
                            isFerroDropPickMode = false
                            selectedTab = 0
                            openTrashRequest++
                        },
                        icon = { Icon(Icons.Default.DeleteSweep, contentDescription = null) },
                        label = {
                            Column {
                                Text("Trash Bin", fontWeight = FontWeight.Medium)
                                Text(
                                    text = ".ferrofiles_trash",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        colors = drawerItemColors,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        color = tokens.cardBorder
                    )

                    Text(
                        text = "Vault & Cloud",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                    )
                    NavigationDrawerItem(
                        selected = false,
                        onClick = {
                            drawerScope.launch { drawerState.close() }
                            isFerroDropPickMode = false
                            showVaultScreen = true
                        },
                        icon = {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        },
                        label = {
                            Column {
                                Text("Private Vault", fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "XChaCha20 Encryption • Biometric",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        colors = drawerItemColors,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                    NavigationDrawerItem(
                        selected = false,
                        onClick = {
                            drawerScope.launch { drawerState.close() }
                            isFerroDropPickMode = false
                            showRemoteScreen = true
                        },
                        icon = {
                            Icon(
                                imageVector = Icons.Default.Cloud,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        },
                        label = {
                            Column {
                                Text("Remote & Cloud Storage", fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "SFTP • WebDAV • Cloud Bridge",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        colors = drawerItemColors,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                    NavigationDrawerItem(
                        selected = false,
                        onClick = {
                            drawerScope.launch { drawerState.close() }
                            isFerroDropPickMode = false
                            showFerroDropScreen = true
                        },
                        icon = {
                            Icon(
                                imageVector = Icons.Default.WifiTethering,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        },
                        label = {
                            Column {
                                Text("Wi-Fi Share (FerroDrop)", fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "Android ↔ iOS • PC • Mac • Offline LAN",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        colors = drawerItemColors,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        color = tokens.cardBorder
                    )

                    Text(
                        text = "Appearance",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                    )
                    NavigationDrawerItem(
                        selected = false,
                        onClick = {
                            drawerScope.launch { drawerState.close() }
                            isFerroDropPickMode = false
                            showThemePicker = true
                        },
                        icon = { Icon(Icons.Default.Palette, contentDescription = null) },
                        label = {
                            Column {
                                Text("Change Theme", fontWeight = FontWeight.Medium)
                                Text(
                                    text = currentTheme.displayName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        colors = drawerItemColors,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
                    )
                }
            }
        }
    ) {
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
                            IconButton(
                                onClick = { drawerScope.launch { drawerState.open() } },
                                modifier = Modifier
                                    .padding(start = 8.dp, end = 4.dp)
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(tokens.cardSurface)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Menu,
                                    contentDescription = "Open Menu",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        },
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Image(
                                    painter = painterResource(R.drawable.ferrofiles_logo_mark),
                                    contentDescription = "FerroFiles Logo",
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "FerroFiles",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "$flavorLabel • $engineLabel",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = { showThemePicker = true },
                                modifier = Modifier
                                    .padding(end = 8.dp)
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(tokens.cardSurface)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Palette,
                                    contentDescription = "Change Theme",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    )
                },
                bottomBar = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val track = miniPlayerTrack
                        if (track != null) {
                            MiniPlayerBar(
                                currentTrack = track,
                                isPlaying = isMiniPlayerPlaying,
                                onTogglePlayPause = { isMiniPlayerPlaying = !isMiniPlayerPlaying },
                                onDismiss = {
                                    miniPlayerTrack = null
                                    isMiniPlayerPlaying = false
                                },
                                onOpenPlayer = {
                                    activeMediaQueue = listOf(track)
                                    activeMediaIndex = 0
                                }
                            )
                        }
                        FloatingPillBottomBar(
                            selectedTab = selectedTab,
                            onSelectTab = {
                                selectedTab = it
                                if (it != 0) isFerroDropPickMode = false
                            }
                        )
                    }
                }
            ) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = padding.calculateTopPadding())
                ) {
                    if (!hasPermission) {
                        FerroGlassCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(18.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Security,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = if (BuildConfig.HAS_ALL_FILES_ACCESS) {
                                        "Grant All Files Access for instant Rust Core scanning."
                                    } else {
                                        "Grant Media access to browse photos, videos & audio."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = {
                                        if (BuildConfig.HAS_ALL_FILES_ACCESS) {
                                            context.startActivity(StoragePermissionHelper.buildAllFilesSettingsIntent(context))
                                        } else {
                                            runtimePermLauncher.launch(StoragePermissionHelper.requiredRuntimePermissions())
                                        }
                                    },
                                    shape = RoundedCornerShape(50),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    )
                                ) {
                                    Text("Grant", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }

                    val activeJob = archiveJobState
                    if (activeJob != null && activeJob.isRunning) {
                        FerroGlassCard(
                            selected = true,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        val actionLabel = if (activeJob.isCompress) "Compressing" else "Extracting"
                                        Text(
                                            text = if (activeJob.isCancelling) "Cancelling ${activeJob.title}..." else "$actionLabel ${activeJob.title}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val frac = activeJob.progressFraction
                                        val detail = buildString {
                                            if (frac != null) {
                                                append("${(frac * 100).toInt()}% • ")
                                                append("${formatBytes(activeJob.processedBytes)} / ${formatBytes(activeJob.totalBytes)}")
                                            } else if (activeJob.processedBytes > 0L) {
                                                append(formatBytes(activeJob.processedBytes))
                                            }
                                            if (activeJob.currentItem.isNotBlank()) {
                                                if (isNotEmpty()) append(" • ")
                                                append(activeJob.currentItem)
                                            }
                                        }.ifBlank { "Working..." }
                                        Text(
                                            text = detail,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    TextButton(
                                        enabled = !activeJob.isCancelling,
                                        onClick = { ArchiveWorkService.cancelJob(context, activeJob.jobId) }
                                    ) {
                                        Text(
                                            text = if (activeJob.isCancelling) "Stopping..." else "Cancel",
                                            color = MaterialTheme.colorScheme.error,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                                val frac = activeJob.progressFraction
                                if (frac != null) {
                                    LinearProgressIndicator(
                                        progress = { frac },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(5.dp)
                                            .clip(RoundedCornerShape(50)),
                                        color = MaterialTheme.colorScheme.primary,
                                        trackColor = tokens.cardBorder
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(5.dp)
                                            .clip(RoundedCornerShape(50)),
                                        color = MaterialTheme.colorScheme.primary,
                                        trackColor = tokens.cardBorder
                                    )
                                }
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        when (TopDestination.entries[selectedTab]) {
                            TopDestination.EXPLORER -> ExplorerScreen(
                                isOverlayActive = hasAnyOverlay,
                                onOpenMedia = onOpenMedia,
                                onOpenDocument = { activeDocEntry = it },
                                onOpenArchive = { activeArchiveEntry = it },
                                onOpenRemote = { showRemoteScreen = true },
                                onOpenVault = { showVaultScreen = true },
                                onOpenFerroDrop = openFerroDropWith,
                                isFerroDropPickMode = isFerroDropPickMode,
                                onFinishFerroDropPick = { picked ->
                                    isFerroDropPickMode = false
                                    openFerroDropWith(picked)
                                },
                                onCancelFerroDropPick = {
                                    isFerroDropPickMode = false
                                    showFerroDropScreen = true
                                },
                                navigateRequest = explorerNavRequest,
                                openTrashRequest = openTrashRequest,
                                onConsumeNavRequest = { explorerNavRequest = null },
                                onConsumeTrashRequest = { openTrashRequest = 0 },
                                bottomContentPadding = padding.calculateBottomPadding()
                            )
                            TopDestination.GALLERY -> GalleryScreen(
                                onOpenMedia = onOpenMedia,
                                onOpenFerroDrop = openFerroDropWith,
                                bottomContentPadding = padding.calculateBottomPadding()
                            )
                            TopDestination.CLEANER -> CleanerScreen(
                                onOpenMedia = onOpenMedia,
                                onOpenDocument = { activeDocEntry = it },
                                onOpenArchive = { activeArchiveEntry = it },
                                onOpenFerroDrop = openFerroDropWith,
                                bottomContentPadding = padding.calculateBottomPadding()
                            )
                            TopDestination.STORAGE -> StorageScreen(
                                bottomContentPadding = padding.calculateBottomPadding(),
                                onOpenRemote = { showRemoteScreen = true },
                                onOpenVault = { showVaultScreen = true }
                            )
                        }
                    }
                }
            }
        }
    }

        // Back navigation hierarchy: Top Overlay -> Theme Sheet -> Drawer -> child tab handlers -> Non-Explorer tabs -> system exit
        BackHandler(enabled = !hasScreenOverlay && showThemePicker) {
            showThemePicker = false
        }
        BackHandler(enabled = !hasScreenOverlay && !showThemePicker && drawerState.isOpen) {
            drawerScope.launch { drawerState.close() }
        }

        if (showThemePicker) {
            ThemePickerBottomSheet(
                currentTheme = currentTheme,
                onSelectTheme = { mode ->
                    onSelectTheme(mode)
                },
                onDismiss = { showThemePicker = false }
            )
        }

        if (showVaultScreen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {}
            ) {
                VaultScreen(onBack = { showVaultScreen = false })
            }
        }

        if (showRemoteScreen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {}
            ) {
                RemoteScreen(onBack = { showRemoteScreen = false })
            }
        }

        if (showFerroDropScreen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {}
            ) {
                FerroDropScreen(
                    onBack = { showFerroDropScreen = false },
                    onPickMoreFiles = {
                        showFerroDropScreen = false
                        isFerroDropPickMode = true
                        selectedTab = 0
                    },
                    onOpenReceivedFolder = { dir ->
                        showFerroDropScreen = false
                        isFerroDropPickMode = false
                        selectedTab = 0
                        explorerNavRequest = dir to ++navCounter
                    },
                    onPreviewLocalFile = { filePath, rawMime ->
                        val f = File(filePath)
                        if (f.exists() && f.isFile) {
                            val resolvedMime = rawMime.ifBlank { inferMimeType(f.name) }
                            val cat = when (inferCategoryLabel(f.name, resolvedMime)) {
                                "Image" -> FileCategory.IMAGE
                                "Video" -> FileCategory.VIDEO
                                "Audio" -> FileCategory.AUDIO
                                "APK" -> FileCategory.APK
                                "Archive" -> FileCategory.ARCHIVE
                                else -> FileCategory.DOCUMENT
                            }
                            openLocalFileEntry(
                                FerroFileEntry(
                                    id = f.absolutePath.hashCode().toLong(),
                                    name = f.name,
                                    path = f.absolutePath,
                                    isDirectory = false,
                                    sizeBytes = f.length(),
                                    mtimeEpochSec = f.lastModified() / 1000L,
                                    mimeType = resolvedMime,
                                    category = cat,
                                    extension = f.extension
                                )
                            )
                        }
                    }
                )
            }
        }

        val archiveEntry = activeArchiveEntry
        if (archiveEntry != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {}
            ) {
                ArchiveViewerScreen(
                    archiveEntry = archiveEntry,
                    onOpenMedia = onOpenMedia,
                    onOpenDocument = { activeDocEntry = it },
                    onBack = { activeArchiveEntry = null }
                )
            }
        }

        val docEntry = activeDocEntry
        if (docEntry != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {}
            ) {
                DocumentPreviewScreen(
                    entry = docEntry,
                    onOpenFerroDrop = openFerroDropWith,
                    onBack = { activeDocEntry = null }
                )
            }
        }

        if (activeMediaQueue.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {}
            ) {
                MediaPlayerScreen(
                    entries = activeMediaQueue,
                    initialIndex = activeMediaIndex,
                    onOpenFerroDrop = openFerroDropWith,
                    onBack = { activeMediaQueue = emptyList() }
                )
            }
        }

        val incomingPair = ferroDropState.incomingPairRequest
        if (incomingPair != null) {
            AlertDialog(
                onDismissRequest = {
                    FerroDropService.respondToIncomingPairRequest(context, accept = false)
                },
                containerColor = tokens.dialogSurface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                icon = {
                    Icon(
                        imageVector = Icons.Default.WifiTethering,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                title = {
                    Text(
                        text = "Permintaan Terhubung",
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "${incomingPair.requesterName} ingin terhubung melalui ${incomingPair.transportLabel} untuk saling mengirim dan menerima file.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "Setujui jika perangkat tersebut memang milik Anda atau rekan di dekat Anda.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            FerroDropService.respondToIncomingPairRequest(context, accept = true)
                            showFerroDropScreen = true
                        }
                    ) {
                        Text("Terima & Hubungkan")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            FerroDropService.respondToIncomingPairRequest(context, accept = false)
                        }
                    ) {
                        Text("Tolak", color = MaterialTheme.colorScheme.error)
                    }
                }
            )
        }
    }
}

@Composable
private fun FloatingPillBottomBar(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit
) {
    val tokens = LocalFerroTheme.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(64.dp),
        shape = RoundedCornerShape(28.dp),
        color = tokens.floatingBarSurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, tokens.floatingBarBorder),
        shadowElevation = if (tokens.mode.isDark) 0.dp else 10.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TopDestination.entries.forEachIndexed { index, dest ->
                val isSelected = selectedTab == index
                val pillColor by animateColorAsState(
                    targetValue = if (isSelected) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)
                    } else {
                        Color.Transparent
                    },
                    label = "navPillColor"
                )
                val contentColor by animateColorAsState(
                    targetValue = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    label = "navContentColor"
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(pillColor)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onSelectTab(index) }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = dest.icon,
                            contentDescription = dest.label,
                            tint = contentColor,
                            modifier = Modifier.size(21.dp)
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = dest.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = contentColor,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

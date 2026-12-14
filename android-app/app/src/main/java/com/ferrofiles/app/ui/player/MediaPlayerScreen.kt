package com.ferrofiles.app.ui.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.util.Rational
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import com.ferrofiles.app.bridge.WhatsAppShareHelper
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.core.FileCategory
import com.ferrofiles.app.tools.FileConvertEngine
import com.ferrofiles.app.tools.MediaCompressEngine
import com.ferrofiles.app.ui.components.formatBytes
import com.ferrofiles.app.ui.tools.FileConvertDialog
import com.ferrofiles.app.ui.tools.PhotoCompressDialog
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import kotlin.math.abs

object MediaPipController {
    @Volatile
    var isVideoPlaying: Boolean = false
}

/**
 * Unified Media Viewer & Player (PRD §5):
 * - HorizontalPager for smooth left/right swiping across images, videos & audio.
 * - Vertical swipe gestures: Left = Brightness, Right = Volume.
 * - Lock screen toggle, External Subtitles (.srt / .vtt), PiP, Speed & Seekbar HUD.
 */
@OptIn(UnstableApi::class)
@Composable
fun MediaPlayerScreen(
    entries: List<FerroFileEntry>,
    initialIndex: Int = 0,
    onOpenFerroDrop: (List<FerroFileEntry>) -> Unit = {},
    onBack: () -> Unit
) {
    var compressTargets by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }
    var convertTargets by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }

    BackHandler {
        when {
            compressTargets.isNotEmpty() -> compressTargets = emptyList()
            convertTargets.isNotEmpty() -> convertTargets = emptyList()
            else -> {
                MediaPipController.isVideoPlaying = false
                onBack()
            }
        }
    }

    if (entries.isEmpty()) {
        onBack()
        return
    }

    val context = LocalContext.current
    val activity = context as? Activity
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val scope = rememberCoroutineScope()
    val safeInitial = initialIndex.coerceIn(0, entries.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { entries.size })
    val currentEntry = entries[pagerState.currentPage]

    var controlsVisible by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var activeImageScale by remember { mutableFloatStateOf(1f) }
    var imageResetToken by remember { mutableIntStateOf(0) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var showWaMenu by remember { mutableStateOf(false) }
    var showToolsMenu by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var subtitleUri by remember(currentEntry.path) { mutableStateOf<Uri?>(null) }

    // Gesture HUD state
    var containerWidthPx by remember { mutableFloatStateOf(1f) }
    var gestureHudLabel by remember { mutableStateOf<String?>(null) }
    var gestureIsBrightness by remember { mutableStateOf(true) }
    var brightnessLevel by remember {
        mutableFloatStateOf(
            activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: 0.5f
        )
    }

    val subtitlePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            subtitleUri = uri
        }
    }

    val isCurrentPlayable = currentEntry.category == FileCategory.VIDEO || currentEntry.category == FileCategory.AUDIO
    val isCurrentImage = currentEntry.category == FileCategory.IMAGE

    LaunchedEffect(pagerState.currentPage) {
        activeImageScale = 1f
    }

    val exoPlayer = remember(currentEntry.path, isCurrentPlayable, subtitleUri) {
        if (isCurrentPlayable) {
            ExoPlayer.Builder(context).build().apply {
                val builder = MediaItem.Builder()
                    .setUri(Uri.fromFile(File(currentEntry.path)))
                subtitleUri?.let { sub ->
                    val subMime = if (sub.toString().endsWith(".vtt", ignoreCase = true)) {
                        MimeTypes.TEXT_VTT
                    } else {
                        MimeTypes.APPLICATION_SUBRIP
                    }
                    builder.setSubtitleConfigurations(
                        listOf(
                            MediaItem.SubtitleConfiguration.Builder(sub)
                                .setMimeType(subMime)
                                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                                .build()
                        )
                    )
                }
                setMediaItem(builder.build())
                prepare()
                playWhenReady = true
                setPlaybackSpeed(playbackSpeed)
                volume = if (isMuted) 0f else 1f
            }
        } else {
            null
        }
    }

    DisposableEffect(exoPlayer) {
        if (exoPlayer == null) {
            isPlaying = false
            positionMs = 0L
            durationMs = 0L
            MediaPipController.isVideoPlaying = false
            onDispose { }
        } else {
            val listener = object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                    MediaPipController.isVideoPlaying =
                        playing && currentEntry.category == FileCategory.VIDEO
                }
            }
            exoPlayer.addListener(listener)
            onDispose {
                MediaPipController.isVideoPlaying = false
                exoPlayer.removeListener(listener)
                exoPlayer.release()
            }
        }
    }

    LaunchedEffect(exoPlayer) {
        while (exoPlayer != null) {
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            durationMs = exoPlayer.duration.coerceAtLeast(0L)
            isPlaying = exoPlayer.isPlaying
            MediaPipController.isVideoPlaying =
                exoPlayer.isPlaying && currentEntry.category == FileCategory.VIDEO
            delay(250L)
        }
    }

    LaunchedEffect(gestureHudLabel) {
        if (gestureHudLabel != null) {
            delay(1100L)
            gestureHudLabel = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { containerWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(isLocked, isCurrentPlayable) {
                if (!isLocked && isCurrentPlayable) {
                    detectVerticalDragGestures { change, dragAmount ->
                        change.consume()
                        val delta = -dragAmount / 600f
                        if (change.position.x < containerWidthPx / 2f) {
                            gestureIsBrightness = true
                            brightnessLevel = (brightnessLevel + delta).coerceIn(0.05f, 1f)
                            activity?.window?.let { win ->
                                val lp = win.attributes
                                lp.screenBrightness = brightnessLevel
                                win.attributes = lp
                            }
                            gestureHudLabel = "Brightness ${(brightnessLevel * 100).toInt()}%"
                        } else {
                            gestureIsBrightness = false
                            audioManager?.let { am ->
                                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                val curVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                                val step = if (dragAmount < 0) 1 else -1
                                val nextVol = (curVol + step).coerceIn(0, maxVol)
                                am.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                                val pct = (nextVol * 100) / maxVol
                                gestureHudLabel = "Volume $pct%"
                            }
                        }
                    }
                }
            }
            .clickable(
                enabled = !isCurrentImage || isLocked,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { controlsVisible = !controlsVisible }
            )
    ) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = !isLocked && activeImageScale <= 1.05f,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val item = entries[page]
            val isActivePage = page == pagerState.currentPage
            val isPlayable = item.category == FileCategory.VIDEO || item.category == FileCategory.AUDIO

            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                if (isPlayable && isActivePage && exoPlayer != null) {
                    if (item.category == FileCategory.VIDEO) {
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    player = exoPlayer
                                    useController = false
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                }
                            },
                            update = { view ->
                                view.player = exoPlayer
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        AudioPreviewCard(name = item.name)
                    }
                } else if (item.category == FileCategory.IMAGE) {
                    ZoomableImagePage(
                        item = item,
                        isActivePage = isActivePage,
                        isLocked = isLocked,
                        isPagerScrolling = pagerState.isScrollInProgress,
                        resetToken = imageResetToken,
                        onScaleChanged = { newScale ->
                            if (isActivePage) {
                                activeImageScale = newScale
                            }
                        },
                        onToggleControls = { controlsVisible = !controlsVisible }
                    )
                } else if (item.category == FileCategory.AUDIO) {
                    AudioPreviewCard(name = item.name)
                } else {
                    AsyncImage(
                        model = File(item.thumbnailPath ?: item.path),
                        contentDescription = item.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        // Image Zoom Pill (shown when zoomed in)
        AnimatedVisibility(
            visible = isCurrentImage && activeImageScale > 1.05f && !isLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (controlsVisible) 68.dp else 24.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = Color.Black.copy(alpha = 0.72f),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { imageResetToken++ }
            ) {
                Text(
                    text = String.format(Locale.US, "%.1fx • Reset", activeImageScale),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }

        // Brightness / Volume Gesture Pill
        val hudText = gestureHudLabel
        if (hudText != null) {
            Surface(
                modifier = Modifier.align(Alignment.Center),
                shape = RoundedCornerShape(50),
                color = Color.Black.copy(alpha = 0.78f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (gestureIsBrightness) Icons.Default.Brightness6 else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = hudText,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }
        }

        // Locked Mode Unlock Pill
        AnimatedVisibility(
            visible = controlsVisible && isLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 28.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = Color.Black.copy(alpha = 0.75f),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { isLocked = false }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.LockOpen,
                        contentDescription = "Unlock",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Screen Locked • Tap to Unlock",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }
        }

        // Full HUD Overlay (when unlocked)
        AnimatedVisibility(
            visible = controlsVisible && !isLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top Gradient Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)
                            )
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            MediaPipController.isVideoPlaying = false
                            onBack()
                        },
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = Color.White
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = currentEntry.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    IconButton(
                        onClick = { FerroCoreBridge.shareFiles(context, listOf(currentEntry)) },
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Share",
                            tint = Color.White,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Box {
                        IconButton(
                            onClick = { showWaMenu = true },
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send to WhatsApp",
                                tint = Color.White,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showWaMenu,
                            onDismissRequest = { showWaMenu = false },
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            DropdownMenuItem(
                                text = { Text("WhatsApp (As Media)") },
                                colors = MenuDefaults.itemColors(textColor = MaterialTheme.colorScheme.onSurface),
                                onClick = {
                                    showWaMenu = false
                                    WhatsAppShareHelper.sendToWhatsApp(
                                        context = context,
                                        entries = listOf(currentEntry),
                                        mode = WhatsAppShareHelper.SendMode.AS_MEDIA
                                    )
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("WhatsApp (Original Document)") },
                                colors = MenuDefaults.itemColors(textColor = MaterialTheme.colorScheme.onSurface),
                                onClick = {
                                    showWaMenu = false
                                    WhatsAppShareHelper.sendToWhatsApp(
                                        context = context,
                                        entries = listOf(currentEntry),
                                        mode = WhatsAppShareHelper.SendMode.AS_DOCUMENT
                                    )
                                }
                            )
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Box {
                        IconButton(
                            onClick = { showToolsMenu = true },
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "Alat & FerroDrop",
                                tint = Color.White,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showToolsMenu,
                            onDismissRequest = { showToolsMenu = false },
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            DropdownMenuItem(
                                text = { Text("Wi-Fi Share (FerroDrop)") },
                                leadingIcon = { Icon(Icons.Default.WifiTethering, contentDescription = null) },
                                colors = MenuDefaults.itemColors(textColor = MaterialTheme.colorScheme.onSurface),
                                onClick = {
                                    showToolsMenu = false
                                    onOpenFerroDrop(listOf(currentEntry))
                                }
                            )
                            if (MediaCompressEngine.isCompressibleImage(currentEntry)) {
                                DropdownMenuItem(
                                    text = { Text("Compress Foto") },
                                    leadingIcon = { Icon(Icons.Default.Compress, contentDescription = null) },
                                    colors = MenuDefaults.itemColors(textColor = MaterialTheme.colorScheme.onSurface),
                                    onClick = {
                                        showToolsMenu = false
                                        compressTargets = listOf(currentEntry)
                                    }
                                )
                            }
                            if (FileConvertEngine.availableTargetsFor(listOf(currentEntry)).isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("Convert / Ekstrak Audio") },
                                    leadingIcon = { Icon(Icons.Default.SwapHoriz, contentDescription = null) },
                                    colors = MenuDefaults.itemColors(textColor = MaterialTheme.colorScheme.onSurface),
                                    onClick = {
                                        showToolsMenu = false
                                        convertTargets = listOf(currentEntry)
                                    }
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color.White.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = "${pagerState.currentPage + 1} / ${entries.size}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                }

                // Center Transport Controls
                if (exoPlayer != null) {
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        HudCircleButton(
                            icon = Icons.Default.SkipPrevious,
                            description = "Previous",
                            enabled = pagerState.currentPage > 0,
                            onClick = {
                                scope.launch {
                                    pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
                                }
                            }
                        )
                        HudCircleButton(
                            icon = Icons.Default.Replay10,
                            description = "Back 10s",
                            onClick = {
                                exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                            }
                        )
                        IconButton(
                            onClick = {
                                if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                            },
                            modifier = Modifier
                                .size(68.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(36.dp)
                            )
                        }
                        HudCircleButton(
                            icon = Icons.Default.Forward10,
                            description = "Forward 10s",
                            onClick = {
                                val max = if (durationMs > 0) durationMs else Long.MAX_VALUE
                                exoPlayer.seekTo((exoPlayer.currentPosition + 10_000L).coerceAtMost(max))
                            }
                        )
                        HudCircleButton(
                            icon = Icons.Default.SkipNext,
                            description = "Next",
                            enabled = pagerState.currentPage < entries.lastIndex,
                            onClick = {
                                scope.launch {
                                    pagerState.animateScrollToPage((pagerState.currentPage + 1).coerceAtMost(entries.lastIndex))
                                }
                            }
                        )
                    }
                }

                // Bottom Gradient Bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.84f))
                            )
                        )
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    if (exoPlayer != null) {
                        val sliderMax = durationMs.coerceAtLeast(1L).toFloat()
                        Slider(
                            value = positionMs.coerceIn(0L, durationMs.coerceAtLeast(1L)).toFloat(),
                            onValueChange = { target ->
                                positionMs = target.toLong()
                                exoPlayer.seekTo(target.toLong())
                            },
                            valueRange = 0f..sliderMax,
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                            )
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "${formatDurationMs(positionMs)} / ${formatDurationMs(durationMs)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                                modifier = Modifier.weight(1f)
                            )

                            // Speed Pill
                            Box {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = Color.White.copy(alpha = 0.16f),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .clickable { showSpeedMenu = true }
                                ) {
                                    Text(
                                        text = "${playbackSpeed}x",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                                DropdownMenu(
                                    expanded = showSpeedMenu,
                                    onDismissRequest = { showSpeedMenu = false },
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                                ) {
                                    listOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { speed ->
                                        DropdownMenuItem(
                                            text = { Text("${speed}x") },
                                            colors = MenuDefaults.itemColors(
                                                textColor = MaterialTheme.colorScheme.onSurface
                                            ),
                                            onClick = {
                                                playbackSpeed = speed
                                                exoPlayer.setPlaybackSpeed(speed)
                                                showSpeedMenu = false
                                            }
                                        )
                                    }
                                }
                            }

                            if (currentEntry.category == FileCategory.VIDEO) {
                                IconButton(
                                    onClick = {
                                        subtitlePicker.launch(arrayOf("application/x-subrip", "text/vtt", "text/*"))
                                    },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (subtitleUri != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                                            else Color.White.copy(alpha = 0.14f)
                                        )
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Subtitles,
                                        contentDescription = "Subtitles",
                                        tint = Color.White,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = {
                                    isMuted = !isMuted
                                    exoPlayer.volume = if (isMuted) 0f else 1f
                                },
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.14f))
                            ) {
                                Icon(
                                    imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = "Mute",
                                    tint = Color.White,
                                    modifier = Modifier.size(17.dp)
                                )
                            }

                            IconButton(
                                onClick = { isLocked = true },
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.14f))
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = "Lock Screen",
                                    tint = Color.White,
                                    modifier = Modifier.size(17.dp)
                                )
                            }

                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && currentEntry.category == FileCategory.VIDEO) {
                                IconButton(
                                    onClick = {
                                        activity?.enterPictureInPictureMode(
                                            PictureInPictureParams.Builder()
                                                .setAspectRatio(Rational(16, 9))
                                                .build()
                                        )
                                    },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.14f))
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PictureInPictureAlt,
                                        contentDescription = "Picture in Picture",
                                        tint = Color.White,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = currentEntry.path,
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = formatBytes(currentEntry.sizeBytes),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                        }
                    }
                }
            }
        }

        if (compressTargets.isNotEmpty()) {
            PhotoCompressDialog(
                targets = compressTargets,
                onDismiss = { compressTargets = emptyList() },
                onCompleted = { compressTargets = emptyList() }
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
                onCompleted = { convertTargets = emptyList() }
            )
        }
    }
}

@Composable
private fun AudioPreviewCard(name: String) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.padding(32.dp)
    ) {
        Box(
            modifier = Modifier
                .size(120.dp)
                .clip(RoundedCornerShape(32.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.AudioFile,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(64.dp)
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ZoomableImagePage(
    item: FerroFileEntry,
    isActivePage: Boolean,
    isLocked: Boolean,
    isPagerScrolling: Boolean,
    resetToken: Int,
    onScaleChanged: (Float) -> Unit,
    onToggleControls: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val maxImageDimPx = remember(context) {
        val dm = context.resources.displayMetrics
        maxOf(dm.widthPixels, dm.heightPixels).coerceIn(1080, 2048)
    }

    val imageRequest = remember(item.path, item.mtimeEpochSec, context, maxImageDimPx) {
        ImageRequest.Builder(context)
            .data(File(item.path))
            .size(maxImageDimPx, maxImageDimPx)
            .precision(Precision.INEXACT)
            .crossfade(true)
            .memoryCacheKey("viewer_${item.path}_${item.mtimeEpochSec}_$maxImageDimPx")
            .build()
    }

    var scale by remember(item.path) { mutableFloatStateOf(1f) }
    var offsetX by remember(item.path) { mutableFloatStateOf(0f) }
    var offsetY by remember(item.path) { mutableFloatStateOf(0f) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var imageSize by remember(item.path) { mutableStateOf(IntSize.Zero) }
    var isLoading by remember(item.path) { mutableStateOf(true) }
    var activeAnimJob by remember { mutableStateOf<Job?>(null) }

    val latestIsPagerScrolling by rememberUpdatedState(isPagerScrolling)
    val latestOnToggleControls by rememberUpdatedState(onToggleControls)

    fun animateTo(targetScale: Float, targetX: Float, targetY: Float, durationMs: Int = 220) {
        activeAnimJob?.cancel()
        activeAnimJob = scope.launch {
            val startScale = scale
            val startX = offsetX
            val startY = offsetY
            val anim = Animatable(0f)
            anim.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = durationMs, easing = FastOutSlowInEasing)
            ) {
                val t = value
                scale = startScale + (targetScale - startScale) * t
                offsetX = startX + (targetX - startX) * t
                offsetY = startY + (targetY - startY) * t
            }
        }
    }

    LaunchedEffect(isActivePage) {
        if (!isActivePage && (scale != 1f || offsetX != 0f || offsetY != 0f)) {
            activeAnimJob?.cancel()
            scale = 1f
            offsetX = 0f
            offsetY = 0f
        }
    }

    LaunchedEffect(resetToken) {
        if (resetToken > 0 && isActivePage && (scale != 1f || offsetX != 0f || offsetY != 0f)) {
            animateTo(1f, 0f, 0f)
        }
    }

    LaunchedEffect(scale, isActivePage) {
        if (isActivePage) {
            onScaleChanged(scale)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { containerSize = it }
            .pointerInput(item.path, isLocked) {
                if (isLocked) return@pointerInput
                detectTapGestures(
                    onTap = { latestOnToggleControls() },
                    onDoubleTap = { tapOffset ->
                        val targetScale = if (scale > 1.05f) 1f else 2.5f
                        val (targetX, targetY) = if (targetScale <= 1.05f) {
                            0f to 0f
                        } else {
                            val centerX = containerSize.width / 2f
                            val centerY = containerSize.height / 2f
                            val rawX = (centerX - tapOffset.x) * (targetScale - 1f)
                            val rawY = (centerY - tapOffset.y) * (targetScale - 1f)
                            clampImageOffset(rawX, rawY, targetScale, containerSize, imageSize)
                        }
                        animateTo(targetScale, targetX, targetY)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(item.path, isLocked) {
                    if (isLocked) return@pointerInput
                    awaitEachGesture {
                        var zoom = 1f
                        var pan = Offset.Zero
                        var pastTouchSlop = false
                        val touchSlop = viewConfiguration.touchSlop

                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val canceled = event.changes.any { it.isConsumed }
                            val pressedCount = event.changes.count { it.pressed }

                            if (pressedCount >= 2 && !(latestIsPagerScrolling && !pastTouchSlop)) {
                                pastTouchSlop = true
                            }

                            if (!canceled || pressedCount >= 2) {
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()

                                if (!pastTouchSlop) {
                                    zoom *= zoomChange
                                    pan += panChange
                                    val centroidSize = event.calculateCentroidSize(useCurrent = false)
                                    val zoomMotion = abs(1f - zoom) * centroidSize
                                    val panMotion = pan.getDistance()
                                    if ((zoomMotion > touchSlop && !latestIsPagerScrolling) ||
                                        (panMotion > touchSlop && scale > 1.05f)
                                    ) {
                                        pastTouchSlop = true
                                    }
                                }

                                if (pastTouchSlop) {
                                    val shouldHandle = pressedCount >= 2 || scale > 1.05f
                                    if (shouldHandle) {
                                        val centroid = event.calculateCentroid(useCurrent = false)
                                        if (centroid.isSpecified && (zoomChange != 1f || panChange != Offset.Zero)) {
                                            activeAnimJob?.cancel()
                                            val oldScale = scale
                                            val newScale = (oldScale * zoomChange).coerceIn(1f, 5f)
                                            val k = newScale / oldScale
                                            val cx = centroid.x - containerSize.width / 2f
                                            val cy = centroid.y - containerSize.height / 2f
                                            val rawX = offsetX * k + cx * (1f - k) + panChange.x
                                            val rawY = offsetY * k + cy * (1f - k) + panChange.y
                                            val (clampedX, clampedY) = clampImageOffset(
                                                rawX = rawX,
                                                rawY = rawY,
                                                scale = newScale,
                                                containerSize = containerSize,
                                                imageSize = imageSize
                                            )
                                            scale = newScale
                                            offsetX = clampedX
                                            offsetY = clampedY
                                        }
                                        event.changes.forEach {
                                            if (it.positionChanged() || pressedCount >= 2) {
                                                it.consume()
                                            }
                                        }
                                    }
                                }
                            }
                        } while ((!canceled || pressedCount >= 2) && event.changes.any { it.pressed })

                        if (scale <= 1.05f && (scale != 1f || offsetX != 0f || offsetY != 0f)) {
                            animateTo(1f, 0f, 0f, durationMs = 160)
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = imageRequest,
                contentDescription = item.name,
                contentScale = ContentScale.Fit,
                onLoading = { isLoading = true },
                onSuccess = { state ->
                    isLoading = false
                    val img = state.result.image
                    if (img.width > 0 && img.height > 0) {
                        imageSize = IntSize(img.width, img.height)
                    }
                },
                onError = { isLoading = false },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY
                    }
            )
        }

        if (isLoading) {
            CircularProgressIndicator(
                color = Color.White.copy(alpha = 0.75f),
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(32.dp)
            )
        }
    }
}

private fun clampImageOffset(
    rawX: Float,
    rawY: Float,
    scale: Float,
    containerSize: IntSize,
    imageSize: IntSize
): Pair<Float, Float> {
    if (scale <= 1f || containerSize.width <= 0 || containerSize.height <= 0) {
        return 0f to 0f
    }
    val containerW = containerSize.width.toFloat()
    val containerH = containerSize.height.toFloat()

    val (contentW, contentH) = if (imageSize.width > 0 && imageSize.height > 0) {
        val imageRatio = imageSize.width.toFloat() / imageSize.height.toFloat()
        val containerRatio = containerW / containerH
        if (imageRatio > containerRatio) {
            containerW to (containerW / imageRatio)
        } else {
            (containerH * imageRatio) to containerH
        }
    } else {
        containerW to containerH
    }

    val maxOffsetX = ((contentW * scale - containerW) / 2f).coerceAtLeast(0f)
    val maxOffsetY = ((contentH * scale - containerH) / 2f).coerceAtLeast(0f)
    return rawX.coerceIn(-maxOffsetX, maxOffsetX) to rawY.coerceIn(-maxOffsetY, maxOffsetY)
}

@Composable
private fun HudCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.55f))
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (enabled) Color.White else Color.White.copy(alpha = 0.35f),
            modifier = Modifier.size(24.dp)
        )
    }
}

fun formatDurationMs(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSec = ms / 1000L
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}

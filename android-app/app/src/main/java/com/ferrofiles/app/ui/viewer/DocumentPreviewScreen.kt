package com.ferrofiles.app.ui.viewer

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ferrofiles.app.bridge.WhatsAppShareHelper
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.tools.FileConvertEngine
import com.ferrofiles.app.ui.theme.FerroBackground
import com.ferrofiles.app.ui.tools.FileConvertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val TEXT_MIN_SP = 10f
private const val TEXT_MAX_SP = 28f
private const val TEXT_DEFAULT_SP = 14f
private const val PDF_PAGE_CHUNK_SIZE = 40
private const val PDF_MAX_PAGE_WIDTH_PX = 1600
private const val PDF_MAX_PAGE_HEIGHT_PX = 2400

/**
 * Built-in Document & Text Previewer + Editor (PRD §5.5):
 * - Uses Android's `PdfRenderer` for lightweight on-demand PDF rendering with pinch/pan/double-tap zoom.
 * - Supports reading & editing `.txt`, `.md`, `.json`, `.xml`, `.csv`, `.log`, etc. with font-size zoom.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentPreviewScreen(
    entry: FerroFileEntry,
    onOpenFerroDrop: (List<FerroFileEntry>) -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isPdf = entry.extension.equals("pdf", ignoreCase = true)

    var isEditing by remember { mutableStateOf(false) }
    var textContent by remember(entry.path) { mutableStateOf("Loading...") }
    var isLoaded by remember(entry.path) { mutableStateOf(false) }
    var textFontSizeSp by remember(entry.path) { mutableFloatStateOf(TEXT_DEFAULT_SP) }
    var convertTargets by remember { mutableStateOf<List<FerroFileEntry>>(emptyList()) }

    BackHandler {
        when {
            convertTargets.isNotEmpty() -> convertTargets = emptyList()
            isEditing -> isEditing = false
            else -> onBack()
        }
    }

    LaunchedEffect(entry.path, isPdf) {
        if (!isPdf) {
            val file = File(entry.path)
            textContent = withContext(Dispatchers.IO) {
                if (!file.exists() || !file.canRead()) {
                    "Unable to read file: ${file.absolutePath}"
                } else {
                    val maxChars = 256 * 1024
                    file.bufferedReader().use { reader ->
                        val buffer = CharArray(maxChars)
                        val read = reader.read(buffer, 0, maxChars)
                        if (read <= 0) "" else String(buffer, 0, read)
                    }
                }
            }
            isLoaded = fileReadable(file)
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
                    title = {
                        Text(
                            text = if (isEditing) "Editing • ${entry.name}" else entry.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            if (isEditing) isEditing = false else onBack()
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        if (!isPdf && !isEditing) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.78f),
                                modifier = Modifier.padding(end = 4.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(topStartPercent = 50, bottomStartPercent = 50))
                                            .clickable(enabled = textFontSizeSp > TEXT_MIN_SP) {
                                                textFontSizeSp = (textFontSizeSp - 2f).coerceIn(TEXT_MIN_SP, TEXT_MAX_SP)
                                            }
                                            .semantics { contentDescription = "Decrease font size" }
                                            .padding(horizontal = 9.dp, vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "A-",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (textFontSizeSp > TEXT_MIN_SP) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                                            }
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(topEndPercent = 50, bottomEndPercent = 50))
                                            .clickable(enabled = textFontSizeSp < TEXT_MAX_SP) {
                                                textFontSizeSp = (textFontSizeSp + 2f).coerceIn(TEXT_MIN_SP, TEXT_MAX_SP)
                                            }
                                            .semantics { contentDescription = "Increase font size" }
                                            .padding(horizontal = 9.dp, vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "A+",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (textFontSizeSp < TEXT_MAX_SP) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        if (!isPdf && isLoaded) {
                            if (isEditing) {
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            FerroCoreBridge.writeTextFile(entry.path, textContent)
                                                .onSuccess {
                                                    isEditing = false
                                                    Toast.makeText(context, "Saved", Toast.LENGTH_SHORT).show()
                                                }
                                                .onFailure {
                                                    Toast.makeText(
                                                        context,
                                                        "Save failed: ${it.localizedMessage}",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.Save, contentDescription = "Save")
                                }
                            } else {
                                IconButton(onClick = { isEditing = true }) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit")
                                }
                            }
                        }
                        if (!isEditing && FileConvertEngine.availableTargetsFor(listOf(entry)).isNotEmpty()) {
                            IconButton(onClick = { convertTargets = listOf(entry) }) {
                                Icon(
                                    Icons.Default.SwapHoriz,
                                    contentDescription = "Convert"
                                )
                            }
                        }
                        if (!isEditing) {
                            IconButton(onClick = { onOpenFerroDrop(listOf(entry)) }) {
                                Icon(
                                    Icons.Default.WifiTethering,
                                    contentDescription = "Wi-Fi Share"
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                FerroCoreBridge.shareFiles(context, listOf(entry))
                            }
                        ) {
                            Icon(
                                Icons.Default.Share,
                                contentDescription = "Share"
                            )
                        }
                        IconButton(
                            onClick = {
                                WhatsAppShareHelper.sendToWhatsApp(
                                    context = context,
                                    entries = listOf(entry),
                                    mode = WhatsAppShareHelper.SendMode.AS_DOCUMENT
                                )
                            }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send to WhatsApp as Document"
                            )
                        }
                    }
                )
            }
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                if (isPdf) {
                    PdfPreviewContent(file = File(entry.path))
                } else if (isEditing) {
                    OutlinedTextField(
                        value = textContent,
                        onValueChange = { textContent = it },
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = MaterialTheme.colorScheme.onSurface,
                            unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                            cursorColor = MaterialTheme.colorScheme.primary
                        )
                    )
                } else {
                    val textScrollState = rememberScrollState()
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(entry.path) {
                                awaitEachGesture {
                                    awaitFirstDown(
                                        requireUnconsumed = false,
                                        pass = PointerEventPass.Initial
                                    )
                                    do {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val pressedCount = event.changes.count { it.pressed }
                                        if (pressedCount >= 2) {
                                            val zoomChange = event.calculateZoom()
                                            if (zoomChange != 1f) {
                                                textFontSizeSp = (textFontSizeSp * zoomChange)
                                                    .coerceIn(TEXT_MIN_SP, TEXT_MAX_SP)
                                            }
                                            event.changes.forEach { it.consume() }
                                        }
                                    } while (event.changes.any { it.pressed })
                                }
                            }
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(textScrollState)
                                .padding(16.dp)
                        ) {
                            Text(
                                text = textContent.ifEmpty { "(Empty file)" },
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = textFontSizeSp.sp,
                                    lineHeight = (textFontSizeSp * 1.45f).sp
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        AnimatedVisibility(
                            visible = abs(textFontSizeSp - TEXT_DEFAULT_SP) > 0.5f,
                            enter = fadeIn(),
                            exit = fadeOut(),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(16.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = Color(0xFF111827).copy(alpha = 0.86f),
                                shadowElevation = 4.dp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { textFontSizeSp = TEXT_DEFAULT_SP }
                            ) {
                                Text(
                                    text = "${textFontSizeSp.roundToInt()} sp • Reset",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (convertTargets.isNotEmpty()) {
        val outDir = remember(convertTargets) {
            File(entry.path).parent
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

private fun fileReadable(file: File): Boolean = file.exists() && file.canRead() && file.canWrite()

private class PdfRendererHolder(
    val pfd: ParcelFileDescriptor,
    val renderer: PdfRenderer
) {
    val lock = Any()

    @Volatile
    var isClosed: Boolean = false

    fun closeSafely() {
        synchronized(lock) {
            if (!isClosed) {
                isClosed = true
                runCatching { renderer.close() }
                runCatching { pfd.close() }
            }
        }
    }
}

@Composable
private fun PdfPreviewContent(file: File) {
    val scope = rememberCoroutineScope()
    var errorMsg by remember(file.absolutePath) { mutableStateOf<String?>(null) }

    val rendererHolder = remember(file.absolutePath) {
        runCatching {
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(pfd)
            PdfRendererHolder(pfd, renderer)
        }.onFailure {
            errorMsg = "Cannot open PDF: ${it.localizedMessage}"
        }.getOrNull()
    }

    val pdfMutex = remember(file.absolutePath) { Mutex() }
    val bitmapCache = remember(file.absolutePath) {
        val maxHeapKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        val cacheSizeKb = (maxHeapKb / 6).coerceIn(32 * 1024, 96 * 1024)
        object : LruCache<Int, Bitmap>(cacheSizeKb) {
            override fun sizeOf(key: Int, value: Bitmap): Int = value.byteCount / 1024
        }
    }

    DisposableEffect(rendererHolder) {
        onDispose {
            bitmapCache.evictAll()
            rendererHolder?.closeSafely()
        }
    }

    val totalPages = remember(rendererHolder) {
        rendererHolder?.let { holder ->
            synchronized(holder.lock) {
                if (holder.isClosed) 0 else holder.renderer.pageCount
            }
        } ?: 0
    }

    var chunkStart by remember(file.absolutePath) { mutableIntStateOf(0) }
    val chunkEnd = minOf(chunkStart + PDF_PAGE_CHUNK_SIZE, totalPages)
    val chunkPageCount = (chunkEnd - chunkStart).coerceAtLeast(0)
    var chunkPageSizes by remember(file.absolutePath, chunkStart) {
        mutableStateOf<List<Pair<Int, Int>>>(emptyList())
    }

    val listState = rememberLazyListState()
    var scale by remember(file.absolutePath) { mutableFloatStateOf(1f) }
    var offsetX by remember(file.absolutePath) { mutableFloatStateOf(0f) }
    var offsetY by remember(file.absolutePath) { mutableFloatStateOf(0f) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var activeAnimJob by remember { mutableStateOf<Job?>(null) }

    fun animateZoomTo(targetScale: Float, targetX: Float, targetY: Float, durationMs: Int = 220) {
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

    LaunchedEffect(rendererHolder, chunkStart) {
        val holder = rendererHolder ?: return@LaunchedEffect
        chunkPageSizes = pdfMutex.withLock {
            withContext(Dispatchers.IO) {
                synchronized(holder.lock) {
                    if (holder.isClosed) {
                        emptyList()
                    } else {
                        (chunkStart until chunkEnd).map { idx ->
                            holder.renderer.openPage(idx).use { page ->
                                page.width.coerceAtLeast(1) to page.height.coerceAtLeast(1)
                            }
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(chunkStart) {
        listState.scrollToItem(0)
        activeAnimJob?.cancel()
        scale = 1f
        offsetX = 0f
        offsetY = 0f
    }

    val currentVisiblePage by remember(chunkStart, totalPages) {
        derivedStateOf {
            if (totalPages <= 0) 0 else (chunkStart + listState.firstVisibleItemIndex + 1).coerceIn(1, totalPages)
        }
    }

    if (errorMsg != null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(errorMsg.orEmpty(), color = MaterialTheme.colorScheme.error)
        }
    } else {
        Column(modifier = Modifier.fillMaxSize()) {
            // Clear Page Count Header (+ 40-page chunk controls when PDF > 40 pages)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = when {
                            totalPages == 0 -> "0 pages"
                            totalPages <= PDF_PAGE_CHUNK_SIZE -> {
                                val unit = if (totalPages == 1) "page" else "pages"
                                "Page $currentVisiblePage of $totalPages ($totalPages $unit)"
                            }
                            else -> "Page $currentVisiblePage of $totalPages • Showing ${chunkStart + 1}–$chunkEnd"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (totalPages > PDF_PAGE_CHUNK_SIZE) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.primary.copy(
                                    alpha = if (chunkStart > 0) 0.16f else 0.06f
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable(enabled = chunkStart > 0) {
                                        chunkStart = (chunkStart - PDF_PAGE_CHUNK_SIZE).coerceAtLeast(0)
                                    }
                            ) {
                                Text(
                                    text = "Prev",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (chunkStart > 0) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                                    },
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.primary.copy(
                                    alpha = if (chunkEnd < totalPages) 0.16f else 0.06f
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable(enabled = chunkEnd < totalPages) {
                                        chunkStart = chunkEnd
                                    }
                            ) {
                                Text(
                                    text = "Next",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (chunkEnd < totalPages) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                                    },
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Zoomable PDF Viewport
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds()
                    .background(Color(0xFFE5E7EB))
                    .onSizeChanged { viewportSize = it }
                    .pointerInput(file.absolutePath) {
                        detectTapGestures(
                            onDoubleTap = { tapOffset ->
                                val targetScale = if (scale > 1.05f) 1f else 2.2f
                                val (targetX, targetY) = if (targetScale <= 1.05f) {
                                    0f to 0f
                                } else {
                                    val centerX = viewportSize.width / 2f
                                    val centerY = viewportSize.height / 2f
                                    val rawX = (centerX - tapOffset.x) * (targetScale - 1f)
                                    val rawY = (centerY - tapOffset.y) * (targetScale - 1f)
                                    clampPdfOffset(rawX, rawY, targetScale, viewportSize)
                                }
                                animateZoomTo(targetScale, targetX, targetY)
                            }
                        )
                    }
                    .pointerInput(file.absolutePath) {
                        awaitEachGesture {
                            var zoom = 1f
                            var pan = Offset.Zero
                            var pastTouchSlop = false
                            val touchSlop = viewConfiguration.touchSlop

                            awaitFirstDown(
                                requireUnconsumed = false,
                                pass = PointerEventPass.Initial
                            )
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val canceled = event.changes.any { it.isConsumed }
                                val pressedCount = event.changes.count { it.pressed }

                                if (pressedCount >= 2) {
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
                                        if (zoomMotion > touchSlop || (panMotion > touchSlop && scale > 1.05f)) {
                                            pastTouchSlop = true
                                        }
                                    }

                                    if (pastTouchSlop && (pressedCount >= 2 || scale > 1.05f)) {
                                        val centroid = event.calculateCentroid(useCurrent = false)
                                        if (centroid.isSpecified && (zoomChange != 1f || panChange != Offset.Zero)) {
                                            activeAnimJob?.cancel()
                                            val oldScale = scale
                                            val newScale = (oldScale * zoomChange).coerceIn(1f, 4f)
                                            val k = newScale / oldScale
                                            val cx = centroid.x - viewportSize.width / 2f
                                            val cy = centroid.y - viewportSize.height / 2f
                                            val rawX = offsetX * k + cx * (1f - k) + panChange.x
                                            val rawY = offsetY * k + cy * (1f - k) + panChange.y
                                            val (clampedX, clampedY) = clampPdfOffset(
                                                rawX, rawY, newScale, viewportSize
                                            )
                                            val overflowY = rawY - clampedY
                                            scale = newScale
                                            offsetX = clampedX
                                            offsetY = clampedY
                                            if (pressedCount == 1 && abs(overflowY) > 0.5f && newScale > 1.05f) {
                                                listState.dispatchRawDelta(-overflowY / newScale)
                                            }
                                        }
                                        event.changes.forEach {
                                            if (it.positionChanged() || pressedCount >= 2) {
                                                it.consume()
                                            }
                                        }
                                    }
                                }
                            } while ((!canceled || pressedCount >= 2) && event.changes.any { it.pressed })

                            if (scale <= 1.05f && (scale != 1f || offsetX != 0f || offsetY != 0f)) {
                                animateZoomTo(1f, 0f, 0f, durationMs = 160)
                            }
                        }
                    }
            ) {
                when {
                    totalPages == 0 -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "PDF has no pages",
                                color = Color(0xFF4B5563),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                    chunkPageSizes.size != chunkPageCount -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    else -> {
                        LazyColumn(
                            state = listState,
                            userScrollEnabled = scale <= 1.05f,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                    translationX = offsetX
                                    translationY = offsetY
                                },
                            contentPadding = PaddingValues(
                                start = 12.dp,
                                top = 12.dp,
                                end = 12.dp,
                                bottom = 76.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(
                                count = chunkPageCount,
                                key = { localIdx -> chunkStart + localIdx }
                            ) { localIdx ->
                                val pageIndex = chunkStart + localIdx
                                val (pagePtW, pagePtH) = chunkPageSizes[localIdx]
                                val aspect = (pagePtW.toFloat() / pagePtH.toFloat()).coerceIn(0.25f, 4f)
                                var renderedBitmap by remember(file.absolutePath, pageIndex) {
                                    mutableStateOf(bitmapCache.get(pageIndex))
                                }

                                LaunchedEffect(rendererHolder, pageIndex) {
                                    if (renderedBitmap == null && rendererHolder != null) {
                                        renderedBitmap = renderPdfPageSafe(
                                            holder = rendererHolder,
                                            pageIndex = pageIndex,
                                            cache = bitmapCache,
                                            mutex = pdfMutex
                                        )
                                    }
                                }

                                Surface(
                                    color = Color.White,
                                    shadowElevation = 2.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(aspect)
                                ) {
                                    val bmp = renderedBitmap
                                    if (bmp != null) {
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = "PDF Page ${pageIndex + 1}",
                                            contentScale = ContentScale.FillWidth,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier.fillMaxSize(),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "Page ${pageIndex + 1}",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = Color(0xFF9CA3AF)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Compact One-Handed Floating Zoom Pill (- / 1.0x / +)
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = Color(0xFF111827).copy(alpha = 0.88f),
                            shadowElevation = 6.dp,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 16.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {}
                                )
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            ) {
                                IconButton(
                                    onClick = {
                                        val nextScale = (scale - 0.5f).coerceIn(1f, 4f)
                                        if (nextScale <= 1.05f) {
                                            animateZoomTo(1f, 0f, 0f)
                                        } else {
                                            val (cx, cy) = clampPdfOffset(offsetX, offsetY, nextScale, viewportSize)
                                            animateZoomTo(nextScale, cx, cy)
                                        }
                                    },
                                    enabled = scale > 1.05f,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Remove,
                                        contentDescription = "Zoom Out",
                                        tint = if (scale > 1.05f) Color.White else Color.White.copy(alpha = 0.35f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .clickable(enabled = scale > 1.05f) {
                                            animateZoomTo(1f, 0f, 0f)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = String.format(Locale.US, "%.1fx", scale),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        val nextScale = (scale + 0.5f).coerceIn(1f, 4f)
                                        val (cx, cy) = clampPdfOffset(offsetX, offsetY, nextScale, viewportSize)
                                        animateZoomTo(nextScale, cx, cy)
                                    },
                                    enabled = scale < 3.99f,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = "Zoom In",
                                        tint = if (scale < 3.99f) Color.White else Color.White.copy(alpha = 0.35f),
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

private suspend fun renderPdfPageSafe(
    holder: PdfRendererHolder,
    pageIndex: Int,
    cache: LruCache<Int, Bitmap>,
    mutex: Mutex
): Bitmap? {
    cache.get(pageIndex)?.let { return it }
    return mutex.withLock {
        cache.get(pageIndex)?.let { return@withLock it }
        withContext(Dispatchers.IO) {
            synchronized(holder.lock) {
                if (holder.isClosed) return@withContext null
                runCatching {
                    holder.renderer.openPage(pageIndex).use { page ->
                        val rawW = page.width.coerceAtLeast(1)
                        val rawH = page.height.coerceAtLeast(1)
                        val scaleByWidth = PDF_MAX_PAGE_WIDTH_PX.toFloat() / rawW.toFloat()
                        val scaleByHeight = PDF_MAX_PAGE_HEIGHT_PX.toFloat() / rawH.toFloat()
                        val renderScale = minOf(scaleByWidth, scaleByHeight, 4f)
                        val targetW = (rawW * renderScale).toInt().coerceIn(1, PDF_MAX_PAGE_WIDTH_PX)
                        val targetH = (rawH * renderScale).toInt().coerceIn(1, PDF_MAX_PAGE_HEIGHT_PX)
                        val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        cache.put(pageIndex, bmp)
                        bmp
                    }
                }.getOrNull()
            }
        }
    }
}

private fun clampPdfOffset(
    rawX: Float,
    rawY: Float,
    scale: Float,
    viewportSize: IntSize
): Pair<Float, Float> {
    if (scale <= 1f || viewportSize.width <= 0 || viewportSize.height <= 0) {
        return 0f to 0f
    }
    val maxOffsetX = ((viewportSize.width * (scale - 1f)) / 2f).coerceAtLeast(0f)
    val maxOffsetY = ((viewportSize.height * (scale - 1f)) / 2f).coerceAtLeast(0f)
    return rawX.coerceIn(-maxOffsetX, maxOffsetX) to rawY.coerceIn(-maxOffsetY, maxOffsetY)
}

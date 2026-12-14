package com.ferrofiles.app.ui.share

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.net.Uri
import android.provider.Settings
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ferrofiles.app.ui.components.FerroGlassCard
import com.ferrofiles.app.ui.theme.FerroBackground
import com.ferrofiles.app.ui.theme.LocalFerroTheme
import com.ferrofiles.app.ui.theme.RoseAccent
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private const val QR_SCAN_DEBOUNCE_MS = 2000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartQrScannerSheet(
    onDismiss: () -> Unit,
    onQrDetected: (String) -> Unit,
    initialManualText: String = "",
    errorMessage: String? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val clipboard = LocalClipboardManager.current
    val tokens = LocalFerroTheme.current

    BackHandler(onBack = onDismiss)

    var hasCameraPermission by remember {
        mutableStateOf(hasCameraPermission(context))
    }
    var permissionRequestedOnce by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    var hasFlashUnit by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var manualInput by remember(initialManualText) { mutableStateOf(initialManualText) }

    val lastScannedText = remember { mutableStateOf<String?>(null) }
    val lastScannedAtMs = remember { mutableLongStateOf(0L) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        permissionRequestedOnce = true
        if (!granted) {
            torchEnabled = false
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission && !permissionRequestedOnce) {
            permissionRequestedOnce = true
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasCameraPermission = hasCameraPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(boundCamera, torchEnabled) {
        val cam = boundCamera ?: return@LaunchedEffect
        if (cam.cameraInfo.hasFlashUnit()) {
            runCatching { cam.cameraControl.enableTorch(torchEnabled) }
        }
    }

    val handleDetectedPayload: (String) -> Unit = remember(onQrDetected) {
        { rawPayload ->
            val trimmed = rawPayload.trim()
            if (trimmed.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val samePayload = lastScannedText.value == trimmed
                if (!samePayload || (now - lastScannedAtMs.longValue) >= QR_SCAN_DEBOUNCE_MS) {
                    lastScannedText.value = trimmed
                    lastScannedAtMs.longValue = now
                    onQrDetected(trimmed)
                }
            }
        }
    }

    // Consume all pointer events so background FerroDropScreen cannot be tapped through modal
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {}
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
                            navigationIconContentColor = MaterialTheme.colorScheme.onBackground
                        ),
                        navigationIcon = {
                            IconButton(onClick = onDismiss) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Tutup Pemindai QR"
                                )
                            }
                        },
                        title = {
                            Column {
                                Text(
                                    text = "Pindai QR FerroDrop",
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
                                        text = "Smart Auto • Kamera & Link Manual",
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
                            if (hasCameraPermission && cameraError == null) {
                                IconButton(
                                    onClick = {
                                        if (hasFlashUnit) {
                                            torchEnabled = !torchEnabled
                                        } else {
                                            Toast.makeText(
                                                context,
                                                "Lampu kilat tidak tersedia di kamera ini",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (torchEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff,
                                        contentDescription = if (torchEnabled) "Matikan Senter" else "Nyalakan Senter",
                                        tint = if (torchEnabled) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                        }
                    )
                }
            ) { innerPadding ->
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    val compactHeight = maxHeight < 430.dp
                    val columnModifier = if (compactHeight) {
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                    } else {
                        Modifier.fillMaxSize()
                    }

                    Column(
                        modifier = columnModifier,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val cameraCardModifier = if (compactHeight) {
                            Modifier
                                .fillMaxWidth()
                                .height(220.dp)
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        }

                        FerroGlassCard(
                            modifier = cameraCardModifier,
                            shape = RoundedCornerShape(24.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(24.dp))
                            ) {
                                when {
                                    !hasCameraPermission -> {
                                        CameraPermissionPrompt(
                                            onRequestPermission = {
                                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                            },
                                            onOpenSettings = {
                                                runCatching {
                                                    val intent = Intent(
                                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                        Uri.fromParts("package", context.packageName, null)
                                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    context.startActivity(intent)
                                                }
                                            }
                                        )
                                    }

                                    cameraError != null -> {
                                        CameraUnavailableNotice(
                                            message = cameraError.orEmpty(),
                                            onRetry = { cameraError = null }
                                        )
                                    }

                                    else -> {
                                        CameraXQrPreview(
                                            onQrDecoded = handleDetectedPayload,
                                            onCameraBound = { camera ->
                                                boundCamera = camera
                                                hasFlashUnit = camera.cameraInfo.hasFlashUnit()
                                                if (!hasFlashUnit) {
                                                    torchEnabled = false
                                                }
                                            },
                                            onCameraUnbound = {
                                                boundCamera = null
                                                hasFlashUnit = false
                                                torchEnabled = false
                                            },
                                            onCameraError = { err ->
                                                cameraError = err
                                            }
                                        )

                                        QrViewfinderOverlay(
                                            accentColor = tokens.primaryGlow,
                                            torchEnabled = torchEnabled,
                                            hasFlashUnit = hasFlashUnit,
                                            onToggleTorch = {
                                                if (hasFlashUnit) {
                                                    torchEnabled = !torchEnabled
                                                } else {
                                                    Toast.makeText(
                                                        context,
                                                        "Lampu kilat tidak tersedia di kamera ini",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        if (!errorMessage.isNullOrBlank()) {
                            FerroGlassCard(shape = RoundedCornerShape(14.dp)) {
                                Text(
                                    text = errorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = RoseAccent,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                )
                            }
                        }

                        // Manual Link / QR Payload Fallback Card
                        FerroGlassCard(shape = RoundedCornerShape(20.dp)) {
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
                                        imageVector = Icons.Default.Link,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Tempel Link / Kode QR FerroDrop",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                OutlinedTextField(
                                    value = manualInput,
                                    onValueChange = { manualInput = it },
                                    placeholder = {
                                        Text(
                                            text = "http://192.168.x.x:8765 atau kode QR FerroDrop",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        fontFamily = FontFamily.Monospace
                                    ),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Uri,
                                        imeAction = ImeAction.Done
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onDone = {
                                            val trimmed = manualInput.trim()
                                            if (trimmed.isNotEmpty()) {
                                                onQrDetected(trimmed)
                                            }
                                        }
                                    ),
                                    trailingIcon = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (manualInput.isNotEmpty()) {
                                                IconButton(onClick = { manualInput = "" }) {
                                                    Icon(
                                                        imageVector = Icons.Default.Close,
                                                        contentDescription = "Hapus teks",
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                            IconButton(
                                                onClick = {
                                                    val clip = clipboard.getText()?.text?.trim()
                                                    if (!clip.isNullOrEmpty()) {
                                                        manualInput = clip
                                                    } else {
                                                        Toast.makeText(
                                                            context,
                                                            "Papan klip kosong",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.ContentPaste,
                                                    contentDescription = "Tempel dari Papan Klip",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    },
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                                        unfocusedBorderColor = tokens.cardBorder
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Button(
                                    onClick = {
                                        val trimmed = manualInput.trim()
                                        if (trimmed.isNotEmpty()) {
                                            onQrDetected(trimmed)
                                        }
                                    },
                                    enabled = manualInput.isNotBlank(),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.QrCodeScanner,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Hubungkan",
                                        fontWeight = FontWeight.SemiBold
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
private fun CameraXQrPreview(
    onQrDecoded: (String) -> Unit,
    onCameraBound: (Camera) -> Unit,
    onCameraUnbound: () -> Unit,
    onCameraError: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val currentOnQrDecoded by rememberUpdatedState(onQrDecoded)
    val currentOnCameraBound by rememberUpdatedState(onCameraBound)
    val currentOnCameraUnbound by rememberUpdatedState(onCameraUnbound)
    val currentOnCameraError by rememberUpdatedState(onCameraError)
    val previewView = remember(context) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner, previewView) {
        val disposed = AtomicBoolean(false)
        val analysisExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "FerroDrop-QrAnalyzer").apply { isDaemon = true }
        }
        val qrReader = createQrMultiFormatReader()
        var scratchYBuffer: ByteArray? = null
        var boundProvider: ProcessCameraProvider? = null

        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener(
            {
                if (disposed.get()) return@addListener
                runCatching {
                    val provider = cameraProviderFuture.get()
                    if (disposed.get()) return@runCatching
                    boundProvider = provider

                    val selector = when {
                        provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) ->
                            CameraSelector.DEFAULT_BACK_CAMERA
                        provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) ->
                            CameraSelector.DEFAULT_FRONT_CAMERA
                        else -> throw IllegalStateException("Tidak ada kamera tersedia di perangkat ini.")
                    }

                    val preview = Preview.Builder()
                        .build()
                        .also { it.surfaceProvider = previewView.surfaceProvider }

                    val resolutionSelector = ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(1280, 720),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                            )
                        )
                        .build()

                    val imageAnalysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                        .setResolutionSelector(resolutionSelector)
                        .build()

                    imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                        try {
                            if (disposed.get()) return@setAnalyzer
                            val decoded = decodeQrFromImageProxy(
                                imageProxy = imageProxy,
                                reader = qrReader,
                                reuseBuffer = scratchYBuffer,
                                onBufferAllocated = { scratchYBuffer = it }
                            )
                            if (!decoded.isNullOrBlank() && !disposed.get()) {
                                mainExecutor.execute {
                                    if (!disposed.get()) {
                                        currentOnQrDecoded(decoded)
                                    }
                                }
                            }
                        } finally {
                            imageProxy.close()
                        }
                    }

                    provider.unbindAll()
                    val camera = provider.bindToLifecycle(
                        lifecycleOwner,
                        selector,
                        preview,
                        imageAnalysis
                    )
                    currentOnCameraBound(camera)
                }.onFailure { err ->
                    currentOnCameraError(
                        err.localizedMessage?.takeIf { it.isNotBlank() }
                            ?: "Kamera tidak dapat dibuka. Gunakan tempel link manual di bawah."
                    )
                }
            },
            mainExecutor
        )

        onDispose {
            disposed.set(true)
            currentOnCameraUnbound()
            runCatching { boundProvider?.unbindAll() }
            runCatching { analysisExecutor.shutdownNow() }
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun QrViewfinderOverlay(
    accentColor: Color,
    torchEnabled: Boolean,
    hasFlashUnit: Boolean,
    onToggleTorch: () -> Unit
) {
    val tokens = LocalFerroTheme.current
    Box(modifier = Modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val boxSize = (minOf(size.width, size.height) * 0.64f).coerceAtLeast(120f)
            val left = (size.width - boxSize) / 2f
            val top = (size.height - boxSize) / 2f
            val right = left + boxSize
            val bottom = top + boxSize
            val corner = 26f
            val strokeWidth = 5.dp.toPx()

            // Subtle dark scrim around viewfinder window
            val scrim = Color.Black.copy(alpha = 0.38f)
            drawRect(color = scrim, topLeft = Offset.Zero, size = androidx.compose.ui.geometry.Size(size.width, top))
            drawRect(
                color = scrim,
                topLeft = Offset(0f, bottom),
                size = androidx.compose.ui.geometry.Size(size.width, size.height - bottom)
            )
            drawRect(
                color = scrim,
                topLeft = Offset(0f, top),
                size = androidx.compose.ui.geometry.Size(left, boxSize)
            )
            drawRect(
                color = scrim,
                topLeft = Offset(right, top),
                size = androidx.compose.ui.geometry.Size(size.width - right, boxSize)
            )

            drawRoundRect(
                color = Color.White.copy(alpha = 0.28f),
                topLeft = Offset(left, top),
                size = androidx.compose.ui.geometry.Size(boxSize, boxSize),
                cornerRadius = CornerRadius(18f, 18f),
                style = Stroke(width = 1.5.dp.toPx())
            )

            val brackets = Path().apply {
                // Top-left
                moveTo(left, top + corner)
                lineTo(left, top)
                lineTo(left + corner, top)
                // Top-right
                moveTo(right - corner, top)
                lineTo(right, top)
                lineTo(right, top + corner)
                // Bottom-right
                moveTo(right, bottom - corner)
                lineTo(right, bottom)
                lineTo(right - corner, bottom)
                // Bottom-left
                moveTo(left + corner, bottom)
                lineTo(left, bottom)
                lineTo(left, bottom - corner)
            }
            drawPath(
                path = brackets,
                color = accentColor,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
            )
        }

        // Floating torch toggle pill in viewfinder top-right
        Surface(
            onClick = onToggleTorch,
            shape = RoundedCornerShape(999.dp),
            color = if (torchEnabled) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.90f)
            } else {
                Color.Black.copy(alpha = 0.56f)
            },
            border = BorderStroke(
                width = 1.dp,
                color = if (torchEnabled) Color.White.copy(alpha = 0.65f) else tokens.cardBorder
            ),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = if (torchEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = when {
                        !hasFlashUnit -> "Senter (N/A)"
                        torchEnabled -> "Senter Nyala"
                        else -> "Senter"
                    },
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(999.dp),
            color = Color.Black.copy(alpha = 0.58f),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.20f)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(14.dp)
        ) {
            Text(
                text = "Arahkan kamera ke QR FerroDrop atau Wi-Fi",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
            )
        }
    }
}

@Composable
private fun CameraPermissionPrompt(
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val tokens = LocalFerroTheme.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.CameraAlt,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp)
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = "Izin Kamera Diperlukan",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Berikan izin kamera untuk memindai QR FerroDrop secara otomatis, atau tempel tautan/kode secara manual di bawah.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(16.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onRequestPermission,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text("Izinkan Kamera", fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = onOpenSettings,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, tokens.cardBorder),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("Pengaturan")
            }
        }
    }
}

@Composable
private fun CameraUnavailableNotice(
    message: String,
    onRetry: () -> Unit
) {
    val tokens = LocalFerroTheme.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Default.QrCodeScanner,
            contentDescription = null,
            tint = RoseAccent,
            modifier = Modifier.size(36.dp)
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Kamera Tidak Dapat Dibuka",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(14.dp))
        OutlinedButton(
            onClick = onRetry,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, tokens.cardBorder)
        ) {
            Text("Coba Lagi")
        }
    }
}

private fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

internal fun createQrMultiFormatReader(): MultiFormatReader =
    MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.CHARACTER_SET to "UTF-8"
            )
        )
    }

private inline fun decodeQrFromImageProxy(
    imageProxy: ImageProxy,
    reader: MultiFormatReader,
    reuseBuffer: ByteArray?,
    onBufferAllocated: (ByteArray) -> Unit
): String? {
    if (imageProxy.format != ImageFormat.YUV_420_888 || imageProxy.planes.isEmpty()) {
        return null
    }
    val width = imageProxy.width
    val height = imageProxy.height
    if (width <= 0 || height <= 0) return null

    val yPlane = imageProxy.planes[0]
    val yBytes = extractYPlaneBytes(
        buffer = yPlane.buffer,
        width = width,
        height = height,
        rowStride = yPlane.rowStride,
        pixelStride = yPlane.pixelStride,
        reuseBuffer = reuseBuffer
    )
    if (yBytes.size < width * height) return null
    if (yBytes !== reuseBuffer) {
        onBufferAllocated(yBytes)
    }

    val crop = imageProxy.cropRect
    val cropLeft = if (crop.width() > 0 && crop.height() > 0) crop.left else 0
    val cropTop = if (crop.width() > 0 && crop.height() > 0) crop.top else 0
    val cropWidth = if (crop.width() > 0 && crop.height() > 0) crop.width() else width
    val cropHeight = if (crop.width() > 0 && crop.height() > 0) crop.height() else height

    return decodeQrFromLuminance(
        yBytes = yBytes,
        dataWidth = width,
        dataHeight = height,
        cropLeft = cropLeft,
        cropTop = cropTop,
        cropWidth = cropWidth,
        cropHeight = cropHeight,
        reader = reader
    )
}

/**
 * Extracts a tightly packed row-major Y luminance array (`width * height`) from a
 * `YUV_420_888` Y-plane [ByteBuffer], handling arbitrary [rowStride] padding and
 * [pixelStride] without over-reading past the final unpadded row.
 * Pure JVM-testable helper.
 */
internal fun extractYPlaneBytes(
    buffer: ByteBuffer,
    width: Int,
    height: Int,
    rowStride: Int,
    pixelStride: Int,
    reuseBuffer: ByteArray? = null
): ByteArray {
    if (width <= 0 || height <= 0 || rowStride <= 0 || pixelStride <= 0) return ByteArray(0)
    val requiredSize = width.toLong() * height.toLong()
    if (requiredSize > Int.MAX_VALUE) return ByteArray(0)
    val outSize = requiredSize.toInt()

    val maxIndex = (height - 1).toLong() * rowStride.toLong() + (width - 1).toLong() * pixelStride.toLong()
    val limit = buffer.limit()
    if (maxIndex >= limit.toLong()) return ByteArray(0)

    val out = if (reuseBuffer != null && reuseBuffer.size == outSize) reuseBuffer else ByteArray(outSize)
    val dup = buffer.duplicate()

    if (pixelStride == 1) {
        if (rowStride == width) {
            dup.position(0)
            dup.get(out, 0, outSize)
        } else {
            for (row in 0 until height) {
                dup.position(row * rowStride)
                dup.get(out, row * width, width)
            }
        }
    } else {
        for (row in 0 until height) {
            val rowStart = row * rowStride
            val outStart = row * width
            for (col in 0 until width) {
                out[outStart + col] = dup.get(rowStart + col * pixelStride)
            }
        }
    }
    return out
}

/**
 * Decodes a QR code from tightly packed Y luminance bytes via ZXing
 * [PlanarYUVLuminanceSource] -> [HybridBinarizer] -> [MultiFormatReader].
 * Falls back once to an inverted luminance pass for light-on-dark QR codes.
 * Pure JVM-testable helper.
 */
internal fun decodeQrFromLuminance(
    yBytes: ByteArray,
    dataWidth: Int,
    dataHeight: Int,
    cropLeft: Int = 0,
    cropTop: Int = 0,
    cropWidth: Int = dataWidth,
    cropHeight: Int = dataHeight,
    reader: MultiFormatReader = createQrMultiFormatReader()
): String? {
    if (dataWidth <= 0 || dataHeight <= 0 || yBytes.size < dataWidth * dataHeight) return null
    val safeLeft = cropLeft.coerceIn(0, dataWidth - 1)
    val safeTop = cropTop.coerceIn(0, dataHeight - 1)
    val safeWidth = cropWidth.coerceIn(1, dataWidth - safeLeft)
    val safeHeight = cropHeight.coerceIn(1, dataHeight - safeTop)

    val source = PlanarYUVLuminanceSource(
        yBytes,
        dataWidth,
        dataHeight,
        safeLeft,
        safeTop,
        safeWidth,
        safeHeight,
        false
    )

    val primaryResult = try {
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source)))
    } catch (_: ReaderException) {
        null
    } finally {
        reader.reset()
    }
    if (primaryResult != null) {
        return primaryResult.text?.trim()?.takeIf { it.isNotEmpty() }
    }

    val invertedResult = try {
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source.invert())))
    } catch (_: ReaderException) {
        null
    } finally {
        reader.reset()
    }
    return invertedResult?.text?.trim()?.takeIf { it.isNotEmpty() }
}

package com.ferrofiles.app.ui.storage

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.core.StorageCategoryBreakdown
import com.ferrofiles.app.core.StorageVolumeStats
import com.ferrofiles.app.ui.components.FerroGlassCard
import com.ferrofiles.app.ui.components.formatBytes
import com.ferrofiles.app.ui.theme.LocalFerroTheme
import kotlin.math.PI
import kotlin.math.sin

/**
 * Animated Storage Information Dashboard (PRD §3.5):
 * - Multi-Volume support (Internal, SD Card, USB OTG)
 * - Fluid Wave Storage Gauge + Multi-Segment Animated Donut Chart
 * - Real Rust `getCategoryBreakdown()` with JVM fallback
 */
@Composable
fun StorageScreen(
    bottomContentPadding: Dp = 0.dp,
    onOpenRemote: () -> Unit = {},
    onOpenVault: () -> Unit = {}
) {
    val context = LocalContext.current
    val tokens = LocalFerroTheme.current

    var volumes by remember { mutableStateOf<List<MountedVolumeInfo>>(emptyList()) }
    var selectedVolume by remember { mutableStateOf<MountedVolumeInfo?>(null) }
    var fallbackStats by remember { mutableStateOf<StorageVolumeStats?>(null) }
    var rustBreakdown by remember { mutableStateOf<List<StorageCategoryBreakdown>>(emptyList()) }

    LaunchedEffect(Unit) {
        volumes = StorageVolumeHelper.getMountedVolumes(context)
        selectedVolume = volumes.firstOrNull()
        fallbackStats = FerroCoreBridge.getStorageVolumeStats()
        rustBreakdown = FerroCoreBridge.getCategoryBreakdown()
    }

    val activeVol = selectedVolume
    val totalBytes = activeVol?.totalBytes ?: fallbackStats?.totalBytes ?: 1L
    val usedBytes = activeVol?.usedBytes ?: fallbackStats?.usedBytes ?: 0L
    val freeBytes = activeVol?.freeBytes ?: fallbackStats?.freeBytes ?: 0L
    val targetFraction = (usedBytes.toFloat() / totalBytes.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)

    val animatedProgress by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 1000, easing = FastOutSlowInEasing),
        label = "storageRingProgress"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "waveTransition")
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )

    val isPrimaryVolume = activeVol == null || !activeVol.isRemovable
    val breakdown = remember(rustBreakdown, fallbackStats, isPrimaryVolume) {
        if (isPrimaryVolume) {
            rustBreakdown.ifEmpty { fallbackStats?.breakdown.orEmpty() }
        } else {
            emptyList()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = bottomContentPadding + 16.dp
            ),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Storage Dashboard",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            val isNative = FerroCoreBridge.isNativeEngineActive()
            Surface(
                shape = RoundedCornerShape(50),
                color = if (isNative) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                } else {
                    tokens.cardSurface
                },
                border = BorderStroke(
                    1.dp,
                    if (isNative) MaterialTheme.colorScheme.primary else tokens.cardBorder
                )
            ) {
                Text(
                    text = if (isNative) "Rust Native" else "JVM Fallback",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isNative) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        // Mounted Volumes Switcher (Internal, MicroSD, USB OTG)
        if (volumes.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(volumes, key = { it.id }) { vol ->
                    val isSelected = selectedVolume?.id == vol.id
                    FilterChip(
                        selected = isSelected,
                        onClick = { selectedVolume = vol },
                        leadingIcon = {
                            Icon(
                                imageVector = if (vol.isRemovable) Icons.Default.SdStorage else Icons.Default.Smartphone,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(vol.label) },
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
        }

        // Animated Fluid Wave + Multi-Segment Donut Card
        FerroGlassCard(
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = activeVol?.label ?: "Internal Storage",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(18.dp))

                val trackColor = MaterialTheme.colorScheme.outlineVariant
                val primaryColor = MaterialTheme.colorScheme.primary
                val secondaryColor = MaterialTheme.colorScheme.secondary
                val catTotal = breakdown.sumOf { it.bytes }.coerceAtLeast(1L).toFloat()

                Box(
                    modifier = Modifier.size(196.dp),
                    contentAlignment = Alignment.Center
                ) {
                    // Inner Fluid Wave Circle
                    Box(
                        modifier = Modifier
                            .size(144.dp)
                            .clip(CircleShape)
                            .background(tokens.cardSurface)
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val w = size.width
                            val h = size.height
                            val waterLevelY = h * (1f - animatedProgress)
                            val waveAmp = 7.dp.toPx()

                            val path = Path().apply {
                                moveTo(0f, h)
                                lineTo(0f, waterLevelY)
                                var x = 0f
                                while (x <= w) {
                                    val y = waterLevelY + sin((x / w) * 2f * PI.toFloat() + wavePhase) * waveAmp
                                    lineTo(x, y)
                                    x += 6f
                                }
                                lineTo(w, h)
                                close()
                            }
                            drawPath(path = path, color = primaryColor.copy(alpha = 0.28f))

                            val path2 = Path().apply {
                                moveTo(0f, h)
                                lineTo(0f, waterLevelY)
                                var x = 0f
                                while (x <= w) {
                                    val y = waterLevelY + sin((x / w) * 2f * PI.toFloat() - wavePhase + 1.4f) * (waveAmp * 0.8f)
                                    lineTo(x, y)
                                    x += 6f
                                }
                                lineTo(w, h)
                                close()
                            }
                            drawPath(path = path2, color = secondaryColor.copy(alpha = 0.22f))
                        }
                    }

                    // Outer Multi-Segment Donut Ring
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokeWidth = 16.dp.toPx()
                        drawArc(
                            color = trackColor,
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                        )
                        if (breakdown.isNotEmpty()) {
                            var startAngle = -90f
                            val totalSweep = 360f * animatedProgress
                            breakdown.forEach { cat ->
                                val sweep = (cat.bytes / catTotal) * totalSweep
                                if (sweep > 1f) {
                                    drawArc(
                                        color = Color(cat.colorHex),
                                        startAngle = startAngle,
                                        sweepAngle = sweep - 1.5f,
                                        useCenter = false,
                                        style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
                                    )
                                    startAngle += sweep
                                }
                            }
                        } else {
                            drawArc(
                                color = primaryColor,
                                startAngle = -90f,
                                sweepAngle = 360f * animatedProgress,
                                useCenter = false,
                                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                            )
                        }
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "${(animatedProgress * 100).toInt()}%",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Used",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StorageStatPill(
                        label = "Used",
                        value = formatBytes(usedBytes),
                        modifier = Modifier.weight(1f)
                    )
                    StorageStatPill(
                        label = "Free",
                        value = formatBytes(freeBytes),
                        modifier = Modifier.weight(1f)
                    )
                    StorageStatPill(
                        label = "Total",
                        value = formatBytes(totalBytes),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Private Vault & Cloud Storage (2 wide, separated access cards)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Private Vault & Cloud Storage",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FerroGlassCard(
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 108.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(onClick = onOpenVault)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Text(
                            text = "Private Vault",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "XChaCha20 • Biometric",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                FerroGlassCard(
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 108.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(onClick = onOpenRemote)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Cloud,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Text(
                            text = "Cloud & SFTP",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "SFTP • WebDAV • Cloud",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (breakdown.isNotEmpty()) {
            FerroGlassCard(
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Category Breakdown",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    val totalUsed = breakdown.sumOf { it.bytes }.coerceAtLeast(1L).toFloat()
                    breakdown.forEach { cat ->
                        val catColor = Color(cat.colorHex)
                        val fraction = (cat.bytes / totalUsed).coerceIn(0.02f, 1f)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(catColor)
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = cat.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = formatBytes(cat.bytes),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(tokens.cardBorder.copy(alpha = 0.4f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(fraction)
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(catColor)
                                )
                            }
                        }
                    }
                }
            }
        } else if (activeVol != null) {
            FerroGlassCard(
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Removable Volume Details",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Mount path: ${activeVol.mountPath}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Category breakdown is indexed for Internal Storage; browse this volume directly in Explorer.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageStatPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val tokens = LocalFerroTheme.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = tokens.cardSurface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

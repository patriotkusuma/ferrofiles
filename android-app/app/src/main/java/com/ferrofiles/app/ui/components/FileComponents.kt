package com.ferrofiles.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.ui.theme.EmeraldAccent
import com.ferrofiles.app.ui.theme.FerroAmber
import com.ferrofiles.app.ui.theme.FerroOrange
import com.ferrofiles.app.ui.theme.IndigoAccent
import com.ferrofiles.app.ui.theme.LocalFerroTheme
import com.ferrofiles.app.ui.theme.RoseAccent
import com.ferrofiles.app.ui.theme.TealAccent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow

fun materialIconForEntry(entry: FerroFileEntry): Pair<ImageVector, Color> =
    materialIconForName(entry.name, entry.isDirectory, entry.extension)

fun materialIconForName(
    fileName: String,
    isDirectory: Boolean = false,
    explicitExt: String = fileName.substringAfterLast('.', "")
): Pair<ImageVector, Color> {
    if (isDirectory) return Icons.Default.Folder to FerroAmber
    val lowerName = fileName.lowercase()
    if (lowerName.endsWith(".tar.gz") || lowerName.endsWith(".tar.bz2") ||
        lowerName.endsWith(".tar.xz") || lowerName.endsWith(".tar.zst") ||
        lowerName.endsWith(".001") || lowerName.matches(Regex(""".*\.part\d+\.rar$""")) ||
        lowerName.endsWith(".r00")
    ) {
        return Icons.Default.FolderZip to FerroAmber
    }
    return when (explicitExt.lowercase()) {
        "pdf" -> Icons.Default.PictureAsPdf to RoseAccent
        "md", "markdown", "txt", "log", "doc", "docx", "rtf", "odt" -> Icons.Default.Description to IndigoAccent
        "json", "xml", "kt", "rs", "toml", "yaml", "yml" -> Icons.Default.Code to TealAccent
        "csv", "xls", "xlsx" -> Icons.Default.TableChart to EmeraldAccent
        "mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v" -> Icons.Default.VideoFile to FerroOrange
        "mp3", "flac", "aac", "ogg", "opus", "wav", "m4a" -> Icons.Default.AudioFile to TealAccent
        "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "raw", "dng" -> Icons.Default.Image to FerroOrange
        "apk", "apks", "xapk" -> Icons.Default.Android to EmeraldAccent
        "zip", "rar", "7z", "tar", "tgz", "gz", "bz2", "tbz2", "xz", "txz", "zst", "tzst", "jar", "cbz" ->
            Icons.Default.FolderZip to FerroAmber
        else -> Icons.AutoMirrored.Filled.InsertDriveFile to Color(0xFF94A3B8)
    }
}

/**
 * Shared themed card container supporting Molten Glass frosted surfaces,
 * Obsidian/Cyber dark cards, and Nordic Light crisp elevated cards.
 */
@Composable
fun FerroGlassCard(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    shape: Shape = RoundedCornerShape(18.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val tokens = LocalFerroTheme.current
    val elevation = if (!tokens.mode.isDark && !selected) 2.dp else 0.dp
    Card(
        modifier = modifier,
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) tokens.cardSurfaceSelected else tokens.cardSurface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) tokens.cardBorderSelected else tokens.cardBorder
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = elevation)
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            content()
        }
    }
}

@Composable
fun FileExtensionIcon(
    entry: FerroFileEntry,
    modifier: Modifier = Modifier,
    boxSize: Dp = 44.dp,
    iconSize: Dp = 24.dp
) {
    val (icon, tint) = materialIconForEntry(entry)
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .size(boxSize)
            .clip(shape)
            .background(tint.copy(alpha = 0.16f))
            .border(1.dp, tint.copy(alpha = 0.25f), shape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = entry.extension.ifEmpty { "Folder" },
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    val digitGroups = (log10(bytes.toDouble()) / log10(1024.0)).toInt().coerceIn(0, units.lastIndex)
    val value = bytes / 1024.0.pow(digitGroups.toDouble())
    return String.format(Locale.US, if (digitGroups == 0) "%.0f %s" else "%.1f %s", value, units[digitGroups])
}

fun formatEpochSec(epochSec: Long): String {
    if (epochSec <= 0L) return ""
    val sdf = SimpleDateFormat("dd MMM yyyy", Locale.getDefault())
    return sdf.format(Date(epochSec * 1000L))
}

package com.ferrofiles.app

import android.app.PictureInPictureParams
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Rational
import android.webkit.MimeTypeMap
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.ferrofiles.app.core.FerroCoreBridge.toFerroEntry
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.ui.player.MediaPipController
import com.ferrofiles.app.ui.theme.FerroFilesTheme
import com.ferrofiles.app.ui.theme.ThemePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : FragmentActivity() {

    private var incomingViewEntry by mutableStateOf<FerroFileEntry?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingViewIntent(intent)

        val initialTheme = ThemePreferences.load(this)
        enableEdgeToEdge(
            statusBarStyle = if (initialTheme.isDark) {
                SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            } else {
                SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
            },
            navigationBarStyle = if (initialTheme.isDark) {
                SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            } else {
                SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
            }
        )
        setContent {
            var currentTheme by remember { mutableStateOf(initialTheme) }

            LaunchedEffect(currentTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (currentTheme.isDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (currentTheme.isDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    }
                )
            }

            FerroFilesTheme(themeMode = currentTheme) {
                FerroApp(
                    currentTheme = currentTheme,
                    onSelectTheme = { mode ->
                        currentTheme = mode
                        ThemePreferences.save(this, mode)
                    },
                    incomingViewEntry = incomingViewEntry,
                    onConsumeIncomingView = { incomingViewEntry = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingViewIntent(intent)
    }

    private fun handleIncomingViewIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        lifecycleScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                resolveIncomingUriToEntry(uri, intent.type)
            }
            if (resolved != null) {
                incomingViewEntry = resolved
            }
        }
    }

    private fun resolveIncomingUriToEntry(uri: Uri, intentMime: String?): FerroFileEntry? {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val path = uri.path ?: return null
            val f = File(path)
            if (f.exists() && f.canRead()) {
                return f.toFerroEntry()
            }
        }

        val dir = File(cacheDir, "incoming_view").apply { mkdirs() }
        val displayName = queryDisplayName(uri)
        val mime = contentResolver.getType(uri) ?: intentMime
        val fallbackExt = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        val rawName = displayName
            ?.let { File(it).name }
            ?.takeIf { it.isNotBlank() }
            ?: buildString {
                append("incoming_${System.currentTimeMillis()}")
                if (!fallbackExt.isNullOrBlank()) append(".$fallbackExt")
            }
        val safeName = if ('.' !in rawName && !fallbackExt.isNullOrBlank()) {
            "$rawName.$fallbackExt"
        } else {
            rawName
        }
        val destFile = File(dir, safeName)
        return runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().buffered().use { out ->
                    input.copyTo(out)
                }
            } ?: return null
            destFile.toFerroEntry()
        }.getOrNull()
    }

    private fun queryDisplayName(uri: Uri): String? {
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx)
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && MediaPipController.isVideoPlaying) {
            runCatching {
                enterPictureInPictureMode(
                    PictureInPictureParams.Builder()
                        .setAspectRatio(Rational(16, 9))
                        .build()
                )
            }
        }
    }
}

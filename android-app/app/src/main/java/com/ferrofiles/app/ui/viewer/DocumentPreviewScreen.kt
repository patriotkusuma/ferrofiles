package com.ferrofiles.app.ui.viewer

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ferrofiles.app.bridge.WhatsAppShareHelper
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.ui.theme.FerroBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Built-in Document & Text Previewer + Editor (PRD §5.5):
 * - Uses Android's `PdfRenderer` for lightweight on-demand PDF rendering.
 * - Supports reading & editing `.txt`, `.md`, `.json`, `.xml`, `.csv`, `.log`, etc.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentPreviewScreen(
    entry: FerroFileEntry,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isPdf = entry.extension.equals("pdf", ignoreCase = true)

    var isEditing by remember { mutableStateOf(false) }
    var textContent by remember(entry.path) { mutableStateOf("Loading...") }
    var isLoaded by remember(entry.path) { mutableStateOf(false) }

    BackHandler {
        if (isEditing) {
            isEditing = false
        } else {
            onBack()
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
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
                    ) {
                        Text(
                            text = textContent.ifEmpty { "(Empty file)" },
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

private fun fileReadable(file: File): Boolean = file.exists() && file.canRead() && file.canWrite()

@Composable
private fun PdfPreviewContent(file: File) {
    var pages by remember(file.absolutePath) { mutableStateOf<List<Bitmap>>(emptyList()) }
    var errorMsg by remember(file.absolutePath) { mutableStateOf<String?>(null) }

    val rendererHolder = remember(file.absolutePath) {
        runCatching {
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(pfd)
            pfd to renderer
        }.onFailure {
            errorMsg = "Cannot open PDF: ${it.localizedMessage}"
        }.getOrNull()
    }

    DisposableEffect(rendererHolder) {
        onDispose {
            rendererHolder?.second?.close()
            rendererHolder?.first?.close()
        }
    }

    LaunchedEffect(rendererHolder) {
        val (_, renderer) = rendererHolder ?: return@LaunchedEffect
        pages = withContext(Dispatchers.IO) {
            val maxPages = renderer.pageCount.coerceAtMost(20)
            (0 until maxPages).map { idx ->
                renderer.openPage(idx).use { page ->
                    val bmp = Bitmap.createBitmap(
                        (page.width * 2).coerceAtLeast(1),
                        (page.height * 2).coerceAtLeast(1),
                        Bitmap.Config.ARGB_8888
                    )
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        }
    }

    if (errorMsg != null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(errorMsg.orEmpty(), color = MaterialTheme.colorScheme.error)
        }
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFFE5E7EB)),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(pages.size) { index ->
                Image(
                    bitmap = pages[index].asImageBitmap(),
                    contentDescription = "PDF Page ${index + 1}",
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

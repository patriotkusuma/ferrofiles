package com.ferrofiles.app.ui.archive

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ferrofiles.app.core.ArchiveCompressionLevel
import com.ferrofiles.app.core.ArchiveConflictMode
import com.ferrofiles.app.core.ArchiveExtractResult
import com.ferrofiles.app.core.ArchiveFormat
import com.ferrofiles.app.core.ArchiveJobCancelledException
import com.ferrofiles.app.core.ArchivePasswordRequiredException
import com.ferrofiles.app.core.ArchiveSplitPreset
import com.ferrofiles.app.core.ArchiveSplitResult
import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.core.archiveBaseName
import com.ferrofiles.app.service.ArchiveWorkService
import com.ferrofiles.app.ui.components.formatBytes
import com.ferrofiles.app.ui.theme.LocalFerroTheme
import kotlinx.coroutines.launch
import java.io.File

private enum class ExtractTargetChoice {
    HERE,
    SUBFOLDER,
    CUSTOM
}

@Composable
fun ArchivePasswordDialog(
    archiveName: String,
    initialPassword: String = "",
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var password by remember(archiveName) { mutableStateOf(initialPassword) }
    var showPassword by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        icon = {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("Encrypted Archive") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Enter password to unlock \"$archiveName\":",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Archive Password") },
                    singleLine = true,
                    isError = !errorMessage.isNullOrBlank(),
                    supportingText = if (!errorMessage.isNullOrBlank()) {
                        { Text(errorMessage, color = MaterialTheme.colorScheme.error) }
                    } else null,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showPassword) "Hide password" else "Show password",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        capitalization = KeyboardCapitalization.None
                    ),
                    colors = archiveFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(password) },
                enabled = password.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text("Unlock")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun SmartExtractDialog(
    archiveEntry: FerroFileEntry,
    defaultParentDir: String,
    selectedInternalPaths: List<String> = emptyList(),
    initialPassword: String = "",
    dualPaneOtherPath: String? = null,
    onDismiss: () -> Unit,
    onExtracted: (ArchiveExtractResult) -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalFerroTheme.current
    val scope = rememberCoroutineScope()

    val subfolderName = remember(archiveEntry.name) { archiveBaseName(archiveEntry.name) }
    val subfolderPath = remember(defaultParentDir, subfolderName) {
        File(defaultParentDir, subfolderName).absolutePath
    }

    var targetChoice by remember { mutableStateOf(ExtractTargetChoice.SUBFOLDER) }
    var customPath by remember { mutableStateOf(dualPaneOtherPath ?: defaultParentDir) }
    var conflictMode by remember { mutableStateOf(ArchiveConflictMode.OVERWRITE) }
    var password by remember { mutableStateOf(initialPassword) }
    var showPassword by remember { mutableStateOf(false) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var isWorking by remember { mutableStateOf(false) }
    var activeJobId by remember { mutableStateOf<String?>(null) }

    val resolvedDestDir = when (targetChoice) {
        ExtractTargetChoice.HERE -> defaultParentDir
        ExtractTargetChoice.SUBFOLDER -> subfolderPath
        ExtractTargetChoice.CUSTOM -> customPath.trim().ifBlank { defaultParentDir }
    }

    AlertDialog(
        onDismissRequest = { if (!isWorking) onDismiss() },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = {
            Text(
                text = if (selectedInternalPaths.isNotEmpty()) {
                    "Extract ${selectedInternalPaths.size} Selected"
                } else {
                    "Smart Extract"
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = archiveEntry.name,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                ExtractOptionRow(
                    selected = targetChoice == ExtractTargetChoice.HERE,
                    title = "Extract Here",
                    subtitle = defaultParentDir,
                    onClick = { targetChoice = ExtractTargetChoice.HERE }
                )
                ExtractOptionRow(
                    selected = targetChoice == ExtractTargetChoice.SUBFOLDER,
                    title = "Extract to \"$subfolderName/\"",
                    subtitle = subfolderPath,
                    onClick = { targetChoice = ExtractTargetChoice.SUBFOLDER }
                )
                ExtractOptionRow(
                    selected = targetChoice == ExtractTargetChoice.CUSTOM,
                    title = "Extract to Custom Path...",
                    subtitle = customPath,
                    onClick = { targetChoice = ExtractTargetChoice.CUSTOM }
                )

                if (targetChoice == ExtractTargetChoice.CUSTOM) {
                    OutlinedTextField(
                        value = customPath,
                        onValueChange = { customPath = it },
                        label = { Text("Destination Directory") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            autoCorrectEnabled = false,
                            capitalization = KeyboardCapitalization.None
                        ),
                        colors = archiveFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (dualPaneOtherPath != null && customPath != dualPaneOtherPath) {
                        TextButton(
                            onClick = { customPath = dualPaneOtherPath },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("Use Other Dual-Pane Folder")
                        }
                    }
                }

                Text(
                    text = "If File Already Exists",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ArchiveConflictMode.entries) { mode ->
                        val isSelected = conflictMode == mode
                        FilterChip(
                            selected = isSelected,
                            onClick = { conflictMode = mode },
                            label = { Text(mode.label) },
                            shape = RoundedCornerShape(50),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = tokens.cardSurface,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            )
                        )
                    }
                }

                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        passwordError = null
                    },
                    label = { Text("Password (if encrypted)") },
                    singleLine = true,
                    isError = passwordError != null,
                    supportingText = passwordError?.let { err ->
                        { Text(err, color = MaterialTheme.colorScheme.error) }
                    },
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = "Toggle password visibility",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        capitalization = KeyboardCapitalization.None
                    ),
                    colors = archiveFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                enabled = !isWorking && resolvedDestDir.isNotBlank(),
                onClick = {
                    isWorking = true
                    passwordError = null
                    scope.launch {
                        val (jobId, deferred) = ArchiveWorkService.enqueueExtract(
                            context = context,
                            archivePath = archiveEntry.path,
                            destDir = resolvedDestDir,
                            selectedPaths = selectedInternalPaths,
                            password = password,
                            conflictMode = conflictMode
                        )
                        activeJobId = jobId
                        val res = deferred.await()
                        isWorking = false
                        activeJobId = null
                        res.onSuccess { result ->
                            Toast.makeText(
                                context,
                                "Extracted ${result.extractedFiles} file(s) (${formatBytes(result.totalBytes)})",
                                Toast.LENGTH_SHORT
                            ).show()
                            onExtracted(result)
                        }.onFailure { err ->
                            when (err) {
                                is ArchivePasswordRequiredException -> {
                                    passwordError = err.message ?: "Password required or incorrect"
                                }
                                is ArchiveJobCancelledException -> {
                                    Toast.makeText(context, "Extraction cancelled", Toast.LENGTH_SHORT).show()
                                }
                                else -> {
                                    Toast.makeText(
                                        context,
                                        "Extract failed: ${err.localizedMessage}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                if (isWorking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (isWorking) "Extracting..." else "Extract")
            }
        },
        dismissButton = {
            if (isWorking) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        activeJobId?.let { ArchiveWorkService.cancelJob(context, it) }
                    }) {
                        Text("Cancel Job", color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Background")
                    }
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        }
    )
}

@Composable
fun CreateArchiveDialog(
    sourcePaths: List<String>,
    destDir: String,
    onDismiss: () -> Unit,
    onCreated: (ArchiveSplitResult) -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalFerroTheme.current
    val scope = rememberCoroutineScope()

    val suggestedBase = remember(sourcePaths) {
        if (sourcePaths.size == 1) {
            File(sourcePaths.first()).nameWithoutExtension.ifBlank { File(sourcePaths.first()).name }
        } else {
            "archive_${System.currentTimeMillis() / 1000L}"
        }
    }

    var format by remember { mutableStateOf(ArchiveFormat.ZIP) }
    var baseName by remember { mutableStateOf(suggestedBase) }
    var level by remember { mutableStateOf(ArchiveCompressionLevel.NORMAL) }
    var splitPreset by remember { mutableStateOf(ArchiveSplitPreset.NONE) }
    var customSplitMb by remember { mutableStateOf("50") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var deleteOriginals by remember { mutableStateOf(false) }
    var isCompressing by remember { mutableStateOf(false) }
    var activeJobId by remember { mutableStateOf<String?>(null) }

    val cleanBase = baseName.trim().removeSuffix(".${format.extension}")
    val finalFileName = if (cleanBase.isNotEmpty()) "$cleanBase.${format.extension}" else ""
    val splitBytes = when (splitPreset) {
        ArchiveSplitPreset.CUSTOM -> (customSplitMb.toLongOrNull() ?: 0L).coerceAtLeast(0L) * 1024L * 1024L
        else -> splitPreset.bytes
    }

    AlertDialog(
        onDismissRequest = { if (!isCompressing) onDismiss() },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        icon = {
            Icon(
                imageVector = Icons.Default.FolderZip,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("Create Archive (${sourcePaths.size} item(s))") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Archive Format",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ArchiveFormat.entries) { fmt ->
                        val isSelected = format == fmt
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                format = fmt
                                if (!fmt.supportsPassword) password = ""
                            },
                            label = { Text(fmt.label) },
                            shape = RoundedCornerShape(50),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = tokens.cardSurface,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            )
                        )
                    }
                }

                OutlinedTextField(
                    value = baseName,
                    onValueChange = { baseName = it },
                    label = { Text("Archive Name") },
                    supportingText = if (finalFileName.isNotEmpty()) {
                        { Text("Output: $finalFileName", color = MaterialTheme.colorScheme.primary) }
                    } else null,
                    singleLine = true,
                    colors = archiveFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )

                if (format.supportsLevel) {
                    Text(
                        text = "Compression Level",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(ArchiveCompressionLevel.entries) { lvl ->
                            val isSelected = level == lvl
                            FilterChip(
                                selected = isSelected,
                                onClick = { level = lvl },
                                label = { Text(lvl.label) },
                                shape = RoundedCornerShape(50),
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = tokens.cardSurface,
                                    labelColor = MaterialTheme.colorScheme.onSurface,
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                )
                            )
                        }
                    }
                }

                if (format.supportsPassword) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("AES-256 Password (optional)") },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = "Toggle password",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false,
                            capitalization = KeyboardCapitalization.None
                        ),
                        colors = archiveFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Text(
                    text = "Split Volume",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ArchiveSplitPreset.entries) { preset ->
                        val isSelected = splitPreset == preset
                        FilterChip(
                            selected = isSelected,
                            onClick = { splitPreset = preset },
                            label = { Text(preset.label) },
                            shape = RoundedCornerShape(50),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = tokens.cardSurface,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            )
                        )
                    }
                }
                if (splitPreset == ArchiveSplitPreset.CUSTOM) {
                    OutlinedTextField(
                        value = customSplitMb,
                        onValueChange = { customSplitMb = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Split Size (MB)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        colors = archiveFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { deleteOriginals = !deleteOriginals }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = deleteOriginals,
                        onCheckedChange = { deleteOriginals = it }
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Delete original files after archiving",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isCompressing && finalFileName.isNotEmpty() && !finalFileName.contains("/"),
                onClick = {
                    val destFile = File(destDir, finalFileName)
                    if (destFile.exists()) {
                        Toast.makeText(context, "$finalFileName already exists", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    isCompressing = true
                    scope.launch {
                        val (jobId, deferred) = ArchiveWorkService.enqueueCompress(
                            context = context,
                            sourcePaths = sourcePaths,
                            destPath = destFile.absolutePath,
                            format = format,
                            level = level,
                            password = if (format.supportsPassword) password else "",
                            splitBytes = splitBytes,
                            deleteOriginals = deleteOriginals
                        )
                        activeJobId = jobId
                        val res = deferred.await()
                        isCompressing = false
                        activeJobId = null
                        res.onSuccess { created ->
                            val firstName = File(created.parts.firstOrNull() ?: destFile.absolutePath).name
                            val summary = if (created.parts.size > 1) {
                                "Created ${created.parts.size} split parts ($firstName...)"
                            } else {
                                "Created $firstName (${formatBytes(created.totalBytes)})"
                            }
                            Toast.makeText(context, summary, Toast.LENGTH_SHORT).show()
                            onCreated(created)
                        }.onFailure { err ->
                            val msg = if (err is ArchiveJobCancelledException) {
                                "Compression cancelled"
                            } else {
                                "Archive failed: ${err.localizedMessage}"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                if (isCompressing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (isCompressing) "Compressing..." else "Create")
            }
        },
        dismissButton = {
            if (isCompressing) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        activeJobId?.let { ArchiveWorkService.cancelJob(context, it) }
                    }) {
                        Text("Cancel Job", color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Background")
                    }
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        }
    )
}

@Composable
private fun ExtractOptionRow(
    selected: Boolean,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val tokens = LocalFerroTheme.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else tokens.cardSurface,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else tokens.cardBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(selected = selected, onClick = onClick)
            Spacer(Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun archiveFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = MaterialTheme.colorScheme.onSurface,
    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
    focusedLabelColor = MaterialTheme.colorScheme.primary,
    unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
    cursorColor = MaterialTheme.colorScheme.primary
)

package com.ferrofiles.app.bridge

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import com.ferrofiles.app.core.FerroFileEntry
import java.io.File

/**
 * Reverse Direct Bridge (PRD §6.3 Path B):
 * Sends 1 or multiple selected files directly to WhatsApp (`com.whatsapp` / `com.whatsapp.w4b`)
 * either as compressed Media (image/video/audio) or as Document (original quality).
 */
object WhatsAppShareHelper {

    private val WHATSAPP_PACKAGES = listOf("com.whatsapp", "com.whatsapp.w4b")

    enum class SendMode {
        AS_MEDIA,
        AS_DOCUMENT
    }

    fun getUriForFile(context: Context, file: File): Uri {
        val authority = "${context.packageName}.fileprovider"
        return FileProvider.getUriForFile(context, authority, file)
    }

    fun findInstalledWhatsAppPackage(context: Context): String? {
        val pm = context.packageManager
        return WHATSAPP_PACKAGES.firstOrNull { pkg ->
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    fun sendToWhatsApp(
        context: Context,
        entries: List<FerroFileEntry>,
        mode: SendMode,
        targetPackage: String? = findInstalledWhatsAppPackage(context)
    ) {
        val files = entries.filter { !it.isDirectory }.map { File(it.path) }.filter { it.exists() }
        if (files.isEmpty()) {
            Toast.makeText(context, "No readable files selected", Toast.LENGTH_SHORT).show()
            return
        }

        val uris = ArrayList(
            files.mapNotNull { file ->
                runCatching { getUriForFile(context, file) }.getOrNull()
            }
        )
        if (uris.isEmpty()) {
            Toast.makeText(context, "Unable to expose selected files via FileProvider", Toast.LENGTH_SHORT).show()
            return
        }
        val mimeType = when (mode) {
            SendMode.AS_DOCUMENT -> "*/*" // Forces WhatsApp to treat items as uncompressed documents
            SendMode.AS_MEDIA -> resolveCommonMediaMime(entries)
        }

        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uris.first())
                clipData = ClipData.newRawUri(null, uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = mimeType
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                val cd = ClipData.newRawUri(null, uris.first())
                uris.drop(1).forEach { cd.addItem(ClipData.Item(it)) }
                clipData = cd
            }
        }.apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (targetPackage != null) {
                setPackage(targetPackage)
            }
        }

        val chooser = if (targetPackage == null) {
            Intent.createChooser(intent, "Send via WhatsApp / Chat").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            intent
        }

        runCatching {
            context.startActivity(chooser)
        }.onFailure {
            Toast.makeText(context, "Unable to open WhatsApp: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun resolveCommonMediaMime(entries: List<FerroFileEntry>): String {
        val mimes = entries.map { it.mimeType.ifBlank { "*/*" } }.distinct()
        return when {
            mimes.size == 1 -> mimes.first()
            mimes.all { it.startsWith("image/") } -> "image/*"
            mimes.all { it.startsWith("video/") } -> "video/*"
            mimes.all { it.startsWith("audio/") } -> "audio/*"
            else -> "*/*"
        }
    }
}

package com.ferrofiles.app.ui.storage

import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import java.io.File

data class MountedVolumeInfo(
    val id: String,
    val label: String,
    val mountPath: String,
    val totalBytes: Long,
    val usedBytes: Long,
    val freeBytes: Long,
    val isRemovable: Boolean
)

object StorageVolumeHelper {
    fun getMountedVolumes(context: Context): List<MountedVolumeInfo> {
        val volumes = mutableListOf<MountedVolumeInfo>()
        val seenPaths = HashSet<String>()
        val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager

        val externalDirs = context.getExternalFilesDirs(null).filterNotNull()
        externalDirs.forEachIndexed { idx, appDir ->
            val rootPath = extractMountRoot(appDir)
            if (rootPath != null && seenPaths.add(rootPath)) {
                val stat = runCatching { StatFs(rootPath) }.getOrNull()
                if (stat != null) {
                    val total = stat.totalBytes
                    val free = stat.availableBytes
                    val used = (total - free).coerceAtLeast(0L)
                    val sv = storageManager?.getStorageVolume(File(rootPath))
                    val removable = sv?.isRemovable ?: (idx > 0)
                    val label = sv?.getDescription(context)?.takeIf { it.isNotBlank() }
                        ?: if (idx == 0) "Internal Storage" else if (removable) "SD / USB Storage" else "External Volume $idx"
                    volumes.add(
                        MountedVolumeInfo(
                            id = "vol_$idx",
                            label = label,
                            mountPath = rootPath,
                            totalBytes = total,
                            usedBytes = used,
                            freeBytes = free,
                            isRemovable = removable
                        )
                    )
                }
            }
        }

        if (volumes.isEmpty()) {
            val fallbackRoot = Environment.getExternalStorageDirectory()
            val stat = StatFs(fallbackRoot.absolutePath)
            val total = stat.totalBytes
            val free = stat.availableBytes
            volumes.add(
                MountedVolumeInfo(
                    id = "vol_internal",
                    label = "Internal Storage",
                    mountPath = fallbackRoot.absolutePath,
                    totalBytes = total,
                    usedBytes = (total - free).coerceAtLeast(0L),
                    freeBytes = free,
                    isRemovable = false
                )
            )
        }
        return volumes
    }

    private fun extractMountRoot(appSpecificDir: File): String? {
        val path = appSpecificDir.absolutePath
        val marker = "/Android/data/"
        val idx = path.indexOf(marker)
        return if (idx > 0) path.substring(0, idx) else Environment.getExternalStorageDirectory().absolutePath
    }
}

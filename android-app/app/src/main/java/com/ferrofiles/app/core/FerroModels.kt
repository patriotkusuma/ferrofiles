package com.ferrofiles.app.core

enum class FileCategory(val label: String) {
    ALL("All"),
    IMAGE("Images"),
    VIDEO("Video"),
    AUDIO("Audio"),
    DOCUMENT("Docs"),
    APK("APK"),
    ARCHIVE("Archives")
}

enum class SortField(val label: String) {
    NAME_ASC("Name A-Z"),
    NAME_DESC("Name Z-A"),
    SIZE_DESC("Largest"),
    SIZE_ASC("Smallest"),
    MTIME_DESC("Newest"),
    TYPE("Type")
}

data class FerroFileEntry(
    val id: Long,
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val mtimeEpochSec: Long,
    val mimeType: String,
    val category: FileCategory,
    val extension: String,
    val thumbnailPath: String? = null,
    val durationMs: Long? = null,
    val isHidden: Boolean = name.startsWith(".")
)

data class SmartAlbum(
    val id: String,
    val title: String,
    val folderHint: String,
    val itemCount: Int,
    val coverPath: String? = null
)

data class DuplicateGroup(
    val groupId: String,
    val blake3Hash: String,
    val fileSizeBytes: Long,
    val files: List<FerroFileEntry>
) {
    val reclaimableBytes: Long
        get() = if (files.size > 1) fileSizeBytes * (files.size - 1) else 0L
}

data class StorageCategoryBreakdown(
    val label: String,
    val bytes: Long,
    val colorHex: Long
)

data class StorageVolumeStats(
    val volumeName: String,
    val mountPath: String,
    val totalBytes: Long,
    val usedBytes: Long,
    val freeBytes: Long,
    val breakdown: List<StorageCategoryBreakdown>
)

data class FileHashResult(
    val sha256: String,
    val blake3: String
)

data class ScanSummaryStats(
    val totalFiles: Long,
    val totalDirs: Long,
    val totalBytes: Long,
    val durationMs: Long
)

data class TrashItem(
    val id: Long,
    val originalPath: String,
    val trashPath: String,
    val sizeBytes: Long,
    val deletedAtSec: Long
)

data class VaultEntry(
    val id: String,
    val origName: String,
    val origPath: String,
    val origSize: Long,
    val lockedAtSec: Long,
    val vaultPath: String
)

enum class ArchiveFormat(
    val formatId: String,
    val extension: String,
    val label: String,
    val supportsPassword: Boolean,
    val supportsLevel: Boolean
) {
    ZIP("zip", "zip", "ZIP", true, true),
    SEVEN_Z("7z", "7z", "7z", true, true),
    TAR("tar", "tar", "TAR", false, false),
    TAR_GZ("tar_gz", "tar.gz", "TAR.GZ", false, true)
}

enum class ArchiveCompressionLevel(val level: Int, val label: String) {
    STORE(0, "Store"),
    FAST(1, "Fast"),
    NORMAL(6, "Normal"),
    MAX(9, "Max")
}

enum class ArchiveConflictMode(val modeId: String, val label: String) {
    OVERWRITE("overwrite", "Overwrite"),
    SKIP("skip", "Skip"),
    KEEP_BOTH("keep_both", "Keep Both")
}

enum class ArchiveSplitPreset(val label: String, val bytes: Long) {
    NONE("None", 0L),
    MB_25("25 MB", 25L * 1024L * 1024L),
    MB_100("100 MB (WhatsApp)", 100L * 1024L * 1024L),
    GB_2("2 GB", 2L * 1024L * 1024L * 1024L),
    CUSTOM("Custom (MB)", -1L)
}

data class ArchiveSplitResult(
    val parts: List<String>,
    val totalBytes: Long,
    val entryCount: Int
)

data class ArchiveProgressInfo(
    val jobId: String,
    val processedBytes: Long,
    val totalBytes: Long,
    val processedEntries: Int,
    val totalEntries: Int,
    val currentItem: String,
    val done: Boolean,
    val cancelled: Boolean
)

data class ArchiveEntryInfo(
    val internalPath: String,
    val name: String,
    val isDir: Boolean,
    val sizeBytes: Long,
    val compressedSizeBytes: Long,
    val isEncrypted: Boolean,
    val modifiedEpochSec: Long
)

data class ArchiveExtractResult(
    val extractedFiles: Int,
    val skippedFiles: Int,
    val totalBytes: Long,
    val destDir: String
)

data class ArchiveCompressResult(
    val destPath: String,
    val archiveSizeBytes: Long,
    val entryCount: Int
)

data class ArchiveTestResult(
    val ok: Boolean,
    val testedEntries: Int,
    val totalBytes: Long,
    val encryptedEntries: Int,
    val message: String
)

private val ARCHIVE_SINGLE_EXTENSIONS = setOf(
    "zip", "7z", "rar", "tar", "tgz", "tbz2", "txz", "tzst",
    "gz", "bz2", "xz", "zst", "apk", "apks", "xapk", "jar", "cbz"
)

private val ARCHIVE_COMPOUND_SUFFIXES = listOf(
    ".tar.gz.001", ".tar.bz2.001", ".tar.xz.001", ".tar.zst.001",
    ".zip.001", ".7z.001", ".tar.001", ".tgz.001",
    ".tar.gz", ".tar.bz2", ".tar.xz", ".tar.zst"
)

private val MULTIPART_RAR_PART1_REGEX = Regex(""".*\.part0*1\.rar$""")

fun isArchiveFileName(fileName: String): Boolean {
    val lower = fileName.trim().lowercase()
    if (lower.endsWith(".001")) return true
    if (MULTIPART_RAR_PART1_REGEX.matches(lower)) return true
    if (ARCHIVE_COMPOUND_SUFFIXES.any { lower.endsWith(it) }) return true
    val ext = lower.substringAfterLast('.', "")
    return ext in ARCHIVE_SINGLE_EXTENSIONS
}

fun isArchiveFile(entry: FerroFileEntry): Boolean =
    !entry.isDirectory && isArchiveFileName(entry.name)

fun archiveBaseName(fileName: String): String {
    val lower = fileName.lowercase()
    val part1Match = Regex("""\.part0*1\.rar$""").find(lower)
    if (part1Match != null) {
        return fileName.substring(0, part1Match.range.first).ifBlank { "extracted" }
    }
    for (suffix in ARCHIVE_COMPOUND_SUFFIXES) {
        if (lower.endsWith(suffix)) {
            return fileName.dropLast(suffix.length).ifBlank { "extracted" }
        }
    }
    if (lower.endsWith(".001")) {
        val stripped = fileName.dropLast(4)
        val nestedDot = stripped.lastIndexOf('.')
        return if (nestedDot > 0) stripped.substring(0, nestedDot) else stripped.ifBlank { "extracted" }
    }
    val dot = fileName.lastIndexOf('.')
    return if (dot > 0) fileName.substring(0, dot) else "${fileName}_extracted"
}

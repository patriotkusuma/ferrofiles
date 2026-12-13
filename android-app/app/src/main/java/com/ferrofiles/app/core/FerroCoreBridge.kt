package com.ferrofiles.app.core

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.widget.Toast
import com.ferrofiles.app.bridge.WhatsAppShareHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class ArchivePasswordRequiredException(message: String) : Exception(message)
class ArchiveJobCancelledException(message: String) : Exception(message)

/**
 * Bridge between Kotlin/Compose UI and the Rust Core Engine (`libferrofiles_core.so` via UniFFI).
 * Falls back gracefully to local JVM filesystem / StatFs operations if the native `.so` is not yet
 * linked in a UI-only build.
 */
object FerroCoreBridge {

    @Volatile
    private var nativeLoaded = false

    @Volatile
    private var initialized = false

    @Volatile
    private var nativeScanned = false

    @Volatile
    private var hasCachedIndex = false

    @Volatile
    private var appCacheDirPath: String = ""

    @Volatile
    private var appContext: Context? = null

    private val thumbPathCache = ConcurrentHashMap<String, String>()
    private val scanMutex = Mutex()

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            appContext = context.applicationContext
            appCacheDirPath = context.cacheDir.absolutePath
            nativeLoaded = if (FerroNative.isLoaded) {
                val dbPath = File(context.filesDir, "ferrofiles.db").absolutePath
                runCatching {
                    val resp = JSONObject(FerroNative.initEngine(dbPath))
                    resp.optBoolean("ok", false)
                }.getOrDefault(false)
            } else {
                false
            }
            if (nativeLoaded) {
                hasCachedIndex = runCatching {
                    val resp = JSONObject(FerroNative.getScanStats())
                    resp.optBoolean("ok", false) &&
                        (resp.optJSONObject("data")?.optLong("total_files", 0L) ?: 0L) > 0L
                }.getOrDefault(false)
            }
            // Ensure thumbnail L2 cache dir exists as specified in PRD §2.2
            File(context.cacheDir, "thumbs").mkdirs()
            initialized = true
        }
    }

    fun isNativeEngineActive(): Boolean = nativeLoaded

    suspend fun scanStorage(
        rootPath: String = Environment.getExternalStorageDirectory().absolutePath
    ): Boolean = withContext(Dispatchers.IO) {
        if (!nativeLoaded) return@withContext false
        scanMutex.withLock {
            runCatching {
                val resp = JSONObject(FerroNative.scanDirectory(rootPath))
                val ok = resp.optBoolean("ok", false)
                if (ok) {
                    nativeScanned = true
                    hasCachedIndex = true
                }
                ok
            }.getOrDefault(false)
        }
    }

    private suspend fun ensureIndexedOnce() {
        if (!nativeLoaded || hasCachedIndex || nativeScanned) return
        scanStorage(Environment.getExternalStorageDirectory().absolutePath)
    }

    private fun removePathsFromIndex(paths: List<String>) {
        if (!nativeLoaded || paths.isEmpty()) return
        runCatching {
            val jsonPaths = JSONArray(paths).toString()
            FerroNative.removePathsFromIndex(jsonPaths)
        }
    }

    suspend fun listDirectory(
        path: String,
        showHidden: Boolean = false,
        sortField: SortField = SortField.NAME_ASC,
        categoryFilter: FileCategory = FileCategory.ALL,
        limit: Int = 200,
        offset: Int = 0
    ): List<FerroFileEntry> = withContext(Dispatchers.IO) {
        val dir = File(path)
        if (!dir.exists() || !dir.isDirectory) return@withContext emptyList()

        val raw = dir.listFiles()?.asSequence().orEmpty()
            .filter { showHidden || !it.name.startsWith(".") }
            .mapIndexed { idx, file -> file.toFerroEntry(idx.toLong() + offset) }
            .filter { categoryFilter == FileCategory.ALL || it.isDirectory || it.category == categoryFilter }
            .toList()

        val sorted = when (sortField) {
            SortField.NAME_ASC -> raw.sortedWith(compareBy<FerroFileEntry> { !it.isDirectory }.thenBy { it.name.lowercase() })
            SortField.NAME_DESC -> raw.sortedWith(compareBy<FerroFileEntry> { !it.isDirectory }.thenByDescending { it.name.lowercase() })
            SortField.SIZE_DESC -> raw.sortedWith(compareBy<FerroFileEntry> { !it.isDirectory }.thenByDescending { it.sizeBytes })
            SortField.SIZE_ASC -> raw.sortedWith(compareBy<FerroFileEntry> { !it.isDirectory }.thenBy { it.sizeBytes })
            SortField.MTIME_DESC -> raw.sortedWith(compareBy<FerroFileEntry> { !it.isDirectory }.thenByDescending { it.mtimeEpochSec })
            SortField.TYPE -> raw.sortedWith(compareBy<FerroFileEntry> { !it.isDirectory }.thenBy { it.extension.lowercase() })
        }

        sorted.drop(offset).take(limit)
    }

    suspend fun searchFts5(
        query: String,
        rootPath: String = Environment.getExternalStorageDirectory().absolutePath,
        categoryFilter: FileCategory = FileCategory.ALL,
        limit: Int = 150
    ): List<FerroFileEntry> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()

        if (nativeLoaded) {
            if (!nativeScanned) {
                scanStorage(Environment.getExternalStorageDirectory().absolutePath)
            }
            val nativeResults = runCatching {
                val resp = JSONObject(FerroNative.searchFts(query.trim(), limit))
                if (resp.optBoolean("ok", false)) {
                    val arr = resp.optJSONArray("data") ?: JSONArray()
                    parseNativeFileEntries(arr)
                        .filter { entry ->
                            (rootPath.isBlank() || entry.path.startsWith(rootPath)) &&
                                (categoryFilter == FileCategory.ALL || entry.category == categoryFilter)
                        }
                } else {
                    emptyList()
                }
            }.getOrDefault(emptyList())
            if (nativeResults.isNotEmpty()) {
                return@withContext nativeResults
            }
        }

        val needle = query.trim().lowercase()
        val results = mutableListOf<FerroFileEntry>()

        // Bounded walk fallback when native FTS5 index has no match or is inactive
        val root = File(rootPath)
        if (!root.exists()) return@withContext emptyList()

        root.walkTopDown()
            .onEnter { dir -> !dir.name.startsWith(".") && dir.name != "Android" }
            .filter { it.isFile && it.name.lowercase().contains(needle) }
            .take(limit)
            .forEachIndexed { idx, file ->
                val entry = file.toFerroEntry(idx.toLong())
                if (categoryFilter == FileCategory.ALL || entry.category == categoryFilter) {
                    results.add(entry)
                }
            }
        results
    }

    suspend fun getRecentFiles(limit: Int = 100): List<FerroFileEntry> = withContext(Dispatchers.IO) {
        val candidates = listOf(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        )
        candidates.asSequence()
            .filter { it.exists() && it.isDirectory }
            .flatMap { it.listFiles()?.asSequence().orEmpty() }
            .filter { it.isFile && !it.name.startsWith(".") }
            .sortedByDescending { it.lastModified() }
            .take(limit)
            .mapIndexed { idx, file -> file.toFerroEntry(idx.toLong()) }
            .toList()
    }

    suspend fun getSmartAlbums(): List<SmartAlbum> = withContext(Dispatchers.IO) {
        val storageRoot = Environment.getExternalStorageDirectory()
        if (nativeLoaded) {
            val nativeAlbums = runCatching {
                val resp = JSONObject(FerroNative.getSmartAlbums())
                if (!resp.optBoolean("ok", false)) return@runCatching emptyList()
                val arr = resp.optJSONArray("data") ?: return@runCatching emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val id = obj.optString("id")
                        val rawHint = obj.optString("folder_hint")
                        val resolvedHint = resolveSmartAlbumHint(storageRoot, id, rawHint)
                        val coverPath = if (obj.isNull("cover_path")) {
                            null
                        } else {
                            obj.optString("cover_path").takeIf { it.isNotBlank() }
                        }
                        add(
                            SmartAlbum(
                                id = id,
                                title = obj.optString("title"),
                                folderHint = resolvedHint,
                                itemCount = obj.optInt("item_count", 0),
                                coverPath = coverPath
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
            if (nativeAlbums.isNotEmpty()) {
                hasCachedIndex = true
                return@withContext nativeAlbums
            }
        }

        val mediaStoreAlbums = queryMediaStoreSmartAlbums(storageRoot)
        if (mediaStoreAlbums.isNotEmpty()) {
            return@withContext mediaStoreAlbums
        }

        listOf(
            SmartAlbum("camera", "Camera", File(storageRoot, "DCIM/Camera").absolutePath, 0, null),
            SmartAlbum("wa_images", "WhatsApp Images", resolveWhatsAppFolder(storageRoot, "WhatsApp Images").absolutePath, 0, null),
            SmartAlbum("wa_video", "WhatsApp Video", resolveWhatsAppFolder(storageRoot, "WhatsApp Video").absolutePath, 0, null),
            SmartAlbum("screenshots", "Screenshots", File(storageRoot, "Pictures/Screenshots").absolutePath, 0, null),
            SmartAlbum("downloads", "Downloads", File(storageRoot, "Download").absolutePath, 0, null)
        )
    }

    private fun resolveSmartAlbumHint(storageRoot: File, albumId: String, rawHint: String): String {
        return when (albumId) {
            "wa_images" -> resolveWhatsAppFolder(storageRoot, "WhatsApp Images").absolutePath
            "wa_video" -> resolveWhatsAppFolder(storageRoot, "WhatsApp Video").absolutePath
            else -> {
                if (rawHint.startsWith("/")) rawHint
                else if (rawHint.isNotBlank()) File(storageRoot, rawHint).absolutePath
                else storageRoot.absolutePath
            }
        }
    }

    suspend fun getLargeFiles(minSizeBytes: Long = 50L * 1024L * 1024L, limit: Int = 50): List<FerroFileEntry> =
        withContext(Dispatchers.IO) {
            if (nativeLoaded) {
                ensureIndexedOnce()
                var nativeOk = false
                val nativeResults = runCatching {
                    val resp = JSONObject(FerroNative.findLargeFiles(minSizeBytes, limit))
                    nativeOk = resp.optBoolean("ok", false)
                    if (nativeOk) {
                        hasCachedIndex = true
                        parseNativeFileEntries(resp.optJSONArray("data") ?: JSONArray())
                    } else {
                        emptyList()
                    }
                }.getOrDefault(emptyList())
                if (nativeOk && (hasCachedIndex || nativeScanned || nativeResults.isNotEmpty())) {
                    return@withContext nativeResults
                }
            }

            val root = Environment.getExternalStorageDirectory()
            if (!root.exists()) return@withContext emptyList()
            root.walkTopDown()
                .onEnter { !it.name.startsWith(".") && it.name != "Android" }
                .filter { it.isFile && it.length() >= minSizeBytes }
                .sortedByDescending { it.length() }
                .take(limit)
                .mapIndexed { idx, file -> file.toFerroEntry(idx.toLong()) }
                .toList()
        }

    suspend fun findDuplicates(minSizeBytes: Long = 100L * 1024L): List<DuplicateGroup> =
        withContext(Dispatchers.IO) {
            if (!nativeLoaded) return@withContext emptyList()
            ensureIndexedOnce()
            runCatching {
                val resp = JSONObject(FerroNative.findDuplicates(minSizeBytes))
                if (!resp.optBoolean("ok", false)) return@runCatching emptyList()
                val arr = resp.optJSONArray("data") ?: return@runCatching emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val hash = obj.optString("hash")
                        val fileSize = obj.optLong("file_size", 0L)
                        val filesArr = obj.optJSONArray("files") ?: JSONArray()
                        val files = buildList {
                            for (j in 0 until filesArr.length()) {
                                val fObj = filesArr.getJSONObject(j)
                                val path = fObj.optString("path")
                                val file = File(path)
                                if (!file.exists()) continue
                                val ext = file.extension.lowercase()
                                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                                    ?: "application/octet-stream"
                                add(
                                    FerroFileEntry(
                                        id = (i * 1000 + j).toLong(),
                                        name = file.name.ifEmpty { path },
                                        path = path,
                                        isDirectory = false,
                                        sizeBytes = fObj.optLong("size", fileSize),
                                        mtimeEpochSec = fObj.optLong("mtime", 0L),
                                        mimeType = mime,
                                        category = classifyExtension(ext, mime),
                                        extension = ext
                                    )
                                )
                            }
                        }
                        if (files.size > 1) {
                            add(
                                DuplicateGroup(
                                    groupId = "dup_${i}_$hash",
                                    blake3Hash = hash,
                                    fileSizeBytes = fileSize,
                                    files = files
                                )
                            )
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }

    suspend fun getStorageVolumeStats(): StorageVolumeStats = withContext(Dispatchers.IO) {
        val root = Environment.getExternalStorageDirectory()
        val stat = StatFs(root.absolutePath)
        val total = stat.totalBytes
        val free = stat.availableBytes
        val used = (total - free).coerceAtLeast(0L)

        // Category breakdown (populated by Rust Core SQLite index in production)
        StorageVolumeStats(
            volumeName = "Internal Storage",
            mountPath = root.absolutePath,
            totalBytes = total,
            usedBytes = used,
            freeBytes = free,
            breakdown = listOf(
                StorageCategoryBreakdown("Images", (used * 0.24).toLong(), 0xFFE65100),
                StorageCategoryBreakdown("Video", (used * 0.34).toLong(), 0xFF4F46E5),
                StorageCategoryBreakdown("Audio", (used * 0.08).toLong(), 0xFF0D9488),
                StorageCategoryBreakdown("Documents", (used * 0.12).toLong(), 0xFFFFB300),
                StorageCategoryBreakdown("APK & Archives", (used * 0.07).toLong(), 0xFFE11D48),
                StorageCategoryBreakdown("System & Other", (used * 0.15).toLong(), 0xFF6B7280)
            )
        )
    }

    suspend fun computeSha256(file: File): String = withContext(Dispatchers.IO) {
        if (nativeLoaded) {
            val nativeSha = runCatching {
                val resp = JSONObject(FerroNative.computeHashes(file.absolutePath))
                if (resp.optBoolean("ok", false)) {
                    resp.optJSONObject("data")?.optString("sha256").orEmpty()
                } else {
                    ""
                }
            }.getOrDefault("")
            if (nativeSha.isNotEmpty()) return@withContext nativeSha
        }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            var read = input.read(buffer)
            while (read > 0) {
                digest.update(buffer, 0, read)
                read = input.read(buffer)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun parseNativeFileEntries(arr: JSONArray): List<FerroFileEntry> = buildList {
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val ext = obj.optString("extension", "").lowercase()
            val isDir = obj.optBoolean("is_dir", false)
            val mime = if (isDir) {
                "vnd.android.document/directory"
            } else {
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
            }
            val catStr = obj.optString("category", "")
            val category = when (catStr.lowercase()) {
                "image" -> FileCategory.IMAGE
                "video" -> FileCategory.VIDEO
                "audio" -> FileCategory.AUDIO
                "document" -> FileCategory.DOCUMENT
                "apk" -> FileCategory.APK
                "archive" -> FileCategory.ARCHIVE
                else -> classifyExtension(ext, mime)
            }
            add(
                FerroFileEntry(
                    id = obj.optLong("id", i.toLong()),
                    name = obj.optString("name"),
                    path = obj.optString("path"),
                    isDirectory = isDir,
                    sizeBytes = obj.optLong("size", 0L),
                    mtimeEpochSec = obj.optLong("mtime", 0L),
                    mimeType = mime,
                    category = category,
                    extension = ext,
                    isHidden = obj.optBoolean("is_hidden", false)
                )
            )
        }
    }

    suspend fun createFolder(parentPath: String, name: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = name.trim()
            require(cleanName.isNotEmpty() && !cleanName.contains("/")) { "Invalid folder name" }
            val target = File(parentPath, cleanName)
            check(!target.exists()) { "Already exists: $cleanName" }
            check(target.mkdirs()) { "Unable to create folder $cleanName" }
            target
        }
    }

    suspend fun createFile(
        parentPath: String,
        name: String,
        initialContent: String = ""
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = name.trim()
            require(cleanName.isNotEmpty() && !cleanName.contains("/")) { "Invalid file name" }
            val target = File(parentPath, cleanName)
            check(!target.exists()) { "Already exists: $cleanName" }
            target.parentFile?.mkdirs()
            check(target.createNewFile()) { "Unable to create file $cleanName" }
            if (initialContent.isNotEmpty()) {
                target.writeText(initialContent)
            }
            target
        }
    }

    suspend fun renameEntry(path: String, newName: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = newName.trim()
            require(cleanName.isNotEmpty() && !cleanName.contains("/")) { "Invalid name" }
            val src = File(path)
            check(src.exists()) { "Source does not exist" }
            val dst = File(src.parentFile, cleanName)
            check(!dst.exists()) { "Target already exists: $cleanName" }
            check(src.renameTo(dst)) { "Rename failed" }
            dst
        }
    }

    suspend fun copyEntries(sourcePaths: List<String>, targetDirPath: String): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                val targetDir = File(targetDirPath)
                check(targetDir.exists() && targetDir.isDirectory) { "Target folder unavailable" }
                var count = 0
                sourcePaths.forEach { srcPath ->
                    val src = File(srcPath)
                    if (src.exists()) {
                        val dst = uniqueTargetFile(targetDir, src.name)
                        if (src.isDirectory) {
                            check(src.copyRecursively(dst, overwrite = false)) { "Failed to copy ${src.name}" }
                        } else {
                            src.copyTo(dst, overwrite = false)
                        }
                        count++
                    }
                }
                count
            }
        }

    suspend fun moveEntries(sourcePaths: List<String>, targetDirPath: String): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                val targetDir = File(targetDirPath)
                check(targetDir.exists() && targetDir.isDirectory) { "Target folder unavailable" }
                var count = 0
                sourcePaths.forEach { srcPath ->
                    val src = File(srcPath)
                    if (src.exists() && src.parentFile?.absolutePath != targetDir.absolutePath) {
                        val dst = uniqueTargetFile(targetDir, src.name)
                        if (!src.renameTo(dst)) {
                            if (src.isDirectory) {
                                check(src.copyRecursively(dst, overwrite = false)) { "Failed to move ${src.name}" }
                                check(src.deleteRecursively()) { "Copied but failed to remove ${src.name}" }
                            } else {
                                src.copyTo(dst, overwrite = false)
                                check(src.delete()) { "Copied but failed to remove ${src.name}" }
                            }
                        }
                        count++
                    }
                }
                count
            }
        }

    suspend fun moveToTrash(paths: List<String>): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val trashDir = File(Environment.getExternalStorageDirectory(), ".ferrofiles_trash")
            if (!trashDir.exists()) trashDir.mkdirs()
            val movedPaths = mutableListOf<String>()
            paths.forEach { path ->
                val src = File(path)
                if (src.exists()) {
                    val dst = uniqueTargetFile(trashDir, "${System.currentTimeMillis()}_${src.name}")
                    val ok = if (src.renameTo(dst)) {
                        true
                    } else if (src.isDirectory) {
                        src.copyRecursively(dst, overwrite = true) && src.deleteRecursively()
                    } else {
                        src.copyTo(dst, overwrite = true)
                        src.delete()
                    }
                    if (ok) movedPaths.add(path)
                }
            }
            removePathsFromIndex(movedPaths)
            movedPaths.size
        }
    }

    suspend fun deletePermanently(paths: List<String>): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val deletedPaths = mutableListOf<String>()
            paths.forEach { path ->
                val target = File(path)
                if (target.exists()) {
                    val ok = if (target.isDirectory) target.deleteRecursively() else target.delete()
                    check(ok) { "Failed to delete ${target.name}" }
                    deletedPaths.add(path)
                }
            }
            removePathsFromIndex(deletedPaths)
            deletedPaths.size
        }
    }

    suspend fun writeTextFile(path: String, content: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            File(path).writeText(content)
        }
    }

    fun shareFiles(context: Context, entries: List<FerroFileEntry>) {
        val files = entries.filter { !it.isDirectory }.map { File(it.path) }.filter { it.exists() }
        if (files.isEmpty()) {
            Toast.makeText(context, "No readable files to share", Toast.LENGTH_SHORT).show()
            return
        }
        val uris = ArrayList(
            files.mapNotNull { file ->
                runCatching { WhatsAppShareHelper.getUriForFile(context, file) }.getOrNull()
            }
        )
        if (uris.isEmpty()) {
            Toast.makeText(context, "Unable to expose selected files via FileProvider", Toast.LENGTH_SHORT).show()
            return
        }
        val mimes = entries.filter { !it.isDirectory }.map { it.mimeType.ifBlank { "*/*" } }.distinct()
        val mime = when {
            mimes.size == 1 -> mimes.first().ifBlank { "*/*" }
            mimes.all { it.startsWith("image/") } -> "image/*"
            mimes.all { it.startsWith("video/") } -> "video/*"
            mimes.all { it.startsWith("audio/") } -> "audio/*"
            else -> "*/*"
        }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uris.first())
                clipData = ClipData.newRawUri(null, uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = mime
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                val cd = ClipData.newRawUri(null, uris.first())
                uris.drop(1).forEach { cd.addItem(ClipData.Item(it)) }
                clipData = cd
            }
        }.apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Share ${uris.size} file(s)").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            context.startActivity(chooser)
        }.onFailure {
            Toast.makeText(context, "Unable to share: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
        }
    }

    suspend fun getScanSummaryStats(): ScanSummaryStats? = withContext(Dispatchers.IO) {
        if (!nativeLoaded) return@withContext null
        runCatching {
            val resp = JSONObject(FerroNative.getScanStats())
            if (!resp.optBoolean("ok", false)) return@runCatching null
            val data = resp.optJSONObject("data") ?: return@runCatching null
            ScanSummaryStats(
                totalFiles = data.optLong("total_files", 0L),
                totalDirs = data.optLong("total_dirs", 0L),
                totalBytes = data.optLong("total_bytes", 0L),
                durationMs = data.optLong("duration_ms", 0L)
            )
        }.getOrNull()
    }

    suspend fun getTimelineMedia(limit: Int = 300, offset: Int = 0): List<FerroFileEntry> =
        withContext(Dispatchers.IO) {
            if (nativeLoaded) {
                val nativeResults = runCatching {
                    val resp = JSONObject(FerroNative.getTimelineMedia(limit, offset))
                    if (resp.optBoolean("ok", false)) {
                        parseNativeFileEntries(resp.optJSONArray("data") ?: JSONArray())
                    } else {
                        emptyList()
                    }
                }.getOrDefault(emptyList())
                if (nativeResults.isNotEmpty()) {
                    hasCachedIndex = true
                    return@withContext nativeResults
                }
            }

            val mediaStoreResults = queryMediaStoreTimeline(limit = limit, offset = offset)
            if (mediaStoreResults.isNotEmpty()) {
                return@withContext mediaStoreResults
            }

            // Last-resort fallback: scan common media directories only if MediaStore & SQLite are empty
            val mediaDirs = listOf(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            )
            mediaDirs.asSequence()
                .filter { it.exists() && it.isDirectory }
                .flatMap { dir ->
                    dir.walkTopDown()
                        .onEnter { !it.name.startsWith(".") }
                        .filter { it.isFile }
                }
                .mapIndexed { idx, file -> file.toFerroEntry(idx.toLong()) }
                .filter { it.category == FileCategory.IMAGE || it.category == FileCategory.VIDEO }
                .sortedByDescending { it.mtimeEpochSec }
                .drop(offset)
                .take(limit)
                .toList()
        }

    suspend fun getSmartAlbumMedia(
        albumId: String,
        folderHint: String,
        limit: Int = 300
    ): List<FerroFileEntry> = withContext(Dispatchers.IO) {
        if (nativeLoaded) {
            val albumEnumName = when (albumId) {
                "camera" -> "Camera"
                "wa_images" -> "WhatsAppImages"
                "wa_video" -> "WhatsAppVideo"
                "screenshots" -> "Screenshots"
                "downloads" -> "Downloads"
                else -> albumId
            }
            val nativeResults = runCatching {
                val resp = JSONObject(FerroNative.getSmartAlbumMedia(albumEnumName, limit, 0))
                if (resp.optBoolean("ok", false)) {
                    parseNativeFileEntries(resp.optJSONArray("data") ?: JSONArray())
                } else {
                    emptyList()
                }
            }.getOrDefault(emptyList())
            if (nativeResults.isNotEmpty()) {
                hasCachedIndex = true
                return@withContext nativeResults
            }
        }

        val mediaStoreResults = queryMediaStoreAlbumMedia(albumId = albumId, limit = limit)
        if (mediaStoreResults.isNotEmpty()) {
            return@withContext mediaStoreResults
        }

        val targetHint = folderHint.ifBlank {
            resolveSmartAlbumHint(Environment.getExternalStorageDirectory(), albumId, "")
        }
        listDirectory(
            path = targetHint,
            sortField = SortField.MTIME_DESC,
            limit = limit
        ).filter { !it.isDirectory && (it.category == FileCategory.IMAGE || it.category == FileCategory.VIDEO) }
    }

    @Suppress("DEPRECATION")
    private fun queryMediaStoreTimeline(limit: Int, offset: Int): List<FerroFileEntry> {
        val ctx = appContext ?: return emptyList()
        val uri = MediaStore.Files.getContentUri("external")
        val projection = buildMediaProjection()
        val selection = "(${MediaStore.Files.FileColumns.MEDIA_TYPE} = ? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?) AND ${MediaStore.Files.FileColumns.SIZE} > 0"
        val selectionArgs = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
        )
        return runCatching {
            queryMediaCursor(
                ctx = ctx,
                uri = uri,
                projection = projection,
                selection = selection,
                selectionArgs = selectionArgs,
                limit = limit,
                offset = offset
            )
        }.getOrDefault(emptyList())
    }

    @Suppress("DEPRECATION")
    private fun queryMediaStoreAlbumMedia(albumId: String, limit: Int): List<FerroFileEntry> {
        val ctx = appContext ?: return emptyList()
        val uri = MediaStore.Files.getContentUri("external")
        val projection = buildMediaProjection()
        val dataCol = MediaStore.Files.FileColumns.DATA
        val typeCol = MediaStore.Files.FileColumns.MEDIA_TYPE
        val sizeCol = MediaStore.Files.FileColumns.SIZE

        val (selection, selectionArgs) = when (albumId) {
            "camera" -> {
                "($typeCol = ? OR $typeCol = ?) AND $sizeCol > 0 AND $dataCol LIKE ?" to arrayOf(
                    MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
                    "%/DCIM/Camera/%"
                )
            }
            "wa_images" -> {
                "$typeCol = ? AND $sizeCol > 0 AND $dataCol LIKE ?" to arrayOf(
                    MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                    "%/WhatsApp Images/%"
                )
            }
            "wa_video" -> {
                "$typeCol = ? AND $sizeCol > 0 AND $dataCol LIKE ?" to arrayOf(
                    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
                    "%/WhatsApp Video/%"
                )
            }
            "screenshots" -> {
                "$typeCol = ? AND $sizeCol > 0 AND $dataCol LIKE ?" to arrayOf(
                    MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                    "%/Screenshots/%"
                )
            }
            "downloads" -> {
                "($typeCol = ? OR $typeCol = ?) AND $sizeCol > 0 AND ($dataCol LIKE ? OR $dataCol LIKE ?)" to arrayOf(
                    MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
                    "%/Download/%",
                    "%/Downloads/%"
                )
            }
            else -> return emptyList()
        }

        return runCatching {
            queryMediaCursor(
                ctx = ctx,
                uri = uri,
                projection = projection,
                selection = selection,
                selectionArgs = selectionArgs,
                limit = limit,
                offset = 0
            )
        }.getOrDefault(emptyList())
    }

    @Suppress("DEPRECATION")
    private fun queryMediaStoreSmartAlbums(storageRoot: File): List<SmartAlbum> {
        val ctx = appContext ?: return emptyList()
        val uri = MediaStore.Files.getContentUri("external")
        val dataCol = MediaStore.Files.FileColumns.DATA
        val typeCol = MediaStore.Files.FileColumns.MEDIA_TYPE
        val sizeCol = MediaStore.Files.FileColumns.SIZE
        val projection = arrayOf(dataCol, typeCol)
        val selection = "($typeCol = ? OR $typeCol = ?) AND $sizeCol > 0 AND (" +
            "$dataCol LIKE '%/DCIM/Camera/%' OR " +
            "$dataCol LIKE '%/WhatsApp Images/%' OR " +
            "$dataCol LIKE '%/WhatsApp Video/%' OR " +
            "$dataCol LIKE '%/Screenshots/%' OR " +
            "$dataCol LIKE '%/Download/%' OR " +
            "$dataCol LIKE '%/Downloads/%')"
        val selectionArgs = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
        )
        val sortOrder = "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"

        val counts = HashMap<String, Int>(5)
        val covers = HashMap<String, String>(5)

        runCatching {
            ctx.contentResolver.query(uri, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
                val dataIdx = cursor.getColumnIndex(dataCol)
                val typeIdx = cursor.getColumnIndex(typeCol)
                if (dataIdx < 0 || typeIdx < 0) return@use
                while (cursor.moveToNext()) {
                    val path = cursor.getString(dataIdx) ?: continue
                    val name = path.substringAfterLast('/')
                    if (name.startsWith(".")) continue
                    val mediaType = cursor.getInt(typeIdx)
                    val lower = path.lowercase()
                    val albumId = when {
                        lower.contains("/dcim/camera/") -> "camera"
                        lower.contains("/whatsapp images/") && mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> "wa_images"
                        lower.contains("/whatsapp video/") && mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> "wa_video"
                        lower.contains("/screenshots/") && mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> "screenshots"
                        lower.contains("/download/") || lower.contains("/downloads/") -> "downloads"
                        else -> null
                    } ?: continue
                    counts[albumId] = (counts[albumId] ?: 0) + 1
                    if (!covers.containsKey(albumId)) {
                        covers[albumId] = path
                    }
                }
            }
        }

        if (counts.isEmpty()) return emptyList()

        val specs = listOf(
            Triple("camera", "Camera", File(storageRoot, "DCIM/Camera").absolutePath),
            Triple("wa_images", "WhatsApp Images", resolveWhatsAppFolder(storageRoot, "WhatsApp Images").absolutePath),
            Triple("wa_video", "WhatsApp Video", resolveWhatsAppFolder(storageRoot, "WhatsApp Video").absolutePath),
            Triple("screenshots", "Screenshots", File(storageRoot, "Pictures/Screenshots").absolutePath),
            Triple("downloads", "Downloads", File(storageRoot, "Download").absolutePath)
        )
        return specs.mapNotNull { (id, title, hint) ->
            val count = counts[id] ?: 0
            if (count <= 0) null
            else SmartAlbum(
                id = id,
                title = title,
                folderHint = hint,
                itemCount = count,
                coverPath = covers[id]
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun buildMediaProjection(): Array<String> {
        val base = mutableListOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.MEDIA_TYPE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            base.add(MediaStore.MediaColumns.DURATION)
        }
        return base.toTypedArray()
    }

    @Suppress("DEPRECATION")
    private fun queryMediaCursor(
        ctx: Context,
        uri: android.net.Uri,
        projection: Array<String>,
        selection: String,
        selectionArgs: Array<String>,
        limit: Int,
        offset: Int
    ): List<FerroFileEntry> {
        val sortOrder = "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
        val items = ArrayList<FerroFileEntry>(limit.coerceAtMost(500))
        ctx.contentResolver.query(uri, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns._ID)
            val dataIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)
            val nameIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
            val mtimeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
            val mimeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE)
            val typeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val durIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cursor.getColumnIndex(MediaStore.MediaColumns.DURATION)
            } else {
                -1
            }
            if (dataIdx < 0) return emptyList()
            if (offset > 0 && !cursor.moveToPosition(offset - 1)) return emptyList()
            while (items.size < limit && cursor.moveToNext()) {
                val path = cursor.getString(dataIdx) ?: continue
                if (path.isBlank()) continue
                val name = (if (nameIdx >= 0) cursor.getString(nameIdx) else null)
                    ?.takeIf { it.isNotBlank() }
                    ?: path.substringAfterLast('/')
                if (name.startsWith(".")) continue
                val ext = name.substringAfterLast('.', "").lowercase()
                val mediaType = if (typeIdx >= 0) cursor.getInt(typeIdx) else MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
                val isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val mime = (if (mimeIdx >= 0) cursor.getString(mimeIdx) else null)
                    ?.takeIf { it.isNotBlank() }
                    ?: if (isVideo) "video/*" else "image/*"
                val durationMs = if (durIdx >= 0) cursor.getLong(durIdx).takeIf { it > 0L } else null
                items.add(
                    FerroFileEntry(
                        id = if (idIdx >= 0) cursor.getLong(idIdx) else items.size.toLong(),
                        name = name,
                        path = path,
                        isDirectory = false,
                        sizeBytes = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L,
                        mtimeEpochSec = if (mtimeIdx >= 0) cursor.getLong(mtimeIdx) else 0L,
                        mimeType = mime,
                        category = if (isVideo) FileCategory.VIDEO else FileCategory.IMAGE,
                        extension = ext,
                        durationMs = durationMs
                    )
                )
            }
        }
        return items
    }

    suspend fun getOrCreateThumbnail(filePath: String, maxSizePx: Int = 320): String? =
        withContext(Dispatchers.IO) {
            thumbPathCache[filePath]?.let { cached ->
                if (File(cached).exists()) return@withContext cached
            }
            if (!nativeLoaded || appCacheDirPath.isBlank()) return@withContext null
            runCatching {
                val resp = JSONObject(FerroNative.getOrCreateThumbnail(filePath, appCacheDirPath, maxSizePx))
                if (resp.optBoolean("ok", false)) {
                    val thumb = resp.optString("data", "")
                    if (thumb.isNotEmpty() && File(thumb).exists()) {
                        thumbPathCache[filePath] = thumb
                        thumb
                    } else null
                } else null
            }.getOrNull()
        }

    suspend fun compressZip(paths: List<String>, destZipPath: String): Result<String> =
        withContext(Dispatchers.IO) {
            if (nativeLoaded) {
                val nativeRes = runCatching {
                    val jsonPaths = JSONArray(paths).toString()
                    val resp = JSONObject(FerroNative.compressZip(jsonPaths, destZipPath))
                    if (resp.optBoolean("ok", false)) {
                        resp.optString("data", destZipPath)
                    } else {
                        error(resp.optString("error", "Zip failed"))
                    }
                }
                if (nativeRes.isSuccess) return@withContext nativeRes
            }
            runCatching {
                val outFile = File(destZipPath)
                ZipOutputStream(outFile.outputStream().buffered()).use { zos ->
                    paths.forEach { p ->
                        val src = File(p)
                        if (src.exists()) {
                            zipRecursive(src, src.name, zos)
                        }
                    }
                }
                destZipPath
            }
        }

    private fun zipRecursive(file: File, entryName: String, zos: ZipOutputStream) {
        if (file.isDirectory) {
            val children = file.listFiles().orEmpty()
            if (children.isEmpty()) {
                zos.putNextEntry(ZipEntry("$entryName/"))
                zos.closeEntry()
            } else {
                children.forEach { child ->
                    zipRecursive(child, "$entryName/${child.name}", zos)
                }
            }
        } else {
            zos.putNextEntry(ZipEntry(entryName))
            file.inputStream().buffered().use { it.copyTo(zos) }
            zos.closeEntry()
        }
    }

    suspend fun extractZip(zipPath: String, destDir: String): Result<Int> =
        withContext(Dispatchers.IO) {
            if (nativeLoaded) {
                val nativeRes = runCatching {
                    val resp = JSONObject(FerroNative.extractZip(zipPath, destDir))
                    if (resp.optBoolean("ok", false)) {
                        resp.optInt("data", 1)
                    } else {
                        error(resp.optString("error", "Extract failed"))
                    }
                }
                if (nativeRes.isSuccess) return@withContext nativeRes
            }
            runCatching {
                val destRoot = File(destDir).canonicalFile
                destRoot.mkdirs()
                var count = 0
                ZipInputStream(File(zipPath).inputStream().buffered()).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val outFile = File(destRoot, entry.name).canonicalFile
                        check(outFile.path.startsWith(destRoot.path + File.separator) || outFile == destRoot) {
                            "Zip-Slip blocked: ${entry.name}"
                        }
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            outFile.outputStream().buffered().use { zis.copyTo(it) }
                            count++
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                count
            }
        }

    private fun parseArchiveFailure(errorMsg: String): Throwable {
        return when {
            errorMsg.startsWith("JOB_CANCELLED", ignoreCase = true) ||
                errorMsg.contains("cancelled", ignoreCase = true) -> {
                ArchiveJobCancelledException(
                    errorMsg.removePrefix("JOB_CANCELLED:").trim().ifBlank { "Operation cancelled" }
                )
            }
            errorMsg.startsWith("PASSWORD_REQUIRED", ignoreCase = true) ||
                (errorMsg.contains("password", ignoreCase = true) &&
                    (errorMsg.contains("required", ignoreCase = true) || errorMsg.contains("incorrect", ignoreCase = true) || errorMsg.contains("wrong", ignoreCase = true))) -> {
                ArchivePasswordRequiredException(
                    errorMsg.removePrefix("PASSWORD_REQUIRED:").trim().ifBlank { "Password required for encrypted archive" }
                )
            }
            else -> IllegalStateException(errorMsg)
        }
    }

    suspend fun listArchiveEntries(
        archivePath: String,
        password: String = ""
    ): Result<List<ArchiveEntryInfo>> = withContext(Dispatchers.IO) {
        if (nativeLoaded) {
            return@withContext runCatching {
                val resp = JSONObject(FerroNative.listArchiveEntries(archivePath, password))
                if (!resp.optBoolean("ok", false)) {
                    throw parseArchiveFailure(resp.optString("error", "Unable to list archive"))
                }
                val arr = resp.optJSONArray("data") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val internalPath = o.optString("internal_path")
                        add(
                            ArchiveEntryInfo(
                                internalPath = internalPath,
                                name = o.optString("name").ifBlank {
                                    internalPath.trimEnd('/').substringAfterLast('/')
                                },
                                isDir = o.optBoolean("is_dir", false),
                                sizeBytes = o.optLong("size", 0L),
                                compressedSizeBytes = o.optLong("compressed_size", 0L),
                                isEncrypted = o.optBoolean("is_encrypted", false),
                                modifiedEpochSec = o.optLong("modified_epoch_sec", 0L)
                            )
                        )
                    }
                }
            }
        }

        // JVM fallback for ZIP-family archives when native engine is inactive
        runCatching {
            val lower = archivePath.lowercase()
            check(lower.endsWith(".zip") || lower.endsWith(".apk") || lower.endsWith(".xapk") || lower.endsWith(".jar") || lower.endsWith(".cbz")) {
                "Rust Native engine required for this archive format"
            }
            ZipFile(archivePath).use { zf ->
                val list = mutableListOf<ArchiveEntryInfo>()
                val entries = zf.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    val clean = e.name.trimEnd('/')
                    list.add(
                        ArchiveEntryInfo(
                            internalPath = e.name,
                            name = clean.substringAfterLast('/'),
                            isDir = e.isDirectory,
                            sizeBytes = e.size.coerceAtLeast(0L),
                            compressedSizeBytes = e.compressedSize.coerceAtLeast(0L),
                            isEncrypted = false,
                            modifiedEpochSec = e.time / 1000L
                        )
                    )
                }
                list
            }
        }
    }

    suspend fun extractArchive(
        archivePath: String,
        destDir: String,
        selectedPaths: List<String> = emptyList(),
        password: String = "",
        conflictMode: ArchiveConflictMode = ArchiveConflictMode.OVERWRITE
    ): Result<ArchiveExtractResult> = withContext(Dispatchers.IO) {
        if (nativeLoaded) {
            return@withContext runCatching {
                val jsonSelected = JSONArray(selectedPaths).toString()
                val resp = JSONObject(
                    FerroNative.extractArchive(
                        archivePath = archivePath,
                        destDir = destDir,
                        selectedPathsJson = jsonSelected,
                        password = password,
                        conflictMode = conflictMode.modeId
                    )
                )
                if (!resp.optBoolean("ok", false)) {
                    throw parseArchiveFailure(resp.optString("error", "Extraction failed"))
                }
                val d = resp.getJSONObject("data")
                ArchiveExtractResult(
                    extractedFiles = d.optInt("extracted_files", 0),
                    skippedFiles = d.optInt("skipped_files", 0),
                    totalBytes = d.optLong("total_bytes", 0L),
                    destDir = d.optString("dest_dir", destDir)
                )
            }
        }

        val countRes = extractZip(archivePath, destDir)
        countRes.map { count ->
            ArchiveExtractResult(
                extractedFiles = count,
                skippedFiles = 0,
                totalBytes = 0L,
                destDir = destDir
            )
        }
    }

    suspend fun extractArchiveSinglePreview(
        archivePath: String,
        internalPath: String,
        password: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            check(appCacheDirPath.isNotBlank()) { "Cache directory unavailable" }
            if (nativeLoaded) {
                val resp = JSONObject(
                    FerroNative.extractArchiveSinglePreview(archivePath, internalPath, appCacheDirPath, password)
                )
                if (!resp.optBoolean("ok", false)) {
                    throw parseArchiveFailure(resp.optString("error", "Preview extraction failed"))
                }
                return@runCatching resp.optString("data")
            }

            // JVM ZIP fallback
            val previewRoot = File(appCacheDirPath, "archive_preview").apply { mkdirs() }
            val safeName = File(internalPath).name.ifBlank { "preview.bin" }
            val outFile = File(previewRoot, "${System.currentTimeMillis()}_$safeName")
            ZipFile(archivePath).use { zf ->
                val entry = zf.getEntry(internalPath) ?: error("Entry not found in archive: $internalPath")
                zf.getInputStream(entry).use { input ->
                    outFile.outputStream().buffered().use { out -> input.copyTo(out) }
                }
            }
            outFile.absolutePath
        }
    }

    suspend fun compressArchive(
        paths: List<String>,
        destPath: String,
        format: ArchiveFormat,
        level: ArchiveCompressionLevel,
        password: String = ""
    ): Result<ArchiveCompressResult> = withContext(Dispatchers.IO) {
        if (nativeLoaded) {
            return@withContext runCatching {
                val jsonPaths = JSONArray(paths).toString()
                val resp = JSONObject(
                    FerroNative.compressArchive(jsonPaths, destPath, format.formatId, level.level, password)
                )
                if (!resp.optBoolean("ok", false)) {
                    throw parseArchiveFailure(resp.optString("error", "Archive creation failed"))
                }
                val d = resp.getJSONObject("data")
                ArchiveCompressResult(
                    destPath = d.optString("dest_path", destPath),
                    archiveSizeBytes = d.optLong("archive_size", File(destPath).length()),
                    entryCount = d.optInt("entry_count", paths.size)
                )
            }
        }

        if (format == ArchiveFormat.ZIP && password.isEmpty()) {
            return@withContext compressZip(paths, destPath).map { outPath ->
                ArchiveCompressResult(
                    destPath = outPath,
                    archiveSizeBytes = File(outPath).length(),
                    entryCount = paths.size
                )
            }
        }

        Result.failure(IllegalStateException("Rust Native engine required for ${format.label} / encrypted compression"))
    }

    suspend fun testArchive(
        archivePath: String,
        password: String = ""
    ): Result<ArchiveTestResult> = withContext(Dispatchers.IO) {
        runCatching {
            check(nativeLoaded) { "Rust Native engine required for Archive Integrity Test" }
            val resp = JSONObject(FerroNative.testArchive(archivePath, password))
            if (!resp.optBoolean("ok", false)) {
                throw parseArchiveFailure(resp.optString("error", "Archive integrity test failed"))
            }
            val d = resp.getJSONObject("data")
            ArchiveTestResult(
                ok = d.optBoolean("ok", true),
                testedEntries = d.optInt("tested_entries", 0),
                totalBytes = d.optLong("total_bytes", 0L),
                encryptedEntries = d.optInt("encrypted_entries", 0),
                message = d.optString("message", "Archive integrity OK")
            )
        }
    }

    suspend fun compressArchiveSplit(
        paths: List<String>,
        destPath: String,
        format: ArchiveFormat,
        level: ArchiveCompressionLevel,
        password: String = "",
        splitBytes: Long = 0L,
        jobId: String
    ): Result<ArchiveSplitResult> = withContext(Dispatchers.IO) {
        if (nativeLoaded) {
            return@withContext runCatching {
                val jsonPaths = JSONArray(paths).toString()
                val resp = JSONObject(
                    FerroNative.compressArchiveSplit(
                        pathsJson = jsonPaths,
                        destPath = destPath,
                        format = format.formatId,
                        level = level.level,
                        password = password,
                        splitBytes = splitBytes,
                        jobId = jobId
                    )
                )
                if (!resp.optBoolean("ok", false)) {
                    throw parseArchiveFailure(resp.optString("error", "Archive creation failed"))
                }
                val d = resp.getJSONObject("data")
                val partsArr = d.optJSONArray("parts") ?: JSONArray()
                val parts = buildList {
                    for (i in 0 until partsArr.length()) {
                        add(partsArr.optString(i))
                    }
                }.ifEmpty { listOf(destPath) }
                ArchiveSplitResult(
                    parts = parts,
                    totalBytes = d.optLong("total_bytes", File(parts.first()).length()),
                    entryCount = d.optInt("entry_count", paths.size)
                )
            }
        }

        if (format == ArchiveFormat.ZIP && password.isEmpty() && splitBytes <= 0L) {
            return@withContext compressZip(paths, destPath).map { outPath ->
                ArchiveSplitResult(
                    parts = listOf(outPath),
                    totalBytes = File(outPath).length(),
                    entryCount = paths.size
                )
            }
        }

        Result.failure(IllegalStateException("Rust Native engine required for Split / ${format.label} compression"))
    }

    suspend fun extractArchiveJob(
        archivePath: String,
        destDir: String,
        selectedPaths: List<String> = emptyList(),
        password: String = "",
        conflictMode: ArchiveConflictMode = ArchiveConflictMode.OVERWRITE,
        jobId: String
    ): Result<ArchiveExtractResult> = withContext(Dispatchers.IO) {
        if (nativeLoaded) {
            return@withContext runCatching {
                val jsonSelected = JSONArray(selectedPaths).toString()
                val resp = JSONObject(
                    FerroNative.extractArchiveJob(
                        archivePath = archivePath,
                        destDir = destDir,
                        selectedPathsJson = jsonSelected,
                        password = password,
                        conflictMode = conflictMode.modeId,
                        jobId = jobId
                    )
                )
                if (!resp.optBoolean("ok", false)) {
                    throw parseArchiveFailure(resp.optString("error", "Extraction failed"))
                }
                val d = resp.getJSONObject("data")
                ArchiveExtractResult(
                    extractedFiles = d.optInt("extracted_files", 0),
                    skippedFiles = d.optInt("skipped_files", 0),
                    totalBytes = d.optLong("total_bytes", 0L),
                    destDir = d.optString("dest_dir", destDir)
                )
            }
        }

        extractZip(archivePath, destDir).map { count ->
            ArchiveExtractResult(
                extractedFiles = count,
                skippedFiles = 0,
                totalBytes = 0L,
                destDir = destDir
            )
        }
    }

    fun getArchiveProgress(jobId: String): ArchiveProgressInfo? {
        if (!nativeLoaded) return null
        return runCatching {
            val resp = JSONObject(FerroNative.getArchiveProgress(jobId))
            if (!resp.optBoolean("ok", false)) return@runCatching null
            val d = resp.optJSONObject("data") ?: return@runCatching null
            ArchiveProgressInfo(
                jobId = d.optString("job_id", jobId),
                processedBytes = d.optLong("processed_bytes", 0L),
                totalBytes = d.optLong("total_bytes", 0L),
                processedEntries = d.optInt("processed_entries", 0),
                totalEntries = d.optInt("total_entries", 0),
                currentItem = d.optString("current_item", ""),
                done = d.optBoolean("done", false),
                cancelled = d.optBoolean("cancelled", false)
            )
        }.getOrNull()
    }

    fun cancelArchiveJob(jobId: String): Boolean {
        if (!nativeLoaded) return false
        return runCatching {
            val resp = JSONObject(FerroNative.cancelArchiveJob(jobId))
            resp.optBoolean("ok", false)
        }.getOrDefault(false)
    }

    suspend fun listTrash(limit: Int = 100): List<TrashItem> = withContext(Dispatchers.IO) {
        val items = mutableListOf<TrashItem>()
        if (nativeLoaded) {
            runCatching {
                val resp = JSONObject(FerroNative.listTrash(limit))
                if (resp.optBoolean("ok", false)) {
                    val arr = resp.optJSONArray("data") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        items.add(
                            TrashItem(
                                id = obj.optLong("id", 0L),
                                originalPath = obj.optString("original_path"),
                                trashPath = obj.optString("trash_path"),
                                sizeBytes = obj.optLong("size", 0L),
                                deletedAtSec = obj.optLong("deleted_at", 0L)
                            )
                        )
                    }
                }
            }
        }
        val trashDir = File(Environment.getExternalStorageDirectory(), ".ferrofiles_trash")
        if (trashDir.exists() && trashDir.isDirectory) {
            val existingTrashPaths = items.mapTo(HashSet()) { it.trashPath }
            trashDir.listFiles()?.sortedByDescending { it.lastModified() }?.take(limit)?.forEach { f ->
                if (f.absolutePath !in existingTrashPaths) {
                    val cleanName = f.name.substringAfter("_", f.name)
                    val guessedOrig = File(Environment.getExternalStorageDirectory(), cleanName).absolutePath
                    items.add(
                        TrashItem(
                            id = -f.absolutePath.hashCode().toLong(),
                            originalPath = guessedOrig,
                            trashPath = f.absolutePath,
                            sizeBytes = if (f.isDirectory) 0L else f.length(),
                            deletedAtSec = f.lastModified() / 1000L
                        )
                    )
                }
            }
        }
        items
    }

    suspend fun restoreTrash(item: TrashItem): Result<Unit> = withContext(Dispatchers.IO) {
        if (nativeLoaded && item.id > 0L) {
            val nativeRes = runCatching {
                val resp = JSONObject(FerroNative.restoreTrash(item.id))
                if (resp.optBoolean("ok", false)) Unit
                else error(resp.optString("error", "Restore failed"))
            }
            if (nativeRes.isSuccess) return@withContext nativeRes
        }
        runCatching {
            val src = File(item.trashPath)
            check(src.exists()) { "Trash item missing" }
            val dstParent = File(item.originalPath).parentFile ?: Environment.getExternalStorageDirectory()
            dstParent.mkdirs()
            val dst = uniqueTargetFile(dstParent, File(item.originalPath).name)
            if (!src.renameTo(dst)) {
                if (src.isDirectory) {
                    src.copyRecursively(dst, overwrite = false)
                    src.deleteRecursively()
                } else {
                    src.copyTo(dst, overwrite = false)
                    src.delete()
                }
            }
            Unit
        }
    }

    suspend fun findJunkFiles(limit: Int = 100): List<FerroFileEntry> = withContext(Dispatchers.IO) {
        if (nativeLoaded) {
            ensureIndexedOnce()
            var nativeOk = false
            val nativeRes = runCatching {
                val resp = JSONObject(FerroNative.findJunkFiles(limit))
                nativeOk = resp.optBoolean("ok", false)
                if (nativeOk) {
                    hasCachedIndex = true
                    parseNativeFileEntries(resp.optJSONArray("data") ?: JSONArray())
                } else emptyList()
            }.getOrDefault(emptyList())
            if (nativeOk && (hasCachedIndex || nativeScanned || nativeRes.isNotEmpty())) {
                return@withContext nativeRes
            }
        }

        val root = Environment.getExternalStorageDirectory()
        if (!root.exists()) return@withContext emptyList()
        val junkExts = setOf("tmp", "log", "bak")
        root.walkTopDown()
            .onEnter { !it.name.startsWith(".") && it.name != "Android" }
            .filter {
                (it.isFile && it.extension.lowercase() in junkExts) ||
                    (it.isDirectory && it.absolutePath != root.absolutePath && it.listFiles()?.isEmpty() == true)
            }
            .take(limit)
            .mapIndexed { idx, file -> file.toFerroEntry(idx.toLong()) }
            .toList()
    }

    suspend fun batchRename(
        paths: List<String>,
        prefix: String,
        suffix: String,
        findText: String,
        replaceText: String,
        startNumber: Int
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (nativeLoaded) {
            val nativeRes = runCatching {
                val jsonPaths = JSONArray(paths).toString()
                val resp = JSONObject(
                    FerroNative.batchRename(jsonPaths, prefix, suffix, findText, replaceText, startNumber)
                )
                if (resp.optBoolean("ok", false)) {
                    resp.optJSONArray("data")?.length() ?: paths.size
                } else {
                    error(resp.optString("error", "Batch rename failed"))
                }
            }
            if (nativeRes.isSuccess) return@withContext nativeRes
        }

        runCatching {
            var count = 0
            paths.forEachIndexed { idx, p ->
                val src = File(p)
                if (src.exists()) {
                    val base = src.nameWithoutExtension
                    val ext = if (!src.isDirectory && src.extension.isNotEmpty()) ".${src.extension}" else ""
                    val replaced = if (findText.isNotEmpty()) base.replace(findText, replaceText) else base
                    val num = if (startNumber >= 0) "${startNumber + idx}_" else ""
                    val newName = "$prefix$num$replaced$suffix$ext"
                    val dst = File(src.parentFile, newName)
                    if (!dst.exists() && src.renameTo(dst)) count++
                }
            }
            count
        }
    }

    suspend fun getCategoryBreakdown(): List<StorageCategoryBreakdown> = withContext(Dispatchers.IO) {
        if (nativeLoaded) {
            if (!nativeScanned) {
                scanStorage(Environment.getExternalStorageDirectory().absolutePath)
            }
            val nativeRes = runCatching {
                val resp = JSONObject(FerroNative.getCategoryBreakdown())
                if (!resp.optBoolean("ok", false)) return@runCatching emptyList()
                val d = resp.optJSONObject("data") ?: return@runCatching emptyList()
                val total = d.optLong("total_bytes", 0L)
                if (total <= 0L) return@runCatching emptyList()
                listOf(
                    StorageCategoryBreakdown("Images (${d.optLong("image_count", 0)})", d.optLong("image_bytes", 0L), 0xFFFF6B35),
                    StorageCategoryBreakdown("Video (${d.optLong("video_count", 0)})", d.optLong("video_bytes", 0L), 0xFF4F46E5),
                    StorageCategoryBreakdown("Audio (${d.optLong("audio_count", 0)})", d.optLong("audio_bytes", 0L), 0xFF0D9488),
                    StorageCategoryBreakdown("Documents (${d.optLong("document_count", 0)})", d.optLong("document_bytes", 0L), 0xFFFFB300),
                    StorageCategoryBreakdown("APK & Archives (${d.optLong("archive_apk_count", 0)})", d.optLong("archive_apk_bytes", 0L), 0xFFE11D48),
                    StorageCategoryBreakdown("Other (${d.optLong("other_count", 0)})", d.optLong("other_bytes", 0L), 0xFF38BDF8)
                ).filter { it.bytes > 0L }
            }.getOrDefault(emptyList())
            if (nativeRes.isNotEmpty()) return@withContext nativeRes
        }
        emptyList()
    }

    suspend fun vaultEncryptFile(
        srcPath: String,
        vaultDir: String,
        keyHex: String,
        deleteSource: Boolean = true
    ): Result<VaultEntry> = withContext(Dispatchers.IO) {
        runCatching {
            check(nativeLoaded) { "Rust Native engine required for XChaCha20-Poly1305 Vault" }
            File(vaultDir).mkdirs()
            val resp = JSONObject(FerroNative.vaultEncryptFile(srcPath, vaultDir, keyHex, deleteSource))
            check(resp.optBoolean("ok", false)) { resp.optString("error", "Vault encryption failed") }
            val d = resp.getJSONObject("data")
            VaultEntry(
                id = d.optString("id"),
                origName = d.optString("orig_name"),
                origPath = d.optString("orig_path"),
                origSize = d.optLong("orig_size", 0L),
                lockedAtSec = d.optLong("locked_at", 0L),
                vaultPath = d.optString("vault_path")
            )
        }
    }

    suspend fun vaultDecryptFile(
        vaultPath: String,
        destDir: String,
        keyHex: String,
        deleteVaultFile: Boolean = true
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            check(nativeLoaded) { "Rust Native engine required for XChaCha20-Poly1305 Vault" }
            File(destDir).mkdirs()
            val resp = JSONObject(FerroNative.vaultDecryptFile(vaultPath, destDir, keyHex, deleteVaultFile))
            check(resp.optBoolean("ok", false)) { resp.optString("error", "Vault decryption failed") }
            resp.optString("data")
        }
    }

    suspend fun vaultListEntries(vaultDir: String, keyHex: String): List<VaultEntry> =
        withContext(Dispatchers.IO) {
            if (!nativeLoaded) return@withContext emptyList()
            runCatching {
                File(vaultDir).mkdirs()
                val resp = JSONObject(FerroNative.vaultListEntries(vaultDir, keyHex))
                if (!resp.optBoolean("ok", false)) return@runCatching emptyList()
                val arr = resp.optJSONArray("data") ?: return@runCatching emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val d = arr.getJSONObject(i)
                        add(
                            VaultEntry(
                                id = d.optString("id"),
                                origName = d.optString("orig_name"),
                                origPath = d.optString("orig_path"),
                                origSize = d.optLong("orig_size", 0L),
                                lockedAtSec = d.optLong("locked_at", 0L),
                                vaultPath = d.optString("vault_path")
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }

    private fun uniqueTargetFile(dir: File, desiredName: String): File {
        var candidate = File(dir, desiredName)
        if (!candidate.exists()) return candidate
        val dotIdx = desiredName.lastIndexOf('.')
        val base = if (dotIdx > 0) desiredName.substring(0, dotIdx) else desiredName
        val ext = if (dotIdx > 0) desiredName.substring(dotIdx) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($counter)$ext")
            counter++
        }
        return candidate
    }

    private fun resolveWhatsAppFolder(root: File, subFolder: String): File {
        val scoped = File(root, "Android/media/com.whatsapp/WhatsApp/Media/$subFolder")
        return if (scoped.exists()) scoped else File(root, "WhatsApp/Media/$subFolder")
    }

    fun File.toFerroEntry(id: Long = 0L): FerroFileEntry {
        val ext = if (isDirectory) "" else extension.lowercase()
        val mime = if (isDirectory) {
            "vnd.android.document/directory"
        } else {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
        val category = classifyExtension(ext, mime)
        return FerroFileEntry(
            id = id,
            name = name,
            path = absolutePath,
            isDirectory = isDirectory,
            sizeBytes = if (isDirectory) 0L else length(),
            mtimeEpochSec = lastModified() / 1000L,
            mimeType = mime,
            category = category,
            extension = ext
        )
    }

    fun classifyExtension(ext: String, mime: String): FileCategory = when {
        mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "raw", "dng") ->
            FileCategory.IMAGE
        mime.startsWith("video/") || ext in setOf("mp4", "mkv", "webm", "mov", "avi", "3gp") ->
            FileCategory.VIDEO
        mime.startsWith("audio/") || ext in setOf("mp3", "flac", "aac", "ogg", "opus", "wav", "m4a") ->
            FileCategory.AUDIO
        ext in setOf("apk", "apks", "xapk") ->
            FileCategory.APK
        ext in setOf("zip", "rar", "7z", "tar", "tgz", "gz", "bz2", "tbz2", "xz", "txz", "zst", "tzst", "jar", "cbz") ->
            FileCategory.ARCHIVE
        ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "json", "xml", "csv", "log") ->
            FileCategory.DOCUMENT
        else -> FileCategory.ALL
    }
}

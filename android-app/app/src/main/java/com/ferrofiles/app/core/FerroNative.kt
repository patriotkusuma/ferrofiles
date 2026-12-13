package com.ferrofiles.app.core

/**
 * JNI entry points matching `rust-core/src/jni_bridge.rs`.
 * Every method returns a JSON envelope: `{"ok":true,"data":...}` or `{"ok":false,"error":"..."}`.
 */
object FerroNative {
    val isLoaded: Boolean = try {
        System.loadLibrary("ferrofiles_core")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    external fun initEngine(dbPath: String): String
    external fun scanDirectory(rootPath: String): String
    external fun searchFts(query: String, limit: Int): String
    external fun findDuplicates(minSize: Long): String
    external fun findLargeFiles(minSize: Long, limit: Int): String
    external fun computeHashes(path: String): String

    // Batch 2 JNI methods
    external fun listDirectory(
        parentPath: String,
        showHidden: Boolean,
        sortBy: String,
        sortOrder: String,
        category: String,
        limit: Int,
        offset: Int
    ): String

    external fun getTimelineMedia(limit: Int, offset: Int): String
    external fun getSmartAlbums(): String
    external fun getSmartAlbumMedia(album: String, limit: Int, offset: Int): String
    external fun getOrCreateThumbnail(filePath: String, cacheDir: String, maxSizePx: Int): String
    external fun getScanStats(): String
    external fun compressZip(pathsJson: String, destZipPath: String): String
    external fun extractZip(zipPath: String, destDir: String): String
    external fun listTrash(limit: Int): String
    external fun restoreTrash(trashId: Long): String
    external fun findJunkFiles(limit: Int): String
    external fun removePathsFromIndex(pathsJson: String): String
    external fun batchRename(
        pathsJson: String,
        prefix: String,
        suffix: String,
        findText: String,
        replaceText: String,
        startNumber: Int
    ): String

    // Batch 3 JNI methods
    external fun getCategoryBreakdown(): String
    external fun vaultEncryptFile(
        srcPath: String,
        vaultDir: String,
        keyHex: String,
        deleteSource: Boolean
    ): String

    external fun vaultDecryptFile(
        vaultPath: String,
        destDir: String,
        keyHex: String,
        deleteVaultFile: Boolean
    ): String

    external fun vaultListEntries(vaultDir: String, keyHex: String): String

    // Batch 4 JNI methods (Full Archive Engine)
    external fun listArchiveEntries(archivePath: String, password: String): String
    external fun extractArchive(
        archivePath: String,
        destDir: String,
        selectedPathsJson: String,
        password: String,
        conflictMode: String
    ): String

    external fun extractArchiveSinglePreview(
        archivePath: String,
        internalPath: String,
        cacheDir: String,
        password: String
    ): String

    external fun compressArchive(
        pathsJson: String,
        destPath: String,
        format: String,
        level: Int,
        password: String
    ): String

    external fun testArchive(archivePath: String, password: String): String

    // Batch 5 JNI methods (Split Archive & Progress/Cancel Engine)
    external fun compressArchiveSplit(
        pathsJson: String,
        destPath: String,
        format: String,
        level: Int,
        password: String,
        splitBytes: Long,
        jobId: String
    ): String

    external fun extractArchiveJob(
        archivePath: String,
        destDir: String,
        selectedPathsJson: String,
        password: String,
        conflictMode: String,
        jobId: String
    ): String

    external fun getArchiveProgress(jobId: String): String
    external fun cancelArchiveJob(jobId: String): String
}

package com.ferrofiles.app.bridge

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import com.ferrofiles.app.R
import com.ferrofiles.app.core.FerroCoreBridge
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileNotFoundException

/**
 * Custom DocumentsProvider (PRD §6.1):
 * Registers FerroFiles as a fast Root Provider inside Android's System File Picker (DocumentsUI),
 * serving queries from the local index rather than slow ExternalStorageProvider binder traversal.
 */
class FerroDocumentsProvider : DocumentsProvider() {

    companion object {
        private const val ROOT_RECENT = "root_recent"
        private const val ROOT_WHATSAPP = "root_whatsapp"
        private const val ROOT_INTERNAL = "root_internal"

        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            Root.COLUMN_ROOT_ID,
            Root.COLUMN_MIME_TYPES,
            Root.COLUMN_FLAGS,
            Root.COLUMN_ICON,
            Root.COLUMN_TITLE,
            Root.COLUMN_SUMMARY,
            Root.COLUMN_DOCUMENT_ID
        )

        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_FLAGS,
            Document.COLUMN_SIZE
        )
    }

    override fun onCreate(): Boolean {
        context?.let { FerroCoreBridge.init(it) }
        return true
    }

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val result = MatrixCursor(projection ?: DEFAULT_ROOT_PROJECTION)
        val ctx = context ?: return result
        val internalPath = Environment.getExternalStorageDirectory().absolutePath

        result.newRow().apply {
            add(Root.COLUMN_ROOT_ID, ROOT_RECENT)
            add(Root.COLUMN_DOCUMENT_ID, ROOT_RECENT)
            add(Root.COLUMN_TITLE, ctx.getString(R.string.doc_provider_root_recent))
            add(Root.COLUMN_SUMMARY, "Instant FTS5 Search & Recent 100")
            add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_RECENTS or Root.FLAG_SUPPORTS_SEARCH)
            add(Root.COLUMN_MIME_TYPES, "*/*")
            add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
        }

        result.newRow().apply {
            add(Root.COLUMN_ROOT_ID, ROOT_WHATSAPP)
            add(Root.COLUMN_DOCUMENT_ID, resolveWhatsAppMediaRoot().absolutePath)
            add(Root.COLUMN_TITLE, ctx.getString(R.string.doc_provider_root_whatsapp))
            add(Root.COLUMN_SUMMARY, "WhatsApp Images, Video & Documents")
            add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_SEARCH or Root.FLAG_SUPPORTS_IS_CHILD)
            add(Root.COLUMN_MIME_TYPES, "*/*")
            add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
        }

        result.newRow().apply {
            add(Root.COLUMN_ROOT_ID, ROOT_INTERNAL)
            add(Root.COLUMN_DOCUMENT_ID, internalPath)
            add(Root.COLUMN_TITLE, ctx.getString(R.string.doc_provider_root_internal))
            add(Root.COLUMN_SUMMARY, "Internal Storage")
            add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_SEARCH or Root.FLAG_SUPPORTS_IS_CHILD)
            add(Root.COLUMN_MIME_TYPES, "*/*")
            add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
        }

        return result
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val result = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        if (documentId == ROOT_RECENT) {
            result.newRow().apply {
                add(Document.COLUMN_DOCUMENT_ID, ROOT_RECENT)
                add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR)
                add(Document.COLUMN_DISPLAY_NAME, "Recent & Fast Search")
                add(Document.COLUMN_LAST_MODIFIED, System.currentTimeMillis())
                add(Document.COLUMN_FLAGS, 0)
                add(Document.COLUMN_SIZE, 0L)
            }
            return result
        }
        includeFile(result, File(documentId))
        return result
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val result = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        if (parentDocumentId == ROOT_RECENT) {
            val recent = runBlocking { FerroCoreBridge.getRecentFiles(limit = 100) }
            recent.forEach { includeFile(result, File(it.path)) }
            return result
        }

        val parent = File(parentDocumentId)
        parent.listFiles()
            ?.filter { !it.name.startsWith(".") }
            ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            ?.forEach { includeFile(result, it) }

        return result
    }

    override fun queryRecentDocuments(rootId: String, projection: Array<out String>?): Cursor {
        val result = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        val recent = runBlocking { FerroCoreBridge.getRecentFiles(limit = 50) }
        recent.forEach { includeFile(result, File(it.path)) }
        return result
    }

    override fun querySearchDocuments(
        rootId: String,
        query: String,
        projection: Array<out String>?
    ): Cursor {
        val result = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        val searchRoot = when (rootId) {
            ROOT_WHATSAPP -> resolveWhatsAppMediaRoot().absolutePath
            else -> Environment.getExternalStorageDirectory().absolutePath
        }
        val hits = runBlocking { FerroCoreBridge.searchFts5(query = query, rootPath = searchRoot, limit = 100) }
        hits.forEach { includeFile(result, File(it.path)) }
        return result
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?
    ): ParcelFileDescriptor {
        val file = File(documentId)
        if (!file.exists()) throw FileNotFoundException("File not found: $documentId")
        val accessMode = ParcelFileDescriptor.parseMode(mode)
        return ParcelFileDescriptor.open(file, accessMode)
    }

    private fun includeFile(cursor: MatrixCursor, file: File) {
        if (!file.exists()) return
        val isDir = file.isDirectory
        val mime = if (isDir) {
            Document.MIME_TYPE_DIR
        } else {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
                ?: "application/octet-stream"
        }
        val flags = if (!isDir && mime.startsWith("image/")) {
            Document.FLAG_SUPPORTS_THUMBNAIL
        } else {
            0
        }

        cursor.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, file.absolutePath)
            add(Document.COLUMN_MIME_TYPE, mime)
            add(Document.COLUMN_DISPLAY_NAME, file.name)
            add(Document.COLUMN_LAST_MODIFIED, file.lastModified())
            add(Document.COLUMN_FLAGS, flags)
            add(Document.COLUMN_SIZE, if (isDir) 0L else file.length())
        }
    }

    private fun resolveWhatsAppMediaRoot(): File {
        val root = Environment.getExternalStorageDirectory()
        val scoped = File(root, "Android/media/com.whatsapp/WhatsApp/Media")
        return if (scoped.exists()) scoped else File(root, "WhatsApp/Media")
    }
}

package com.ferrofiles.app.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.media.MediaScannerConnection
import android.os.Build
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.ferrofiles.app.core.FerroCoreBridge
import com.ferrofiles.app.core.FerroFileEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

enum class ConvertTargetFormat(
    val label: String,
    val shortLabel: String,
    val outputExtension: String,
    val mimeType: String,
    val isMergeIntoSingleOutput: Boolean = false
) {
    IMAGE_TO_JPG("Ubah ke JPG", "JPG", "jpg", "image/jpeg"),
    IMAGE_TO_PNG("Ubah ke PNG", "PNG", "png", "image/png"),
    IMAGE_TO_WEBP("Ubah ke WebP", "WebP", "webp", "image/webp"),
    IMAGE_TO_BMP("Ubah ke BMP", "BMP", "bmp", "image/bmp"),
    IMAGES_TO_PDF("Gabung ke PDF", "PDF (Gabung)", "pdf", "application/pdf", isMergeIntoSingleOutput = true),

    PDF_TO_PNG("Ekstrak ke PNG", "PNG", "png", "image/png"),
    PDF_TO_JPG("Ekstrak ke JPG", "JPG", "jpg", "image/jpeg"),

    TEXT_TO_PDF("Ekspor ke PDF", "PDF", "pdf", "application/pdf"),
    MD_TO_HTML("Markdown ke HTML", "HTML", "html", "text/html"),
    TEXT_TO_HTML("Teks ke HTML", "HTML", "html", "text/html"),

    JSON_PRETTY("Rapikan JSON", "Pretty JSON", "json", "application/json"),
    JSON_MINIFY("Minify JSON", "Minify JSON", "json", "application/json"),

    HTML_TO_TXT("Ekstrak Teks (.txt)", "TXT", "txt", "text/plain"),

    CSV_TO_TSV("Konversi ke TSV", "TSV", "tsv", "text/tab-separated-values"),
    TSV_TO_CSV("Konversi ke CSV", "CSV", "csv", "text/csv"),

    VIDEO_TO_MP4_720P("Kompres Video 720p • MP4", "MP4 720p", "mp4", "video/mp4"),
    VIDEO_TO_MP4_480P("Kompres Video 480p • Ringan WA", "MP4 480p", "mp4", "video/mp4"),
    VIDEO_TO_AUDIO_M4A("Ekstrak Audio • .m4a AAC", "Audio M4A", "m4a", "audio/mp4"),
    AUDIO_TO_M4A("Convert ke .m4a (AAC)", "M4A (AAC)", "m4a", "audio/mp4")
}

data class ConvertBatchResult(
    val succeededCount: Int,
    val failedCount: Int,
    val outputPaths: List<String>,
    val outputDirectory: String,
    val errors: List<String> = emptyList()
)

object FileConvertEngine {

    val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp")
    val PDF_EXTENSIONS = setOf("pdf")
    val MARKDOWN_EXTENSIONS = setOf("md", "markdown")
    val TEXT_DOC_EXTENSIONS = setOf("txt", "md", "markdown", "log", "json", "csv", "tsv", "xml", "yaml", "yml")
    val HTML_EXTENSIONS = setOf("html", "htm")

    private const val PDF_EXTRACT_MAX_WIDTH_PX = 1600
    private const val PDF_EXTRACT_MAX_HEIGHT_PX = 2400
    private const val IMAGE_PDF_DECODE_MAX_DIM_PX = 2048
    private const val MAX_TEXT_CONVERT_BYTES = 2 * 1024 * 1024 // 2 MB cap to protect TextPaint/StaticLayout memory

    private val pdfRenderMutex = Mutex()

    fun extensionOf(entry: FerroFileEntry): String =
        entry.extension.ifBlank { entry.name.substringAfterLast('.', "") }
            .trim()
            .lowercase()

    fun availableTargetsFor(entries: List<FerroFileEntry>): List<ConvertTargetFormat> {
        if (entries.isEmpty() || entries.any { it.isDirectory }) return emptyList()
        val exts = entries.map { extensionOf(it) }

        if (exts.all { it in IMAGE_EXTENSIONS }) {
            val targets = mutableListOf<ConvertTargetFormat>()
            if (!exts.all { it == "jpg" || it == "jpeg" }) {
                targets.add(ConvertTargetFormat.IMAGE_TO_JPG)
            }
            if (!exts.all { it == "png" }) {
                targets.add(ConvertTargetFormat.IMAGE_TO_PNG)
            }
            if (!exts.all { it == "webp" }) {
                targets.add(ConvertTargetFormat.IMAGE_TO_WEBP)
            }
            if (!exts.all { it == "bmp" }) {
                targets.add(ConvertTargetFormat.IMAGE_TO_BMP)
            }
            targets.add(ConvertTargetFormat.IMAGES_TO_PDF)
            return targets
        }

        if (exts.all { it in PDF_EXTENSIONS }) {
            return listOf(ConvertTargetFormat.PDF_TO_PNG, ConvertTargetFormat.PDF_TO_JPG)
        }

        if (exts.all { it in MediaTranscodeEngine.VIDEO_EXTENSIONS }) {
            return listOf(
                ConvertTargetFormat.VIDEO_TO_MP4_720P,
                ConvertTargetFormat.VIDEO_TO_MP4_480P,
                ConvertTargetFormat.VIDEO_TO_AUDIO_M4A
            )
        }

        if (exts.all { it in MediaTranscodeEngine.AUDIO_EXTENSIONS }) {
            return listOf(ConvertTargetFormat.AUDIO_TO_M4A)
        }

        if (exts.all { it in HTML_EXTENSIONS }) {
            return listOf(ConvertTargetFormat.HTML_TO_TXT)
        }

        if (exts.all { it in TEXT_DOC_EXTENSIONS }) {
            val targets = mutableListOf(ConvertTargetFormat.TEXT_TO_PDF)
            if (exts.all { it in MARKDOWN_EXTENSIONS }) {
                targets.add(ConvertTargetFormat.MD_TO_HTML)
            } else {
                targets.add(ConvertTargetFormat.TEXT_TO_HTML)
            }
            if (exts.all { it == "json" }) {
                targets.add(ConvertTargetFormat.JSON_PRETTY)
                targets.add(ConvertTargetFormat.JSON_MINIFY)
            }
            if (exts.all { it == "csv" }) {
                targets.add(ConvertTargetFormat.CSV_TO_TSV)
            }
            if (exts.all { it == "tsv" }) {
                targets.add(ConvertTargetFormat.TSV_TO_CSV)
            }
            return targets
        }

        return emptyList()
    }

    fun sanitizeOutputStem(rawName: String, fallback: String = "converted"): String {
        val cleaned = rawName.trim()
            .replace(Regex("""[/\\:*?"<>|\u0000-\u001F]+"""), "_")
            .trim('.', '_', ' ')
        return cleaned.ifBlank { fallback }
    }

    private fun stripExtensionIgnoreCase(name: String, ext: String): String {
        val trimmed = name.trim()
        val suffix = ".$ext"
        return if (trimmed.endsWith(suffix, ignoreCase = true)) {
            trimmed.dropLast(suffix.length)
        } else {
            trimmed
        }
    }

    fun ensureUniqueDir(parentDir: File, desiredName: String): File {
        var candidate = File(parentDir, desiredName)
        if (!candidate.exists()) return candidate
        var counter = 1
        while (candidate.exists()) {
            candidate = File(parentDir, "$desiredName ($counter)")
            counter++
        }
        return candidate
    }

    fun encodeBmp24(width: Int, height: Int, argbPixels: IntArray): ByteArray {
        require(width > 0 && height > 0) { "Dimensi BMP harus positif" }
        require(argbPixels.size >= width * height) { "Buffer piksel tidak mencukupi untuk ${width}x$height" }
        val rowStride = bmpRowStride(width)
        val pixelDataSize = rowStride * height
        val out = ByteArray(54 + pixelDataSize)
        buildBmp24Header(width, height, pixelDataSize).copyInto(out, destinationOffset = 0)

        var pos = 54
        for (y in (height - 1) downTo 0) {
            writeBmp24Row(argbPixels, y * width, width, rowStride, out, pos)
            pos += rowStride
        }
        return out
    }

    private fun bmpRowStride(width: Int): Int = ((width * 3) + 3) and 3.inv()

    private fun buildBmp24Header(width: Int, height: Int, pixelDataSize: Int): ByteArray {
        val header = ByteArray(54)
        header[0] = 'B'.code.toByte()
        header[1] = 'M'.code.toByte()
        writeInt32LE(header, 2, 54 + pixelDataSize)
        writeInt32LE(header, 10, 54)
        writeInt32LE(header, 14, 40)
        writeInt32LE(header, 18, width)
        writeInt32LE(header, 22, height)
        writeInt16LE(header, 26, 1)
        writeInt16LE(header, 28, 24)
        writeInt32LE(header, 34, pixelDataSize)
        writeInt32LE(header, 38, 2835)
        writeInt32LE(header, 42, 2835)
        return header
    }

    private fun writeBmp24Row(
        argbPixels: IntArray,
        srcOffset: Int,
        width: Int,
        rowStride: Int,
        dst: ByteArray,
        dstOffset: Int
    ) {
        var pos = dstOffset
        for (x in 0 until width) {
            val argb = argbPixels[srcOffset + x]
            val a = (argb ushr 24) and 0xFF
            var r = (argb ushr 16) and 0xFF
            var g = (argb ushr 8) and 0xFF
            var b = argb and 0xFF
            if (a < 255) {
                val invA = 255 - a
                r = (r * a + 255 * invA) / 255
                g = (g * a + 255 * invA) / 255
                b = (b * a + 255 * invA) / 255
            }
            dst[pos++] = b.toByte()
            dst[pos++] = g.toByte()
            dst[pos++] = r.toByte()
        }
        val rowEnd = dstOffset + rowStride
        while (pos < rowEnd) {
            dst[pos++] = 0
        }
    }

    private fun writeInt16LE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun writeInt32LE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    fun writeBitmapAsBmp24(bitmap: Bitmap, outFile: File) {
        val width = bitmap.width
        val height = bitmap.height
        require(width > 0 && height > 0) { "Bitmap kosong" }
        val rowStride = bmpRowStride(width)
        val header = buildBmp24Header(width, height, rowStride * height)

        val rowPixels = IntArray(width)
        val rowBytes = ByteArray(rowStride)
        BufferedOutputStream(outFile.outputStream(), 16 * 1024).use { bos ->
            bos.write(header)
            for (y in (height - 1) downTo 0) {
                bitmap.getPixels(rowPixels, 0, width, 0, y, width, 1)
                writeBmp24Row(rowPixels, 0, width, rowStride, rowBytes, 0)
                bos.write(rowBytes)
            }
        }
    }

    fun formatJsonPretty(rawJson: String, indentSpaces: Int = 2): String {
        val parsed = JsonParser(rawJson).parse()
        return buildString {
            writeJsonValue(parsed, this, indentSpaces = indentSpaces, depth = 0)
        }
    }

    fun minifyJson(rawJson: String): String {
        val parsed = JsonParser(rawJson).parse()
        return buildString {
            writeJsonValue(parsed, this, indentSpaces = -1, depth = 0)
        }
    }

    private sealed interface JsonNode {
        data class Obj(val entries: List<Pair<String, JsonNode>>) : JsonNode
        data class Arr(val items: List<JsonNode>) : JsonNode
        data class Str(val value: String) : JsonNode
        data class Raw(val literal: String) : JsonNode
    }

    private class JsonParser(input: String) {
        private val src = if (input.startsWith("\uFEFF")) input.substring(1) else input
        private var pos = 0

        fun parse(): JsonNode {
            skipWhitespace()
            if (pos >= src.length) throw IllegalArgumentException("JSON kosong")
            val node = parseValue()
            skipWhitespace()
            if (pos < src.length) {
                throw IllegalArgumentException("Karakter tak terduga di posisi $pos")
            }
            return node
        }

        private fun parseValue(): JsonNode {
            skipWhitespace()
            if (pos >= src.length) throw IllegalArgumentException("Akhir JSON tak terduga")
            return when (val ch = src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> JsonNode.Str(parseString())
                't' -> parseLiteral("true")
                'f' -> parseLiteral("false")
                'n' -> parseLiteral("null")
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Token JSON tidak valid '$ch' di posisi $pos")
            }
        }

        private fun parseObject(): JsonNode.Obj {
            pos++ // skip '{'
            skipWhitespace()
            val entries = mutableListOf<Pair<String, JsonNode>>()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return JsonNode.Obj(entries)
            }
            while (true) {
                skipWhitespace()
                if (pos >= src.length || src[pos] != '"') {
                    throw IllegalArgumentException("Kunci string objek diharapkan di posisi $pos")
                }
                val key = parseString()
                skipWhitespace()
                if (pos >= src.length || src[pos] != ':') {
                    throw IllegalArgumentException("Tanda ':' diharapkan di posisi $pos")
                }
                pos++
                val value = parseValue()
                entries.add(key to value)
                skipWhitespace()
                if (pos >= src.length) throw IllegalArgumentException("Objek JSON belum ditutup")
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return JsonNode.Obj(entries)
                    }
                    else -> throw IllegalArgumentException("',' atau '}' diharapkan di posisi $pos")
                }
            }
        }

        private fun parseArray(): JsonNode.Arr {
            pos++ // skip '['
            skipWhitespace()
            val items = mutableListOf<JsonNode>()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return JsonNode.Arr(items)
            }
            while (true) {
                items.add(parseValue())
                skipWhitespace()
                if (pos >= src.length) throw IllegalArgumentException("Array JSON belum ditutup")
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return JsonNode.Arr(items)
                    }
                    else -> throw IllegalArgumentException("',' atau ']' diharapkan di posisi $pos")
                }
            }
        }

        private fun parseString(): String {
            pos++ // skip opening '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when {
                    ch == '"' -> return sb.toString()
                    ch == '\\' -> {
                        if (pos >= src.length) throw IllegalArgumentException("Escape string belum lengkap")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw IllegalArgumentException("Escape unicode tidak lengkap")
                                val hex = src.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw IllegalArgumentException("Escape unicode tidak valid: \\u$hex")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Escape JSON tidak valid: \\$esc")
                        }
                    }
                    ch.code < 0x20 -> throw IllegalArgumentException("Karakter kontrol tidak diizinkan dalam string JSON")
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("String JSON belum ditutup")
        }

        private fun parseLiteral(expected: String): JsonNode.Raw {
            if (!src.startsWith(expected, pos)) {
                throw IllegalArgumentException("Literal tidak valid di posisi $pos")
            }
            pos += expected.length
            return JsonNode.Raw(expected)
        }

        private fun parseNumber(): JsonNode.Raw {
            val start = pos
            if (src[pos] == '-') pos++
            if (pos >= src.length) throw IllegalArgumentException("Angka JSON tidak valid di posisi $start")
            if (src[pos] == '0') {
                pos++
            } else if (src[pos] in '1'..'9') {
                while (pos < src.length && src[pos] in '0'..'9') pos++
            } else {
                throw IllegalArgumentException("Digit angka diharapkan di posisi $pos")
            }
            if (pos < src.length && src[pos] == '.') {
                pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Digit pecahan diharapkan di posisi $pos")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Digit eksponen diharapkan di posisi $pos")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            return JsonNode.Raw(src.substring(start, pos))
        }

        private fun skipWhitespace() {
            while (pos < src.length && src[pos] in charArrayOf(' ', '\t', '\n', '\r')) {
                pos++
            }
        }
    }

    private fun writeJsonValue(node: JsonNode, sb: StringBuilder, indentSpaces: Int, depth: Int) {
        val pretty = indentSpaces >= 0
        when (node) {
            is JsonNode.Raw -> sb.append(node.literal)
            is JsonNode.Str -> appendJsonEscapedString(node.value, sb)
            is JsonNode.Arr -> {
                if (node.items.isEmpty()) {
                    sb.append("[]")
                } else {
                    sb.append('[')
                    node.items.forEachIndexed { idx, item ->
                        if (idx > 0) sb.append(',')
                        if (pretty) {
                            sb.append('\n')
                            repeat((depth + 1) * indentSpaces) { sb.append(' ') }
                        }
                        writeJsonValue(item, sb, indentSpaces, depth + 1)
                    }
                    if (pretty) {
                        sb.append('\n')
                        repeat(depth * indentSpaces) { sb.append(' ') }
                    }
                    sb.append(']')
                }
            }
            is JsonNode.Obj -> {
                if (node.entries.isEmpty()) {
                    sb.append("{}")
                } else {
                    sb.append('{')
                    node.entries.forEachIndexed { idx, (k, v) ->
                        if (idx > 0) sb.append(',')
                        if (pretty) {
                            sb.append('\n')
                            repeat((depth + 1) * indentSpaces) { sb.append(' ') }
                        }
                        appendJsonEscapedString(k, sb)
                        sb.append(if (pretty) ": " else ":")
                        writeJsonValue(v, sb, indentSpaces, depth + 1)
                    }
                    if (pretty) {
                        sb.append('\n')
                        repeat(depth * indentSpaces) { sb.append(' ') }
                    }
                    sb.append('}')
                }
            }
        }
    }

    private fun appendJsonEscapedString(value: String, sb: StringBuilder) {
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u%04x".format(Locale.US, ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    fun escapeHtml(text: String): String = buildString(text.length) {
        for (ch in text) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    fun markdownToHtml(markdown: String, title: String = "Markdown Document"): String {
        val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        val body = StringBuilder()
        var i = 0

        fun flushParagraph(buf: MutableList<String>) {
            if (buf.isEmpty()) return
            body.append("<p>")
            body.append(buf.joinToString(" ") { formatMarkdownInline(it.trim()) })
            body.append("</p>\n")
            buf.clear()
        }

        val paragraphBuf = mutableListOf<String>()
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                flushParagraph(paragraphBuf)
                val fence = if (trimmed.startsWith("```")) "```" else "~~~"
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith(fence)) {
                    codeLines.add(lines[i])
                    i++
                }
                body.append("<pre><code>")
                body.append(escapeHtml(codeLines.joinToString("\n")))
                body.append("</code></pre>\n")
                i++
                continue
            }

            if (trimmed.isEmpty()) {
                flushParagraph(paragraphBuf)
                i++
                continue
            }

            val headingMatch = Regex("""^(#{1,6})\s+(.+?)\s*#*\s*$""").matchEntire(trimmed)
            if (headingMatch != null) {
                flushParagraph(paragraphBuf)
                val level = headingMatch.groupValues[1].length
                val content = formatMarkdownInline(headingMatch.groupValues[2])
                body.append("<h$level>$content</h$level>\n")
                i++
                continue
            }

            if (Regex("""^([-*_])\1{2,}$""").matches(trimmed)) {
                flushParagraph(paragraphBuf)
                body.append("<hr />\n")
                i++
                continue
            }

            if (trimmed.startsWith(">")) {
                flushParagraph(paragraphBuf)
                val quoteLines = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    quoteLines.add(lines[i].trim().removePrefix(">").trim())
                    i++
                }
                body.append("<blockquote><p>")
                body.append(quoteLines.joinToString("<br />") { formatMarkdownInline(it) })
                body.append("</p></blockquote>\n")
                continue
            }

            val ulMatch = Regex("""^\s*[-*+]\s+(.+)$""").matchEntire(line)
            if (ulMatch != null) {
                flushParagraph(paragraphBuf)
                body.append("<ul>\n")
                while (i < lines.size) {
                    val itemMatch = Regex("""^\s*[-*+]\s+(.+)$""").matchEntire(lines[i]) ?: break
                    body.append("  <li>${formatMarkdownInline(itemMatch.groupValues[1])}</li>\n")
                    i++
                }
                body.append("</ul>\n")
                continue
            }

            val olMatch = Regex("""^\s*\d+\.\s+(.+)$""").matchEntire(line)
            if (olMatch != null) {
                flushParagraph(paragraphBuf)
                body.append("<ol>\n")
                while (i < lines.size) {
                    val itemMatch = Regex("""^\s*\d+\.\s+(.+)$""").matchEntire(lines[i]) ?: break
                    body.append("  <li>${formatMarkdownInline(itemMatch.groupValues[1])}</li>\n")
                    i++
                }
                body.append("</ol>\n")
                continue
            }

            paragraphBuf.add(line)
            i++
        }
        flushParagraph(paragraphBuf)

        return wrapStandaloneHtml(title = title, bodyHtml = body.toString())
    }

    private fun formatMarkdownInline(raw: String): String {
        val parts = raw.split('`')
        val out = StringBuilder()
        parts.forEachIndexed { idx, segment ->
            if (idx % 2 == 1 && idx < parts.lastIndex) {
                out.append("<code>").append(escapeHtml(segment)).append("</code>")
            } else {
                val rawSeg = if (idx % 2 == 1) "`$segment" else segment
                var html = escapeHtml(rawSeg)
                html = Regex("""\[([^\]]+)\]\(([^)]+)\)""").replace(html) { m ->
                    val label = m.groupValues[1]
                    val url = m.groupValues[2].trim()
                    val safeUrl = if (
                        url.startsWith("http://", ignoreCase = true) ||
                        url.startsWith("https://", ignoreCase = true) ||
                        url.startsWith("mailto:", ignoreCase = true) ||
                        url.startsWith("#")
                    ) {
                        url
                    } else {
                        "#"
                    }
                    "<a href=\"$safeUrl\">$label</a>"
                }
                html = Regex("""\*\*(.+?)\*\*""").replace(html, "<strong>$1</strong>")
                html = Regex("""__(.+?)__""").replace(html, "<strong>$1</strong>")
                html = Regex("""(?<!\*)\*(?!\*)(.+?)(?<!\*)\*(?!\*)""").replace(html, "<em>$1</em>")
                out.append(html)
            }
        }
        return out.toString()
    }

    fun plainTextToHtml(text: String, title: String = "Document"): String {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val bodyHtml = "<h1>${escapeHtml(title)}</h1>\n<pre class=\"plain\">${escapeHtml(normalized)}</pre>\n"
        return wrapStandaloneHtml(title = title, bodyHtml = bodyHtml)
    }

    private fun wrapStandaloneHtml(title: String, bodyHtml: String): String = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1" />
          <title>${escapeHtml(title)}</title>
          <style>
            :root { color-scheme: light dark; }
            body {
              font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
              line-height: 1.6;
              max-width: 780px;
              margin: 0 auto;
              padding: 24px 18px 48px;
              color: #0f172a;
              background: #f8fafc;
            }
            @media (prefers-color-scheme: dark) {
              body { color: #e2e8f0; background: #0b0e17; }
              pre, code { background: #151c2e; border-color: #26314a; }
              blockquote { border-color: #ff6b35; color: #cbd5e1; }
              a { color: #38bdf8; }
            }
            h1, h2, h3, h4 { line-height: 1.3; margin-top: 1.4em; }
            pre {
              padding: 14px;
              border-radius: 10px;
              border: 1px solid #cbd5e1;
              background: #f1f5f9;
              overflow-x: auto;
              font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
              font-size: 0.92em;
            }
            pre.plain { white-space: pre-wrap; word-break: break-word; }
            code {
              padding: 2px 5px;
              border-radius: 5px;
              background: #e2e8f0;
              font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
              font-size: 0.9em;
            }
            pre code { padding: 0; background: transparent; }
            blockquote {
              margin: 1em 0;
              padding: 4px 14px;
              border-left: 4px solid #e85d2a;
              color: #475569;
            }
            hr { border: 0; border-top: 1px solid #cbd5e1; margin: 1.5em 0; }
            ul, ol { padding-left: 1.5em; }
          </style>
        </head>
        <body>
        $bodyHtml
        </body>
        </html>
    """.trimIndent() + "\n"

    fun htmlToPlainText(html: String): String {
        var text = html
        text = Regex("""(?is)<(script|style|head)\b[^>]*>.*?</\1>""").replace(text, "")
        text = Regex("""(?i)<br\s*/?>""").replace(text, "\n")
        text = Regex("""(?i)<li\b[^>]*>""").replace(text, "\n• ")
        text = Regex("""(?i)</(p|div|h[1-6]|li|tr|blockquote|section|article)>""").replace(text, "\n")
        text = Regex("""(?i)<hr\s*/?>""").replace(text, "\n---\n")
        text = Regex("""(?i)<td\b[^>]*>""").replace(text, "\t")
        text = Regex("""<[^>]+>""").replace(text, "")
        text = decodeHtmlEntities(text)
        val lines = text.replace("\r\n", "\n").replace('\r', '\n')
            .split('\n')
            .map { it.trimEnd() }
        return lines.joinToString("\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
    }

    private fun decodeHtmlEntities(input: String): String {
        var out = input
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
        out = Regex("""&#(\d+);""").replace(out) { m ->
            m.groupValues[1].toIntOrNull()?.let { code ->
                if (code in 1..0x10FFFF) String(Character.toChars(code)) else m.value
            } ?: m.value
        }
        out = Regex("""(?i)&#x([0-9a-f]+);""").replace(out) { m ->
            m.groupValues[1].toIntOrNull(16)?.let { code ->
                if (code in 1..0x10FFFF) String(Character.toChars(code)) else m.value
            } ?: m.value
        }
        return out.replace("&amp;", "&")
    }

    fun csvToTsv(csvText: String): String {
        val rows = parseDelimitedTable(csvText, ',')
        return formatDelimitedTable(rows, '\t')
    }

    fun tsvToCsv(tsvText: String): String {
        val rows = parseDelimitedTable(tsvText, '\t')
        return formatDelimitedTable(rows, ',')
    }

    internal fun parseDelimitedTable(text: String, delimiter: Char): List<List<String>> {
        val normalized = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        if (normalized.isEmpty()) return emptyList()
        val rows = mutableListOf<List<String>>()
        var currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < normalized.length) {
            val ch = normalized[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < normalized.length && normalized[i + 1] == '"') {
                        field.append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    delimiter -> {
                        currentRow.add(field.toString())
                        field.clear()
                    }
                    '\n' -> {
                        currentRow.add(field.toString())
                        field.clear()
                        rows.add(currentRow)
                        currentRow = mutableListOf()
                    }
                    else -> field.append(ch)
                }
            }
            i++
        }
        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(field.toString())
            rows.add(currentRow)
        }
        return rows
    }

    internal fun formatDelimitedTable(rows: List<List<String>>, delimiter: Char): String {
        return rows.joinToString("\n") { row ->
            row.joinToString(delimiter.toString()) { cell ->
                val needsQuote = cell.contains(delimiter) ||
                    cell.contains('"') ||
                    cell.contains('\n') ||
                    cell.contains('\r')
                if (needsQuote) {
                    "\"${cell.replace("\"", "\"\"")}\""
                } else {
                    cell
                }
            }
        }
    }

    suspend fun convertBatch(
        context: Context,
        entries: List<FerroFileEntry>,
        target: ConvertTargetFormat,
        outputDir: String,
        customOutputName: String? = null,
        onProgress: suspend (done: Int, total: Int, currentName: String) -> Unit = { _, _, _ -> }
    ): ConvertBatchResult = withContext(Dispatchers.IO) {
        val validEntries = entries.filter { !it.isDirectory }
        if (validEntries.isEmpty()) {
            return@withContext ConvertBatchResult(
                succeededCount = 0,
                failedCount = 0,
                outputPaths = emptyList(),
                outputDirectory = outputDir,
                errors = listOf("Tidak ada file yang dipilih untuk dikonversi.")
            )
        }

        val destDir = File(outputDir).apply { if (!exists()) mkdirs() }
        val outputPaths = mutableListOf<String>()
        val errors = mutableListOf<String>()
        var succeededCount = 0
        var failedCount = 0

        if (target == ConvertTargetFormat.IMAGES_TO_PDF) {
            onProgress(0, validEntries.size, "Menggabungkan ke PDF...")
            val firstStem = File(validEntries.first().path).nameWithoutExtension.ifBlank { "ferro_images" }
            val rawBase = customOutputName?.let { stripExtensionIgnoreCase(it, "pdf") } ?: "${firstStem}_merged"
            val pdfBase = sanitizeOutputStem(
                rawName = rawBase,
                fallback = "ferro_images"
            )
            val destPdf = MediaCompressEngine.ensureUniqueFile(destDir, "$pdfBase.pdf")
            val res = runCatching {
                mergeImagesToPdf(
                    entries = validEntries,
                    destPdf = destPdf,
                    onImageProgress = { idx, name -> onProgress(idx, validEntries.size, name) }
                )
            }
            res.onSuccess { addedPages ->
                if (addedPages > 0) {
                    succeededCount = 1
                    outputPaths.add(destPdf.absolutePath)
                } else {
                    destPdf.delete()
                    failedCount = validEntries.size
                    errors.add("Tidak ada gambar valid yang dapat digabung ke PDF.")
                }
            }.onFailure { err ->
                if (destPdf.exists()) destPdf.delete()
                failedCount = validEntries.size
                errors.add(err.localizedMessage ?: "Gagal membuat PDF")
            }
            onProgress(validEntries.size, validEntries.size, "")
        } else {
            val total = validEntries.size
            for ((index, entry) in validEntries.withIndex()) {
                currentCoroutineContext().ensureActive()
                onProgress(index, total, entry.name)
                val srcFile = File(entry.path)
                if (!srcFile.exists() || !srcFile.isFile) {
                    failedCount++
                    errors.add("${entry.name}: File tidak ditemukan")
                    continue
                }

                val customStem = if (total == 1 && !customOutputName.isNullOrBlank()) {
                    sanitizeOutputStem(
                        rawName = stripExtensionIgnoreCase(customOutputName, target.outputExtension),
                        fallback = srcFile.nameWithoutExtension.ifBlank { "output" }
                    )
                } else {
                    null
                }

                val res = runCatching {
                    convertSingleEntry(
                        context = context,
                        srcFile = srcFile,
                        srcExt = extensionOf(entry),
                        target = target,
                        destDir = destDir,
                        customStem = customStem,
                        onMediaProgress = { pct ->
                            onProgress(index, total, "${entry.name} ($pct%)")
                        }
                    )
                }

                res.onSuccess { produced ->
                    succeededCount++
                    outputPaths.addAll(produced)
                }.onFailure { err ->
                    failedCount++
                    errors.add("${entry.name}: ${err.localizedMessage ?: "Konversi gagal"}")
                }
            }
            onProgress(total, total, "")
        }

        if (outputPaths.isNotEmpty()) {
            runCatching {
                MediaScannerConnection.scanFile(
                    context.applicationContext,
                    outputPaths.toTypedArray(),
                    null,
                    null
                )
            }
            runCatching { FerroCoreBridge.scanStorage(destDir.absolutePath) }
        }

        ConvertBatchResult(
            succeededCount = succeededCount,
            failedCount = failedCount,
            outputPaths = outputPaths,
            outputDirectory = destDir.absolutePath,
            errors = errors
        )
    }

    private suspend fun convertSingleEntry(
        context: Context,
        srcFile: File,
        srcExt: String,
        target: ConvertTargetFormat,
        destDir: File,
        customStem: String?,
        onMediaProgress: suspend (Int) -> Unit = {}
    ): List<String> {
        val stem = customStem ?: srcFile.nameWithoutExtension.ifBlank { srcFile.name.ifBlank { "output" } }
        return when (target) {
            ConvertTargetFormat.IMAGE_TO_JPG,
            ConvertTargetFormat.IMAGE_TO_PNG,
            ConvertTargetFormat.IMAGE_TO_WEBP,
            ConvertTargetFormat.IMAGE_TO_BMP -> {
                val outFile = MediaCompressEngine.ensureUniqueFile(destDir, "$stem.${target.outputExtension}")
                convertImageFormat(srcFile, outFile, target)
                listOf(outFile.absolutePath)
            }

            ConvertTargetFormat.PDF_TO_PNG,
            ConvertTargetFormat.PDF_TO_JPG -> {
                extractPdfPages(srcFile, stem, destDir, target)
            }

            ConvertTargetFormat.TEXT_TO_PDF -> {
                val outFile = MediaCompressEngine.ensureUniqueFile(destDir, "$stem.pdf")
                val text = readTextBounded(srcFile)
                renderTextToPdf(
                    text = text,
                    title = srcFile.name,
                    useMonospace = srcExt in setOf("json", "xml", "csv", "tsv", "log", "yaml", "yml"),
                    destPdf = outFile
                )
                listOf(outFile.absolutePath)
            }

            ConvertTargetFormat.MD_TO_HTML -> {
                val outFile = MediaCompressEngine.ensureUniqueFile(destDir, "$stem.html")
                val raw = readTextBounded(srcFile)
                outFile.writeText(markdownToHtml(raw, title = srcFile.nameWithoutExtension.ifBlank { srcFile.name }))
                listOf(outFile.absolutePath)
            }

            ConvertTargetFormat.TEXT_TO_HTML -> {
                val outFile = MediaCompressEngine.ensureUniqueFile(destDir, "$stem.html")
                val raw = readTextBounded(srcFile)
                val html = if (srcExt in MARKDOWN_EXTENSIONS) {
                    markdownToHtml(raw, title = srcFile.nameWithoutExtension.ifBlank { srcFile.name })
                } else {
                    plainTextToHtml(raw, title = srcFile.name)
                }
                outFile.writeText(html)
                listOf(outFile.absolutePath)
            }

            ConvertTargetFormat.JSON_PRETTY -> {
                val fileName = if (customStem != null) "$customStem.json" else "${stem}_pretty.json"
                val outFile = MediaCompressEngine.ensureUniqueFile(destDir, fileName)
                val raw = readTextBounded(srcFile)
                outFile.writeText(formatJsonPretty(raw) + "\n")
                listOf(outFile.absolutePath)
            }

            ConvertTargetFormat.JSON_MINIFY -> {
                val fileName = if (customStem != null) "$customStem.json" else "${stem}_minified.json"
                val outFile = MediaCompressEngine.ensureUniqueFile(destDir, fileName)
                val raw = readTextBounded(srcFile)
                outFile.writeText(minifyJson(raw))
                listOf(outFile.absolutePath)
            }

            ConvertTargetFormat.HTML_TO_TXT -> {
                val outFile = MediaCompressEngine.ensureUniqueFile(destDir, "$stem.txt")
                val raw = readTextBounded(srcFile)
                outFile.writeText(htmlToPlainText(raw))
                listOf(outFile.absolutePath)
            }

            ConvertTargetFormat.CSV_TO_TSV -> {
                val outFile = MediaCompressEngine.ensureUniqueFile(destDir, "$stem.tsv")
                val raw = readTextBounded(srcFile)
                outFile.writeText(csvToTsv(raw))
                listOf(outFile.absolutePath)
            }

            ConvertTargetFormat.TSV_TO_CSV -> {
                val outFile = MediaCompressEngine.ensureUniqueFile(destDir, "$stem.csv")
                val raw = readTextBounded(srcFile)
                outFile.writeText(tsvToCsv(raw))
                listOf(outFile.absolutePath)
            }

            ConvertTargetFormat.VIDEO_TO_MP4_720P,
            ConvertTargetFormat.VIDEO_TO_MP4_480P,
            ConvertTargetFormat.VIDEO_TO_AUDIO_M4A,
            ConvertTargetFormat.AUDIO_TO_M4A -> {
                val transcodeTarget = MediaTranscodeTarget.fromConvertFormat(target)
                    ?: error("Target transkode tidak didukung: $target")
                val outFile = MediaTranscodeEngine.transcodeSingleFile(
                    context = context,
                    srcFile = srcFile,
                    target = transcodeTarget,
                    destDir = destDir,
                    customStem = customStem,
                    onItemPercent = onMediaProgress
                )
                listOf(outFile.absolutePath)
            }

            ConvertTargetFormat.IMAGES_TO_PDF -> emptyList()
        }
    }

    private fun readTextBounded(file: File): String {
        val len = file.length()
        if (len <= MAX_TEXT_CONVERT_BYTES) {
            return file.readText(Charsets.UTF_8)
        }
        val chars = CharArray(MAX_TEXT_CONVERT_BYTES / 2)
        val read = file.bufferedReader(Charsets.UTF_8).use { it.read(chars, 0, chars.size) }
        val prefix = if (read > 0) String(chars, 0, read) else ""
        return "$prefix\n\n[... Terpotong pada batas ${MAX_TEXT_CONVERT_BYTES / (1024 * 1024)} MB ...]"
    }

    private fun decodeOrientedBitmap(srcFile: File, maxDim: Int?): Bitmap {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(srcFile.absolutePath, boundsOpts)
        require(boundsOpts.outWidth > 0 && boundsOpts.outHeight > 0) {
            "Tidak dapat membaca dimensi gambar: ${srcFile.name}"
        }
        val orientation = MediaCompressEngine.readExifOrientation(srcFile)
        var sample = MediaCompressEngine.computeSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxDim)
        var decoded: Bitmap? = null
        repeat(4) {
            if (decoded == null) {
                try {
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    decoded = BitmapFactory.decodeFile(srcFile.absolutePath, opts)
                } catch (_: OutOfMemoryError) {
                    sample *= 2
                }
            }
        }
        val bmp = decoded ?: error("Gagal mendekode gambar ${srcFile.name}")
        val oriented = MediaCompressEngine.applyExifOrientation(bmp, orientation)
        if (oriented !== bmp) {
            bmp.recycle()
        }
        return oriented
    }

    private fun convertImageFormat(srcFile: File, outFile: File, target: ConvertTargetFormat) {
        val bitmap = decodeOrientedBitmap(srcFile, maxDim = null)
        var flattened: Bitmap? = null
        try {
            if (target == ConvertTargetFormat.IMAGE_TO_BMP) {
                writeBitmapAsBmp24(bitmap, outFile)
                return
            }

            val encodeBmp = if (target == ConvertTargetFormat.IMAGE_TO_JPG && bitmap.hasAlpha()) {
                Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).also { bg ->
                    val canvas = Canvas(bg)
                    canvas.drawColor(Color.WHITE)
                    canvas.drawBitmap(bitmap, 0f, 0f, null)
                    flattened = bg
                }
            } else {
                bitmap
            }

            val (format, quality) = resolveCompressFormatAndQuality(target)

            val ok = outFile.outputStream().buffered().use { out ->
                encodeBmp.compress(format, quality, out)
            }
            check(ok && outFile.exists() && outFile.length() > 0L) {
                "Gagal menyimpan hasil konversi ke ${outFile.name}"
            }
        } finally {
            flattened?.let { if (!it.isRecycled) it.recycle() }
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveCompressFormatAndQuality(target: ConvertTargetFormat): Pair<Bitmap.CompressFormat, Int> =
        when (target) {
            ConvertTargetFormat.IMAGE_TO_JPG -> Bitmap.CompressFormat.JPEG to 92
            ConvertTargetFormat.IMAGE_TO_PNG -> Bitmap.CompressFormat.PNG to 100
            ConvertTargetFormat.IMAGE_TO_WEBP -> {
                val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    Bitmap.CompressFormat.WEBP
                }
                fmt to 90
            }
            else -> error("Target format gambar tidak didukung: $target")
        }

    private suspend fun mergeImagesToPdf(
        entries: List<FerroFileEntry>,
        destPdf: File,
        onImageProgress: suspend (Int, String) -> Unit
    ): Int {
        val pdfDoc = PdfDocument()
        var pageNum = 0
        try {
            for ((index, entry) in entries.withIndex()) {
                currentCoroutineContext().ensureActive()
                onImageProgress(index, entry.name)
                val file = File(entry.path)
                if (!file.exists() || !file.isFile) continue

                val bitmap = decodeOrientedBitmap(file, maxDim = IMAGE_PDF_DECODE_MAX_DIM_PX)
                try {
                    pageNum++
                    val isLandscape = bitmap.width > bitmap.height
                    val pageWidth = if (isLandscape) 842 else 595
                    val pageHeight = if (isLandscape) 595 else 842
                    val margin = 20f
                    val availW = pageWidth - margin * 2f
                    val availH = pageHeight - margin * 2f

                    val scale = minOf(availW / bitmap.width.toFloat(), availH / bitmap.height.toFloat())
                    val drawW = bitmap.width * scale
                    val drawH = bitmap.height * scale
                    val left = (pageWidth - drawW) / 2f
                    val top = (pageHeight - drawH) / 2f

                    val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create()
                    val page = pdfDoc.startPage(pageInfo)
                    page.canvas.drawColor(Color.WHITE)
                    val destRect = android.graphics.RectF(left, top, left + drawW, top + drawH)
                    page.canvas.drawBitmap(bitmap, null, destRect, Paint(Paint.FILTER_BITMAP_FLAG))
                    pdfDoc.finishPage(page)
                } finally {
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
            }
            if (pageNum > 0) {
                destPdf.outputStream().buffered().use { out ->
                    pdfDoc.writeTo(out)
                }
            }
            return pageNum
        } finally {
            runCatching { pdfDoc.close() }
        }
    }

    private suspend fun extractPdfPages(
        pdfFile: File,
        stem: String,
        destDir: File,
        target: ConvertTargetFormat
    ): List<String> {
        val produced = mutableListOf<String>()
        val isPng = target == ConvertTargetFormat.PDF_TO_PNG
        val compressFmt = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val quality = if (isPng) 100 else 92
        val ext = target.outputExtension

        pdfRenderMutex.withLock {
            val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(pfd)
            try {
                val pageCount = renderer.pageCount
                check(pageCount > 0) { "PDF tidak memiliki halaman" }

                if (pageCount == 1) {
                    currentCoroutineContext().ensureActive()
                    val outFile = MediaCompressEngine.ensureUniqueFile(destDir, "${stem}_page_1.$ext")
                    renderPdfPageToFile(renderer, 0, outFile, compressFmt, quality)
                    produced.add(outFile.absolutePath)
                } else {
                    val pagesDir = ensureUniqueDir(destDir, "${stem}_pages")
                    check(pagesDir.exists() || pagesDir.mkdirs()) { "Gagal membuat folder output ${pagesDir.name}" }
                    val digits = if (pageCount >= 1000) 4 else 3
                    for (pageIndex in 0 until pageCount) {
                        currentCoroutineContext().ensureActive()
                        val pageName = String.format(Locale.US, "page_%0${digits}d.%s", pageIndex + 1, ext)
                        val outFile = File(pagesDir, pageName)
                        renderPdfPageToFile(renderer, pageIndex, outFile, compressFmt, quality)
                        produced.add(outFile.absolutePath)
                    }
                }
            } finally {
                runCatching { renderer.close() }
                runCatching { pfd.close() }
            }
        }
        return produced
    }

    private fun renderPdfPageToFile(
        renderer: PdfRenderer,
        pageIndex: Int,
        outFile: File,
        compressFormat: Bitmap.CompressFormat,
        quality: Int
    ) {
        renderer.openPage(pageIndex).use { page ->
            val pageW = page.width.coerceAtLeast(1)
            val pageH = page.height.coerceAtLeast(1)
            val ratio = minOf(
                PDF_EXTRACT_MAX_WIDTH_PX.toFloat() / pageW.toFloat(),
                PDF_EXTRACT_MAX_HEIGHT_PX.toFloat() / pageH.toFloat()
            )
            val targetW = (pageW * ratio).roundToInt().coerceIn(1, PDF_EXTRACT_MAX_WIDTH_PX)
            val targetH = (pageH * ratio).roundToInt().coerceIn(1, PDF_EXTRACT_MAX_HEIGHT_PX)

            val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val ok = outFile.outputStream().buffered().use { out ->
                    bitmap.compress(compressFormat, quality, out)
                }
                check(ok && outFile.exists() && outFile.length() > 0L) {
                    "Gagal menulis halaman ${pageIndex + 1}"
                }
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
    }

    private suspend fun renderTextToPdf(
        text: String,
        title: String,
        useMonospace: Boolean,
        destPdf: File
    ) {
        val pageWidth = 595
        val pageHeight = 842
        val marginH = 44f
        val marginTop = 48f
        val marginBottom = 52f
        val contentWidth = (pageWidth - marginH * 2f).roundToInt()
        val contentHeight = (pageHeight - marginTop - marginBottom).roundToInt()

        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111827")
            textSize = if (useMonospace) 10f else 11.5f
            typeface = if (useMonospace) Typeface.MONOSPACE else Typeface.SANS_SERIF
        }
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = 9f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = 9f
            textAlign = Paint.Align.CENTER
        }

        val normalized = text.replace("\r\n", "\n").replace('\r', '\n').ifEmpty { " " }
        val layout = StaticLayout.Builder
            .obtain(normalized, 0, normalized.length, textPaint, contentWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(2f, 1.18f)
            .setIncludePad(false)
            .build()

        // Split lines into page slices cleanly so lines are never clipped in half vertically
        val pageLineRanges = mutableListOf<IntRange>()
        var lineStart = 0
        val totalLines = layout.lineCount.coerceAtLeast(1)
        while (lineStart < totalLines) {
            val topOffset = if (pageLineRanges.isEmpty()) 22 else 0
            val avail = (contentHeight - topOffset).coerceAtLeast(40)
            val startTop = layout.getLineTop(lineStart)
            var lineEnd = lineStart
            while (lineEnd + 1 < totalLines) {
                val nextBottom = layout.getLineBottom(lineEnd + 1)
                if (nextBottom - startTop <= avail) {
                    lineEnd++
                } else {
                    break
                }
            }
            pageLineRanges.add(lineStart..lineEnd)
            lineStart = lineEnd + 1
        }

        val totalPages = pageLineRanges.size.coerceAtLeast(1)
        val pdfDoc = PdfDocument()
        try {
            pageLineRanges.forEachIndexed { pageIdx, range ->
                currentCoroutineContext().ensureActive()
                val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIdx + 1).create()
                val page = pdfDoc.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                val bodyTop = if (pageIdx == 0) {
                    canvas.drawText(title, marginH, marginTop - 12f, headerPaint)
                    marginTop + 14f
                } else {
                    marginTop
                }

                val sliceTop = layout.getLineTop(range.first).toFloat()
                val sliceBottom = layout.getLineBottom(range.last).toFloat()
                val sliceHeight = (sliceBottom - sliceTop).coerceAtLeast(1f)

                canvas.save()
                canvas.clipRect(marginH, bodyTop, marginH + contentWidth, bodyTop + sliceHeight)
                canvas.translate(marginH, bodyTop - sliceTop)
                layout.draw(canvas)
                canvas.restore()

                canvas.drawText(
                    "Halaman ${pageIdx + 1} / $totalPages",
                    pageWidth / 2f,
                    pageHeight - 24f,
                    footerPaint
                )
                pdfDoc.finishPage(page)
            }

            destPdf.outputStream().buffered().use { out ->
                pdfDoc.writeTo(out)
            }
        } finally {
            runCatching { pdfDoc.close() }
        }
    }
}

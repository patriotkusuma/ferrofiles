package com.ferrofiles.app.tools

import com.ferrofiles.app.core.FerroFileEntry
import com.ferrofiles.app.core.FileCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BatchToolsLogicTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun entry(
        name: String,
        isDirectory: Boolean = false,
        sizeBytes: Long = 1024L
    ): FerroFileEntry {
        val ext = if (isDirectory) "" else name.substringAfterLast('.', "").lowercase()
        val cat = when (ext) {
            "jpg", "jpeg", "png", "webp", "heic", "heif", "bmp" -> FileCategory.IMAGE
            "mp4", "mkv", "mov", "webm", "3gp", "m4v", "avi" -> FileCategory.VIDEO
            "mp3", "wav", "flac", "ogg", "aac", "opus", "amr", "wma" -> FileCategory.AUDIO
            else -> FileCategory.DOCUMENT
        }
        return FerroFileEntry(
            id = name.hashCode().toLong(),
            name = name,
            path = "/storage/emulated/0/Test/$name",
            isDirectory = isDirectory,
            sizeBytes = sizeBytes,
            mtimeEpochSec = 1_700_000_000L,
            mimeType = "application/octet-stream",
            category = cat,
            extension = ext
        )
    }

    private fun readInt16LE(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun readInt32LE(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    @Test
    fun computeSampleSize_respectsPowerOfTwoAndNullMax() {
        assertEquals(2, MediaCompressEngine.computeSampleSize(4000, 3000, 1600))
        assertEquals(4, MediaCompressEngine.computeSampleSize(8000, 6000, 1600))
        assertEquals(1, MediaCompressEngine.computeSampleSize(1600, 1200, 1600))
        assertEquals(1, MediaCompressEngine.computeSampleSize(800, 600, 1600))
        assertEquals(1, MediaCompressEngine.computeSampleSize(4000, 3000, null))
        assertEquals(1, MediaCompressEngine.computeSampleSize(0, 1200, 1600))
    }

    @Test
    fun computeScaledDimensions_preservesAspectRatioWithoutUpscaling() {
        assertEquals(1600 to 1200, MediaCompressEngine.computeScaledDimensions(4000, 3000, 1600))
        assertEquals(1200 to 1600, MediaCompressEngine.computeScaledDimensions(3000, 4000, 1600))
        assertEquals(1280 to 720, MediaCompressEngine.computeScaledDimensions(1920, 1080, 1280))
        assertEquals(1000 to 750, MediaCompressEngine.computeScaledDimensions(1000, 750, 2048))
        assertEquals(4032 to 3024, MediaCompressEngine.computeScaledDimensions(4032, 3024, null))
    }

    @Test
    fun calculateSavingsPercent_computesClampedPercentages() {
        assertEquals(75, MediaCompressEngine.calculateSavingsPercent(10_000_000L, 2_500_000L))
        assertEquals(83, MediaCompressEngine.calculateSavingsPercent(14_200_000L, 2_400_000L))
        assertEquals(0, MediaCompressEngine.calculateSavingsPercent(0L, 500L))
        assertEquals(0, MediaCompressEngine.calculateSavingsPercent(1000L, 1200L))
    }

    @Test
    fun isCompressibleImage_acceptsSupportedFormatsOnly() {
        listOf("jpg", "jpeg", "PNG", "webp", "heic", "heif", "bmp", "IMG_001.HEIC", "/sdcard/a.jpg")
            .forEach { assertTrue("Expected compressible: $it", MediaCompressEngine.isCompressibleImage(it)) }

        listOf("pdf", "mp4", "txt", "zip", "", "folder")
            .forEach { assertFalse("Expected non-compressible: $it", MediaCompressEngine.isCompressibleImage(it)) }

        assertTrue(MediaCompressEngine.isCompressibleImage(entry("photo.webp")))
        assertFalse(MediaCompressEngine.isCompressibleImage(entry("DCIM", isDirectory = true)))
        assertFalse(MediaCompressEngine.isCompressibleImage(entry("notes.txt")))
    }

    @Test
    fun buildCompressedOutputFile_handlesConflictFreeCopyAndReplace() {
        val dir = tempFolder.newFolder("imgs")
        val src = File(dir, "vacation.jpg").apply { writeText("src") }

        val copy1 = MediaCompressEngine.buildCompressedOutputFile(src, CompressTargetFormat.WEBP, replaceOriginal = false)
        assertEquals("vacation_compressed.webp", copy1.name)

        copy1.writeText("c1")
        File(dir, "vacation_compressed (1).webp").writeText("c2")
        val copy3 = MediaCompressEngine.buildCompressedOutputFile(src, CompressTargetFormat.WEBP, replaceOriginal = false)
        assertEquals("vacation_compressed (2).webp", copy3.name)

        val replaceSame = MediaCompressEngine.buildCompressedOutputFile(src, CompressTargetFormat.JPEG, replaceOriginal = true)
        assertEquals(src.absolutePath, replaceSame.absolutePath)

        val pngSrc = File(dir, "logo.png").apply { writeText("png") }
        val replaceDiff = MediaCompressEngine.buildCompressedOutputFile(pngSrc, CompressTargetFormat.WEBP, replaceOriginal = true)
        assertEquals("logo.webp", replaceDiff.name)
    }

    @Test
    fun availableTargetsFor_returnsExpectedTargetsAcrossAllCategories() {
        assertTrue(FileConvertEngine.availableTargetsFor(emptyList()).isEmpty())
        assertTrue(FileConvertEngine.availableTargetsFor(listOf(entry("Docs", isDirectory = true))).isEmpty())
        assertTrue(FileConvertEngine.availableTargetsFor(listOf(entry("installer.apk"))).isEmpty())
        assertTrue(FileConvertEngine.availableTargetsFor(listOf(entry("a.jpg"), entry("b.txt"))).isEmpty())
        assertTrue(FileConvertEngine.availableTargetsFor(listOf(entry("a.pdf"), entry("b.txt"))).isEmpty())
        assertTrue(FileConvertEngine.availableTargetsFor(listOf(entry("a.mp4"), entry("b.mp3"))).isEmpty())
        assertTrue(FileConvertEngine.availableTargetsFor(listOf(entry("a.mp4"), entry("b.jpg"))).isEmpty())

        val singleJpg = FileConvertEngine.availableTargetsFor(listOf(entry("photo.jpg")))
        assertEquals(
            listOf(
                ConvertTargetFormat.IMAGE_TO_PNG,
                ConvertTargetFormat.IMAGE_TO_WEBP,
                ConvertTargetFormat.IMAGE_TO_BMP,
                ConvertTargetFormat.IMAGES_TO_PDF
            ),
            singleJpg
        )

        val singleHeic = FileConvertEngine.availableTargetsFor(listOf(entry("shot.heic")))
        assertEquals(
            listOf(
                ConvertTargetFormat.IMAGE_TO_JPG,
                ConvertTargetFormat.IMAGE_TO_PNG,
                ConvertTargetFormat.IMAGE_TO_WEBP,
                ConvertTargetFormat.IMAGE_TO_BMP,
                ConvertTargetFormat.IMAGES_TO_PDF
            ),
            singleHeic
        )

        val mixedImages = FileConvertEngine.availableTargetsFor(listOf(entry("a.jpg"), entry("b.png")))
        assertTrue(ConvertTargetFormat.IMAGE_TO_JPG in mixedImages)
        assertTrue(ConvertTargetFormat.IMAGE_TO_PNG in mixedImages)
        assertTrue(ConvertTargetFormat.IMAGES_TO_PDF in mixedImages)

        assertEquals(
            listOf(ConvertTargetFormat.PDF_TO_PNG, ConvertTargetFormat.PDF_TO_JPG),
            FileConvertEngine.availableTargetsFor(listOf(entry("invoice.pdf")))
        )

        assertEquals(
            listOf(ConvertTargetFormat.TEXT_TO_PDF, ConvertTargetFormat.MD_TO_HTML),
            FileConvertEngine.availableTargetsFor(listOf(entry("readme.md")))
        )

        assertEquals(
            listOf(ConvertTargetFormat.TEXT_TO_PDF, ConvertTargetFormat.TEXT_TO_HTML),
            FileConvertEngine.availableTargetsFor(listOf(entry("notes.txt")))
        )

        assertEquals(
            listOf(
                ConvertTargetFormat.TEXT_TO_PDF,
                ConvertTargetFormat.TEXT_TO_HTML,
                ConvertTargetFormat.JSON_PRETTY,
                ConvertTargetFormat.JSON_MINIFY
            ),
            FileConvertEngine.availableTargetsFor(listOf(entry("data.json")))
        )

        assertEquals(
            listOf(
                ConvertTargetFormat.TEXT_TO_PDF,
                ConvertTargetFormat.TEXT_TO_HTML,
                ConvertTargetFormat.CSV_TO_TSV
            ),
            FileConvertEngine.availableTargetsFor(listOf(entry("sheet.csv")))
        )

        assertEquals(
            listOf(
                ConvertTargetFormat.TEXT_TO_PDF,
                ConvertTargetFormat.TEXT_TO_HTML,
                ConvertTargetFormat.TSV_TO_CSV
            ),
            FileConvertEngine.availableTargetsFor(listOf(entry("sheet.tsv")))
        )

        assertEquals(
            listOf(ConvertTargetFormat.HTML_TO_TXT),
            FileConvertEngine.availableTargetsFor(listOf(entry("index.html")))
        )

        val expectedVideoTargets = listOf(
            ConvertTargetFormat.VIDEO_TO_MP4_720P,
            ConvertTargetFormat.VIDEO_TO_MP4_480P,
            ConvertTargetFormat.VIDEO_TO_AUDIO_M4A
        )
        listOf("clip.mp4", "movie.mkv", "reel.mov", "vid.webm", "cam.3gp", "clip.m4v", "old.avi").forEach { name ->
            assertEquals("Targets for $name", expectedVideoTargets, FileConvertEngine.availableTargetsFor(listOf(entry(name))))
        }
        assertEquals(
            expectedVideoTargets,
            FileConvertEngine.availableTargetsFor(listOf(entry("a.mp4"), entry("b.mov")))
        )

        listOf("song.mp3", "voice.wav", "hires.flac", "track.ogg", "tone.aac", "vn.opus", "call.amr", "old.wma").forEach { name ->
            assertEquals(
                "Targets for $name",
                listOf(ConvertTargetFormat.AUDIO_TO_M4A),
                FileConvertEngine.availableTargetsFor(listOf(entry(name)))
            )
        }
        assertEquals(
            listOf(ConvertTargetFormat.AUDIO_TO_M4A),
            FileConvertEngine.availableTargetsFor(listOf(entry("a.mp3"), entry("b.flac")))
        )
    }

    @Test
    fun markdownToHtml_rendersStructureAndEscapesUnsafeMarkup() {
        val md = """
            # Judul Utama
            Paragraf dengan **tebal**, *miring*, `kode`, dan <script>alert(1)</script>.
            [Aman](https://ferrofiles.dev) & [Jahat](javascript:alert(1))

            - Item A
            - Item B

            1. Langkah Satu
            2. Langkah Dua

            > Kutipan penting

            ```kotlin
            val x = 1 < 2
            ```
        """.trimIndent()

        val html = FileConvertEngine.markdownToHtml(md, title = "Catatan")
        assertTrue(html.contains("<!DOCTYPE html>"))
        assertTrue(html.contains("<h1>Judul Utama</h1>"))
        assertTrue(html.contains("<strong>tebal</strong>"))
        assertTrue(html.contains("<em>miring</em>"))
        assertTrue(html.contains("<code>kode</code>"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        assertFalse(html.contains("<script>"))
        assertTrue(html.contains("href=\"https://ferrofiles.dev\""))
        assertFalse(html.contains("javascript:alert"))
        assertTrue(html.contains("<ul>"))
        assertTrue(html.contains("<li>Item A</li>"))
        assertTrue(html.contains("<ol>"))
        assertTrue(html.contains("<blockquote>"))
        assertTrue(html.contains("<pre><code>val x = 1 &lt; 2</code></pre>"))
    }

    @Test
    fun htmlToPlainText_stripsTagsAndDecodesEntities() {
        val html = """
            <html>
              <head><style>.a{color:red}</style><script>bad()</script></head>
              <body>
                <h1>Laporan &amp; Ringkasan</h1>
                <p>Baris pertama<br/>Baris kedua &nbsp; &quot;OK&quot; &#39;Ya&#39;</p>
                <ul><li>Satu</li><li>Dua</li></ul>
              </body>
            </html>
        """.trimIndent()

        val text = FileConvertEngine.htmlToPlainText(html)
        assertFalse(text.contains("bad()"))
        assertFalse(text.contains("color:red"))
        assertTrue(text.contains("Laporan & Ringkasan"))
        assertTrue(text.contains("Baris pertama\nBaris kedua   \"OK\" 'Ya'"))
        assertTrue(text.contains("• Satu"))
        assertTrue(text.contains("• Dua"))
    }

    @Test
    fun jsonPrettyAndMinify_preserveOrderAndValidateSyntax() {
        val raw = "\uFEFF{\"z\":1,\"url\":\"https://ferro.app/a\",\"arr\":[true,null,-3.14e2,\"hi\\n\"]}"
        val pretty = FileConvertEngine.formatJsonPretty(raw)
        assertTrue(pretty.contains("{\n  \"z\": 1,\n  \"url\": \"https://ferro.app/a\""))
        assertTrue(pretty.contains("\n  \"arr\": [\n    true,\n    null,\n    -3.14e2,\n    \"hi\\n\"\n  ]\n}"))

        val minified = FileConvertEngine.minifyJson(pretty)
        assertEquals("{\"z\":1,\"url\":\"https://ferro.app/a\",\"arr\":[true,null,-3.14e2,\"hi\\n\"]}", minified)

        assertEquals("{}", FileConvertEngine.formatJsonPretty("{ }"))
        assertEquals("[]", FileConvertEngine.minifyJson("[ \n ]"))

        val errorThrown = runCatching { FileConvertEngine.formatJsonPretty("{\"a\":}") }.isFailure
        assertTrue("Malformed JSON should fail", errorThrown)
    }

    @Test
    fun csvAndTsv_roundTripWithQuotedFields() {
        val csv = "Nama,Kota,Catatan\n\"Budi, S.\",\"Jakarta\",100\n\"Ani \"\"Pro\"\"\",Bandung,200"
        val tsv = FileConvertEngine.csvToTsv(csv)
        assertEquals(
            "Nama\tKota\tCatatan\nBudi, S.\tJakarta\t100\n\"Ani \"\"Pro\"\"\"\tBandung\t200",
            tsv
        )
        val roundTripped = FileConvertEngine.tsvToCsv(tsv)
        assertEquals(
            "Nama,Kota,Catatan\n\"Budi, S.\",Jakarta,100\n\"Ani \"\"Pro\"\"\",Bandung,200",
            roundTripped
        )
    }

    @Test
    fun encodeBmp24_writesValidHeaderBottomUpPixelsAndRowPadding() {
        // 3x2 image -> raw row = 9 bytes -> padded stride = 12 bytes (3 padding bytes per row)
        val width = 3
        val height = 2
        val pixels = intArrayOf(
            // Top row (y = 0): Red, Green, Blue (opaque)
            0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt(),
            // Bottom row (y = 1): Black, White, Transparent (composited to White)
            0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0x00FF0000
        )

        val bmp = encodeBmpAndVerify(width, height, pixels)
        // Row 0 in BMP file is y = 1 (bottom row): Black (0,0,0), White (255,255,255), Transparent->White (255,255,255)
        assertEquals(0, bmp[54].toInt() and 0xFF)
        assertEquals(0, bmp[55].toInt() and 0xFF)
        assertEquals(0, bmp[56].toInt() and 0xFF)

        assertEquals(255, bmp[57].toInt() and 0xFF)
        assertEquals(255, bmp[58].toInt() and 0xFF)
        assertEquals(255, bmp[59].toInt() and 0xFF)

        assertEquals(255, bmp[60].toInt() and 0xFF)
        assertEquals(255, bmp[61].toInt() and 0xFF)
        assertEquals(255, bmp[62].toInt() and 0xFF)

        // Row 1 in BMP file (offset 54 + 12 = 66) is y = 0 (top row): Red in BGR = (0, 0, 255)
        assertEquals(0, bmp[66].toInt() and 0xFF)
        assertEquals(0, bmp[67].toInt() and 0xFF)
        assertEquals(255, bmp[68].toInt() and 0xFF)
        // Green in BGR = (0, 255, 0)
        assertEquals(0, bmp[69].toInt() and 0xFF)
        assertEquals(255, bmp[70].toInt() and 0xFF)
        assertEquals(0, bmp[71].toInt() and 0xFF)
        // Blue in BGR = (255, 0, 0)
        assertEquals(255, bmp[72].toInt() and 0xFF)
        assertEquals(0, bmp[73].toInt() and 0xFF)
        assertEquals(0, bmp[74].toInt() and 0xFF)
    }

    private fun encodeBmpAndVerify(width: Int, height: Int, pixels: IntArray): ByteArray {
        val bmp = FileConvertEngine.encodeBmp24(width, height, pixels)
        val stride = ((width * 3) + 3) and 3.inv()
        val expectedSize = 54 + stride * height
        assertEquals(expectedSize, bmp.size)
        assertEquals('B'.code, bmp[0].toInt() and 0xFF)
        assertEquals('M'.code, bmp[1].toInt() and 0xFF)
        assertEquals(expectedSize, readInt32LE(bmp, 2))
        assertEquals(54, readInt32LE(bmp, 10))
        assertEquals(40, readInt32LE(bmp, 14))
        assertEquals(width, readInt32LE(bmp, 18))
        assertEquals(height, readInt32LE(bmp, 22))
        assertEquals(1, readInt16LE(bmp, 26))
        assertEquals(24, readInt16LE(bmp, 28))
        assertEquals(0, readInt32LE(bmp, 30))
        assertEquals(stride * height, readInt32LE(bmp, 34))
        return bmp
    }

    @Test
    fun conflictFreeNamingHelpers_resolveCollisionsSafely() {
        val dir = tempFolder.newFolder("naming")
        File(dir, "doc.pdf").writeText("1")
        File(dir, "doc (1).pdf").writeText("2")
        val next = MediaCompressEngine.ensureUniqueFile(dir, "doc.pdf")
        assertEquals("doc (2).pdf", next.name)

        File(dir, "report_pages").mkdirs()
        val nextDir = FileConvertEngine.ensureUniqueDir(dir, "report_pages")
        assertEquals("report_pages (1)", nextDir.name)

        assertEquals("invoice_q4", FileConvertEngine.sanitizeOutputStem("  invoice/q4:*?  "))
        assertEquals("fallback", FileConvertEngine.sanitizeOutputStem("...   ", fallback = "fallback"))
    }

    @Test
    fun estimateCompressedBytes_scalesMonotonicallyWithQualityDimensionFormatAndMetadata() {
        assertEquals(0L, MediaCompressEngine.estimateCompressedBytes(emptyList(), CompressOptions()))
        assertEquals(
            0L,
            MediaCompressEngine.estimateCompressedBytes(listOf(entry("notes.txt", sizeBytes = 500_000L)), CompressOptions())
        )
        assertEquals(
            0L,
            MediaCompressEngine.estimateCompressedBytes(listOf(entry("empty.jpg", sizeBytes = 0L)), CompressOptions())
        )

        val photo4Mb = listOf(entry("camera_shot.jpg", sizeBytes = 4_000_000L))

        val q90 = MediaCompressEngine.estimateCompressedBytes(
            photo4Mb,
            CompressOptions(targetFormat = CompressTargetFormat.JPEG, quality = 90, maxDimensionPx = 2048)
        )
        val q50 = MediaCompressEngine.estimateCompressedBytes(
            photo4Mb,
            CompressOptions(targetFormat = CompressTargetFormat.JPEG, quality = 50, maxDimensionPx = 2048)
        )
        assertTrue("Lower quality ($q50) should estimate smaller than higher quality ($q90)", q50 in 1L until q90)

        val dimNull = MediaCompressEngine.estimateCompressedBytes(
            photo4Mb,
            CompressOptions(targetFormat = CompressTargetFormat.JPEG, quality = 80, maxDimensionPx = null)
        )
        val dim2048 = MediaCompressEngine.estimateCompressedBytes(
            photo4Mb,
            CompressOptions(targetFormat = CompressTargetFormat.JPEG, quality = 80, maxDimensionPx = 2048)
        )
        val dim1080 = MediaCompressEngine.estimateCompressedBytes(
            photo4Mb,
            CompressOptions(targetFormat = CompressTargetFormat.JPEG, quality = 80, maxDimensionPx = 1080)
        )
        assertTrue("2048px ($dim2048) should estimate smaller than original ($dimNull)", dim2048 in 1L until dimNull)
        assertTrue("1080px ($dim1080) should estimate smaller than 2048px ($dim2048)", dim1080 in 1L until dim2048)

        val jpeg80 = MediaCompressEngine.estimateCompressedBytes(
            photo4Mb,
            CompressOptions(targetFormat = CompressTargetFormat.JPEG, quality = 80, maxDimensionPx = 2048)
        )
        val webp80 = MediaCompressEngine.estimateCompressedBytes(
            photo4Mb,
            CompressOptions(targetFormat = CompressTargetFormat.WEBP, quality = 80, maxDimensionPx = 2048)
        )
        assertTrue("WebP ($webp80) should estimate smaller than JPEG ($jpeg80) at same settings", webp80 in 1L until jpeg80)

        val withExif = MediaCompressEngine.estimateCompressedBytes(
            photo4Mb,
            CompressOptions(targetFormat = CompressTargetFormat.JPEG, quality = 80, maxDimensionPx = 2048, stripMetadata = false)
        )
        val strippedExif = MediaCompressEngine.estimateCompressedBytes(
            photo4Mb,
            CompressOptions(targetFormat = CompressTargetFormat.JPEG, quality = 80, maxDimensionPx = 2048, stripMetadata = true)
        )
        assertTrue("Stripping metadata ($strippedExif) should not exceed keeping EXIF ($withExif)", strippedExif < withExif)

        val twoPhotos = listOf(
            entry("a.jpg", sizeBytes = 2_000_000L),
            entry("b.png", sizeBytes = 3_000_000L)
        )
        val singleA = MediaCompressEngine.estimateCompressedBytes(listOf(twoPhotos[0]), CompressOptions())
        val singleB = MediaCompressEngine.estimateCompressedBytes(listOf(twoPhotos[1]), CompressOptions())
        assertEquals(singleA + singleB, MediaCompressEngine.estimateCompressedBytes(twoPhotos, CompressOptions()))
    }

    @Test
    fun mediaTranscodeHelpers_identifyMediaFormatsAndBuildOutputNames() {
        assertTrue(MediaTranscodeEngine.isTranscodableVideo("video.MOV"))
        assertTrue(MediaTranscodeEngine.isTranscodableVideo("mkv"))
        assertFalse(MediaTranscodeEngine.isTranscodableVideo("mp3"))

        assertTrue(MediaTranscodeEngine.isTranscodableAudio("voice.OPUS"))
        assertTrue(MediaTranscodeEngine.isTranscodableAudio("flac"))
        assertFalse(MediaTranscodeEngine.isTranscodableAudio("mp4"))

        assertEquals(
            "holiday_720p.mp4",
            MediaTranscodeEngine.buildDefaultOutputFileName("holiday", MediaTranscodeTarget.VIDEO_TO_MP4_720P)
        )
        assertEquals(
            "holiday_480p.mp4",
            MediaTranscodeEngine.buildDefaultOutputFileName("holiday", MediaTranscodeTarget.VIDEO_TO_MP4_480P)
        )
        assertEquals(
            "holiday.m4a",
            MediaTranscodeEngine.buildDefaultOutputFileName("holiday", MediaTranscodeTarget.VIDEO_TO_AUDIO_M4A)
        )
        assertEquals(
            "podcast.m4a",
            MediaTranscodeEngine.buildDefaultOutputFileName("podcast", MediaTranscodeTarget.AUDIO_TO_M4A)
        )
        assertEquals(
            MediaTranscodeTarget.VIDEO_TO_MP4_720P,
            MediaTranscodeTarget.fromConvertFormat(ConvertTargetFormat.VIDEO_TO_MP4_720P)
        )
        assertEquals(null, MediaTranscodeTarget.fromConvertFormat(ConvertTargetFormat.TEXT_TO_PDF))
    }
}

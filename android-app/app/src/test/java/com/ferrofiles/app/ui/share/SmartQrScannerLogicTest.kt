package com.ferrofiles.app.ui.share

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.nio.ByteBuffer

class SmartQrScannerLogicTest {

    @Test
    fun extractYPlaneBytes_handlesUnpaddedPaddedAndStridedPlanesSafely() {
        // 1) Unpadded (width=4, height=3, rowStride=4, pixelStride=1)
        val unpadded = byteArrayOf(
            1, 2, 3, 4,
            5, 6, 7, 8,
            9, 10, 11, 12
        )
        val out1 = extractYPlaneBytes(
            buffer = ByteBuffer.wrap(unpadded),
            width = 4,
            height = 3,
            rowStride = 4,
            pixelStride = 1
        )
        assertArrayEquals(unpadded, out1)

        // 2) Padded rows where final row omits trailing stride padding:
        //    size = rowStride * (height - 1) + width = 6 * 2 + 4 = 16
        val paddedNoFinalPad = byteArrayOf(
            1, 2, 3, 4, 99, 99,
            5, 6, 7, 8, 88, 88,
            9, 10, 11, 12
        )
        val buf2 = ByteBuffer.wrap(paddedNoFinalPad)
        val out2 = extractYPlaneBytes(
            buffer = buf2,
            width = 4,
            height = 3,
            rowStride = 6,
            pixelStride = 1,
            reuseBuffer = out1
        )
        assertSame(out1, out2)
        assertArrayEquals(unpadded, out2)

        // 3) pixelStride = 2 (interleaved)
        val strided = byteArrayOf(
            1, -1, 2, -1, 3, -1, 4, -1, 77, 77,
            5, -1, 6, -1, 7, -1, 8, -1, 77, 77,
            9, -1, 10, -1, 11, -1, 12
        )
        val out3 = extractYPlaneBytes(
            buffer = ByteBuffer.wrap(strided),
            width = 4,
            height = 3,
            rowStride = 10,
            pixelStride = 2
        )
        assertArrayEquals(unpadded, out3)

        // 4) Truncated buffer fails safely without throwing
        val truncated = extractYPlaneBytes(
            buffer = ByteBuffer.wrap(byteArrayOf(1, 2, 3)),
            width = 4,
            height = 3,
            rowStride = 4,
            pixelStride = 1
        )
        assertEquals(0, truncated.size)
    }

    @Test
    fun decodeQrFromLuminance_decodesStandardAndInvertedQrFromPaddedYuvPlane() {
        val payloads = listOf(
            "http://192.168.49.1:8765/?pin=4821",
            "WIFI:T:WPA;S:FerroDrop_Auto;P:Pass9988;;"
        )
        val width = 240
        val height = 240
        val rowStride = 256
        val reader = createQrMultiFormatReader()

        for (payload in payloads) {
            val matrix = QRCodeWriter().encode(
                payload,
                BarcodeFormat.QR_CODE,
                width,
                height,
                mapOf(
                    EncodeHintType.MARGIN to 2,
                    EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                    EncodeHintType.CHARACTER_SET to "UTF-8"
                )
            )

            // Standard black-on-white QR inside padded YUV_420_888 Y-plane (no trailing pad on last row)
            val yuvSize = rowStride * (height - 1) + width
            val yuvBytes = ByteArray(yuvSize) { 0xE8.toByte() }
            for (y in 0 until height) {
                val rowOffset = y * rowStride
                for (x in 0 until width) {
                    yuvBytes[rowOffset + x] = if (matrix.get(x, y)) 0x10.toByte() else 0xF0.toByte()
                }
            }

            val packedY = extractYPlaneBytes(
                buffer = ByteBuffer.wrap(yuvBytes),
                width = width,
                height = height,
                rowStride = rowStride,
                pixelStride = 1
            )
            assertEquals(payload, decodeQrFromLuminance(packedY, width, height, reader = reader))

            // Inverted white-on-black QR
            val invertedY = ByteArray(width * height) { idx ->
                if (packedY[idx] == 0x10.toByte()) 0xF0.toByte() else 0x10.toByte()
            }
            assertEquals(payload, decodeQrFromLuminance(invertedY, width, height, reader = reader))
        }

        // Uniform grey frame returns null
        val blankFrame = ByteArray(width * height) { 0x80.toByte() }
        assertNull(decodeQrFromLuminance(blankFrame, width, height, reader = reader))
    }
}

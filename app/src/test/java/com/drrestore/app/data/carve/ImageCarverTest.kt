package com.drrestore.app.data.carve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * The carver is tested against JPEG/PNG structures built byte by byte in the test, including an EXIF
 * `IFD1` thumbnail — the case where a deleted photo survives only as the preview inside another file.
 */
class ImageCarverTest {

    private val carver = ImageCarver()

    // ------------------------------------------------------------------ builders

    private fun segment(marker: Int, payload: ByteArray): ByteArray {
        val length = payload.size + 2
        val header = byteArrayOf(0xFF.toByte(), marker.toByte(), (length shr 8).toByte(), length.toByte())
        return header + payload
    }

    private fun sof(width: Int, height: Int): ByteArray {
        val payload = byteArrayOf(
            8,
            (height shr 8).toByte(), height.toByte(),
            (width shr 8).toByte(), width.toByte(),
            3,
        ) + byteArrayOf(1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1)
        return segment(0xC0, payload)
    }

    private fun sos(): ByteArray = segment(0xDA, byteArrayOf(3, 1, 0, 2, 0x11, 3, 0x11, 0, 63, 0))

    /** A structurally valid JPEG: SOI, SOF0, SOS, entropy data (with byte stuffing), EOI. */
    private fun jpeg(width: Int, height: Int, extraPayload: ByteArray = ByteArray(0), entropy: Int = 4096): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        if (extraPayload.isNotEmpty()) out.write(extraPayload)
        out.write(sof(width, height))
        out.write(sos())
        val data = ByteArray(entropy) { (it % 251).toByte() }
        out.write(data)
        out.write(byteArrayOf(0xFF.toByte(), 0x00, 0x12, 0xFF.toByte(), 0xD0.toByte())) // stuffing + restart marker
        out.write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        return out.toByteArray()
    }

    private fun put32Le(target: ByteArray, at: Int, value: Int) {
        target[at] = (value and 0xFF).toByte()
        target[at + 1] = ((value shr 8) and 0xFF).toByte()
        target[at + 2] = ((value shr 16) and 0xFF).toByte()
        target[at + 3] = ((value shr 24) and 0xFF).toByte()
    }

    /** EXIF APP1 carrying a thumbnail in IFD1, little-endian TIFF. */
    private fun exifSegment(thumbnail: ByteArray): ByteArray {
        val tiffHeader = ByteArray(8)
        tiffHeader[0] = 'I'.code.toByte()
        tiffHeader[1] = 'I'.code.toByte()
        tiffHeader[2] = 42
        tiffHeader[3] = 0
        // IFD0 offset = 8 (the TIFF header occupies 0..7)
        put32Le(tiffHeader, 4, 8)
        val ifd0 = ByteArray(6)                                       // 0 entries, next IFD at 14
        put32Le(ifd0, 2, 14)
        val ifd1 = ByteArray(30)
        ifd1[0] = 2                                                   // 2 entries
        // entry 1: tag 0x0201 (JPEGInterchangeFormat), type 4 (LONG), count 1, value = thumbOffset
        ifd1[2] = 0x01; ifd1[3] = 0x02
        ifd1[4] = 4; ifd1[5] = 0
        ifd1[6] = 1; ifd1[7] = 0; ifd1[8] = 0; ifd1[9] = 0
        put32Le(ifd1, 10, 44)                                         // thumbnail starts at TIFF+44
        // entry 2: tag 0x0202 (length), type 4, count 1, value = thumbnail size
        ifd1[14] = 0x02; ifd1[15] = 0x02
        ifd1[16] = 4; ifd1[17] = 0
        ifd1[18] = 1; ifd1[19] = 0; ifd1[20] = 0; ifd1[21] = 0
        put32Le(ifd1, 22, thumbnail.size)
        // next IFD = 0 (bytes 26..29 stay zero)
        val tiff = tiffHeader + ifd0 + ifd1 + thumbnail
        val payload = "Exif".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 0) + tiff
        return segment(0xE1, payload)
    }

    private fun png(width: Int, height: Int, padding: Int = 64): ByteArray {
        fun chunk(type: String, data: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(byteArrayOf((data.size shr 24).toByte(), (data.size shr 16).toByte(), (data.size shr 8).toByte(), data.size.toByte()))
            out.write(type.toByteArray(Charsets.US_ASCII))
            out.write(data)
            out.write(byteArrayOf(0, 0, 0, 0)) // CRC is not validated by the carver
            return out.toByteArray()
        }
        val ihdr = ByteArray(13)
        ihdr[0] = (width shr 24).toByte(); ihdr[1] = (width shr 16).toByte(); ihdr[2] = (width shr 8).toByte(); ihdr[3] = width.toByte()
        ihdr[4] = (height shr 24).toByte(); ihdr[5] = (height shr 16).toByte(); ihdr[6] = (height shr 8).toByte(); ihdr[7] = height.toByte()
        ihdr[8] = 8; ihdr[9] = 2
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        out.write(chunk("IHDR", ihdr))
        out.write(chunk("tEXt", ByteArray(padding) { 0x41 }))
        out.write(chunk("IEND", ByteArray(0)))
        return out.toByteArray()
    }

    // ------------------------------------------------------------------ tests

    @Test
    fun `a jpeg buried in junk is carved with its dimensions`() {
        val jpeg = jpeg(640, 480)
        val junk = ByteArray(200) { 0x37 }
        val stream = junk + jpeg + junk
        val images = carver.carve(stream, "probe.bin")
        assertEquals(1, images.size)
        val image = images.single()
        assertEquals(CarvedImageKind.JPEG, image.kind)
        assertEquals(200L, image.offset)
        assertEquals(jpeg.size, image.lengthBytes)
        assertEquals(640, image.width!!)
        assertEquals(480, image.height!!)
    }

    @Test
    fun `the exif thumbnail is reported even though the outer jpeg is a different photo`() {
        val thumbnail = jpeg(160, 120, entropy = 1024)
        val outer = jpeg(4000, 3000, extraPayload = exifSegment(thumbnail))
        val images = carver.carve(outer, "surviving-photo.jpg")
        assertEquals(2, images.size)
        val full = images.single { it.kind == CarvedImageKind.JPEG }
        assertEquals(4000, full.width!!)
        val thumb = images.single { it.kind == CarvedImageKind.JPEG_THUMBNAIL }
        assertEquals(160, thumb.width!!)
        assertEquals(120, thumb.height!!)
        assertEquals(thumbnail.size, thumb.lengthBytes)
    }

    @Test
    fun `random soi bytes without a valid marker chain are not reported`() {
        val stream = ByteArray(4096).also {
            it[100] = 0xFF.toByte(); it[101] = 0xD8.toByte(); it[102] = 0xFF.toByte(); it[103] = 0x13.toByte()
        }
        assertTrue(carver.carve(stream, "page.bin").isEmpty())
    }

    @Test
    fun `the same image appearing twice is only reported once`() {
        val jpeg = jpeg(320, 240)
        val images = carver.carve(jpeg + jpeg, "dup.bin")
        assertEquals(1, images.size)
    }

    @Test
    fun `images below the minimum size are ignored`() {
        val tiny = jpeg(8, 8, entropy = 16)
        val images = carver.carve(tiny, "tiny.jpg", CarveLimits(minImageBytes = 4096))
        assertTrue(images.isEmpty())
    }

    @Test
    fun `a png is carved with its dimensions`() {
        val png = png(320, 200)
        val images = carver.carve(ByteArray(64) { 9 } + png, "blob.bin", CarveLimits(minImageBytes = 32))
        assertEquals(1, images.size)
        val image = images.single()
        assertEquals(CarvedImageKind.PNG, image.kind)
        assertEquals(320, image.width!!)
        assertEquals(200, image.height!!)
    }

    @Test
    fun `the per-file image cap is respected`() {
        val stream = ByteArrayOutputStream().apply {
            repeat(10) { index -> write(jpeg(64, 64, entropy = 1024 + index * 16)) }
        }.toByteArray()
        val images = carver.carve(stream, "many.bin", CarveLimits(maxImagesPerFile = 3, minImageBytes = 512))
        assertEquals(3, images.size)
    }
}

package com.drrestore.app.data.carve

import com.drrestore.app.domain.model.ImageEvidence
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * The repository is the step between "bytes on disk" and "a row the UI can show". What it must not do
 * is read files it was told to skip, count one photo twice, or claim evidence it did not find.
 */
class ImageRecoveryRepositoryImplTest {

    private fun segment(marker: Int, payload: ByteArray): ByteArray {
        val length = payload.size + 2
        return byteArrayOf(0xFF.toByte(), marker.toByte(), (length shr 8).toByte(), length.toByte()) + payload
    }

    private fun jpeg(width: Int, height: Int, entropy: Int = 4096): ByteArray {
        val payload = byteArrayOf(
            8,
            (height shr 8).toByte(), height.toByte(),
            (width shr 8).toByte(), width.toByte(),
            3,
        ) + byteArrayOf(1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1)
        val sos = byteArrayOf(3, 1, 0, 2, 0x11, 3, 0x11, 0, 63, 0)
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        out.write(segment(0xC0, payload))
        out.write(segment(0xDA, sos))
        out.write(ByteArray(entropy) { (it % 251).toByte() })
        out.write(byteArrayOf(0xFF.toByte(), 0x00, 0x12, 0xFF.toByte(), 0xD0.toByte()))
        out.write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        return out.toByteArray()
    }

    private fun png(width: Int, height: Int, padding: Int = 64): ByteArray {
        fun chunk(type: String, data: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(byteArrayOf((data.size shr 24).toByte(), (data.size shr 16).toByte(), (data.size shr 8).toByte(), data.size.toByte()))
            out.write(type.toByteArray(Charsets.US_ASCII))
            out.write(data)
            out.write(byteArrayOf(0, 0, 0, 0))
            return out.toByteArray()
        }
        val ihdr = ByteArray(13)
        ihdr[0] = (width shr 24).toByte(); ihdr[1] = (width shr 16).toByte()
        ihdr[2] = (width shr 8).toByte(); ihdr[3] = width.toByte()
        ihdr[4] = (height shr 24).toByte(); ihdr[5] = (height shr 16).toByte()
        ihdr[6] = (height shr 8).toByte(); ihdr[7] = height.toByte()
        ihdr[8] = 8; ihdr[9] = 2
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        out.write(chunk("IHDR", ihdr))
        out.write(chunk("tEXt", ByteArray(padding) { 0x41 }))
        out.write(chunk("IEND", ByteArray(0)))
        return out.toByteArray()
    }

    private fun repository(
        files: Map<String, ByteArray?>,
        limits: CarveLimits = CarveLimits(),
        lengths: Map<String, Long> = emptyMap(),
    ) = ImageRecoveryRepositoryImpl(
        limits = limits,
        readBytes = { path -> files[path] },
        lengthOf = { path -> lengths[path] ?: files[path]?.size?.toLong() ?: -1L },
    )

    @Test
    fun `a jpeg inside a candidate file becomes a carved image row`() = runBlocking {
        val jpeg = jpeg(640, 480)
        val result = repository(mapOf("/sdcard/.Trash/old.bin" to ByteArray(128) { 7 } + jpeg))
            .carve(listOf("/sdcard/.Trash/old.bin"))

        assertEquals(1, result.images.size)
        val image = result.images.single()
        assertEquals(ImageEvidence.CARVED_JPEG, image.evidence)
        assertEquals("/sdcard/.Trash/old.bin", image.sourcePath)
        assertEquals(128L, image.offset)
        assertEquals(jpeg.size, image.lengthBytes)
        assertEquals(640, image.width!!)
        assertEquals(480, image.height!!)
        assertEquals(1, result.filesScanned)
        assertEquals(jpeg.size + 128L, result.bytesScanned)
        assertFalse(result.limitReached)
    }

    @Test
    fun `a png becomes a carved png row`() = runBlocking {
        val result = repository(
            mapOf("/sdcard/blob.bin" to ByteArray(32) { 1 } + png(320, 200)),
            limits = CarveLimits(minImageBytes = 64),
        ).carve(listOf("/sdcard/blob.bin"))

        assertEquals(ImageEvidence.CARVED_PNG, result.images.single().evidence)
        assertEquals(320, result.images.single().width!!)
    }

    @Test
    fun `the same image in two files is one row`() = runBlocking {
        val jpeg = jpeg(320, 240)
        val files = mapOf(
            "/sdcard/.trashed-1700000000-a.jpg" to jpeg,
            "/sdcard/DCIM/.thumbnails/copy.bin" to jpeg,
        )
        val result = repository(files).carve(files.keys.toList())
        assertEquals(1, result.images.size)
        assertEquals(2, result.filesScanned)
    }

    @Test
    fun `files over the size limit are skipped without being read`() = runBlocking {
        val big = "/sdcard/video.mp4"
        var reads = 0
        val repo = ImageRecoveryRepositoryImpl(
            limits = CarveLimits(maxFileBytes = 1024),
            readBytes = { reads++; jpeg(64, 64) },
            lengthOf = { 900_000_000L },
        )
        val result = repo.carve(listOf(big))
        assertEquals(1, result.filesSkipped)
        assertEquals(0, result.filesScanned)
        assertTrue("the oversized file must not be read", reads == 0)
    }

    @Test
    fun `unreadable and empty files are counted as skipped`() = runBlocking {
        val result = repository(
            mapOf(
                "/sdcard/missing.jpg" to null,
                "/sdcard/empty.jpg" to ByteArray(0),
            ),
        ).carve(listOf("/sdcard/missing.jpg", "/sdcard/empty.jpg"))
        assertEquals(2, result.filesSkipped)
        assertTrue(result.images.isEmpty())
    }

    @Test
    fun `the total image limit stops the scan and says so`() = runBlocking {
        val files = (1..5).associate { index ->
            "/sdcard/file$index.bin" to jpeg(64, 64, entropy = 1024 + index * 32)
        }
        val result = repository(files, limits = CarveLimits(maxTotalImages = 2, minImageBytes = 512))
            .carve(files.keys.toList())
        assertEquals(2, result.images.size)
        assertTrue("limit must be reported", result.limitReached)
    }
}

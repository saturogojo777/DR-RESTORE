package com.drrestore.app.data.carve

import java.security.MessageDigest

enum class CarvedImageKind {
    /** A complete JPEG: SOI … EOI with a valid marker chain. */
    JPEG,

    /** A thumbnail recovered from inside another file's EXIF `IFD1` — the photo is gone, its preview is not. */
    JPEG_THUMBNAIL,

    /** A complete PNG: signature … IEND. */
    PNG,
}

/** One image carved out of a byte stream, with the offsets that produced it. */
data class CarvedImage(
    val kind: CarvedImageKind,
    val sourcePath: String,
    val offset: Long,
    val lengthBytes: Int,
    val width: Int?,
    val height: Int?,
    val sha256: String,
)

data class CarveLimits(
    val maxFileBytes: Long = 16L * 1024 * 1024,
    val minImageBytes: Int = 1024,
    val maxImagesPerFile: Int = 64,
    val maxTotalImages: Int = 500,
)

/**
 * Byte-level image carving.
 *
 * Two things are recovered here: whole images whose container or directory entry is gone, and the
 * EXIF thumbnail inside a *living* file — the classic case where the original photo was deleted but
 * its preview still sits in a photo that survived.
 *
 * Every candidate is validated structurally (marker chain for JPEG, chunk chain for PNG), so random
 * `FF D8 FF` bytes in a database page do not become a "recovered photo". Identical images are
 * deduplicated by SHA-256 because a thumbnail and its full image are often carved from the same
 * stream twice.
 */
class ImageCarver {

    fun carve(bytes: ByteArray, sourcePath: String, limits: CarveLimits = CarveLimits()): List<CarvedImage> {
        if (bytes.size < limits.minImageBytes || bytes.size > Int.MAX_VALUE) return emptyList()
        val out = mutableListOf<CarvedImage>()
        val seen = HashSet<String>()
        var index = 0
        while (index < bytes.size - 3 && out.size < limits.maxImagesPerFile) {
            val isJpeg = bytes[index] == 0xFF.toByte() && bytes[index + 1] == 0xD8.toByte() &&
                bytes[index + 2] == 0xFF.toByte()
            val isPng = matchesPngSignature(bytes, index)
            when {
                isJpeg -> {
                    val scan = scanJpeg(bytes, index, limits)
                    if (scan == null) {
                        index++
                        continue
                    }
                    if (scan.end - index >= limits.minImageBytes) {
                        addImage(
                            out, seen, bytes.copyOfRange(index, scan.end), sourcePath, index.toLong(),
                            CarvedImageKind.JPEG, scan.width, scan.height,
                        )
                        scan.thumbnail?.let { thumb ->
                            // the thumbnail is reported at the offset of the JPEG that carries it,
                            // because that is where a user would look for it
                            addImage(
                                out, seen, thumb, sourcePath, index.toLong(),
                                CarvedImageKind.JPEG_THUMBNAIL, scan.thumbnailWidth, scan.thumbnailHeight,
                            )
                        }
                    }
                    index = maxOf(scan.end, index + 3)
                }
                isPng -> {
                    val end = scanPng(bytes, index)
                    if (end != null && end - index >= limits.minImageBytes) {
                        val dims = pngDimensions(bytes, index)
                        addImage(
                            out, seen, bytes.copyOfRange(index, end), sourcePath, index.toLong(),
                            CarvedImageKind.PNG, dims?.first, dims?.second,
                        )
                        index = maxOf(end, index + 8)
                    } else {
                        index++
                    }
                }
                else -> index++
            }
        }
        return out
    }

    private fun addImage(
        out: MutableList<CarvedImage>,
        seen: MutableSet<String>,
        slice: ByteArray,
        sourcePath: String,
        offset: Long,
        kind: CarvedImageKind,
        width: Int?,
        height: Int?,
    ) {
        if (slice.isEmpty()) return
        val digest = sha256(slice)
        if (!seen.add(digest)) return
        out += CarvedImage(
            kind = kind,
            sourcePath = sourcePath,
            offset = offset,
            lengthBytes = slice.size,
            width = width,
            height = height,
            sha256 = digest,
        )
    }

    // ------------------------------------------------------------------ JPEG

    private data class JpegScan(
        val end: Int,
        val width: Int?,
        val height: Int?,
        val thumbnail: ByteArray?,
        val thumbnailWidth: Int?,
        val thumbnailHeight: Int?,
    )

    /**
     * Walks the JPEG marker chain: segments until SOS, then the entropy-coded stream (where `FF` is
     * byte-stuffed as `FF 00` and restart markers `FF D0..D7` are legal) until EOI.
     * Returns null when the chain is inconsistent, which is what keeps carves honest.
     */
    private fun scanJpeg(bytes: ByteArray, start: Int, limits: CarveLimits): JpegScan? {
        var i = start + 2
        var width: Int? = null
        var height: Int? = null
        var thumbnail: ByteArray? = null
        var thumbWidth: Int? = null
        var thumbHeight: Int? = null
        var sawSos = false
        var guard = 0

        while (i + 1 < bytes.size && guard++ < 100_000) {
            if (bytes[i] != 0xFF.toByte()) return null
            var markerPos = i
            while (markerPos < bytes.size && bytes[markerPos] == 0xFF.toByte()) markerPos++
            if (markerPos >= bytes.size) return null
            val marker = bytes[markerPos].toInt() and 0xFF
            i = markerPos + 1
            when {
                marker == 0xD8 -> continue                       // stray SOI inside a segment
                marker == 0xD9 -> return if (sawSos) JpegScan(i, width, height, thumbnail, thumbWidth, thumbHeight) else null
                marker == 0x01 || marker in 0xD0..0xD7 -> continue
                marker == 0xDA -> {                              // SOS: entropy data follows
                    if (i + 2 > bytes.size) return null
                    val length = bytes.u16(i)
                    if (length < 2) return null
                    sawSos = true
                    i += length
                    while (i + 1 < bytes.size) {
                        if (bytes[i] == 0xFF.toByte()) {
                            val next = bytes[i + 1].toInt() and 0xFF
                            if (next == 0x00 || next in 0xD0..0xD7) {
                                i += 2
                                continue
                            }
                            if (next == 0xD9) return JpegScan(i + 2, width, height, thumbnail, thumbWidth, thumbHeight)
                            // a real marker inside entropy data: let the outer loop handle it
                            break
                        }
                        i++
                    }
                }
                else -> {
                    if (i + 2 > bytes.size) return null
                    val length = bytes.u16(i)
                    if (length < 2 || i + length > bytes.size) return null
                    val payloadStart = i + 2
                    val payloadEnd = i + length
                    if (marker in listOf(0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB)) {
                        if (payloadEnd - payloadStart >= 5) {
                            height = bytes.u16(payloadStart + 1)
                            width = bytes.u16(payloadStart + 3)
                        }
                    }
                    if (marker == 0xE1 && thumbnail == null) {
                        val exif = parseExifThumbnail(bytes, payloadStart, payloadEnd)
                        if (exif != null) {
                            thumbnail = exif
                            val dims = jpegDimensions(exif)
                            thumbWidth = dims?.first
                            thumbHeight = dims?.second
                        }
                    }
                    i = payloadEnd
                }
            }
        }
        return null
    }

    /** Reads SOF dimensions of a small in-memory JPEG (used for EXIF thumbnails). */
    fun jpegDimensions(jpeg: ByteArray): Pair<Int, Int>? {
        if (jpeg.size < 4 || jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return null
        var i = 2
        var guard = 0
        while (i + 1 < jpeg.size && guard++ < 4096) {
            if (jpeg[i] != 0xFF.toByte()) return null
            val marker = jpeg[i + 1].toInt() and 0xFF
            if (marker == 0xD9) return null
            if (marker == 0xDA) return null
            if (i + 4 > jpeg.size) return null
            val length = jpeg.u16(i + 2)
            if (length < 2 || i + 2 + length > jpeg.size) return null
            if (marker in listOf(0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB) && length >= 7) {
                val height = jpeg.u16(i + 5)
                val width = jpeg.u16(i + 7)
                return width to height
            }
            i += 2 + length
        }
        return null
    }

    /**
     * Extracts the thumbnail referenced by EXIF `IFD1` (`JPEGInterchangeFormat` 0x0201 and
     * `JPEGInterchangeFormatLength` 0x0202). The offsets are relative to the TIFF header, which is
     * why doing this by hand is the only way to get it right.
     */
    private fun parseExifThumbnail(bytes: ByteArray, start: Int, end: Int): ByteArray? {
        if (end - start < 8 + 8) return null
        if (!(bytes[start] == 'E'.code.toByte() && bytes[start + 1] == 'x'.code.toByte() &&
                bytes[start + 2] == 'i'.code.toByte() && bytes[start + 3] == 'f'.code.toByte())
        ) {
            return null
        }
        val tiff = start + 6
        if (tiff + 8 > end) return null
        val little = bytes[tiff] == 'I'.code.toByte() && bytes[tiff + 1] == 'I'.code.toByte()
        val big = bytes[tiff] == 'M'.code.toByte() && bytes[tiff + 1] == 'M'.code.toByte()
        if (!little && !big) return null
        val magic = read16(bytes, tiff + 2, little)
        if (magic != 42) return null
        val firstIfd = read32(bytes, tiff + 4, little)
        if (firstIfd <= 0 || firstIfd > Int.MAX_VALUE) return null
        var ifdOffset = firstIfd.toInt()
        if (tiff + ifdOffset + 2 > end) return null

        // walk IFD0 → IFD1; the thumbnail lives in IFD1
        repeat(2) { level ->
            val ifdStart = tiff + ifdOffset
            if (ifdStart + 2 > end) return null
            val count = read16(bytes, ifdStart, little)
            if (count < 0 || count > 512) return null
            val entriesStart = ifdStart + 2
            if (entriesStart + count * 12 + 4 > end) return null
            if (level == 1) {
                // IFD1 with no entries means this file carries no thumbnail
                if (count == 0) return null
                var thumbOffset = -1L
                var thumbLength = -1L
                for (entry in 0 until count) {
                    val at = entriesStart + entry * 12
                    when (read16(bytes, at, little)) {
                        0x0201 -> thumbOffset = read32Field(bytes, at + 8, little)
                        0x0202 -> thumbLength = read32Field(bytes, at + 8, little)
                    }
                }
                if (thumbOffset <= 0 || thumbLength <= 4) return null
                val from = tiff + thumbOffset
                val to = from + thumbLength
                if (from < 0 || to > end || to - from > 512 * 1024) return null
                val candidate = bytes.copyOfRange(from.toInt(), to.toInt())
                if (candidate.size < 4 || candidate[0] != 0xFF.toByte() || candidate[1] != 0xD8.toByte()) return null
                return candidate
            }
            val next = read32(bytes, entriesStart + count * 12, little)
            if (next <= 0 || next > Int.MAX_VALUE || next.toInt() == ifdOffset) return null
            ifdOffset = next.toInt()
        }
        return null
    }

    // ------------------------------------------------------------------ PNG

    private fun matchesPngSignature(bytes: ByteArray, at: Int): Boolean {
        if (at + 8 > bytes.size) return false
        val signature = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
        for (i in signature.indices) if (bytes[at + i] != signature[i]) return false
        return true
    }

    private fun scanPng(bytes: ByteArray, start: Int): Int? {
        var i = start + 8
        var guard = 0
        while (i + 8 <= bytes.size && guard++ < 100_000) {
            val length = read32(bytes, i, little = false)
            if (length < 0 || length > bytes.size) return null
            val typeStart = i + 4
            if (typeStart + 4 > bytes.size) return null
            val type = String(bytes, typeStart, 4, Charsets.US_ASCII)
            val nextChunk = typeStart + 4 + length.toInt() + 4
            if (nextChunk <= i || nextChunk > bytes.size) return null
            if (type == "IEND") return nextChunk
            i = nextChunk
        }
        return null
    }

    private fun pngDimensions(bytes: ByteArray, start: Int): Pair<Int, Int>? {
        val ihdrData = start + 8 + 8
        if (ihdrData + 8 > bytes.size) return null
        val width = read32(bytes, ihdrData, little = false)
        val height = read32(bytes, ihdrData + 4, little = false)
        if (width <= 0 || height <= 0) return null
        return width.toInt() to height.toInt()
    }

    // ------------------------------------------------------------------ helpers

    private fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) sb.append("%02x".format(b))
        return sb.toString()
    }

    private fun ByteArray.u16(at: Int): Int =
        if (at + 1 < size) ((this[at].toInt() and 0xFF) shl 8) or (this[at + 1].toInt() and 0xFF) else -1

    private fun read16(bytes: ByteArray, at: Int, little: Boolean): Int {
        if (at + 1 >= bytes.size) return -1
        val a = bytes[at].toInt() and 0xFF
        val b = bytes[at + 1].toInt() and 0xFF
        return if (little) (b shl 8) or a else (a shl 8) or b
    }

    private fun read32(bytes: ByteArray, at: Int, little: Boolean): Long {
        if (at + 3 >= bytes.size) return -1
        var value = 0L
        if (little) {
            for (i in 3 downTo 0) value = (value shl 8) or (bytes[at + i].toLong() and 0xFF)
        } else {
            for (i in 0 until 4) value = (value shl 8) or (bytes[at + i].toLong() and 0xFF)
        }
        return value
    }

    /** A LONG field whose value may be stored inline (4 bytes) or as a TIFF-relative offset. */
    private fun read32Field(bytes: ByteArray, at: Int, little: Boolean): Long = read32(bytes, at, little)
}

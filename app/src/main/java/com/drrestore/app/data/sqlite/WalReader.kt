package com.drrestore.app.data.sqlite

/**
 * Write-ahead log reader.
 *
 * Two things matter for recovery and both are easy to get wrong:
 *  1. the data the database reads is *main file + newest frame per page*, so the schema and the
 *     live rows must be parsed from that merged image — in WAL mode the main file alone often does
 *     not even contain `sqlite_master`;
 *  2. every frame that is *not* the newest image of its page is a superseded page version, which is
 *     where rows deleted by a later commit survive.
 */
internal data class WalFrame(val pageNo: Int, val page: ByteArray, val index: Int)

internal data class WalResult(
    val frames: List<WalFrame>,
    val pageSize: Int,
    val totalFrames: Int,
    val validFrames: Int,
    val magicRecognised: Boolean,
)

internal fun readWalFrames(wal: ByteArray?, defaultPageSize: Int): WalResult {
    if (wal == null || wal.size < 32) {
        return WalResult(emptyList(), defaultPageSize, 0, 0, false)
    }
    val magic = wal.u32be(0)
    if (magic != SqliteFormat.WAL_MAGIC_BIG_ENDIAN && magic != SqliteFormat.WAL_MAGIC_LITTLE_ENDIAN) {
        return WalResult(emptyList(), defaultPageSize, 0, 0, false)
    }
    val bigEndian = magic == SqliteFormat.WAL_MAGIC_BIG_ENDIAN
    val pageSize = wal.u32be(8).toInt().let { if (it >= 512) it else defaultPageSize }
    val salt1 = wal.u32be(16)
    val salt2 = wal.u32be(20)
    var seed = walChecksum(wal, 0, 24, bigEndian, 0L, 0L)
    val frames = mutableListOf<WalFrame>()
    var total = 0
    var offset = 32
    var index = 0
    while (offset + 24 + pageSize <= wal.size) {
        total++
        val pageNo = wal.u32be(offset).toInt()
        val frameHeader = wal.copyOfRange(offset, offset + 24)
        val page = wal.copyOfRange(offset + 24, offset + 24 + pageSize)
        val combined = ByteArray(8 + page.size)
        System.arraycopy(frameHeader, 0, combined, 0, 8)
        System.arraycopy(page, 0, combined, 8, page.size)
        val candidate = walChecksum(combined, 0, combined.size, bigEndian, seed[0], seed[1])
        val ok = frameHeader.u32be(8) == salt1 &&
            frameHeader.u32be(12) == salt2 &&
            candidate[0] == frameHeader.u32be(16) &&
            candidate[1] == frameHeader.u32be(20)
        if (ok) {
            seed = candidate
            frames += WalFrame(pageNo, page, index)
            index++
        }
        offset += 24 + pageSize
    }
    return WalResult(frames, pageSize, total, frames.size, true)
}

/** Index (in [frames]) of the newest image of every page. */
internal fun newestFrameIndex(frames: List<WalFrame>): Map<Int, Int> {
    val latest = HashMap<Int, Int>()
    for (frame in frames) latest[frame.pageNo] = frame.index
    return latest
}

/** The database as SQLite reads it: main file with the newest frame of each page written on top. */
internal fun mergedImage(mainBytes: ByteArray, frames: List<WalFrame>, pageSize: Int): ByteArray {
    if (frames.isEmpty()) return mainBytes
    val latest = newestFrameIndex(frames)
    var image = mainBytes
    for (frame in frames) {
        if (latest[frame.pageNo] != frame.index) continue
        val end = frame.pageNo * pageSize
        if (end > image.size) image = image.copyOf(end)
        System.arraycopy(frame.page, 0, image, (frame.pageNo - 1) * pageSize, frame.page.size)
    }
    return image
}

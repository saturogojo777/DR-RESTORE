package com.drrestore.app.data.import

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * Copies one stream into one file, hashing as it goes.
 *
 * Written by hand rather than `copyTo` for three reasons the tests pin down: the size cap has to stop
 * a runaway file *while* it is copied, the sha256 must cover exactly the bytes that are kept, and a
 * failure must not leave a half file behind that a later scan could mistake for a real database.
 */
class FileImporter(private val chunkSize: Int = 64 * 1024) {

    class TooLarge(val limitBytes: Long) :
        IOException("the file is larger than ${limitBytes / (1024 * 1024)} MB")

    class WriteFailed(val path: String, cause: Throwable) : IOException("could not write $path", cause)

    data class Copy(val file: File, val bytes: Long, val sha256: String)

    fun copy(open: () -> InputStream, target: File, maxBytes: Long): Copy {
        target.parentFile?.mkdirs()
        val partial = File(target.parentFile, target.name + ".part")
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            open().use { stream ->
                partial.outputStream().use { out ->
                    val buffer = ByteArray(chunkSize)
                    while (true) {
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > maxBytes) throw TooLarge(maxBytes)
                        digest.update(buffer, 0, read)
                        out.write(buffer, 0, read)
                    }
                    out.flush()
                }
            }
        } catch (throwable: Throwable) {
            partial.delete()
            throw throwable
        }
        if (!partial.renameTo(target)) {
            partial.delete()
            throw WriteFailed(target.path, IOException("rename failed"))
        }
        return Copy(file = target, bytes = total, sha256 = hex(digest.digest()))
    }

    companion object {
        /** A copy has to fit in memory next to the engine's working state. */
        const val DATABASE_MAX_BYTES: Long = 64L * 1024 * 1024
        const val SIBLING_MAX_BYTES: Long = 16L * 1024 * 1024

        private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

        /**
         * The only structural check that can be made about an arbitrary hand-over before scanning:
         * every SQLite file starts with the same 16 bytes. An encrypted backup does not, which is
         * exactly the case a user needs told apart from "this database holds no deleted rows".
         */
        fun looksLikeSqlite(header: ByteArray): Boolean =
            header.size >= SQLITE_MAGIC.size &&
                SQLITE_MAGIC.indices.all { index -> header[index] == SQLITE_MAGIC[index] }

        fun sha256Hex(bytes: ByteArray): String =
            hex(MessageDigest.getInstance("SHA-256").digest(bytes))

        private fun hex(bytes: ByteArray): String = buildString(bytes.size * 2) {
            for (byte in bytes) append("%02x".format(byte.toInt() and 0xFF))
        }
    }
}

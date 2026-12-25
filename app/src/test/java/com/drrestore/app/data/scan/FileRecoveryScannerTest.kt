package com.drrestore.app.data.scan

import com.drrestore.app.domain.model.FileEvidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The classification rules of the file pipeline, tested on a real temporary directory tree:
 * a trash name is not guessed from content, it is read from the filename MediaStore wrote.
 */
class FileRecoveryScannerTest {

    private fun tempRoot(): File = Files.createTempDirectory("drrestore-scan").toFile()

    private fun touch(root: File, relative: String, bytes: Int = 8): File {
        val file = File(root, relative)
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(bytes) { 0x41 })
        return file
    }

    private fun scan(root: File, budget: ScanBudget = ScanBudget()): com.drrestore.app.domain.model.FileScanResult =
        FileRecoveryScanner(now = { 0L }).scan(listOf(ScanRoot("primary", root.absolutePath)), budget)

    @Test
    fun `every evidence type is classified from the path alone`() {
        val root = tempRoot()
        touch(root, "DCIM/Camera/photo.jpg")
        touch(root, "DCIM/Camera/.trashed-1800783604-old.jpg")
        touch(root, "Pictures/.pending-1800783703-sending.jpg")
        touch(root, "DCIM/.thumbnails/1234567890.jpg")
        touch(root, "MIUI/Gallery/cloud/.trashBin/deleted.jpg")
        touch(root, ".statuses/status-1.jpg")
        touch(root, "DCIM/Camera/.nomedia")

        val result = scan(root)
        val byEvidence = result.files.groupBy { it.evidence }

        assertEquals(setOf(".trashed-1800783604-old.jpg"), byEvidence[FileEvidence.TRASH_NAME]?.map { it.name }?.toSet())
        assertEquals(setOf(".pending-1800783703-sending.jpg"), byEvidence[FileEvidence.PENDING_NAME]?.map { it.name }?.toSet())
        assertEquals(setOf("1234567890.jpg"), byEvidence[FileEvidence.THUMBNAIL_CACHE]?.map { it.name }?.toSet())
        assertEquals(setOf("deleted.jpg"), byEvidence[FileEvidence.OEM_TRASH_BIN]?.map { it.name }?.toSet())
        assertEquals(setOf("status-1.jpg"), byEvidence[FileEvidence.HIDDEN_FOLDER]?.map { it.name }?.toSet())

        // the live photo and the .nomedia marker are not evidence of a deletion
        assertTrue(result.files.none { it.name == "photo.jpg" })
        assertTrue(result.files.none { it.name == ".nomedia" })

        // the expiry timestamp comes from the filename, which is what MediaStore put there
        assertEquals(1800783604L, byEvidence[FileEvidence.TRASH_NAME]?.single()?.expiresAtEpochSeconds)
        assertNull(byEvidence[FileEvidence.THUMBNAIL_CACHE]?.single()?.expiresAtEpochSeconds)
    }

    @Test
    fun `android data and obb are never walked`() {
        val root = tempRoot()
        touch(root, "Android/data/com.example/files/secret.jpg")
        touch(root, "Android/obb/com.example/pack.obb")
        touch(root, "DCIM/.trashed-1800000000-a.jpg")

        val result = scan(root)
        assertEquals(1, result.files.size)
        assertTrue(result.files.none { it.path.contains("/Android/data/") || it.path.contains("/Android/obb/") })
    }

    @Test
    fun `the entry budget stops the walk and says so`() {
        val root = tempRoot()
        repeat(20) { index -> touch(root, "DCIM/.trash/file-$index.jpg") }

        val result = scan(root, ScanBudget(maxEntries = 5))
        assertTrue(result.budgetExhausted)
        assertTrue(result.files.size < 20)
        val stats = result.stats.single()
        assertTrue(stats.readable)
        assertTrue(stats.entriesSeen <= 6)
    }

    @Test
    fun `a missing root is reported as unreadable instead of empty`() {
        val missing = File(tempRoot(), "does-not-exist")
        val result = FileRecoveryScanner(now = { 0L }).scan(listOf(ScanRoot("primary", missing.absolutePath)))
        val stats = result.stats.single()
        assertFalse(stats.readable)
        assertTrue(result.files.isEmpty())
        assertEquals("root not readable with the current permissions", stats.error)
    }

    @Test
    fun `the same file reached twice is only reported once`() {
        val root = tempRoot()
        touch(root, "DCIM/.trashed-1800000000-a.jpg")
        val scanner = FileRecoveryScanner(now = { 0L })
        val result = scanner.scan(
            listOf(ScanRoot("primary", root.absolutePath), ScanRoot("primary-again", root.absolutePath)),
        )
        assertEquals(1, result.files.size)
        assertEquals(2, result.stats.size)
    }

    @Test
    fun `evidence names match the trash patterns exactly`() {
        assertTrue(FileRecoveryScanner.TRASH_PATTERN.matches(".trashed-1800783604-IMG_0001.jpg"))
        assertTrue(FileRecoveryScanner.PENDING_PATTERN.matches(".pending-1800783604-IMG_0001.jpg"))
        assertFalse(FileRecoveryScanner.TRASH_PATTERN.matches(".trash-1800783604-IMG_0001.jpg"))
        assertFalse(FileRecoveryScanner.TRASH_PATTERN.matches(".trashed-abc-IMG_0001.jpg"))
        assertEquals(1800783604L, FileRecoveryScanner.expiryOf(".trashed-1800783604-IMG_0001.jpg"))
        assertNull(FileRecoveryScanner.expiryOf("IMG_0001.jpg"))
    }
}

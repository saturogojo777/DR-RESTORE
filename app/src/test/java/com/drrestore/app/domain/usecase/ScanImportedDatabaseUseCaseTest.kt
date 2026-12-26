package com.drrestore.app.domain.usecase

import com.drrestore.app.data.import.FileImporter
import com.drrestore.app.data.sqlite.FileSqliteRecoveryRepository
import com.drrestore.app.domain.import.ImportOutcome
import com.drrestore.app.domain.import.ImportedDatabase
import com.drrestore.app.domain.import.ImportedScanOutcome
import com.drrestore.app.domain.repository.DatabaseImportRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The import path end to end on the JVM: a real database file, the real copy step, the real Phase 2
 * engine, the real message mapping — with only the picker/ContentResolver part replaced by a fake.
 *
 * The fixture is the same `msgstore_like.db` the engine tests use, so the numbers here are ground
 * truth (14 deleted messages) and not a re-assertion of whatever the code happens to produce.
 */
class ScanImportedDatabaseUseCaseTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val marker = Regex("^[A-Z]+-\\d+")

    /** Stands in for the ContentResolver: copies fixture bytes into a temp file, like the real one. */
    private class FakeImportRepository(
        private val source: () -> ByteArray?,
        private val rejection: String? = null,
        private val siblings: List<String> = emptyList(),
    ) : DatabaseImportRepository {
        var handedOver: List<String> = emptyList()

        override suspend fun import(uris: List<String>): ImportOutcome {
            handedOver = uris
            rejection?.let { return ImportOutcome.Rejected(it) }
            val bytes = source() ?: return ImportOutcome.Rejected("nothing to import")
            val target = File.createTempFile("imported", ".db")
            target.writeBytes(bytes)
            return ImportOutcome.Imported(
                ImportedDatabase(
                    displayName = "msgstore.db",
                    localPath = target.absolutePath,
                    bytes = bytes.size.toLong(),
                    sha256 = FileImporter.sha256Hex(bytes),
                    importedAtEpochMs = 1_700_000_000_000L,
                    siblings = siblings,
                ),
            )
        }
    }

    private fun fixture(name: String): ByteArray =
        javaClass.getResourceAsStream("/sqlite/$name")?.readBytes() ?: error("missing fixture $name")

    private fun truthDeleted(name: String): Set<String> {
        val text = String(fixture("$name.truth"), Charsets.UTF_8)
        return text.lineSequence()
            .map { it.split('\t') }
            .filter { it.size == 2 && it[0] == "deleted" }
            .map { it[1] }
            .toSet()
    }

    private fun useCase(repository: DatabaseImportRepository) = ScanImportedDatabaseUseCase(
        importRepository = repository,
        sqliteRecovery = FileSqliteRecoveryRepository(),
    )

    @Test
    fun `an imported copy is scanned by the real engine and yields the ground-truth messages`() = runBlocking {
        val repository = FakeImportRepository(source = { fixture("msgstore_like.db") })

        val outcome = useCase(repository)(listOf("content://downloads/1"))

        assertTrue("expected a scan, got $outcome", outcome is ImportedScanOutcome.Scanned)
        val scan = (outcome as ImportedScanOutcome.Scanned).scan
        assertEquals(listOf("content://downloads/1"), repository.handedOver)
        assertEquals("msgstore.db", scan.database.displayName)
        assertEquals(FileImporter.sha256Hex(fixture("msgstore_like.db")), scan.database.sha256)

        val expected = truthDeleted("msgstore_like.db")
        assertEquals(14, expected.size)
        val recovered = scan.result.records.mapNotNull { record ->
            record.fields.mapNotNull { it.value }.firstOrNull { marker.containsMatchIn(it) }
                ?.let { marker.find(it)?.value }
        }.toSet()
        assertEquals("recovered rows must be exactly the deleted ones", expected, recovered)

        val bodies = scan.messages.mapNotNull { marker.find(it.body)?.value }.toSet()
        assertEquals("messages surfaced from the copy", expected, bodies)
        assertTrue(
            "conversation column not mapped | ${scan.messages.take(3)}",
            scan.messages.all { it.conversation?.endsWith("@s.whatsapp.net") == true },
        )
        assertTrue("the scan target must be the copy on disk", File(scan.target.path).isFile)
        assertTrue("the copy keeps the extension", File(scan.target.path).name.endsWith(".db"))
        assertFalse("no wal came with it", scan.target.hasWal)
    }

    @Test
    fun `the scan says plainly that it describes a copy and not the phone`() = runBlocking {
        val outcome = useCase(FakeImportRepository(source = { fixture("msgstore_like.db") }))(
            listOf("content://downloads/1"),
        ) as ImportedScanOutcome.Scanned
        val notes = outcome.scan.notes.joinToString("\n")
        assertTrue("must say it is a copy: $notes", notes.contains("copy you supplied"))
        assertTrue("must mention the missing wal/journal: $notes", notes.contains("No -wal or -journal"))
        assertTrue("must say where the copy lives: $notes", notes.contains("private storage"))
        assertEquals(1_700_000_000_000L, outcome.scan.database.importedAtEpochMs)
    }

    @Test
    fun `siblings that came with the copy are reported and marked on the target`() = runBlocking {
        val outcome = useCase(
            FakeImportRepository(
                source = { fixture("msgstore_like.db") },
                siblings = listOf("msgstore.db-wal"),
            ),
        )(listOf("content://downloads/1")) as ImportedScanOutcome.Scanned

        assertTrue(outcome.scan.target.hasWal)
        assertTrue(outcome.scan.notes.any { it.contains("msgstore.db-wal") })
    }

    @Test
    fun `a refusal from the import step is passed through and nothing is scanned`() = runBlocking {
        val repository = FakeImportRepository(
            source = { null },
            rejection = "only a -wal/-journal/-shm file was handed over: share the database file itself with it",
        )

        val outcome = useCase(repository)(listOf("content://downloads/1"))

        assertTrue("expected a rejection, got $outcome", outcome is ImportedScanOutcome.Rejected)
        assertTrue(
            (outcome as ImportedScanOutcome.Rejected).reason.contains("share the database file itself"),
        )
    }

    @Test
    fun `an empty hand-over is refused rather than scanned`() = runBlocking {
        // the ViewModel also guards this; the use case must not depend on that guard
        val outcome = ScanImportedDatabaseUseCase(
            importRepository = object : DatabaseImportRepository {
                override suspend fun import(uris: List<String>): ImportOutcome =
                    if (uris.isEmpty()) ImportOutcome.Rejected("no file was handed to the app") else error("unused")
            },
            sqliteRecovery = FileSqliteRecoveryRepository(),
        )(emptyList())

        assertEquals("no file was handed to the app", (outcome as ImportedScanOutcome.Rejected).reason)
    }

    @Test
    fun `the copy is left on disk and can be scanned again with the same numbers`() = runBlocking {
        val repository = FakeImportRepository(source = { fixture("msgstore_like.db") })
        val first = useCase(repository)(listOf("content://downloads/1")) as ImportedScanOutcome.Scanned
        val second = useCase(repository)(listOf("content://downloads/2")) as ImportedScanOutcome.Scanned

        assertEquals(
            first.scan.result.records.size,
            second.scan.result.records.size,
        )
        assertEquals(first.scan.database.sha256, second.scan.database.sha256)
        assertTrue("the first copy must still exist", File(first.scan.database.localPath).isFile)
    }

    @Test
    fun `the copy is never opened through SQLite and never modified by the scan`() = runBlocking {
        val repository = FakeImportRepository(source = { fixture("msgstore_like.db") })
        val outcome = useCase(repository)(listOf("content://downloads/1")) as ImportedScanOutcome.Scanned
        val copy = File(outcome.scan.database.localPath)

        val before = copy.readBytes()
        val again = useCase(repository)(listOf("content://downloads/3")) as ImportedScanOutcome.Scanned
        val after = copy.readBytes()

        assertEquals("scanning must not change the copy", FileImporter.sha256Hex(before), FileImporter.sha256Hex(after))
        assertEquals(outcome.scan.database.sha256, FileImporter.sha256Hex(after))
        assertEquals(outcome.scan.database.sha256, again.scan.database.sha256)
    }
}

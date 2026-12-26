package com.drrestore.app

import android.database.sqlite.SQLiteDatabase
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.uiautomator.UiDevice
import com.drrestore.app.di.ServiceLocator
import com.drrestore.app.ui.export.ExportShare
import com.drrestore.app.ui.recovery.RecoveryScreen
import com.drrestore.app.ui.recovery.RecoveryUiState
import com.drrestore.app.domain.export.ExportFormat
import com.drrestore.app.domain.export.ExportResult
import com.drrestore.app.domain.export.ShareRequest
import com.drrestore.app.domain.model.ImageEvidence
import com.drrestore.app.domain.model.RecoveryReport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.concurrent.thread
import java.security.MessageDigest
import kotlin.random.Random

/**
 * Phase 3 on a real Android runtime: seed a deleted WhatsApp-shaped database and a photo renamed into
 * MediaStore's trash, then run the **production** pipeline over shared storage and check what it
 * proves.
 *
 * This is the first test in the project that runs the engine against a database written by Android's
 * own SQLite (4096-byte pages, its own allocator) rather than against a generated 1024-byte-page
 * fixture, and the first that renders the Recover screen.
 *
 * Emulator/CI usage:
 *   adb shell appops set com.drrestore.app MANAGE_EXTERNAL_STORAGE allow
 *   ./gradlew connectedDebugAndroidTest \
 *     -Pandroid.testInstrumentationRunnerArguments.class=com.drrestore.app.RecoverScanInstrumentedTest
 *
 * The measured numbers are written to files/recover-report.txt so CI can pull them with run-as, and
 * mirrored to logcat under the DRRestoreProbe tag.
 */
@RunWith(AndroidJUnit4::class)
class RecoverScanInstrumentedTest {

    private data class Seed(
        val databasePath: String,
        val deletedBodies: List<String>,
        val liveBodies: List<String>,
        val jpegSha256: String,
        val jpegBytes: Int,
        val trashPaths: List<String>,
    )

    private fun context() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun hasAllFiles(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()

    // ------------------------------------------------------------------ seeding

    private fun root(): File = Environment.getExternalStorageDirectory()

    private fun seed(): Seed {
        val pictures = File(root(), "Pictures/DRRestoreProbe").apply { mkdirs() }
        val thumbnails = File(pictures, ".thumbnails").apply { mkdirs() }
        val documents = File(root(), "Documents/DRRestoreProbe").apply { mkdirs() }

        // one real JPEG, renamed into MediaStore's 30-day bin; the same bytes also sit in a thumbnail
        // cache, which is what a phone looks like after a photo is deleted with a preview cached
        val jpeg = noiseJpeg(320, 240)
        val trashName = ".trashed-4102444800-drrestore-probe.jpg"
        val copies = listOf(
            File(pictures, trashName),
            File(thumbnails, ".trashed-4102444800-drrestore-thumb.jpg"),
        )
        for (copy in copies) copy.writeBytes(jpeg)

        val databasePath = File(documents, "probe_msgstore.db").absolutePath
        listOf("", "-wal", "-journal", "-shm").forEach { File(databasePath + it).delete() }
        val deleted = seedDatabase(File(databasePath))

        return Seed(
            databasePath = databasePath,
            deletedBodies = deleted.first,
            liveBodies = deleted.second,
            jpegSha256 = sha256(jpeg),
            jpegBytes = jpeg.size,
            trashPaths = copies.map { it.absolutePath },
        )
    }

    /** Writes a WhatsApp-shaped database with real deletions and returns (deleted, live) bodies. */
    private fun seedDatabase(file: File): Pair<List<String>, List<String>> {
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            // the point of the test is the bytes a normal delete leaves behind
            db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
            db.rawQuery("PRAGMA secure_delete=OFF", null).use { it.moveToFirst() }
            db.execSQL("CREATE TABLE chat(_id INTEGER PRIMARY KEY, jid TEXT, subject TEXT)")
            db.execSQL(
                "CREATE TABLE message(_id INTEGER PRIMARY KEY, key_remote_jid TEXT, data TEXT, " +
                    "timestamp INTEGER, from_me INTEGER)",
            )
            val chats = 20
            for (index in 1..chats) {
                db.execSQL(
                    "INSERT INTO chat(_id, jid, subject) VALUES (?,?,?)",
                    arrayOf<Any>(index, "$index@s.whatsapp.net", "Chat $index"),
                )
            }
            val messages = 200
            for (index in 1..messages) {
                db.execSQL(
                    "INSERT INTO message(_id, key_remote_jid, data, timestamp, from_me) VALUES (?,?,?,?,?)",
                    arrayOf<Any>(
                        index,
                        "${(index % chats) + 1}@s.whatsapp.net",
                        body(index),
                        1_700_000_000_000L + index * 60_000L,
                        index % 2,
                    ),
                )
            }
            for (index in 1..messages) {
                if (index % 5 == 0) db.execSQL("DELETE FROM message WHERE _id=?", arrayOf<Any>(index))
            }
        } finally {
            db.close()
        }
        val deleted = (1..200).filter { it % 5 == 0 }.map { body(it) }
        val live = (1..200).filter { it % 5 != 0 }.map { body(it) }
        Log.i(TAG, "seeded ${file.absolutePath}: ${deleted.size} deleted, ${live.size} live messages")
        return deleted to live
    }

    private fun body(index: Int) = "DRR-${index.toString().padStart(4, '0')} yaar kal milte hain"

    private fun noiseJpeg(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val random = Random(7)
        val pixels = IntArray(width * height) { random.nextInt() or 0xFF000000.toInt() }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    // ------------------------------------------------------------------ tests

    @Test
    fun seededDeletionsAreRecoveredOnDevice() = runBlocking {
        assumeTrue("needs All-files access (appops set … MANAGE_EXTERNAL_STORAGE allow)", hasAllFiles())
        val seed = seed()
        val report = ServiceLocator.runRecoveryScanUseCase(context())()
        val rendered = render(report, seed)
        File(context().filesDir, "recover-report.txt").writeText(rendered)
        rendered.lines().forEach { Log.i(TAG, it) }

        // 1. the photo: carved, deduplicated, and labelled as a carve
        val images = report.images.images
        val carved = images.filter { it.sha256 == seed.jpegSha256 }
        assertTrue(
            "the seeded photo must be carved exactly once (it exists in two files), got " +
                "${carved.size} | $rendered",
            carved.size == 1,
        )
        assertEquals(ImageEvidence.CARVED_JPEG, carved.single().evidence)
        assertTrue("carved photo must report dimensions | $rendered", (carved.single().width ?: 0) > 0)

        // 2. the database: found, read, and parsed with the page size Android chose
        val database = report.databases.recovered.firstOrNull { it.target.path == seed.databasePath }
        assertNotNull("seeded database not discovered | $rendered", database)
        val result = database!!.result
        assertTrue("page size must be plausible | $rendered", result.pageSize >= 1024)
        assertTrue("the sealed tables must be parsed | $rendered", result.tablesFound.isNotEmpty())

        // 3. messages: deleted ones back, live ones never claimed
        val messageBodies = report.databases.messages.map { it.body }.toSet()
        val claimedLive = messageBodies.filter { it in seed.liveBodies }
        assertTrue(
            "live messages must never be reported: $claimedLive | $rendered",
            claimedLive.isEmpty(),
        )
        val recoveredDeleted = seed.deletedBodies.filter { it in messageBodies }
        assertTrue(
            "nothing at all was recovered from a database with secure_delete off | $rendered",
            recoveredDeleted.isNotEmpty(),
        )
        assertTrue(
            "recovered messages must carry their conversation | $rendered",
            report.databases.messages.all { it.conversation != null },
        )
        assertFalse("a scan of seeded storage cannot be empty | $rendered", report.isEmpty)
    }

    @get:Rule
    val composeRule = createComposeRule()

    /**
     * Renders the real Recover screen with a report produced by the real pipeline on this device.
     *
     * Compose semantics are used instead of UiAutomator text search: the sections sit below the fold,
     * and `performScrollTo()` asks the screen itself to scroll to the node, which also proves the
     * content is reachable rather than clipped.
     */
    @Test
    fun recoverScreenShowsCarvedPhotosAndMessagesOnDevice() {
        assumeTrue("needs All-files access", hasAllFiles())
        val seed = seed()
        val report = runBlocking { ServiceLocator.runRecoveryScanUseCase(context())() }
        val rendered = render(report, seed)
        File(context().filesDir, "recover-ui-report.txt").writeText(rendered)
        rendered.lines().forEach { Log.i(TAG, it) }

        assertTrue("the scan must carve the seeded photo | $rendered", report.carvedImageCount >= 1)
        assertTrue("the scan must extract messages | $rendered", report.messageCount >= 1)

        val access = ServiceLocator.permissionRepository(context()).currentAccess()
        val exportRepository = ServiceLocator.recoveryExportRepository(context())
        // The screen holds no state of its own: it renders whatever state it is given and
        // reports intent through callbacks. This holder performs the same transitions the
        // ViewModel performs, so the export card is driven for real.
        var state by mutableStateOf(RecoveryUiState(access = access, report = report))
        val shared = mutableListOf<ExportResult>()
        composeRule.setContent {
            MaterialTheme {
                RecoveryScreen(
                    state = state,
                    onRefreshAccess = {},
                    onOpenAllFilesSettings = {},
                    onRunScan = {},
                    onShare = { result -> shared += result },
                    onExport = { format ->
                        if (state.exporting == null) {
                            state = state.copy(exporting = format, exportError = null)
                            thread {
                                val outcome = runCatching {
                                    runBlocking { exportRepository.export(report, format) }
                                }
                                composeRule.runOnUiThread {
                                    state = state.copy(
                                        exporting = null,
                                        lastExport = outcome.getOrNull(),
                                        exportError = outcome.exceptionOrNull()?.message,
                                    )
                                }
                            }
                        }
                    },
                )
            }
        }

        composeRule.onNodeWithText("Images (${report.carvedImageCount})")
            .performScrollTo().assertIsDisplayed()
        // the heading is "Messages (40) · WhatsApp 20 chats", so match on the prefix
        composeRule.onNodeWithText("Messages (${report.messageCount})", substring = true)
            .performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("carved JPEG", substring = true).onFirst()
            .performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText(seed.jpegSha256.take(12), substring = true).onFirst()
            .performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("DRR-", substring = true).onFirst()
            .performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("@s.whatsapp.net", substring = true).onFirst()
            .performScrollTo().assertIsDisplayed()
        // The browser opens collapsed on purpose. "DRR-" alone is not a usable signal: the raw row
        // list in the Databases section also shows bodies. A browser row is the only place that
        // renders a timestamp next to the table and source, so that is what is counted.
        composeRule.onAllNodesWithText("· message [", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("@s.whatsapp.net", substring = true).onFirst().performClick()
        composeRule.onAllNodesWithText("· message [", substring = true).onFirst()
            .performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("DRR-", substring = true).onFirst()
            .performScrollTo().assertIsDisplayed()

        // ---- export: tap the real button, then check what the user is told and what hit the disk
        composeRule.onNodeWithText("Export").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Text report").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithText("saved: ", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        // the card must say all three things the user needs: which format, how big, where
        composeRule.onAllNodesWithText("saved: Text report:", substring = true).onFirst()
            .performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText(" B \u2192 ", substring = true).onFirst()
            .performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("Download/DR-Restore/dr-restore-", substring = true).onFirst()
            .performScrollTo().assertIsDisplayed()
        // and the file really is where the card says it is
        val exported = state.lastExport ?: error("no export result in state")
        val name = exported.displayPath.substringAfterLast('/')
        assertTrue("the export must be a .txt file", name.endsWith(".txt"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cursor = context().contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
                arrayOf(name),
                null,
            ) ?: error("MediaStore query refused")
            cursor.use { assertTrue("MediaStore must list $name after the tap", it.moveToFirst()) }
        }
        // ---- share: the button must hand the very same result to the caller, and that result must
        // build an intent carrying the file the card just named
        composeRule.onNodeWithText("Share\u2026").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("the share button must fire once", 1, shared.size)
        assertEquals("the share must be for the file on screen", exported, shared.single())
        val handoff = ExportShare.intent(ShareRequest.of(shared.single()))
        assertEquals(Intent.ACTION_SEND, handoff.action)
        assertEquals("text/plain", handoff.type)
        assertEquals(Uri.parse(exported.uri), handoff.getParcelableExtra(Intent.EXTRA_STREAM))
        assertTrue(handoff.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        Log.i(
            TAG,
            "ui share: ${handoff.type} -> ${handoff.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)} " +
                "targets=${context().packageManager.queryIntentActivities(handoff, 0).size}",
        )

        Log.i(TAG, "ui export: ${exported.summary}")
        File(context().filesDir, "recover-ui-export.txt").writeText(
            buildString {
                appendLine("export card said: saved: ${exported.summary}")
                appendLine("uri: ${exported.uri}")
                appendLine("bytes: ${exported.bytes}")
                appendLine("media store listed: $name")
            },
        )
    }

    /**
     * The share sheet is only useful if it actually opens.
     *
     * `Instrumentation.startActivitySync` cannot be used here: the chooser belongs to the platform, not
     * to the app under test, and a background process is not allowed to launch it on API 34. So the app
     * is brought to the front first, the chooser is started from that activity — exactly as the Share
     * button does — and the test looks at what actually came to the foreground.
     */
    @Test
    fun theShareSheetOpensForARealExport() {
        assumeTrue("needs All-files access", hasAllFiles())
        seed()
        val report = runBlocking { ServiceLocator.runRecoveryScanUseCase(context())() }
        val result = runBlocking {
            ServiceLocator.recoveryExportRepository(context()).export(report, ExportFormat.TEXT)
        }
        val chooser = ExportShare.chooser(ShareRequest.of(result), "Share the export")

        // the platform must be able to resolve a chooser for this intent at all
        val resolver = context().packageManager.resolveActivity(chooser, 0)
        Log.i(TAG, "chooser resolver: ${resolver?.activityInfo?.packageName}/${resolver?.activityInfo?.name}")

        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        var shown: String? = null
        try {
            scenario.onActivity { activity -> activity.startActivity(chooser) }
            // the chooser is a platform activity; wait for it to replace our app in the foreground
            for (attempt in 1..25) {
                device.waitForIdle(500)
                shown = device.currentPackageName
                if (shown != null && shown != context().packageName) break
                Thread.sleep(200)
            }
            Log.i(TAG, "share sheet in front: $shown")
            assertNotNull("no foreground package after starting the chooser", shown)
            assertTrue(
                "the share sheet must be a platform surface, saw $shown",
                shown != context().packageName,
            )
            val bytes = context().contentResolver.openInputStream(Uri.parse(result.uri))
                ?.use { it.readBytes() } ?: error("the shared uri stopped resolving")
            assertEquals("the file behind the sheet must be the export", result.bytes, bytes.size)
            File(context().filesDir, "share-report.txt").writeText(
                buildString {
                    appendLine("chooser resolver: ${resolver?.activityInfo?.packageName}/${resolver?.activityInfo?.name}")
                    appendLine("share sheet in front: $shown")
                    appendLine("uri: ${result.uri}")
                    appendLine("bytes still readable: ${bytes.size}")
                },
            )
        } finally {
            device.pressBack()
            scenario.close()
        }
    }

    /**
     * The export is the only write in the whole app, so the device test proves three things: a file
     * came out for every format, it can be read back through the same URI the UI shows, and
     * MediaStore lists it with the size that was reported.
     */
    @Test
    fun exportWritesEveryFormatWhereTheUiSaysItDid() = runBlocking {
        assumeTrue("needs All-files access", hasAllFiles())
        seed()
        val report = ServiceLocator.runRecoveryScanUseCase(context())()
        val repository = ServiceLocator.recoveryExportRepository(context())

        val lines = mutableListOf<String>()
        val results = ExportFormat.values().map { format ->
            val result = repository.export(report, format)
            Log.i(TAG, "export ${format.name}: ${result.summary} uri=${result.uri}")
            lines += "${format.name}: ${result.bytes} B -> ${result.displayPath} (${result.uri})"
            result
        }
        assertTrue("every format must write bytes: $lines", results.all { it.bytes > 0 })

        // read each one back through its own URI, exactly like a share target would
        fun readBack(format: ExportFormat): String {
            val result = results.single { it.format == format }
            return context().contentResolver.openInputStream(Uri.parse(result.uri))?.use {
                String(it.readBytes(), Charsets.UTF_8)
            } ?: error("could not read back ${result.uri}")
        }
        listOf(ExportFormat.TEXT, ExportFormat.JSON, ExportFormat.CSV).forEach { format ->
            val body = readBack(format)
            lines += "${format.name} read back: ${body.toByteArray(Charsets.UTF_8).size} B, " +
                "${body.trimEnd().lines().size} lines"
        }

        // the CSV is the messages table: header, one row per message, bodies intact
        val csv = results.single { it.format == ExportFormat.CSV }
        val content = readBack(ExportFormat.CSV)
        assertTrue("csv must start with its header", content.startsWith("platform,conversation,"))
        assertTrue("csv must contain the recovered bodies", content.contains("DRR-"))
        assertTrue("csv must name the source table", content.contains(",message,"))
        assertTrue("every csv row must start on its own line", content.contains("\nWHATSAPP,"))
        lines += "csv rows: " + (Regex("(?m)^(WHATSAPP|SMS_MMS|OTHER),").findAll(content).count())

        // the text report is the human one: it has to name the file that was scanned and admit the limits
        val text = readBack(ExportFormat.TEXT)
        assertTrue("text must name the scanned database", text.contains("probe_msgstore.db"))
        assertTrue("text must have a messages section", text.contains("== MESSAGES =="))
        assertTrue("text must have a limits section", text.contains("== LIMITS =="))
        assertTrue("text must show a chat heading", text.contains("-- [WHATSAPP] 1@s.whatsapp.net"))

        // the JSON carries the same database path plus raw epoch milliseconds
        val json = readBack(ExportFormat.JSON)
        assertTrue("json must name the scanned database", json.contains("probe_msgstore.db"))
        assertTrue(
            "json must carry raw epoch ms",
            Regex("\"timestamp_ms\": 1[0-9]{12}").containsMatchIn(json),
        )
        assertTrue(json.count { it == '{' } == json.count { it == '}' })
        lines += "json braces balanced: ${json.count { it == '{' }} pairs"

        // ---- the share handoff: what another app would actually receive
        results.forEach { result ->
            val request = ShareRequest.of(result)
            val intent = ExportShare.intent(request)
            assertEquals(Intent.ACTION_SEND, intent.action)
            assertEquals(
                "the share must keep the export's own mime type",
                result.format.mimeType,
                intent.type,
            )
            assertEquals(
                "the share must carry the export uri",
                Uri.parse(result.uri),
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM),
            )
            assertTrue(
                "the receiving app must be allowed to read that uri",
                intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0,
            )
            assertEquals(1, intent.clipData?.itemCount)
            assertEquals(Uri.parse(result.uri), intent.clipData?.getItemAt(0)?.uri)
            assertTrue(intent.hasExtra(Intent.EXTRA_SUBJECT))
            val targets = context().packageManager.queryIntentActivities(intent, 0)
                .map { it.activityInfo.packageName }
            lines += "share ${result.format.name}: type=${intent.type} targets=${targets.size} $targets"
            Log.i(TAG, "share ${result.format.name}: type=${intent.type} targets=${targets.size} $targets")
        }
        val chooser = ExportShare.chooser(ShareRequest.of(csv), "Share the export")
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertTrue("a chooser must wrap the send intent", chooser.hasExtra(Intent.EXTRA_INTENT))

        // ... and MediaStore must agree about its size
        val name = csv.displayPath.substringAfterLast('/')
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cursor = context().contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE),
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
                arrayOf(name),
                null,
            ) ?: error("MediaStore query refused")
            cursor.use {
                assertTrue("MediaStore must list $name", it.moveToFirst())
                val size = it.getLong(1)
                assertEquals("MediaStore size must match the export", csv.bytes.toLong(), size)
                lines += "MediaStore reports $name = $size B"
            }
        }

        lines.forEach { Log.i(TAG, "export: $it") }
        File(context().filesDir, "export-report.txt").writeText(lines.joinToString("\n"))
    }

    // ------------------------------------------------------------------ report

    private fun render(report: RecoveryReport, seed: Seed): String = buildString {
        appendLine("DR-RESTORE Phase 3 device report")
        appendLine("device: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("all-files access: ${Environment.isExternalStorageManager()}")
        appendLine("duration: ${report.durationMs} ms")
        appendLine()
        appendLine("openable images: ${report.images.images.size} (files carved ${report.images.filesScanned}, " +
            "skipped ${report.images.filesSkipped}, bytes ${report.images.bytesScanned})")
        for (image in report.images.images.filter { it.sha256 == seed.jpegSha256 }) {
            appendLine("  seeded photo: ${image.evidence} ${image.width}x${image.height} " +
                "${image.lengthBytes} B from ${image.sourcePath}")
        }
        appendLine("seeded photo bytes: ${seed.jpegBytes}, sha256 ${seed.jpegSha256}")
        appendLine("seeded copies: ${seed.trashPaths}")
        appendLine()
        appendLine("databases read: ${report.databases.recovered.size}, skipped: ${report.databases.skipped.size}")
        val database = report.databases.recovered.firstOrNull { it.target.path == seed.databasePath }
        if (database == null) {
            appendLine("  seeded database was NOT read; skipped entries:")
            report.databases.skipped.forEach { appendLine("    ${it.path} — ${it.reason}") }
        } else {
            val result = database.result
            appendLine("  seeded database: pageSize=${result.pageSize} pages=${result.pageCount} " +
                "tables=${result.tablesFound} live=${result.liveRowCount} recovered=${result.records.size}")
            appendLine("  by source: ${result.acceptedBySource}")
            appendLine("  wal=${result.walValidFrames}/${result.walFrames} journal=${result.journalValidPages} " +
                "secureDelete=${result.secureDeleteSuspected}")
            val bodies = report.databases.messages.map { it.body }.toSet()
            val recovered = seed.deletedBodies.count { it in bodies }
            appendLine("  deleted messages recovered: $recovered/${seed.deletedBodies.size} " +
                "(${percent(recovered, seed.deletedBodies.size)})")
            val falseClaims = seed.liveBodies.count { it in bodies }
            appendLine("  live messages reported as recovered: $falseClaims/${seed.liveBodies.size}")
        }
        appendLine()
        appendLine("messages extracted: ${report.databases.messages.size}")
        report.databases.messages.take(5).forEach {
            appendLine("  ${it.conversation} | ${it.timestampMs} | ${it.body.take(40)} | ${it.source}")
        }
        appendLine()
        appendLine("notes:")
        report.notes.forEach { appendLine("  - $it") }
    }

    private fun percent(part: Int, total: Int): String =
        if (total == 0) "n/a" else String.format("%.1f%%", part * 100.0 / total)

    private companion object {
        const val TAG = "DRRestoreProbe"
    }
}

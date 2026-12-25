package com.drrestore.app

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.drrestore.app.di.ServiceLocator
import com.drrestore.app.domain.format.ProbeReportFormatter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Seeds one trashed photo of our own, then runs the real Phase 1 probe.
 *
 * Without a seed the probe can only ever answer "INCONCLUSIVE, nothing to look at".
 * The report is written to files/probe-report.txt so CI can pull it with run-as.
 *
 * Emulator/CI usage:
 *   adb shell appops set com.drrestore.app MANAGE_EXTERNAL_STORAGE allow
 *   adb shell pm grant com.drrestore.app android.permission.READ_MEDIA_IMAGES
 *   ./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.drrestore.app.SeedAndProbeTest
 */
@RunWith(AndroidJUnit4::class)
class SeedAndProbeTest {

    @Test
    fun seedTrashedPhotoThenRunProbe() = runBlocking {
        assumeTrue("trash API needs API 30+", Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val resolver = context.contentResolver

        val uri = seedPhoto(context, resolver)
        Log.i(TAG, "seeded photo: $uri")
        trashWithFallback(resolver, uri)
        Log.i(TAG, "IS_TRASHED now: ${isTrashed(resolver, uri)}")

        val report = ServiceLocator.runPhase1ProbeUseCase(context)()
        val rendered = ProbeReportFormatter.render(report)
        rendered.lines().forEach { Log.i(TAG, it) }
        File(context.filesDir, "probe-report.txt").writeText(rendered)

        assertTrue("probe must answer both questions", report.answers.size == 2)
    }

    private fun seedPhoto(context: android.content.Context, resolver: ContentResolver): Uri {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.RED)
        }
        val bytes = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out)
            out.toByteArray()
        }
        val name = "drrestore-probe-${System.currentTimeMillis()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                "${Environment.DIRECTORY_PICTURES}/DRRestoreProbe",
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("could not insert a seed photo")
        resolver.openOutputStream(uri)?.use { it.write(bytes) }
        resolver.update(
            uri,
            ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
            null,
            null,
        )
        return uri
    }

    /**
     * Owner apps can usually flip IS_TRASHED directly. If the platform refuses (or ignores it),
     * fall back to the public createTrashRequest dialog and accept it through UiAutomator.
     */
    private fun trashWithFallback(resolver: ContentResolver, uri: Uri) {
        val updated = runCatching {
            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 1) },
                null,
                null,
            )
        }
        Log.i(TAG, "direct IS_TRASHED update: rows=${updated.getOrNull()} err=${updated.exceptionOrNull()}")
        if (isTrashed(resolver, uri)) return

        val pending = runCatching { MediaStore.createTrashRequest(resolver, listOf(uri), true) }
        Log.i(TAG, "trash request: ${pending.exceptionOrNull() ?: "created"}")
        runCatching { pending.getOrNull()?.send() }
            .onFailure { Log.i(TAG, "pending send failed: ${it.message}") }

        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        for (label in listOf("Allow", "OK", "Trash", "Move to trash")) {
            val node = device.wait(Until.findObject(By.textContains(label)), 4_000)
            if (node != null) {
                node.click()
                Log.i(TAG, "clicked dialog button: $label")
                break
            }
        }
        repeat(20) {
            if (isTrashed(resolver, uri)) return
            Thread.sleep(250)
        }
        Log.i(TAG, "IS_TRASHED still false after consent attempt")
    }

    private fun isTrashed(resolver: ContentResolver, uri: Uri): Boolean = runCatching {
        resolver.query(
            uri,
            arrayOf(MediaStore.MediaColumns.IS_TRASHED),
            null,
            null,
            null,
        )?.use { cursor -> cursor.moveToFirst() && cursor.getInt(0) == 1 } ?: false
    }.getOrDefault(false)

    private companion object {
        const val TAG = "DRRestoreProbe"
    }
}

package com.drrestore.app

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

private const val TAG = "DRRestoreUi"

/**
 * Saves the current viewport to `files/<name>.png` inside the app sandbox, where the emulator job
 * can pull it with `run-as`. A screenshot that cannot be taken never fails a behaviour test — it is
 * evidence, not an assertion — so every failure is logged instead of thrown.
 */
internal fun captureScreen(rule: ComposeTestRule, name: String) {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.filesDir, "$name.png")
    runCatching {
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        file.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
    }.onSuccess {
        Log.i(TAG, "screenshot ${file.name} ${file.length()} B")
    }.onFailure { error ->
        Log.w(TAG, "screenshot $name failed: ${error.javaClass.simpleName} ${error.message}")
    }
}

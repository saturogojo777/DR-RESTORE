package com.drrestore.ownerprobe

import android.app.Activity
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.ByteArrayOutputStream

/**
 * Phase 1 Q2 fixture. Seeds a photo owned by THIS package and moves it to the system trash,
 * so a different app (com.drrestore.app) can be asked: can you see my trashed row?
 *
 * Run with:  adb shell am start -n com.drrestore.ownerprobe/.SeedActivity
 * Result:    adb logcat -s OwnerProbe:I
 */
class SeedActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Thread {
            val outcome = runCatching { seedAndTrash() }
            Log.i(TAG, "result: ${outcome.getOrNull() ?: outcome.exceptionOrNull()}")
            runOnUiThread { finish() }
        }.start()
    }

    private fun seedAndTrash(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "needs API 30+"
        val resolver = contentResolver
        val bytes = ByteArrayOutputStream().use { out ->
            Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                .apply { eraseColor(Color.GREEN) }
                .compress(Bitmap.CompressFormat.JPEG, 80, out)
            out.toByteArray()
        }
        val name = "ownerprobe-${System.currentTimeMillis()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/DRRestoreOwnerProbe")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return "insert failed"
        resolver.openOutputStream(uri)?.use { it.write(bytes) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)

        val trashed = runCatching {
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 1) }, null, null)
        }
        Log.i(TAG, "inserted $uri, trashed rows=${trashed.getOrNull()} err=${trashed.exceptionOrNull()}")
        return "seeded+trashed $name ($uri)"
    }

    private companion object {
        const val TAG = "OwnerProbe"
    }
}

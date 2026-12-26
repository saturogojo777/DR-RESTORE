package com.drrestore.app.data.import

import android.content.Intent
import android.net.Uri

/**
 * Reads the files out of a hand-over intent.
 *
 * This is the whole of the app's share-in parsing, kept out of the activity so it can be exercised
 * directly: `ACTION_SEND` (one file), `ACTION_SEND_MULTIPLE` (the database plus its `-wal`), and
 * `ACTION_VIEW` (a `.db` opened from a file manager). Anything else is ignored, because guessing at
 * an intent we did not ask for is how an app ends up importing the wrong file.
 */
object ShareHandover {

    @Suppress("DEPRECATION")
    fun uris(intent: Intent?): List<String> {
        if (intent == null) return emptyList()
        val files: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE ->
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            else -> emptyList()
        }
        return files.mapNotNull { uri -> uri.toString().takeIf { it.isNotBlank() } }
    }

    /** True when this intent is one the app advertises a filter for. */
    fun isHandover(intent: Intent?): Boolean =
        intent != null && uris(intent).isNotEmpty() &&
            intent.action in setOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE, Intent.ACTION_VIEW)
}

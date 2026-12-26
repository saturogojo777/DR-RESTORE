package com.drrestore.app.ui.export

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import com.drrestore.app.domain.export.ShareRequest

/**
 * The one place an export becomes an `Intent`.
 *
 * Two details are deliberate: `EXTRA_STREAM` plus `clipData` both carry the URI, because the read grant
 * that `FLAG_GRANT_READ_URI_PERMISSION` gives the receiving app is applied to the clip data on older
 * releases; and the MIME type is the export's own type, so a CSV opens in a spreadsheet app instead of
 * a notepad.
 */
object ExportShare {

    fun intent(request: ShareRequest): Intent {
        val uri = Uri.parse(request.uri)
        return Intent(Intent.ACTION_SEND).apply {
            type = request.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, request.subject)
            putExtra(Intent.EXTRA_TEXT, request.text)
            clipData = ClipData.newRawUri(request.subject, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** Chooser wrapper, so the user sees the file's name and nothing is sent by accident. */
    fun chooser(request: ShareRequest, title: String): Intent =
        Intent.createChooser(intent(request), title)
}

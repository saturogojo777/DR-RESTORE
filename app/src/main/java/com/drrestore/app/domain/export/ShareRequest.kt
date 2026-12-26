package com.drrestore.app.domain.export

/**
 * Everything a share sheet needs, as plain data.
 *
 * The Android half of sharing ([com.drrestore.app.ui.export.ExportShare]) is three lines of `Intent`
 * building; the part worth testing is *what* gets shared — the format's real MIME type so the
 * receiving app knows what it is being handed, and a subject/body that describe the export without
 * pasting recovered personal data into the intent that every candidate app can read.
 */
data class ShareRequest(
    val uri: String,
    val mimeType: String,
    val subject: String,
    val text: String,
) {
    companion object {
        fun of(result: ExportResult): ShareRequest = ShareRequest(
            uri = result.uri,
            mimeType = result.format.mimeType,
            subject = "DR-RESTORE ${result.format.label}",
            text = buildString {
                append("DR-RESTORE ${result.format.label}, ${result.bytes} B.\n")
                append("Saved as ${result.displayPath}.\n")
                append(
                    "This file is an unencrypted export of recovered personal data. " +
                        "Handle it like the phone it came from.",
                )
            },
        )
    }
}

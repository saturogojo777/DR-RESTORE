package com.drrestore.app.ui.recovery

import com.drrestore.app.domain.messages.MessagePlatform
import com.drrestore.app.domain.model.FileEvidence
import com.drrestore.app.domain.model.ImageEvidence
import com.drrestore.app.domain.model.RecoverySource

/**
 * The one place where enum constants become human text.
 *
 * Every label names the *structure the byte came out of* rather than saying "recovered", so a
 * thumbnail-cache hit and a journal page image never read as the same kind of evidence.
 */
internal fun FileEvidence.label(): String = when (this) {
    FileEvidence.TRASH_NAME -> "MediaStore trash name (.trashed-*)"
    FileEvidence.PENDING_NAME -> "MediaStore pending name (.pending-*)"
    FileEvidence.THUMBNAIL_CACHE -> "thumbnail cache"
    FileEvidence.HIDDEN_FOLDER -> "hidden folder"
    FileEvidence.OEM_TRASH_BIN -> "OEM trash bin"
}

internal fun ImageEvidence.label(): String = when (this) {
    ImageEvidence.CARVED_JPEG -> "carved JPEG"
    ImageEvidence.CARVED_PNG -> "carved PNG"
    ImageEvidence.EXIF_THUMBNAIL -> "EXIF thumbnail (photo itself gone)"
}

internal fun RecoverySource.label(): String = when (this) {
    RecoverySource.FREE_BLOCK -> "freeblock"
    RecoverySource.PAGE_SLACK -> "page slack"
    RecoverySource.PAGE_CARVE -> "page carve"
    RecoverySource.FILE_CARVE -> "file carve"
    RecoverySource.FREELIST_PAGE -> "freelist page"
    RecoverySource.WAL_FRAME -> "WAL frame"
    RecoverySource.JOURNAL_PAGE -> "journal page"
}

internal fun MessagePlatform.label(): String = when (this) {
    MessagePlatform.WHATSAPP -> "WhatsApp"
    MessagePlatform.SMS_MMS -> "SMS / MMS"
    MessagePlatform.OTHER -> "Other message tables"
}

/** "3 messages" / "1 message". */
internal fun messageCount(count: Int): String = if (count == 1) "1 message" else "$count messages"

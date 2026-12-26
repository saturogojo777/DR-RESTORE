package com.drrestore.app.ui.format

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Timestamp rendering for recovered messages.
 *
 * Recovered timestamps are evidence, not trusted data: a carved row can carry a value that decodes
 * as an integer but is centuries outside any possible message. Such a value is *shown as unusable*
 * instead of being formatted into a plausible-looking date, because a wrong date is worse than none.
 */
object MessageTime {

    /** Anything outside 2001-09-09 … 2286-11-20 cannot be a chat message on a phone. */
    private const val MIN_PLAUSIBLE_MS = 1_000_000_000_000L
    private const val MAX_PLAUSIBLE_MS = 9_999_999_999_999L

    private val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)

    fun isPlausible(epochMs: Long?): Boolean =
        epochMs != null && epochMs in MIN_PLAUSIBLE_MS..MAX_PLAUSIBLE_MS

    fun format(epochMs: Long?, zone: ZoneId = ZoneId.systemDefault()): String = when {
        epochMs == null -> "no timestamp"
        !isPlausible(epochMs) -> "unusable timestamp ($epochMs)"
        else -> Instant.ofEpochMilli(epochMs).atZone(zone).format(formatter)
    }

    /** Short form for thread headers: the day only. */
    fun formatDay(epochMs: Long?, zone: ZoneId = ZoneId.systemDefault()): String = when {
        epochMs == null -> "undated"
        !isPlausible(epochMs) -> "unusable date"
        else -> Instant.ofEpochMilli(epochMs).atZone(zone).format(DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US))
    }
}

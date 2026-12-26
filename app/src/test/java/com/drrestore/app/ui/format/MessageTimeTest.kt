package com.drrestore.app.ui.format

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/**
 * A recovered timestamp is decoded evidence, not trusted data. These tests pin the two behaviours that
 * keep the UI honest: a plausible value is rendered in the user's zone, and an impossible one is
 * labelled as unusable instead of being turned into a date that would look like a real message.
 */
class MessageTimeTest {

    private val utc = ZoneId.of("UTC")

    @Test
    fun `a plausible timestamp is formatted in the given zone`() {
        assertEquals("2023-11-14 22:13", MessageTime.format(1_700_000_000_000L, utc))
        assertEquals("2023-11-15 03:13", MessageTime.format(1_700_000_000_000L, ZoneId.of("Asia/Karachi")))
    }

    @Test
    fun `the day form is used for thread headers`() {
        assertEquals("2023-11-14", MessageTime.formatDay(1_700_000_000_000L, utc))
    }

    @Test
    fun `a missing timestamp is named, not invented`() {
        assertEquals("no timestamp", MessageTime.format(null, utc))
        assertEquals("undated", MessageTime.formatDay(null, utc))
    }

    @Test
    fun `impossible timestamps are shown as unusable`() {
        assertEquals("unusable timestamp (0)", MessageTime.format(0L, utc))
        assertEquals("unusable timestamp (${Long.MAX_VALUE})", MessageTime.format(Long.MAX_VALUE, utc))
        assertEquals("unusable timestamp (-1)", MessageTime.format(-1L, utc))
        assertEquals("unusable date", MessageTime.formatDay(5L, utc))
    }

    @Test
    fun `plausibility bounds match the documented range`() {
        assertFalse(MessageTime.isPlausible(null))
        assertFalse(MessageTime.isPlausible(999_999_999_999L))
        assertTrue(MessageTime.isPlausible(1_000_000_000_000L))
        assertTrue(MessageTime.isPlausible(1_700_000_000_000L))
        assertTrue(MessageTime.isPlausible(9_999_999_999_999L))
        assertFalse(MessageTime.isPlausible(10_000_000_000_000L))
    }
}

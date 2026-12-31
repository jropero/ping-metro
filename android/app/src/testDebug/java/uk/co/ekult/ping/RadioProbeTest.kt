package uk.co.ekult.ping

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioProbeTest {
    @Test
    fun `at night every other hour, by day always`() {
        assertEquals(listOf(1, 3, 5), (0..23).filterNot(::scansAt))
    }

    @Test
    fun `a file goes before its first line is older than 7 days`() {
        val hour = 500_000L
        val expires = hour * 3600 + KEEP_SECS
        assertFalse(isExpired("$hour.jsonl", expires - 1))
        assertTrue(isExpired("$hour.jsonl", expires))
        assertTrue(isExpired("other", expires))
    }
}

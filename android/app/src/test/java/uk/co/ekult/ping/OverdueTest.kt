package uk.co.ekult.ping

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverdueTest {
    private val minute = 60_000L

    @Test
    fun `nothing asked for yet in this process`() = assertTrue(isOverdue(null, 0))

    @Test
    fun `a little late is not lost`() = assertFalse(isOverdue(10 * minute, 17 * minute))

    @Test
    fun `a lost alarm`() = assertTrue(isOverdue(10 * minute, 18 * minute))
}

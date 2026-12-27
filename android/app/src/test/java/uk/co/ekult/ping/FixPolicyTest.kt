package uk.co.ekult.ping

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FixPolicyTest {
    private val policy = FixPolicy()
    private val good = Fix(Point(40.0, -3.7), 12f)

    /** Minutes at which it looks, with a report every 5 minutes until [until]. */
    private fun looks(until: Int, movedAt: Set<Int> = emptySet(), found: Fix? = good): List<Int> =
        (0..until step 5).filter { minute ->
            policy.shouldLook(minute in movedAt, minute * 60L)
                .also { if (it) policy.looked(found, minute * 60L) }
        }

    @Test
    fun `lying still, once an hour`() {
        assertEquals(listOf(0, 60, 120), looks(until = 150))
        assertEquals(good, policy.fix)
    }

    @Test
    fun `moving, every time and once more after stopping`() =
        assertEquals(listOf(0, 20, 25, 30, 90), looks(until = 100, movedAt = setOf(20, 25)))

    @Test
    fun `no position or a vague one is tried again sooner`() {
        assertEquals(listOf(0, 15, 30, 45), looks(until = 45, found = null))
        assertNull(policy.fix)
    }

    @Test
    fun `a vague position is tried again sooner`() =
        assertEquals(listOf(0, 15, 30), looks(until = 40, found = good.copy(accuracy = 300f)))

    private fun seen(steps: Long? = 100, moved: Boolean = false, travelled: Boolean = false) =
        Seen(steps, moved, travelled, Use(0, 0))

    @Test
    fun `only a tilt is no reason to look`() =
        assertFalse(seen(moved = true).mayBeElsewhere(lastSteps = 100, noticesMovement = true))

    @Test
    fun `steps, travelling or no motion sensor are`() {
        assertTrue(seen(steps = 101).mayBeElsewhere(lastSteps = 100, noticesMovement = true))
        assertTrue(seen(moved = true, travelled = true).mayBeElsewhere(lastSteps = 100, noticesMovement = true))
        assertTrue(seen().mayBeElsewhere(lastSteps = 100, noticesMovement = false))
    }
}

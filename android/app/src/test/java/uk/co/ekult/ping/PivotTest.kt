package uk.co.ekult.ping

import org.junit.Assert.assertEquals
import org.junit.Test

class PivotTest {
    @Test
    fun `a released drag`() {
        fun target(dragged: Float, velocity: Float) = releaseTarget(dragged, width = 400f, velocity, flick = 400f)
        assertEquals(1, target(-70f, 0f))
        assertEquals(-1, target(70f, 0f))
        assertEquals(0, target(50f, 100f))
        assertEquals("a flick needs no distance", 1, target(-10f, -500f))
        assertEquals("thrown back at the end", -1, target(-70f, 500f))
    }

    @Test
    fun `the shorter way round`() {
        assertEquals(listOf(0, 1, -1), (0..2).map { stepsTo(0, it, 3) })
        assertEquals(1, stepsTo(2, 0, 3))
        assertEquals(-1, stepsTo(1, 0, 3))
    }
}

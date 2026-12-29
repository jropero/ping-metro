package uk.co.ekult.ping

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MotionMeterTest {
    private val meter = MotionMeter()
    private var now = 0L

    /** Readings every 20 ms for [secs], going up and down by [shake] around 1 g. */
    private fun feel(secs: Int, shake: Double) = repeat(secs * 50) {
        now += 20
        meter.add(now, ((1 + if (it % 2 == 0) shake else -shake) * GRAVITY).toFloat())
    }

    private fun hit(g: Double) {
        now += 20
        meter.add(now, (g * GRAVITY).toFloat())
    }

    @Test
    fun `average, peak and time`() {
        feel(2, 0.0)
        meter.take()
        feel(10, 0.4)
        assertEquals(Motion(10, 400, 1400, 0), meter.take())
    }

    @Test
    fun `bounces are one jolt and the hardest counts`() {
        feel(5, 0.0)
        hit(3.5)
        hit(6.0)
        feel(5, 0.0)
        hit(3.1)
        val motion = meter.take()!!
        assertEquals(6000, motion.peak)
        assertEquals(2, motion.jolts)
    }

    @Test
    fun `time with the sensor off does not count`() {
        feel(3, 0.2)
        now += 600_000
        feel(3, 0.2)
        assertEquals(5L, meter.take()?.secs)
    }

    @Test
    fun `starts again after each report, and says nothing without readings`() {
        assertNull(meter.take())
        feel(5, 0.2)
        hit(4.0)
        meter.take()
        assertNull(meter.take())
        feel(5, 0.1)
        assertEquals(Motion(5, 100, 1100, 0), meter.take())
    }

    @Test
    fun `a peak just before a report is not lost`() {
        hit(4.0)
        assertNull(meter.take())
        feel(2, 0.0)
        assertEquals(4000, meter.take()?.peak)
    }
}

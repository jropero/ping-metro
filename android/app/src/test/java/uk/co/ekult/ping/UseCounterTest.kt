package uk.co.ekult.ping

import org.junit.Assert.assertEquals
import org.junit.Test

class UseCounterTest {
    private val counter = UseCounter()

    @Test
    fun `counts unlocks and time in use, then starts again`() {
        counter.unlocked(1_000)
        counter.screenOff(31_000)
        counter.unlocked(60_000)
        counter.screenOff(60_200)
        assertEquals(Use(2, 31), counter.take(100_000))
        assertEquals(Use(0, 0), counter.take(200_000))
    }

    @Test
    fun `a long use is split between reports`() {
        counter.unlocked(0)
        assertEquals(Use(1, 300), counter.take(300_000))
        counter.screenOff(310_000)
        assertEquals(Use(0, 10), counter.take(600_000))
    }

    @Test
    fun `the lock screen lighting up is not use`() {
        counter.screenOff(5_000)
        assertEquals(Use(0, 0), counter.take(10_000))
    }

    @Test
    fun `already in use when the app starts`() {
        counter.alreadyInUse(0)
        assertEquals(Use(0, 5), counter.take(5_000))
    }
}

package uk.co.ekult.ping

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class KnockDetectorTest {
    private val detector = KnockDetector()
    private var now = 0L
    private val found = mutableListOf<Pair<Long, Int>>()

    /** Readings every 20 ms for [secs], going up and down by [shake] around [level], both in g. */
    private fun feel(secs: Double, level: Double = 1.0, shake: Double = 0.01) {
        repeat((secs * 50).toInt()) {
            now += 20
            val g = level + if (it % 2 == 0) shake else -shake
            detector.add(now, 0f, 0f, (g * GRAVITY).toFloat())?.let { mg -> found += now to mg }
        }
    }

    @Test
    fun `a knock and then stillness`() {
        feel(10.0, shake = 0.4)
        val before = now
        feel(0.04, level = 4.1, shake = 0.0)
        feel(3.0, shake = 0.4)
        feel(30.0)
        assertEquals(listOf(4100), found.map { it.second })
        assertEquals(24.0, (found.single().first - before) / 1000.0, 2.0)
        assertFalse(detector.pending)
    }

    @Test
    fun `walking on after a knock is nothing`() {
        feel(0.04, level = 4.0, shake = 0.0)
        feel(100.0, shake = 0.4)
        feel(60.0)
        assertEquals(emptyList<Any>(), found)
        assertFalse(detector.pending)
    }

    @Test
    fun `putting it down softly is nothing`() {
        feel(10.0, shake = 0.8)
        feel(60.0)
        assertEquals(emptyList<Any>(), found)
    }

    @Test
    fun `bounces are one knock, with the hardest peak`() {
        feel(0.02, level = 5.0, shake = 0.0)
        feel(0.5)
        feel(0.02, level = 3.2, shake = 0.0)
        feel(60.0)
        assertEquals(listOf(5000), found.map { it.second })
    }
}

package uk.co.ekult.ping

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DayTest {
    private val home = Point(40.0, -3.7)
    private val shop = Point(40.01, -3.7) // 1.1 km north
    private fun at(minute: Int) = 1_800_000_000L + minute * 60
    private fun report(minute: Int, place: Point?, accuracy: Double = 15.0, steps: Long? = null) =
        StoredReport(at(minute), place?.lat, place?.lon, accuracy.takeIf { place != null }, steps = steps)

    private fun stops(day: Day) = day.moments.filterIsInstance<Moment.Stop>().map { it.from to it.to }

    @Test
    fun `distance`() = assertEquals(1112.0, metres(home, shop), 1.0)

    @Test
    fun `two stops and the way between them`() {
        val way = Point(40.005, -3.7)
        val day = dayOf(
            listOf(0, 5, 10, 15).map { report(it, home) } + report(20, way) +
                listOf(25, 30, 35).map { report(it, shop) },
        )
        assertEquals(listOf(at(0) to at(15), at(25) to at(35)), stops(day))
        assertEquals(8, day.route.size)
    }

    @Test
    fun `a stray fix does not split a stop and a vague one is ignored`() {
        val day = dayOf(
            listOf(
                report(0, home), report(5, home), report(10, shop), report(15, home),
                report(20, shop, accuracy = 900.0), report(25, home),
            ),
        )
        assertEquals(listOf(at(0) to at(25)), stops(day))
        assertEquals(5, day.route.size)
    }

    @Test
    fun `passing by is not a stop`() =
        assertTrue(stops(dayOf(listOf(report(0, home), report(5, home), report(10, shop)))).isEmpty())

    @Test
    fun `silence is a gap but a missing position is not`() {
        val day = dayOf(listOf(report(0, home), report(5, null), report(25, null), report(46, home)))
        assertEquals(listOf(at(25) to at(46)), day.moments.filterIsInstance<Moment.Gap>().map { it.from to it.to })
    }

    @Test
    fun `steps survive a reboot and unknown is not zero`() {
        val counts = listOf(1000L, 1200L, null, 1250L, 30L, 80L)
        assertEquals(330L, dayOf(counts.mapIndexed { i, n -> report(i * 5, home, steps = n) }).steps)
        assertNull(dayOf(listOf(report(0, home))).steps)
        assertEquals(Day(emptyList(), emptyList(), null), dayOf(emptyList()))
    }

    @Test
    fun `reads a day from the server`() {
        val text = """{"now":2,"reports":[{"id":"r1","at":1,"received_at":2,"lat":40.4,"lon":-3.7,"accuracy":13.5,"battery":68,"charging":false,"steps":null}]}"""
        assertEquals(
            listOf(StoredReport(1, 40.4, -3.7, 13.5, 68, false)), parseHistory(text),
        )
    }
}

package uk.co.ekult.ping

import java.time.LocalDateTime
import java.time.ZoneId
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

    private val madrid = ZoneId.of("Europe/Madrid")
    private fun dayIn(reports: List<StoredReport>) = dayOf(reports, madrid)
    private fun time(hour: Int, minute: Int) =
        LocalDateTime.of(2027, 1, 15, hour, minute).atZone(madrid).toEpochSecond()

    private fun stops(day: Day) = day.moments.filterIsInstance<Moment.Stop>().map { it.from to it.to }

    @Test
    fun `distance`() = assertEquals(1112.0, metres(home, shop), 1.0)

    @Test
    fun `two stops and the way between them`() {
        val way = Point(40.005, -3.7)
        val day = dayIn(
            listOf(0, 5, 10, 15).map { report(it, home) } + report(20, way) +
                listOf(25, 30, 35).map { report(it, shop) },
        )
        assertEquals(listOf(at(0) to at(15), at(25) to at(35)), stops(day))
        assertEquals(8, day.route.size)
    }

    @Test
    fun `a stray fix does not split a stop and a vague one is ignored`() {
        val day = dayIn(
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
        assertTrue(stops(dayIn(listOf(report(0, home), report(5, home), report(10, shop)))).isEmpty())

    @Test
    fun `silence is a gap but a missing position is not`() {
        val day = dayIn(listOf(report(0, home), report(5, null), report(25, null), report(46, home)))
        assertEquals(listOf(at(25) to at(46)), day.moments.filterIsInstance<Moment.Gap>().map { it.from to it.to })
    }

    @Test
    fun `steps survive a reboot and unknown is not zero`() {
        val counts = listOf(1000L, 1200L, null, 1250L, 30L, 80L)
        assertEquals(330L, dayIn(counts.mapIndexed { i, n -> report(i * 5, home, steps = n) }).steps)
        assertNull(dayIn(listOf(report(0, home))).steps)
        assertEquals(Day(emptyList(), emptyList(), null, null), dayIn(emptyList()))
    }

    @Test
    fun `reads a day from the server`() {
        val text = """{"now":2,"reports":[{"id":"r1","at":1,"received_at":2,"lat":40.4,"lon":-3.7,"accuracy":13.5,"battery":68,"charging":false,"steps":null}]}"""
        assertEquals(
            listOf(StoredReport(1, 40.4, -3.7, 13.5, 68, false)), parseHistory(text),
        )
    }

    @Test
    fun `movement of the day counts each report for its time`() {
        fun moving(minute: Int, secs: Long, avg: Int, peak: Int, jolts: Int) = report(minute, home)
            .copy(motionSecs = secs, motionAvg = avg, motionPeak = peak, jolts = jolts)
        val day = dayIn(listOf(moving(0, 300, 100, 2500, 0), report(5, home), moving(10, 100, 500, 4200, 3)))
        assertEquals(Motion(400, 200, 4200, 3), day.motion)
        assertNull(dayIn(listOf(report(0, home))).motion)
    }

    @Test
    fun `the hardest shake of each hour`() {
        fun moving(minute: Int, peak: Int) =
            StoredReport(time(9, minute), motionSecs = 60, motionAvg = 100, motionPeak = peak, jolts = 0)
        val day = dayIn(listOf(moving(10, 1800), moving(15, 4200), moving(20, 1500), quiet(10, 0)))
        assertEquals(listOf(null, 4200, 0, null), day.peakHours.subList(8, 12))
    }

    private fun quiet(hour: Int, minute: Int, steps: Long = 100, plugged: Boolean = false) = StoredReport(
        time(hour, minute), steps = steps, plugged = plugged, moved = false, unlocks = 0, screenSecs = 0,
    )

    @Test
    fun `awake in bed is not up, and the night does not count`() {
        val activity = dayIn(
            listOf(
                quiet(3, 0), quiet(3, 5, steps = 160).copy(unlocks = 1),
                quiet(7, 50, steps = 160).copy(unlocks = 2, screenSecs = 200),
                quiet(8, 10, steps = 170), quiet(8, 15, steps = 200),
                quiet(22, 40, steps = 200).copy(screenSecs = 60), quiet(23, 0, steps = 200),
            ),
        ).activity!!
        assertEquals(time(7, 50), activity.firstUse)
        assertEquals(time(8, 15), activity.up)
        assertEquals(time(22, 40), activity.lastUse)
        assertEquals(Hour(2, 1), activity.hours[3])
        assertEquals(Hour(2, 2), activity.hours[8])
        assertEquals(Hour(1, 0), activity.hours[23])
        assertEquals(Hour(0, 0), activity.hours[12])
    }

    @Test
    fun `putting it on the charger means up, already being on it does not`() {
        val plugged = quiet(9, 0, plugged = true)
        assertEquals(time(9, 0), dayIn(listOf(quiet(8, 55), plugged)).activity?.up)
        assertNull(dayIn(listOf(plugged, quiet(9, 5, plugged = true))).activity?.up)
    }

    @Test
    fun `an unused phone has no times and an old report says nothing`() {
        val activity = dayIn(listOf(quiet(9, 0), quiet(9, 5)))
            .activity!!
        assertEquals(listOf(null, null, null), listOf(activity.firstUse, activity.up, activity.lastUse))
        assertNull(dayIn(listOf(report(0, home, steps = 5))).activity)
    }
}

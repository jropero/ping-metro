package uk.co.ekult.ping

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BaselineTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private fun report(n: Int, avg: Int, peak: Int, jolts: Int = 0) = StoredReport(
        at = 1_800_000_000L + n * 86_400L / 20, motionSecs = 60, motionAvg = avg, motionPeak = peak, jolts = jolts,
    )

    @Test
    fun `usual, high and highest`() {
        // 100 reports, 20 a day.
        val reports = (1..100).map { report(it - 1, avg = it, peak = 1000 + it * 10, jolts = if (it > 98) 1 else 0) }
        val baseline = baselineOf(reports.shuffled() + StoredReport(at = 1_700_000_000L), zone)!!
        assertEquals(50, baseline.usualAverage)
        assertEquals(95, baseline.highAverage)
        assertEquals(listOf(1500, 1950, 2000), listOf(baseline.usualPeak, baseline.highPeak, baseline.maxPeak))
        assertEquals(6000L, baseline.secs)
        assertEquals(2, baseline.jolts)
    }

    @Test
    fun `days are those with something measured`() {
        assertEquals(2, baselineOf(listOf(report(0, 1, 1), report(1, 1, 1), report(40, 1, 1)), zone)?.days)
        assertNull(baselineOf(listOf(StoredReport(at = 1_800_000_000L)), zone))
    }
}

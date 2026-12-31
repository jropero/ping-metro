package uk.co.ekult.ping

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioReportTest {
    private val utc = ZoneId.of("UTC")
    private val midnight = 1_800_057_600L // 2027-01-16 00:00 UTC, a Saturday
    private val week by lazy { report(RadioExample(midnight, utc).lines()) }

    private fun report(lines: Sequence<String>) = radioReport(lines.mapNotNull(RadioLine::of), utc)

    private fun line(t: Long, uAh: Int, scan: Boolean, plugged: Boolean = false, aps: String = "") =
        """{"t":$t,"battery":{"at":${t * 1000},"uAh":$uAh,"plugged":$plugged,"screen":false}""" +
            (if (scan) ""","wifi":{"aps":[$aps]},"ble":{"adverts":[]}}""" else "}")

    @Test
    fun `finds the five places of the invented week, by name`() {
        assertEquals(
            setOf("Casa Ejemplo", "Oficina Ejemplo", "Gimnasio Demo", "Familia Demo", "Centro Comercial"),
            week.places.map { it.name }.toSet(),
        )
        assertEquals("Casa Ejemplo", week.places.first().name)
    }

    @Test
    fun `what goes along is told from what stays in a place`() {
        assertEquals(setOf("Mi reloj", "Mis auriculares"), week.companions.map { it.name }.toSet())
        val home = week.usualIn(week.places.first(), wifi = false).map { it.first.name }
        assertTrue("Tele del salón" in home)
        assertFalse("Mi reloj" in home)
    }

    @Test
    fun `the usual times of the office, without the lunch break`() {
        val (from, to) = week.usualTimes(week.places.first { it.name == "Oficina Ejemplo" })!!
        assertEquals(8 * 60 + 36.0, from.toDouble(), 10.0)
        assertEquals(17 * 60 + 30.0, to.toDouble(), 10.0)
    }

    @Test
    fun `an hour without scans at night does not break the stay`() {
        val night = week.stays.filter { it.from <= midnight - 86_400 && it.to >= midnight - 86_400 + 7 * 3600 }
        assertEquals(listOf("Casa Ejemplo"), night.map { it.place?.name })
    }

    @Test
    fun `counts the GPS searches the Wi-Fi would have saved, never on the way`() {
        assertTrue(week.gps.same in 1 until week.gps.searches)
        assertEquals(0, week.gps.wrong)
    }

    @Test
    fun `compares the battery with and without scans, only unplugged`() {
        val report = report(
            sequenceOf(
                line(midnight, 1_000_000, true), line(midnight + 360, 998_000, true),
                line(midnight + 720, 996_000, false), line(midnight + 1080, 995_000, false),
                line(midnight + 1440, 900_000, true, plugged = true), line(midnight + 1800, 800_000, true),
                """{"t":17""", // half written
            ),
        )
        assertEquals(20.0, report.withScans.perHour!!, 0.01)
        assertEquals(10.0, report.without.perHour!!, 0.01)
        assertNull(report(emptySequence()).withScans.perHour)
        assertEquals(emptyList<Finding>(), findings(report(emptySequence())))
    }

    @Test
    fun `the disguise leaves no name or address, and changes nothing else`() {
        val real = RadioExample(midnight, utc).lines().mapNotNull(RadioLine::of).toList()
        val disguise = Disguise()
        val hidden = real.map(disguise::of)
        val secrets = real.flatMap { line ->
            line.wifi?.aps.orEmpty().flatMap { listOf(it.ssid, it.bssid) } + line.address + line.name +
                line.ble?.adverts.orEmpty().flatMap { listOf(it.address, it.name, it.raw.takeIf { raw -> raw.length > 8 }) }
        }.filterNot { it.isNullOrEmpty() }.toSet()
        val left = hidden.flatMap { line ->
            line.wifi?.aps.orEmpty().flatMap { listOf(it.ssid, it.bssid) } + line.address + line.name + line.wifi?.joined?.ssid +
                line.ble?.adverts.orEmpty().flatMap { listOf(it.address, it.name, it.raw) }
        }.toSet()
        assertEquals(emptySet<String?>(), left intersect secrets)
        val report = radioReport(hidden.asSequence(), utc)
        assertEquals(week.places.map { it.scans }, report.places.map { it.scans })
        assertEquals(week.things.size, report.things.size)
        assertEquals(week.companions.map { it.scans }, report.companions.map { it.scans })
        assertTrue(report.places.all { it.name.startsWith("Red ") })
    }

    @Test
    fun `reads the maker from the raw advert`() {
        assertEquals("Apple", makerOf("02011a0aff4c001005"))
        assertNull(makerOf("03ff3412"))
        assertNull(makerOf("0201060000"))
        assertNull(makerOf("05ff"))
    }
}

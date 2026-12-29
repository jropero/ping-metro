package uk.co.ekult.ping

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LatestTest {
    @Test
    fun `reads the server's answer`() {
        val latest = Latest.parse(
            """{"now":1800000100,"latest":[
              {"device":"a13",
               "report":{"id":"r2","at":1800000090,"received_at":1800000091,"lat":null,"lon":null,"accuracy":null,"battery":67,"charging":null,"steps":null},
               "position":{"id":"r1","at":1800000000,"received_at":1800000001,"lat":40,"lon":-3.7,"accuracy":13,"battery":68,"charging":false,"steps":1200}},
              {"device":"test",
               "report":{"id":"r3","at":1800000050,"received_at":1800000050,"lat":null,"lon":null,"accuracy":null,"battery":50,"charging":null,"steps":null},
               "position":null}]}""",
        )
        assertEquals(1_800_000_100L, latest.now)
        assertEquals(listOf("a13", "test"), latest.latest.map { it.device })
        assertEquals(StoredReport(at = 1_800_000_090, battery = 67), latest.latest[0].report)
        assertEquals(40.0, latest.latest[0].position?.lat)
        assertNull(latest.latest[1].position)
        assertEquals(emptyList<DeviceLatest>(), Latest.parse("""{"now":1,"latest":[]}""").latest)
    }

    @Test
    fun `how long ago`() {
        val expected = mapOf(
            -5L to "ahora mismo", 59L to "ahora mismo", 60L to "hace 1 min", 3599L to "hace 59 min",
            3600L to "hace 1 h", 7500L to "hace 2 h 5 min", 86_400L to "hace 1 día", 200_000L to "hace 2 días",
        )
        expected.forEach { (seconds, text) -> assertEquals(text, agoText(seconds)) }
    }

    @Test
    fun `charger and map link`() {
        // Full, so no longer charging, but still on the charger.
        assertEquals(true, StoredReport(at = 1, charging = false, plugged = true).onCharger)
        assertEquals(true, StoredReport(at = 1, charging = true).onCharger)
        assertEquals(false, StoredReport(at = 1).onCharger)
        assertEquals("geo:40.4,-3.7?q=40.4,-3.7(a13)", mapUri(40.4, -3.7, "a13"))
    }

    @Test
    fun `newest knock`() {
        fun knock(json: String) =
            Latest.parse("""{"now":9,"latest":[{"device":"a13","report":{"at":8},"position":null$json}]}""").latest[0].knock
        assertEquals(Knock(7, 13600), knock(""","knock":{"at":7,"mg":13600}"""))
        assertNull(knock(""","knock":null"""))
        // An older server.
        assertNull(knock(""))
        assertEquals("13,6 g", strengthText(13600))
    }

    @Test
    fun `only knocks over the usual or the ceiling are told`() {
        fun told(usual: Int?, ceiling: Int, vararg mg: Int) = DeviceLatest(
            "a13", StoredReport(at = 9), knocks = mg.mapIndexed { i, it -> Knock(100L - i, it) }, usualShake = usual,
        ).knockToTell(ceiling)?.mg
        assertEquals(null, told(3400, 4, 3300))
        assertEquals(3500, told(3400, 4, 3500))
        assertEquals(null, told(7000, 6, 5500))
        assertEquals(6000, told(7000, 6, 6000))
        // A usual one does not hide the one before.
        assertEquals(9000, told(7000, 6, 3300, 9000))
        // Not known yet, or everything asked for.
        assertEquals(3100, told(null, 10, 3100))
        assertEquals(3000, told(7000, 3, 3000))
        // An older server.
        assertEquals(Knock(7, 3100), DeviceLatest("a13", StoredReport(at = 9), knock = Knock(7, 3100)).knockToTell(4))
    }

    @Test
    fun `reads knocks and the usual shake`() {
        val item = Latest.parse(
            """{"now":9,"latest":[{"device":"a13","report":{"at":8},"position":null,"knock":null,"knocks":[{"at":7,"mg":3100}],"usual_shake":3400}]}""",
        ).latest[0]
        assertEquals(listOf(Knock(7, 3100)) to 3400, item.knocks to item.usualShake)
    }
}

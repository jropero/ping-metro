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
}

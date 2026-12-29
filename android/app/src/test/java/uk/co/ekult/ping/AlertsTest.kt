package uk.co.ekult.ping

import org.junit.Assert.assertEquals
import org.junit.Test

class AlertsTest {
    private val now = 1_800_000_000L
    private val home = Point(40.0, -3.7)

    /** [north] metres from home. */
    private fun phone(
        ago: Long = 60, battery: Int = 80, plugged: Boolean = false, north: Double = 0.0, accuracy: Double = 10.0,
    ): DeviceLatest {
        val report = StoredReport(
            now - ago, 40.0 + north / 111_195, -3.7, accuracy, battery = battery, plugged = plugged,
        )
        return DeviceLatest("a13", report, report)
    }

    private fun alerts(item: DeviceLatest, vararg before: Alert, home: Point? = this.home) =
        alertsOf(item, now, listOfNotNull(home), before.toSet())

    @Test
    fun `all well`() = assertEquals(emptySet<Alert>(), alerts(phone()))

    @Test
    fun `silent after half an hour, or what was chosen`() {
        assertEquals(emptySet<Alert>(), alerts(phone(ago = 1800)))
        assertEquals(setOf(Alert.SILENT), alerts(phone(ago = 1801)))
        fun after(minutes: Int, ago: Long) = alertsOf(phone(ago = ago), now, emptyList(), emptySet(), minutes)
        assertEquals(emptySet<Alert>(), after(120, 7200))
        assertEquals(setOf(Alert.SILENT), after(120, 7201))
    }

    @Test
    fun `low battery until charging or clearly better`() {
        assertEquals(emptySet<Alert>(), alerts(phone(battery = 20)))
        assertEquals(setOf(Alert.LOW_BATTERY), alerts(phone(battery = 19)))
        assertEquals(emptySet<Alert>(), alerts(phone(battery = 19, plugged = true)))
        assertEquals(setOf(Alert.LOW_BATTERY), alerts(phone(battery = 24), Alert.LOW_BATTERY))
        assertEquals(emptySet<Alert>(), alerts(phone(battery = 25), Alert.LOW_BATTERY))
    }

    @Test
    fun `away needs more than a vague position`() {
        assertEquals(emptySet<Alert>(), alerts(phone(north = 205.0)))
        assertEquals(setOf(Alert.AWAY), alerts(phone(north = 215.0)))
        assertEquals(emptySet<Alert>(), alerts(phone(north = 900.0, accuracy = 800.0)))
        assertEquals(setOf(Alert.AWAY), alerts(phone(north = 160.0), Alert.AWAY))
        assertEquals(emptySet<Alert>(), alerts(phone(north = 140.0), Alert.AWAY))
        assertEquals(emptySet<Alert>(), alerts(phone(north = 5000.0), home = null))
        assertEquals(emptySet<Alert>(), alerts(phone().copy(position = null)))
    }

    @Test
    fun `two homes`() {
        val other = Point(41.0, -3.7)
        val homes = listOf(home, other)
        fun at(north: Double, vararg before: Alert) = alertsOf(phone(north = north), now, homes, before.toSet())
        assertEquals(emptySet<Alert>(), at(0.0))
        assertEquals(emptySet<Alert>(), at(111_195.0))
        assertEquals(setOf(Alert.AWAY), at(50_000.0))
        // Coming back to either of them ends it.
        assertEquals(emptySet<Alert>(), at(111_195.0, Alert.AWAY))
        assertEquals(0, homeAt(homes, home))
        assertEquals(1, homeAt(homes, Point(41.001, -3.7)))
        assertEquals(null, homeAt(homes, Point(40.5, -3.7)))
        assertEquals(null, homeAt(emptyList(), home))
    }

    @Test
    fun `homes are kept exactly`() {
        val homes = listOf(Point(40.123456789, -3.7), Point(-1.0E-5, 0.0))
        assertEquals(homes, homesOf(homesText(homes)))
        assertEquals(homes.take(1), homesOf(homesText(homes.take(1))))
        listOf(null, "", "null,null", "40.1", "a,b").forEach { assertEquals(emptyList<Point>(), homesOf(it)) }
    }

    @Test
    fun `a knock is notified once`() {
        val knock = Knock(100, 13600)
        assertEquals(true, isNewKnock(knock, notified = 0, seen = null))
        assertEquals(false, isNewKnock(knock, notified = 100, seen = null))
        assertEquals(false, isNewKnock(knock, notified = 0, seen = 100))
        assertEquals(true, isNewKnock(knock, notified = 90, seen = 95))
        assertEquals(false, isNewKnock(null, notified = 0, seen = null))
        assertEquals(
            "A las 18:19, y después quieto (13,6 g). Puede ser una caída, o que se haya caído el móvil. Pregúntale.",
            knockText(knock, "18:19"),
        )
    }

    @Test
    fun `texts`() {
        assertEquals(
            "El móvil no envía datos desde hace 25 min. Puede estar apagado, sin conexión o con las notificaciones de Ping desactivadas.",
            alertText(Alert.SILENT, phone(ago = 1500), now),
        )
        assertEquals(
            "Le queda un 15 % de batería y no está cargando.",
            alertText(Alert.LOW_BATTERY, phone(battery = 15), now),
        )
    }
}

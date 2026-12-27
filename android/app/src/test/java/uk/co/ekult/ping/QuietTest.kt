package uk.co.ekult.ping

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuietTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val none = emptySet<Alert>()
    private val morning = setOf(Alert.NOT_USED_TODAY)
    private val idle = setOf(Alert.IDLE)

    private fun at(day: Int, hour: Int, minute: Int = 0) =
        LocalDateTime.of(2027, 1, day, hour, minute).atZone(zone).toEpochSecond()

    private fun quiet(at: Long, unlocks: Int = 0, moved: Boolean = false, steps: Long = 100, plugged: Boolean = false) =
        StoredReport(at, unlocks = unlocks, screenSecs = 0, moved = moved, steps = steps, plugged = plugged)

    private fun alerts(since: Long, until: Long, before: Set<Alert> = none, limits: UseLimits = UseLimits()) =
        useAlertsOf(Quiet(since, known = true, missing = false), until, limits, before, zone)

    @Test
    fun `any touch is a sign`() {
        val start = at(1, 12)
        val touches = listOf(
            quiet(start + 300, unlocks = 1), quiet(start + 300, moved = true),
            quiet(start + 300, steps = 101), quiet(start + 300, steps = 3), quiet(start + 300, plugged = true),
            quiet(start + 300).copy(screenSecs = 4),
        )
        touches.forEach { touch ->
            val after = quiet(start + 600, steps = touch.steps!!, plugged = touch.plugged!!)
            assertEquals(Quiet(start + 300, true, false), quietOf(listOf(quiet(start), touch, after), null))
        }
    }

    @Test
    fun `no sign keeps the known one, or says it is unknown`() {
        val start = at(1, 12)
        val reports = listOf(quiet(start), quiet(start + 300), quiet(start + 600))
        assertEquals(Quiet(start, known = false, missing = false), quietOf(reports, null))
        assertEquals(Quiet(start, known = true, missing = false), quietOf(reports, start))
        assertEquals(Quiet(start, known = true, missing = true), quietOf(listOf(quiet(start), quiet(start + 1300)), start))
        // The first version of the app said nothing about use.
        assertNull(quietOf(listOf(StoredReport(start)), start))
        assertNull(quietOf(emptyList(), start))
    }

    @Test
    fun `not used in the morning`() {
        val evening = at(1, 22, 40)
        assertEquals(none, alerts(evening, at(2, 10, 29)))
        assertEquals(morning, alerts(evening, at(2, 10, 30)))
        // A trip to the bathroom at 4 is not the morning; 5:10 is.
        assertEquals(morning, alerts(at(2, 4), at(2, 10, 30)))
        assertEquals(none, alerts(at(2, 5, 10), at(2, 9, 0)))
        assertEquals(none, alerts(evening, at(2, 10, 30), limits = UseLimits(morning = 11 * 60)))
        assertEquals(none, alerts(at(2, 10, 40), at(2, 10, 45), before = morning))
    }

    @Test
    fun `idle in the daytime`() {
        assertEquals(none, alerts(at(2, 12), at(2, 16, 59)))
        assertEquals(idle, alerts(at(2, 12), at(2, 17)))
        assertEquals(none, alerts(at(2, 12), at(2, 17), limits = UseLimits(idleHours = 6)))
        assertEquals(none, alerts(at(2, 18), at(2, 23)))
        assertEquals(none, alerts(at(2, 12), at(2, 17), limits = UseLimits(on = false)))
    }

    @Test
    fun `an alert lasts until the phone is touched`() {
        val noon = at(2, 12)
        for (later in listOf(at(2, 23), at(3, 3), at(3, 7))) assertEquals(idle, alerts(noon, later, before = idle))
        assertEquals(morning, alerts(noon, at(3, 10, 30), before = idle))
        for (later in listOf(at(4, 3), at(4, 7))) assertEquals(morning, alerts(noon, later, before = morning))
        assertEquals(none, alerts(at(3, 6), at(3, 7), before = idle))
    }

    @Test
    fun `texts`() {
        val evening = Quiet(at(1, 22, 5), known = true, missing = false)
        assertEquals(
            "Hoy nadie ha usado ni movido el móvil. Última vez: ayer a las 22:05.",
            useAlertText(Alert.NOT_USED_TODAY, evening, at(2, 10, 30), zone),
        )
        assertEquals(
            "Nadie usa ni mueve el móvil desde hace 5 h 10 min. Última vez: hoy a las 12:00. Faltan datos de parte de ese tiempo.",
            useAlertText(Alert.IDLE, Quiet(at(2, 12), true, missing = true), at(2, 17, 10), zone),
        )
        assertEquals(
            "Hoy nadie ha usado ni movido el móvil.",
            useAlertText(Alert.NOT_USED_TODAY, evening.copy(known = false), at(2, 10, 30), zone),
        )
        assertEquals("10:30", timeText(UseLimits().morning))
    }

    @Test
    fun `stopped away from home`() {
        fun out(since: Long, until: Long, away: Boolean = true, before: Set<Alert> = none, limits: UseLimits = UseLimits()) =
            useAlertsOf(Quiet(since, known = true, missing = false), until, limits, before, zone, away)
        val stopped = setOf(Alert.STOPPED_OUT)
        assertEquals(none, out(at(2, 12), at(2, 12, 44)))
        assertEquals(stopped, out(at(2, 12), at(2, 12, 45)))
        assertEquals(none, out(at(2, 12), at(2, 12, 45), away = false))
        assertEquals(none, out(at(2, 12), at(2, 12, 45), limits = UseLimits(stoppedOut = false)))
        assertEquals(stopped, out(at(2, 12), at(2, 18), limits = UseLimits(on = false)))
        assertEquals(stopped + idle, out(at(2, 12), at(2, 17)))
        // Asleep somewhere else.
        assertEquals(none, out(at(2, 22), at(2, 23)))
        assertEquals(stopped, out(at(2, 21), at(2, 23), before = stopped))
    }

    @Test
    fun `limits are kept`() {
        val limits = UseLimits(on = false, morning = 600, idleHours = 2, stoppedOut = true)
        assertEquals(limits, limitsOf(limitsText(limits)))
        listOf(null, "", "true,1,2", "x,600,2,true").forEach { assertNull(limitsOf(it)) }
    }
}

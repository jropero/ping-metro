package uk.co.ekult.ping

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LogFileTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val madrid = ZoneId.of("Europe/Madrid")
    private val start = 1_800_000_000L // 2027-01-15 09:00 in Madrid

    @Test
    fun `one line each, with the local time`() {
        val file = folder.root.resolve("log.txt")
        LogFile(file).add(start, "a\nb", madrid)
        assertEquals("2027-01-15T09:00+01:00 a b\n", file.readText())
    }

    @Test
    fun `drops what is older than 7 days, also after a restart`() {
        val file = folder.root.resolve("log.txt")
        LogFile(file).run {
            add(start, "old", madrid)
            add(start + 86_400, "newer", madrid)
        }
        LogFile(file).add(start + KEEP_SECS + 7200, "now", madrid)
        assertEquals(listOf("newer", "now"), file.readLines().map { it.substringAfter(' ') })
    }

    @Test
    fun `gives back what is new, with the second it was asked from`() {
        val file = folder.root.resolve("since.txt")
        val log = LogFile(file)
        assertEquals(emptyList<LogLine>(), log.since(0))
        log.add(1_800_000_000, "one")
        log.add(1_800_000_060, "two words")
        log.add(1_800_000_060, "three")
        assertEquals(3, log.since(0).size)
        assertEquals(listOf(LogLine(1_800_000_060, "two words"), LogLine(1_800_000_060, "three")), log.since(1_800_000_060))
        assertEquals(emptyList<LogLine>(), log.since(1_800_000_061))
    }
}

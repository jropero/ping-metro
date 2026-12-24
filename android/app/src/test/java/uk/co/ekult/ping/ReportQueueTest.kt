package uk.co.ekult.ping

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReportQueueTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun queue(keepSecs: Long = KEEP_SECS) = ReportQueue(folder.root.resolve("queue"), keepSecs)
    private fun report(n: Int) = Report(device = "a13", id = "report-000$n", at = 1_800_000_000L + n)

    @Test
    fun `json leaves out what is unknown`() {
        assertEquals("""{"device":"a13","id":"report-0001","at":1800000001}""", report(1).toJson())
        assertEquals(
            """{"device":"a13","id":"report-0001","at":1800000001,"lat":40.4,"lon":-3.7,"accuracy":13.0,"battery":68,"charging":false,"steps":1200}""",
            report(1).copy(
                lat = 40.4, lon = -3.7, accuracy = 13f, battery = 68, charging = false, steps = 1200,
            ).toJson(),
        )
    }

    @Test
    fun `sends oldest first and empties the queue`() {
        val queue = queue()
        listOf(3, 1, 2).forEach { queue.add(report(it)) }
        val sent = mutableListOf<String>()
        assertEquals(SendResult.STORED, queue.drain { sent += it; SendResult.STORED })
        assertEquals(listOf(1, 2, 3).map { report(it).toJson() }, sent)
        assertEquals(0, queue.size)
    }

    @Test
    fun `keeps everything when offline or the token is wrong`() {
        for (failure in listOf(SendResult.UNREACHABLE, SendResult.BAD_TOKEN)) {
            val queue = queue()
            queue.add(report(1))
            queue.add(report(2))
            var calls = 0
            assertEquals(failure, queue.drain { calls++; failure })
            assertEquals(1, calls)
            assertEquals(2, queue.size)
        }
    }

    @Test
    fun `a rejected report does not block the next one`() {
        val queue = queue()
        queue.add(report(1))
        queue.add(report(2))
        val answers = ArrayDeque(listOf(SendResult.REJECTED, SendResult.STORED))
        assertEquals(SendResult.STORED, queue.drain { answers.removeFirst() })
        assertEquals(0, queue.size)
    }

    @Test
    fun `survives a restart and drops what is too old`() {
        (1..5).forEach { queue(keepSecs = 2).add(report(it)) }
        val sent = mutableListOf<String>()
        queue().drain { sent += it; SendResult.STORED }
        assertEquals((3..5).map { report(it).toJson() }, sent)
    }

    @Test
    fun `an empty queue sends nothing`() {
        assertNull(queue().drain { error("must not send") })
    }

    @Test
    fun `server answers`() {
        assertEquals(SendResult.STORED, sendResultOf(200))
        assertEquals(SendResult.REJECTED, sendResultOf(400))
        assertEquals(SendResult.REJECTED, sendResultOf(413))
        assertEquals(SendResult.BAD_TOKEN, sendResultOf(401))
        listOf(302, 403, 404, 500, 503).forEach { assertEquals(SendResult.UNREACHABLE, sendResultOf(it)) }
    }

    @Test
    fun `device names match the server's rule`() {
        listOf("a13", "moto-g55").forEach { assertTrue(isValidDeviceName(it)) }
        listOf("", "Moto", "a b", "x".repeat(33), "a13\n").forEach { assertFalse(isValidDeviceName(it)) }
    }
}

package uk.co.ekult.ping

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InviteTest {
    private val code = "0123456789abcdef0123456789abcdef"

    @Test
    fun `reads a link`() {
        assertEquals(Invite(code, "José Luis", viewer = false), inviteOf(code, " José Luis ", null))
        assertEquals(Invite(code, "Ana", viewer = true), inviteOf(code, "Ana", "1"))
        // Whoever makes a link must not be able to write a message on the screen.
        assertEquals("Ana httpx", inviteOf(code, "Ana: http://x\n", null)?.name)
        assertEquals(40, inviteOf(code, "a".repeat(100), null)?.name?.length)
    }

    @Test
    fun `refuses half a link`() {
        listOf(null, "", code.dropLast(1), code.uppercase(), "$code\n").forEach { assertNull(inviteOf(it, "Ana", null)) }
        listOf(null, "", " 1 ").forEach { assertNull(inviteOf(code, it, null)) }
    }

    @Test
    fun `keys are what claim php accepts`() {
        assertTrue(Regex("[0-9a-f]{64}").matches(newKey()))
        assertNotEquals(newKey(), newKey())
    }

    @Test
    fun `pending setup`() {
        val latest = Latest.parse("""{"now":9,"latest":[],"setup":[{"device":"a13","step":"background","at":5}]}""")
        assertEquals(listOf(PendingSetup("a13", "background", 5)), latest.setup)
        assertEquals("falta ubicación: «Permitir siempre»", missingText("background"))
        assertEquals("falta un paso", missingText("something new"))
    }
}

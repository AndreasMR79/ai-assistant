package dk.mustache.dagrofa.core.studio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SupervisedAgentWatchTest {

    @Test
    fun `the gate lets the first arrival through`() {
        assertTrue(AutoStartGate(cooldownMs = 1_000).claim(now = 10_000))
    }

    @Test
    fun `the gate holds a second arrival inside the cooldown`() {
        val gate = AutoStartGate(cooldownMs = 1_000)
        assertTrue(gate.claim(now = 10_000))
        assertFalse(gate.claim(now = 10_001))
        assertFalse(gate.claim(now = 10_999))
    }

    @Test
    fun `the gate opens again once the cooldown has passed`() {
        val gate = AutoStartGate(cooldownMs = 1_000)
        assertTrue(gate.claim(now = 10_000))
        assertTrue(gate.claim(now = 11_000))
    }

    @Test
    fun `a start that came to nothing makes the gate wait longer next time`() {
        val gate = AutoStartGate(cooldownMs = 1_000, cooldownCapMs = 8_000)
        gate.cameToNothing()
        assertEquals(2_000, gate.cooldown())
        gate.cameToNothing()
        assertEquals(4_000, gate.cooldown())
    }

    @Test
    fun `the wait never grows past its cap`() {
        val gate = AutoStartGate(cooldownMs = 1_000, cooldownCapMs = 4_000)
        repeat(20) { gate.cameToNothing() }
        assertEquals(4_000, gate.cooldown())
    }

    @Test
    fun `an agent that took hold puts the gate back to its normal wait`() {
        val gate = AutoStartGate(cooldownMs = 1_000, cooldownCapMs = 8_000)
        repeat(3) { gate.cameToNothing() }
        gate.tookHold()
        assertEquals(1_000, gate.cooldown())
    }

    @Test
    fun `a longer wait actually holds the next arrival back`() {
        val gate = AutoStartGate(cooldownMs = 1_000, cooldownCapMs = 8_000)
        assertTrue(gate.claim(now = 10_000))
        gate.cameToNothing()
        assertFalse(gate.claim(now = 11_500))
        assertTrue(gate.claim(now = 12_000))
    }
}

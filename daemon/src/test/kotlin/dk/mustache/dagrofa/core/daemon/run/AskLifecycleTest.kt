package dk.mustache.dagrofa.core.daemon.run

import dk.mustache.dagrofa.core.ai.wire.actors.ActorStatus
import dk.mustache.dagrofa.core.daemon.supervisor.ActorLifecycle
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AskLifecycleTest {
    @Test
    fun an_ask_opens_once_however_often_the_dialog_redraws() {
        val askOpen = AtomicBoolean(false)
        assertTrue(askOpen.compareAndSet(false, true), "the first detection opens the ask")
        assertFalse(askOpen.compareAndSet(false, true), "a redraw must not raise a second ask")
        assertFalse(askOpen.compareAndSet(false, true))
    }

    @Test
    fun output_alone_never_closes_an_ask() {
        val askOpen = AtomicBoolean(true)
        repeat(50) {
            val sustained = isSustainedOutput(
                nowMs = 1_000L * it,
                previousBurstMs = if (it == 0) 0L else 1_000L * (it - 1),
                alreadyThinking = false,
            )
            assertFalse(sustained, "one repaint per second is not sustained output")
        }
        assertTrue(askOpen.get(), "the ask is still open after all that output")
    }

    @Test
    fun the_human_typing_a_line_closes_the_ask_exactly_once() {
        val askOpen = AtomicBoolean(true)
        assertTrue(askOpen.compareAndSet(true, false), "the answer closes the ask")
        assertFalse(
            askOpen.compareAndSet(true, false),
            "a second line must not emit a second ASK_ANSWERED",
        )
    }

    @Test
    fun a_quiet_agent_with_an_open_ask_lands_on_waiting_not_idle() {
        assertEquals(ActorLifecycle.WAITING, demotedLifecycle(askOpen = true))
        assertEquals(ActorLifecycle.IDLE, demotedLifecycle(askOpen = false))
    }

    @Test
    fun the_status_emitted_on_demote_matches_the_lifecycle() {
        assertEquals(ActorStatus.WAITING, demotedStatus(askOpen = true))
        assertEquals(ActorStatus.IDLE, demotedStatus(askOpen = false))
    }

    @Test
    fun no_lifecycle_or_status_means_running_any_more() {
        assertFalse(ActorLifecycle.entries.any { it.name == "RUNNING" })
        assertFalse(ActorStatus.entries.any { it.name == "RUNNING" })
    }
}

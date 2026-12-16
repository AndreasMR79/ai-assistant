package dk.mustache.dagrofa.core.daemon.run

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SustainedOutputTest {
    @Test
    fun a_lone_repaint_does_not_count_as_thinking() {
        assertFalse(
            isSustainedOutput(nowMs = 10_000, previousBurstMs = 0L, alreadyThinking = false),
            "the very first burst after silence is not evidence of work",
        )
    }

    @Test
    fun two_bursts_far_apart_are_two_lone_repaints() {
        assertFalse(
            isSustainedOutput(nowMs = 70_000, previousBurstMs = 10_000, alreadyThinking = false),
            "bursts a minute apart are not one stream",
        )
    }

    @Test
    fun a_second_burst_inside_the_window_is_real_output() {
        assertTrue(
            isSustainedOutput(nowMs = 10_100, previousBurstMs = 10_000, alreadyThinking = false),
            "output that keeps coming is the agent working",
        )
    }

    @Test
    fun the_window_edge_still_counts() {
        assertTrue(
            isSustainedOutput(nowMs = 10_400, previousBurstMs = 10_000, alreadyThinking = false),
            "exactly at the window boundary counts as sustained",
        )
        assertFalse(
            isSustainedOutput(nowMs = 10_401, previousBurstMs = 10_000, alreadyThinking = false),
            "one millisecond past the window does not",
        )
    }

    @Test
    fun an_already_thinking_actor_keeps_thinking_on_any_burst() {
        assertTrue(
            isSustainedOutput(nowMs = 99_000, previousBurstMs = 10_000, alreadyThinking = true),
        )
        assertTrue(
            isSustainedOutput(nowMs = 10_000, previousBurstMs = 0L, alreadyThinking = true),
        )
    }

    @Test
    fun a_one_hertz_spinner_is_not_an_agent_working() {
        var previous = 0L
        for (tick in 1..30) {
            val now = tick * 1_000L
            assertFalse(
                isSustainedOutput(nowMs = now, previousBurstMs = previous, alreadyThinking = false),
                "a 1 Hz repaint at t=${now}ms must not count as sustained output",
            )
            previous = now
        }
    }
}

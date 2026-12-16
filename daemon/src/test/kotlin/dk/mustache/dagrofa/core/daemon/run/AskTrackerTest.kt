package dk.mustache.dagrofa.core.daemon.run

import dk.mustache.dagrofa.core.ai.wire.asks.AskTier
import dk.mustache.dagrofa.core.daemon.interceptor.PromptMatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AskTrackerTest {

    private fun match(line: String) =
        PromptMatch(tier = AskTier.TIER_2_BLOCKING, label = "option selection", line = line)

    @Test
    fun the_first_sighting_of_a_prompt_raises_the_ask() {
        val tracker = AskTracker()
        val raised = tracker.onScan(match("❯ 1. Only files I touch"))
        assertIs<AskTransition.Raised>(raised)
        assertEquals("❯ 1. Only files I touch", raised.match.line)
        assertTrue(tracker.open)
    }

    @Test
    fun redrawing_the_same_prompt_raises_nothing_new() {
        val tracker = AskTracker()
        tracker.onScan(match("Do you want to proceed?"))
        repeat(20) {
            assertEquals(AskTransition.None, tracker.onScan(match("Do you want to proceed?")))
        }
        assertTrue(tracker.open)
    }

    @Test
    fun a_prompt_that_leaves_the_screen_closes_the_ask() {
        val tracker = AskTracker(clearAfterMisses = 3)
        tracker.onScan(match("Do you want to proceed?"))
        assertEquals(AskTransition.None, tracker.onScan(null))
        assertEquals(AskTransition.None, tracker.onScan(null))
        assertTrue(tracker.open, "two quiet scans are not enough — a redraw flickers")
        assertEquals(AskTransition.Cleared, tracker.onScan(null))
        assertFalse(tracker.open)
    }

    @Test
    fun a_flicker_mid_prompt_does_not_close_the_ask() {
        val tracker = AskTracker(clearAfterMisses = 3)
        tracker.onScan(match("Do you want to proceed?"))
        repeat(50) {
            assertEquals(AskTransition.None, tracker.onScan(null))
            assertEquals(AskTransition.None, tracker.onScan(match("Do you want to proceed?")))
        }
        assertTrue(tracker.open)
    }

    @Test
    fun an_answered_prompt_never_closes_twice() {
        val tracker = AskTracker()
        tracker.onScan(match("Do you want to proceed?"))
        assertTrue(tracker.onAnswered())
        assertFalse(tracker.onAnswered())
        assertFalse(tracker.open)
    }

    @Test
    fun the_next_question_is_raised_even_if_the_previous_one_was_never_typed_at() {
        val tracker = AskTracker()
        assertIs<AskTransition.Raised>(tracker.onScan(match("❯ 1. Only files I touch")))
        val second = tracker.onScan(match("Do you want to overwrite?"))
        assertIs<AskTransition.Raised>(second)
        assertEquals("Do you want to overwrite?", second.match.line)
    }

    @Test
    fun pressing_enter_on_a_menu_leaves_no_typed_line_to_answer_with() {
        val lines = mutableListOf<String>()
        collectUserLines("\r".toByteArray(), 1, StringBuilder()) { lines.add(it) }
        assertTrue(lines.isEmpty(), "a bare Enter yields no prompt line")

        val tracker = AskTracker(clearAfterMisses = 3)
        tracker.onScan(match("❯ 1. Only files I touch"))
        assertTrue(tracker.open)
        repeat(3) { tracker.onScan(null) }
        assertFalse(tracker.open, "the prompt leaving the screen is what closes it")
    }

    @Test
    fun moving_the_highlight_within_one_menu_does_not_raise_a_second_ask() {
        val tracker = AskTracker()
        val question = "Dont allow two paths to be identical on the server?"
        val first = tracker.onScan(
            PromptMatch(AskTier.TIER_2_BLOCKING, "option selection", "❯ 1. Submit answers", question),
        )
        assertIs<AskTransition.Raised>(first)
        val moved = tracker.onScan(
            PromptMatch(AskTier.TIER_2_BLOCKING, "option selection", "❯ 2. Keep both paths", question),
        )
        assertIs<AskTransition.None>(moved)
    }

    @Test
    fun a_different_question_raises_a_fresh_ask() {
        val tracker = AskTracker()
        tracker.onScan(PromptMatch(AskTier.TIER_2_BLOCKING, "option selection", "❯ 1. Yes", "Delete the branch?"))
        val next = tracker.onScan(
            PromptMatch(AskTier.TIER_2_BLOCKING, "option selection", "❯ 1. Yes", "Push to origin?"),
        )
        assertIs<AskTransition.Raised>(next)
        assertEquals("Push to origin?", next.match.question)
    }
}

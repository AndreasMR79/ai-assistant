package dk.mustache.dagrofa.core.daemon.interceptor

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PromptQuestionTest {

    private val optionMenu = listOf(
        "⏺ I can scope the review two ways.",
        "",
        "│ Dont allow two paths to be identical on the server?",
        "│",
        "│ ❯ 1. Submit answers",
        "│   2. Keep both paths",
        "│   3. Ask me later",
    )

    @Test
    fun the_question_above_the_options_is_what_gets_recorded() {
        val match = assertNotNull(PromptDetector.detect(optionMenu))
        assertEquals("Dont allow two paths to be identical on the server?", match.question)
    }

    @Test
    fun the_matched_row_is_still_reported_as_the_line() {
        val match = assertNotNull(PromptDetector.detect(optionMenu))
        assertEquals("❯ 1. Submit answers", match.line)
    }

    @Test
    fun moving_the_highlight_between_options_does_not_change_the_question() {
        val moved = optionMenu.map {
            when {
                it.contains("❯ 1.") -> "│   1. Submit answers"
                it.contains("2. Keep both") -> "│ ❯ 2. Keep both paths"
                else -> it
            }
        }
        val first = assertNotNull(PromptDetector.detect(optionMenu))
        val second = assertNotNull(PromptDetector.detect(moved))
        assertEquals(first.question, second.question)
    }

    @Test
    fun a_multi_line_question_is_joined_in_reading_order() {
        val lines = listOf(
            "│ The cockpit in the desktop app should follow the server",
            "│ and not keep its own focus. Change it?",
            "│",
            "│ ❯ 1. Yes",
            "│   2. No",
        )
        val match = assertNotNull(PromptDetector.detect(lines))
        assertEquals(
            "The cockpit in the desktop app should follow the server and not keep its own focus. Change it?",
            match.question,
        )
    }

    @Test
    fun status_chrome_above_the_options_is_not_mistaken_for_the_question() {
        val lines = listOf(
            "│ Which branch should I target?",
            "✻ Thinking… (12s · ↑ 3.4k tokens · esc to interrupt)",
            "│ ❯ 1. master",
            "│   2. main",
        )
        val match = assertNotNull(PromptDetector.detect(lines))
        assertEquals("Which branch should I target?", match.question)
    }

    @Test
    fun an_option_row_with_nothing_above_it_falls_back_to_the_row() {
        val match = assertNotNull(PromptDetector.detect(listOf("❯ 1. Submit answers")))
        assertEquals("❯ 1. Submit answers", match.question)
    }

    @Test
    fun a_screen_with_no_prompt_detects_nothing() {
        assertNull(PromptDetector.detect(listOf("building…", "compiling shared", "")))
    }

    @Test
    fun a_yes_no_prompt_keeps_its_own_line_as_the_question() {
        val match = assertNotNull(PromptDetector.detect(listOf("noise", "Overwrite existing file? (y/n)")))
        assertEquals("Overwrite existing file? (y/n)", match.question)
    }
}

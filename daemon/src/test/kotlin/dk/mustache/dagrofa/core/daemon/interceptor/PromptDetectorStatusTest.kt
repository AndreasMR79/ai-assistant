package dk.mustache.dagrofa.core.daemon.interceptor

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PromptDetectorStatusTest {
    private val spinnerLines = listOf(
        "✻ thinking with high effort",
        "✽ 113 tokens · thinking with high effort",
        "✶ Puzzling… (2s · ↑ 1.2k tokens · esc to interrupt)",
        "✳ Noodling… (48s · ↓ 25 tokens · esc to interrupt)",
        "⏺ thought for 1s",
        "· thinking with high effort ·",
        "(2s · thinking with high effort)",
        "↓ 25 tokens ·",
        "↑ 1.2k tokens",
    )

    @Test
    fun no_spinner_line_is_ever_a_question() {
        for (line in spinnerLines) {
            assertNull(PromptDetector.detect(line), "must not raise an ask for: $line")
            assertTrue(PromptDetector.isStatusChrome(line), "must be recognised as status: $line")
        }
    }

    @Test
    fun a_spinner_inside_box_chrome_is_still_a_spinner() {
        assertNull(PromptDetector.detect("│ ✻ thinking with high effort (12s)      │"))
    }

    @Test
    fun status_words_that_collide_with_prompt_words_still_lose() {
        assertNull(PromptDetector.detect("✻ Continuing… (3s · esc to interrupt)"))
        assertNull(PromptDetector.detect("✶ Proceeding with the plan: (9s · esc to interrupt)"))
        assertNull(PromptDetector.detect("✽ Should I proceed? (4s · ↑ 900 tokens · esc to interrupt)"))
    }

    @Test
    fun real_questions_still_get_through() {
        val question = assertNotNull(PromptDetector.detect("Do you want to proceed?"))
        assertEquals("Do you want to proceed?", question.line)

        assertNotNull(PromptDetector.detect("│ Do you want to proceed?            │"))
        assertNotNull(PromptDetector.detect("Overwrite existing file?"))
        assertNotNull(PromptDetector.detect("Continue? (y/n)"))
        assertNotNull(PromptDetector.detect("❯ 1. Yes"))
        assertNotNull(PromptDetector.detect("Press Enter to continue"))
        assertNotNull(PromptDetector.detect("[claude] permission needed: run rm -rf build"))
    }

    @Test
    fun a_question_mentioning_tokens_is_not_mistaken_for_a_counter() {
        assertNotNull(PromptDetector.detect("Do you want to raise the token limit?"))
    }

    @Test
    fun the_exact_debris_from_the_logged_false_positive_raises_nothing() {
        val debris = "8C(2s · thinking with high effort)othinking with high effort" +
            "thinking with high effort✻hthinking with high effort✶thinking with high effort"
        assertNull(PromptDetector.detect(debris))
    }
}

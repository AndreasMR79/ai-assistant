package dk.mustache.dagrofa.core.daemon.interceptor

import dk.mustache.dagrofa.core.ai.wire.asks.AskTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PromptDetectorTest {

    @Test
    fun claude_permission_prompt_is_tier_1() {
        val match = PromptDetector.detect("[claude] permission needed: delete data/")
        assertNotNull(match)
        assertEquals(AskTier.TIER_1_INTERRUPT, match.tier)
    }

    @Test
    fun y_n_confirmations_are_tier_2() {
        for (line in listOf("Continue? (y/n)", "Overwrite [Y/n]", "Save changes y/n?")) {
            val match = PromptDetector.detect(line)
            assertNotNull(match, "expected prompt match for: $line")
            assertEquals(AskTier.TIER_2_BLOCKING, match.tier)
        }
    }

    @Test
    fun press_key_prompts_are_tier_2() {
        for (line in listOf("Press Enter to continue", "Press any key", "Hit Return")) {
            val match = PromptDetector.detect(line)
            assertNotNull(match, "expected prompt match for: $line")
            assertEquals(AskTier.TIER_2_BLOCKING, match.tier)
        }
    }

    @Test
    fun confirmation_question_phrasing_is_tier_2() {
        val match = PromptDetector.detect("Are you sure you want to overwrite the file?")
        assertNotNull(match)
        assertEquals(AskTier.TIER_2_BLOCKING, match.tier)
    }

    @Test
    fun claude_code_option_list_is_tier_2() {
        for (line in listOf(
            "❯ 1. Yes, I trust this folder",
            "  ❯ 2. No, exit",
            "❯ 3. Skip",
        )) {
            val match = PromptDetector.detect(line)
            assertNotNull(match, "expected prompt match for: $line")
            assertEquals(AskTier.TIER_2_BLOCKING, match.tier)
            assertEquals("option selection", match.label)
        }
    }

    @Test
    fun status_lines_are_not_prompts() {
        assertNull(PromptDetector.detect("Found 42 matches"))
        assertNull(PromptDetector.detect("Compiling main.kt..."))
        assertNull(PromptDetector.detect("Step 3/10 — running tests"))
    }
}

package dk.mustache.dagrofa.core.daemon.run

import dk.mustache.dagrofa.core.ai.wire.asks.AskTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val ESC = "\u001B"

private fun ScreenScanner.feed(text: String) {
    val bytes = text.encodeToByteArray()
    feed(bytes, bytes.size)
}

private fun frame(vararg rows: String): String =
    ESC + "[H" + ESC + "[2J" + rows.joinToString("\r\n")

class ScreenScannerTest {
    @Test
    fun a_question_drawn_in_a_box_is_found() {
        val scanner = ScreenScanner(60 to 12)
        scanner.feed(
            frame(
                "╭──────────────────────────────────────────╮",
                "│ Bash command                             │",
                "│   rm -rf build                           │",
                "│ Do you want to proceed?                  │",
                "│ ❯ 1. Yes                                 │",
                "│   2. No, tell Claude what to do          │",
                "╰──────────────────────────────────────────╯",
            ),
        )
        val match = assertNotNull(scanner.detectPrompt(), "the question must be detected")
        assertEquals("Do you want to proceed?", match.line)
        assertEquals(AskTier.TIER_2_BLOCKING, match.tier)
    }

    @Test
    fun redrawing_the_same_frame_in_place_still_finds_one_question() {
        val scanner = ScreenScanner(60 to 10)
        repeat(40) { tick ->
            scanner.feed(
                frame(
                    "✻ thinking with high effort ($tick s)",
                    "╭────────────────────────────────╮",
                    "│ Do you want to proceed?        │",
                    "│ ❯ 1. Yes                       │",
                    "╰────────────────────────────────╯",
                ),
            )
        }
        val match = assertNotNull(scanner.detectPrompt())
        assertEquals("Do you want to proceed?", match.line)
    }

    @Test
    fun spinner_frames_alone_raise_nothing() {
        val scanner = ScreenScanner(60 to 8)
        repeat(30) { tick ->
            scanner.feed(
                frame(
                    "✻ thinking with high effort ($tick s)",
                    "↓ ${tick * 25} tokens",
                    ESC + "]0;◑ Ask a question" + "\u0007",
                ),
            )
        }
        assertNull(scanner.detectPrompt(), "a spinner is not a question")
    }

    @Test
    fun the_question_wins_over_its_own_options() {
        val scanner = ScreenScanner(60 to 8)
        scanner.feed(
            frame(
                "Do you want to proceed?",
                "❯ 1. Yes",
                "  2. No",
            ),
        )
        assertEquals("Do you want to proceed?", scanner.detectPrompt()?.line)
    }

    @Test
    fun escape_sequences_split_across_reads_do_not_leak_into_the_text() {
        val scanner = ScreenScanner(40 to 6)
        val whole = frame("Do you want to proceed?", "❯ 1. Yes")
        val cut = whole.length / 2
        scanner.feed(whole.substring(0, cut))
        scanner.feed(whole.substring(cut))
        val lines = scanner.screenLines()
        assertTrue(
            lines.none { it.contains(ESC) || Regex("""\d+[A-Za-z]$""").containsMatchIn(it) && it.length < 4 },
            "no escape debris in $lines",
        )
        assertEquals("Do you want to proceed?", scanner.detectPrompt()?.line)
    }

    @Test
    fun a_cleared_screen_drops_the_prompt() {
        val scanner = ScreenScanner(40 to 6)
        scanner.feed(frame("Do you want to proceed?", "❯ 1. Yes"))
        assertNotNull(scanner.detectPrompt())
        scanner.feed(frame("Working on it…"))
        assertNull(scanner.detectPrompt())
    }

    @Test
    fun resizing_rerenders_at_the_new_width() {
        val scanner = ScreenScanner(40 to 6)
        scanner.resizeTo(100 to 20)
        scanner.feed(frame("Do you want to proceed?"))
        assertEquals("Do you want to proceed?", scanner.detectPrompt()?.line)
        assertEquals(20, scanner.screenLines().size)
    }

    @Test
    fun a_missing_or_nonsense_size_falls_back_to_eighty_by_twentyfour() {
        val scanner = ScreenScanner(null)
        assertEquals(24, scanner.screenLines().size)
        scanner.resizeTo(0 to 0)
        assertEquals(24, scanner.screenLines().size)
    }
}

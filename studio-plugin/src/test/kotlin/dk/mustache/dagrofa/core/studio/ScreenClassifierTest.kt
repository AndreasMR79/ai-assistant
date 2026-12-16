package dk.mustache.dagrofa.core.studio

import dk.mustache.dagrofa.core.ai.wire.actors.ActorStatus
import dk.mustache.dagrofa.core.ai.wire.asks.AskTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScreenClassifierTest {

    @Test
    fun `a working agent reports thinking and raises no ask`() {
        val screen = ScreenClassifier.classify(
            """
            > refactor the terminal key encoder
            ✳ Thinking... (12s * esc to interrupt)
            """.trimIndent(),
        )
        assertEquals(ActorStatus.THINKING, screen.status)
        assertNull(screen.ask)
    }

    @Test
    fun `an option prompt becomes a tier 2 ask carrying its options`() {
        val screen = ScreenClassifier.classify(
            """
            Edit file src/main.kt?
            ❯ 1. Yes
              2. Yes, and don't ask again this session
              3. No, and tell Claude what to do differently
            """.trimIndent(),
        )
        assertEquals(ActorStatus.WAITING, screen.status)
        val ask = screen.ask
        assertTrue(ask != null, "expected an ask")
        assertEquals(AskTier.TIER_2_BLOCKING, ask.tier)
        assertEquals(
            listOf(
                "Yes",
                "Yes, and don't ask again this session",
                "No, and tell Claude what to do differently",
            ),
            ask.options,
        )
    }

    @Test
    fun `the question is the line above the options, not the selected option`() {
        val screen = ScreenClassifier.classify(
            """
            ╭──────────────────────────────────────────────╮
            │ Claude has written up a plan. Proceed?       │
            │ ❯ 1. Submit answers                          │
            │   2. Keep planning                           │
            ╰──────────────────────────────────────────────╯
            """.trimIndent(),
        )
        assertEquals("Claude has written up a plan. Proceed?", screen.ask?.question)
        assertEquals(listOf("Submit answers", "Keep planning"), screen.ask?.options)
    }

    @Test
    fun `an option prompt carries the question it was asked under`() {
        val screen = ScreenClassifier.classify(
            """
            Edit file src/main.kt?
            ❯ 1. Yes
              2. No
            """.trimIndent(),
        )
        assertEquals("Edit file src/main.kt?", screen.ask?.question)
    }

    @Test
    fun `terminal chrome under the prompt is never mistaken for the question`() {
        val screen = ScreenClassifier.classify(
            """
            Do you want to proceed?
            ? for shortcuts
            ❯ 1. Yes
              2. No
            """.trimIndent(),
        )
        assertEquals("Do you want to proceed?", screen.ask?.question)
    }

    @Test
    fun `a yes-no prompt with no options is its own question`() {
        val screen = ScreenClassifier.classify(
            """
            Applying 3 patches.
            Overwrite build.gradle.kts? (y/n)
            """.trimIndent(),
        )
        assertEquals(ActorStatus.WAITING, screen.status)
        assertEquals("Overwrite build.gradle.kts? (y/n)", screen.ask?.question)
    }

    @Test
    fun `a permission prompt escalates to tier 1`() {
        val screen = ScreenClassifier.classify(
            """
            [Claude] permission needed: run a shell command
            Do you want to proceed?
            ❯ 1. Yes
              2. No
            """.trimIndent(),
        )
        assertEquals(ActorStatus.WAITING, screen.status)
        assertEquals(AskTier.TIER_1_INTERRUPT, screen.ask?.tier)
    }

    @Test
    fun `a destructive command escalates to tier 1`() {
        val screen = ScreenClassifier.classify(
            """
            Claude wants to run: rm -rf build
            Do you want to proceed?
            ❯ 1. Yes
              2. No
            """.trimIndent(),
        )
        assertEquals(AskTier.TIER_1_INTERRUPT, screen.ask?.tier)
    }

    @Test
    fun `a working agent never reports waiting even with a prompt on screen`() {
        val screen = ScreenClassifier.classify(
            """
            Do you want to proceed?
            ❯ 1. Yes
            ✳ Working... (3s * esc to interrupt)
            """.trimIndent(),
        )
        assertEquals(ActorStatus.THINKING, screen.status)
        assertNull(screen.ask)
    }

    @Test
    fun `ordinary output is idle`() {
        val screen = ScreenClassifier.classify(
            """
            BUILD SUCCESSFUL in 2s
            42 actionable tasks: 3 executed
            """.trimIndent(),
        )
        assertEquals(ActorStatus.IDLE, screen.status)
        assertNull(screen.ask)
    }

    @Test
    fun `an empty screen is idle`() {
        val screen = ScreenClassifier.classify("")
        assertEquals(ActorStatus.IDLE, screen.status)
        assertNull(screen.ask)
    }
}

package dk.mustache.dagrofa.core.studio

import dk.mustache.dagrofa.core.ai.wire.asks.Ask
import dk.mustache.dagrofa.core.ai.wire.asks.AskTier
import dk.mustache.dagrofa.core.ai.wire.ids.ActorId
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class AskKeystrokeTest {

    private fun ask(options: List<String>) = Ask(
        id = "ask-1",
        actorId = ActorId("studio-42"),
        tier = AskTier.TIER_2_BLOCKING,
        question = "Edit file?",
        options = options,
        blocksAction = true,
        createdAt = Instant.fromEpochMilliseconds(0),
    )

    @Test
    fun `an option answers with its index and no newline`() {
        val target = ask(listOf("Yes", "Yes, and don't ask again", "No"))
        assertEquals(Keystroke("1", execute = false), AskKeystroke.forAnswer(target, "Yes"))
        assertEquals(
            Keystroke("2", execute = false),
            AskKeystroke.forAnswer(target, "Yes, and don't ask again"),
        )
        assertEquals(Keystroke("3", execute = false), AskKeystroke.forAnswer(target, "No"))
    }

    @Test
    fun `free text is sent as a typed line`() {
        assertEquals(
            Keystroke("use kotlinx instead", execute = true),
            AskKeystroke.forAnswer(ask(emptyList()), "use kotlinx instead"),
        )
    }

    @Test
    fun `an answer that is not one of the options is typed, not indexed`() {
        assertEquals(
            Keystroke("something else", execute = true),
            AskKeystroke.forAnswer(ask(listOf("Yes", "No")), "something else"),
        )
    }

    @Test
    fun `option matching ignores case`() {
        assertEquals(
            Keystroke("2", execute = false),
            AskKeystroke.forAnswer(ask(listOf("Yes", "No")), "no"),
        )
    }

    @Test
    fun `past the ninth option there is no single keystroke, so it is typed`() {
        val many = (1..12).map { "option $it" }
        assertEquals(
            Keystroke("option 10", execute = true),
            AskKeystroke.forAnswer(ask(many), "option 10"),
        )
    }
}

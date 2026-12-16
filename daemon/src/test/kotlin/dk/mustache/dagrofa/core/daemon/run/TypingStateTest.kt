package dk.mustache.dagrofa.core.daemon.run

import dk.mustache.dagrofa.core.ai.wire.actors.ActorKind
import dk.mustache.dagrofa.core.ai.wire.actors.ActorStatus
import dk.mustache.dagrofa.core.ai.wire.events.payloads.ActorStatusPayload
import dk.mustache.dagrofa.core.ai.wire.ids.ActorId
import dk.mustache.dagrofa.core.daemon.daemonJson
import dk.mustache.dagrofa.core.daemon.supervisor.Actor
import dk.mustache.dagrofa.core.daemon.supervisor.ActorLifecycle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TypingStateTest {
    @Test
    fun output_right_after_a_keystroke_is_the_input_box_redrawing() {
        assertTrue(isTypingEcho(nowMs = 10_050, lastUserInputMs = 10_000))
        assertTrue(isTypingEcho(nowMs = 11_200, lastUserInputMs = 10_000))
    }

    @Test
    fun output_long_after_the_last_keystroke_is_the_model_working() {
        assertFalse(isTypingEcho(nowMs = 11_201, lastUserInputMs = 10_000))
        assertFalse(isTypingEcho(nowMs = 90_000, lastUserInputMs = 10_000))
    }

    @Test
    fun with_no_keystroke_yet_nothing_is_an_echo() {
        assertFalse(isTypingEcho(nowMs = 10_000, lastUserInputMs = 0L))
    }

    @Test
    fun a_whole_typed_line_of_output_never_counts_as_thinking() {
        var lastInput = 0L
        for (keystroke in 1..40) {
            val at = 1_000L + keystroke * 120L
            lastInput = at
            val echoAt = at + 5
            assertTrue(
                isTypingEcho(echoAt, lastInput),
                "the redraw at ${echoAt}ms is the user typing, not the agent",
            )
        }
    }

    @Test
    fun pressing_enter_closes_the_echo_window_at_once() {
        assertEquals(Long.MAX_VALUE, writingQuietFor(nowMs = 50_000, lastUserInputMs = 0L))
        assertFalse(isTypingEcho(nowMs = 50_000, lastUserInputMs = 0L))
    }

    @Test
    fun a_writer_who_walks_away_is_measured_from_the_last_keystroke() {
        assertEquals(3_000L, writingQuietFor(nowMs = 13_000, lastUserInputMs = 10_000))
    }

    @Test
    fun a_writer_demotes_to_waiting_when_an_ask_is_open() {
        assertEquals(ActorLifecycle.WAITING, demotedLifecycle(askOpen = true))
        assertEquals(ActorStatus.WAITING, demotedStatus(askOpen = true))
        assertEquals(ActorLifecycle.IDLE, demotedLifecycle(askOpen = false))
    }

    @Test
    fun typing_while_the_model_streams_leaves_it_thinking() {
        assertFalse(writingOutranks(ActorLifecycle.THINKING, askOpen = false))
        assertTrue(writingOutranks(ActorLifecycle.IDLE, askOpen = false))
        assertTrue(writingOutranks(ActorLifecycle.WRITING, askOpen = false))
    }

    @Test
    fun typing_an_answer_leaves_an_open_ask_reading_needs_input() {
        assertFalse(writingOutranks(ActorLifecycle.WAITING, askOpen = true))
        assertFalse(writingOutranks(ActorLifecycle.IDLE, askOpen = true))
    }

    @Test
    fun writing_is_its_own_lifecycle_and_status() {
        assertTrue(ActorLifecycle.entries.any { it.name == "WRITING" })
        assertTrue(ActorStatus.entries.any { it.name == "WRITING" })
    }

    @Test
    fun an_open_ask_still_gets_a_keystroke_beat_so_the_alarm_can_see_it() {
        assertTrue(typingBeatDue(askOpen = true, nowMs = 10_000, lastBeatMs = 0L))
        assertTrue(typingBeatDue(askOpen = true, nowMs = 12_000, lastBeatMs = 10_000))
    }

    @Test
    fun keystroke_beats_are_throttled_rather_than_one_per_key() {
        assertFalse(typingBeatDue(askOpen = true, nowMs = 10_500, lastBeatMs = 10_000))
        assertFalse(typingBeatDue(askOpen = true, nowMs = 11_999, lastBeatMs = 10_000))
    }

    @Test
    fun with_no_ask_open_the_writing_status_carries_the_typing_itself() {
        assertFalse(typingBeatDue(askOpen = false, nowMs = 50_000, lastBeatMs = 0L))
    }

    @Test
    fun the_status_event_of_a_typed_answer_carries_the_keystroke_time() {
        val event = statusEvent(
            actor = Actor(
                id = ActorId("act-1"),
                kind = ActorKind.AGENT,
                projectId = "dagrofa-core",
                name = "claude",
                command = listOf("claude"),
            ),
            status = ActorStatus.WAITING,
            note = "you are typing an answer",
            typingAtMs = 10_000L,
        )
        val payload = daemonJson.decodeFromJsonElement(ActorStatusPayload.serializer(), event.payload)
        assertEquals(ActorStatus.WAITING, payload.status)
        assertEquals(10_000L, payload.typingAtMs)
    }
}

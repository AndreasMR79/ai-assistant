package dk.mustache.dagrofa.core.daemon.run

import dk.mustache.dagrofa.core.ai.wire.actors.ActorKind
import dk.mustache.dagrofa.core.ai.wire.asks.AskTier
import dk.mustache.dagrofa.core.ai.wire.events.EventType
import dk.mustache.dagrofa.core.ai.wire.events.payloads.AskAnsweredPayload
import dk.mustache.dagrofa.core.ai.wire.events.payloads.AskPayload
import dk.mustache.dagrofa.core.ai.wire.events.payloads.PromptSentPayload
import dk.mustache.dagrofa.core.ai.wire.ids.ActorId
import dk.mustache.dagrofa.core.daemon.daemonJson
import dk.mustache.dagrofa.core.daemon.supervisor.Actor
import dk.mustache.dagrofa.core.daemon.supervisor.ActorLifecycle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import dk.mustache.dagrofa.core.ai.wire.actors.ActorStatus
import dk.mustache.dagrofa.core.ai.wire.events.payloads.ActorStatusPayload

class RunSupervisorEventsTest {

    private val sampleActor = Actor(
        id = ActorId("act-42"),
        kind = ActorKind.AGENT,
        projectId = "demo",
        name = "claude",
        command = listOf("claude"),
        pid = 4242L,
        lifecycle = ActorLifecycle.IDLE,
    )

    @Test
    fun start_event_carries_actor_identity_and_project() {
        val event = startEvent(sampleActor)
        assertEquals(EventType.ACTOR_START, event.type)
        assertEquals("act-42", event.actorId?.value)
        assertEquals(ActorKind.AGENT, event.actorKind)
        assertEquals("demo", event.projectId?.value)
        assertNotNull(event.summary)
        assertTrue("claude" in event.summary!!, "summary must mention the actor name")
        assertTrue("4242" in event.summary!!, "summary must mention the pid for the cockpit's activity feed")
    }

    @Test
    fun stop_event_carries_exit_code_in_summary() {
        val event = stopEvent(sampleActor, exitCode = 137)
        assertEquals(EventType.ACTOR_STOP, event.type)
        assertEquals("act-42", event.actorId?.value)
        assertNotNull(event.summary)
        assertTrue("137" in event.summary!!, "summary must surface the exit code")
    }

    @Test
    fun stop_event_with_reason_surfaces_both_the_reason_and_a_sentinel_exit_code() {
        val event = stopEvent(sampleActor, exitCode = -1, reason = "supervisor JVM signalled to shut down")
        assertEquals(EventType.ACTOR_STOP, event.type)
        assertNotNull(event.summary)
        assertTrue(
            "supervisor JVM signalled to shut down" in event.summary!!,
            "summary must include the reason text so the activity feed can be honest",
        )
        assertTrue("-1" in event.summary!!, "summary must still surface the sentinel exit code")
    }

    @Test
    fun ask_event_round_trips_tier_and_question_payload() {
        val event = askEvent(sampleActor, AskTier.TIER_1_INTERRUPT, "rm -rf data/?")
        assertEquals(EventType.ASK_RAISED, event.type)
        assertEquals("act-42", event.actorId?.value)
        assertEquals(ActorKind.AGENT, event.actorKind)
        val payload = daemonJson.decodeFromJsonElement(AskPayload.serializer(), event.payload)
        assertEquals(AskTier.TIER_1_INTERRUPT, payload.tier)
        assertEquals("rm -rf data/?", payload.question)
        assertEquals("rm -rf data/?", event.summary, "short questions land in the summary verbatim")
    }

    @Test
    fun ask_event_summary_is_clipped_to_120_chars() {
        val long = "y".repeat(300)
        val event = askEvent(sampleActor, AskTier.TIER_2_BLOCKING, long)
        assertEquals(120, event.summary!!.length, "summary must be capped at 120 chars")
    }

    @Test
    fun status_event_carries_the_human_note() {
        val event = statusEvent(sampleActor, ActorStatus.IDLE, "idle — no output for 142s")
        assertEquals(EventType.ACTOR_STATUS, event.type)
        assertEquals("act-42", event.actorId?.value)
        assertEquals("idle — no output for 142s", event.summary)
    }

    @Test
    fun status_event_carries_a_machine_readable_status() {
        val idle = daemonJson.decodeFromJsonElement(
            ActorStatusPayload.serializer(),
            statusEvent(sampleActor, ActorStatus.IDLE, "idle — no output for 142s").payload,
        )
        assertEquals(ActorStatus.IDLE, idle.status)

        val waiting = daemonJson.decodeFromJsonElement(
            ActorStatusPayload.serializer(),
            statusEvent(sampleActor, ActorStatus.WAITING, "waiting for an answer").payload,
        )
        assertEquals(ActorStatus.WAITING, waiting.status)
    }

    @Test
    fun thinking_event_carries_actor_identity_and_a_minimal_summary() {
        val event = thinkingEvent(sampleActor)
        assertEquals(EventType.ACTOR_THINKING, event.type)
        assertEquals("act-42", event.actorId?.value)
        assertEquals("demo", event.projectId?.value)
        assertEquals("thinking", event.summary)
    }

    @Test
    fun prompt_sent_event_carries_the_user_line_as_summary() {
        val event = promptSentEvent(sampleActor, "  fix the failing test  ")
        assertEquals(EventType.PROMPT_SENT, event.type)
        assertEquals("act-42", event.actorId?.value)
        assertEquals("fix the failing test", event.summary)
    }

    @Test
    fun prompt_sent_event_caps_summary_at_120_and_keeps_240_chars_of_payload_text() {
        val long = "x".repeat(500)
        val event = promptSentEvent(sampleActor, long)
        assertEquals(120, event.summary!!.length)
        assertEquals(240, promptTextOf(event).length)
    }

    @Test
    fun prompt_sent_event_carries_the_full_line_in_its_payload() {
        val event = promptSentEvent(sampleActor, "  fix the failing test  ")
        assertEquals("fix the failing test", promptTextOf(event))
    }

    @Test
    fun collect_user_lines_emits_per_newline_and_drops_empty_lines() {
        val captured = mutableListOf<String>()
        val buffer = StringBuilder()
        val bytes = "hello world\nsecond prompt\n\n".toByteArray(Charsets.UTF_8)
        collectUserLines(bytes, bytes.size, buffer) { captured += it }
        assertEquals(listOf("hello world", "second prompt"), captured)
        assertEquals(0, buffer.length, "buffer must be empty after a trailing newline")
    }

    @Test
    fun collect_user_lines_strips_ansi_arrow_keys_before_emitting() {
        val captured = mutableListOf<String>()
        val buffer = StringBuilder()
        val withArrows = "hi[Athere\n".toByteArray(Charsets.UTF_8)
        collectUserLines(withArrows, withArrows.size, buffer) { captured += it }
        assertEquals(listOf("hithere"), captured)
    }

    @Test
    fun collect_user_lines_holds_partial_lines_across_chunks() {
        val captured = mutableListOf<String>()
        val buffer = StringBuilder()
        val firstChunk = "hello ".toByteArray(Charsets.UTF_8)
        collectUserLines(firstChunk, firstChunk.size, buffer) { captured += it }
        assertTrue(captured.isEmpty(), "no emit until the newline arrives")
        val secondChunk = "world\n".toByteArray(Charsets.UTF_8)
        collectUserLines(secondChunk, secondChunk.size, buffer) { captured += it }
        assertEquals(listOf("hello world"), captured)
    }

    @Test
    fun collect_user_lines_drops_sgr_mouse_reports_and_keeps_the_typed_prompt() {
        val captured = mutableListOf<String>()
        val buffer = StringBuilder()
        val mouse = "\u001B[<35;49;10M\u001B[<35;47;10M"
        val bytes = "${mouse}fix the login bug\n".toByteArray(Charsets.UTF_8)
        collectUserLines(bytes, bytes.size, buffer) { captured += it }
        assertEquals(listOf("fix the login bug"), captured)
    }

    @Test
    fun collect_user_lines_survives_a_flood_of_mouse_reports_before_the_prompt() {
        val captured = mutableListOf<String>()
        val buffer = StringBuilder()
        val flood = "\u001B[<35;49;10M".repeat(400)
        val bytes = "${flood}ship it\n".toByteArray(Charsets.UTF_8)
        collectUserLines(bytes, bytes.size, buffer) { captured += it }
        assertEquals(listOf("ship it"), captured)
    }

    @Test
    fun strip_ansi_leaves_ordinary_bracketed_prose_alone() {
        assertEquals("see [note] and arr[0]", stripAnsi("see [note] and arr[0]"))
    }

    @Test
    fun ask_answered_event_carries_the_answer_the_user_typed() {
        val event = askAnsweredEvent(sampleActor, "4")
        assertEquals(EventType.ASK_ANSWERED, event.type)
        assertEquals("4", answerOf(event))
        assertEquals("4", event.summary)
    }

    @Test
    fun ask_answered_event_without_a_captured_line_falls_back_to_the_actor_note() {
        val event = askAnsweredEvent(sampleActor, null)
        assertEquals(null, answerOf(event))
        assertEquals("claude answered prompt", event.summary)
    }

    private fun promptTextOf(event: dk.mustache.dagrofa.core.ai.wire.events.Event): String =
        daemonJson.decodeFromJsonElement(PromptSentPayload.serializer(), event.payload).text

    private fun answerOf(event: dk.mustache.dagrofa.core.ai.wire.events.Event): String? =
        daemonJson.decodeFromJsonElement(AskAnsweredPayload.serializer(), event.payload).answer
}

package dk.mustache.dagrofa.core.studio

import dk.mustache.dagrofa.core.ai.wire.actors.ActorKind
import dk.mustache.dagrofa.core.ai.wire.actors.ActorStatus
import dk.mustache.dagrofa.core.ai.wire.asks.AskTier
import dk.mustache.dagrofa.core.ai.wire.events.Event
import dk.mustache.dagrofa.core.ai.wire.events.EventType
import dk.mustache.dagrofa.core.ai.wire.events.payloads.ActorStartPayload
import dk.mustache.dagrofa.core.ai.wire.events.payloads.ActorStatusPayload
import dk.mustache.dagrofa.core.ai.wire.events.payloads.AskPayload
import dk.mustache.dagrofa.core.ai.wire.ids.ActorId
import dk.mustache.dagrofa.core.ai.wire.ids.ProjectId
import kotlinx.datetime.Clock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal object CadenceEvents {

    private val idePid: Long = ProcessHandle.current().pid()

    fun actorStart(
        actorId: String,
        projectSlug: String?,
        agent: AgentProcess,
        workingDirectory: String?,
    ): Event = event(
        actorId = actorId,
        projectSlug = projectSlug,
        type = EventType.ACTOR_START,
        payload = cadenceJson.encodeToJsonElement(
            ActorStartPayload.serializer(),
            ActorStartPayload(
                pid = agent.pid,
                cwd = workingDirectory,
                cmd = agent.commandLine,
                supervisorPid = idePid,
            ),
        ),
        summary = agent.label,
    )

    fun actorStatus(actorId: String, projectSlug: String?, status: ActorStatus, step: String?): Event =
        event(
            actorId = actorId,
            projectSlug = projectSlug,
            type = EventType.ACTOR_STATUS,
            payload = cadenceJson.encodeToJsonElement(
                ActorStatusPayload.serializer(),
                ActorStatusPayload(status),
            ),
            summary = step,
        )

    fun actorStop(actorId: String, projectSlug: String?): Event = event(
        actorId = actorId,
        projectSlug = projectSlug,
        type = EventType.ACTOR_STOP,
        payload = JsonObject(emptyMap()),
        summary = null,
    )

    fun askRaised(
        actorId: String,
        projectSlug: String?,
        tier: AskTier,
        question: String,
        options: List<String>,
    ): Event = event(
        actorId = actorId,
        projectSlug = projectSlug,
        type = EventType.ASK_RAISED,
        payload = cadenceJson.encodeToJsonElement(
            AskPayload.serializer(),
            AskPayload(tier = tier, question = question, options = options),
        ),
        summary = question,
    )

    fun askAnswered(actorId: String, askId: String, answer: String): Event = Event(
        ts = Clock.System.now(),
        actorId = ActorId(actorId),
        type = EventType.ASK_ANSWERED,
        payload = JsonObject(
            mapOf(
                "askId" to JsonPrimitive(askId),
                "answer" to JsonPrimitive(answer),
            ),
        ),
        summary = "answered: ${answer.take(60)}",
    )

    fun encode(event: Event): String = cadenceJson.encodeToString(Event.serializer(), event)

    private fun event(
        actorId: String,
        projectSlug: String?,
        type: EventType,
        payload: JsonElement,
        summary: String?,
    ): Event = Event(
        ts = Clock.System.now(),
        actorId = ActorId(actorId),
        actorKind = ActorKind.AGENT,
        projectId = projectSlug?.let { ProjectId(it) },
        type = type,
        payload = payload,
        summary = summary,
    )
}

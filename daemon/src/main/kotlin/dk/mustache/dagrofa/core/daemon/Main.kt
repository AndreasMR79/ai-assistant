package dk.mustache.dagrofa.core.daemon

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.main
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.multiple
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.required
import dk.mustache.dagrofa.core.ai.wire.actors.ActorKind
import dk.mustache.dagrofa.core.ai.wire.asks.AskTier
import dk.mustache.dagrofa.core.ai.wire.events.Event
import dk.mustache.dagrofa.core.ai.wire.events.EventType
import dk.mustache.dagrofa.core.ai.wire.events.payloads.AskPayload
import dk.mustache.dagrofa.core.ai.wire.ids.ActorId
import dk.mustache.dagrofa.core.ai.wire.ids.ProjectId
import dk.mustache.dagrofa.core.ai.wire.ids.TaskId
import dk.mustache.dagrofa.core.daemon.ipc.DaemonClient
import dk.mustache.dagrofa.core.daemon.ipc.DaemonRequest
import dk.mustache.dagrofa.core.daemon.ipc.DaemonServer
import dk.mustache.dagrofa.core.daemon.ipc.ListResponse
import dk.mustache.dagrofa.core.daemon.ipc.SimpleResponse
import dk.mustache.dagrofa.core.daemon.ipc.daemonIpcJson
import dk.mustache.dagrofa.core.daemon.run.RunSupervisor
import kotlinx.datetime.Clock
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    Cadence()
        .subcommands(
            RunCommand(),
            DaemonCommand(),
            ListCommand(),
            StopCommand(),
            EmitCommand(),
            AttachCommand(),
        )
        .main(args)
}

private class Cadence : CliktCommand() {
    override fun run() = Unit
}

private class RunCommand : CliktCommand() {
    private val kind by option("--kind", help = "agent | process").required()
    private val project by option("--project", help = "project slug").required()
    private val name by option("--name", help = "display name; defaults to the executable")
    private val command by argument(
        name = "command",
        help = "the command to supervise (everything after --)",
    ).multiple(required = true)

    override fun run() {
        val actorKind = when (kind.lowercase()) {
            "agent" -> ActorKind.AGENT
            "process" -> ActorKind.PROCESS
            else -> {
                echo("--kind must be 'agent' or 'process'", err = true)
                exitProcess(2)
            }
        }
        exitProcess(RunSupervisor(DaemonConfig.load()).run(actorKind, project, name, command))
    }
}

private class DaemonCommand : CliktCommand() {
    override fun run() {
        DaemonServer(DaemonConfig.load()).run()
    }
}

private class ListCommand : CliktCommand() {
    override fun run() {
        val response = DaemonClient.request(DaemonRequest.ListActors) ?: noDaemon()
        val list = daemonIpcJson.decodeFromString(ListResponse.serializer(), response)
        if (list.actors.isEmpty()) {
            echo("no actors are being supervised")
        } else {
            list.actors.forEach { a ->
                echo("${a.id}\t${a.kind}\t${a.project}\t${a.name}\tpid=${a.pid}\t${a.status}")
            }
        }
    }
}

private class StopCommand : CliktCommand() {
    private val actorId by argument(name = "actor-id")

    override fun run() {
        val response = DaemonClient.request(DaemonRequest.Stop(actorId)) ?: noDaemon()
        val result = daemonIpcJson.decodeFromString(SimpleResponse.serializer(), response)
        echo(result.message)
        if (!result.ok) exitProcess(1)
    }
}

private class EmitCommand : CliktCommand() {
    private val type by argument(name = "type", help = "ask | done")
    private val actor by option("--actor", help = "actor id (for ask)")
    private val tier by option("--tier", help = "1 | 2 | 3").default("2")
    private val question by option("--question", help = "the ask question")
    private val task by option("--task", help = "task id (for done)")
    private val project by option("--project", help = "project slug").default("unknown")

    override fun run() {
        val event = when (type.lowercase()) {
            "ask" -> {
                val actorId = actor ?: failWith("--actor is required for `emit ask`")
                val q = question ?: failWith("--question is required for `emit ask`")
                Event(
                    ts = Clock.System.now(),
                    actorId = ActorId(actorId),
                    projectId = ProjectId(project),
                    type = EventType.ASK_RAISED,
                    payload = daemonJson.encodeToJsonElement(
                        AskPayload.serializer(),
                        AskPayload(tier = parseTier(tier), question = q),
                    ),
                    summary = q.take(120),
                )
            }
            "done" -> {
                val taskId = task ?: failWith("--task is required for `emit done`")
                Event(
                    ts = Clock.System.now(),
                    taskId = TaskId(taskId),
                    projectId = ProjectId(project),
                    type = EventType.TASK_DONE,
                    summary = "task $taskId done",
                )
            }
            else -> failWith("emit type must be 'ask' or 'done'")
        }
        val eventJson = daemonJson.encodeToString(Event.serializer(), event)
        val response = DaemonClient.request(DaemonRequest.Emit(eventJson)) ?: noDaemon()
        val result = daemonIpcJson.decodeFromString(SimpleResponse.serializer(), response)
        echo(result.message)
        if (!result.ok) exitProcess(1)
    }

    private fun parseTier(raw: String): AskTier = when (raw.trim()) {
        "1" -> AskTier.TIER_1_INTERRUPT
        "3" -> AskTier.TIER_3_INFO
        else -> AskTier.TIER_2_BLOCKING
    }

    private fun failWith(message: String): Nothing {
        echo(message, err = true)
        exitProcess(2)
    }
}

private class AttachCommand : CliktCommand() {
    private val actorId by argument(name = "actor-id")

    override fun run() {
        echo(
            "`cadence attach` is not available in v1: a supervised pty is bound to the " +
                "terminal of the `cadence run` that started it (actor: $actorId). " +
                "Reattaching a pty across processes is planned for a later installment.",
            err = true,
        )
        exitProcess(1)
    }
}

private fun CliktCommand.noDaemon(): Nothing {
    echo("no daemon is running — start one with `dagrofa-ai daemon`", err = true)
    exitProcess(1)
}

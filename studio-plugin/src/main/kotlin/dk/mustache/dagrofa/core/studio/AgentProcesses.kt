package dk.mustache.dagrofa.core.studio

import dk.mustache.dagrofa.core.ai.defaultCliTargets
import dk.mustache.dagrofa.core.cli.CliTarget
import dk.mustache.dagrofa.core.cli.matchesProcess
import kotlin.streams.asSequence

internal data class AgentProcess(
    val pid: Long,
    val targetId: String,
    val label: String,
    val commandLine: String,
    val supervised: Boolean = false,
)

internal object AgentProcesses {

    private val targets: List<CliTarget> =
        defaultCliTargets().filter { it.isAgent && it.id != "claude-app" }

    fun findUnder(shellPid: Long): AgentProcess? {
        val root = ProcessHandle.of(shellPid).orElse(null) ?: return null
        val handles = sequenceOf(root) + root.descendants().asSequence()
        val found = handles.mapNotNull { handle -> match(handle)?.let { handle to it } }.firstOrNull()
            ?: return null
        val (handle, agent) = found
        return agent.copy(supervised = supervisedUnder(handle, shellPid))
    }

    private fun supervisedUnder(agent: ProcessHandle, shellPid: Long): Boolean {
        var current = agent.parent().orElse(null)
        while (current != null && current.pid() != shellPid) {
            val info = current.info()
            val arguments = info.arguments().orElse(emptyArray()).toList()
            if (CadenceCli.isSupervisorProcess(info.command().orElse(""), arguments)) return true
            current = current.parent().orElse(null)
        }
        return false
    }

    fun isUnder(pid: Long, ancestorPid: Long): Boolean {
        var current = ProcessHandle.of(pid).orElse(null)
        while (current != null) {
            if (current.pid() == ancestorPid) return true
            current = current.parent().orElse(null)
        }
        return false
    }

    fun isAlive(pid: Long): Boolean =
        ProcessHandle.of(pid).map { it.isAlive }.orElse(false)

    private fun match(handle: ProcessHandle): AgentProcess? {
        val info = handle.info()
        val command = info.command().orElse("")
        if (command.isBlank()) return null
        val arguments = info.arguments().orElse(emptyArray()).toList()
        val target = targets.firstOrNull { it.matchesProcess(command, arguments) } ?: return null
        return AgentProcess(
            pid = handle.pid(),
            targetId = target.id,
            label = target.label,
            commandLine = "$command ${arguments.joinToString(" ")}".trim(),
        )
    }
}

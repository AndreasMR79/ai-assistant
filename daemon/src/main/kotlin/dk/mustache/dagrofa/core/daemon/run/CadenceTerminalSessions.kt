package dk.mustache.dagrofa.core.daemon.run

import dk.mustache.dagrofa.core.ai.terminal.TerminalActorKind
import dk.mustache.dagrofa.core.ai.terminal.TerminalLaunchSpec
import dk.mustache.dagrofa.core.ai.terminal.TerminalSession
import dk.mustache.dagrofa.core.ai.terminal.TerminalSessionFactory
import dk.mustache.dagrofa.core.ai.terminal.TerminalSessionState
import dk.mustache.dagrofa.core.ai.wire.actors.ActorKind
import dk.mustache.dagrofa.core.daemon.DaemonConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger

object CadenceTerminalSessionFactory : TerminalSessionFactory {
    override val available: Boolean = true
    override val unavailableReason: String? = null

    private val threadCounter = AtomicInteger(0)

    override fun launch(
        spec: TerminalLaunchSpec,
        onOutput: (ByteArray, Int) -> Unit,
    ): TerminalSession {
        val transport = EmbeddedTransport(
            columns = spec.columns,
            rows = spec.rows,
            sink = onOutput,
        )
        val session = CadenceTerminalSession(transport)
        val worker = Thread({
            try {
                val exitCode = RunSupervisor(DaemonConfig.load()).run(
                    kind = when (spec.kind) {
                        TerminalActorKind.AGENT -> ActorKind.AGENT
                        TerminalActorKind.PROCESS -> ActorKind.PROCESS
                    },
                    projectSlug = spec.projectSlug,
                    displayName = spec.displayName,
                    command = spec.command,
                    workingDirectory = spec.workingDirectory,
                    transport = transport,
                    onActorReady = { actor -> session.markRunning(actor.id.value, actor.pid) },
                )
                session.markExited(exitCode)
            } catch (e: Throwable) {
                session.markFailed(e.message ?: e::class.simpleName ?: "supervision failed")
            }
        }, "cadence-embedded-terminal-${threadCounter.incrementAndGet()}")
        worker.isDaemon = true
        session.attachWorker(worker)
        worker.start()
        return session
    }
}

private class CadenceTerminalSession(
    private val transport: EmbeddedTransport,
) : TerminalSession {
    private val backing = MutableStateFlow<TerminalSessionState>(TerminalSessionState.Starting)
    override val state: StateFlow<TerminalSessionState> = backing.asStateFlow()

    private var worker: Thread? = null

    fun attachWorker(thread: Thread) {
        worker = thread
    }

    fun markRunning(actorId: String, pid: Long) {
        backing.value = TerminalSessionState.Running(actorId, pid)
    }

    fun markExited(exitCode: Int) {
        backing.value = TerminalSessionState.Exited(exitCode)
    }

    fun markFailed(reason: String) {
        backing.value = TerminalSessionState.Failed(reason)
    }

    override fun send(bytes: ByteArray) {
        transport.write(bytes)
    }

    override fun resize(columns: Int, rows: Int) {
        transport.resize(columns, rows)
    }

    override fun close() {
        transport.destroy()
    }
}

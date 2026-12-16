package dk.mustache.dagrofa.core.daemon.run

import dk.mustache.dagrofa.core.ai.terminal.TerminalActorKind
import dk.mustache.dagrofa.core.ai.terminal.TerminalLaunchSpec
import dk.mustache.dagrofa.core.ai.terminal.TerminalSessionState
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EmbeddedTerminalSessionTest {

    @Test
    fun embedded_session_streams_output_forwards_input_and_reports_exit() {
        val sink = StringBuilder()
        val session = CadenceTerminalSessionFactory.launch(
            TerminalLaunchSpec(
                projectSlug = "embedded-terminal-test",
                command = listOf("sh", "-c", "echo ready; read line; echo \"got:\$line\"; exit 3"),
                kind = TerminalActorKind.PROCESS,
                displayName = "embedded-probe",
                columns = 100,
                rows = 30,
            ),
        ) { bytes, length ->
            synchronized(sink) { sink.append(String(bytes, 0, length, Charsets.UTF_8)) }
        }

        try {
            assertTrue(
                awaitUntil { session.state.value is TerminalSessionState.Running },
                "session never reached Running; state=${session.state.value}",
            )
            val running = session.state.value as TerminalSessionState.Running
            assertTrue(running.pid > 0, "Running state must carry the child pid")
            assertTrue(running.actorId.isNotBlank(), "Running state must carry an actor id")

            assertTrue(
                awaitUntil { synchronized(sink) { sink.contains("ready") } },
                "child output never reached the sink; sink=${sink.snapshot()}",
            )

            session.send("typed-into-cockpit\n".toByteArray(Charsets.UTF_8))
            assertTrue(
                awaitUntil { synchronized(sink) { sink.contains("got:typed-into-cockpit") } },
                "keystrokes never reached the child; sink=${sink.snapshot()}",
            )

            assertTrue(
                awaitUntil { session.state.value is TerminalSessionState.Exited },
                "session never reached Exited; state=${session.state.value}",
            )
            assertEquals(3, (session.state.value as TerminalSessionState.Exited).exitCode)
        } finally {
            session.close()
        }
    }

    @Test
    fun resize_on_a_live_embedded_session_is_visible_to_the_child() {
        val sink = StringBuilder()
        val session = CadenceTerminalSessionFactory.launch(
            TerminalLaunchSpec(
                projectSlug = "embedded-terminal-test",
                command = listOf("sh", "-c", "echo ready; read _; stty size </dev/tty"),
                kind = TerminalActorKind.PROCESS,
                columns = 80,
                rows = 24,
            ),
        ) { bytes, length ->
            synchronized(sink) { sink.append(String(bytes, 0, length, Charsets.UTF_8)) }
        }

        try {
            assertTrue(
                awaitUntil { synchronized(sink) { sink.contains("ready") } },
                "child never started; sink=${sink.snapshot()}",
            )
            session.resize(columns = 137, rows = 44)
            session.send("\n".toByteArray(Charsets.UTF_8))
            assertTrue(
                awaitUntil { synchronized(sink) { sink.contains("44 137") } },
                "resize never reached the child pty; sink=${sink.snapshot()}",
            )
        } finally {
            session.close()
        }
    }
}

private fun StringBuilder.snapshot(): String = synchronized(this) { toString() }

private fun awaitUntil(timeoutMs: Long = 20_000, condition: () -> Boolean): Boolean {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
    while (System.nanoTime() < deadline) {
        if (condition()) return true
        Thread.sleep(50)
    }
    return condition()
}

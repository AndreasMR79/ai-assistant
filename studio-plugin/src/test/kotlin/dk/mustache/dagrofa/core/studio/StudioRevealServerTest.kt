package dk.mustache.dagrofa.core.studio

import dk.mustache.dagrofa.core.ai.terminal.StudioRevealReply
import dk.mustache.dagrofa.core.ai.terminal.StudioRevealRequest
import dk.mustache.dagrofa.core.ai.terminal.studioRevealJson
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StudioRevealServerTest {

    @Test
    fun `a reveal request is answered with whether the pid was found`() {
        val socket = Files.createTempDirectory("cadence-studio").resolve("studio-1.sock")
        val asked = mutableListOf<Long>()
        StudioRevealServer.start(socket) { pid -> asked += pid; pid == 73036L }.use {
            assertTrue(ask(socket, 73036L))
            assertFalse(ask(socket, 1L))
        }
        assertEquals(listOf(73036L, 1L), asked)
    }

    @Test
    fun `a stale socket file from a crashed ide is replaced and removed on close`() {
        val socket = Files.createTempDirectory("cadence-studio").resolve("studio-2.sock")
        Files.writeString(socket, "stale")
        StudioRevealServer.start(socket) { true }.use {
            assertTrue(ask(socket, 5L))
        }
        assertFalse(Files.exists(socket))
    }

    @Test
    fun `a process is under the shell it was started from`() {
        val self = ProcessHandle.current()
        val parent = self.parent().orElseThrow().pid()

        assertTrue(AgentProcesses.isUnder(self.pid(), parent))
        assertTrue(AgentProcesses.isUnder(self.pid(), self.pid()))
        assertFalse(AgentProcesses.isUnder(parent, self.pid()))
    }

    private fun ask(socket: Path, pid: Long): Boolean =
        SocketChannel.open(StandardProtocolFamily.UNIX).use { channel ->
            channel.connect(UnixDomainSocketAddress.of(socket))
            val writer = Channels.newOutputStream(channel).bufferedWriter()
            writer.write(studioRevealJson.encodeToString(StudioRevealRequest.serializer(), StudioRevealRequest(pid)))
            writer.newLine()
            writer.flush()
            val line = Channels.newInputStream(channel).bufferedReader().readLine()
            studioRevealJson.decodeFromString(StudioRevealReply.serializer(), line).ok
        }
}

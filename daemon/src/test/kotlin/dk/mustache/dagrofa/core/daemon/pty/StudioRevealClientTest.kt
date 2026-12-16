package dk.mustache.dagrofa.core.daemon.pty

import dk.mustache.dagrofa.core.ai.terminal.StudioRevealReply
import dk.mustache.dagrofa.core.ai.terminal.StudioRevealRequest
import dk.mustache.dagrofa.core.ai.terminal.studioRevealJson
import dk.mustache.dagrofa.core.ai.terminal.studioRevealSocketName
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.ServerSocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StudioRevealClientTest {

    @Test
    fun the_ide_plugin_is_asked_for_the_exact_pid_over_its_own_socket() {
        val dir = Files.createTempDirectory("cadence-reveal")
        val asked = serveOnce(dir.resolve(studioRevealSocketName(4242L)), ok = true)

        assertTrue(StudioRevealClient.reveal(dir, idePid = 4242L, pid = 73036L))
        assertEquals(73036L, asked.get(5, TimeUnit.SECONDS))
    }

    @Test
    fun a_plugin_that_does_not_know_the_pid_is_not_a_reveal() {
        val dir = Files.createTempDirectory("cadence-reveal")
        serveOnce(dir.resolve(studioRevealSocketName(4242L)), ok = false)

        assertFalse(StudioRevealClient.reveal(dir, idePid = 4242L, pid = 73036L))
    }

    @Test
    fun an_ide_without_the_plugin_socket_is_not_a_reveal() {
        val dir = Files.createTempDirectory("cadence-reveal")

        assertFalse(StudioRevealClient.reveal(dir, idePid = 4242L, pid = 73036L))
    }

    private fun serveOnce(socket: Path, ok: Boolean): CompletableFuture<Long> {
        val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
        server.bind(UnixDomainSocketAddress.of(socket))
        val asked = CompletableFuture<Long>()
        thread(isDaemon = true) {
            server.use {
                it.accept().use { channel ->
                    val line = Channels.newInputStream(channel).bufferedReader().readLine()
                    asked.complete(studioRevealJson.decodeFromString(StudioRevealRequest.serializer(), line).pid)
                    val writer = Channels.newOutputStream(channel).bufferedWriter()
                    writer.write(studioRevealJson.encodeToString(StudioRevealReply.serializer(), StudioRevealReply(ok)))
                    writer.newLine()
                    writer.flush()
                }
            }
        }
        return asked
    }
}

package dk.mustache.dagrofa.core.studio

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import dk.mustache.dagrofa.core.ai.terminal.StudioRevealReply
import dk.mustache.dagrofa.core.ai.terminal.StudioRevealRequest
import dk.mustache.dagrofa.core.ai.terminal.studioRevealJson
import dk.mustache.dagrofa.core.ai.terminal.studioRevealSocketName
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

internal class StudioRevealServer private constructor(
    private val socket: Path,
    private val server: ServerSocketChannel,
    private val reveal: (Long) -> Boolean,
) : AutoCloseable {

    @Volatile
    private var closed = false

    private fun listen() {
        val thread = Thread {
            while (!closed) {
                val channel = runCatching { server.accept() }.getOrNull() ?: break
                runCatching { channel.use { answer(it) } }
            }
        }
        thread.isDaemon = true
        thread.name = "cadence-reveal-server"
        thread.start()
    }

    private fun answer(channel: SocketChannel) {
        val line = Channels.newInputStream(channel).bufferedReader().readLine() ?: return
        val request = studioRevealJson.decodeFromString(StudioRevealRequest.serializer(), line)
        val ok = runCatching { reveal(request.pid) }.getOrDefault(false)
        val writer = Channels.newOutputStream(channel).bufferedWriter()
        writer.write(studioRevealJson.encodeToString(StudioRevealReply.serializer(), StudioRevealReply(ok)))
        writer.newLine()
        writer.flush()
    }

    override fun close() {
        closed = true
        runCatching { server.close() }
        runCatching { Files.deleteIfExists(socket) }
    }

    companion object {
        fun start(socket: Path, reveal: (Long) -> Boolean): StudioRevealServer {
            Files.createDirectories(socket.parent)
            Files.deleteIfExists(socket)
            val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
            server.bind(UnixDomainSocketAddress.of(socket))
            return StudioRevealServer(socket, server, reveal).also { it.listen() }
        }
    }
}

@Service(Service.Level.APP)
internal class StudioRevealService : Disposable {

    private val server: StudioRevealServer? = runCatching {
        StudioRevealServer.start(socketPath) { pid -> CadenceReveal.revealPid(pid) }
    }.onFailure { thisLogger().warn("cadence could not listen for reveals at $socketPath", it) }
        .getOrNull()

    fun ensureStarted() {
        if (server != null) thisLogger().debug("cadence listens for reveals at $socketPath")
    }

    override fun dispose() {
        server?.close()
    }

    companion object {
        val socketPath: Path = Paths.get(
            System.getProperty("user.home"),
            ".cadence",
            studioRevealSocketName(ProcessHandle.current().pid()),
        )

        fun getInstance(): StudioRevealService = service()
    }
}

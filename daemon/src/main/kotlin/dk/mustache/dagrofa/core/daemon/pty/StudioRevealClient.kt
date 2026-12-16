package dk.mustache.dagrofa.core.daemon.pty

import dk.mustache.dagrofa.core.ai.terminal.StudioRevealReply
import dk.mustache.dagrofa.core.ai.terminal.StudioRevealRequest
import dk.mustache.dagrofa.core.ai.terminal.studioRevealJson
import dk.mustache.dagrofa.core.ai.terminal.studioRevealSocketName
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path

object StudioRevealClient {

    val cadenceHome: Path = Path.of(System.getProperty("user.home"), ".cadence")

    fun reveal(dir: Path, idePid: Long, pid: Long): Boolean = runCatching {
        val socket = dir.resolve(studioRevealSocketName(idePid))
        if (!Files.exists(socket)) return false
        SocketChannel.open(StandardProtocolFamily.UNIX).use { channel ->
            channel.connect(UnixDomainSocketAddress.of(socket))
            val writer = Channels.newOutputStream(channel).bufferedWriter()
            writer.write(studioRevealJson.encodeToString(StudioRevealRequest.serializer(), StudioRevealRequest(pid)))
            writer.newLine()
            writer.flush()
            val line = Channels.newInputStream(channel).bufferedReader().readLine() ?: return false
            studioRevealJson.decodeFromString(StudioRevealReply.serializer(), line).ok
        }
    }.getOrDefault(false)
}

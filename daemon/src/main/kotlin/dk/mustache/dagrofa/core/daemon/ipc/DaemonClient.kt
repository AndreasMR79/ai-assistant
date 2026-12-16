package dk.mustache.dagrofa.core.daemon.ipc

import dk.mustache.dagrofa.core.daemon.DaemonConfig
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.nio.file.Files
import kotlin.concurrent.thread

object DaemonClient {

    private val socketPath = DaemonConfig.home.resolve("daemon.sock")

    fun isDaemonRunning(): Boolean =
        Files.exists(socketPath) &&
            runCatching {
                SocketChannel.open(StandardProtocolFamily.UNIX)
                    .use { it.connect(UnixDomainSocketAddress.of(socketPath)) }
            }.getOrDefault(false)

    fun request(request: DaemonRequest): String? = runCatching {
        SocketChannel.open(StandardProtocolFamily.UNIX).use { channel ->
            channel.connect(UnixDomainSocketAddress.of(socketPath))
            val writer = Channels.newOutputStream(channel).bufferedWriter()
            writer.write(daemonIpcJson.encodeToString(DaemonRequest.serializer(), request))
            writer.newLine()
            writer.flush()
            Channels.newInputStream(channel).bufferedReader().readLine()
        }
    }.getOrNull()

    fun register(
        request: DaemonRequest.Register,
        onType: ((String) -> Unit)? = null,
        onStop: () -> Unit,
    ): RegistrationHandle? {
        val channel = runCatching {
            SocketChannel.open(StandardProtocolFamily.UNIX).also {
                it.connect(UnixDomainSocketAddress.of(socketPath))
            }
        }.getOrNull() ?: return null

        val writer = Channels.newOutputStream(channel).bufferedWriter()
        writer.write(daemonIpcJson.encodeToString(DaemonRequest.serializer(), request))
        writer.newLine()
        writer.flush()
        val reader = Channels.newInputStream(channel).bufferedReader()
        reader.readLine()
        if (onType != null) {
            writer.write(daemonIpcJson.encodeToString(ControlMessage.serializer(), ControlMessage(ControlMessage.ACCEPTS_TYPING)))
            writer.newLine()
            writer.flush()
        }

        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    val line = reader.readLine() ?: break
                    dispatchControl(line, onStop = onStop, onType = { text -> onType?.invoke(text) })
                }
            }
        }
        return RegistrationHandle { runCatching { channel.close() } }
    }

    fun interface RegistrationHandle {
        fun close()
    }
}

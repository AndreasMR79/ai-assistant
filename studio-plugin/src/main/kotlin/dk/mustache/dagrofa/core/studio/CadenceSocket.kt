package dk.mustache.dagrofa.core.studio

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.BufferedWriter
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

internal val cadenceJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

@Serializable
internal sealed interface CadenceRequest {
    @Serializable
    @SerialName("register")
    data class Register(
        val id: String,
        val kind: String,
        val project: String,
        val name: String,
        val pid: Long,
    ) : CadenceRequest

    @Serializable
    @SerialName("emit")
    data class Emit(val eventJson: String) : CadenceRequest
}

@Serializable
internal data class CadenceReply(val ok: Boolean = false, val message: String = "")

internal object CadenceSocket {

    private val requestJson: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "cmd"
    }

    val socketPath: Path = Paths.get(System.getProperty("user.home"), ".cadence", "daemon.sock")

    val available: Boolean get() = Files.exists(socketPath)

    fun emit(eventJson: String): Boolean {
        val channel = connect() ?: return false
        return channel.use {
            val writer = Channels.newOutputStream(it).bufferedWriter()
            val reader = Channels.newInputStream(it).bufferedReader()
            send(writer, CadenceRequest.Emit(eventJson))
            readReply(reader)?.ok == true
        }
    }

    fun register(request: CadenceRequest.Register, onStop: () -> Unit): Registration? {
        val channel = connect() ?: return null
        val writer = Channels.newOutputStream(channel).bufferedWriter()
        val reader = Channels.newInputStream(channel).bufferedReader()
        return runCatching {
            send(writer, request)
            if (readReply(reader)?.ok != true) {
                channel.close()
                return null
            }
            Registration(channel, reader, onStop).also { it.listen() }
        }.getOrElse {
            runCatching { channel.close() }
            null
        }
    }

    internal class Registration(
        private val channel: SocketChannel,
        private val reader: BufferedReader,
        private val onStop: () -> Unit,
    ) : AutoCloseable {
        @Volatile
        private var closed = false

        fun listen() {
            val thread = Thread {
                runCatching {
                    while (!closed) {
                        val line = reader.readLine() ?: break
                        val control = runCatching {
                            cadenceJson.decodeFromString(ControlMessage.serializer(), line)
                        }.getOrNull()
                        if (control?.msg == "stop") onStop()
                    }
                }
            }
            thread.isDaemon = true
            thread.name = "cadence-registration"
            thread.start()
        }

        override fun close() {
            closed = true
            runCatching { channel.close() }
        }
    }

    @Serializable
    internal data class ControlMessage(val msg: String)

    private fun connect(): SocketChannel? = runCatching {
        if (!Files.exists(socketPath)) return null
        val channel = SocketChannel.open(StandardProtocolFamily.UNIX)
        channel.connect(UnixDomainSocketAddress.of(socketPath))
        channel
    }.getOrNull()

    private fun send(writer: BufferedWriter, request: CadenceRequest) {
        writer.write(requestJson.encodeToString(CadenceRequest.serializer(), request))
        writer.newLine()
        writer.flush()
    }

    private fun readReply(reader: BufferedReader): CadenceReply? = runCatching {
        val line = reader.readLine() ?: return null
        cadenceJson.decodeFromString(CadenceReply.serializer(), line)
    }.getOrNull()
}

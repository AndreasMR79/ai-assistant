package dk.mustache.dagrofa.core.daemon.ipc

import dk.mustache.dagrofa.core.ai.wire.events.Event
import dk.mustache.dagrofa.core.daemon.DaemonConfig
import dk.mustache.dagrofa.core.daemon.buffer.Outbox
import dk.mustache.dagrofa.core.daemon.client.DagrofaAiServer
import dk.mustache.dagrofa.core.daemon.daemonJson
import dk.mustache.dagrofa.core.daemon.scan.ProjectScanner
import dk.mustache.dagrofa.core.daemon.supervisor.RegisteredActor
import dk.mustache.dagrofa.core.daemon.supervisor.Registry
import kotlinx.coroutines.runBlocking
import java.io.BufferedReader
import java.io.BufferedWriter
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import kotlin.concurrent.thread

class DaemonServer(private val config: DaemonConfig) {

    private val registry = Registry()
    private val socketPath = DaemonConfig.home.resolve("daemon.sock")
    private val outbox = Outbox.open(DaemonConfig.home.resolve("outbox-daemon.db"))
    private val server = DagrofaAiServer(config, outbox)

    fun run() {
        Files.createDirectories(DaemonConfig.home)
        Files.deleteIfExists(socketPath)
        val listener = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
        listener.bind(UnixDomainSocketAddress.of(socketPath))
        Runtime.getRuntime().addShutdownHook(
            thread(start = false) {
                runCatching { listener.close() }
                runCatching { Files.deleteIfExists(socketPath) }
            },
        )
        System.err.println("[cadence] daemon listening at $socketPath")

        val candidates = ProjectScanner.scan()
        System.err.println("[cadence] detected ${candidates.size} candidate project(s)")
        candidates.forEach { System.err.println("[cadence]   ${it.name}  [${it.marker}]  ${it.path}") }

        while (true) {
            val channel = runCatching { listener.accept() }.getOrNull() ?: break
            thread(isDaemon = true) { handle(channel) }
        }
    }

    private fun handle(channel: SocketChannel) {
        val reader = Channels.newInputStream(channel).bufferedReader()
        val writer = Channels.newOutputStream(channel).bufferedWriter()
        try {
            val line = reader.readLine() ?: return
            when (val request = daemonIpcJson.decodeFromString(DaemonRequest.serializer(), line)) {
                is DaemonRequest.Register -> handleRegister(request, reader, writer)
                is DaemonRequest.ListActors ->
                    send(writer, ListResponse.serializer(), ListResponse(registry.all()))
                is DaemonRequest.Stop -> handleStop(request, writer)
                is DaemonRequest.Emit -> handleEmit(request, writer)
                is DaemonRequest.Type -> handleType(request, writer)
            }
        } catch (e: Exception) {
            runCatching { send(writer, SimpleResponse.serializer(), SimpleResponse(false, e.message ?: "error")) }
        } finally {
            runCatching { channel.close() }
        }
    }

    private fun handleRegister(req: DaemonRequest.Register, reader: BufferedReader, writer: BufferedWriter) {
        val info = ActorInfo(req.id, req.kind, req.project, req.name, req.pid, status = "running")
        registry.register(
            RegisteredActor(
                info,
                requestStop = {
                    runCatching {
                        send(writer, ControlMessage.serializer(), ControlMessage(ControlMessage.STOP))
                    }
                },
                type = { text -> runCatching { send(writer, TypeMessage.serializer(), TypeMessage(ControlMessage.TYPE, text)) } },
            ),
        )
        send(writer, SimpleResponse.serializer(), SimpleResponse(true, "registered"))
        System.err.println("[cadence] actor ${req.id} registered")
        try {
            while (true) {
                val line = reader.readLine() ?: break
                val control = runCatching { daemonIpcJson.decodeFromString(ControlMessage.serializer(), line) }.getOrNull()
                if (control?.msg == ControlMessage.ACCEPTS_TYPING) registry.acceptTyping(req.id)
            }
        } finally {
            registry.deregister(req.id)
            System.err.println("[cadence] actor ${req.id} deregistered")
        }
    }

    private fun handleStop(req: DaemonRequest.Stop, writer: BufferedWriter) {
        val actor = registry.get(req.id)
        val response = if (actor == null) {
            SimpleResponse(false, "no such actor: ${req.id}")
        } else {
            actor.requestStop()
            SimpleResponse(true, "stop requested for ${req.id}")
        }
        send(writer, SimpleResponse.serializer(), response)
    }

    private fun handleType(req: DaemonRequest.Type, writer: BufferedWriter) {
        val response = if (registry.typeInto(req.id, req.text)) {
            SimpleResponse(true, "typed into ${req.id}")
        } else {
            SimpleResponse(false, "${req.id} is not a supervised session that accepts typing")
        }
        send(writer, SimpleResponse.serializer(), response)
    }

    private fun handleEmit(req: DaemonRequest.Emit, writer: BufferedWriter) {
        val event = runCatching { daemonJson.decodeFromString(Event.serializer(), req.eventJson) }.getOrNull()
        val response = if (event == null) {
            SimpleResponse(false, "invalid event json")
        } else {
            runBlocking { server.emit(event) }
            SimpleResponse(true, "emitted")
        }
        send(writer, SimpleResponse.serializer(), response)
    }

    private fun <T> send(
        writer: BufferedWriter,
        serializer: kotlinx.serialization.SerializationStrategy<T>,
        value: T,
    ) {
        val line = daemonIpcJson.encodeToString(serializer, value)
        synchronized(writer) {
            writer.write(line)
            writer.newLine()
            writer.flush()
        }
    }
}

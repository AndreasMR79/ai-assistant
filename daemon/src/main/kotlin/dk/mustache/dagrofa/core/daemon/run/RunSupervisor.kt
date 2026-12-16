package dk.mustache.dagrofa.core.daemon.run

import dk.mustache.dagrofa.core.ai.terminal.TerminalKeys
import dk.mustache.dagrofa.core.ai.wire.actors.ActorKind
import dk.mustache.dagrofa.core.ai.wire.actors.ActorStatus
import dk.mustache.dagrofa.core.ai.wire.asks.AskTier
import dk.mustache.dagrofa.core.ai.wire.events.Event
import dk.mustache.dagrofa.core.ai.wire.events.EventType
import dk.mustache.dagrofa.core.ai.wire.events.payloads.ActorStartPayload
import dk.mustache.dagrofa.core.ai.wire.events.payloads.ActorStatusPayload
import dk.mustache.dagrofa.core.ai.wire.events.payloads.AskAnsweredPayload
import dk.mustache.dagrofa.core.ai.wire.events.payloads.AskPayload
import dk.mustache.dagrofa.core.ai.wire.events.payloads.PromptSentPayload
import dk.mustache.dagrofa.core.ai.wire.ids.ActorId
import dk.mustache.dagrofa.core.ai.wire.ids.ProjectId
import dk.mustache.dagrofa.core.daemon.DaemonConfig
import dk.mustache.dagrofa.core.daemon.buffer.Outbox
import dk.mustache.dagrofa.core.daemon.client.DagrofaAiServer
import dk.mustache.dagrofa.core.daemon.daemonJson
import dk.mustache.dagrofa.core.daemon.interceptor.PromptDetector
import dk.mustache.dagrofa.core.daemon.ipc.DaemonClient
import dk.mustache.dagrofa.core.daemon.ipc.DaemonRequest
import dk.mustache.dagrofa.core.daemon.pty.PtyHost
import dk.mustache.dagrofa.core.daemon.supervisor.Actor
import dk.mustache.dagrofa.core.daemon.supervisor.ActorLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Clock
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.seconds

private val logger = LoggerFactory.getLogger("cadence.run")

private const val THINKING_HEARTBEAT_MIN_GAP_MS = 750L

private const val SUSTAINED_OUTPUT_WINDOW_MS = 400L

private const val THINKING_DEMOTE_AFTER_MS = 2_000L

private const val IDLE_MONITOR_TICK_MS = 10_000L

private const val IDLE_AFTER_MS = 30_000L

private const val IDLE_HEARTBEAT_MS = 60_000L

private const val PROMPT_SCAN_MIN_GAP_MS = 250L

private const val TYPING_ECHO_WINDOW_MS = 1_200L

private const val WRITING_HEARTBEAT_MIN_GAP_MS = 2_000L

private const val WRITING_DEMOTE_AFTER_MS = 15_000L

private const val PROMPT_MAX_LEN = 240

class RunSupervisor(private val config: DaemonConfig) {

    fun run(
        kind: ActorKind,
        projectSlug: String,
        displayName: String?,
        command: List<String>,
        workingDirectory: String? = null,
        transport: SupervisionTransport = TtyTransport(),
        onActorReady: (Actor) -> Unit = {},
    ): Int = runBlocking {
        val outbox = Outbox.open(DaemonConfig.home.resolve("outbox-run-${ProcessHandle.current().pid()}.db"))
        val server = DagrofaAiServer(config, outbox)

        val primed = primeAgentContext(config, projectSlug)
        val extraEnv = primed?.let { mapOf(CONTEXT_FILE_ENV to it.file.toString()) } ?: emptyMap()

        val initialSize = transport.initialSize()
        val pty = PtyHost.spawn(
            command,
            workingDir = workingDirectory,
            initialColumns = initialSize?.first,
            initialRows = initialSize?.second,
            extraEnv = extraEnv,
        )
        val actor = Actor(
            id = ActorId("act-${pty.pid}"),
            kind = kind,
            projectId = projectSlug,
            name = displayName ?: command.first(),
            command = command,
            pid = pty.pid,
            lifecycle = ActorLifecycle.IDLE,
        )
        transport.onSupervisionStarted(
            "[cadence] supervising ${actor.name} (pid ${actor.pid}) in project " +
                "'$projectSlug'; logs at ${DaemonConfig.home.resolve("logs/cadence.log")}",
            listOfNotNull(primed?.notice),
        )
        onActorReady(actor)
        note("supervising ${actor.name} (pid ${actor.pid}) in project '$projectSlug'")
        primed?.let {
            note(
                if (it.found) "primed agent with resumed context at ${it.file}"
                else "no prior context to resume for '$projectSlug' (cold start)",
            )
        }

        val screen = ScreenScanner(transport.initialSize())
        val registration = DaemonClient.register(
            DaemonRequest.Register(
                id = actor.id.value,
                kind = actor.kind.name.lowercase(),
                project = actor.projectId,
                name = actor.name,
                pid = actor.pid,
            ),
            onType = { text ->
                val bytes = TerminalKeys.encodePaste(text, screen.bracketedPaste).encodeToByteArray()
                runCatching { pty.writeBytes(bytes, 0, bytes.size) }
            },
        ) { pty.destroy() }
        if (registration == null) {
            note("no daemon running — `dagrofa-ai list`/`stop` won't see this actor")
        }

        val stopEmitted = AtomicBoolean(false)
        suspend fun emitStopOnce(exitCode: Int, reason: String? = null) {
            if (stopEmitted.compareAndSet(false, true)) {
                actor.lifecycle = ActorLifecycle.STOPPED
                server.emit(stopEvent(actor, exitCode, reason))
            }
        }
        val stopHook = Thread({
            runCatching {
                runBlocking {
                    withTimeoutOrNull(2.seconds) {
                        emitStopOnce(exitCode = -1, reason = "supervisor JVM signalled to shut down")
                    }
                }
            }
        }, "cadence-stop-hook").also { Runtime.getRuntime().addShutdownHook(it) }

        val lastOutputMs = AtomicLong(System.currentTimeMillis())
        val lastUserInputMs = AtomicLong(0L)
        val lastWritingEmitMs = AtomicLong(0L)
        val lastTypingBeatMs = AtomicLong(0L)
        val lastThinkingEmitMs = AtomicLong(0L)
        val previousBurstMs = AtomicLong(0L)
        val asks = AskTracker()
        val lastScanMs = AtomicLong(0L)

        val eventChannel = Channel<Event>(capacity = Channel.UNLIMITED)
        val eventEmitJob = launch(Dispatchers.IO) {
            for (event in eventChannel) {
                runCatching { server.emit(event) }
                    .onFailure { note("event emit failed: ${it.message}") }
            }
        }
        val post: (Event) -> Unit = { eventChannel.trySend(it) }

        post(startEvent(actor, workingDirectory))

        val monitorJob = launch(Dispatchers.IO) {
            var reportedIdle = false
            var lastIdleHeartbeatMs = 0L
            while (isActive) {
                delay(IDLE_MONITOR_TICK_MS)
                val nowMs = System.currentTimeMillis()
                val quietMs = nowMs - lastOutputMs.get()
                val quietEnough = quietMs >= IDLE_AFTER_MS && actor.lifecycle == ActorLifecycle.IDLE
                if (quietEnough) {
                    if (!reportedIdle || nowMs - lastIdleHeartbeatMs >= IDLE_HEARTBEAT_MS) {
                        reportedIdle = true
                        lastIdleHeartbeatMs = nowMs
                        post(
                            statusEvent(actor, ActorStatus.IDLE, "idle — no output for ${quietMs / 1000}s"),
                        )
                    }
                } else if (quietMs < IDLE_AFTER_MS && reportedIdle) {
                    reportedIdle = false
                }
            }
        }

        val thinkingDemoteJob = launch(Dispatchers.IO) {
            while (isActive) {
                delay(THINKING_DEMOTE_AFTER_MS / 2)
                if (actor.lifecycle == ActorLifecycle.WRITING) {
                    val quietMs = writingQuietFor(System.currentTimeMillis(), lastUserInputMs.get())
                    if (quietMs >= WRITING_DEMOTE_AFTER_MS) {
                        val open = asks.open
                        actor.lifecycle = demotedLifecycle(open)
                        post(
                            statusEvent(
                                actor,
                                demotedStatus(open),
                                if (open) "waiting for an answer" else "stopped typing",
                            ),
                        )
                    }
                }
                if (actor.lifecycle == ActorLifecycle.THINKING) {
                    val quietMs = System.currentTimeMillis() - lastOutputMs.get()
                    if (quietMs >= THINKING_DEMOTE_AFTER_MS) {
                        val open = asks.open
                        actor.lifecycle = demotedLifecycle(open)
                        post(
                            statusEvent(
                                actor,
                                demotedStatus(open),
                                if (open) "waiting for an answer" else "output stopped",
                            ),
                        )
                    }
                }
            }
        }

        val promptChannel = Channel<String>(capacity = 64)
        val writingChannel = Channel<Unit>(capacity = Channel.CONFLATED)
        val writingEmitJob = launch(Dispatchers.IO) {
            for (typed in writingChannel) {
                if (kind != ActorKind.AGENT) continue
                val nowMs = System.currentTimeMillis()
                if (!writingOutranks(actor.lifecycle, asks.open)) {
                    if (typingBeatDue(asks.open, nowMs, lastTypingBeatMs.get())) {
                        lastTypingBeatMs.set(nowMs)
                        post(
                            statusEvent(
                                actor,
                                demotedStatus(askOpen = true),
                                "you are typing an answer",
                                typingAtMs = nowMs,
                            ),
                        )
                    }
                    continue
                }
                val alreadyWriting = actor.lifecycle == ActorLifecycle.WRITING
                if (alreadyWriting && nowMs - lastWritingEmitMs.get() < WRITING_HEARTBEAT_MIN_GAP_MS) continue
                actor.lifecycle = ActorLifecycle.WRITING
                lastWritingEmitMs.set(nowMs)
                lastTypingBeatMs.set(nowMs)
                post(statusEvent(actor, ActorStatus.WRITING, "you are typing", typingAtMs = nowMs))
            }
        }
        val promptEmitJob = launch(Dispatchers.IO) {
            for (line in promptChannel) {
                if (kind != ActorKind.AGENT) continue
                val answering = asks.open
                post(promptSentEvent(actor, line))
                if (asks.onAnswered()) {
                    post(askAnsweredEvent(actor, line.takeIf { answering }))
                    actor.lifecycle = ActorLifecycle.IDLE
                    post(statusEvent(actor, ActorStatus.IDLE, "answered prompt"))
                }
            }
        }

        transport.attach(
            pty,
            onUserLine = { line ->
                lastUserInputMs.set(0L)
                if (kind == ActorKind.AGENT) promptChannel.trySend(line)
            },
            onUserInput = {
                lastUserInputMs.set(System.currentTimeMillis())
                writingChannel.trySend(Unit)
            },
        )

        val pumpJob = launch(Dispatchers.IO) {
            val buffer = ByteArray(8192)
            while (true) {
                val n = pty.stdout.read(buffer)
                if (n < 0) break
                lastOutputMs.set(System.currentTimeMillis())
                transport.onOutput(buffer, n)
                if (kind == ActorKind.AGENT && actor.lifecycle != ActorLifecycle.WAITING) {
                    val nowMs = System.currentTimeMillis()
                    val previousBurst = previousBurstMs.getAndSet(nowMs)
                    val sustained = !isTypingEcho(nowMs, lastUserInputMs.get()) && isSustainedOutput(
                        nowMs = nowMs,
                        previousBurstMs = previousBurst,
                        alreadyThinking = actor.lifecycle == ActorLifecycle.THINKING,
                    )
                    if (sustained) {
                        val sinceLastEmit = nowMs - lastThinkingEmitMs.get()
                        if (sinceLastEmit >= THINKING_HEARTBEAT_MIN_GAP_MS) {
                            actor.lifecycle = ActorLifecycle.THINKING
                            lastThinkingEmitMs.set(nowMs)
                            post(thinkingEvent(actor))
                        } else if (actor.lifecycle != ActorLifecycle.THINKING) {
                            actor.lifecycle = ActorLifecycle.THINKING
                        }
                    }
                }
                screen.feed(buffer, n)
                if (kind == ActorKind.AGENT) {
                    val scanAt = System.currentTimeMillis()
                    if (scanAt - lastScanMs.get() >= PROMPT_SCAN_MIN_GAP_MS) {
                        lastScanMs.set(scanAt)
                        screen.resizeTo(transport.currentSize())
                        applyAskTransition(asks.onScan(screen.detectPrompt()), actor, post)
                    }
                }
            }
        }

        try {
            val exitCode = withContext(Dispatchers.IO) { pty.waitFor() }
            pumpJob.cancelAndJoin()
            monitorJob.cancelAndJoin()
            thinkingDemoteJob.cancelAndJoin()
            promptChannel.close()
            promptEmitJob.cancelAndJoin()
            writingChannel.close()
            writingEmitJob.cancelAndJoin()
            eventChannel.close()
            eventEmitJob.join()
            emitStopOnce(exitCode)
            runCatching { Runtime.getRuntime().removeShutdownHook(stopHook) }
            registration?.close()
            server.close()
            note("${actor.name} exited (code $exitCode)")
            exitCode
        } finally {
            transport.detach()
        }
    }
}

private fun applyAskTransition(
    transition: AskTransition,
    actor: Actor,
    post: (Event) -> Unit,
) {
    when (transition) {
        is AskTransition.Raised -> {
            val match = transition.match
            note("ask detected [${match.tier.name}] ${match.label}: ${match.line}")
            actor.lifecycle = ActorLifecycle.WAITING
            post(askEvent(actor, match.tier, match.question))
            post(statusEvent(actor, ActorStatus.WAITING, "waiting for an answer"))
        }
        AskTransition.Cleared -> {
            note("ask cleared — the prompt left the screen")
            actor.lifecycle = ActorLifecycle.IDLE
            post(askAnsweredEvent(actor))
            post(statusEvent(actor, ActorStatus.IDLE, "prompt cleared"))
        }
        AskTransition.None -> Unit
    }
}

internal fun startEvent(actor: Actor, workingDirectory: String? = null): Event = Event(
    ts = Clock.System.now(),
    actorId = actor.id,
    actorKind = actor.kind,
    projectId = ProjectId(actor.projectId),
    type = EventType.ACTOR_START,
    payload = daemonJson.encodeToJsonElement(
        ActorStartPayload.serializer(),
        ActorStartPayload(
            pid = actor.pid,
            cwd = workingDirectory,
            cmd = actor.command.joinToString(" "),
            supervisorPid = ProcessHandle.current().pid(),
        ),
    ),
    summary = "${actor.name} started (pid ${actor.pid})",
)

internal fun stopEvent(actor: Actor, exitCode: Int, reason: String? = null): Event = Event(
    ts = Clock.System.now(),
    actorId = actor.id,
    actorKind = actor.kind,
    projectId = ProjectId(actor.projectId),
    type = EventType.ACTOR_STOP,
    summary = when {
        reason != null -> "${actor.name} stopped: $reason (exit $exitCode)"
        else -> "${actor.name} exited with code $exitCode"
    },
)

internal fun askEvent(actor: Actor, tier: AskTier, question: String): Event = Event(
    ts = Clock.System.now(),
    actorId = actor.id,
    actorKind = actor.kind,
    projectId = ProjectId(actor.projectId),
    type = EventType.ASK_RAISED,
    payload = daemonJson.encodeToJsonElement(
        AskPayload.serializer(),
        AskPayload(tier = tier, question = question),
    ),
    summary = question.take(120),
)

internal fun askAnsweredEvent(actor: Actor, answer: String? = null): Event = Event(
    ts = Clock.System.now(),
    actorId = actor.id,
    actorKind = actor.kind,
    projectId = ProjectId(actor.projectId),
    type = EventType.ASK_ANSWERED,
    payload = daemonJson.encodeToJsonElement(
        AskAnsweredPayload.serializer(),
        AskAnsweredPayload(answer = answer?.trim()?.take(PROMPT_MAX_LEN)?.takeIf { it.isNotEmpty() }),
    ),
    summary = answer?.trim()?.take(120)?.takeIf { it.isNotEmpty() }
        ?: "${actor.name} answered prompt",
)

internal fun demotedLifecycle(askOpen: Boolean): ActorLifecycle =
    if (askOpen) ActorLifecycle.WAITING else ActorLifecycle.IDLE

internal fun demotedStatus(askOpen: Boolean): ActorStatus =
    if (askOpen) ActorStatus.WAITING else ActorStatus.IDLE

internal fun writingOutranks(lifecycle: ActorLifecycle, askOpen: Boolean): Boolean =
    lifecycle != ActorLifecycle.THINKING && !askOpen

internal fun typingBeatDue(
    askOpen: Boolean,
    nowMs: Long,
    lastBeatMs: Long,
    minGapMs: Long = WRITING_HEARTBEAT_MIN_GAP_MS,
): Boolean = askOpen && (lastBeatMs == 0L || nowMs - lastBeatMs >= minGapMs)

internal fun isTypingEcho(
    nowMs: Long,
    lastUserInputMs: Long,
    windowMs: Long = TYPING_ECHO_WINDOW_MS,
): Boolean = lastUserInputMs != 0L && nowMs - lastUserInputMs <= windowMs

internal fun writingQuietFor(nowMs: Long, lastUserInputMs: Long): Long =
    if (lastUserInputMs == 0L) Long.MAX_VALUE else nowMs - lastUserInputMs

internal fun isSustainedOutput(
    nowMs: Long,
    previousBurstMs: Long,
    alreadyThinking: Boolean,
): Boolean {
    if (alreadyThinking) return true
    if (previousBurstMs == 0L) return false
    return nowMs - previousBurstMs <= SUSTAINED_OUTPUT_WINDOW_MS
}

internal fun statusEvent(
    actor: Actor,
    status: ActorStatus,
    note: String,
    typingAtMs: Long? = null,
): Event = Event(
    ts = Clock.System.now(),
    actorId = actor.id,
    actorKind = actor.kind,
    projectId = ProjectId(actor.projectId),
    type = EventType.ACTOR_STATUS,
    payload = daemonJson.encodeToJsonElement(
        ActorStatusPayload.serializer(),
        ActorStatusPayload(status, typingAtMs),
    ),
    summary = note,
)

internal fun thinkingEvent(actor: Actor): Event = Event(
    ts = Clock.System.now(),
    actorId = actor.id,
    actorKind = actor.kind,
    projectId = ProjectId(actor.projectId),
    type = EventType.ACTOR_THINKING,
    summary = "thinking",
)

internal fun promptSentEvent(actor: Actor, line: String): Event {
    val trimmed = line.trim().take(PROMPT_MAX_LEN)
    return Event(
        ts = Clock.System.now(),
        actorId = actor.id,
        actorKind = actor.kind,
        projectId = ProjectId(actor.projectId),
        type = EventType.PROMPT_SENT,
        payload = daemonJson.encodeToJsonElement(
            PromptSentPayload.serializer(),
            PromptSentPayload(text = trimmed),
        ),
        summary = trimmed.take(120),
    )
}

internal fun collectUserLines(
    bytes: ByteArray,
    length: Int,
    buffer: StringBuilder,
    onLine: (String) -> Unit,
) {
    val text = String(bytes, 0, length, Charsets.UTF_8)
    for (ch in text) {
        when (ch) {
            '\n', '\r' -> {
                val clean = stripControl(buffer.toString()).trim()
                if (clean.isNotEmpty()) onLine(clean)
                buffer.clear()
            }
            else -> {
                if (ch.code in 0..31 && ch != '\t' && ch != ESC) continue
                if (ch.code == 127) {
                    if (buffer.isNotEmpty()) buffer.deleteCharAt(buffer.length - 1)
                    continue
                }
                buffer.append(ch)
                if (buffer.length > PROMPT_MAX_LEN * 4) {
                    val compacted = stripAnsi(buffer.toString())
                    buffer.setLength(0)
                    buffer.append(compacted)
                    if (buffer.length > PROMPT_MAX_LEN * 4) {
                        buffer.delete(0, buffer.length - PROMPT_MAX_LEN * 2)
                    }
                }
            }
        }
    }
}

private const val ESC = '\u001B'

private val controlCharRegex = Regex("[\\u0000-\\u001F\\u007F]")

internal fun stripControl(text: String): String =
    controlCharRegex.replace(unfinishedEscape.replace(stripAnsi(text), ""), "")

private val ansiEscape = Regex(
    "\\u001B\\][^\\u0007\\u001B]*(?:\\u0007|\\u001B\\\\)" +
        "|\\u001B\\[[0-?]*[ -/]*[@-~]" +
        "|\\u001B[@-Z\\\\-_]",
)

private val unfinishedEscape = Regex("\\u001B(?:\\[[0-?]*[ -/]*|\\][^\\u0007\\u001B]*)?$")

internal fun stripAnsi(text: String): String = ansiEscape.replace(text, "")

private fun note(message: String) {
    logger.info(message)
}

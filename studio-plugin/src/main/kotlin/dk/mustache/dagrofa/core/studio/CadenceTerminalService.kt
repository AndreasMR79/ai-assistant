package dk.mustache.dagrofa.core.studio

import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.terminal.frontend.toolwindow.TerminalTabsManagerListener
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTab
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager
import com.intellij.terminal.frontend.view.TerminalView
import com.intellij.terminal.frontend.view.TerminalViewSessionState
import dk.mustache.dagrofa.core.ai.wire.actors.ActorStatus
import dk.mustache.dagrofa.core.ai.wire.asks.Ask
import dk.mustache.dagrofa.core.ai.wire.ids.ProjectId
import dk.mustache.dagrofa.core.calendar.FocusSnapshot
import dk.mustache.dagrofa.core.calendar.Recurrence
import dk.mustache.dagrofa.core.calendar.WorkSlotCreateRequest
import dk.mustache.dagrofa.core.calendar.WorkSlotId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import java.util.concurrent.ConcurrentHashMap

@Service(Service.Level.PROJECT)
internal class CadenceTerminalService(
    private val project: Project,
    private val scope: CoroutineScope,
) : Disposable {

    private val sessions = ConcurrentHashMap<TerminalView, TerminalAgentSession>()

    private val autoStart = AutoStartGate()

    fun start() {
        if (!CadenceSocket.available) {
            thisLogger().info("cadence daemon socket not present at ${CadenceSocket.socketPath}")
        }
        val manager = TerminalToolWindowTabsManager.getInstance(project)
        manager.tabs.forEach { attach(it.view) }
        project.messageBus.connect(this).subscribe(
            TerminalTabsManagerListener.TOPIC,
            object : TerminalTabsManagerListener {
                override fun terminalViewCreated(view: TerminalView) = attach(view)

                override fun tabAdded(tab: TerminalToolWindowTab) = attach(tab.view)

                override fun tabDetached(tab: TerminalToolWindowTab) = detach(tab.view)
            },
        )
        sweep(manager)
        followFocus()
    }

    private fun followFocus() {
        val follow = FocusFollow()
        val focusService = cadenceFocusService()
        scope.launch {
            focusService.focus.collect { snapshot ->
                val focus = snapshot?.focus
                val focusPath = focus?.let { focusService.pathOf(it) }
                val mine = focusIsHere(
                    focus = focus,
                    focusPath = focusPath,
                    basePath = project.basePath,
                    localId = CadenceProjects.registeredIdForPath(project.basePath) {
                        focusService.knownProjects()
                    },
                )
                if (follow.accept(focus, if (mine) project.basePath else focusPath, project.basePath)) {
                    withContext(Dispatchers.EDT) { ProjectUtil.focusProjectWindow(project, true) }
                }
                if (mine && focus != null) scope.launch { ensureSupervisedAgent(focus) }
            }
        }
    }

    private suspend fun ensureSupervisedAgent(focus: ProjectId) {
        if (hasSupervisedAgent()) return
        if (!autoStart.claim(System.currentTimeMillis())) return
        sessions.values.forEach { it.nudge() }
        delay(AGENT_SETTLE_MS)
        if (hasSupervisedAgent()) return
        thisLogger().info("cadence is starting a supervised agent for '${focus.value}'")
        startSupervisedAgent { started ->
            if (!started) thisLogger().warn("cadence could not auto-start an agent for '${focus.value}'")
            scope.launch { settleAutoStart(started) }
        }
    }

    private suspend fun settleAutoStart(started: Boolean) {
        delay(AGENT_SETTLE_MS)
        sessions.values.forEach { it.nudge() }
        delay(AGENT_SETTLE_MS)
        if (started && hasSupervisedAgent()) autoStart.tookHold() else autoStart.cameToNothing()
    }

    fun hasSupervisedAgent(): Boolean = sessions.values.any { it.supervisedAgentAlive }

    private fun sweep(manager: TerminalToolWindowTabsManager) {
        scope.launch {
            while (isActive) {
                delay(SWEEP_INTERVAL_MS)
                val views = withContext(Dispatchers.EDT) { manager.tabs.map { it.view } }
                views.forEach { attach(it) }
                sessions.values.forEach { it.nudge() }
            }
        }
    }

    fun viewForPid(pid: Long): TerminalView? =
        sessions.entries.firstOrNull { it.value.runs(pid) }?.key

    fun viewForActor(actorId: String): TerminalView? =
        sessions.entries.firstOrNull { it.value.actorId == actorId }?.key

    fun sendToActor(actorId: String, text: String, execute: Boolean): Boolean {
        val view = viewForActor(actorId) ?: return false
        val builder = view.createSendTextBuilder()
        if (execute) builder.useBracketedPasteMode().shouldExecute()
        builder.send(text)
        return true
    }

    fun answer(ask: Ask, answer: String) {
        val actorId = ask.actorId.value
        val payload = CadenceEvents.encode(CadenceEvents.askAnswered(actorId, ask.id, answer))
        val keystroke = AskKeystroke.forAnswer(ask, answer)
        scope.launch(Dispatchers.IO) {
            CadenceSocket.emit(payload)
            sendToActor(actorId, keystroke.text, execute = keystroke.execute)
        }
    }

    fun pollCockpitInto(panel: CockpitPanel, visible: () -> Boolean) {
        scope.pollCockpit(panel, visible)
    }

    fun endSlotEarly(id: WorkSlotId) {
        scope.launch(Dispatchers.IO) {
            val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
            CockpitHttp.endSlotEarly(id, now.date, now.time)
        }
    }

    fun createTimeslot(length: SlotLength, onDone: (SlotOutcome) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
            val window = length.window(now.time)
            if (window == null) {
                onDone(SlotOutcome.TooLate)
                return@launch
            }
            val projectId = registerIfNeeded()
            if (projectId == null) {
                onDone(SlotOutcome.Failed("cadence could not register '${project.name}' as a project"))
                return@launch
            }
            val (start, end) = window
            val slot = CockpitHttp.createSlot(
                WorkSlotCreateRequest(
                    name = project.name,
                    start = start,
                    end = end,
                    projects = listOf(projectId),
                    recurrence = Recurrence.oneOff(now.date),
                ),
            )
            onDone(
                if (slot == null) SlotOutcome.Failed("cadence could not create a timeslot at $start–$end")
                else SlotOutcome.Created(slot),
            )
        }
    }

    private fun registerIfNeeded(): ProjectId? {
        CadenceProjects.registeredIdForPath(project.basePath)?.let { return it }
        val path = project.basePath?.takeIf { it.isNotBlank() } ?: return null
        val registered = CockpitHttp.createProject(project.name, path) ?: return null
        CadenceProjects.remember(path, registered.id)
        thisLogger().info("cadence registered '${path}' as project '${registered.id.value}'")
        return registered.id
    }

    fun chooseFocus(id: ProjectId, onDone: (FocusSnapshot?) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val snapshot = CockpitHttp.chooseFocus(id)
            if (snapshot == null) thisLogger().warn("cadence could not put '${'$'}{id.value}' in focus")
            onDone(snapshot)
        }
    }

    fun pauseFocus(paused: Boolean, onDone: (FocusSnapshot?) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val snapshot = CockpitHttp.pauseFocus(paused)
            if (snapshot == null) {
                thisLogger().warn("cadence could not ${if (paused) "pause" else "resume"} the rotation")
            }
            onDone(snapshot)
        }
    }

    fun startSupervisedAgent(command: String = DEFAULT_AGENT_COMMAND, onDone: (Boolean) -> Unit) {
        scope.launch {
            val started = runCatching { SupervisedAgentLauncher.launch(project, command) }
                .onFailure { thisLogger().warn("cadence could not start a supervised agent", it) }
                .getOrDefault(false)
            onDone(started)
        }
    }

    private fun attach(view: TerminalView) {
        if (sessions.containsKey(view)) return
        val session = TerminalAgentSession(project, view, scope)
        sessions[view] = session
        Disposer.register(this) { session.stop() }
        session.start { detach(view) }
    }

    private fun detach(view: TerminalView) {
        sessions.remove(view)?.stop()
    }

    override fun dispose() {
        sessions.values.forEach { it.stop() }
        sessions.clear()
    }

    companion object {
        private const val SWEEP_INTERVAL_MS = 5_000L
        private const val AGENT_SETTLE_MS = 2_000L

        fun getInstance(project: Project): CadenceTerminalService = project.service()
    }
}

internal class TerminalAgentSession(
    private val project: Project,
    private val view: TerminalView,
    private val scope: CoroutineScope,
) {
    private val wakeups = Channel<Unit>(Channel.CONFLATED)
    private val listenerHost = Disposer.newDisposable("cadence-terminal-session")

    @Volatile
    private var agent: AgentProcess? = null

    @Volatile
    private var registration: CadenceSocket.Registration? = null

    @Volatile
    private var lastStatus: ActorStatus? = null

    @Volatile
    private var lastAsk: String? = null

    @Volatile
    private var stopped = false

    @Volatile
    private var slug: String? = null

    @Volatile
    private var shellPid: Long? = null

    fun runs(pid: Long): Boolean {
        val shell = shellPid ?: return false
        return AgentProcesses.isUnder(pid, shell)
    }

    val actorId: String? get() = agent?.let(::actorIdFor)

    val supervisedAgentAlive: Boolean
        get() = agent?.let { it.supervised && AgentProcesses.isAlive(it.pid) } == true

    fun nudge() {
        if (!stopped) wakeups.trySend(Unit)
    }

    fun start(onTerminated: () -> Unit) {
        view.outputModels.active.value.addListener(
            listenerHost,
            WakeupListener { wakeups.trySend(Unit) },
        )
        scope.launch {
            view.outputModels.active.collectLatest { model ->
                model.addListener(listenerHost, WakeupListener { wakeups.trySend(Unit) })
                wakeups.trySend(Unit)
            }
        }
        scope.launch {
            view.sessionState.collectLatest { state ->
                if (state is TerminalViewSessionState.Terminated) {
                    reportStop()
                    onTerminated()
                }
            }
        }
        scope.launch {
            for (unused in wakeups) {
                if (stopped) break
                runCatching { poll() }
                    .onFailure { thisLogger().debug("cadence terminal poll failed", it) }
            }
        }
    }

    fun stop() {
        if (stopped) return
        stopped = true
        reportStop()
        Disposer.dispose(listenerHost)
        wakeups.close()
    }

    private suspend fun poll() {
        val startup = withTimeoutOrNull(STARTUP_TIMEOUT_MS) { view.startupOptionsDeferred.await() }
            ?: return
        val shellPid = startup.pid ?: return
        this.shellPid = shellPid
        val current = agent
        if (current == null) {
            val found = withContext(Dispatchers.IO) { AgentProcesses.findUnder(shellPid) } ?: return
            agent = found
            reportStart(found)
        } else if (!withContext(Dispatchers.IO) { AgentProcesses.isAlive(current.pid) }) {
            reportStop()
            return
        }
        reportScreen()
    }

    private suspend fun resolveSlug(): String? {
        slug?.let { return it }
        val resolved = withContext(Dispatchers.IO) {
            CadenceProjects.slugForPath(project.basePath, project.name)
        }
        slug = resolved
        return resolved
    }

    private suspend fun reportStart(found: AgentProcess) {
        resolveSlug()
        if (found.supervised) return
        val id = actorIdFor(found)
        val cwd = view.getCurrentDirectory()?.takeIf { it.isNotBlank() } ?: project.basePath
        registration = CadenceSocket.register(
            CadenceRequest.Register(
                id = id,
                kind = "agent",
                project = projectSlug().orEmpty(),
                name = found.label,
                pid = found.pid,
            ),
        ) {
            ProcessHandle.of(found.pid).ifPresent { it.destroy() }
        }
        emit(CadenceEvents.actorStart(id, projectSlug(), found, cwd))
    }

    private fun reportScreen() {
        val current = agent ?: return
        if (current.supervised) return
        val id = actorIdFor(current)
        val model = view.outputModels.active.value
        val end = model.endOffset
        val start = maxOf(model.startOffset, end.minus(TAIL_CHARS))
        val text = model.getText(start, end).toString()
        val screen = ScreenClassifier.classify(text)

        if (screen.status != lastStatus) {
            lastStatus = screen.status
            emit(CadenceEvents.actorStatus(id, projectSlug(), screen.status, screen.lastLine))
        }

        val ask = screen.ask
        if (ask == null) {
            lastAsk = null
            return
        }
        if (ask.question == lastAsk) return
        lastAsk = ask.question
        emit(CadenceEvents.askRaised(id, projectSlug(), ask.tier, ask.question, ask.options))
    }

    private fun reportStop() {
        val stopped = agent ?: return
        agent = null
        lastStatus = null
        lastAsk = null
        registration?.close()
        registration = null
        if (stopped.supervised) return
        emit(CadenceEvents.actorStop(actorIdFor(stopped), projectSlug()))
    }

    private fun emit(event: dk.mustache.dagrofa.core.ai.wire.events.Event) {
        val payload = CadenceEvents.encode(event)
        scope.launch(Dispatchers.IO) { CadenceSocket.emit(payload) }
    }

    private fun projectSlug(): String? = slug ?: project.name.takeIf { it.isNotBlank() }

    private fun actorIdFor(agent: AgentProcess): String =
        if (agent.supervised) "act-${agent.pid}" else "studio-${agent.pid}"

    private companion object {
        private const val TAIL_CHARS = 8_000L
        private const val STARTUP_TIMEOUT_MS = 10_000L
    }
}

package dk.mustache.dagrofa.core.studio

import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dk.mustache.dagrofa.core.ai.cockpit.SlotPhase
import dk.mustache.dagrofa.core.ai.cockpit.formatSlotCountdown
import dk.mustache.dagrofa.core.ai.cockpit.slotCountdown
import dk.mustache.dagrofa.core.ai.wire.actors.ActorKind
import dk.mustache.dagrofa.core.ai.wire.actors.ActorStatus
import dk.mustache.dagrofa.core.ai.wire.api.ProjectSummary
import dk.mustache.dagrofa.core.ai.wire.ids.ProjectId
import dk.mustache.dagrofa.core.calendar.CalendarDashboardState
import dk.mustache.dagrofa.core.calendar.CockpitDirection
import dk.mustache.dagrofa.core.calendar.FocusSnapshot
import dk.mustache.dagrofa.core.calendar.WorkSlot
import dk.mustache.dagrofa.core.calendar.WorkSlotId
import dk.mustache.dagrofa.core.calendar.calendarDashboardState
import dk.mustache.dagrofa.core.calendar.cockpitHeadline
import dk.mustache.dagrofa.core.calendar.directionFrom
import dk.mustache.dagrofa.core.calendar.mutedProjects
import dk.mustache.dagrofa.core.calendar.subtitle
import dk.mustache.dagrofa.core.calendar.title
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RadialGradientPaint
import java.awt.RenderingHints
import java.awt.geom.Point2D
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.Timer
import kotlinx.datetime.Clock
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

internal class CockpitHero(
    private val windowProjectName: String,
    private val onEndSlot: (WorkSlotId) -> Unit,
    private val onPause: (Boolean, (FocusSnapshot?) -> Unit) -> Unit,
    private val onStartAgent: ((Boolean) -> Unit) -> Unit,
    private val onCreateSlot: (SlotLength, (SlotOutcome) -> Unit) -> Unit = { _, done -> done(SlotOutcome.Failed("no cockpit")) },
    private val onChooseFocus: (ProjectId, (FocusSnapshot?) -> Unit) -> Unit = { _, done -> done(null) },
) : JPanel() {

    private val dial = CockpitDial()
    private val nowPlaying = HeroLabel(JBUI.scale(10).toFloat(), CadencePalette.onDarkFaint, tracked = true)
    private val projectName = HeroLabel(JBUI.scale(20).toFloat(), CadencePalette.onDark, bold = true)
    private val projectDesc = HeroLabel(JBUI.scale(12).toFloat(), CadencePalette.onDarkMuted)
    private val agentsStat = HeroStat("AGENTS")
    private val processesStat = HeroStat("PROCESSES")
    private val momentumStat = HeroStat("MOMENTUM")

    private val pauseButton = PillButton("Pause", PillVariant.PRIMARY) { togglePause() }.apply {
        isEnabled = false
        toolTipText = "Nothing to pause — no timeslot running"
    }
    private val endButton = PillButton("End timeslot early", PillVariant.SECONDARY) {
        activeSlotId?.let(onEndSlot)
    }

    private val focusButton = PillButton(FOCUS_LABEL, PillVariant.SECONDARY) { openFocusMenu() }.apply {
        toolTipText = "Put a project in focus — the cockpit and every Studio window follow"
    }
    private val oneHourButton = slotButton(SlotLength.ONE_HOUR)

    private val restOfDayButton = slotButton(SlotLength.REST_OF_DAY)

    private val slotButtons = mapOf(
        SlotLength.ONE_HOUR to oneHourButton,
        SlotLength.REST_OF_DAY to restOfDayButton,
    )

    private val busySlots = mutableSetOf<SlotLength>()

    private val failedSlots = mutableSetOf<SlotLength>()

    private val newSlots = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.X_AXIS)
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
    }

    private val startAgentButton =
        PillButton(START_AGENT_LABEL, PillVariant.SECONDARY) {
            setStartAgentBusy(true)
            onStartAgent { started -> setStartAgentBusy(false, failed = !started) }
        }

    private val controls = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.X_AXIS)
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
    }

    private val ticker = Timer(TICK_MS) {
        if (isShowing) {
            redrawDial()
            syncSlotButtons()
        }
    }

    private var view: CockpitView? = null
    private var rendered: List<Any?>? = null
    private var activeSlotId: WorkSlotId? = null
    private var pauseBusy = false

    init {
        isOpaque = false
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        border = JBUI.Borders.empty(16, 16, 14, 16)
        alignmentX = Component.LEFT_ALIGNMENT

        dial.alignmentX = Component.LEFT_ALIGNMENT
        add(dial)
        add(Box.createVerticalStrut(JBUI.scale(12)))
        add(nowPlaying)
        add(Box.createVerticalStrut(JBUI.scale(4)))
        add(projectName)
        add(Box.createVerticalStrut(JBUI.scale(3)))
        add(projectDesc)
        add(Box.createVerticalStrut(JBUI.scale(12)))
        add(statsRow())
        add(Box.createVerticalStrut(JBUI.scale(14)))

        controls.add(pauseButton)
        controls.add(Box.createHorizontalStrut(JBUI.scale(6)))
        controls.add(endButton)
        controls.add(Box.createHorizontalStrut(JBUI.scale(6)))
        controls.add(focusButton)
        controls.add(Box.createHorizontalGlue())
        add(controls)
        add(Box.createVerticalStrut(JBUI.scale(6)))

        newSlots.add(oneHourButton)
        newSlots.add(Box.createHorizontalStrut(JBUI.scale(6)))
        newSlots.add(restOfDayButton)
        newSlots.add(Box.createHorizontalGlue())
        add(newSlots)
        add(Box.createVerticalStrut(JBUI.scale(6)))
        syncSlotButtons()

        startAgentButton.alignmentX = Component.LEFT_ALIGNMENT
        add(startAgentButton)

        ticker.isRepeats = true
    }

    override fun addNotify() {
        super.addNotify()
        ticker.start()
    }

    override fun removeNotify() {
        ticker.stop()
        super.removeNotify()
    }

    override fun getMaximumSize(): Dimension = Dimension(Int.MAX_VALUE, preferredSize.height)

    fun update(view: CockpitView) {
        this.view = view
        val signature = view.heroSignature
        if (signature == rendered) {
            redrawDial()
            syncPause(direction(view))
            return
        }
        rendered = signature
        val snapshot = view.snapshot
        val dir = direction(view)
        val calendar = dir.state
        val active = calendar as? CalendarDashboardState.Active
        activeSlotId = active?.slot?.id

        val rotationFocus = dir.focus ?: active?.focus
        val focus = rotationFocus?.let { id ->
            view.projects.firstOrNull { it.id == id } ?: ProjectSummary(id = id, name = id.value)
        } ?: snapshot?.focusProject
        val nameOf: (ProjectId) -> String = { id ->
            view.projects.firstOrNull { it.id == id }?.name ?: id.value
        }
        val headline = cockpitHeadline(
            focus = focus?.id ?: rotationFocus,
            active = dir.activeProjects,
            muted = view.focus?.mutedProjects(dir.activeProjects).orEmpty(),
        )

        nowPlaying.text = when {
            view.offline -> "COCKPIT OFFLINE"
            active != null && dir.paused -> "PAUSED · TIMESLOT ${active.slot.start}–${active.slot.end}"
            active != null -> "NOW PLAYING · TIMESLOT ${active.slot.start}–${active.slot.end}"
            else -> "WAITING FOR A TIMESLOT"
        }
        projectName.text = headline.title(nameOf)
        projectDesc.text = when {
            view.offline -> view.error.orEmpty()
            dir.paused -> "Rotation paused — focus stays here until you resume."
            focus?.path != null -> focus.path.orEmpty()
            headline.subtitle() != null -> headline.subtitle().orEmpty()
            active == null -> "Schedule a timeslot in the calendar to put a project in focus."
            else -> "Focused for timeslot ${active.slot.start}–${active.slot.end}"
        }

        val focusId = focus?.id
        val onThis = view.actors
            .filter { focusId != null && it.projectId == focusId }
            .filter { it.status != ActorStatus.STOPPED }
        val agentsOnThis = onThis.filter { it.kind == ActorKind.AGENT }
        agentsStat.set(
            if (focusId == null) "—" else agentsOnThis.count { it.supervised }.toString(),
            if (focusId == null) null else " (${agentsOnThis.size})",
        )
        processesStat.set(
            if (focusId == null) "—" else onThis.count { it.kind == ActorKind.PROCESS }.toString(),
            null,
        )
        momentumStat.set((snapshot?.momentumScore ?: 0).toString(), " /100")

        endButton.isEnabled = activeSlotId != null
        syncPause(dir)

        redrawDial()
        revalidate()
        repaint()
    }

    private fun openFocusMenu() {
        val choices = view?.projects.orEmpty().filter { it.isActive }
        if (choices.isEmpty()) return
        val menu = JPopupMenu()
        val current = view?.focus?.focus
        choices.forEach { summary ->
            menu.add(
                JMenuItem(summary.name).apply {
                    isEnabled = summary.id != current
                    addActionListener { chooseFocus(summary.id) }
                },
            )
        }
        menu.show(focusButton, 0, focusButton.height)
    }

    private fun chooseFocus(id: ProjectId) {
        focusButton.isEnabled = false
        focusButton.text = "Focusing…"
        onChooseFocus(id) { snapshot ->
            focusButton.isEnabled = true
            focusButton.text = if (snapshot == null) "Could not focus — retry" else FOCUS_LABEL
            if (snapshot != null) view?.let { update(it.copy(focus = snapshot)) }
        }
    }

    private fun togglePause() {
        val view = this.view ?: return
        val target = !direction(view).paused
        pauseBusy = true
        syncPause(direction(view))
        onPause(target) { snapshot ->
            pauseBusy = false
            if (snapshot != null) update(view.copy(focus = snapshot))
            else syncPause(direction(this.view ?: view))
        }
    }

    private fun syncPause(dir: CockpitDirection) {
        val offline = view?.offline == true
        val pausable = !offline && dir.slotIsLive && (dir.focus != null || dir.paused)
        pauseButton.isEnabled = pausable && !pauseBusy
        pauseButton.text = when {
            pauseBusy -> if (dir.paused) "Resuming…" else "Pausing…"
            dir.paused -> "Resume"
            else -> "Pause"
        }
        pauseButton.toolTipText = when {
            offline -> "Cockpit offline"
            dir.paused -> "Let the rotation go again"
            pausable -> "Hold focus here — the rotation stays put until you resume"
            else -> "Nothing to pause — no timeslot running"
        }
    }

    private fun slotButton(length: SlotLength): PillButton =
        PillButton(slotButtonLabel(length, windowProjectName, localNow().time), PillVariant.SECONDARY) {
            createSlot(length)
        }

    private fun createSlot(length: SlotLength) {
        if (!busySlots.add(length)) return
        syncSlotButtons()
        onCreateSlot(length) { outcome ->
            busySlots.remove(length)
            if (outcome is SlotOutcome.Failed) failedSlots += length else failedSlots -= length
            syncSlotButtons()
        }
    }

    private fun syncSlotButtons() {
        val now = localNow().time
        slotButtons.forEach { (length, button) ->
            val window = length.window(now)
            val busy = length in busySlots
            button.isEnabled = window != null && !busy
            button.text = when {
                busy -> "Creating…"
                window == null -> SLOT_TOO_LATE_LABEL
                length in failedSlots -> "Could not create — retry"
                else -> slotButtonLabel(length, windowProjectName, now)
            }
            button.toolTipText = window
                ?.let { (start, end) -> "A one-off timeslot from $start to $end, starting now" }
                ?: "Too late in the day to start a timeslot"
        }
    }

    private fun setStartAgentBusy(busy: Boolean, failed: Boolean = false) {
        startAgentButton.isEnabled = !busy
        startAgentButton.text = when {
            busy -> "Starting…"
            failed -> "Could not start — retry"
            else -> START_AGENT_LABEL
        }
    }

    private fun redrawDial() {
        val view = this.view ?: return
        val dir = direction(view)
        val calendar = dir.state
        val countdown = slotCountdown(calendar)
        val active = calendar as? CalendarDashboardState.Active
        val next = (calendar as? CalendarDashboardState.Inactive)?.next
        dial.set(
            pct = countdown.pct,
            label = when {
                view.offline -> "OFFLINE"
                dir.paused -> "PAUSED"
                countdown.phase == SlotPhase.ACTIVE -> "FOCUS"
                countdown.phase == SlotPhase.UPCOMING -> "NEXT UP"
                else -> "IDLE"
            },
            countdown = if (countdown.phase == SlotPhase.IDLE) "—:—"
            else formatSlotCountdown(countdown.remainingSec),
            status = when {
                view.offline -> ""
                active != null && dir.paused -> "PAUSED · TIMESLOT ${active.slot.start}–${active.slot.end}"
                active != null -> "TIMESLOT ${active.slot.start}–${active.slot.end}"
                next != null -> "NEXT · ${slotLabel(next.slot)} AT ${next.slot.start}"
                else -> "NO TIMESLOT RUNNING"
            },
        )
    }

    private fun direction(view: CockpitView): CockpitDirection {
        val snapshot = view.focus
            ?: return CockpitDirection(state = calendarDashboardState(slots = view.slots, now = localNow()))
        return directionFrom(
            snapshot = snapshot,
            slots = view.slots,
            now = localNow(),
            nowInstant = Clock.System.now(),
        )
    }

    private fun slotLabel(slot: WorkSlot): String =
        slot.name ?: slot.projects.joinToString(", ") { it.value }

    private fun statsRow(): JComponent = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.X_AXIS)
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
        add(agentsStat)
        add(Box.createHorizontalStrut(JBUI.scale(16)))
        add(processesStat)
        add(Box.createHorizontalStrut(JBUI.scale(16)))
        add(momentumStat)
        add(Box.createHorizontalGlue())
    }

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val arc = JBUI.scale(20)
            g2.color = CadencePalette.backgroundDark
            g2.fillRoundRect(0, 0, width, height, arc, arc)
            val radius = maxOf(width, height).toFloat() * 0.9f
            g2.paint = RadialGradientPaint(
                Point2D.Float(width.toFloat(), 0f),
                radius,
                floatArrayOf(0f, 1f),
                arrayOf(CadencePalette.stageGlow, Color(0xCE, 0x00, 0x29, 0)),
            )
            g2.fillRoundRect(0, 0, width, height, arc, arc)
        } finally {
            g2.dispose()
        }
        super.paintComponent(g)
    }

    private companion object {
        private fun localNow(): LocalDateTime =
            Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())

        private const val TICK_MS = 1_000
        private const val START_AGENT_LABEL = "Start supervised Claude"
        private const val SLOT_TOO_LATE_LABEL = "Too late for a timeslot today"
        private const val FOCUS_LABEL = "Focus on…"
    }
}

private class HeroLabel(
    size: Float,
    color: Color,
    bold: Boolean = false,
    private val tracked: Boolean = false,
) : JLabel() {

    init {
        isOpaque = false
        foreground = color
        font = UIUtil.getLabelFont().deriveFont(if (bold) Font.BOLD else Font.PLAIN, size)
        alignmentX = Component.LEFT_ALIGNMENT
    }

    override fun setText(text: String?) {
        val value = text.orEmpty()
        super.setText(if (tracked) value.toCharArray().joinToString(" ") else value)
        toolTipText = value.takeIf { it.isNotBlank() }
        isVisible = value.isNotBlank()
    }

    override fun getMaximumSize(): Dimension = Dimension(Int.MAX_VALUE, preferredSize.height)
}

private class HeroStat(label: String) : JPanel() {

    private val value = JLabel().apply {
        foreground = CadencePalette.onDark
        font = Font(Font.MONOSPACED, Font.BOLD, JBUI.scale(15))
        alignmentX = Component.LEFT_ALIGNMENT
    }

    private val suffix = JLabel().apply {
        foreground = CadencePalette.onDarkFaint
        font = Font(Font.MONOSPACED, Font.PLAIN, JBUI.scale(11))
    }

    init {
        isOpaque = false
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        alignmentX = Component.LEFT_ALIGNMENT
        add(
            JLabel(label.toCharArray().joinToString(" ")).apply {
                foreground = CadencePalette.onDarkGhost
                font = UIUtil.getLabelFont().deriveFont(Font.BOLD, JBUI.scale(9).toFloat())
                alignmentX = Component.LEFT_ALIGNMENT
            },
        )
        add(
            JPanel().apply {
                layout = BoxLayout(this, BoxLayout.X_AXIS)
                isOpaque = false
                alignmentX = Component.LEFT_ALIGNMENT
                add(value)
                add(suffix)
                add(Box.createHorizontalGlue())
            },
        )
    }

    fun set(text: String, suffixText: String?) {
        value.text = text
        suffix.text = suffixText.orEmpty()
        suffix.isVisible = !suffixText.isNullOrBlank()
    }

    override fun getMaximumSize(): Dimension = preferredSize
}

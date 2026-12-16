package dk.mustache.dagrofa.core.studio

import com.intellij.openapi.project.Project
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dk.mustache.dagrofa.core.ai.wire.actors.Actor
import dk.mustache.dagrofa.core.ai.wire.actors.ActorStatus
import dk.mustache.dagrofa.core.ai.wire.asks.Ask
import dk.mustache.dagrofa.core.ai.wire.asks.AskTier
import dk.mustache.dagrofa.core.ai.wire.ids.ProjectId
import dk.mustache.dagrofa.core.calendar.FocusSnapshot
import dk.mustache.dagrofa.core.calendar.WorkSlotId
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.SwingConstants

internal class CockpitPanel(
    private val project: Project,
    private val onAnswer: (Ask, String) -> Unit,
    private val onReveal: (Actor) -> Unit,
    onEndSlot: (WorkSlotId) -> Unit,
    onPause: (Boolean, (FocusSnapshot?) -> Unit) -> Unit,
    onStartAgent: ((Boolean) -> Unit) -> Unit,
    onCreateSlot: (SlotLength, (SlotOutcome) -> Unit) -> Unit,
    onChooseFocus: (ProjectId, (FocusSnapshot?) -> Unit) -> Unit,
) : JBPanel<CockpitPanel>(BorderLayout()) {

    private val hero = CockpitHero(
        windowProjectName = project.name,
        onEndSlot = onEndSlot,
        onPause = onPause,
        onStartAgent = onStartAgent,
        onCreateSlot = onCreateSlot,
        onChooseFocus = onChooseFocus,
    )

    private val lists = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        isOpaque = false
        alignmentX = LEFT_ALIGNMENT
    }

    private val body = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        border = JBUI.Borders.empty(8)
        isOpaque = false
    }

    private var rendered: List<Any?>? = null

    init {
        body.add(hero)
        body.add(Box.createVerticalStrut(JBUI.scale(12)))
        body.add(lists)
        body.add(Box.createVerticalGlue())
        add(JBScrollPane(body).apply { border = JBUI.Borders.empty() }, BorderLayout.CENTER)
        update(CockpitView(error = "connecting…"))
    }

    fun update(view: CockpitView) {
        hero.update(view)
        val signature = view.signature
        if (signature == rendered) return
        rendered = signature
        renderLists(view)
    }

    private fun renderLists(view: CockpitView) {
        lists.removeAll()

        val open = view.asks.filter { it.answeredAt == null }
        if (open.isNotEmpty()) {
            lists.add(sectionLabel("NEEDS YOU"))
            open.sortedBy { it.tier.ordinal }.forEach {
                lists.add(Box.createVerticalStrut(4))
                lists.add(askRow(it))
            }
            lists.add(Box.createVerticalStrut(10))
        }

        val live = view.actors.filter { it.status != ActorStatus.STOPPED }
        lists.add(sectionLabel("AGENTS (${live.size})"))
        if (live.isEmpty()) {
            lists.add(Box.createVerticalStrut(4))
            lists.add(muted("Nothing running."))
        } else {
            live.sortedBy { it.status.ordinal }.forEach {
                lists.add(Box.createVerticalStrut(4))
                lists.add(actorRow(it))
            }
        }

        lists.revalidate()
        lists.repaint()
        body.revalidate()
        body.repaint()
    }

    private fun askRow(ask: Ask): JComponent {
        val card = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(tierColor(ask.tier), 1, true),
                JBUI.Borders.empty(6, 8),
            )
            isOpaque = false
            alignmentX = LEFT_ALIGNMENT
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
        }
        card.add(
            JBLabel(ask.question).apply {
                alignmentX = LEFT_ALIGNMENT
                toolTipText = ask.question
            },
        )
        card.add(muted(ask.actorId.value).apply { alignmentX = LEFT_ALIGNMENT })
        card.add(Box.createVerticalStrut(4))

        val controls = JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
            isOpaque = false
            alignmentX = LEFT_ALIGNMENT
        }
        if (ask.options.isNotEmpty()) {
            ask.options.forEach { option ->
                controls.add(
                    JButton(option).apply {
                        putClientProperty("JButton.buttonType", "square")
                        addActionListener { onAnswer(ask, option) }
                    },
                )
            }
        } else {
            val field = JTextField(ask.defaultValue.orEmpty(), 14)
            controls.add(field)
            controls.add(
                JButton("Send").apply {
                    addActionListener {
                        field.text.takeIf { it.isNotBlank() }?.let { onAnswer(ask, it) }
                    }
                },
            )
        }
        card.add(controls)
        return card
    }

    private fun actorRow(actor: Actor): JComponent {
        val row = JPanel(BorderLayout()).apply {
            isOpaque = false
            alignmentX = LEFT_ALIGNMENT
            border = JBUI.Borders.empty(2, 0)
            maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(40))
        }
        val text = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
        }
        text.add(
            JBLabel("${statusDot(actor.status)} ${actor.label}").apply {
                alignmentX = LEFT_ALIGNMENT
            },
        )
        val step = actor.step.takeIf { it.isNotBlank() } ?: actor.where
        if (step.isNotBlank()) {
            text.add(muted(step.take(70)).apply { alignmentX = LEFT_ALIGNMENT })
        }
        row.add(text, BorderLayout.CENTER)
        row.toolTipText = "Reveal this agent's terminal"
        row.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        row.addMouseListener(
            object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) = onReveal(actor)
            },
        )
        return row
    }

    private fun sectionLabel(text: String): JComponent =
        JBLabel(text, SwingConstants.LEFT).apply {
            foreground = UIUtil.getContextHelpForeground()
            font = font.deriveFont(font.size2D - 1f).deriveFont(java.awt.Font.BOLD)
            alignmentX = LEFT_ALIGNMENT
        }

    private fun muted(text: String): JBLabel = JBLabel(text).apply {
        foreground = UIUtil.getContextHelpForeground()
        font = font.deriveFont(font.size2D - 1f)
    }

    private fun statusDot(status: ActorStatus): String = when (status) {
        ActorStatus.THINKING, ActorStatus.WRITING -> "●"
        ActorStatus.WAITING, ActorStatus.BLOCKED -> "◉"
        ActorStatus.IDLE -> "○"
        ActorStatus.STOPPED -> "◌"
    }

    private fun tierColor(tier: AskTier): JBColor = when (tier) {
        AskTier.TIER_1_INTERRUPT -> JBColor.RED
        AskTier.TIER_2_BLOCKING -> JBColor.ORANGE
        AskTier.TIER_3_INFO -> JBColor.GRAY
    }

    private companion object {
        private const val LEFT_ALIGNMENT = Component.LEFT_ALIGNMENT
    }
}

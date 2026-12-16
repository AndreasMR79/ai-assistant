package dk.mustache.dagrofa.core.studio

import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BasicStroke
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Arc2D
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import javax.swing.JComponent
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

internal class CockpitDial : JComponent() {

    var pct: Float = 0f
    var label: String = "IDLE"
    var countdown: String = "—:—"
    var status: String = ""

    init {
        isOpaque = false
        val side = JBUI.scale(DIAL_SIDE)
        preferredSize = Dimension(side, side)
        minimumSize = Dimension(JBUI.scale(120), JBUI.scale(120))
        maximumSize = Dimension(Int.MAX_VALUE, side)
    }

    fun set(pct: Float, label: String, countdown: String, status: String) {
        if (pct == this.pct && label == this.label &&
            countdown == this.countdown && status == this.status
        ) {
            return
        }
        this.pct = pct
        this.label = label
        this.countdown = countdown
        this.status = status
        repaint()
    }

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(
                RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON,
            )
            val side = min(width, height).toFloat()
            val cx = width / 2f
            val cy = height / 2f
            val radius = side / 2f - JBUI.scale(18)
            if (radius <= 0f) return
            val strokeWidth = JBUI.scale(10).toFloat() * (side / JBUI.scale(DIAL_SIDE).toFloat())

            g2.color = CadencePalette.dialTrack
            g2.stroke = BasicStroke(strokeWidth)
            g2.draw(Ellipse2D.Float(cx - radius, cy - radius, radius * 2f, radius * 2f))

            val sweep = 360f * pct.coerceIn(0f, 1f)
            if (sweep > 0f) {
                g2.color = CadencePalette.primary
                g2.stroke = BasicStroke(strokeWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g2.draw(
                    Arc2D.Float(
                        cx - radius,
                        cy - radius,
                        radius * 2f,
                        radius * 2f,
                        90f,
                        -sweep,
                        Arc2D.OPEN,
                    ),
                )
            }

            g2.color = CadencePalette.dialTick
            for (i in 0 until TICKS) {
                val angle = (i.toDouble() / TICKS) * Math.PI * 2.0 - Math.PI / 2.0
                val long = i % 5 == 0
                val outR = radius + JBUI.scale(if (long) 12 else 10)
                val inR = radius + JBUI.scale(if (long) 4 else 6)
                val cosA = cos(angle).toFloat()
                val sinA = sin(angle).toFloat()
                g2.stroke = BasicStroke(if (long) 1.5f else 1f)
                g2.draw(
                    Line2D.Float(
                        cx + cosA * outR,
                        cy + sinA * outR,
                        cx + cosA * inR,
                        cy + sinA * inR,
                    ),
                )
            }

            paintCenter(g2, cx, cy, side)
        } finally {
            g2.dispose()
        }
    }

    private fun paintCenter(g2: Graphics2D, cx: Float, cy: Float, side: Float) {
        val scale = side / JBUI.scale(DIAL_SIDE).toFloat()
        val base = UIUtil.getLabelFont()

        val labelFont = base.deriveFont(Font.BOLD, JBUI.scale(11).toFloat() * scale)
        val countdownFont = Font(Font.MONOSPACED, Font.BOLD, (JBUI.scale(38) * scale).toInt())
        val statusFont = base.deriveFont(Font.BOLD, JBUI.scale(9).toFloat() * scale)

        val labelH = g2.getFontMetrics(labelFont).height
        val countdownH = g2.getFontMetrics(countdownFont).height
        val statusH = g2.getFontMetrics(statusFont).height
        val gap = (JBUI.scale(5) * scale).toInt()
        val totalH = labelH + gap + countdownH + gap + statusH

        var y = cy - totalH / 2f

        g2.font = labelFont
        g2.color = CadencePalette.primary
        y += g2.getFontMetrics(labelFont).ascent
        drawCentered(g2, spaced(label), cx, y)

        g2.font = countdownFont
        g2.color = CadencePalette.onDark
        y += (labelH - g2.getFontMetrics(labelFont).ascent) + gap +
            g2.getFontMetrics(countdownFont).ascent
        drawCentered(g2, countdown, cx, y)

        if (status.isNotBlank()) {
            g2.font = statusFont
            g2.color = CadencePalette.onDarkGhost
            y += (countdownH - g2.getFontMetrics(countdownFont).ascent) + gap +
                g2.getFontMetrics(statusFont).ascent
            drawCentered(g2, spaced(fit(g2, status, side)), cx, y)
        }
    }

    private fun drawCentered(g2: Graphics2D, text: String, cx: Float, baseline: Float) {
        val w = g2.fontMetrics.stringWidth(text)
        g2.drawString(text, cx - w / 2f, baseline)
    }

    private fun spaced(text: String): String = text.toCharArray().joinToString(" ")

    private fun fit(g2: Graphics2D, text: String, side: Float): String {
        val max = side * 0.72f
        var candidate = text
        while (candidate.length > 4 &&
            g2.fontMetrics.stringWidth(spaced(candidate)) > max
        ) {
            candidate = candidate.dropLast(2)
        }
        return if (candidate == text) text else candidate.trimEnd() + "…"
    }

    private companion object {
        private const val DIAL_SIDE = 190
        private const val TICKS = 60
    }
}

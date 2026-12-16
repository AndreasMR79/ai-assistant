package dk.mustache.dagrofa.core.studio

import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComponent

internal enum class PillVariant { PRIMARY, SECONDARY }

internal class PillButton(
    text: String,
    private val variant: PillVariant,
    private val onClick: () -> Unit,
) : JComponent() {

    var text: String = text
        set(value) {
            if (field == value) return
            field = value
            revalidate()
            repaint()
        }

    private var hovered = false
    private var pressed = false

    init {
        isOpaque = false
        font = UIUtil.getLabelFont().deriveFont(Font.BOLD, JBUI.scale(11).toFloat())
        cursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)
        addMouseListener(
            object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) = setHovered(true)

                override fun mouseExited(e: MouseEvent) = setHovered(false)

                override fun mousePressed(e: MouseEvent) {
                    pressed = true
                    repaint()
                }

                override fun mouseReleased(e: MouseEvent) {
                    pressed = false
                    repaint()
                }

                override fun mouseClicked(e: MouseEvent) {
                    if (isEnabled) onClick()
                }
            },
        )
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        cursor = java.awt.Cursor.getPredefinedCursor(
            if (enabled) java.awt.Cursor.HAND_CURSOR else java.awt.Cursor.DEFAULT_CURSOR,
        )
        repaint()
    }

    override fun getPreferredSize(): Dimension {
        val width = getFontMetrics(font).stringWidth(text) + JBUI.scale(26)
        return Dimension(width, JBUI.scale(28))
    }

    override fun getMaximumSize(): Dimension = preferredSize

    override fun getMinimumSize(): Dimension = preferredSize

    private fun setHovered(value: Boolean) {
        hovered = value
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
            g2.color = background()
            val arc = height
            g2.fillRoundRect(0, 0, width, height, arc, arc)

            g2.color = if (isEnabled) CadencePalette.onDark else CadencePalette.onDarkFaint
            g2.font = font
            val fm = g2.fontMetrics
            g2.drawString(
                text,
                (width - fm.stringWidth(text)) / 2f,
                (height - fm.height) / 2f + fm.ascent,
            )
        } finally {
            g2.dispose()
        }
    }

    private fun background(): Color = when {
        !isEnabled -> CadencePalette.pillDisabled
        variant == PillVariant.PRIMARY ->
            if (hovered || pressed) CadencePalette.pillPrimaryHover else CadencePalette.pillPrimary
        else ->
            if (hovered || pressed) CadencePalette.pillSecondaryHover else CadencePalette.pillSecondary
    }
}

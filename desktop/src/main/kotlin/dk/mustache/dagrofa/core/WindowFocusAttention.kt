package dk.mustache.dagrofa.core

import dk.mustache.dagrofa.core.calendar.FocusAttention
import java.awt.Desktop
import java.awt.Frame
import javax.swing.SwingUtilities

internal class WindowFocusAttention(private val window: Frame) : FocusAttention {

    override val available: Boolean = true

    override fun keepOnTop(onTop: Boolean) = onEventThread {
        if (window.isAlwaysOnTop != onTop) window.isAlwaysOnTop = onTop
    }

    override fun raise() = onEventThread {
        if (window.extendedState and Frame.ICONIFIED != 0) {
            window.extendedState = window.extendedState and Frame.ICONIFIED.inv()
        }
        if (!window.isVisible) window.isVisible = true
        requestForeground()
        window.toFront()
        window.requestFocus()
    }

    private fun requestForeground() {
        if (!Desktop.isDesktopSupported()) return
        val desktop = Desktop.getDesktop()
        if (!desktop.isSupported(Desktop.Action.APP_REQUEST_FOREGROUND)) return
        runCatching { desktop.requestForeground(true) }
    }

    private fun onEventThread(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeLater(block)
    }
}

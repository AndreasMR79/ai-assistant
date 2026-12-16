package dk.mustache.dagrofa.core.studio

import org.jetbrains.plugins.terminal.view.TerminalContentChangeEvent
import org.jetbrains.plugins.terminal.view.TerminalOutputModelListener

internal class WakeupListener(private val wake: () -> Unit) : TerminalOutputModelListener {
    override fun afterContentChanged(event: TerminalContentChangeEvent) {
        wake()
    }
}

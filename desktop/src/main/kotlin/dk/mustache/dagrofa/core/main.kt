package dk.mustache.dagrofa.core

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dk.mustache.dagrofa.core.ai.terminal.AgentHostProbes
import dk.mustache.dagrofa.core.ai.terminal.PromptInjectors
import dk.mustache.dagrofa.core.ai.terminal.TerminalRevealers
import dk.mustache.dagrofa.core.ai.terminal.TerminalSessions
import dk.mustache.dagrofa.core.calendar.FocusAttentions
import dk.mustache.dagrofa.core.calendar.FocusNotifiers
import dk.mustache.dagrofa.core.daemon.ipc.DaemonPromptInjector
import dk.mustache.dagrofa.core.daemon.notify.MacFocusNotifier
import dk.mustache.dagrofa.core.daemon.pty.SystemTerminalRevealer
import dk.mustache.dagrofa.core.daemon.run.CadenceTerminalSessionFactory

fun main() {
    installCrashLog()
    TerminalSessions.install(CadenceTerminalSessionFactory)
    TerminalRevealers.install(SystemTerminalRevealer)
    AgentHostProbes.install(SystemTerminalRevealer)
    PromptInjectors.install(DaemonPromptInjector)
    FocusNotifiers.install(MacFocusNotifier)
    MacFocusNotifier.watchDeeplinks()
    try {
        application {
            val windowState = rememberWindowState(placement = WindowPlacement.Maximized)
            Window(
                onCloseRequest = ::exitApplication,
                state = windowState,
                title = "AIAssistant",
            ) {
                LaunchedEffect(window) { FocusAttentions.install(WindowFocusAttention(window)) }
                App()
            }
        }
    } catch (error: Throwable) {
        logCrash("the Compose application", error)
        throw error
    }
}

package dk.mustache.dagrofa.core.studio

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTab
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager
import com.intellij.terminal.frontend.view.TerminalViewSessionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.plugins.terminal.TerminalToolWindowManager

internal const val DEFAULT_AGENT_COMMAND = "claude"

internal object SupervisedAgentLauncher {

    private const val TERMINAL_TOOL_WINDOW = "Terminal"
    private const val SHELL_READY_TIMEOUT_MS = 20_000L
    private const val TITLE_SETTLE_MS = 2_000L
    private const val NOTIFICATION_GROUP = "Cadence"

    suspend fun launch(project: Project, command: String = DEFAULT_AGENT_COMMAND): Boolean {
        val supervised = withContext(Dispatchers.IO) { superviseCommandFor(project, command) }
            ?: return false

        val name = tabName(project, command)
        val tab = withContext(Dispatchers.EDT) {
            ToolWindowManager.getInstance(project).getToolWindow(TERMINAL_TOOL_WINDOW)
                ?.activate(null, true)
            runCatching { createTab(project, command) }
                .onFailure { thisLogger().warn("cadence could not open a terminal tab", it) }
                .getOrNull()
                ?.also { nameTab(it, name) }
        } ?: return false

        val view = tab.view
        val ready = withTimeoutOrNull(SHELL_READY_TIMEOUT_MS) {
            view.sessionState.first { it is TerminalViewSessionState.Running }
        } != null
        if (!ready) {
            thisLogger().warn("cadence gave up waiting for a shell in the new terminal tab")
            return false
        }

        withContext(Dispatchers.EDT) {
            nameTab(tab, name)
            view.createSendTextBuilder()
                .useBracketedPasteMode()
                .shouldExecute()
                .send(supervised)
            view.preferredFocusableComponent.requestFocusInWindow()
        }
        delay(TITLE_SETTLE_MS)
        withContext(Dispatchers.EDT) { nameTab(tab, name) }
        return true
    }

    private fun nameTab(tab: TerminalToolWindowTab, name: String) {
        runCatching {
            tab.content.displayName = name
            TerminalToolWindowManager.findWidgetByContent(tab.content)
                ?.terminalTitle
                ?.change { userDefinedTitle = name }
        }.onFailure { thisLogger().warn("cadence could not name the terminal tab '$name'", it) }
    }

    private fun superviseCommandFor(project: Project, command: String): String? {
        val cli = CadenceCli.resolve(project.basePath)
        if (cli == null) {
            thisLogger().warn("cadence found no $CLI_NAME CLI to supervise '$command' with")
            notifyMissingCli(project)
            return null
        }
        val slug = CadenceProjects.slugForPath(project.basePath, project.name)
        if (slug == null) {
            thisLogger().warn("cadence could not work out a project slug for ${project.basePath}")
            return null
        }
        return CadenceCli.superviseCommand(cli, slug, command)
    }

    private fun notifyMissingCli(project: Project) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP)
            .createNotification(
                "Cadence cannot start a supervised agent",
                "No $CLI_NAME on PATH. Install it with scripts/install-cli.sh in the dagrofa-core " +
                    "checkout, or point $CLI_PATH_ENV at the launcher.",
                NotificationType.WARNING,
            )
            .notify(project)
    }

    private fun createTab(project: Project, command: String): TerminalToolWindowTab =
        TerminalToolWindowTabsManager.getInstance(project)
            .createTabBuilder()
            .workingDirectory(project.basePath ?: System.getProperty("user.home"))
            .tabName(tabName(project, command))
            .requestFocus(true)
            .deferSessionStartUntilUiShown(false)
            .createTab()

    private fun tabName(project: Project, command: String): String {
        val agent = command.trim().substringBefore(' ').ifBlank { DEFAULT_AGENT_COMMAND }
        val slug = project.name.takeIf { it.isNotBlank() } ?: return agent
        return "$agent · $slug"
    }
}

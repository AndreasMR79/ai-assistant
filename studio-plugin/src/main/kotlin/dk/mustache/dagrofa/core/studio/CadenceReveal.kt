package dk.mustache.dagrofa.core.studio

import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager
import com.intellij.terminal.frontend.view.TerminalView

internal object CadenceReveal {

    private const val TERMINAL_TOOL_WINDOW = "Terminal"

    fun revealPid(pid: Long): Boolean = revealFirst { it.viewForPid(pid) }

    fun reveal(actorId: String): Boolean = revealFirst { it.viewForActor(actorId) }

    private fun revealFirst(find: (CadenceTerminalService) -> TerminalView?): Boolean {
        val hit = ProjectManager.getInstance().openProjects.firstNotNullOfOrNull { project ->
            find(CadenceTerminalService.getInstance(project))?.let { project to it }
        } ?: return false

        val (project, view) = hit
        ApplicationManager.getApplication().invokeLater {
            focus(project, view)
            view.preferredFocusableComponent.requestFocusInWindow()
        }
        return true
    }

    private fun focus(project: Project, view: TerminalView) {
        ProjectUtil.focusProjectWindow(project, true)
        val window = ToolWindowManager.getInstance(project).getToolWindow(TERMINAL_TOOL_WINDOW)
        window?.activate(null, true)
        val tab = TerminalToolWindowTabsManager.getInstance(project).tabs
            .firstOrNull { it.view === view } ?: return
        tab.content.manager?.setSelectedContent(tab.content)
    }
}

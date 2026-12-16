package dk.mustache.dagrofa.core.studio

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val POLL_INTERVAL_MS = 1_000L

internal class CockpitToolWindowFactory : ToolWindowFactory, DumbAware {

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val service = CadenceTerminalService.getInstance(project)
        val panel = CockpitPanel(
            project = project,
            onAnswer = { ask, answer -> service.answer(ask, answer) },
            onReveal = { actor -> CadenceReveal.reveal(actor.id.value) },
            onEndSlot = service::endSlotEarly,
            onPause = { paused, onDone ->
                service.pauseFocus(paused) { snapshot ->
                    ApplicationManager.getApplication().invokeLater { onDone(snapshot) }
                }
            },
            onStartAgent = { onDone ->
                service.startSupervisedAgent { started ->
                    ApplicationManager.getApplication().invokeLater { onDone(started) }
                }
            },
            onCreateSlot = { length, onDone ->
                service.createTimeslot(length) { outcome ->
                    ApplicationManager.getApplication().invokeLater { onDone(outcome) }
                }
            },
            onChooseFocus = { id, onDone ->
                service.chooseFocus(id) { snapshot ->
                    ApplicationManager.getApplication().invokeLater { onDone(snapshot) }
                }
            },
        )
        val content = ContentFactory.getInstance().createContent(panel, null, false)
        toolWindow.contentManager.addContent(content)
        service.pollCockpitInto(panel) { toolWindow.isVisible }
    }
}

internal fun CoroutineScope.pollCockpit(
    panel: CockpitPanel,
    visible: () -> Boolean,
) = launch {
    while (isActive) {
        if (visible()) {
            val view = withContext(Dispatchers.IO) { CockpitHttp.fetch() }
            withContext(Dispatchers.Default) {
                ApplicationManager.getApplication().invokeLater { panel.update(view) }
            }
        }
        delay(POLL_INTERVAL_MS)
    }
}

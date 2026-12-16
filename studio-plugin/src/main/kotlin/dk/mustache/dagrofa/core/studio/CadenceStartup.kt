package dk.mustache.dagrofa.core.studio

import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity

internal class CadenceStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        StudioRevealService.getInstance().ensureStarted()
        CadenceTerminalService.getInstance(project).start()
    }
}

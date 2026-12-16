package dk.mustache.dagrofa.core.studio

import dk.mustache.dagrofa.core.ai.wire.ids.ProjectId

internal class FocusFollow {

    private var seen: ProjectId? = null

    fun accept(focus: ProjectId?, focusPath: String?, basePath: String?): Boolean {
        val previous = seen
        seen = focus
        if (focus == null || focus == previous) return false
        if (focusPath == null || basePath == null) return false
        return CadenceProjects.samePath(focusPath, basePath)
    }
}

internal fun focusIsHere(
    focus: ProjectId?,
    focusPath: String?,
    basePath: String?,
    localId: ProjectId?,
): Boolean {
    if (focus == null) return false
    if (focusPath != null && basePath != null && CadenceProjects.samePath(focusPath, basePath)) return true
    return localId != null && localId == focus
}

package dk.mustache.dagrofa.core.studio

import dk.mustache.dagrofa.core.ai.wire.api.ProjectSummary
import dk.mustache.dagrofa.core.ai.wire.ids.ProjectId
import java.nio.file.Paths
import java.util.concurrent.ConcurrentHashMap

internal object CadenceProjects {

    private val resolved = ConcurrentHashMap<String, String>()

    fun slugForPath(
        basePath: String?,
        displayName: String?,
        knownProjects: () -> List<ProjectSummary> = CockpitHttp::projects,
    ): String? {
        val path = basePath?.takeIf { it.isNotBlank() }
            ?: return displayName?.takeIf { it.isNotBlank() }
        resolved[path]?.let { return it }

        val wanted = normalize(path)
        val match = knownProjects().firstOrNull { summary ->
            summary.path?.takeIf { it.isNotBlank() }?.let { normalize(it) == wanted } == true
        }
        if (match != null) {
            val slug = match.id.value
            resolved[path] = slug
            return slug
        }
        return directoryName(path) ?: displayName?.takeIf { it.isNotBlank() }
    }

    fun registeredIdForPath(
        basePath: String?,
        knownProjects: () -> List<ProjectSummary> = CockpitHttp::projects,
    ): ProjectId? {
        val path = basePath?.takeIf { it.isNotBlank() } ?: return null
        resolved[path]?.let { return ProjectId(it) }

        val wanted = normalize(path)
        val match = knownProjects().firstOrNull { summary ->
            summary.path?.takeIf { it.isNotBlank() }?.let { normalize(it) == wanted } == true
        } ?: return null
        resolved[path] = match.id.value
        return match.id
    }

    fun remember(path: String, id: ProjectId) {
        if (path.isNotBlank() && id.value.isNotBlank()) resolved[path] = id.value
    }

    private fun directoryName(path: String): String? =
        runCatching { Paths.get(path).fileName?.toString() }.getOrNull()?.takeIf { it.isNotBlank() }

    fun samePath(left: String, right: String): Boolean =
        left.isNotBlank() && right.isNotBlank() && normalize(left) == normalize(right)

    private fun normalize(path: String): String =
        runCatching { Paths.get(path).toAbsolutePath().normalize().toString() }
            .getOrDefault(path)
            .trimEnd('/')
}

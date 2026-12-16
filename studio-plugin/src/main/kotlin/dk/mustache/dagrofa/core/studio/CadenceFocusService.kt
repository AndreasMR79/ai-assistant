package dk.mustache.dagrofa.core.studio

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import dk.mustache.dagrofa.core.ai.wire.api.ProjectSummary
import dk.mustache.dagrofa.core.ai.wire.ids.ProjectId
import dk.mustache.dagrofa.core.calendar.FocusSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

@Service(Service.Level.APP)
internal class CadenceFocusService(private val scope: CoroutineScope) {

    private val state = MutableStateFlow<FocusSnapshot?>(null)

    private val projects = AtomicReference<List<ProjectSummary>>(emptyList())

    private val refreshedFor = AtomicReference<ProjectId?>(null)

    val focus: StateFlow<FocusSnapshot?> = state.asStateFlow()

    init {
        scope.launch { follow() }
    }

    fun pathOf(id: ProjectId): String? =
        projects.get().firstOrNull { it.id == id }?.path?.takeIf { it.isNotBlank() }

    fun knownProjects(): List<ProjectSummary> = projects.get()

    private suspend fun follow() {
        var backoff = RETRY_MIN_MS
        while (scope.isActive) {
            val attempt = withContext(Dispatchers.IO) {
                refreshProjects()
                CockpitHttp.focus()?.let { accept(it) }
                runCatching { CockpitHttp.streamFocus { snapshot -> accept(snapshot) } }
            }
            attempt.exceptionOrNull()?.let { failure ->
                if (failure is CancellationException) throw failure
                thisLogger().debug("cadence focus stream dropped", failure)
            }
            backoff = if (attempt.isSuccess) RETRY_MIN_MS else (backoff * 2).coerceAtMost(RETRY_MAX_MS)
            delay(backoff)
        }
    }

    private fun accept(snapshot: FocusSnapshot) {
        state.value = snapshot
        val focus = snapshot.focus ?: return
        if (projects.get().any { it.id == focus }) return
        if (refreshedFor.getAndSet(focus) == focus) return
        scope.launch(Dispatchers.IO) { refreshProjects() }
    }

    private fun refreshProjects() {
        val fetched = CockpitHttp.projects()
        if (fetched.isNotEmpty()) projects.set(fetched)
    }

    private companion object {
        private const val RETRY_MIN_MS = 1_000L
        private const val RETRY_MAX_MS = 15_000L
    }
}

internal fun cadenceFocusService(): CadenceFocusService = service()

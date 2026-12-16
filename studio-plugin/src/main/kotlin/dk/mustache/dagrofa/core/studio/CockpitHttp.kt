package dk.mustache.dagrofa.core.studio

import dk.mustache.dagrofa.core.ai.cockpit.CockpitConfig
import dk.mustache.dagrofa.core.ai.wire.api.ActorListResponse
import dk.mustache.dagrofa.core.ai.wire.api.AskListResponse
import dk.mustache.dagrofa.core.ai.wire.api.CockpitSnapshot
import dk.mustache.dagrofa.core.ai.wire.api.ProjectCreateRequest
import dk.mustache.dagrofa.core.ai.wire.api.ProjectListResponse
import dk.mustache.dagrofa.core.ai.wire.api.ProjectSummary
import dk.mustache.dagrofa.core.ai.wire.actors.Actor
import dk.mustache.dagrofa.core.ai.wire.asks.Ask
import dk.mustache.dagrofa.core.ai.wire.ids.ProjectId
import dk.mustache.dagrofa.core.calendar.FocusChooseRequest
import dk.mustache.dagrofa.core.calendar.FocusPauseRequest
import dk.mustache.dagrofa.core.calendar.FocusSnapshot
import dk.mustache.dagrofa.core.calendar.SlotEndEarlyRequest
import dk.mustache.dagrofa.core.calendar.WorkSlot
import dk.mustache.dagrofa.core.calendar.WorkSlotCreateRequest
import dk.mustache.dagrofa.core.calendar.WorkSlotId
import dk.mustache.dagrofa.core.calendar.WorkSlotListResponse
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.KSerializer
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

internal data class CockpitView(
    val snapshot: CockpitSnapshot? = null,
    val actors: List<Actor> = emptyList(),
    val asks: List<Ask> = emptyList(),
    val projects: List<ProjectSummary> = emptyList(),
    val slots: List<WorkSlot> = emptyList(),
    val focus: FocusSnapshot? = null,
    val error: String? = null,
) {
    val offline: Boolean get() = snapshot == null && error != null

    val signature: List<Any?> get() = listOf(
        snapshot?.focusProject,
        snapshot?.agentsRunning,
        snapshot?.agentsTotal,
        snapshot?.processesRunning,
        snapshot?.momentumScore,
        actors,
        asks,
        projects,
        slots,
        error,
    )

    val heroSignature: List<Any?> get() = signature + listOf(
        focus?.slotIsLive,
        focus?.focus,
        focus?.pausedFocus,
        focus?.queue,
        focus?.choice,
    )
}

internal object CockpitHttp {

    private val baseUrl: String =
        System.getenv("DAGROFA_AI_URL")?.takeIf { it.isNotBlank() }
            ?: CockpitConfig.DEFAULT_BASE_URL

    private val token: String? = System.getenv("DAGROFA_AI_TOKEN")?.takeIf { it.isNotBlank() }

    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(2))
        .build()

    private val streamClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(2))
        .build()

    fun fetch(): CockpitView {
        val focus = get("/v1/focus", FocusSnapshot.serializer())
        val snapshot = get("/v1/cockpit", CockpitSnapshot.serializer())
        val actors = get("/v1/actors", ActorListResponse.serializer())
        val asks = get("/v1/asks", AskListResponse.serializer())
        val projects = get("/v1/projects", ProjectListResponse.serializer())
        val slots = get("/v1/calendar/slots", WorkSlotListResponse.serializer())
        if (snapshot == null && actors == null && asks == null && slots == null && focus == null) {
            return CockpitView(error = "no cockpit at $baseUrl")
        }
        return CockpitView(
            snapshot = snapshot,
            actors = actors?.actors.orEmpty(),
            asks = asks?.asks.orEmpty(),
            projects = projects?.projects.orEmpty(),
            slots = slots?.slots.orEmpty(),
            focus = focus,
        )
    }

    fun focus(): FocusSnapshot? = get("/v1/focus", FocusSnapshot.serializer())

    fun chooseFocus(id: ProjectId): FocusSnapshot? {
        val body = cadenceJson.encodeToString(FocusChooseRequest.serializer(), FocusChooseRequest(id))
        val response = postForBody("/v1/focus/choose", body) ?: return null
        return runCatching { cadenceJson.decodeFromString(FocusSnapshot.serializer(), response) }.getOrNull()
    }

    fun streamFocus(onSnapshot: (FocusSnapshot) -> Unit) {
        val builder = HttpRequest.newBuilder(URI.create("$baseUrl/v1/focus/stream"))
            .header("Accept", "text/event-stream")
            .GET()
        token?.let { builder.header("Authorization", "Bearer $it") }
        val response = streamClient.send(builder.build(), HttpResponse.BodyHandlers.ofLines())
        if (response.statusCode() !in 200..299) error("/v1/focus/stream returned ${response.statusCode()}")
        val data = StringBuilder()
        response.body().forEach { line ->
            when {
                line.startsWith("data:") -> {
                    if (data.isNotEmpty()) data.append('\n')
                    data.append(line.removePrefix("data:").removePrefix(" "))
                }
                line.isBlank() -> {
                    if (data.isNotEmpty()) {
                        runCatching { cadenceJson.decodeFromString(FocusSnapshot.serializer(), data.toString()) }
                            .getOrNull()
                            ?.let(onSnapshot)
                    }
                    data.clear()
                }
            }
        }
    }

    fun actors(): List<Actor> =
        get("/v1/actors", ActorListResponse.serializer())?.actors.orEmpty()

    fun projects(): List<ProjectSummary> =
        get("/v1/projects", ProjectListResponse.serializer())?.projects.orEmpty()

    fun pauseFocus(paused: Boolean): FocusSnapshot? {
        val body = cadenceJson.encodeToString(FocusPauseRequest.serializer(), FocusPauseRequest(paused))
        val response = postForBody("/v1/focus/pause", body) ?: return null
        return runCatching { cadenceJson.decodeFromString(FocusSnapshot.serializer(), response) }.getOrNull()
    }

    fun createSlot(request: WorkSlotCreateRequest): WorkSlot? {
        val body = cadenceJson.encodeToString(WorkSlotCreateRequest.serializer(), request)
        val response = postForBody("/v1/calendar/slots", body) ?: return null
        return runCatching { cadenceJson.decodeFromString(WorkSlot.serializer(), response) }.getOrNull()
    }

    fun createProject(name: String, path: String): ProjectSummary? {
        val body = cadenceJson.encodeToString(
            ProjectCreateRequest.serializer(),
            ProjectCreateRequest(name = name, path = path),
        )
        val response = postForBody("/v1/projects", body)
        if (response != null) {
            runCatching { cadenceJson.decodeFromString(ProjectSummary.serializer(), response) }
                .getOrNull()
                ?.let { return it }
        }
        return projects().firstOrNull { summary ->
            summary.path?.let { CadenceProjects.samePath(it, path) } == true
        }
    }

    fun endSlotEarly(id: WorkSlotId, date: LocalDate, at: LocalTime): Boolean {
        val path = "/v1/calendar/slots/${URLEncoder.encode(id.value, StandardCharsets.UTF_8)}/end-early"
        val body = cadenceJson.encodeToString(
            SlotEndEarlyRequest.serializer(),
            SlotEndEarlyRequest(date = date, at = at),
        )
        return post(path, body)
    }

    private fun <T> get(path: String, serializer: KSerializer<T>): T? = runCatching {
        val builder = HttpRequest.newBuilder(URI.create("$baseUrl$path"))
            .timeout(Duration.ofSeconds(3))
            .GET()
        token?.let { builder.header("Authorization", "Bearer $it") }
        val response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) return null
        cadenceJson.decodeFromString(serializer, response.body())
    }.getOrNull()

    private fun post(path: String, body: String): Boolean = postForBody(path, body) != null

    private fun postForBody(path: String, body: String): String? = runCatching {
        val builder = HttpRequest.newBuilder(URI.create("$baseUrl$path"))
            .timeout(Duration.ofSeconds(5))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
        token?.let { builder.header("Authorization", "Bearer $it") }
        val response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) return null
        response.body()
    }.getOrNull()
}

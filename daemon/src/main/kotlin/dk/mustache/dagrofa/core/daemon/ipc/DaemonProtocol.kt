package dk.mustache.dagrofa.core.daemon.ipc

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal val daemonIpcJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    classDiscriminator = "cmd"
}

@Serializable
sealed interface DaemonRequest {
    @Serializable
    @SerialName("register")
    data class Register(
        val id: String,
        val kind: String,
        val project: String,
        val name: String,
        val pid: Long,
    ) : DaemonRequest

    @Serializable
    @SerialName("list")
    data object ListActors : DaemonRequest

    @Serializable
    @SerialName("stop")
    data class Stop(val id: String) : DaemonRequest

    @Serializable
    @SerialName("emit")
    data class Emit(val eventJson: String) : DaemonRequest

    @Serializable
    @SerialName("type")
    data class Type(val id: String, val text: String) : DaemonRequest
}

@Serializable
data class ActorInfo(
    val id: String,
    val kind: String,
    val project: String,
    val name: String,
    val pid: Long,
    val status: String,
)

@Serializable
data class ListResponse(val actors: List<ActorInfo>)

@Serializable
data class SimpleResponse(val ok: Boolean, val message: String = "")

@Serializable
data class ControlMessage(val msg: String) {
    companion object {
        const val STOP = "stop"
        const val TYPE = "type"
        const val ACCEPTS_TYPING = "accepts-typing"
    }
}

@Serializable
data class TypeMessage(val msg: String, val text: String)

internal fun typeLine(text: String): String =
    daemonIpcJson.encodeToString(TypeMessage.serializer(), TypeMessage(ControlMessage.TYPE, text))

internal fun dispatchControl(line: String, onStop: () -> Unit, onType: (String) -> Unit) {
    val control = runCatching { daemonIpcJson.decodeFromString(ControlMessage.serializer(), line) }.getOrNull()
    when (control?.msg) {
        ControlMessage.STOP -> onStop()
        ControlMessage.TYPE -> runCatching { daemonIpcJson.decodeFromString(TypeMessage.serializer(), line) }
            .getOrNull()
            ?.let { onType(it.text) }
    }
}

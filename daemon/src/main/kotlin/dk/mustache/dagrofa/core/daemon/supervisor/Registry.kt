package dk.mustache.dagrofa.core.daemon.supervisor

import dk.mustache.dagrofa.core.daemon.ipc.ActorInfo
import java.util.concurrent.ConcurrentHashMap

class RegisteredActor(
    val info: ActorInfo,
    val requestStop: () -> Unit,
    val type: (String) -> Unit = {},
) {
    @Volatile
    var acceptsTyping: Boolean = false
}

class Registry {
    private val actors = ConcurrentHashMap<String, RegisteredActor>()

    fun register(actor: RegisteredActor) {
        actors[actor.info.id] = actor
    }

    fun deregister(id: String) {
        actors.remove(id)
    }

    fun get(id: String): RegisteredActor? = actors[id]

    fun acceptTyping(id: String) {
        actors[id]?.acceptsTyping = true
    }

    fun typeInto(id: String, text: String): Boolean {
        val actor = actors[id]?.takeIf { it.acceptsTyping } ?: return false
        actor.type(text)
        return true
    }

    fun all(): List<ActorInfo> = actors.values.map { it.info }
}

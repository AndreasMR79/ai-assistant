package dk.mustache.dagrofa.core.daemon.supervisor

import dk.mustache.dagrofa.core.ai.wire.actors.ActorKind
import dk.mustache.dagrofa.core.ai.wire.ids.ActorId

enum class ActorLifecycle { STARTING, THINKING, WRITING, WAITING, IDLE, STOPPED }

data class Actor(
    val id: ActorId,
    val kind: ActorKind,
    val projectId: String,
    val name: String,
    val command: List<String>,
    var pid: Long = -1L,
    var lifecycle: ActorLifecycle = ActorLifecycle.STARTING,
)

package dk.mustache.dagrofa.core.daemon.ipc

import dk.mustache.dagrofa.core.ai.terminal.PromptInjector

object DaemonPromptInjector : PromptInjector {
    override val available: Boolean get() = DaemonClient.isDaemonRunning()

    override fun inject(actorId: String, text: String): Boolean {
        val reply = DaemonClient.request(DaemonRequest.Type(actorId, text)) ?: return false
        return runCatching { daemonIpcJson.decodeFromString(SimpleResponse.serializer(), reply).ok }.getOrDefault(false)
    }
}

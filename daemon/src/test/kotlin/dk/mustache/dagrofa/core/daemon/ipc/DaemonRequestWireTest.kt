package dk.mustache.dagrofa.core.daemon.ipc

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

// The Android Studio plugin (:studio-plugin) speaks this protocol without
// depending on :daemon, so it mirrors DaemonRequest by hand. These are the exact
// literals CadenceRequestWireTest asserts the plugin produces; if DaemonRequest
// changes shape, this fails instead of the plugin silently going quiet.
class DaemonRequestWireTest {

    private val registerFromPlugin =
        """{"cmd":"register","id":"studio-4242","kind":"agent","project":"dagrofa-core",""" +
            """"name":"Claude Code","pid":4242}"""

    private val emitFromPlugin =
        """{"cmd":"emit","eventJson":"{\"type\":\"actor.start\"}"}"""

    @Test
    fun `the plugin's register request decodes`() {
        val request = daemonIpcJson.decodeFromString(DaemonRequest.serializer(), registerFromPlugin)
        val register = assertIs<DaemonRequest.Register>(request)
        assertEquals("studio-4242", register.id)
        assertEquals("agent", register.kind)
        assertEquals("dagrofa-core", register.project)
        assertEquals("Claude Code", register.name)
        assertEquals(4242L, register.pid)
    }

    @Test
    fun `the plugin's emit request decodes and carries the event json`() {
        val request = daemonIpcJson.decodeFromString(DaemonRequest.serializer(), emitFromPlugin)
        val emit = assertIs<DaemonRequest.Emit>(request)
        assertEquals("""{"type":"actor.start"}""", emit.eventJson)
    }

    @Test
    fun `the daemon re-encodes register to the same bytes the plugin sends`() {
        val encoded = daemonIpcJson.encodeToString(
            DaemonRequest.serializer(),
            DaemonRequest.Register(
                id = "studio-4242",
                kind = "agent",
                project = "dagrofa-core",
                name = "Claude Code",
                pid = 4242L,
            ),
        )
        assertEquals(registerFromPlugin, encoded)
    }
}

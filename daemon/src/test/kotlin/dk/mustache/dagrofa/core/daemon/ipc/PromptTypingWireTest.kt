package dk.mustache.dagrofa.core.daemon.ipc

import dk.mustache.dagrofa.core.daemon.supervisor.RegisteredActor
import dk.mustache.dagrofa.core.daemon.supervisor.Registry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PromptTypingWireTest {

    @Test
    fun `a type request round-trips on the wire`() {
        val encoded = daemonIpcJson.encodeToString(DaemonRequest.serializer(), DaemonRequest.Type("act-1", "fix it\nplease"))
        assertEquals("""{"cmd":"type","id":"act-1","text":"fix it\nplease"}""", encoded)
        val decoded = assertIs<DaemonRequest.Type>(daemonIpcJson.decodeFromString(DaemonRequest.serializer(), encoded))
        assertEquals("fix it\nplease", decoded.text)
    }

    @Test
    fun `the stop message stays exactly what the studio plugin parses`() {
        assertEquals("""{"msg":"stop"}""", daemonIpcJson.encodeToString(ControlMessage.serializer(), ControlMessage(ControlMessage.STOP)))
    }

    @Test
    fun `control lines dispatch stop and typed text`() {
        val typed = mutableListOf<String>()
        var stops = 0

        dispatchControl("""{"msg":"stop"}""", onStop = { stops++ }, onType = { typed += it })
        dispatchControl(typeLine("hello"), onStop = { stops++ }, onType = { typed += it })
        dispatchControl("garbage", onStop = { stops++ }, onType = { typed += it })

        assertEquals(1, stops)
        assertEquals(listOf("hello"), typed)
    }

    @Test
    fun `only an actor that declared it accepts typing is typed into`() {
        val registry = Registry()
        val typed = mutableListOf<String>()
        val info = ActorInfo("act-1", "agent", "alpha", "claude", 1L, "running")
        registry.register(RegisteredActor(info, requestStop = {}, type = { typed += it }))
        registry.register(RegisteredActor(info.copy(id = "studio-2"), requestStop = {}, type = { typed += "wrong" }))

        assertFalse(registry.typeInto("act-1", "too early"))
        registry.acceptTyping("act-1")

        assertTrue(registry.typeInto("act-1", "hello"))
        assertFalse(registry.typeInto("studio-2", "hello"))
        assertFalse(registry.typeInto("nobody", "hello"))
        assertEquals(listOf("hello"), typed)
    }
}

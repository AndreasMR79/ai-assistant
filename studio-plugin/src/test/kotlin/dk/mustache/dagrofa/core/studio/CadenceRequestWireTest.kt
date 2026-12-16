package dk.mustache.dagrofa.core.studio

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class CadenceRequestWireTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "cmd"
    }

    @Test
    fun `register keeps the daemon wire shape`() {
        assertEquals(
            CadenceRequestWire.REGISTER,
            json.encodeToString(
                CadenceRequest.serializer(),
                CadenceRequest.Register(
                    id = "studio-4242",
                    kind = "agent",
                    project = "dagrofa-core",
                    name = "Claude Code",
                    pid = 4242L,
                ),
            ),
        )
    }

    @Test
    fun `emit keeps the daemon wire shape`() {
        assertEquals(
            CadenceRequestWire.EMIT,
            json.encodeToString(
                CadenceRequest.serializer(),
                CadenceRequest.Emit(eventJson = """{"type":"actor.start"}"""),
            ),
        )
    }
}

object CadenceRequestWire {
    const val REGISTER: String =
        """{"cmd":"register","id":"studio-4242","kind":"agent","project":"dagrofa-core",""" +
            """"name":"Claude Code","pid":4242}"""

    const val EMIT: String =
        """{"cmd":"emit","eventJson":"{\"type\":\"actor.start\"}"}"""
}

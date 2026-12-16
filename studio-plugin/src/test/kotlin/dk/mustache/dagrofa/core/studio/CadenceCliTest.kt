package dk.mustache.dagrofa.core.studio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CadenceCliTest {

    private val env = mapOf(
        "HOME" to "/Users/me",
        "PATH" to "/usr/bin:/usr/local/bin",
    )

    @Test
    fun `the started command supervises the agent instead of running it bare`() {
        assertEquals(
            "'/usr/local/bin/dagrofa-ai' run --kind=agent --project='dagrofa-core' -- 'claude'",
            CadenceCli.superviseCommand(
                cli = "/usr/local/bin/dagrofa-ai",
                projectSlug = "dagrofa-core",
                agentCommand = "claude",
            ),
        )
    }

    @Test
    fun `extra agent arguments stay on the agent side of the separator`() {
        assertEquals(
            "'/usr/local/bin/dagrofa-ai' run --kind=agent --project='dagrofa-core' -- 'claude' '--model' 'opus'",
            CadenceCli.superviseCommand(
                cli = "/usr/local/bin/dagrofa-ai",
                projectSlug = "dagrofa-core",
                agentCommand = "claude --model opus",
            ),
        )
    }

    @Test
    fun `a path with a space or a quote in it is still one argument`() {
        assertEquals(
            "'/Users/me/my tools/dagrofa-ai' run --kind=agent --project='it'\\''s-mine' -- 'claude'",
            CadenceCli.superviseCommand(
                cli = "/Users/me/my tools/dagrofa-ai",
                projectSlug = "it's-mine",
                agentCommand = "claude",
            ),
        )
    }

    @Test
    fun `an explicit launcher wins over everything on PATH`() {
        assertEquals(
            "/opt/cadence/dagrofa-ai",
            CadenceCli.resolve(
                projectBasePath = "/Users/me/dagrofa-core",
                env = (env + (CLI_PATH_ENV to "/opt/cadence/dagrofa-ai"))::get,
                isExecutable = { true },
            ),
        )
    }

    @Test
    fun `an IDE with a bare PATH still finds a user install`() {
        assertEquals(
            "/Users/me/.local/bin/dagrofa-ai",
            CadenceCli.resolve(
                projectBasePath = null,
                env = mapOf("HOME" to "/Users/me", "PATH" to "/usr/bin")::get,
                isExecutable = { it == "/Users/me/.local/bin/dagrofa-ai" },
            ),
        )
    }

    @Test
    fun `an uninstalled CLI falls back to the checkout's gradle launcher`() {
        val launcher = "/Users/me/dagrofa-core/daemon/build/install/dagrofa-ai/bin/dagrofa-ai"
        assertEquals(
            launcher,
            CadenceCli.resolve(
                projectBasePath = "/Users/me/dagrofa-core",
                env = env::get,
                isExecutable = { it == launcher },
            ),
        )
    }

    @Test
    fun `no CLI anywhere resolves to nothing rather than to a bare name`() {
        assertNull(
            CadenceCli.resolve(
                projectBasePath = "/Users/me/other-project",
                env = env::get,
                isExecutable = { false },
            ),
        )
    }

    @Test
    fun `the launcher and the java process it execs into both read as supervisors`() {
        assertTrue(
            CadenceCli.isSupervisorProcess(
                command = "/bin/bash",
                arguments = listOf("/usr/local/bin/dagrofa-ai", "run", "--kind=agent", "--", "claude"),
            ),
        )
        assertTrue(
            CadenceCli.isSupervisorProcess(
                command = "/opt/jdk/bin/java",
                arguments = listOf(
                    "-classpath",
                    "/Users/me/dagrofa-core/daemon/build/install/dagrofa-ai/lib/daemon.jar",
                    "dk.mustache.dagrofa.core.daemon.MainKt",
                    "run",
                    "--kind=agent",
                    "--",
                    "claude",
                ),
            ),
        )
    }

    @Test
    fun `the daemon itself and a plain agent are not supervisors`() {
        assertFalse(
            CadenceCli.isSupervisorProcess("/usr/local/bin/dagrofa-ai", listOf("daemon")),
        )
        assertFalse(
            CadenceCli.isSupervisorProcess("/Users/me/.local/bin/claude", listOf("--model", "opus")),
        )
    }
}

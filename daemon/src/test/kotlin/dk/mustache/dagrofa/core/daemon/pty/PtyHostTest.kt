package dk.mustache.dagrofa.core.daemon.pty

import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PtyHostTest {

    @Test
    fun spawn_runs_the_command_under_a_pty_and_reports_its_exit_code() {
        val pty = PtyHost.spawn(listOf("sh", "-c", "echo hello-from-pty; exit 7"), workingDir = null)
        val output = pty.stdout.readUpTo("hello-from-pty")
        assertTrue(pty.pid > 0, "child pid must be real")
        assertTrue(output.contains("hello-from-pty"), "output was: $output")
        assertEquals(7, pty.waitFor())
    }

    @Test
    fun writeBytes_forwards_raw_keystrokes_to_the_child_stdin() {
        val pty = PtyHost.spawn(listOf("sh", "-c", "read line; echo \"got:\$line\""), workingDir = null)
        val typed = "arrow[Akeys\n".toByteArray(Charsets.UTF_8)
        pty.writeBytes(typed, 0, typed.size)
        val output = pty.stdout.readUpTo("got:")
        assertTrue(output.contains("got:arrow"), "output was: $output")
        assertEquals(0, pty.waitFor())
    }

    @Test
    fun stdin_is_non_canonical_so_a_single_keystroke_reaches_the_child_without_enter() {
        val pty = PtyHost.spawn(listOf("sh", "-c", "dd bs=1 count=1 2>/dev/null | od -An -c"), workingDir = null)
        pty.writeBytes(byteArrayOf('y'.code.toByte()), 0, 1)
        val output = pty.stdout.readUpTo("y")
        assertTrue(output.contains("y"), "single keystroke never reached the child; output was: $output")
        pty.destroy()
    }

    @Test
    fun initial_size_is_pushed_into_the_child_pty() {
        val pty = PtyHost.spawn(
            listOf("sh", "-c", "stty size </dev/tty"),
            workingDir = null,
            initialColumns = 133,
            initialRows = 41,
        )
        val output = pty.stdout.readUpTo("41")
        assertTrue(output.contains("41 133"), "expected '41 133' (rows cols), got: $output")
        pty.waitFor()
    }

    @Test
    fun setWinSize_is_visible_to_the_child_and_ignores_nonsense_values() {
        val pty = PtyHost.spawn(
            listOf("sh", "-c", "read _; stty size </dev/tty"),
            workingDir = null,
            initialColumns = 80,
            initialRows = 24,
        )
        pty.setWinSize(0, 0)
        pty.setWinSize(-5, 10)
        pty.setWinSize(150, 50)
        pty.writeBytes("\n".toByteArray(), 0, 1)
        val output = pty.stdout.readUpTo("50")
        assertTrue(output.contains("50 150"), "expected '50 150' (rows cols), got: $output")
        pty.waitFor()
    }

    @Test
    fun extra_env_reaches_the_child_and_TERM_defaults_to_xterm_256color() {
        val pty = PtyHost.spawn(
            listOf("sh", "-c", "echo \"env:\$DAGROFA_AI_CONTEXT_FILE:\$TERM\""),
            workingDir = null,
            extraEnv = mapOf("DAGROFA_AI_CONTEXT_FILE" to "/tmp/primer.md"),
        )
        val output = pty.stdout.readUpTo("env:")
        assertTrue(
            output.contains("env:/tmp/primer.md:xterm-256color"),
            "output was: $output",
        )
        pty.waitFor()
    }

    @Test
    fun working_directory_is_honoured() {
        val dir = System.getProperty("java.io.tmpdir").trimEnd('/')
        val pty = PtyHost.spawn(listOf("sh", "-c", "pwd"), workingDir = dir)
        val output = pty.stdout.readUpTo("/")
        assertTrue(
            output.trim().endsWith(dir.substringAfterLast('/')),
            "output was: $output",
        )
        pty.waitFor()
    }

    @Test
    fun arguments_with_shell_metacharacters_survive_the_sh_wrapper() {
        val nasty = "it's \$HOME `whoami` \"quoted\" & done"
        val pty = PtyHost.spawn(listOf("echo", nasty), workingDir = null)
        val output = pty.stdout.readUpTo("done")
        assertTrue(output.contains(nasty), "argument was mangled; output was: $output")
        pty.waitFor()
    }

    @Test
    fun child_gets_the_login_shell_path_not_the_launchd_default() {
        val loginPath = loginShellPathFromStrippedEnv()
        if (loginPath == null || loginPath == STRIPPED_PATH) return
        val pty = PtyHost.spawn(
            listOf("sh", "-c", "printf '%s\\n' \"\$PATH\"; echo path-done"),
            workingDir = null,
            extraEnv = mapOf("PATH" to STRIPPED_PATH),
        )
        val output = pty.stdout.readUpTo("path-done")
        pty.waitFor()
        val childPath = output.lineSequence().first { it.contains('/') }.trim()
        assertEquals(
            loginPath.split(':').filter { it.isNotBlank() }.toSet(),
            childPath.split(':').filter { it.isNotBlank() }.toSet(),
            "child PATH must match the user's shell PATH; output was: $output",
        )
    }

    @Test
    fun destroy_terminates_a_long_running_child() {
        val pty = PtyHost.spawn(listOf("sh", "-c", "echo up; sleep 300"), workingDir = null)
        pty.stdout.readUpTo("up")
        assertTrue(pty.isAlive)
        pty.destroy()
        val exit = pty.waitFor()
        assertTrue(!pty.isAlive, "child must be gone after destroy()")
        assertTrue(exit != 0, "a SIGTERMed child must not report a clean exit; got $exit")
    }
}

private const val STRIPPED_PATH = "/usr/bin:/bin:/usr/sbin:/sbin"

private fun loginShellPathFromStrippedEnv(): String? = runCatching {
    val shell = System.getenv("SHELL")?.takeIf { it.isNotBlank() } ?: "/bin/sh"
    val builder = ProcessBuilder(shell, "-l", "-i", "-c", "printf '%s' \"\$PATH\"")
        .redirectErrorStream(false)
    builder.environment()["PATH"] = STRIPPED_PATH
    val process = builder.start()
    val out = process.inputStream.bufferedReader().readText().trim()
    process.waitFor(10, TimeUnit.SECONDS)
    out.takeIf { it.isNotBlank() }
}.getOrNull()

private fun InputStream.readUpTo(marker: String, timeoutMs: Long = 10_000): String {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
    val seen = StringBuilder()
    val buf = ByteArray(4096)
    while (System.nanoTime() < deadline) {
        val n = try {
            read(buf)
        } catch (_: Exception) {
            break
        }
        if (n < 0) break
        seen.append(String(buf, 0, n, Charsets.UTF_8))
        if (seen.contains(marker)) break
    }
    return seen.toString()
}

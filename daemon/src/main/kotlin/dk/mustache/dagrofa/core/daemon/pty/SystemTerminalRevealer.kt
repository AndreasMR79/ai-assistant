package dk.mustache.dagrofa.core.daemon.pty

import dk.mustache.dagrofa.core.ai.terminal.AgentHost
import dk.mustache.dagrofa.core.ai.terminal.AgentHostProbe
import dk.mustache.dagrofa.core.ai.terminal.RevealOutcome
import dk.mustache.dagrofa.core.ai.terminal.TerminalRevealer
import dk.mustache.dagrofa.core.ai.terminal.agentHostForBundle
import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger("cadence.reveal")

private const val MAX_ANCESTOR_HOPS = 12

object SystemTerminalRevealer : TerminalRevealer, AgentHostProbe {
    override val available: Boolean =
        System.getProperty("os.name").orEmpty().contains("Mac", ignoreCase = true)

    override fun hostOf(pid: Long): AgentHost {
        if (!available) return AgentHost.Unknown
        return agentHostForBundle(owningAppBundle(pid))
    }

    override fun reveal(pid: Long): RevealOutcome {
        if (!available) return RevealOutcome.Unsupported
        val bundle = owningAppBundle(pid)
        val ttys = candidateTtys(pid)
        if (bundle == null) {
            logger.info("no owning application found for pid $pid (ttys=$ttys)")
            return RevealOutcome.NotFound
        }
        if (agentHostForBundle(bundle) is AgentHost.Ide) {
            val idePid = bundlePid(pid, bundle)
            if (idePid != null && StudioRevealClient.reveal(StudioRevealClient.cadenceHome, idePid, pid)) {
                logger.info("revealed pid $pid through the Cadence plugin in $bundle (ide pid $idePid)")
                return RevealOutcome.FocusedTab
            }
            logger.info("the Cadence plugin in $bundle did not reveal pid $pid (ide pid $idePid)")
        }
        val focused = ttys.firstOrNull { focusTabByTty(bundle, it) }
        val activated = activate(bundle)
        logger.info("revealed pid $pid in $bundle (tried=$ttys, focused=$focused)")
        return when {
            focused != null -> RevealOutcome.FocusedTab
            activated -> RevealOutcome.ActivatedApp
            else -> RevealOutcome.NotFound
        }
    }

    internal fun ancestry(pid: Long): List<Long> {
        val chain = mutableListOf<Long>()
        var handle = ProcessHandle.of(pid).orElse(null) ?: return chain
        repeat(MAX_ANCESTOR_HOPS) {
            chain += handle.pid()
            handle = handle.parent().orElse(null) ?: return chain
        }
        return chain
    }

    internal fun candidateTtys(pid: Long): List<String> =
        ancestry(pid).mapNotNull { ttyOf(it) }.distinct().reversed()

    internal fun supervisorOf(pid: Long): Long? =
        ProcessHandle.of(pid).orElse(null)?.parent()?.orElse(null)?.pid()

    internal fun owningAppBundle(pid: Long): String? =
        ancestry(pid).firstNotNullOfOrNull { appBundleOfProcess(it) }

    private fun bundlePid(pid: Long, bundle: String): Long? =
        ancestry(pid).firstOrNull { appBundleOfProcess(it) == bundle }

    private fun appBundleOfProcess(pid: Long): String? {
        val command = ProcessHandle.of(pid).orElse(null)
            ?.info()?.command()?.orElse(null) ?: return null
        return bundleOfCommand(command)
    }

    internal fun bundleOfCommand(command: String): String? {
        val marker = ".app/Contents/MacOS/"
        val index = command.indexOf(marker)
        return if (index > 0) command.substring(0, index + ".app".length) else null
    }

    internal fun ttyOf(pid: Long): String? {
        val raw = runShell("ps -o tty= -p $pid")?.trim() ?: return null
        if (raw.isEmpty() || raw == "??" || raw == "?" || raw == "-") return null
        return if (raw.startsWith("/dev/")) raw else "/dev/$raw"
    }

    private fun activate(bundlePath: String): Boolean =
        runShell(activateCommand(bundlePath)) != null

    internal fun activateCommand(bundlePath: String): String = "open ${shellQuote(bundlePath)}"

    private fun focusTabByTty(bundlePath: String, tty: String): Boolean = when {
        bundlePath.endsWith("/Terminal.app") -> runAppleScript(
            """
            tell application "Terminal"
                repeat with w in windows
                    repeat with t in tabs of w
                        if tty of t is ${'"'}$tty${'"'} then
                            set selected of t to true
                            set index of w to 1
                            set frontmost of w to true
                            return "ok"
                        end if
                    end repeat
                end repeat
            end tell
            return "miss"
            """.trimIndent(),
        ) == "ok"

        bundlePath.endsWith("/iTerm.app") || bundlePath.endsWith("/iTerm2.app") -> runAppleScript(
            """
            tell application "iTerm"
                repeat with w in windows
                    repeat with t in tabs of w
                        repeat with s in sessions of t
                            if tty of s is ${'"'}$tty${'"'} then
                                select w
                                select t
                                select s
                                return "ok"
                            end if
                        end repeat
                    end repeat
                end repeat
            end tell
            return "miss"
            """.trimIndent(),
        ) == "ok"

        else -> false
    }

    private fun runAppleScript(script: String): String? =
        runProcess(listOf("osascript", "-e", script))?.trim()

    private fun runShell(command: String): String? =
        runProcess(listOf("sh", "-c", command))

    private fun runProcess(command: List<String>): String? = runCatching {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val out = process.inputStream.bufferedReader().readText()
        process.waitFor()
        if (process.exitValue() == 0) out else null
    }.getOrNull()

    private fun shellQuote(arg: String): String = "'" + arg.replace("'", "'\\''") + "'"
}

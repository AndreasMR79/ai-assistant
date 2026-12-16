package dk.mustache.dagrofa.core.daemon.notify

import dk.mustache.dagrofa.core.ai.wire.ids.ProjectId
import dk.mustache.dagrofa.core.calendar.FocusDeeplinks
import dk.mustache.dagrofa.core.calendar.FocusNotification
import dk.mustache.dagrofa.core.calendar.FocusNotifier
import dk.mustache.dagrofa.core.calendar.parseFocusDeeplink
import dk.mustache.dagrofa.core.daemon.DaemonConfig
import dk.mustache.dagrofa.core.reminders.ReminderDeeplinks
import dk.mustache.dagrofa.core.reminders.parseReminderDeeplink
import org.slf4j.LoggerFactory
import java.awt.Desktop
import java.nio.file.Files
import java.nio.file.Path
import kotlin.concurrent.thread

private val logger = LoggerFactory.getLogger("cadence.notify")

private const val DEEPLINK_POLL_MS = 700L

private val TERMINAL_NOTIFIER_PATHS = listOf(
    "/opt/homebrew/bin/terminal-notifier",
    "/usr/local/bin/terminal-notifier",
)

object MacFocusNotifier : FocusNotifier {

    override val available: Boolean =
        System.getProperty("os.name").orEmpty().contains("Mac", ignoreCase = true)

    val deeplinkFile: Path = DaemonConfig.home.resolve("focus-deeplink")

    private val terminalNotifier: String? by lazy { findTerminalNotifier() }

    private var watching = false

    override fun post(notification: FocusNotification) {
        if (!available) return
        runCatching { Files.createDirectories(DaemonConfig.home) }
        val command = command(notification)
        thread(isDaemon = true, name = "focus-notify") {
            runCatching { ProcessBuilder(command).redirectErrorStream(true).start().waitFor() }
                .onFailure { logger.info("focus notification failed: ${it.message}") }
        }
    }

    fun watchDeeplinks() {
        if (!available || watching) return
        watching = true
        runCatching {
            Files.createDirectories(DaemonConfig.home)
            Files.deleteIfExists(deeplinkFile)
        }
        thread(isDaemon = true, name = "focus-deeplink-watch") {
            while (true) {
                for (line in drainDeeplinkLines(deeplinkFile)) {
                    val projectId = parseFocusDeeplink(line)
                    val reminderId = parseReminderDeeplink(line)
                    if (projectId == null && reminderId == null) continue
                    logger.info("deeplink ${line.trim()}")
                    requestForeground()
                    projectId?.let(FocusDeeplinks::request)
                    reminderId?.let(ReminderDeeplinks::request)
                }
                Thread.sleep(DEEPLINK_POLL_MS)
            }
        }
    }

    internal fun command(notification: FocusNotification): List<String> {
        val notifier = terminalNotifier
        if (notifier != null) {
            return listOf(
                notifier,
                "-title", notification.heading,
                "-subtitle", notification.title,
                "-message", notification.body + " · " + notification.hint,
                "-sound", "Ping",
                "-group", notification.group,
                "-execute", executeCommand(notification),
            )
        }
        return listOf("osascript", "-e", appleScript(notification))
    }

    internal fun executeCommand(notification: FocusNotification): String =
        "printf '%s\\n' " + shellQuote(notification.deeplink) +
            " >> " + shellQuote(deeplinkFile.toString())

    internal fun appleScript(notification: FocusNotification): String =
        "display notification " + appleQuote(notification.body) +
            " with title " + appleQuote(notification.heading) +
            " subtitle " + appleQuote(notification.title) +
            " sound name \"Ping\""

    internal fun drainDeeplinks(file: Path): List<ProjectId> =
        drainDeeplinkLines(file).mapNotNull { parseFocusDeeplink(it) }

    internal fun drainDeeplinkLines(file: Path): List<String> {
        if (!Files.isRegularFile(file)) return emptyList()
        val lines = runCatching { Files.readAllLines(file) }.getOrElse { return emptyList() }
        runCatching { Files.deleteIfExists(file) }
        return lines
    }

    private fun requestForeground() {
        runCatching {
            val desktop = Desktop.getDesktop()
            if (desktop.isSupported(Desktop.Action.APP_REQUEST_FOREGROUND)) desktop.requestForeground(true)
        }
    }

    private fun findTerminalNotifier(): String? {
        TERMINAL_NOTIFIER_PATHS.firstOrNull { Files.isExecutable(Path.of(it)) }?.let { return it }
        val resolved = runCatching {
            val process = ProcessBuilder("sh", "-c", "command -v terminal-notifier")
                .redirectErrorStream(true)
                .start()
            val out = process.inputStream.bufferedReader().readText().trim()
            process.waitFor()
            if (process.exitValue() == 0) out else null
        }.getOrNull()
        return resolved?.takeIf { it.isNotBlank() && Files.isExecutable(Path.of(it)) }
    }

    private fun shellQuote(arg: String): String = "'" + arg.replace("'", "'\\''") + "'"

    private fun appleQuote(arg: String): String =
        "\"" + arg.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}

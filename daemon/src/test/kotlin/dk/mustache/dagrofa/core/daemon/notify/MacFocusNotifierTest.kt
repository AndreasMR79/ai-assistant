package dk.mustache.dagrofa.core.daemon.notify

import dk.mustache.dagrofa.core.ai.wire.ids.ProjectId
import dk.mustache.dagrofa.core.calendar.FocusNotification
import dk.mustache.dagrofa.core.calendar.focusDeeplink
import dk.mustache.dagrofa.core.calendar.parseFocusDeeplink
import dk.mustache.dagrofa.core.reminders.ReminderId
import dk.mustache.dagrofa.core.reminders.parseReminderDeeplink
import dk.mustache.dagrofa.core.reminders.reminderDeeplink
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MacFocusNotifierTest {
    private val alpha = ProjectId("alpha")

    private fun notification(
        title: String = "alpha has no agent",
        body: String = "Slot \"Morning\" is running",
    ) = FocusNotification(
        projectId = alpha,
        title = title,
        body = body,
        deeplink = focusDeeplink(alpha),
    )

    @Test
    fun commandCarriesTitleBodyAndDeeplink() {
        val command = MacFocusNotifier.command(notification())
        assertTrue(command.first().endsWith("terminal-notifier") || command.first() == "osascript")
        assertTrue(command.any { it.contains("alpha has no agent") })
        if (command.first() == "osascript") {
            assertTrue(command.last().startsWith("display notification "))
        } else {
            assertTrue(command.any { it.contains(focusDeeplink(alpha)) })
        }
    }

    @Test
    fun executeCommandAppendsTheDeeplinkToTheInboxFile() {
        val execute = MacFocusNotifier.executeCommand(notification())
        assertTrue(execute.contains("'${focusDeeplink(alpha)}'"))
        assertTrue(execute.contains(">> '${MacFocusNotifier.deeplinkFile}'"))
    }

    @Test
    fun appleScriptEscapesQuotes() {
        val script = MacFocusNotifier.appleScript(notification(body = "slot \"Morning\" is running"))
        assertTrue(script.contains("\\\"Morning\\\""))
        assertTrue(script.startsWith("display notification "))
    }

    @Test
    fun drainingReadsEveryDeeplinkAndClearsTheFile() {
        val dir = createTempDirectory("focus-deeplink")
        val file = dir.resolve("focus-deeplink")
        Files.write(file, listOf(focusDeeplink(alpha), "garbage", focusDeeplink(ProjectId("beta"))))

        val drained = MacFocusNotifier.drainDeeplinks(file)

        assertEquals(listOf(alpha, ProjectId("beta")), drained)
        assertTrue(!Files.exists(file))
        assertEquals(emptyList(), MacFocusNotifier.drainDeeplinks(file))
    }

    @Test
    fun aReminderNotificationCarriesItsOwnHeadingAndDeeplink() {
        val reminder = FocusNotification(
            projectId = null,
            title = "Call the dentist",
            body = "Errands · 14:30",
            deeplink = reminderDeeplink(ReminderId("r1")),
            heading = "Cadence · reminder",
            group = "cadence-reminder-r1",
            hint = "click to open it",
        )

        assertTrue(MacFocusNotifier.appleScript(reminder).contains("\"Cadence · reminder\""))
        assertTrue(MacFocusNotifier.executeCommand(reminder).contains("'${reminderDeeplink(ReminderId("r1"))}'"))
    }

    @Test
    fun drainingKeepsReminderDeeplinksForTheirOwnRoute() {
        val dir = createTempDirectory("focus-deeplink")
        val file = dir.resolve("focus-deeplink")
        Files.write(file, listOf(focusDeeplink(alpha), reminderDeeplink(ReminderId("r1"))))

        val lines = MacFocusNotifier.drainDeeplinkLines(file)

        assertEquals(listOf(ReminderId("r1")), lines.mapNotNull { parseReminderDeeplink(it) })
        assertEquals(listOf(alpha), lines.mapNotNull { parseFocusDeeplink(it) })
    }
}

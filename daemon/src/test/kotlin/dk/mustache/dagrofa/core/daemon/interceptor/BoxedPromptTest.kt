package dk.mustache.dagrofa.core.daemon.interceptor

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private val ansiEscape = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")

private fun asSupervisorSees(raw: String): String = ansiEscape.replace(raw, "").trim()

private fun detect(raw: String) = PromptDetector.detect(asSupervisorSees(raw))

class BoxedPromptTest {

    @Test
    fun boxed_question_line_is_detected() {
        val line = "\u001B[1m│\u001B[0m Do you want to proceed?                       \u001B[1m│\u001B[0m"
        assertNotNull(detect(line), "boxed question should be seen as an ask: '${asSupervisorSees(line)}'")
    }

    @Test
    fun boxed_option_list_is_detected() {
        val line = "\u001B[1m│\u001B[0m \u001B[36m❯ 1. Yes\u001B[0m                              \u001B[1m│\u001B[0m"
        assertNotNull(detect(line), "boxed option row should be seen as an ask: '${asSupervisorSees(line)}'")
    }

    @Test
    fun boxed_yes_no_is_detected() {
        val line = "\u001B[1m│\u001B[0m Overwrite existing file? (y/n)                \u001B[1m│\u001B[0m"
        assertNotNull(detect(line), "boxed y/n should be seen as an ask: '${asSupervisorSees(line)}'")
    }

    @Test
    fun boxed_permission_request_is_detected() {
        val line = "│ Claude needs your permission to run: rm -rf build   │"
        assertNotNull(detect(line), "permission request should be seen as an ask")
    }

    @Test
    fun trailing_whitespace_question_is_detected() {
        val line = "Do you want to proceed?                                  "
        assertNotNull(detect(line))
    }

    @Test
    fun boxed_status_line_is_not_an_ask() {
        val line = "\u001B[1m│\u001B[0m Running tests… 12/40 passed                   \u001B[1m│\u001B[0m"
        assertNull(detect(line))
    }

    @Test
    fun boxed_border_alone_is_not_an_ask() {
        assertNull(detect("╭──────────────────────────────────────────────╮"))
        assertNull(detect("╰──────────────────────────────────────────────╯"))
    }
}

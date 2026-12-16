package dk.mustache.dagrofa.core.studio

import dk.mustache.dagrofa.core.ai.wire.actors.ActorStatus
import dk.mustache.dagrofa.core.ai.wire.asks.AskTier
import dk.mustache.dagrofa.core.cli.CliPromptDetector
import dk.mustache.dagrofa.core.cli.CliScreenReader

internal data class PendingAsk(
    val tier: AskTier,
    val question: String,
    val options: List<String>,
)

internal data class AgentScreen(
    val status: ActorStatus,
    val lastLine: String?,
    val ask: PendingAsk?,
)

internal object ScreenClassifier {

    private const val SCAN_WINDOW = 14

    private val optionLine = Regex("""^\s*[❯>]?\s*(\d+)\.\s+(.+?)\s*$""")

    private val ink = Regex("""[\p{L}\p{N}]""")

    private val chrome = Regex(
        """^(?:\?\s*for shortcuts|ctrl\+|shift\+|tab\s+to\s|esc\s+to\s|/\w+\s+(?:to|for)\s)""",
        RegexOption.IGNORE_CASE,
    )

    private val tierOne = Regex(
        """(?i)\b(?:permission needed|needs? (?:your )?permission|requires? (?:your )?permission)\b""",
    )

    private val destructive = Regex(
        """(?i)\b(?:rm\s+-rf|force[- ]push|git\s+push\s+--force|drop\s+(?:table|database)|delete\s+branch)\b""",
    )

    fun classify(text: String): AgentScreen {
        val screen = CliScreenReader.read(text)
        val recent = text.split('\n', '\r')
            .map { deframe(it) }
            .filter { it.isNotBlank() }
            .takeLast(SCAN_WINDOW)

        val status = when {
            screen.working -> ActorStatus.THINKING
            screen.awaitingPrompt -> ActorStatus.WAITING
            else -> ActorStatus.IDLE
        }

        val ask = if (screen.awaitingPrompt) {
            val question = questionIn(recent, screen.lastLine?.let(::deframe))
                ?: return AgentScreen(status, screen.lastLine, null)
            PendingAsk(
                tier = tierOf(recent),
                question = question,
                options = optionsIn(recent),
            )
        } else {
            null
        }

        return AgentScreen(status = status, lastLine = screen.lastLine, ask = ask)
    }

    private fun questionIn(recent: List<String>, promptLine: String?): String? {
        val fallback = promptLine?.takeIf { ink.containsMatchIn(it) }
        val firstOption = recent.indexOfFirst { optionLine.matches(it) }
        if (firstOption <= 0) return fallback
        return recent.take(firstOption).lastOrNull { it.isQuestion() } ?: fallback
    }

    private fun String.isQuestion(): Boolean =
        ink.containsMatchIn(this) &&
            !optionLine.matches(this) &&
            !chrome.containsMatchIn(this) &&
            !CliPromptDetector.isOptionSelectLine(this)

    private fun deframe(line: String): String =
        line.trim { it.isWhitespace() || it in '─'..'▟' }

    private fun tierOf(recent: List<String>): AskTier =
        if (recent.any { tierOne.containsMatchIn(it) || destructive.containsMatchIn(it) }) {
            AskTier.TIER_1_INTERRUPT
        } else {
            AskTier.TIER_2_BLOCKING
        }

    private fun optionsIn(recent: List<String>): List<String> =
        recent.mapNotNull { line ->
            optionLine.find(line)?.groupValues?.getOrNull(2)?.takeIf { it.isNotBlank() }
        }.distinct()
}

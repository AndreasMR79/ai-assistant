package dk.mustache.dagrofa.core.daemon.interceptor

import dk.mustache.dagrofa.core.ai.wire.asks.AskTier

data class PromptMatch(
    val tier: AskTier,
    val label: String,
    val line: String,
    val question: String = line,
)

object PromptDetector {

    private data class Pattern(val regex: Regex, val tier: AskTier, val label: String)

    private val patterns = listOf(
        Pattern(
            Regex("""(?i)\[claude]\s+permission needed:\s+(.+)"""),
            AskTier.TIER_1_INTERRUPT,
            "claude-permission",
        ),
        Pattern(
            Regex("""(?i)[\[(]\s*y\s*/\s*n\s*[])]|\by\s*/\s*n\s*\??\s*$"""),
            AskTier.TIER_2_BLOCKING,
            "yes-no prompt",
        ),
        Pattern(
            Regex("""(?i)\b(?:press\s+(?:enter|any\s+key|return)|hit\s+return)\b"""),
            AskTier.TIER_2_BLOCKING,
            "press-key prompt",
        ),
        Pattern(
            Regex(
                """(?i)\b(?:do you (?:want|wish) to|are you sure|would you like to|""" +
                    """continue|proceed|confirm|overwrite)\b[^\n]*[?:]\s*$""",
            ),
            AskTier.TIER_2_BLOCKING,
            "confirmation question",
        ),
        Pattern(
            Regex("""(?i)\b(?:needs?|requires?)\s+(?:your\s+)?permission\b"""),
            AskTier.TIER_1_INTERRUPT,
            "claude-permission",
        ),
        Pattern(
            Regex("""(?:^|\s)❯\s+\d+\.\s+\S+"""),
            AskTier.TIER_2_BLOCKING,
            OPTION_SELECTION,
        ),
    )

    const val OPTION_SELECTION = "option selection"

    private const val MAX_QUESTION_LOOKBACK = 12

    private const val MAX_QUESTION_LINES = 5

    private val optionRow = Regex("""^\s*❯?\s*\d+\.\s""")

    private val boxChrome = Regex("""^[\s─-╿|]+|[\s─-╿|]+$""")

    private val statusChrome = listOf(
        Regex("""(?i)\besc to interrupt\b"""),
        Regex("""(?i)\bthinking\b[^?]*\beffort\b"""),
        Regex("""(?i)\bthought for\b"""),
        Regex("""(?i)[↑↓]\s*[\d.,]+\s*k?\s*tokens?\b"""),
        Regex("""(?i)\(\s*\d+\s*[smh]\s*·"""),
        Regex("""^[\s]*[✻✽✶✳✢✺⏺◐◑◒◓⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏*]"""),
    )

    fun isStatusChrome(line: String): Boolean {
        val cleaned = boxChrome.replace(line, "")
        return statusChrome.any { it.containsMatchIn(cleaned) }
    }

    fun detect(line: String): PromptMatch? {
        if (line.isBlank()) return null
        val cleaned = boxChrome.replace(line, "")
        return matchOf(cleaned)
    }

    fun detect(lines: List<String>): PromptMatch? {
        val cleaned = lines.map { boxChrome.replace(it, "") }
        cleaned.forEachIndexed { index, candidate ->
            val hit = matchOf(candidate)
            if (hit != null) {
                return if (hit.label == OPTION_SELECTION) {
                    hit.copy(question = questionAbove(cleaned, index) ?: hit.line)
                } else {
                    hit
                }
            }
        }
        return null
    }

    private fun matchOf(cleaned: String): PromptMatch? {
        if (cleaned.isBlank()) return null
        if (statusChrome.any { it.containsMatchIn(cleaned) }) return null
        val hit = patterns.firstOrNull { it.regex.containsMatchIn(cleaned) } ?: return null
        return PromptMatch(tier = hit.tier, label = hit.label, line = cleaned.trim())
    }

    private fun questionAbove(cleaned: List<String>, optionIndex: Int): String? {
        val floor = (optionIndex - MAX_QUESTION_LOOKBACK).coerceAtLeast(0)
        var index = optionIndex - 1
        while (index >= floor && !carriesQuestionText(cleaned[index])) index--
        if (index < floor) return null
        val collected = ArrayDeque<String>()
        while (index >= floor && collected.size < MAX_QUESTION_LINES && carriesQuestionText(cleaned[index])) {
            collected.addFirst(cleaned[index].trim())
            index--
        }
        return collected.joinToString(" ").takeIf { it.isNotBlank() }
    }

    private fun carriesQuestionText(line: String): Boolean =
        line.isNotBlank() &&
            !optionRow.containsMatchIn(line) &&
            statusChrome.none { it.containsMatchIn(line) }
}

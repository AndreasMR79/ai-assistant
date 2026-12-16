package dk.mustache.dagrofa.core.daemon.run

import dk.mustache.dagrofa.core.daemon.interceptor.PromptMatch

internal const val ASK_CLEAR_MISSES = 3

internal sealed interface AskTransition {
    data object None : AskTransition

    data class Raised(val match: PromptMatch) : AskTransition

    data object Cleared : AskTransition
}

internal class AskTracker(private val clearAfterMisses: Int = ASK_CLEAR_MISSES) {

    @Volatile
    private var currentLine: String? = null

    private var misses = 0

    val open: Boolean get() = currentLine != null

    @Synchronized
    fun onScan(match: PromptMatch?): AskTransition {
        if (match == null) {
            if (currentLine == null) return AskTransition.None
            misses++
            if (misses < clearAfterMisses) return AskTransition.None
            currentLine = null
            misses = 0
            return AskTransition.Cleared
        }
        misses = 0
        if (match.question == currentLine) return AskTransition.None
        currentLine = match.question
        return AskTransition.Raised(match)
    }

    @Synchronized
    fun onAnswered(): Boolean {
        if (currentLine == null) return false
        currentLine = null
        misses = 0
        return true
    }
}

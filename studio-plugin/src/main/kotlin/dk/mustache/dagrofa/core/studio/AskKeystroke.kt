package dk.mustache.dagrofa.core.studio

import dk.mustache.dagrofa.core.ai.wire.asks.Ask

internal data class Keystroke(val text: String, val execute: Boolean)

internal object AskKeystroke {

    fun forAnswer(ask: Ask, answer: String): Keystroke {
        val index = ask.options.indexOfFirst { it.equals(answer, ignoreCase = true) }
        if (index >= 0 && index < 9) {
            return Keystroke(text = (index + 1).toString(), execute = false)
        }
        return Keystroke(text = answer, execute = true)
    }
}

package dk.mustache.dagrofa.core.daemon.run

import dk.mustache.dagrofa.core.ai.terminal.TerminalBuffer
import dk.mustache.dagrofa.core.ai.terminal.appendCodePoint
import dk.mustache.dagrofa.core.ai.terminal.VtEmulator
import dk.mustache.dagrofa.core.daemon.interceptor.PromptDetector
import dk.mustache.dagrofa.core.daemon.interceptor.PromptMatch

private const val DEFAULT_COLUMNS = 80
private const val DEFAULT_ROWS = 24

internal class ScreenScanner(initialSize: Pair<Int, Int>?) {
    private var columns = initialSize?.first?.takeIf { it > 0 } ?: DEFAULT_COLUMNS
    private var rows = initialSize?.second?.takeIf { it > 0 } ?: DEFAULT_ROWS

    private var buffer = TerminalBuffer(columns, rows)

    private var emulator = VtEmulator(buffer) { }

    val bracketedPaste: Boolean get() = emulator.bracketedPaste

    fun feed(bytes: ByteArray, length: Int) {
        emulator.feed(bytes, length)
    }

    fun resizeTo(size: Pair<Int, Int>?) {
        val (newColumns, newRows) = size ?: return
        if (newColumns <= 0 || newRows <= 0) return
        if (newColumns == columns && newRows == rows) return
        columns = newColumns
        rows = newRows
        buffer.resize(newColumns, newRows)
    }

    fun screenLines(): List<String> = buffer.snapshot().lines.map { row ->
        buildString {
            for (cell in row) {
                if (cell.width == 0) continue
                appendCodePoint(cell.code)
            }
        }.trimEnd()
    }

    fun detectPrompt(): PromptMatch? = PromptDetector.detect(screenLines())
}

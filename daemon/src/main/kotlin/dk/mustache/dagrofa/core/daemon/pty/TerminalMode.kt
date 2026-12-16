package dk.mustache.dagrofa.core.daemon.pty

internal object TerminalMode {

    fun captureRawAndSwitch(): String? {
        val saved = runSh("stty -g </dev/tty")?.trim()
        if (saved.isNullOrEmpty()) return null
        runSh("stty raw -echo </dev/tty")
        return saved
    }

    fun restore(saved: String) {
        runSh("stty $saved </dev/tty")
    }

    fun controllingTtySize(): Pair<Int, Int>? {
        val raw = runSh("stty size </dev/tty")?.trim() ?: return null
        val parts = raw.split(Regex("\\s+"))
        if (parts.size < 2) return null
        val rows = parts[0].toIntOrNull() ?: return null
        val cols = parts[1].toIntOrNull() ?: return null
        if (cols <= 0 || rows <= 0) return null
        return cols to rows
    }

    private fun runSh(cmd: String): String? = runCatching {
        val process = ProcessBuilder("sh", "-c", cmd)
            .redirectErrorStream(true)
            .start()
        val out = process.inputStream.bufferedReader().readText()
        process.waitFor()
        if (process.exitValue() == 0) out else null
    }.getOrNull()
}

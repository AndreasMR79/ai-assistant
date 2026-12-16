package dk.mustache.dagrofa.core.daemon.pty

import com.pty4j.PtyProcess
import com.pty4j.PtyProcessBuilder
import com.pty4j.WinSize
import java.io.File
import java.io.InputStream

class PtyHost private constructor(private val process: PtyProcess) {

    val pid: Long get() = process.pid()

    val isAlive: Boolean get() = process.isAlive

    val stdout: InputStream get() = process.inputStream

    fun writeBytes(bytes: ByteArray, off: Int, len: Int) {
        process.outputStream.apply {
            write(bytes, off, len)
            flush()
        }
    }

    fun waitFor(): Int = process.waitFor()

    fun destroy() = process.destroy()

    fun setWinSize(columns: Int, rows: Int) {
        if (columns <= 0 || rows <= 0) return
        runCatching { process.winSize = WinSize(columns, rows) }
    }

    companion object {
        fun spawn(
            command: List<String>,
            workingDir: String?,
            initialColumns: Int? = null,
            initialRows: Int? = null,
            extraEnv: Map<String, String> = emptyMap(),
        ): PtyHost {
            require(command.isNotEmpty()) { "command must not be empty" }
            val env = HashMap(System.getenv())
            env["TERM"] = "xterm-256color"
            env.putAll(extraEnv)
            val wrappedCommand = shellPrefix() + listOf(
                buildString {
                    append("stty -icanon -echo -isig min 1 time 0 </dev/tty 2>/dev/null; ")
                    append("exec ")
                    command.joinTo(this, separator = " ") { shellSingleQuote(it) }
                },
            )
            val builder = PtyProcessBuilder(wrappedCommand.toTypedArray())
            builder.setEnvironment(env)
            builder.setRedirectErrorStream(true)
            if (workingDir != null) builder.setDirectory(workingDir)
            if (initialColumns != null && initialColumns > 0) {
                builder.setInitialColumns(initialColumns)
            }
            if (initialRows != null && initialRows > 0) {
                builder.setInitialRows(initialRows)
            }
            return PtyHost(builder.start())
        }

        private fun shellPrefix(): List<String> {
            val shell = System.getenv("SHELL")
                ?.takeIf { it.isNotBlank() && File(it).canExecute() }
                ?: "/bin/sh"
            return listOf(shell, "-l", "-i", "-c")
        }

        private fun shellSingleQuote(arg: String): String =
            "'" + arg.replace("'", "'\\''") + "'"
    }
}

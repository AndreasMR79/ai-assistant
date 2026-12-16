package dk.mustache.dagrofa.core.daemon.run

import dk.mustache.dagrofa.core.daemon.pty.PtyHost
import dk.mustache.dagrofa.core.daemon.pty.TerminalMode

interface SupervisionTransport {
    fun initialSize(): Pair<Int, Int>?

    fun currentSize(): Pair<Int, Int>? = initialSize()

    fun onSupervisionStarted(banner: String, notices: List<String>)

    fun attach(pty: PtyHost, onUserLine: (String) -> Unit, onUserInput: () -> Unit = {})

    fun onOutput(buffer: ByteArray, length: Int)

    fun detach()
}

class TtyTransport : SupervisionTransport {
    private var savedTty: String? = null
    private var restoreHook: Thread? = null
    private var winchSignal: sun.misc.Signal? = null
    private var previousWinchHandler: sun.misc.SignalHandler? = null
    private var stdinPump: Thread? = null

    override fun initialSize(): Pair<Int, Int>? = TerminalMode.controllingTtySize()

    override fun onSupervisionStarted(banner: String, notices: List<String>) {
        System.err.println(banner)
        notices.forEach { System.err.println(it) }
    }

    override fun attach(pty: PtyHost, onUserLine: (String) -> Unit, onUserInput: () -> Unit) {
        savedTty = TerminalMode.captureRawAndSwitch()
        restoreHook = savedTty?.let { saved ->
            Thread { TerminalMode.restore(saved) }.also { Runtime.getRuntime().addShutdownHook(it) }
        }

        winchSignal = runCatching { sun.misc.Signal("WINCH") }.getOrNull()
        previousWinchHandler = winchSignal?.let { sig ->
            runCatching {
                sun.misc.Signal.handle(sig) {
                    TerminalMode.controllingTtySize()?.let { (cols, rows) ->
                        pty.setWinSize(cols, rows)
                    }
                }
            }.getOrNull()
        }

        val promptBuffer = StringBuilder()
        stdinPump = Thread({
            val buf = ByteArray(1024)
            try {
                while (true) {
                    val n = System.`in`.read(buf)
                    if (n < 0) break
                    try {
                        pty.writeBytes(buf, 0, n)
                    } catch (e: Exception) {
                        break
                    }
                    onUserInput()
                    collectUserLines(buf, n, promptBuffer, onUserLine)
                }
            } catch (_: Exception) {
            }
        }, "cadence-stdin-pump").apply {
            isDaemon = true
            start()
        }
    }

    override fun onOutput(buffer: ByteArray, length: Int) {
        System.out.write(buffer, 0, length)
        System.out.flush()
    }

    override fun detach() {
        savedTty?.let { saved ->
            TerminalMode.restore(saved)
            restoreHook?.let { runCatching { Runtime.getRuntime().removeShutdownHook(it) } }
        }
        savedTty = null
        restoreHook = null
        val sig = winchSignal
        val previous = previousWinchHandler
        if (sig != null && previous != null) {
            runCatching { sun.misc.Signal.handle(sig, previous) }
        }
        winchSignal = null
        previousWinchHandler = null
        stdinPump?.interrupt()
        stdinPump = null
    }
}

class EmbeddedTransport(
    private val columns: Int,
    private val rows: Int,
    private val sink: (ByteArray, Int) -> Unit,
) : SupervisionTransport {
    private val promptBuffer = StringBuilder()

    @Volatile
    private var pty: PtyHost? = null

    @Volatile
    private var userLine: ((String) -> Unit)? = null

    @Volatile
    private var userInput: (() -> Unit)? = null

    @Volatile
    private var latestSize: Pair<Int, Int> = columns to rows

    override fun initialSize(): Pair<Int, Int> = latestSize

    override fun currentSize(): Pair<Int, Int> = latestSize

    override fun onSupervisionStarted(banner: String, notices: List<String>) = Unit

    override fun attach(pty: PtyHost, onUserLine: (String) -> Unit, onUserInput: () -> Unit) {
        this.pty = pty
        this.userLine = onUserLine
        this.userInput = onUserInput
    }

    override fun onOutput(buffer: ByteArray, length: Int) = sink(buffer, length)

    override fun detach() {
        pty = null
        userLine = null
        userInput = null
    }

    fun write(bytes: ByteArray) {
        val target = pty ?: return
        runCatching { target.writeBytes(bytes, 0, bytes.size) }
            .onSuccess {
                userInput?.invoke()
                userLine?.let { collectUserLines(bytes, bytes.size, promptBuffer, it) }
            }
    }

    fun resize(newColumns: Int, newRows: Int) {
        if (newColumns > 0 && newRows > 0) latestSize = newColumns to newRows
        pty?.setWinSize(newColumns, newRows)
    }

    fun destroy() {
        pty?.destroy()
    }
}

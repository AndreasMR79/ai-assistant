package dk.mustache.dagrofa.core

import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger("cadence.desktop")

class AwtCrashLogger {
    fun handle(error: Throwable) {
        logCrash("AWT event thread", error)
    }
}

internal fun logCrash(where: String, error: Throwable) {
    logger.error("uncaught exception on $where", error)
    if (isMissingClass(error)) {
        logger.error(
            "a class is missing from the jars this app is running from. That happens when " +
                "the build replaced them while the app was up — Kotlin loads lambda classes " +
                "lazily, so the app dies at the first one it had not needed yet. Relaunch it " +
                "with ./scripts/run-all.command, which runs it from a packaged bundle.",
        )
    }
}

private fun isMissingClass(error: Throwable): Boolean {
    var current: Throwable? = error
    while (current != null) {
        if (current is NoClassDefFoundError || current is ClassNotFoundException) return true
        if (current.cause === current) return false
        current = current.cause
    }
    return false
}

internal fun installCrashLog() {
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        logCrash("thread '${thread.name}'", error)
    }
    System.setProperty("sun.awt.exception.handler", AwtCrashLogger::class.qualifiedName)
}

package dk.mustache.dagrofa.core.studio

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal const val AUTO_START_COOLDOWN_MS = 60_000L

internal const val AUTO_START_COOLDOWN_CAP_MS = 15 * 60_000L

internal class AutoStartGate(
    private val cooldownMs: Long = AUTO_START_COOLDOWN_MS,
    private val cooldownCapMs: Long = AUTO_START_COOLDOWN_CAP_MS,
) {

    private val lastClaim = AtomicLong(NEVER)

    private val fruitless = AtomicInteger(0)

    fun claim(now: Long): Boolean {
        val previous = lastClaim.get()
        if (previous != NEVER && now - previous < cooldown()) return false
        return lastClaim.compareAndSet(previous, now)
    }

    fun tookHold() = fruitless.set(0)

    fun cameToNothing() {
        fruitless.updateAndGet { (it + 1).coerceAtMost(MAX_DOUBLINGS) }
    }

    fun cooldown(): Long = (cooldownMs shl fruitless.get()).coerceAtMost(cooldownCapMs)

    private companion object {
        private const val NEVER = Long.MIN_VALUE
        private const val MAX_DOUBLINGS = 8
    }
}

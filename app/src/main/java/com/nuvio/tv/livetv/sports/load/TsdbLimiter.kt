package com.nuvio.tv.livetv.sports.load

import kotlinx.coroutines.delay
import java.util.concurrent.ThreadLocalRandom

data class TsdbLimiterStats(
    val requests: Long = 0L,
    val pacedWaits: Long = 0L,
    val totalWaitMs: Long = 0L,
    val lastWaitMs: Long = 0L,
    val rateLimited429: Long = 0L,
    val transientErrors: Long = 0L,
)

/**
 * Shared L3 pacing + shadow limiter for all TheSportsDB v1 traffic.
 * Guarantees at least [baseSpacingMs] (3s) + up to [jitterRatio] (25%, i.e. 0..750ms)
 * spacing between consecutive outbound TSDB requests across both suspend and blocking paths.
 */
class TsdbLimiter(
    private val baseSpacingMs: Long = DEFAULT_BASE_SPACING_MS,
    private val jitterRatio: Double = DEFAULT_JITTER_RATIO,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val sleepSuspend: suspend (Long) -> Unit = { ms -> delay(ms) },
    private val sleepBlocking: (Long) -> Unit = { ms -> Thread.sleep(ms) },
    private val randomUnit: () -> Double = { ThreadLocalRandom.current().nextDouble() },
) {
    private val lock = Any()
    private var nextAllowedAtMs = 0L
    private var stats = TsdbLimiterStats()

    suspend fun acquireSuspend(): Long {
        val waitMs = reserveSlot()
        if (waitMs > 0L) sleepSuspend(waitMs)
        return waitMs
    }

    fun acquireBlocking(): Long {
        val waitMs = reserveSlot()
        if (waitMs > 0L) sleepBlocking(waitMs)
        return waitMs
    }

    private fun reserveSlot(): Long {
        synchronized(lock) {
            val now = nowMs()
            val slot = if (now >= nextAllowedAtMs) now else nextAllowedAtMs
            val waitMs = (slot - now).coerceAtLeast(0L)
            val jitterRange = (baseSpacingMs * jitterRatio).toLong().coerceAtLeast(0L)
            val jitter = if (jitterRange == 0L) 0L else (randomUnit().coerceIn(0.0, 0.999999) * (jitterRange + 1)).toLong()
            nextAllowedAtMs = slot + baseSpacingMs + jitter
            stats = stats.copy(
                requests = stats.requests + 1L,
                pacedWaits = stats.pacedWaits + if (waitMs > 0L) 1L else 0L,
                totalWaitMs = stats.totalWaitMs + waitMs,
                lastWaitMs = waitMs,
            )
            return waitMs
        }
    }

    suspend fun backoffAfter429Suspend(attempt: Int, retryAfterSec: Long?): Long {
        val waitMs = compute429DelayMs(attempt, retryAfterSec)
        pushBackWindow(waitMs, is429 = true)
        sleepSuspend(waitMs)
        return waitMs
    }

    fun backoffAfter429Blocking(attempt: Int, retryAfterSec: Long?): Long {
        val waitMs = compute429DelayMs(attempt, retryAfterSec)
        pushBackWindow(waitMs, is429 = true)
        sleepBlocking(waitMs)
        return waitMs
    }

    suspend fun backoffTransientSuspend(attempt: Int): Long {
        val waitMs = (800L * attempt).coerceAtLeast(0L)
        pushBackWindow(waitMs, is429 = false)
        if (waitMs > 0L) sleepSuspend(waitMs)
        return waitMs
    }

    fun backoffTransientBlocking(attempt: Int): Long {
        val waitMs = (800L * attempt).coerceAtLeast(0L)
        pushBackWindow(waitMs, is429 = false)
        if (waitMs > 0L) sleepBlocking(waitMs)
        return waitMs
    }

    private fun compute429DelayMs(attempt: Int, retryAfterSec: Long?): Long {
        val headerMs = retryAfterSec?.let { (it * 1_000L).coerceIn(1_000L, 30_000L) }
        return headerMs ?: (baseSpacingMs * attempt).coerceAtLeast(1_500L)
    }

    private fun pushBackWindow(waitMs: Long, is429: Boolean) {
        synchronized(lock) {
            val target = nowMs() + waitMs
            if (target > nextAllowedAtMs) nextAllowedAtMs = target
            stats = stats.copy(
                rateLimited429 = stats.rateLimited429 + if (is429) 1L else 0L,
                transientErrors = stats.transientErrors + if (!is429) 1L else 0L,
            )
        }
    }

    fun snapshot(): TsdbLimiterStats = synchronized(lock) { stats }

    companion object {
        const val DEFAULT_BASE_SPACING_MS = 3_000L
        const val DEFAULT_JITTER_RATIO = 0.25
    }
}
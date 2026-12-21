package com.nuvio.tv.refresh

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single process-wide guard for [RefreshLedger.onLaunch] (design section 5.2).
 *
 * Both the worker shim and [RefreshScheduler.bootstrapAsync] need the launch
 * rules applied once per process. Two independent guards could let the second
 * caller read a live cycle's active mark as a dead process and record a false
 * crash strike, corrupting the one record the loop-breaker depends on.
 * Callers invoke [applyOnce] before any cycle can start (bootstrap: at start,
 * before the gate wait; worker: before the Governor), so the single call can
 * never observe a live cycle.
 */
object LaunchRules {

    private val applied = AtomicBoolean(false)

    fun applyOnce(ledger: RefreshLedger, versionCode: Long, nowMs: Long) {
        if (applied.compareAndSet(false, true)) {
            ledger.onLaunch(versionCode, nowMs)
        }
    }

    /** Test-only: re-arm the guard so each test sees a fresh process. */
    internal fun resetForTest() {
        applied.set(false)
    }
}

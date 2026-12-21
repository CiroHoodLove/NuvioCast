package com.nuvio.tv.refresh

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Step 2 signals: FirstFrame/AppHealthGate, InputIdle, PlaybackState.
 *
 * G1: CLOSED at every process start. Opens only after Home reports first frame,
 * the tier quiet period has passed, and (until Step 7) 15 min have passed since process start.
 * G2: 60 s grace after the last playback stop covers channel zapping.
 */
object AppHealthGate {
    /** Step 0/3 floor: stays in force until migration step 7. */
    const val PROCESS_FLOOR_MS = 15L * 60_000L
    const val PLAYBACK_GRACE_MS = 60_000L

    private val processStartElapsedMs = AtomicLong(0L)
    private val firstFrameElapsedMs = AtomicLong(-1L)
    private val lastInputElapsedMs = AtomicLong(0L)
    private val lastPlaybackStopElapsedMs = AtomicLong(-1L)

    private val uiStarting = AtomicBoolean(true)
    private val playbackActive = AtomicBoolean(false)

    @Volatile
    private var onCancelRequested: (() -> Unit)? = null

    fun markProcessStart(elapsedNowMs: Long) {
        processStartElapsedMs.set(elapsedNowMs)
        firstFrameElapsedMs.set(-1L)
        lastInputElapsedMs.set(elapsedNowMs)
        lastPlaybackStopElapsedMs.set(-1L)
        uiStarting.set(true)
        playbackActive.set(false)
    }

    fun setCancelCallback(callback: (() -> Unit)?) {
        onCancelRequested = callback
    }

    /** Called by MainActivity/Home after first composition plus one frame. */
    fun onFirstFrame(elapsedNowMs: Long) {
        firstFrameElapsedMs.compareAndSet(-1L, elapsedNowMs)
        uiStarting.set(false)
    }

    /** First Activity.onCreate closes the gate and cancels any headless worker run. */
    fun onUiStarting() {
        uiStarting.set(true)
        onCancelRequested?.invoke()
    }

    fun onUiStopped() {
        uiStarting.set(false)
    }

    fun onUserInput(elapsedNowMs: Long) {
        lastInputElapsedMs.set(elapsedNowMs)
    }

    /** Memory-pressure signal (Application.onTrimMemory): cancel any running cycle now. */
    fun onTrimMemory() {
        onCancelRequested?.invoke()
    }

    fun onPlaybackIntent() {
        playbackActive.set(true)
        onCancelRequested?.invoke()
    }

    fun onPlaybackState(active: Boolean, elapsedNowMs: Long) {
        val wasActive = playbackActive.getAndSet(active)
        if (wasActive && !active) {
            lastPlaybackStopElapsedMs.set(elapsedNowMs)
        }
        if (active) {
            onCancelRequested?.invoke()
        }
    }

    fun isUiStarting(): Boolean = uiStarting.get()

    fun isPlaybackActiveOrInGrace(elapsedNowMs: Long): Boolean {
        if (playbackActive.get()) return true
        val stoppedAt = lastPlaybackStopElapsedMs.get()
        return stoppedAt >= 0L && (elapsedNowMs - stoppedAt) < PLAYBACK_GRACE_MS
    }

    fun isInputIdle(elapsedNowMs: Long, idleNeededMs: Long): Boolean =
        (elapsedNowMs - lastInputElapsedMs.get()) >= idleNeededMs

    fun isGateOpen(
        elapsedNowMs: Long,
        quietPeriodAfterFirstFrameMs: Long,
        enforceProcessFloor: Boolean = true,
    ): Boolean {
        if (uiStarting.get()) return false
        val ff = firstFrameElapsedMs.get()
        if (ff < 0L) return false
        if ((elapsedNowMs - ff) < quietPeriodAfterFirstFrameMs) return false
        if (enforceProcessFloor && (elapsedNowMs - processStartElapsedMs.get()) < PROCESS_FLOOR_MS) {
            return false
        }
        return true
    }
}
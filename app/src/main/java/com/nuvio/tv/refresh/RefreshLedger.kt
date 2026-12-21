package com.nuvio.tv.refresh

import android.content.Context
import android.content.SharedPreferences

/**
 * Crash ledger (design section 4 & 5.2).
 * Always written synchronously with `commit()` on the engine thread, never `apply()`.
 */
class RefreshLedger(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
    )

    data class ClassState(
        val lastAttemptAt: Long = 0L,
        val lastSuccessAt: Long = 0L,
        val lastCompleteEpoch: Long = 0L,
        val failureCount: Int = 0,
    )

    data class State(
        val refreshActive: Boolean = false,
        val activeSince: Long = 0L,
        val strikes: Int = 0,
        val strikeTimestampsMs: List<Long> = emptyList(),
        val backoffLevel: Int = 0,
        val backoffUntil: Long = 0L,
        val cycleStartsMs: List<Long> = emptyList(),
        val lastVersionCode: Long = 0L,
        val probationLeft: Int = 0,
        val disabledUntilVersion: Long = -1L,
        val scheduleSignature: String = "",
        val sportsCursor: Int = 0,
        val tvCursor: Int = 0,
    )

    fun readState(): State = runCatching {
        State(
            refreshActive = prefs.getBoolean(KEY_REFRESH_ACTIVE, false),
            activeSince = prefs.getLong(KEY_ACTIVE_SINCE, 0L),
            strikes = prefs.getInt(KEY_STRIKES, 0),
            strikeTimestampsMs = parseLongList(prefs.getString(KEY_STRIKE_TIMES, null)),
            backoffLevel = prefs.getInt(KEY_BACKOFF_LEVEL, 0).coerceIn(0, 4),
            backoffUntil = prefs.getLong(KEY_BACKOFF_UNTIL, 0L),
            cycleStartsMs = parseLongList(prefs.getString(KEY_CYCLE_STARTS, null)),
            lastVersionCode = prefs.getLong(KEY_LAST_VERSION_CODE, 0L),
            probationLeft = prefs.getInt(KEY_PROBATION_LEFT, 0).coerceAtLeast(0),
            disabledUntilVersion = prefs.getLong(KEY_DISABLED_UNTIL_VERSION, -1L),
            scheduleSignature = prefs.getString(KEY_SCHEDULE_SIGNATURE, "").orEmpty(),
            sportsCursor = prefs.getInt(KEY_SPORTS_CURSOR, 0).coerceAtLeast(0),
            tvCursor = prefs.getInt(KEY_TV_CURSOR, 0).coerceAtLeast(0),
        )
    }.getOrElse {
        // G9: unreadable or corrupt ledger fails closed to backoff level 2.
        State(backoffLevel = 2, backoffUntil = System.currentTimeMillis() + backoffDurationMs(2))
    }

    /**
     * Applies section 5.2 rules for first install, app update, and crash recovery.
     * Call once per process on the engine thread after gate opens.
     */
    fun onLaunch(currentVersionCode: Long, nowMs: Long) {
        val state = readState()
        val editor = prefs.edit()
        when {
            state.lastVersionCode == 0L -> {
                // First install or cleared data.
                editor.putLong(KEY_LAST_VERSION_CODE, currentVersionCode)
                editor.putBoolean(KEY_REFRESH_ACTIVE, false)
            }
            state.lastVersionCode != currentVersionCode -> {
                // App update: keep caches, reset strikes, 3 probation cycles at T0.
                editor.putLong(KEY_LAST_VERSION_CODE, currentVersionCode)
                editor.putInt(KEY_STRIKES, 0)
                editor.putString(KEY_STRIKE_TIMES, "")
                editor.putInt(KEY_BACKOFF_LEVEL, 0)
                editor.putLong(KEY_BACKOFF_UNTIL, 0L)
                editor.putInt(KEY_PROBATION_LEFT, 3)
                editor.putLong(KEY_DISABLED_UNTIL_VERSION, -1L)
                editor.putBoolean(KEY_REFRESH_ACTIVE, false)
            }
            state.refreshActive -> {
                // Process died mid-cycle: record strike, jump to level 3 then 4.
                val cutoff = nowMs - SEVEN_DAYS_MS
                val recent = (state.strikeTimestampsMs.filter { it in cutoff..nowMs } + nowMs)
                val newStrikes = recent.size
                val nextLevel = if (state.backoffLevel >= 3) 4 else 3
                editor.putBoolean(KEY_REFRESH_ACTIVE, false)
                editor.putInt(KEY_STRIKES, newStrikes)
                editor.putString(KEY_STRIKE_TIMES, recent.joinToString(","))
                editor.putInt(KEY_BACKOFF_LEVEL, nextLevel)
                editor.putLong(KEY_BACKOFF_UNTIL, nowMs + backoffDurationMs(nextLevel))
                if (newStrikes >= 3) {
                    editor.putLong(KEY_DISABLED_UNTIL_VERSION, currentVersionCode)
                }
            }
        }
        editor.commit()
    }

    fun isDisabled(currentVersionCode: Long): Boolean {
        val disabled = readState().disabledUntilVersion
        return disabled >= 0L && disabled == currentVersionCode
    }

    fun isInBackoff(nowMs: Long): Boolean {
        val state = readState()
        // Clock moved backwards: backoffUntil far in the future still fails closed safely.
        return nowMs < state.backoffUntil
    }

    fun cyclesInLast24h(nowMs: Long): Int {
        val cutoff = nowMs - ONE_DAY_MS
        return readState().cycleStartsMs.count { it in cutoff..nowMs }
    }

    fun cycleStart(nowMs: Long, classes: Collection<DataClass> = emptyList()) {
        val state = readState()
        val cutoff = nowMs - ONE_DAY_MS
        val updatedStarts = (state.cycleStartsMs.filter { it in cutoff..nowMs } + nowMs).takeLast(32)
        val editor = prefs.edit()
            .putBoolean(KEY_REFRESH_ACTIVE, true)
            .putLong(KEY_ACTIVE_SINCE, nowMs)
            .putString(KEY_CYCLE_STARTS, updatedStarts.joinToString(","))
        for (cls in classes) {
            editor.putLong(classKey(cls, "attempt"), nowMs)
        }
        editor.commit()
    }

    fun cycleEnd(outcome: Outcome, nowMs: Long) {
        val state = readState()
        val editor = prefs.edit()
            .putBoolean(KEY_REFRESH_ACTIVE, false)
            .putLong(KEY_ACTIVE_SINCE, 0L)
        if (outcome == Outcome.CLEAN) {
            val nextLevel = (state.backoffLevel - 1).coerceAtLeast(0)
            editor.putInt(KEY_BACKOFF_LEVEL, nextLevel)
            if (nextLevel == 0) editor.putLong(KEY_BACKOFF_UNTIL, 0L)
            if (state.probationLeft > 0) {
                editor.putInt(KEY_PROBATION_LEFT, state.probationLeft - 1)
            }
        }
        editor.commit()
    }

    fun applyBackoffPenalty(levels: Int, nowMs: Long) {
        if (levels <= 0) return
        val state = readState()
        val next = (state.backoffLevel + levels).coerceAtMost(4)
        prefs.edit()
            .putInt(KEY_BACKOFF_LEVEL, next)
            .putLong(KEY_BACKOFF_UNTIL, nowMs + backoffDurationMs(next))
            .commit()
    }

    fun readClass(cls: DataClass): ClassState = ClassState(
        lastAttemptAt = prefs.getLong(classKey(cls, "attempt"), 0L),
        lastSuccessAt = prefs.getLong(classKey(cls, "success"), 0L),
        lastCompleteEpoch = prefs.getLong(classKey(cls, "epoch"), 0L),
        failureCount = prefs.getInt(classKey(cls, "failures"), 0),
    )

    fun recordClassSuccess(cls: DataClass, nowMs: Long, epoch: Long) {
        prefs.edit()
            .putLong(classKey(cls, "success"), nowMs)
            .putLong(classKey(cls, "epoch"), epoch)
            .putInt(classKey(cls, "failures"), 0)
            .commit()
    }

    fun recordClassFailure(cls: DataClass) {
        val cur = prefs.getInt(classKey(cls, "failures"), 0)
        prefs.edit().putInt(classKey(cls, "failures"), cur + 1).commit()
    }

    fun setScheduleSignature(sig: String) {
        prefs.edit().putString(KEY_SCHEDULE_SIGNATURE, sig).commit()
    }

    fun updateCursors(sportsCursor: Int, tvCursor: Int) {
        prefs.edit()
            .putInt(KEY_SPORTS_CURSOR, sportsCursor.coerceAtLeast(0))
            .putInt(KEY_TV_CURSOR, tvCursor.coerceAtLeast(0))
            .commit()
    }

    private fun classKey(cls: DataClass, field: String) = "cls_${cls.name.lowercase()}_$field"

    private fun parseLongList(raw: String?): List<Long> =
        if (raw.isNullOrBlank()) emptyList()
        else raw.split(',').mapNotNull { it.trim().toLongOrNull() }

    companion object {
        const val PREFS_NAME = "nv_refresh_ledger"
        private const val KEY_REFRESH_ACTIVE = "refreshActive"
        private const val KEY_ACTIVE_SINCE = "activeSince"
        private const val KEY_STRIKES = "strikes"
        private const val KEY_STRIKE_TIMES = "strikeTimes"
        private const val KEY_BACKOFF_LEVEL = "backoffLevel"
        private const val KEY_BACKOFF_UNTIL = "backoffUntil"
        private const val KEY_CYCLE_STARTS = "cycleStarts"
        private const val KEY_LAST_VERSION_CODE = "lastVersionCode"
        private const val KEY_PROBATION_LEFT = "probationLeft"
        private const val KEY_DISABLED_UNTIL_VERSION = "disabledUntilVersion"
        private const val KEY_SCHEDULE_SIGNATURE = "scheduleSignature"
        private const val KEY_SPORTS_CURSOR = "sportsCursor"
        private const val KEY_TV_CURSOR = "tvCursor"

        private const val ONE_DAY_MS = 24L * 3_600_000L
        private const val SEVEN_DAYS_MS = 7L * ONE_DAY_MS

        /** Section 4 ladder: 0 = no wait, 1 = 30 min, 2 = 3 h, 3 = 12 h, 4 = 24 h. */
        fun backoffDurationMs(level: Int): Long = when (level.coerceIn(0, 4)) {
            0 -> 0L
            1 -> 30L * 60_000L
            2 -> 3L * 3_600_000L
            3 -> 12L * 3_600_000L
            else -> 24L * 3_600_000L
        }
    }
}
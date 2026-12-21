package com.nuvio.tv.refresh

import android.content.Context
import android.os.StatFs
import android.os.SystemClock
import android.util.Log
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.livetv.sports.SportsBackgroundRefreshWorker
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Section 5.1: WorkManager is touched ONLY from this class, on [RefreshDispatcher].
 * - On-demand init via [Configuration.Provider] in NuvioApplication.
 * - Exactly one unique periodic request (`nv_refresh_periodic`).
 * - Never `OneTimeWorkRequest`, never `setExpedited`, never `Result.retry()`.
 * - WorkManager is first touched after the gate opens in a healthy session:
 *   [bootstrapAsync] applies the launch rules at start (shared [LaunchRules]
 *   guard), logs the device profile, waits for the gate, then schedules.
 */
object RefreshScheduler {
    const val UNIQUE_PERIODIC_NAME = "nv_refresh_periodic"

    /** .38/v40 unique names: cancelled on first v2 schedule so only one periodic remains. */
    private val LEGACY_UNIQUE_NAMES = listOf(
        "sports_background_refresh",
        "sports_background_refresh_on_stop",
        "sports_background_refresh_on_start",
    )

    private val bootstrapStarted = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + RefreshDispatcher.dispatcher)

    fun workManagerConfiguration(): Configuration =
        Configuration.Builder()
            .setMinimumLoggingLevel(android.util.Log.WARN)
            .build()

    /**
     * Called from Home's first frame. Applies the ledger launch rules at once
     * (before any cycle can start, so no false crash strike), logs the device
     * profile, waits (bounded) until the AppHealthGate opens, then ensures the
     * periodic schedule. Runs entirely on [RefreshDispatcher]; safe to call
     * more than once per process.
     */
    fun bootstrapAsync(context: Context) {
        if (!bootstrapStarted.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        scope.launch {
            val versionCode = BuildConfig.VERSION_CODE.toLong()
            val ledger = RefreshLedger(appContext)
            // Launch rules first, before the gate wait: a cycle cannot start
            // before the gate opens, so this call can never read a live cycle's
            // active mark as a crash. Shared guard with the worker shim.
            LaunchRules.applyOnce(ledger, versionCode, System.currentTimeMillis())
            val profile = DeviceProfiler.read(appContext, versionCode)
            logProfile(appContext, profile, versionCode, ledger.readState().probationLeft)
            val budget = TierBudgets.forTier(profile.tier)
            // Bounded wait: the 15-minute floor plus slack. If the gate never opens
            // (UI stopped before first frame completed), scheduling waits for the
            // next process; the persisted periodic request survives regardless.
            var waitedMs = 0L
            while (!AppHealthGate.isGateOpen(
                    SystemClock.elapsedRealtime(),
                    budget.quietPeriodAfterFirstFrameMs,
                ) && waitedMs < BOOTSTRAP_WAIT_LIMIT_MS
            ) {
                delay(BOOTSTRAP_POLL_MS)
                waitedMs += BOOTSTRAP_POLL_MS
            }
            if (!AppHealthGate.isGateOpen(
                    SystemClock.elapsedRealtime(),
                    budget.quietPeriodAfterFirstFrameMs,
                )
            ) {
                return@launch
            }
            ensurePeriodicScheduled(appContext, profile, ledger)
        }
    }

    fun ensurePeriodicScheduled(
        context: Context,
        profile: DeviceProfile,
        ledger: RefreshLedger,
    ) {
        RefreshDispatcher.requireNotMainThread()
        val budget = TierBudgets.forTier(profile.tier)
        val signature = "${profile.tier}:${budget.periodicIntervalHours}:${budget.periodicFlexMinutes}"
        val stored = ledger.readState().scheduleSignature

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(
                if (profile.tier == Tier.T3) NetworkType.CONNECTED else NetworkType.UNMETERED,
            )
            .setRequiresStorageNotLow(true)
            .build()

        val initialDelayHours = (budget.periodicIntervalHours / 2L).coerceAtLeast(1L)
        val request = PeriodicWorkRequestBuilder<SportsBackgroundRefreshWorker>(
            budget.periodicIntervalHours,
            TimeUnit.HOURS,
            budget.periodicFlexMinutes,
            TimeUnit.MINUTES,
        )
            .setInitialDelay(initialDelayHours, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()

        // Any signature mismatch (including a cleared ledger over persisted work)
        // replaces the schedule; an exact match keeps the existing period timing.
        val policy = if (stored != signature) {
            ExistingPeriodicWorkPolicy.UPDATE
        } else {
            ExistingPeriodicWorkPolicy.KEEP
        }

        val workManager = WorkManager.getInstance(context)
        workManager.enqueueUniquePeriodicWork(
            UNIQUE_PERIODIC_NAME,
            policy,
            request,
        )
        LEGACY_UNIQUE_NAMES.forEach { workManager.cancelUniqueWork(it) }
        if (stored != signature) {
            ledger.setScheduleSignature(signature)
        }
    }

    /**
     * One profile line per process, from the engine thread after first frame
     * and before the gate wait (Gates B/G need to see tier=T0 and the heap
     * figures the ceilings were measured against). A few syscalls; not
     * refresh work.
     */
    private fun logProfile(
        context: Context,
        profile: DeviceProfile,
        versionCode: Long,
        probationLeft: Int,
    ) {
        val freeStorageMb = runCatching {
            StatFs(context.cacheDir.path).availableBytes / (1024L * 1024L)
        }.getOrDefault(0L)
        Log.i(
            RefreshDiagnostics.TAG,
            "profile tier=${profile.tier} maxMemoryMb=${profile.maxMemoryMb} " +
                "memoryClassMb=${profile.memoryClassMb} largeMemoryClassMb=${profile.largeMemoryClassMb} " +
                "heapLimitMb=${profile.heapLimitMb} totalRamMb=${profile.totalRamMb} cores=${profile.cores} " +
                "only32Bit=${profile.only32Bit} lowRam=${profile.lowRam} freeStorageMb=$freeStorageMb " +
                "versionCode=$versionCode probationLeft=$probationLeft",
        )
    }

    private const val BOOTSTRAP_POLL_MS = 30_000L
    private const val BOOTSTRAP_WAIT_LIMIT_MS = 20L * 60_000L
}

package com.nuvio.tv.livetv.sports

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import android.os.SystemClock
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.livetv.data.BackgroundWork
import com.nuvio.tv.livetv.ui.LiveTvFullscreen
import com.nuvio.tv.refresh.Admission
import com.nuvio.tv.refresh.AppHealthGate
import com.nuvio.tv.refresh.DataClass
import com.nuvio.tv.refresh.DefaultGovernor
import com.nuvio.tv.refresh.DeviceProfiler
import com.nuvio.tv.refresh.Outcome
import com.nuvio.tv.refresh.RefreshDiagnostics
import com.nuvio.tv.refresh.Deny
import com.nuvio.tv.refresh.LaunchRules
import com.nuvio.tv.refresh.RefreshDispatcher
import com.nuvio.tv.refresh.RefreshLedger
import com.nuvio.tv.refresh.RefreshScheduler
import com.nuvio.tv.refresh.RefreshSource
import com.nuvio.tv.refresh.StalenessPlanner
import com.nuvio.tv.refresh.Tier
import com.nuvio.tv.refresh.TierBudgets
import com.nuvio.tv.refresh.UnitSpec
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

/**
 * Step 3 thin shim: preserves the .38 worker class name so persisted old jobs are safe.
 * Always checks the [DefaultGovernor] first. Never returns Result.retry().
 */
class SportsBackgroundRefreshWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface SportsRepoEntryPoint {
        fun sportsRepository(): SportsRepository
    }

    override suspend fun doWork(): Result = withContext(RefreshDispatcher.dispatcher) {
        // One process-wide cycle lock (design G7): a persisted legacy job and the
        // periodic request can never run two cycles at once, and the ledger's
        // active mark can never be misread as a crash by a concurrent run.
        if (!cycleLock.compareAndSet(false, true)) return@withContext Result.success()
        try {
            runGovernedCycle()
        } finally {
            cycleLock.set(false)
        }
    }

    private suspend fun runGovernedCycle(): Result {
        val ledger = RefreshLedger(applicationContext)
        val versionCode = BuildConfig.VERSION_CODE.toLong()
        val now = System.currentTimeMillis()
        // Shared once-per-process guard with the scheduler bootstrap: a second
        // onLaunch could read a live cycle's active mark as a crash strike.
        LaunchRules.applyOnce(ledger, versionCode, now)

        val profile = DeviceProfiler.read(applicationContext, versionCode)
        val effectiveTier = if (ledger.readState().probationLeft > 0) Tier.T0 else profile.tier
        val budget = TierBudgets.forTier(effectiveTier)

        val governor = DefaultGovernor(
            profile = profile.copy(tier = effectiveTier),
            budget = budget,
            ledger = ledger,
            currentVersionCode = versionCode,
            nowWallMs = { System.currentTimeMillis() },
            nowElapsedMs = { SystemClock.elapsedRealtime() },
            hasValidatedNetwork = { hasValidatedNetwork(applicationContext) },
            usedHeapPct = { usedHeapPct(profile.heapLimitMb) },
            isLowMemory = { isLowMemory(applicationContext) },
            freeStorageBytes = { runCatching { StatFs(applicationContext.cacheDir.path).availableBytes }.getOrDefault(0L) },
            isPlaybackExternalActive = {
                BackgroundWork.onDemandPlaying.value ||
                    BackgroundWork.nuvioPlaying.value ||
                    LiveTvFullscreen.active.value
            },
            enforceProcessFloor = true,
        )

        val probeSpec = UnitSpec(
            cls = DataClass.FOLLOWED_TEAMS,
            key = "shim_probe",
            maxWireBytes = budget.jsonMaxWireBytesPerResponse,
            timeoutMs = 30_000L,
            worstCaseHeapKb = 256,
        )
        val admission = governor.admit(probeSpec)
        if (admission !is Admission.Go) {
            val deny = when (admission) {
                is Admission.Stop -> admission.why
                is Admission.Wait -> admission.why
                Admission.Go -> null
            }
            // Section 4 penalties for pressure stops; other denials carry none.
            if (admission is Admission.Stop) {
                when (admission.why) {
                    Deny.HEAP_HIGH -> ledger.applyBackoffPenalty(2, System.currentTimeMillis())
                    Deny.MEM_LOW -> ledger.applyBackoffPenalty(1, System.currentTimeMillis())
                    else -> Unit
                }
            }
            RefreshDiagnostics.record(
                RefreshDiagnostics.CycleRecord(
                    timestampMs = now,
                    tier = effectiveTier,
                    source = RefreshSource.PERIODIC_WORKER,
                    outcome = Outcome.DENIED,
                    unitsRun = 0,
                    bytesRead = 0L,
                    peakHeapMb = usedHeapMb(),
                    denyReason = deny,
                ),
            )
            return Result.success()
        }

        // Admitted: keep the v2 schedule (and legacy cancellation) fresh from the
        // worker too. WorkManager is only touched once the Governor has said Go.
        RefreshScheduler.ensurePeriodicScheduled(
            applicationContext,
            profile.copy(tier = effectiveTier),
            ledger,
        )

        val planned = StalenessPlanner.plan(ledger, budget, now)
        if (planned.isEmpty()) return Result.success()

        val repo = EntryPointAccessors.fromApplication(
            applicationContext,
            SportsRepoEntryPoint::class.java,
        ).sportsRepository()

        ledger.cycleStart(now, planned.map { it.cls })
        // Only the success path may record CLEAN: a stopped, cancelled or failed
        // cycle must not lower the backoff level or burn a probation cycle.
        var outcome = Outcome.INTERRUPTED
        // Let UI start / playback intent / trim-memory cancel this cycle. The
        // callback runs on the caller's thread, so it may only cancel the job.
        val job = currentCoroutineContext()[Job]
        AppHealthGate.setCancelCallback { job?.cancel() }
        return try {
            val res = repo.runBackgroundRefresh()
            val failure = res.exceptionOrNull()
            if (failure is CancellationException) throw failure
            if (res.isFailure) {
                outcome = Outcome.PARTIAL
                planned.forEach { ledger.recordClassFailure(it.cls) }
                Log.w(RefreshDiagnostics.TAG, "Shim background refresh failed", failure)
            } else {
                outcome = Outcome.CLEAN
                // Step-3 interim semantics: the legacy engine refreshed the planned
                // classes as one bounded run, so record success (epoch = run time)
                // for TTL accounting. True per-class epoch commits arrive at Step 5.
                val doneAt = System.currentTimeMillis()
                planned.forEach { ledger.recordClassSuccess(it.cls, doneAt, doneAt) }
            }
            Result.success()
        } catch (ce: CancellationException) {
            outcome = Outcome.CANCELLED
            throw ce
        } catch (oom: OutOfMemoryError) {
            outcome = Outcome.OOM
            ledger.applyBackoffPenalty(2, System.currentTimeMillis())
            Result.success()
        } catch (t: Throwable) {
            outcome = Outcome.PARTIAL
            planned.forEach { ledger.recordClassFailure(it.cls) }
            Log.w(RefreshDiagnostics.TAG, "Shim background refresh failed", t)
            Result.success()
        } finally {
            AppHealthGate.setCancelCallback(null)
            ledger.cycleEnd(outcome, System.currentTimeMillis())
            RefreshDiagnostics.record(
                RefreshDiagnostics.CycleRecord(
                    timestampMs = now,
                    tier = effectiveTier,
                    source = RefreshSource.PERIODIC_WORKER,
                    outcome = outcome,
                    unitsRun = planned.size,
                    bytesRead = 0L,
                    peakHeapMb = usedHeapMb(),
                ),
            )
        }
    }

    private fun isLowMemory(context: Context): Boolean = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return false
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        info.lowMemory
    }.getOrDefault(false)

    private fun hasValidatedNetwork(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(false)

    /**
     * Heap use as a share of the standard heap class (heapLimit), not of
     * Runtime.maxMemory(): under largeHeap maxMemory() is the large heap and
     * the admit/abort ceilings would guard the wrong limit. An unreadable
     * limit fails closed at 100.
     */
    private fun usedHeapPct(heapLimitMb: Int): Int {
        if (heapLimitMb <= 0) return 100
        val rt = Runtime.getRuntime()
        val used = rt.totalMemory() - rt.freeMemory()
        return ((used * 100L) / (heapLimitMb.toLong() * 1024L * 1024L)).toInt().coerceIn(0, 100)
    }

    private fun usedHeapMb(): Int {
        val rt = Runtime.getRuntime()
        return ((rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)).toInt()
    }

    companion object {
        private val cycleLock = AtomicBoolean(false)
    }
}
package com.nuvio.tv.refresh

/**
 * Default [Governor] implementing design sections 3 & 4 admit/deny rules.
 * Staleness has no vote.
 */
class DefaultGovernor(
    private val profile: DeviceProfile,
    private val budget: TierBudget,
    private val ledger: RefreshLedger,
    private val currentVersionCode: Long,
    private val nowWallMs: () -> Long,
    private val nowElapsedMs: () -> Long,
    private val hasValidatedNetwork: () -> Boolean,
    private val usedHeapPct: () -> Int,
    private val isLowMemory: () -> Boolean,
    private val freeStorageBytes: () -> Long,
    private val isThermalLightOrAbove: () -> Boolean = { false },
    private val isThermalModerateOrAbove: () -> Boolean = { false },
    private val isPlaybackExternalActive: () -> Boolean = { false },
    private val enforceProcessFloor: Boolean = true,
) : Governor {

    override fun admit(next: UnitSpec): Admission {
        val now = nowWallMs()
        val elapsed = nowElapsedMs()

        if (ledger.isDisabled(currentVersionCode)) return Admission.Stop(Deny.DISABLED)
        if (ledger.isInBackoff(now)) return Admission.Stop(Deny.BACKOFF)
        if (ledger.cyclesInLast24h(now) >= budget.maxCyclesPer24h) return Admission.Stop(Deny.CYCLE_LIMIT)
        if (AppHealthGate.isUiStarting()) return Admission.Stop(Deny.UI_STARTING)
        if (!AppHealthGate.isGateOpen(elapsed, budget.quietPeriodAfterFirstFrameMs, enforceProcessFloor)) {
            return Admission.Stop(Deny.GATE_CLOSED)
        }
        if (AppHealthGate.isPlaybackActiveOrInGrace(elapsed) || isPlaybackExternalActive()) {
            return Admission.Stop(Deny.PLAYBACK)
        }
        if (!hasValidatedNetwork()) return Admission.Stop(Deny.NO_NETWORK)
        val freeBytes = freeStorageBytes()
        if (freeBytes in 0L until 200L * MB) return Admission.Stop(Deny.STORAGE_LOW)
        // Section 4: under 400 MB free, images are off; JSON classes may still run.
        if (freeBytes in 200L * MB until 400L * MB && next.cls in IMAGE_CLASSES) {
            return Admission.Stop(Deny.STORAGE_LOW)
        }
        if (isThermalModerateOrAbove()) return Admission.Stop(Deny.THERMAL)
        if (isLowMemory()) return Admission.Stop(Deny.MEM_LOW)

        val heapPct = usedHeapPct()
        if (heapPct > budget.heapAbortPct) return Admission.Stop(Deny.HEAP_HIGH)
        if (heapPct > budget.heapAdmitPct) return Admission.Wait(Deny.HEAP_HIGH, 5_000L)

        if (isThermalLightOrAbove()) return Admission.Wait(Deny.THERMAL, 10_000L)
        if (!AppHealthGate.isInputIdle(elapsed, budget.inputIdleNeededMs)) {
            return Admission.Wait(Deny.INPUT_ACTIVE, 2_000L)
        }
        return Admission.Go
    }

    private companion object {
        const val MB = 1024L * 1024L
        val IMAGE_CLASSES = setOf(DataClass.LEAGUE_MARKS, DataClass.TEAM_CRESTS, DataClass.CHANNEL_LOGOS)
    }
}
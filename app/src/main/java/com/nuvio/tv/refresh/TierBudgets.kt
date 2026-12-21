package com.nuvio.tv.refresh

/**
 * Design section 2.2 budgets per tier, verbatim.
 * Keep every tuning value here so logic never hard-codes T0 numbers.
 */
data class TierBudget(
    val quietPeriodAfterFirstFrameMs: Long,
    val inputIdleNeededMs: Long,
    val minGapBetweenCycleStartsMs: Long,
    val periodicIntervalHours: Long,
    val periodicFlexMinutes: Long,
    val maxCyclesPer24h: Int,
    val maxCycleWallTimeMs: Long,
    val requestsInFlight: Int,
    val engineThreads: Int,
    val sleepMultiplierAfterUnit: Int,
    val heapAdmitPct: Int,
    val heapAbortPct: Int,
    val refreshOwnedPeakBudgetMb: Int,
    val jsonMaxWireBytesPerResponse: Long,
    val jsonMaxRetainedModelBytesPerResponse: Long,
    val jsonTotalPerCycleBytes: Long,
    val imageCrestsCap: Int,
    val imageLeagueMarksCap: Int,
    val imageChannelLogosCap: Int,
    val imageMaxBytesPerFile: Long,
    val imageMaxBytesPerCycle: Long,
    val imageTargetEdgePx: Int,
    val tsdbCallsPerCycle: Int,
    val tsdbSpacingMs: Long,
    val epgChannelsInScope: Int,
    val epgWindowAheadHours: Int,
    val coilDiskCacheCapMb: Int,
    val sportsLanePct: Int,
    val tvLanePct: Int,
)

object TierBudgets {
    private const val KB = 1024L
    private const val MB = 1024L * 1024L
    private const val MIN = 60_000L
    private const val SEC = 1_000L

    val T0 = TierBudget(
        quietPeriodAfterFirstFrameMs = 120L * SEC,
        inputIdleNeededMs = 15L * SEC,
        minGapBetweenCycleStartsMs = 90L * MIN,
        periodicIntervalHours = 6L,
        periodicFlexMinutes = 90L, // 25% of 6 h
        maxCyclesPer24h = 4,
        maxCycleWallTimeMs = 6L * MIN,
        requestsInFlight = 1,
        engineThreads = 1,
        sleepMultiplierAfterUnit = 4,
        heapAdmitPct = 55,
        heapAbortPct = 70,
        refreshOwnedPeakBudgetMb = 8,
        jsonMaxWireBytesPerResponse = 3L * MB,
        jsonMaxRetainedModelBytesPerResponse = 1L * MB,
        jsonTotalPerCycleBytes = 4L * MB,
        imageCrestsCap = 30,
        imageLeagueMarksCap = 8,
        imageChannelLogosCap = 20,
        imageMaxBytesPerFile = 96L * KB,
        imageMaxBytesPerCycle = 2L * MB,
        imageTargetEdgePx = 128,
        tsdbCallsPerCycle = 10,
        tsdbSpacingMs = 3_000L,
        epgChannelsInScope = 40,
        epgWindowAheadHours = 12,
        coilDiskCacheCapMb = 48,
        sportsLanePct = 60,
        tvLanePct = 40,
    )

    val T1 = TierBudget(
        quietPeriodAfterFirstFrameMs = 90L * SEC,
        inputIdleNeededMs = 10L * SEC,
        minGapBetweenCycleStartsMs = 60L * MIN,
        periodicIntervalHours = 4L,
        periodicFlexMinutes = 60L, // 25% of 4 h
        maxCyclesPer24h = 6,
        maxCycleWallTimeMs = 8L * MIN,
        requestsInFlight = 2,
        engineThreads = 1,
        sleepMultiplierAfterUnit = 3,
        heapAdmitPct = 60,
        heapAbortPct = 75,
        refreshOwnedPeakBudgetMb = 16,
        jsonMaxWireBytesPerResponse = 4L * MB,
        jsonMaxRetainedModelBytesPerResponse = (1.5 * MB).toLong(),
        jsonTotalPerCycleBytes = 5L * MB,
        imageCrestsCap = 60,
        imageLeagueMarksCap = 12,
        imageChannelLogosCap = 36,
        imageMaxBytesPerFile = 160L * KB,
        imageMaxBytesPerCycle = 3L * MB,
        imageTargetEdgePx = 192,
        tsdbCallsPerCycle = 16,
        tsdbSpacingMs = 2_500L,
        epgChannelsInScope = 100,
        epgWindowAheadHours = 24,
        coilDiskCacheCapMb = 64,
        sportsLanePct = 60,
        tvLanePct = 40,
    )

    val T2 = TierBudget(
        quietPeriodAfterFirstFrameMs = 60L * SEC,
        inputIdleNeededMs = 8L * SEC,
        minGapBetweenCycleStartsMs = 45L * MIN,
        periodicIntervalHours = 3L,
        periodicFlexMinutes = 45L, // 25% of 3 h
        maxCyclesPer24h = 10,
        maxCycleWallTimeMs = 10L * MIN,
        requestsInFlight = 3,
        engineThreads = 2,
        sleepMultiplierAfterUnit = 2,
        heapAdmitPct = 65,
        heapAbortPct = 80,
        refreshOwnedPeakBudgetMb = 32,
        jsonMaxWireBytesPerResponse = 5L * MB,
        jsonMaxRetainedModelBytesPerResponse = 3L * MB,
        jsonTotalPerCycleBytes = 6L * MB,
        imageCrestsCap = 90,
        imageLeagueMarksCap = 16,
        imageChannelLogosCap = 48,
        imageMaxBytesPerFile = 256L * KB,
        imageMaxBytesPerCycle = (4.5 * MB).toLong(),
        imageTargetEdgePx = 256,
        tsdbCallsPerCycle = 24,
        tsdbSpacingMs = 2_000L,
        epgChannelsInScope = 200,
        epgWindowAheadHours = 36,
        coilDiskCacheCapMb = 128,
        sportsLanePct = 60,
        tvLanePct = 40,
    )

    val T3 = TierBudget(
        quietPeriodAfterFirstFrameMs = 30L * SEC,
        inputIdleNeededMs = 5L * SEC,
        minGapBetweenCycleStartsMs = 30L * MIN,
        periodicIntervalHours = 2L,
        periodicFlexMinutes = 30L, // 25% of 2 h
        maxCyclesPer24h = 16,
        maxCycleWallTimeMs = 12L * MIN,
        requestsInFlight = 4,
        engineThreads = 2,
        sleepMultiplierAfterUnit = 1,
        heapAdmitPct = 70,
        heapAbortPct = 85,
        refreshOwnedPeakBudgetMb = 48,
        jsonMaxWireBytesPerResponse = 6L * MB,
        jsonMaxRetainedModelBytesPerResponse = 5L * MB,
        jsonTotalPerCycleBytes = 8L * MB,
        imageCrestsCap = 120,
        imageLeagueMarksCap = 20,
        imageChannelLogosCap = 60,
        imageMaxBytesPerFile = 512L * KB,
        imageMaxBytesPerCycle = 6L * MB,
        imageTargetEdgePx = 256,
        tsdbCallsPerCycle = 30,
        tsdbSpacingMs = 2_000L,
        epgChannelsInScope = 400,
        epgWindowAheadHours = 48,
        coilDiskCacheCapMb = 256,
        sportsLanePct = 60,
        tvLanePct = 40,
    )

    fun forTier(tier: Tier): TierBudget = when (tier) {
        Tier.T0 -> T0
        Tier.T1 -> T1
        Tier.T2 -> T2
        Tier.T3 -> T3
    }
}
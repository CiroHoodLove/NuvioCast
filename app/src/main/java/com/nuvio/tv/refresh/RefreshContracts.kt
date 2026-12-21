package com.nuvio.tv.refresh

enum class Tier { T0, T1, T2, T3 }

data class DeviceProfile(
    val tier: Tier,
    /** Heap tier signal: ActivityManager.memoryClass (standard heap class), MB. */
    val heapMaxMb: Int,
    val totalRamMb: Int,
    val cores: Int,
    val lowRam: Boolean,
    val only32Bit: Boolean,
    /** Runtime.maxMemory() in MB (the large heap when largeHeap is on). */
    val maxMemoryMb: Int = 0,
    val memoryClassMb: Int = 0,
    val largeMemoryClassMb: Int = 0,
    /**
     * Ceiling for heap-percentage math: min(maxMemory, memoryClass) in MB.
     * 0 when memoryClass is unreadable; percentage checks then fail closed.
     */
    val heapLimitMb: Int = 0,
)

enum class Deny {
    GATE_CLOSED,
    UI_STARTING,
    PLAYBACK,
    INPUT_ACTIVE,
    HEAP_HIGH,
    MEM_LOW,
    THERMAL,
    STORAGE_LOW,
    NO_NETWORK,
    BACKOFF,
    CYCLE_LIMIT,
    DISABLED,
}

sealed interface Admission {
    data object Go : Admission
    data class Wait(val why: Deny, val recheckMs: Long) : Admission
    data class Stop(val why: Deny) : Admission
}

enum class DataClass(val ttlMs: Long, val lane: Lane) {
    FOLLOWED_TEAMS(12L * 3_600_000L, Lane.SPORTS),
    LEAGUE_MARKS(14L * 24L * 3_600_000L, Lane.SPORTS),
    TEAM_CRESTS(14L * 24L * 3_600_000L, Lane.SPORTS),
    FIXTURES(6L * 3_600_000L, Lane.SPORTS),
    TABLES(6L * 3_600_000L, Lane.SPORTS),
    EPG(6L * 3_600_000L, Lane.TV),
    CHANNEL_LOGOS(14L * 24L * 3_600_000L, Lane.TV),
}

enum class Lane { SPORTS, TV }

enum class Freshness { MISSING, STALE, FRESH }

enum class Outcome { CLEAN, PARTIAL, CANCELLED, OOM, INTERRUPTED, DENIED }

enum class RefreshSource { IDLE_FOREGROUND, PERIODIC_WORKER, LEGACY_SHIM }

class UnitSpec(
    val cls: DataClass,
    val key: String,
    val maxWireBytes: Long,
    val timeoutMs: Long,
    val worstCaseHeapKb: Int,
)

interface UnitIo
data class UnitResult(val failed: Boolean = false, val bytesRead: Long = 0L)

interface Governor {
    fun admit(next: UnitSpec): Admission
}

interface RefreshUnit {
    val spec: UnitSpec
    suspend fun run(io: UnitIo): UnitResult
}
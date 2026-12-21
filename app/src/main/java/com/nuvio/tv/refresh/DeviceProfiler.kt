package com.nuvio.tv.refresh

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.StatFs

/**
 * Computes device [Tier] from the worst signal (design section 2.1).
 * Any unreadable, zero, or throwing signal counts as [Tier.T0].
 */
object DeviceProfiler {

    data class Signals(
        /** Heap tier signal: ActivityManager.memoryClass in MB (0/unreadable → T0). */
        val memoryClassMb: Int,
        /** Runtime.maxMemory() in MB (large heap when largeHeap is on). */
        val maxMemoryMb: Int = 0,
        val largeMemoryClassMb: Int = 0,
        val totalRamMb: Int,
        val lowRam: Boolean,
        val cores: Int,
        val only32Bit: Boolean,
        val freeStorageBytes: Long,
    )

    private const val MB = 1024L * 1024L
    private const val GB = 1024L * MB

    fun compute(signals: Signals): DeviceProfile {
        // Heap signal is memoryClass, not Runtime.maxMemory(): under largeHeap
        // maxMemory() reports the large heap and would lift the tier and the
        // percentage ceilings off the standard class this TV actually lives in.
        val heapTier = when {
            signals.memoryClassMb <= 0 -> Tier.T0
            signals.memoryClassMb <= 160 -> Tier.T0
            signals.memoryClassMb <= 256 -> Tier.T1
            signals.memoryClassMb <= 384 -> Tier.T2
            else -> Tier.T3
        }
        val heapLimitMb = if (signals.memoryClassMb > 0 && signals.maxMemoryMb > 0) {
            minOf(signals.maxMemoryMb, signals.memoryClassMb)
        } else {
            0
        }
        val ramTier = when {
            signals.totalRamMb <= 0 -> Tier.T0
            signals.totalRamMb < 1800 -> Tier.T0
            signals.totalRamMb < 2800 -> Tier.T1
            signals.totalRamMb < 3800 -> Tier.T2
            else -> Tier.T3
        }
        val lowRamTier = if (signals.lowRam) Tier.T0 else Tier.T3
        val coreTier = when {
            signals.cores <= 0 -> Tier.T0
            signals.cores <= 2 -> Tier.T0
            signals.cores <= 4 -> Tier.T1
            signals.cores <= 6 -> Tier.T2
            else -> Tier.T3
        }
        val abiTier = if (signals.only32Bit) Tier.T1 else Tier.T3
        val storageTier = when {
            signals.freeStorageBytes <= 0L -> Tier.T0
            signals.freeStorageBytes < 500L * MB -> Tier.T0
            signals.freeStorageBytes < (1.5 * GB).toLong() -> Tier.T1
            signals.freeStorageBytes < 4L * GB -> Tier.T2
            else -> Tier.T3
        }
        val worst = listOf(heapTier, ramTier, lowRamTier, coreTier, abiTier, storageTier)
            .minByOrNull { it.ordinal } ?: Tier.T0
        return DeviceProfile(
            tier = worst,
            heapMaxMb = signals.memoryClassMb.coerceAtLeast(0),
            totalRamMb = signals.totalRamMb.coerceAtLeast(0),
            cores = signals.cores.coerceAtLeast(0),
            lowRam = signals.lowRam,
            only32Bit = signals.only32Bit,
            maxMemoryMb = signals.maxMemoryMb.coerceAtLeast(0),
            memoryClassMb = signals.memoryClassMb.coerceAtLeast(0),
            largeMemoryClassMb = signals.largeMemoryClassMb.coerceAtLeast(0),
            heapLimitMb = heapLimitMb,
        )
    }

    @Volatile
    private var cached: Pair<Long, DeviceProfile>? = null

    fun read(context: Context, versionCode: Long): DeviceProfile {
        val hit = cached
        val freeStorage = runCatching { StatFs(context.cacheDir.path).availableBytes }.getOrDefault(0L)
        if (hit != null && hit.first == versionCode) {
            val storageTier = when {
                freeStorage <= 0L || freeStorage < 500L * MB -> Tier.T0
                freeStorage < (1.5 * GB).toLong() -> Tier.T1
                freeStorage < 4L * GB -> Tier.T2
                else -> Tier.T3
            }
            val effective = if (storageTier.ordinal < hit.second.tier.ordinal) {
                hit.second.copy(tier = storageTier)
            } else {
                hit.second
            }
            return effective
        }

        val maxMemoryMb = runCatching {
            (Runtime.getRuntime().maxMemory() / MB).toInt()
        }.getOrDefault(0)

        val am = runCatching {
            context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        }.getOrNull()

        val memoryClassMb = runCatching { am?.memoryClass ?: 0 }.getOrDefault(0)
        val largeMemoryClassMb = runCatching { am?.largeMemoryClass ?: 0 }.getOrDefault(0)

        val totalRamMb = runCatching {
            val info = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(info)
            (info.totalMem / MB).toInt()
        }.getOrDefault(0)

        val lowRam = runCatching {
            am?.isLowRamDevice ?: true
        }.getOrDefault(true)

        val cores = runCatching {
            Runtime.getRuntime().availableProcessors()
        }.getOrDefault(0)

        val only32Bit = runCatching {
            !Process.is64Bit() && Build.SUPPORTED_64_BIT_ABIS.isEmpty()
        }.getOrDefault(true)

        val profile = compute(
            Signals(
                memoryClassMb = memoryClassMb,
                maxMemoryMb = maxMemoryMb,
                largeMemoryClassMb = largeMemoryClassMb,
                totalRamMb = totalRamMb,
                lowRam = lowRam,
                cores = cores,
                only32Bit = only32Bit,
                freeStorageBytes = freeStorage,
            )
        )
        cached = versionCode to profile
        return profile
    }
}
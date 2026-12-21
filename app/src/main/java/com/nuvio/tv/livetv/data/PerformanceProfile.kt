package com.nuvio.tv.livetv.data

import android.app.ActivityManager
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The budgets every Live TV subsystem works to. "Prioritize performance" (Settings > Live TV) is a
 * per-device choice for weak TVs: it is stored on the device only, never synced, so turning it on
 * for a 1.5 GB TV never drags a stronger TV on the same account down with it.
 *
 * Subsystems read the typed budgets from [PerformanceModeController.profile]; they do not check the
 * toggle themselves. [FULL] preserves every current default. [PERFORMANCE] bounds the work.
 */
internal data class PerformanceProfile(
    val prioritized: Boolean,
    // EPG working set kept in RAM; the rest is paged from SQLite on demand.
    val epgMaxChannels: Int,
    val epgMaxProgrammes: Int,
    val sportsMemoEntries: Int,
    // Artwork: memory-cache ceiling and decode caps tied to what is actually shown on a 720p UI.
    val artworkMemoryCacheBytes: Long,
    val guideLogoMaxPx: Int,
    val bigLogoMaxPx: Int,
    val posterMaxWidthPx: Int,
    val posterMaxHeightPx: Int,
    val backdropMaxWidthPx: Int,
    val backdropMaxHeightPx: Int,
    /** Small artwork may decode in RGB_565 (half the memory); big backdrops always stay full colour. */
    val smallArtwork565: Boolean,
    val speculativePrefetch: Boolean,
    // Background work yields to the remote: defer this long after the last key, never longer than the cap.
    val schedulerIdleMs: Long,
    val schedulerMaxWaitMs: Long,
    // Playback buffering under heap pressure.
    val bufferMinMs: Int,
    val bufferMaxMs: Int,
    val bufferTargetBytes: Int,
    val heapPressurePct: Int,
) {
    companion object {
        val FULL = PerformanceProfile(
            prioritized = false,
            epgMaxChannels = Int.MAX_VALUE,
            epgMaxProgrammes = Int.MAX_VALUE,
            sportsMemoEntries = Int.MAX_VALUE,
            artworkMemoryCacheBytes = Long.MAX_VALUE,
            guideLogoMaxPx = Int.MAX_VALUE,
            bigLogoMaxPx = Int.MAX_VALUE,
            posterMaxWidthPx = Int.MAX_VALUE,
            posterMaxHeightPx = Int.MAX_VALUE,
            backdropMaxWidthPx = Int.MAX_VALUE,
            backdropMaxHeightPx = Int.MAX_VALUE,
            smallArtwork565 = false,
            speculativePrefetch = true,
            schedulerIdleMs = 0L,
            schedulerMaxWaitMs = 0L,
            bufferMinMs = 0,
            bufferMaxMs = 0,
            bufferTargetBytes = 0,
            heapPressurePct = 72,
        )

        val PERFORMANCE = PerformanceProfile(
            prioritized = true,
            epgMaxChannels = 64,
            epgMaxProgrammes = 6_000,
            sportsMemoEntries = 4_096,
            artworkMemoryCacheBytes = 14L * 1024 * 1024,
            guideLogoMaxPx = 128,
            bigLogoMaxPx = 192,
            posterMaxWidthPx = 240,
            posterMaxHeightPx = 360,
            backdropMaxWidthPx = 480,
            backdropMaxHeightPx = 270,
            smallArtwork565 = true,
            speculativePrefetch = false,
            schedulerIdleMs = 1_800L,
            schedulerMaxWaitMs = 15_000L,
            bufferMinMs = 2_500,
            bufferMaxMs = 10_000,
            bufferTargetBytes = 12 * 1024 * 1024,
            heapPressurePct = 68,
        )
    }
}

/** Device-local storage for the performance choice. Deliberately outside every synced settings store. */
internal object DevicePerformancePrefs {
    private const val FILE = "nuviocast_device_local_prefs"
    private const val KEY_PRIORITIZE = "prioritize_performance"
    private const val KEY_PROMPT_SHOWN = "perf_prompt_shown"
    private const val KEY_PICTURES = "show_pictures"

    fun prioritized(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_PRIORITIZE, false)

    fun setPrioritized(context: Context, value: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_PRIORITIZE, value).apply()
    }

    /** Programme and event pictures on or off (on = today's look). Device-local, like the rest here. */
    fun showPictures(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_PICTURES, true)

    fun setShowPictures(context: Context, value: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_PICTURES, value).apply()
    }

    fun promptShown(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_PROMPT_SHOWN, false)

    fun setPromptShown(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_PROMPT_SHOWN, true).apply()
    }

    /** A small Java heap (128 MB class) is where the toggle earns its keep; strong TVs never see the prompt. */
    fun isLowHeap(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        return am.memoryClass <= 128
    }
}

internal object PerformanceModeController {
    private val _profile = MutableStateFlow(PerformanceProfile.FULL)
    val profile: StateFlow<PerformanceProfile> = _profile

    val prioritized: Boolean get() = _profile.value.prioritized

    /** Show programme and event pictures (default on). Off: logos and crest cards instead. */
    private val _showPictures = MutableStateFlow(true)
    val showPictures: StateFlow<Boolean> = _showPictures

    fun init(context: Context) {
        _profile.value = if (DevicePerformancePrefs.prioritized(context)) PerformanceProfile.PERFORMANCE else PerformanceProfile.FULL
        _showPictures.value = DevicePerformancePrefs.showPictures(context)
    }

    fun setShowPictures(context: Context, value: Boolean) {
        DevicePerformancePrefs.setShowPictures(context, value)
        _showPictures.value = value
    }

    fun setPrioritized(context: Context, value: Boolean) {
        DevicePerformancePrefs.setPrioritized(context, value)
        _profile.value = if (value) PerformanceProfile.PERFORMANCE else PerformanceProfile.FULL
    }
}

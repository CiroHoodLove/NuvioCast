package com.nuvio.tv.livetv.multiview

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.util.Log

/**
 * One-shot read of this TV's hardware video decoder limits, so Multiview pane limits can be
 * sized from the chip's real numbers instead of guesses. Runs once per app version on a
 * background thread, stores a short summary in preferences, and logs one line. It never
 * creates a codec instance: MediaCodecList only reads the system's capability tables.
 */
internal object DecoderProbe {
    private const val PREFS = "decoder_probe"
    private const val KEY_SUMMARY = "summary"
    private const val KEY_VERSION = "version"

    private val MIMES = listOf(
        MediaFormat.MIMETYPE_VIDEO_AVC to "AVC",
        MediaFormat.MIMETYPE_VIDEO_HEVC to "HEVC",
        MediaFormat.MIMETYPE_VIDEO_VP9 to "VP9",
        MediaFormat.MIMETYPE_VIDEO_AV1 to "AV1",
    )

    /** The stored summary, or null when the probe has not run for this app version yet. */
    fun cached(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_VERSION, -1) != appVersion(context)) return null
        return prefs.getString(KEY_SUMMARY, null)
    }

    /** Computes and stores the summary when missing for this app version. Call off the main thread. */
    @Synchronized
    fun ensure(context: Context): String {
        val appContext = context.applicationContext
        cached(appContext)?.let { return it }
        val computed = runCatching { compute() }
        val summary = computed.getOrElse { "decoder probe failed: ${it.message}" }
        // Only a successful read is cached for the version; a transient failure retries next time.
        if (computed.isSuccess) {
            appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_SUMMARY, summary)
                .putInt(KEY_VERSION, appVersion(appContext))
                .apply()
        }
        Log.i("NuvioCast", "Decoder probe: $summary")
        return summary
    }

    private fun appVersion(context: Context): Int = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode.toInt()
        else @Suppress("DEPRECATION") info.versionCode
    }.getOrDefault(0)

    private fun compute(): String {
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder }
        val parts = MIMES.map { (mime, label) ->
            val decoders = codecs.filter { info ->
                runCatching { info.supportedTypes.any { it.equals(mime, ignoreCase = true) } }
                    .getOrDefault(false)
            }
            if (decoders.isEmpty()) return@map "$label none"
            var instances = 0
            var maxW = 0
            var maxH = 0
            var maxFps1080 = 0.0
            var hardware = false
            for (decoder in decoders) {
                val caps = runCatching { decoder.getCapabilitiesForType(mime) }.getOrNull() ?: continue
                instances = maxOf(instances, caps.maxSupportedInstances)
                val video = caps.videoCapabilities ?: continue
                maxW = maxOf(maxW, video.supportedWidths.upper)
                maxH = maxOf(maxH, video.supportedHeights.upper)
                maxFps1080 = maxOf(
                    maxFps1080,
                    runCatching { video.getSupportedFrameRatesFor(1920, 1080).upper }.getOrDefault(0.0)
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && decoder.isHardwareAccelerated) {
                    hardware = true
                }
            }
            val size = if (maxW > 0 && maxH > 0) " ${maxW}x$maxH" else ""
            val fps = if (maxFps1080 > 0) "@${maxFps1080.toInt()}" else ""
            "$label x$instances$size$fps${if (hardware) "" else " (sw)"}"
        }
        return parts.joinToString(" · ")
    }
}

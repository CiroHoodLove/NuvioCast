package com.nuvio.tv.livetv.branding

import com.nuvio.tv.R

/**
 * NuvioCast branding. The fork's own logo images sit next to Nuvio's (they don't replace
 * them), so Nuvio's artwork stays untouched and future Nuvio updates merge cleanly.
 */
object LiveTvBranding {
    const val APP_NAME = "NuvioCast"
    const val TAGLINE = "Live TV  ·  On Demand  ·  Streaming"

    /** The NuvioCast version of a theme's Nuvio wordmark. */
    fun castWordmark(nuvioWordmark: Int): Int = when (nuvioWordmark) {
        R.drawable.app_logo_wordmark_gold -> R.drawable.livetv_wordmark_cast_gold
        R.drawable.app_logo_wordmark_jade -> R.drawable.livetv_wordmark_cast_jade
        R.drawable.app_logo_wordmark_rose_gold -> R.drawable.livetv_wordmark_cast_rose_gold
        R.drawable.app_logo_wordmark_arctic_blue -> R.drawable.livetv_wordmark_cast_arctic_blue
        R.drawable.app_logo_wordmark_graphite -> R.drawable.livetv_wordmark_cast_graphite
        else -> R.drawable.livetv_wordmark_cast
    }
}

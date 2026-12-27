package com.nuvio.tv.livetv.branding

import android.content.Context
import com.nuvio.tv.domain.model.AppIconOption
import com.nuvio.tv.ui.screens.settings.bannerResource
import com.nuvio.tv.ui.screens.settings.iconResource

/**
 * The NuvioCast icon and banner for each icon color (they live in the fork's resources, so they
 * are looked up by name and fall back to Nuvio's originals if missing).
 */
object CastIconResources {
    private fun suffix(option: AppIconOption) = when (option) {
        AppIconOption.ORIGINAL -> ""
        AppIconOption.ARCTIC_BLUE -> "_arctic_blue"
        AppIconOption.EMERALD -> "_emerald"
        AppIconOption.ROSE_GOLD -> "_rose_gold"
        AppIconOption.COPPER -> "_copper"
        AppIconOption.GRAPHITE -> "_graphite"
    }

    private fun lookup(context: Context, name: String): Int =
        context.resources.getIdentifier(name, "mipmap", context.packageName)

    fun banner(context: Context, option: AppIconOption): Int =
        lookup(context, "cast_banner${suffix(option)}").takeIf { it != 0 } ?: option.bannerResource

    fun icon(context: Context, option: AppIconOption): Int =
        lookup(context, "cast_ic_launcher${suffix(option)}").takeIf { it != 0 } ?: option.iconResource
}

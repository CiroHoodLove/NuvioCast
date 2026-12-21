package com.nuvio.tv.livetv.sports

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import coil3.request.transformations
import java.net.URI

/**
 * Team and league logos at the size they are shown. ESPN sends 500 px logos and TheSportsDB
 * full-size badges for marks that are 20 to 60 dp on screen; this asks both for a smaller copy
 * (ESPN's own resizer, TheSportsDB's "small" version), so a first look at a page downloads and
 * decodes far less. Anything else is loaded as it is.
 */
internal object SportsImages {
    /** Pixel sizes asked for, so the image cache keeps a few copies per logo, not one per slot. */
    private val SIZES = intArrayOf(64, 128, 256, 512)
    private val ESPN_HOST = Regex("""a\d?\.espncdn\.com""")

    private val TSDB_DEAD_HOST = Regex("^https?://www\\.thesportsdb\\.com/images/", RegexOption.IGNORE_CASE)

    /** A smaller copy of [url] for a slot [px] pixels wide, or null to load [url] itself. */
    /**
     * http:// is upgraded to https:// (the hosts all serve both, and a plain request is refused on
     * newer Android), and TheSportsDB's dead www image host is rewritten to the r2 host that serves
     * the badges, preserving path, query and fragment. The rewrite already happens where badge URLs
     * are accepted; this is the safety net for any that slips through.
     */
    fun secure(url: String): String {
        val rewritten = TSDB_DEAD_HOST.replaceFirst(url, "https://r2.thesportsdb.com/images/")
        return if (rewritten.startsWith("http://", ignoreCase = true)) "https://" + rewritten.substring(7) else rewritten
    }

    fun sized(rawUrl: String, px: Int): String? {
        if (px <= 0) return null
        val url = secure(rawUrl)
        val want = SIZES.firstOrNull { it >= px } ?: return null
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val path = uri.rawPath ?: return null
        if (uri.rawQuery != null || uri.rawFragment != null) return null
        return when {
            ESPN_HOST.matches(host) &&
                (path.startsWith("/i/teamlogos/") || path.startsWith("/i/leaguelogos/")) ->
                "https://a.espncdn.com/combiner/i?img=$path&w=$want&h=$want"
            (host == "thesportsdb.com" || host.endsWith(".thesportsdb.com")) &&
                path.contains("/images/media/") &&
                (path.endsWith(".png", ignoreCase = true) || path.endsWith(".jpg", ignoreCase = true)) ->
                // The base file is the 512 px badge; "medium" is the 500 px copy. (The old "small" copy was too blurry for crests.)
                "$url/medium"
            else -> null
        }
    }
}

/**
 * A logo for a [size] slot, loaded at about that size (see [SportsImages]). If the smaller
 * copy can't be had, the full image is loaded instead, so a logo never goes missing because of this.
 */
@Composable
internal fun SportsLogoImage(
    url: String,
    size: Dp,
    contentDescription: String?,
    modifier: Modifier = Modifier.size(size),
    /** Fraction of the fetched image's height to cut from the bottom (a wordmark under a crest). */
    cropBottom: Double = 0.0,
    /** The crest's height as a fraction of its square after trimming (0 = leave the artwork as fetched). */
    contentHeight: Double = 0.0,
    /** Draw the artwork as a white silhouette (its alpha kept). */
    makeWhite: Boolean = false,
    /** Drawn while the logo is on its way (nothing by default). */
    placeholder: Painter? = null,
    /** Called once the logo is on screen (nothing by default). */
    onSuccess: (() -> Unit)? = null,
) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val small = remember(url, px) { SportsImages.sized(url, px) }
    var smallFailed by remember(url) { mutableStateOf(false) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val model = remember(url, small, smallFailed, cropBottom, contentHeight, px) {
        val base = if (small != null && !smallFailed) small else SportsImages.secure(url)
        // Decode at the slot's real pixel size with a staged downscale, so high-resolution
        // logos are not minified 5-8x by the GPU without mipmaps (the jagged look).
        if (cropBottom > 0.0 || contentHeight > 0.0) coil3.request.ImageRequest.Builder(ctx).data(base)
            .size(width = px * 4, height = px * 4)
            .transformations(TrimPadTransformation(cropBottom, contentHeight)).build()
        else com.nuvio.tv.livetv.mui.logoRequest(ctx, base, px)
    }
    AsyncImage(
        model = model,
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
        colorFilter = if (makeWhite) androidx.compose.ui.graphics.ColorFilter.tint(
            androidx.compose.ui.graphics.Color.White, androidx.compose.ui.graphics.BlendMode.SrcIn
        ) else null,
        modifier = modifier,
        placeholder = placeholder,
        onSuccess = if (onSuccess != null) { _ -> onSuccess() } else null,
        onError = { if (small != null) smallFailed = true },
    )
}

/**
 * A faint round shape for a logo that has not arrived yet, so a match card is not empty where the crest goes. Still (no shimmer,
 * no animation): it costs one circle per logo and nothing per frame, and it is gone the moment the logo is there.
 */
internal object LogoSkeleton : Painter() {
    override val intrinsicSize: Size = Size.Unspecified
    override fun DrawScope.onDraw() {
        drawCircle(Color.White.copy(alpha = 0.10f), radius = size.minDimension * 0.36f)
    }
}




/**
 * Shapes fetched artwork to sit like the hand-checked marks: cuts a fraction off the bottom (a wordmark under a crest),
 * trims the empty border, then centres the crest in a square with its height at [contentHeight] of the square, so a
 * swapped-in logo lands at exactly the size of the one it replaces.
 */
internal class TrimPadTransformation(
    private val cropBottom: Double,
    private val contentHeight: Double,
) : coil3.transform.Transformation() {
    override val cacheKey: String = "trimPad:$cropBottom:$contentHeight"
    override suspend fun transform(input: android.graphics.Bitmap, size: coil3.size.Size): android.graphics.Bitmap {
        var bmp = input
        if (cropBottom > 0.0) {
            val keep = (bmp.height * (1.0 - cropBottom)).toInt().coerceIn(1, bmp.height)
            if (keep < bmp.height) bmp = android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, keep)
        }
        // Trim fully transparent borders.
        var top = 0; var bottom = bmp.height - 1; var left = 0; var right = bmp.width - 1
        fun rowEmpty(y: Int): Boolean { for (x in 0 until bmp.width) if (android.graphics.Color.alpha(bmp.getPixel(x, y)) > 8) return false; return true }
        fun colEmpty(x: Int): Boolean { for (y in 0 until bmp.height) if (android.graphics.Color.alpha(bmp.getPixel(x, y)) > 8) return false; return true }
        while (top < bottom && rowEmpty(top)) top++
        while (bottom > top && rowEmpty(bottom)) bottom--
        while (left < right && colEmpty(left)) left++
        while (right > left && colEmpty(right)) right--
        if (left > 0 || top > 0 || right < bmp.width - 1 || bottom < bmp.height - 1) {
            bmp = android.graphics.Bitmap.createBitmap(bmp, left, top, right - left + 1, bottom - top + 1)
        }
        if (contentHeight <= 0.0 || contentHeight >= 1.0) return bmp
        val side = (bmp.height / contentHeight).toInt().coerceAtLeast(maxOf(bmp.width, bmp.height))
        val out = android.graphics.Bitmap.createBitmap(side, side, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(out).drawBitmap(bmp, (side - bmp.width) / 2f, (side - bmp.height) / 2f, null)
        return out
    }
}

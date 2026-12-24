package com.nuvio.tv.livetv.mui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.util.LruCache
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Size
import coil3.toBitmap
import com.nuvio.tv.core.image.PlaybackDecodeGate
import com.nuvio.tv.livetv.sports.SportsLogoResolver
import com.nuvio.tv.livetv.sports.TeamInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlin.math.roundToInt

/*
 * Two masks made from a crest's own pixels (v8.5), each worked out once on a small 128 x 128 copy, off the main thread, two
 * at a time, and kept on disk:
 *   - the OUTLINE for the Split Ghost card: only the lines of the crest (its edge and the contrast inside it), no solid fill,
 *     so a solid shield still shows its lion, star and border;
 *   - the SHADOW under a crest: the crest's own alpha, blurred, drawn a little lower and tinted black.
 * The working copy is always decoded with allowHardware(false): a hardware bitmap cannot be read pixel by pixel.
 */
internal object CrestMasks {
    class Outline(val bitmap: Bitmap, /** True when the crest has no clean inner lines: only its outer contour, at a low opacity. */ val contourOnly: Boolean)

    private const val N = 128
    private val workers = Semaphore(2)
    private val shadowWorkers = Semaphore(2)
    private val outlines = outlineCache(muiCacheBytes(1024 * 1024))
    private val shadows = object : LruCache<String, Bitmap>(muiCacheBytes(1536 * 1024)) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    private fun outlineCache(maxBytes: Int) = object : LruCache<String, Outline>(maxBytes) {
        override fun sizeOf(key: String, value: Outline): Int = value.bitmap.allocationByteCount
    }

    fun trim() {
        outlines.evictAll()
        shadows.evictAll()
        silhouettes.evictAll()
    }

    private fun hash(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    /** The crest as a readable 128 x 128 ARGB bitmap (never a hardware bitmap), or null. */
    private suspend fun working(ctx: Context, url: String): Bitmap? {
        val req = ImageRequest.Builder(ctx).data(url).size(Size(N, N)).allowHardware(false).build()
        val img = (SingletonImageLoader.get(ctx).execute(req) as? SuccessResult)?.image ?: return null
        val raw = img.toBitmap()
        val bmp = if (raw.config == Bitmap.Config.HARDWARE) raw.copy(Bitmap.Config.ARGB_8888, false) else raw
        val fitted = fitIntoSquare(bmp)
        if (fitted !== bmp) bmp.recycle()
        return fitted
    }

    // ------------------------------------------------------------------ outline

    suspend fun outline(ctx: Context, url: String): Outline? {
        val key = hash(url)
        outlines.get(key)?.let { return it }
        return workers.withPermit {
            outlines.get(key)?.let { return@withPermit it }
            withContext(Dispatchers.Default) {
                val dir = ctx.cacheDir
                val plain = File(dir, "ghost_outline_$key.png")
                val contour = File(dir, "ghost_outline_${key}_f.png")
                val cached = when { plain.exists() -> plain to false; contour.exists() -> contour to true; else -> null }
                cached?.let { (f, flag) -> android.graphics.BitmapFactory.decodeFile(f.path)?.let { Outline(it, flag).also { o -> outlines.put(key, o) } } }
                    ?: make(ctx, url, plain, contour)?.also { outlines.put(key, it) }
            }
        }
    }

    private suspend fun make(ctx: Context, url: String, plain: File, contour: File): Outline? {
        val src = working(ctx, url) ?: return null
        val px = IntArray(N * N)
        src.getPixels(px, 0, N, 0, 0, N, N)
        val a = FloatArray(N * N) { (px[it] ushr 24 and 0xFF) / 255f }
        val l = FloatArray(N * N) { i ->
            val c = px[i]
            // Luminance counted where the crest is: a see-through pixel has no contrast of its own.
            (0.299f * (c shr 16 and 0xFF) + 0.587f * (c shr 8 and 0xFF) + 0.114f * (c and 0xFF)) / 255f * a[i]
        }
        // A 3 x 3 Sobel on the alpha (the crest's edge) and on the luminance (the lines inside it).
        val edge = FloatArray(N * N)
        var opaque = 0
        for (i in a.indices) if (a[i] > 0.5f) opaque++
        for (y in 1 until N - 1) for (x in 1 until N - 1) {
            fun sobel(p: FloatArray): Float {
                val i = y * N + x
                val gx = -p[i - N - 1] - 2 * p[i - 1] - p[i + N - 1] + p[i - N + 1] + 2 * p[i + 1] + p[i + N + 1]
                val gy = -p[i - N - 1] - 2 * p[i - N] - p[i - N + 1] + p[i + N - 1] + 2 * p[i + N] + p[i + N + 1]
                return kotlin.math.sqrt(gx * gx + gy * gy) / 4f
            }
            edge[y * N + x] = maxOf(sobel(a), sobel(l) * 0.9f)
        }
        // Thin crisp lines only: strength is kept above a threshold and stretched, nothing is filled.
        val out = IntArray(N * N)
        var lines = 0
        for (i in edge.indices) {
            val e = edge[i]
            if (e > 0.12f) {
                lines++
                out[i] = AColor.argb(((e * 2.2f).coerceIn(0.35f, 1f) * 255).toInt(), 255, 255, 255)
            }
        }
        val ratio = if (opaque > 0) lines.toFloat() / opaque else 0f
        // No clean inner lines (a flat disc, or a photo-like badge full of noise): the outer contour alone.
        val noisy = ratio > 0.45f || ratio < 0.03f
        val bmp = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888)
        if (!noisy) {
            bmp.setPixels(out, 0, N, 0, 0, N, N)
        } else {
            val ring = IntArray(N * N)
            for (y in 1 until N - 1) for (x in 1 until N - 1) {
                val i = y * N + x
                var mx = 0f; var mn = 1f
                for (dy in -1..1) for (dx in -1..1) { val v = a[i + dy * N + dx]; if (v > mx) mx = v; if (v < mn) mn = v }
                // dilated alpha minus eroded alpha
                val d = mx - mn
                if (d > 0.2f) ring[i] = AColor.argb((d.coerceIn(0f, 1f) * 255).toInt(), 255, 255, 255)
            }
            bmp.setPixels(ring, 0, N, 0, 0, N, N)
        }
        runCatching { (if (noisy) contour else plain).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        return Outline(bmp, noisy)
    }

    // ------------------------------------------------------------------ ghost (silhouette, outline as the fallback)

    private val silhouettes = outlineCache(muiCacheBytes(1024 * 1024))

    /**
     * What the Split Ghost card draws for one half: the team's monochrome footylogos crest (white, solid), or the crest's own
     * [outline] when the team has no white version. Asked while a card is being drawn, so it NEVER fetches on the caller's side:
     * it answers from memory or from the small PNG already on disk, and otherwise waits for the single background worker
     * ([submit]) that makes the missing ones one at a time. Null: nothing to draw (the card simply shows no ghost).
     */
    suspend fun ghost(ctx: Context, team: TeamInfo?, url: String): Outline? = withContext(Dispatchers.Default) {
        val app = ctx.applicationContext
        val svg = team?.let { svgUrlOf(app, it) }
        if (svg != null) {
            silhouetteCached(app, svg)?.let { return@withContext it }
            if (!cooling("s:$svg")) return@withContext submit(app, svg, url)
        }
        outlineCached(app, url)?.let { return@withContext it }
        if (cooling("o:$url")) return@withContext null
        submit(app, null, url)
    }

    /** The white version's address from the bundled index (the slug is never guessed), remembered per team: "" is no slug. */
    private val svgUrls = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun svgUrlOf(app: Context, team: TeamInfo): String? {
        val known = svgUrls[team.key] ?: run {
            val slug = SportsLogoResolver.footySlug(app, team)
            val u = if (slug == null) "" else "https://assets.footylogos.com/logos/$slug-white-logo-footylogos.svg"
            svgUrls[team.key] = u
            u
        }
        return if (known.isEmpty()) null else known
    }

    /** Memory, then the PNG on disk: no network. */
    private fun silhouetteCached(app: Context, svg: String): Outline? {
        val key = hash(svg)
        silhouettes.get(key)?.let { return it }
        val f = File(app.cacheDir, "ghost_silhouette_$key.png")
        val disk = if (f.exists()) android.graphics.BitmapFactory.decodeFile(f.path) else null
        return disk?.let { Outline(it, false).also { o -> silhouettes.put(key, o) } }
    }

    /** The white SVG at 128 x 128 through Coil, kept in memory and on disk. Called only by the background worker. */
    private suspend fun silhouetteBuild(app: Context, svg: String): Outline? {
        silhouetteCached(app, svg)?.let { return it }
        val bmp = working(app, svg) ?: return null
        val f = File(app.cacheDir, "ghost_silhouette_${hash(svg)}.png")
        runCatching { f.outputStream().use { o -> bmp.compress(Bitmap.CompressFormat.PNG, 100, o) } }
        return Outline(bmp, false).also { silhouettes.put(hash(svg), it) }
    }

    /** The outline already made (memory, then disk): no network. */
    private fun outlineCached(app: Context, url: String): Outline? {
        val key = hash(url)
        outlines.get(key)?.let { return it }
        val plain = File(app.cacheDir, "ghost_outline_$key.png")
        val contour = File(app.cacheDir, "ghost_outline_${key}_f.png")
        val (file, flag) = when { plain.exists() -> plain to false; contour.exists() -> contour to true; else -> return null }
        return android.graphics.BitmapFactory.decodeFile(file.path)?.let { Outline(it, flag).also { o -> outlines.put(key, o) } }
    }

    // The one worker. A card that needs a ghost which is not cached yet joins this queue; the worker makes them one at a time,
    // the newest request first (what is on screen now), and waits while a video plays (the same rule as the logo lookups: the
    // stream keeps the network and the decoder). Waiting is bounded, so scrolling cannot pile up requests.
    private class GhostJob(val key: String, val svg: String?, val url: String) {
        val result = CompletableDeferred<Outline?>()
        @Volatile var started = false
    }

    private const val MAX_WAITING = 32
    private const val HEAD_START_MS = 1_000L   // the cards' own crests and league marks go first
    private const val GAP_MS = 60L
    private const val PLAYING_POLL_MS = 500L
    private const val COOLDOWN_MS = 10 * 60_000L

    private val lock = Any()
    private val byKey = HashMap<String, GhostJob>()
    private val stack = ArrayList<GhostJob>()   // the end is the newest
    private var running = false
    private val failedUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** True while a thing that just failed is not tried again (a missing white version falls back to the outline meanwhile). */
    private fun cooling(key: String): Boolean = (failedUntil[key] ?: 0L) > System.currentTimeMillis()

    private suspend fun submit(app: Context, svg: String?, url: String): Outline? {
        val key = if (svg != null) "s:$svg" else "o:$url"
        var start = false
        val job: GhostJob
        synchronized(lock) {
            val old = byKey[key]
            if (old != null) {
                // Asked for again (the card is back on screen): it moves to the front, unless it is already being made.
                if (!old.started && stack.remove(old)) stack.add(old)
                job = old
            } else {
                val j = GhostJob(key, svg, url)
                byKey[key] = j
                stack.add(j)
                if (stack.size > MAX_WAITING) {
                    val drop = stack.removeAt(0)
                    byKey.remove(drop.key)
                    drop.result.complete(null)
                }
                job = j
            }
            if (!running) { running = true; start = true }
        }
        if (start) scope.launch { work(app) }
        return job.result.await()
    }

    private suspend fun work(app: Context) {
        delay(HEAD_START_MS)
        while (true) {
            val job = synchronized(lock) {
                if (stack.isEmpty()) { running = false; null } else stack.removeAt(stack.size - 1).also { it.started = true }
            } ?: return
            while (PlaybackDecodeGate.playing) delay(PLAYING_POLL_MS)
            val made = runCatching { build(app, job) }.getOrNull()
            synchronized(lock) { byKey.remove(job.key) }
            job.result.complete(made)
            delay(GAP_MS)
        }
    }

    private suspend fun build(app: Context, job: GhostJob): Outline? {
        val svg = job.svg
        if (svg != null) {
            silhouetteBuild(app, svg)?.let { return it }
            failedUntil["s:$svg"] = System.currentTimeMillis() + COOLDOWN_MS
        }
        return outline(app, job.url).also { if (it == null) failedUntil["o:${job.url}"] = System.currentTimeMillis() + COOLDOWN_MS }
    }

    // ------------------------------------------------------------------ shadow

    /** The crest's alpha, blurred: an ALPHA_8 128 x 128 bitmap to be tinted and drawn under the crest. */
    suspend fun shadow(ctx: Context, url: String): Bitmap? {
        val key = hash(url)
        shadows.get(key)?.let { return it }
        return shadowWorkers.withPermit {
            shadows.get(key)?.let { return@withPermit it }
            withContext(Dispatchers.Default) {
                val f = File(ctx.cacheDir, "crest_shadow_$key.png")
                val disk = if (f.exists()) android.graphics.BitmapFactory.decodeFile(f.path) else null
                // A new shadow is only built when no video is playing; the caller asks again after.
                val bmp = (disk ?: if (PlaybackDecodeGate.playing) null else makeShadow(working(ctx, url), f))?.let { toAlpha8(it) }
                bmp?.also { shadows.put(key, it) }
            }
        }
    }

    /** The cached shadow for [url] if it is already built, without starting any work. */
    fun peekShadow(url: String): Bitmap? = shadows.get(hash(url))

    /**
     * The same blurred-alpha shadow, built from a bitmap already in hand (league marks): decoded
     * once, blurred once, cached by [key] in memory and on disk like crest shadows.
     */
    suspend fun shadowForBitmap(ctx: Context, key: String, src: Bitmap): Bitmap? {
        val k = hash(key)
        shadows.get(k)?.let { return it }
        return shadowWorkers.withPermit {
            shadows.get(k)?.let { return@withPermit it }
            withContext(Dispatchers.Default) {
                val f = File(ctx.cacheDir, "crest_shadow_$k.png")
                val disk = if (f.exists()) android.graphics.BitmapFactory.decodeFile(f.path) else null
                val work = fitIntoSquare(src)
                val bmp = (disk ?: if (PlaybackDecodeGate.playing) null else makeShadow(work, f))?.let { toAlpha8(it) }
                if (work !== src) work.recycle()
                bmp?.also { shadows.put(k, it) }
            }
        }
    }

    private fun toAlpha8(b: Bitmap): Bitmap {
        if (b.config == Bitmap.Config.ALPHA_8) return b
        val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ALPHA_8)
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        // ALPHA_8 keeps only alpha: copy it over by drawing the alpha into a canvas-free pass.
        val bytes = java.nio.ByteBuffer.allocate(px.size)
        for (c in px) bytes.put((c ushr 24).toByte())
        bytes.rewind()
        out.copyPixelsFromBuffer(bytes)
        return out
    }

    /**
     * Smooth progressive downscale (<=2x halving steps with bilinear filtering + anti-aliasing).
     * Prevents aliasing/shimmer from single-pass jumps down to small 24-48 px card logos on TV GPUs.
     */
    fun downscaleSmooth(src: Bitmap, targetMaxPx: Int): Bitmap {
        val maxSide = maxOf(src.width, src.height)
        if (maxSide <= targetMaxPx || targetMaxPx <= 0) return src
        var cur = src
        val paint = android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG
        )
        while (maxOf(cur.width, cur.height) / 2 >= targetMaxPx) {
            val nw = (cur.width / 2).coerceAtLeast(1)
            val nh = (cur.height / 2).coerceAtLeast(1)
            val next = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(next).drawBitmap(
                cur,
                android.graphics.Rect(0, 0, cur.width, cur.height),
                android.graphics.Rect(0, 0, nw, nh),
                paint,
            )
            if (cur !== src) cur.recycle()
            cur = next
        }
        val curMax = maxOf(cur.width, cur.height)
        if (curMax == targetMaxPx) return cur
        val scale = targetMaxPx.toFloat() / curMax
        val fw = (cur.width * scale).roundToInt().coerceAtLeast(1)
        val fh = (cur.height * scale).roundToInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(out).drawBitmap(
            cur,
            android.graphics.Rect(0, 0, cur.width, cur.height),
            android.graphics.Rect(0, 0, fw, fh),
            paint,
        )
        if (cur !== src) cur.recycle()
        return out
    }

    /** Fits [src] into an N x N square centred, preserving aspect, so shadows never stretch. */
    private fun fitIntoSquare(src: Bitmap): Bitmap {
        if (src.width == N && src.height == N) return src
        val scaled = downscaleSmooth(src, N)
        val out = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888)
        val paint = android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG
        )
        val dx = ((N - scaled.width) / 2).toFloat()
        val dy = ((N - scaled.height) / 2).toFloat()
        android.graphics.Canvas(out).drawBitmap(scaled, dx, dy, paint)
        if (scaled !== src) scaled.recycle()
        return out
    }

    private suspend fun makeShadow(src: Bitmap?, file: File): Bitmap? {
        val s = src ?: return null
        val px = IntArray(N * N)
        s.getPixels(px, 0, N, 0, 0, N, N)
        var a = FloatArray(N * N) { (px[it] ushr 24 and 0xFF) / 255f }
        // Three box blurs of radius 3 make a soft, round falloff that follows the crest's own shape.
        repeat(3) { a = boxBlur(a, 3) }
        val out = IntArray(N * N) { AColor.argb((a[it].coerceIn(0f, 1f) * 255).toInt(), 0, 0, 0) }
        val bmp = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888)
        bmp.setPixels(out, 0, N, 0, 0, N, N)
        runCatching { file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        return bmp
    }

    private fun boxBlur(src: FloatArray, r: Int): FloatArray {
        val tmp = FloatArray(N * N); val dst = FloatArray(N * N)
        val k = 2 * r + 1
        for (y in 0 until N) for (x in 0 until N) {
            var s = 0f
            for (dx in -r..r) s += src[y * N + (x + dx).coerceIn(0, N - 1)]
            tmp[y * N + x] = s / k
        }
        for (y in 0 until N) for (x in 0 until N) {
            var s = 0f
            for (dy in -r..r) s += tmp[(y + dy).coerceIn(0, N - 1) * N + x]
            dst[y * N + x] = s / k
        }
        return dst
    }
}

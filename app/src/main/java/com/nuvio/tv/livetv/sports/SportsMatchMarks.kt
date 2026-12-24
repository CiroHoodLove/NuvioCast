package com.nuvio.tv.livetv.sports

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Clean, typography-free league/competition marks for match cards and match detail headers.
 * Fetches the source logo once from public sports CDNs, applies crop + mode adaptation on a
 * 256px software Bitmap, and caches the resulting transparent PNG in filesDir/match_marks/.
 */
internal object SportsMatchMarks {

    enum class MarkMode {
        ALPHA_WHITE,
        WHITE_ONLY,
        DARK_TO_WHITE,
        COLOR_BLEND_WHITE,
        ORIG,
        ORIG_STRIP_WHITE,
        STRIP_THEN_WHITE,
        BLEND_INK_WHITE,
        COLOR_TEXT_WHITE,
    }

    data class MarkSpec(
        val url: String,
        val cropTop: Float = 0f,
        val cropBottom: Float = 1f,
        val mode: MarkMode,
        val scale: Float = 1f,
        val blendFloor: Float = 75f,
        val blendGain: Float = 180f,
    )

    fun scale(leagueId: String): Float = SPECS[leagueId]?.scale ?: 1f

    val SPECS: Map<String, MarkSpec> = mapOf(
        // Premier League: ESPN full lion, white, wordmark cropped (user-approved 2026-12-16; match cards only, same slot size).
        "soccer/eng.1" to MarkSpec("https://a.espncdn.com/i/leaguelogos/soccer/500/23.png", 0.0f, 0.62f, MarkMode.ALPHA_WHITE),
        "soccer/esp.1" to MarkSpec("https://assets.footylogos.com/logos/laliga-spain/laliga-spain-logo-footylogos.svg", 0.0f, 0.67f, MarkMode.ALPHA_WHITE),
        "soccer/fra.1" to MarkSpec("https://assets.footylogos.com/logos/ligue-1-france/ligue-1-france-logo-footylogos.svg", 0.0f, 0.67f, MarkMode.ALPHA_WHITE),
        "soccer/ita.1" to MarkSpec("https://assets.footylogos.com/logos/serie-a-italy/serie-a-italy-logo-footylogos.svg", 0.0f, 0.72f, MarkMode.COLOR_BLEND_WHITE, scale = 0.8f, blendFloor = 95f, blendGain = 160f),
        "soccer/ger.1" to MarkSpec("https://assets.footylogos.com/logos/bundesliga-germany/bundesliga-germany-logo-footylogos.svg", 0.0f, 0.8f, MarkMode.WHITE_ONLY),
        "soccer/uefa.champions" to MarkSpec("https://a.espncdn.com/i/leaguelogos/soccer/500-dark/2.png", 0.0f, 0.72f, MarkMode.ALPHA_WHITE),
        "soccer/uefa.europa" to MarkSpec("https://a.espncdn.com/i/leaguelogos/soccer/500-dark/2310.png", 0.0f, 0.53f, MarkMode.ALPHA_WHITE),
        "soccer/uefa.europa.conf" to MarkSpec("https://assets.football-logos.cc/logos/tournaments/700x700/uefa-conference-league.4a977457.png", 0.0f, 0.51f, MarkMode.ALPHA_WHITE),
        "soccer/esp.copa_del_rey" to MarkSpec("https://a.espncdn.com/i/leaguelogos/soccer/500/80.png", 0.0f, 1.0f, MarkMode.ALPHA_WHITE),
        // Algerian Ligue 1: the pinned-league logo (footylogos), painted white (user-approved 2026-12-17).
        "soccer/alg.1" to MarkSpec("https://assets.footylogos.com/logos/algerian-ligue-1/algerian-ligue-1-logo-footylogos.svg", 0.0f, 1.0f, MarkMode.ALPHA_WHITE),
        // Qualifier marks (user-picked treatments, 2026-12-17).
        "soccer/fifa.worldq.uefa" to MarkSpec("https://a.espncdn.com/i/leaguelogos/soccer/500/67.png", 0.0f, 1.0f, MarkMode.COLOR_TEXT_WHITE),
        "soccer/uefa.euroq" to MarkSpec("https://a.espncdn.com/i/leaguelogos/soccer/500/56.png", 0.0f, 1.0f, MarkMode.COLOR_TEXT_WHITE),
        "soccer/fifa.worldq.concacaf" to MarkSpec("https://a.espncdn.com/i/leaguelogos/soccer/500/64.png", 0.0f, 0.70f, MarkMode.BLEND_INK_WHITE),
        "soccer/fifa.worldq.conmebol" to MarkSpec("https://a.espncdn.com/i/leaguelogos/soccer/500/65.png", 0.0f, 1.0f, MarkMode.STRIP_THEN_WHITE),
        "soccer/fifa.worldq.afc" to MarkSpec("https://a.espncdn.com/i/leaguelogos/soccer/500/62.png", 0.0f, 1.0f, MarkMode.ALPHA_WHITE),
        "soccer/fifa.worldq.caf" to MarkSpec("https://a.espncdn.com/i/leaguelogos/soccer/500/63.png", 0.0f, 1.0f, MarkMode.BLEND_INK_WHITE),
        "soccer/fifa.worldq.ofc" to MarkSpec("https://a.espncdn.com/i/leaguelogos/soccer/500/66.png", 0.0f, 1.0f, MarkMode.ALPHA_WHITE),
        // ESPN carries no league logo for AFCON Qualifying; reuse the AFCON mark (same family).
        "soccer/caf.nations_qual" to MarkSpec("https://a.espncdn.com/i/leaguelogos/soccer/500/76.png", 0.0f, 1.0f, MarkMode.ALPHA_WHITE),
        "soccer/usa.1" to MarkSpec("https://a.espncdn.com/i/leaguelogos/soccer/500-dark/19.png", 0.0f, 1.0f, MarkMode.ORIG),
        "soccer/fifa.world" to MarkSpec("https://assets.footylogos.com/logos/fifa-club-world-cup-logo-footylogos.svg", 0.0f, 1.0f, MarkMode.ORIG),
        "soccer/uefa.euro" to MarkSpec("https://a.espncdn.com/i/leaguelogos/soccer/500-dark/74.png", 0.0f, 1.0f, MarkMode.ORIG),
        "soccer/eng.fa" to MarkSpec("https://a.espncdn.com/i/leaguelogos/soccer/500-dark/40.png", 0.0f, 1.0f, MarkMode.ORIG),
        "basketball/nba" to MarkSpec("https://a.espncdn.com/combiner/i?img=/i/teamlogos/leagues/500-dark/nba.png&w=500&h=500&transparent=true", 0.0f, 1.0f, MarkMode.ORIG),
        "basketball/wnba" to MarkSpec("https://a.espncdn.com/i/teamlogos/leagues/500-dark/wnba.png", 0.0f, 1.0f, MarkMode.ALPHA_WHITE),
        "football/nfl" to MarkSpec("https://a.espncdn.com/i/teamlogos/leagues/500-dark/nfl.png", 0.0f, 1.0f, MarkMode.ORIG),
        "football/college-football" to MarkSpec("https://a.espncdn.com/redesign/assets/img/icons/NCAASports_Football.png", 0.0f, 1.0f, MarkMode.ORIG),
        "hockey/nhl" to MarkSpec("https://a.espncdn.com/i/teamlogos/leagues/500-dark/nhl.png", 0.0f, 1.0f, MarkMode.ORIG),
        "baseball/mlb" to MarkSpec("https://a.espncdn.com/combiner/i?img=/i/teamlogos/leagues/500-dark/mlb.png&w=500&h=500&transparent=true", 0.0f, 1.0f, MarkMode.ORIG),
        "mma/ufc" to MarkSpec("https://a.espncdn.com/i/teamlogos/leagues/500/ufc.png", 0.0f, 1.0f, MarkMode.ALPHA_WHITE),
        "mma/pfl" to MarkSpec("https://a.espncdn.com/i/teamlogos/leagues/500/pfl.png", 0.0f, 1.0f, MarkMode.ALPHA_WHITE),
        "guide/wwe" to MarkSpec("https://thumb.wikimedia.org/wikipedia/commons/thumb/0/03/WWE_Logo.svg/500px-WWE_Logo.svg.png?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail", 0.0f, 1.0f, MarkMode.ALPHA_WHITE),
        "guide/aew" to MarkSpec("https://thumb.wikimedia.org/wikipedia/commons/thumb/2/29/All_Elite_Wrestling_logo_2022.svg/500px-All_Elite_Wrestling_logo_2022.svg.png?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail", 0.0f, 1.0f, MarkMode.WHITE_ONLY),
        "racing/f1" to MarkSpec("https://a.espncdn.com/combiner/i?img=/i/teamlogos/leagues/500/f1.png", 0.0f, 1.0f, MarkMode.ALPHA_WHITE),
        "racing/nascar-premier" to MarkSpec("https://a.espncdn.com/combiner/i?img=/redesign/assets/img/icons/ESPN-icon-NASCAR.png", 0.0f, 1.0f, MarkMode.ORIG),
        "racing/irl" to MarkSpec("https://a.espncdn.com/combiner/i?img=/i/espn/teamlogos/500/indycar_series.png", 0.0f, 1.0f, MarkMode.ORIG),
        "guide/motogp" to MarkSpec("https://thumb.wikimedia.org/wikipedia/commons/thumb/a/af/MotoGP_logo_%282007-2024%29.svg/500px-MotoGP_logo_%282007-2024%29.svg.png?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail", 0.0f, 1.0f, MarkMode.DARK_TO_WHITE),
        "tennis/atp" to MarkSpec("https://r2.thesportsdb.com/images/media/league/badge/q7aej51769857150.png", 0.0f, 1.0f, MarkMode.ALPHA_WHITE),
        "tennis/wta" to MarkSpec("https://r2.thesportsdb.com/images/media/league/logo/zo0s0r1783855031.png", 0.0f, 1.0f, MarkMode.ALPHA_WHITE),
        "golf/pga" to MarkSpec("https://a.espncdn.com/combiner/i?img=/i/teamlogos/leagues/500-dark/pgatour.png", 0.0f, 1.0f, MarkMode.ORIG),
        "golf/liv" to MarkSpec("https://a.espncdn.com/combiner/i?img=/i/teamlogos/leagues/500-dark/livgolf.png", 0.0f, 1.0f, MarkMode.ALPHA_WHITE),
        "rugby/180659" to MarkSpec("https://a.espncdn.com/guid/3c68c9b2-7e7c-3a78-9f96-cb954d22809d/logos/default-dark.png", 0.0f, 1.0f, MarkMode.ORIG),
        "rugby/164205" to MarkSpec("https://thumb.wikimedia.org/wikipedia/commons/thumb/b/b3/Rugby_World_Cup_Logo.png/500px-Rugby_World_Cup_Logo.png?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail", 0.0f, 1.0f, MarkMode.ORIG_STRIP_WHITE),
        "rugby-league/3" to MarkSpec("https://a.espncdn.com/i/teamlogos/leagues/500/nrl.png", 0.0f, 1.0f, MarkMode.ORIG),
        "cricket/8048" to MarkSpec("https://a.espncdn.com/i/leaguelogos/cricket/500/8048.png", 0.0f, 1.0f, MarkMode.ORIG),
        "cricket/8044" to MarkSpec("https://a.espncdn.com/i/leaguelogos/cricket/500/8044.png", 0.0f, 1.0f, MarkMode.ORIG),
        "australian-football/afl" to MarkSpec("https://a.espncdn.com/i/teamlogos/leagues/500/afl.png", 0.0f, 1.0f, MarkMode.ORIG),
        "lacrosse/pll" to MarkSpec("https://a.espncdn.com/combiner/i?img=/i/teamlogos/leagues/500-dark/pll.png", 0.0f, 1.0f, MarkMode.ALPHA_WHITE),
        "guide/darts" to MarkSpec("https://thumb.wikimedia.org/wikipedia/commons/thumb/7/76/Professional_Darts_Corporation_logo.png/500px-Professional_Darts_Corporation_logo.png?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail", 0.0f, 1.0f, MarkMode.ORIG_STRIP_WHITE),
    )

    private val memoryFiles = ConcurrentHashMap<String, File>()
    private val inFlight = ConcurrentHashMap<String, Mutex>()
    private val gate = Semaphore(4)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var preloaded = false

    fun hasSpec(leagueId: String): Boolean = leagueId in SPECS

    fun peekFile(context: Context, leagueId: String): File? {
        // Checked on disk when first found; not again on every composition.
        memoryFiles[leagueId]?.let { return it }
        val f = fileFor(context, leagueId)
        return if (f.exists() && f.length() > 0L) f.also { memoryFiles[leagueId] = it } else null
    }

    /** The cached file turned out to be gone (the system cleared the cache): look again next time. */
    fun forget(leagueId: String) {
        memoryFiles.remove(leagueId)
    }

    fun preload(context: Context, priorityIds: Collection<String>) {
        // Not while a video plays; the next call does it.
        if (preloaded || com.nuvio.tv.core.image.PlaybackDecodeGate.playing) return
        preloaded = true
        val appCtx = context.applicationContext
        scope.launch {
            val priority = priorityIds.filter { it in SPECS }
            val rest = SPECS.keys.filter { it !in priority }
            for (id in priority) {
                launch { getOrBuild(appCtx, id) }
            }
            for (chunk in rest.chunked(4)) {
                chunk.map { id -> launch { getOrBuild(appCtx, id) } }.forEach { it.join() }
                delay(100L)
            }
        }
    }

    suspend fun getOrBuild(context: Context, leagueId: String): File? {
        val spec = SPECS[leagueId] ?: return null
        peekFile(context, leagueId)?.let { return it }
        val lock = inFlight.getOrPut(leagueId) { Mutex() }
        return lock.withLock {
            peekFile(context, leagueId)?.let { return@withLock it }
            withContext(Dispatchers.IO) {
                gate.withPermit {
                    runCatching {
                        val loader = SingletonImageLoader.get(context.applicationContext)
                        val req = ImageRequest.Builder(context.applicationContext)
                            .data(spec.url)
                            .size(512, 512)
                            .allowHardware(false)
                            .build()
                        val res = loader.execute(req) as? SuccessResult ?: return@runCatching null
                        val raw = res.image.toBitmap().copy(Bitmap.Config.ARGB_8888, false)
                        val processed = adaptBitmap(raw, spec) ?: return@runCatching null
                        val out = fileFor(context.applicationContext, leagueId)
                        out.parentFile?.mkdirs()
                        val tmp = File(out.parentFile, out.name + ".tmp")
                        FileOutputStream(tmp).use { fos ->
                            processed.compress(Bitmap.CompressFormat.PNG, 100, fos)
                        }
                        if (tmp.renameTo(out)) {
                            memoryFiles[leagueId] = out
                            out
                        } else {
                            tmp.delete()
                            null
                        }
                    }.getOrNull()
                }
            }
        }
    }

    private val UNSAFE_IN_FILE_NAME = Regex("[^a-z0-9]+")

    private fun fileFor(context: Context, leagueId: String): File {
        val safe = leagueId.lowercase().replace(UNSAFE_IN_FILE_NAME, "_").trim('_')
        // Recipe in the filename: a spec change (url/crop/mode/scale/blend) must rebuild the
        // cached mark instead of serving the old artwork forever.
        val spec = SPECS[leagueId]
        val recipe = if (spec == null) "none" else listOf(
            spec.url, spec.cropTop, spec.cropBottom, spec.mode, spec.scale, spec.blendFloor, spec.blendGain,
        ).joinToString("|").hashCode().let { Integer.toHexString(it) }
        return File(File(context.filesDir, "match_marks"), "mark_${safe}_$recipe.png")
    }

    private fun adaptBitmap(src: Bitmap, spec: MarkSpec): Bitmap? {
        var bmp = trimTransparent(src) ?: return null
        if (spec.mode != MarkMode.BLEND_INK_WHITE && (spec.cropTop > 0f || spec.cropBottom < 1f)) {
            val y0 = (bmp.height * spec.cropTop).roundToInt().coerceIn(0, bmp.height - 1)
            val y1 = (bmp.height * spec.cropBottom).roundToInt().coerceIn(y0 + 1, bmp.height)
            bmp = Bitmap.createBitmap(bmp, 0, y0, bmp.width, y1 - y0)
            bmp = trimTransparent(bmp) ?: return null
        }

        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)

        when (spec.mode) {
            MarkMode.ORIG -> Unit
            MarkMode.ALPHA_WHITE -> {
                for (i in px.indices) {
                    val a = Color.alpha(px[i])
                    px[i] = if (a == 0) 0 else Color.argb(a, 255, 255, 255)
                }
            }
            MarkMode.WHITE_ONLY -> {
                for (i in px.indices) {
                    val c = px[i]
                    val a = Color.alpha(c)
                    if (a == 0) { px[i] = 0; continue }
                    val minRgb = min(Color.red(c), min(Color.green(c), Color.blue(c)))
                    val mask = ((minRgb - 150f) / 95f).coerceIn(0f, 1f)
                    val na = (a * mask).roundToInt().coerceIn(0, 255)
                    px[i] = if (na == 0) 0 else Color.argb(na, 255, 255, 255)
                }
            }
            MarkMode.DARK_TO_WHITE -> {
                for (i in px.indices) {
                    val c = px[i]
                    val a = Color.alpha(c)
                    if (a == 0) { px[i] = 0; continue }
                    val luma = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
                    val mask = ((180f - luma) / 140f).coerceIn(0f, 1f)
                    val na = (a * mask).roundToInt().coerceIn(0, 255)
                    px[i] = if (na == 0) 0 else Color.argb(na, 255, 255, 255)
                }
            }
            MarkMode.ORIG_STRIP_WHITE -> {
                for (i in px.indices) {
                    val c = px[i]
                    val a = Color.alpha(c)
                    if (a == 0) { px[i] = 0; continue }
                    val minRgb = min(Color.red(c), min(Color.green(c), Color.blue(c)))
                    val bg = ((245f - minRgb) / 55f).coerceIn(0f, 1f)
                    val na = (a * bg).roundToInt().coerceIn(0, 255)
                    px[i] = if (na == 0) 0 else Color.argb(na, Color.red(c), Color.green(c), Color.blue(c))
                }
            }
            MarkMode.COLOR_BLEND_WHITE -> {
                val cleanA = IntArray(px.size)
                val lumaArr = FloatArray(px.size)
                val samples = ArrayList<Float>(px.size / 2)
                for (i in px.indices) {
                    val c = px[i]
                    val a = Color.alpha(c)
                    val minRgb = min(Color.red(c), min(Color.green(c), Color.blue(c)))
                    val bg = ((245f - minRgb) / 55f).coerceIn(0f, 1f)
                    val na = (a * bg).roundToInt().coerceIn(0, 255)
                    cleanA[i] = na
                    val l = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
                    lumaArr[i] = l
                    if (na > 128) samples.add(l)
                }
                var lo = 0f
                var hi = 255f
                if (samples.isNotEmpty()) {
                    samples.sort()
                    lo = samples[((samples.size - 1) * 0.02f).roundToInt()]
                    hi = samples[((samples.size - 1) * 0.95f).roundToInt()]
                }
                val span = max(1f, hi - lo)
                for (i in px.indices) {
                    val na = cleanA[i]
                    if (na == 0) { px[i] = 0; continue }
                    val norm = ((lumaArr[i] - lo) / span).coerceIn(0f, 1f)
                    val g = (spec.blendFloor + norm * spec.blendGain).roundToInt().coerceIn(0, 255)
                    px[i] = Color.argb(na, g, g, g)
                }
            }
            MarkMode.STRIP_THEN_WHITE -> {
                // Remove white parts first, then turn what remains white.
                for (i in px.indices) {
                    val c = px[i]
                    val a = Color.alpha(c)
                    if (a == 0) { px[i] = 0; continue }
                    val minRgb = min(Color.red(c), min(Color.green(c), Color.blue(c)))
                    val bg = ((245f - minRgb) / 55f).coerceIn(0f, 1f)
                    val na = (a * bg).roundToInt().coerceIn(0, 255)
                    px[i] = if (na == 0) 0 else Color.argb(na, 255, 255, 255)
                }
            }
            MarkMode.BLEND_INK_WHITE -> {
                // White blend (alpha from luminance), with dark lettering brought to white:
                // neutral dark ink everywhere, plus dark-blue letters in the lower band
                // (cropBottom carries the band start for this mode).
                val bandY = (h * spec.cropBottom).toInt()
                val lumaArr = FloatArray(px.size)
                val samples = ArrayList<Float>(px.size / 2)
                for (i in px.indices) {
                    val c = px[i]
                    val l = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
                    lumaArr[i] = l
                    if (Color.alpha(c) > 128) samples.add(l)
                }
                var lo = 0f
                var hi = 255f
                if (samples.isNotEmpty()) {
                    samples.sort()
                    lo = samples[((samples.size - 1) * 0.02f).roundToInt()]
                    hi = samples[((samples.size - 1) * 0.95f).roundToInt()]
                }
                val span = max(1f, hi - lo)
                fun ss(e0: Float, e1: Float, x: Float): Float {
                    val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
                    return t * t * (3f - 2f * t)
                }
                val letter = BooleanArray(px.size)
                for (i in px.indices) {
                    val c = px[i]
                    val a = Color.alpha(c)
                    if (a <= 128) continue
                    val y = i / w
                    if (y >= bandY && Color.blue(c) >= Color.red(c) - 10 && lumaArr[i] < 140f) letter[i] = true
                }
                val letterDil = letter.copyOf()
                for (y in 0 until h) for (x in 0 until w) {
                    if (!letter[y * w + x]) continue
                    for (dy in -1..1) for (dx in -1..1) {
                        val nx = x + dx; val ny = y + dy
                        if (nx in 0 until w && ny in 0 until h) letterDil[ny * w + nx] = true
                    }
                }
                for (i in px.indices) {
                    val c = px[i]
                    val a = Color.alpha(c)
                    if (a == 0) { px[i] = 0; continue }
                    val minRgb = min(Color.red(c), min(Color.green(c), Color.blue(c)))
                    val bg = ((245f - minRgb) / 55f).coerceIn(0f, 1f)
                    val na = a * bg
                    val l = lumaArr[i]
                    val t = ((l - lo) / span).coerceIn(0f, 1f)
                    val blend = na * (((l - 95f) / 160f + t * 0.35f).coerceIn(0f, 1f))
                    val chroma = (max(Color.red(c), max(Color.green(c), Color.blue(c))) - minRgb).toFloat()
                    val ink = (1f - ss(64f, 115f, l)) * (1f - ss(30f, 64f, chroma))
                    var outA = max(blend, a * 0.95f * ink)
                    if (letterDil[i]) outA = max(outA, a.toFloat())
                    val naOut = outA.roundToInt().coerceIn(0, 255)
                    px[i] = if (naOut == 0) 0 else Color.argb(naOut, 255, 255, 255)
                }
            }
            MarkMode.COLOR_TEXT_WHITE -> {
                // Keep the logo coloured; only the lettering (small dark components in the
                // lower half, incl. TM) turns white.
                val lumaArr = FloatArray(px.size)
                val mask = BooleanArray(px.size)
                for (i in px.indices) {
                    val c = px[i]
                    val l = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
                    lumaArr[i] = l
                    mask[i] = l < 190f && Color.alpha(c) > 100 && (i / w) >= h / 2
                }
                val keep = BooleanArray(px.size)
                val seen = BooleanArray(px.size)
                val stack = ArrayDeque<Int>()
                for (start in px.indices) {
                    if (!mask[start] || seen[start]) continue
                    var minX = w; var maxX = 0; var minY = h; var maxY = 0
                    val comp = ArrayList<Int>()
                    stack.add(start); seen[start] = true
                    while (stack.isNotEmpty()) {
                        val cur = stack.removeLast()
                        comp.add(cur)
                        val cx = cur % w; val cy = cur / w
                        if (cx < minX) minX = cx; if (cx > maxX) maxX = cx
                        if (cy < minY) minY = cy; if (cy > maxY) maxY = cy
                        val nb = intArrayOf(cur - 1, cur + 1, cur - w, cur + w)
                        for (n in nb) {
                            if (n < 0 || n >= px.size) continue
                            if ((n % w == 0 && cx == w - 1) || (n % w == w - 1 && cx == 0)) continue
                            if (mask[n] && !seen[n]) { seen[n] = true; stack.add(n) }
                        }
                    }
                    if (maxY - minY + 1 < h * 0.22f && maxX - minX + 1 < w * 0.12f) {
                        for (idx in comp) keep[idx] = true
                    }
                }
                val keepDil = keep.copyOf()
                for (y in 0 until h) for (x in 0 until w) {
                    if (!keep[y * w + x]) continue
                    for (dy in -1..1) for (dx in -1..1) {
                        val nx = x + dx; val ny = y + dy
                        if (nx in 0 until w && ny in 0 until h) keepDil[ny * w + nx] = true
                    }
                }
                for (i in px.indices) {
                    if (keepDil[i] && Color.alpha(px[i]) > 0) px[i] = Color.argb(255, 255, 255, 255)
                }
            }
        }

        var out = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        out = trimTransparent(out) ?: return null
        val maxSide = max(out.width, out.height)
        if (maxSide > 256) {
            val s = 256f / maxSide
            out = Bitmap.createScaledBitmap(
                out,
                max(1, (out.width * s).roundToInt()),
                max(1, (out.height * s).roundToInt()),
                true,
            )
        }
        out.setHasMipMap(true)
        return out
    }

    private fun trimTransparent(src: Bitmap): Bitmap? {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (Color.alpha(px[row + x]) > 10) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null
        if (minX == 0 && minY == 0 && maxX == w - 1 && maxY == h - 1) return src
        return Bitmap.createBitmap(src, minX, minY, maxX - minX + 1, maxY - minY + 1)
    }
}

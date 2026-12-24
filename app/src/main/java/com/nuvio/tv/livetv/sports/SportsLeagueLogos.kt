package com.nuvio.tv.livetv.sports

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * League logos checked by hand (each image was opened and looked at), used instead of what the feeds carry, because
 * the feeds are wrong for them: ESPN has only a generic ball for most rugby leagues and TheSportsDB's Ligue 1
 * badge is a solid blue block. These leagues are shown with their own artwork and colours, never tinted white.
 *
 * Nothing here is bundled: every address is the logo's own host. Licences differ per file (see the v8.4 notes):
 * TheSportsDB's free key and the two fair-use Wikipedia files are for personal and test builds, not a store release.
 */
internal object SportsLeagueLogos {
    private const val WIKI = "https://commons.wikimedia.org/wiki/Special:FilePath/"

    /** One league's look from assets/league-logos-final.json: the logo address, white or original, and the disc colours. */
    class Cfg(
        val url: String, val makeWhite: Boolean, val isWhiteDisc: Boolean, val bg: Int, val bg2: Int,
        /** Match-card artwork when it differs from the disc's: its own address, white or not, the wordmark cut, and the crest's height in its square. */
        val cardUrl: String = "", val cardMakeWhite: Boolean = false, val cardCropBottom: Double = 0.0, val cardContentHeight: Double = 0.0,
    )

    // Compose state: anything that drew before the file was read is drawn again once it is.
    private var config: Map<String, Cfg> by androidx.compose.runtime.mutableStateOf(emptyMap())
    @Volatile private var installed = false
    private val installStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    /** [install] on a background thread, for callers on the main thread. */
    fun installAsync(ctx: android.content.Context) {
        if (installed || !installStarted.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        Thread({ install(app) }, "league-logos").start()
    }

    /** Reads the bundled league configuration once (the owner-curated file is the primary source for every league). */
    fun install(ctx: android.content.Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            val text = runCatching { java.io.File(ctx.filesDir, "league-logos-final.json").takeIf { it.exists() }?.readText() }.getOrNull()
                ?: runCatching { ctx.assets.open("league-logos-final.json").bufferedReader().use { it.readText() } }.getOrNull()
            val out = HashMap<String, Cfg>()
            runCatching {
                val root = org.json.JSONObject(text ?: "{}")
                for (k in root.keys()) {
                    val o = root.optJSONObject(k) ?: continue
                    fun col(n: String, d: Int) = runCatching { android.graphics.Color.parseColor(o.optString(n)) }.getOrDefault(d)
                    out[k] = Cfg(
                        o.optString("url"), o.optBoolean("makeWhite"), o.optBoolean("isWhiteDisc"),
                        col("bgHex", 0xFF2D2D2D.toInt()), col("bgHex2", 0xFF1E1E1E.toInt()),
                        o.optString("cardUrl"), o.optBoolean("cardMakeWhite"), o.optDouble("cardCropBottom", 0.0), o.optDouble("cardContentHeight", 0.0),
                    )
                }
            }
            config = out
            installed = true
        }
    }

    /**
     * Resolves a qualifying or sub-variant league id to its parent competition id:
     * - Strips `_qual` / `.qual` suffixes (e.g. `soccer/caf.nations_qual` -> `soccer/caf.nations`).
     * - Maps `worldq` / `wworldq` variants to `fifa.world` / `fifa.wworld`.
     * Returns null when [leagueId] has no parent mapping.
     */
    private fun parentLeagueId(leagueId: String): String? {
        if (leagueId.endsWith("_qual")) return leagueId.removeSuffix("_qual")
        if (leagueId.endsWith(".qual")) return leagueId.removeSuffix(".qual")
        if (leagueId.startsWith("soccer/fifa.wworldq.")) return "soccer/fifa.wworld"
        if (leagueId.startsWith("soccer/fifa.worldq.")) return "soccer/fifa.world"
        return null
    }

    private fun darkenColor(color: Int, factor: Float = 0.62f): Int {
        val r = ((color ushr 16 and 0xFF) * factor).toInt().coerceIn(0, 255)
        val g = ((color ushr 8 and 0xFF) * factor).toInt().coerceIn(0, 255)
        val b = ((color and 0xFF) * factor).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Fallback logo + colour-matched disc gradient from 365Scores when not in bundled config or FALLBACK. */
    private fun threeSixFiveCfg(leagueId: String): Cfg? {
        val url = com.nuvio.tv.livetv.sports.load.SportsThreeSixFiveSource.competitionLogoUrl(leagueId) ?: return null
        val raw = SportsCatalog.league(leagueId)?.color ?: 0xFF2D2D2D
        val bg = (raw or 0xFF000000).toInt()
        return Cfg(url = url, makeWhite = false, isWhiteDisc = false, bg = bg, bg2 = darkenColor(bg))
    }

    private fun resolvedCfg(leagueId: String): Cfg? {
        val own = config[leagueId]
        if (own != null && own.url.isNotBlank()) return own
        val parent = parentLeagueId(leagueId)?.let { config[it] }
        if (parent != null && parent.url.isNotBlank()) return parent
        return own ?: threeSixFiveCfg(leagueId)
    }

    fun cfg(leagueId: String): Cfg? = resolvedCfg(leagueId)

    /** Used when a league is not in the bundled file: the hand-checked addresses of the earlier versions. */
    private val FALLBACK: Map<String, String> = mapOf(
        "soccer/fra.1" to "https://r2.thesportsdb.com/images/media/league/logo/pp71fp1719637991.png",
        "soccer/ger.1" to "https://r2.thesportsdb.com/images/media/league/badge/teqh1b1679952008.png",
        "tennis/atp" to "https://r2.thesportsdb.com/images/media/league/badge/q7aej51769857150.png",
        "tennis/wta" to "https://r2.thesportsdb.com/images/media/league/logo/zo0s0r1783855031.png",
        "rugby/180659" to "https://a.espncdn.com/guid/3c68c9b2-7e7c-3a78-9f96-cb954d22809d/logos/default-dark.png",
        "rugby/17567" to WIKI + "2026%20Nations%20Championship%20Text%20Logo.svg?width=500",
        "rugby/270559" to WIKI + "Top%2014%20Logo.svg?width=500",
        "rugby/244293" to "https://upload.wikimedia.org/wikipedia/commons/2/21/The-Rugby-Championship-logo.jpg",
        "rugby/270555" to WIKI + "CurrieCuplogo.png?width=500",
        "rugby/242041" to "https://upload.wikimedia.org/wikipedia/en/2/25/Super_Rugby_Pacific_logo.png",
        "rugby/270557" to WIKI + "United%20Rugby%20Championship%20logo.png?width=500",
        "rugby/271937" to WIKI + "InvestecChampionsCupLogo.svg?width=500",
        "rugby/289262" to WIKI + "Major%20League%20Rugby%20wordmark.svg?width=900",
    )

    /** The league's own logo address: the bundled file first (when it has one), else the hand-checked table. Null: ask the resolver chain. */
    fun urlFor(leagueId: String): String? =
        config[leagueId]?.url?.takeIf { it.isNotBlank() }
            ?: FALLBACK[leagueId]
            ?: parentLeagueId(leagueId)?.let { p ->
                config[p]?.url?.takeIf { it.isNotBlank() } ?: FALLBACK[p]
            }
            ?: com.nuvio.tv.livetv.sports.load.SportsThreeSixFiveSource.competitionLogoUrl(leagueId)

    /** The league is described by the bundled file (or the table), so its logo is drawn as configured, never cut out or tinted by guesswork. */
    fun showsOriginal(leagueId: String): Boolean {
        if (config[leagueId]?.url?.isNotBlank() == true || leagueId in FALLBACK) return true
        val parent = parentLeagueId(leagueId)
        if (parent != null && (config[parent]?.url?.isNotBlank() == true || parent in FALLBACK)) return true
        return com.nuvio.tv.livetv.sports.load.SportsThreeSixFiveSource.competitionLogoUrl(leagueId) != null
    }

    /** White artwork (a silhouette made white on its coloured disc) when the file says so. */
    fun makeWhite(leagueId: String): Boolean = resolvedCfg(leagueId)?.makeWhite ?: false

    /** The match-card artwork's own address when the file gives one (the disc keeps [urlFor]). */
    fun cardUrl(leagueId: String): String? = resolvedCfg(leagueId)?.cardUrl?.takeIf { it.isNotBlank() }
    fun cardMakeWhite(leagueId: String): Boolean = resolvedCfg(leagueId)?.cardMakeWhite ?: false
    fun cardCropBottom(leagueId: String): Double = resolvedCfg(leagueId)?.cardCropBottom ?: 0.0
    fun cardContentHeight(leagueId: String): Double = resolvedCfg(leagueId)?.cardContentHeight ?: 0.0


    /**
     * What the feed sends for a league is not always a logo: ESPN's default team logo, and the generic ball it gives most
     * rugby leagues. Those are not shown; the league's short name stands in.
     */
    fun feedLogoIsGeneric(leagueId: String, url: String? = null): Boolean =
        (leagueId.startsWith("rugby/") && showsOriginal(leagueId).not()) || (url?.contains("default-team-logo", ignoreCase = true) == true)
}

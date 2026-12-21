package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.sports.load.SportsTsdbRuntime
import com.nuvio.tv.livetv.sports.load.TsdbApiResult
import com.nuvio.tv.livetv.sports.load.TsdbRoundTableBuilder
import com.nuvio.tv.livetv.sports.load.TsdbTiebreakMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * TheSportsDB fallback for leagues ESPN does not cover or leaves empty (such as Algerian Ligue 1, id 4753):
 * standings (`lookuptable.php`), fixtures & results (`eventsnextleague.php` / `eventspastleague.php` /
 * `eventsseason.php`), and league badge (`lookupleague.php`).
 */
internal object SportsTsdbTable {
    private val ids = HashMap<String, String?>()

    private const val EVENTS_TTL_MS = 10L * 60_000L
    private const val TABLE_TTL_MS = 30L * 60_000L

    /** A computed table that stopped early (a round could not be fetched) is retried after this, not the full TTL. */
    internal const val INCOMPLETE_TABLE_TTL_MS = 2L * 60_000L

    /** A computed table and whether every round was fetched. Rows empty + incomplete = no usable partial. */
    private class ComputedResult(val rows: JSONArray, val complete: Boolean)

    private fun tiebreakMode(tsdbId: String, league: League): TsdbTiebreakMode =
        TsdbRoundTableBuilder.tiebreakMode(tsdbId, league.id)

    /** Whether [json] (a [fetch] answer) is a computed table that stopped early. */
    internal fun isIncompleteJson(json: String): Boolean =
        runCatching { JSONObject(json).optBoolean("incomplete", false) }.getOrDefault(false)

    private val eventCache = HashMap<String, Pair<Long, List<SportsEvent>>>()
    private val eventLock = Mutex()

    private val tableCache = HashMap<String, Pair<Long, String>>()
    private val tableLock = Mutex()

    private val teamCache = HashMap<String, List<TeamInfo>>()
    private val teamLock = Mutex()

    private fun getWithStatus(url: String): Pair<Int, String?> {
        val marker = "/api/v1/json/"
        val idx = url.indexOf(marker)
        if (idx < 0) return -1 to null
        val rest = url.substring(idx + marker.length)
        val slash = rest.indexOf('/')
        if (slash <= 0) return -1 to null
        val key = rest.substring(0, slash)
        val path = rest.substring(slash + 1)
        return when (val res = SportsTsdbRuntime.client.getPathBlocking(path, key)) {
            is TsdbApiResult.Success -> res.code to res.body
            is TsdbApiResult.RateLimited -> res.code to null
            is TsdbApiResult.TransientFailure -> res.code to null
            is TsdbApiResult.PermanentFailure -> res.code to null
        }
    }

    private fun get(url: String): String? = getWithStatus(url).second

    /** TheSportsDB serves its badge files from the r2 CDN host; the www host in API answers 404s. */
    private fun tsdbImage(url: String): String =
        url.replace(Regex("^https?://www\\.thesportsdb\\.com/images/", RegexOption.IGNORE_CASE), "https://r2.thesportsdb.com/images/")

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), " ").trim()

    /** TheSportsDB's id for [league]: explicit `league.tsdbId` first, otherwise searched by name. */
    private fun leagueId(league: League): String? {
        league.tsdbId?.takeIf { it.isNotBlank() }?.let { return it }
        synchronized(ids) { if (ids.containsKey(league.id)) return ids[league.id] }
        val key = SportsPosters.apiKeyForLogos()
        val sport = when (league.id.substringBefore('/')) {
            "soccer" -> "Soccer"; "basketball" -> "Basketball"; "rugby" -> "Rugby"; "hockey" -> "Ice_Hockey"; "baseball" -> "Baseball"; else -> "Soccer"
        }
        val country = league.id.substringAfter('/').substringBefore('.').let { COUNTRY[it] }
        val urls = listOfNotNull(
            country?.let { "https://www.thesportsdb.com/api/v1/json/$key/search_all_leagues.php?c=${java.net.URLEncoder.encode(it, "UTF-8")}&s=$sport" },
            "https://www.thesportsdb.com/api/v1/json/$key/search_all_leagues.php?s=$sport",
        )
        val want = norm(league.name)
        var found: String? = null
        for (u in urls) {
            val arr = runCatching { JSONObject(get(u) ?: return@runCatching null).let { it.optJSONArray("countries") ?: it.optJSONArray("leagues") } }.getOrNull() ?: continue
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val names = listOf(o.optString("strLeague"), o.optString("strLeagueAlternate")).flatMap { it.split(',') }.map { norm(it) }
                if (want in names) { found = o.optString("idLeague").takeIf { it.isNotBlank() }; break }
            }
            if (found != null) break
        }
        if (found != null) synchronized(ids) { ids[league.id] = found }
        return found
    }

    private val COUNTRY = mapOf(
        "alg" to "Algeria", "eng" to "England", "esp" to "Spain", "ita" to "Italy", "ger" to "Germany", "fra" to "France",
        "por" to "Portugal", "ned" to "Netherlands", "bra" to "Brazil", "arg" to "Argentina", "ksa" to "Saudi Arabia",
        "tur" to "Turkey", "sco" to "Scotland", "mar" to "Morocco", "tun" to "Tunisia", "egy" to "Egypt",
    )

    private fun countryName(league: League): String? =
        league.id.substringAfter('/').substringBefore('.').let { COUNTRY[it] }

    private fun clubAbbr(name: String): String {
        val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size >= 2) {
            val first = words[0].uppercase()
            if (first.length in 2..4 && first.all { it.isLetter() } && first !in setOf("THE", "CLUB", "REAL", "SPORT", "UNION")) {
                val tail = words.drop(1).mapNotNull { it.firstOrNull { ch -> ch.isLetter() }?.uppercaseChar() }.joinToString("")
                return (first + tail).take(4)
            }
            val initials = words.mapNotNull { it.firstOrNull { ch -> ch.isLetterOrDigit() }?.uppercaseChar() }.joinToString("")
            if (initials.length >= 2) return initials.take(4)
        }
        return name.filter { it.isLetterOrDigit() }.take(3).uppercase().ifBlank { "CLB" }
    }

    private fun parseHexColor(s: String?): Long? {
        val hex = s?.trim()?.trimStart('#')?.takeIf { it.length == 6 && it.all { ch -> ch.isLetterOrDigit() } } ?: return null
        return hex.toLongOrNull(16)?.let { 0xFF000000L or it }
    }

    private fun seasonCandidates(): List<String> {
        val cal = Calendar.getInstance()
        val y = cal.get(Calendar.YEAR)
        val m = cal.get(Calendar.MONTH)
        val start = if (m >= 6) y else y - 1
        return listOf("$start-${start + 1}", "${start - 1}-$start", "$y", "${y - 1}", "").distinct()
    }

    // ------------------------------------------------------------------ league logo

    /** TheSportsDB badge/logo for an explicit [tsdbLeagueId] (e.g. "4753"). */
    fun leagueLogo(tsdbLeagueId: String): String? {
        val key = SportsPosters.apiKeyForLogos()
        val body = get("https://www.thesportsdb.com/api/v1/json/$key/lookupleague.php?id=$tsdbLeagueId") ?: return null
        val o = runCatching { JSONObject(body).optJSONArray("leagues")?.optJSONObject(0) }.getOrNull() ?: return null
        return tsdbImage(o.optString("strBadge").ifBlank { o.optString("strLogo") }).takeIf { it.isNotBlank() && it != "null" }
    }

    // ------------------------------------------------------------------ standings table

    /** The table as the nuvio-data "table" JSON, or null when TheSportsDB has none either. */
    suspend fun fetch(league: League): String? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        tableLock.withLock {
            tableCache[league.id]?.let { (at, json) ->
                val ttl = if (isIncompleteJson(json)) INCOMPLETE_TABLE_TTL_MS else TABLE_TTL_MS
                if (now - at < ttl) return@withContext json
            }
        }
        val id = leagueId(league) ?: return@withContext null
        val key = SportsPosters.apiKeyForLogos()
        for (season in seasonCandidates()) {
            val query = if (season.isEmpty()) "lookuptable.php?l=$id" else "lookuptable.php?l=$id&s=$season"
            val body = get("https://www.thesportsdb.com/api/v1/json/$key/$query") ?: continue
            val rows = runCatching { JSONObject(body).optJSONArray("table") }.getOrNull() ?: continue
            if (rows.length() == 0) continue
            val out = JSONArray()
            for (i in 0 until rows.length()) {
                val r = rows.optJSONObject(i) ?: continue
                val badge = tsdbImage(r.optString("strBadge").ifBlank { r.optString("strTeamBadge") })
                val note = r.optString("strDescription").takeIf { it.isNotBlank() && it != "null" }
                out.put(JSONObject()
                    .put("id", r.optString("idTeam"))
                    .put("name", r.optString("strTeam"))
                    .put("badge", badge.ifBlank { null })
                    .put("pos", r.optString("intRank").toIntOrNull() ?: (i + 1))
                    .put("p", r.optString("intPlayed"))
                    .put("w", r.optString("intWin"))
                    .put("d", r.optString("intDraw"))
                    .put("l", r.optString("intLoss"))
                    .put("gd", r.optString("intGoalDifference"))
                    .put("pts", r.optString("intPoints"))
                    .put("form", r.optString("strForm"))
                    .put("note", note ?: ""))
            }
            if (out.length() > 0) {
                // The demo key caps lookuptable at 5 rows; a capped table is rebuilt from the
                // season's round results, which the demo key returns in full.
                if (out.length() < 10 && season.isNotEmpty()) {
                    computedTable(id, key, season, tiebreakMode(id, league))?.let { full ->
                        if (full.rows.length() >= 10) {
                            val obj = JSONObject().put("season", season).put("table", full.rows)
                            if (!full.complete) obj.put("incomplete", true)
                            val json = obj.toString()
                            tableLock.withLock { tableCache[league.id] = System.currentTimeMillis() to json }
                            return@withContext json
                        }
                        // A round could not be fetched and there is no usable partial: cache
                        // nothing, so the capped 5-row table is never served as the answer and
                        // the next open retries (the repository falls back to its disk copy).
                        if (!full.complete) return@withContext null
                    }
                }
                val json = JSONObject().put("season", season.ifBlank { null }).put("table", out).toString()
                tableLock.withLock { tableCache[league.id] = System.currentTimeMillis() to json }
                return@withContext json
            }
        }
        null
    }

    /**
     * Full standings computed from round results (used when lookuptable is capped by the demo key).
     * [ComputedResult.complete] is false when a round could not be fetched (rate-limit or transient
     * exhaustion, or a permanent HTTP error): the table may be shown but must not be cached as final.
     * Null when the loop finished cleanly and there is genuinely no table to compute.
     */
    private fun computedTable(id: String, key: String, season: String, mode: TsdbTiebreakMode): ComputedResult? {
        data class DatedResult(val dateKey: String, val seq: Int, val code: Char)
        data class Row(var p: Int = 0, var w: Int = 0, var d: Int = 0, var l: Int = 0, var gf: Int = 0, var ga: Int = 0, var badge: String? = null, var tid: String = "", val results: MutableList<DatedResult> = mutableListOf())
        data class MatchScore(val home: String, val away: String, val hs: Int, val as_: Int)
        data class MiniStat(var pts: Int = 0, var gf: Int = 0, var ga: Int = 0)
        val rows = LinkedHashMap<String, Row>()
        val matches = ArrayList<MatchScore>()
        var round = 1
        var emptyStreak = 0
        var scorelessStreak = 0
        var sawScored = false
        var incomplete = false
        var seq = 0
        while (round <= 60 && emptyStreak < 2 && scorelessStreak < 2) {
            val (status, body) = getWithStatus("https://www.thesportsdb.com/api/v1/json/$key/eventsround.php?id=$id&r=$round&s=$season")
            if (status !in 200..299) {
                // TsdbClient already retried 429 and transient errors through the shared L3 limiter.
                incomplete = true
                break
            }
            val arr = body?.let { runCatching { JSONObject(it).optJSONArray("events") }.getOrNull() }
            if (arr == null || arr.length() == 0) { emptyStreak++; round++; continue }
            emptyStreak = 0
            var scoredThisRound = false
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val hn = o.optString("strHomeTeam").takeIf { it.isNotBlank() && it != "null" } ?: continue
                val an = o.optString("strAwayTeam").takeIf { it.isNotBlank() && it != "null" } ?: continue
                val hr = rows.getOrPut(hn) { Row() }
                val ar = rows.getOrPut(an) { Row() }
                if (hr.tid.isEmpty()) hr.tid = o.optString("idHomeTeam")
                if (ar.tid.isEmpty()) ar.tid = o.optString("idAwayTeam")
                if (hr.badge == null) hr.badge = o.optString("strHomeTeamBadge").takeIf { it.isNotBlank() && it != "null" }?.let { tsdbImage(it) }
                if (ar.badge == null) ar.badge = o.optString("strAwayTeamBadge").takeIf { it.isNotBlank() && it != "null" }?.let { tsdbImage(it) }
                val hs = o.optString("intHomeScore").toIntOrNull() ?: continue
                val as_ = o.optString("intAwayScore").toIntOrNull() ?: continue
                // Form is ordered by when matches were played, not by round: a postponed
                // match lands by its date. An unusable date sorts first (fetch order among
                // those), so it never pushes a dated result out of the last five.
                val rawDate = o.optString("dateEvent").trim().takeIf { it.length >= 10 && it != "null" }?.substring(0, 10)
                val dateKey = if (rawDate != null && rawDate[4] == '-' && rawDate[7] == '-') rawDate else ""
                val matchSeq = seq++
                scoredThisRound = true
                hr.p++; ar.p++; hr.gf += hs; hr.ga += as_; ar.gf += as_; ar.ga += hs
                when {
                    hs > as_ -> { hr.w++; ar.l++; hr.results.add(DatedResult(dateKey, matchSeq, 'W')); ar.results.add(DatedResult(dateKey, matchSeq, 'L')) }
                    hs < as_ -> { ar.w++; hr.l++; ar.results.add(DatedResult(dateKey, matchSeq, 'W')); hr.results.add(DatedResult(dateKey, matchSeq, 'L')) }
                    else -> { hr.d++; ar.d++; hr.results.add(DatedResult(dateKey, matchSeq, 'D')); ar.results.add(DatedResult(dateKey, matchSeq, 'D')) }
                }
                matches += MatchScore(hn, an, hs, as_)
            }
            if (scoredThisRound) { sawScored = true; scorelessStreak = 0 } else if (sawScored) scorelessStreak++
            round++
        }
        if (rows.size < 10 || !sawScored) return if (incomplete) ComputedResult(JSONArray(), complete = false) else null
        fun gd(r: Row) = r.gf - r.ga
        fun pts(r: Row) = r.w * 3 + r.d
        fun miniStats(group: Set<String>): Map<String, MiniStat> {
            val stats = HashMap<String, MiniStat>()
            group.forEach { stats[it] = MiniStat() }
            for (m in matches) {
                if (m.home !in group || m.away !in group) continue
                val h = stats.getValue(m.home); val a = stats.getValue(m.away)
                h.gf += m.hs; h.ga += m.as_; a.gf += m.as_; a.ga += m.hs
                when {
                    m.hs > m.as_ -> h.pts += 3
                    m.hs < m.as_ -> a.pts += 3
                    else -> { h.pts++; a.pts++ }
                }
            }
            return stats
        }
        val sorted = rows.entries.groupBy { pts(it.value) }.entries
            .sortedByDescending { it.key }
            .flatMap { (_, group) ->
                if (mode == TsdbTiebreakMode.H2H_FIRST && group.size > 1) {
                    val mini = miniStats(group.map { it.key }.toSet())
                    fun mPts(e: Map.Entry<String, Row>) = mini[e.key]?.pts ?: 0
                    fun mGd(e: Map.Entry<String, Row>) = (mini[e.key]?.gf ?: 0) - (mini[e.key]?.ga ?: 0)
                    fun mGf(e: Map.Entry<String, Row>) = mini[e.key]?.gf ?: 0
                    group.sortedWith(
                        compareByDescending<Map.Entry<String, Row>> { mPts(it) }
                            .thenByDescending { mGd(it) }
                            .thenByDescending { mGf(it) }
                            .thenByDescending { gd(it.value) }
                            .thenByDescending { it.value.gf }
                            .thenBy { it.key.lowercase(Locale.US) }
                    )
                } else {
                    val mini = miniStats(group.map { it.key }.toSet())
                    fun mPts(e: Map.Entry<String, Row>) = mini[e.key]?.pts ?: 0
                    fun mGd(e: Map.Entry<String, Row>) = (mini[e.key]?.gf ?: 0) - (mini[e.key]?.ga ?: 0)
                    fun mGf(e: Map.Entry<String, Row>) = mini[e.key]?.gf ?: 0
                    if (mode == TsdbTiebreakMode.WINS_FIRST) {
                        group.sortedWith(
                            compareByDescending<Map.Entry<String, Row>> { it.value.w }
                                .thenByDescending { gd(it.value) }
                                .thenByDescending { it.value.gf }
                                .thenByDescending { mPts(it) }
                                .thenByDescending { mGd(it) }
                                .thenByDescending { mGf(it) }
                                .thenBy { it.key.lowercase(Locale.US) }
                        )
                    } else {
                        group.sortedWith(
                            compareByDescending<Map.Entry<String, Row>> { gd(it.value) }
                                .thenByDescending { it.value.gf }
                                .thenByDescending { mPts(it) }
                                .thenByDescending { mGd(it) }
                                .thenByDescending { mGf(it) }
                                .thenBy { it.key.lowercase(Locale.US) }
                        )
                    }
                }
            }
        val out = JSONArray()
        sorted.forEachIndexed { i, (name, r) ->
            val form = r.results
                .sortedWith(compareBy<DatedResult> { it.dateKey }.thenBy { it.seq })
                .takeLast(5)
                .joinToString("") { it.code.toString() }
            out.put(JSONObject()
                .put("id", r.tid)
                .put("name", name)
                .put("badge", r.badge ?: null)
                .put("pos", i + 1)
                .put("p", r.p.toString())
                .put("w", r.w.toString())
                .put("d", r.d.toString())
                .put("l", r.l.toString())
                .put("gd", (r.gf - r.ga).toString())
                .put("pts", (r.w * 3 + r.d).toString())
                .put("form", form)
                .put("note", ""))
        }
        return ComputedResult(out, complete = !incomplete)
    }

    // ------------------------------------------------------------------ teams

    /** All clubs in [league] from round events, table rows, and validated `search_all_teams.php`. */
    suspend fun teams(league: League): List<TeamInfo> = withContext(Dispatchers.IO) {
        teamLock.withLock { teamCache[league.id]?.let { return@withContext it } }
        val id = leagueId(league) ?: return@withContext emptyList()
        val key = SportsPosters.apiKeyForLogos()
        val loc = countryName(league)
        val out = LinkedHashMap<String, TeamInfo>()
        // Roster and badges come from this league's own table and round events (never lookup_all_teams.php),
        // topped up by league-validated search_all_teams.php.
        runCatching {
            val raw = fetch(league)
            val rows = raw?.let { JSONObject(it).optJSONArray("table") }
            if (rows != null) {
                for (i in 0 until rows.length()) {
                    val r = rows.optJSONObject(i) ?: continue
                    val tid = r.optString("id").takeIf { it.isNotBlank() && it != "null" } ?: continue
                    val name = r.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: continue
                    val badge = r.optString("badge").takeIf { it.isNotBlank() && it != "null" }
                    out[tid] = TeamInfo(league.id, tid, name, name, clubAbbr(name), loc, null, null, badge)
                }
            }
        }
        for (ev in events(league)) {
            for (sd in ev.sides) out.putIfAbsent(sd.team.id, sd.team)
        }
        runCatching {
            val body = get("https://www.thesportsdb.com/api/v1/json/$key/search_all_teams.php?l=" + java.net.URLEncoder.encode(league.name, "UTF-8"))
            val arr = body?.let { JSONObject(it).optJSONArray("teams") }
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val t = arr.optJSONObject(i) ?: continue
                    if (t.optString("idLeague") != id && t.optString("strLeague") != league.name) continue
                    val tid = t.optString("idTeam").takeIf { it.isNotBlank() && it != "null" } ?: continue
                    val full = t.optString("strTeam").takeIf { it.isNotBlank() && it != "null" } ?: continue
                    val short = t.optString("strTeamShort").takeIf { it.isNotBlank() && it != "null" && it.length >= 3 } ?: full
                    val badge = tsdbImage(t.optString("strBadge").ifBlank { t.optString("strTeamBadge") }).takeIf { it.isNotBlank() && it != "null" }
                    val country = t.optString("strCountry").takeIf { it.isNotBlank() && it != "null" } ?: loc
                    val richer = TeamInfo(league.id, tid, short, full, clubAbbr(full), country, parseHexColor(t.optString("strColour1")), parseHexColor(t.optString("strColour2")), badge)
                    out[tid] = richer.copy(logo = richer.logo ?: out[tid]?.logo)
                }
            }
        }
        val list = out.values.sortedBy { it.name.lowercase() }
        if (list.isNotEmpty()) teamLock.withLock { teamCache[league.id] = list }
        list
    }

    // ------------------------------------------------------------------ events (fixtures & results)

    /** Upcoming fixtures and recent results for [league] from TheSportsDB. */
    suspend fun events(league: League): List<SportsEvent> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        eventLock.withLock {
            eventCache[league.id]?.let { (at, list) -> if (now - at < EVENTS_TTL_MS) return@withContext list }
        }
        val id = leagueId(league) ?: return@withContext emptyList()
        val key = SportsPosters.apiKeyForLogos()
        val rawEvents = LinkedHashMap<String, JSONObject>()
        fun ingest(url: String) {
            val body = get(url) ?: return
            val arr = runCatching { JSONObject(body).optJSONArray("events") }.getOrNull() ?: return
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val eid = o.optString("idEvent").takeIf { it.isNotBlank() && it != "null" } ?: continue
                rawEvents[eid] = o
            }
        }
        ingest("https://www.thesportsdb.com/api/v1/json/$key/eventsnextleague.php?id=$id")
        ingest("https://www.thesportsdb.com/api/v1/json/$key/eventspastleague.php?id=$id")
        if (rawEvents.size < 10) {
            for (season in seasonCandidates().filter { it.isNotEmpty() }.take(2)) {
                val before = rawEvents.size
                ingest("https://www.thesportsdb.com/api/v1/json/$key/eventsseason.php?id=$id&s=$season")
                if (rawEvents.size > before) break
            }
        }
        // The demo key caps the season/next/past feeds; per-round feeds return full matchdays.
        val season = seasonCandidates().firstOrNull { it.isNotEmpty() }
        if (season != null) {
            var maxRound = rawEvents.values.maxOfOrNull { it.optString("intRound").toIntOrNull() ?: 0 } ?: 0
            if (maxRound == 0) maxRound = 1
            for (r in maxOf(1, maxRound - 1)..(maxRound + 2)) {
                ingest("https://www.thesportsdb.com/api/v1/json/$key/eventsround.php?id=$id&r=$r&s=$season")
            }
        }
        val parsed = rawEvents.values.mapNotNull { parseEvent(league, it, now) }.sortedBy { it.startMs }
        eventLock.withLock { eventCache[league.id] = System.currentTimeMillis() to parsed }
        parsed
    }

    private fun parseEvent(league: League, o: JSONObject, now: Long): SportsEvent? {
        val eid = o.optString("idEvent").takeIf { it.isNotBlank() && it != "null" } ?: return null
        val homeName = o.optString("strHomeTeam").takeIf { it.isNotBlank() && it != "null" } ?: return null
        val awayName = o.optString("strAwayTeam").takeIf { it.isNotBlank() && it != "null" } ?: return null
        val homeId = o.optString("idHomeTeam").takeIf { it.isNotBlank() && it != "null" } ?: "tsdb_h_${norm(homeName)}"
        val awayId = o.optString("idAwayTeam").takeIf { it.isNotBlank() && it != "null" } ?: "tsdb_a_${norm(awayName)}"
        val homeBadge = o.optString("strHomeTeamBadge").takeIf { it.isNotBlank() && it != "null" }?.let { tsdbImage(it) }
        val awayBadge = o.optString("strAwayTeamBadge").takeIf { it.isNotBlank() && it != "null" }?.let { tsdbImage(it) }

        val rawStatus = o.optString("strStatus").trim().takeIf { it.isNotBlank() && it != "null" }.orEmpty()
        val stUpper = rawStatus.uppercase(Locale.US)
        val (startMs, hasTime) = parseStart(o.optString("dateEvent"), o.optString("strTime"), o.optString("strTimestamp"), stUpper) ?: return null

        val hScore = o.optString("intHomeScore").trim().takeIf { it.isNotBlank() && it != "null" }
        val aScore = o.optString("intAwayScore").trim().takeIf { it.isNotBlank() && it != "null" }
        val hNum = hScore?.toDoubleOrNull()
        val aNum = aScore?.toDoubleOrNull()
        val hasScores = hNum != null && aNum != null

        val isPostStatus = stUpper in setOf("FT", "AET", "PEN", "MATCH FINISHED", "FINISHED", "AWARDED")
        val isLiveStatus = stUpper in setOf("1H", "2H", "HT", "ET", "BT", "P", "LIVE", "IN PLAY", "IN PROGRESS", "HALFTIME")
        val isCancelledOrPostponed = stUpper in setOf("PST", "POSTPONED", "CANC", "CANCELLED", "ABD", "ABANDONED")

        val state: GameState
        val status: String?
        when {
            isPostStatus -> {
                state = GameState.POST
                status = when (stUpper) { "AET" -> "AET"; "PEN" -> "PEN"; else -> "FT" }
            }
            isLiveStatus -> {
                state = GameState.LIVE
                status = rawStatus
            }
            isCancelledOrPostponed -> {
                state = GameState.PRE
                status = rawStatus
            }
            hasScores && startMs < now - 105 * 60_000L -> {
                state = GameState.POST
                status = "FT"
            }
            else -> {
                state = GameState.PRE
                status = null
            }
        }

        val loc = countryName(league)
        val homeTeam = TeamInfo(league.id, homeId, homeName, homeName, clubAbbr(homeName), loc, null, null, homeBadge)
        val awayTeam = TeamInfo(league.id, awayId, awayName, awayName, clubAbbr(awayName), loc, null, null, awayBadge)
        val homeWinner = state == GameState.POST && hasScores && hNum!! > aNum!!
        val awayWinner = state == GameState.POST && hasScores && aNum!! > hNum!!

        val round = o.optString("intRound").trim().takeIf { it.isNotBlank() && it != "null" && it != "0" }
        val venue = o.optString("strVenue").trim().takeIf { it.isNotBlank() && it != "null" }
        val subtitle = listOfNotNull(round?.let { "Round $it" }, venue).joinToString(" · ").ifBlank { null }

        return SportsEvent(
            id = "tsdb:$eid",
            leagueId = league.id,
            startMs = startMs,
            hasTime = hasTime,
            state = state,
            title = "$homeName vs $awayName",
            subtitle = subtitle,
            status = status,
            away = Side(awayTeam, if (state != GameState.PRE) aScore else null, null, awayWinner, home = false),
            home = Side(homeTeam, if (state != GameState.PRE) hScore else null, null, homeWinner, home = true),
        )
    }

    private fun parseStart(dateRaw: String, timeRaw: String, tsRaw: String, stUpper: String): Pair<Long, Boolean>? {
        val utc = TimeZone.getTimeZone("UTC")
        val ts = tsRaw.trim().takeIf { it.isNotBlank() && it != "null" }
        val rawTime = timeRaw.trim().takeIf { it.isNotBlank() && it != "null" }.orEmpty()
        val offset = Regex("([+-]\\d{2}:?\\d{2})$").find(rawTime)?.groupValues?.get(1)
        val cleanTime = rawTime.substringBefore('+').substringBefore('-', rawTime).substringBefore('Z').trim()
        val tsTbd = ts == null || ts.endsWith("00:00:00") || ts.endsWith("00:00")
        val tbd = stUpper == "TBD" || stUpper == "TIME TO BE DEFINED" || (cleanTime.isEmpty() || cleanTime == "00:00:00" || cleanTime == "00:00") && tsTbd

        if (ts != null && !tbd) {
            val normalized = ts.replace(' ', 'T').replace(Regex("\\.\\d+"), "")
            for (pattern in listOf("yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss")) {
                val ms = runCatching {
                    SimpleDateFormat(pattern, Locale.US).apply { timeZone = utc }.parse(normalized)?.time
                }.getOrNull()
                if (ms != null) return ms to true
            }
        }

        val date = dateRaw.trim().takeIf { it.length >= 10 && it != "null" }?.substring(0, 10) ?: return null
        if (tbd) {
            val ms = runCatching {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = utc }.parse("$date 12:00:00")?.time
            }.getOrNull() ?: return null
            return ms to false
        }
        val hhmmss = if (cleanTime.length == 5) "$cleanTime:00" else cleanTime.take(8)
        val ms = runCatching {
            if (offset != null) {
                val off = if (offset.contains(':')) offset else offset.substring(0, 3) + ":" + offset.substring(3)
                SimpleDateFormat("yyyy-MM-dd HH:mm:ssXXX", Locale.US).parse("$date $hhmmss$off")?.time
            } else {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = utc }.parse("$date $hhmmss")?.time
            }
        }.getOrNull() ?: return null
        return ms to true
    }
}
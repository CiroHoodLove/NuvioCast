package com.nuvio.tv.livetv.sports.load

import com.nuvio.tv.livetv.data.ForkHttp
import com.nuvio.tv.livetv.model.LiveTvLoadReport
import com.nuvio.tv.livetv.sports.FollowedTeam
import com.nuvio.tv.livetv.sports.GameState
import com.nuvio.tv.livetv.sports.League
import com.nuvio.tv.livetv.sports.Side
import com.nuvio.tv.livetv.sports.Sport
import com.nuvio.tv.livetv.sports.SportsCatalog
import com.nuvio.tv.livetv.sports.SportsEvent
import com.nuvio.tv.livetv.sports.TeamInfo
import com.nuvio.tv.livetv.sports.TeamLogoMatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

data class ThreeSixFiveResponse(
    val code: Int,
    val body: String?,
)

interface ThreeSixFiveTransport {
    fun get(url: String): ThreeSixFiveResponse
}

class OkHttpThreeSixFiveTransport(
    private val client: OkHttpClient,
) : ThreeSixFiveTransport {
    override fun get(url: String): ThreeSixFiveResponse {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()
        return try {
            client.newCall(req).execute().use { resp ->
                val body = if (resp.isSuccessful) resp.body?.string() else null
                ThreeSixFiveResponse(resp.code, body)
            }
        } catch (_: Exception) {
            ThreeSixFiveResponse(-1, null)
        }
    }

    private companion object {
        const val USER_AGENT = "NuvioTV-Sports/1.0"
    }
}

data class ThreeSixFiveTeamBadge(
    val id: String,
    val name: String,
    val shortName: String,
    val crestUrl: String,
)

data class ThreeSixFiveCafFixture(
    val homeName: String,
    val awayName: String,
    val startMs: Long,
    val hasTime: Boolean,
    val isPostponed: Boolean,
)

internal data class ThreeSixFiveGame(
    val id: String,
    val competitionId: Int,
    val round: Int,
    val startMs: Long,
    val hasTime: Boolean,
    val state: GameState,
    val rawStatus: String,
    val isPostponed: Boolean,
    val homeId: Int,
    val homeName: String,
    val homeShortName: String,
    val homeScore: Int?,
    val awayId: Int,
    val awayName: String,
    val awayShortName: String,
    val awayScore: Int?,
    val venue: String?,
    val groupName: String?,
)

internal data class ThreeSixFiveStandingRow(
    val position: Int,
    val competitorId: Int,
    val teamName: String,
    val shortName: String,
    val played: Int,
    val won: Int,
    val drawn: Int,
    val lost: Int,
    val gf: Int,
    val ga: Int,
    val gd: Int,
    val points: Int,
    val recentForm: String,
    val note: String,
)

internal data class ThreeSixFiveStandingsGroup(
    val groupName: String,
    val rows: List<ThreeSixFiveStandingRow>,
)

internal data class ThreeSixFiveStandingsSnapshot(
    val season: String,
    val groups: List<ThreeSixFiveStandingsGroup>,
)

private data class PagedGamesResult(
    val games: List<ThreeSixFiveGame>,
    val complete: Boolean,
)

/**
 * Primary keyless data source for TSDB-backed football competitions (Algerian Ligue 1,
 * CAF competitions, and catalog leagues covered by 365Scores) backed by polite pacing
 * and bounded atomic disk caching under `sportsDir/365/`.
 */
class SportsThreeSixFiveSource(
    private val transport: ThreeSixFiveTransport = defaultTransport(),
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val sleepMs: suspend (Long) -> Unit = { ms -> delay(ms) },
    private val minSpacingMs: Long = DEFAULT_MIN_SPACING_MS,
    private val logger: (String) -> Unit = { msg -> LiveTvLoadReport.add(msg) },
) {
    private val paceMutex = Mutex()
    private val compMapMutex = Mutex()
    private val leagueMutexes = HashMap<String, Mutex>()
    private val standingsMutexes = HashMap<String, Mutex>()
    private val leagueMutexLock = Any()
    @Volatile private var nextAllowedCallMs: Long = 0L

    private fun leagueLock(leagueId: String): Mutex = synchronized(leagueMutexLock) {
        leagueMutexes.getOrPut(leagueId) { Mutex() }
    }

    private fun standingsLock(leagueId: String): Mutex = synchronized(leagueMutexLock) {
        standingsMutexes.getOrPut(leagueId) { Mutex() }
    }

    fun supports(league: League): Boolean {
        if (league.id in STATIC_COMPETITION_IDS) return true
        if (league.sport != Sport.FOOTBALL &&
            !league.id.startsWith("soccer/") &&
            !league.id.startsWith("tsdb/")
        ) {
            return false
        }
        return league.tsdbId != null || league.id.startsWith("tsdb/") || league.id in CAF_LEAGUE_IDS
    }

    /**
     * Fast standings-first fetch: reads fresh disk cache or performs ONLY the single
     * paced standings HTTP request (never blocks on games pagination). Enriches form
     * and H2H tiebreaks using locally cached season games when already present on disk
     * within [STALE_FALLBACK_TTL_MS]. Returns null on multi-group tables, missing/partial
     * tables (including <=5-row stubs before games are known), or network failure.
     */
    suspend fun fetchStandingsJsonFast(
        sportsDir: File,
        league: League,
        followedTeams: List<FollowedTeam> = emptyList(),
        cachedTsdbRoster: List<TsdbRosterTeam> = emptyList(),
    ): String? {
        if (!supports(league)) return null
        val compId = resolveCompetitionId(sportsDir, league) ?: return null
        val now = clockMs()
        val standingsBody = loadStandingsBody(sportsDir, league, compId, now) ?: return null
        val snapshot = parseStandingsBody(standingsBody) ?: return null
        if (snapshot.groups.size != 1) return null
        val officialRows = snapshot.groups.first().rows
        if (officialRows.size <= 5) return null
        if (isIncompleteTable(league, officialRows, emptyList())) return null

        val cachedGames = readCachedGamesIfUsable(sportsDir, league.id, now)
        if (isIncompleteTable(league, officialRows, cachedGames)) return null

        val roundTable = buildCompleteRoundTable(
            sportsDir = sportsDir,
            league = league,
            season = snapshot.season.ifBlank { inferSeason(cachedGames, now) },
            officialRows = officialRows,
            games = cachedGames,
            followedTeams = followedTeams,
            cachedTsdbRoster = cachedTsdbRoster,
            now = now,
        )
        return TsdbRoundTableBuilder.toStandingsJsonString(roundTable, roundTable)
    }

    /**
     * Returns TSDB-formatted standings JSON (`{"table":[...]}`) built from 365Scores for
     * single-table round-robin leagues where the table is complete, feeding played results
     * into [TsdbRoundTableBuilder.buildTable] (and applying Algerian H2H-first tiebreaking
     * plus chronological Last 5 form). Returns null on multi-group tables, missing/partial
     * tables, or network failure so callers fall back safely without ever showing a stub.
     */
    suspend fun fetchStandingsJson(
        sportsDir: File,
        league: League,
        followedTeams: List<FollowedTeam> = emptyList(),
        cachedTsdbRoster: List<TsdbRosterTeam> = emptyList(),
    ): String? {
        if (!supports(league)) return null
        val compId = resolveCompetitionId(sportsDir, league) ?: return null
        val now = clockMs()
        val standingsBody = loadStandingsBody(sportsDir, league, compId, now) ?: return null
        val snapshot = parseStandingsBody(standingsBody) ?: return null
        // Multi-group tournament tables (e.g., CAF Confederation Cup groups) keep ESPN's
        // multi-group parser / TSDB fallback rather than flattening groups into one list.
        if (snapshot.groups.size != 1) return null
        val officialRows = snapshot.groups.first().rows
        // Reject stubs (e.g. Algerian <16 rows) before paying the multi-page games crawl.
        if (isIncompleteTable(league, officialRows, emptyList())) return null

        val games = leagueLock(league.id).withLock {
            loadSeasonGamesLocked(sportsDir, league, compId, forceRefresh = false)
        }
        if (isIncompleteTable(league, officialRows, games)) return null

        val roundTable = buildCompleteRoundTable(
            sportsDir = sportsDir,
            league = league,
            season = snapshot.season.ifBlank { inferSeason(games, now) },
            officialRows = officialRows,
            games = games,
            followedTeams = followedTeams,
            cachedTsdbRoster = cachedTsdbRoster,
            now = now,
        )
        return TsdbRoundTableBuilder.toStandingsJsonString(roundTable, roundTable)
    }

    private suspend fun loadStandingsBody(
        sportsDir: File,
        league: League,
        compId: Int,
        now: Long,
    ): String? = standingsLock(league.id).withLock {
        val cacheFile = standingsCacheFile(sportsDir, league.id)
        val cachedRaw = readFreshText(cacheFile, now, STANDINGS_CACHE_TTL_MS)
        if (cachedRaw != null) return@withLock cachedRaw
        val fetched = getPaced(standingsUrl(compId))
        val parsedFetched = fetched?.let(::parseStandingsBody)
        val completeFetched = parsedFetched != null &&
            parsedFetched.groups.size == 1 &&
            !isIncompleteTable(league, parsedFetched.groups.first().rows, emptyList())
        if (fetched != null && completeFetched) {
            writeAtomic(cacheFile, "$now\n$fetched")
            fetched
        } else {
            readFreshText(cacheFile, now, STALE_FALLBACK_TTL_MS)
        }
    }

    /**
     * Fetches ALL fixtures and results across ALL rounds (including postponed games from
     * earlier rounds) for [league].
     */
    suspend fun fetchLeagueEvents(
        sportsDir: File,
        league: League,
        followedTeams: List<FollowedTeam> = emptyList(),
        cachedTsdbRoster: List<TsdbRosterTeam> = emptyList(),
    ): List<SportsEvent> {
        if (!supports(league)) return emptyList()
        return leagueLock(league.id).withLock {
            val compId = resolveCompetitionId(sportsDir, league) ?: return@withLock emptyList()
            val games = loadSeasonGamesLocked(sportsDir, league, compId, forceRefresh = false)
            if (games.isEmpty()) return@withLock emptyList()
            val roster = mergeKnownRoster(sportsDir, league, followedTeams, cachedTsdbRoster)
            games.map { game -> toSportsEvent(league, game, roster) }
                .sortedBy { it.startMs }
        }
    }

    /**
     * Returns CAF Champions League / CAF Confederation Cup fixtures from 365Scores so
     * [SportsRepository] can replace ESPN placeholder dates across all rounds.
     */
    suspend fun fetchCafFixtures(
        sportsDir: File,
        leagueId: String,
    ): List<ThreeSixFiveCafFixture> {
        val compId = STATIC_COMPETITION_IDS[leagueId] ?: return emptyList()
        val league = SportsCatalog.league(leagueId) ?: return emptyList()
        return leagueLock(leagueId).withLock {
            val games = loadSeasonGamesLocked(sportsDir, league, compId, forceRefresh = false)
            games.map { g ->
                ThreeSixFiveCafFixture(
                    homeName = g.homeName,
                    awayName = g.awayName,
                    startMs = g.startMs,
                    hasTime = g.hasTime,
                    isPostponed = g.isPostponed,
                )
            }
        }
    }

    fun collectTeamBadges(
        sportsDir: File,
        league: League,
    ): List<ThreeSixFiveTeamBadge> {
        val f = eventsCacheFile(sportsDir, league.id)
        if (!f.exists()) return emptyList()
        val games = deserializeCachedGames(runCatching { f.readText() }.getOrNull())
        if (games.isEmpty()) return emptyList()
        val seen = LinkedHashMap<String, ThreeSixFiveTeamBadge>()
        for (g in games) {
            if (g.homeId > 0) {
                seen.putIfAbsent(
                    g.homeId.toString(),
                    ThreeSixFiveTeamBadge(
                        id = "365:${g.homeId}",
                        name = g.homeName,
                        shortName = g.homeShortName,
                        crestUrl = competitorCrestUrl(g.homeId),
                    ),
                )
            }
            if (g.awayId > 0) {
                seen.putIfAbsent(
                    g.awayId.toString(),
                    ThreeSixFiveTeamBadge(
                        id = "365:${g.awayId}",
                        name = g.awayName,
                        shortName = g.awayShortName,
                        crestUrl = competitorCrestUrl(g.awayId),
                    ),
                )
            }
        }
        return seen.values.toList()
    }

    private fun buildCompleteRoundTable(
        sportsDir: File,
        league: League,
        season: String,
        officialRows: List<ThreeSixFiveStandingRow>,
        games: List<ThreeSixFiveGame>,
        followedTeams: List<FollowedTeam>,
        cachedTsdbRoster: List<TsdbRosterTeam>,
        now: Long,
    ): TsdbRoundTable {
        val roster = mergeKnownRoster(sportsDir, league, followedTeams, cachedTsdbRoster)
        val tsdbLeagueId = league.tsdbId ?: league.id
        val roundEvents = games.map { g -> toRoundEvent(league, season, g, roster) }
        val byRound = roundEvents.filter { it.intRound > 0 }.groupBy { it.intRound }
        val roundsMap = LinkedHashMap<Int, TsdbStoredRound>(byRound.size)
        val nonClosedOpenState = TsdbRoundState.values().firstOrNull {
            it != TsdbRoundState.CLOSED && it != TsdbRoundState.HOLE && it != TsdbRoundState.EMPTY
        } ?: TsdbRoundState.HOLE

        for ((roundNum, evs) in byRound) {
            val allFt = evs.all { it.normalizedStatus == TsdbMatchStatus.FT }
            val hasPst = evs.any { it.normalizedStatus == TsdbMatchStatus.PST }
            val state = when {
                evs.isEmpty() -> TsdbRoundState.EMPTY
                allFt -> TsdbRoundState.CLOSED
                hasPst -> TsdbRoundState.HOLE
                else -> nonClosedOpenState
            }
            roundsMap[roundNum] = TsdbStoredRound(
                round = roundNum,
                state = state,
                fetchedAtMs = now,
                firstHoleAtMs = if (state == TsdbRoundState.HOLE) now else null,
                lastAuditedAtMs = if (state == TsdbRoundState.CLOSED) now else null,
                events = evs,
            )
        }

        val openRound = roundsMap.entries
            .filter { it.value.state != TsdbRoundState.CLOSED && it.value.state != TsdbRoundState.EMPTY }
            .minOfOrNull { it.key }
            ?: (roundsMap.keys.maxOrNull()?.plus(1) ?: 1)

        // Feed the existing tiebreak engine when rounds exist.
        val engineTable = if (roundsMap.isNotEmpty()) {
            runCatching {
                TsdbRoundTableBuilder.buildTable(
                    leagueId = league.id,
                    tsdbLeagueId = tsdbLeagueId,
                    season = season,
                    openRound = openRound,
                    rounds = roundsMap,
                    nowMs = now,
                )
            }.getOrNull()
        } else null

        val nonPartialStatus = TsdbTableStatus.values().firstOrNull { it != TsdbTableStatus.PARTIAL }
            ?: TsdbTableStatus.PARTIAL

        val formByCompId = computeFormFromGames(games)

        // When the existing round engine already produced a complete (non-PARTIAL) table
        // covering every official row and matching all played counts, prefer it directly,
        // while ensuring no team's Last 5 form is shorter than the complete available source.
        if (engineTable != null &&
            engineTable.status != TsdbTableStatus.PARTIAL &&
            engineTable.rows.size == officialRows.size &&
            engineMatchesPlayed(engineTable.rows, officialRows)
        ) {
            val officialByName = officialRows.associateBy { normalizeName(it.teamName) }
            val fixedRows = engineTable.rows.map { er ->
                val off = officialByName[normalizeName(er.name)]
                if (off == null) er
                else {
                    val bestForm = selectForm(
                        computed = formByCompId[off.competitorId].orEmpty().ifBlank { er.form },
                        official = off.recentForm,
                        played = off.played,
                    )
                    if (bestForm == er.form) er else er.copy(form = bestForm)
                }
            }
            return engineTable.copy(rows = fixedRows)
        }

        // Official 365Scores table is complete even while postponed earlier-round games leave
        // HOLE rounds in the round map: compute Last 5 form chronologically from FT results
        // (falling back per team to official recentForm when computed form is incomplete)
        // and apply Algerian H2H-first tiebreaking across any tied-points clusters.
        val playedGames = games.filter { it.state == GameState.POST && it.homeScore != null && it.awayScore != null }
        val resolvedOfficial = officialRows.map { r ->
            val teamInfo = resolveTeamIdentity(
                league = league,
                competitorId = r.competitorId,
                name = r.teamName,
                shortName = r.shortName,
                roster = roster,
            )
            val form = selectForm(
                computed = formByCompId[r.competitorId].orEmpty(),
                official = r.recentForm,
                played = r.played,
            )
            TsdbTableRow(
                rank = r.position,
                teamId = teamInfo.id,
                name = r.teamName,
                badge = teamInfo.logo,
                played = r.played,
                won = r.won,
                drawn = r.drawn,
                lost = r.lost,
                gf = r.gf,
                ga = r.ga,
                gd = r.gd,
                points = r.points,
                form = form,
                note = r.note,
            )
        }

        val rankedRows = if (league.id in H2H_FIRST_LEAGUES && playedGames.isNotEmpty()) {
            applyHeadToHeadTiebreak(resolvedOfficial, playedGames, league, roster)
        } else {
            resolvedOfficial.sortedBy { it.rank }
        }

        val postponedEvents = roundEvents.filter { it.normalizedStatus == TsdbMatchStatus.PST }
        return TsdbRoundTable(
            leagueId = league.id,
            tsdbLeagueId = tsdbLeagueId,
            season = season,
            status = nonPartialStatus,
            asOfRound = roundsMap.keys.maxOrNull() ?: 0,
            targetRound = openRound,
            includedRounds = roundsMap.keys,
            holeRounds = roundsMap.filterValues { it.state == TsdbRoundState.HOLE }.keys.sorted(),
            postponedFixtures = postponedEvents,
            rows = rankedRows,
            sourceLabel = "365Scores",
            updatedAtMs = now,
        )
    }

    private fun engineMatchesPlayed(
        engineRows: List<TsdbTableRow>,
        officialRows: List<ThreeSixFiveStandingRow>,
    ): Boolean {
        val officialByName = officialRows.associateBy { normalizeName(it.teamName) }
        return engineRows.all { er ->
            val off = officialByName[normalizeName(er.name)] ?: return@all false
            er.played == off.played && er.points == off.points
        }
    }

    /**
     * Picks the best Last 5 form string for a team given its [played] count:
     * prefers chronological [computed] form when it covers all `minOf(5, played)` matches,
     * else [official] form when it covers all of them, else whichever source is longer.
     */
    internal fun selectForm(
        computed: String,
        official: String,
        played: Int,
    ): String {
        val target = minOf(5, played.coerceAtLeast(0))
        if (target == 0) return ""
        val c = normalizeForm(computed).takeLast(target)
        val o = normalizeForm(official).takeLast(target)
        return when {
            c.length >= target -> c
            o.length >= target -> o
            c.length >= o.length -> c
            else -> o
        }
    }

    /**
     * Algerian Ligue 1 (`lfp.dz`) tiebreak order:
     * 1. Points
     * 2. Head-to-head points among tied clubs
     * 3. Head-to-head goal difference among tied clubs
     * 4. Overall goal difference
     * 5. Overall goals scored
     * 6. Alphabetical name
     */
    internal fun applyHeadToHeadTiebreak(
        rows: List<TsdbTableRow>,
        playedGames: List<ThreeSixFiveGame>,
        league: League,
        roster: List<RosterEntry>,
    ): List<TsdbTableRow> {
        val byPoints = rows.groupBy { it.points }.toSortedMap(compareByDescending { it })
        val result = ArrayList<TsdbTableRow>(rows.size)
        for ((_, cluster) in byPoints) {
            if (cluster.size <= 1) {
                result.addAll(cluster)
                continue
            }
            val clusterIds = cluster.mapTo(HashSet()) { it.teamId }
            val h2hPts = HashMap<String, Int>()
            val h2hGd = HashMap<String, Int>()
            for (g in playedGames) {
                val hid = resolveTeamIdentity(league, g.homeId, g.homeName, g.homeShortName, roster).id
                val aid = resolveTeamIdentity(league, g.awayId, g.awayName, g.awayShortName, roster).id
                if (hid !in clusterIds || aid !in clusterIds) continue
                val hs = g.homeScore ?: continue
                val as_ = g.awayScore ?: continue
                h2hGd[hid] = (h2hGd[hid] ?: 0) + (hs - as_)
                h2hGd[aid] = (h2hGd[aid] ?: 0) + (as_ - hs)
                when {
                    hs > as_ -> h2hPts[hid] = (h2hPts[hid] ?: 0) + 3
                    as_ > hs -> h2hPts[aid] = (h2hPts[aid] ?: 0) + 3
                    else -> {
                        h2hPts[hid] = (h2hPts[hid] ?: 0) + 1
                        h2hPts[aid] = (h2hPts[aid] ?: 0) + 1
                    }
                }
            }
            val sortedCluster = cluster.sortedWith(
                compareByDescending<TsdbTableRow> { h2hPts[it.teamId] ?: 0 }
                    .thenByDescending { h2hGd[it.teamId] ?: 0 }
                    .thenByDescending { it.gd }
                    .thenByDescending { it.gf }
                    .thenBy { it.name.lowercase(Locale.ROOT) },
            )
            result.addAll(sortedCluster)
        }
        return result.mapIndexed { idx, r -> r.copy(rank = idx + 1) }
    }

    /**
     * Computes chronological Last 5 form keyed by 365Scores competitor id so identity
     * matcher discrepancies between standings rows and games can never drop a match.
     */
    private fun computeFormFromGames(
        games: List<ThreeSixFiveGame>,
    ): Map<Int, String> {
        val played = games
            .filter { it.state == GameState.POST && it.homeScore != null && it.awayScore != null }
            .sortedBy { it.startMs }
        val charsByCompId = HashMap<Int, ArrayList<Char>>()
        for (g in played) {
            val hs = g.homeScore ?: continue
            val as_ = g.awayScore ?: continue
            val hRes = when {
                hs > as_ -> 'W'
                hs < as_ -> 'L'
                else -> 'D'
            }
            val aRes = when {
                as_ > hs -> 'W'
                as_ < hs -> 'L'
                else -> 'D'
            }
            if (g.homeId > 0) charsByCompId.getOrPut(g.homeId) { ArrayList() }.add(hRes)
            if (g.awayId > 0) charsByCompId.getOrPut(g.awayId) { ArrayList() }.add(aRes)
        }
        return charsByCompId.mapValues { (_, list) -> list.takeLast(5).joinToString("") }
    }

    private fun normalizeForm(raw: String): String =
        raw.uppercase(Locale.US).filter { it == 'W' || it == 'D' || it == 'L' }.takeLast(5)

    private fun isIncompleteTable(
        league: League,
        rows: List<ThreeSixFiveStandingRow>,
        games: List<ThreeSixFiveGame>,
    ): Boolean {
        if (rows.isEmpty()) return true
        // Algerian Ligue 1 always has 16 clubs; reject truncated stubs.
        if (league.id == "soccer/alg.1" && rows.size < 16) return true
        // General check: if fixtures reveal more clubs than the standings rows (e.g. a 5-row cap), reject.
        val gameTeamCount = games.flatMap { listOf(it.homeId, it.awayId) }.filter { it > 0 }.toSet().size
        if (rows.size <= 5 && gameTeamCount > rows.size) return true
        return false
    }

    private fun readCachedGamesIfUsable(
        sportsDir: File,
        leagueId: String,
        now: Long,
    ): List<ThreeSixFiveGame> {
        val cacheFile = eventsCacheFile(sportsDir, leagueId)
        if (!cacheFile.exists()) return emptyList()
        val cachedText = runCatching { cacheFile.readText() }.getOrNull() ?: return emptyList()
        val cachedAt = cachedText.substringBefore('\n').toLongOrNull() ?: return emptyList()
        if (now - cachedAt > STALE_FALLBACK_TTL_MS) return emptyList()
        return deserializeCachedGames(cachedText)
    }

    private suspend fun loadSeasonGamesLocked(
        sportsDir: File,
        league: League,
        compId: Int,
        forceRefresh: Boolean,
    ): List<ThreeSixFiveGame> {
        val now = clockMs()
        val cacheFile = eventsCacheFile(sportsDir, league.id)
        val cachedText = runCatching { if (cacheFile.exists()) cacheFile.readText() else null }.getOrNull()
        val cachedAt = cachedText?.substringBefore('\n')?.toLongOrNull()
        val cachedGames = if (cachedText != null) deserializeCachedGames(cachedText) else emptyList()
        if (!forceRefresh && cachedAt != null && cachedGames.isNotEmpty()) {
            val hasLiveOrImminent = cachedGames.any {
                it.state == GameState.LIVE || (it.state == GameState.PRE && it.startMs in (now - 30 * MINUTE_MS)..(now + 30 * MINUTE_MS))
            }
            val ttl = if (hasLiveOrImminent) LIVE_CACHE_TTL_MS else EVENTS_CACHE_TTL_MS
            if (now - cachedAt < ttl) return cachedGames
        }

        val merged = LinkedHashMap<String, ThreeSixFiveGame>()
        val resultsPages = fetchPagedGames(resultsUrl(compId), followNext = false, followPrevious = true)
        val fixturesPages = fetchPagedGames(fixturesUrl(compId), followNext = true, followPrevious = false)
        if (resultsPages == null && fixturesPages == null) {
            return if (cachedAt != null && now - cachedAt < STALE_FALLBACK_TTL_MS) cachedGames else emptyList()
        }

        // Preserve cached side if a crawl failed completely or mid-way transiently,
        // so a partial failure never drops older played results or upcoming/postponed games.
        if (resultsPages == null) {
            cachedGames.filter { it.state == GameState.POST }.forEach { merged[it.id] = it }
        } else {
            if (!resultsPages.complete) {
                cachedGames.filter { it.state == GameState.POST }.forEach { merged[it.id] = it }
            }
            resultsPages.games.forEach { g -> merged[g.id] = g }
        }
        if (fixturesPages == null) {
            cachedGames.filter { it.state != GameState.POST }.forEach { merged[it.id] = it }
        } else {
            if (!fixturesPages.complete) {
                cachedGames.filter { it.state != GameState.POST }.forEach { merged[it.id] = it }
            }
            fixturesPages.games.forEach { g -> merged[g.id] = g }
        }

        if (merged.isNotEmpty()) {
            // 365Scores keeps superseded "Postponed" copies of a fixture under older ids
            // (verified live 2026-12-19: MC Alger-MC Oran R1 exists as two Postponed
            // records plus the played one). Collapse same round+pairing records to the
            // most advanced state so phantom postponed fixtures never list twice.
            // Only collapse when round > 0: round==0 must not merge distinct matches.
            val (withRound, noRound) = merged.values.partition { it.round > 0 }
            val deduped = withRound
                .groupBy { Triple(it.round, it.homeId, it.awayId) }
                .values
                .map { copies ->
                    copies.maxWithOrNull(
                        compareBy<ThreeSixFiveGame> {
                            when {
                                it.state == GameState.POST -> 3
                                it.state == GameState.LIVE -> 2
                                it.isPostponed -> 0
                                else -> 1
                            }
                        }.thenBy { it.startMs }
                    ) ?: copies.first()
                } + noRound
            val list = deduped.sortedBy { it.startMs }
            if (resultsPages != null && fixturesPages != null && resultsPages.complete && fixturesPages.complete) {
                writeAtomic(cacheFile, serializeCachedGames(now, list))
            }
            return list
        }
        return if (cachedAt != null && now - cachedAt < STALE_FALLBACK_TTL_MS) cachedGames else emptyList()
    }

    private suspend fun fetchPagedGames(
        firstUrl: String,
        followNext: Boolean,
        followPrevious: Boolean,
    ): PagedGamesResult? {
        val visited = HashSet<String>()
        val collected = LinkedHashMap<String, ThreeSixFiveGame>()
        var currentUrl: String? = firstUrl
        var pageCount = 0
        var anyOk = false
        var completed = true

        while (currentUrl != null && pageCount < MAX_PAGES) {
            if (!visited.add(currentUrl)) break
            pageCount++
            val body = getPaced(currentUrl)
            if (body == null) {
                completed = false
                break
            }
            anyOk = true
            val root = runCatching { JSONObject(body) }.getOrNull()
            if (root == null) {
                completed = false
                break
            }
            val gamesArr = root.optJSONArray("games")
            if (gamesArr == null) {
                completed = false
                break
            }
            for (i in 0 until gamesArr.length()) {
                val obj = gamesArr.optJSONObject(i) ?: continue
                parseGameObject(obj)?.let { collected[it.id] = it }
            }
            val paging = root.optJSONObject("paging")
            val rawNext = when {
                followNext -> paging?.optString("nextPage")?.takeIf { it.isNotBlank() && it != "null" }
                followPrevious -> paging?.optString("previousPage")?.takeIf { it.isNotBlank() && it != "null" }
                else -> null
            }
            currentUrl = normalizePageUrl(rawNext)
        }
        return if (anyOk) PagedGamesResult(collected.values.toList(), completed) else null
    }

    private fun normalizePageUrl(raw: String?): String? {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            clean.startsWith("https://") || clean.startsWith("http://") -> clean
            clean.startsWith("/") -> "https://webws.365scores.com$clean"
            else -> "https://webws.365scores.com/web/$clean"
        }
    }

    private suspend fun resolveCompetitionId(sportsDir: File, league: League): Int? {
        STATIC_COMPETITION_IDS[league.id]?.let { return it }
        return compMapMutex.withLock {
            val mapFile = compMapFile(sportsDir)
            val now = clockMs()
            val stored = readCompMap(mapFile, now)
            stored[league.id]?.let { return@withLock it }

            val discovered = if (league.id == "soccer/alg.1") {
                discoverAlgeriaLigue1Id()
            } else {
                discoverCatalogCompetitionId(sportsDir, league, now)
            }
            if (discovered != null) {
                stored[league.id] = discovered
                writeCompMap(mapFile, now, stored)
            }
            discovered
        }
    }

    private suspend fun discoverAlgeriaLigue1Id(): Int? {
        val body = getPaced("$BASE_URL/competitions/?sports=1&countryId=$ALGERIA_COUNTRY_ID&$COMMON_QUERY")
            ?: return null
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val comps = root.optJSONArray("competitions") ?: return null
        var fallbackId: Int? = null
        for (i in 0 until comps.length()) {
            val c = comps.optJSONObject(i) ?: continue
            val cid = c.optInt("id", -1).takeIf { it > 0 } ?: continue
            val name = normalizeName(c.optString("name"))
            val urlName = normalizeName(c.optString("nameForURL").replace('-', ' '))
            val hasStandings = c.optBoolean("hasStandings", false)
            if ((name == "ligue 1" || urlName == "ligue 1") && hasStandings) {
                return cid
            }
            if (fallbackId == null && (name.contains("ligue 1") || urlName.contains("ligue 1"))) {
                fallbackId = cid
            }
        }
        return fallbackId
    }

    private suspend fun discoverCatalogCompetitionId(
        sportsDir: File,
        league: League,
        now: Long,
    ): Int? {
        val catalogFile = File(baseDir(sportsDir), "competitions_soccer.json")
        val body = readFreshText(catalogFile, now, COMP_CATALOG_TTL_MS) ?: run {
            val fetched = getPaced("$BASE_URL/competitions/?sports=1&$COMMON_QUERY")
            if (fetched != null) writeAtomic(catalogFile, "$now\n$fetched")
            fetched ?: readFreshText(catalogFile, now, COMP_CATALOG_TTL_MS * 2)
        } ?: return null

        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val comps = root.optJSONArray("competitions") ?: return null
        val countries = HashMap<Int, String>()
        root.optJSONArray("countries")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optInt("id", -1)
                val name = normalizeName(o.optString("name"))
                if (id > 0 && name.isNotEmpty()) countries[id] = name
            }
        }

        val leagueCountry = expectedCountryForLeague(league.id)
        val wantNames = listOf(league.name, league.short)
            .map(::normalizeName)
            .filter { it.isNotEmpty() }
            .distinct()
        var bestId: Int? = null
        var bestScore = 0

        for (i in 0 until comps.length()) {
            val c = comps.optJSONObject(i) ?: continue
            val cid = c.optInt("id", -1).takeIf { it > 0 } ?: continue
            val cCountry = countries[c.optInt("countryId", -1)].orEmpty()
            if (leagueCountry != null && cCountry.isNotEmpty() && cCountry !in leagueCountry) {
                continue
            }
            val names = listOf(
                c.optString("name"),
                c.optString("longName"),
                c.optString("shortName"),
                c.optString("nameForURL").replace('-', ' '),
            ).map(::normalizeName).filter { it.isNotEmpty() }

            var score = 0
            for (w in wantNames) {
                if (names.any { it == w }) score = maxOf(score, 100)
                else if (names.any { it.contains(w) || w.contains(it) }) score = maxOf(score, 60)
            }
            if (score > bestScore && c.optBoolean("hasStandings", true)) {
                bestScore = score
                bestId = cid
            }
        }
        return if (bestScore >= 100) bestId else null
    }

    private suspend fun getPaced(url: String): String? {
        paceMutex.withLock {
            val now = clockMs()
            val wait = nextAllowedCallMs - now
            if (wait > 0L) sleepMs(wait)
            nextAllowedCallMs = clockMs() + minSpacingMs
        }
        val resp = transport.get(url)
        if (resp.code == 429 || resp.code in 500..599 || resp.code == -1) {
            logger("365Scores HTTP ${resp.code} for $url")
            return null
        }
        return if (resp.code in 200..299) resp.body else null
    }

    internal fun parseStandingsBody(raw: String): ThreeSixFiveStandingsSnapshot? {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val arr = root.optJSONArray("standings") ?: return null
        if (arr.length() == 0) return null

        val groups = ArrayList<ThreeSixFiveStandingsGroup>(arr.length())
        var season = ""

        for (i in 0 until arr.length()) {
            val stObj = arr.optJSONObject(i) ?: continue
            if (season.isBlank()) {
                val sn = stObj.optInt("seasonNum", 0)
                val sName = stObj.optString("seasonName").takeIf { it.isNotBlank() && it != "null" }
                season = sName ?: if (sn > 0) sn.toString() else ""
            }
            val groupName = stObj.optString("groupName")
                .ifBlank { stObj.optString("displayName") }
                .ifBlank { stObj.optString("name") }
                .ifBlank { "Table" }
            val rowsArr = stObj.optJSONArray("rows") ?: continue
            val rows = ArrayList<ThreeSixFiveStandingRow>(rowsArr.length())
            for (j in 0 until rowsArr.length()) {
                val r = rowsArr.optJSONObject(j) ?: continue
                val comp = r.optJSONObject("competitor") ?: continue
                val compId = comp.optInt("id", -1)
                val teamName = comp.optString("name").trim()
                if (compId <= 0 || teamName.isEmpty()) continue
                val shortName = comp.optString("shortName").trim().ifBlank { teamName }
                val played = r.optInt("gamePlayed", r.optInt("played", 0))
                val won = r.optInt("gamesWon", r.optInt("won", 0))
                val drawn = r.optInt("gamesEven", r.optInt("drawn", 0))
                val lost = r.optInt("gamesLost", r.optInt("lost", 0))
                val gf = r.optInt("for", r.optInt("strike", 0))
                val ga = r.optInt("against", r.optInt("surrender", 0))
                val gd = if (r.has("ratio")) r.optInt("ratio", gf - ga) else (gf - ga)
                val points = r.optInt("points", 0)
                val pos = r.optInt("position", j + 1)
                val note = r.optJSONObject("destination")?.optString("name").orEmpty()
                val formStr = parseStandingRecentForm(r)
                rows.add(
                    ThreeSixFiveStandingRow(
                        position = pos,
                        competitorId = compId,
                        teamName = teamName,
                        shortName = shortName,
                        played = played,
                        won = won,
                        drawn = drawn,
                        lost = lost,
                        gf = gf,
                        ga = ga,
                        gd = gd,
                        points = points,
                        recentForm = formStr,
                        note = note,
                    ),
                )
            }
            if (rows.isNotEmpty()) groups.add(ThreeSixFiveStandingsGroup(groupName, rows))
        }
        return if (groups.isEmpty()) null else ThreeSixFiveStandingsSnapshot(season, groups)
    }

    private fun parseStandingRecentForm(rowObj: JSONObject): String {
        val arr = rowObj.optJSONArray("recentForm") ?: return ""
        // 365Scores encodes recentForm newest-first as 1 = win, 2 = draw, 0 = loss
        // (verified live 2026-12-20 against detailedRecentForm for all 16 Algerian
        // Ligue 1 rows). Return chronological (oldest first) so it matches the
        // computed form that selectForm compares it against.
        val newestFirst = StringBuilder()
        for (i in 0 until arr.length()) {
            when (val v = arr.opt(i)) {
                is Number -> when (v.toInt()) {
                    1 -> newestFirst.append('W')
                    2 -> newestFirst.append('D')
                    0, -1 -> newestFirst.append('L')
                }
                is String -> when (v.trim().uppercase(Locale.US)) {
                    "W", "V", "1" -> newestFirst.append('W')
                    "D", "N", "2" -> newestFirst.append('D')
                    "L", "0", "-1" -> newestFirst.append('L')
                }
            }
        }
        return newestFirst.toString().reversed().takeLast(5)
    }

    internal fun parseGameObject(obj: JSONObject): ThreeSixFiveGame? {
        val id = obj.optInt("id", -1).takeIf { it > 0 }?.toString() ?: return null
        val compId = obj.optInt("competitionId", 0)
        val round = obj.optInt("roundNum", obj.optInt("round", 0))
        val startTimeRaw = obj.optString("startTime").trim()
        val startMs = parseIsoUtcMs(startTimeRaw) ?: return null
        val hasTime = !startTimeRaw.contains("T00:00:00")
        val statusGroup = obj.optInt("statusGroup", 0)
        val justEnded = obj.optBoolean("justEnded", false)
        val gameTime = obj.optDouble("gameTime", 0.0)
        val statusText = obj.optString("statusText").trim()
        val shortStatusText = obj.optString("shortStatusText").trim()
        val statusLower = "$statusText $shortStatusText".lowercase(Locale.US)

        val homeObj = obj.optJSONObject("homeCompetitor") ?: return null
        val awayObj = obj.optJSONObject("awayCompetitor") ?: return null
        val homeId = homeObj.optInt("id", -1)
        val awayId = awayObj.optInt("id", -1)
        val homeName = homeObj.optString("name").trim()
        val awayName = awayObj.optString("name").trim()
        if (homeId <= 0 || awayId <= 0 || homeName.isEmpty() || awayName.isEmpty()) return null
        val homeShort = homeObj.optString("shortName").trim().ifBlank { homeName }
        val awayShort = awayObj.optString("shortName").trim().ifBlank { awayName }

        val rawHomeScore = homeObj.optInt("score", -1)
        val rawAwayScore = awayObj.optInt("score", -1)

        val isPostponed = listOf("postponed", "ppd", "ajourn", "suspend", "cancel", "abandon").any { it in statusLower }
        val isEndedText = listOf("ended", "final", "ft", "after", "aet", "pen").any { it in statusLower }
        val isScheduledText = listOf("sched", "pre").any { it in statusLower }
        val isLiveText = listOf("live", "half", "ht", "1st", "2nd", "'").any { it in statusLower }

        val state = when {
            isPostponed -> GameState.PRE
            statusGroup == 3 -> GameState.LIVE
            statusGroup == 4 || justEnded || isEndedText -> GameState.POST
            isLiveText || gameTime > 0.0 -> GameState.LIVE
            statusGroup == 2 || isScheduledText -> GameState.PRE
            rawHomeScore >= 0 && rawAwayScore >= 0 -> GameState.POST
            else -> GameState.PRE
        }

        val homeScore = if (state != GameState.PRE && rawHomeScore >= 0) rawHomeScore else null
        val awayScore = if (state != GameState.PRE && rawAwayScore >= 0) rawAwayScore else null
        val rawStatus = when {
            isPostponed -> "PST"
            state == GameState.LIVE -> shortStatusText.ifBlank { statusText.ifBlank { "LIVE" } }
            state == GameState.POST -> shortStatusText.ifBlank { "FT" }
            else -> ""
        }
        val venue = obj.optJSONObject("venue")?.optString("name")?.takeIf { it.isNotBlank() && it != "null" }
        val groupName = obj.optString("groupName").takeIf { it.isNotBlank() && it != "null" }

        return ThreeSixFiveGame(
            id = id,
            competitionId = compId,
            round = round,
            startMs = startMs,
            hasTime = hasTime,
            state = state,
            rawStatus = rawStatus,
            isPostponed = isPostponed,
            homeId = homeId,
            homeName = homeName,
            homeShortName = homeShort,
            homeScore = homeScore,
            awayId = awayId,
            awayName = awayName,
            awayShortName = awayShort,
            awayScore = awayScore,
            venue = venue,
            groupName = groupName,
        )
    }

    internal data class RosterEntry(
        val tsdbId: String,
        val name: String,
        val badgeUrl: String?,
    )

    private fun mergeKnownRoster(
        sportsDir: File,
        league: League,
        followedTeams: List<FollowedTeam>,
        cachedTsdbRoster: List<TsdbRosterTeam>,
    ): List<RosterEntry> {
        val out = LinkedHashMap<String, RosterEntry>()
        for (ft in followedTeams) {
            if (ft.leagueId == league.id && ft.teamId.isNotBlank() && !ft.teamId.startsWith("365:")) {
                out.putIfAbsent(ft.teamId, RosterEntry(ft.teamId, ft.name, ft.logo))
            }
        }
        for (r in cachedTsdbRoster) {
            if (r.teamId.isNotBlank() && !r.teamId.startsWith("365:")) {
                out.putIfAbsent(r.teamId, RosterEntry(r.teamId, r.name, r.badgeUrl))
            }
        }
        // Also inspect any locally stored tsdb_rounds index/rounds on disk (zero network).
        val roundsRoot = File(sportsDir, "tsdb_rounds")
        val safeLeague = league.id.replace(Regex("[^a-zA-Z0-9._-]+"), "_").trim('_').ifEmpty { "league" }
        val leagueRoundsDir = File(File(roundsRoot, "rounds"), safeLeague)
        if (leagueRoundsDir.isDirectory) {
            val latestFile = leagueRoundsDir.listFiles()?.filter { it.isFile && it.name.endsWith(".json") }
                ?.maxByOrNull { it.lastModified() }
            if (latestFile != null) {
                runCatching {
                    val root = JSONObject(latestFile.readText())
                    val roundsObj = root.optJSONObject("rounds") ?: return@runCatching
                    val keys = roundsObj.keys()
                    while (keys.hasNext()) {
                        val rObj = roundsObj.optJSONObject(keys.next()) ?: continue
                        val evs = rObj.optJSONArray("events") ?: continue
                        for (i in 0 until evs.length()) {
                            val ev = evs.optJSONObject(i) ?: continue
                            val hid = ev.optString("idHomeTeam")
                            val hName = ev.optString("strHomeTeam")
                            val hBadge = ev.optString("homeBadge").takeIf { it.isNotBlank() && it != "null" }
                            if (hid.isNotBlank() && !hid.startsWith("365:") && hName.isNotBlank()) {
                                out.putIfAbsent(hid, RosterEntry(hid, hName, hBadge))
                            }
                            val aid = ev.optString("idAwayTeam")
                            val aName = ev.optString("strAwayTeam")
                            val aBadge = ev.optString("awayBadge").takeIf { it.isNotBlank() && it != "null" }
                            if (aid.isNotBlank() && !aid.startsWith("365:") && aName.isNotBlank()) {
                                out.putIfAbsent(aid, RosterEntry(aid, aName, aBadge))
                            }
                        }
                    }
                }
            }
        }
        return out.values.toList()
    }

    internal fun resolveTeamIdentity(
        league: League,
        competitorId: Int,
        name: String,
        shortName: String,
        roster: List<RosterEntry>,
    ): TeamInfo {
        val threeSixFiveCrest = competitorCrestUrl(competitorId)
        var best: RosterEntry? = null
        var bestRank = 0
        var tied = false
        for (entry in roster) {
            val d = TeamLogoMatcher.decide(
                TeamLogoMatcher.Universe.CLUB,
                listOf(name, shortName),
                listOf(entry.name),
            )
            if (!d.accepted) continue
            if (d.rank > bestRank) {
                bestRank = d.rank
                best = entry
                tied = false
            } else if (d.rank == bestRank && entry.tsdbId != best?.tsdbId) {
                tied = true
            }
        }
        val matched = if (!tied) best else null
        val id = matched?.tsdbId ?: "365:$competitorId"
        val logo = matched?.badgeUrl?.takeIf { it.isNotBlank() } ?: threeSixFiveCrest
        return TeamInfo(
            leagueId = league.id,
            id = id,
            name = name,
            fullName = name,
            abbr = clubAbbr(shortName.ifBlank { name }),
            location = null,
            color = null,
            altColor = null,
            logo = logo,
        )
    }

    private fun toRoundEvent(
        league: League,
        season: String,
        g: ThreeSixFiveGame,
        roster: List<RosterEntry>,
    ): TsdbRoundEvent {
        val home = resolveTeamIdentity(league, g.homeId, g.homeName, g.homeShortName, roster)
        val away = resolveTeamIdentity(league, g.awayId, g.awayName, g.awayShortName, roster)
        val normStatus = when {
            g.isPostponed -> TsdbMatchStatus.PST
            g.state == GameState.POST -> TsdbMatchStatus.FT
            else -> TsdbMatchStatus.NS
        }
        val utc = TimeZone.getTimeZone("UTC")
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = utc }.format(Date(g.startMs))
        val timeStr = if (g.hasTime) SimpleDateFormat("HH:mm:ss", Locale.US).apply { timeZone = utc }.format(Date(g.startMs)) else ""
        return TsdbRoundEvent(
            idEvent = "365_${g.id}",
            idLeague = league.tsdbId ?: league.id,
            strSeason = season,
            intRound = g.round,
            dateEvent = dateStr,
            strTime = timeStr,
            strTimestamp = "${dateStr}T${timeStr.ifBlank { "00:00:00" }}Z",
            startMs = g.startMs,
            hasTime = g.hasTime,
            rawStatus = g.rawStatus,
            normalizedStatus = normStatus,
            isVoid = g.isPostponed,
            isLive = g.state == GameState.LIVE,
            idHomeTeam = home.id,
            strHomeTeam = g.homeName,
            homeBadge = home.logo,
            idAwayTeam = away.id,
            strAwayTeam = g.awayName,
            awayBadge = away.logo,
            homeScore = g.homeScore,
            awayScore = g.awayScore,
            strVenue = g.venue,
            strGroup = g.groupName,
        )
    }

    private fun toSportsEvent(
        league: League,
        g: ThreeSixFiveGame,
        roster: List<RosterEntry>,
    ): SportsEvent {
        val homeTeam = resolveTeamIdentity(league, g.homeId, g.homeName, g.homeShortName, roster)
        val awayTeam = resolveTeamIdentity(league, g.awayId, g.awayName, g.awayShortName, roster)
        val homeWinner = g.state == GameState.POST && g.homeScore != null && g.awayScore != null && g.homeScore > g.awayScore
        val awayWinner = g.state == GameState.POST && g.homeScore != null && g.awayScore != null && g.awayScore > g.homeScore
        val subtitle = listOfNotNull(
            g.round.takeIf { it > 0 }?.let { "Round $it" },
            g.venue,
        ).joinToString(" · ").ifBlank { null }
        val status = when {
            g.isPostponed -> "PST"
            g.state == GameState.LIVE -> g.rawStatus.ifBlank { "LIVE" }
            g.state == GameState.POST -> g.rawStatus.ifBlank { "FT" }
            else -> null
        }
        return SportsEvent(
            id = "365:${g.id}",
            leagueId = league.id,
            startMs = g.startMs,
            hasTime = g.hasTime,
            state = g.state,
            title = "${g.homeName} vs ${g.awayName}",
            subtitle = subtitle,
            status = status,
            away = Side(
                awayTeam,
                if (g.state != GameState.PRE) g.awayScore?.toString() else null,
                null,
                awayWinner,
                home = false,
            ),
            home = Side(
                homeTeam,
                if (g.state != GameState.PRE) g.homeScore?.toString() else null,
                null,
                homeWinner,
                home = true,
            ),
        )
    }

    // ------------------------------------------------------------------ disk cache helpers

    private fun baseDir(sportsDir: File): File = File(sportsDir, "365")

    private fun safe(id: String): String =
        id.replace(Regex("[^a-zA-Z0-9._-]+"), "_").trim('_').ifEmpty { "league" }

    private fun standingsCacheFile(sportsDir: File, leagueId: String): File =
        File(baseDir(sportsDir), "standings_${safe(leagueId)}.json")

    private fun eventsCacheFile(sportsDir: File, leagueId: String): File =
        File(baseDir(sportsDir), "events_${safe(leagueId)}.json")

    private fun compMapFile(sportsDir: File): File =
        File(baseDir(sportsDir), "comp_map.json")

    private fun readFreshText(file: File, now: Long, maxAgeMs: Long): String? {
        if (!file.exists()) return null
        val raw = runCatching { file.readText() }.getOrNull() ?: return null
        val nl = raw.indexOf('\n')
        if (nl <= 0) return null
        val at = raw.substring(0, nl).toLongOrNull() ?: return null
        if (now - at > maxAgeMs) return null
        return raw.substring(nl + 1).takeIf { it.isNotBlank() }
    }

    private fun readCompMap(file: File, now: Long): MutableMap<String, Int> {
        val out = LinkedHashMap<String, Int>()
        val text = readFreshText(file, now, COMP_MAP_TTL_MS) ?: return out
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return out
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.optInt(k, -1)
            if (v > 0) out[k] = v
        }
        return out
    }

    private fun writeCompMap(file: File, now: Long, map: Map<String, Int>) {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        writeAtomic(file, "$now\n${obj}")
    }

    private fun serializeCachedGames(now: Long, games: List<ThreeSixFiveGame>): String {
        val arr = JSONArray()
        for (g in games) {
            arr.put(
                JSONObject()
                    .put("id", g.id)
                    .put("cid", g.competitionId)
                    .put("r", g.round)
                    .put("ms", g.startMs)
                    .put("ht", g.hasTime)
                    .put("st", g.state.name)
                    .put("rs", g.rawStatus)
                    .put("pst", g.isPostponed)
                    .put("hid", g.homeId)
                    .put("hn", g.homeName)
                    .put("hsn", g.homeShortName)
                    .put("hs", g.homeScore ?: JSONObject.NULL)
                    .put("aid", g.awayId)
                    .put("an", g.awayName)
                    .put("asn", g.awayShortName)
                    .put("as", g.awayScore ?: JSONObject.NULL)
                    .put("v", g.venue ?: JSONObject.NULL)
                    .put("g", g.groupName ?: JSONObject.NULL),
            )
        }
        return "$now\n${arr}"
    }

    private fun deserializeCachedGames(raw: String?): List<ThreeSixFiveGame> {
        if (raw.isNullOrBlank()) return emptyList()
        val nl = raw.indexOf('\n')
        if (nl <= 0) return emptyList()
        val arr = runCatching { JSONArray(raw.substring(nl + 1)) }.getOrNull() ?: return emptyList()
        val out = ArrayList<ThreeSixFiveGame>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val state = runCatching { GameState.valueOf(o.optString("st")) }.getOrDefault(GameState.PRE)
            out.add(
                ThreeSixFiveGame(
                    id = o.optString("id"),
                    competitionId = o.optInt("cid", 0),
                    round = o.optInt("r", 0),
                    startMs = o.optLong("ms", 0L),
                    hasTime = o.optBoolean("ht", true),
                    state = state,
                    rawStatus = o.optString("rs"),
                    isPostponed = o.optBoolean("pst", false),
                    homeId = o.optInt("hid", 0),
                    homeName = o.optString("hn"),
                    homeShortName = o.optString("hsn"),
                    homeScore = if (o.isNull("hs")) null else o.optInt("hs"),
                    awayId = o.optInt("aid", 0),
                    awayName = o.optString("an"),
                    awayShortName = o.optString("asn"),
                    awayScore = if (o.isNull("as")) null else o.optInt("as"),
                    venue = o.optString("v").takeIf { it.isNotBlank() && it != "null" },
                    groupName = o.optString("g").takeIf { it.isNotBlank() && it != "null" },
                ),
            )
        }
        return out
    }

    private fun writeAtomic(target: File, content: String) {
        runCatching {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(content)
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        }
    }

    // ------------------------------------------------------------------ formatting & URLs

    private fun standingsUrl(compId: Int): String =
        "$BASE_URL/standings/?competitions=$compId&$COMMON_QUERY"

    private fun fixturesUrl(compId: Int): String =
        "$BASE_URL/games/fixtures/?competitions=$compId&$COMMON_QUERY"

    private fun resultsUrl(compId: Int): String =
        "$BASE_URL/games/results/?competitions=$compId&$COMMON_QUERY"

    private fun competitorCrestUrl(competitorId: Int): String =
        "https://imagecache.365scores.com/image/upload/f_png,w_256,h_256,c_limit,q_auto:eco/v1/Competitors/$competitorId"

    private fun inferSeason(games: List<ThreeSixFiveGame>, now: Long): String {
        val ms = games.maxOfOrNull { it.startMs } ?: now
        val cal = java.util.Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = ms }
        val y = cal.get(java.util.Calendar.YEAR)
        val m = cal.get(java.util.Calendar.MONTH)
        return if (m >= java.util.Calendar.JULY) "$y-${y + 1}" else "${y - 1}-$y"
    }

    private fun parseIsoUtcMs(raw: String): Long? {
        if (raw.isBlank() || raw == "null") return null
        val noFrac = raw.replace(Regex("\\.\\d+"), "")
        val normalized = when {
            noFrac.endsWith("Z") -> noFrac.dropLast(1) + "+0000"
            noFrac.matches(Regex(".*[+-]\\d{2}:\\d{2}$")) ->
                noFrac.substring(0, noFrac.length - 3) + noFrac.substring(noFrac.length - 2)
            else -> "${noFrac}+0000"
        }
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).parse(normalized)?.time
        }.getOrNull()
    }

    private fun normalizeName(s: String): String {
        val folded = s.lowercase(Locale.ROOT)
            .replace("ø", "o").replace("æ", "ae").replace("œ", "oe")
            .replace("ß", "ss").replace("ł", "l").replace("đ", "d").replace("ı", "i")
        return Normalizer.normalize(folded, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
    }

    private fun clubAbbr(name: String): String {
        val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size >= 2) {
            val first = words[0].uppercase(Locale.US)
            if (first.length in 2..4 && first.all { it.isLetter() } &&
                first !in setOf("THE", "CLUB", "REAL", "SPORT", "UNION")
            ) {
                val tail = words.drop(1)
                    .mapNotNull { it.firstOrNull { ch -> ch.isLetter() }?.uppercaseChar() }
                    .joinToString("")
                return (first + tail).take(4)
            }
            val initials = words.mapNotNull { it.firstOrNull { ch -> ch.isLetterOrDigit() }?.uppercaseChar() }
                .joinToString("")
            if (initials.length >= 2) return initials.take(4)
        }
        return name.filter { it.isLetterOrDigit() }.take(3).uppercase(Locale.US).ifBlank { "CLB" }
    }

    private fun expectedCountryForLeague(leagueId: String): Set<String>? {
        val code = leagueId.substringAfter('/', "").substringBefore('.').lowercase(Locale.US)
        return COUNTRY_BY_CODE[code]
    }

    companion object {
        /** Verified 365Scores competition badge URL for leagues in [STATIC_COMPETITION_IDS], or null. */
        fun competitionLogoUrl(leagueId: String): String? =
            STATIC_COMPETITION_IDS[leagueId]?.let { compId ->
                "https://imagecache.365scores.com/image/upload/f_png,w_256,h_256,c_limit,q_auto:eco/v1/Competitions/$compId"
            }

        private const val BASE_URL = "https://webws.365scores.com/web"
        private const val COMMON_QUERY = "appTypeId=5&langId=1&timezoneName=UTC&userCountryId=-1"
        private const val ALGERIA_COUNTRY_ID = 139
        private const val MAX_PAGES = 30
        private const val DEFAULT_MIN_SPACING_MS = 400L
        private const val MINUTE_MS = 60_000L
        private const val LIVE_CACHE_TTL_MS = 2 * MINUTE_MS
        private const val EVENTS_CACHE_TTL_MS = 15 * MINUTE_MS
        private const val STANDINGS_CACHE_TTL_MS = 15 * MINUTE_MS
        private const val STALE_FALLBACK_TTL_MS = 6 * 60 * MINUTE_MS
        private const val COMP_MAP_TTL_MS = 14L * 24 * 60 * MINUTE_MS
        private const val COMP_CATALOG_TTL_MS = 7L * 24 * 60 * MINUTE_MS

        private val H2H_FIRST_LEAGUES = setOf("soccer/alg.1")
        private val CAF_LEAGUE_IDS = setOf("soccer/caf.confed", "soccer/caf.champions")

        private val STATIC_COMPETITION_IDS = mapOf(
            "soccer/alg.1" to 560,
            "soccer/caf.confed" to 627,
            "soccer/caf.champions" to 624,
            "soccer/egy.1" to 552,
            "soccer/mar.1" to 557,
            "soccer/ksa.1" to 649,
            "soccer/eng.1" to 7,
            "soccer/esp.1" to 11,
            "soccer/fra.1" to 35,
            "soccer/ger.1" to 25,
            "soccer/ita.1" to 17,
            "soccer/uefa.champions" to 572,
            "soccer/esp.supercopa" to 15,
            "soccer/ita.supercoppa" to 23,
            "soccer/ger.supercup" to 32,
            "soccer/fra.supercup" to 40,
            "soccer/por.supertaca" to 77,
            "soccer/ned.supercup" to 60,
            "soccer/bel.super_cup" to 6152,
            "soccer/tur.super_cup" to 82,
            "soccer/rus.super_cup" to 93,
            "soccer/caf.super_cup" to 5581,
            "soccer/alg.super_cup" to 6165,
            "soccer/egy.super_cup" to 5595,
            "soccer/tun.super_cup" to 5596,
            "soccer/ksa.super_cup" to 6164,
            "soccer/uae.super_cup" to 5447,
            "soccer/arg.supercopa" to 5433,
            "soccer/mex.super_cup" to 6263,
            "soccer/bra.supercopa" to 7284,
            "soccer/cze.super_cup" to 460,
            "soccer/den.super_cup" to 581,
            "soccer/swe.super_cup" to 125,
            "soccer/nor.super_cup" to 130,
            "soccer/pol.super_cup" to 156,
            "soccer/cro.super_cup" to 464,
            "soccer/rou.super_cup" to 463,
            "soccer/ukr.super_cup" to 26,
            "soccer/ind.super_cup" to 7045,
            "soccer/chn.super_cup" to 5087,
            "soccer/irn.super_cup" to 6802,
            "soccer/egy.cup" to 553,
            "soccer/bra.copa_nordeste" to 6007,
            "soccer/bra.w.1" to 6223,
            "soccer/uae.1" to 549,
            "soccer/egy.league_cup" to 7808,
            "soccer/ksa.2" to 5502,
            "soccer/egy.2" to 6994,
            "soccer/qat.1" to 408,
            "soccer/alg.cup" to 558,
            "soccer/tur.cup" to 80,
            "soccer/rus.cup" to 91,
            "soccer/mar.2" to 5651,
            "soccer/uae.presidents_cup" to 6346,
            "soccer/por.2" to 74,
            "soccer/cro.1" to 158,
            "soccer/pol.1" to 153,
            "soccer/bel.cup" to 100,
            "soccer/nor.2" to 132,
            "soccer/cze.1" to 117,
            "soccer/irn.1" to 561,
            "soccer/gre.cup" to 87,
            "soccer/tur.2" to 81,
            "soccer/ger.3" to 34,
            "soccer/kor.1" to 618,
            "soccer/qat.cup" to 5832,
            "soccer/nga.1" to 405,
            "soccer/bel.2" to 6142,
            "soccer/qat.amir_cup" to 6242,
            "soccer/jpn.2" to 148,
            "soccer/den.cup" to 121,
            "soccer/swe.cup" to 124,
            "soccer/chn.cup" to 5510,
            "soccer/fra.3" to 357,
            "soccer/tun.2" to 555,
            "soccer/sui.2" to 96,
            "soccer/qat.2" to 5831,
            "soccer/aut.2" to 112,
            "soccer/wal.1" to 5577,
            "soccer/aut.cup" to 356,
            "soccer/ukr.cup" to 355,
            "soccer/jpn.cup" to 149,
            "soccer/cro.cup" to 159,
            "soccer/rsa.cup" to 5084,
            "soccer/irn.cup" to 5816,
            "soccer/rou.cup" to 387,
            "soccer/ita.coppa_serie_c" to 6315,
            "soccer/gre.2" to 86,
            "soccer/cmr.1" to 5621,
            "soccer/arg.w.1" to 6224,
            "soccer/ger.w.1" to 6215,
            "soccer/esp.copa_catalunya" to 6279,
            "soccer/mex.campeon_campeones" to 6264,
            "soccer/aus.cup" to 6193,
            "soccer/cze.cup" to 363,
            "soccer/ita.w.1" to 6222,
            "soccer/swe.2" to 123,
            "soccer/esp.copa_federacion" to 6856,
            "soccer/nor.cup" to 133,
            "soccer/wal.cup" to 5578,
            "soccer/rsa.mtn8" to 5821,
            "soccer/ger.w.cup" to 6862,
            "soccer/arg.trofeo_campeones" to 7285,
            "soccer/esp.w.supercopa" to 7632,
            "soccer/swe.w.1" to 6219,
            "soccer/qat.qsl_cup" to 7653,
            "soccer/usa.nwsl_challenge" to 7557,
            "soccer/sui.1" to 95,
            "soccer/rou.1" to 136,
            "soccer/ukr.1" to 129,
            "soccer/tun.1" to 554,
            "soccer/sen.1" to 7700,
            "soccer/tun.cup" to 5558,
        )

        private val COUNTRY_BY_CODE = mapOf(
            "alg" to setOf("algeria"),
            "mar" to setOf("morocco"),
            "tun" to setOf("tunisia"),
            "egy" to setOf("egypt"),
            "rsa" to setOf("south africa"),
            "ksa" to setOf("saudi arabia"),
            "eng" to setOf("england"),
            "sco" to setOf("scotland"),
            "esp" to setOf("spain"),
            "ita" to setOf("italy"),
            "ger" to setOf("germany"),
            "fra" to setOf("france"),
            "por" to setOf("portugal"),
            "ned" to setOf("netherlands"),
            "bel" to setOf("belgium"),
            "tur" to setOf("turkey", "turkiye"),
            "bra" to setOf("brazil"),
            "arg" to setOf("argentina"),
            "mex" to setOf("mexico"),
            "usa" to setOf("united states", "usa"),
            "uae" to setOf("united arab emirates", "uae"),
            "cze" to setOf("czechia", "czech republic"),
            "den" to setOf("denmark"),
            "swe" to setOf("sweden"),
            "nor" to setOf("norway"),
            "pol" to setOf("poland"),
            "cro" to setOf("croatia"),
            "rou" to setOf("romania"),
            "ukr" to setOf("ukraine"),
            "ind" to setOf("india"),
            "chn" to setOf("china"),
            "irn" to setOf("iran"),
            "qat" to setOf("qatar"),
            "kor" to setOf("south korea", "korea republic"),
            "nga" to setOf("nigeria"),
            "wal" to setOf("wales"),
            "cmr" to setOf("cameroon"),
            "sui" to setOf("switzerland"),
            "aut" to setOf("austria"),
            "gre" to setOf("greece"),
            "rus" to setOf("russia"),
            "jpn" to setOf("japan"),
            "aus" to setOf("australia"),
            "sen" to setOf("senegal"),
        )

        fun defaultTransport(): ThreeSixFiveTransport {
            val http = ForkHttp.builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .build()
            return OkHttpThreeSixFiveTransport(http)
        }
    }
}
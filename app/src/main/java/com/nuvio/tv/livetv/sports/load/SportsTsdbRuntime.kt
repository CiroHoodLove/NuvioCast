package com.nuvio.tv.livetv.sports.load

import android.content.Context
import com.nuvio.tv.livetv.data.ForkHttp
import com.nuvio.tv.livetv.model.LiveTvLoadReport
import com.nuvio.tv.livetv.sports.FollowedTeam
import com.nuvio.tv.livetv.sports.GameState
import com.nuvio.tv.livetv.sports.League
import com.nuvio.tv.livetv.sports.Side
import com.nuvio.tv.livetv.sports.SportsCatalog
import com.nuvio.tv.livetv.sports.SportsEvent
import com.nuvio.tv.livetv.sports.SportsPosters
import com.nuvio.tv.livetv.sports.SportsTsdbTable
import com.nuvio.tv.livetv.sports.TeamInfo
import com.nuvio.tv.livetv.sports.TeamLogoMatcher
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Runtime wiring for primary 365Scores data ([threeSixFive]), plus L3 (TsdbClient + shared
 * 3s+25% TsdbLimiter) and L4 (TsdbRoundStore + flag + scope-exact shadow comparison) fallback.
 */
object SportsTsdbRuntime {

    /** Feature flag for L4 round-built tables; default is SHADOW on TSDB fallback. */
    @Volatile
    var tableMode: TsdbRoundStoreMode = TsdbRoundStoreMode.SHADOW

    /** Feature flag for L4 round-built fixtures; default is SHADOW on TSDB fallback until 3 consecutive exact MATCH syncs. */
    @Volatile
    var fixturesMode: TsdbRoundStoreMode = TsdbRoundStoreMode.SHADOW

    /** Legacy combined L4 flag kept for existing callers; writes update both [tableMode] and [fixturesMode]. */
    var mode: TsdbRoundStoreMode
        get() = tableMode
        set(value) {
            tableMode = value
            fixturesMode = value
        }

    /**
     * Identity-layer hook for resolving a team's TSDB id without invoking
     * searchteams.php from SportsRepository. Wired to the .41 identity layer:
     * seed/store-verified TSDB ids only (never a name search).
     */
    @Volatile
    var identityTsdbIdLookup: ((Context, TeamInfo) -> String?)? = { ctx, team ->
        SportsIdentityRuntime.resolveTeam(ctx, team).tsdbId
    }

    private val http: OkHttpClient by lazy {
        ForkHttp.builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    val limiter: TsdbLimiter by lazy { TsdbLimiter() }

    val client: TsdbClient by lazy {
        TsdbClient(
            transport = OkHttpTsdbTransport(http),
            limiter = limiter,
            shadowObserver = { msg ->
                runCatching { android.util.Log.d("TsdbClient", msg) }
            },
        )
    }

    val threeSixFive: SportsThreeSixFiveSource by lazy {
        SportsThreeSixFiveSource()
    }

    private val storeLock = Any()
    private var cachedDir: File? = null
    private var cachedStore: TsdbRoundStore? = null

    fun roundStore(sportsDir: File): TsdbRoundStore {
        val root = File(sportsDir, "tsdb_rounds")
        synchronized(storeLock) {
            if (cachedStore == null || cachedDir != root) {
                cachedDir = root
                cachedStore = TsdbRoundStore(
                    rootDir = root,
                    client = client,
                    logger = { msg -> LiveTvLoadReport.add(msg) },
                )
            }
            return cachedStore!!
        }
    }

    /**
     * Fetches league table JSON:
     * - Covered leagues go ACTIVE directly via [threeSixFive] (complete official table +
     *   chronological Last 5 form + Algerian H2H-first tiebreak).
     * - Uncovered leagues or failures fall back to TSDB ([tableMode]: OFF / SHADOW / ACTIVE),
     *   never returning a PARTIAL stub.
     */
    suspend fun fetchStandingsJson(
        sportsDir: File,
        league: League,
        followedTeams: List<FollowedTeam> = emptyList(),
    ): String? {
        if (threeSixFive.supports(league)) {
            val threeSixFiveJson = runCatching {
                threeSixFive.fetchStandingsJson(sportsDir, league, followedTeams)
            }.getOrNull()
            if (threeSixFiveJson != null && !SportsTsdbTable.isIncompleteJson(threeSixFiveJson)) {
                return threeSixFiveJson
            }
        }

        val tsdbId = league.tsdbId ?: return SportsTsdbTable.fetch(league)
        val currentMode = tableMode
        if (currentMode == TsdbRoundStoreMode.OFF) {
            return SportsTsdbTable.fetch(league)
        }

        val apiKey = SportsPosters.apiKeyForLogos()
        val store = roundStore(sportsDir)

        if (currentMode == TsdbRoundStoreMode.SHADOW) {
            val legacyJson = SportsTsdbTable.fetch(league)
            runCatching {
                val synced = store.syncLeague(league.id, tsdbId, apiKey)
                synced?.let { registerRosterFromRounds(league, it.roster) }
                val report = TsdbShadowComparator.compareTable(league.id, legacyJson, synced?.table)
                if (!report.matchesExactly) {
                    LiveTvLoadReport.add(
                        "L4 table shadow diff [${league.id}]: ${report.diffs.take(4).joinToString("; ")}"
                    )
                }
            }
            return legacyJson
        }

        // ACTIVE mode
        val synced = runCatching { store.syncLeague(league.id, tsdbId, apiKey) }.getOrNull()
        if (synced != null) {
            registerRosterFromRounds(league, synced.roster)
            val table = synced.table
            if (table != null) {
                // Never display PARTIAL tables or bypass L4 backfill pacing via legacy lookuptable/computedTable.
                return TsdbRoundTableBuilder.toStandingsJsonString(table, synced.lastCompleteTable)
            }
        }
        return SportsTsdbTable.fetch(league)
    }

    /**
     * Fetches league events across ALL rounds:
     * - Covered leagues go ACTIVE directly via [threeSixFive] (all fixtures/results including
     *   postponed matches from all rounds, never a recent-rounds window).
     * - Uncovered leagues or failures fall back to TSDB ([fixturesMode]), with scope-exact
     *   shadow comparison when [fixturesMode] is SHADOW.
     */
    suspend fun fetchLeagueEvents(
        sportsDir: File,
        league: League,
        followedTeams: List<FollowedTeam> = emptyList(),
    ): List<SportsEvent> {
        if (threeSixFive.supports(league)) {
            val threeSixFiveEvents = runCatching {
                threeSixFive.fetchLeagueEvents(sportsDir, league, followedTeams)
            }.getOrDefault(emptyList())
            if (threeSixFiveEvents.isNotEmpty()) {
                return threeSixFiveEvents
            }
        }

        val tsdbId = league.tsdbId ?: return SportsTsdbTable.events(league)
        val currentMode = fixturesMode
        if (currentMode == TsdbRoundStoreMode.OFF) {
            return SportsTsdbTable.events(league)
        }

        val apiKey = SportsPosters.apiKeyForLogos()
        val store = roundStore(sportsDir)

        if (currentMode == TsdbRoundStoreMode.SHADOW) {
            val legacyEvents = SportsTsdbTable.events(league)
            runCatching {
                val synced = store.syncLeague(league.id, tsdbId, apiKey)
                val (scopedLegacy, scopedWindow) = scopeExactForShadow(legacyEvents, synced?.fixturesWindow)
                val extraPostponed = (synced?.fixturesWindow?.postponed.orEmpty().size -
                    scopedWindow?.postponed.orEmpty().size).coerceAtLeast(0)
                if (extraPostponed > 0) {
                    LiveTvLoadReport.add(
                        "L4 fixtures [${league.id}]: $extraPostponed HOLE-round postponed fixture(s) outside legacy scope"
                    )
                }
                val legacyIds = scopedLegacy.mapTo(HashSet()) { it.id }
                val legacyPst = scopedLegacy.count { it.status.equals("PST", ignoreCase = true) }
                val report = TsdbShadowComparator.compareFixtures(
                    leagueId = league.id,
                    legacyEventIds = legacyIds,
                    legacyPstCount = legacyPst,
                    window = scopedWindow,
                )
                if (!report.matchesExactly) {
                    LiveTvLoadReport.add(
                        "L4 fixtures shadow diff [${league.id}]: ${report.diffs.take(4).joinToString("; ")}"
                    )
                } else {
                    // ACTIVE flip criterion (fixtures): exact shadow match on three
                    // consecutive syncs over the overlapping round scope.
                    LiveTvLoadReport.add("L4 fixtures shadow MATCH [${league.id}]")
                }
            }
            return legacyEvents
        }

        // ACTIVE mode
        val synced = runCatching { store.syncLeague(league.id, tsdbId, apiKey) }.getOrNull()
        val window = synced?.fixturesWindow
        if (window != null && !window.isPartialSource && window.allEvents.isNotEmpty()) {
            return toSportsEvents(league, window)
        }
        return SportsTsdbTable.events(league)
    }

    /**
     * Fetches CAF Champions League / Confederation Cup fixtures from 365Scores so
     * [SportsRepository] can replace ESPN placeholder dates across all rounds.
     */
    suspend fun fetchCafFixtures(
        sportsDir: File,
        leagueId: String,
    ): List<ThreeSixFiveCafFixture> = runCatching {
        threeSixFive.fetchCafFixtures(sportsDir, leagueId)
    }.getOrDefault(emptyList())

    /**
     * Aligns [legacyEvents] and [window] to the same round scope before calling
     * [TsdbShadowComparator.compareFixtures] so HOLE-round postponed fixtures outside
     * legacy's recent-rounds fetch (and rounds outside legacy's window) do not poison
     * the 3-MATCH shadow gate.
     */
    internal fun scopeExactForShadow(
        legacyEvents: List<SportsEvent>,
        window: TsdbFixturesWindow?,
    ): Pair<List<SportsEvent>, TsdbFixturesWindow?> {
        if (window == null) return legacyEvents to null
        val legacyIds = legacyEvents.mapTo(HashSet()) { it.id }
        val legacyRounds = legacyEvents.mapNotNull(::extractRoundFromSubtitle).toSet()
        val windowCoreRounds = (window.upcoming + window.recentResults)
            .mapNotNull { it.intRound.takeIf { r -> r > 0 } }
            .toSet()

        if (legacyRounds.isNotEmpty() && windowCoreRounds.isNotEmpty()) {
            val overlap = legacyRounds intersect windowCoreRounds
            val scopedRounds = if (overlap.isNotEmpty()) overlap else windowCoreRounds
            val scopedLegacy = legacyEvents.filter { ev ->
                val r = extractRoundFromSubtitle(ev)
                r == null || r in scopedRounds
            }
            val scopedWindow = TsdbFixturesWindow(
                leagueId = window.leagueId,
                season = window.season,
                openRound = window.openRound,
                isPartialSource = window.isPartialSource,
                upcoming = window.upcoming.filter { it.intRound <= 0 || it.intRound in scopedRounds },
                recentResults = window.recentResults.filter { it.intRound <= 0 || it.intRound in scopedRounds },
                postponed = window.postponed.filter {
                    it.intRound in scopedRounds || "tsdb:${it.idEvent}" in legacyIds
                },
            )
            return scopedLegacy to scopedWindow
        }

        // Fallback when legacy subtitles lack round numbers: exclude HOLE-round postponed
        // events that legacy's narrow recent-rounds fetch never requested.
        val scopedWindow = TsdbFixturesWindow(
            leagueId = window.leagueId,
            season = window.season,
            openRound = window.openRound,
            isPartialSource = window.isPartialSource,
            upcoming = window.upcoming,
            recentResults = window.recentResults,
            postponed = window.postponed.filter { "tsdb:${it.idEvent}" in legacyIds },
        )
        return legacyEvents to scopedWindow
    }

    private fun extractRoundFromSubtitle(ev: SportsEvent): Int? {
        val sub = ev.subtitle ?: return null
        return ROUND_REGEX.find(sub)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    private val ROUND_REGEX = Regex("\\bRound\\s+(\\d+)\\b", RegexOption.IGNORE_CASE)

    /**
     * Registers round-event roster badges with the crest registry (ROSTER precedence,
     * membership-filtered to the round-proven team set). Round-robin leagues are clubs
     * by format, so no identity-store read is needed here.
     */
    fun registerRosterFromRounds(
        league: League,
        roster: List<TsdbRosterTeam>,
    ) {
        if (roster.isEmpty()) return
        val memberIds = roster.mapTo(HashSet()) { it.teamId }
        val entries = roster.map { r ->
            RosterTeamBadge(
                tsdbId = r.teamId,
                name = r.name,
                country = null,
                badgeUrl = r.badgeUrl,
                kind = TeamKind.CLUB,
            )
        }
        SportsIdentityRuntime.urlRegistry.putFromRoster(entries, memberIds)
    }

    /** ESPN leagues whose clubs' crests live on TheSportsDB (ESPN carries ~2/16 CAF logos). */
    private val CAF_TSDB_LEAGUE_IDS = mapOf(
        "soccer/caf.confed" to "5057",
        "soccer/caf.champions" to "4720",
    )

    /**
     * Harvests every club badge for a CAF table from TSDB round events (one sync,
     * badges ride free in the round responses) and bridges each ESPN row identity
     * to its TSDB id through the wall-safe matcher (CLUB universe, miss beats a
     * wrong crest). After the bridge the crest fetcher resolves each row with a
     * single image GET at 250 ms start spacing instead of a 2 s-paced searchteams
     * chain per club. Returns how many rows were bridged.
     */
    suspend fun harvestCafBadges(
        context: Context,
        sportsDir: File,
        league: League,
        rowTeams: List<TeamInfo>,
    ): Int {
        val tsdbLeagueId = CAF_TSDB_LEAGUE_IDS[league.id] ?: return 0
        val store = roundStore(sportsDir)
        // Design call (b) pacing: 10-call cycle budget (<=2 index/next + 8
        // backfill rounds), free anchor/season badges first, group rounds
        // ordered ahead of the rest, stop at 16/16 badge coverage.
        val synced = runCatching {
            store.syncLeague(
                leagueId = league.id,
                tsdbLeagueId = tsdbLeagueId,
                apiKey = SportsPosters.apiKeyForLogos(),
                maxBackfillRounds = 8,
                priorityTeamNames = rowTeams.map { it.fullName.ifBlank { it.name } }.toSet(),
                stopWhenAllCovered = true,
            )
        }.getOrNull() ?: return 0
        registerRosterFromRounds(league, synced.roster)
        var bridged = 0
        val bridgedRequests = ArrayList<CrestRequest>()
        for (team in rowTeams) {
            val identity = SportsIdentityRuntime.resolveTeam(context, team)
            if (identity.kind != TeamKind.CLUB) continue
            if (!identity.tsdbId.isNullOrBlank()) { bridged++; continue }
            var bestMatch: TsdbRosterTeam? = null
            var bestRank = 0
            var tied = false
            for (r in synced.roster) {
                val d = TeamLogoMatcher.decide(
                    TeamLogoMatcher.Universe.CLUB,
                    listOf(team.fullName, team.name),
                    listOf(r.name),
                )
                if (!d.accepted) continue
                if (d.rank > bestRank) {
                    bestRank = d.rank
                    bestMatch = r
                    tied = false
                } else if (d.rank == bestRank && r.teamId != bestMatch?.teamId) {
                    tied = true
                }
            }
            val match = if (!tied) bestMatch else null
            match ?: continue
            val badge = match.badgeUrl?.takeIf { it.isNotBlank() } ?: continue
            // Backfill the TSDB id under the same CLUB identity (store refuses
            // cross-kind aliases), then register the round badge at EVENT_RESPONSE
            // precedence so the fetcher's wall check passes on provider id.
            val bridgedIdentity = identity.copy(
                key = "tsdb:${match.teamId}",
                tsdbId = match.teamId,
            )
            SportsIdentityRuntime.identityStore.put(bridgedIdentity)
            SportsIdentityRuntime.urlRegistry.putFromEvent(
                teamKey = bridgedIdentity.key,
                provider = CrestProvider.TSDB,
                url = badge,
                record = ProviderTeamRecord(
                    provider = CrestProvider.TSDB,
                    providerId = match.teamId,
                    kind = TeamKind.CLUB,
                    normalizedName = NameNormalizer.normalize(match.name),
                    country = team.location,
                ),
            )
            bridgedRequests += CrestRequest(bridgedIdentity, isVisible = true, isFollowed = false)
            bridged++
        }
        if (!com.nuvio.tv.livetv.sports.SportsLogoResolver.paused) {
            val fetcher = SportsIdentityRuntime.crestFetcher(context)
            for (req in bridgedRequests) {
                runCatching { fetcher.fetch(req) }
            }
        }
        return bridged
    }

    fun resolveCafTeamTsdbId(
        context: Context,
        team: TeamInfo,
        cachedTsdbTeams: List<TeamInfo>,
        knownEvents: List<SportsEvent>,
    ): String? {
        identityTsdbIdLookup?.invoke(context, team)?.takeIf { it.isNotBlank() }?.let { return it }
        val want = SportsCatalog.norm(team.fullName.ifBlank { team.name }).trim()
        cachedTsdbTeams.firstOrNull {
            SportsCatalog.norm(it.fullName.ifBlank { it.name }).trim() == want
        }?.id?.takeIf { it.isNotBlank() }?.let { return it }
        for (ev in knownEvents) {
            if (!ev.leagueId.startsWith("tsdb/") && SportsCatalog.league(ev.leagueId)?.tsdbId == null) continue
            for (sd in ev.sides) {
                if (SportsCatalog.norm(sd.team.fullName.ifBlank { sd.team.name }).trim() == want &&
                    sd.team.id.all { it.isDigit() }
                ) {
                    return sd.team.id
                }
            }
        }
        return null
    }

    fun toSportsEvents(league: League, window: TsdbFixturesWindow): List<SportsEvent> =
        window.allEvents.map { ev -> toSportsEvent(league, ev) }

    fun toSportsEvent(league: League, ev: TsdbRoundEvent): SportsEvent {
        val state = when {
            ev.isLive -> GameState.LIVE
            ev.normalizedStatus == TsdbMatchStatus.FT -> GameState.POST
            else -> GameState.PRE
        }
        val status = when {
            ev.normalizedStatus == TsdbMatchStatus.PST -> "PST"
            ev.isLive -> ev.rawStatus.ifBlank { "LIVE" }
            state == GameState.POST -> ev.rawStatus.ifBlank { "FT" }
            else -> null
        }
        val homeTeam = TeamInfo(
            leagueId = league.id,
            id = ev.idHomeTeam,
            name = ev.strHomeTeam,
            fullName = ev.strHomeTeam,
            abbr = clubAbbr(ev.strHomeTeam),
            location = null,
            color = null,
            altColor = null,
            logo = ev.homeBadge,
        )
        val awayTeam = TeamInfo(
            leagueId = league.id,
            id = ev.idAwayTeam,
            name = ev.strAwayTeam,
            fullName = ev.strAwayTeam,
            abbr = clubAbbr(ev.strAwayTeam),
            location = null,
            color = null,
            altColor = null,
            logo = ev.awayBadge,
        )
        val hs = ev.homeScore
        val as_ = ev.awayScore
        val homeWinner = state == GameState.POST && hs != null && as_ != null && hs > as_
        val awayWinner = state == GameState.POST && hs != null && as_ != null && as_ > hs
        val subtitle = listOfNotNull(
            ev.intRound.takeIf { it > 0 }?.let { "Round $it" },
            ev.strVenue?.takeIf { it.isNotBlank() },
        ).joinToString(" · ").ifBlank { null }

        return SportsEvent(
            id = "tsdb:${ev.idEvent}",
            leagueId = league.id,
            startMs = ev.startMs,
            hasTime = ev.hasTime,
            state = state,
            title = "${ev.strHomeTeam} vs ${ev.strAwayTeam}",
            subtitle = subtitle,
            status = status,
            away = Side(
                awayTeam,
                if (state != GameState.PRE) as_?.toString() else null,
                null,
                awayWinner,
                home = false,
            ),
            home = Side(
                homeTeam,
                if (state != GameState.PRE) hs?.toString() else null,
                null,
                homeWinner,
                home = true,
            ),
        )
    }

    private fun clubAbbr(name: String): String {
        val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size >= 2) {
            val first = words[0].uppercase()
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
        return name.filter { it.isLetterOrDigit() }.take(3).uppercase().ifBlank { "CLB" }
    }
}
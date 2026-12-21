package com.nuvio.tv.livetv.sports.load

import com.nuvio.tv.livetv.sports.GameState
import com.nuvio.tv.livetv.sports.Side
import com.nuvio.tv.livetv.sports.SportsCatalog
import com.nuvio.tv.livetv.sports.SportsEvent
import com.nuvio.tv.livetv.sports.SportsTsdbTable
import com.nuvio.tv.livetv.sports.TeamInfo
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * .44 Gate A tests for the 365Scores primary source:
 * - 16-team Algerian Ligue 1 completeness (verified 2026-12-19 snapshot)
 * - Partial/5-row stub rejection (never displayed or cached as the table)
 * - Algerian H2H-first tiebreak ordering
 * - Chronological Last 5 form computation
 * - Postponed fixtures across ALL rounds (including R2/R6/R8/R11 and Dec 25/26 derbies)
 * - Instant disk cache paint inside TTL with zero network I/O
 * - Scope-exact shadow comparison (Addendum: HOLE-round PST outside legacy scope)
 * - Multi-group tournament safety (never flattens groups into one table)
 * - Synthetic "365:" ID prefix vs cached TSDB roster bridging
 */
class ThreeSixFiveScoresGateATest {

    private class FakeClock(var nowMs: Long = DEC_19_2026_NOON_UTC) {
        fun get(): Long = nowMs
        suspend fun sleep(ms: Long) { nowMs += ms }
    }

    private class FakeTransport(
        private val handler: (String) -> ThreeSixFiveResponse,
    ) : ThreeSixFiveTransport {
        val requestedUrls = mutableListOf<String>()
        override fun get(url: String): ThreeSixFiveResponse {
            requestedUrls.add(url)
            return handler(url)
        }
    }

    private fun tempSportsDir(): File =
        Files.createTempDirectory("three-six-five-gate-a").toFile().apply { deleteOnExit() }

    private fun algLeague() = SportsCatalog.league("soccer/alg.1")
        ?: error("soccer/alg.1 missing from SportsCatalog")

    private fun cafConfedLeague() = SportsCatalog.league("soccer/caf.confed")
        ?: error("soccer/caf.confed missing from SportsCatalog")

    private fun competitionsAlgeriaJson(compId: Int = 560): String = JSONObject()
        .put(
            "competitions",
            JSONArray().put(
                JSONObject()
                    .put("id", compId)
                    .put("name", "Ligue 1")
                    .put("nameForURL", "ligue-1")
                    .put("hasStandings", true),
            ),
        ).toString()

    /** Verified 2026-12-19 Algerian Ligue 1 table (16 teams, 97 matches, 182 goals). */
    private data class RowSeed(
        val pos: Int, val id: Int, val name: String,
        val p: Int, val w: Int, val d: Int, val l: Int,
        val gf: Int, val ga: Int, val gd: Int, val pts: Int,
        val form: List<Int>,
    )

    private val algDec19Rows = listOf(
        RowSeed(1, 8223, "JS Kabylie",       12, 7, 3, 2, 17,  5,  12, 24, listOf(0, 1, 0, -1, 1)),
        RowSeed(2, 9101, "Olympique Akbou",  12, 7, 3, 2, 15,  7,   8, 24, listOf(0, 1, 1,  1, 1)),
        RowSeed(3, 8220, "USM Alger",        11, 6, 3, 2, 15,  9,   6, 21, listOf(1, -1, 1, 1, 0)),
        RowSeed(4, 8219, "CR Belouizdad",     9, 6, 2, 1, 13,  8,   5, 20, listOf(1, 0, 1,  1, -1)),
        RowSeed(5, 8218, "MC Alger",         11, 5, 4, 2, 11,  5,   6, 19, listOf(-1, -1, 0, 0, 0)),
        RowSeed(6, 9102, "MB Rouissat",      13, 5, 4, 4, 10,  9,   1, 19, listOf(0, 1, 0, -1, -1)),
        RowSeed(7, 8222, "MC Oran",          12, 5, 3, 4,  8,  7,   1, 18, listOf(-1, 1, -1, -1, -1)),
        RowSeed(8, 9103, "JS El Biar",       13, 4, 4, 5, 15, 13,   2, 16, listOf(1, 0, 1,  0, -1)),
        RowSeed(9, 8221, "CS Constantine",   12, 5, 1, 6, 15, 18,  -3, 16, listOf(-1, -1, 1, 1, 1)),
        RowSeed(10, 8224, "ES Setif",        13, 2, 7, 4, 14, 13,   1, 13, listOf(0, 0, 0,  0, -1)),
        RowSeed(11, 8225, "JS Saoura",       12, 3, 4, 5,  8, 12,  -4, 13, listOf(1, 0, -1, 1, 1)),
        RowSeed(12, 9104, "ES Ben Aknoun",   13, 2, 6, 5,  9, 14,  -5, 12, listOf(-1, -1, 1, -1, 0)),
        RowSeed(13, 8226, "USM Khenchela",   13, 2, 6, 5,  7, 13,  -6, 12, listOf(0, -1, 0, 0, 1)),
        RowSeed(14, 9105, "CR Temouchent",   12, 2, 5, 5,  8, 16,  -8, 11, listOf(0, 0, 0, -1, -1)),
        RowSeed(15, 8227, "US Biskra",       13, 1, 7, 5,  6, 15,  -9, 10, listOf(0, 0, 0,  0, 1)),
        RowSeed(16, 8228, "ASO Chlef",       13, 1, 6, 6, 11, 18,  -7,  9, listOf(0, 1, -1, -1, 0)),
    )

    private fun standingsJson(rows: List<RowSeed>, seasonName: String = "2026-2027"): String {
        val rowsArr = JSONArray()
        for (r in rows) {
            val rf = JSONArray().apply { r.form.forEach { put(it) } }
            rowsArr.put(
                JSONObject()
                    .put("position", r.pos)
                    .put("competitor", JSONObject().put("id", r.id).put("name", r.name).put("shortName", r.name))
                    .put("gamePlayed", r.p)
                    .put("gamesWon", r.w)
                    .put("gamesEven", r.d)
                    .put("gamesLost", r.l)
                    .put("for", r.gf)
                    .put("against", r.ga)
                    .put("ratio", r.gd)
                    .put("points", r.pts)
                    .put("recentForm", rf),
            )
        }
        return JSONObject()
            .put(
                "standings",
                JSONArray().put(
                    JSONObject()
                        .put("seasonName", seasonName)
                        .put("groupName", "Ligue 1")
                        .put("rows", rowsArr),
                ),
            ).toString()
    }

    private fun gameJson(
        id: Int,
        round: Int,
        startTimeIso: String,
        statusGroup: Int,
        statusText: String,
        shortStatusText: String,
        homeId: Int,
        homeName: String,
        homeScore: Int,
        awayId: Int,
        awayName: String,
        awayScore: Int,
    ): JSONObject = JSONObject()
        .put("id", id)
        .put("competitionId", 560)
        .put("roundNum", round)
        .put("startTime", startTimeIso)
        .put("statusGroup", statusGroup)
        .put("statusText", statusText)
        .put("shortStatusText", shortStatusText)
        .put("homeCompetitor", JSONObject().put("id", homeId).put("name", homeName).put("score", homeScore))
        .put("awayCompetitor", JSONObject().put("id", awayId).put("name", awayName).put("score", awayScore))

    @Test
    fun algerianLigue1Full16TeamTableAcceptedAndMatchesDec19Counts() = runBlocking {
        val dir = tempSportsDir()
        val clock = FakeClock()
        val transport = FakeTransport { url ->
            when {
                url.contains("/competitions/") -> ThreeSixFiveResponse(200, competitionsAlgeriaJson())
                url.contains("/standings/") -> ThreeSixFiveResponse(200, standingsJson(algDec19Rows))
                url.contains("/games/results/") -> ThreeSixFiveResponse(200, JSONObject().put("games", JSONArray()).toString())
                url.contains("/games/fixtures/") -> ThreeSixFiveResponse(200, JSONObject().put("games", JSONArray()).toString())
                else -> ThreeSixFiveResponse(404, null)
            }
        }
        val source = SportsThreeSixFiveSource(transport, clock::get, clock::sleep, minSpacingMs = 0L)
        val json = source.fetchStandingsJson(dir, algLeague())
        assertNotNull(json)
        assertFalse(SportsTsdbTable.isIncompleteJson(json!!))

        val table = JSONObject(json).getJSONArray("table")
        assertEquals(16, table.length())

        val first = table.getJSONObject(0)
        assertEquals("JS Kabylie", first.optString("strTeam"))
        assertEquals(12, first.optInt("intPlayed"))
        assertEquals(24, first.optInt("intPoints"))

        val fourth = table.getJSONObject(3)
        assertEquals("CR Belouizdad", fourth.optString("strTeam"))
        assertEquals(9, fourth.optInt("intPlayed"))

        val last = table.getJSONObject(15)
        assertEquals("ASO Chlef", last.optString("strTeam"))
        assertEquals(13, last.optInt("intPlayed"))
        assertEquals(9, last.optInt("intPoints"))

        var sumPlayed = 0
        var sumGf = 0
        var sumGa = 0
        for (i in 0 until table.length()) {
            val r = table.getJSONObject(i)
            sumPlayed += r.optInt("intPlayed")
            sumGf += r.optInt("intGoalsFor")
            sumGa += r.optInt("intGoalsAgainst")
        }
        assertEquals(194, sumPlayed) // 97 matches played
        assertEquals(182, sumGf)
        assertEquals(182, sumGa)
    }

    @Test
    fun fiveRowPartialStubIsRejectedNeverCachedOrReturned() = runBlocking {
        val dir = tempSportsDir()
        val clock = FakeClock()
        val fiveRows = algDec19Rows.take(5)
        val transport = FakeTransport { url ->
            when {
                url.contains("/competitions/") -> ThreeSixFiveResponse(200, competitionsAlgeriaJson())
                url.contains("/standings/") -> ThreeSixFiveResponse(200, standingsJson(fiveRows))
                url.contains("/games/results/") -> ThreeSixFiveResponse(200, JSONObject().put("games", JSONArray()).toString())
                url.contains("/games/fixtures/") -> ThreeSixFiveResponse(200, JSONObject().put("games", JSONArray()).toString())
                else -> ThreeSixFiveResponse(404, null)
            }
        }
        val source = SportsThreeSixFiveSource(transport, clock::get, clock::sleep, minSpacingMs = 0L)
        val json = source.fetchStandingsJson(dir, algLeague())
        assertNull("5-row partial stub must never be returned as the table", json)
    }

    @Test
    fun algerianHeadToHeadTiebreakOrdersByH2hPointsBeforeGoalDifference() {
        val source = SportsThreeSixFiveSource(FakeTransport { ThreeSixFiveResponse(404, null) })
        val league = algLeague()
        val rows = listOf(
            // Tied at 19 pts: MC Alger has better overall GD (+6), MB Rouissat won H2H 1-0.
            TsdbTableRow(1, "365:8218", "MC Alger", null, 11, 5, 4, 2, 11, 5, 6, 19, "LLDDD", ""),
            TsdbTableRow(2, "365:9102", "MB Rouissat", null, 13, 5, 4, 4, 10, 9, 1, 19, "DWDLL", ""),
            // Tied at 24 pts with NO H2H played yet: falls through to overall GD (+12 > +8).
            TsdbTableRow(3, "365:9101", "Olympique Akbou", null, 12, 7, 3, 2, 15, 7, 8, 24, "DWWWW", ""),
            TsdbTableRow(4, "365:8223", "JS Kabylie", null, 12, 7, 3, 2, 17, 5, 12, 24, "DWDLW", ""),
        )
        val played = listOf(
            ThreeSixFiveGame(
                id = "101", competitionId = 560, round = 5, startMs = 1_000L, hasTime = true,
                state = GameState.POST, rawStatus = "FT", isPostponed = false,
                homeId = 9102, homeName = "MB Rouissat", homeShortName = "MBR", homeScore = 1,
                awayId = 8218, awayName = "MC Alger", awayShortName = "MCA", awayScore = 0,
                venue = null, groupName = null,
            ),
        )
        val ranked = source.applyHeadToHeadTiebreak(rows, played, league, emptyList())
        assertEquals(listOf("JS Kabylie", "Olympique Akbou", "MB Rouissat", "MC Alger"), ranked.map { it.name })
        assertEquals(listOf(1, 2, 3, 4), ranked.map { it.rank })
    }

    @Test
    fun lastFiveFormComputedChronologicallyFromPlayedMatches() = runBlocking {
        val dir = tempSportsDir()
        val clock = FakeClock()
        // 6 matches for JS Kabylie (oldest L ignored; last 5 = D, W, D, L, W -> "DWDLW").
        val resultsArr = JSONArray()
            .put(gameJson(1, 1, "2026-10-01T17:00:00Z", 4, "Ended", "FT", 8223, "JS Kabylie", 0, 8218, "MC Alger", 1)) // L (dropped)
            .put(gameJson(2, 2, "2026-10-15T17:00:00Z", 4, "Ended", "FT", 8223, "JS Kabylie", 1, 8219, "CR Belouizdad", 1)) // D
            .put(gameJson(3, 3, "2026-11-01T17:00:00Z", 4, "Ended", "FT", 8223, "JS Kabylie", 2, 8220, "USM Alger", 0)) // W
            .put(gameJson(4, 4, "2026-11-15T17:00:00Z", 4, "Ended", "FT", 8223, "JS Kabylie", 1, 8221, "CS Constantine", 1)) // D
            .put(gameJson(5, 5, "2026-12-01T17:00:00Z", 4, "Ended", "FT", 8223, "JS Kabylie", 0, 8222, "MC Oran", 1)) // L
            .put(gameJson(6, 6, "2026-12-18T17:00:00Z", 4, "Ended", "FT", 8223, "JS Kabylie", 3, 8224, "ES Setif", 0)) // W
        val transport = FakeTransport { url ->
            when {
                url.contains("/competitions/") -> ThreeSixFiveResponse(200, competitionsAlgeriaJson())
                url.contains("/standings/") -> ThreeSixFiveResponse(200, standingsJson(algDec19Rows))
                url.contains("/games/results/") -> ThreeSixFiveResponse(200, JSONObject().put("games", resultsArr).toString())
                url.contains("/games/fixtures/") -> ThreeSixFiveResponse(200, JSONObject().put("games", JSONArray()).toString())
                else -> ThreeSixFiveResponse(404, null)
            }
        }
        val source = SportsThreeSixFiveSource(transport, clock::get, clock::sleep, minSpacingMs = 0L)
        val json = source.fetchStandingsJson(dir, algLeague())!!
        val jsk = JSONObject(json).getJSONArray("table").getJSONObject(0)
        assertEquals("JS Kabylie", jsk.optString("strTeam"))
        assertEquals("DWDLW", jsk.optString("strForm"))
    }

    @Test
    fun postponedFixturesFromAllRoundsAppearNotOnlyRecentRounds() = runBlocking {
        val dir = tempSportsDir()
        val clock = FakeClock()
        val page1 = JSONObject()
            .put(
                "games",
                JSONArray()
                    .put(gameJson(201, 13, "2026-12-22T19:00:00Z", 2, "Scheduled", "Sched.", 8219, "CR Belouizdad", -1, 8223, "JS Kabylie", -1))
                    .put(gameJson(202, 11, "2026-12-25T17:00:00Z", 2, "Postponed", "Postp.", 8220, "USM Alger", -1, 8218, "MC Alger", -1))
                    .put(gameJson(203, 6,  "2026-12-26T17:00:00Z", 2, "Postponed", "Postp.", 8219, "CR Belouizdad", -1, 9101, "Olympique Akbou", -1)),
            )
            .put("paging", JSONObject().put("nextPage", "/web/games/fixtures/?competitions=560&page=2"))
            .toString()
        val page2 = JSONObject()
            .put(
                "games",
                JSONArray()
                    .put(gameJson(204, 2, "2026-09-20T17:00:00Z", 2, "Postponed", "Postp.", 8223, "JS Kabylie", -1, 8218, "MC Alger", -1))
                    .put(gameJson(205, 8, "2026-11-05T17:00:00Z", 2, "Ajourné", "Aj.", 8218, "MC Alger", -1, 8226, "USM Khenchela", -1)),
            )
            .toString()
        val transport = FakeTransport { url ->
            when {
                url.contains("/competitions/") -> ThreeSixFiveResponse(200, competitionsAlgeriaJson())
                url.contains("page=2") -> ThreeSixFiveResponse(200, page2)
                url.contains("/games/fixtures/") -> ThreeSixFiveResponse(200, page1)
                url.contains("/games/results/") -> ThreeSixFiveResponse(200, JSONObject().put("games", JSONArray()).toString())
                else -> ThreeSixFiveResponse(404, null)
            }
        }
        val source = SportsThreeSixFiveSource(transport, clock::get, clock::sleep, minSpacingMs = 0L)
        val events = source.fetchLeagueEvents(dir, algLeague())
        assertEquals(5, events.size)

        val byId = events.associateBy { it.id }
        assertEquals("PST", byId["365:202"]?.status) // R11 USMA-MCA (25 Dec)
        assertEquals("PST", byId["365:203"]?.status) // R6 CRB-Akbou (26 Dec)
        assertEquals("PST", byId["365:204"]?.status) // R2 JSK-MCA (earlier round)
        assertEquals("PST", byId["365:205"]?.status) // R8 MCA-USMK (French status "Ajourné")
        assertEquals(GameState.PRE, byId["365:201"]?.state)
    }

    @Test
    fun instantDiskPaintServesCachedTableWithoutNetworkCall() = runBlocking {
        val dir = tempSportsDir()
        val clock = FakeClock()
        val transport = FakeTransport { url ->
            when {
                url.contains("/competitions/") -> ThreeSixFiveResponse(200, competitionsAlgeriaJson())
                url.contains("/standings/") -> ThreeSixFiveResponse(200, standingsJson(algDec19Rows))
                url.contains("/games/results/") -> ThreeSixFiveResponse(200, JSONObject().put("games", JSONArray()).toString())
                url.contains("/games/fixtures/") -> ThreeSixFiveResponse(200, JSONObject().put("games", JSONArray()).toString())
                else -> ThreeSixFiveResponse(404, null)
            }
        }
        val warmSource = SportsThreeSixFiveSource(transport, clock::get, clock::sleep, minSpacingMs = 0L)
        val first = warmSource.fetchStandingsJson(dir, algLeague())
        assertNotNull(first)

        // Second source with failing transport must serve the cached complete 16-team table with 0 network calls.
        val offlineTransport = FakeTransport { url -> throw AssertionError("Unexpected network call: $url") }
        val coldSource = SportsThreeSixFiveSource(offlineTransport, clock::get, clock::sleep, minSpacingMs = 0L)
        val second = coldSource.fetchStandingsJson(dir, algLeague())
        assertEquals(first, second)
        assertTrue(offlineTransport.requestedUrls.isEmpty())
    }

    @Test
    fun scopeExactShadowComparisonPassesWhenHoleRoundPostponedOutsideLegacyScope() {
        val leagueId = "soccer/alg.1"
        val r13Event = SportsEvent(
            id = "tsdb:9001", leagueId = leagueId, startMs = DEC_19_2026_NOON_UTC,
            hasTime = true, state = GameState.PRE, title = "CR Belouizdad vs JS Kabylie",
            subtitle = "Round 13", status = null,
            away = Side(TeamInfo(leagueId, "t2", "JS Kabylie", "JS Kabylie", "JSK", null, null, null, null), null, null, false, false),
            home = Side(TeamInfo(leagueId, "t1", "CR Belouizdad", "CR Belouizdad", "CRB", null, null, null, null), null, null, false, true),
        )
        val r12Event = SportsEvent(
            id = "tsdb:9002", leagueId = leagueId, startMs = DEC_19_2026_NOON_UTC - 86_400_000L,
            hasTime = true, state = GameState.POST, title = "ES Ben Aknoun vs MC Alger",
            subtitle = "Round 12", status = "FT",
            away = Side(TeamInfo(leagueId, "t4", "MC Alger", "MC Alger", "MCA", null, null, null, null), "0", null, false, false),
            home = Side(TeamInfo(leagueId, "t3", "ES Ben Aknoun", "ES Ben Aknoun", "EBA", null, null, null, null), "0", null, false, true),
        )
        val window = TsdbFixturesWindow(
            leagueId = leagueId,
            season = "2026-2027",
            openRound = 13,
            isPartialSource = false,
            upcoming = listOf(roundEvent("9001", 13, TsdbMatchStatus.NS, "CR Belouizdad", "JS Kabylie")),
            recentResults = listOf(roundEvent("9002", 12, TsdbMatchStatus.FT, "ES Ben Aknoun", "MC Alger")),
            postponed = listOf(
                roundEvent("9006", 6, TsdbMatchStatus.PST, "CR Belouizdad", "Olympique Akbou"),
                roundEvent("9011", 11, TsdbMatchStatus.PST, "USM Alger", "MC Alger"),
            ),
        )

        val (scopedLegacy, scopedWindow) = SportsTsdbRuntime.scopeExactForShadow(listOf(r13Event, r12Event), window)
        assertNotNull(scopedWindow)
        assertTrue("HOLE-round PST outside legacy scope must be excluded from shadow compare", scopedWindow!!.postponed.isEmpty())

        val report = TsdbShadowComparator.compareFixtures(
            leagueId = leagueId,
            legacyEventIds = scopedLegacy.mapTo(HashSet()) { it.id },
            legacyPstCount = scopedLegacy.count { it.status.equals("PST", ignoreCase = true) },
            window = scopedWindow,
        )
        assertTrue("Expected MATCH on overlapping R12-R13 scope, got: ${report.diffs}", report.matchesExactly)
    }

    @Test
    fun multiGroupStandingsReturnsNullSoEspnMultiGroupPreserved() = runBlocking {
        val dir = tempSportsDir()
        val clock = FakeClock()
        val multiGroup = JSONObject().put(
            "standings",
            JSONArray()
                .put(JSONObject().put("groupName", "Group A").put("rows", JSONArray()))
                .put(JSONObject().put("groupName", "Group B").put("rows", JSONArray())),
        )
        multiGroup.getJSONArray("standings").getJSONObject(0).getJSONArray("rows").put(
            JSONObject().put("position", 1).put("competitor", JSONObject().put("id", 101).put("name", "USM Alger")).put("gamePlayed", 3).put("points", 7),
        )
        multiGroup.getJSONArray("standings").getJSONObject(1).getJSONArray("rows").put(
            JSONObject().put("position", 1).put("competitor", JSONObject().put("id", 102).put("name", "Raja Casablanca")).put("gamePlayed", 3).put("points", 7),
        )
        val transport = FakeTransport { url ->
            when {
                url.contains("/standings/") -> ThreeSixFiveResponse(200, multiGroup.toString())
                url.contains("/games/") -> ThreeSixFiveResponse(200, JSONObject().put("games", JSONArray()).toString())
                else -> ThreeSixFiveResponse(404, null)
            }
        }
        val source = SportsThreeSixFiveSource(transport, clock::get, clock::sleep, minSpacingMs = 0L)
        assertNull(source.fetchStandingsJson(dir, cafConfedLeague()))
    }

    @Test
    fun resolveTeamIdentityUses365PrefixWhenUnbridgedAndTsdbIdWhenInRoster() {
        val source = SportsThreeSixFiveSource(FakeTransport { ThreeSixFiveResponse(404, null) })
        val league = algLeague()

        val unbridged = source.resolveTeamIdentity(league, 8220, "USM Alger", "USMA", emptyList())
        assertEquals("365:8220", unbridged.id)
        assertTrue(unbridged.logo!!.contains("imagecache.365scores.com"))

        val roster = listOf(SportsThreeSixFiveSource.RosterEntry("139999", "USM Alger", "https://r2.thesportsdb.com/images/usma.png"))
        val bridged = source.resolveTeamIdentity(league, 8220, "USM Alger", "USMA", roster)
        assertEquals("139999", bridged.id)
        assertEquals("https://r2.thesportsdb.com/images/usma.png", bridged.logo)
    }

    private fun roundEvent(id: String, round: Int, status: TsdbMatchStatus, home: String, away: String): TsdbRoundEvent =
        TsdbRoundEvent(
            idEvent = id, idLeague = "4416", strSeason = "2026-2027", intRound = round,
            dateEvent = "2026-12-19", strTime = "17:00:00", strTimestamp = "2026-12-19T17:00:00Z",
            startMs = DEC_19_2026_NOON_UTC, hasTime = true, rawStatus = status.name,
            normalizedStatus = status, isVoid = status == TsdbMatchStatus.PST, isLive = false,
            idHomeTeam = "h_$id", strHomeTeam = home, homeBadge = null,
            idAwayTeam = "a_$id", strAwayTeam = away, awayBadge = null,
            homeScore = if (status == TsdbMatchStatus.FT) 0 else null,
            awayScore = if (status == TsdbMatchStatus.FT) 0 else null,
            strVenue = null, strGroup = null,
        )

    private companion object {
        const val DEC_19_2026_NOON_UTC = 1797681600000L
    }
}
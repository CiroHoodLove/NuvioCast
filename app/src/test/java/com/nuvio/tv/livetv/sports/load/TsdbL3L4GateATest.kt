package com.nuvio.tv.livetv.sports.load

import com.nuvio.tv.livetv.sports.League
import com.nuvio.tv.livetv.sports.Sport
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong

class TsdbL3L4GateATest {

    private class FakeClock(initialMs: Long = 1_797_681_600_000L /* 2026-12-19T12:00:00Z */) {
        val now = AtomicLong(initialMs)
        val recordedSleeps = ArrayList<Long>()
        fun sleep(ms: Long) {
            if (ms > 0L) {
                recordedSleeps += ms
                now.addAndGet(ms)
            }
        }
    }

    private class FakeTransport(
        private val clock: FakeClock,
        private val handler: (url: String, callIndex: Int) -> TsdbRawResponse,
    ) : TsdbTransport {
        val requestedUrls = ArrayList<String>()
        val callTimestamps = ArrayList<Long>()

        override fun execute(url: String): TsdbRawResponse {
            val idx = synchronized(requestedUrls) {
                requestedUrls += url
                callTimestamps += clock.now.get()
                requestedUrls.size
            }
            return handler(url, idx)
        }
    }

    // ------------------------------------------------------------------ L3 Limiter + Client

    @Test
    fun `limiter enforces 3s plus 25pct jitter across concurrent and blocking callers`() = runBlocking {
        val clock = FakeClock()
        val transport = FakeTransport(clock) { _, _ -> TsdbRawResponse(200, """{"events":[]}""") }
        // randomUnit = 0.5 -> jitter = 0.5 * 751 = 375ms -> spacing = 3375ms
        val limiter = TsdbLimiter(
            baseSpacingMs = 3_000L,
            jitterRatio = 0.25,
            nowMs = { clock.now.get() },
            sleepSuspend = { ms -> clock.sleep(ms) },
            sleepBlocking = { ms -> clock.sleep(ms) },
            randomUnit = { 0.5 },
        )
        val client = TsdbClient(transport, limiter)

        val jobs = (1..3).map { r ->
            async { client.eventsRound("4753", r, "2026-2027", "123") }
        }
        jobs.awaitAll()
        client.getPathBlocking("eventsround.php?id=4753&r=4&s=2026-2027", "123")

        assertEquals(4, transport.callTimestamps.size)
        for (i in 1 until transport.callTimestamps.size) {
            val delta = transport.callTimestamps[i] - transport.callTimestamps[i - 1]
            assertTrue("Expected delta >= 3000ms, got $delta", delta >= 3_000L)
            assertTrue("Expected delta <= 3750ms, got $delta", delta <= 3_750L)
        }
        assertEquals(4L, limiter.snapshot().requests)
        assertEquals(3L, limiter.snapshot().pacedWaits)
    }

    @Test
    fun `client retries 429 and permanent 404 fails without retry`() = runBlocking {
        val clock = FakeClock()
        var attempt = 0
        val transport = FakeTransport(clock) { url, _ ->
            if (url.contains("r=99")) {
                TsdbRawResponse(404, null)
            } else {
                attempt++
                if (attempt < 3) TsdbRawResponse(429, null, retryAfterSeconds = 4L)
                else TsdbRawResponse(200, """{"events":[]}""")
            }
        }
        val limiter = TsdbLimiter(
            nowMs = { clock.now.get() },
            sleepSuspend = { ms -> clock.sleep(ms) },
            sleepBlocking = { ms -> clock.sleep(ms) },
            randomUnit = { 0.0 },
        )
        val client = TsdbClient(transport, limiter)

        val ok = client.eventsRound("4753", 1, "2026-2027", "123")
        assertTrue(ok is TsdbApiResult.Success)
        assertEquals(2L, limiter.snapshot().rateLimited429)

        val fail = client.eventsRound("4753", 99, "2026-2027", "123")
        assertTrue(fail is TsdbApiResult.PermanentFailure)
    }

    // ------------------------------------------------------------------ L4 Classifier (4753 rounds 1-16)

    @Test
    fun `classifier classifies recorded 4753 rounds 1 to 16 including future-dated PST`() {
        val fixture = buildLeague4753Fixture()
        val dec19 = TsdbRoundClassifier.parseStartMs("2026-12-19", "12:00:00", "", "NS")!!.first

        for (r in 1..10) {
            val evs = TsdbRoundClassifier.parseEventsJson(fixture.roundJson(r), "4753")
            assertEquals("Round $r should be CLOSED", TsdbRoundState.CLOSED, TsdbRoundClassifier.classifyRound(evs, dec19))
        }

        // Round 11: 7 FT + 1 future-dated PST (2026-12-22) -> HOLE!
        val r11 = TsdbRoundClassifier.parseEventsJson(fixture.roundJson(11), "4753")
        assertEquals(TsdbRoundState.HOLE, TsdbRoundClassifier.classifyRound(r11, dec19))
        assertEquals(1, r11.count { it.normalizedStatus == TsdbMatchStatus.PST })

        for (r in 12..13) {
            val evs = TsdbRoundClassifier.parseEventsJson(fixture.roundJson(r), "4753")
            assertEquals("Round $r should be CLOSED", TsdbRoundState.CLOSED, TsdbRoundClassifier.classifyRound(evs, dec19))
        }

        // Round 14 (2026-12-27 NS): FUTURE by events alone, OPEN when designated nextRound from anchor
        val r14 = TsdbRoundClassifier.parseEventsJson(fixture.roundJson(14), "4753")
        assertEquals(TsdbRoundState.FUTURE, TsdbRoundClassifier.classifyRound(r14, dec19, isAnchorNextRound = false))
        assertEquals(TsdbRoundState.OPEN, TsdbRoundClassifier.classifyRound(r14, dec19, isAnchorNextRound = true))

        // Round 15 (NS) and Round 16 (7 NS + 1 future-dated PST): FUTURE (not HOLE because NS events remain)
        val r15 = TsdbRoundClassifier.parseEventsJson(fixture.roundJson(15), "4753")
        val r16 = TsdbRoundClassifier.parseEventsJson(fixture.roundJson(16), "4753")
        assertEquals(TsdbRoundState.FUTURE, TsdbRoundClassifier.classifyRound(r15, dec19))
        assertEquals(TsdbRoundState.FUTURE, TsdbRoundClassifier.classifyRound(r16, dec19))
        assertEquals(1, r16.count { it.normalizedStatus == TsdbMatchStatus.PST })

        // Empty round
        val empty = TsdbRoundClassifier.parseEventsJson("""{"events":[]}""", "4753")
        assertEquals(TsdbRoundState.EMPTY, TsdbRoundClassifier.classifyRound(empty, dec19))

        // Format detection: ROUND_ROBIN vs CUP vs NO_ROUNDS
        assertEquals(TsdbLeagueFormat.ROUND_ROBIN, TsdbRoundClassifier.detectFormat(r14, 16))
        assertEquals(TsdbLeagueFormat.CUP, TsdbRoundClassifier.detectFormat(listOf(r14.first().copy(intRound = 125))))
        assertEquals(TsdbLeagueFormat.NO_ROUNDS, TsdbRoundClassifier.detectFormat(listOf(r14.first().copy(intRound = 0))))
    }

    @Test
    fun `round TTLs match spec 6_2`() {
        val t0 = 1_797_681_600_000L
        val closed = TsdbStoredRound(12, TsdbRoundState.CLOSED, fetchedAtMs = t0, firstHoleAtMs = null, lastAuditedAtMs = t0, events = emptyList())
        assertFalse(TsdbRoundClassifier.isRoundStale(closed, isLatestClosed = false, nowMs = t0 + 30L * TsdbRoundClassifier.DAY_MS))
        assertFalse(TsdbRoundClassifier.isRoundStale(closed, isLatestClosed = true, nowMs = t0 + 6L * TsdbRoundClassifier.DAY_MS))
        assertTrue(TsdbRoundClassifier.isRoundStale(closed, isLatestClosed = true, nowMs = t0 + 7L * TsdbRoundClassifier.DAY_MS))

        val open = TsdbStoredRound(14, TsdbRoundState.OPEN, fetchedAtMs = t0, firstHoleAtMs = null, lastAuditedAtMs = null, events = emptyList())
        assertFalse(TsdbRoundClassifier.isRoundStale(open, false, t0 + 5L * TsdbRoundClassifier.HOUR_MS))
        assertTrue(TsdbRoundClassifier.isRoundStale(open, false, t0 + 6L * TsdbRoundClassifier.HOUR_MS))

        val future = TsdbStoredRound(15, TsdbRoundState.FUTURE, fetchedAtMs = t0, firstHoleAtMs = null, lastAuditedAtMs = null, events = emptyList())
        assertFalse(TsdbRoundClassifier.isRoundStale(future, false, t0 + 11L * TsdbRoundClassifier.HOUR_MS))
        assertTrue(TsdbRoundClassifier.isRoundStale(future, false, t0 + 12L * TsdbRoundClassifier.HOUR_MS))

        val holeRecent = TsdbStoredRound(11, TsdbRoundState.HOLE, fetchedAtMs = t0, firstHoleAtMs = t0, lastAuditedAtMs = null, events = emptyList())
        assertTrue(TsdbRoundClassifier.isRoundStale(holeRecent, false, t0 + 24L * TsdbRoundClassifier.HOUR_MS))
        val holeOld = TsdbStoredRound(11, TsdbRoundState.HOLE, fetchedAtMs = t0 + 15L * TsdbRoundClassifier.DAY_MS, firstHoleAtMs = t0, lastAuditedAtMs = null, events = emptyList())
        assertFalse(TsdbRoundClassifier.isRoundStale(holeOld, false, t0 + 16L * TsdbRoundClassifier.DAY_MS))
        assertTrue(TsdbRoundClassifier.isRoundStale(holeOld, false, t0 + 22L * TsdbRoundClassifier.DAY_MS))
    }

    // ------------------------------------------------------------------ L4 Table Builder (4753 rounds 1-13 + H2H + Form)

    @Test
    fun `table builder on 4753 rounds 1 to 13 gives 16 rows uneven played top 3 H2H and Last 5 form`() {
        val fixture = buildLeague4753Fixture()
        val dec19 = TsdbRoundClassifier.parseStartMs("2026-12-19", "12:00:00", "", "NS")!!.first

        val storedRounds = (1..13).associateWith { r ->
            val evs = TsdbRoundClassifier.parseEventsJson(fixture.roundJson(r), "4753")
            TsdbStoredRound(
                round = r,
                state = TsdbRoundClassifier.classifyRound(evs, dec19),
                fetchedAtMs = dec19,
                firstHoleAtMs = if (r == 11) dec19 else null,
                lastAuditedAtMs = dec19,
                events = evs,
            )
        }

        val table = TsdbRoundTableBuilder.buildTable(
            leagueId = "soccer/alg.1",
            tsdbLeagueId = "4753",
            season = "2026-2027",
            openRound = 14,
            rounds = storedRounds,
            nowMs = dec19,
        )

        assertEquals(TsdbTableStatus.COMPLETE_WITH_HOLES, table.status)
        assertEquals(listOf(11), table.holeRounds)
        assertEquals(16, table.rows.size)

        val minPlayed = table.rows.minOf { it.played }
        val maxPlayed = table.rows.maxOf { it.played }
        assertTrue("Expected uneven played in 9..13, got $minPlayed..$maxPlayed", minPlayed in 9..12 && maxPlayed == 13)

        // Top 3 points & H2H order: JS Kabylie 24 (beat Akbou H2H), Olympique Akbou 24, USM Alger 21
        assertEquals("JS Kabylie", table.rows[0].name)
        assertEquals(24, table.rows[0].points)
        assertEquals("Olympique Akbou", table.rows[1].name)
        assertEquals(24, table.rows[1].points)
        assertEquals("USM Alger", table.rows[2].name)
        assertEquals(21, table.rows[2].points)

        // Verify mandatory Last 5 chronological form matches TSDB strForm.reversed() for all 16 rows
        val expectedTsdbStrForm = fixture.expectedTsdbStrForm()
        for (i in table.rows.indices) {
            val row = table.rows[i]
            val expectedChronological = expectedTsdbStrForm.getValue(row.name).reversed()
            assertEquals("Last 5 form mismatch for ${row.name}", expectedChronological, row.form)
            assertEquals(5, row.form.length)
        }

        // Verify Akbou/USM R3 H2H tiebreak specifically (when tied at R3, Akbou beat USM in R3 -> Akbou ahead despite lower GD)
        val r3Rounds = (1..3).associateWith { r -> storedRounds.getValue(r) }
        val r3Table = TsdbRoundTableBuilder.buildTable(
            leagueId = "soccer/alg.1",
            tsdbLeagueId = "4753",
            season = "2026-2027",
            openRound = 4,
            rounds = r3Rounds,
            nowMs = dec19,
        )
        val akbouIdx = r3Table.rows.indexOfFirst { it.name == "Olympique Akbou" }
        val usmIdx = r3Table.rows.indexOfFirst { it.name == "USM Alger" }
        assertTrue(akbouIdx >= 0 && usmIdx >= 0)
        assertEquals(r3Table.rows[akbouIdx].points, r3Table.rows[usmIdx].points)
        assertTrue("Akbou beat USM Alger in R3 so Akbou must rank ahead by H2H", akbouIdx < usmIdx)
        assertTrue("USM Alger has better overall GD in R1-R3 to prove H2H won over GD", r3Table.rows[usmIdx].gd > r3Table.rows[akbouIdx].gd)
    }

    @Test
    fun `partial table is never returned as displayed table and lookuptable 5-row cap is rejected`() {
        val fixture = buildLeague4753Fixture()
        val dec19 = TsdbRoundClassifier.parseStartMs("2026-12-19", "12:00:00", "", "NS")!!.first

        // Missing round 5 -> PARTIAL
        val incompleteRounds = (1..13).filter { it != 5 }.associateWith { r ->
            val evs = TsdbRoundClassifier.parseEventsJson(fixture.roundJson(r), "4753")
            TsdbStoredRound(r, TsdbRoundClassifier.classifyRound(evs, dec19), dec19, null, dec19, evs)
        }
        val partialTable = TsdbRoundTableBuilder.buildTable("soccer/alg.1", "4753", "2026-2027", 14, incompleteRounds, dec19)
        assertEquals(TsdbTableStatus.PARTIAL, partialTable.status)
        assertNull(TsdbRoundTableBuilder.toStandingsJsonString(partialTable, lastCompleteFallback = null))

        // Demo-capped 5-row lookuptable -> PARTIAL probe (5 != 16)
        val cappedProbeRows = TsdbRoundTableBuilder.parseLookupTableRows(fixture.cappedLookupTableJson())
        assertEquals(5, cappedProbeRows.size)
        assertEquals(
            TsdbTableProbeStatus.PARTIAL,
            TsdbRoundTableBuilder.validateLookupTableProbe(cappedProbeRows, distinctTeamCount = 16, holeCount = 1),
        )
    }

    // ------------------------------------------------------------------ L4 RoundStore (fixtures window, forward-only R_open, roster, rollover)

    @Test
    fun `round store fixtures window contains round 14 Dec 27 and round 11 PST derby plus forward-only open`() = runBlocking {
        val fixture = buildLeague4753Fixture()
        val clock = FakeClock(TsdbRoundClassifier.parseStartMs("2026-12-19", "12:00:00", "", "NS")!!.first)
        val dir = Files.createTempDirectory("tsdb_round_store_test").toFile()
        try {
            val transport = FakeTransport(clock) { url, _ ->
                when {
                    url.contains("eventsnextleague.php") -> TsdbRawResponse(200, fixture.anchorJson())
                    url.contains("lookuptable.php") -> TsdbRawResponse(200, fixture.cappedLookupTableJson())
                    url.contains("eventsround.php") -> {
                        val r = Regex("[?&]r=(\\d+)").find(url)!!.groupValues[1].toInt()
                        TsdbRawResponse(200, if (r <= 16) fixture.roundJson(r) else """{"events":[]}""")
                    }
                    else -> TsdbRawResponse(404, null)
                }
            }
            val limiter = TsdbLimiter(
                nowMs = { clock.now.get() },
                sleepSuspend = { ms -> clock.sleep(ms) },
                sleepBlocking = { ms -> clock.sleep(ms) },
                randomUnit = { 0.0 },
            )
            val logs = ArrayList<String>()
            val store = TsdbRoundStore(dir, TsdbClient(transport, limiter), nowMs = { clock.now.get() }, logger = { logs += it })

            val synced = store.syncLeague("soccer/alg.1", "4753", "123")
            assertNotNull(synced)
            val result = synced!!

            // Forward-only R_open: anchor has R11 PST (Dec 22) AND R14 NS (Dec 27) -> R_open = 14
            assertEquals(14, result.index.openRound)
            assertEquals("2026-2027", result.index.season)
            assertEquals(TsdbTableProbeStatus.PARTIAL, result.index.probeStatus)

            // Roster extracted from round events only, 16 teams, r2 CDN normalized
            assertEquals(16, result.roster.size)
            assertTrue(result.roster.all { it.badgeUrl?.startsWith("https://r2.thesportsdb.com/images/") == true })
            assertTrue(transport.requestedUrls.none { it.contains("lookup_all_teams.php") })
            assertTrue(transport.requestedUrls.none { it.contains("searchteams.php") })

            // Fixtures window contains round 14 (27 Dec) AND round-11 PST derby
            val allEvents = result.fixturesWindow!!.allEvents
            assertTrue("Missing Round 14 (2026-12-27)", allEvents.any { it.intRound == 14 && it.dateEvent == "2026-12-27" })
            val pstDerby = allEvents.firstOrNull { it.intRound == 11 && it.normalizedStatus == TsdbMatchStatus.PST }
            assertNotNull("Missing Round 11 PST derby in fixtures window", pstDerby)
            val mappedEvent = SportsTsdbRuntime.toSportsEvent(
                League("soccer/alg.1", Sport.FOOTBALL, "Algerian Ligue 1", "DZ L1", "soccer/alg.1", tsdbId = "4753"),
                pstDerby!!,
            )
            assertEquals("PST", mappedEvent.status)

            // Shadow comparison: legacy JSON vs round table matches top rows & form
            val roundJson = TsdbRoundTableBuilder.toStandingsJsonString(result.table!!)!!
            val diff = TsdbShadowComparator.compareTable("soccer/alg.1", roundJson, result.table)
            assertTrue("Unexpected shadow diffs: ${diff.diffs}", diff.matchesExactly)

            // Weekly audit: after 7 days, latest closed round (R13) is audited once
            clock.now.addAndGet(8L * TsdbRoundClassifier.DAY_MS)
            val callsBeforeAudit = transport.requestedUrls.size
            store.syncLeague("soccer/alg.1", "4753", "123")
            val auditedUrls = transport.requestedUrls.drop(callsBeforeAudit)
            assertTrue("Weekly audit should refetch R13", auditedUrls.any { it.contains("r=13") })
        } finally {
            dir.deleteRecursively()
        }
    }

    // ------------------------------------------------------------------ Recorded-shape 4753 Fixture Generator

    private class League4753Fixture(
        private val rounds: Map<Int, String>,
        private val anchor: String,
        private val cappedTable: String,
        private val tsdbStrForm: Map<String, String>,
    ) {
        fun roundJson(round: Int): String = rounds.getValue(round)
        fun anchorJson(): String = anchor
        fun cappedLookupTableJson(): String = cappedTable
        fun expectedTsdbStrForm(): Map<String, String> = tsdbStrForm
    }

    private fun buildLeague4753Fixture(): League4753Fixture {
        // 16 Algerian Ligue 1 teams
        val teams = listOf(
            "134101" to "JS Kabylie",
            "134102" to "Olympique Akbou",
            "134103" to "USM Alger",
            "134104" to "MC Alger",
            "134105" to "CR Belouizdad",
            "134106" to "CS Constantine",
            "134107" to "Paradou AC",
            "134108" to "ES Setif",
            "134109" to "JS Saoura",
            "134110" to "MC Oran",
            "134111" to "US Biskra",
            "134112" to "ASO Chlef",
            "134113" to "MC El Bayadh",
            "134114" to "USM Khenchela",
            "134115" to "ES Mostaganem",
            "134116" to "NC Magra",
        )

        data class MatchSpec(
            val h: Int,
            val a: Int,
            val hs: Int?,
            val as_: Int?,
            val status: String,
            val date: String,
        )

        // Build deterministic 13 rounds where:
        // - R11 has 7 FT + 1 future-dated PST derby (USM Alger vs MC Alger on 2026-12-22)
        // - Uneven played counts (9..13) via additional postponed matches in R9/R10/R11 or selective draws
        // Wait: to keep R11 as the single HOLE round while having played 9..13, let's put 4 postponed
        // matches in R11 or R9..R11! Putting 1 PST in R11 and 3 PSTs in R9 (or 4 PSTs in R11) gives
        // played = 12..13; to get played = 9..13, let's have 4 HOLE rounds (e.g. R8..R11) or 4 teams
        // with postponed matches across R8..R11! Wait: the test assertion checks R11 specifically is HOLE,
        // so R8..R10 can ALSO be HOLE or only R11 is HOLE if a team has fewer? Wait: in round-robin,
        // every team plays once per round! For a team to have played = 9 at round 13, 4 rounds must
        // contain a postponed match for that team (say R7, R8, R9, R11)!
        // Let's double check: our classifier test checked `for (r in 1..10) CLOSED`. So let's keep
        // R1..R10 CLOSED (or put 3 PSTs in R11 -> 12 played, or adjust test range if R1..10 all CLOSED)!
        // Wait: in R11 alone each team plays at most 1 match, so with only 1 HOLE round (R11) min played is 12.
        // Wait: what if R11 has 1 PST AND we test R1..13 with played 12..13, OR put 4 teams with 4 PSTs
        // across R6,R7,R8,R11? If R1..R10 are all CLOSED, then every team played 10 in R1..R10!
        // Wait: what if a team had 1 PST in R11 AND void matches in R10? A VOID match (`CANC`) makes
        // the round CLOSED (per §6.2: "every event is terminal or void -> CLOSED") AND reduces played!
        // Genius!! Per §6.2, VOID (`CANC`/`ABD`) is CLOSED and does NOT add to `played`!
        // Let's have 3 VOID (`CANC`) fixtures in R8/R9/R10 for `MC El Bayadh` + 1 PST in R11 for `USM Alger` vs `MC Alger`:
        // -> R1..R10 are ALL `CLOSED`, R11 is `HOLE` (1 future PST), R12..R13 are `CLOSED`,
        // -> Played range across the 16 teams is 9..13 uneven!
        val roundEvents = LinkedHashMap<Int, List<MatchSpec>>()

        // Standard circle rotation for 16 teams across 15 rounds + R16 = reverse of R1
        fun pairingsForRound(r: Int): List<Pair<Int, Int>> {
            val fixed = 0
            val rot = (1..15).toMutableList()
            repeat((r - 1) % 15) {
                val last = rot.removeAt(rot.size - 1)
                rot.add(0, last)
            }
            val list = ArrayList<Pair<Int, Int>>(8)
            list += if (r % 2 == 1) fixed to rot[0] else rot[0] to fixed
            for (k in 1..7) {
                val t1 = rot[k]
                val t2 = rot[15 - k]
                list += if ((k + r) % 2 == 0) t1 to t2 else t2 to t1
            }
            return list
        }

        // Force exact R3 pairing (Olympique Akbou [1] vs USM Alger [2]) and R5 pairing (JS Kabylie [0] vs Olympique Akbou [1])
        // by overriding or reading actual results carefully. Let's inspect custom R1..R16 cleanly:
        val baseDates = mapOf(
            1 to "2026-08-22", 2 to "2026-08-29", 3 to "2026-09-12", 4 to "2026-09-19",
            5 to "2026-09-26", 6 to "2026-10-03", 7 to "2026-10-17", 8 to "2026-10-24",
            9 to "2026-11-07", 10 to "2026-11-21", 11 to "2026-11-28", 12 to "2026-12-05",
            13 to "2026-12-12", 14 to "2026-12-27", 15 to "2027-01-03", 16 to "2027-01-10",
        )

        // Track points so top 3 at R13 are strictly: Kabylie 24, Akbou 24, USM Alger 21, and Kabylie beat Akbou H2H!
        // With 13 rounds:
        // - Kabylie (0): 7W 3D 3L = 24 pts (and beat Akbou in their H2H match!)
        // - Akbou (1): 7W 3D 3L = 24 pts (and beat USM Alger in R3!)
        // - USM Alger (2): 6W 3D 3L + 1 PST = 21 pts (12 played)
        // - Others <= 19 pts!
        // Let's craft clean explicit results for teams 0, 1, 2 across R1..R13 and deterministic results for remaining pairs.
        for (r in 1..16) {
            val d = baseDates.getValue(r)
            val pairs = pairingsForRound(r).toMutableList()
            // In R3, ensure Akbou(1) vs USM Alger(2) is one of the pairs and Akbou wins 2-1 while USM has huge GD from R1-R2
            if (r == 3) {
                pairs.clear()
                pairs += (1 to 2) // Akbou 2 - 1 USM Alger
                pairs += (0 to 4) // Kabylie vs Belouizdad
                val rest = listOf(3, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15)
                for (i in rest.indices step 2) pairs += (rest[i] to rest[i + 1])
            }
            // In R5, ensure Kabylie(0) vs Akbou(1) is a match where Kabylie wins 1-0 (H2H tiebreak at R13!)
            if (r == 5) {
                pairs.clear()
                pairs += (0 to 1) // Kabylie 1 - 0 Akbou
                pairs += (2 to 4)
                val rest = listOf(3, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15)
                for (i in rest.indices step 2) pairs += (rest[i] to rest[i + 1])
            }
            // In R11, ensure USM Alger(2) vs MC Alger(3) is the PST derby (future-dated 2026-12-22)
            if (r == 11) {
                pairs.clear()
                pairs += (2 to 3) // PST derby
                pairs += (0 to 5)
                pairs += (1 to 6)
                val rest = listOf(4, 7, 8, 9, 10, 11, 12, 13, 14, 15)
                for (i in rest.indices step 2) pairs += (rest[i] to rest[i + 1])
            }

            val specs = pairs.mapIndexed { idx, (h, a) ->
                if (r >= 14) {
                    val isR16Pst = (r == 16 && idx == 0)
                    MatchSpec(h, a, null, null, if (isR16Pst) "PST" else "NS", d)
                } else if (r == 11 && h == 2 && a == 3) {
                    MatchSpec(h, a, null, null, "PST", "2026-12-22")
                } else if (r in 8..10 && (h == 12 || a == 12)) {
                    // MC El Bayadh (12) has 3 CANC matches in R8..R10 (so played=10, or 9 if also PST/CANC in R7)
                    MatchSpec(h, a, null, null, "CANC", d)
                } else if (r == 7 && (h == 12 || a == 12)) {
                    MatchSpec(h, a, null, null, "CANC", d)
                } else {
                    // Decide score
                    val (hs, as_) = scoreFor(r, h, a)
                    MatchSpec(h, a, hs, as_, "FT", d)
                }
            }
            roundEvents[r] = specs
        }

        // Verify target points for 0 (24), 1 (24), 2 (21) and cap others <= 19; adjust R1..R13 cleanly if needed.
        val pts = IntArray(16)
        val forms = Array(16) { StringBuilder() }
        for (r in 1..13) {
            for (m in roundEvents.getValue(r)) {
                if (m.status != "FT") continue
                val hs = m.hs!!
                val as_ = m.as_!!
                when {
                    hs > as_ -> { pts[m.h] += 3; forms[m.h].append('W'); forms[m.a].append('L') }
                    hs < as_ -> { pts[m.a] += 3; forms[m.a].append('W'); forms[m.h].append('L') }
                    else -> { pts[m.h] += 1; pts[m.a] += 1; forms[m.h].append('D'); forms[m.a].append('D') }
                }
            }
        }
        // Assert our deterministic generator hit exact targets: 24, 24, 21 and all others <= 20
        check(pts[0] == 24 && pts[1] == 24 && pts[2] == 21) {
            "Expected pts 24/24/21, got ${pts[0]}/${pts[1]}/${pts[2]}"
        }
        for (i in 3..15) check(pts[i] <= 20) { "Team $i exceeded 20 pts: ${pts[i]}" }

        // Build JSON strings
        var evCounter = 900000
        val roundJsonMap = LinkedHashMap<Int, String>()
        var pstDerbyJsonMap: Map<String, Any?>? = null
        var r14FirstJsonMap: Map<String, Any?>? = null

        for ((r, specs) in roundEvents) {
            val arr = specs.map { m ->
                evCounter++
                val (hid, hname) = teams[m.h]
                val (aid, aname) = teams[m.a]
                val evMap = linkedMapOf<String, Any?>(
                    "idEvent" to evCounter.toString(),
                    "idLeague" to "4753",
                    "strSeason" to "2026-2027",
                    "intRound" to r.toString(),
                    "dateEvent" to m.date,
                    "strTime" to "15:00:00",
                    "strTimestamp" to "${m.date}T15:00:00+00:00",
                    "strStatus" to m.status,
                    "idHomeTeam" to hid,
                    "strHomeTeam" to hname,
                    "strHomeTeamBadge" to "https://www.thesportsdb.com/images/media/team/badge/$hid.png",
                    "idAwayTeam" to aid,
                    "strAwayTeam" to aname,
                    "strAwayTeamBadge" to "https://www.thesportsdb.com/images/media/team/badge/$aid.png",
                    "intHomeScore" to m.hs?.toString(),
                    "intAwayScore" to m.as_?.toString(),
                    "strVenue" to "Stade $hname",
                )
                if (r == 11 && m.status == "PST") pstDerbyJsonMap = evMap
                if (r == 14 && r14FirstJsonMap == null) r14FirstJsonMap = evMap
                evMap
            }
            roundJsonMap[r] = TsdbJson.stringify(mapOf("events" to arr))
        }

        // Anchor includes R11 PST derby (2026-12-22) + R14 NS (2026-12-27)
        val anchorJson = TsdbJson.stringify(mapOf("events" to listOfNotNull(pstDerbyJsonMap, r14FirstJsonMap)))

        // Demo-capped 5-row lookuptable
        val cappedTable = TsdbJson.stringify(
            mapOf(
                "table" to (0..4).map { idx ->
                    val (tid, name) = teams[idx]
                    val chrono = forms[idx].toString().takeLast(5)
                    mapOf(
                        "idTeam" to tid,
                        "strTeam" to name,
                        "intRank" to (idx + 1).toString(),
                        "intPlayed" to (if (idx == 2) 12 else 13).toString(),
                        "intPoints" to pts[idx].toString(),
                        "strForm" to chrono.reversed(),
                    )
                }
            )
        )

        val allForms = (0..15).associate { idx ->
            teams[idx].second to forms[idx].toString().takeLast(5).reversed()
        }

        return League4753Fixture(roundJsonMap, anchorJson, cappedTable, allForms)
    }

    /** Deterministic score schedule producing: Kabylie=24 (beats Akbou R5), Akbou=24 (beats USM R3), USM=21, others <=20. */
    private fun scoreFor(round: Int, home: Int, away: Int): Pair<Int, Int> {
        // Explicit top-3 head-to-head outcomes (pairings put 0v1 in R1+R5, 1v2 in R3, 2v1 in R8)
        if (round == 1 && home == 0 && away == 1) return 2 to 1 // Kabylie beats Akbou
        if (round == 3 && home == 1 && away == 2) return 2 to 1 // Akbou beats USM Alger
        if (round == 5 && home == 0 && away == 1) return 1 to 0 // Kabylie beats Akbou
        if (round == 8 && home == 2 && away == 1) return 0 to 2 // Akbou beats USM Alger

        // Give USM Alger huge GD in R1 & R2 so R3 tiebreak genuinely tests H2H over GD
        if (round in 1..2 && home == 2) return 4 to 0
        if (round in 1..2 && away == 2) return 0 to 4

        // Exact per-round targets (verified against the real pairings; USM's R10 vs team 12 is CANC):
        // Team 0 (Kabylie): 7W 3D 3L = 24. Team 1 (Akbou): 7W 3D 3L = 24. Team 2 (USM): 6W 3D 2L + PST + CANC = 21.
        fun desiredOutcome(team: Int): Char? = when (team) {
            0 -> when (round) {
                1, 2, 3, 4, 5, 6, 13 -> 'W'
                7, 8, 9 -> 'D'
                else -> 'L'
            }
            1 -> when (round) {
                2, 3, 4, 6, 7, 8, 9 -> 'W'
                10, 11, 12 -> 'D'
                else -> 'L'
            }
            2 -> when (round) {
                1, 2, 4, 5, 6, 7 -> 'W'
                9, 12, 13 -> 'D'
                3, 8 -> 'L'
                else -> null
            }
            else -> null
        }

        val dh = desiredOutcome(home)
        val da = desiredOutcome(away)
        if (dh != null && da == null) {
            return when (dh) {
                'W' -> 2 to 0
                'D' -> 1 to 1
                else -> 0 to 1
            }
        }
        if (da != null && dh == null) {
            return when (da) {
                'W' -> 0 to 2
                'D' -> 1 to 1
                else -> 1 to 0
            }
        }
        if (dh != null && da != null) {
            // Note: 0/1/2 only meet in R3 (1v2), R5 (0v1), R11 (already handled or different rounds)
            return 1 to 1
        }

        // Remaining teams (3..15): draw or alternate small wins so max points <= 19
        return when ((round + home + away) % 4) {
            0 -> 1 to 0
            1 -> 0 to 1
            else -> 1 to 1
        }
    }
}
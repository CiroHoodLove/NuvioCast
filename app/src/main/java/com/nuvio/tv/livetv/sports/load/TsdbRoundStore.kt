package com.nuvio.tv.livetv.sports.load

import java.io.File

data class TsdbSyncResult(
    val index: TsdbLeagueSeasonIndex,
    val table: TsdbRoundTable?,
    val lastCompleteTable: TsdbRoundTable?,
    val fixturesWindow: TsdbFixturesWindow?,
    val roster: List<TsdbRosterTeam>,
)

/**
 * L4 disk-backed round store per Design §6:
 * - rounds/<safeLeagueId>/<safeSeason>.json (atomic tmp+rename)
 * - table/<safeLeagueId>/<safeSeason>.json (epoch-pointed atomic aggregate + lastComplete fallback)
 * - index/<safeLeagueId>.json (active season, format, forward-only R_open, probe status, rollover pruning)
 * - Keeps only the open window + current aggregate in memory per league.
 */
class TsdbRoundStore(
    private val rootDir: File,
    private val client: TsdbClient,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val logger: (String) -> Unit = {},
) {
    private val openWindowMem = LinkedHashMap<String, Map<Int, TsdbStoredRound>>()
    private val tableMem = LinkedHashMap<String, TsdbRoundTable>()
    private val lastCompleteMem = LinkedHashMap<String, TsdbRoundTable>()

    suspend fun syncLeague(
        leagueId: String,
        tsdbLeagueId: String,
        apiKey: String,
        maxProbesPerCycle: Int = DEFAULT_MAX_PROBES_PER_CYCLE,
        maxBackfillRounds: Int = MAX_BACKFILLS_PER_SYNC,
        priorityTeamNames: Set<String> = emptySet(),
        stopWhenAllCovered: Boolean = false,
    ): TsdbSyncResult? {
        val now = nowMs()
        // T0 cycle budget (design call (b)): at most 2 index/next calls plus
        // [maxBackfillRounds] round fetches per sync (10 total at the harvest
        // setting of 8). Open-window, audit and probe calls count against the
        // same budget in priority (harvest) mode; plain syncs keep their
        // existing pacing via the shared limiter.
        val harvestMode = priorityTeamNames.isNotEmpty()
        val callBudget = 2 + maxBackfillRounds
        var tsdbCalls = 0
        suspend fun fetchCounted(
            season: String,
            round: Int,
            previous: TsdbStoredRound?,
            isAnchorNextRound: Boolean,
        ): TsdbStoredRound? {
            tsdbCalls++
            return fetchAndClassifyRound(tsdbLeagueId, season, round, apiKey, previous, isAnchorNextRound)
        }
        var index = readIndex(leagueId)

        // 1. Anchor if cold start, or daily anchor when season ended (rollover check).
        val needsAnchor = index == null ||
            (index.seasonEnded && now - index.lastAnchorAtMs >= TsdbRoundClassifier.DAY_MS)
        var anchorEvents: List<TsdbRoundEvent> = emptyList()
        if (needsAnchor) {
            tsdbCalls++
            val anchorBody = client.eventsNextLeague(tsdbLeagueId, apiKey).bodyOrNull()
            anchorEvents = anchorBody?.let {
                TsdbRoundClassifier.parseEventsJson(it, tsdbLeagueId)
            }.orEmpty()
            if (anchorEvents.isEmpty()) {
                tsdbCalls++
                val pastBody = client.eventsPastLeague(tsdbLeagueId, apiKey).bodyOrNull()
                anchorEvents = pastBody?.let {
                    TsdbRoundClassifier.parseEventsJson(it, tsdbLeagueId)
                }.orEmpty()
            }
            val discoveredSeason = anchorEvents.firstOrNull { it.strSeason.isNotBlank() }?.strSeason
                ?: run { tsdbCalls++; discoverSeasonViaLookupLeague(tsdbLeagueId, apiKey) }
                ?: index?.season
                ?: return null
            val detectedFormat = TsdbRoundClassifier.detectFormat(anchorEvents, index?.teamIds?.size)

            if (index == null) {
                val nextRound = selectAnchorNextRound(anchorEvents) ?: 1
                index = TsdbLeagueSeasonIndex(
                    leagueId = leagueId,
                    tsdbLeagueId = tsdbLeagueId,
                    season = discoveredSeason,
                    format = detectedFormat,
                    openRound = nextRound,
                    highestKnownRound = anchorEvents.maxOfOrNull { it.intRound } ?: nextRound,
                    seasonEnded = false,
                    lastAnchorAtMs = now,
                    teamIds = emptySet(),
                )
            } else if (discoveredSeason != index.season) {
                // Season rollover (§6.7): archive previous season, prune older than 1 prior season.
                archiveAndPruneOldSeasons(leagueId, oldSeason = index.season, newSeason = discoveredSeason)
                val nextRound = selectAnchorNextRound(anchorEvents) ?: 1
                index = TsdbLeagueSeasonIndex(
                    leagueId = leagueId,
                    tsdbLeagueId = tsdbLeagueId,
                    season = discoveredSeason,
                    format = detectedFormat,
                    openRound = nextRound.coerceAtLeast(1),
                    highestKnownRound = anchorEvents.maxOfOrNull { it.intRound } ?: nextRound.coerceAtLeast(1),
                    seasonEnded = false,
                    lastAnchorAtMs = now,
                    teamIds = emptySet(),
                )
            } else {
                // Forward-only R_open (§6.3 step 6): never regress below cached R_open on postponed anchor.
                val anchorNext = selectAnchorNextRound(anchorEvents)
                val updatedOpen = if (anchorNext != null && anchorNext > index.openRound) {
                    anchorNext
                } else {
                    index.openRound
                }
                index = index.copy(
                    lastAnchorAtMs = now,
                    seasonEnded = if (anchorEvents.any { TsdbRoundClassifier.classifyEvent(it) != TsdbRoundClassifier.EventKind.TERMINAL }) false else index.seasonEnded,
                    openRound = updatedOpen,
                )
            }
            writeIndex(index)
        }

        val activeIndex = index ?: return null

        if (activeIndex.format == TsdbLeagueFormat.NO_ROUNDS) {
            // Without a fresh anchor, serve the stored rounds' events instead of an empty window.
            val storedRounds = readRoundsFile(leagueId, activeIndex.season)
            val windowEvents = anchorEvents.ifEmpty {
                storedRounds.values.sortedBy { it.round }.flatMap { it.events }
            }
            return TsdbSyncResult(
                index = activeIndex,
                table = null,
                lastCompleteTable = null,
                fixturesWindow = TsdbFixturesWindow(
                    leagueId = leagueId,
                    season = activeIndex.season,
                    openRound = windowEvents.maxOfOrNull { it.intRound } ?: 0,
                    isPartialSource = true,
                    upcoming = windowEvents.filter { it.normalizedStatus != TsdbMatchStatus.FT },
                    recentResults = windowEvents.filter { it.normalizedStatus == TsdbMatchStatus.FT },
                    postponed = windowEvents.filter { it.normalizedStatus == TsdbMatchStatus.PST },
                ),
                roster = emptyList(),
            )
        }

        val seasonRounds = readRoundsFile(leagueId, activeIndex.season).toMutableMap()
        var currentOpen = activeIndex.openRound.coerceAtLeast(1)
        val highestNonEmptyRound = seasonRounds.values
            .filter { it.state != TsdbRoundState.EMPTY }
            .maxOfOrNull { it.round } ?: 0
        var highestKnown = maxOf(
            if (seasonRounds[activeIndex.highestKnownRound]?.state == TsdbRoundState.EMPTY) highestNonEmptyRound
            else activeIndex.highestKnownRound,
            highestNonEmptyRound,
        )
        var seasonEnded = activeIndex.seasonEnded

        // Harvest mode (design call (b)): badges riding free in anchor
        // (eventsnextleague) and eventsseason responses are harvested before
        // any round fetch, so group rounds are only fetched for clubs still
        // uncovered. Coverage is by normalized name; the caller's matcher
        // bridging remains the authority on identity.
        val priorityNorm = priorityTeamNames.mapNotNull { NameNormalizer.normalize(it) }.toSet()
        val freeEvents = ArrayList<TsdbRoundEvent>()
        fun badgeNamesSoFar(): Set<String> {
            val names = HashSet<String>()
            fun addEv(ev: TsdbRoundEvent) {
                if (ev.idLeague.isNotEmpty() && ev.idLeague != tsdbLeagueId) return
                if (!ev.homeBadge.isNullOrBlank()) NameNormalizer.normalize(ev.strHomeTeam)?.let(names::add)
                if (!ev.awayBadge.isNullOrBlank()) NameNormalizer.normalize(ev.strAwayTeam)?.let(names::add)
            }
            seasonRounds.values.forEach { r -> r.events.forEach(::addEv) }
            freeEvents.forEach(::addEv)
            return names
        }
        fun unbridgedPriority(): Set<String> = priorityNorm - badgeNamesSoFar()
        fun allCovered(): Boolean =
            priorityNorm.isNotEmpty() && (unbridgedPriority().isEmpty() || badgeNamesSoFar().size >= priorityNorm.size)
        if (harvestMode) {
            freeEvents += anchorEvents
            if (!allCovered() && tsdbCalls < callBudget) {
                tsdbCalls++
                val seasonBody = client.eventsSeason(tsdbLeagueId, activeIndex.season, apiKey).bodyOrNull()
                seasonBody?.let { freeEvents += TsdbRoundClassifier.parseEventsJson(it, tsdbLeagueId) }
            }
        }

        if (activeIndex.format == TsdbLeagueFormat.ROUND_ROBIN && !seasonEnded) {
            val latestClosedBefore = seasonRounds.values
                .filter { it.state == TsdbRoundState.CLOSED }
                .maxOfOrNull { it.round }

            // 2. Ensure R_open is fetched/refreshed and advance forward if CLOSED/HOLE.
            var probesUsed = 0
            while (probesUsed <= maxProbesPerCycle) {
                val existing = seasonRounds[currentOpen]
                val isOpenStale = existing == null ||
                    TsdbRoundClassifier.isRoundStale(existing, isLatestClosed = false, nowMs = now)
                val roundObj = if (isOpenStale) {
                    val fetched = fetchCounted(
                        season = activeIndex.season,
                        round = currentOpen,
                        previous = existing,
                        isAnchorNextRound = true,
                    )
                    if (fetched != null) {
                        seasonRounds[currentOpen] = fetched
                        if (fetched.state != TsdbRoundState.EMPTY) {
                            highestKnown = maxOf(highestKnown, currentOpen)
                        }
                    }
                    fetched ?: existing
                } else existing

                if (roundObj == null) break
                if (roundObj.state == TsdbRoundState.EMPTY) {
                    val lastClosed = seasonRounds.values
                        .filter { it.state == TsdbRoundState.CLOSED }
                        .maxOfOrNull { it.round } ?: 0
                    if (lastClosed > 0 && lastClosed >= highestKnown) {
                        seasonEnded = true
                    }
                    break
                }
                if (roundObj.state == TsdbRoundState.CLOSED || roundObj.state == TsdbRoundState.HOLE) {
                    if (probesUsed >= maxProbesPerCycle) break
                    probesUsed++
                    currentOpen++
                } else {
                    break
                }
            }

            // 3. Refresh R_open + 1 and R_open + 2 (future window) if missing or stale.
            if (!seasonEnded) {
                for (r in (currentOpen + 1)..(currentOpen + 2)) {
                    val existing = seasonRounds[r]
                    if (existing == null || TsdbRoundClassifier.isRoundStale(existing, isLatestClosed = false, nowMs = now)) {
                        val fetched = fetchCounted(
                            season = activeIndex.season,
                            round = r,
                            previous = existing,
                            isAnchorNextRound = false,
                        )
                        if (fetched != null) {
                            seasonRounds[r] = fetched
                            if (fetched.state != TsdbRoundState.EMPTY) {
                                highestKnown = maxOf(highestKnown, r)
                            } else {
                                break
                            }
                        }
                    }
                }
            }

            // 4. Refresh any HOLE rounds whose TTL expired (24h < 14d, then 7d).
            // Backfill is capped per sync (T0 pacing budget: ~3s per TSDB call through the
            // shared limiter); first fill completes over the next syncs, table stays
            // PARTIAL (never displayed) until contiguous. In harvest mode the
            // candidates are ordered group-rounds-first (rounds 1..6 carry every
            // group-stage club, i.e. the unbridged row teams), the cycle budget
            // caps total calls, and fetching stops as soon as every priority
            // team has a badge (16/16 for a CAF table).
            var backfillsUsed = 0
            val backfillCandidates = (1 until currentOpen).filter { r ->
                val e = seasonRounds[r]
                e == null || (e.state == TsdbRoundState.HOLE &&
                    TsdbRoundClassifier.isRoundStale(e, isLatestClosed = false, nowMs = now))
            }
            val orderedCandidates = if (harvestMode) {
                backfillCandidates.sortedWith(compareBy({ r: Int -> if (r in 1..6) 0 else 1 }, { it }))
            } else {
                backfillCandidates
            }
            for (r in orderedCandidates) {
                if (stopWhenAllCovered && allCovered()) break
                if (harvestMode && tsdbCalls >= callBudget) break
                val existing = seasonRounds[r]
                if (existing == null) {
                    if (backfillsUsed >= maxBackfillRounds) continue
                    backfillsUsed++
                    // Backfill missing historical round (skipping never-overwrite CLOSED).
                    val fetched = fetchCounted(
                        season = activeIndex.season,
                        round = r,
                        previous = null,
                        isAnchorNextRound = false,
                    )
                    if (fetched != null) {
                        seasonRounds[r] = fetched
                        highestKnown = maxOf(highestKnown, r)
                    }
                } else {
                    val fetched = fetchCounted(
                        season = activeIndex.season,
                        round = r,
                        previous = existing,
                        isAnchorNextRound = false,
                    )
                    if (fetched != null) seasonRounds[r] = fetched
                }
            }

            // 5. Weekly audit of the latest closed round only (§6.2 / §6.5).
            val latestClosed = seasonRounds.values
                .filter { it.state == TsdbRoundState.CLOSED }
                .maxOfOrNull { it.round } ?: latestClosedBefore
            if (latestClosed != null && !(harvestMode && tsdbCalls >= callBudget)) {
                val closedRound = seasonRounds[latestClosed]
                if (closedRound != null &&
                    TsdbRoundClassifier.isRoundStale(closedRound, isLatestClosed = true, nowMs = now)
                ) {
                    val audited = fetchCounted(
                        season = activeIndex.season,
                        round = latestClosed,
                        previous = closedRound,
                        isAnchorNextRound = false,
                    )
                    if (audited != null) {
                        seasonRounds[latestClosed] = audited.copy(lastAuditedAtMs = now)
                    }
                }
            }

            writeRoundsFileAtomic(leagueId, activeIndex.season, seasonRounds)
        }

        // 6. Build roster from validated round events (never lookup_all_teams.php).
        // Harvest mode additionally merges badges from the free anchor/season
        // responses so clubs covered without a round fetch still bridge.
        val rosterFromRounds = TsdbRoundTableBuilder.extractRosterFromRounds(tsdbLeagueId, seasonRounds.values)
        val roster = if (freeEvents.isEmpty()) {
            rosterFromRounds
        } else {
            val byId = LinkedHashMap<String, TsdbRosterTeam>()
            rosterFromRounds.forEach { byId[it.teamId] = it }
            for (ev in freeEvents) {
                if (ev.idLeague.isNotEmpty() && ev.idLeague != tsdbLeagueId) continue
                val h = byId[ev.idHomeTeam]
                if (h == null || (h.badgeUrl == null && ev.homeBadge != null)) {
                    byId[ev.idHomeTeam] = TsdbRosterTeam(ev.idHomeTeam, ev.strHomeTeam, ev.homeBadge ?: h?.badgeUrl)
                }
                val a = byId[ev.idAwayTeam]
                if (a == null || (a.badgeUrl == null && ev.awayBadge != null)) {
                    byId[ev.idAwayTeam] = TsdbRosterTeam(ev.idAwayTeam, ev.strAwayTeam, ev.awayBadge ?: a?.badgeUrl)
                }
            }
            byId.values.sortedBy { it.name.lowercase(java.util.Locale.US) }
        }
        val teamIds = roster.mapTo(LinkedHashSet()) { it.teamId }

        // 7. Build round-based table aggregate + optional monthly TABLE_PROBE (§6.6).
        val roundTable = if (activeIndex.format == TsdbLeagueFormat.ROUND_ROBIN) {
            TsdbRoundTableBuilder.buildTable(
                leagueId = leagueId,
                tsdbLeagueId = tsdbLeagueId,
                season = activeIndex.season,
                openRound = currentOpen,
                rounds = seasonRounds,
                nowMs = now,
            )
        } else null

        var probeStatus = activeIndex.probeStatus
        var probeAt = activeIndex.probeAtMs
        val probeDue = probeStatus == null || probeAt == null || (now - probeAt >= PROBE_RETRY_MS)
        if (probeDue && activeIndex.format != TsdbLeagueFormat.NO_ROUNDS &&
            !(harvestMode && tsdbCalls >= callBudget)
        ) {
            tsdbCalls++
            val probeResp = client.lookupTable(tsdbLeagueId, activeIndex.season, apiKey)
            probeAt = now
            when (probeResp) {
                is TsdbApiResult.Success -> {
                    val probeRows = TsdbRoundTableBuilder.parseLookupTableRows(probeResp.body)
                    probeStatus = TsdbRoundTableBuilder.validateLookupTableProbe(
                        rows = probeRows,
                        distinctTeamCount = teamIds.size,
                        holeCount = roundTable?.holeRounds?.size ?: 0,
                    )
                    if (probeStatus == TsdbTableProbeStatus.OK && roundTable != null &&
                        probeRows.map { it.teamId to it.points } != roundTable.rows.map { it.teamId to it.points }
                    ) {
                        logger("L4 TABLE_PROBE mismatch on $leagueId (${activeIndex.season}): preferring round-built table")
                    }
                }
                is TsdbApiResult.RateLimited, is TsdbApiResult.TransientFailure, is TsdbApiResult.PermanentFailure -> {
                    probeStatus = TsdbTableProbeStatus.ERROR
                }
            }
        }

        val updatedIndex = activeIndex.copy(
            openRound = currentOpen,
            highestKnownRound = highestKnown,
            seasonEnded = seasonEnded,
            teamIds = if (teamIds.isNotEmpty()) teamIds else activeIndex.teamIds,
            probeStatus = probeStatus,
            probeAtMs = probeAt,
        )
        writeIndex(updatedIndex)

        var lastComplete = readLastCompleteTable(leagueId, updatedIndex.season) ?: lastCompleteMem[leagueId]
        if (roundTable != null) {
            tableMem[leagueId] = roundTable
            if (roundTable.status != TsdbTableStatus.PARTIAL && roundTable.rows.isNotEmpty()) {
                lastComplete = roundTable
                lastCompleteMem[leagueId] = roundTable
            }
            writeTableAggregateAtomic(leagueId, updatedIndex.season, roundTable, lastComplete)
        }

        val window = buildFixturesWindow(leagueId, updatedIndex.season, currentOpen, seasonRounds)
        // Retain only open window (R_open .. R_open+2) in memory for T0 memory budget (~6 KB/league).
        openWindowMem[leagueId] = seasonRounds.filterKeys { it in currentOpen..(currentOpen + 2) }

        return TsdbSyncResult(
            index = updatedIndex,
            table = roundTable,
            lastCompleteTable = lastComplete,
            fixturesWindow = window,
            roster = roster,
        )
    }

    fun buildFixturesWindow(
        leagueId: String,
        season: String,
        openRound: Int,
        rounds: Map<Int, TsdbStoredRound>,
    ): TsdbFixturesWindow {
        val upcomingRounds = (openRound..(openRound + 2)).mapNotNull { rounds[it] }
        val upcoming = upcomingRounds.flatMap { it.events }

        val lastTwoClosed = rounds.values
            .filter { it.state == TsdbRoundState.CLOSED && it.round < openRound }
            .sortedByDescending { it.round }
            .take(2)
            .flatMap { it.events }

        // Keep postponed/suspended fixtures from HOLE rounds (e.g., Round 11 PST derby) in the window.
        val holePostponed = rounds.values
            .filter { it.state == TsdbRoundState.HOLE }
            .flatMap { it.events }
            .filter {
                val kind = TsdbRoundClassifier.classifyEvent(it)
                kind == TsdbRoundClassifier.EventKind.POSTPONED || kind == TsdbRoundClassifier.EventKind.NOT_STARTED
            }

        return TsdbFixturesWindow(
            leagueId = leagueId,
            season = season,
            openRound = openRound,
            isPartialSource = false,
            upcoming = upcoming,
            recentResults = lastTwoClosed,
            postponed = holePostponed,
        )
    }

    private suspend fun discoverSeasonViaLookupLeague(tsdbLeagueId: String, apiKey: String): String? {
        val body = client.lookupLeague(tsdbLeagueId, apiKey).bodyOrNull() ?: return null
        val root = TsdbJson.parseObject(body) ?: return null
        val leagueObj = TsdbJson.arr(root["leagues"])?.firstOrNull()?.let { TsdbJson.obj(it) } ?: return null
        return TsdbJson.str(leagueObj, "strCurrentSeason")
    }

    private suspend fun fetchAndClassifyRound(
        tsdbLeagueId: String,
        season: String,
        round: Int,
        apiKey: String,
        previous: TsdbStoredRound?,
        isAnchorNextRound: Boolean,
    ): TsdbStoredRound? {
        val result = client.eventsRound(tsdbLeagueId, round, season, apiKey)
        val body = result.bodyOrNull() ?: return null
        val events = TsdbRoundClassifier.parseEventsJson(body, tsdbLeagueId)
        val now = nowMs()
        val state = TsdbRoundClassifier.classifyRound(events, now, isAnchorNextRound)
        val firstHoleAt = when {
            state != TsdbRoundState.HOLE -> null
            previous?.state == TsdbRoundState.HOLE -> previous.firstHoleAtMs ?: now
            else -> now
        }
        val lastAuditedAt = if (state == TsdbRoundState.CLOSED) {
            previous?.lastAuditedAtMs ?: now
        } else null
        return TsdbStoredRound(
            round = round,
            state = state,
            fetchedAtMs = now,
            firstHoleAtMs = firstHoleAt,
            lastAuditedAtMs = lastAuditedAt,
            events = events,
        )
    }

    private fun selectAnchorNextRound(events: List<TsdbRoundEvent>): Int? {
        val withRound = events.filter { it.intRound > 0 }
        if (withRound.isEmpty()) return null
        val nonPostponed = withRound.filter {
            TsdbRoundClassifier.classifyEvent(it) != TsdbRoundClassifier.EventKind.POSTPONED
        }
        return (nonPostponed.ifEmpty { withRound }).minOfOrNull { it.intRound }
    }

    // ------------------------------------------------------------------ atomic disk persistence

    private fun safe(id: String): String =
        id.replace(Regex("[^a-zA-Z0-9._-]+"), "_").trim('_').ifEmpty { "league" }

    private fun indexFile(leagueId: String): File =
        File(File(rootDir, "index"), "${safe(leagueId)}.json")

    private fun roundsFile(leagueId: String, season: String): File =
        File(File(rootDir, "rounds"), safe(leagueId)).let { File(it, "${safe(season)}.json") }

    private fun tableFile(leagueId: String, season: String): File =
        File(File(rootDir, "table"), safe(leagueId)).let { File(it, "${safe(season)}.json") }

    private fun writeAtomic(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content)
        if (target.exists() && !tmp.renameTo(target)) {
            target.writeText(content)
            tmp.delete()
        } else if (!target.exists() && !tmp.renameTo(target)) {
            target.writeText(content)
            tmp.delete()
        }
    }

    private fun readIndex(leagueId: String): TsdbLeagueSeasonIndex? {
        val f = indexFile(leagueId)
        if (!f.exists()) return null
        val obj = runCatching { TsdbJson.parseObject(f.readText()) }.getOrNull() ?: return null
        val season = TsdbJson.str(obj, "season") ?: return null
        val formatName = TsdbJson.str(obj, "format") ?: TsdbLeagueFormat.ROUND_ROBIN.name
        val format = runCatching { TsdbLeagueFormat.valueOf(formatName) }.getOrDefault(TsdbLeagueFormat.ROUND_ROBIN)
        val probeName = TsdbJson.str(obj, "probeStatus")
        val probe = probeName?.let { runCatching { TsdbTableProbeStatus.valueOf(it) }.getOrNull() }
        val teams = TsdbJson.arr(obj["teamIds"]).orEmpty().mapNotNull { it?.toString()?.takeIf(String::isNotBlank) }.toSet()
        return TsdbLeagueSeasonIndex(
            leagueId = TsdbJson.str(obj, "leagueId") ?: leagueId,
            tsdbLeagueId = TsdbJson.str(obj, "tsdbLeagueId") ?: return null,
            season = season,
            format = format,
            openRound = TsdbJson.int(obj, "openRound") ?: 1,
            highestKnownRound = TsdbJson.int(obj, "highestKnownRound") ?: 1,
            seasonEnded = TsdbJson.bool(obj, "seasonEnded"),
            lastAnchorAtMs = TsdbJson.long(obj, "lastAnchorAtMs") ?: 0L,
            teamIds = teams,
            probeStatus = probe,
            probeAtMs = TsdbJson.long(obj, "probeAtMs"),
            readOnly = TsdbJson.bool(obj, "readOnly"),
        )
    }

    private fun writeIndex(index: TsdbLeagueSeasonIndex) {
        val map = linkedMapOf<String, Any?>(
            "leagueId" to index.leagueId,
            "tsdbLeagueId" to index.tsdbLeagueId,
            "season" to index.season,
            "format" to index.format.name,
            "openRound" to index.openRound,
            "highestKnownRound" to index.highestKnownRound,
            "seasonEnded" to index.seasonEnded,
            "lastAnchorAtMs" to index.lastAnchorAtMs,
            "teamIds" to index.teamIds.toList(),
            "probeStatus" to index.probeStatus?.name,
            "probeAtMs" to index.probeAtMs,
            "readOnly" to index.readOnly,
        )
        writeAtomic(indexFile(index.leagueId), TsdbJson.stringify(map))
    }

    fun readRoundsFile(leagueId: String, season: String): Map<Int, TsdbStoredRound> {
        val f = roundsFile(leagueId, season)
        if (!f.exists()) return emptyMap()
        val obj = runCatching { TsdbJson.parseObject(f.readText()) }.getOrNull() ?: return emptyMap()
        val roundsObj = TsdbJson.obj(obj["rounds"]) ?: return emptyMap()
        val out = LinkedHashMap<Int, TsdbStoredRound>(roundsObj.size)
        for ((k, v) in roundsObj) {
            val rNum = k.toIntOrNull() ?: continue
            val rMap = TsdbJson.obj(v) ?: continue
            val state = TsdbJson.str(rMap, "state")
                ?.let { runCatching { TsdbRoundState.valueOf(it) }.getOrNull() }
                ?: continue
            val eventsList = TsdbJson.arr(rMap["events"]).orEmpty().mapNotNull { deserializeEvent(TsdbJson.obj(it)) }
            out[rNum] = TsdbStoredRound(
                round = rNum,
                state = state,
                fetchedAtMs = TsdbJson.long(rMap, "fetchedAtMs") ?: 0L,
                firstHoleAtMs = TsdbJson.long(rMap, "firstHoleAtMs"),
                lastAuditedAtMs = TsdbJson.long(rMap, "lastAuditedAtMs"),
                events = eventsList,
            )
        }
        return out
    }

    private fun writeRoundsFileAtomic(leagueId: String, season: String, rounds: Map<Int, TsdbStoredRound>) {
        val roundsMap = LinkedHashMap<String, Any?>()
        for (rNum in rounds.keys.sorted()) {
            val r = rounds.getValue(rNum)
            roundsMap[rNum.toString()] = linkedMapOf<String, Any?>(
                "round" to r.round,
                "state" to r.state.name,
                "fetchedAtMs" to r.fetchedAtMs,
                "firstHoleAtMs" to r.firstHoleAtMs,
                "lastAuditedAtMs" to r.lastAuditedAtMs,
                "events" to r.events.map(::serializeEvent),
            )
        }
        val payload = linkedMapOf<String, Any?>(
            "leagueId" to leagueId,
            "season" to season,
            "rounds" to roundsMap,
        )
        writeAtomic(roundsFile(leagueId, season), TsdbJson.stringify(payload))
    }

    private fun readLastCompleteTable(leagueId: String, season: String): TsdbRoundTable? {
        val f = tableFile(leagueId, season)
        if (!f.exists()) return null
        val obj = runCatching { TsdbJson.parseObject(f.readText()) }.getOrNull() ?: return null
        val lastCompleteObj = TsdbJson.obj(obj["lastComplete"]) ?: return null
        return deserializeTable(lastCompleteObj)
    }

    fun readStoredTableEnvelope(leagueId: String, season: String): Pair<TsdbRoundTable?, TsdbRoundTable?> {
        val f = tableFile(leagueId, season)
        if (!f.exists()) return null to null
        val obj = runCatching { TsdbJson.parseObject(f.readText()) }.getOrNull() ?: return null to null
        return deserializeTable(TsdbJson.obj(obj["current"])) to deserializeTable(TsdbJson.obj(obj["lastComplete"]))
    }

    private fun writeTableAggregateAtomic(
        leagueId: String,
        season: String,
        current: TsdbRoundTable,
        lastComplete: TsdbRoundTable?,
    ) {
        val existingEpoch = runCatching {
            val f = tableFile(leagueId, season)
            if (f.exists()) TsdbJson.long(TsdbJson.parseObject(f.readText()), "epoch") ?: 0L else 0L
        }.getOrDefault(0L)
        val payload = linkedMapOf<String, Any?>(
            "epoch" to (existingEpoch + 1L),
            "current" to serializeTable(current),
            "lastComplete" to lastComplete?.let(::serializeTable),
        )
        writeAtomic(tableFile(leagueId, season), TsdbJson.stringify(payload))
    }

    private fun archiveAndPruneOldSeasons(leagueId: String, oldSeason: String, newSeason: String) {
        val roundsDir = File(File(rootDir, "rounds"), safe(leagueId))
        val tableDir = File(File(rootDir, "table"), safe(leagueId))
        val keepFiles = setOf("${safe(oldSeason)}.json", "${safe(newSeason)}.json")
        roundsDir.listFiles()?.filter { it.isFile && it.name !in keepFiles }?.forEach { it.delete() }
        tableDir.listFiles()?.filter { it.isFile && it.name !in keepFiles }?.forEach { it.delete() }
    }

    private fun serializeEvent(ev: TsdbRoundEvent): Map<String, Any?> = linkedMapOf(
        "idEvent" to ev.idEvent,
        "idLeague" to ev.idLeague,
        "strSeason" to ev.strSeason,
        "intRound" to ev.intRound,
        "dateEvent" to ev.dateEvent,
        "strTime" to ev.strTime,
        "strTimestamp" to ev.strTimestamp,
        "startMs" to ev.startMs,
        "hasTime" to ev.hasTime,
        "rawStatus" to ev.rawStatus,
        "normalizedStatus" to ev.normalizedStatus.name,
        "isVoid" to ev.isVoid,
        "isLive" to ev.isLive,
        "idHomeTeam" to ev.idHomeTeam,
        "strHomeTeam" to ev.strHomeTeam,
        "homeBadge" to ev.homeBadge,
        "idAwayTeam" to ev.idAwayTeam,
        "strAwayTeam" to ev.strAwayTeam,
        "awayBadge" to ev.awayBadge,
        "homeScore" to ev.homeScore,
        "awayScore" to ev.awayScore,
        "strVenue" to ev.strVenue,
        "strGroup" to ev.strGroup,
    )

    private fun deserializeEvent(m: Map<String, Any?>?): TsdbRoundEvent? {
        if (m == null) return null
        val idEvent = TsdbJson.str(m, "idEvent") ?: return null
        val home = TsdbJson.str(m, "strHomeTeam") ?: return null
        val away = TsdbJson.str(m, "strAwayTeam") ?: return null
        val normSt = TsdbJson.str(m, "normalizedStatus")
            ?.let { runCatching { TsdbMatchStatus.valueOf(it) }.getOrNull() }
            ?: TsdbMatchStatus.NS
        return TsdbRoundEvent(
            idEvent = idEvent,
            idLeague = TsdbJson.str(m, "idLeague").orEmpty(),
            strSeason = TsdbJson.str(m, "strSeason").orEmpty(),
            intRound = TsdbJson.int(m, "intRound") ?: 0,
            dateEvent = TsdbJson.str(m, "dateEvent").orEmpty(),
            strTime = TsdbJson.str(m, "strTime").orEmpty(),
            strTimestamp = TsdbJson.str(m, "strTimestamp").orEmpty(),
            startMs = TsdbJson.long(m, "startMs") ?: 0L,
            hasTime = TsdbJson.bool(m, "hasTime"),
            rawStatus = TsdbJson.str(m, "rawStatus").orEmpty(),
            normalizedStatus = normSt,
            isVoid = TsdbJson.bool(m, "isVoid"),
            isLive = TsdbJson.bool(m, "isLive"),
            idHomeTeam = TsdbJson.str(m, "idHomeTeam").orEmpty(),
            strHomeTeam = home,
            homeBadge = TsdbJson.str(m, "homeBadge"),
            idAwayTeam = TsdbJson.str(m, "idAwayTeam").orEmpty(),
            strAwayTeam = away,
            awayBadge = TsdbJson.str(m, "awayBadge"),
            homeScore = TsdbJson.int(m, "homeScore"),
            awayScore = TsdbJson.int(m, "awayScore"),
            strVenue = TsdbJson.str(m, "strVenue"),
            strGroup = TsdbJson.str(m, "strGroup"),
        )
    }

    private fun serializeTable(t: TsdbRoundTable): Map<String, Any?> = linkedMapOf(
        "leagueId" to t.leagueId,
        "tsdbLeagueId" to t.tsdbLeagueId,
        "season" to t.season,
        "status" to t.status.name,
        "asOfRound" to t.asOfRound,
        "targetRound" to t.targetRound,
        "includedRounds" to t.includedRounds.toList(),
        "holeRounds" to t.holeRounds,
        "postponedFixtures" to t.postponedFixtures.map(::serializeEvent),
        "rows" to t.rows.map { r ->
            linkedMapOf<String, Any?>(
                "rank" to r.rank,
                "teamId" to r.teamId,
                "name" to r.name,
                "badge" to r.badge,
                "played" to r.played,
                "won" to r.won,
                "drawn" to r.drawn,
                "lost" to r.lost,
                "gf" to r.gf,
                "ga" to r.ga,
                "gd" to r.gd,
                "points" to r.points,
                "form" to r.form,
                "note" to r.note,
            )
        },
        "sourceLabel" to t.sourceLabel,
        "updatedAtMs" to t.updatedAtMs,
    )

    private fun deserializeTable(m: Map<String, Any?>?): TsdbRoundTable? {
        if (m == null) return null
        val leagueId = TsdbJson.str(m, "leagueId") ?: return null
        val tsdbId = TsdbJson.str(m, "tsdbLeagueId") ?: return null
        val season = TsdbJson.str(m, "season") ?: return null
        val status = TsdbJson.str(m, "status")
            ?.let { runCatching { TsdbTableStatus.valueOf(it) }.getOrNull() }
            ?: return null
        val rows = TsdbJson.arr(m["rows"]).orEmpty().mapNotNull { item ->
            val r = TsdbJson.obj(item) ?: return@mapNotNull null
            TsdbTableRow(
                rank = TsdbJson.int(r, "rank") ?: 0,
                teamId = TsdbJson.str(r, "teamId") ?: return@mapNotNull null,
                name = TsdbJson.str(r, "name") ?: return@mapNotNull null,
                badge = TsdbJson.str(r, "badge"),
                played = TsdbJson.int(r, "played") ?: 0,
                won = TsdbJson.int(r, "won") ?: 0,
                drawn = TsdbJson.int(r, "drawn") ?: 0,
                lost = TsdbJson.int(r, "lost") ?: 0,
                gf = TsdbJson.int(r, "gf") ?: 0,
                ga = TsdbJson.int(r, "ga") ?: 0,
                gd = TsdbJson.int(r, "gd") ?: 0,
                points = TsdbJson.int(r, "points") ?: 0,
                form = TsdbJson.str(r, "form").orEmpty(),
                note = TsdbJson.str(r, "note").orEmpty(),
            )
        }
        val included = TsdbJson.arr(m["includedRounds"]).orEmpty().mapNotNull { it.toString().toIntOrNull() }.toSet()
        val holes = TsdbJson.arr(m["holeRounds"]).orEmpty().mapNotNull { it.toString().toIntOrNull() }
        val postponed = TsdbJson.arr(m["postponedFixtures"]).orEmpty().mapNotNull { deserializeEvent(TsdbJson.obj(it)) }
        return TsdbRoundTable(
            leagueId = leagueId,
            tsdbLeagueId = tsdbId,
            season = season,
            status = status,
            asOfRound = TsdbJson.int(m, "asOfRound") ?: 0,
            targetRound = TsdbJson.int(m, "targetRound") ?: 0,
            includedRounds = included,
            holeRounds = holes,
            postponedFixtures = postponed,
            rows = rows,
            sourceLabel = TsdbJson.str(m, "sourceLabel") ?: "Round results",
            updatedAtMs = TsdbJson.long(m, "updatedAtMs") ?: 0L,
        )
    }

    companion object {
        const val DEFAULT_MAX_PROBES_PER_CYCLE = 2
        const val MAX_BACKFILLS_PER_SYNC = 6
        const val PROBE_RETRY_MS = 30L * TsdbRoundClassifier.DAY_MS
    }
}
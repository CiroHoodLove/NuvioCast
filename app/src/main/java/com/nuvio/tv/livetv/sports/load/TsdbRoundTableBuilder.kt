package com.nuvio.tv.livetv.sports.load

import java.util.Locale

/**
 * Shared per-league tiebreak engine + L4 round-built standings builder (with mandatory
 * Last 5 chronological form) + roster extractor (strictly from round events).
 */
internal object TsdbRoundTableBuilder {

    private val H2H_FIRST_TSDB_IDS = setOf(
        "4753", "4865", // Algerian Ligue 1 / Ligue 2
        "4335", // Spanish La Liga
        "4332", // Italian Serie A
        "4344", // Portuguese Primeira Liga
        "4339", // Turkish Super Lig
        "4336", // Greek Super League
        "4813", // CAF Champions League
    )

    private val WINS_FIRST_TSDB_IDS = setOf(
        "4351", // Brazilian Serie A
        "4338", // Belgian Pro League
        "4346", // American Major League Soccer
    )

    private val GD_FIRST_TSDB_IDS = setOf(
        "4328", // English Premier League
        "4331", // German Bundesliga
        "4334", "4396", "4749", // French Ligue 1 / Ligue 2 / National
        "4358", // Norwegian Eliteserien
        "4347", // Swedish Allsvenskan
    )

    private val H2H_FIRST_COUNTRIES = setOf(
        "afc", "alg", "aut", "caf", "chn", "esp", "gre",
        "ind", "ita", "ksa", "por", "rus", "tur", "uefa",
        "mar", "tun", "egy",
    )

    private val WINS_FIRST_COUNTRIES = setOf(
        "bel", "bra", "usa",
    )

    private val GD_FIRST_COUNTRIES = setOf(
        "arg", "aus", "bol", "can", "chi", "col", "concacaf", "conmebol",
        "crc", "den", "ecu", "eng", "fifa", "fra", "ger", "gua",
        "hon", "jpn", "mex", "ned", "nor", "par", "per", "rsa",
        "sco", "slv", "swe", "uru", "ven",
    )

    fun tiebreakMode(tsdbId: String, appLeagueId: String): TsdbTiebreakMode {
        if (tsdbId in H2H_FIRST_TSDB_IDS) return TsdbTiebreakMode.H2H_FIRST
        if (tsdbId in WINS_FIRST_TSDB_IDS) return TsdbTiebreakMode.WINS_FIRST
        if (tsdbId in GD_FIRST_TSDB_IDS) return TsdbTiebreakMode.GD_FIRST
        val cc = appLeagueId.substringAfter('/').substringBefore('.').lowercase(Locale.US)
        if (cc in H2H_FIRST_COUNTRIES) return TsdbTiebreakMode.H2H_FIRST
        if (cc in WINS_FIRST_COUNTRIES) return TsdbTiebreakMode.WINS_FIRST
        if (cc in GD_FIRST_COUNTRIES) return TsdbTiebreakMode.GD_FIRST
        return TsdbTiebreakMode.GD_FIRST
    }

    private data class DatedResult(val dateKey: String, val seq: Int, val code: Char)

    private data class TeamAcc(
        val teamId: String,
        val name: String,
        var badge: String? = null,
        var played: Int = 0,
        var won: Int = 0,
        var drawn: Int = 0,
        var lost: Int = 0,
        var gf: Int = 0,
        var ga: Int = 0,
        val results: MutableList<DatedResult> = mutableListOf(),
    )

    private data class MatchScore(val homeId: String, val awayId: String, val hs: Int, val as_: Int)
    private data class MiniStat(var pts: Int = 0, var gf: Int = 0, var ga: Int = 0)

    fun buildTable(
        leagueId: String,
        tsdbLeagueId: String,
        season: String,
        openRound: Int,
        rounds: Map<Int, TsdbStoredRound>,
        nowMs: Long,
        mode: TsdbTiebreakMode = tiebreakMode(tsdbLeagueId, leagueId),
    ): TsdbRoundTable {
        val targetPriorEnd = (openRound - 1).coerceAtLeast(0)
        val missingRounds = ArrayList<Int>()
        val holeRounds = ArrayList<Int>()
        val postponedFixtures = ArrayList<TsdbRoundEvent>()
        var highestContiguous = 0
        var contiguousBroken = false

        for (r in 1..targetPriorEnd) {
            val stored = rounds[r]
            if (stored == null || stored.state == TsdbRoundState.EMPTY) {
                missingRounds += r
                contiguousBroken = true
            } else {
                if (!contiguousBroken) highestContiguous = r
                if (stored.state == TsdbRoundState.HOLE) {
                    holeRounds += r
                } else if (stored.state != TsdbRoundState.CLOSED) {
                    missingRounds += r
                }
            }
        }

        val status = when {
            missingRounds.isNotEmpty() -> TsdbTableStatus.PARTIAL
            holeRounds.isNotEmpty() -> TsdbTableStatus.COMPLETE_WITH_HOLES
            else -> TsdbTableStatus.COMPLETE
        }

        val teams = LinkedHashMap<String, TeamAcc>()
        val matches = ArrayList<MatchScore>()
        val includedRounds = LinkedHashSet<Int>()
        var seq = 0

        val roundNumbers = rounds.keys.sorted().filter { it in 1..maxOf(openRound, 1) }
        for (rNum in roundNumbers) {
            val stored = rounds[rNum] ?: continue
            if (stored.state == TsdbRoundState.EMPTY) continue
            if (stored.state == TsdbRoundState.CLOSED || stored.state == TsdbRoundState.HOLE) {
                includedRounds += rNum
            }
            for (ev in stored.events) {
                val homeAcc = teams.getOrPut(ev.idHomeTeam) {
                    TeamAcc(teamId = ev.idHomeTeam, name = ev.strHomeTeam, badge = ev.homeBadge)
                }
                if (homeAcc.badge == null && ev.homeBadge != null) homeAcc.badge = ev.homeBadge
                val awayAcc = teams.getOrPut(ev.idAwayTeam) {
                    TeamAcc(teamId = ev.idAwayTeam, name = ev.strAwayTeam, badge = ev.awayBadge)
                }
                if (awayAcc.badge == null && ev.awayBadge != null) awayAcc.badge = ev.awayBadge

                val kind = TsdbRoundClassifier.classifyEvent(ev)
                if (kind == TsdbRoundClassifier.EventKind.POSTPONED && rNum <= targetPriorEnd) {
                    postponedFixtures += ev
                }
                if (kind != TsdbRoundClassifier.EventKind.TERMINAL) continue
                val hs = ev.homeScore ?: continue
                val as_ = ev.awayScore ?: continue

                if (rNum == openRound) includedRounds += rNum

                val dateKey = if (ev.dateEvent.length == 10 && ev.dateEvent[4] == '-' && ev.dateEvent[7] == '-') {
                    ev.dateEvent
                } else ""
                val matchSeq = seq++

                homeAcc.played++
                awayAcc.played++
                homeAcc.gf += hs
                homeAcc.ga += as_
                awayAcc.gf += as_
                awayAcc.ga += hs

                when {
                    hs > as_ -> {
                        homeAcc.won++
                        awayAcc.lost++
                        homeAcc.results.add(DatedResult(dateKey, matchSeq, 'W'))
                        awayAcc.results.add(DatedResult(dateKey, matchSeq, 'L'))
                    }
                    hs < as_ -> {
                        awayAcc.won++
                        homeAcc.lost++
                        awayAcc.results.add(DatedResult(dateKey, matchSeq, 'W'))
                        homeAcc.results.add(DatedResult(dateKey, matchSeq, 'L'))
                    }
                    else -> {
                        homeAcc.drawn++
                        awayAcc.drawn++
                        homeAcc.results.add(DatedResult(dateKey, matchSeq, 'D'))
                        awayAcc.results.add(DatedResult(dateKey, matchSeq, 'D'))
                    }
                }
                matches += MatchScore(ev.idHomeTeam, ev.idAwayTeam, hs, as_)
            }
        }

        val sorted = sortTeams(teams.values.toList(), matches, mode)
        val rows = sorted.mapIndexed { idx, acc ->
            val form = acc.results
                .sortedWith(compareBy<DatedResult> { it.dateKey }.thenBy { it.seq })
                .takeLast(5)
                .joinToString("") { it.code.toString() }
            TsdbTableRow(
                rank = idx + 1,
                teamId = acc.teamId,
                name = acc.name,
                badge = acc.badge,
                played = acc.played,
                won = acc.won,
                drawn = acc.drawn,
                lost = acc.lost,
                gf = acc.gf,
                ga = acc.ga,
                gd = acc.gf - acc.ga,
                points = acc.won * 3 + acc.drawn,
                form = form,
            )
        }

        val asOf = if (status == TsdbTableStatus.PARTIAL) highestContiguous else targetPriorEnd
        return TsdbRoundTable(
            leagueId = leagueId,
            tsdbLeagueId = tsdbLeagueId,
            season = season,
            status = status,
            asOfRound = asOf,
            targetRound = targetPriorEnd,
            includedRounds = includedRounds,
            holeRounds = holeRounds,
            postponedFixtures = postponedFixtures,
            rows = rows,
            sourceLabel = "Round results",
            updatedAtMs = nowMs,
        )
    }

    private fun sortTeams(
        teams: List<TeamAcc>,
        matches: List<MatchScore>,
        mode: TsdbTiebreakMode,
    ): List<TeamAcc> {
        fun pts(a: TeamAcc) = a.won * 3 + a.drawn
        fun gd(a: TeamAcc) = a.gf - a.ga

        fun miniStats(groupIds: Set<String>): Map<String, MiniStat> {
            val stats = HashMap<String, MiniStat>(groupIds.size)
            groupIds.forEach { stats[it] = MiniStat() }
            for (m in matches) {
                if (m.homeId !in groupIds || m.awayId !in groupIds) continue
                val h = stats.getValue(m.homeId)
                val a = stats.getValue(m.awayId)
                h.gf += m.hs
                h.ga += m.as_
                a.gf += m.as_
                a.ga += m.hs
                when {
                    m.hs > m.as_ -> h.pts += 3
                    m.hs < m.as_ -> a.pts += 3
                    else -> {
                        h.pts++
                        a.pts++
                    }
                }
            }
            return stats
        }

        return teams.groupBy { pts(it) }.entries
            .sortedByDescending { it.key }
            .flatMap { (_, group) ->
                if (group.size <= 1) {
                    group
                } else {
                    val mini = miniStats(group.map { it.teamId }.toSet())
                    fun mPts(t: TeamAcc) = mini[t.teamId]?.pts ?: 0
                    fun mGd(t: TeamAcc) = (mini[t.teamId]?.gf ?: 0) - (mini[t.teamId]?.ga ?: 0)
                    fun mGf(t: TeamAcc) = mini[t.teamId]?.gf ?: 0
                    when (mode) {
                        TsdbTiebreakMode.H2H_FIRST -> group.sortedWith(
                            compareByDescending<TeamAcc> { mPts(it) }
                                .thenByDescending { mGd(it) }
                                .thenByDescending { mGf(it) }
                                .thenByDescending { gd(it) }
                                .thenByDescending { it.gf }
                                .thenBy { it.name.lowercase(Locale.US) }
                        )
                        TsdbTiebreakMode.WINS_FIRST -> group.sortedWith(
                            compareByDescending<TeamAcc> { it.won }
                                .thenByDescending { gd(it) }
                                .thenByDescending { it.gf }
                                .thenByDescending { mPts(it) }
                                .thenByDescending { mGd(it) }
                                .thenByDescending { mGf(it) }
                                .thenBy { it.name.lowercase(Locale.US) }
                        )
                        TsdbTiebreakMode.GD_FIRST -> group.sortedWith(
                            compareByDescending<TeamAcc> { gd(it) }
                                .thenByDescending { it.gf }
                                .thenByDescending { mPts(it) }
                                .thenByDescending { mGd(it) }
                                .thenByDescending { mGf(it) }
                                .thenBy { it.name.lowercase(Locale.US) }
                        )
                    }
                }
            }
    }

    /**
     * Extracts roster and badge URLs strictly from validated round events of the league/season.
     * Never uses lookup_all_teams.php.
     */
    fun extractRosterFromRounds(
        tsdbLeagueId: String,
        rounds: Collection<TsdbStoredRound>,
    ): List<TsdbRosterTeam> {
        val byId = LinkedHashMap<String, TsdbRosterTeam>()
        for (round in rounds) {
            for (ev in round.events) {
                if (ev.idLeague.isNotEmpty() && ev.idLeague != tsdbLeagueId) continue
                val existingH = byId[ev.idHomeTeam]
                if (existingH == null || (existingH.badgeUrl == null && ev.homeBadge != null)) {
                    byId[ev.idHomeTeam] = TsdbRosterTeam(
                        teamId = ev.idHomeTeam,
                        name = ev.strHomeTeam,
                        badgeUrl = ev.homeBadge ?: existingH?.badgeUrl,
                    )
                }
                val existingA = byId[ev.idAwayTeam]
                if (existingA == null || (existingA.badgeUrl == null && ev.awayBadge != null)) {
                    byId[ev.idAwayTeam] = TsdbRosterTeam(
                        teamId = ev.idAwayTeam,
                        name = ev.strAwayTeam,
                        badgeUrl = ev.awayBadge ?: existingA?.badgeUrl,
                    )
                }
            }
        }
        return byId.values.sortedBy { it.name.lowercase(Locale.US) }
    }

    fun validateLookupTableProbe(
        rows: List<TsdbTableRow>,
        distinctTeamCount: Int,
        holeCount: Int,
    ): TsdbTableProbeStatus {
        if (rows.isEmpty()) return TsdbTableProbeStatus.EMPTY
        if (distinctTeamCount > 0 && rows.size != distinctTeamCount) {
            return TsdbTableProbeStatus.PARTIAL
        }
        val minP = rows.minOf { it.played }
        val maxP = rows.maxOf { it.played }
        if (maxP - minP > holeCount.coerceAtLeast(0)) {
            return TsdbTableProbeStatus.PARTIAL
        }
        return TsdbTableProbeStatus.OK
    }

    fun parseLookupTableRows(rawJson: String): List<TsdbTableRow> {
        val root = TsdbJson.parseObject(rawJson) ?: return emptyList()
        val arr = TsdbJson.arr(root["table"]) ?: return emptyList()
        val out = ArrayList<TsdbTableRow>(arr.size)
        arr.forEachIndexed { idx, item ->
            val r = TsdbJson.obj(item) ?: return@forEachIndexed
            val teamId = TsdbJson.str(r, "idTeam") ?: return@forEachIndexed
            val name = TsdbJson.str(r, "strTeam") ?: return@forEachIndexed
            val badge = TsdbClient.normalizeBadgeUrl(
                TsdbJson.str(r, "strBadge") ?: TsdbJson.str(r, "strTeamBadge")
            )
            val played = TsdbJson.int(r, "intPlayed") ?: 0
            val won = TsdbJson.int(r, "intWin") ?: 0
            val drawn = TsdbJson.int(r, "intDraw") ?: 0
            val lost = TsdbJson.int(r, "intLoss") ?: 0
            val gf = TsdbJson.int(r, "intGoalsFor") ?: 0
            val ga = TsdbJson.int(r, "intGoalsAgainst") ?: 0
            val gd = TsdbJson.int(r, "intGoalDifference") ?: (gf - ga)
            val pts = TsdbJson.int(r, "intPoints") ?: (won * 3 + drawn)
            // TSDB lookuptable strForm is newest-first; normalize to chronological oldest-first.
            val rawForm = TsdbJson.str(r, "strForm").orEmpty()
            val chronoForm = rawForm.reversed()
            val note = TsdbJson.str(r, "strDescription").orEmpty()
            out.add(
                TsdbTableRow(
                    rank = TsdbJson.int(r, "intRank") ?: (idx + 1),
                    teamId = teamId,
                    name = name,
                    badge = badge,
                    played = played,
                    won = won,
                    drawn = drawn,
                    lost = lost,
                    gf = gf,
                    ga = ga,
                    gd = gd,
                    points = pts,
                    form = chronoForm,
                    note = note,
                )
            )
        }
        return out
    }

    fun toStandingsJsonString(
        table: TsdbRoundTable,
        lastCompleteFallback: TsdbRoundTable? = null,
    ): String? {
        val chosen = when (table.status) {
            TsdbTableStatus.COMPLETE, TsdbTableStatus.COMPLETE_WITH_HOLES -> table
            TsdbTableStatus.PARTIAL -> lastCompleteFallback?.takeIf {
                it.status != TsdbTableStatus.PARTIAL && it.rows.isNotEmpty()
            } ?: return null
        }
        val rowsList = chosen.rows.map { r ->
            linkedMapOf<String, Any?>(
                "id" to r.teamId,
                "name" to r.name,
                "badge" to r.badge,
                "pos" to r.rank,
                "p" to r.played.toString(),
                "w" to r.won.toString(),
                "d" to r.drawn.toString(),
                "l" to r.lost.toString(),
                "gd" to r.gd.toString(),
                "pts" to r.points.toString(),
                "form" to r.form,
                "note" to r.note,
            )
        }
        val payload = linkedMapOf<String, Any?>(
            "season" to chosen.season,
            "status" to chosen.status.name,
            "source" to chosen.sourceLabel,
            "asOfRound" to chosen.asOfRound,
            "holeRounds" to chosen.holeRounds,
            "table" to rowsList,
        )
        return TsdbJson.stringify(payload)
    }
}
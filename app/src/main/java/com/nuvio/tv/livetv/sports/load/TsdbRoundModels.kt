package com.nuvio.tv.livetv.sports.load

enum class TsdbLeagueFormat {
    ROUND_ROBIN,
    CUP,
    NO_ROUNDS,
}

enum class TsdbRoundState {
    CLOSED,
    OPEN,
    FUTURE,
    HOLE,
    EMPTY,
}

enum class TsdbTableStatus {
    COMPLETE,
    COMPLETE_WITH_HOLES,
    PARTIAL,
}

enum class TsdbTableProbeStatus {
    OK,
    EMPTY,
    PARTIAL,
    ERROR,
}

enum class TsdbMatchStatus {
    FT,
    NS,
    PST,
}

enum class TsdbTiebreakMode {
    /** Points, then head-to-head mini-table (pts, GD, GF), then overall GD, GF, name. */
    H2H_FIRST,
    /** Points, then overall GD, GF, name. */
    GD_FIRST,
    /** Points, then total wins, overall GD, GF, name. */
    WINS_FIRST,
}

data class TsdbRoundEvent(
    val idEvent: String,
    val idLeague: String,
    val strSeason: String,
    val intRound: Int,
    val dateEvent: String,
    val strTime: String,
    val strTimestamp: String,
    val startMs: Long,
    val hasTime: Boolean,
    val rawStatus: String,
    val normalizedStatus: TsdbMatchStatus,
    val isVoid: Boolean,
    val isLive: Boolean,
    val idHomeTeam: String,
    val strHomeTeam: String,
    val homeBadge: String?,
    val idAwayTeam: String,
    val strAwayTeam: String,
    val awayBadge: String?,
    val homeScore: Int?,
    val awayScore: Int?,
    val strVenue: String?,
    val strGroup: String?,
)

data class TsdbStoredRound(
    val round: Int,
    val state: TsdbRoundState,
    val fetchedAtMs: Long,
    val firstHoleAtMs: Long?,
    val lastAuditedAtMs: Long?,
    val events: List<TsdbRoundEvent>,
)

data class TsdbRosterTeam(
    val teamId: String,
    val name: String,
    val badgeUrl: String?,
)

data class TsdbTableRow(
    val rank: Int,
    val teamId: String,
    val name: String,
    val badge: String?,
    val played: Int,
    val won: Int,
    val drawn: Int,
    val lost: Int,
    val gf: Int,
    val ga: Int,
    val gd: Int,
    val points: Int,
    /** Chronological Last 5 form (oldest-first, most recent last), e.g. "WDWWL". */
    val form: String,
    val note: String = "",
)

data class TsdbRoundTable(
    val leagueId: String,
    val tsdbLeagueId: String,
    val season: String,
    val status: TsdbTableStatus,
    val asOfRound: Int,
    val targetRound: Int,
    val includedRounds: Set<Int>,
    val holeRounds: List<Int>,
    val postponedFixtures: List<TsdbRoundEvent>,
    val rows: List<TsdbTableRow>,
    val sourceLabel: String,
    val updatedAtMs: Long,
) {
    fun displayBanner(): String? = when (status) {
        TsdbTableStatus.COMPLETE -> null
        TsdbTableStatus.COMPLETE_WITH_HOLES -> {
            val suffix = if (postponedFixtures.isNotEmpty()) {
                " (${postponedFixtures.size} postponed)"
            } else ""
            "Includes postponed round(s) ${holeRounds.joinToString(", ")}$suffix"
        }
        TsdbTableStatus.PARTIAL -> {
            if (rows.isNotEmpty() && asOfRound > 0) "as of round $asOfRound"
            else "Building table, round $asOfRound of $targetRound"
        }
    }
}

data class TsdbFixturesWindow(
    val leagueId: String,
    val season: String,
    val openRound: Int,
    val isPartialSource: Boolean,
    val upcoming: List<TsdbRoundEvent>,
    val recentResults: List<TsdbRoundEvent>,
    val postponed: List<TsdbRoundEvent>,
) {
    val allEvents: List<TsdbRoundEvent>
        get() = (recentResults + upcoming + postponed)
            .distinctBy { it.idEvent }
            .sortedBy { it.startMs }
}

data class TsdbLeagueSeasonIndex(
    val leagueId: String,
    val tsdbLeagueId: String,
    val season: String,
    val format: TsdbLeagueFormat,
    val openRound: Int,
    val highestKnownRound: Int,
    val seasonEnded: Boolean,
    val lastAnchorAtMs: Long,
    val teamIds: Set<String>,
    val probeStatus: TsdbTableProbeStatus? = null,
    val probeAtMs: Long? = null,
    val readOnly: Boolean = false,
)
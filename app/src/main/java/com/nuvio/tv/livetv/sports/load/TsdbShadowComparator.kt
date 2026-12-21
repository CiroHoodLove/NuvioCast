package com.nuvio.tv.livetv.sports.load

enum class TsdbRoundStoreMode {
    /** Default: old path drives UI; L4 runs alongside and logs diffs. */
    SHADOW,
    /** L4 round-built table & fixtures drive UI (PARTIAL never displayed as complete table). */
    ACTIVE,
    /** Legacy path only. */
    OFF,
}

data class TsdbShadowDiffReport(
    val leagueId: String,
    val diffs: List<String>,
) {
    val matchesExactly: Boolean get() = diffs.isEmpty()
}

/**
 * Compares L4 round-built tables and fixture windows against the legacy SportsTsdbTable outputs.
 */
internal object TsdbShadowComparator {

    fun compareTable(
        leagueId: String,
        legacyStandingsJson: String?,
        roundTable: TsdbRoundTable?,
    ): TsdbShadowDiffReport {
        val diffs = ArrayList<String>()
        if (roundTable == null) {
            if (!legacyStandingsJson.isNullOrBlank()) {
                diffs += "roundTable=null while legacy has rows"
            }
            return TsdbShadowDiffReport(leagueId, diffs)
        }
        if (roundTable.status == TsdbTableStatus.PARTIAL) {
            diffs += "roundTable status=PARTIAL (asOf=${roundTable.asOfRound}/${roundTable.targetRound}); never shown as full table"
            return TsdbShadowDiffReport(leagueId, diffs)
        }
        if (legacyStandingsJson.isNullOrBlank()) {
            diffs += "legacy=null while roundTable has ${roundTable.rows.size} rows"
            return TsdbShadowDiffReport(leagueId, diffs)
        }
        val legacyObj = TsdbJson.parseObject(legacyStandingsJson)
        val legacyArr = TsdbJson.arr(legacyObj?.get("table")).orEmpty().mapNotNull { TsdbJson.obj(it) }
        if (legacyArr.size != roundTable.rows.size) {
            diffs += "rowCount legacy=${legacyArr.size} vs round=${roundTable.rows.size}"
        }
        val limit = minOf(legacyArr.size, roundTable.rows.size)
        for (i in 0 until limit) {
            val l = legacyArr[i]
            val r = roundTable.rows[i]
            val lId = TsdbJson.str(l, "id").orEmpty()
            val lPts = TsdbJson.int(l, "pts") ?: -1
            val lPlayed = TsdbJson.int(l, "p") ?: -1
            val lForm = TsdbJson.str(l, "form").orEmpty()
            if (lId != r.teamId || lPts != r.points || lPlayed != r.played) {
                diffs += "pos=${i + 1} legacy=(id=$lId p=$lPlayed pts=$lPts) vs round=(id=${r.teamId} p=${r.played} pts=${r.points})"
            }
            if (lForm != r.form) {
                diffs += "pos=${i + 1} form legacy=$lForm vs round=${r.form}"
            }
        }
        return TsdbShadowDiffReport(leagueId, diffs)
    }

    fun compareFixtures(
        leagueId: String,
        legacyEventIds: Set<String>,
        legacyPstCount: Int,
        window: TsdbFixturesWindow?,
    ): TsdbShadowDiffReport {
        val diffs = ArrayList<String>()
        if (window == null) {
            diffs += "fixturesWindow=null"
            return TsdbShadowDiffReport(leagueId, diffs)
        }
        val roundIds = window.allEvents.map { "tsdb:${it.idEvent}" }.toSet()
        val missingInLegacy = roundIds - legacyEventIds
        val missingInRound = legacyEventIds - roundIds
        if (missingInLegacy.isNotEmpty()) {
            diffs += "roundWindow has ${missingInLegacy.size} events absent from legacy (e.g. ${missingInLegacy.take(3)})"
        }
        if (missingInRound.isNotEmpty()) {
            diffs += "legacy has ${missingInRound.size} events outside roundWindow (e.g. ${missingInRound.take(3)})"
        }
        val roundPstCount = window.allEvents.count { it.normalizedStatus == TsdbMatchStatus.PST }
        if (legacyPstCount != roundPstCount) {
            diffs += "pstCount legacy=$legacyPstCount vs round=$roundPstCount"
        }
        return TsdbShadowDiffReport(leagueId, diffs)
    }
}
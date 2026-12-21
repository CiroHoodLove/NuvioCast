package com.nuvio.tv.livetv.sports.load

import com.nuvio.tv.livetv.sports.load.MiniJson.stringList
import java.io.InputStream
import java.util.Locale

enum class CompetitionKind {
    CLUB,
    NATIONAL,
    UNKNOWN
}

/**
 * Classifies competition IDs (including `tsdb/<id>` extra leagues) and ESPN slugs.
 * Unlisted competitions return UNKNOWN and contribute zero evidence (design section 7.2).
 */
class CompetitionIndex(
    clubLeagueIds: Set<String> = emptySet(),
    nationalCompetitionIds: Set<String> = emptySet(),
    espnClubSlugs: Set<String> = emptySet(),
    espnNationalSlugs: Set<String> = emptySet()
) {
    private val clubIds: Set<String> = clubLeagueIds.map(::normalizeTsdbLeagueId).toSet()
    private val natIds: Set<String> = nationalCompetitionIds.map(::normalizeTsdbLeagueId).toSet()
    private val clubSlugs: Set<String> = buildSlugSet(espnClubSlugs)
    private val natSlugs: Set<String> = buildSlugSet(espnNationalSlugs)

    fun classifyLeague(rawLeagueId: String?): CompetitionKind {
        val raw = rawLeagueId?.trim()?.lowercase(Locale.ROOT)?.ifEmpty { null }
            ?: return CompetitionKind.UNKNOWN
        // ESPN slugs carry '/' (soccer/alg.1, rugby/180659) or a bare dot (fifa.world);
        // pure numeric TSDB league IDs carry neither and stay on the numeric path below,
        // so a bare "180659" can never collide with rugby/180659.
        if (!raw.startsWith(TSDB_PREFIX) && (raw.contains('/') || raw.contains('.'))) {
            return classifyEspnSlug(raw)
        }
        val norm = normalizeTsdbLeagueId(raw)
        val inClub = norm in clubIds
        val inNat = norm in natIds
        return when {
            inClub && inNat -> CompetitionKind.UNKNOWN
            inNat -> CompetitionKind.NATIONAL
            inClub -> CompetitionKind.CLUB
            else -> CompetitionKind.UNKNOWN
        }
    }

    /**
     * Returns an index additionally classifying runtime `tsdb/<id>` extra leagues
     * (nuvio-data index) that the catalog flags national. Non-national extras stay
     * UNKNOWN and contribute zero evidence (design section 7.2): the catalog's
     * national flag defaults false, so treating every unlisted extra league as CLUB
     * would poison seeded nationals (Algeria/Zambia/Burundi) with DOMESTIC_LEAGUE
     * evidence and force UNKNOWN. Asset classification wins on conflict: an id
     * already classified by the asset is never flipped.
     */
    fun mergedWithExtraLeagues(extra: List<Pair<String, Boolean>>): CompetitionIndex {
        if (extra.isEmpty()) return this
        val nat = natIds.toMutableSet()
        for ((id, national) in extra) {
            if (!national) continue
            val norm = normalizeTsdbLeagueId(id)
            if (norm.isEmpty() || norm in clubIds || norm in nat) continue
            nat.add(norm)
        }
        if (nat.size == natIds.size) return this
        return CompetitionIndex(clubIds, nat, clubSlugs, natSlugs)
    }

    fun classifyEspnSlug(rawSlug: String?): CompetitionKind {
        val norm = rawSlug?.trim()?.lowercase(Locale.ROOT)?.ifEmpty { null }
            ?: return CompetitionKind.UNKNOWN
        val inClub = norm in clubSlugs
        val inNat = norm in natSlugs
        return when {
            inClub && inNat -> CompetitionKind.UNKNOWN
            inNat -> CompetitionKind.NATIONAL
            inClub -> CompetitionKind.CLUB
            else -> CompetitionKind.UNKNOWN
        }
    }

    companion object {
        const val ASSET_PATH = "competitions.json"
        private const val TSDB_PREFIX = "tsdb/"

        fun empty(): CompetitionIndex = CompetitionIndex()

        fun normalizeTsdbLeagueId(raw: String): String {
            val trimmed = raw.trim().lowercase(Locale.ROOT)
            return if (trimmed.startsWith(TSDB_PREFIX)) {
                trimmed.removePrefix(TSDB_PREFIX).trim()
            } else {
                trimmed
            }
        }

        private fun buildSlugSet(rawSlugs: Set<String>): Set<String> {
            val out = HashSet<String>(rawSlugs.size * 2)
            for (s in rawSlugs) {
                val norm = s.trim().lowercase(Locale.ROOT)
                if (norm.isEmpty()) continue
                out.add(norm)
                // Also allow matching bare dot-qualified slugs (e.g. "fifa.world") without
                // stripping numeric IDs like "rugby/180659" into the TSDB ID namespace.
                if (norm.startsWith("soccer/")) {
                    val tail = norm.removePrefix("soccer/")
                    if ('.' in tail) out.add(tail)
                }
            }
            return out
        }

        fun fromStream(input: InputStream): CompetitionIndex {
            val text = input.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return fromJson(text)
        }

        fun fromJson(json: String): CompetitionIndex {
            val obj = MiniJson.parseObject(json)
            return CompetitionIndex(
                clubLeagueIds = obj.stringList("clubLeagueIds").toSet(),
                nationalCompetitionIds = obj.stringList("nationalCompetitionIds").toSet(),
                espnClubSlugs = obj.stringList("espnClubSlugs").toSet(),
                espnNationalSlugs = obj.stringList("espnNationalSlugs").toSet()
            )
        }
    }
}

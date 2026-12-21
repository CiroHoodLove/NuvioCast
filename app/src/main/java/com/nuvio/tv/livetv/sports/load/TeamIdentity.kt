package com.nuvio.tv.livetv.sports.load

import java.text.Normalizer
import java.util.Locale

enum class TeamKind {
    CLUB,
    NATIONAL,
    UNKNOWN
}

enum class Evidence {
    SEED_ID,
    ESPN_NATIONAL,
    NATIONAL_COMPETITION,
    DOMESTIC_LEAGUE,
    NAME_ONLY
}

/**
 * Team-level identity independent of fixture league (design section 7.1).
 * The first 7 fields match the specification verbatim.
 */
data class TeamIdentity(
    val key: String,
    val kind: TeamKind,
    val iso: String?,
    val tsdbId: String?,
    val espnId: String?,
    val evidence: Set<Evidence>,
    val verifiedAt: Long,
    val normalizedName: String? = null,
    val country: String? = null
) {
    val isResolved: Boolean
        get() = kind == TeamKind.CLUB || kind == TeamKind.NATIONAL

    companion object {
        fun canonicalKey(tsdbId: String?, espnId: String?, fallbackName: String? = null): String {
            val cleanTsdb = tsdbId?.trim()?.ifEmpty { null }
            if (cleanTsdb != null) return "tsdb:$cleanTsdb"
            val cleanEspn = espnId?.trim()?.ifEmpty { null }
            if (cleanEspn != null) return "espn:$cleanEspn"
            val norm = NameNormalizer.normalize(fallbackName) ?: "unnamed"
            return "unknown:$norm"
        }
    }
}

/**
 * Raw observation passed into IdentityResolver when ingesting an event, roster, or lookup record.
 */
data class TeamObservation(
    val tsdbId: String? = null,
    val espnId: String? = null,
    val name: String? = null,
    val country: String? = null,
    val iso: String? = null,
    val leagueId: String? = null,
    val espnLeagueSlug: String? = null,
    val inEspnCountryTable: Boolean = false,
    val catalogLeagueFlag: Boolean = false
)

object NameNormalizer {
    private val COMBINING_MARKS = Regex("\\p{M}+")
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    fun normalize(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val folded = raw.trim().lowercase(Locale.ROOT)
            .replace("ø", "o").replace("æ", "ae").replace("œ", "oe")
            .replace("ß", "ss").replace("ł", "l").replace("đ", "d").replace("ı", "i")
        val decomposed = Normalizer.normalize(folded, Normalizer.Form.NFD)
        val ascii = COMBINING_MARKS.replace(decomposed, "")
        val spaced = NON_ALNUM.replace(ascii, " ").trim()
        return spaced.ifEmpty { null }
    }

    fun normalizeIso(raw: String?): String? {
        val trimmed = raw?.trim()?.uppercase(Locale.ROOT) ?: return null
        return trimmed.ifEmpty { null }
    }
}

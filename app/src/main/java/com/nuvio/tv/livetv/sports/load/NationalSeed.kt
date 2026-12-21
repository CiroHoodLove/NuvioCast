package com.nuvio.tv.livetv.sports.load

import com.nuvio.tv.livetv.sports.load.MiniJson.stringList
import com.nuvio.tv.livetv.sports.load.MiniJson.stringOrNull
import java.io.InputStream

/**
 * Schema: [{iso, espnId, espnName, tsdbId, tsdbName, aliases[], badge}]
 * Never hardcode team lists in Kotlin; load strictly from assets/national_seed.json.
 */
data class NationalSeedEntry(
    val iso: String,
    val espnId: String?,
    val espnName: String?,
    val tsdbId: String?,
    val tsdbName: String?,
    val aliases: List<String>,
    val badge: String?
)

class NationalSeed private constructor(
    val entries: List<NationalSeedEntry>,
    private val byTsdbId: Map<String, NationalSeedEntry>,
    private val byEspnId: Map<String, NationalSeedEntry>,
    private val byUniqueIso: Map<String, NationalSeedEntry>,
    private val normalizedAliases: Set<String>
) {

    fun findByTsdbId(tsdbId: String?): NationalSeedEntry? {
        val clean = tsdbId?.trim()?.ifEmpty { null } ?: return null
        return byTsdbId[clean]
    }

    fun findByEspnId(espnId: String?): NationalSeedEntry? {
        val clean = espnId?.trim()?.ifEmpty { null } ?: return null
        return byEspnId[clean]
    }

    /** Returns null if an ISO/FIFA code is missing or ambiguous (e.g. duplicate "GUA" in seed). */
    fun findByIso(iso: String?): NationalSeedEntry? {
        val clean = NameNormalizer.normalizeIso(iso) ?: return null
        return byUniqueIso[clean]
    }

    /**
     * Name matches are ALWAYS weak (Evidence.NAME_ONLY) and never sufficient
     * on their own to classify a team as NATIONAL (design section 7.2).
     */
    fun matchesCountryAlias(name: String?): Boolean {
        val norm = NameNormalizer.normalize(name) ?: return false
        return norm in normalizedAliases
    }

    companion object {
        const val ASSET_PATH = "national_seed.json"
        const val ASSET_PATH_ALT = "national-seed.json"

        fun empty(): NationalSeed = NationalSeed(
            entries = emptyList(),
            byTsdbId = emptyMap(),
            byEspnId = emptyMap(),
            byUniqueIso = emptyMap(),
            normalizedAliases = emptySet()
        )

        fun fromStream(input: InputStream): NationalSeed {
            val text = input.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return fromJson(text)
        }

        @Suppress("UNCHECKED_CAST")
        fun fromJson(json: String): NationalSeed {
            val rawArray = MiniJson.parseArray(json)
            val entries = ArrayList<NationalSeedEntry>(rawArray.size)
            val byTsdbId = HashMap<String, NationalSeedEntry>(rawArray.size)
            val byEspnId = HashMap<String, NationalSeedEntry>(rawArray.size)
            val byIso = HashMap<String, NationalSeedEntry>(rawArray.size)
            val ambiguousIsos = HashSet<String>()
            val aliasesSet = HashSet<String>(rawArray.size * 4)

            for (item in rawArray) {
                val obj = item as? Map<String, Any?> ?: continue
                val iso = NameNormalizer.normalizeIso(obj.stringOrNull("iso")) ?: continue
                val espnId = obj.stringOrNull("espnId")
                val espnName = obj.stringOrNull("espnName")
                val tsdbId = obj.stringOrNull("tsdbId")
                val tsdbName = obj.stringOrNull("tsdbName")
                val aliases = obj.stringList("aliases")
                val badge = obj.stringOrNull("badge")

                val entry = NationalSeedEntry(
                    iso = iso,
                    espnId = espnId,
                    espnName = espnName,
                    tsdbId = tsdbId,
                    tsdbName = tsdbName,
                    aliases = aliases,
                    badge = badge
                )
                entries.add(entry)
                if (tsdbId != null) byTsdbId[tsdbId] = entry
                if (espnId != null) byEspnId[espnId] = entry
                if (iso in byIso) {
                    ambiguousIsos.add(iso)
                } else {
                    byIso[iso] = entry
                }

                NameNormalizer.normalize(espnName)?.let(aliasesSet::add)
                NameNormalizer.normalize(tsdbName)?.let(aliasesSet::add)
                aliases.forEach { alias ->
                    NameNormalizer.normalize(alias)?.let(aliasesSet::add)
                }
            }

            ambiguousIsos.forEach(byIso::remove)

            return NationalSeed(
                entries = entries,
                byTsdbId = byTsdbId,
                byEspnId = byEspnId,
                byUniqueIso = byIso,
                normalizedAliases = aliasesSet
            )
        }
    }
}

package com.nuvio.tv.livetv.sports.load

import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory canonical identity store keyed by `tsdb:<id>` when known, else `espn:<id>`.
 * Maintains a strict alias table that never links across TeamKind or by name alone.
 */
class TeamIdentityStore(
    private val logger: (String) -> Unit = {}
) {
    private val lock = Any()
    private val byKey = ConcurrentHashMap<String, TeamIdentity>()
    private val aliasToCanonical = ConcurrentHashMap<String, String>()
    private val nameKindCountryToCanonical = ConcurrentHashMap<NameKindCountry, String>()

    fun get(key: String): TeamIdentity? {
        val canonical = aliasToCanonical[key] ?: key
        return byKey[canonical]
    }

    fun getByProviderIds(tsdbId: String?, espnId: String?): TeamIdentity? {
        val cleanTsdb = tsdbId?.trim()?.ifEmpty { null }
        if (cleanTsdb != null) {
            get("tsdb:$cleanTsdb")?.let { return it }
        }
        val cleanEspn = espnId?.trim()?.ifEmpty { null }
        if (cleanEspn != null) {
            get("espn:$cleanEspn")?.let { return it }
        }
        return null
    }

    /**
     * Stores an identity record. Refuses to alias across conflicting kinds.
     */
    fun put(identity: TeamIdentity): TeamIdentity {
        synchronized(lock) {
            val existingByTsdb = identity.tsdbId?.let { get("tsdb:$it") }
            val existingByEspn = identity.espnId?.let { get("espn:$it") }

            if (existingByTsdb != null && existingByEspn != null && existingByTsdb.key != existingByEspn.key) {
                if (existingByTsdb.isResolved && existingByEspn.isResolved && existingByTsdb.kind != existingByEspn.kind) {
                    logger(
                        "CONFLICT refusing cross-kind alias between ${existingByTsdb.key} (${existingByTsdb.kind}) " +
                            "and ${existingByEspn.key} (${existingByEspn.kind})"
                    )
                    // Persist conflict as UNKNOWN under identity.key without overwriting the opposite record's alias
                    val conflictIdentity = identity.copy(kind = TeamKind.UNKNOWN)
                    byKey[conflictIdentity.key] = conflictIdentity
                    return conflictIdentity
                }
            }

            // Remove superseded canonical records for the same provider IDs (e.g. an
            // espn:<id> record replaced by tsdb:<id> after seed backfill) so size()/
            // snapshot() never count stale duplicates.
            val supersededKeys = HashSet<String>()
            existingByTsdb?.let { if (it.key != identity.key) supersededKeys.add(it.key) }
            existingByEspn?.let { if (it.key != identity.key) supersededKeys.add(it.key) }
            supersededKeys.forEach(byKey::remove)

            byKey[identity.key] = identity
            identity.tsdbId?.let { aliasToCanonical["tsdb:$it"] = identity.key }
            identity.espnId?.let { aliasToCanonical["espn:$it"] = identity.key }

            // Link by exact normalized name + same kind + same country only (design section 7.1)
            val normName = identity.normalizedName
            val normCountry = NameNormalizer.normalize(identity.country)
            if (identity.isResolved && normName != null && normCountry != null) {
                val nkc = NameKindCountry(normName, identity.kind, normCountry)
                val mapped = nameKindCountryToCanonical[nkc]
                if (mapped == null || mapped in supersededKeys || byKey[mapped] == null) {
                    nameKindCountryToCanonical[nkc] = identity.key
                }
            }
            return identity
        }
    }

    fun findAliasByNameKindCountry(
        normalizedName: String?,
        kind: TeamKind,
        country: String?
    ): TeamIdentity? {
        if (kind == TeamKind.UNKNOWN) return null
        val normName = normalizedName ?: return null
        val normCountry = NameNormalizer.normalize(country) ?: return null
        val canonicalKey = nameKindCountryToCanonical[NameKindCountry(normName, kind, normCountry)]
            ?: return null
        return byKey[canonicalKey]
    }

    fun size(): Int = byKey.size

    fun snapshot(): Map<String, TeamIdentity> = HashMap(byKey)

    private data class NameKindCountry(
        val normalizedName: String,
        val kind: TeamKind,
        val normalizedCountry: String
    )
}

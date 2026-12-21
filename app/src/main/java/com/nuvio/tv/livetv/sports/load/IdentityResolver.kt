package com.nuvio.tv.livetv.sports.load

/**
 * Single owner of team national/club classification (design section 7.2).
 */
class IdentityResolver(
    private val seed: NationalSeed,
    private val competitions: CompetitionIndex,
    private val store: TeamIdentityStore,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val logger: (String) -> Unit = {}
) {

    fun resolve(observation: TeamObservation): TeamIdentity {
        val tsdbId = observation.tsdbId?.trim()?.ifEmpty { null }
        val espnId = observation.espnId?.trim()?.ifEmpty { null }
        val normName = NameNormalizer.normalize(observation.name)
        val country = observation.country?.trim()?.ifEmpty { null }

        val canonicalKey = TeamIdentity.canonicalKey(tsdbId, espnId, observation.name)
        val existing = store.getByProviderIds(tsdbId, espnId) ?: store.get(canonicalKey)

        val evidence = LinkedHashSet<Evidence>()
        existing?.evidence?.let(evidence::addAll)

        // 1. Seed lookup strictly by ID (never by name alone)
        val seedByTsdb = seed.findByTsdbId(tsdbId)
        val seedByEspn = seed.findByEspnId(espnId)
        val seedIdConflict = seedByTsdb != null && seedByEspn != null && seedByTsdb.iso != seedByEspn.iso
        val matchedSeed = when {
            seedIdConflict -> {
                logger("CONFLICT seed id mismatch tsdb=$tsdbId(${seedByTsdb?.iso}) espn=$espnId(${seedByEspn?.iso})")
                null
            }
            seedByTsdb != null -> seedByTsdb
            else -> seedByEspn
        }
        if (matchedSeed != null) {
            evidence.add(Evidence.SEED_ID)
        }

        // 2. ESPN strong signal
        if (observation.inEspnCountryTable ||
            competitions.classifyEspnSlug(observation.espnLeagueSlug) == CompetitionKind.NATIONAL
        ) {
            evidence.add(Evidence.ESPN_NATIONAL)
        }

        // 3. Competition classification (covers `tsdb/<id>` extra leagues & ESPN slugs)
        val compKind = competitions.classifyLeague(observation.leagueId)
        if (compKind == CompetitionKind.NATIONAL || observation.catalogLeagueFlag) {
            evidence.add(Evidence.NATIONAL_COMPETITION)
        }
        if (compKind == CompetitionKind.CLUB ||
            competitions.classifyEspnSlug(observation.espnLeagueSlug) == CompetitionKind.CLUB
        ) {
            evidence.add(Evidence.DOMESTIC_LEAGUE)
        }

        // 4. Weak signal only if no strong evidence exists yet
        val hasStrongNational =
            Evidence.SEED_ID in evidence ||
                Evidence.ESPN_NATIONAL in evidence ||
                Evidence.NATIONAL_COMPETITION in evidence
        val hasStrongClub = Evidence.DOMESTIC_LEAGUE in evidence

        if (!hasStrongNational && !hasStrongClub && seed.matchesCountryAlias(observation.name)) {
            evidence.add(Evidence.NAME_ONLY)
        }

        val kind = when {
            seedIdConflict -> TeamKind.UNKNOWN
            hasStrongNational && hasStrongClub -> {
                logger("CONFLICT team=$canonicalKey has both national and club evidence=$evidence")
                TeamKind.UNKNOWN
            }
            hasStrongNational -> TeamKind.NATIONAL
            hasStrongClub -> TeamKind.CLUB
            else -> TeamKind.UNKNOWN
        }

        val resolvedIso = when (kind) {
            TeamKind.NATIONAL -> {
                matchedSeed?.iso
                    ?: NameNormalizer.normalizeIso(observation.iso)
                    ?: existing?.iso
            }
            else -> null
        }

        // Backfill paired seed IDs only when safely resolved as NATIONAL (never on conflict/CLUB)
        val mergedTsdb = tsdbId ?: existing?.tsdbId ?: (matchedSeed?.tsdbId?.takeIf { kind == TeamKind.NATIONAL })
        val mergedEspn = espnId ?: existing?.espnId ?: (matchedSeed?.espnId?.takeIf { kind == TeamKind.NATIONAL })
        val mergedKey = when {
            mergedTsdb != null -> "tsdb:$mergedTsdb"
            mergedEspn != null -> "espn:$mergedEspn"
            else -> canonicalKey
        }

        val identity = TeamIdentity(
            key = mergedKey,
            kind = kind,
            iso = resolvedIso,
            tsdbId = mergedTsdb,
            espnId = mergedEspn,
            evidence = evidence.toSet(),
            verifiedAt = clockMs(),
            normalizedName = normName ?: existing?.normalizedName,
            country = country ?: existing?.country
        )

        // Only persist canonical records that have a provider ID; never pollute the store with NAME_ONLY unknowns
        if (mergedTsdb != null || mergedEspn != null) {
            return store.put(identity)
        }
        return identity
    }
}

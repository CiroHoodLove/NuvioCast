package com.nuvio.tv.livetv.sports.load

enum class CrestProvider {
    TSDB,
    ESPN
}

data class CrestCandidate(
    val provider: CrestProvider,
    val expectedKind: TeamKind,
    val expectedId: String
)

sealed class CrestFallback {
    data object Monogram : CrestFallback()
    data class Flag(val iso: String) : CrestFallback()
}

data class CrestPlan(
    val kind: TeamKind,
    val candidates: List<CrestCandidate>,
    val fallback: CrestFallback
)

/**
 * Persisted/in-memory record of which crest providers have been attempted and definitively missed.
 */
data class CrestAttemptState(
    val crestAttempted: Boolean = false,
    val tsdbAttempted: Boolean = false,
    val tsdbMissed: Boolean = false,
    val espnAttempted: Boolean = false,
    val espnMissed: Boolean = false
) {
    fun isCandidateDefinitivelyMissed(provider: CrestProvider): Boolean = when (provider) {
        CrestProvider.TSDB -> tsdbAttempted && tsdbMissed
        CrestProvider.ESPN -> espnAttempted && espnMissed
    }

    companion object {
        val NONE = CrestAttemptState()
    }
}

/**
 * Metadata returned by a provider record when validating a crest candidate against the hard wall.
 */
data class ProviderTeamRecord(
    val provider: CrestProvider,
    val providerId: String?,
    val kind: TeamKind,
    val normalizedName: String?,
    val country: String?
)

/**
 * One router for every surface: match cards, league tables, follow picker, search,
 * Home rows, widgets, notifications, and LauncherImageProvider (design section 7.3 & 7.4).
 */
object CrestRouter {

    fun plan(
        identity: TeamIdentity,
        attemptState: CrestAttemptState = CrestAttemptState.NONE
    ): CrestPlan {
        return when (identity.kind) {
            TeamKind.UNKNOWN -> CrestPlan(
                kind = TeamKind.UNKNOWN,
                candidates = emptyList(),
                fallback = CrestFallback.Monogram
            )

            TeamKind.CLUB -> CrestPlan(
                kind = TeamKind.CLUB,
                candidates = buildCandidates(identity, TeamKind.CLUB),
                fallback = CrestFallback.Monogram
            )

            TeamKind.NATIONAL -> {
                val candidates = buildCandidates(identity, TeamKind.NATIONAL)
                val bothMissed = attemptState.crestAttempted &&
                    if (candidates.isNotEmpty()) {
                        candidates.all { attemptState.isCandidateDefinitivelyMissed(it.provider) }
                    } else {
                        attemptState.tsdbMissed && attemptState.espnMissed
                    }
                val fallback = if (bothMissed && !identity.iso.isNullOrBlank()) {
                    CrestFallback.Flag(identity.iso)
                } else {
                    CrestFallback.Monogram
                }
                CrestPlan(
                    kind = TeamKind.NATIONAL,
                    candidates = candidates,
                    fallback = fallback
                )
            }
        }
    }

    /**
     * Hard wall between CLUB and NATIONAL candidates (design section 7.3).
     */
    fun acceptsCandidate(
        identity: TeamIdentity,
        candidate: CrestCandidate,
        record: ProviderTeamRecord
    ): Boolean {
        if (!identity.isResolved || record.kind == TeamKind.UNKNOWN) return false
        if (identity.kind != record.kind) return false
        if (candidate.expectedKind != identity.kind) return false
        if (candidate.provider != record.provider) return false

        val recordId = record.providerId?.trim()?.ifEmpty { null }
        if (recordId != null) {
            val expectedId = when (record.provider) {
                CrestProvider.TSDB -> identity.tsdbId
                CrestProvider.ESPN -> identity.espnId
            }
            return expectedId != null && recordId == expectedId && recordId == candidate.expectedId
        }

        // Provider record lacks ID mapping: require exact normalized name + same country + same kind
        val expectedName = identity.normalizedName ?: return false
        val recordName = NameNormalizer.normalize(record.normalizedName) ?: return false
        val expectedCountry = NameNormalizer.normalize(identity.country) ?: return false
        val recordCountry = NameNormalizer.normalize(record.country) ?: return false
        return expectedName == recordName && expectedCountry == recordCountry
    }

    private fun buildCandidates(identity: TeamIdentity, kind: TeamKind): List<CrestCandidate> {
        val list = ArrayList<CrestCandidate>(2)
        if (!identity.tsdbId.isNullOrBlank()) {
            list.add(CrestCandidate(CrestProvider.TSDB, kind, identity.tsdbId))
        }
        if (!identity.espnId.isNullOrBlank()) {
            list.add(CrestCandidate(CrestProvider.ESPN, kind, identity.espnId))
        }
        return list
    }
}

sealed class TeamCrestResult {
    data class ShowCrest(val url: String, val diskKey: String, val provider: CrestProvider) : TeamCrestResult()
    data class ShowFlag(val iso: String) : TeamCrestResult()
    data class ShowMonogram(val key: String, val needsLoad: Boolean) : TeamCrestResult()
}

/**
 * Single surface entry point combining CrestIndex (O(1) read) and CrestRouter.
 */
object TeamCrest {
    fun resolveForDisplay(
        identity: TeamIdentity,
        index: CrestIndex
    ): TeamCrestResult {
        val ref = index.get(identity.key)
        if (ref != null && ref.status == CrestStatus.RESOLVED && ref.url != null && ref.diskKey != null) {
            if (ref.kind == identity.kind && identity.isResolved) {
                return TeamCrestResult.ShowCrest(ref.url, ref.diskKey, ref.provider ?: CrestProvider.TSDB)
            }
        }
        val attemptState = ref?.toAttemptState() ?: CrestAttemptState.NONE
        val plan = CrestRouter.plan(identity, attemptState)
        return when (val fb = plan.fallback) {
            is CrestFallback.Flag -> TeamCrestResult.ShowFlag(fb.iso)
            CrestFallback.Monogram -> TeamCrestResult.ShowMonogram(
                key = identity.key,
                needsLoad = plan.candidates.isNotEmpty()
            )
        }
    }
}

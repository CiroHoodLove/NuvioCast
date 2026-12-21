package com.nuvio.tv.refresh

/**
 * Design section 5.3:
 * - Missing data means "needs a first fill when eligible", never "run now".
 * - Clock moved backwards (`lastAttemptAt > now`) counts as "just attempted".
 * - 60/40 Sports/TV lanes, Missing before Stale, persisted cursor per lane.
 */
object StalenessPlanner {

    data class PlannedUnit(
        val cls: DataClass,
        val priority: Int, // P1..P4
        val freshness: Freshness,
        val lane: Lane,
    )

    fun freshness(state: RefreshLedger.ClassState, ttlMs: Long, nowMs: Long): Freshness = when {
        state.lastCompleteEpoch <= 0L || state.lastSuccessAt <= 0L -> Freshness.MISSING
        nowMs < state.lastSuccessAt -> Freshness.FRESH // clock skew backwards
        (nowMs - state.lastSuccessAt) > ttlMs -> Freshness.STALE
        else -> Freshness.FRESH
    }

    fun isAttemptAllowed(state: RefreshLedger.ClassState, minGapMs: Long, nowMs: Long): Boolean {
        if (state.lastAttemptAt <= 0L) return true
        // Wrong clock after TV boot: lastAttemptAt in the future counts as "just attempted".
        if (state.lastAttemptAt > nowMs) return false
        return (nowMs - state.lastAttemptAt) >= minGapMs
    }

    fun plan(
        ledger: RefreshLedger,
        budget: TierBudget,
        nowMs: Long,
        maxUnits: Int = 10,
    ): List<PlannedUnit> {
        val state = ledger.readState()
        val sportsLimit = ((maxUnits * budget.sportsLanePct) / 100).coerceAtLeast(1)
        val tvLimit = (maxUnits - sportsLimit).coerceAtLeast(0)

        val sportsCandidates = listOf(
            DataClass.FOLLOWED_TEAMS to 1,
            DataClass.LEAGUE_MARKS to 2,
            DataClass.TEAM_CRESTS to 3,
            DataClass.FIXTURES to 4,
            DataClass.TABLES to 4,
        ).mapNotNull { (cls, prio) ->
            val cs = ledger.readClass(cls)
            if (!isAttemptAllowed(cs, budget.minGapBetweenCycleStartsMs, nowMs)) return@mapNotNull null
            val f = freshness(cs, cls.ttlMs, nowMs)
            if (f == Freshness.FRESH) return@mapNotNull null
            PlannedUnit(cls, prio, f, Lane.SPORTS)
        }.sortedWith(
            compareBy<PlannedUnit> { it.priority }
                .thenBy { if (it.freshness == Freshness.MISSING) 0 else 1 },
        )

        val tvCandidates = listOf(
            DataClass.EPG to 1,
            DataClass.CHANNEL_LOGOS to 2,
        ).mapNotNull { (cls, prio) ->
            val cs = ledger.readClass(cls)
            if (!isAttemptAllowed(cs, budget.minGapBetweenCycleStartsMs, nowMs)) return@mapNotNull null
            val f = freshness(cs, cls.ttlMs, nowMs)
            if (f == Freshness.FRESH) return@mapNotNull null
            PlannedUnit(cls, prio, f, Lane.TV)
        }.sortedWith(
            compareBy<PlannedUnit> { it.priority }
                .thenBy { if (it.freshness == Freshness.MISSING) 0 else 1 },
        )

        val sportsPicked = rotateTake(sportsCandidates, state.sportsCursor, sportsLimit)
        val tvPicked = rotateTake(tvCandidates, state.tvCursor, tvLimit)
        return sportsPicked + tvPicked
    }

    /**
     * Priority order is never rotated away (P1 followed teams always lead). The persisted
     * cursor rotates only inside each priority group, so low-priority work cannot starve
     * across cycles while higher priorities keep their place (design section 5.3).
     */
    private fun rotateTake(list: List<PlannedUnit>, cursor: Int, limit: Int): List<PlannedUnit> {
        if (list.isEmpty() || limit <= 0) return emptyList()
        if (list.size <= limit) return list
        val rotated = list.groupBy { it.priority }
            .toSortedMap()
            .values
            .flatMap { group ->
                if (group.size <= 1) group
                else {
                    val start = cursor % group.size
                    List(group.size) { i -> group[(start + i) % group.size] }
                }
            }
        return rotated.take(limit)
    }
}
package com.nuvio.tv.livetv.sports.load

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Pure-Kotlin format detector, event parser, round state classifier, and TTL evaluator
 * per Design §6.1 and §6.2 + Gate P status set (FT / NS / PST + §6.2 terminal/void).
 */
object TsdbRoundClassifier {

    const val HOUR_MS = 60L * 60_000L
    const val DAY_MS = 24L * HOUR_MS
    const val OPEN_TTL_MS = 6L * HOUR_MS
    const val FUTURE_TTL_MS = 12L * HOUR_MS
    const val HOLE_FAST_TTL_MS = 24L * HOUR_MS
    const val HOLE_SLOW_TTL_MS = 7L * DAY_MS
    const val HOLE_DECAY_MS = 14L * DAY_MS
    const val WEEKLY_AUDIT_MS = 7L * DAY_MS
    const val STALE_UNSCORED_MS = 3L * DAY_MS

    private val TERMINAL_STATUSES = setOf(
        "FT", "AET", "PEN", "MATCH FINISHED", "FINISHED", "AWARDED"
    )
    private val VOID_STATUSES = setOf(
        "CANC", "CANCELLED", "ABD", "ABANDONED"
    )
    private val POSTPONED_STATUSES = setOf(
        "PST", "POSTPONED", "SUSP", "SUSPENDED"
    )
    private val LIVE_STATUSES = setOf(
        "1H", "2H", "HT", "ET", "BT", "P", "LIVE", "IN PLAY", "IN PROGRESS", "HALFTIME"
    )

    enum class EventKind {
        TERMINAL,
        VOID,
        POSTPONED,
        LIVE,
        NOT_STARTED,
    }

    fun detectFormat(events: List<TsdbRoundEvent>, expectedTeamCount: Int? = null): TsdbLeagueFormat {
        if (events.isEmpty()) return TsdbLeagueFormat.NO_ROUNDS
        if (events.any { it.intRound >= 100 || !it.strGroup.isNullOrBlank() }) {
            return TsdbLeagueFormat.CUP
        }
        val rounds = events.map { it.intRound }.filter { it > 0 }
        if (rounds.isEmpty()) return TsdbLeagueFormat.NO_ROUNDS
        if (rounds.all { it in 1..60 }) {
            if (expectedTeamCount != null && expectedTeamCount >= 4) {
                val byRound = events.groupBy { it.intRound }
                val expectedHalf = expectedTeamCount / 2
                // Single-event anchor subsets may have fewer events; full rounds match teamCount / 2.
                val hasFullRoundMismatch = byRound.values.any { list ->
                    list.size > expectedHalf + 2
                }
                if (hasFullRoundMismatch) return TsdbLeagueFormat.CUP
            }
            return TsdbLeagueFormat.ROUND_ROBIN
        }
        return TsdbLeagueFormat.CUP
    }

    fun classifyEvent(event: TsdbRoundEvent): EventKind {
        val st = event.rawStatus.trim().uppercase(Locale.US)
        val hasScores = event.homeScore != null && event.awayScore != null
        return when {
            st in VOID_STATUSES -> EventKind.VOID
            st in POSTPONED_STATUSES -> EventKind.POSTPONED
            st in TERMINAL_STATUSES && hasScores -> EventKind.TERMINAL
            st in LIVE_STATUSES -> EventKind.LIVE
            // Some recorded TSDB events omit strStatus on finished matches that already carry scores.
            st.isEmpty() && hasScores -> EventKind.TERMINAL
            else -> EventKind.NOT_STARTED
        }
    }

    fun classifyRound(
        events: List<TsdbRoundEvent>,
        nowMs: Long,
        isAnchorNextRound: Boolean = false,
    ): TsdbRoundState {
        if (events.isEmpty()) return TsdbRoundState.EMPTY

        var hasPostponed = false
        var hasStaleUnscored = false
        var hasActiveOrPending = false
        var anyStarted = false

        for (ev in events) {
            when (classifyEvent(ev)) {
                EventKind.TERMINAL, EventKind.VOID -> {
                    anyStarted = true
                }
                EventKind.POSTPONED -> {
                    // Status PST/SUSP is always postponed regardless of past or future dateEvent.
                    hasPostponed = true
                }
                EventKind.LIVE -> {
                    hasActiveOrPending = true
                    anyStarted = true
                }
                EventKind.NOT_STARTED -> {
                    val dateEndMs = dateEndUtcMs(ev.dateEvent) ?: ev.startMs
                    if (dateEndMs > 0L && nowMs - dateEndMs > STALE_UNSCORED_MS) {
                        hasStaleUnscored = true
                    } else {
                        hasActiveOrPending = true
                        if (ev.startMs > 0L && ev.startMs <= nowMs) {
                            anyStarted = true
                        }
                    }
                }
            }
        }

        if (!hasActiveOrPending && !hasPostponed && !hasStaleUnscored) {
            return TsdbRoundState.CLOSED
        }
        if (!hasActiveOrPending && (hasPostponed || hasStaleUnscored)) {
            return TsdbRoundState.HOLE
        }
        return if (anyStarted || isAnchorNextRound) TsdbRoundState.OPEN else TsdbRoundState.FUTURE
    }

    fun isRoundStale(round: TsdbStoredRound, isLatestClosed: Boolean, nowMs: Long): Boolean =
        when (round.state) {
            TsdbRoundState.CLOSED -> {
                if (!isLatestClosed) false
                else nowMs - (round.lastAuditedAtMs ?: round.fetchedAtMs) >= WEEKLY_AUDIT_MS
            }
            TsdbRoundState.OPEN -> nowMs - round.fetchedAtMs >= OPEN_TTL_MS
            TsdbRoundState.FUTURE -> nowMs - round.fetchedAtMs >= FUTURE_TTL_MS
            TsdbRoundState.HOLE -> {
                val anchor = round.firstHoleAtMs ?: round.fetchedAtMs
                val ttl = if (nowMs - anchor < HOLE_DECAY_MS) HOLE_FAST_TTL_MS else HOLE_SLOW_TTL_MS
                nowMs - round.fetchedAtMs >= ttl
            }
            TsdbRoundState.EMPTY -> false
        }

    fun parseEventsJson(rawJson: String, expectedTsdbLeagueId: String? = null): List<TsdbRoundEvent> {
        val root = TsdbJson.parseObject(rawJson) ?: return emptyList()
        val arr = TsdbJson.arr(root["events"]) ?: TsdbJson.arr(root["results"]) ?: return emptyList()
        val out = ArrayList<TsdbRoundEvent>(arr.size)
        for (item in arr) {
            val o = TsdbJson.obj(item) ?: continue
            val lid = TsdbJson.str(o, "idLeague").orEmpty()
            if (expectedTsdbLeagueId != null && lid.isNotEmpty() && lid != expectedTsdbLeagueId) continue
            val idEvent = TsdbJson.str(o, "idEvent") ?: continue
            val homeName = TsdbJson.str(o, "strHomeTeam") ?: continue
            val awayName = TsdbJson.str(o, "strAwayTeam") ?: continue
            val dateEvent = TsdbJson.str(o, "dateEvent")?.take(10).orEmpty()
            val strTime = TsdbJson.str(o, "strTime").orEmpty()
            val strTimestamp = TsdbJson.str(o, "strTimestamp").orEmpty()
            val rawStatus = TsdbJson.str(o, "strStatus").orEmpty()
            val stUpper = rawStatus.uppercase(Locale.US)
            val (startMs, hasTime) = parseStartMs(dateEvent, strTime, strTimestamp, stUpper) ?: (0L to false)
            val homeScore = TsdbJson.int(o, "intHomeScore")
            val awayScore = TsdbJson.int(o, "intAwayScore")
            val hasScores = homeScore != null && awayScore != null

            val isVoid = stUpper in VOID_STATUSES
            val isPostponed = stUpper in POSTPONED_STATUSES
            val isTerminal = stUpper in TERMINAL_STATUSES && hasScores
            val isLive = stUpper in LIVE_STATUSES

            val normalizedStatus = when {
                isPostponed -> TsdbMatchStatus.PST
                isTerminal || (stUpper.isEmpty() && hasScores) -> TsdbMatchStatus.FT
                else -> TsdbMatchStatus.NS
            }

            val idHome = TsdbJson.str(o, "idHomeTeam") ?: "tsdb_h_${normSlug(homeName)}"
            val idAway = TsdbJson.str(o, "idAwayTeam") ?: "tsdb_a_${normSlug(awayName)}"

            out.add(
                TsdbRoundEvent(
                    idEvent = idEvent,
                    idLeague = lid.ifEmpty { expectedTsdbLeagueId.orEmpty() },
                    strSeason = TsdbJson.str(o, "strSeason").orEmpty(),
                    intRound = TsdbJson.int(o, "intRound") ?: 0,
                    dateEvent = dateEvent,
                    strTime = strTime,
                    strTimestamp = strTimestamp,
                    startMs = startMs,
                    hasTime = hasTime,
                    rawStatus = rawStatus,
                    normalizedStatus = normalizedStatus,
                    isVoid = isVoid,
                    isLive = isLive,
                    idHomeTeam = idHome,
                    strHomeTeam = homeName,
                    homeBadge = TsdbClient.normalizeBadgeUrl(TsdbJson.str(o, "strHomeTeamBadge")),
                    idAwayTeam = idAway,
                    strAwayTeam = awayName,
                    awayBadge = TsdbClient.normalizeBadgeUrl(TsdbJson.str(o, "strAwayTeamBadge")),
                    homeScore = homeScore,
                    awayScore = awayScore,
                    strVenue = TsdbJson.str(o, "strVenue"),
                    strGroup = TsdbJson.str(o, "strGroup"),
                )
            )
        }
        return out
    }

    fun parseStartMs(
        dateEvent: String,
        strTime: String,
        strTimestamp: String,
        statusUpper: String,
    ): Pair<Long, Boolean>? {
        val ts = strTimestamp.trim()
        val rawTime = strTime.trim()
        val tsTbd = ts.isEmpty() || ts.endsWith("00:00:00") || ts.endsWith("00:00")
        val timeTbd = statusUpper == "TBD" || statusUpper == "TIME TO BE DEFINED" ||
            (rawTime.isEmpty() || rawTime == "00:00:00" || rawTime == "00:00")

        if (ts.isNotEmpty() && !tsTbd) {
            parseIsoUtcMs(ts)?.let { return it to true }
        }
        val d = dateEvent.takeIf { it.length == 10 && it[4] == '-' && it[7] == '-' } ?: return null
        if (timeTbd && tsTbd) {
            return (parseDateUtcMs(d, 12, 0, 0) ?: return null) to false
        }
        val timeSource = if (rawTime.isNotEmpty() && rawTime != "00:00:00" && rawTime != "00:00") rawTime else "12:00:00"
        val clean = timeSource.substringBefore('+').substringBefore('-').substringBefore('Z').trim()
        val parts = clean.split(':')
        val hh = parts.getOrNull(0)?.toIntOrNull() ?: 12
        val mm = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val ss = parts.getOrNull(2)?.take(2)?.toIntOrNull() ?: 0
        val ms = parseDateUtcMs(d, hh, mm, ss) ?: return null
        return ms to !timeTbd
    }

    fun dateEndUtcMs(dateEvent: String): Long? =
        dateEvent.takeIf { it.length == 10 && it[4] == '-' && it[7] == '-' }
            ?.let { parseDateUtcMs(it, 23, 59, 59) }

    private fun parseIsoUtcMs(iso: String): Long? {
        // Adjust for a trailing timezone offset (XXX behaviour, as in SportsTsdbTable.parseStart)
        // instead of stripping it: UTC = local wall time - offset. "Z" means zero offset.
        val normalized = iso.trim().replace(' ', 'T').replace(Regex("\\.\\d+"), "")
        val tIdx = normalized.indexOf('T')
        if (tIdx != 10) return null
        val date = normalized.substring(0, 10)
        val rawTime = normalized.substring(tIdx + 1)
        val offsetMatch = Regex("([+-]\\d{2}:?\\d{2})$").find(rawTime)
        val offsetMs = when {
            rawTime.endsWith("Z") -> 0L
            offsetMatch != null -> {
                val off = offsetMatch.groupValues[1].replace(":", "")
                val sign = if (off.startsWith("-")) -1L else 1L
                val oh = off.substring(1, 3).toLongOrNull() ?: return null
                val om = off.substring(3, 5).toLongOrNull() ?: return null
                sign * (oh * 60L + om) * 60_000L
            }
            else -> 0L
        }
        val timePart = rawTime.removeSuffix("Z")
            .let { if (offsetMatch != null) it.removeSuffix(offsetMatch.groupValues[1]) else it }
        val parts = timePart.split(':')
        val hh = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val mm = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val ss = parts.getOrNull(2)?.take(2)?.toIntOrNull() ?: 0
        val base = parseDateUtcMs(date, hh, mm, ss) ?: return null
        return base - offsetMs
    }

    private fun parseDateUtcMs(date: String, hour: Int, minute: Int, second: Int): Long? {
        val y = date.substring(0, 4).toIntOrNull() ?: return null
        val m = date.substring(5, 7).toIntOrNull() ?: return null
        val d = date.substring(8, 10).toIntOrNull() ?: return null
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.clear()
        cal.set(Calendar.YEAR, y)
        cal.set(Calendar.MONTH, m - 1)
        cal.set(Calendar.DAY_OF_MONTH, d)
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, second)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun normSlug(s: String): String =
        s.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_')
}
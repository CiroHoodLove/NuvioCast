package com.nuvio.tv.livetv.sports.probe

import androidx.compose.ui.graphics.Color
import com.nuvio.tv.livetv.sports.ChannelMatch

/** Shared probe summaries, decoupled from the classic presentation file (Step 0). */

/**
 * One line for the whole channel list's stream check, above the rows: "Checking channels…" while it
 * runs, then "7 of 8 working · checked 2m ago" (green when all work, amber when some don't).
 * Null before anything has been checked.
 */
internal fun checkSummary(results: List<SportsProbeResult?>, now: Long): Pair<String, Color>? {
    val done = results.filterNotNull()
    if (done.isEmpty()) return null
    val busy = done.any { it.status == SportsProbeStatus.QUEUED || it.status == SportsProbeStatus.CHECKING }
    val working = done.count { it.status == SportsProbeStatus.WORKING }
    // Only a channel that was checked and found broken counts against the list. One the check
    // couldn't finish (timed out, protected, waiting) is "not checked", not "not working".
    val broken = done.count { it.status == SportsProbeStatus.UNAVAILABLE }
    if (busy && working + broken == 0) return "Checking channels…" to (if (com.nuvio.tv.livetv.ui.ModernLook.on) com.nuvio.tv.livetv.ui.ModernLook.TextTertiary else Color(0xFF8B90A0))
    val total = results.size
    val notChecked = total - working - broken -
        done.count { it.status == SportsProbeStatus.QUEUED || it.status == SportsProbeStatus.CHECKING }
    val count = when {
        working == total -> if (total == 1) "Working" else "All $total working"
        working + broken == 0 -> null
        broken == 0 -> "$working working"
        else -> "$working of ${working + broken} working"
    }
    val unchecked = if (!busy && notChecked > 0) "$notChecked not checked" else null
    val newest = done.maxOf { it.checkedAtMs }
    val seconds = if (newest > 0) (now - newest).coerceAtLeast(0) / 1_000 else -1
    val age = when {
        busy -> "checking…"
        seconds < 0 -> null
        seconds < 60 -> "checked just now"
        seconds < 3_600 -> "checked ${seconds / 60}m ago"
        else -> "checked ${seconds / 3_600}h ago"
    }
    val color = if (broken == 0) Color(0xFF5FD38D) else Color(0xFFF0C36A)
    val parts = listOfNotNull(count, unchecked, age)
    return if (count == null && unchecked == null) null else parts.joinToString(" · ") to color
}

/**
 * The channel to tag BEST: of the ones not found broken, the biggest picture, then the smoothest.
 * Null when there's only one channel, nothing says its quality, or the top ones are all the same
 * (a BEST that doesn't pick anything out would only add noise).
 */
internal fun bestChannelKey(rows: List<com.nuvio.tv.livetv.sports.ChannelMatch>, checks: Map<String, SportsProbeResult>?): String? {
    if (rows.size < 2) return null
    val ranked = rows.mapNotNull { m ->
        val check = checks?.get(m.channel.key)
        if (check?.status == SportsProbeStatus.UNAVAILABLE) return@mapNotNull null
        val q = sportsRowQuality(m, check) ?: return@mapNotNull null
        q.rank.takeIf { it > 0 }?.let { m.channel.key to it }
    }
    val top = ranked.maxOfOrNull { it.second } ?: return null
    if (ranked.size == rows.size && ranked.all { it.second == top }) return null
    return ranked.first { it.second == top }.first
}

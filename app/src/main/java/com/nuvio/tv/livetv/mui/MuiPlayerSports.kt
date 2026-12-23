package com.nuvio.tv.livetv.mui

import androidx.compose.ui.graphics.Color

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.modern.ModernPrefs
import com.nuvio.tv.livetv.sports.CHIP_MINE
import com.nuvio.tv.livetv.sports.EventSource
import com.nuvio.tv.livetv.sports.GameState
import com.nuvio.tv.livetv.sports.MyTeamsPage
import com.nuvio.tv.livetv.sports.Side
import com.nuvio.tv.livetv.sports.SportsCatalog
import com.nuvio.tv.livetv.sports.SportsEvent
import com.nuvio.tv.livetv.sports.SportsFollows
import com.nuvio.tv.livetv.sports.SportsLaunch
import com.nuvio.tv.livetv.sports.SportsPageQuery
import com.nuvio.tv.livetv.sports.SportsViewModel
import com.nuvio.tv.livetv.sports.isMine
import com.nuvio.tv.livetv.sports.playingEventId
import com.nuvio.tv.livetv.sports.sportsPageFor
import com.nuvio.tv.livetv.ui.LiveTvViewModel

internal const val PLAYER_FOLLOWING_CAP = 10
private const val PLAYER_PRE_GRACE_MS = 3 * 3_600_000L
private const val SAME_MATCH_TIMED_MS = 12 * 3_600_000L
private const val SAME_MATCH_UNTIMED_MS = 24 * 3_600_000L
private const val FOCUS_EXPAND_RATIO = 1.08f
private val PLAYER_FOLLOWING_QUERY = SportsPageQuery(0, CHIP_MINE, null, null)
private val FOLLOWING_CARD_GAP = 16.dp
private val FOLLOWING_CARD_H = 128.dp
private val FOLLOWING_GLOW_ROOM = 26.dp

/** Lightweight bridge so MuiPlayer's key handler sees the expanded row without instantiating SportsViewModel while closed. */
internal class PlayerSportsBridge {
    var events: List<SportsEvent> = emptyList()
    var onPick: ((SportsEvent) -> Unit)? = null
}

private fun matchQualityRank(ev: SportsEvent): Int {
    val stateRank = when (ev.state) {
        GameState.LIVE -> 30
        GameState.POST -> 20
        GameState.PRE -> 10
        GameState.OFF -> 0
    }
    var score = stateRank
    if (ev.hasScore) score += 4
    if (ev.hasTime) score += 2
    if (ev.source != EventSource.GUIDE) score += 2
    if (!ev.status.isNullOrBlank()) score += 1
    score += ev.sides.count { !it.team.logo.isNullOrBlank() }
    return score
}

private fun sameSide(s1: Side, s2: Side): Boolean {
    if (s1.team.id.isNotBlank() && s1.team.id == s2.team.id &&
        SportsCatalog.teamFamily(s1.team.leagueId) == SportsCatalog.teamFamily(s2.team.leagueId)
    ) return true
    val n1 = SportsCatalog.norm(s1.team.name).trim()
    val n2 = SportsCatalog.norm(s2.team.name).trim()
    if (n1.length >= 3 && n1 == n2) return true
    val f1 = SportsCatalog.norm(s1.team.fullName).trim()
    val f2 = SportsCatalog.norm(s2.team.fullName).trim()
    if (f1.length >= 3 && f1 == f2) return true
    val l1 = SportsCatalog.league(s1.team.leagueId) ?: return false
    val l2 = SportsCatalog.league(s2.team.leagueId) ?: return false
    val strong1 = SportsCatalog.teamNames(s1.team, l1).first.toHashSet()
    if (strong1.isEmpty()) return false
    val strong2 = SportsCatalog.teamNames(s2.team, l2).first
    return strong2.any { it in strong1 }
}

private fun sameMatch(a: SportsEvent, b: SportsEvent): Boolean {
    if (a.id == b.id) return true
    val windowMs = if (a.hasTime && b.hasTime) SAME_MATCH_TIMED_MS else SAME_MATCH_UNTIMED_MS
    if (kotlin.math.abs(a.startMs - b.startMs) > windowMs) return false
    val sportA = SportsCatalog.league(a.leagueId)?.sport
    val sportB = SportsCatalog.league(b.leagueId)?.sport
    if (sportA != null && sportB != null && sportA != sportB) return false
    if (a.sides.size == 2 && b.sides.size == 2) {
        val a0 = a.sides[0]
        val a1 = a.sides[1]
        val b0 = b.sides[0]
        val b1 = b.sides[1]
        return (sameSide(a0, b0) && sameSide(a1, b1)) || (sameSide(a0, b1) && sameSide(a1, b0))
    }
    val tA = SportsCatalog.norm(a.title).trim()
    val tB = SportsCatalog.norm(b.title).trim()
    return tA.length >= 4 && tA == tB
}

/**
 * Collapses duplicate records of the same fixture (e.g. when two followed teams play each other
 * and appear across multiple team/league rows or providers with different ids), keeping the
 * richest/most-advanced record in first-seen order.
 */
internal fun dedupeFollowMatches(events: List<SportsEvent>): List<SportsEvent> {
    if (events.size <= 1) return events
    val unique = ArrayList<SportsEvent>(events.size)
    for (ev in events) {
        val idx = unique.indexOfFirst { sameMatch(it, ev) }
        if (idx < 0) {
            unique.add(ev)
        } else if (matchQualityRank(ev) > matchQualityRank(unique[idx])) {
            unique[idx] = ev
        }
    }
    return unique
}

/**
 * Picks the closest live/upcoming matches from My Sports ([MyTeamsPage.heroes] + [MyTeamsPage.rows]):
 * live first, then soonest kickoff, finished/postponed excluded, capped at [cap].
 * Prefers [isMine] matches so smart-pinned leagues don't crowd out followed teams.
 */
internal fun selectFollowingMatches(
    page: MyTeamsPage?,
    follows: SportsFollows,
    now: Long,
    cap: Int = PLAYER_FOLLOWING_CAP,
): List<SportsEvent> {
    if (page == null) return emptyList()
    val all = buildList {
        addAll(page.heroes)
        for (row in page.rows) {
            if (row.key.startsWith("l:") && follows.isMyTeamsOnly(row.key.removePrefix("l:"))) {
                for (ev in row.events) {
                    if (ev.sides.any { follows.followsTeam(ev.leagueId, it.team.id) }) add(ev)
                }
            } else {
                addAll(row.events)
            }
        }
    }.let(::dedupeFollowMatches)
        .filter { ev ->
            ev.state == GameState.LIVE ||
                (ev.state == GameState.PRE && ev.startMs >= now - PLAYER_PRE_GRACE_MS)
        }
    val pool = all.filter { isMine(it, follows) }.ifEmpty { all }
    return pool.sortedWith(
        compareBy<SportsEvent>({ if (it.state == GameState.LIVE) 0 else 1 }, { it.startMs })
    ).take(cap)
}

/** Widens the horizontal card row symmetrically so outer focus glow/rings on edge cards are not clipped. */
private fun Modifier.playerRowGlowRoom(room: Dp): Modifier = layout { measurable, constraints ->
    val r = room.roundToPx()
    val w = if (constraints.hasBoundedWidth) constraints.maxWidth + r * 2 else constraints.maxWidth
    val p = measurable.measure(constraints.copy(minWidth = if (constraints.minWidth > 0) w else 0, maxWidth = w))
    layout(constraints.maxWidth.coerceAtMost(w), p.height) { p.place(-r, 0) }
}

/** Lightweight header + skeleton row with the exact final height of [MuiPlayerSportsExpansion]. */
@Composable
internal fun MuiPlayerSportsPlaceholder() {
    Column(Modifier.fillMaxWidth()) {
        MuiText(
            stringResource(R.string.mui_player_following),
            size = 18,
            strong = true,
            color = Mui.Text,
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cardW = ((maxWidth - FOLLOWING_CARD_GAP * 3) / 4).coerceAtLeast(120.dp)
            FollowingRowSkeleton(cardW = cardW, expandedH = FOLLOWING_CARD_H * FOCUS_EXPAND_RATIO)
        }
    }
}

@Composable
private fun FollowingRowSkeleton(cardW: Dp, expandedH: Dp) {
    Row(
        Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(FOLLOWING_CARD_GAP),
    ) {
        repeat(4) {
            Column(Modifier.width(cardW)) {
                Box(Modifier.fillMaxWidth().height(expandedH), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.fillMaxWidth()
                            .height(FOLLOWING_CARD_H)
                            .clip(RoundedCornerShape(CARD_R))
                            .background(Mui.Card)
                    )
                }
                SkeletonLine(size = 19, strong = true, top = 10.dp, fraction = 0.72f, color = Mui.Raised)
                SkeletonLine(size = 15, strong = false, top = 2.dp, fraction = 0.45f, color = Mui.Card)
            }
        }
    }
}

/** A bar exactly as tall as the text line it stands for, so swapping in the real card never jumps. */
@Composable
private fun SkeletonLine(size: Int, strong: Boolean, top: Dp, fraction: Float, color: Color) {
    Box(Modifier.padding(top = top).fillMaxWidth(fraction)) {
        MuiText(" ", size = size, strong = strong, maxLines = 1)
        Box(Modifier.matchParentSize().padding(vertical = 4.dp).clip(RoundedCornerShape(6.dp)).background(color))
    }
}

/**
 * Play-bar Following expansion. Mounted only while expanded so [SportsViewModel] is never created
 * and [SportsRepository.setViewing] stays at 0 when closed.
 */
@Composable
internal fun MuiPlayerSportsExpansion(
    channel: LiveChannel?,
    liveVm: LiveTvViewModel,
    focusedCardIndex: Int,
    bridge: PlayerSportsBridge,
    onTuned: () -> Unit,
    onOpenGame: () -> Unit,
    sportsVm: SportsViewModel = hiltViewModel(),
) {
    DisposableEffect(sportsVm) {
        sportsVm.repo.setViewing(true)
        onDispose { sportsVm.repo.setViewing(false) }
    }
    LaunchedEffect(sportsVm) {
        sportsVm.setPageQuery(PLAYER_FOLLOWING_QUERY)
    }

    val raw by sportsVm.pageData.collectAsStateWithLifecycle()
    val events by sportsVm.events.collectAsStateWithLifecycle()
    val known by sportsVm.known.collectAsStateWithLifecycle()
    val matches by sportsVm.matches.collectAsStateWithLifecycle()
    val follows by sportsVm.follows.collectAsStateWithLifecycle()
    val settings by sportsVm.settings.collectAsStateWithLifecycle()
    val now by sportsVm.now.collectAsStateWithLifecycle()
    val use24h by sportsVm.use24h.collectAsStateWithLifecycle()
    val loading by sportsVm.loading.collectAsStateWithLifecycle()

    val mineData = sportsPageFor(PLAYER_FOLLOWING_QUERY, raw)
    val candidates = remember(mineData?.rows, follows, now / 60_000L) {
        selectFollowingMatches(mineData?.rows, follows, now)
    }

    // Lock card order for the duration of this expansion; refresh scores/status in place.
    var frozenIds by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(candidates) {
        if (frozenIds == null && candidates.isNotEmpty()) {
            frozenIds = candidates.map { it.id }
        }
    }
    val displayEvents = remember(frozenIds, candidates, mineData?.rows, events, known) {
        val ids = frozenIds ?: return@remember candidates
        val byId = HashMap<String, SportsEvent>(ids.size * 2)
        for (ev in known) byId[ev.id] = ev
        mineData?.rows?.let { p ->
            for (ev in p.heroes) byId[ev.id] = ev
            for (row in p.rows) {
                for (ev in row.events) byId[ev.id] = ev
            }
        }
        // Live events override cached snapshots so scores and minutes update in place.
        for (ev in events) byId[ev.id] = ev
        dedupeFollowMatches(ids.mapNotNull { byId[it] })
    }

    val reminders = remember(follows) { follows.reminders.mapTo(HashSet()) { it.eventId } }
    val watchingId = remember(channel?.key, displayEvents, matches, now / 60_000L) {
        playingEventId(channel?.key, displayEvents, matches, now)
    }
    val pulseAlpha = rememberLivePulseAlpha(displayEvents.any { it.id == watchingId || it.state == GameState.LIVE })
    val liveTvLabel = stringResource(R.string.mui_live_tv)
    // The same fixture can be listed under another provider's id, which is where its channel may be matched.
    val channelByEvent = remember(displayEvents, matches) {
        displayEvents.associate { ev ->
            ev.id to (matches[ev.id]?.firstOrNull()?.channel
                ?: (events + known).firstNotNullOfOrNull { other ->
                    if (other.id != ev.id && sameMatch(other, ev)) matches[other.id]?.firstOrNull()?.channel else null
                })
        }
    }
    val pickEvent: (SportsEvent) -> Unit = { ev ->
        val latest = sportsVm.eventById(ev.id) ?: ev
        val target = if (latest.state == GameState.POST) null
            else sportsVm.repo.bestChannel(latest.id)?.channel ?: channelByEvent[ev.id]
        // Tune in place whenever the game has a channel; the game page only when it has none.
        if (target != null) {
            SportsLaunch.pickGame(latest.id, target.key)
            liveVm.preview(target)
            onTuned()
        } else {
            SportsLaunch.openEvent(latest.id, SportsLaunch.Origin(SportsLaunch.LIVE_FULLSCREEN, liveTvLabel))
            onOpenGame()
        }
    }
    val latestPick by rememberUpdatedState(pickEvent)
    LaunchedEffect(displayEvents) {
        bridge.events = displayEvents
        bridge.onPick = { ev -> latestPick(ev) }
    }
    DisposableEffect(bridge) {
        onDispose {
            bridge.events = emptyList()
            bridge.onPick = null
        }
    }

    val showSkeleton = mineData == null || (loading && displayEvents.isEmpty() && !follows.isEmpty)
    val rowState = rememberLazyListState()
    LaunchedEffect(focusedCardIndex, displayEvents.size) {
        if (focusedCardIndex !in displayEvents.indices) return@LaunchedEffect
        val first = rowState.firstVisibleItemIndex
        val nextFirst = when {
            focusedCardIndex < first -> focusedCardIndex
            focusedCardIndex > first + 3 -> focusedCardIndex - 3
            else -> first
        }
        if (nextFirst != first) {
            if (ModernPrefs.animationsOn) rowState.animateScrollToItem(nextFirst)
            else rowState.scrollToItem(nextFirst)
        }
    }

    Column(Modifier.fillMaxWidth()) {
        MuiText(
            stringResource(R.string.mui_player_following),
            size = 18,
            strong = true,
            color = Mui.Text,
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cardW = ((maxWidth - FOLLOWING_CARD_GAP * 3) / 4).coerceAtLeast(120.dp)
            val expandedH = FOLLOWING_CARD_H * FOCUS_EXPAND_RATIO
            val shiftPx = with(LocalDensity.current) { (cardW * (FOCUS_EXPAND_RATIO - 1f) * 0.55f).toPx() }
            val shiftSpec = remember(ModernPrefs.animationsOn) {
                if (ModernPrefs.animationsOn) tween<Float>(CARD_EXPAND_MS, easing = CardExpandEasing) else snap()
            }
            when {
                showSkeleton -> {
                    FollowingRowSkeleton(cardW = cardW, expandedH = expandedH)
                }
                displayEvents.isEmpty() -> {
                    Box(
                        Modifier.fillMaxWidth().height(FOLLOWING_CARD_H).padding(top = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        MuiText(
                            stringResource(R.string.mui_player_no_followed_matches),
                            size = 17,
                            color = Mui.Dim,
                        )
                    }
                }
                else -> {
                    LazyRow(
                        state = rowState,
                        modifier = Modifier.fillMaxWidth().playerRowGlowRoom(FOLLOWING_GLOW_ROOM),
                        contentPadding = PaddingValues(horizontal = FOLLOWING_GLOW_ROOM, vertical = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(FOLLOWING_CARD_GAP),
                    ) {
                        itemsIndexed(displayEvents, key = { _, ev -> ev.id }) { i, ev ->
                            val isFocused = (i == focusedCardIndex)
                            val targetTx = when {
                                focusedCardIndex !in displayEvents.indices -> 0f
                                i < focusedCardIndex -> -shiftPx
                                i > focusedCardIndex -> shiftPx
                                else -> 0f
                            }
                            val animTx by animateFloatAsState(targetTx, shiftSpec, label = "followCardTx")
                            MuiMatchCard(
                                ev = ev,
                                now = now,
                                use24h = use24h,
                                hideScores = settings.hideScores,
                                channelName = channelByEvent[ev.id]?.name,
                                modifier = Modifier.width(cardW)
                                    .zIndex(if (isFocused) 1f else 0f)
                                    .graphicsLayer { translationX = animTx },
                                reminded = ev.id in reminders,
                                showScore = true,
                                ignorePause = true,
                                allowArt = false,
                                manualFocused = isFocused,
                                watching = (ev.id == watchingId),
                                pulseAlpha = pulseAlpha,
                                cardWidth = cardW,
                                cardHeight = FOLLOWING_CARD_H,
                                slotHeight = expandedH,
                                onClick = { latestPick(ev) },
                            )
                        }
                    }
                }
            }
        }
    }
}

package com.nuvio.tv.livetv.mui

import com.nuvio.tv.core.image.PlaybackDecodeGate
import androidx.compose.ui.graphics.Color

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.CompositingStrategy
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
import com.nuvio.tv.livetv.ui.LiveTvViewModel
import kotlin.math.sign
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

internal const val PLAYER_FOLLOWING_CAP = 10
private const val PLAYER_PRE_GRACE_MS = 3 * 3_600_000L
private const val SAME_MATCH_TIMED_MS = 12 * 3_600_000L
private const val SAME_MATCH_UNTIMED_MS = 24 * 3_600_000L
private const val FOCUS_EXPAND_RATIO = 1.08f
internal val PLAYER_FOLLOWING_QUERY = SportsPageQuery(0, CHIP_MINE, null, null)
private val FOLLOWING_CARD_GAP = 16.dp
private val FOLLOWING_CARD_H = 128.dp
private val FOLLOWING_GLOW_ROOM = 26.dp
private const val CARDS_FADE_MS = 420
private const val CARD_FADE_STEP_MS = 55
private const val CARD_FADE_ONE_MS = 250
private const val EMPTY_CONFIRM_MS = 1_500L
private const val EMPTY_CONFIRM_LOADING_MS = 8_000L

/** Alpha of card [index] at [progress] of the row's fade: each card starts a little after the one before. */
private fun cardFade(progress: Float, index: Int): Float =
    ((progress * CARDS_FADE_MS - index.coerceAtMost(3) * CARD_FADE_STEP_MS) / CARD_FADE_ONE_MS).coerceIn(0f, 1f)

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

internal fun sameMatch(a: SportsEvent, b: SportsEvent): Boolean {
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
    // Two records are one fixture only with the same id or kickoffs inside the window, so each
    // event is compared with those alone, not with the whole list. Same result as comparing all.
    val window = maxOf(SAME_MATCH_TIMED_MS, SAME_MATCH_UNTIMED_MS).coerceAtLeast(1L)
    val byId = HashMap<String, Int>()
    val byTime = HashMap<Long, ArrayList<Int>>()
    fun index(at: Int, ev: SportsEvent) {
        byId[ev.id] = at
        byTime.getOrPut(Math.floorDiv(ev.startMs, window)) { ArrayList() }.add(at)
    }
    for (ev in events) {
        val bucket = Math.floorDiv(ev.startMs, window)
        var idx = byId[ev.id]?.takeIf { sameMatch(unique[it], ev) } ?: Int.MAX_VALUE
        for (b in bucket - 1..bucket + 1) {
            for (i in byTime[b].orEmpty()) if (i < idx && sameMatch(unique[i], ev)) idx = i
        }
        if (idx == Int.MAX_VALUE) {
            unique.add(ev)
            index(unique.lastIndex, ev)
        } else if (matchQualityRank(ev) > matchQualityRank(unique[idx])) {
            unique[idx] = ev
            index(idx, ev)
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

private val SHIMMER_STOPS = arrayOf(
    0f to Color.Transparent,
    0.4f to Color.White.copy(alpha = 0.07f),
    0.5f to Color.White.copy(alpha = 0.13f),
    0.6f to Color.White.copy(alpha = 0.07f),
    1f to Color.Transparent,
)

/**
 * The position of the placeholder sweep, the same look as the app's other placeholders. It has its own
 * clock because the shared one rests while video plays, and here video always does. It follows the frame
 * time, so the sweep doesn't restart when one set of silhouettes takes over from another.
 */
@Composable
private fun rememberBarShimmer(): State<Float>? {
    if (!ModernPrefs.animationsOn) return null
    val offset = remember { mutableFloatStateOf(-1f) }
    LaunchedEffect(Unit) {
        while (true) withFrameMillis { offset.floatValue = (it % 1_600L) / 1_600f * 3f - 1f }
    }
    return offset
}

/** [base] with the sweep over it; read while drawing only, so nothing recomposes. */
private fun Modifier.barShimmer(offset: State<Float>?, base: Color): Modifier = drawWithCache {
    val brush = Brush.linearGradient(*SHIMMER_STOPS, start = Offset.Zero, end = Offset(600f, 0f))
    onDrawBehind {
        drawRect(base)
        if (offset != null) {
            val x = offset.value * 1_000f
            translate(left = x) { drawRect(brush, topLeft = Offset(-x, 0f), size = size) }
        }
    }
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
    val shimmer = rememberBarShimmer()
    Row(
        // Its own layer, so the sweep redraws these silhouettes and not the whole bar.
        Modifier.fillMaxWidth().graphicsLayer().padding(top = 18.dp, bottom = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(FOLLOWING_CARD_GAP),
    ) {
        repeat(4) {
            Column(Modifier.width(cardW)) {
                Box(Modifier.fillMaxWidth().height(expandedH), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.fillMaxWidth()
                            .height(FOLLOWING_CARD_H)
                            .clip(RoundedCornerShape(CARD_R))
                            .barShimmer(shimmer, Mui.Card)
                    )
                }
                SkeletonLine(size = 19, strong = true, top = 10.dp, fraction = 0.72f, color = Mui.Raised, shimmer = shimmer)
                SkeletonLine(size = 15, strong = false, top = 2.dp, fraction = 0.45f, color = Mui.Card, shimmer = shimmer)
            }
        }
    }
}

/** A bar exactly as tall as the text line it stands for, so swapping in the real card never jumps. */
@Composable
private fun SkeletonLine(size: Int, strong: Boolean, top: Dp, fraction: Float, color: Color, shimmer: State<Float>?) {
    Box(Modifier.padding(top = top).fillMaxWidth(fraction)) {
        MuiText(" ", size = size, strong = strong, maxLines = 1)
        Box(Modifier.matchParentSize().padding(vertical = 4.dp).clip(RoundedCornerShape(6.dp)).barShimmer(shimmer, color))
    }
}

/**
 * Play-bar Following expansion. Also built, unseen, while the football button is highlighted, so it opens
 * with its games in it. [panelOpen] is false then, and [SportsRepository.setViewing] stays off.
 */
@Composable
internal fun MuiPlayerSportsExpansion(
    channel: LiveChannel?,
    liveVm: LiveTvViewModel,
    /** Read lazily, so moving between cards recomposes only the two cards that change. */
    focusedCardIndex: () -> Int,
    bridge: PlayerSportsBridge,
    /** Whether the panel is open; read in effects only, so opening recomposes nothing in the row. */
    panelOpen: () -> Boolean,
    onTuned: () -> Unit,
    onOpenGame: () -> Unit,
    sportsVm: SportsViewModel = hiltViewModel(),
) {
    DisposableEffect(sportsVm) {
        sportsVm.repo.playerFollowingWanted.value = true
        onDispose { sportsVm.repo.playerFollowingWanted.value = false }
    }

    val prepared by sportsVm.repo.playerFollowing.collectAsStateWithLifecycle()
    val preparedChannels by sportsVm.repo.playerChannels.collectAsStateWithLifecycle()
    val events by sportsVm.events.collectAsStateWithLifecycle()
    val known by sportsVm.known.collectAsStateWithLifecycle()
    val matches by sportsVm.matches.collectAsStateWithLifecycle()
    val follows by sportsVm.follows.collectAsStateWithLifecycle()
    val settings by sportsVm.settings.collectAsStateWithLifecycle()
    val now by sportsVm.now.collectAsStateWithLifecycle()
    val use24h by sportsVm.use24h.collectAsStateWithLifecycle()
    val loading by sportsVm.loading.collectAsStateWithLifecycle()

    val candidates = remember(prepared, now / 60_000L) {
        prepared.orEmpty().filter {
            it.state == GameState.LIVE || (it.state == GameState.PRE && it.startMs >= now - PLAYER_PRE_GRACE_MS)
        }
    }

    // The order is locked once the cursor is in the cards; until then the newest list shows.
    var frozenIds by remember { mutableStateOf<List<String>?>(null) }
    val displayEvents = remember(frozenIds, candidates, events, known) {
        val ids = frozenIds
        // Only the games on the row are looked up: the two lists can hold thousands.
        val wanted = ids?.toHashSet() ?: candidates.mapTo(HashSet()) { it.id }
        val byId = HashMap<String, SportsEvent>(wanted.size * 2)
        for (ev in known) if (ev.id in wanted) byId[ev.id] = ev
        for (ev in candidates) byId[ev.id] = ev
        // Live events override cached snapshots so scores and minutes update in place.
        for (ev in events) if (ev.id in wanted) byId[ev.id] = ev
        if (ids == null) {
            candidates.map { byId[it.id] ?: it }.filter { it.state == GameState.LIVE || it.state == GameState.PRE }
        } else {
            dedupeFollowMatches(ids.mapNotNull { byId[it] })
        }
    }
    val latestShown by rememberUpdatedState(displayEvents)
    LaunchedEffect(Unit) {
        snapshotFlow { focusedCardIndex() >= 0 }.collectLatest { inCards ->
            if (inCards && frozenIds == null) frozenIds = latestShown.map { it.id }
        }
    }

    val reminders = remember(follows) { follows.reminders.mapTo(HashSet()) { it.eventId } }
    val watchingId = remember(channel?.key, displayEvents, matches, now / 60_000L) {
        playingEventId(channel?.key, displayEvents, matches, now)
    }
    val pulseAlpha = rememberLivePulseAlpha(displayEvents.any { it.id == watchingId || it.state == GameState.LIVE })
    val liveTvLabel = stringResource(R.string.mui_live_tv)
    // The same fixture can be listed under another provider's id, which is where its channel may be matched.
    val channelByEvent = remember(displayEvents, matches, preparedChannels) {
        displayEvents.associate { ev -> ev.id to (matches[ev.id]?.firstOrNull()?.channel ?: preparedChannels[ev.id]) }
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

    // An empty list has to stay empty for a moment before it is believed: saved games and the
    // first refresh arrive in steps, and "No games" must never flash in front of them.
    val noGames = prepared != null && displayEvents.isEmpty()
    var emptyConfirmed by remember { mutableStateOf(false) }
    LaunchedEffect(noGames, loading, follows.isEmpty) {
        snapshotFlow { panelOpen() }.collectLatest { isOpen ->
            if (!noGames || !isOpen) {
                emptyConfirmed = false
            } else if (!emptyConfirmed) {
                if (!follows.isEmpty) delay(if (loading) EMPTY_CONFIRM_LOADING_MS else EMPTY_CONFIRM_MS)
                emptyConfirmed = true
            }
        }
    }
    val showSkeleton = displayEvents.isEmpty() && !emptyConfirmed

    // Every opening shows the silhouettes first and fades the cards in over them, cached or not.
    val appear = remember { Animatable(0f) }
    val hasCards = displayEvents.isNotEmpty()
    LaunchedEffect(hasCards) {
        snapshotFlow { panelOpen() }.collectLatest { isOpen ->
            if (!hasCards) {
                appear.snapTo(0f)
            } else if (!isOpen) {
                // Back to silhouettes once the closing motion has finished.
                delay(300)
                appear.snapTo(0f)
            } else if (!ModernPrefs.animationsOn) {
                appear.snapTo(1f)
            } else if (appear.value < 1f) {
                // The cards are built while still invisible, so building them costs no frame of the fade.
                withFrameNanos { }
                withFrameNanos { }
                appear.animateTo(1f, tween(CARDS_FADE_MS, easing = LinearEasing))
            }
        }
    }
    val fadeDone by remember { derivedStateOf { appear.value >= 1f } }
    val rowState = rememberLazyListState()
    LaunchedEffect(sportsVm) {
        snapshotFlow { panelOpen() }.collectLatest { isOpen ->
            if (isOpen) {
                sportsVm.setPageQuery(PLAYER_FOLLOWING_QUERY)
                // Over a playing video the full Sports refresh stays off: only what the row needs.
                val viewing = !PlaybackDecodeGate.playing
                if (viewing) sportsVm.repo.setViewing(true)
                if (sportsVm.repo.playerFollowing.value == null) sportsVm.repo.prepareFollowing()
                try {
                    if (!viewing) snapshotFlow { latestShown }.collect { sportsVm.repo.findChannelsForShown(it.take(6)) }
                    awaitCancellation()
                } finally {
                    if (viewing) sportsVm.repo.setViewing(false)
                }
            } else {
                // A row kept between openings starts over, once the closing motion is long finished.
                delay(400)
                frozenIds = null
                rowState.scrollToItem(0)
            }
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
            val density = LocalDensity.current
            val shiftPx = with(density) { (cardW * (FOCUS_EXPAND_RATIO - 1f) * 0.55f).toPx() }
            val stridePx = with(density) { (cardW.roundToPx() + FOLLOWING_CARD_GAP.roundToPx()).toFloat() }
            val shiftSpec = remember(ModernPrefs.animationsOn) {
                if (ModernPrefs.animationsOn) tween<Float>(CARD_EXPAND_MS, easing = CardExpandEasing) else snap()
            }
            // The row keeps the focused card among the four on screen, gliding with the card's own curve.
            LaunchedEffect(displayEvents.size, stridePx) {
                snapshotFlow { focusedCardIndex() }.collectLatest { index ->
                    if (index !in displayEvents.indices) return@collectLatest
                    val at = rowState.firstVisibleItemIndex * stridePx + rowState.firstVisibleItemScrollOffset
                    val delta = at.coerceIn(((index - 3) * stridePx).coerceAtLeast(0f), index * stridePx) - at
                    if (delta != 0f) {
                        if (ModernPrefs.animationsOn) rowState.animateScrollBy(delta, tween(CARD_EXPAND_MS, easing = CardExpandEasing))
                        else rowState.scrollBy(delta)
                    }
                }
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
                else -> Box(Modifier.fillMaxWidth()) {
                    // The silhouettes stay underneath and dissolve as the cards come up over them.
                    if (!fadeDone) {
                        Box(
                            Modifier.graphicsLayer {
                                alpha = 1f - (appear.value * 2f).coerceAtMost(1f)
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                            }
                        ) { FollowingRowSkeleton(cardW = cardW, expandedH = expandedH) }
                    }
                    LazyRow(
                        state = rowState,
                        modifier = Modifier.fillMaxWidth().playerRowGlowRoom(FOLLOWING_GLOW_ROOM),
                        contentPadding = PaddingValues(horizontal = FOLLOWING_GLOW_ROOM, vertical = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(FOLLOWING_CARD_GAP),
                    ) {
                        itemsIndexed(displayEvents, key = { _, ev -> ev.id }) { i, ev ->
                            val count = displayEvents.size
                            val isFocused by remember(i) { derivedStateOf { focusedCardIndex() == i } }
                            // -1 left of the focused card, 1 right of it, 0 on it or with no card focused.
                            val side by remember(i, count) {
                                derivedStateOf {
                                    val focused = focusedCardIndex()
                                    if (focused in 0 until count) (i - focused).sign else 0
                                }
                            }
                            val animTx by animateFloatAsState(side * shiftPx, shiftSpec, label = "followCardTx")
                            MuiMatchCard(
                                ev = ev,
                                now = now,
                                use24h = use24h,
                                hideScores = settings.hideScores,
                                channelName = channelByEvent[ev.id]?.name,
                                modifier = Modifier.width(cardW)
                                    .zIndex(if (isFocused) 1f else 0f)
                                    .graphicsLayer {
                                        translationX = animTx
                                        alpha = cardFade(appear.value, i)
                                        compositingStrategy = CompositingStrategy.ModulateAlpha
                                    },
                                reminded = ev.id in reminders,
                                showScore = true,
                                // Cached crests show at once; no new downloads over the video.
                                ignorePause = false,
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

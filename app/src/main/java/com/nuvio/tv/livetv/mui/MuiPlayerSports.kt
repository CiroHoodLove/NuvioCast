package com.nuvio.tv.livetv.mui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.modern.ModernPrefs
import com.nuvio.tv.livetv.sports.CHIP_MINE
import com.nuvio.tv.livetv.sports.GameState
import com.nuvio.tv.livetv.sports.MyTeamsPage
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
private val PLAYER_FOLLOWING_QUERY = SportsPageQuery(0, CHIP_MINE, null, null)
private val FOLLOWING_CARD_GAP = 16.dp
private val FOLLOWING_CARD_H = 128.dp
private val FOLLOWING_GLOW_ROOM = 18.dp

/** Lightweight bridge so MuiPlayer's key handler sees the expanded row without instantiating SportsViewModel while closed. */
internal class PlayerSportsBridge {
    var events: List<SportsEvent> = emptyList()
    var onPick: ((SportsEvent) -> Unit)? = null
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
    }.distinctBy { it.id }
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
        ids.mapNotNull { byId[it] }
    }

    val reminders = remember(follows) { follows.reminders.mapTo(HashSet()) { it.eventId } }
    val watchingId = remember(channel?.key, displayEvents, matches, now / 60_000L) {
        playingEventId(channel?.key, displayEvents, matches, now)
    }
    val needsPulse = ModernPrefs.animationsOn && displayEvents.any { it.id == watchingId || it.state == GameState.LIVE }
    val pulseAlpha: State<Float>? = if (needsPulse) {
        rememberInfiniteTransition(label = "followingPulse").animateFloat(
            initialValue = 1f,
            targetValue = 0.2f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 500, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "followingPulseAlpha",
        )
    } else null
    val liveTvLabel = stringResource(R.string.mui_live_tv)
    val pickEvent: (SportsEvent) -> Unit = { ev ->
        val latest = sportsVm.eventById(ev.id) ?: ev
        val best = if (latest.state == GameState.POST) null else sportsVm.repo.bestChannel(latest.id)
        if (best != null) {
            SportsLaunch.pickGame(latest.id, best.channel.key)
            liveVm.preview(best.channel)
            onTuned()
        } else {
            SportsLaunch.openEvent(
                latest.id,
                SportsLaunch.Origin(SportsLaunch.LIVE_FULLSCREEN, liveTvLabel),
            )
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
            when {
                showSkeleton -> {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(FOLLOWING_CARD_GAP),
                    ) {
                        repeat(4) {
                            Column(Modifier.width(cardW)) {
                                Box(
                                    Modifier.fillMaxWidth()
                                        .height(FOLLOWING_CARD_H)
                                        .clip(RoundedCornerShape(CARD_R))
                                        .background(Mui.Card)
                                )
                                Box(
                                    Modifier.padding(top = 10.dp)
                                        .fillMaxWidth(0.72f)
                                        .height(16.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Mui.Raised)
                                )
                                Box(
                                    Modifier.padding(top = 6.dp)
                                        .fillMaxWidth(0.45f)
                                        .height(12.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Mui.Card)
                                )
                            }
                        }
                    }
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
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp).playerRowGlowRoom(FOLLOWING_GLOW_ROOM),
                        contentPadding = PaddingValues(horizontal = FOLLOWING_GLOW_ROOM, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(FOLLOWING_CARD_GAP),
                    ) {
                        itemsIndexed(displayEvents, key = { _, ev -> ev.id }) { i, ev ->
                            MuiMatchCard(
                                ev = ev,
                                now = now,
                                use24h = use24h,
                                hideScores = settings.hideScores,
                                channelName = matches[ev.id]?.firstOrNull()?.channel?.name,
                                modifier = Modifier.width(cardW),
                                reminded = ev.id in reminders,
                                showScore = true,
                                ignorePause = true,
                                allowArt = false,
                                manualFocused = (i == focusedCardIndex),
                                watching = (ev.id == watchingId),
                                pulseAlpha = pulseAlpha,
                                cardWidth = cardW,
                                cardHeight = FOLLOWING_CARD_H,
                                onClick = { latestPick(ev) },
                            )
                        }
                    }
                }
            }
        }
    }
}

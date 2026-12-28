@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.nuvio.tv.livetv.mui

import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Canvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.launch
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Tv
import coil3.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.ui.LiveTvViewModel
import com.nuvio.tv.livetv.ui.formatClock
import kotlinx.coroutines.delay

private const val HALF_HOUR = 30 * 60_000L
private val PPM = 4.7.dp        // fallback width of one minute until measured
private val NAME_W = 275.dp     // fallback channel column width (matched closely to Live TV categories column)
private val ROW_H = 55.dp       // matches Live TV channel row pitch (52.dp row + 3.dp spacing)

/**
 * The Guide tab: a detail card for the show you are on, a time ruler, and one row per channel with
 * its shows laid out by time. All rows scroll sideways together; only the cells that sit in the
 * 12 hour window are drawn. OK on a show opens what you can do with it.
 */
@Composable
internal fun MuiGuide(
    vm: LiveTvViewModel,
    channels: List<LiveChannel>,
    programs: Map<String, List<EpgProgram>>,
    now: Long,
    use24h: Boolean,
    playingKey: String?,
    groupTitle: String,
    restoreTick: Int = 0,
    showChannelNames: Boolean = true,
    twoLineChannelNames: Boolean = false,
    markPlayingChannel: Boolean = false,
    showProgramTimes: Boolean = false,
    showNowLine: Boolean = true,
    onWatch: (LiveChannel) -> Unit,
    onChannelMenu: (LiveChannel) -> Unit,
    onProgramMenu: (LiveChannel, EpgProgram?) -> Unit = { _, _ -> },
) {
    // The guide fits whatever room it gets: the channel column is roughly a quarter of the width and the
    // timeline shows roughly three hours, on a 32" TV, a 4K screen or a monitor alike, with nothing cut off.
    // All dp/sp values inherit MuiScale (and therefore ModernPrefs.sizeFactor) from MuiLiveTvScreen.
    var wPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val density = LocalDensity.current
    val wDp = with(density) { wPx.toDp() }
    val nameW = if (!showChannelNames) 124.dp else if (wDp > 0.dp) (wDp * 0.24f).coerceIn(185.dp, 300.dp) else NAME_W
    val ppm = if (wDp > 0.dp) ((wDp - nameW) / 195f).coerceIn(3.4.dp, 6.5.dp) else PPM
    val windowStart = remember(now / HALF_HOUR) { (now - 45 * 60_000L) / HALF_HOUR * HALF_HOUR }
    val windowEnd = windowStart + 12 * 60 * 60_000L
    val totalW = ppm * ((windowEnd - windowStart) / 60_000L).toInt()
    val hScroll = rememberScrollState()
    val listState = rememberLazyListState()
    var selected by remember { mutableStateOf<Pair<LiveChannel, EpgProgram?>?>(null) }
    var restoreTarget by remember { mutableStateOf<Pair<LiveChannel, EpgProgram?>?>(null) }
    val startKey = playingKey?.takeIf { k -> channels.any { it.key == k } } ?: channels.firstOrNull()?.key
    val scope = rememberCoroutineScope()
    // One focus requester per cell, so Up and Down can land on a chosen cell (the one at the same time).
    // Past the cap the least recently used go, one at a time: clearing them all would cut the cells
    // on screen off from their requesters.
    val reqs = remember {
        object : LinkedHashMap<String, FocusRequester>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FocusRequester>): Boolean = size > 2_000
        }
    }
    fun cellKey(ch: LiveChannel, p: EpgProgram?) = ch.key + "|" + (p?.startMs ?: -1L)
    fun reqFor(k: String): FocusRequester = reqs.getOrPut(k) { FocusRequester() }
    fun openMenu(ch: LiveChannel, p: EpgProgram?) {
        restoreTarget = ch to p
        onProgramMenu(ch, p)
    }
    val nav = remember { GuideNav(now) }
    // Channel positions pre-indexed, so a held key never scans the whole list per repeat.
    val channelIndex = remember(channels) { channels.withIndex().associate { (i, c) -> c.key to i } }
    // One vertical-move job at a time: a new press cancels the last instead of stacking scrolls.
    var navJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // The row whose focus request failed once composes every cell until the selection moves on.
    var widenedKey by remember { mutableStateOf<String?>(null) }
    ShimmerClockHost()
    val shimmer = rememberShimmerPhase()
    // The detail picture follows the selection only once it rests; text stays instant.
    var settledSel by remember { mutableStateOf<Pair<LiveChannel, EpgProgram?>?>(null) }
    // Watched from inside the effect, and read below only by the detail card: moving the cursor
    // then doesn't recompose the whole guide.
    LaunchedEffect(Unit) {
        snapshotFlow { selected }.collectLatest { sel ->
            if (sel?.first?.key != widenedKey) widenedKey = null
            delay(200)
            settledSel = sel
        }
    }
    val showPictures by com.nuvio.tv.livetv.data.PerformanceModeController.showPictures.collectAsState()

    LaunchedEffect(wPx > 0) {
        if (wPx == 0) return@LaunchedEffect
        hScroll.scrollTo(with(density) { (((now - windowStart) / 60_000f - 50f) * ppm.toPx()).toInt().coerceAtLeast(0) })
        val idx = channels.indexOfFirst { it.key == startKey }.coerceAtLeast(0)
        listState.scrollToItem((idx - 2).coerceAtLeast(0))
        delay(120)
        val ch = channels.getOrNull(idx)
        if (ch != null) {
            val inWin = programs[ch.key].orEmpty().filter { it.stopMs > windowStart && it.startMs < windowEnd }
            val cell = inWin.firstOrNull { it.isLive(now) } ?: inWin.firstOrNull()
            runCatching { reqFor(cellKey(ch, cell)).requestFocus() }
        }
    }
    LaunchedEffect(restoreTick) {
        if (restoreTick > 0) {
            val s = restoreTarget ?: selected ?: return@LaunchedEffect
            val k = cellKey(s.first, s.second)
            var ok = runCatching { reqFor(k).requestFocus() }.getOrDefault(false)
            if (!ok) {
                val idx = channelIndex[s.first.key] ?: -1
                if (idx >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.index == idx }) {
                    listState.scrollToItem((idx - 2).coerceAtLeast(0))
                }
                withFrameNanos { }
                ok = runCatching { reqFor(k).requestFocus() }.getOrDefault(false)
            }
            if (!ok) {
                withFrameNanos { }
                ok = runCatching { reqFor(k).requestFocus() }.getOrDefault(false)
            }
            if (!ok) {
                widenedKey = s.first.key
                withFrameNanos { }
                ok = runCatching { reqFor(k).requestFocus() }.getOrDefault(false)
            }
            if (!ok) {
                delay(40)
                runCatching { reqFor(k).requestFocus() }
            }
            restoreTarget = null
        }
    }
    LaunchedEffect(listState, channels) {
        // Settle-gated: EPG range loads fire when scrolling rests, not on every row step.
        snapshotFlow { listState.firstVisibleItemIndex }
            .collectLatest { i ->
                delay(200)
                val from = i.coerceIn(0, channels.size)
                vm.ensureGuideRange(windowStart, windowEnd, channels.subList(from, minOf(from + 40, channels.size)).map { it.key })
            }
    }

    val dateLabel = remember(now / 3_600_000L, groupTitle) {
        (groupTitle + " · " + muiSimpleDate("EEE d MMM").format(Date(now))).uppercase()
    }
    val ppmPx = with(density) { ppm.toPx() }
    val nameWPx = with(density) { nameW.toPx() }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().onSizeChanged { wPx = it.width }) {
            GuideRuler(dateLabel, nameW, ppm, totalW, hScroll, windowStart, windowEnd, now, use24h)

            // ---- rows. Up and Down land on the show at the same time in the next channel (not on whichever
            // cell happens to be nearest), the list keeps the row you are on in the middle, and Left and Right
            // only scroll when the show would otherwise be off the edge.
            Box(
                Modifier.weight(1f).fillMaxWidth().onPreviewKeyEvent { e ->
                    val up = e.key == Key.DirectionUp
                    val right = e.key == Key.DirectionRight
                    // Left and Right go by the row's programmes, not by what happens to be built on screen,
                    // so the focus can't fall out of the row.
                    if (right || e.key == Key.DirectionLeft) {
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent right
                        if (e.nativeKeyEvent.repeatCount > 0) KeyRepeatState.onRepeat()
                        val sel = selected ?: return@onPreviewKeyEvent false
                        val ch = sel.first
                        val row = programs[ch.key].orEmpty().filter { it.stopMs > windowStart && it.startMs < windowEnd }
                        // If the guide reloaded and the start time moved, go by the nearest one before it.
                        val at = row.indexOfFirst { it.startMs == sel.second?.startMs }.takeIf { it >= 0 }
                            ?: row.indexOfLast { it.startMs <= (sel.second?.startMs ?: now) }
                        val next = at + if (right) 1 else -1
                        // Right never leaves the row. Left past the first programme behaves as before.
                        if (at < 0 || next !in row.indices) return@onPreviewKeyEvent right
                        val key = cellKey(ch, row[next])
                        navJob?.cancel()
                        if (!runCatching { reqFor(key).requestFocus() }.getOrDefault(false)) {
                            navJob = scope.launch {
                                widenedKey = ch.key
                                withFrameNanos { }
                                runCatching { reqFor(key).requestFocus() }
                            }
                        }
                        return@onPreviewKeyEvent true
                    }
                    if (e.type == KeyEventType.KeyUp) KeyRepeatState.onRelease()
                    if (e.type != KeyEventType.KeyDown || (!up && e.key != Key.DirectionDown)) return@onPreviewKeyEvent false
                    if (e.nativeKeyEvent.repeatCount > 0) KeyRepeatState.onRepeat()
                    val sel = selected ?: return@onPreviewKeyEvent false
                    val from = channelIndex[sel.first.key] ?: -1
                    val to = from + if (up) -1 else 1
                    // Past the first or last row the normal focus search takes over (tabs above, detail card below).
                    if (from < 0 || to !in channels.indices) return@onPreviewKeyEvent false
                    val ch = channels[to]
                    val inWin = programs[ch.key].orEmpty().filter { it.stopMs > windowStart && it.startMs < windowEnd }
                    val target = inWin.firstOrNull { nav.anchor >= it.startMs && nav.anchor < it.stopMs }
                        ?: inWin.minByOrNull { kotlin.math.abs(it.startMs - nav.anchor) }
                    nav.vertical = true
                    navJob?.cancel()
                    navJob = scope.launch {
                        if (listState.layoutInfo.visibleItemsInfo.none { it.index == to }) {
                            listState.scrollToItem((to - 2).coerceAtLeast(0))
                            withFrameNanos { }
                            withFrameNanos { }
                        }
                        var ok = runCatching { reqFor(cellKey(ch, target)).requestFocus() }.getOrDefault(false)
                        if (!ok) { withFrameNanos { }; ok = runCatching { reqFor(cellKey(ch, target)).requestFocus() }.getOrDefault(false) }
                        if (!ok) {
                            // The target cell was not composed: widen this row to every cell and retry once.
                            widenedKey = ch.key
                            withFrameNanos { }
                            ok = runCatching { reqFor(cellKey(ch, target)).requestFocus() }.getOrDefault(false)
                        }
                        if (!ok) nav.vertical = false
                    }
                    true
                },
            ) {
                MuiCenterScroll {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(channels, key = { it.key }) { ch ->
                        val list = programs[ch.key].orEmpty()
                        val rowSel by remember(ch.key) { androidx.compose.runtime.derivedStateOf { selected?.first?.key == ch.key } }
                        val isPlaying = markPlayingChannel && ch.key == playingKey
                        Row(Modifier.fillMaxWidth().height(ROW_H)) {
                            Row(
                                Modifier.width(nameW).fillMaxHeight().padding(vertical = 2.dp).padding(end = 12.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    // The channel of the show you are on is marked, so the eye can follow the row.
                                    .background(
                                        when {
                                            rowSel -> Mui.Card
                                            isPlaying -> Mui.accent.copy(alpha = 0.16f)
                                            else -> Color.Transparent
                                        }
                                    )
                                    .then(
                                        if (isPlaying) Modifier.border(1.dp, Mui.accent.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                                        else Modifier
                                    )
                                    .padding(start = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MuiLogo(ch.logo, 42.dp, name = ch.name)
                                Spacer(Modifier.width(13.dp))
                                Column(Modifier.weight(1f)) {
                                    if (showChannelNames) {
                                        MuiText(
                                            ch.name,
                                            size = if (twoLineChannelNames) 14 else 17,
                                            weight = FontWeight.Bold,
                                            color = if (rowSel) Mui.Text else Mui.Text.copy(alpha = 0.86f),
                                            maxLines = if (twoLineChannelNames) 2 else 1,
                                        )
                                    }
                                    MuiText("${ch.number}", size = if (showChannelNames && twoLineChannelNames) 12 else 15, color = Mui.Dim)
                                }
                            }
                            GuideEdgeScroll {
                            Box(Modifier.weight(1f).fillMaxHeight().horizontalScroll(hScroll)) {
                                Box(Modifier.width(totalW).fillMaxHeight()) {
                                    val inWindow = remember(list, windowStart, windowEnd) { list.filter { it.stopMs > windowStart && it.startMs < windowEnd } }
                                    // Only the hours on screen (plus a buffer) compose real cells; the rest
                                    // are shimmer placeholders in the same shapes. The scroll read is quantized
                                    // to 15-minute buckets so rows do not recompose per pixel.
                                    val visBucket by remember(ppmPx) { androidx.compose.runtime.derivedStateOf { (hScroll.value / (ppmPx * 15f)).toInt() } }
                                    val scrollBucket by remember { androidx.compose.runtime.derivedStateOf { hScroll.value / 4 } }
                                    val widen = ch.key == widenedKey
                                    val visStartMs = windowStart + (visBucket * 15f * 60_000f).toLong() - 60 * 60_000L
                                    val visEndMs = visStartMs + (((wPx - nameWPx).coerceAtLeast(0f) / ppmPx) * 60_000f).toLong() + 2 * 60 * 60_000L
                                    if (inWindow.isEmpty()) {
                                        GuideCell(
                                            x = 0.dp, w = totalW, title = stringResource(R.string.mui_no_information), live = false, past = false, progress = 0f,
                                            requester = reqFor(cellKey(ch, null)), scrollPx = { scrollBucket * 4 },
                                            onFocus = { selected = ch to null; nav.focused(now, null, 0L) },
                                            onOk = { onWatch(ch) }, onLong = { onChannelMenu(ch) },
                                        )
                                    } else {
                                        // The cell under the cursor and the ones beside it are always built.
                                        val cursorStart by remember(ch.key) {
                                            androidx.compose.runtime.derivedStateOf { selected?.takeIf { it.first.key == ch.key }?.second?.startMs }
                                        }
                                        val cursorAt = cursorStart?.let { start -> inWindow.indexOfFirst { it.startMs == start } } ?: -1
                                        inWindow.forEachIndexed { index, p ->
                                        androidx.compose.runtime.key(p.startMs, p.stopMs) {
                                            val s = maxOf(p.startMs, windowStart)
                                            val e = minOf(p.stopMs, windowEnd)
                                            val x = ppm * ((s - windowStart) / 60_000L).toInt()
                                            val w = (ppm * ((e - s) / 60_000L).toInt() - 4.dp).coerceAtLeast(28.dp)
                                            val byCursor = cursorAt >= 0 && index >= cursorAt - 1 && index <= cursorAt + 1
                                            if (!widen && !byCursor && (e <= visStartMs || s >= visEndMs)) {
                                                // Just outside the built window: a shimmer placeholder in the cell's
                                                // shape. Further out, nothing composes (the row width holds the scroll).
                                                val near = e > visStartMs - 2 * 60 * 60_000L && s < visEndMs + 2 * 60 * 60_000L
                                                if (near) {
                                                    // These sit off screen at rest. Only one that has scrolled into view runs
                                                    // the shimmer clock, so an idle guide stops redrawing every frame.
                                                    val leftPx = with(density) { x.toPx() }
                                                    val rightPx = with(density) { (x + w).toPx() }
                                                    val viewPx = (wPx - nameWPx).coerceAtLeast(0f)
                                                    val onScreen by remember(leftPx, rightPx, viewPx) {
                                                        androidx.compose.runtime.derivedStateOf { rightPx > hScroll.value && leftPx < hScroll.value + viewPx }
                                                    }
                                                    MuiShimmer(shimmer, Modifier.offset(x = x).width(w).fillMaxHeight().padding(vertical = 2.dp, horizontal = 2.dp), RoundedCornerShape(14.dp), active = onScreen)
                                                }
                                            } else {
                                            val live = p.isLive(now)
                                            val timeLabel = if (showProgramTimes) {
                                                remember(p.startMs, p.stopMs, use24h) {
                                                    "${formatClock(p.startMs, use24h)} – ${formatClock(p.stopMs, use24h)}"
                                                }
                                            } else null
                                            GuideCell(
                                                x = x, w = w, title = p.title, timeLabel = timeLabel, live = live, past = p.stopMs <= now,
                                                progress = if (live) p.progress(now) else 0f,
                                                requester = reqFor(cellKey(ch, p)), scrollPx = { scrollBucket * 4 },
                                                onFocus = {
                                                    selected = ch to p
                                                    nav.focused(now, p, windowStart + (hScroll.value / ppmPx * 60_000f).toLong())
                                                },
                                                onOk = { if (live) onWatch(ch) else openMenu(ch, p) },
                                                onLong = { openMenu(ch, p) },
                                            )
                                            }
                                        }
                                        }
                                    }
                                }
                            }
                            }
                        }
                    }
                }
                }
                // The red line for now: one line over all rows (and their cells), drawn from the scroll position.
                if (showNowLine) {
                    Canvas(Modifier.fillMaxSize()) {
                        val x = nameWPx + (now - windowStart) / 60_000f * ppmPx - hScroll.value
                        if (x >= nameWPx && x <= size.width) {
                            drawRect(Mui.Live, Offset(x - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
                        }
                    }
                }
            }

            // ---- detail card for the show you are on
            Spacer(Modifier.height(14.dp))
            GuideDetailCard(
                vm = vm, selected = { selected }, settled = { settledSel }, now = now, use24h = use24h,
                showPictures = showPictures, shimmer = shimmer, onWatch = onWatch,
                onMenu = { c, show -> openMenu(c, show) },
            )
        }
    }
}

/**
 * The Guide programme menu, rendered at the root overlay in [MuiLiveTvScreen] so its scrim and
 * panel cover the full screen height like the other [MuiMenu] drawers.
 */
@Composable
internal fun MuiGuideProgramMenu(
    vm: LiveTvViewModel,
    channel: LiveChannel,
    program: EpgProgram?,
    now: Long,
    use24h: Boolean,
    onClose: () -> Unit,
    onWatch: (LiveChannel) -> Unit,
    onChannelMenu: (LiveChannel) -> Unit,
) {
    val cantReplayMsg = stringResource(R.string.mui_guide_cant_replay)
    MuiMenu(
        title = program?.title ?: channel.name,
        subtitle = program?.let { "${channel.name} · ${formatClock(it.startMs, use24h)} – ${formatClock(it.stopMs, use24h)}" } ?: channel.name,
        onClose = onClose,
        items = buildList {
            if (program == null || program.isLive(now)) add(MuiItem(stringResource(R.string.mui_watch_now), icon = Icons.Filled.Tv) { onWatch(channel) })
            if (program != null && vm.canWatchFromStart(channel) && program.startMs < now) {
                add(MuiItem(stringResource(R.string.mui_watch_from_the_start), icon = Icons.Filled.Replay) {
                    val ok = if (program.isLive(now)) vm.watchFromStart(channel) else vm.playCatchup(channel, program)
                    if (ok) onWatch(channel) else { LiveTvNotice.show(cantReplayMsg); onClose() }
                })
            }
            if (program != null && program.stopMs > now) add(MuiItem(stringResource(R.string.mui_record), icon = Icons.Filled.FiberManualRecord) { onClose(); LiveTvNotice.show(vm.scheduler.add(channel, program)) })
            if (program != null && program.startMs > now) add(MuiItem(stringResource(R.string.mui_remind_me), icon = Icons.Filled.Notifications) { onClose(); vm.toggleReminder(channel, program) })
            add(MuiItem(stringResource(R.string.mui_channel_options), icon = Icons.Filled.MoreHoriz) { onChannelMenu(channel) })
        },
    )
}

/** The time ruler (the red chip is now). Its own composable, so it is redone only when something it shows changes. */
@Composable
private fun GuideRuler(
    dateLabel: String,
    nameW: androidx.compose.ui.unit.Dp,
    ppm: androidx.compose.ui.unit.Dp,
    totalW: androidx.compose.ui.unit.Dp,
    hScroll: androidx.compose.foundation.ScrollState,
    windowStart: Long,
    windowEnd: Long,
    now: Long,
    use24h: Boolean,
) {
    val nowX = ppm * (((now - windowStart) / 60_000f)).toInt()
    Row(Modifier.fillMaxWidth().height(44.dp)) {
        Box(Modifier.width(nameW).fillMaxHeight(), contentAlignment = Alignment.BottomStart) {
            MuiText(dateLabel, size = 15, color = Mui.Dim, weight = FontWeight.Bold, modifier = Modifier.padding(bottom = 10.dp))
        }
        Box(Modifier.weight(1f).fillMaxHeight().horizontalScroll(hScroll)) {
            Box(Modifier.width(totalW).fillMaxHeight()) {
                var t = windowStart
                while (t < windowEnd) {
                    val x = ppm * ((t - windowStart) / 60_000L).toInt()
                    if (kotlin.math.abs((x - nowX).value) > 40f) {
                        MuiText(
                            formatClock(t, use24h), size = 15, color = Mui.Dim, weight = FontWeight.SemiBold,
                            modifier = Modifier.align(Alignment.BottomStart).offset(x = x - 22.dp).padding(bottom = 10.dp),
                        )
                    }
                    t += HALF_HOUR
                }
                Box(
                    Modifier.align(Alignment.BottomStart).offset(x = nowX - 28.dp).padding(bottom = 8.dp).clip(RoundedCornerShape(8.dp))
                        .background(Mui.Live).padding(horizontal = 10.dp, vertical = 2.dp)
                ) { MuiText(formatClock(now, use24h), size = 15, weight = FontWeight.Bold, color = Color.White) }
            }
        }
    }
}

/** The show you are on. Reads the selection itself, so a cursor move recomposes this card and not the guide. */
@Composable
private fun GuideDetailCard(
    vm: LiveTvViewModel,
    selected: () -> Pair<LiveChannel, EpgProgram?>?,
    settled: () -> Pair<LiveChannel, EpgProgram?>?,
    now: Long,
    use24h: Boolean,
    showPictures: Boolean,
    shimmer: androidx.compose.runtime.State<Float>,
    onWatch: (LiveChannel) -> Unit,
    onMenu: (LiveChannel, EpgProgram?) -> Unit,
) {
    val sel = selected()
    val settledSel = settled()
    Row(
        Modifier.fillMaxWidth().height(112.dp).muiCard().padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sel != null) {
            val p = sel.second
            val settledP = when {
                settledSel?.first?.key == sel.first.key && settledSel?.second?.startMs == p?.startMs -> p
                KeyRepeatState.repeating -> settledSel?.second
                else -> null
            }
            val hasPicture = showPictures && !settledP?.icon.isNullOrBlank()
            val picturePending = showPictures && settledP == null && !p?.icon.isNullOrBlank()
            // The show's picture on a tile of its own; with no picture the channel's own tile stands alone
            // (the logo already is a rounded tile, so it is not put inside a second box).
            Box(
                Modifier.size(width = 149.dp, height = 84.dp)
                    .then(if (hasPicture) Modifier.clip(RoundedCornerShape(10.dp)).background(Mui.Raised) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                if (hasPicture) {
                    val picCtx = androidx.compose.ui.platform.LocalContext.current
                    val picPx = with(LocalDensity.current) { 149.dp.roundToPx() }
                    val picModel = remember(settledP?.icon, picPx) {
                        coil3.request.ImageRequest.Builder(picCtx).data(settledP?.icon).size(width = picPx, height = picPx * 84 / 149).build()
                    }
                    // No subcomposition: the placeholder is drawn over the picture while it loads.
                    var picLoading by remember(picModel) { mutableStateOf(false) }
                    coil3.compose.AsyncImage(
                        model = picModel, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        onState = { picLoading = it is coil3.compose.AsyncImagePainter.State.Loading },
                    )
                    if (picLoading) MuiShimmer(shimmer, Modifier.fillMaxSize(), RoundedCornerShape(10.dp))
                }
                else if (picturePending) MuiShimmer(shimmer, Modifier.fillMaxSize(), RoundedCornerShape(10.dp))
                else MuiLogo(sel.first.logo, 84.dp, name = sel.first.name)
            }
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (p != null && p.isLive(now)) {
                        Box(Modifier.clip(RoundedCornerShape(6.dp)).background(Mui.LiveBg).padding(horizontal = 9.dp, vertical = 2.dp)) {
                            MuiText(stringResource(R.string.mui_guide_now_badge), size = 13, weight = FontWeight.Bold, color = Mui.Live)
                        }
                        Spacer(Modifier.width(10.dp))
                    }
                    MuiText(
                        if (p != null) "${formatClock(p.startMs, use24h)} – ${formatClock(p.stopMs, use24h)} · " + listOfNotNull(p.category, sel.first.name).joinToString(" · ")
                        else sel.first.name,
                        size = 14, color = Mui.Dim,
                    )
                }
                MuiText(p?.title ?: stringResource(R.string.mui_livetv_no_guide_channel), size = 22, weight = FontWeight.Bold, modifier = Modifier.padding(top = 3.dp))
                if (!p?.description.isNullOrBlank()) MuiText(p?.description ?: "", size = 14, color = Mui.Dim, modifier = Modifier.padding(top = 2.dp))
            }
            Spacer(Modifier.width(12.dp))
            MuiPill(stringResource(R.string.mui_watch), selected = true, vector = Icons.Filled.Tv, height = 42.dp, onClick = {
                if (p == null || p.isLive(now)) onWatch(sel.first) else onMenu(sel.first, p)
            })
            if (p != null && p.stopMs > now) {
                Spacer(Modifier.width(10.dp))
                MuiPill(stringResource(R.string.mui_record), selected = false, vector = Icons.Filled.RadioButtonUnchecked, height = 42.dp, off = Color.Transparent, onClick = { LiveTvNotice.show(vm.scheduler.add(sel.first, p)) })
            }
        } else {
            MuiText(stringResource(R.string.mui_move_over_a_show_to_see_it_here), size = 17, color = Mui.Dim, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** What the guide remembers between key presses: the time Up and Down should land on. */
private class GuideNav(var anchor: Long) {
    /** True while a vertical move we started is landing, so it does not reset [anchor]. */
    var vertical = false

    /**
     * A cell took the focus. If it came from Left/Right (or an opening), remember the time at its
     * visible left edge (for the live show: now), so the next Up/Down finds the show at that time.
     */
    fun focused(now: Long, p: EpgProgram?, visibleStartMs: Long) {
        if (vertical) { vertical = false; return }
        anchor = when {
            p == null || p.isLive(now) -> now
            else -> maxOf(p.startMs, visibleStartMs) + 60_000L
        }
    }
}

/** Rows scroll sideways only far enough to show the cell you moved to; no centring on this axis. */
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
@Composable
private fun GuideEdgeScroll(content: @Composable () -> Unit) {
    val spec = remember {
        object : androidx.compose.foundation.gestures.BringIntoViewSpec {
            override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float>
                get() = muiScrollSpec()

            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val end = offset + size
                return when {
                    offset >= 0f && end <= containerSize -> 0f
                    offset < 0f -> offset
                    size > containerSize -> offset
                    else -> end - containerSize
                }
            }
        }
    }
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides spec, content = content,
    )
}

@Composable
private fun GuideCell(
    x: androidx.compose.ui.unit.Dp,
    w: androidx.compose.ui.unit.Dp,
    title: String,
    timeLabel: String? = null,
    live: Boolean,
    past: Boolean,
    progress: Float,
    requester: FocusRequester?,
    scrollPx: () -> Int,
    onFocus: () -> Unit,
    onOk: () -> Unit,
    onLong: () -> Unit,
) {
    MuiFocusBox(
        Modifier.offset(x = x).width(w).fillMaxHeight().padding(vertical = 2.dp, horizontal = 2.dp),
        shape = RoundedCornerShape(14.dp),
        scale = 1f,
        requester = requester,
        onFocusChange = { if (it) onFocus() },
        onClick = onOk,
        onLong = onLong,
    ) { focused ->
        val accent = Mui.accent
        Box(
            Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp))
                // Now: tinted with the accent; the show under the cursor: the lighter highlight and an accent bar.
                .background(if (focused) Mui.Focus else if (live) accent.copy(alpha = 0.14f) else Mui.Card)
                .drawBehind {
                    if (focused) {
                        drawRoundRect(
                            accent, Offset(0f, size.height * 0.2f), Size(4.dp.toPx(), size.height * 0.6f),
                            androidx.compose.ui.geometry.CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                        )
                    }
                    if (live && progress > 0f) {
                        drawRect(accent.copy(alpha = 0.85f), Offset(0f, size.height - 3.dp.toPx()), Size(size.width * progress.coerceIn(0f, 1f), 3.dp.toPx()))
                    }
                }
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            // A show that began before the part you are looking at keeps its title in view: the title
            // slides along with the left edge instead of scrolling away with the cell.
            val shiftModifier = Modifier.layout { measurable, constraints ->
                val cellX = x.roundToPx()
                val room = (constraints.maxWidth - 72.dp.roundToPx()).coerceAtLeast(0)
                val shift = (scrollPx() - cellX).coerceIn(0, room)
                val placeable = measurable.measure(
                    constraints.copy(minWidth = 0, maxWidth = (constraints.maxWidth - shift).coerceAtLeast(0)),
                )
                layout(placeable.width + shift, placeable.height) { placeable.placeRelative(shift, 0) }
            }
            if (timeLabel == null) {
                MuiText(
                    title, size = 17, weight = FontWeight.SemiBold,
                    color = if (past && !focused) Mui.Dim else Mui.Text,
                    modifier = shiftModifier,
                )
            } else {
                Column(modifier = shiftModifier) {
                    MuiText(
                        title, size = 15, weight = FontWeight.SemiBold,
                        color = if (past && !focused) Mui.Dim else Mui.Text,
                        maxLines = 1,
                    )
                    MuiText(
                        timeLabel, size = 12,
                        color = Mui.Dim,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
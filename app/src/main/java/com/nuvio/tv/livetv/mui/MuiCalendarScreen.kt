// MuiCalendarScreen.kt
package com.nuvio.tv.livetv.mui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.tv.LocalOpenSidebar
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.livetv.calendar.AirFilter
import com.nuvio.tv.livetv.calendar.CalendarEntry
import com.nuvio.tv.livetv.calendar.CalendarFollow
import com.nuvio.tv.livetv.calendar.CalendarFollowing
import com.nuvio.tv.livetv.calendar.CalendarGuideHit
import com.nuvio.tv.livetv.calendar.CalendarHidden
import com.nuvio.tv.livetv.calendar.CalendarKind
import com.nuvio.tv.livetv.calendar.CalendarLiveStatus
import com.nuvio.tv.livetv.calendar.CalendarPlan
import com.nuvio.tv.livetv.calendar.CalendarReason
import com.nuvio.tv.livetv.calendar.CalendarTag
import com.nuvio.tv.livetv.calendar.CalendarViewModel
import com.nuvio.tv.livetv.calendar.calendarWhenOf
import com.nuvio.tv.livetv.calendar.rememberCalendarAiring
import com.nuvio.tv.livetv.calendar.rememberCalendarKindEntries
import com.nuvio.tv.livetv.calendar.rememberCalendarPeriods
import com.nuvio.tv.livetv.calendar.rememberCalendarWeekDays
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.sports.SportsLogoImage
import com.nuvio.tv.livetv.sports.bandColor
import com.nuvio.tv.livetv.ui.LiveTextField
import com.nuvio.tv.livetv.ui.formatClock
import com.nuvio.tv.ui.components.CwNewSeasonBadgeColor
import com.nuvio.tv.ui.components.CwPremiereBadgeColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale

private enum class MuiCalTab { UPCOMING, RECENT, AIRING, FOLLOWING, HIDDEN }
private enum class MuiCalKind { ALL, SHOWS, MOVIES, SPORTS, ON_TV }

private val LocalMuiCalAtHome = staticCompositionLocalOf<() -> Unit> { {} }

private class MuiCardFocus(val requester: (String) -> FocusRequester, val onFocused: (String) -> Unit)
private val LocalMuiCardFocus = staticCompositionLocalOf<MuiCardFocus?> { null }

@Composable
private fun Modifier.muiCalHomeMark(): Modifier {
    val mark = LocalMuiCalAtHome.current
    return this.onFocusChanged { if (it.isFocused) mark() }
}

@Composable
private fun Modifier.muiCalCardFocus(key: String): Modifier {
    val cf = LocalMuiCardFocus.current ?: return this
    return this.focusRequester(cf.requester(key)).onFocusChanged { if (it.isFocused) cf.onFocused(key) }
}

private fun Modifier.keepCalendarFocusIn(right: Boolean = false, down: Boolean = false): Modifier =
    this.focusProperties {
        onExit = {
            val d = requestedFocusDirection
            if ((right && d == FocusDirection.Right) || (down && d == FocusDirection.Down)) cancelFocusChange()
        }
    }.focusGroup()

private fun muiDayKey(day: LocalDate) = "day|$day"

private data class MuiMenuAction(
    val title: String,
    val subtitle: String? = null,
    val icon: ImageVector? = null,
    val onClick: () -> Unit,
)

private sealed interface MuiAgendaItem {
    val key: String
    class Header(val day: LocalDate, val label: String) : MuiAgendaItem {
        override val key: String get() = "hdr:$day"
    }
    class Entry(val entry: CalendarEntry) : MuiAgendaItem {
        override val key: String get() = "ent:${entry.key}"
    }
}

/**
 * Modern Interface Calendar screen (Boards 21, 22 & 23). Backed by [CalendarViewModel], preserving
 * every tab, view mode, filter, saved-channel, recording/reminder, and navigation behaviour.
 */
@Composable
fun MuiCalendarScreen(
    onOpenDetail: (id: String, type: String, addonBaseUrl: String?, season: Int?, episode: Int?) -> Unit,
    onFindSources: (CalendarEntry) -> Unit,
    onOpenLive: () -> Unit,
    onOpenGame: (eventId: String) -> Unit = {},
    onPlayRecording: (url: String, title: String, poster: String?, recordingId: String) -> Unit = { _, _, _, _ -> },
    reserveNavPill: Boolean = false,
    viewModel: CalendarViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val airing by viewModel.airing.collectAsStateWithLifecycle()
    val follows by viewModel.follows.collectAsStateWithLifecycle()
    val following by viewModel.following.collectAsStateWithLifecycle()
    val hidden by viewModel.hidden.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val use24h by viewModel.use24h.collectAsStateWithLifecycle()
    val now by viewModel.now.collectAsStateWithLifecycle()
    viewModel.schedules.collectAsStateWithLifecycle().value
    viewModel.channelPicks.collectAsStateWithLifecycle().value
    viewModel.plans.collectAsStateWithLifecycle().value
    viewModel.reminders.collectAsStateWithLifecycle().value
    viewModel.recordings.collectAsStateWithLifecycle().value

    var tab by rememberSaveable { mutableStateOf(MuiCalTab.UPCOMING) }
    var kind by rememberSaveable { mutableStateOf(MuiCalKind.ALL) }
    var airFilter by rememberSaveable { mutableStateOf(AirFilter.ALL) }
    val view = settings.calendarView.takeIf { it == "WEEK" || it == "MONTH" } ?: "LIST"
    val grid = view != "LIST"

    var heroKey by rememberSaveable { mutableStateOf<String?>(null) }
    var lastCard by rememberSaveable { mutableStateOf<String?>(null) }
    val cardRequesters = remember { HashMap<String, FocusRequester>() }
    val focusedCard = remember { arrayOfNulls<String>(1) }
    val cardFocuses = remember {
        MuiCardFocus(
            requester = { k -> cardRequesters.getOrPut(k) { FocusRequester() } },
            onFocused = { k -> lastCard = k; focusedCard[0] = k },
        )
    }
    val restoreKey = remember { lastCard }

    val firstItem = remember { FocusRequester() }
    val tabFocus = remember { FocusRequester() }
    val savedBtnFocus = remember { FocusRequester() }
    val detailWatchFocus = remember { FocusRequester() }
    val detailChannelFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    var options by remember { mutableStateOf<CalendarEntry?>(null) }
    var liveCard by remember { mutableStateOf<CalendarEntry?>(null) }
    var followOptions by remember { mutableStateOf<CalendarFollowing?>(null) }
    var picker by remember { mutableStateOf<Pair<CalendarEntry, Boolean>?>(null) }
    var savedChannelsTarget by remember { mutableStateOf<CalendarEntry?>(null) }
    var savedChannelsOpen by remember { mutableStateOf(false) }
    var savedStartSearching by remember { mutableStateOf(false) }

    var resetKey by remember { mutableIntStateOf(0) }
    var atHome by remember { mutableStateOf(true) }
    var inContent by remember { mutableStateOf(false) }
    var screenFocused by remember { mutableStateOf(false) }
    val openSidebar = LocalOpenSidebar.current
    val sidebarOpen = LocalSidebarExpanded.current
    val sidebarOpenNow by rememberUpdatedState(sidebarOpen)

    val anyDialogOpen = options != null || liveCard != null || followOptions != null || picker != null || savedChannelsOpen

    fun restoreFocusAfterDialog() {
        val target = focusedCard[0]
        scope.launch {
            delay(50)
            if (target != null && runCatching { cardFocuses.requester(target).requestFocus() }.isSuccess) return@launch
            if (runCatching { firstItem.requestFocus() }.isFailure) runCatching { tabFocus.requestFocus() }
        }
    }

    BackHandler(enabled = !sidebarOpen && !anyDialogOpen) {
        if (inContent && !atHome) {
            resetKey++
            atHome = true
        } else {
            openSidebar()
        }
    }

    LaunchedEffect(tab) { if (tab == MuiCalTab.AIRING) viewModel.loadAiring() }

    val today = LocalDate.now()
    val all = state.entries
    val zone = ZoneId.systemDefault()
    val picksSnapshot = viewModel.channelPicks.collectAsStateWithLifecycle().value
    val pickerChannels = remember(all.size, state.updatedAt, picksSnapshot, savedChannelsOpen) {
        viewModel.repo.channelsForPicker()
    }
    val channelMap = remember(pickerChannels) { pickerChannels.associateBy { it.key } }

    val filtered = if (kind == MuiCalKind.ON_TV) {
        all.filter {
            it.guide != null || viewModel.status(it).let { st ->
                st.waitRecord || st.waitRemind || st.series || st.recordedId != null
            }
        }
    } else {
        rememberCalendarKindEntries(
            all,
            when (kind) {
                MuiCalKind.SHOWS -> CalendarKind.EPISODE
                MuiCalKind.MOVIES -> CalendarKind.MOVIE
                MuiCalKind.SPORTS -> CalendarKind.GAME
                else -> null
            },
        )
    }
    val (upcoming, recent) = rememberCalendarPeriods(filtered, today, now, settings.calendarHideWatched, zone)
    val airingShown = rememberCalendarAiring(airing.entries, airFilter, follows, zone)
    val pool = when (tab) {
        MuiCalTab.UPCOMING -> upcoming
        MuiCalTab.RECENT -> recent
        MuiCalTab.AIRING -> airingShown
        else -> emptyList()
    }

    fun followEntry(f: CalendarFollow): CalendarEntry {
        val ids = setOf(f.id, f.imdbId ?: f.id)
        val mine = all.filter { it.contentId in ids || it.key == f.id }
        mine.firstOrNull { calendarWhenOf(it, zone) <= now && calendarWhenOf(it, zone) + (it.runtimeMin ?: 30) * 60_000L > now }?.let { return it }
        mine.firstOrNull { calendarWhenOf(it, zone) > now }?.let { return it }
        if (!f.isAiring) mine.lastOrNull { calendarWhenOf(it, zone) <= now }?.let { return it }
        val note = when {
            f.isAiring -> "On ${f.channelName ?: "TV"} · ${muiDayWord(Instant.ofEpochMilli(f.startMs).atZone(zone).toLocalDate(), today)} ${formatClock(f.startMs, use24h)}"
            f.type == "movie" -> "Waiting to come out"
            else -> "Nothing announced yet"
        }
        return CalendarEntry(
            key = "follow|" + f.id,
            kind = if (f.type == "movie") CalendarKind.MOVIE else CalendarKind.EPISODE,
            contentId = f.imdbId ?: f.id,
            type = if (f.type == "movie") "movie" else "series",
            title = f.name,
            poster = f.poster,
            background = f.background,
            day = today,
            note = note,
        )
    }

    fun isPlainFollow(e: CalendarEntry) = e.key.startsWith("follow|")
    val followRows = if (tab == MuiCalTab.FOLLOWING) following.map { it.follow to followEntry(it.follow) } else emptyList()
    val hero = if (tab == MuiCalTab.FOLLOWING) {
        (followRows.firstOrNull { "follow|" + it.first.id == heroKey } ?: followRows.firstOrNull())?.second
    } else {
        pool.firstOrNull { it.key == heroKey } ?: pool.firstOrNull()
    }

    fun channels(e: CalendarEntry) = viewModel.repo.channelsOf(e)
    fun isFollowed(e: CalendarEntry) = follows.any { it.id == e.contentId || it.imdbId == e.contentId || it.id == e.key }
    fun hasPage(e: CalendarEntry) = !e.contentId.startsWith("tvmaze:")

    fun page(e: CalendarEntry) {
        if (e.kind == CalendarKind.GAME) {
            e.eventId?.let(onOpenGame)
            return
        }
        if (e.kind == CalendarKind.MOVIE && !e.contentId.startsWith("tt")) return
        if (!hasPage(e)) return
        val today2 = e.key.startsWith("today|")
        onOpenDetail(e.contentId, e.type, e.addonBaseUrl, if (today2) null else e.season, if (today2) null else e.episode)
    }

    fun open(e: CalendarEntry) {
        if (e.kind == CalendarKind.GAME) {
            page(e)
            return
        }
        val inGuide = channels(e).any { it.stopMs > now || it.catchup }
        val tvFirst = settings.calendarOkAction != "PAGE"
        if (!hasPage(e) || (inGuide && (tvFirst || (e.kind == CalendarKind.MOVIE && !e.contentId.startsWith("tt"))))) {
            liveCard = e
        } else {
            page(e)
        }
    }

    fun act(e0: CalendarEntry, record: Boolean, forceList: Boolean = false) {
        scope.launch {
            val e = viewModel.fresh(e0)
            if (forceList) {
                picker = e to record
                return@launch
            }
            val opts = channels(e)
            val t = System.currentTimeMillis()
            if (record) opts.firstOrNull { viewModel.repo.isRecording(it) }?.let { viewModel.record(e, it); return@launch }
            val usable = if (!record) opts.filter { t in it.startMs until it.stopMs } else opts.filter { it.stopMs > t }
            val saved = opts.firstOrNull { it.mine }?.channelKey ?: viewModel.repo.savedKey(e)
            val direct = usable.firstOrNull { it.channelKey == saved } ?: if (!record) usable.singleOrNull() else null
            if (direct == null) {
                picker = e to record
                return@launch
            }
            if (record) viewModel.record(e, direct)
            else if (viewModel.watchLive(direct)) onOpenLive()
        }
    }

    fun focusAfterRemoving(neighbour: String?) {
        scope.launch {
            repeat(12) {
                delay(150)
                if (sidebarOpenNow) return@launch
                if (screenFocused) return@repeat
                if (neighbour != null && runCatching { cardFocuses.requester(neighbour).requestFocus() }.isSuccess) return@launch
                if (runCatching { firstItem.requestFocus() }.isFailure) runCatching { tabFocus.requestFocus() }
                return@launch
            }
        }
    }

    fun neighbourOf(e: CalendarEntry): String? {
        val list = (if (grid || tab == MuiCalTab.AIRING) (if (tab == MuiCalTab.AIRING) airingShown else filtered) else pool).distinctBy { it.key }
        val i = list.indexOfFirst { it.key == e.key }
        if (i < 0) return null
        return (list.drop(i + 1) + list.take(i).reversed()).firstOrNull { it.contentId != e.contentId }?.key
    }

    fun playRecording(e: CalendarEntry, id: String) {
        val (url, title) = viewModel.recordingToPlay(id) ?: run {
            LiveTvNotice.show("That recording isn't there any more")
            return
        }
        onPlayRecording(url, title, e.poster, id)
    }

    fun buildLiveMenuActions(e: CalendarEntry, close: () -> Unit): List<MuiMenuAction> {
        val st = viewModel.status(e)
        val hits = channels(e)
        val liveHit = hits.firstOrNull { now in it.startMs until it.stopMs }
        val futureHit = hits.firstOrNull { it.stopMs > now }
        val replayHit = hits.firstOrNull { it.catchup && it.startMs <= now }
        val remindHit = viewModel.repo.bestHit(e)?.takeIf { it.startMs > now }
        val savedName = viewModel.repo.showChannel(e.contentId)?.let { channelMap[it]?.name }
        return buildList {
            if (liveHit != null) {
                add(MuiMenuAction("Watch", "Live on ${liveHit.channelName}", Icons.Default.PlayArrow) {
                    close()
                    act(e, record = false)
                })
            }
            if (replayHit != null) {
                add(MuiMenuAction("Watch from start", "Replay on ${replayHit.channelName}", Icons.Default.Replay) {
                    close()
                    if (viewModel.watchFromStart(e, replayHit)) onOpenLive()
                    else LiveTvNotice.show("This channel can't replay it from the start")
                })
            }
            if (st.recordedId != null) {
                add(MuiMenuAction("Play recording", null, Icons.Default.PlayArrow) {
                    close()
                    playRecording(e, st.recordedId!!)
                })
            }
            if (futureHit != null) {
                add(
                    MuiMenuAction(
                        if (st.recording) "Cancel recording" else "Record",
                        if (st.recording) null else "On ${futureHit.channelName}",
                        Icons.Default.FiberManualRecord,
                    ) {
                        close()
                        act(e, record = true)
                    }
                )
            }
            if (e.kind == CalendarKind.EPISODE) {
                add(
                    MuiMenuAction(
                        if (st.series) "Stop recording new episodes" else "Record every new episode",
                        null,
                        Icons.Default.FiberManualRecord,
                    ) {
                        close()
                        viewModel.toggleSeries(e)
                    }
                )
            }
            if (remindHit != null) {
                add(
                    MuiMenuAction(
                        if (st.reminder) "Cancel reminder" else "Remind me",
                        "Before ${formatClock(remindHit.startMs, use24h)} on ${remindHit.channelName}",
                        if (st.reminder) Icons.Default.NotificationsActive else Icons.Default.NotificationsNone,
                    ) {
                        close()
                        viewModel.toggleReminder(e, remindHit)
                    }
                )
            }
            if (viewModel.repo.canWaitForGuide(e)) {
                add(
                    MuiMenuAction(
                        if (st.waitRecord) "Cancel wait-to-record" else "Record when in guide",
                        null,
                        Icons.Default.FiberManualRecord,
                    ) {
                        close()
                        viewModel.toggleWait(e, CalendarPlan.RECORD)
                    }
                )
                add(
                    MuiMenuAction(
                        if (st.waitRemind) "Cancel wait-to-remind" else "Remind when in guide",
                        null,
                        Icons.Default.NotificationsNone,
                    ) {
                        close()
                        viewModel.toggleWait(e, CalendarPlan.REMIND)
                    }
                )
            }
            if (hits.size > 1) {
                add(MuiMenuAction("Choose channel", "${hits.size} channels showing this", Icons.Default.Tv) {
                    close()
                    act(e, record = liveHit == null, forceList = true)
                })
            }
            add(
                MuiMenuAction(
                    "Set channel for this show",
                    savedName?.let { "Saved: $it" } ?: "Pick from all channels",
                    Icons.Default.Search,
                ) {
                    close()
                    savedChannelsTarget = e
                    savedStartSearching = false
                    savedChannelsOpen = true
                }
            )
        }
    }

    fun openSavedChannels(target: CalendarEntry? = null, startSearch: Boolean = false) {
        savedChannelsTarget = target
        savedStartSearching = startSearch
        savedChannelsOpen = true
    }

    MuiTheme {
    MuiScale(1200f) {
        val isInitialLoading = (state.loading && state.entries.isEmpty()) ||
            (tab == MuiCalTab.AIRING && airing.loading && airing.entries.isEmpty())
        if (isInitialLoading) ShimmerClockHost()
        val shimmerPhase = rememberShimmerPhase()

        Box(
            Modifier
                .fillMaxSize()
                .background(Mui.Bg)
                .onFocusChanged { screenFocused = it.hasFocus }
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .muiTopBarInset(reserveNavPill, 20.dp, 46.dp)
            ) {
                // Top Header Bar (Board 21: Calendar title + tabs left; view/Saved channels/refresh right)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .muiNavPillInset(reserveNavPill, MuiMargin)
                        .padding(horizontal = MuiMargin, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MuiText("Calendar", size = 26, strong = true)
                    Spacer(Modifier.width(8.dp))
                    if (grid) {
                        val mine = tab == MuiCalTab.UPCOMING || tab == MuiCalTab.RECENT
                        MuiPill(
                            "My calendar",
                            mine,
                            requester = if (mine) tabFocus else null,
                            height = 38.dp,
                            focusBg = Mui.Focus, onClick = { tab = MuiCalTab.UPCOMING })
                    } else {
                        MuiPill(
                            "Upcoming",
                            tab == MuiCalTab.UPCOMING,
                            requester = if (tab == MuiCalTab.UPCOMING) tabFocus else null,
                            height = 38.dp,
                            focusBg = Mui.Focus, onClick = { tab = MuiCalTab.UPCOMING; heroKey = null })
                        MuiPill(
                            "Recently aired",
                            tab == MuiCalTab.RECENT,
                            requester = if (tab == MuiCalTab.RECENT) tabFocus else null,
                            height = 38.dp,
                            focusBg = Mui.Focus, onClick = { tab = MuiCalTab.RECENT; heroKey = null })
                    }
                    MuiPill(
                        "Airing today",
                        tab == MuiCalTab.AIRING,
                        requester = if (tab == MuiCalTab.AIRING) tabFocus else null,
                        height = 38.dp,
                        focusBg = Mui.Focus, onClick = { tab = MuiCalTab.AIRING; heroKey = null })
                    MuiPill(
                        "Following",
                        tab == MuiCalTab.FOLLOWING,
                        requester = if (tab == MuiCalTab.FOLLOWING) tabFocus else null,
                        height = 38.dp,
                        focusBg = Mui.Focus, onClick = { tab = MuiCalTab.FOLLOWING })
                    if (hidden.isNotEmpty() || tab == MuiCalTab.HIDDEN) {
                        MuiPill(
                            "Hidden",
                            tab == MuiCalTab.HIDDEN,
                            requester = if (tab == MuiCalTab.HIDDEN) tabFocus else null,
                            height = 38.dp,
                            focusBg = Mui.Focus, onClick = { tab = MuiCalTab.HIDDEN })
                    }
                    Spacer(Modifier.weight(1f))
                    if (tab == MuiCalTab.UPCOMING || tab == MuiCalTab.RECENT) {
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Mui.Card)
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            listOf("LIST" to "Agenda", "WEEK" to "Week", "MONTH" to "Month").forEach { (id, label) ->
                                MuiPill(
                                    label,
                                    view == id,
                                    height = 34.dp,
                                    off = Color.Transparent,
                                    focusBg = Mui.Focus, onClick = {
                                    viewModel.setView(id)
                                    heroKey = null
                                    if (id != "LIST") tab = MuiCalTab.UPCOMING
                                })
                            }
                        }
                    }
                    MuiPill(
                        text = "Saved channels",
                        selected = false,
                        requester = savedBtnFocus,
                        vector = Icons.Default.Search,
                        height = 38.dp,
                        focusBg = Mui.Focus,
                        onClick = { openSavedChannels(target = hero, startSearch = false) },
                    )
                    MuiRoundButton(
                        vector = Icons.Default.Refresh,
                        size = 38.dp,
                        onClick = {
                            if (tab == MuiCalTab.AIRING) viewModel.loadAiring(force = true)
                            else viewModel.refresh()
                        },
                    )
                }

                // Filter Strip
                if (tab == MuiCalTab.UPCOMING || tab == MuiCalTab.RECENT || tab == MuiCalTab.AIRING) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MuiMargin, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        when (tab) {
                            MuiCalTab.UPCOMING, MuiCalTab.RECENT -> {
                                MuiFilterChip("All", kind == MuiCalKind.ALL) { kind = MuiCalKind.ALL; heroKey = null }
                                MuiFilterChip("Shows", kind == MuiCalKind.SHOWS) { kind = MuiCalKind.SHOWS; heroKey = null }
                                MuiFilterChip("Movies", kind == MuiCalKind.MOVIES) { kind = MuiCalKind.MOVIES; heroKey = null }
                                if (kind == MuiCalKind.SPORTS || all.any { it.kind == CalendarKind.GAME }) {
                                    MuiFilterChip("Sports", kind == MuiCalKind.SPORTS) { kind = MuiCalKind.SPORTS; heroKey = null }
                                }
                                MuiFilterChip("On my TV", kind == MuiCalKind.ON_TV) { kind = MuiCalKind.ON_TV; heroKey = null }
                                if (tab == MuiCalTab.RECENT && !grid) {
                                    MuiFilterChip("Unwatched only", settings.calendarHideWatched) {
                                        viewModel.setHideWatched(!settings.calendarHideWatched)
                                        heroKey = null
                                    }
                                }
                            }
                            MuiCalTab.AIRING -> {
                                MuiFilterChip("All", airFilter == AirFilter.ALL) { airFilter = AirFilter.ALL; heroKey = null }
                                MuiFilterChip("Prime time", airFilter == AirFilter.PRIME) { airFilter = AirFilter.PRIME; heroKey = null }
                                MuiFilterChip("Streaming", airFilter == AirFilter.STREAMING) { airFilter = AirFilter.STREAMING; heroKey = null }
                                MuiFilterChip("Following", airFilter == AirFilter.FOLLOWING) { airFilter = AirFilter.FOLLOWING; heroKey = null }
                                MuiFilterChip("News & talk shows", !settings.calendarSkipNewsTalk) {
                                    viewModel.setSkipNewsTalk(!settings.calendarSkipNewsTalk)
                                }
                            }
                            else -> Unit
                        }
                    }
                } else {
                    Spacer(Modifier.height(6.dp))
                }

                // Content area
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .onFocusChanged { inContent = it.hasFocus }
                        .onPreviewKeyEvent { k ->
                            if (k.type == KeyEventType.KeyDown) {
                                when (k.key) {
                                    Key.DirectionDown, Key.DirectionUp, Key.DirectionLeft, Key.DirectionRight -> atHome = false
                                }
                            }
                            false
                        }
                ) {
                    CompositionLocalProvider(LocalMuiCalAtHome provides { atHome = true }, LocalMuiCardFocus provides cardFocuses) {
                        val onFocus: (CalendarEntry) -> Unit = { heroKey = it.key }
                        val status: (CalendarEntry) -> CalendarLiveStatus = { viewModel.status(it) }
                        when (tab) {
                            MuiCalTab.UPCOMING, MuiCalTab.RECENT -> when {
                                state.loading && state.entries.isEmpty() -> {
                                    // Board 23 (41/78): Calendar — loading
                                    MuiCalendarLoadingCard(shimmerPhase)
                                }
                                state.problem != null && state.entries.isEmpty() -> {
                                    // Board 23 (44/78): Calendar — could not load
                                    MuiCalendarCenteredCard(
                                        title = "Could not load the calendar",
                                        subtitle = "Check your connection and try again.",
                                        cta = "Retry",
                                        ctaFocus = firstItem,
                                        onCta = { viewModel.refresh() },
                                    )
                                }
                                view == "MONTH" -> MuiMonthView(
                                    entries = filtered,
                                    use24h = use24h,
                                    now = now,
                                    firstFocus = firstItem,
                                    reset = resetKey,
                                    restore = restoreKey,
                                    status = status,
                                    onOpen = ::open,
                                    onOptions = { options = it },
                                )
                                view == "WEEK" -> MuiWeekView(
                                    entries = filtered,
                                    use24h = use24h,
                                    now = now,
                                    firstFocus = firstItem,
                                    reset = resetKey,
                                    restore = restoreKey,
                                    status = status,
                                    onOpen = ::open,
                                    onOptions = { options = it },
                                )
                                pool.isEmpty() && state.showCount == 0 && following.isEmpty() -> {
                                    // Board 23 (43/78): Calendar — nothing saved
                                    MuiCalendarCenteredCard(
                                        title = "Nothing saved",
                                        subtitle = "Save channels to build your calendar.",
                                        cta = "Search channels",
                                        ctaFocus = firstItem,
                                        onCta = { openSavedChannels(target = null, startSearch = true) },
                                    )
                                }
                                pool.isEmpty() -> {
                                    // Board 23 (42/78): Calendar — nothing airing
                                    MuiCalendarCenteredCard(
                                        title = "Nothing airing",
                                        subtitle = if (kind == MuiCalKind.ON_TV) {
                                            "Nothing on your channels for this day."
                                        } else if (tab == MuiCalTab.RECENT && settings.calendarHideWatched) {
                                            "You're all caught up."
                                        } else {
                                            "Nothing on your channels for this day."
                                        },
                                        cta = "Saved channels",
                                        ctaFocus = firstItem,
                                        onCta = { openSavedChannels(target = null, startSearch = false) },
                                    )
                                }
                                else -> MuiAgendaSplitView(
                                    entries = pool,
                                    hero = hero ?: pool.first(),
                                    heroStatus = (hero ?: pool.first()).let(status),
                                    channelMap = channelMap,
                                    savedChannelKey = { e -> viewModel.repo.showChannel(e.contentId) },
                                    newestFirst = tab == MuiCalTab.RECENT,
                                    use24h = use24h,
                                    now = now,
                                    firstFocus = firstItem,
                                    detailWatchFocus = detailWatchFocus,
                                    detailChannelFocus = detailChannelFocus,
                                    reset = resetKey,
                                    restore = restoreKey,
                                    status = status,
                                    isFollowed = ::isFollowed,
                                    onFocus = onFocus,
                                    onOpen = ::open,
                                    onOptions = { options = it },
                                    onOpenSavedFor = { e -> openSavedChannels(target = e, startSearch = false) },
                                    onPrimaryDetailAction = { e ->
                                        val liveHit = channels(e).firstOrNull { now in it.startMs until it.stopMs }
                                        val futureHit = channels(e).firstOrNull { it.stopMs > now }
                                        when {
                                            liveHit != null -> act(e, record = false)
                                            futureHit != null -> act(e, record = true)
                                            else -> page(e)
                                        }
                                    },
                                    onSecondaryDetailAction = { e ->
                                        val remindHit = viewModel.repo.bestHit(e)?.takeIf { it.startMs > now }
                                        if (remindHit != null) viewModel.toggleReminder(e, remindHit)
                                        else options = e
                                    },
                                    canRemind = { e -> viewModel.repo.bestHit(e)?.takeIf { it.startMs > now } != null },
                                )
                            }
                            MuiCalTab.AIRING -> when {
                                airing.loading && airing.entries.isEmpty() -> MuiCalendarLoadingCard(shimmerPhase)
                                airing.problem != null && airing.entries.isEmpty() -> MuiCalendarCenteredCard(
                                    title = "Could not load the calendar",
                                    subtitle = airing.problem,
                                    cta = "Retry",
                                    ctaFocus = firstItem,
                                    onCta = { viewModel.loadAiring(force = true) },
                                )
                                airing.entries.isEmpty() || airingShown.isEmpty() -> MuiCalendarCenteredCard(
                                    title = "Nothing airing",
                                    subtitle = "Nothing on your channels for this day.",
                                    cta = "Saved channels",
                                    ctaFocus = firstItem,
                                    onCta = { openSavedChannels(target = null, startSearch = false) },
                                )
                                else -> MuiPosterGrid(
                                    entries = airingShown,
                                    use24h = use24h,
                                    firstFocus = firstItem,
                                    reset = resetKey,
                                    isFollowed = ::isFollowed,
                                    status = status,
                                    onFocus = onFocus,
                                    onOpen = ::open,
                                    onOptions = { options = it },
                                )
                            }
                            MuiCalTab.FOLLOWING -> when {
                                following.isEmpty() -> MuiCalendarCenteredCard(
                                    title = "Nothing saved",
                                    subtitle = "Save channels to build your calendar.",
                                    cta = "Search channels",
                                    ctaFocus = firstItem,
                                    onCta = { openSavedChannels(target = null, startSearch = true) },
                                )
                                else -> MuiFollowingGrid(
                                    following = following,
                                    entries = all,
                                    now = now,
                                    use24h = use24h,
                                    firstFocus = firstItem,
                                    reset = resetKey,
                                    seriesOn = { f ->
                                        viewModel.plans.value.any {
                                            it.kind == CalendarPlan.SERIES && (it.contentId == f.id || it.contentId == f.imdbId)
                                        }
                                    },
                                    statusOf = { f -> followEntry(f).takeIf { !isPlainFollow(it) }?.let { e -> viewModel.status(e) } },
                                    onFocus = { f -> heroKey = "follow|" + f.id },
                                    onOpen = { fw ->
                                        val f = fw.follow
                                        if (f.id.startsWith("tvmaze:")) followOptions = fw
                                        else if (!f.isAiring) onOpenDetail(f.id, f.type, f.addonBaseUrl, null, null)
                                        else f.imdbId?.let { onOpenDetail(it, "movie", null, null, null) }
                                    },
                                    onOptions = { followOptions = it },
                                )
                            }
                            MuiCalTab.HIDDEN -> {
                                // Board 23 (46/78): Calendar — hidden events
                                MuiHiddenEventsView(
                                    hidden = hidden,
                                    firstFocus = firstItem,
                                    onUnhide = { h ->
                                        viewModel.unhide(h)
                                        focusAfterRemoving(null)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // Initial focus / restore focus on return
            LaunchedEffect(Unit) {
                delay(300)
                val back = restoreKey
                if (back != null) {
                    atHome = false
                    repeat(6) {
                        runCatching { cardFocuses.requester(back).requestFocus() }
                        delay(80)
                        if (focusedCard[0] == back) return@LaunchedEffect
                    }
                    atHome = true
                }
                if (runCatching { firstItem.requestFocus() }.isFailure) runCatching { tabFocus.requestFocus() }
            }
        }

        // OK on a Live TV episode: Board 22 options dialog
        liveCard?.let { e ->
            val close = { liveCard = null; restoreFocusAfterDialog() }
            val extra = listOfNotNull(
                MuiMenuAction(
                    if (e.kind == CalendarKind.MOVIE) "Open movie page" else "Show page",
                    if (e.kind == CalendarKind.EPISODE) "Episodes, and your sources to watch on demand" else null,
                    Icons.Default.Tv,
                ) { close(); page(e) }.takeIf { hasPage(e) }
            )
            MuiCalendarOptionsDialog(
                title = e.title,
                subtitle = muiEntryLine(e, use24h),
                actions = buildLiveMenuActions(e, close) + extra,
                onDismiss = close,
            )
        }

        // Hold OK: Board 22 options dialog
        options?.let { e ->
            val close = { options = null; restoreFocusAfterDialog() }
            val fromAiringToday = e.key.startsWith("today|")
            val airingFollow = e.key.startsWith("air|")
            val followed = isFollowed(e)
            val extra = buildList {
                if (e.kind == CalendarKind.GAME) {
                    add(MuiMenuAction("Open in Sports", null, Icons.Default.Tv) { close(); page(e) })
                    return@buildList
                }
                if (e.kind == CalendarKind.EPISODE && e.videoId != null && calendarWhenOf(e, zone) <= now) {
                    add(MuiMenuAction("Find in Nuvio", "Find sources for this episode", Icons.Default.Search) {
                        close()
                        onFindSources(e)
                    })
                }
                if ((e.contentId.startsWith("tt") || e.kind == CalendarKind.EPISODE) && hasPage(e)) {
                    add(
                        MuiMenuAction(
                            when {
                                e.kind == CalendarKind.MOVIE -> "Open movie page"
                                e.episode != null && !fromAiringToday -> "Open show page at this episode"
                                else -> "Open show page"
                            },
                            null,
                            Icons.Default.Tv,
                        ) { close(); page(e) }
                    )
                }
                if (e.kind == CalendarKind.EPISODE) {
                    add(
                        MuiMenuAction(
                            if (followed) "Turn off the bell" else "Ring the bell",
                            if (followed) null else "Follow it: its new episodes on Home and here",
                            if (followed) Icons.Default.Notifications else Icons.Default.NotificationsNone,
                        ) { close(); viewModel.toggleFollow(e) }
                    )
                }
                when {
                    airingFollow -> add(
                        MuiMenuAction("Take it off your Calendar", null, Icons.Default.VisibilityOff) {
                            val n = neighbourOf(e)
                            close()
                            viewModel.toggleFollow(e)
                            focusAfterRemoving(n)
                        }
                    )
                    fromAiringToday -> Unit
                    e.kind == CalendarKind.MOVIE && followed -> add(
                        MuiMenuAction("Turn off the bell", null, Icons.Default.NotificationsNone) {
                            val n = neighbourOf(e)
                            close()
                            viewModel.toggleFollow(e)
                            focusAfterRemoving(n)
                        }
                    )
                    else -> add(
                        MuiMenuAction(
                            "Hide from Calendar",
                            "It comes back from Hidden",
                            Icons.Default.VisibilityOff,
                        ) {
                            val n = neighbourOf(e)
                            close()
                            viewModel.hide(e)
                            focusAfterRemoving(n)
                        }
                    )
                }
            }
            MuiCalendarOptionsDialog(
                title = e.title,
                subtitle = muiEntryLine(e, use24h),
                actions = buildLiveMenuActions(e, close) + extra,
                onDismiss = close,
            )
        }

        // Following tab long-press options
        followOptions?.let { fw ->
            val f = fw.follow
            val close = { followOptions = null; restoreFocusAfterDialog() }
            val fe = followEntry(f).takeIf { !isPlainFollow(it) }
            val list = following
            val i = list.indexOfFirst { it.follow.id == f.id }
            val n = (list.getOrNull(i + 1) ?: list.getOrNull(i - 1))?.let { "follow|" + it.follow.id }
            val actions = buildList {
                if (fe != null) addAll(buildLiveMenuActions(fe, close))
                if ((!f.isAiring || f.imdbId != null) && !f.id.startsWith("tvmaze:")) {
                    add(
                        MuiMenuAction("Open ${if (f.type == "series") "show" else "movie"} page", null, Icons.Default.Tv) {
                            close()
                            if (f.isAiring) onOpenDetail(f.imdbId!!, "movie", null, null, null)
                            else onOpenDetail(f.id, f.type, f.addonBaseUrl, null, null)
                        }
                    )
                }
                if (fw.bell) {
                    val left = fw.reasons - CalendarReason.BELL
                    val stays = !f.isAiring && left.isNotEmpty()
                    val because = when {
                        CalendarReason.WATCHING in left -> "you're watching it"
                        CalendarReason.LIBRARY in left -> "it's in your Library"
                        else -> "it's on your lists"
                    }
                    add(
                        MuiMenuAction(
                            if (f.isAiring) "Take it off your Calendar" else "Turn off the bell",
                            if (stays) "It stays on your Calendar: $because" else null,
                            Icons.Default.NotificationsNone,
                        ) {
                            close()
                            viewModel.toggleFollow(f)
                            if (!stays) focusAfterRemoving(n)
                        }
                    )
                } else {
                    add(
                        MuiMenuAction("Ring the bell", "Its new episodes on Home too", Icons.Default.NotificationsNone) {
                            close()
                            viewModel.toggleFollow(f)
                        }
                    )
                    add(
                        MuiMenuAction("Hide from Calendar", "It comes back from Hidden", Icons.Default.VisibilityOff) {
                            close()
                            viewModel.hide(f)
                            focusAfterRemoving(n)
                        }
                    )
                }
            }
            MuiCalendarOptionsDialog(
                title = f.name,
                subtitle = fe?.let { muiEntryLine(it, use24h) },
                actions = actions,
                onDismiss = close,
            )
        }

        // Multiple guide-hits picker
        picker?.let { (e, record) ->
            val close = { picker = null; restoreFocusAfterDialog() }
            val saved = viewModel.repo.savedChoice(e)
            MuiCalendarGuidePicker(
                entry = e,
                record = record,
                options = channels(e).filter { it.stopMs > now || it.catchup },
                now = now,
                use24h = use24h,
                label = { viewModel.repo.channelLabel(it) },
                savedText = saved?.first,
                onForget = if (saved == null) null else ({
                    close()
                    viewModel.forgetSaved(saved.second)
                }),
                onSearchAll = {
                    picker = null
                    openSavedChannels(target = e, startSearch = true)
                },
                pickedKey = viewModel.repo.savedKey(e),
                isRecording = { viewModel.repo.isRecording(it) },
                onPick = { hit, always, holdRecord ->
                    close()
                    val had = viewModel.repo.savedKey(e)
                    if (always && had != hit.channelKey) viewModel.setAlways(e, hit)
                    else if (!always && had != null) viewModel.setAlways(e, null)
                    if (holdRecord || record || now !in hit.startMs until hit.stopMs) viewModel.record(e, hit)
                    else if (viewModel.watchLive(hit)) onOpenLive()
                },
                onDismiss = close,
            )
        }

        // Board 22 & 23 (43, 45): Saved channels modal
        if (savedChannelsOpen) {
            val target = savedChannelsTarget
            val close = {
                savedChannelsOpen = false
                savedChannelsTarget = null
                restoreFocusAfterDialog()
            }
            val savedForAll = remember(all, pickerChannels, savedChannelsOpen) {
                all.mapNotNull { entry ->
                    viewModel.repo.showChannel(entry.contentId)?.let { key -> channelMap[key] }
                }.distinctBy { it.key }
            }
            val targetSavedKey = target?.let { viewModel.repo.showChannel(it.contentId) }
            MuiSavedChannelsDialog(
                targetEntry = target,
                allChannels = pickerChannels,
                savedChannels = savedForAll,
                targetSavedKey = targetSavedKey,
                startSearching = savedStartSearching,
                onSelectChannel = { ch ->
                    val assignTarget = target ?: hero
                    if (assignTarget != null) {
                        viewModel.setShowChannel(assignTarget, ch)
                    } else {
                        LiveTvNotice.show("Highlight a show first to assign ${ch.name}")
                    }
                    close()
                },
                onResetGuide = {
                    val resetTarget = target ?: hero
                    if (resetTarget != null) {
                        viewModel.setShowChannel(resetTarget, null)
                    }
                    close()
                },
                onDismiss = close,
            )
        }
    }
    }
}

// ------------------------------------------------------------------ Board 21: Agenda split view

@Composable
private fun MuiAgendaSplitView(
    entries: List<CalendarEntry>,
    hero: CalendarEntry,
    heroStatus: CalendarLiveStatus,
    channelMap: Map<String, LiveChannel>,
    savedChannelKey: (CalendarEntry) -> String?,
    newestFirst: Boolean,
    use24h: Boolean,
    now: Long,
    firstFocus: FocusRequester,
    detailWatchFocus: FocusRequester,
    detailChannelFocus: FocusRequester,
    reset: Int,
    restore: String?,
    status: (CalendarEntry) -> CalendarLiveStatus,
    isFollowed: (CalendarEntry) -> Boolean,
    onFocus: (CalendarEntry) -> Unit,
    onOpen: (CalendarEntry) -> Unit,
    onOptions: (CalendarEntry) -> Unit,
    onOpenSavedFor: (CalendarEntry) -> Unit,
    onPrimaryDetailAction: (CalendarEntry) -> Unit,
    onSecondaryDetailAction: (CalendarEntry) -> Unit,
    canRemind: (CalendarEntry) -> Boolean,
) {
    val today = LocalDate.now()
    val listState = rememberLazyListState()
    val agendaItems = remember(entries, newestFirst) {
        val grouped = entries.distinctBy { it.key }.groupBy { it.day }.toList()
            .let { if (newestFirst) it.sortedByDescending { d -> d.first } else it.sortedBy { d -> d.first } }
        buildList<MuiAgendaItem> {
            grouped.forEach { (day, list) ->
                add(MuiAgendaItem.Header(day, muiAgendaHeader(day, today)))
                list.forEach { add(MuiAgendaItem.Entry(it)) }
            }
        }
    }
    val restoreIdx = remember(restore, agendaItems) {
        restore?.let { k -> agendaItems.indexOfFirst { it is MuiAgendaItem.Entry && it.entry.key == k }.takeIf { it >= 0 } }
    }
    LaunchedEffect(Unit) {
        val idx = restoreIdx ?: return@LaunchedEffect
        runCatching { listState.scrollToItem((idx - 1).coerceAtLeast(0)) }
    }
    LaunchedEffect(reset) {
        if (reset == 0) return@LaunchedEffect
        listState.scrollToItem(0)
        delay(80)
        runCatching { firstFocus.requestFocus() }
    }
    val firstEntryKey = remember(agendaItems) {
        (agendaItems.firstOrNull { it is MuiAgendaItem.Entry } as? MuiAgendaItem.Entry)?.entry?.key
    }
    val cf = LocalMuiCardFocus.current

    Row(
        Modifier
            .fillMaxSize()
            .padding(start = MuiMargin, end = MuiMargin, top = 4.dp, bottom = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Left column: Agenda rows grouped by day
        Box(Modifier.weight(0.60f).fillMaxHeight()) {
        MuiScrollSpec {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .onPreviewKeyEvent { ev ->
                        if (ev.key == Key.DirectionUp || ev.key == Key.DirectionDown) {
                            when (ev.type) {
                                KeyEventType.KeyDown -> if (ev.nativeKeyEvent.repeatCount > 0) KeyRepeatState.onRepeat()
                                KeyEventType.KeyUp -> KeyRepeatState.onRelease()
                                else -> Unit
                            }
                        }
                        false
                    },
                contentPadding = PaddingValues(top = 4.dp, bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(agendaItems, key = { _, item -> item.key }) { _, item ->
                    when (item) {
                        is MuiAgendaItem.Header -> {
                            MuiText(
                                item.label,
                                size = 11,
                                strong = true,
                                color = Mui.Dim,
                                modifier = Modifier.padding(start = 6.dp, top = 8.dp, bottom = 2.dp),
                            )
                        }
                        is MuiAgendaItem.Entry -> {
                            val e = item.entry
                            val st = status(e)
                            val chLogo = e.guide?.channelLogo
                                ?: savedChannelKey(e)?.let { channelMap[it]?.logo }
                                ?: e.poster
                                ?: e.episodeImage
                            val chName = savedChannelKey(e)?.let { channelMap[it]?.name }
                                ?: e.guide?.channelName
                                ?: e.network
                                ?: e.title
                            val airMs = e.airMs
                            val onNow = e.live || (airMs != null && now in airMs until airMs + (e.runtimeMin ?: 30) * 60_000L)
                            val isFirst = e.key == firstEntryKey
                            MuiFocusBox(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(if (isFirst) Modifier.focusRequester(firstFocus).muiCalHomeMark() else Modifier)
                                    .muiCalCardFocus(e.key)
                                    .focusProperties { right = detailWatchFocus },
                                shape = RoundedCornerShape(16.dp),
                                scale = 1.015f,
                                fill = Mui.Focus,
                                onFocusChange = { if (it) onFocus(e) },
                                onClick = { onOpen(e) },
                                onLong = { onOptions(e) },
                            ) { focused ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (focused) Mui.Focus else Mui.Card)
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    MuiText(
                                        muiCardTime(e, use24h),
                                        modifier = Modifier.width(56.dp),
                                        size = 13,
                                        color = if (focused) Mui.Text else Mui.Dim,
                                    )
                                    MuiLogo(chLogo, 34.dp, name = chName)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        MuiText(e.title, size = 15, strong = focused)
                                        val sub = listOfNotNull(
                                            e.episodeCode,
                                            if (!e.spoiler) e.episodeTitle else null,
                                            chName.takeIf { it != e.title },
                                        ).joinToString(" · ")
                                        if (sub.isNotBlank()) {
                                            MuiText(sub, size = 12, color = Mui.Dim)
                                        }
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (st.recording || st.series) {
                                            Box(Modifier.size(8.dp).clip(CircleShape).background(Mui.Live))
                                        }
                                        if (onNow) {
                                            MuiLiveTag()
                                        } else if (st.reminder || st.waitRemind) {
                                            MuiText("Reminder", size = 12, color = Mui.Dim)
                                            Icon(Icons.Default.NotificationsActive, null, tint = Mui.Text, modifier = Modifier.size(16.dp))
                                        } else if (isFollowed(e)) {
                                            Icon(Icons.Default.NotificationsNone, null, tint = Mui.Dim, modifier = Modifier.size(16.dp))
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

        // Right column: Board 21 Detail Card
        MuiAgendaDetailPanel(
            e = hero,
            st = heroStatus,
            channelMap = channelMap,
            savedKey = savedChannelKey(hero),
            use24h = use24h,
            now = now,
            today = today,
            watchFocus = detailWatchFocus,
            channelFocus = detailChannelFocus,
            canRemind = canRemind(hero),
            onBackToRow = {
                cf?.let { runCatching { it.requester(hero.key).requestFocus() } }
            },
            onOpenSavedChannel = { onOpenSavedFor(hero) },
            onPrimaryAction = { onPrimaryDetailAction(hero) },
            onSecondaryAction = { onSecondaryDetailAction(hero) },
            modifier = Modifier
                .weight(0.40f)
                .fillMaxHeight(),
        )
    }
}

@Composable
private fun MuiAgendaDetailPanel(
    e: CalendarEntry,
    st: CalendarLiveStatus,
    channelMap: Map<String, LiveChannel>,
    savedKey: String?,
    use24h: Boolean,
    now: Long,
    today: LocalDate,
    watchFocus: FocusRequester,
    channelFocus: FocusRequester,
    canRemind: Boolean,
    onBackToRow: () -> Unit,
    onOpenSavedChannel: () -> Unit,
    onPrimaryAction: () -> Unit,
    onSecondaryAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val airMs = e.airMs
    val onNow = e.live || (airMs != null && now in airMs until airMs + (e.runtimeMin ?: 30) * 60_000L)
    val endMs = if (airMs != null && e.runtimeMin != null) airMs + e.runtimeMin!! * 60_000L else null
    val timeText = when {
        airMs != null && endMs != null && !e.streaming -> "${formatClock(airMs, use24h)} – ${formatClock(endMs, use24h)}"
        airMs != null && !e.streaming -> formatClock(airMs, use24h)
        else -> muiCardTime(e, use24h)
    }
    val savedChannel = savedKey?.let { channelMap[it] }
    val channelName = savedChannel?.name ?: e.guide?.channelName ?: e.network ?: "Choose a channel"
    val channelLogo = savedChannel?.logo ?: e.guide?.channelLogo
    val primaryLabel = when {
        e.guide != null && onNow -> "Watch"
        e.guide != null -> if (st.recording) "Cancel recording" else "Record"
        e.kind == CalendarKind.GAME -> "Open in Sports"
        else -> "Open show page"
    }

    val returnLeftModifier = Modifier.onPreviewKeyEvent { ev ->
        if (ev.key == Key.DirectionLeft && ev.type == KeyEventType.KeyDown) {
            // Return to the agenda row when leaving the detail panel leftwards.
            if (ev.nativeKeyEvent.repeatCount == 0) {
                onBackToRow()
            }
            true
        } else false
    }

    Column(
        modifier
            .muiCard(26.dp)
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onNow) MuiLiveTag()
            MuiText(timeText, size = 13, color = Mui.Dim)
            if (st.recording) MuiStatusChip("Recording", Mui.Live)
            if (st.series) MuiStatusChip("Series", Mui.accent)
            if (st.reminder) MuiStatusChip("Reminder", Mui.Star)
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MuiText(e.title, size = 22, strong = true, maxLines = 2)
            val sub = listOfNotNull(
                e.league ?: e.episodeCode,
                if (!e.spoiler) e.episodeTitle else null,
                muiDayWord(e.day, today),
            ).joinToString(" · ")
            if (sub.isNotBlank()) MuiText(sub, size = 13, color = Mui.Dim, maxLines = 2)
        }

        e.description?.takeIf { !e.spoiler && it.isNotBlank() }?.let { desc ->
            MuiText(desc, size = 13, color = Mui.Dim, maxLines = 3)
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MuiText("THE CHANNEL FOR THIS SHOW", size = 11, strong = true, color = Mui.Dim)
            MuiFocusBox(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(returnLeftModifier)
                    .focusProperties { down = watchFocus },
                shape = RoundedCornerShape(14.dp),
                scale = 1.015f,
                requester = channelFocus,
                onClick = onOpenSavedChannel,
            ) { focused ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (focused) Mui.Focus else Mui.Raised)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MuiLogo(channelLogo, 28.dp, name = channelName)
                    MuiText(channelName, Modifier.weight(1f), size = 14, strong = true)
                    if (savedChannel != null) {
                        MuiText("Saved", size = 12, color = Mui.Dim)
                    }
                }
            }
        }

        Spacer(Modifier.weight(1f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MuiFocusBox(
                modifier = Modifier.then(returnLeftModifier).focusProperties { up = channelFocus },
                shape = RoundedCornerShape(50),
                scale = 1.03f,
                requester = watchFocus,
                ringGap = 2.dp,
                onClick = onPrimaryAction,
            ) { _ ->
                Row(
                    Modifier
                        .height(42.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Mui.accent)
                        .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Default.PlayArrow, null, tint = Mui.onAccent, modifier = Modifier.size(16.dp))
                    MuiText(primaryLabel, size = 14, strong = true, color = Mui.onAccent)
                }
            }
            MuiPill(
                text = if (canRemind) (if (st.reminder) "Reminder set" else "Remind me") else "Options",
                selected = false,
                vector = if (canRemind) {
                    if (st.reminder) Icons.Default.NotificationsActive else Icons.Default.NotificationsNone
                } else null,
                height = 42.dp,
                off = Mui.Raised,
                focusBg = Mui.Focus,
                onClick = onSecondaryAction,
            )
        }
        MuiText("Hold OK for more options", size = 12, color = Mui.Dim)
    }
}

// ------------------------------------------------------------------ Board 22 & 23: Modals & Empty states

@Composable
private fun MuiCalendarOptionsDialog(
    title: String,
    subtitle: String?,
    actions: List<MuiMenuAction>,
    onDismiss: () -> Unit,
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(60L)
        runCatching { first.requestFocus() }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        MuiScale(1200f) {
            Box(Modifier.fillMaxSize().background(Mui.Veil).muiTrapSideKeys()) {
                Column(
                    Modifier
                        .align(Alignment.Center)
                        .width(420.dp)
                        .heightIn(max = 560.dp)
                        .muiCard(26.dp)
                        .padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        MuiText(title, size = 18, strong = true, maxLines = 2)
                        if (!subtitle.isNullOrBlank()) {
                            MuiText(subtitle, size = 12, color = Mui.Dim)
                        }
                    }
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 2.dp),
                    ) {
                        itemsIndexed(actions) { i, action ->
                            MuiFocusBox(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                scale = 1.015f,
                                requester = if (i == 0) first else null,
                                onClick = action.onClick,
                            ) { focused ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (focused) Mui.Focus else Mui.Raised)
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    if (action.icon != null) {
                                        Icon(action.icon, null, tint = Mui.Text, modifier = Modifier.size(18.dp))
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        MuiText(action.title, size = 15, strong = focused)
                                        action.subtitle?.let { MuiText(it, size = 12, color = Mui.Dim) }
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

@Composable
private fun MuiSavedChannelsDialog(
    targetEntry: CalendarEntry?,
    allChannels: List<LiveChannel>,
    savedChannels: List<LiveChannel>,
    targetSavedKey: String?,
    startSearching: Boolean,
    onSelectChannel: (LiveChannel) -> Unit,
    onResetGuide: () -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val searchFocus = remember { FocusRequester() }
    val listFirstFocus = remember { FocusRequester() }
    val emptyBtnFocus = remember { FocusRequester() }

    val filtered = remember(allChannels, savedChannels, query) {
        val q = query.trim().lowercase()
        if (q.isNotEmpty()) {
            allChannels.filter {
                it.name.lowercase().contains(q) || it.group.lowercase().contains(q)
            }.take(80)
        } else if (savedChannels.isNotEmpty()) {
            savedChannels
        } else if (targetEntry != null) {
            allChannels.take(80)
        } else {
            emptyList()
        }
    }
    val savedKeySet = remember(savedChannels, targetSavedKey) {
        buildSet {
            savedChannels.forEach { add(it.key) }
            targetSavedKey?.let { add(it) }
        }
    }

    LaunchedEffect(Unit) {
        delay(60L)
        if (startSearching || filtered.isEmpty()) {
            if (runCatching { searchFocus.requestFocus() }.isFailure) {
                runCatching { emptyBtnFocus.requestFocus() }
            }
        } else {
            runCatching { searchFocus.requestFocus() }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        MuiScale(1200f) {
            Box(Modifier.fillMaxSize().background(Mui.Veil).muiTrapSideKeys()) {
                Column(
                    Modifier
                        .align(Alignment.Center)
                        .width(460.dp)
                        .heightIn(max = 560.dp)
                        .muiCard(26.dp)
                        .padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        MuiText("Saved channels", size = 18, strong = true)
                        targetEntry?.let {
                            MuiText("For ${it.title}", size = 12, color = Mui.Dim)
                        }
                    }

                    // Search box (Board 22: "Search all my channels...")
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Mui.Raised)
                    ) {
                        LiveTextField(
                            value = query,
                            onValueChange = { query = it },
                            hint = "Search all my channels...",
                            focusRequester = searchFocus,
                            onDone = {
                                if (filtered.isNotEmpty()) runCatching { listFirstFocus.requestFocus() }
                                else runCatching { emptyBtnFocus.requestFocus() }
                            },
                        )
                    }

                    when {
                        query.isNotBlank() && filtered.isEmpty() -> {
                            // Board 23 (45/78): Calendar — no channel names match
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                MuiText("No channel names match", size = 16, strong = true)
                                MuiPill(
                                    text = "Clear search",
                                    selected = true,
                                    requester = emptyBtnFocus,
                                    height = 40.dp,
                                    onClick = {
                                        query = ""
                                        runCatching { searchFocus.requestFocus() }
                                    },
                                )
                            }
                        }
                        filtered.isEmpty() -> {
                            // Board 23 (43/78): Calendar — nothing saved
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                MuiText("Nothing saved", size = 16, strong = true)
                                MuiText("Save channels to build your calendar.", size = 13, color = Mui.Dim)
                                Spacer(Modifier.height(4.dp))
                                MuiPill(
                                    text = "Search channels",
                                    selected = true,
                                    requester = emptyBtnFocus,
                                    height = 40.dp,
                                    onClick = { runCatching { searchFocus.requestFocus() } },
                                )
                            }
                        }
                        else -> {
                            LazyColumn(
                                modifier = Modifier.weight(1f, fill = false),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                itemsIndexed(filtered, key = { _, ch -> ch.key }) { i, ch ->
                                    val isSaved = ch.key in savedKeySet
                                    MuiFocusBox(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(14.dp),
                                        scale = 1.015f,
                                        requester = if (i == 0) listFirstFocus else null,
                                        onClick = { onSelectChannel(ch) },
                                    ) { focused ->
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(if (focused) Mui.Focus else Mui.Raised)
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            MuiLogo(ch.logo, 30.dp, name = ch.name)
                                            Column(Modifier.weight(1f)) {
                                                MuiText(ch.name, size = 14, strong = true)
                                                if (ch.group.isNotBlank()) {
                                                    MuiText(ch.group, size = 11, color = Mui.Dim)
                                                }
                                            }
                                            if (isSaved) {
                                                MuiText("Saved", size = 12, color = Mui.Dim)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (targetSavedKey != null || savedChannels.isNotEmpty()) {
                        MuiFocusBox(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            scale = 1.015f,
                            onClick = onResetGuide,
                        ) { focused ->
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (focused) Mui.Focus else Color.Transparent)
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                MuiText("Use the guide's channels again", size = 14, color = Mui.Text)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MuiCalendarGuidePicker(
    entry: CalendarEntry,
    record: Boolean,
    options: List<CalendarGuideHit>,
    now: Long,
    use24h: Boolean,
    label: (CalendarGuideHit) -> String,
    savedText: String?,
    onForget: (() -> Unit)?,
    onSearchAll: () -> Unit,
    pickedKey: String?,
    isRecording: (CalendarGuideHit) -> Boolean,
    onPick: (CalendarGuideHit, always: Boolean, holdRecord: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var always by remember { mutableStateOf(pickedKey != null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(60L)
        runCatching { first.requestFocus() }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        MuiScale(1200f) {
            Box(Modifier.fillMaxSize().background(Mui.Veil).muiTrapSideKeys()) {
                Column(
                    Modifier
                        .align(Alignment.Center)
                        .width(480.dp)
                        .heightIn(max = 560.dp)
                        .muiCard(26.dp)
                        .padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MuiText(if (record) "Record on which channel?" else "Watch on which channel?", size = 18, strong = true)
                    MuiText(entry.title, size = 13, color = Mui.Dim)
                    if (options.isEmpty()) {
                        MuiText("No guide channels available right now.", size = 14, color = Mui.Dim)
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f, fill = false),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            itemsIndexed(options, key = { _, h -> "${h.channelKey}|${h.startMs}" }) { i, hit ->
                                val live = now in hit.startMs until hit.stopMs
                                val rec = isRecording(hit)
                                MuiFocusBox(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    scale = 1.015f,
                                    requester = if (i == 0) first else null,
                                    onClick = { onPick(hit, always, false) },
                                    onLong = { onPick(hit, always, true) },
                                ) { focused ->
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (focused) Mui.Focus else Mui.Raised)
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        MuiLogo(hit.channelLogo, 30.dp, name = hit.channelName)
                                        Column(Modifier.weight(1f)) {
                                            MuiText(hit.channelName, size = 14, strong = true)
                                            MuiText(label(hit), size = 12, color = Mui.Dim)
                                        }
                                        if (live) MuiLiveTag()
                                        if (rec) Box(Modifier.size(8.dp).clip(CircleShape).background(Mui.Live))
                                    }
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        MuiPill("Always use this channel", always, height = 36.dp, off = Mui.Raised, focusBg = Mui.Focus, onClick = {
                            always = !always
                        })
                        MuiPill("Search all", false, height = 36.dp, off = Mui.Raised, focusBg = Mui.Focus, onClick = onSearchAll)
                    }
                    if (savedText != null && onForget != null) {
                        MuiPill("Forget: $savedText", false, height = 36.dp, off = Mui.Raised, focusBg = Mui.Focus, onClick = onForget)
                    }
                }
            }
        }
    }
}

@Composable
private fun MuiCalendarLoadingCard(shimmerPhase: androidx.compose.runtime.State<Float>) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(500.dp)
                .muiCard(26.dp)
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            repeat(4) {
                MuiShimmer(
                    phase = shimmerPhase,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(14.dp),
                )
            }
        }
    }
}

@Composable
private fun MuiCalendarCenteredCard(
    title: String,
    subtitle: String? = null,
    cta: String,
    ctaFocus: FocusRequester,
    onCta: () -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(460.dp)
                .muiCard(26.dp)
                .padding(horizontal = 32.dp, vertical = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MuiText(title, size = 18, strong = true, align = TextAlign.Center)
            if (!subtitle.isNullOrBlank()) {
                MuiText(subtitle, size = 13, color = Mui.Dim, maxLines = 3, align = TextAlign.Center)
            }
            Spacer(Modifier.height(6.dp))
            MuiPill(
                text = cta,
                selected = true,
                requester = ctaFocus,
                height = 42.dp,
                onClick = onCta,
            )
        }
    }
}

@Composable
private fun MuiHiddenEventsView(
    hidden: List<CalendarHidden>,
    firstFocus: FocusRequester,
    onUnhide: (CalendarHidden) -> Unit,
) {
    val list = remember(hidden) { hidden.distinctBy { it.id } }
    if (list.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                Modifier.width(440.dp).muiCard(26.dp).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MuiText("Hidden", size = 18, strong = true)
                MuiText("No hidden shows.", size = 13, color = Mui.Dim)
            }
        }
        return
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(560.dp)
                .heightIn(max = 460.dp)
                .muiCard(26.dp)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            MuiText("Hidden", size = 20, strong = true)
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(list, key = { _, h -> h.id }) { i, h ->
                    MuiFocusBox(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (i == 0) Modifier.focusRequester(firstFocus).muiCalHomeMark() else Modifier),
                        shape = RoundedCornerShape(14.dp),
                        scale = 1.015f,
                        onClick = { onUnhide(h) },
                    ) { focused ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (focused) Mui.Focus else Mui.Raised)
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            MuiLogo(null, 32.dp, name = h.name)
                            MuiText(h.name.ifBlank { h.id }, Modifier.weight(1f), size = 15, strong = focused)
                        }
                    }
                }
            }
            MuiText("OK: show it on the Calendar again", size = 12, color = Mui.Dim)
        }
    }
}

// ------------------------------------------------------------------ Week, Month & Grids (Mui style)

@Composable
private fun MuiWeekView(
    entries: List<CalendarEntry>,
    use24h: Boolean,
    now: Long,
    firstFocus: FocusRequester,
    reset: Int,
    restore: String?,
    status: (CalendarEntry) -> CalendarLiveStatus,
    onOpen: (CalendarEntry) -> Unit,
    onOptions: (CalendarEntry) -> Unit,
) {
    val today = LocalDate.now()
    val firstDow = remember { WeekFields.of(Locale.getDefault()).firstDayOfWeek }
    fun weekOf(day: LocalDate) = day.with(java.time.temporal.TemporalAdjusters.previousOrSame(firstDow))
    val thisWeek = weekOf(today)
    val restored = remember { restore?.let { k -> entries.firstOrNull { it.key == k } } }
    var start by rememberSaveable { mutableStateOf(restored?.let { weekOf(it.day) } ?: thisWeek) }
    val byDay = rememberCalendarWeekDays(entries, start)
    val columnStates = remember {
        List(7) { d ->
            val at = restored?.takeIf { weekOf(it.day) == start && ChronoUnit.DAYS.between(start, it.day).toInt() == d }
                ?.let { r -> byDay[r.day].orEmpty().indexOfFirst { it.key == r.key } }
            LazyListState((at ?: 0).coerceAtLeast(0))
        }
    }
    val prevWeekFocus = remember { FocusRequester() }
    LaunchedEffect(reset) {
        if (reset == 0) return@LaunchedEffect
        start = thisWeek
        columnStates.forEach { runCatching { it.scrollToItem(0) } }
        delay(80)
        runCatching { firstFocus.requestFocus() }
    }
    var focusedEntry by remember { mutableStateOf(restored) }

    Column(Modifier.fillMaxSize().padding(horizontal = MuiMargin)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MuiText(
                start.format(DateTimeFormatter.ofPattern("MMM d")) + " – " + start.plusDays(6).format(DateTimeFormatter.ofPattern("MMM d")),
                size = 18,
                strong = true,
            )
            MuiText(
                when (start) {
                    thisWeek -> "This week"
                    thisWeek.plusWeeks(1) -> "Next week"
                    thisWeek.minusWeeks(1) -> "Last week"
                    else -> ""
                },
                size = 13,
                color = Mui.Dim,
            )
            Spacer(Modifier.weight(1f))
            MuiPill("‹ Week", false, requester = prevWeekFocus, height = 34.dp, focusBg = Mui.Focus, onClick = { start = start.minusWeeks(1) })
            if (start != thisWeek) {
                MuiPill("This week", false, height = 34.dp, focusBg = Mui.Focus, onClick = {
                    runCatching { prevWeekFocus.requestFocus() }
                    start = thisWeek
                })
            }
            MuiPill("Week ›", false, height = 34.dp, focusBg = Mui.Focus, onClick = { start = start.plusWeeks(1) })
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (d in 0 until 7) {
                val day = start.plusDays(d.toLong())
                val list = byDay[day].orEmpty()
                val isToday = day == today
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isToday) Mui.accent.copy(alpha = 0.12f) else Mui.Card.copy(alpha = 0.45f))
                        .padding(6.dp)
                ) {
                    Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.Bottom) {
                        MuiText(
                            day.format(DateTimeFormatter.ofPattern("EEE")).uppercase(),
                            size = 11,
                            strong = true,
                            color = if (isToday) Mui.accent else Mui.Dim,
                        )
                        Spacer(Modifier.width(5.dp))
                        MuiText(day.dayOfMonth.toString(), size = 15, strong = true)
                    }
                    if (list.isEmpty()) {
                        MuiText("—", size = 13, color = Mui.Dim, modifier = Modifier.padding(6.dp))
                    } else {
                        LazyColumn(
                            modifier = Modifier.keepCalendarFocusIn(down = true),
                            state = columnStates[d],
                            contentPadding = PaddingValues(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            itemsIndexed(list, key = { _, e -> e.key }) { i, e ->
                                MuiMiniCard(
                                    e = e,
                                    use24h = use24h,
                                    now = now,
                                    st = status(e),
                                    modifier = (if (i == 0 && (isToday || (start != thisWeek && d == 0))) Modifier.focusRequester(firstFocus).muiCalHomeMark() else Modifier).muiCalCardFocus(e.key),
                                    onFocus = { focusedEntry = e },
                                    onClick = { onOpen(e) },
                                    onLongClick = { onOptions(e) },
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        MuiDetailBar(focusedEntry, focusedEntry?.let(status), use24h, now, Modifier.padding(bottom = 12.dp))
    }
}

@Composable
private fun MuiDetailBar(
    e: CalendarEntry?,
    st: CalendarLiveStatus?,
    use24h: Boolean,
    now: Long,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .height(62.dp)
            .muiCard(16.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (e == null) {
            MuiText("Highlight something to see its details here", size = 14, color = Mui.Dim)
            return@Row
        }
        val airMs = e.airMs
        val onNow = e.live || (airMs != null && now in airMs until airMs + (e.runtimeMin ?: 30) * 60_000L)
        MuiLogo(e.guide?.channelLogo ?: e.poster, 38.dp, name = e.title)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                MuiText(e.title, size = 15, strong = true, modifier = Modifier.weight(1f, fill = false))
                if (onNow) MuiLiveTag()
                if (st?.recording == true) MuiStatusChip("Recording", Mui.Live)
            }
            MuiText(
                listOfNotNull(muiEntryLine(e, use24h), e.runtimeMin?.let { "$it min" }).joinToString(" · "),
                size = 12,
                color = Mui.Dim,
            )
        }
        MuiText("Hold OK for more options", size = 12, color = Mui.Dim)
    }
}

@Composable
private fun MuiMiniCard(
    e: CalendarEntry,
    use24h: Boolean,
    now: Long,
    st: CalendarLiveStatus,
    modifier: Modifier,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val game = e.kind == CalendarKind.GAME && e.teams.size == 2
    MuiFocusBox(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        scale = 1.02f,
        onFocusChange = { if (it) onFocus() },
        onClick = onClick,
        onLong = onLongClick,
    ) { focused ->
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (focused) Mui.Focus else Mui.Card)
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Mui.Raised)
            ) {
                if (game) {
                    MuiGameMiniArt(e, Modifier.fillMaxSize())
                } else {
                    val art = if (e.spoiler) e.background ?: e.poster else e.episodeImage ?: e.background ?: e.poster
                    if (art != null) {
                        AsyncImage(model = art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                }
                val airMs = e.airMs
                if (e.live || (airMs != null && now in airMs until airMs + (e.runtimeMin ?: 30) * 60_000L)) {
                    MuiLiveTag(Modifier.align(Alignment.TopEnd).padding(4.dp))
                }
                if (st.recording || st.series) {
                    Box(Modifier.align(Alignment.TopStart).padding(5.dp).size(8.dp).clip(CircleShape).background(Mui.Live))
                }
            }
            MuiText(
                if (game) e.teams.joinToString(" vs ") { it.abbr ?: it.name } else e.title,
                size = 12,
                strong = focused,
            )
            MuiText(
                listOfNotNull(muiCardTime(e, use24h), e.guide?.channelName ?: e.network).joinToString(" · "),
                size = 10,
                color = Mui.Dim,
            )
        }
    }
}

@Composable
private fun MuiGameMiniArt(e: CalendarEntry, modifier: Modifier) {
    val a = e.teams.getOrNull(0)
    val b = e.teams.getOrNull(1)
    Row(modifier.background(Mui.Raised)) {
        listOf(a, b).forEach { t ->
            val c = bandColor(t?.color?.let { Color(it).copy(alpha = 1f) } ?: Color(0xFF3A4150))
            Box(
                Modifier.weight(1f).fillMaxHeight().background(c.copy(alpha = 0.7f)),
                contentAlignment = Alignment.Center,
            ) {
                if (t?.logo != null) {
                    SportsLogoImage(t.logo, 24.dp, t.name, Modifier.size(24.dp))
                } else {
                    MuiText((t?.abbr ?: t?.name?.take(3)).orEmpty(), size = 10, strong = true)
                }
            }
        }
    }
}

@Composable
private fun MuiMonthView(
    entries: List<CalendarEntry>,
    use24h: Boolean,
    now: Long,
    firstFocus: FocusRequester,
    reset: Int,
    restore: String?,
    status: (CalendarEntry) -> CalendarLiveStatus,
    onOpen: (CalendarEntry) -> Unit,
    onOptions: (CalendarEntry) -> Unit,
) {
    val today = LocalDate.now()
    val locale = remember { Locale.getDefault() }
    val firstDow = remember(locale) { WeekFields.of(locale).firstDayOfWeek }
    val restoredDay = remember {
        restore?.let { k ->
            entries.firstOrNull { it.key == k }?.day
                ?: k.takeIf { it.startsWith("day|") }?.let { runCatching { LocalDate.parse(it.removePrefix("day|")) }.getOrNull() }
        }
    }
    var shown by rememberSaveable { mutableStateOf(restoredDay?.let { YearMonth.from(it) } ?: YearMonth.now()) }
    var selected by rememberSaveable { mutableStateOf(restoredDay ?: today) }
    val cellFocus = remember { HashMap<LocalDate, FocusRequester>() }
    fun cell(day: LocalDate) = cellFocus.getOrPut(day) { FocusRequester() }
    val panelFocus = remember { FocusRequester() }
    var pendingFocus by remember { mutableStateOf<LocalDate?>(null) }

    LaunchedEffect(reset) {
        if (reset == 0) return@LaunchedEffect
        shown = YearMonth.now()
        selected = today
        delay(80)
        runCatching { firstFocus.requestFocus() }
    }
    LaunchedEffect(pendingFocus, shown) {
        val d = pendingFocus ?: return@LaunchedEffect
        delay(60)
        runCatching { cell(d).requestFocus() }
        pendingFocus = null
    }
    val byDay = remember(entries) {
        entries.distinctBy { it.key }.groupBy { it.day }.mapValues { (_, l) -> l.sortedBy { it.kind == CalendarKind.GAME } }
    }
    fun showMonth(m: YearMonth, focus: LocalDate?) {
        shown = m
        selected = focus ?: if (m == YearMonth.now()) today else m.atDay(1)
        pendingFocus = focus
    }
    val list = byDay[selected].orEmpty()
    val next = remember(byDay, selected) { byDay.keys.filter { it.isAfter(selected) }.minOrNull() }

    Row(
        Modifier.fillMaxSize().padding(start = MuiMargin, end = MuiMargin, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MuiPill("‹", false, height = 34.dp, focusBg = Mui.Focus, onClick = { showMonth(shown.minusMonths(1), null) })
                MuiText(
                    shown.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale)),
                    size = 18,
                    strong = true,
                )
                MuiPill("›", false, height = 34.dp, focusBg = Mui.Focus, onClick = { showMonth(shown.plusMonths(1), null) })
                Spacer(Modifier.weight(1f))
                MuiPill("Today", false, height = 34.dp, focusBg = Mui.Focus, onClick = { showMonth(YearMonth.now(), today) })
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (d in 0 until 7) {
                    MuiText(
                        firstDow.plus(d.toLong()).getDisplayName(TextStyle.SHORT, locale).uppercase(locale),
                        size = 11,
                        strong = true,
                        color = Mui.Dim,
                        modifier = Modifier.weight(1f).padding(start = 4.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            val firstDay = shown.atDay(1)
            val start = firstDay.minusDays(((firstDay.dayOfWeek.value - firstDow.value + 7) % 7).toLong())
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .focusProperties {
                        onEnter = {
                            if (requestedFocusDirection != FocusDirection.Enter) {
                                val target = when {
                                    YearMonth.from(selected) == shown -> selected
                                    shown == YearMonth.now() -> today
                                    else -> shown.atDay(1)
                                }
                                runCatching { cell(target).requestFocus(FocusDirection.Enter) }
                            }
                        }
                    }
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (w in 0 until 6) {
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (d in 0 until 7) {
                            val day = start.plusDays((w * 7 + d).toLong())
                            val dayList = byDay[day].orEmpty()
                            val inMonth = day.month == shown.month
                            val isToday = day == today
                            val isSelected = day == selected
                            val st = dayList.map(status)
                            MuiFocusBox(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .then(if (isToday && shown == YearMonth.now()) Modifier.focusRequester(firstFocus).muiCalHomeMark() else Modifier)
                                    .muiCalCardFocus(muiDayKey(day)),
                                shape = RoundedCornerShape(12.dp),
                                scale = 1.03f,
                                requester = cell(day),
                                onFocusChange = {
                                    if (it) {
                                        selected = day
                                        if (day.month != shown.month) showMonth(YearMonth.from(day), day)
                                    }
                                },
                                onClick = { if (dayList.isNotEmpty()) runCatching { panelFocus.requestFocus() } },
                            ) { focused ->
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            when {
                                                focused -> Mui.Focus
                                                !inMonth -> Color.Transparent
                                                dayList.isNotEmpty() -> Mui.Card
                                                else -> Mui.Card.copy(alpha = 0.45f)
                                            }
                                        )
                                        .then(
                                            if (isSelected && !focused) Modifier.border(1.5.dp, Mui.accent.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                                            else Modifier
                                        )
                                        .padding(6.dp)
                                        .graphicsLayer { alpha = if (inMonth) 1f else 0.4f }
                                ) {
                                    if (isToday) {
                                        Box(
                                            Modifier.size(22.dp).clip(CircleShape).background(Mui.accent),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            MuiText(day.dayOfMonth.toString(), size = 11, strong = true, color = Mui.onAccent)
                                        }
                                    } else {
                                        MuiText(
                                            day.dayOfMonth.toString(),
                                            size = 12,
                                            strong = dayList.isNotEmpty(),
                                            color = if (dayList.isNotEmpty()) Mui.Text else Mui.Dim,
                                        )
                                    }
                                    Row(
                                        Modifier.align(Alignment.TopEnd).padding(top = 2.dp),
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        if (dayList.any { it.guide != null }) Box(Modifier.size(6.dp).clip(CircleShape).background(Mui.accent))
                                        if (st.any { it.recording || it.series }) Box(Modifier.size(6.dp).clip(CircleShape).background(Mui.Live))
                                        if (st.any { it.reminder || it.waitRecord || it.waitRemind }) Box(Modifier.size(6.dp).clip(CircleShape).background(Mui.Star))
                                    }
                                    if (dayList.isNotEmpty()) {
                                        MuiText(
                                            "${dayList.size}",
                                            size = 11,
                                            color = Mui.Dim,
                                            modifier = Modifier.align(Alignment.BottomStart),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Right panel: selected day's items
        Column(
            Modifier
                .width(350.dp)
                .fillMaxHeight()
                .muiCard(26.dp)
                .padding(18.dp)
                .onPreviewKeyEvent { k ->
                    if (k.key != Key.DirectionLeft) return@onPreviewKeyEvent false
                    if (k.type == KeyEventType.KeyUp) runCatching { cell(selected).requestFocus() }
                    true
                },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MuiText(selected.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", locale)), size = 17, strong = true)
            MuiText(
                when {
                    list.isEmpty() -> "Nothing on this day"
                    list.size == 1 -> "1 on your calendar"
                    else -> "${list.size} on your calendar"
                },
                size = 12,
                color = if (selected == today) Mui.accent else Mui.Dim,
            )
            if (list.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MuiText("Nothing airing", size = 14, color = Mui.Dim)
                        if (next != null) {
                            MuiPill(
                                "Next: " + next.format(DateTimeFormatter.ofPattern(if (next.year == today.year) "EEE MMM d" else "EEE MMM d yyyy", locale)),
                                selected = false,
                                requester = panelFocus,
                                height = 36.dp,
                                focusBg = Mui.Focus, onClick = {
                                if (YearMonth.from(next) == shown) {
                                    selected = next
                                    runCatching { cell(next).requestFocus() }
                                } else {
                                    showMonth(YearMonth.from(next), next)
                                }
                            })
                        }
                    }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    itemsIndexed(list, key = { _, e -> e.key }) { i, e ->
                        val st = status(e)
                        MuiFocusBox(
                            modifier = Modifier.fillMaxWidth().muiCalCardFocus(e.key),
                            shape = RoundedCornerShape(14.dp),
                            scale = 1.015f,
                            requester = if (i == 0) panelFocus else null,
                            onClick = { onOpen(e) },
                            onLong = { onOptions(e) },
                        ) { focused ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (focused) Mui.Focus else Mui.Raised)
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                MuiLogo(e.guide?.channelLogo ?: e.poster, 32.dp, name = e.title)
                                Column(Modifier.weight(1f)) {
                                    MuiText(e.title, size = 14, strong = focused)
                                    MuiText(
                                        listOfNotNull(muiCardTime(e, use24h), e.episodeCode, e.guide?.channelName ?: e.network)
                                            .joinToString(" · "),
                                        size = 11,
                                        color = Mui.Dim,
                                    )
                                }
                                if (st.recording) Box(Modifier.size(8.dp).clip(CircleShape).background(Mui.Live))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MuiPosterGrid(
    entries: List<CalendarEntry>,
    use24h: Boolean,
    firstFocus: FocusRequester,
    reset: Int,
    isFollowed: (CalendarEntry) -> Boolean,
    status: (CalendarEntry) -> CalendarLiveStatus,
    onFocus: (CalendarEntry) -> Unit,
    onOpen: (CalendarEntry) -> Unit,
    onOptions: (CalendarEntry) -> Unit,
) {
    val list = remember(entries) { entries.distinctBy { it.key } }
    val gridState = rememberLazyGridState()
    LaunchedEffect(reset) {
        if (reset == 0) return@LaunchedEffect
        gridState.scrollToItem(0)
        delay(80)
        runCatching { firstFocus.requestFocus() }
    }
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(7),
        contentPadding = PaddingValues(start = MuiMargin, end = MuiMargin, top = 6.dp, bottom = 50.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        itemsIndexed(list, key = { _, e -> e.key }) { i, e ->
            MuiPosterCard(
                poster = e.poster,
                title = e.title,
                caption = listOfNotNull(e.episodeCode, e.guide?.channelName ?: e.network).joinToString(" · "),
                corner = muiCardTime(e, use24h),
                bell = e.followed || isFollowed(e),
                tag = e.tags.firstOrNull { it != CalendarTag.NEW },
                st = status(e),
                modifier = (if (i == 0) Modifier.focusRequester(firstFocus).muiCalHomeMark() else Modifier).muiCalCardFocus(e.key),
                onFocus = { onFocus(e) },
                onClick = { onOpen(e) },
                onLongClick = { onOptions(e) },
            )
        }
    }
}

@Composable
private fun MuiFollowingGrid(
    following: List<CalendarFollowing>,
    entries: List<CalendarEntry>,
    now: Long,
    use24h: Boolean,
    firstFocus: FocusRequester,
    reset: Int,
    seriesOn: (CalendarFollow) -> Boolean,
    statusOf: (CalendarFollow) -> CalendarLiveStatus?,
    onFocus: (CalendarFollow) -> Unit,
    onOpen: (CalendarFollowing) -> Unit,
    onOptions: (CalendarFollowing) -> Unit,
) {
    val today = LocalDate.now()
    val zone = ZoneId.systemDefault()
    val gridState = rememberLazyGridState()
    LaunchedEffect(reset) {
        if (reset == 0) return@LaunchedEffect
        gridState.scrollToItem(0)
        delay(80)
        runCatching { firstFocus.requestFocus() }
    }
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(7),
        contentPadding = PaddingValues(start = MuiMargin, end = MuiMargin, top = 6.dp, bottom = 50.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        itemsIndexed(following, key = { _, fw -> fw.follow.id }) { i, fw ->
            val f = fw.follow
            val next = entries.firstOrNull {
                (it.contentId == (f.imdbId ?: f.id) || it.contentId == f.id || it.key == f.id) && calendarWhenOf(it, zone) > now
            }
            val caption = when {
                f.isAiring -> "On ${f.channelName ?: "TV"} · ${muiDayWord(Instant.ofEpochMilli(f.startMs).atZone(zone).toLocalDate(), today)} ${formatClock(f.startMs, use24h)}"
                next != null -> "Next: ${muiDayWord(next.day, today)}" + (next.episodeCode?.let { " · $it" } ?: "")
                f.type == "movie" -> "Waiting to come out"
                else -> "Nothing announced yet"
            }
            MuiPosterCard(
                poster = f.poster,
                title = f.name,
                caption = caption,
                corner = fw.why,
                bell = fw.bell,
                tag = null,
                st = (statusOf(f) ?: CalendarLiveStatus()).let { if (seriesOn(f)) it.copy(series = true) else it }
                    .takeIf { it != CalendarLiveStatus() },
                modifier = (if (i == 0) Modifier.focusRequester(firstFocus).muiCalHomeMark() else Modifier).muiCalCardFocus("follow|" + f.id),
                onFocus = { onFocus(f) },
                onClick = { onOpen(fw) },
                onLongClick = { onOptions(fw) },
            )
        }
    }
}

@Composable
private fun MuiPosterCard(
    poster: String?,
    title: String,
    caption: String,
    corner: String?,
    bell: Boolean,
    tag: CalendarTag?,
    st: CalendarLiveStatus?,
    modifier: Modifier = Modifier,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        MuiFocusBox(
            modifier = modifier.fillMaxWidth().aspectRatio(2f / 3f),
            shape = RoundedCornerShape(14.dp),
            scale = 1.03f,
            glow = true,
            onFocusChange = {
                focused = it
                if (it) onFocus()
            },
            onClick = onClick,
            onLong = onLongClick,
        ) { _ ->
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Mui.Card)
            ) {
                if (poster != null) {
                    AsyncImage(model = poster, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    MuiText(title, size = 13, strong = true, maxLines = 3, modifier = Modifier.align(Alignment.Center).padding(8.dp))
                }
                Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    corner?.let {
                        Box(Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xC8000000)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                            MuiText(it, size = 10, strong = true)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (bell) {
                        Box(Modifier.size(20.dp).clip(CircleShape).background(Mui.accent), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Notifications, null, tint = Mui.onAccent, modifier = Modifier.size(12.dp))
                        }
                    }
                }
                Column(Modifier.align(Alignment.BottomStart).padding(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (st?.recording == true) MuiStatusChip("REC", Mui.Live)
                    tag?.let { MuiCalendarTagChip(it) }
                }
            }
        }
        MuiText(title, size = 12, strong = focused)
        if (caption.isNotBlank()) MuiText(caption, size = 11, color = Mui.Dim)
    }
}

// ------------------------------------------------------------------ Small helpers & formatting

@Composable
private fun MuiFilterChip(text: String, selected: Boolean, onClick: () -> Unit) {
    MuiPill(
        text = text,
        selected = selected,
        height = 32.dp,
        off = Mui.Card,
        focusBg = Mui.Focus,
        onClick = onClick,
    )
}

@Composable
private fun MuiStatusChip(text: String, color: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.22f))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        MuiText(text, size = 11, strong = true, color = color)
    }
}

@Composable
private fun MuiCalendarTagChip(tag: CalendarTag) {
    val bg = when (tag) {
        CalendarTag.NEW -> Mui.Live
        CalendarTag.SERIES_PREMIERE -> CwPremiereBadgeColor
        CalendarTag.SEASON_PREMIERE -> CwNewSeasonBadgeColor
        CalendarTag.SEASON_FINALE, CalendarTag.SERIES_FINALE -> Color(0xFF8A4B12)
        CalendarTag.AT_HOME -> Color(0xFF1C6B45)
        CalendarTag.IN_THEATERS, CalendarTag.ON_DISC -> Color(0xFF3A3D48)
        CalendarTag.ON_TV -> Color(0xFF2B4C8C)
    }
    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 6.dp, vertical = 2.dp)) {
        MuiText(tag.label.uppercase(), size = 9, strong = true, color = Color.White)
    }
}

private fun muiAgendaHeader(day: LocalDate, today: LocalDate): String {
    val locale = Locale.getDefault()
    val datePart = day.format(DateTimeFormatter.ofPattern("EEE d MMM", locale)).uppercase(locale)
    return when (ChronoUnit.DAYS.between(today, day)) {
        0L -> "TODAY · $datePart"
        1L -> "TOMORROW · $datePart"
        -1L -> "YESTERDAY · $datePart"
        else -> datePart
    }
}

private fun muiEntryLine(e: CalendarEntry, use24h: Boolean): String = listOfNotNull(
    e.episodeCode,
    e.league,
    muiDayWord(e.day, LocalDate.now()) + (e.airMs?.takeIf { !e.streaming }?.let { " " + formatClock(it, use24h) } ?: ""),
    e.guide?.channelName ?: e.network,
).joinToString(" · ")

private fun muiCardTime(e: CalendarEntry, use24h: Boolean): String {
    val airMs = e.airMs
    return when {
        e.kind == CalendarKind.MOVIE && CalendarTag.ON_TV in e.tags && airMs != null -> formatClock(airMs, use24h)
        e.kind == CalendarKind.MOVIE -> if (CalendarTag.IN_THEATERS in e.tags) "In theaters" else if (CalendarTag.ON_DISC in e.tags) "On disc" else "At home"
        airMs != null && !e.streaming -> formatClock(airMs, use24h)
        e.streaming -> "Streaming"
        else -> "All day"
    }
}

private fun muiDayWord(day: LocalDate, today: LocalDate): String = when (ChronoUnit.DAYS.between(today, day)) {
    0L -> "Today"
    1L -> "Tomorrow"
    -1L -> "Yesterday"
    in 2L..6L -> day.format(DateTimeFormatter.ofPattern("EEEE"))
    else -> day.format(DateTimeFormatter.ofPattern("EEE MMM d"))
}

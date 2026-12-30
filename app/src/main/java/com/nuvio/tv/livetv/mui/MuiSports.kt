@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.livetv.mui

import androidx.compose.ui.graphics.drawscope.translate
import kotlinx.coroutines.flow.map
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.Canvas
import androidx.compose.ui.zIndex
import com.nuvio.tv.livetv.sports.EventSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SportsBaseball
import androidx.compose.material.icons.filled.SportsBasketball
import androidx.compose.material.icons.filled.SportsCricket
import androidx.compose.material.icons.filled.SportsFootball
import androidx.compose.material.icons.filled.SportsGolf
import androidx.compose.material.icons.filled.SportsHockey
import androidx.compose.material.icons.filled.SportsMma
import androidx.compose.material.icons.filled.SportsMotorsports
import androidx.compose.material.icons.filled.SportsRugby
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.SportsTennis
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Star
import com.nuvio.tv.livetv.sports.EventArt
import com.nuvio.tv.livetv.sports.PinScope
import com.nuvio.tv.livetv.sports.SportsFeeds
import com.nuvio.tv.livetv.sports.SportsImages
import com.nuvio.tv.livetv.sports.SportsLeagueLogos
import com.nuvio.tv.livetv.sports.SportsLogoResolver
import com.nuvio.tv.livetv.sports.SportsLookPrefs
import com.nuvio.tv.livetv.sports.SportsPosters
import com.nuvio.tv.livetv.sports.SportsRow
import com.nuvio.tv.livetv.sports.SportsRows
import com.nuvio.tv.livetv.sports.SportsLogoImage
import com.nuvio.tv.livetv.sports.load.CrestOrderQueue
import com.nuvio.tv.livetv.sports.load.CrestProvider
import com.nuvio.tv.livetv.sports.load.CrestRequest
import com.nuvio.tv.livetv.sports.load.CrestStatus
import com.nuvio.tv.livetv.sports.load.SportsIdentityRuntime
import com.nuvio.tv.livetv.sports.load.TeamCrest
import com.nuvio.tv.livetv.sports.load.TeamCrestResult
import com.nuvio.tv.livetv.sports.load.TeamKind
import com.nuvio.tv.livetv.sports.SportsMatchMarks
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.State
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.async
import androidx.lifecycle.repeatOnLifecycle
import coil3.compose.AsyncImage
import com.nuvio.tv.livetv.modern.ModernPrefs
import com.nuvio.tv.ui.components.placeholderCardShimmer
import com.nuvio.tv.ui.components.rememberPlaceholderShimmerOffsetState
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.sports.CHIP_ALL
import com.nuvio.tv.livetv.sports.CHIP_MINE
import com.nuvio.tv.livetv.sports.ChannelMatch
import com.nuvio.tv.livetv.sports.GameState
import com.nuvio.tv.livetv.sports.League
import com.nuvio.tv.livetv.sports.Sport
import com.nuvio.tv.livetv.sports.SportsCatalog
import com.nuvio.tv.livetv.sports.SportsEvent
import com.nuvio.tv.livetv.sports.SportsFollows
import com.nuvio.tv.livetv.sports.SportsLaunch
import com.nuvio.tv.livetv.sports.SportsPageQuery
import com.nuvio.tv.livetv.sports.SportsRepository
import com.nuvio.tv.livetv.sports.SportsViewModel
import com.nuvio.tv.livetv.sports.Standings
import com.nuvio.tv.livetv.sports.StandingsRow
import com.nuvio.tv.livetv.sports.TeamInfo
import com.nuvio.tv.livetv.sports.cornerStatus
import com.nuvio.tv.livetv.sports.sportsPageFor
import com.nuvio.tv.livetv.sports.startLabel
import com.nuvio.tv.livetv.sports.teamColor
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import com.nuvio.tv.livetv.sports.probe.SportsProbeResult
import com.nuvio.tv.livetv.sports.probe.SportsProbeStatus
import com.nuvio.tv.livetv.sports.probe.bestChannelKey
import com.nuvio.tv.livetv.sports.probe.checkSummary
import com.nuvio.tv.livetv.sports.probe.needsRecheck
import com.nuvio.tv.livetv.sports.probe.sportsGameChannelRows
import com.nuvio.tv.livetv.sports.probe.sportsRowQuality
import com.nuvio.tv.livetv.ui.formatClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// The spec's card, measured at 1920 px wide and laid out in design dp (the 1200 dp design width: x 0.625), so the screen
// scale (MuiScale) carries it to any TV or monitor with the same proportions: 397 x 219 px, radius 28, gap 36.
/** Shared card date format (composition runs on the main thread) and day-start, hoisted out of cards. */
private val CARD_DAY_FMT by lazy { SimpleDateFormat("EEE d MMM", Locale.getDefault()) }

private fun dayStartMs(now: Long): Long {
    val c = java.util.Calendar.getInstance().apply { timeInMillis = now; set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }
    return c.timeInMillis
}

internal val CARD_W = 248.dp
internal val CARD_H = 137.dp
internal val CARD_R = 17.5.dp
private val CARD_GAP = 22.5.dp
/** League circle: 158 px at 1920 px wide. */
private val LEAGUE_D = 99.dp

/**
 * Modern Sports (Settings > Live TV > Look > Modern Interface), written from scratch for the design.
 * Views: My Sports / All Events / Live (games by day), Tables, All leagues; OK on a game opens its
 * drawer (channels that show it, replays and highlights, reminders, follow). It reads the same
 * scores, channel matching, tables, follows and videos as before (SportsViewModel / SportsRepository).
 */
@Composable
internal fun MuiSportsScreen(
    onOpenLive: () -> Unit,
    onReturnTo: (String) -> Unit,
    /** Opens a game's channel in Multiview (same as the classic Sports page). */
    onOpenMultiview: (String?) -> Unit = {},
    /** True while the floating navigation pill sits in the top-left corner: the top bar starts after it. */
    reserveNavPill: Boolean = false,
    viewModel: SportsViewModel = hiltViewModel(),
) {
    val vm = viewModel
    val events by vm.events.collectAsStateWithLifecycle()
    val known by vm.known.collectAsStateWithLifecycle()
    val matches by vm.matches.collectAsStateWithLifecycle()
    val follows by vm.follows.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val now by vm.now.collectAsStateWithLifecycle()
    val use24h by vm.use24h.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val problem by vm.problem.collectAsStateWithLifecycle()
    val raw by vm.pageData.collectAsStateWithLifecycle()

    var day by rememberSaveable { mutableIntStateOf(0) }
    if (day < 0) day = 0
    var chipSaved by rememberSaveable { mutableStateOf<String?>(null) }
    var sportPick by rememberSaveable { mutableStateOf<String?>(null) }
    var leaguePick by rememberSaveable { mutableStateOf<String?>(null) }
    var view by rememberSaveable { mutableStateOf("home") }
    var tableLeague by rememberSaveable { mutableStateOf<String?>(null) }
    var drawer by remember { mutableStateOf<SportsEvent?>(null) }
    var followOpen by remember { mutableStateOf(false) }
    var followLeague by remember { mutableStateOf<League?>(null) }
    // Hoisted MuiFollow state so unmounting MuiFollow while pickFor is open preserves country expansion and scroll/focus position.
    var followCountry by remember { mutableStateOf<String?>(null) }
    var followLastLeagueId by remember { mutableStateOf<String?>(null) }
    var followTeamIndex by remember { mutableIntStateOf(0) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // Settings -> Sports Teams asks for the picker: open Follow on entry (classic SportsScreen consumed this).
    LaunchedEffect(Unit) {
        if (com.nuvio.tv.livetv.sports.SportsLaunch.takeOpenPicker()) {
            followLeague = null; followCountry = null; followLastLeagueId = null; followTeamIndex = 0; followOpen = true
        }
    }
    // L2: load crest_index.jsonl off the main thread once on entering Sports (never at cold start).
    LaunchedEffect(Unit) {
        SportsLogoResolver.warm(ctx)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            SportsIdentityRuntime.ensureStoreLoadedOffMain(ctx)
        }
    }
    // Long OK on a sport in the top bar (or a league in My Sports) opens a small "move" menu.
    val liveTvPrefs = remember(ctx) {
        dagger.hilt.android.EntryPointAccessors.fromApplication(
            ctx.applicationContext,
            com.nuvio.tv.livetv.data.LiveTvPreferencesEntryPoint::class.java
        ).liveTvPreferences()
    }
    val syncedOrderRaw by liveTvPrefs.sportsTopBarOrder.collectAsStateWithLifecycle(initialValue = null)
    val syncedHiddenRaw by liveTvPrefs.sportsTopBarHidden.collectAsStateWithLifecycle(initialValue = null)
    var sportOrder by remember { mutableStateOf<List<String>>(emptyList()) }
    var sportHidden by remember { mutableStateOf<Set<String>>(emptySet()) }
    var localOrderWriteVersion by remember { mutableIntStateOf(0) }
    var localHiddenWriteVersion by remember { mutableIntStateOf(0) }
    var orderSaveJob by remember { mutableStateOf<Job?>(null) }
    var hiddenSaveJob by remember { mutableStateOf<Job?>(null) }
    var moveSport by remember { mutableStateOf<Sport?>(null) }
    var manageOpen by remember { mutableStateOf(false) }
    LaunchedEffect(syncedOrderRaw, moveSport) {
        if (moveSport != null) return@LaunchedEffect
        val parsed = MuiOrder.parseList(syncedOrderRaw)
        if (localOrderWriteVersion == 0) sportOrder = parsed
        else if (parsed == sportOrder) localOrderWriteVersion = 0
    }
    LaunchedEffect(syncedHiddenRaw, moveSport) {
        if (moveSport != null) return@LaunchedEffect
        val parsed = MuiOrder.parseSet(syncedHiddenRaw)
        if (localHiddenWriteVersion == 0) sportHidden = parsed
        else if (parsed == sportHidden) localHiddenWriteVersion = 0
    }
    var pillMenu by remember { mutableStateOf<String?>(null) }
    var ufcEvent by remember { mutableStateOf<SportsEvent?>(null) }
    var moveLeague by remember { mutableStateOf<League?>(null) }
    // Pin/Hide menu for league buttons that have no reorder menu (All Events, tiles, league header).
    var leagueMenu by remember { mutableStateOf<League?>(null) }
    // Competition picker shown when following a team that plays in more than one competition.
    var pickFor by remember { mutableStateOf<Pair<TeamInfo, String>?>(null) }
    // Fix channel for the drawer's game (hoisted like pickFor so the drawer suspends cleanly).
    var fixFor by remember { mutableStateOf<SportsEvent?>(null) }
    // Edit League List (All Events league on/off; SportsSettings.hiddenLeagues, not the top-bar order).
    var editLeaguesOpen by remember { mutableStateOf(false) }

    val followScope = rememberCoroutineScope()
    var resolvingTeamKey by remember { mutableStateOf<String?>(null) }

    fun saveOrder(next: List<String>) {
        val encoded = MuiOrder.encodeList(next)
        sportOrder = MuiOrder.parseList(encoded)
        val ver = ++localOrderWriteVersion
        val prev = orderSaveJob
        orderSaveJob = followScope.launch {
            prev?.join()
            try {
                liveTvPrefs.setSportsTopBarOrder(encoded)
            } finally {
                if (localOrderWriteVersion == ver) localOrderWriteVersion = 0
            }
        }
    }

    fun saveHidden(next: Set<String>) {
        val encoded = MuiOrder.encodeSet(next)
        sportHidden = MuiOrder.parseSet(encoded)
        val ver = ++localHiddenWriteVersion
        val prev = hiddenSaveJob
        hiddenSaveJob = followScope.launch {
            prev?.join()
            try {
                liveTvPrefs.setSportsTopBarHidden(encoded)
            } finally {
                if (localHiddenWriteVersion == ver) localHiddenWriteVersion = 0
            }
        }
    }

    fun followTeam(team: TeamInfo, fromLeagueId: String) {
        if (follows.followedTeam(team) != null) {
            vm.repo.toggleTeam(team)
            return
        }
        // Resolve the competitions the team actually plays in this season first, so the
        // picker never offers generic related competitions.
        if (resolvingTeamKey == team.key) return
        resolvingTeamKey = team.key
        followScope.launch {
            try {
                val comps = vm.repo.resolveCompetitionsFor(team)
                if (comps.size <= 1) vm.repo.toggleTeam(team) else pickFor = team to fromLeagueId
            } finally {
                if (resolvingTeamKey == team.key) resolvingTeamKey = null
            }
        }
    }

    ShimmerClockHost()
    val chip = chipSaved ?: if (follows.isEmpty) CHIP_ALL else CHIP_MINE
    val query = SportsPageQuery(day, chip, sportPick, null, leaguePick)
    LaunchedEffect(query) { vm.setPageQuery(query) }

    DisposableEffect(Unit) {
        vm.repo.setViewing(true)
        onDispose { vm.repo.setViewing(false) }
    }
    // A game opened from another page (the Calendar, a reminder): its drawer opens straight away.
    var origin by remember { mutableStateOf<SportsLaunch.Origin?>(null) }
    // Watched from inside the effect, so a score update doesn't recompose the whole page for it.
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { known to events }.collect { (games, listed) ->
            // Only take the open request once the game is actually loaded: taking it first
            // would lose it while the list is still empty and the drawer would never open.
            val id = SportsLaunch.peekOpenEvent() ?: return@collect
            val found = games.firstOrNull { it.id == id } ?: listed.firstOrNull { it.id == id } ?: return@collect
            SportsLaunch.takeOpenEvent()
            origin = SportsLaunch.takeOpenFrom()
            drawer = found
        }
    }
    BackHandler(enabled = origin != null && drawer == null) { origin?.let { onReturnTo(it.route) } }

    fun watch(ev: SportsEvent, m: ChannelMatch) {
        SportsLaunch.openedFromSports(ev.id)
        vm.watch(m)
        onOpenLive()
    }

    val sportsActive = remember(settings, follows) {
        val active = vm.repo.activeLeagues(settings, follows).filter { !it.guideOnly }.map { it.sport }.toSet()
        SportsCatalog.sportsOrder(settings).filter { it in active }
    }
    // Your own order (set with a long OK) first, the region's order for the rest.
    val sportsInBar = remember(sportsActive, sportOrder, sportHidden) {
        sportsActive.filter { it.name !in sportHidden }.sortedBy { sp -> sportOrder.indexOf(sp.name).let { i -> if (i < 0) 999 else i } }
    }
    // All Events: how many leagues show (and how many are hidden), as on the classic page.
    val leagueCounts = remember(settings, follows) {
        val mine = vm.repo.followedLeagueIds(follows)
        val region = SportsCatalog.regionOf(settings)
        val on = vm.repo.activeLeagues(settings, follows).size
        val off = SportsCatalog.all.count { region in it.regions && !SportsCatalog.shown(it, settings) && it.id !in mine }
        on to off
    }
    val leaguesLine = (if (leagueCounts.first == 1) stringResource(R.string.mui_sports_showing_1_league) else stringResource(R.string.mui_sports_showing_n_leagues, leagueCounts.first)) +
        (if (leagueCounts.second > 0) "  \u00b7  " + stringResource(R.string.mui_sports_hidden_count, leagueCounts.second) else "")
    val showTables = TABLES_PILL !in sportHidden
    val showAll = ALL_PILL !in sportHidden
    val showUfc = UFC_PILL !in sportHidden
    // A pill taken out of the bar while it is the page on screen: back to My Sports.
    LaunchedEffect(showTables, showAll, showUfc, sportHidden) {
        if (!showTables && view == "tables") view = "home"
        if (!showUfc && view == "ufc") { view = "home"; ufcEvent = null }
        if (!showAll && chipSaved == CHIP_ALL && sportPick == null) { chipSaved = CHIP_MINE; leaguePick = null }
        if (sportPick != null && sportPick in sportHidden) { sportPick = null; leaguePick = null }
    }

    MuiTheme {
    MuiScrollSpec {
        MuiScale {
        // Design frame: the same start margin as Live TV, pills 27 from the top. Nothing is padded on the right
        // for the card rows: they run to the edge of the screen so you can see there is more to scroll to.
        Column(Modifier.fillMaxSize().muiKeySound().background(Mui.Bg).muiTopBarInset(reserveNavPill, 27.dp, 50.dp).padding(start = MuiMargin).muiHoldLeftStopsAtEdge()
            // While a drawer (or the follow list) is open nothing on the page behind can take focus, however focus got lost.
            .focusProperties { enter = { if (drawer != null || followOpen || leagueMenu != null || pickFor != null || fixFor != null || editLeaguesOpen || moveLeague != null || moveSport != null || pillMenu != null || manageOpen) FocusRequester.Cancel else FocusRequester.Default } }
            .focusGroup()) {
          // While a game's drawer is open the page behind it stays in place (and comes back as it was), seen
          // through a soft dark veil (see MuiMatchDrawer) so the drawer reads as the thing in front.
          Box(Modifier.fillMaxSize()) {
          Column(Modifier.fillMaxSize()) {
            // ---- top bar: it starts after the navigation pill's measured edge and runs to the right edge
            Row(Modifier.fillMaxWidth().height(50.dp).muiNavPillInset(reserveNavPill, MuiMargin), verticalAlignment = Alignment.CenterVertically) {
                val barState = androidx.compose.foundation.lazy.rememberLazyListState()
                // The pills fade out where they run past either edge, on the side that has more (no hard cut).
                val barBefore by remember(barState) { androidx.compose.runtime.derivedStateOf { barState.canScrollBackward } }
                val barAfter by remember(barState) { androidx.compose.runtime.derivedStateOf { barState.canScrollForward } }
                LazyRow(
                    Modifier.weight(1f).muiEdgeFade(start = if (barBefore) 40.dp else 0.dp, end = if (barAfter) 56.dp else 0.dp),
                    state = barState, horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically,
                    contentPadding = PaddingValues(start = 8.dp, end = 48.dp, top = 6.dp, bottom = 6.dp),
                ) {
                    item { MuiPill(stringResource(R.string.mui_my_sports), view == "home" && chip == CHIP_MINE, vector = Icons.Filled.Star, onClick = { chipSaved = CHIP_MINE; view = "home"; sportPick = null; leaguePick = null }) }
                    if (showAll) item { MuiPill(stringResource(R.string.mui_all_events), view == "home" && chip == CHIP_ALL && sportPick == null, vector = Icons.Filled.Schedule,
                        onLong = { pillMenu = ALL_PILL },
                        onClick = { chipSaved = CHIP_ALL; view = "home"; sportPick = null; leaguePick = null }) }
                    if (showTables) item { MuiPill(stringResource(R.string.mui_tables), view == "tables", vector = Icons.Filled.EmojiEvents,
                        onLong = { pillMenu = TABLES_PILL },
                        onClick = { view = "tables" }) }
                    items(sportsInBar, key = { it.name }) { sp ->
                        MuiPill(sp.label, view != "tables" && chip == CHIP_ALL && sportPick == sp.name, vector = sportVector(sp),
                            onLong = { moveSport = sp },
                            onClick = { chipSaved = CHIP_ALL; view = "home"; sportPick = sp.name; leaguePick = null })
                    }
                    // The UFC page (its own events, trailers and posters), as in the design.
                    if (showUfc) item { MuiPill("UFC", view == "ufc", vector = Icons.Filled.SportsMma,
                        onLong = { pillMenu = UFC_PILL },
                        onClick = { chipSaved = CHIP_ALL; view = "ufc"; ufcEvent = null; sportPick = null; leaguePick = null }) }
                    // Adds sports (and the Tables and All Events buttons) to the bar, or takes them out: plain OK.
                    item { MuiPill(stringResource(R.string.mui_sports_pill_sports), false, vector = Icons.Filled.Add, onClick = { manageOpen = true }) }
                    item { MuiPill(stringResource(R.string.mui_follow), false, vector = Icons.Filled.Edit, onClick = {
                        followLeague = null; followCountry = null; followLastLeagueId = null; followTeamIndex = 0; followOpen = true
                    }) }
                    item { MuiPill(stringResource(R.string.mui_multiview), false, vector = Icons.Outlined.GridView, onClick = { onOpenMultiview(vm.prepareMultiview()) }) }
                }
            }
            Spacer(Modifier.height(24.dp))

            // The UFC league (from its circle or the fighting sport) opens the UFC page too: hero, trailers and posters.
            val effView = if (view == "home" && chip != CHIP_MINE && leaguePick == UFC_LEAGUE_ID) "ufc" else view
            when (effView) {
                "tables" -> MuiTables(vm, tableLeague, follows, onMenu = { moveLeague = it }) { tableLeague = it }
                "ufc" -> {
                    val ufcEvents = remember(events, known) { (known + events).distinctBy { it.id } }
                    val open = ufcEvent
                    if (open == null) MuiUfcPage(vm, ufcEvents, now, use24h, onOpen = { ufcEvent = it }, onWatch = { ev, m -> watch(ev, m) },
                        onPlayClip = { clip -> SportsLaunch.openedFromSports(clip.id); vm.playReplay(com.nuvio.tv.livetv.sports.SportsVideos.match(clip.asVideo())) { onOpenLive() } })
                    else MuiUfcEventPage(vm, open, use24h, onBack = { ufcEvent = null },
                        onWatch = { m -> watch(open, m) },
                        onWatchHighlight = { m -> SportsLaunch.openedFromSports(open.id); vm.playReplay(m) { onOpenLive() } })
                }
                "leagues" -> MuiLeagues(vm, settings, follows, sportPick, onMenu = { moveLeague = it },
                    onOpen = { l -> chipSaved = CHIP_ALL; sportPick = l.sport.name; leaguePick = l.id; view = "home" })
                else -> {
                    if (chip != CHIP_MINE) DayPills(vm.repo, day) { day = it }

                    // The page's lists, the minute and the day are read here, not at the top of the screen.
                    val d = sportsPageFor(query, raw)
                    val dayRange = remember(day, now / 3_600_000L) { vm.repo.dayStart(day) to vm.repo.dayStart(day + 1) }
                    when {
                        d == null -> if (loading) MuiMatchesShimmer() else Note(problem ?: stringResource(R.string.mui_loading))
                        chip == CHIP_MINE -> MyRows(d, follows, matches, now, use24h, settings.hideScores, onOpen = { drawer = it }, onFollow = {
                            followLeague = null; followCountry = null; followLastLeagueId = null; followTeamIndex = 0; followOpen = true
                        },
                            onLeague = { l -> chipSaved = CHIP_ALL; sportPick = l.sport.name; leaguePick = l.id },
                            onMoveLeague = { moveLeague = it })
                        else -> Sections(d, matches, now, use24h, settings.hideScores, problem,
                            highlights = { l -> HighlightsRow(l) { clip -> SportsLaunch.openedFromSports(clip.id); vm.playReplay(com.nuvio.tv.livetv.sports.SportsVideos.match(clip.asVideo())) { onOpenLive() } } },
                            reminders = remember(follows) { follows.reminders.mapTo(HashSet()) { it.eventId } },
                            allEvents = events, dayRange = dayRange,
                            onOpen = { drawer = it },
                            onLeague = { leaguePick = it.id },
                            onSeeAll = { view = "leagues" },
                            follows = follows,
                            leaguesLine = if (leaguePick == null) leaguesLine else null,
                            onEditLeagues = { editLeaguesOpen = true },
                            onPinLeague = { vm.repo.togglePin(it) },
                            onLeagueMenu = { leagueMenu = it },
                            onTable = { id -> tableLeague = id; view = "tables" })
                    }
                }
            }
          }
          }
        }
        }
    }
    }

    moveSport?.let { sp ->
        val list = sportsInBar.map { it.name }
        val i = list.indexOf(sp.name)
        MuiReorderMenu(
            title = sp.label, subtitle = stringResource(R.string.mui_order_in_the_top_bar), backLabel = stringResource(R.string.mui_move_left), forwardLabel = stringResource(R.string.mui_move_right),
            canBack = i > 0, canForward = i in 0 until list.lastIndex,
            onMove = { delta ->
                val to = i + delta
                if (i >= 0 && to in list.indices) {
                    val m = list.toMutableList()
                    java.util.Collections.swap(m, i, to)
                    // Sports past the five shown keep their place after these.
                    saveOrder(m + sportsActive.map { it.name }.filter { it !in m })
                }
            },
            onClose = { moveSport = null },
            extra = listOfNotNull(
                MuiItem(stringResource(R.string.mui_sports_remove_sport), hint = stringResource(R.string.mui_sports_remove_sport_hint), icon = Icons.Filled.VisibilityOff) {
                    saveHidden(sportHidden + sp.name)
                    if (sportPick == sp.name) { sportPick = null; leaguePick = null }
                    moveSport = null
                },
            ),
        )
    }
    if (manageOpen) {
        fun toggle(key: String) {
            val next = if (key in sportHidden) sportHidden - key else sportHidden + key
            saveHidden(next)
            if (key in next && sportPick == key) { sportPick = null; leaguePick = null }
        }
        MuiMenu(
            title = stringResource(R.string.mui_sports_top_bar_title), subtitle = stringResource(R.string.mui_sports_top_bar_subtitle), onClose = { manageOpen = false },
            items = buildList {
                val inBarText = stringResource(R.string.mui_sports_in_bar)
                val notInBarText = stringResource(R.string.mui_sports_not_in_bar)
                add(MuiItem(stringResource(R.string.mui_all_events), hint = if (showAll) inBarText else notInBarText, selected = showAll, icon = Icons.Filled.Schedule) { toggle(ALL_PILL) })
                add(MuiItem(stringResource(R.string.mui_tables), hint = if (showTables) inBarText else notInBarText, selected = showTables, icon = Icons.Filled.EmojiEvents) { toggle(TABLES_PILL) })
                add(MuiItem("UFC", hint = if (showUfc) inBarText else notInBarText, selected = showUfc, icon = Icons.Filled.SportsMma) { toggle(UFC_PILL) })
                sportsActive.forEach { sp ->
                    val inBar = sp.name !in sportHidden
                    add(MuiItem(sp.label, hint = if (inBar) inBarText else notInBarText, selected = inBar, icon = sportVector(sp)) { toggle(sp.name) })
                }
                add(MuiItem(stringResource(R.string.mui_done), icon = Icons.Filled.Check) { manageOpen = false })
            },
        )
    }
    pillMenu?.let { key ->
        val title = when (key) { TABLES_PILL -> stringResource(R.string.mui_tables); UFC_PILL -> "UFC"; else -> stringResource(R.string.mui_all_events) }
        MuiMenu(
            title = title, subtitle = stringResource(R.string.mui_sports_remove_sport_hint), onClose = { pillMenu = null },
            items = listOf(
                MuiItem(stringResource(R.string.mui_sports_remove_from_top_bar), icon = Icons.Filled.VisibilityOff) {
                    saveHidden(sportHidden + key)
                    pillMenu = null
                },
                MuiItem(stringResource(R.string.mui_done), icon = Icons.Filled.Check) { pillMenu = null },
            ),
        )
    }
    moveLeague?.let { lg ->
        // Smart-pinned leagues (a followed team's competitions), worked out only while this menu is open.
        val smartIds = remember(known, follows) { SportsRows.smartPins(known, follows).keys }
        val ids = SportsRows.rowKeys(follows, smartIds).filter { it.startsWith("l:") }.map { it.drop(2) }
        val i = ids.indexOf(lg.id)
        val pinned = lg.id in follows.pins
        val scope = follows.pinScope(lg.id)
        val msgAllGames = stringResource(R.string.mui_sports_notice_all_games, lg.short)
        val msgMyTeams = stringResource(R.string.mui_sports_notice_my_teams, lg.short)
        val msgUnpinned = stringResource(R.string.mui_sports_notice_unpinned, lg.short)
        val msgRemoved = stringResource(R.string.mui_sports_notice_removed, lg.short)
        val msgHidden = stringResource(R.string.mui_sports_notice_hidden, lg.short)
        MuiReorderMenu(
            title = lg.name, subtitle = stringResource(R.string.mui_order_in_my_sports), backLabel = stringResource(R.string.mui_move_left), forwardLabel = stringResource(R.string.mui_move_right),
            canBack = i > 0, canForward = i in 0 until ids.lastIndex,
            onMove = { delta -> moveLeagueRow(vm, lg.id, delta) },
            onClose = { moveLeague = null },
            extra = listOfNotNull(
                MuiItem(stringResource(R.string.mui_sports_pin_all_games), hint = stringResource(R.string.mui_sports_pin_all_games_hint, lg.short), selected = pinned && scope == PinScope.ALL, icon = Icons.Filled.Star) {
                    vm.repo.setPinScope(lg.id, PinScope.ALL); LiveTvNotice.show(msgAllGames); moveLeague = null
                },
                MuiItem(stringResource(R.string.mui_sports_pin_my_teams), hint = stringResource(R.string.mui_sports_pin_my_teams_hint), selected = pinned && scope == PinScope.MY_TEAMS, icon = Icons.Filled.Star) {
                    vm.repo.setPinScope(lg.id, PinScope.MY_TEAMS); LiveTvNotice.show(msgMyTeams); moveLeague = null
                },
                if (pinned) MuiItem(stringResource(R.string.mui_sports_unpin_named, lg.short), hint = stringResource(R.string.mui_sports_unpin_hint), icon = Icons.Filled.VisibilityOff) {
                    vm.repo.togglePin(lg.id); LiveTvNotice.show(msgUnpinned); moveLeague = null
                } else if (lg.id in follows.leagues) MuiItem(stringResource(R.string.mui_sports_stop_following_named, lg.short), hint = stringResource(R.string.mui_sports_unpin_hint), icon = Icons.Filled.VisibilityOff) {
                    vm.repo.toggleLeague(lg.id); LiveTvNotice.show(msgRemoved); moveLeague = null
                } else null,
                // A smart pin can also be hidden without unfollowing the team.
                if (i >= 0) MuiItem(stringResource(R.string.mui_sports_hide_named, lg.short), hint = stringResource(R.string.mui_sports_hide_hint), icon = Icons.Filled.VisibilityOff) {
                    vm.repo.hideLeague(lg.id); LiveTvNotice.show(msgHidden); moveLeague = null
                } else null,
            ),
        )
    }

    drawer?.let { ev ->
        MuiMatchDrawer(vm, ev, now, use24h, settings.hideScores,
            suspended = pickFor != null || fixFor != null,
            onFix = { fixFor = ev },
            onFollowTeam = { t, from -> followTeam(t, from) },
            onClose = {
                drawer = null
                // Opened from the player: one Back returns to the channel, not to the Sports page first.
                origin?.takeIf { it.route == SportsLaunch.LIVE_FULLSCREEN }?.let {
                    origin = null
                    onReturnTo(it.route)
                }
            },
            onWatch = { m -> watch(ev, m) },
            onWatchHighlight = { m -> SportsLaunch.openedFromSports(ev.id); vm.playReplay(m) { onOpenLive() } })
    }
    // Unmount MuiFollow while pickFor (or another menu) is open so its focus group never blocks the picker.
    if (followOpen && pickFor == null && fixFor == null && !editLeaguesOpen && leagueMenu == null && moveLeague == null && moveSport == null && pillMenu == null && !manageOpen) {
        MuiFollow(
            vm = vm,
            league = followLeague,
            openCountry = followCountry,
            onOpenCountryChange = { followCountry = it },
            lastLeagueId = followLastLeagueId,
            teamFocusIndex = followTeamIndex,
            onTeamFocusIndexChange = { followTeamIndex = it },
            onLeagueChange = { lg ->
                if (lg != null) followLastLeagueId = lg.id
                followLeague = lg
                followTeamIndex = 0
            },
            onClose = {
                followOpen = false
                followLeague = null
                followCountry = null
                followLastLeagueId = null
                followTeamIndex = 0
            },
            onFollowTeam = { t, from -> followTeam(t, from) },
        )
    }

    leagueMenu?.let { lg ->
        val pinned = lg.id in follows.pins
        val hidden = lg.id in follows.unpinned
        val scope = follows.pinScope(lg.id)
        val msgPinnedAll = stringResource(R.string.mui_sports_notice_pinned_all_games, lg.short)
        val msgPinnedMine = stringResource(R.string.mui_sports_notice_pinned_my_teams, lg.short)
        val msgLgUnpinned = stringResource(R.string.mui_sports_notice_unpinned, lg.short)
        val msgLgHidden = stringResource(R.string.mui_sports_notice_hidden, lg.short)
        val msgLgShown = stringResource(R.string.mui_sports_notice_shown, lg.short)
        MuiMenu(
            title = lg.name, onClose = { leagueMenu = null },
            items = buildList {
                add(MuiItem(if (pinned && scope == PinScope.ALL) stringResource(R.string.mui_sports_pinned_all_games) else stringResource(R.string.mui_sports_pin_named_all_games, lg.short), hint = stringResource(R.string.mui_sports_pin_all_games_short_hint), selected = pinned && scope == PinScope.ALL, icon = Icons.Filled.Star) {
                    vm.repo.setPinScope(lg.id, PinScope.ALL); LiveTvNotice.show(msgPinnedAll); leagueMenu = null
                })
                add(MuiItem(if (pinned && scope == PinScope.MY_TEAMS) stringResource(R.string.mui_sports_pinned_my_teams_only) else stringResource(R.string.mui_sports_pin_named_my_teams, lg.short), hint = stringResource(R.string.mui_sports_pin_my_teams_hint), selected = pinned && scope == PinScope.MY_TEAMS, icon = Icons.Filled.Star) {
                    vm.repo.setPinScope(lg.id, PinScope.MY_TEAMS); LiveTvNotice.show(msgPinnedMine); leagueMenu = null
                })
                if (pinned) add(MuiItem(stringResource(R.string.mui_sports_unpin_named, lg.short), hint = stringResource(R.string.mui_sports_unpin_keep_hint), icon = Icons.Filled.VisibilityOff) {
                    vm.repo.togglePin(lg.id); LiveTvNotice.show(msgLgUnpinned); leagueMenu = null
                })
                if (!hidden) add(MuiItem(stringResource(R.string.mui_sports_hide_named, lg.short), hint = stringResource(R.string.mui_sports_hide_hint), icon = Icons.Filled.VisibilityOff) {
                    vm.repo.hideLeague(lg.id); LiveTvNotice.show(msgLgHidden); leagueMenu = null
                })
                if (hidden) add(MuiItem(stringResource(R.string.mui_sports_show_named, lg.short), hint = stringResource(R.string.mui_sports_show_hint), icon = Icons.Filled.Add) {
                    vm.repo.showLeague(lg.id); LiveTvNotice.show(msgLgShown); leagueMenu = null
                })
            },
        )
    }

    pickFor?.let { (team, fromLeagueId) ->
        val comps = remember(team.id) { vm.repo.competitionsFor(team) }
        var ticked by remember(team.id) { mutableStateOf(setOf(fromLeagueId) + comps.map { it.id }.filter { it in follows.pins }) }
        val msgFollowing = stringResource(R.string.mui_sports_notice_following, team.name)
        MuiMenu(
            title = stringResource(R.string.mui_sports_pin_competitions_for, team.name),
            subtitle = stringResource(R.string.mui_sports_pin_competitions_subtitle),
            onClose = { pickFor = null },
            items = buildList {
                comps.forEach { lg ->
                    add(MuiItem(lg.name, selected = lg.id in ticked) {
                        ticked = if (lg.id in ticked) ticked - lg.id else ticked + lg.id
                    })
                }
                add(MuiItem(stringResource(R.string.mui_done), icon = Icons.Filled.Check) {
                    vm.repo.followTeamWithPins(team, ticked, comps.map { it.id }.toSet())
                    LiveTvNotice.show(msgFollowing)
                    pickFor = null
                })
            },
        )
    }

    fixFor?.let { ev ->
        HoldFocus(ev.id) {
            MuiFixChannel(vm, ev, matches[ev.id].orEmpty(), onClose = { fixFor = null })
        }
    }
    if (editLeaguesOpen) {
        MuiEditLeaguesMenu(vm, settings, follows, onClose = { editLeaguesOpen = false })
    }

}

// ------------------------------------------------------------------ small pieces

/** Keeps the D-pad inside an overlay: focuses its first control and takes focus back if it is ever lost. */
@Composable
private fun HoldFocus(key: Any, content: @Composable () -> Unit) {
    val requester = remember(key) { FocusRequester() }
    var inside by remember(key) { mutableStateOf(false) }
    Box(
        Modifier.fillMaxSize()
            .onFocusChanged { inside = it.hasFocus }
            .focusRequester(requester)
            .focusProperties { exit = { FocusRequester.Cancel } }
            .focusGroup()
    ) { content() }
    LaunchedEffect(key) {
        androidx.compose.runtime.snapshotFlow { inside }.collectLatest { has ->
            var tries = 0
            while (!has && !inside && tries++ < 60) {
                delay(60)
                if (!inside) runCatching { requester.requestFocus() }
            }
        }
    }
}

/** Keys in the hidden set for the three fixed pills (sports are kept by their enum name). */
private const val TABLES_PILL = "@tables"
private const val ALL_PILL = "@all"
private const val UFC_PILL = "@ufc"

private object MuiOrder {
    fun parseList(raw: String?): List<String> =
        raw.orEmpty().split(',').map { it.trim() }.filter { it.isNotBlank() }
    fun encodeList(list: List<String>): String =
        list.filter { it.isNotBlank() }.joinToString(",")
    /** Sports (and @tables/@all/@ufc) taken out of the top bar. */
    fun parseSet(raw: String?): Set<String> = parseList(raw).toSet()
    fun encodeSet(set: Set<String>): String = encodeList(set.sorted())
}

/** Moves a followed league one place left (-1) or right (+1) among the followed leagues of My Sports. */
private fun moveLeagueRow(vm: SportsViewModel, id: String, delta: Int) {
    vm.repo.updateFollows { f ->
        val keys = SportsRows.rowKeys(f, vm.repo.smartPinIds(f)).toMutableList()
        val i = keys.indexOf("l:$id")
        var j = i + delta
        while (j in keys.indices && !keys[j].startsWith("l:")) j += delta
        if (i < 0 || j !in keys.indices) f else {
            java.util.Collections.swap(keys, i, j)
            f.copy(order = keys)
        }
    }
}

/** A thin fade at the bottom edge while the list can still scroll: rows run off the screen, not into a wall. */
@Composable
private fun BoxScope.MoreBelow(state: androidx.compose.foundation.lazy.LazyListState) {
    val more by remember(state) { androidx.compose.runtime.derivedStateOf { state.canScrollForward } }
    if (more) {
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(44.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Mui.Bg.copy(alpha = 0.92f)))),
        )
    }
}

@Composable
private fun Note(text: String) {
    MuiText(text, size = 16, color = Mui.Dim, modifier = Modifier.padding(top = 24.dp))
}

@Composable
private fun DayPills(repo: SportsRepository, day: Int, onDay: (Int) -> Unit) {
    val fmt = remember { SimpleDateFormat("EEE d", Locale.getDefault()) }
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    // The dates fade out where they run past either edge (instead of being cut off hard), on the side that has more.
    val moreBefore by remember(state) { androidx.compose.runtime.derivedStateOf { state.canScrollBackward } }
    val moreAfter by remember(state) { androidx.compose.runtime.derivedStateOf { state.canScrollForward } }
    LazyRow(
        state = state, horizontalArrangement = Arrangement.spacedBy(9.dp),
        contentPadding = PaddingValues(start = GLOW_ROOM, end = 48.dp, top = 6.dp, bottom = 6.dp),
        modifier = Modifier.fillMaxWidth().glowRoom().padding(bottom = 10.dp)
            .muiEdgeFade(start = if (moreBefore) 40.dp else 0.dp, end = if (moreAfter) 56.dp else 0.dp),
    ) {
        // From today on: no way back into the days that are over.
        items((0..SportsRepository.DAYS_AHEAD).toList()) { off ->
            val label = when (off) { 0 -> stringResource(R.string.mui_today); 1 -> stringResource(R.string.mui_tomorrow); -1 -> stringResource(R.string.mui_yesterday); else -> fmt.format(Date(repo.dayStart(off))) }
            MuiPill(label, off == day, height = 40.dp, onClick = { onDay(off) })
        }
    }
}

private fun sportVector(sp: Sport): ImageVector = when (sp) {
    Sport.FOOTBALL -> Icons.Filled.SportsSoccer
    Sport.AMERICAN_FOOTBALL -> Icons.Filled.SportsFootball
    Sport.BASKETBALL -> Icons.Filled.SportsBasketball
    Sport.HOCKEY -> Icons.Filled.SportsHockey
    Sport.BASEBALL -> Icons.Filled.SportsBaseball
    Sport.RUGBY, Sport.AUSSIE_RULES -> Icons.Filled.SportsRugby
    Sport.FIGHTING, Sport.WRESTLING -> Icons.Filled.SportsMma
    Sport.RACING -> Icons.Filled.SportsMotorsports
    Sport.GOLF -> Icons.Filled.SportsGolf
    Sport.TENNIS -> Icons.Filled.SportsTennis
    Sport.CRICKET -> Icons.Filled.SportsCricket
    else -> Icons.Filled.EmojiEvents
}

/** The round league badge: its official colour, flat from top to bottom, a white logo, the name under it. */
@Composable
private fun LeagueDisc(league: League?, size: Dp, icon: ImageVector? = null, label: String = "") {
    val base = officialLeagueColor(league)
    val logo = rememberLeagueLogo(league)
    Box(
        Modifier.size(size).clip(CircleShape).let {
            if (icon != null || league == null) it.background(Color(0xFF2D2D2D)) else it.leagueCircleGradient(league)
        },
        contentAlignment = Alignment.Center,
    ) {
        when {
            icon != null -> Icon(icon, null, tint = Mui.accent, modifier = Modifier.size(size * 0.4f))
            logo != null && league != null && SportsLeagueLogos.showsOriginal(league.id) ->
                ConfiguredLeagueLogo(logo, size, SportsLeagueLogos.makeWhite(league.id), fill = 0.62f)
            logo != null -> MuiLeagueMark(logo, size * 0.66f, fallbackText = league?.short, fullSize = size, circle = true)
            league != null -> Icon(
                sportVector(league.sport),
                contentDescription = league.name,
                tint = Color.White,
                modifier = Modifier.size(size * 0.46f),
            )
            else -> {
                val text = label.take(3)
                MuiText(text, size = if (text.length > 3) (size.value * 0.22f).toInt() else (size.value * 0.28f).toInt(),
                    weight = FontWeight.Black, align = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp))
            }
        }
    }
}

/**
 * A league logo as the bundled configuration says: its own artwork and colours, fitted and centred (never cut out of its
 * background), or, when the file says makeWhite, pure white on the coloured disc. The disc itself (a white disc for dark
 * artwork, or the two configured colours at 225 degrees) is drawn by leagueCircleGradient.
 */
@Composable
private fun ConfiguredLeagueLogo(url: String, boxSize: Dp, makeWhite: Boolean, fill: Float) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val inner = boxSize * fill
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { inner.roundToPx() }
    val decodePx = (px * 2).coerceIn(64, 256)
    val request = remember(url, decodePx) { logoRequest(ctx, SportsImages.secure(url), decodePx) }
    Box(Modifier.size(boxSize), contentAlignment = Alignment.Center) {
        coil3.compose.AsyncImage(
            model = request, contentDescription = null, contentScale = ContentScale.Fit,
            filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
            colorFilter = if (makeWhite) androidx.compose.ui.graphics.ColorFilter.tint(Color.White, androidx.compose.ui.graphics.BlendMode.SrcIn) else null,
            modifier = Modifier.size(inner),
        )
    }
}

/** A league as the design's round badge: its colour, the logo (or its short name) and the name under it. */
@Composable
private fun LeagueBubble(league: League?, label: String, size: Dp, modifier: Modifier = Modifier, icon: ImageVector? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    MuiFocusBox(modifier, shape = RoundedCornerShape(22.dp), scale = 1f, ring = false, fill = Mui.Raised, onClick = onClick, onLong = onLong) { focused ->
      Box {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LeagueDisc(league, size, icon, label)
            // Two lines of room for every name, centred, so rows of badges keep the same spacing
            // whatever the name length (and whether or not one is selected).
            Box(Modifier.padding(top = 10.dp).width(size + 36.dp).height(44.dp), contentAlignment = Alignment.TopCenter) {
                MuiText(label, size = 16, weight = FontWeight.SemiBold, color = if (icon != null || focused) Mui.Text else Color(0xFFB3B3B3),
                    maxLines = 2, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
        }
      }
    }
}

@Composable
private fun LeagueCircle(text: String, league: League?, selected: Boolean, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    // 67dp outer slot with concentric 52dp disc + 3dp gap + 2.5dp ring stroke so focus/selection
    // rings are always geometrically centred and never clipped by the LazyRow bounds.
    val discSize = 52.dp
    val ringGap = 3.dp
    val strokeW = 2.5.dp
    val slotSize = discSize + (ringGap + strokeW + 2.dp) * 2
    MuiFocusBox(Modifier.size(slotSize), shape = CircleShape, scale = 1f, ring = false, onClick = onClick, onLong = onLong) { focused ->
        Box(
            Modifier.fillMaxSize()
                .drawBehind {
                    val centre = Offset(size.width / 2f, size.height / 2f)
                    val ringRadius = discSize.toPx() / 2f + ringGap.toPx() + strokeW.toPx() / 2f
                    if (selected || focused) {
                        drawCircle(
                            color = Mui.accent,
                            radius = ringRadius,
                            center = centre,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokeW.toPx()),
                        )
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            LeagueDisc(league, discSize, null, text)
        }
    }
}

/**
 * The logo to show for a team: the crest the feed carries right away (so a card is never empty while it waits), then
 * the best one the logo providers have (see [SportsLogoResolver]: TheSportsDB, football-logos, SportsDataverse, ESPN,
 * the one picked in Sports settings first). When no provider has anything and the feed has none, the letters remain.
 */
/** A league's logo: the feed's right away, then the best the provider chain has (see [LeagueLogoResolver]). */
@Composable
internal fun rememberLeagueLogo(league: League?): String? {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    SportsLeagueLogos.installAsync(ctx.applicationContext)
    val feed = league?.let { SportsFeeds.leagueLogos[it.id] }
    val gen = SportsLogoResolver.generation
    val resolved by androidx.compose.runtime.produceState<String?>(null, league?.id, feed, gen) {
        value = if (league == null) null else runCatching { com.nuvio.tv.livetv.sports.LeagueLogoResolver.resolve(ctx, league.id, league.name, feed) }.getOrNull()
    }
    return resolved ?: feed
}

@Composable
internal fun rememberTeamLogoState(team: TeamInfo, ignorePause: Boolean = false): SportsLogoResolver.LogoState {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val gen = SportsLogoResolver.generation
    val warm = SportsLogoResolver.isWarm
    val choice = SportsLookPrefs.logoProvider
    val first = remember(team.key, team.name, gen, choice, warm) { SportsLogoResolver.stateOf(ctx, team) }
    val state by androidx.compose.runtime.produceState(
        initialValue = first,
        team.key, team.name, gen, choice, ignorePause, warm,
    ) {
        var attempts = 0
        while (true) {
            // Park without burning an attempt while video playback holds SportsLogoResolver.paused.
            while (SportsLogoResolver.paused && !ignorePause) {
                delay(500L)
            }
            val current = SportsLogoResolver.stateOf(ctx, team)
            if (current is SportsLogoResolver.LogoState.Hit || current is SportsLogoResolver.LogoState.ConfirmedMiss) {
                value = current
                return@produceState
            }
            // Cached crests have shown by now; a lookup waits until a held key is let go.
            while (KeyRepeatState.repeating) delay(200L)
            runCatching { SportsLogoResolver.resolve(ctx, team, bypassPause = ignorePause, demand = true) }
            val after = SportsLogoResolver.stateOf(ctx, team)
            value = after
            if (after is SportsLogoResolver.LogoState.Hit || after is SportsLogoResolver.LogoState.ConfirmedMiss) {
                return@produceState
            }
            attempts++
            // Demand cadence: a visible crest retries at 1.5 s / 3 s / 6 s, then waits
            // on the crest-index version (any background completion swaps it in at
            // once) with a 10 s poll as backstop. No multi-minute blind sleeps.
            delay(when (attempts) { 1 -> 1_500L; 2 -> 3_000L; 3 -> 6_000L; else -> 10_000L })
        }
    }
    return state
}

@Composable
internal fun rememberTeamLogoUrl(team: TeamInfo): String? {
    val ctx = LocalContext.current
    val warm = SportsLogoResolver.isWarm
    val identity = remember(team.leagueId, team.id, team.name, warm) {
        if (warm) SportsIdentityRuntime.resolveTeam(ctx, team) else null
    }
    // The feed logo stands in only for CLUB identities; nationals wait for their crest
    // (then the flag on a confirmed miss) and unknowns never show a feed mark.
    return when (val s = rememberTeamLogoState(team)) {
        is SportsLogoResolver.LogoState.Hit -> s.url
        SportsLogoResolver.LogoState.ConfirmedMiss ->
            if (identity?.kind == TeamKind.CLUB) team.logo else null
        SportsLogoResolver.LogoState.Resolving ->
            if (identity?.kind == TeamKind.CLUB) team.logo else null
    }
}

@Composable
internal fun MuiTeamLogo(team: TeamInfo, size: Dp, halo: Boolean = false, haloAlpha: Float? = null, ignorePause: Boolean = false) {
    val ctx = LocalContext.current
    val c = teamColor(team)
    val warm = SportsLogoResolver.isWarm
    val identity = remember(team.leagueId, team.id, team.name, warm) {
        if (warm) SportsIdentityRuntime.resolveTeam(ctx, team) else null
    }
    // This team's own entry in the crest index: other teams' crests arriving don't recompose this one.
    val ownEntry = remember(identity?.key) {
        SportsIdentityRuntime.indexVersionFlow
            .map { identity?.let { SportsIdentityRuntime.crestIndex.get(it.key) } }
            .distinctUntilChanged()
    }
    val entry by ownEntry.collectAsStateWithLifecycle(initialValue = identity?.let { SportsIdentityRuntime.crestIndex.get(it.key) })
    val state = rememberTeamLogoState(team, ignorePause = ignorePause)
    // A crest resolved by any other path (table loop, background refresh) swaps in when the
    // entry changes, without waiting for this row's own retry loop.
    val liveState = remember(entry, team.key, team.name, warm) { SportsLogoResolver.stateOf(ctx, team) }
    val shown = if (liveState is SportsLogoResolver.LogoState.Hit) liveState else state
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        when (shown) {
            is SportsLogoResolver.LogoState.Hit -> {
                val url = shown.url
                var crestShown by remember(url) { mutableStateOf(false) }
                if (halo && crestShown) {
                    var mask by remember(url) { mutableStateOf(CrestMasks.peekShadow(url)?.apply { setHasMipMap(true) }) }
                    val videoPlaying = com.nuvio.tv.core.image.PlaybackDecodeGate.playing
                    LaunchedEffect(url, videoPlaying) { if (mask == null) mask = runCatching { CrestMasks.shadow(ctx, url) }.getOrNull()?.apply { setHasMipMap(true) } }
                    mask?.let {
                        androidx.compose.foundation.Image(
                            bitmap = it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit,
                            alpha = (haloAlpha ?: 0.28f).coerceIn(0.25f, 0.30f),
                            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.Black, androidx.compose.ui.graphics.BlendMode.SrcIn),
                            modifier = Modifier.fillMaxSize().offset(y = 2.dp),
                        )
                    }
                }
                SportsLogoImage(url, size, team.name, placeholder = if (halo) com.nuvio.tv.livetv.sports.LogoSkeleton else null, onSuccess = { crestShown = true })
            }
            SportsLogoResolver.LogoState.Resolving -> {
                // Clubs may show the feed crest while resolving; nationals and unknowns
                // hold the shimmer (a feed mark is never a national crest stand-in).
                if (identity?.kind == TeamKind.CLUB && !team.logo.isNullOrBlank()) {
                    SportsLogoImage(team.logo, size, team.name, placeholder = com.nuvio.tv.livetv.sports.LogoSkeleton)
                } else {
                    androidx.compose.foundation.Image(
                        painter = com.nuvio.tv.livetv.sports.LogoSkeleton,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            SportsLogoResolver.LogoState.ConfirmedMiss -> {
                // Router fallback (design sections 7.3/8): NATIONAL flag only after a
                // recorded crest-attempted miss, CLUB feed logo then monogram, UNKNOWN monogram.
                // A confirmed miss is only ever reported once warm.
                val known = identity ?: SportsIdentityRuntime.resolveTeam(ctx, team)
                val display = TeamCrest.resolveForDisplay(known, SportsIdentityRuntime.crestIndex)
                when (display) {
                    is TeamCrestResult.ShowFlag -> {
                        val flagCode = listOfNotNull(display.iso, team.name, team.fullName, team.location, team.abbr)
                            .firstNotNullOfOrNull { MuiFlags.detect(it)?.takeIf { code -> code.isNotBlank() && code != MuiFlags.GLOBE } }
                        if (flagCode != null) MuiFlag(flagCode, size) else MuiGlobe(size)
                    }
                    is TeamCrestResult.ShowCrest -> {
                        SportsLogoImage(display.url, size, team.name, placeholder = if (halo) com.nuvio.tv.livetv.sports.LogoSkeleton else null)
                    }
                    is TeamCrestResult.ShowMonogram -> {
                        if (known.kind == TeamKind.CLUB && !team.logo.isNullOrBlank()) {
                            SportsLogoImage(team.logo, size, team.name, placeholder = if (halo) com.nuvio.tv.livetv.sports.LogoSkeleton else null)
                        } else {
                            // UNKNOWN always gets a monogram (never a crest or a flag, invariant I8)
                            Box(Modifier.fillMaxSize().clip(CircleShape).badgeGradient(c), contentAlignment = Alignment.Center) {
                                MuiText(team.abbr.take(3), size = (size.value / 3.2f).toInt().coerceAtLeast(10), weight = FontWeight.Black)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ the games

/**
 * The design's game gradient (see the measured spec): `linear-gradient(135deg, A, mid, B)`: both colours vivid and
 * bright in their corners, a dark blend of the two in the middle, and nothing laid over it.
 */
internal fun Modifier.sportsGradient(c1: Color, c2: Color): Modifier = matchGradient(c1, c2)

private fun channelNameOf(matches: Map<String, List<ChannelMatch>>, ev: SportsEvent): String? =
    matches[ev.id]?.firstOrNull()?.channel?.name

/** A row's title; its sport(s) shown as vector glyphs in the accent colour (never emoji). */
@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier, sports: List<Sport> = emptyList(), via: String? = null) {
    Row(modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        MuiText(text, size = 24, strong = true, modifier = Modifier.weight(1f, fill = false))
        if (via != null) MuiText("  ·  " + stringResource(R.string.mui_sports_via_team, via), size = 16, color = Mui.Dim)
    }
}

private fun sportsOf(events: List<SportsEvent>): List<Sport> =
    events.mapNotNull { SportsCatalog.league(it.leagueId)?.sport }.distinct()

@Composable
private fun LeagueHeader(league: League, follows: SportsFollows, onTable: (String) -> Unit, onPin: () -> Unit = {}, onMenu: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp, bottom = 6.dp, end = 52.dp)) {
        LeagueDisc(league, 96.dp)
        Spacer(Modifier.width(22.dp))
        Column(Modifier.weight(1f)) {
            MuiText(league.name, size = 38, strong = true)
            MuiText(league.sport.label, size = 20, color = Mui.Dim)
        }
        val pinned = league.id in follows.pins
        val pinLabel = when {
            !pinned -> stringResource(R.string.mui_sports_pin)
            follows.isMyTeamsOnly(league.id) -> stringResource(R.string.mui_sports_pinned_my_teams)
            else -> stringResource(R.string.mui_sports_pinned_all_games)
        }
        MuiPill(pinLabel, pinned, vector = Icons.Filled.Star, onLong = onMenu, onClick = onMenu)
        Spacer(Modifier.width(10.dp))
        MuiPill(stringResource(R.string.mui_table), false, vector = Icons.Filled.EmojiEvents, onClick = { onTable(league.id) })
    }
}

@Composable
private fun LeagueTile(l: League, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val base = officialLeagueColor(l)
    val logo = rememberLeagueLogo(l)
    MuiFocusBox(Modifier.size(width = 182.dp, height = 74.dp), shape = RoundedCornerShape(18.dp), scale = 1f, glow = true, onClick = onClick, onLong = onLong) { _ ->
        Box(
            Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp))
                .leagueCircleGradient(l),
            contentAlignment = Alignment.Center,
        ) {
            if (logo != null && SportsLeagueLogos.showsOriginal(l.id)) ConfiguredLeagueLogo(logo, 74.dp, SportsLeagueLogos.makeWhite(l.id), fill = 0.78f)
            else if (logo != null) MuiLeagueMark(logo, 44.dp, fallbackText = l.short, fullSize = 60.dp)
            else Icon(
                sportVector(l.sport),
                contentDescription = l.name,
                tint = Color.White,
                modifier = Modifier.size(38.dp),
            )
        }
    }
}

/** Room to the left of the rows for a card's focus glow: the lists are widened by this much and padded back. */
private val GLOW_ROOM = 28.dp
private val ROW_END = PaddingValues(start = GLOW_ROOM, end = 48.dp, top = 8.dp, bottom = 8.dp)

/** Makes the list start [room] further left (it is padded back by the same amount), so a glow is not cut at the margin. */
private fun Modifier.glowRoom(room: androidx.compose.ui.unit.Dp = GLOW_ROOM): Modifier = layout { measurable, constraints ->
    val r = room.roundToPx()
    val w = if (constraints.hasBoundedWidth) constraints.maxWidth + r else constraints.maxWidth
    val p = measurable.measure(constraints.copy(minWidth = if (constraints.minWidth > 0) w else 0, maxWidth = w))
    layout(constraints.maxWidth.coerceAtMost(w), p.height) { p.place(-r, 0) }
}

@Composable
private fun Sections(
    d: com.nuvio.tv.livetv.sports.SportsPageData,
    matches: Map<String, List<ChannelMatch>>,
    now: Long,
    use24h: Boolean,
    hideScores: Boolean,
    problem: String?,
    reminders: Set<String>,
    allEvents: List<SportsEvent>,
    dayRange: Pair<Long, Long>,
    onOpen: (SportsEvent) -> Unit,
    onLeague: (League) -> Unit,
    onSeeAll: () -> Unit,
    onTable: (String) -> Unit,
    follows: SportsFollows,
    /** "Showing N leagues \u00b7 M hidden" on the All Events overview; null hides the bar. */
    leaguesLine: String? = null,
    onEditLeagues: () -> Unit = {},
    onPinLeague: (String) -> Unit,
    onLeagueMenu: (League) -> Unit,
    /** The "Highlights & Recaps" row of a league (see HighlightsRow); drawn for a picked league or sport. */
    highlights: @Composable (League?) -> Unit = {},
) {
    val leagueObj = d.league?.let { SportsCatalog.league(it) }
    val pickedSport = leagueObj?.sport ?: Sport.values().firstOrNull { it.name == d.allSport }
    val fighting = pickedSport == Sport.FIGHTING
    val s = d.sections
    // Fight cards: only the events that start on the picked day. (The feed also lists events that merely
    // run through the day, or come with a midnight placeholder time, which showed up as "12 AM" entries.)
    // A picked league (UFC...) or sport shows only its own events: never another sport's live games or a
    // tennis tournament that happens to run today. Nothing of its own = the "No ... matches" message below.
    fun own(list: List<SportsEvent>) = list.filter { ev ->
        (leagueObj == null || ev.leagueId == leagueObj.id) &&
            (d.allSport == null || SportsCatalog.league(ev.leagueId)?.sport?.name == d.allSport)
    }
    // A picked league with nothing on this day comes with its next match day's games (the classic page says so in a
    // notice). Here the day is the day: only what is on the picked date is listed, the rest is in "coming up" below.
    val onlyThisDay = fighting || d.nextDay != null
    fun keep(list: List<SportsEvent>) = own(list).let { l ->
        if (!onlyThisDay) l else l.filter { it.startMs >= dayRange.first && it.startMs < dayRange.second }
    }
    val groups = listOf(
        stringResource(R.string.mui_live_matches) to keep(s.live),
        stringResource(R.string.mui_this_week) to keep(s.weekLong),
        // Soonest first, so the dates read in order.
        // Soonest first; a game whose start is long past and which never went live is an old one, not upcoming.
        // Postponed (PST) fixtures retain their original past date in TSDB until rescheduled and stay listed.
        stringResource(R.string.mui_upcoming_events) to keep(s.upcoming).filter {
            !it.hasTime || it.startMs >= now - 3 * 3_600_000L ||
                it.status.equals("PST", ignoreCase = true) || it.status.equals("POSTPONED", ignoreCase = true)
        }.sortedBy { it.startMs },
        stringResource(R.string.mui_finished) to keep(s.finished),
    ).filter { it.second.isNotEmpty() }
    // Warm the crest cache on Sports open and visible-list change: followed teams first,
    // then the visible + next screenful of cards (bounded by SportsLogoResolver's own gate and paceTsdb).
    val prefetchCtx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(groups, follows.teams) {
        val followedTeams = follows.teams.map { t ->
            TeamInfo(t.leagueId, t.teamId, t.name, t.name, t.abbr, null, t.color, null, t.logo)
        }
        val visibleTeams = groups.flatMap { it.second }.take(36).flatMap { ev -> ev.sides.map { side -> side.team } }
        val ordered = (followedTeams + visibleTeams).distinctBy { it.key }
        if (ordered.isNotEmpty()) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            SportsLogoResolver.prefetch(prefetchCtx, ordered)
        }
    }
    val circles = d.allSport == Sport.FOOTBALL.name
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val livePulse = rememberLivePulseAlpha(groups.any { (_, list) -> list.any { it.state == GameState.LIVE } })
    val dateFmt = remember { SimpleDateFormat("EEEE d MMMM", Locale.getDefault()) }
    val cardDate = remember { SimpleDateFormat("EEE d MMM", Locale.getDefault()) }
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize().glowRoom(), state = listState, verticalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(start = GLOW_ROOM, top = 8.dp, bottom = 60.dp)) {
        if (leaguesLine != null) item(key = "leagues-bar") {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp, bottom = 6.dp, end = 52.dp)) {
                MuiText(leaguesLine, size = 16, color = Mui.Dim, modifier = Modifier.weight(1f))
                MuiPill(stringResource(R.string.mui_sports_edit_league_list), false, height = 40.dp, vector = Icons.Filled.Edit, onClick = onEditLeagues)
            }
        }
        if (leagueObj != null) item(key = "league-head") { LeagueHeader(leagueObj, follows, onTable, onPin = { onPinLeague(leagueObj.id) }, onMenu = { onLeagueMenu(leagueObj) }) }
        if (leagueObj == null && circles && d.sportLeagues.isNotEmpty()) item(key = "league-circles") {
            LazyRow(Modifier.glowRoom(), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = ROW_END) {
                items(d.sportLeagues.take(7), key = { it.id }) { l -> LeagueBubble(l, l.name, LEAGUE_D, Modifier.width(136.dp), onLong = { onLeagueMenu(l) }) { onLeague(l) } }
                item { LeagueBubble(null, stringResource(R.string.mui_see_all), LEAGUE_D, Modifier.width(136.dp), icon = Icons.Filled.ChevronRight, onClick = onSeeAll) }
            }
        }
        if (groups.isEmpty() && pickedSport != null) {
            // Nothing of this sport (or league) on this day: say so, for that day only. No card of another day is
            // listed under the message (a card for a later date under "No matches" reads as a contradiction).
            item(key = "no-fights") {
                Column(Modifier.padding(top = 8.dp)) {
                    MuiText(stringResource(R.string.mui_sports_no_named_matches, leagueObj?.name ?: pickedSport.label), size = 22, strong = true)
                    MuiText(dateFmt.format(Date(dayRange.first + 12 * 3_600_000L)), size = 16, color = Mui.Dim, modifier = Modifier.padding(top = 4.dp))
                }
            }
        } else if (groups.isEmpty()) item(key = "none") {
            Note(problem ?: if (leagueObj != null) stringResource(R.string.mui_sports_no_named_matches, leagueObj.name) else stringResource(R.string.mui_nothing_on_this_day))
        }
        groups.forEach { (title, list) ->
            item(key = "h:$title") {
                Column {
                    SectionTitle(title, sports = if (d.allSport == null) sportsOf(list) else listOf(Sport.values().first { it.name == d.allSport }))
                    Spacer(Modifier.height(10.dp))
                    LazyRow(Modifier.glowRoom(), horizontalArrangement = Arrangement.spacedBy(CARD_GAP), contentPadding = ROW_END) {
                        items(list, key = { it.id }, contentType = { "match_card" }) { ev ->
                            MuiMatchCard(ev, now, use24h, hideScores, channelNameOf(matches, ev), Modifier.width(CARD_W), reminded = ev.id in reminders, showScore = true, showPreTime = false, pulseAlpha = livePulse) { onOpen(ev) }
                        }
                    }
                }
            }
        }
        // A sport or league page also carries its highlights and recaps: the picked league's, or the sport's busiest one.
        if (leagueObj != null || pickedSport != null) item(key = "highlights") {
            val rowLeague = leagueObj ?: allEvents.firstOrNull { e -> SportsCatalog.league(e.leagueId)?.sport == pickedSport }?.let { SportsCatalog.league(it.leagueId) }
            highlights(rowLeague)
        }
        if (leagueObj == null && !circles && d.sportLeagues.isNotEmpty()) item(key = "leagues") {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp, end = 52.dp)) {
                    SectionTitle(stringResource(R.string.mui_leagues), Modifier.weight(1f))
                    MuiPill(stringResource(R.string.mui_all_leagues), false, height = 40.dp, onClick = onSeeAll)
                }
                Spacer(Modifier.height(10.dp))
                LazyRow(Modifier.glowRoom(), horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = ROW_END) {
                    items(d.sportLeagues, key = { it.id }) { l -> LeagueTile(l, onLong = { onLeagueMenu(l) }) { onLeague(l) } }
                }
            }
        }
    }
    MoreBelow(listState)
    }
}

private fun isMidnight(ms: Long): Boolean {
    val c = java.util.Calendar.getInstance().apply { timeInMillis = ms }
    return c.get(java.util.Calendar.HOUR_OF_DAY) == 0 && c.get(java.util.Calendar.MINUTE) == 0
}

@Composable
private fun MyRows(
    d: com.nuvio.tv.livetv.sports.SportsPageData,
    follows: com.nuvio.tv.livetv.sports.SportsFollows,
    matches: Map<String, List<ChannelMatch>>,
    now: Long,
    use24h: Boolean,
    hideScores: Boolean,
    onOpen: (SportsEvent) -> Unit,
    onFollow: () -> Unit,
    onLeague: (League) -> Unit,
    onMoveLeague: (League) -> Unit,
) {
    val page = d.rows
    // Followed leagues in the order of My Sports (move one with a long OK).
    val followed = remember(follows, d.smartLeagueIds) {
        SportsRows.rowKeys(follows, d.smartLeagueIds).filter { it.startsWith("l:") }.mapNotNull { SportsCatalog.league(it.drop(2)) }
    }
    // Pinned leagues with "My teams only" scope keep their bubble and table, but their My Sports row shows
    // only games involving followed teams in that competition (and is hidden on days with none).
    val visibleRows = remember(page?.rows, follows) {
        page?.rows.orEmpty().mapNotNull { row ->
            if (!row.key.startsWith("l:")) return@mapNotNull row
            val lid = row.key.removePrefix("l:")
            if (!follows.isMyTeamsOnly(lid)) return@mapNotNull row
            val filtered = row.events.filter { ev -> ev.sides.any { follows.followsTeam(ev.leagueId, it.team.id) } }
            if (filtered.isEmpty()) null
            else {
                val start = filtered.indexOfFirst { it.state != GameState.POST }.let { if (it < 0) 0 else it }
                SportsRow(row.key, row.title, row.kind, row.team, row.league, filtered, startIndex = start, viaTeam = row.viaTeam)
            }
        }
    }
    val reminders = remember(follows) { follows.reminders.mapTo(HashSet()) { it.eventId } }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val livePulse = rememberLivePulseAlpha(
        page != null && (
            page.heroes.any { it.state == GameState.LIVE } ||
                visibleRows.any { row -> row.events.any { it.state == GameState.LIVE } }
            )
    )
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize().glowRoom(), state = listState, verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(start = GLOW_ROOM, bottom = 60.dp)) {
        item(key = "followed") {
            LazyRow(Modifier.glowRoom(), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = ROW_END) {
                items(followed, key = { it.id }) { l -> LeagueBubble(l, l.name, LEAGUE_D, Modifier.width(136.dp), onLong = { onMoveLeague(l) }) { onLeague(l) } }
                item { LeagueBubble(null, stringResource(R.string.mui_follow_more), LEAGUE_D, Modifier.width(136.dp), icon = Icons.Filled.Add, onClick = onFollow) }
            }
        }
        if (page == null || (page.heroes.isEmpty() && visibleRows.isEmpty())) {
            item(key = "empty") {
                Column(Modifier.padding(top = 10.dp)) {
                    MuiText(stringResource(R.string.mui_follow_teams_and_leagues_to_build_my_s), size = 20, weight = FontWeight.SemiBold)
                    MuiText(stringResource(R.string.mui_their_games_results_and_tables_show_up), size = 16, color = Mui.Dim, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
                }
            }
            return@LazyColumn
        }
        if (page.heroes.isNotEmpty()) {
            item(key = "hero") {
                val heroes = remember(page.heroes) { dedupeFollowMatches(page.heroes) }
                Column {
                    SectionTitle(stringResource(R.string.mui_live_matches), sports = sportsOf(heroes))
                    Spacer(Modifier.height(10.dp))
                    LazyRow(Modifier.glowRoom(), horizontalArrangement = Arrangement.spacedBy(CARD_GAP), contentPadding = ROW_END) {
                        items(heroes, key = { it.id }) { ev ->
                            MuiMatchCard(ev, now, use24h, hideScores, channelNameOf(matches, ev), Modifier.width(CARD_W), reminded = ev.id in reminders, showScore = true, showPreTime = false, pulseAlpha = livePulse) { onOpen(ev) }
                        }
                    }
                }
            }
        }
        items(visibleRows, key = { it.key }) { row ->
            Column {
                SectionTitle(row.title, sports = sportsOf(row.events).let { if (row.kind == com.nuvio.tv.livetv.sports.SportsRow.Kind.UPCOMING) it else it.take(1) }, via = row.viaTeam)
                Spacer(Modifier.height(10.dp))
                // The row starts at the game that is on or next: the games before it (the timeline's past) are not
                // in the row, so there is no scrolling back into old matches.
                val ahead = remember(row.events, row.startIndex) {
                    dedupeFollowMatches(row.events.drop(row.startIndex.coerceIn(0, row.events.size)).ifEmpty { row.events.takeLast(1) })
                }
                LazyRow(Modifier.glowRoom(), horizontalArrangement = Arrangement.spacedBy(CARD_GAP), contentPadding = ROW_END) {
                    items(ahead, key = { it.id }) { ev ->
                        MuiMatchCard(ev, now, use24h, hideScores, channelNameOf(matches, ev), Modifier.width(CARD_W), reminded = ev.id in reminders, showScore = true, showPreTime = false, pulseAlpha = livePulse) { onOpen(ev) }
                    }
                }
            }
        }
    }
    MoreBelow(listState)
    }
}

@Composable
private fun MuiMatchesShimmer() {
    val shimmer = rememberShimmerPhase()
    val titleWidths = listOf(168.dp, 212.dp)
    LazyColumn(
        Modifier.fillMaxSize().glowRoom(),
        userScrollEnabled = false,
        verticalArrangement = Arrangement.spacedBy(18.dp),
        contentPadding = PaddingValues(start = GLOW_ROOM, top = 8.dp, bottom = 60.dp),
    ) {
        items(2, key = { "matches-shimmer:$it" }) { row ->
            Column {
                Box(Modifier.padding(start = 4.dp).height(30.dp), contentAlignment = Alignment.CenterStart) {
                    MuiShimmer(shimmer, Modifier.size(width = titleWidths[row], height = 20.dp), RoundedCornerShape(50))
                }
                Spacer(Modifier.height(10.dp))
                LazyRow(
                    Modifier.glowRoom(),
                    userScrollEnabled = false,
                    horizontalArrangement = Arrangement.spacedBy(CARD_GAP),
                    contentPadding = ROW_END,
                ) {
                    items(5, key = { "card-shimmer:$row:$it" }) {
                        MatchCardSkeleton(shimmer, Modifier.width(CARD_W))
                    }
                }
            }
        }
    }
}

@Composable
private fun MatchCardSkeleton(shimmer: State<Float>, modifier: Modifier = Modifier) {
    val markSize = CARD_H * 0.19f
    val crestSize = CARD_H * 0.48f
    val spread = 0.34f
    val crestY = CARD_H * 0.58f
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(CARD_H)) {
            MuiShimmer(shimmer, Modifier.fillMaxSize(), RoundedCornerShape(CARD_R))
            Box(
                Modifier.align(Alignment.TopCenter)
                    .offset(y = CARD_H * 0.17f - markSize / 2f)
                    .size(markSize)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
            )
            Box(
                Modifier.align(Alignment.TopStart)
                    .offset(x = CARD_W * (0.5f - spread) - crestSize / 2f, y = crestY - crestSize / 2f)
                    .size(crestSize)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
            )
            Box(
                Modifier.align(Alignment.TopStart)
                    .offset(x = CARD_W * (0.5f + spread) - crestSize / 2f, y = crestY - crestSize / 2f)
                    .size(crestSize)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
            )
            Box(
                Modifier.align(Alignment.TopCenter)
                    .offset(y = crestY - 12.dp)
                    .size(width = 56.dp, height = 24.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.10f))
            )
        }
        Box(Modifier.padding(top = 10.dp).height(24.dp), contentAlignment = Alignment.Center) {
            MuiShimmer(shimmer, Modifier.size(width = CARD_W * 0.68f, height = 16.dp), RoundedCornerShape(50))
        }
        Box(Modifier.padding(top = 2.dp).height(19.dp), contentAlignment = Alignment.Center) {
            MuiShimmer(shimmer, Modifier.size(width = CARD_W * 0.36f, height = 12.dp), RoundedCornerShape(50))
        }
    }
}

private val CLOCK_WITH_SUFFIX = Regex("(\\d{1,2}:\\d{2})[\\s\u00a0\u202f]*([^\\d\\s\u00a0\u202f]{1,5})")

/** Same ease for the focused card and the neighbours that make room for it. */
internal const val CARD_EXPAND_MS = 220
internal val CardExpandEasing = androidx.compose.animation.core.CubicBezierEasing(0.3f, 0f, 0.2f, 1f)

/** Everything the card picture depends on. Focus is not here, so moving the cursor skips recomposing it. */
@androidx.compose.runtime.Immutable
private data class MatchFace(
    val ev: SportsEvent, val use24h: Boolean, val hideScores: Boolean, val showScore: Boolean, val showPreTime: Boolean,
    val ignorePause: Boolean, val allowArt: Boolean, val reminded: Boolean, val watching: Boolean,
    val width: Dp, val height: Dp,
)

@Composable
internal fun rememberMatchCardColors(ev: SportsEvent): Pair<Color, Color> {
    val league = SportsCatalog.league(ev.leagueId)
    val sport = league?.sport ?: Sport.OTHER
    val sides = ev.ordered(sport)
    val official = officialLeagueColor(league)
    val crests = sides.size == 2 && sport != Sport.TENNIS
    val c1 = if (crests) rememberTeamPaint(sides[0].team) else official
    val c2 = if (crests) rememberTeamPaint(sides[1].team) else companion(official)
    return c1 to c2
}

@Composable
internal fun MuiMatchCardBackground(ev: SportsEvent, modifier: Modifier = Modifier) {
    val league = SportsCatalog.league(ev.leagueId)
    val sport = league?.sport ?: Sport.OTHER
    val sides = ev.ordered(sport)
    val crests = sides.size == 2 && sport != Sport.TENNIS
    val (c1, c2) = rememberMatchCardColors(ev)
    val style = CardStyles.current
    Box(modifier.background(Mui.Raised).let { if (!crests) it.sportsGradient(c1, c2) else it }) {
        if (crests) MatchCardArt(style, c1, c2, sides[0].team, sides[1].team, Modifier.fillMaxSize())
    }
}

@Composable
internal fun MuiMatchCardCentreContent(
    centreText: String?,
    liveMinute: String?,
    lane: Dp,
    bigSp: Int,
    smallSp: Int,
    modifier: Modifier = Modifier,
) {
    Column(modifier.softTextShade(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (centreText != null) {
            val clock = CLOCK_WITH_SUFFIX.matchEntire(centreText)
            val main = clock?.groupValues?.get(1) ?: centreText.replace(" – ", "\u2009–\u2009")
            Box(Modifier.shrinkToWidth(lane)) { MuiText(main, size = bigSp, weight = FontWeight.Black, maxLines = 1) }
            if (clock != null) MuiText(clock.groupValues[2], size = smallSp, weight = FontWeight.Bold, maxLines = 1)
        }
        if (liveMinute != null) Box(Modifier.shrinkToWidth(lane)) {
            MuiText(liveMinute, size = smallSp, weight = FontWeight.SemiBold, color = Color(0xFFE6E8EC), maxLines = 1)
        }
    }
}

@Composable
private fun MatchCardFace(face: MatchFace, pulseAlpha: State<Float>?, meshGlow: Boolean) {
    val (ev, use24h, hideScores, showScore, showPreTime, ignorePause, allowArt, reminded, watching, cardWidth, cardHeight) = face
    val league = SportsCatalog.league(ev.leagueId)
    val sport = league?.sport ?: Sport.OTHER
    val sides = ev.ordered(sport)
    val two = sides.size == 2
    // Tennis players have no crests (the feed gives a flag at best): the card is drawn as the tournament's, with both names.
    val crests = two && sport != Sport.TENNIS
    val (c1, c2) = rememberMatchCardColors(ev)
    val logo = rememberLeagueLogo(league)
    val vsWord = stringResource(R.string.mui_sports_vs)
    // A real poster or fanart from TheSportsDB for events that have no crests to draw; until it is known (or when there is none) the drawn card stays.
    val art = if (allowArt) rememberEventArt(ev, league) else null
    val cardImage = art?.cardImage
    var imageOk by remember(cardImage) { mutableStateOf(true) }
    val showImage = cardImage != null && imageOk
    // The design picked in Sports settings. Gradient (the default) is the v8.3 card, untouched; the others draw their own
    // background and place the crests by their own values (MuiCardMath.kt). Games without two crests keep the gradient.
    val style = CardStyles.current
    val look = CardLook.cfg(style)
    val cw = cardWidth
    val ch = cardHeight
    val liveMinute = if (showScore && ev.state == GameState.LIVE && !hideScores && ev.source != EventSource.GUIDE) {
        ev.status?.trim()?.takeIf { it.isNotEmpty() && !it.equals("LIVE", ignoreCase = true) }
    } else null
    val centreText = if (showScore && two) {
        when {
            ev.state == GameState.LIVE && ev.hasScore && !hideScores -> "${sides[0].score} – ${sides[1].score}"
            ev.state == GameState.PRE && ev.hasTime -> if (showPreTime) startLabel(ev, use24h) else null
            ev.state == GameState.LIVE -> null
            ev.hasScore && !hideScores -> "${sides[0].score} – ${sides[1].score}"
            ev.hasTime -> if (showPreTime) startLabel(ev, use24h) else null
            else -> null
        }
    } else null
    val scoreLayout = showScore && (showPreTime || centreText != null || liveMinute != null)
        Box(
            Modifier.fillMaxSize().clip(RoundedCornerShape(CARD_R)).background(Mui.Raised)
                .let { if (!crests) it.sportsGradient(c1, c2) else it }
        ) {
            if (crests && !showImage) MatchCardArt(style, c1, c2, sides[0].team, sides[1].team, Modifier.fillMaxSize())
            if (showImage && cardImage != null) {
                val ctx = LocalContext.current
                coil3.compose.SubcomposeAsyncImage(
                    model = remember(cardImage) { artRequest(ctx, cardImage, 640, 360) },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    // A tall poster is cropped from the top, where its title usually is.
                    alignment = if (cardImage == art?.poster) Alignment.TopCenter else Alignment.Center,
                    modifier = Modifier.fillMaxSize(),
                    loading = { MuiShimmer(rememberShimmerPhase(), Modifier.fillMaxSize(), RoundedCornerShape(CARD_R)) },
                    onError = { imageOk = false },
                    error = {},
                )
                // A soft shade at the top keeps the LIVE tag and the league mark readable on any picture.
                Box(Modifier.fillMaxWidth().height(58.dp).align(Alignment.TopCenter).background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent))))
            } else if (meshGlow && ModernPrefs.cardGradient && ModernPrefs.scaleOn) MeshGlow(c1, c2)
            if (watching) {
                PlayerCardStatusPill(
                    isWatching = true,
                    pulseAlpha = pulseAlpha,
                    modifier = Modifier.align(Alignment.TopStart).padding(ch * 0.065f),
                )
            } else if (ev.state == GameState.LIVE) {
                PlayerCardStatusPill(
                    isWatching = false,
                    pulseAlpha = pulseAlpha,
                    modifier = Modifier.align(Alignment.TopStart).padding(ch * 0.065f),
                )
            }
            if (reminded) Icon(Icons.Filled.NotificationsActive, null, tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(ch * 0.07f).size(ch * 0.14f))
            // The league mark: symbol-only match-card PNG, centred 17% down, 19% of the card's height.
            val markDensity = LocalDensity.current
            val markSize = with(markDensity) { (ch * 0.19f).roundToPx().coerceAtLeast(1).toDp() }
            val markOffsetY = with(markDensity) { (ch * 0.17f - markSize / 2f).roundToPx().toDp() }
            val markMod = Modifier.align(Alignment.TopCenter).offset(y = markOffsetY)
            if (league != null && SportsMatchMarks.hasSpec(league.id)) {
                MatchCardLeagueMark(league, logo, markSize, markMod)
            } else if (logo != null) {
                MuiLeagueMark(logo, markSize, markMod, fallbackText = league?.short)
            } else if (league != null) {
                MuiText(league.short, size = 13, weight = FontWeight.Black, modifier = Modifier.align(Alignment.TopCenter).offset(y = ch * 0.17f - 9.dp))
            }
            if (showImage) Unit
            else if (crests) {
                val crest = if (scoreLayout) ch * 0.48f else ch * look.crest.toFloat()
                val spread = if (scoreLayout) 0.34f else look.cgap.toFloat() * 0.5f
                val crestY = if (scoreLayout) ch * 0.58f else ch * 0.555f
                val shade = look.halo.toFloat()
                if (centreText != null || liveMinute != null) {
                    // 6 dp clear of each crest, whatever the text.
                    val lane = (cw * (spread * 2f) - crest - 12.dp).coerceAtLeast(36.dp)
                    val density = LocalDensity.current
                    val bigSp = with(density) { (ch * 0.23f).toSp() }.value.toInt()
                    val smallSp = with(density) { (ch * 0.10f).toSp() }.value.toInt().coerceAtLeast(11)
                    Box(
                        Modifier.align(Alignment.TopCenter).offset(y = crestY - ch * 0.21f).width(lane).height(ch * 0.42f),
                        contentAlignment = Alignment.Center,
                    ) {
                        MuiMatchCardCentreContent(centreText, liveMinute, lane, bigSp, smallSp)
                    }
                }
                Box(Modifier.align(Alignment.TopStart).offset(x = cw * (0.5f - spread) - crest / 2f, y = crestY - crest / 2f)) { MuiTeamLogo(sides[0].team, crest, halo = true, haloAlpha = shade, ignorePause = ignorePause) }
                Box(Modifier.align(Alignment.TopStart).offset(x = cw * (0.5f + spread) - crest / 2f, y = crestY - crest / 2f)) { MuiTeamLogo(sides[1].team, crest, halo = true, haloAlpha = shade, ignorePause = ignorePause) }
            } else {
                Column(Modifier.fillMaxSize().padding(horizontal = 18.dp).padding(top = if (watching) 36.dp else 34.dp), verticalArrangement = Arrangement.Center) {
                    if (two) {
                        MuiText(sides[0].team.name, size = 20, weight = FontWeight.Bold, maxLines = 1)
                        if (centreText != null) {
                            MuiText(centreText, size = 14, weight = FontWeight.Bold)
                        } else if (!scoreLayout) {
                            MuiText(vsWord, size = 14, color = Color(0xFFE6E8EC))
                        }
                        MuiText(sides[1].team.name, size = 20, weight = FontWeight.Bold, maxLines = 1)
                    } else {
                        MuiText(ev.title, size = 22, weight = FontWeight.Bold, maxLines = 2)
                        if (!ev.subtitle.isNullOrBlank()) MuiText(ev.subtitle, size = 15, color = Color(0xFFE6E8EC))
                    }
                    if (liveMinute != null) {
                        Spacer(Modifier.height(4.dp))
                        MuiText(liveMinute, size = 12, weight = FontWeight.SemiBold, color = Color(0xFFE6E8EC))
                    }
                }
            }
        }
}

/** A soft, faded pool of shade centred behind the text (no offset, no hard edge, no per-frame blur). */
private fun Modifier.softTextShade(): Modifier = drawWithCache {
    val centre = Offset(size.width / 2f, size.height / 2f)
    val r = (size.height * 0.8f).coerceAtLeast(1f)
    val brush = Brush.radialGradient(
        listOf(Color.Black.copy(alpha = 0.42f), Color.Black.copy(alpha = 0.18f), Color.Transparent),
        center = centre, radius = r,
    )
    onDrawBehind {
        scale(scaleX = (size.width * 0.8f / r).coerceAtLeast(1f), scaleY = 1f, pivot = centre) { drawCircle(brush, r, centre) }
    }
}

/** Shrinks text that would be wider than [max] instead of letting it reach the crests. */
private fun Modifier.shrinkToWidth(max: Dp): Modifier = layout { measurable, _ ->
    val p = measurable.measure(androidx.compose.ui.unit.Constraints())
    val maxPx = max.roundToPx()
    val w = minOf(p.width, maxPx)
    val k = if (p.width > maxPx) maxPx.toFloat() / p.width else 1f
    layout(w, p.height) { p.placeWithLayer((w - p.width) / 2, 0) { scaleX = k; scaleY = k } }
}

/**
 * A game as the design's card: both team colours blended across (taken from the crests), the white
 * league mark on top, both crests, a LIVE tag while it is on; the name and the date / time sit
 * under the card. The card in focus gets an accent outline and a glow. [channelName] is not shown.
 */
@Composable
internal fun MuiMatchCard(
    ev: SportsEvent,
    now: Long,
    use24h: Boolean,
    hideScores: Boolean,
    channelName: String?,
    modifier: Modifier = Modifier,
    reminded: Boolean = false,
    dateLabel: String? = null,
    showScore: Boolean = false,
    showPreTime: Boolean = true,
    ignorePause: Boolean = false,
    allowArt: Boolean = true,
    manualFocused: Boolean? = null,
    watching: Boolean = false,
    pulseAlpha: State<Float>? = null,
    cardWidth: Dp = CARD_W,
    cardHeight: Dp = CARD_H,
    slotHeight: Dp? = null,
    onClick: () -> Unit,
) {
    val league = SportsCatalog.league(ev.leagueId)
    val sport = league?.sport ?: Sport.OTHER
    val sides = ev.ordered(sport)
    val two = sides.size == 2
    val vsWord = stringResource(R.string.mui_sports_vs)
    val atWord = stringResource(R.string.mui_sports_at)
    val caption = if (two) "${sides[0].team.name} ${if (sport.homeFirst) vsWord else atWord} ${sides[1].team.name}" else ev.title
    // Games on another day than today say which day ("Sat 6 Dec · 8:00 PM"), so a card is never just a bare time
    // that could belong to any date. Fight cards at midnight have no real time: they show the date alone.
    val dayFmt = CARD_DAY_FMT
    val sameDay = remember(now / 3_600_000L, ev.startMs) {
        val dayStart = dayStartMs(now)
        ev.startMs >= dayStart && ev.startMs < dayStart + 24 * 3_600_000L
    }
    val time = dateLabel ?: when {
        ev.state == GameState.LIVE -> startLabel(ev, use24h)
        ev.hasTime && isMidnight(ev.startMs) && sport == Sport.FIGHTING -> dayFmt.format(Date(ev.startMs))
        !sameDay -> dayFmt.format(Date(ev.startMs)) + (if (ev.hasTime) " · " + startLabel(ev, use24h) else "")
        else -> startLabel(ev, use24h)
    }
    val face = MatchFace(ev, use24h, hideScores, showScore, showPreTime, ignorePause, allowArt, reminded, watching, cardWidth, cardHeight)
    var cardFocused by remember { mutableStateOf(false) }
    val isExpanded = manualFocused ?: cardFocused
    val focusScaleSpec = remember(ModernPrefs.animationsOn) {
        if (ModernPrefs.animationsOn) tween<Float>(CARD_EXPAND_MS, easing = CardExpandEasing) else snap()
    }
    val focusScale by animateFloatAsState(if (isExpanded) 1.08f else 1f, focusScaleSpec, label = "matchCardScale")
    val cardBox: @Composable (Modifier) -> Unit = { boxMod ->
        val scaledMod = boxMod
            .zIndex(if (isExpanded) 1f else 0f)
            .graphicsLayer { scaleX = focusScale; scaleY = focusScale }
        if (manualFocused == null) {
            Box(scaledMod.onFocusChanged { cardFocused = it.hasFocus }) {
            MuiFocusBox(Modifier.fillMaxSize(), shape = RoundedCornerShape(CARD_R), scale = 1f, glow = true, onClick = onClick) { focused ->
                MatchCardFace(face, pulseAlpha, meshGlow = focused)
            }
            }
        } else {
            val ringColor = Mui.accent
            val interaction = remember { MutableInteractionSource() }
            Box(
                scaledMod
                    .drawBehind {
                        if (manualFocused) {
                            val r = CARD_R.toPx()
                            val gap = 1.dp.toPx()
                            val baseW = 3.dp.toPx() + gap
                            for (i in 1..6) {
                                val off = baseW + i * 2.6.dp.toPx()
                                drawRoundRect(
                                    color = ringColor.copy(alpha = 0.115f * (1f - (i - 1) / 6f)),
                                    topLeft = Offset(-off, -off),
                                    size = Size(size.width + off * 2f, size.height + off * 2f),
                                    cornerRadius = CornerRadius(r + off),
                                    style = Stroke(2.8.dp.toPx()),
                                )
                            }
                        }
                    }
                    .drawWithContent {
                        drawContent()
                        if (manualFocused) {
                            val r = CARD_R.toPx()
                            val g = 1.dp.toPx()
                            val sw = 2.5.dp.toPx()
                            val off = g + sw / 2f
                            drawRoundRect(
                                color = Color(0xFF0D0D0D),
                                topLeft = Offset(-g / 2f, -g / 2f),
                                size = Size(size.width + g, size.height + g),
                                cornerRadius = CornerRadius(r + g / 2f),
                                style = Stroke(g),
                            )
                            drawRoundRect(
                                color = ringColor,
                                topLeft = Offset(-off, -off),
                                size = Size(size.width + off * 2f, size.height + off * 2f),
                                cornerRadius = CornerRadius(r + off),
                                style = Stroke(sw),
                            )
                        }
                    }
                    .focusProperties { canFocus = false }
                    .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            ) {
                MatchCardFace(face, pulseAlpha, meshGlow = false)
            }
        }
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (slotHeight != null) {
            Box(Modifier.fillMaxWidth().height(slotHeight), contentAlignment = Alignment.Center) {
                cardBox(Modifier.fillMaxWidth().height(cardHeight))
            }
        } else {
            cardBox(Modifier.fillMaxWidth().height(cardHeight))
        }
        // Grows with the card: the same scale, moved down by as much as the card's bottom edge moved.
        Column(
            Modifier.fillMaxWidth().graphicsLayer {
                scaleX = focusScale
                scaleY = focusScale
                transformOrigin = TransformOrigin(0.5f, 0f)
                translationY = cardHeight.toPx() * (focusScale - 1f) / 2f
            },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MuiText(caption, size = 19, strong = true, modifier = Modifier.padding(top = 10.dp), maxLines = 1)
            MuiText(time, size = 15, color = Mui.Dim, modifier = Modifier.padding(top = 2.dp), maxLines = 1)
        }
    }
}

internal fun artRequest(ctx: android.content.Context, url: String, width: Int, height: Int): coil3.request.ImageRequest {
    // Prioritize performance: posters and backdrops decode at the profile caps, not full size.
    val profile = com.nuvio.tv.livetv.data.PerformanceModeController.profile.value
    val (w, h) = if (!profile.prioritized) width to height else {
        val maxW = if (height > width) profile.posterMaxWidthPx else profile.backdropMaxWidthPx
        val maxH = if (height > width) profile.posterMaxHeightPx else profile.backdropMaxHeightPx
        val scale = minOf(maxW.toFloat() / width, maxH.toFloat() / height, 1f)
        (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
    }
    return coil3.request.ImageRequest.Builder(ctx).data(url).size(width = w, height = h).build()
}

/**
 * The TheSportsDB poster and fanart for an event that gets one (UFC, tennis, golf, racing, shows), or null.
 * Starts from what is already cached, so a card seen before draws its picture at once.
 */
@Composable
internal fun rememberEventArt(ev: SportsEvent, league: League?): EventArt? {
    // Pictures off: no artwork lookups at all; cards keep their crest/gradient look.
    val pictures by com.nuvio.tv.livetv.data.PerformanceModeController.showPictures.collectAsStateWithLifecycle()
    if (!pictures) return null
    val ctx = LocalContext.current
    val art by produceState<EventArt?>(
        if (SportsPosters.wants(ev, league)) SportsPosters.peek(ev) else null,
        ev.leagueId, ev.id,
    ) {
        if (SportsPosters.wants(ev, league)) SportsPosters.artFor(ctx, ev, league)?.let { value = it }
    }
    return art
}

/** The drawer's picture for an event with no crests: the fanart across the top, the poster as an inset when both exist. */
@Composable
private fun EventHero(art: EventArt?) {
    val back = art?.backdrop
    val poster = art?.poster
    var backOk by remember(back) { mutableStateOf(true) }
    var posterOk by remember(poster) { mutableStateOf(true) }
    val showBack = back != null && backOk
    val showPoster = poster != null && posterOk && poster != back
    if (!showBack && !showPoster) return
    val ctx = LocalContext.current
    Box(Modifier.fillMaxWidth().height(176.dp).clip(RoundedCornerShape(22.dp)).background(Mui.Raised)) {
        if (showBack && back != null) {
            var backLoading by remember(back) { mutableStateOf(false) }
            coil3.compose.AsyncImage(
                model = remember(back) { artRequest(ctx, back, 1000, 400) },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onState = { backLoading = it is coil3.compose.AsyncImagePainter.State.Loading; if (it is coil3.compose.AsyncImagePainter.State.Error) backOk = false },
            )
            if (backLoading) MuiShimmer(rememberShimmerPhase(), Modifier.fillMaxSize(), RoundedCornerShape(22.dp))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000)))))
        }
        if (showPoster && poster != null) {
            AsyncImage(
                model = remember(poster) { artRequest(ctx, poster, 300, 450) },
                contentDescription = null,
                contentScale = if (showBack) ContentScale.Crop else ContentScale.Fit,
                modifier = if (showBack) {
                    Modifier.align(Alignment.CenterStart).padding(12.dp).fillMaxHeight().aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp))
                } else {
                    Modifier.align(Alignment.Center).fillMaxHeight().padding(8.dp)
                },
                onError = { posterOk = false },
            )
        }
    }
}

/** The optional animated glow behind the focused card: two soft colour spots drifting. Drawn only for the card in focus. */
@Composable
private fun MeshGlow(c1: Color, c2: Color) {
    val t = rememberInfiniteTransition(label = "mesh")
    val p by t.animateFloat(0f, 1f, infiniteRepeatable(tween(5200, easing = LinearEasing), RepeatMode.Reverse), label = "meshP")
    Box(
        Modifier.fillMaxSize().drawWithCache {
            // Two brushes made once per size and moved, instead of two new ones every frame.
            val r = size.width * 0.55f
            val glowA = Brush.radialGradient(listOf(c1.copy(alpha = 0.38f), Color.Transparent), center = Offset.Zero, radius = r)
            val glowB = Brush.radialGradient(listOf(c2.copy(alpha = 0.38f), Color.Transparent), center = Offset.Zero, radius = r)
            onDrawBehind {
                translate(size.width * (0.15f + 0.3f * p), size.height * (0.25f + 0.2f * p)) { drawCircle(glowA, r, Offset.Zero) }
                translate(size.width * (0.85f - 0.3f * p), size.height * (0.75f - 0.2f * p)) { drawCircle(glowB, r, Offset.Zero) }
            }
        }
    )
}

// ------------------------------------------------------------------ the game drawer

@Composable
private fun StatusChip(text: String, color: Color) {
    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.18f)).padding(horizontal = 9.dp, vertical = 2.dp)) {
        MuiText(text, size = 14, weight = FontWeight.Bold, color = color)
    }
}

/** Left (the key toward the side where the buttons wait) moves the focus to [target] instead of nowhere. */
private fun Modifier.jumpLeftTo(target: FocusRequester): Modifier = this.onPreviewKeyEvent { e ->
    if (e.key == Key.DirectionLeft) {
        if (e.type == KeyEventType.KeyDown) runCatching { target.requestFocus() }
        true
    } else false
}

/** Probe statuses that replace the row's detail line with the check's own wording (classic parity). */
private val MUI_PROBE_PROBLEMS = setOf(
    SportsProbeStatus.UNAVAILABLE,
    SportsProbeStatus.UNVERIFIED,
    SportsProbeStatus.PROTECTED,
)

/**
 * The probe status wording for a channel row ("Unavailable · Timed out · 2m ago") and its colour.
 * The pure formatting half of the classic SportsProbeStatusLine, kept here so Mui renders it with
 * MuiText and never imports SportsLook or LiveText; the classic line formats the same words.
 */
@Composable
private fun muiProbeStatusText(result: SportsProbeResult?, now: Long): Pair<String, Color> {
    val color = when (result?.status) {
        SportsProbeStatus.WORKING -> Color(0xFF5FD38D)
        SportsProbeStatus.UNAVAILABLE -> Color(0xFFFF9B95)
        SportsProbeStatus.UNVERIFIED, SportsProbeStatus.PROTECTED -> Color(0xFFF0C36A)
        else -> Mui.Dim
    }
    val status = when (result?.status) {
        SportsProbeStatus.QUEUED -> stringResource(R.string.mui_sports_probe_waiting)
        SportsProbeStatus.CHECKING -> stringResource(R.string.mui_sports_probe_checking)
        SportsProbeStatus.WORKING -> if (result?.playbackVerified == true) {
            stringResource(R.string.mui_sports_probe_playing)
        } else {
            stringResource(R.string.mui_sports_probe_working)
        }
        SportsProbeStatus.UNAVAILABLE -> stringResource(R.string.mui_sports_probe_unavailable)
        SportsProbeStatus.UNVERIFIED -> stringResource(R.string.mui_sports_probe_unverified)
        SportsProbeStatus.PROTECTED -> stringResource(R.string.mui_sports_probe_protected)
        SportsProbeStatus.DEFERRED -> stringResource(R.string.mui_sports_probe_on_hold).takeUnless { result.waitingForAccount }
        null -> stringResource(R.string.mui_sports_probe_not_checked)
    }
    val unknownSize = stringResource(R.string.mui_sports_probe_size_unknown)
        .takeIf { result?.status == SportsProbeStatus.WORKING && result.height <= 0 }
    val check = result?.takeUnless { it.playbackVerified }
    val detail = check?.detail?.takeIf(String::isNotBlank)
    val age = check?.checkedAtMs?.takeIf { it > 0 }?.let {
        val seconds = (now - it).coerceAtLeast(0) / 1_000
        when {
            seconds < 60 -> null
            seconds < 3_600 -> stringResource(R.string.mui_sports_age_minutes, (seconds / 60).toInt())
            else -> stringResource(R.string.mui_sports_age_hours, (seconds / 3_600).toInt())
        }
    }
    return listOfNotNull(status, unknownSize, detail, age).joinToString(" · ") to color
}

@Composable
private fun localizedZoneLabel(label: String): String = when (label) {
    "Champions League" -> stringResource(R.string.mui_zone_champions_league)
    "Champions League Qual." -> stringResource(R.string.mui_zone_champions_league_qual)
    "Europa League" -> stringResource(R.string.mui_zone_europa_league)
    "Conference League" -> stringResource(R.string.mui_zone_conference_league)
    "Conference League (League Cup winner)" -> stringResource(R.string.mui_zone_conference_league_cup)
    "Conference League Play-off" -> stringResource(R.string.mui_zone_conference_playoff)
    "Relegation" -> stringResource(R.string.mui_zone_relegation)
    "Relegation Play-off" -> stringResource(R.string.mui_zone_relegation_playoff)
    "Championship Round (UCL/UEL)" -> stringResource(R.string.mui_zone_championship_round)
    "Relegation Round" -> stringResource(R.string.mui_zone_relegation_round)
    "Round of 16" -> stringResource(R.string.mui_zone_round_of_16)
    "Knockout Play-off" -> stringResource(R.string.mui_zone_knockout_playoff)
    "Eliminated" -> stringResource(R.string.mui_zone_eliminated)
    "CAF Champions League" -> stringResource(R.string.mui_zone_caf_cl)
    "CAF Confederation Cup" -> stringResource(R.string.mui_zone_caf_confed)
    "Copa Libertadores" -> stringResource(R.string.mui_zone_libertadores)
    "Libertadores Qual." -> stringResource(R.string.mui_zone_libertadores_qual)
    "Copa Sudamericana" -> stringResource(R.string.mui_zone_sudamericana)
    "CONCACAF / Play-offs" -> stringResource(R.string.mui_zone_concacaf_playoffs)
    "Play-In Round" -> stringResource(R.string.mui_zone_play_in)
    "MLS Cup Play-offs" -> stringResource(R.string.mui_zone_mls_playoffs)
    "Wild Card" -> stringResource(R.string.mui_zone_wild_card)
    "AFC Champions League Elite" -> stringResource(R.string.mui_zone_afc_cl_elite)
    "AFC Champions League Two" -> stringResource(R.string.mui_zone_afc_cl_two)
    "CONCACAF Champions Cup" -> stringResource(R.string.mui_zone_concacaf_cc)
    "Play-offs" -> stringResource(R.string.mui_zone_playoffs)
    "OFC Champions League" -> stringResource(R.string.mui_zone_ofc_cl)
    "Promotion" -> stringResource(R.string.mui_zone_promotion)
    "Promotion play-offs" -> stringResource(R.string.mui_zone_promotion_playoffs)
    "Finals Semi-Finals / ACL" -> stringResource(R.string.mui_zone_finals_semis)
    "Finals Elimination" -> stringResource(R.string.mui_zone_finals_elim)
    else -> label
}

/**
 * A picture-quality badge on a channel row (4K / FHD / HD / SD, or a frame rate): solid when the
 * value was measured on the stream, a dashed outline when it is only guessed from the channel's
 * name or a saved value. The classic QualityBadge's colours, in Mui text.
 */
@Composable
private fun MuiQualityChip(text: String, measured: Boolean) {
    val shape = RoundedCornerShape(5.dp)
    // fill: the solid badge's colour; ink: its text; line: the dashed outline and text when guessed.
    val (fill, ink, line) = when (text) {
        "4K" -> Triple(Mui.accent, Mui.onAccent, Mui.accent)
        "FHD" -> Triple(Color(0xFFE6E9F0), Color(0xFF141821), Color(0xFFE6E9F0))
        "HD" -> Triple(Color.White.copy(alpha = 0.24f), Color.White, Color.White.copy(alpha = 0.7f))
        else -> Triple(null, Color(0xFFC9CCD6), Color.White.copy(alpha = 0.45f))
    }
    val base = Modifier.clip(shape)
    val look = when {
        measured && fill != null -> base.background(fill)
        measured -> base.border(1.dp, Color.White.copy(alpha = 0.35f), shape)
        else -> base.drawBehind {
            val w = 1.dp.toPx()
            drawRoundRect(
                color = line,
                topLeft = Offset(w / 2, w / 2),
                size = Size(size.width - w, size.height - w),
                cornerRadius = CornerRadius(5.dp.toPx()),
                style = Stroke(width = w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx())))
            )
        }
    }
    MuiText(
        text,
        modifier = look.padding(horizontal = 6.dp, vertical = 2.dp),
        color = if (measured || fill == null) ink else line.copy(alpha = 1f),
        size = 12, weight = FontWeight.Black,
    )
}

/** One channel (or replay) that shows the game: logo tile, name, one line of detail, and a round play button. */
@Composable
internal fun ChannelPlayRow(
    m: ChannelMatch, tag: String?, tagColor: Color, requester: FocusRequester?, modifier: Modifier = Modifier,
    /** Observed stream health for this exact source; shown only while [showProbe]. */
    probe: SportsProbeResult? = null,
    showProbe: Boolean = false,
    /** A reordered, keyed row keeps its focus and scrolls with its channel rather than its old slot. */
    probePosition: Int? = null,
    /** The best picture of this game's channels: a small BEST beside the name. */
    best: Boolean = false,
    /** Picked, waiting for the channel check to let go of the provider: shows STARTING. */
    starting: Boolean = false,
    now: Long = 0L,
    onClick: () -> Unit,
) {
    val bringIntoView = remember { BringIntoViewRequester() }
    val check = probe.takeIf { showProbe }
    // Problems and account holds replace the detail line. Working checks need no extra line.
    val problem = check != null && check.status in MUI_PROBE_PROBLEMS
    val down = check?.status == SportsProbeStatus.UNAVAILABLE
    val quality = remember(m.channel.name, m.channel.sourceId, m.quality, showProbe, probe) {
        sportsRowQuality(m, check)
    }
    MuiFocusBox(Modifier.fillMaxWidth().bringIntoViewRequester(bringIntoView).then(modifier), shape = RoundedCornerShape(20.dp), scale = 1f, ring = false, requester = requester, onClick = onClick, fill = Mui.Raised) { focused ->
        LaunchedEffect(showProbe, probePosition, focused) {
            if (showProbe && probePosition != null && focused) {
                withFrameNanos { }
                bringIntoView.bringIntoView()
            }
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Mui.Raised.copy(alpha = 0.6f))
                .graphicsLayer { alpha = if (down && !focused) 0.6f else 1f }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MuiLogo(m.channel.logo, 46.dp, name = m.channel.name)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MuiText(m.channel.name, Modifier.weight(1f, fill = false), size = 19, weight = FontWeight.Bold)
                    if (starting) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(Mui.accent).padding(horizontal = 8.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) { MuiText(stringResource(R.string.mui_sports_starting), size = 11, weight = FontWeight.Black, color = Mui.onAccent) }
                    }
                    if (best && !down) {
                        Spacer(Modifier.width(8.dp))
                        MuiText(stringResource(R.string.mui_sports_best), size = 12, weight = FontWeight.Black, color = Mui.accent)
                    }
                }
                if (problem || check?.waitingForAccount == true) {
                    val (text, color) = muiProbeStatusText(check, now)
                    MuiText(text, size = 14, weight = FontWeight.SemiBold, color = color)
                } else {
                    // The quality chips carry the picture size now; the saved quality text stays
                    // only when there is no chip to show it.
                    val qualityText = if (quality?.tier == null && quality?.rateBadge == null) m.quality else null
                    val detail = listOfNotNull(tag, qualityText).joinToString(" · ")
                    if (detail.isNotEmpty()) MuiText(detail, size = 14, weight = FontWeight.SemiBold, color = if (tag != null) tagColor else Mui.Dim)
                }
            }
            quality?.let { q ->
                if (q.tier != null || q.rateBadge != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        q.tier?.let { MuiQualityChip(it, q.sizeMeasured) }
                        q.rateBadge?.let { MuiQualityChip(it, q.rateMeasured) }
                    }
                    Spacer(Modifier.width(10.dp))
                }
            }
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(if (focused) Mui.accent else Mui.Track),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.PlayArrow, null, tint = if (focused) Mui.onAccent else Mui.Text, modifier = Modifier.size(24.dp)) }
        }
    }
}

@Composable
private fun MuiMatchDrawer(
    vm: SportsViewModel,
    ev: SportsEvent,
    now: Long,
    use24h: Boolean,
    hideScores: Boolean,
    suspended: Boolean = false,
    onFix: () -> Unit = {},
    onClose: () -> Unit,
    onWatch: (ChannelMatch) -> Unit,
    onWatchHighlight: (ChannelMatch) -> Unit,
    onFollowTeam: (TeamInfo, String) -> Unit,
) {
    val matches by vm.matches.collectAsStateWithLifecycle()
    val vod by vm.repo.vodMatches.collectAsStateWithLifecycle()
    val vids by vm.repo.videoMatches.collectAsStateWithLifecycle()
    val follows by vm.follows.collectAsStateWithLifecycle()
    val sportsSettings by vm.settings.collectAsStateWithLifecycle()
    // The probe lease's lifecycle, mirrored from the classic game page: checks run only while the
    // drawer is resumed and in front, and picking a channel waits for the check to let go of the
    // provider first (the row says STARTING meanwhile).
    val lifecycleOwner = LocalLifecycleOwner.current
    val playScope = rememberCoroutineScope()
    val latestEventId = rememberUpdatedState(ev.id)
    val gameIsClosing = remember(ev.id) { mutableStateOf(false) }
    var pendingPlay by remember(ev.id) { mutableStateOf<Job?>(null) }
    fun leaveGame(action: () -> Unit) {
        gameIsClosing.value = true
        pendingPlay?.cancel()
        vm.closeChannelChecks(ev.id)
        action()
    }
    var startingKey by remember(ev.id) { mutableStateOf<String?>(null) }
    fun playAfterChecks(startKey: String? = null, action: () -> Unit) {
        pendingPlay?.cancel()
        startingKey = startKey
        pendingPlay = playScope.launch {
            try {
                vm.stopChannelChecksForPlayback()
                coroutineContext.ensureActive()
                if (!gameIsClosing.value && latestEventId.value == ev.id &&
                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) action()
            } finally {
                if (startingKey == startKey) startingKey = null
            }
        }
    }
    DisposableEffect(ev.id) {
        vm.repo.openGame(ev)
        onDispose { gameIsClosing.value = true; pendingPlay?.cancel(); vm.repo.closeGame(ev.id) }
    }
    val league = SportsCatalog.league(ev.leagueId)
    val sport = league?.sport ?: Sport.OTHER
    val sides = ev.ordered(sport)
    val two = sides.size == 2
    val live = matches[ev.id].orEmpty().sortedByDescending { it.score }
    val replays = (vod[ev.id].orEmpty() + vids[ev.id].orEmpty())
    val best = live.firstOrNull()
    // Stream-health checks on this game's channels (the classic game page's probe wiring): every
    // feed keeps its own row, ordered by health and picture before the dozen shown are taken.
    val channelChecks by vm.channelChecks.collectAsStateWithLifecycle()
    val checksPaused by vm.probeBlockedByPlayback.collectAsStateWithLifecycle()
    val rechecking by vm.recheckingChannels.collectAsStateWithLifecycle()
    val channelSort by vm.repo.channelOrder.collectAsStateWithLifecycle()
    var manuallyChecked by remember(ev.id) { mutableStateOf(false) }
    val showChecks = sportsSettings.autoCheckChannels || manuallyChecked
    val shownRows = remember(live) { live.map { listOf(it) } }
    // Each actual provider/copy is playable. Verified working sources lead, unavailable ones trail.
    val displayRows = remember(shownRows, showChecks, sportsSettings.bestChannelFirst, channelChecks, channelSort) {
        sportsGameChannelRows(shownRows, channelChecks, showChecks, sportsSettings.bestChannelFirst, channelSort)
    }
    // BEST: the working channel with the biggest, smoothest picture, when the list's channels differ.
    val bestKey = remember(displayRows, channelChecks, showChecks) {
        bestChannelKey(displayRows.map { it[0] }, channelChecks.takeIf { showChecks })
    }
    val probeChannels = remember(shownRows) { shownRows.flatten().map { it.channel }.distinctBy { it.key } }
    val shownChannels = displayRows.take(12)
    val channelListState = remember(ev.id) { LazyListState() }
    val recheckButton = probeChannels.isNotEmpty() && (ev.state == GameState.PRE || ev.state == GameState.LIVE)
    val canRecheck = recheckButton && !rechecking && probeChannels.any { channelChecks[it.key].needsRecheck() }
    val recheckUnavailable = stringResource(R.string.iptv_sports_recheck_unavailable)
    val reminded = follows.reminders.any { it.eventId == ev.id }
    val art = rememberEventArt(ev, league)
    val st by produceState<Standings?>(null, league?.id) { value = league?.let { runCatching { vm.repo.standings(it.id) }.getOrNull() } }
    val tableLine = remember(st, ev.id) {
        val t = st
        if (t == null || !two) null else {
            val rows = t.groups.flatMap { it.rows }
            val key = t.columns.lastOrNull()?.key
            sides.mapNotNull { sd -> rows.firstOrNull { it.name == sd.team.name || it.shortName == sd.team.name }?.let { r -> "${r.pos} ${r.shortName.ifBlank { r.name }}" + (key?.let { k -> r.values[k]?.let { v -> " $v" } } ?: "") } }
                .takeIf { it.size == 2 }?.joinToString(" · ")
        }
    }

    BackHandler { leaveGame(onClose) }
    // Focus always lands inside the drawer: on its first button (Remind me for an upcoming game, even when none of
    // your channels carry it), else on the first channel row, else on a Follow button. Tried again for a moment because
    // the list items are composed a frame or two after the drawer opens, and again when the channel rows arrive.
    val first = remember { FocusRequester() }
    val followReq = remember { FocusRequester() }
    val panelReq = remember { FocusRequester() }
    var panelFocused by remember { mutableStateOf(false) }
    // A button or row inside has the focus, not just the panel around them.
    var insideFocused by remember { mutableStateOf(false) }
    var backPressed by remember { mutableStateOf(false) }
    var recordOpen by remember { mutableStateOf(false) }
    val focusSuspended = suspended || recordOpen
    val focusManager = LocalFocusManager.current
    LaunchedEffect(focusSuspended) {
        // Evict focus immediately so stacked overlays (Fix channel, Pin competitions, Record) can grab it cleanly.
        if (focusSuspended) focusManager.clearFocus(force = true)
    }
    val upcomingFirst = ev.state == GameState.PRE
    val hasRows = if (ev.state == GameState.POST) replays.isNotEmpty() else live.isNotEmpty()
    // Until focus really is inside the panel (watched through onFocusChanged, never guessed from a return value, because
    // requestFocus on a button that is not composed yet fails quietly), keep asking the first button that can take it:
    // Remind me (upcoming), the first channel row, then the first Follow button (a live game nobody broadcasts for you).
    // After a short while the panel itself takes focus, so the Sports menu behind can never be driven.
    // The watch never stops while the drawer is open: focus is lost again whenever the button that had it leaves the screen
    // (the channel list loads or re-sorts under the cursor, a row is replaced, a reminder toggles), and Compose then hands it
    // to the first thing on the page behind, the Sports menu. Each time that happens the loop below runs again.
    LaunchedEffect(ev.id, upcomingFirst, hasRows, two, focusSuspended) {
        if (focusSuspended) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { insideFocused }.collectLatest { inside ->
            if (inside) return@collectLatest
            var tries = 0
            while (tries < 80 && !insideFocused) {
                delay(if (tries == 0) 40L else 50L)
                val target = if (upcomingFirst || hasRows) first else if (two) followReq else panelReq
                runCatching { target.requestFocus() }
                // The panel only holds the focus while nothing inside can: it never takes it back from a button.
                if (tries >= 6 && !panelFocused) runCatching { panelReq.requestFocus() }
                tries++
            }
        }
    }
    // The drawer simply appears: no slide to wait for.
    val slide = remember { Animatable(0f) }

    // "Follow <team>" buttons at the bottom: Left from the last channel row goes to them (followReq, above).
    // Checks pause while a menu or dialog sits over the drawer (the team picker, Fix channel, the
    // record dialog): the lease closes, and reopens when the drawer is in front again.
    val probeSuspended = focusSuspended
    val latestProbeChannels = rememberUpdatedState(probeChannels)
    DisposableEffect(lifecycleOwner, ev.id, sportsSettings.autoCheckChannels, ev.state, probeSuspended) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> if (!probeSuspended && !gameIsClosing.value && ev.state != GameState.POST) {
                    vm.openChannelChecks(ev.id, latestProbeChannels.value, sportsSettings.autoCheckChannels)
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> {
                    pendingPlay?.cancel()
                    vm.closeChannelChecks(ev.id)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            vm.closeChannelChecks(ev.id)
        }
    }
    // Candidate changes update the same lease; they must not undo a playback handoff's stop.
    LaunchedEffect(lifecycleOwner, ev.id, probeChannels, sportsSettings.autoCheckChannels, ev.state, probeSuspended) {
        if (!probeSuspended && !gameIsClosing.value && ev.state != GameState.POST &&
            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            vm.openChannelChecks(ev.id, probeChannels, sportsSettings.autoCheckChannels)
        }
    }
    // The channels on screen are checked first.
    LaunchedEffect(lifecycleOwner, ev.id, displayRows, showChecks, ev.state, channelListState, probeSuspended) {
        if (probeSuspended || !showChecks || ev.state == GameState.POST) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val channelKeys = displayRows.flatten().mapTo(HashSet()) { it.channel.key }
            snapshotFlow {
                channelListState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.filter { it in channelKeys }
            }.distinctUntilChanged().collect { vm.prioritizeChannelChecks(it) }
        }
    }
    MuiScale {
    Box(Modifier.fillMaxSize().background(Mui.Veil).muiSideKeysInside()) {
        LazyColumn(
            Modifier.align(Alignment.CenterEnd).graphicsLayer { translationX = slide.value * size.width }
                .fillMaxHeight().width(610.dp)
                .clip(RoundedCornerShape(topStart = 26.dp, bottomStart = 26.dp)).background(Mui.Card)
                .onFocusChanged {
                    panelFocused = it.hasFocus
                    insideFocused = it.hasFocus && !it.isFocused
                }
                // Back is taken here, before the focus system can read it as "move up to the panel".
                .onPreviewKeyEvent { e ->
                    if (e.key != Key.Back || focusSuspended) return@onPreviewKeyEvent false
                    if (e.type == KeyEventType.KeyDown) {
                        backPressed = true
                    } else if (e.type == KeyEventType.KeyUp && backPressed) {
                        backPressed = false
                        leaveGame(onClose)
                    }
                    true
                }
                .focusRequester(panelReq)
                .focusProperties {
                    canFocus = !focusSuspended
                    enter = { if (focusSuspended) FocusRequester.Cancel else FocusRequester.Default }
                    exit = { if (focusSuspended) FocusRequester.Default else FocusRequester.Cancel }
                }
                .focusGroup(),
            state = channelListState,
            contentPadding = PaddingValues(horizontal = 28.dp, vertical = 26.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                if (two) {
                    val c1 = rememberTeamPaint(sides[0].team)
                    val c2 = rememberTeamPaint(sides[1].team)
                    val logo = rememberLeagueLogo(league)
                    Box(Modifier.fillMaxWidth().height(128.dp).clip(RoundedCornerShape(22.dp)).sportsGradient(c1, c2)) {
                        Row(Modifier.fillMaxSize().padding(horizontal = 30.dp), verticalAlignment = Alignment.CenterVertically) {
                            MuiTeamLogo(sides[0].team, 84.dp)
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                if (ev.state == GameState.LIVE) MuiLiveTag(text = listOf(stringResource(R.string.mui_sports_live_badge), ev.status).filter { !it.isNullOrBlank() }.joinToString(" · "))
                                else if (ev.state == GameState.PRE) MuiText(startLabel(ev, use24h), size = 17, weight = FontWeight.SemiBold, color = Color(0xFFE6E8EC))
                                if (ev.hasScore && !hideScores) MuiText("${sides[0].score} – ${sides[1].score}", size = 46, weight = FontWeight.Black)
                                else MuiText(stringResource(R.string.mui_sports_vs), size = 30, weight = FontWeight.Black)
                                Row(
                                    Modifier.clip(RoundedCornerShape(50)).background(Color(0xCC000000)).padding(horizontal = 14.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (league != null && SportsMatchMarks.hasSpec(league.id)) {
                                        MatchCardLeagueMark(league, logo, 22.dp)
                                        Spacer(Modifier.width(8.dp))
                                    } else if (logo != null) {
                                        MuiLeagueMark(logo, 20.dp)
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    MuiText(league?.name ?: "", size = 17, weight = FontWeight.SemiBold)
                                }
                            }
                            MuiTeamLogo(sides[1].team, 84.dp)
                        }
                    }
                } else EventHero(art)
            }
            item {
                Column(Modifier.padding(top = 6.dp)) {
                    MuiText(if (two) "${sides[0].team.name} ${if (sport.homeFirst) stringResource(R.string.mui_sports_vs) else stringResource(R.string.mui_sports_at)} ${sides[1].team.name}" else ev.title, size = 26, strong = true, maxLines = 2)
                    // The league is already on the picture for a two-sided game; one line of detail, no repeats.
                    val detail = listOfNotNull(league?.name.takeIf { !two }, ev.subtitle, cornerStatus(ev, use24h, hideScores).takeIf { !two }).joinToString(" · ")
                    if (detail.isNotEmpty()) MuiText(detail, size = 17, color = Mui.Dim, modifier = Modifier.padding(top = 4.dp))
                    if (!two) {
                        if (!ev.about.isNullOrBlank()) MuiText(ev.about, size = 16, color = Mui.Dim, maxLines = 4, modifier = Modifier.padding(top = 6.dp))
                        ev.sessions.take(6).forEach { se ->
                            MuiText("${se.label} · ${formatClock(se.startMs, use24h)}", size = 16, color = if (se.race) Mui.Live else Mui.Dim, modifier = Modifier.padding(top = 2.dp))
                        }
                    }
                }
            }
            item {
              Column {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (ev.state == GameState.PRE) {
                        MuiPill(
                            if (reminded) stringResource(R.string.mui7_reminder_on) else stringResource(R.string.mui7_reminder_set), reminded, off = Mui.Raised, height = 46.dp,
                            vector = if (reminded) Icons.Filled.NotificationsActive else Icons.Filled.NotificationsNone,
                            requester = first,
                            onClick = { vm.repo.toggleReminder(ev) },
                        )
                    }
                    if (best != null && ev.state != GameState.POST) {
                        MuiPill(stringResource(R.string.mui_record), false, off = Mui.Raised, height = 46.dp, vector = Icons.Filled.FiberManualRecord, onClick = { recordOpen = true })
                    }
                    if (best != null && best.catchup && ev.state == GameState.LIVE) {
                        MuiPill(stringResource(R.string.mui_from_the_start), false, off = Mui.Raised, height = 46.dp, onClick = {
                            playAfterChecks(best.channel.key) {
                                if (vm.watchFromStart(ev, best)) { SportsLaunch.openedFromSports(ev.id); onWatch(best) }
                            }
                        })
                    }
                    if (recheckButton) {
                        MuiPill(
                            stringResource(R.string.iptv_sports_recheck), false, off = Mui.Raised,
                            offFg = if (canRecheck) null else Mui.Dim, height = 46.dp, vector = Icons.Filled.Refresh,
                            onClick = {
                                if (canRecheck) {
                                    if (vm.recheckChannels(ev.id)) manuallyChecked = true else LiveTvNotice.show(recheckUnavailable)
                                } else if (!rechecking) LiveTvNotice.show(recheckUnavailable)
                            },
                        )
                    }
                }
                // What "Reminder on" means, in one quiet line: exactly when it will remind you.
                if (reminded && ev.state == GameState.PRE) {
                    val lead = sportsSettings.remindMinutes.coerceAtLeast(0)
                    val at = ev.startMs - lead * 60_000L
                    val sameDay = remember(at) {
                        val c = java.util.Calendar.getInstance().apply { timeInMillis = at }
                        val n = java.util.Calendar.getInstance()
                        c.get(java.util.Calendar.YEAR) == n.get(java.util.Calendar.YEAR) && c.get(java.util.Calendar.DAY_OF_YEAR) == n.get(java.util.Calendar.DAY_OF_YEAR)
                    }
                    val clock = formatClock(at, use24h)
                    val whenText = if (sameDay) stringResource(R.string.mui8_today_at, clock)
                        else stringResource(R.string.mui8_day_at, remember(at) { SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(at)) }, clock)
                    MuiText(
                        if (lead > 0) stringResource(R.string.mui8_remind_when, whenText, lead) else stringResource(R.string.mui8_remind_at_start, whenText),
                        size = 15, color = Mui.Dim, modifier = Modifier.padding(top = 8.dp, start = 6.dp),
                    )
                }
                if (ev.state != GameState.POST) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 12.dp)) {
                        MuiPill(stringResource(R.string.mui_sports_fix_channel), false, off = Mui.Raised, height = 46.dp, vector = Icons.Filled.Edit, onClick = onFix)
                    }
                }
              }
            }
            if (ev.state != GameState.POST) {
                item { MuiText(stringResource(R.string.mui_watch_on_your_channels), size = 20, strong = true, modifier = Modifier.padding(top = 8.dp)) }
                // "● 7 of 8 working · checked 2m ago": the stream check's result for the whole list, so the
                // rows only speak up when one has a problem.
                if (showChecks && displayRows.isNotEmpty()) item {
                    val summary = if (manuallyChecked && checksPaused) {
                        stringResource(R.string.iptv_sports_recheck_paused) to Mui.Dim
                    } else {
                        val keys = if (manuallyChecked) probeChannels.map { it.key } else displayRows.map { it.first().channel.key }
                        checkSummary(keys.map { channelChecks[it] }, now)
                    }
                    summary?.let { (text, color) ->
                        Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(color))
                            Spacer(Modifier.width(8.dp))
                            MuiText(text, size = 14, weight = FontWeight.Bold, color = Mui.Dim)
                        }
                    }
                }
                if (live.isEmpty()) item { MuiText(stringResource(R.string.mui_none_of_your_channels_show_this_yet), size = 17, color = Mui.Dim) }
                itemsIndexed(shownChannels, key = { _, g -> g.first().channel.key }) { i, g ->
                    val m = g[0]
                    val probe = channelChecks[m.channel.key]
                    val sure = ev.state == GameState.LIVE && (m.sure || m.score >= (best?.score ?: 0) - 10)
                    ChannelPlayRow(
                        m, if (ev.state == GameState.LIVE) (if (sure) stringResource(R.string.mui_sports_broadcasting) else stringResource(R.string.mui_sports_maybe)) else null,
                        if (sure) Color(0xFF3DDC84) else Color(0xFFF5B041),
                        if (i == 0 && !upcomingFirst) first else null,
                        modifier = if (two && i == shownChannels.lastIndex) Modifier.jumpLeftTo(followReq) else Modifier,
                        probe = probe,
                        showProbe = showChecks || probe?.failedOver == true,
                        probePosition = i.takeIf { showChecks },
                        best = m.channel.key == bestKey,
                        starting = startingKey == m.channel.key,
                        now = now,
                    ) { playAfterChecks(m.channel.key) { onWatch(m) } }
                }
            } else {
                item { MuiText(stringResource(R.string.mui_replays_and_highlights), size = 22, strong = true, modifier = Modifier.padding(top = 8.dp)) }
                if (replays.isEmpty()) item { MuiText(stringResource(R.string.mui_looking_for_videos), size = 17, color = Mui.Dim) }
                itemsIndexed(replays.take(14)) { i, m ->
                    ChannelPlayRow(m, null, Mui.Dim, if (i == 0) first else null,
                        modifier = if (two && i == replays.take(14).lastIndex) Modifier.jumpLeftTo(followReq) else Modifier) { playAfterChecks { onWatchHighlight(m) } }
                }
            }
            if (tableLine != null) item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp)) {
                    MuiText(stringResource(R.string.mui_table), size = 16, color = Mui.Dim, modifier = Modifier.weight(1f))
                    MuiText(tableLine, size = 16, weight = FontWeight.Bold)
                }
            }
            if (two) item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 4.dp)) {
                    sides.forEachIndexed { k, sd ->
                        val on = follows.followedTeam(sd.team) != null
                        MuiPill(if (on) stringResource(R.string.mui_sports_following_team, sd.team.name) else stringResource(R.string.mui_sports_follow_team, sd.team.name), on, requester = if (k == 0) followReq else null,
                            off = Mui.Raised, height = 42.dp, onClick = { onFollowTeam(sd.team, ev.leagueId) })
                    }
                }
            }
        }
        if (recordOpen && live.isNotEmpty()) {
            MuiRecordGameDialog(vm, ev, live, league?.minutes ?: 180, onClose = { recordOpen = false }, onRecorded = { leaveGame(onClose) })
        }
    }
    }
}

// ------------------------------------------------------------------ tables

private val ZONE_BLUE = Color(0xFF2563EB)
private val ZONE_ORANGE = Color(0xFFEA580C)
private val ZONE_GREEN = Color(0xFF16A34A)
private val ZONE_AMBER = Color(0xFFD97706)
private val ZONE_RED = Color(0xFFDC2626)

private data class TableZoneRule(val positions: IntRange, val label: String, val color: Color)

private val LEAGUE_ZONES: Map<String, List<TableZoneRule>> = mapOf(
    // Europe — top domestic leagues
    "soccer/eng.1" to listOf(
        TableZoneRule(1..4, "Champions League", ZONE_BLUE),
        TableZoneRule(5..5, "Europa League", ZONE_ORANGE),
        TableZoneRule(6..6, "Conference League (League Cup winner)", ZONE_GREEN),
        TableZoneRule(18..20, "Relegation", ZONE_RED),
    ),
    "soccer/esp.1" to listOf(
        TableZoneRule(1..4, "Champions League", ZONE_BLUE),
        TableZoneRule(5..5, "Europa League", ZONE_ORANGE),
        TableZoneRule(6..6, "Conference League", ZONE_GREEN),
        TableZoneRule(18..20, "Relegation", ZONE_RED),
    ),
    "soccer/ger.1" to listOf(
        TableZoneRule(1..4, "Champions League", ZONE_BLUE),
        TableZoneRule(5..5, "Europa League", ZONE_ORANGE),
        TableZoneRule(6..6, "Conference League", ZONE_GREEN),
        TableZoneRule(16..16, "Relegation Play-off", ZONE_AMBER),
        TableZoneRule(17..18, "Relegation", ZONE_RED),
    ),
    "soccer/ita.1" to listOf(
        TableZoneRule(1..4, "Champions League", ZONE_BLUE),
        TableZoneRule(5..5, "Europa League", ZONE_ORANGE),
        TableZoneRule(6..6, "Conference League", ZONE_GREEN),
        TableZoneRule(18..20, "Relegation", ZONE_RED),
    ),
    "soccer/fra.1" to listOf(
        TableZoneRule(1..3, "Champions League", ZONE_BLUE),
        TableZoneRule(4..4, "Champions League Qual.", ZONE_BLUE),
        TableZoneRule(5..5, "Europa League", ZONE_ORANGE),
        TableZoneRule(6..6, "Conference League", ZONE_GREEN),
        TableZoneRule(16..16, "Relegation Play-off", ZONE_AMBER),
        TableZoneRule(17..18, "Relegation", ZONE_RED),
    ),
    "soccer/por.1" to listOf(
        TableZoneRule(1..2, "Champions League", ZONE_BLUE),
        TableZoneRule(3..3, "Europa League", ZONE_ORANGE),
        TableZoneRule(4..4, "Conference League", ZONE_GREEN),
        TableZoneRule(16..16, "Relegation Play-off", ZONE_AMBER),
        TableZoneRule(17..18, "Relegation", ZONE_RED),
    ),
    "soccer/ned.1" to listOf(
        TableZoneRule(1..2, "Champions League", ZONE_BLUE),
        TableZoneRule(3..3, "Champions League Qual.", ZONE_BLUE),
        TableZoneRule(4..4, "Europa League", ZONE_ORANGE),
        TableZoneRule(5..8, "Conference League Play-off", ZONE_GREEN),
        TableZoneRule(16..16, "Relegation Play-off", ZONE_AMBER),
        TableZoneRule(17..18, "Relegation", ZONE_RED),
    ),
    "soccer/bel.1" to listOf(
        TableZoneRule(1..6, "Championship Round (UCL/UEL)", ZONE_BLUE),
        TableZoneRule(7..12, "Conference League Play-off", ZONE_GREEN),
        TableZoneRule(13..16, "Relegation Round", ZONE_RED),
    ),
    "soccer/tur.1" to listOf(
        TableZoneRule(1..2, "Champions League", ZONE_BLUE),
        TableZoneRule(3..3, "Europa League", ZONE_ORANGE),
        TableZoneRule(4..4, "Conference League", ZONE_GREEN),
        TableZoneRule(16..19, "Relegation", ZONE_RED),
    ),
    "soccer/sco.1" to listOf(
        TableZoneRule(1..2, "Champions League", ZONE_BLUE),
        TableZoneRule(3..3, "Europa League", ZONE_ORANGE),
        TableZoneRule(4..4, "Conference League", ZONE_GREEN),
        TableZoneRule(11..11, "Relegation Play-off", ZONE_AMBER),
        TableZoneRule(12..12, "Relegation", ZONE_RED),
    ),
    // UEFA league phases
    "soccer/uefa.champions" to listOf(
        TableZoneRule(1..8, "Round of 16", ZONE_BLUE),
        TableZoneRule(9..24, "Knockout Play-off", ZONE_ORANGE),
        TableZoneRule(25..36, "Eliminated", ZONE_RED),
    ),
    "soccer/uefa.europa" to listOf(
        TableZoneRule(1..8, "Round of 16", ZONE_ORANGE),
        TableZoneRule(9..24, "Knockout Play-off", ZONE_GREEN),
        TableZoneRule(25..36, "Eliminated", ZONE_RED),
    ),
    "soccer/uefa.europa.conf" to listOf(
        TableZoneRule(1..8, "Round of 16", ZONE_GREEN),
        TableZoneRule(9..24, "Knockout Play-off", ZONE_AMBER),
        TableZoneRule(25..36, "Eliminated", ZONE_RED),
    ),
    // Africa
    "soccer/alg.1" to listOf(
        TableZoneRule(1..2, "CAF Champions League", ZONE_BLUE),
        TableZoneRule(3..3, "CAF Confederation Cup", ZONE_ORANGE),
        TableZoneRule(15..16, "Relegation", ZONE_RED),
    ),
    "soccer/mar.1" to listOf(
        TableZoneRule(1..2, "CAF Champions League", ZONE_BLUE),
        TableZoneRule(3..3, "CAF Confederation Cup", ZONE_ORANGE),
        TableZoneRule(15..16, "Relegation", ZONE_RED),
    ),
    "soccer/tun.1" to listOf(
        TableZoneRule(1..2, "CAF Champions League", ZONE_BLUE),
        TableZoneRule(3..3, "CAF Confederation Cup", ZONE_ORANGE),
        TableZoneRule(15..16, "Relegation", ZONE_RED),
    ),
    "soccer/egy.1" to listOf(
        TableZoneRule(1..2, "CAF Champions League", ZONE_BLUE),
        TableZoneRule(3..3, "CAF Confederation Cup", ZONE_ORANGE),
        TableZoneRule(16..18, "Relegation", ZONE_RED),
    ),
    "soccer/rsa.1" to listOf(
        TableZoneRule(1..2, "CAF Champions League", ZONE_BLUE),
        TableZoneRule(3..3, "CAF Confederation Cup", ZONE_ORANGE),
        TableZoneRule(15..15, "Relegation Play-off", ZONE_AMBER),
        TableZoneRule(16..16, "Relegation", ZONE_RED),
    ),
    // South America
    "soccer/bra.1" to listOf(
        TableZoneRule(1..4, "Copa Libertadores", ZONE_BLUE),
        TableZoneRule(5..6, "Libertadores Qual.", ZONE_BLUE),
        TableZoneRule(7..12, "Copa Sudamericana", ZONE_ORANGE),
        TableZoneRule(17..20, "Relegation", ZONE_RED),
    ),
    "soccer/arg.1" to listOf(
        TableZoneRule(1..4, "Copa Libertadores", ZONE_BLUE),
        TableZoneRule(5..10, "Copa Sudamericana", ZONE_ORANGE),
    ),
    // North America
    "soccer/mex.1" to listOf(
        TableZoneRule(1..6, "CONCACAF / Play-offs", ZONE_BLUE),
        TableZoneRule(7..10, "Play-In Round", ZONE_ORANGE),
    ),
    "soccer/usa.1" to listOf(
        TableZoneRule(1..7, "MLS Cup Play-offs", ZONE_BLUE),
        TableZoneRule(8..9, "Wild Card", ZONE_ORANGE),
    ),
    // Asia & Oceania
    "soccer/ksa.1" to listOf(
        TableZoneRule(1..3, "AFC Champions League Elite", ZONE_BLUE),
        TableZoneRule(4..4, "AFC Champions League Two", ZONE_ORANGE),
        TableZoneRule(16..18, "Relegation", ZONE_RED),
    ),
    "soccer/jpn.1" to listOf(
        TableZoneRule(1..2, "AFC Champions League Elite", ZONE_BLUE),
        TableZoneRule(3..3, "AFC Champions League Two", ZONE_ORANGE),
        TableZoneRule(18..20, "Relegation", ZONE_RED),
    ),
    "soccer/aus.1" to listOf(
        TableZoneRule(1..2, "Finals Semi-Finals / ACL", ZONE_BLUE),
        TableZoneRule(3..6, "Finals Elimination", ZONE_ORANGE),
    ),
)

private val EUROPEAN_TOP_FLIGHTS = listOf(
    "eng.1", "esp.1", "ita.1", "ger.1", "fra.1", "por.1", "ned.1", "bel.1", "sco.1",
    "aut.1", "sui.1", "tur.1", "gre.1", "den.1", "nor.1", "swe.1", "pol.1", "cze.1",
    "cro.1", "srb.1", "ukr.1", "rus.1", "rou.1", "hun.1", "svk.1", "svn.1", "bih.1",
    "mkd.1", "mne.1", "alb.1", "kos.1", "fin.1", "isl.1", "irl.1", "wal.1", "nir.1",
    "est.1", "lva.1", "ltu.1", "blr.1", "mda.1", "geo.1", "arm.1", "aze.1", "kaz.1",
    "cyp.1", "mlt.1", "lux.1", "fai.1", "fro.1", "gib.1", "and.1", "smr.1", "lie.1",
)

private fun zonesForLeague(leagueId: String, league: League?, rowCount: Int): List<TableZoneRule> {
    LEAGUE_ZONES[leagueId]?.let { return it }
    val id = leagueId.lowercase()
    val name = league?.name?.lowercase().orEmpty()
    if (league?.sport != Sport.FOOTBALL || rowCount < 8) return emptyList()
    val rel = if (rowCount >= 14) listOf(TableZoneRule((rowCount - 2)..rowCount, "Relegation", ZONE_RED)) else emptyList()
    return when {
        id.contains("caf") || id.contains("alg") || id.contains("dz") || id.contains("mar") || id.contains("tun") || id.contains("egy") || name.contains("algeria") ->
            listOf(
                TableZoneRule(1..2, "CAF Champions League", ZONE_BLUE),
                TableZoneRule(3..3, "CAF Confederation Cup", ZONE_ORANGE),
            ) + rel
        id.contains("conmebol") || id.contains("bra") || id.contains("arg") || id.contains("col") || id.contains("chi") ->
            listOf(
                TableZoneRule(1..4, "Copa Libertadores", ZONE_BLUE),
                TableZoneRule(5..8, "Copa Sudamericana", ZONE_ORANGE),
            ) + rel
        id.contains("concacaf") || id.contains("mex") || id.contains("usa") ->
            listOf(
                TableZoneRule(1..2, "CONCACAF Champions Cup", ZONE_BLUE),
                TableZoneRule(3..4, "Play-offs", ZONE_ORANGE),
            ) + rel
        id.contains("afc") || id.contains("sau") || id.contains("jpn") || id.contains("kor") || id.contains("qat") || id.contains("uae") ->
            listOf(
                TableZoneRule(1..2, "AFC Champions League Elite", ZONE_BLUE),
                TableZoneRule(3..3, "AFC Champions League Two", ZONE_ORANGE),
            ) + rel
        id.contains("ofc") || id.contains("aus") || id.contains("nzl") ->
            listOf(TableZoneRule(1..2, "OFC Champions League", ZONE_BLUE)) + rel
        // Second divisions and women's leagues: promotion/play-off zones, never UEFA labels.
        id.endsWith(".2") || id.contains(".2.") || name.contains("women") || id.contains("w.") ->
            listOf(
                TableZoneRule(1..2, "Promotion", ZONE_GREEN),
                TableZoneRule(3..6, "Promotion play-offs", ZONE_AMBER),
            ) + rel
        // European top flights not in the explicit map get UEFA zones; anything else
        // unmapped gets relegation only rather than wrong competition labels.
        id.startsWith("soccer/") && EUROPEAN_TOP_FLIGHTS.any { id.contains(it) } ->
            listOf(
                TableZoneRule(1..4, "Champions League", ZONE_BLUE),
                TableZoneRule(5..5, "Europa League", ZONE_ORANGE),
                TableZoneRule(6..6, "Conference League", ZONE_GREEN),
            ) + rel
        else -> rel
    }
}

/** Parses up to 5 recent W/D/L results (most recent last). Returns empty list when unavailable — never fakes data. */
private fun extractLast5(row: StandingsRow): List<Char> {
    // StandingsRow.form: last results, oldest first (e.g. "WDLWW"), filled by the data layer
    // (ESPN form derivation, TheSportsDB strForm, computed tables).
    val raw = row.form ?: row.values["form"] ?: row.values["strForm"]
    if (raw.isNullOrBlank()) return emptyList()
    return raw.uppercase(Locale.US).filter { it == 'W' || it == 'D' || it == 'L' }.takeLast(5).toList()
}

@Composable
private fun FormPills(results: List<Char>) {
    val padded = if (results.size >= 5) results.takeLast(5)
    else List(5 - results.size) { ' ' } + results
    Row(
        Modifier.width(142.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.Top,
    ) {
        padded.forEachIndexed { idx, ch ->
            val bg = when (ch) {
                'W' -> Color(0xFF22C55E)
                'D' -> Color(0xFF6B7280)
                'L' -> Color(0xFFEF4444)
                else -> Color(0xFF2E2E32)
            }
            val mostRecent = idx == padded.lastIndex && (ch == 'W' || ch == 'D' || ch == 'L')
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(24.dp).clip(RoundedCornerShape(8.dp)).background(bg),
                    contentAlignment = Alignment.Center,
                ) {
                    if (ch == 'W' || ch == 'D' || ch == 'L') {
                        val ink = when (ch) {
                            'W' -> Color(0xFF14532D)
                            'D' -> Color(0xFF374151)
                            else -> Color(0xFF7F1D1D)
                        }
                        MuiText(ch.toString(), size = 12, weight = FontWeight.Bold, color = ink, align = TextAlign.Center)
                    }
                }
                if (mostRecent) {
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.width(16.dp).height(2.5.dp).clip(RoundedCornerShape(50)).background(bg))
                }
            }
        }
    }
}

@Composable
private fun MuiTables(
    vm: SportsViewModel,
    selected: String?,
    follows: com.nuvio.tv.livetv.sports.SportsFollows,
    onMenu: (League) -> Unit,
    onSelect: (String) -> Unit,
) {
    val leagues = remember(follows) {
        vm.repo.tableLeagues(follows).ifEmpty { vm.repo.activeLeagues().filter { vm.repo.mayHaveTable(it) }.take(30) }
    }
    val current = selected?.takeIf { id -> leagues.any { it.id == id } } ?: leagues.firstOrNull()?.id
    if (leagues.isEmpty()) { Note(stringResource(R.string.mui_sports_no_tables_yet)); return }
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(start = 8.dp, end = 48.dp, top = 6.dp, bottom = 6.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
    ) {
        items(leagues, key = { it.id }) { l -> LeagueCircle(l.short, l, current == l.id, onLong = { onMenu(l) }, onClick = { onSelect(l.id) }) }
    }
    if (current == null) return
    val league = SportsCatalog.league(current)
    val repoStandings by vm.repo.standings.collectAsStateWithLifecycle()
    val standingsCache = remember { mutableMapOf<String, Standings>() }
    LaunchedEffect(current) {
        vm.repo.standings(current)?.let { standingsCache[current] = it }
    }
    val st = repoStandings[current]?.also { standingsCache[current] = it } ?: standingsCache[current]
    val table = st?.takeIf { t ->
        t.groups.any { g -> g.rows.isNotEmpty() } &&
            !(league?.id == "soccer/alg.1" && t.groups.sumOf { it.rows.size } < 16)
    }
    val totalRows = table?.groups?.firstOrNull()?.rows?.size ?: 0
    val zoneRules = remember(current, league?.name, totalRows) { zonesForLeague(current, league, totalRows) }
    // Legend follows the bars actually drawn: feed zones (r.zone) when the table carries them,
    // else this league's zone map.
    val legendItems = remember(zoneRules, table) {
        // Legend matches the bars: league map first, feed zones only for unmapped labels.
        val mapped = zoneRules.distinctBy { it.label to it.color }
        val feed = table?.groups?.flatMap { it.rows }?.mapNotNull { it.zone }.orEmpty()
            .distinctBy { it.label to it.color }
            .filter { z -> mapped.none { it.label == z.label } }
            .map { TableZoneRule(0..0, it.label, Color(it.color)) }
        mapped + feed
    }

    // Visible-first crest prefetch (L2, design section 8.4): visible rows plus 2 rows
    // lookahead first (followed teams ahead within the window), then the rest.
    val tableListState = rememberLazyListState()
    val tableCtx = LocalContext.current
    LaunchedEffect(table, current, follows.teams, tableListState) {
        val t = table ?: return@LaunchedEffect
        val flatRows = t.groups.flatMap { it.rows }
        if (flatRows.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            val info = tableListState.layoutInfo.visibleItemsInfo
            val first = info.firstOrNull()?.index ?: 0
            val last = info.lastOrNull()?.index ?: minOf(flatRows.lastIndex, 8)
            first..last
        }.distinctUntilChanged().collectLatest { visibleRange ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                SportsIdentityRuntime.ensureStoreLoadedOffMain(tableCtx)
                val provider = if (current.startsWith("tsdb/") || SportsCatalog.league(current)?.tsdbId != null) {
                    CrestProvider.TSDB
                } else {
                    CrestProvider.ESPN
                }
                val soccerLeague = league?.sport == Sport.FOOTBALL ||
                    current.startsWith("soccer/") || current.startsWith("tsdb/")
                val pairs = flatRows.mapIndexed { idx, r ->
                    val team = TeamInfo(current, r.id, r.name, r.name, r.abbr, null, r.color, r.altColor, r.logo)
                    val id = SportsIdentityRuntime.resolveTeam(tableCtx, team)
                    // Row badges are free EVENT_RESPONSE URLs; ESPN marks are never
                    // registered for soccer NATIONAL identities (never a match-card crest).
                    if (provider == CrestProvider.TSDB || !(soccerLeague && id.kind == TeamKind.NATIONAL)) {
                        SportsIdentityRuntime.registerEventBadge(tableCtx, team, r.logo, provider)
                    }
                    team to CrestRequest(
                        identity = id,
                        isVisible = idx in visibleRange,
                        // League-scoped follow check (review M4): bare team ids collide
                        // across leagues/providers; followsTeam matches league + team.
                        isFollowed = follows.followsTeam(current, r.id),
                        rowIndex = idx
                    )
                }
                val byKey = pairs.associate { (team, req) -> req.identity.key to team }
                val ordered = CrestOrderQueue.order(pairs.map { it.second }, visibleRange, lookaheadRows = 2)
                // Visible rows resolve concurrently (the fetcher's 250 ms start spacing
                // still governs network starts); each completion bumps the index
                // version and its row swaps shimmer -> crest immediately. Non-visible
                // rows follow sequentially so background work stays inside T0 budgets.
                val visibleReqs = ordered.filter { it.isVisible }
                val restReqs = ordered.filter { !it.isVisible }
                suspend fun resolveRow(req: CrestRequest) {
                    if (SportsLogoResolver.paused) return
                    val team = byKey[req.identity.key] ?: return
                    runCatching { SportsLogoResolver.resolve(tableCtx, team, demand = req.isVisible) }
                }
                kotlinx.coroutines.coroutineScope {
                    visibleReqs.map { req -> async { resolveRow(req) } }
                        .forEach { it.await() }
                }
                for (req in restReqs) {
                    ensureActive()
                    resolveRow(req)
                }
            }
        }
    }

    Row(
        Modifier.fillMaxWidth().padding(end = 48.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MuiText(league?.name ?: "", size = 24, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (legendItems.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                legendItems.forEach { z ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(z.color))
                        Spacer(Modifier.width(6.dp))
                        MuiText(localizedZoneLabel(z.label), size = 12, color = Color(0xFFC8CDD4), weight = FontWeight.Medium)
                    }
                }
            }
        }
    }

    if (table == null) { MuiTableShimmer(); return }
    val cols = table.columns.take(8)
    LazyColumn(
        state = tableListState,
        modifier = Modifier.fillMaxSize().padding(end = 48.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 40.dp),
    ) {
        table.groups.forEach { g ->
            // Group and column headers ride inside the group's first row item, never as
            // items of their own: on TV, focus search only sees composed focusables, and
            // two non-focusable header items between groups can strand the D-pad at the
            // end of a group (the CAF Confederation Cup table stopped at Group A).
            // Every item here is a focusable row, so Down always has a next row composed.
            itemsIndexed(g.rows, key = { _, r -> "r:${g.name}:${r.id}" }) { rowIndex, r ->
                Column(Modifier.fillMaxWidth()) {
                if (rowIndex == 0) {
                    if (table.groups.size > 1) {
                        MuiText(g.name, size = 15, color = Mui.Dim, weight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
                        Spacer(Modifier.height(6.dp))
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Spacer(Modifier.weight(1f))
                        MuiText(stringResource(R.string.mui_sports_last_5), size = 12, color = Mui.Dim, weight = FontWeight.SemiBold, align = TextAlign.Center, modifier = Modifier.width(142.dp))
                        cols.forEach {
                            MuiText(it.label, size = 12, color = Mui.Dim, weight = FontWeight.SemiBold, align = TextAlign.Center, modifier = Modifier.width(50.dp))
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                // The league's own zone map wins: feed colours (ESPN) are dull and wrong
                // (user verdict 2026-12-17). Feed zones only fill positions the map lacks.
                val zoneColor = zoneRules.firstOrNull { r.pos in it.positions }?.color
                    ?: r.zone?.let { Color(it.color) }
                val form = remember(r.id, r.form) { extractLast5(r) }
                MuiFocusBox(Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), scale = 1f) { focused ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (focused) Mui.Raised else Mui.Card)
                            .drawBehind {
                                zoneColor?.let { c ->
                                    drawRect(c, size = androidx.compose.ui.geometry.Size(4.dp.toPx(), size.height))
                                }
                            }
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MuiText("${r.pos}", size = 15, weight = FontWeight.Bold, color = Color(0xFFD0D4DA), align = TextAlign.Center, modifier = Modifier.width(34.dp))
                        // The same tri-state crest as the match cards: skeleton while it
                        // resolves, the crest when it lands, initials on a confirmed miss.
                        // The old hand-rolled image left a blank box for every club the
                        // providers had not answered for yet (CAF Confederation Cup rows
                        // looked empty except the already-cached big clubs).
                        val rowTeam = remember(r.id, current, r.logo, r.color, r.altColor) { TeamInfo(current, r.id, r.name, r.name, r.abbr, null, r.color, r.altColor, r.logo) }
                        MuiTeamLogo(rowTeam, 28.dp)
                        Spacer(Modifier.width(12.dp))
                        MuiText(r.name, size = 15, weight = FontWeight.Medium, maxLines = 1, modifier = Modifier.weight(1f))
                        FormPills(form)
                        cols.forEachIndexed { idx, c ->
                            val isPts = idx == cols.lastIndex
                            MuiText(
                                r.values[c.key] ?: "",
                                size = if (isPts) 16 else 14,
                                weight = if (isPts) FontWeight.Bold else FontWeight.Normal,
                                color = if (isPts) Color.White else Color(0xFFD8DCE2),
                                align = TextAlign.Center,
                                modifier = Modifier.width(50.dp),
                            )
                        }
                    }
                }
                }
            }
        }
    }
}

/**
 * Loading skeleton for MuiTables, shown only on a first-ever load (no cached table).
 * Mirrors the real header + row geometry exactly — 50dp rows on Mui.Card, 4dp zone bar,
 * 34dp position, 28dp crest, 142dp form pills, 50dp stat columns — so nothing jumps
 * when the table lands. One shared shimmer clock drives every bar, and that clock
 * parks itself while video plays (see PlaceholderShimmer), leaving static bars.
 */
@Composable
private fun MuiTableShimmer(rows: Int = 10) {
    val shimmerState = rememberPlaceholderShimmerOffsetState(label = "tableShimmer")
    LazyColumn(
        Modifier.fillMaxSize().padding(end = 48.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 40.dp),
    ) {
        item(key = "shimmer-header") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.weight(1f))
                Box(Modifier.width(142.dp).height(15.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.width(44.dp).height(9.dp).clip(RoundedCornerShape(4.dp)).placeholderCardShimmer(shimmerState, Mui.Raised))
                }
                repeat(8) {
                    Box(Modifier.width(50.dp).height(15.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.width(22.dp).height(9.dp).clip(RoundedCornerShape(4.dp)).placeholderCardShimmer(shimmerState, Mui.Raised))
                    }
                }
            }
        }
        items(rows, key = { "shimmer-row:$it" }) { index ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Mui.Card)
                    .drawBehind {
                        drawRect(Mui.Raised, size = androidx.compose.ui.geometry.Size(4.dp.toPx(), size.height))
                    }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(34.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.width(16.dp).height(11.dp).clip(RoundedCornerShape(4.dp)).placeholderCardShimmer(shimmerState, Mui.Raised))
                }
                Box(Modifier.size(28.dp).clip(CircleShape).placeholderCardShimmer(shimmerState, Mui.Raised))
                Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f)) {
                    val nameFraction = when (index % 4) {
                        0 -> 0.55f
                        1 -> 0.75f
                        2 -> 0.45f
                        else -> 0.65f
                    }
                    Box(Modifier.fillMaxWidth(nameFraction).height(11.dp).clip(RoundedCornerShape(4.dp)).placeholderCardShimmer(shimmerState, Mui.Raised))
                }
                Row(
                    Modifier.width(142.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.Top,
                ) {
                    repeat(5) { pill ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(24.dp).clip(RoundedCornerShape(8.dp)).placeholderCardShimmer(shimmerState, Mui.Raised))
                            if (pill == 4) {
                                Spacer(Modifier.height(3.dp))
                                Box(Modifier.width(16.dp).height(2.5.dp).clip(RoundedCornerShape(50)).placeholderCardShimmer(shimmerState, Mui.Raised))
                            }
                        }
                    }
                }
                repeat(8) { col ->
                    val isPts = col == 7
                    Box(Modifier.width(50.dp), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.width(if (isPts) 24.dp else 20.dp).height(if (isPts) 12.dp else 10.dp)
                                .clip(RoundedCornerShape(4.dp)).placeholderCardShimmer(shimmerState, Mui.Raised)
                        )
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ all leagues

@Composable
private fun MuiLeagues(
    vm: SportsViewModel,
    settings: com.nuvio.tv.livetv.sports.SportsSettings,
    follows: com.nuvio.tv.livetv.sports.SportsFollows,
    sportName: String?,
    onMenu: (League) -> Unit,
    onOpen: (League) -> Unit,
) {
    val grouped = remember(settings, follows) {
        val order = SportsCatalog.sportsOrder(settings)
        // Every league that has data, the ones your region shows first (so AFCON, the Algerian league and the rest of
        // the world's competitions are all reachable here, not only the ones switched on for your region).
        val onNow = vm.repo.activeLeagues(settings, follows).mapTo(HashSet()) { it.id }
        SportsCatalog.ordered(settings).filter { (it.espnPath != null || it.tsdbId != null) && !it.guideOnly }
            .sortedBy { if (it.id in onNow) 0 else 1 }
            .groupBy { it.sport }.toList()
            .sortedBy { order.indexOf(it.first).let { i -> if (i < 0) 99 else i } }
    }
    val shown = remember(grouped, sportName) { grouped.filter { sportName == null || it.first.name == sportName } }
    // The restructured list (top leagues, men's and women's apart, by country, a flag on every name): MuiLeagueList.kt.
    MuiLeagueList(shown, single = sportName != null, onMenu = onMenu, onOpen = onOpen)
}

// ------------------------------------------------------------------ follow

@Composable
private fun MuiFollow(
    vm: SportsViewModel,
    league: League?,
    openCountry: String?,
    onOpenCountryChange: (String?) -> Unit,
    lastLeagueId: String?,
    teamFocusIndex: Int,
    onTeamFocusIndexChange: (Int) -> Unit,
    onLeagueChange: (League?) -> Unit,
    onClose: () -> Unit,
    onFollowTeam: (TeamInfo, String) -> Unit,
) {
    val follows by vm.follows.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val l = league
    if (l == null) {
        val followCtx = LocalContext.current
        val order = remember(settings) { SportsCatalog.sportsOrder(settings) }
        val groups = remember(settings, follows) {
            // Every league that has data, not only the ones shown for your region (AFCON, the Algerian league...):
            // following a team of one, or pinning it, switches it on.
            vm.repo.allEspnLeagues().groupBy { it.sport }.toList()
                .sortedBy { order.indexOf(it.first).let { i -> if (i < 0) 99 else i } }
        }
        val pinnedTag = stringResource(R.string.mui_sports_pinned_tag)
        val oneCompHint = stringResource(R.string.mui_sports_1_competition)
        val womensHeader = stringResource(R.string.mui_sports_womens_competitions)
        fun leagueItem(lg: League, indent: Boolean = false): Pair<String?, MuiItem> {
            val on = lg.id in follows.pins || follows.teams.any { it.leagueId == lg.id }
            return lg.id to MuiItem(lg.name, hint = if (lg.id in follows.pins) pinnedTag else null, selected = on, flag = leagueOrigin(lg).flag ?: "", key = "league:${lg.id}", indent = indent) { onLeagueChange(lg) }
        }
        val entries = buildList {
            groups.forEach { (sport, leagues) ->
                add(null to MuiItem(sport.label, header = true, icon = sportVector(sport)))
                // Top leagues first (priority order), men's and women's apart, the rest one row per country.
                val men = leagues.filter { !it.women }
                val top = if (sport == Sport.FOOTBALL) MuiTopFootball.mapNotNull { id -> men.firstOrNull { it.id == id } } else emptyList()
                top.forEach { add(leagueItem(it)) }
                // Football: one row per country or continent, tap it to see its competitions. The top leagues above stay put.
                fun byCountry(list: List<League>, prefix: String) {
                    list.groupBy { leagueOrigin(it).key }
                        .toList().sortedWith(compareBy({ MuiCountryRank(it.first) }, { leagueOrigin(it.second.first()).label }))
                        .forEach { (key, ls) ->
                            val o = leagueOrigin(ls.first())
                            if (sport == Sport.FOOTBALL && o.label.isNotEmpty()) {
                                val rowKey = "$prefix:$key"
                                val open = openCountry == rowKey
                                val compHint = if (ls.size == 1) oneCompHint else followCtx.getString(R.string.mui_sports_n_competitions, ls.size)
                                add(null to MuiItem(o.label, hint = compHint, flag = o.flag ?: "", key = "country:$rowKey", expanded = open) { onOpenCountryChange(if (open) null else rowKey) })
                                if (open) ls.forEach { add(leagueItem(it, indent = true)) }
                            } else {
                                ls.forEach { add(leagueItem(it)) }
                            }
                        }
                }
                byCountry(men.filter { it !in top }, "m")
                val women = leagues.filter { it.women }
                if (women.isNotEmpty()) {
                    add(null to MuiItem(womensHeader, header = true, icon = sportVector(sport)))
                    byCountry(women, "w")
                }
            }
        }
        val restoreLeagueIdx = if (lastLeagueId != null) entries.indexOfFirst { it.first == lastLeagueId }.coerceAtLeast(0) else 0
        MuiMenu(
            title = stringResource(R.string.mui_follow),
            subtitle = stringResource(R.string.mui_pick_a_league_then_its_teams),
            onClose = onClose,
            wide = true,
            focusIndex = restoreLeagueIdx,
            items = entries.map { it.second },
        )
        return
    }
    val teams by produceState<List<TeamInfo>?>(null, l.id) { value = runCatching { vm.teams(l) }.getOrDefault(emptyList()) }
    val list = teams
    val pinned = l.id in follows.pins
    if (list == null) {
        MuiMenu(
            title = l.name,
            subtitle = stringResource(R.string.mui_tap_a_team_to_follow_it),
            onClose = { onLeagueChange(null) },
            wide = true,
            items = listOf(
                MuiItem(if (pinned) stringResource(R.string.mui_sports_unpin_named, l.short) else stringResource(R.string.mui_sports_pin_follow_every_game, l.short), selected = pinned) { vm.repo.togglePin(l.id) },
                MuiItem(stringResource(R.string.mui_loading_teams), header = true),
            ),
        )
        return
    }
    val followCtx = LocalContext.current
    val followIdentities = remember(list) {
        list.associate { t -> t.id to SportsIdentityRuntime.resolveTeam(followCtx, t) }
    }
    MuiMenu(
        title = l.name,
        subtitle = stringResource(R.string.mui_tap_a_team_to_follow_it),
        onClose = { onLeagueChange(null) },
        wide = true,
        focusIndex = teamFocusIndex.coerceIn(0, list.size),
        items = buildList {
            add(MuiItem(if (pinned) stringResource(R.string.mui_sports_unpin_named, l.short) else stringResource(R.string.mui_sports_pin_follow_every_game, l.short), selected = pinned) {
                onTeamFocusIndexChange(0)
                vm.repo.togglePin(l.id)
            })
            list.forEachIndexed { idx, t ->
                val on = follows.followedTeam(t) != null
                // National teams in Follow show their flag, never a crest (match cards keep
                // crests). MuiItem draws the flag ahead of team/logo, so pass only the flag.
                // Total coverage: try name, full name, location, then abbreviation, so the
                // flag never misses (MuiFlags knows the feed spellings: "Congo DR", "Korea DPR",
                // "US Virgin Isl"; the abbreviation is the last resort, e.g. VIR).
                // Identity decides, never League.national (extra tsdb/<id> national
                // leagues carry national=false, which showed crests/logos here).
                val followIdentity = followIdentities[t.id] ?: SportsIdentityRuntime.resolveTeam(followCtx, t)
                val flagCode = if (followIdentity.kind == TeamKind.NATIONAL) listOfNotNull(t.name, t.fullName, t.location, t.abbr)
                    .firstNotNullOfOrNull { MuiFlags.detect(it)?.takeIf { code -> code.isNotBlank() && code != MuiFlags.GLOBE } }
                    ?: "" else null
                add(MuiItem(t.name, logo = if (flagCode != null) null else t.logo, flag = flagCode, selected = on, team = if (flagCode != null) null else t) {
                    onTeamFocusIndexChange(idx + 1)
                    onFollowTeam(t, l.id)
                })
            }
        },
    )
}

/** A drop shadow in a logo's own shape, directly behind it (zero degrees, no offset), tinted black. */
/**
 * League match-card marks, decoded once per league file with the blurred shadow baked in once.
 * Cards draw the cached pair; nothing decodes or blurs per card or per frame.
 */
internal fun trimMuiLeagueMarks() = LeagueMarkCache.trim()

private object LeagueMarkCache {
    private val cache = object : android.util.LruCache<String, Pair<android.graphics.Bitmap, android.graphics.Bitmap?>>(
        muiCacheBytes(3 * 1024 * 1024)
    ) {
        override fun sizeOf(key: String, value: Pair<android.graphics.Bitmap, android.graphics.Bitmap?>): Int =
            value.first.allocationByteCount + (value.second?.allocationByteCount ?: 0)
    }

    fun trim() = cache.evictAll()
    private val inFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<Pair<android.graphics.Bitmap, android.graphics.Bitmap?>?>>()
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)

    fun bucketPx(displayPx: Int): Int = when {
        displayPx <= 32 -> 64
        displayPx <= 48 -> 96
        displayPx <= 64 -> 128
        displayPx <= 96 -> 192
        else -> 256
    }

    private fun keyOf(path: String, bucket: Int): String = "$path@$bucket"

    fun peek(path: String, bucket: Int): Pair<android.graphics.Bitmap, android.graphics.Bitmap?>? =
        cache.get(keyOf(path, bucket))

    suspend fun load(
        ctx: android.content.Context,
        f: java.io.File,
        bucketPx: Int = 128,
    ): Pair<android.graphics.Bitmap, android.graphics.Bitmap?>? {
        val key = keyOf(f.absolutePath, bucketPx)
        cache.get(key)?.let { return it }
        // One decode per (league, size bucket) however many cards ask at once.
        val deferred = inFlight.computeIfAbsent(key) {
            scope.async {
                val bmp = decodeDownsampled(f, bucketPx) ?: return@async null
                val shadow = runCatching { CrestMasks.shadowForBitmap(ctx, "markfile:${f.absolutePath}", bmp) }
                    .getOrNull()
                    ?.apply { setHasMipMap(true) }
                // Without its shadow only because a video is playing: not kept, so it is built later.
                (bmp to shadow).also { if (shadow != null || !com.nuvio.tv.core.image.PlaybackDecodeGate.playing) cache.put(key, it) }
            }
        }
        return try { deferred.await() } finally { inFlight.remove(key, deferred) }
    }

    private fun decodeDownsampled(f: java.io.File, targetPx: Int): android.graphics.Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.absolutePath, bounds)
        val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        // Keep at least 2x headroom so our progressive filter handles the final downscale smoothly.
        while (maxSide / (sample * 2) >= targetPx * 2) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sample
            inScaled = false
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        val raw = android.graphics.BitmapFactory.decodeFile(f.absolutePath, opts) ?: return null
        val smooth = CrestMasks.downscaleSmooth(raw, targetPx)
        if (smooth !== raw) raw.recycle()
        return smooth
    }
}

@Composable
private fun MatchCardLeagueMark(league: League, fallbackLogoUrl: String?, size: Dp, modifier: Modifier = Modifier) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val scaledRaw = size * com.nuvio.tv.livetv.sports.SportsMatchMarks.scale(league.id)
    val scaledPx = with(density) { scaledRaw.roundToPx().coerceAtLeast(1) }
    val scaled = with(density) { scaledPx.toDp() }
    val bucketPx = LeagueMarkCache.bucketPx(scaledPx)
    val file by androidx.compose.runtime.produceState<java.io.File?>(SportsMatchMarks.peekFile(ctx, league.id), league.id) {
        if (value == null) value = SportsMatchMarks.getOrBuild(ctx, league.id)
    }
    val f = file
    if (f != null) {
        val pair by androidx.compose.runtime.produceState<Pair<android.graphics.Bitmap, android.graphics.Bitmap?>?>(
            LeagueMarkCache.peek(f.absolutePath, bucketPx), f.absolutePath, bucketPx
        ) {
            if (value == null) {
                value = LeagueMarkCache.load(ctx, f, bucketPx)
                if (value == null && !f.exists()) SportsMatchMarks.forget(league.id)
            }
        }
        val bmp = pair?.first
        if (bmp != null) {
            Box(modifier.size(scaled), contentAlignment = Alignment.Center) {
                pair?.second?.let { shadow ->
                    androidx.compose.foundation.Image(
                        bitmap = shadow.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit,
                        filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.Black, androidx.compose.ui.graphics.BlendMode.SrcIn),
                        alpha = 0.28f,
                        modifier = Modifier.size(scaled),
                    )
                }
                androidx.compose.foundation.Image(
                    bitmap = bmp.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit,
                    filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                    modifier = Modifier.size(scaled),
                )
            }
            return
        }
    }
    if (fallbackLogoUrl != null) {
        Box(modifier.size(size), contentAlignment = Alignment.Center) {
            val s = MuiMarks.peek(fallbackLogoUrl)
            if (s != null && !MuiMarks.isRejected(s) && !MuiMarks.isFilled(s)) {
                val fbCtx = androidx.compose.ui.platform.LocalContext.current
                val fbShadow by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(CrestMasks.peekShadow("mark:$fallbackLogoUrl")?.apply { setHasMipMap(true) }, fallbackLogoUrl, com.nuvio.tv.core.image.PlaybackDecodeGate.playing) {
                    if (value == null) value = runCatching {
                        CrestMasks.shadowForBitmap(fbCtx, "mark:$fallbackLogoUrl", s)?.apply { setHasMipMap(true) }
                    }.getOrNull()
                }
                fbShadow?.let { shadow ->
                    androidx.compose.foundation.Image(
                        bitmap = shadow.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit,
                        filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.Black, androidx.compose.ui.graphics.BlendMode.SrcIn),
                        alpha = 0.28f,
                        modifier = Modifier.size(size),
                    )
                }
            }
            MuiLeagueMark(fallbackLogoUrl, size, Modifier, fallbackText = league.short, skeleton = true)
        }
    }
}

/** Single shared ~1 s ease pulse for LIVE dots and ON icons; null when idle or animations are off. */
@Composable
internal fun rememberLivePulseAlpha(active: Boolean): State<Float>? =
    if (ModernPrefs.animationsOn && active) {
        rememberInfiniteTransition(label = "livePillPulse").animateFloat(
            initialValue = 1f,
            targetValue = 0.2f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 500, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "livePillPulseAlpha",
        )
    } else null

@Composable
private fun PlayerCardStatusPill(
    isWatching: Boolean,
    pulseAlpha: State<Float>?,
    modifier: Modifier = Modifier,
) {
    // Soft half-faded dark red fill so the card's split gradient bleeds through subtly.
    val pillBg = Color(0x8C8B0000)
    val dotColor = Color(0xFFE5484D)
    val glowColor = Color(0xFFD6262B)
    Row(
        modifier
            .graphicsLayer()
            .height(26.dp)
            .background(pillBg, RoundedCornerShape(50))
            .padding(start = if (isWatching) 5.dp else 6.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (isWatching) 2.dp else 3.dp),
    ) {
        // Apply pulse alpha directly inside Canvas draw calls (no graphicsLayer alpha = no offscreen square clip).
        Box(Modifier.size(if (isWatching) 20.dp else 16.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val a = pulseAlpha?.value ?: 1f
                val pulsedDot = dotColor.copy(alpha = a)
                val c = Offset(size.width / 2f, size.height / 2f)
                // The glow ends inside its own box, so nothing can cut it square.
                val glowR = size.minDimension / 2f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glowColor.copy(alpha = 0.55f * a), glowColor.copy(alpha = 0.18f * a), Color.Transparent),
                        center = c,
                        radius = glowR,
                    ),
                    radius = glowR,
                    center = c,
                )
                if (isWatching) {
                    drawCircle(color = pulsedDot, radius = 1.9.dp.toPx(), center = c)
                    val innerR = 4.3.dp.toPx()
                    val outerR = 6.9.dp.toPx()
                    val innerS = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
                    val outerS = Stroke(width = 1.3.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(pulsedDot, 145f, 70f, false, Offset(c.x - innerR, c.y - innerR), Size(innerR * 2, innerR * 2), style = innerS)
                    drawArc(pulsedDot, -35f, 70f, false, Offset(c.x - innerR, c.y - innerR), Size(innerR * 2, innerR * 2), style = innerS)
                    drawArc(pulsedDot, 145f, 70f, false, Offset(c.x - outerR, c.y - outerR), Size(outerR * 2, outerR * 2), style = outerS)
                    drawArc(pulsedDot, -35f, 70f, false, Offset(c.x - outerR, c.y - outerR), Size(outerR * 2, outerR * 2), style = outerS)
                } else {
                    drawCircle(color = pulsedDot, radius = 4.2.dp.toPx(), center = c)
                }
            }
        }
        MuiText(
            if (isWatching) "ON" else "LIVE",
            size = 11,
            strong = true,
            color = if (isWatching) Color.White else Color(0xFFFFD6D6),
            maxLines = 1,
        )
    }
}

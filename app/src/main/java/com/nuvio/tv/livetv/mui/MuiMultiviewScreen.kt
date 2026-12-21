package com.nuvio.tv.livetv.mui

import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.nuvio.tv.R
import com.nuvio.tv.data.watchstats.WatchStatsSession
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.multiview.MULTIVIEW_LAYOUT_CHOICES
import com.nuvio.tv.livetv.multiview.MULTIVIEW_OVERLAY_MS
import com.nuvio.tv.livetv.multiview.MultiviewBack
import com.nuvio.tv.livetv.multiview.MultiviewDirection
import com.nuvio.tv.livetv.multiview.MultiviewLayout
import com.nuvio.tv.livetv.multiview.MultiviewLayoutIcon
import com.nuvio.tv.livetv.multiview.MultiviewLayoutMemory
import com.nuvio.tv.livetv.multiview.MultiviewPaneBounds
import com.nuvio.tv.livetv.multiview.MultiviewPaneState
import com.nuvio.tv.livetv.multiview.MultiviewPlaybackSession
import com.nuvio.tv.livetv.multiview.MultiviewQueue
import com.nuvio.tv.livetv.multiview.MultiviewReturn
import com.nuvio.tv.livetv.multiview.MultiviewViewModel
import com.nuvio.tv.livetv.multiview.multiviewBackAction
import com.nuvio.tv.livetv.multiview.multiviewNextFullPane
import com.nuvio.tv.livetv.multiview.multiviewNextPane
import com.nuvio.tv.livetv.multiview.multiviewOverlaysStay
import com.nuvio.tv.livetv.multiview.multiviewPaneBounds
import com.nuvio.tv.livetv.multiview.multiviewPaneKeepsLabel
import com.nuvio.tv.livetv.multiview.multiviewPaneUsesVideoWindow
import com.nuvio.tv.livetv.player.watchStatsActivity
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.sports.ChannelMatch
import com.nuvio.tv.livetv.sports.SportsLaunch
import com.nuvio.tv.livetv.sports.SportsWatchLaunch
import com.nuvio.tv.livetv.sports.SportsWatchViewModel
import com.nuvio.tv.livetv.ui.FrameMeter
import com.nuvio.tv.livetv.ui.KeepScreenAwake
import com.nuvio.tv.livetv.modern.ModernPrefs
import com.nuvio.tv.remote.RemoteAction
import com.nuvio.tv.remote.RemoteScreen
import com.nuvio.tv.remote.host.RemoteActionHost
import kotlinx.coroutines.delay

/**
 * Modern Interface Multiview screen (Boards 19 & 20). Owns the same [MultiviewPlaybackSession],
 * [MultiviewViewModel], [SportsWatchViewModel], audio focus, remote actions, and return/queue
 * wiring as classic MultiviewScreen.
 */
@Composable
fun MuiMultiviewScreen(
    onBack: () -> Unit,
    startOnSports: Boolean = false,
    onSingle: () -> Unit = onBack,
    returnToSingle: Boolean = startOnSports,
    onOpenGame: (String) -> Unit = {},
    viewModel: MultiviewViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val profileId by viewModel.activeProfileId.collectAsStateWithLifecycle()
    val openingProfile = remember { profileId }
    val restore = remember { MultiviewReturn.take(startOnSports, openingProfile) }
    val profileExitRequested = remember { booleanArrayOf(false) }
    val latestOnBack by rememberUpdatedState(onBack)
    val queued = remember { MultiviewQueue.take() }

    var sportsUsed by remember {
        mutableStateOf(
            startOnSports || restore?.sportsMode == true || restore?.events?.isNotEmpty() == true ||
                queued.any { it.startsWith(ADDON_KEY) }
        )
    }
    val sports: SportsWatchViewModel? = if (sportsUsed) hiltViewModel<SportsWatchViewModel>() else null
    val sportsRef = remember { arrayOfNulls<SportsWatchViewModel>(1) }
    SideEffect { sportsRef[0] = sports }

    val sportsAllowed = sports?.allowedChannels?.collectAsStateWithLifecycle()?.value ?: emptyList()
    val games = sports?.games?.collectAsStateWithLifecycle()?.value ?: emptyList()
    val sportsRows = sports?.rows?.collectAsStateWithLifecycle()?.value ?: emptyList()
    val sportsFilters = sports?.filters?.collectAsStateWithLifecycle()?.value ?: emptyList()
    val sportsFilterKey = sports?.filterKey?.collectAsStateWithLifecycle()?.value
    val sportsBusy = sports?.busy?.collectAsStateWithLifecycle()?.value ?: false
    var sportsSawBusy by remember { mutableStateOf(false) }
    var sportsWaited by remember { mutableStateOf(false) }
    LaunchedEffect(sportsBusy) { if (sportsBusy) sportsSawBusy = true }
    LaunchedEffect(sportsUsed) {
        if (sportsUsed) {
            delay(30_000L)
            sportsWaited = true
        }
    }
    val loadingGames = sportsUsed && !sportsWaited && sportsRows.none { it.games.isNotEmpty() } && (sportsBusy || !sportsSawBusy)
    val keepListOpen by viewModel.keepListOpen.collectAsStateWithLifecycle()
    val hideScores = sports?.settings?.collectAsStateWithLifecycle()?.value?.hideScores ?: false
    val request = remember { if (startOnSports) SportsWatchLaunch.take() else null }

    val backupRef = remember { arrayOfNulls<(Int, LiveChannel, Set<String>) -> LiveChannel?>(1) }
    val session = remember {
        viewModel.playback.stop()
        viewModel.playback.releaseNow()
        MultiviewPlaybackSession(
            context.applicationContext,
            initialLayout = request?.let { r -> MultiviewLayout.entries.first { it.paneCount == r.panes.coerceIn(1, 4) } }
                ?: restore?.layout
                ?: MultiviewLayoutMemory.load(context.applicationContext)
                ?: MultiviewLayout.TWO,
            mayPlayChannel = { channel ->
                viewModel.activeProfileId.value == openingProfile &&
                    (viewModel.allowedChannels.value.any { it == channel } || sportsRef[0]?.mayPlay(channel) == true)
            },
            autoReconnect = { viewModel.autoReconnect.value },
            findBackup = { paneId, failed, tried -> backupRef[0]?.invoke(paneId, failed, tried) },
        )
    }

    val state by session.state.collectAsStateWithLifecycle()
    val soundPaused = state.isForeground && state.panes.any { it.channelKey != null } && !state.hasAudioFocus
    val allowedChannels by viewModel.allowedChannels.collectAsStateWithLifecycle()
    val validChannels = remember(allowedChannels, sportsAllowed) {
        if (sportsAllowed.isEmpty()) allowedChannels else (allowedChannels + sportsAllowed).distinctBy { it.key }
    }

    fun validNow(): List<LiveChannel> {
        val extra = sportsRef[0]?.allowedChannels?.value.orEmpty()
        val live = viewModel.allowedChannels.value
        return if (extra.isEmpty()) live else (live + extra).distinctBy { it.key }
    }

    val pickerGroups by viewModel.pickerGroups.collectAsStateWithLifecycle()
    var pickerGroup by remember { mutableStateOf(restore?.group) }
    var sportsMode by remember { mutableStateOf(startOnSports || restore?.sportsMode == true) }
    val paneEvents = remember {
        mutableStateMapOf<Int, String>().apply {
            request?.eventId?.let { put(0, it) }
            restore?.events?.let { putAll(it) }
        }
    }
    val restoreChannels = remember {
        restore?.channels?.withIndex()?.filter { it.value != null }?.associate { it.index to it.value!! }?.toMutableMap()
    }
    var returnGame by remember { mutableStateOf(restore?.gameId) }
    var sportsSeeded by remember { mutableStateOf(request?.channelKey == null) }
    var seeded by remember { mutableStateOf(queued.isEmpty()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    var editorOpen by remember { mutableStateOf(true) }
    var layoutOpen by remember { mutableStateOf(false) }
    var editedPane by remember { mutableIntStateOf(restore?.editedPane ?: if (request?.channelKey != null && request.panes > 1) 1 else 0) }
    val paneFocus = remember { List(4) { FocusRequester() } }
    val layoutBarFocus = remember { FocusRequester() }
    val fullscreenBarFocus = remember { FocusRequester() }
    val soundBarFocus = remember { FocusRequester() }

    val clock by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(30_000L)
            value = System.currentTimeMillis()
        }
    }
    val paneKeys = state.panes.mapNotNull { it.channelKey }
    val paneShows by produceState(emptyMap<String, EpgProgram>(), paneKeys, clock / 60_000L) {
        value = viewModel.nowOn(paneKeys)
    }

    fun leaveChangedProfile() {
        session.release()
        if (!profileExitRequested[0]) {
            profileExitRequested[0] = true
            latestOnBack()
        }
    }

    fun playGame(eventId: String, channelKey: String? = null): Boolean {
        val match = sports?.resolve(eventId, channelKey) ?: return false
        sportsSeeded = true
        paneEvents[editedPane] = eventId
        SportsLaunch.openedFromSports(eventId)
        session.assignChannel(editedPane, match.channel)
        session.focusPane(editedPane)
        return true
    }

    fun nextStreams(paneId: Int): Pair<String, List<ChannelMatch>>? {
        val channelKey = state.panes.getOrNull(paneId)?.channelKey
        val eventId = paneEvents[paneId]
            ?: games.firstOrNull { game -> game.channels.any { it.channel.key == channelKey } }?.event?.id
            ?: return null
        val game = games.firstOrNull { it.event.id == eventId } ?: return null
        val streams = game.channels.distinctBy { it.channel.key }
        val at = streams.indexOfFirst { it.channel.key == channelKey }
        return eventId to streams.drop(at + 1)
    }

    backupRef[0] = { paneId, failed, tried ->
        if (!viewModel.autoBackup.value) null
        else nextStreams(paneId)?.let { (eventId, candidates) ->
            candidates.asSequence().filter { it.channel.key !in tried }
                .mapNotNull { sports?.resolve(eventId, it.channel.key)?.channel }
                .firstOrNull { it.key !in tried }
        } ?: viewModel.backupFor(failed, tried)
    }

    fun tryAnotherStream(paneId: Int): Boolean {
        val (eventId, candidates) = nextStreams(paneId) ?: return false
        editedPane = paneId
        return candidates.any { playGame(eventId, it.channel.key) }
    }

    fun single() {
        val sv = sports
        if (sv == null) {
            onBack()
            return
        }
        if (viewModel.activeProfileId.value != openingProfile) {
            leaveChangedProfile()
            return
        }
        val channelKey = state.panes.getOrNull(state.focusedPane)?.channelKey
        val channel = sv.allowedChannels.value.firstOrNull { it.key == channelKey }?.takeIf { sv.mayPlay(it) }
        profileExitRequested[0] = true
        session.release()
        if (channel != null) {
            val eventId = paneEvents[state.focusedPane] ?: games.firstOrNull { game ->
                game.channels.any { it.channel.key == channel.key }
            }?.event?.id
            SportsWatchLaunch.returnToSingle(openingProfile, channel.key, eventId)
            onSingle()
        } else onBack()
    }

    KeepScreenAwake(on = true)
    FrameMeter("Multiview")
    DisposableEffect(sports) {
        val lease = sports?.acquireViewing()
        onDispose { lease?.close() }
    }
    DisposableEffect(session, lifecycleOwner) {
        fun foreground() {
            if (profileExitRequested[0]) return
            if (viewModel.activeProfileId.value != openingProfile) {
                leaveChangedProfile()
                return
            }
            viewModel.playback.stop()
            viewModel.playback.releaseNow()
            session.validateAllowedChannels(validNow())
            session.onForeground()
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> foreground()
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> session.onBackground()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) foreground()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            session.release()
        }
    }
    LaunchedEffect(profileId) {
        if (profileId != openingProfile) leaveChangedProfile()
    }
    LaunchedEffect(validChannels) {
        session.validateAllowedChannels(validChannels)
        if (restoreChannels != null && restoreChannels.isNotEmpty() && validChannels.isNotEmpty()) {
            restoreChannels.entries.toList().forEach { (pane, channelKey) ->
                validChannels.firstOrNull { it.key == channelKey }?.let {
                    session.assignChannel(pane, it)
                    restoreChannels.remove(pane)
                }
            }
            restore?.focusedPane?.let { session.focusPane(it.coerceIn(0, session.state.value.layout.paneCount - 1)) }
        }
        if (!sportsSeeded && request?.channelKey != null) {
            validChannels.firstOrNull { it.key == request.channelKey }?.takeIf { sports?.mayPlay(it) == true }?.let {
                session.assignChannel(0, it)
                sportsSeeded = true
            }
        }
        val waitsForSports = queued.any { it.startsWith(ADDON_KEY) } && sportsAllowed.isEmpty() &&
            sports?.settings?.value?.showInSidebar == true
        if (!seeded && allowedChannels.isNotEmpty() && !waitsForSports) {
            seeded = true
            val chosen = queued.mapNotNull { key ->
                allowedChannels.firstOrNull { it.key == key }
                    ?: validChannels.firstOrNull { it.key == key }?.takeIf { sports?.mayPlay(it) == true }
            }
            if (chosen.isNotEmpty()) {
                val count = chosen.size.coerceIn(2, 4)
                session.setLayout(MultiviewLayout.entries.first { it.paneCount == count })
                chosen.forEachIndexed { pane, channel -> session.assignChannel(pane, channel) }
                editedPane = chosen.size.coerceAtMost(count - 1)
                editorOpen = chosen.size < count
            }
        }
    }
    LaunchedEffect(editorOpen, layoutOpen, state.layout) {
        if (!editorOpen && !layoutOpen) runCatching { paneFocus[state.focusedPane].requestFocus() }
    }

    var zoomedPane by remember { mutableStateOf<Int?>(null) }
    val fullPane = zoomedPane?.takeIf { it < state.layout.paneCount }
    val trackViewing by viewModel.watchStats.trackingEnabled.collectAsStateWithLifecycle()
    if (trackViewing) {
        val statsScope = rememberCoroutineScope()
        val viewing = remember { WatchStatsSession(viewModel.watchStats, statsScope) }
        val pane = state.panes.getOrNull(fullPane ?: state.focusedPane)
        val channelKey = pane?.channelKey
        val activity = remember(channelKey, validChannels, profileId) {
            validChannels.firstOrNull { it.key == channelKey && profileId == openingProfile }
                ?.watchStatsActivity(profileId)
        }
        DisposableEffect(viewing) { onDispose { viewing.close() } }
        SideEffect {
            viewing.update(activity, state.isForeground && pane != null && pane.isPlaying && !pane.isBuffering)
        }
    }

    fun paneHasVideo(id: Int) = state.panes.getOrNull(id)?.let { it.channelKey != null || it.error != null } == true
    fun applyLayout(layout: MultiviewLayout) {
        zoomedPane = null
        session.setLayout(layout)
        MultiviewLayoutMemory.save(context.applicationContext, layout)
        editedPane = editedPane.coerceIn(0, layout.paneCount - 1)
    }

    var barTick by remember { mutableIntStateOf(0) }
    var barFocused by remember { mutableStateOf(false) }
    var overlaysShown by remember { mutableStateOf(true) }
    var overlaysDismissed by remember { mutableStateOf(false) }
    val overlaysStay = multiviewOverlaysStay(barFocused, pickerOpen = editorOpen || layoutOpen)
    LaunchedEffect(barTick, overlaysStay, overlaysDismissed) {
        if (overlaysDismissed && !overlaysStay) {
            overlaysShown = false
        } else {
            overlaysShown = true
            if (!overlaysStay) {
                delay(MULTIVIEW_OVERLAY_MS)
                overlaysShown = false
            }
        }
    }
    LaunchedEffect(state.focusedPane) { barTick++ }

    var wakeKey by remember { mutableStateOf<Key?>(null) }
    fun showFullScreen(pane: Int?) {
        zoomedPane = pane
        overlaysDismissed = false
        barTick++
        (pane ?: state.focusedPane).let {
            runCatching { paneFocus[it.coerceIn(0, state.layout.paneCount - 1)].requestFocus() }
        }
    }
    LaunchedEffect(editorOpen) { if (!editorOpen) returnGame = null }

    val okLeftover = remember { longArrayOf(-1L) }
    LaunchedEffect(editorOpen, layoutOpen) {
        if (!editorOpen && !layoutOpen) okLeftover[0] = SystemClock.uptimeMillis()
    }
    LaunchedEffect(fullPane) {
        if (!editorOpen && !layoutOpen) fullPane?.let { runCatching { paneFocus[it].requestFocus() } }
    }

    fun openPickerFor(paneId: Int) {
        session.focusPane(paneId)
        editedPane = paneId
        editorOpen = true
    }

    fun paneClick(paneId: Int) {
        val failed = state.panes.getOrNull(paneId)?.error != null
        if (!(failed && tryAnotherStream(paneId))) {
            openPickerFor(paneId)
        }
    }

    fun retryPaneOrStream(paneId: Int) {
        if (!tryAnotherStream(paneId)) {
            session.retryPane(paneId)
        }
    }

    fun cycleAudioPane() {
        val playingPanes = state.panes.filter { it.channelKey != null }.map { it.id }
        if (playingPanes.isEmpty()) {
            LiveTvNotice.show(context.getString(R.string.remote_action_unavailable))
        } else {
            val at = playingPanes.indexOf(state.focusedPane)
            val next = playingPanes[(at + 1).mod(playingPanes.size)]
            session.focusPane(next)
            if (fullPane != null) showFullScreen(next)
            else runCatching { paneFocus[next].requestFocus() }
        }
    }

    RemoteActionHost(
        screen = RemoteScreen.MULTIVIEW,
        enabled = !editorOpen && !layoutOpen && !barFocused && state.isForeground && !profileExitRequested[0],
    ) { action ->
        when (action) {
            RemoteAction.CHANGE_PANE -> { paneClick(state.focusedPane); true }
            RemoteAction.EXPAND_PANE -> {
                if (fullPane != null || paneHasVideo(state.focusedPane)) {
                    showFullScreen(if (fullPane != null) null else state.focusedPane)
                } else {
                    LiveTvNotice.show(context.getString(R.string.remote_action_unavailable))
                }
                true
            }
            RemoteAction.NEXT_AUDIO_PANE -> {
                cycleAudioPane()
                true
            }
            RemoteAction.OPTIONS -> { layoutOpen = true; true }
            RemoteAction.NONE -> true
            else -> false
        }
    }

    val barAlpha by animateFloatAsState(if (overlaysShown) 1f else 0f, tween(450), label = "muiMultiviewBar")

    BackHandler {
        when (multiviewBackAction(editorOpen, overlaysShown, fullScreen = fullPane != null)) {
            MultiviewBack.CLOSE_PICKER -> editorOpen = false
            MultiviewBack.ALL_PANES -> showFullScreen(null)
            MultiviewBack.HIDE_OVERLAYS -> {
                if (barFocused) runCatching { paneFocus[state.focusedPane].requestFocus() }
                overlaysDismissed = true
            }
            MultiviewBack.LEAVE -> if (startOnSports && returnToSingle) single() else {
                profileExitRequested[0] = true
                session.release()
                onBack()
            }
        }
    }

    MuiTheme {
    MuiScale(1200f) {
        // Single shared shimmer clock: mounted ONLY when a pane is loading or sports games are loading.
        val needsShimmer = (editorOpen && loadingGames) || state.panes.any {
            it.isBuffering && !it.isReconnecting && it.error == null && !it.isPlaying
        }
        if (needsShimmer) ShimmerClockHost()
        val shimmerPhase = rememberShimmerPhase()

        val focusedPaneState = state.panes.getOrNull(state.focusedPane)
        val soundLabel = when {
            soundPaused -> "Paused"
            focusedPaneState?.channelName != null -> "Sound: ${focusedPaneState.channelName}"
            else -> "Sound: P${state.focusedPane + 1}"
        }

        Box(
            Modifier.fillMaxSize().background(Mui.Bg).onPreviewKeyEvent { event ->
                if (okLeftover[0] >= 0 && (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter)) {
                    val native = event.nativeKeyEvent
                    val newPress = event.type == KeyEventType.KeyDown && native.repeatCount == 0 &&
                        native.eventTime - okLeftover[0] > OK_LEFTOVER_GAP_MS
                    if (newPress) okLeftover[0] = -1L
                    else {
                        okLeftover[0] = if (event.type == KeyEventType.KeyUp) -1L else native.eventTime
                        return@onPreviewKeyEvent true
                    }
                }
                val arrow = event.key == Key.DirectionLeft || event.key == Key.DirectionRight ||
                    event.key == Key.DirectionUp || event.key == Key.DirectionDown
                val flips = fullPane != null && (event.key == Key.DirectionLeft || event.key == Key.DirectionRight)
                val wakeOnly = arrow && !flips && event.type == KeyEventType.KeyDown && !overlaysShown
                if (wakeOnly) wakeKey = event.key
                if (event.type == KeyEventType.KeyDown && event.key != Key.Back) {
                    overlaysDismissed = false
                    barTick++
                }
                if (event.key == wakeKey) {
                    val swallow = wakeOnly || event.type == KeyEventType.KeyUp || event.nativeKeyEvent.repeatCount > 0
                    if (event.type == KeyEventType.KeyUp) wakeKey = null
                    if (swallow) return@onPreviewKeyEvent true
                }
                if (event.key == Key.Menu) {
                    if (event.type == KeyEventType.KeyDown) {
                        editedPane = state.focusedPane
                        editorOpen = true
                    }
                    true
                } else false
            }
        ) {
            // Video pane grid — fixed geometry so overlay fade never reflows video surfaces.
            BoxWithConstraints(
                Modifier.fillMaxSize().padding(
                    start = if (fullPane != null) 0.dp else MuiMargin,
                    end = if (fullPane != null) 0.dp else MuiMargin,
                    top = if (fullPane != null) 0.dp else 78.dp,
                    bottom = if (fullPane != null) 0.dp else 44.dp,
                )
            ) {
                val availableWidth = maxWidth
                val availableHeight = maxHeight
                val bounds = multiviewPaneBounds(state.layout)
                state.panes.forEach { pane ->
                    key(pane.id) {
                        val isFull = fullPane == pane.id
                        val rect = if (isFull) MultiviewPaneBounds(pane.id, 0f, 0f, 1f, 1f)
                        else bounds.first { it.id == pane.id }
                        var okDown by remember { mutableStateOf(false) }
                        var okHeld by remember { mutableStateOf(false) }
                        // Error-card D-pad selection inside focused pane: 0 = Retry, 1 = Change channel.
                        var errorChoice by remember(pane.id, pane.error) { mutableIntStateOf(0) }
                        val logo = remember(validChannels, pane.channelKey) {
                            pane.channelKey?.let { k -> validChannels.firstOrNull { it.key == k }?.logo }
                        }
                        MuiMultiviewPane(
                            pane = pane,
                            overlaysShown = overlaysShown,
                            fullScreen = isFull,
                            hideVideo = fullPane != null && !isFull,
                            audible = pane.id == state.focusedPane && state.hasAudioFocus,
                            logo = logo,
                            show = pane.channelKey?.let { paneShows[it] },
                            shimmerPhase = shimmerPhase,
                            errorChoice = errorChoice,
                            hint = when {
                                isFull -> "Back: all panes"
                                pane.channelKey != null || pane.error != null -> "Hold OK: full screen"
                                else -> null
                            },
                            emptyHint = if (sportsMode) "OK to pick a game" else "OK to pick a channel",
                            modifier = Modifier
                                .offset(availableWidth * rect.left, availableHeight * rect.top)
                                .width(availableWidth * (rect.right - rect.left))
                                .height(availableHeight * (rect.bottom - rect.top))
                                .padding(if (isFull) 0.dp else 6.dp)
                                .zIndex(if (isFull) 1f else 0f)
                                .focusRequester(paneFocus[pane.id])
                                .focusProperties { canFocus = !editorOpen && !layoutOpen && (fullPane == null || isFull) }
                                .onFocusChanged { if (it.isFocused && !editorOpen && !layoutOpen) session.focusPane(pane.id) }
                                .onPreviewKeyEvent { event ->
                                    if (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter) {
                                        val native = event.nativeKeyEvent
                                        if (event.type == KeyEventType.KeyDown) {
                                            if (native.repeatCount == 0) {
                                                okDown = true
                                                okHeld = false
                                            } else if (okDown && !okHeld && (isFull || paneHasVideo(pane.id))) {
                                                okHeld = true
                                                showFullScreen(if (isFull) null else pane.id)
                                            }
                                            return@onPreviewKeyEvent true
                                        }
                                        if (event.type == KeyEventType.KeyUp) {
                                            val click = okDown && !okHeld
                                            okDown = false
                                            okHeld = false
                                            if (click) {
                                                if (pane.error != null) {
                                                    if (errorChoice == 0) retryPaneOrStream(pane.id)
                                                    else openPickerFor(pane.id)
                                                } else {
                                                    paneClick(pane.id)
                                                }
                                            }
                                            return@onPreviewKeyEvent true
                                        }
                                    }
                                    if (isFull && event.key in setOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown)) {
                                        if (event.type == KeyEventType.KeyDown) when (event.key) {
                                            Key.DirectionUp -> runCatching { layoutBarFocus.requestFocus() }
                                            Key.DirectionDown -> {
                                                editedPane = pane.id
                                                editorOpen = true
                                            }
                                            else -> {
                                                val next = multiviewNextFullPane(
                                                    state.panes.filter { it.channelKey != null || it.error != null }.map { it.id },
                                                    pane.id,
                                                    forward = event.key == Key.DirectionRight,
                                                )
                                                if (next != pane.id) showFullScreen(next)
                                            }
                                        }
                                        return@onPreviewKeyEvent true
                                    }
                                    if (pane.error != null && event.type == KeyEventType.KeyDown) {
                                        if (event.key == Key.DirectionDown && errorChoice == 0) {
                                            errorChoice = 1
                                            return@onPreviewKeyEvent true
                                        }
                                        if (event.key == Key.DirectionUp && errorChoice == 1) {
                                            errorChoice = 0
                                            return@onPreviewKeyEvent true
                                        }
                                    }
                                    val direction = when (event.key) {
                                        Key.DirectionLeft -> MultiviewDirection.LEFT
                                        Key.DirectionRight -> MultiviewDirection.RIGHT
                                        Key.DirectionUp -> MultiviewDirection.UP
                                        Key.DirectionDown -> MultiviewDirection.DOWN
                                        else -> null
                                    }
                                    if (direction == null) false else {
                                        if (event.type == KeyEventType.KeyDown) {
                                            val next = multiviewNextPane(state.layout, pane.id, direction)
                                            if (next == pane.id && direction == MultiviewDirection.UP) {
                                                runCatching { layoutBarFocus.requestFocus() }
                                            } else if (next == pane.id && direction == MultiviewDirection.DOWN) {
                                                editedPane = pane.id
                                                editorOpen = true
                                            } else {
                                                runCatching { paneFocus[next].requestFocus() }
                                            }
                                        }
                                        true
                                    }
                                },
                            onClick = { paneClick(pane.id) },
                            onRetry = { retryPaneOrStream(pane.id) },
                            onChangeChannel = { openPickerFor(pane.id) },
                        )
                    }
                }
            }

            // Board 19 top header bar (title left, pills right).
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = MuiMargin, vertical = 18.dp)
                    .graphicsLayer { alpha = barAlpha }
                    .onFocusChanged { barFocused = it.hasFocus }
                    .onPreviewKeyEvent { event ->
                        if (event.key == Key.DirectionDown) {
                            if (event.type == KeyEventType.KeyDown) {
                                runCatching { paneFocus[state.focusedPane].requestFocus() }
                            }
                            true
                        } else false
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MuiText("Multiview", size = 26, strong = true)
                Spacer(Modifier.weight(1f))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MuiPill(
                        text = "Layout: ${state.layout.paneCount}",
                        selected = false,
                        requester = layoutBarFocus,
                        vector = Icons.Default.GridView,
                        height = 42.dp,
                        focusBg = Mui.Focus,
                        onClick = { layoutOpen = true },
                    )
                    MuiPill(
                        text = if (fullPane != null) "All panes" else "Full screen",
                        selected = fullPane != null,
                        requester = fullscreenBarFocus,
                        vector = if (fullPane != null) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                        height = 42.dp,
                        offFg = if (fullPane != null || paneHasVideo(state.focusedPane)) Mui.Text else Mui.Dim,
                        focusBg = Mui.Focus,
                        onClick = {
                            if (fullPane != null || paneHasVideo(state.focusedPane)) {
                                showFullScreen(if (fullPane != null) null else state.focusedPane)
                            } else {
                                LiveTvNotice.show(context.getString(R.string.remote_action_unavailable))
                            }
                        },
                    )
                    MuiPill(
                        text = soundLabel,
                        selected = false,
                        requester = soundBarFocus,
                        vector = if (soundPaused) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                        height = 42.dp,
                        focusBg = Mui.Focus,
                        onClick = { cycleAudioPane() },
                    )
                }
            }

            // Board 19 bottom hint line.
            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = MuiMargin, vertical = 14.dp)
                    .graphicsLayer { alpha = barAlpha },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MuiText(
                    text = if (fullPane != null) {
                        "Left/Right: switch pane · Hold OK or Back: all panes"
                    } else {
                        "OK: pick channel. Back: leave Multiview."
                    },
                    size = 13,
                    color = Mui.Dim,
                )
                if (soundPaused) {
                    Spacer(Modifier.weight(1f))
                    MuiText("Playback paused. Select a pane to retry sound.", size = 13, color = Mui.Live)
                }
            }
        }
    }
    }

    if (editorOpen) {
        val pane = editedPane.coerceIn(0, state.layout.paneCount - 1)
        MuiMultiviewChannelPicker(
            state = state,
            paneId = pane,
            dockRight = multiviewPaneBounds(state.layout).firstOrNull { it.id == pane }
                ?.let { (it.left + it.right) / 2f <= 0.5f } ?: true,
            optionsSource = allowedChannels,
            groups = pickerGroups,
            channelsIn = viewModel::channelsIn,
            group = pickerGroup,
            onGroup = { pickerGroup = it },
            sportsMode = sportsMode,
            onSportsMode = { on ->
                if (on) sportsUsed = true
                sportsMode = on
            },
            rows = sportsRows,
            filters = sportsFilters,
            filterKey = sportsFilterKey,
            onFilter = { key -> sports?.pickFilter(key) },
            loadingGames = loadingGames,
            selectedEventId = paneEvents[pane]
                ?: games.firstOrNull { game -> game.channels.any { it.channel.key == state.panes.getOrNull(pane)?.channelKey } }?.event?.id,
            hideScores = hideScores,
            onGame = { game -> sports?.resolve(game.event.id) != null },
            onGameFocus = { game -> sports?.lookForStreams(game.event.id) },
            onPlayGame = { game -> playGame(game.event.id) },
            onStream = { game, channelKey -> playGame(game.event.id, channelKey) },
            onGameInfo = { game ->
                MultiviewReturn.save(
                    MultiviewReturn.Snapshot(
                        sports = startOnSports,
                        profile = openingProfile,
                        layout = state.layout,
                        channels = state.panes.map { it.channelKey },
                        events = paneEvents.toMap(),
                        focusedPane = state.focusedPane,
                        editedPane = editedPane,
                        sportsMode = sportsMode,
                        group = pickerGroup,
                        gameId = game.event.id,
                    )
                )
                onOpenGame(game.event.id)
            },
            startGameId = returnGame,
            nowOn = viewModel::nowOn,
            onSelect = { option ->
                val stay = keepListOpen && option.key != state.panes.getOrNull(editedPane)?.channelKey
                if (viewModel.activeProfileId.value != openingProfile) {
                    leaveChangedProfile()
                    editorOpen = false
                } else {
                    viewModel.allowedChannels.value.firstOrNull { it.key == option.key }?.let {
                        paneEvents.remove(editedPane)
                        session.assignChannel(editedPane, it)
                    }
                    if (!stay) editorOpen = false
                }
            },
            onClear = {
                paneEvents.remove(editedPane)
                session.clearPane(editedPane)
            },
            onRetry = { session.retryPane(editedPane) },
            onClose = { editorOpen = false },
            keepOpen = keepListOpen,
        )
    }

    if (layoutOpen) {
        MuiMultiviewLayoutPicker(
            current = state.layout,
            onPick = { applyLayout(it) },
            onClose = { layoutOpen = false },
        )
    }
}

@Composable
private fun MuiMultiviewPane(
    pane: MultiviewPaneState,
    overlaysShown: Boolean,
    fullScreen: Boolean,
    hideVideo: Boolean,
    audible: Boolean,
    logo: String?,
    show: EpgProgram?,
    shimmerPhase: State<Float>,
    errorChoice: Int,
    hint: String?,
    emptyHint: String,
    modifier: Modifier,
    onClick: () -> Unit,
    onRetry: () -> Unit,
    onChangeChannel: () -> Unit,
    pausedForMemory: Boolean = false,
    pausedMaxVideos: Int = 3,
    onPlayPaused: () -> Unit = onRetry,
) {
    var focused by remember { mutableStateOf(false) }
    val ringColor = Mui.accent
    val lineColor = Mui.Line
    val empty = pane.channelKey == null && pane.error == null
    val keepLabel = multiviewPaneKeepsLabel(pane.isBuffering, pane.error != null) || pausedForMemory
    val overlay = animateFloatAsState(if (overlaysShown || keepLabel) 1f else 0f, tween(450), label = "muiPaneOverlay")
    val overlayVisible by remember { derivedStateOf { overlay.value > 0f } }
    val overlayGone by remember { derivedStateOf { overlay.value < 1f } }
    val paneShape = if (fullScreen) RectangleShape else RoundedCornerShape(26.dp)
    val scale = if (focused && !fullScreen && overlayVisible && ModernPrefs.scaleOn) 1.015f else 1f

    Box(
        modifier
            .onFocusChanged { focused = it.isFocused }
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(paneShape)
            .background(if (empty || (pane.isBuffering && !pane.isPlaying && !pane.isReconnecting)) Mui.Card else Color.Black)
            .drawWithContent {
                drawContent()
                if (fullScreen) return@drawWithContent
                val w = (if (focused) 2.5.dp else 1.dp).toPx()
                val topLeft = Offset(w / 2f, w / 2f)
                val box = Size(size.width - w, size.height - w)
                val corner = CornerRadius((26.dp.toPx() - w / 2f).coerceAtLeast(0f))
                val shown = overlay.value
                when {
                    focused && shown > 0f -> drawRoundRect(
                        color = ringColor,
                        topLeft = topLeft,
                        size = box,
                        cornerRadius = corner,
                        alpha = shown,
                        style = Stroke(w),
                    )
                    empty -> drawRoundRect(
                        color = lineColor,
                        topLeft = topLeft,
                        size = box,
                        cornerRadius = corner,
                        style = Stroke(w),
                    )
                    shown > 0f -> drawRoundRect(
                        color = lineColor,
                        topLeft = topLeft,
                        size = box,
                        cornerRadius = corner,
                        alpha = shown,
                        style = Stroke(w),
                    )
                }
            }
            .clickable(interactionSource = null, indication = null, onClick = onClick)
    ) {
        if (pane.player != null) {
            val useWindow = multiviewPaneUsesVideoWindow(pane.inVideoWindow, fullScreen, pane.isHdr, pane.gridWindow)
            key(useWindow) {
                val layout = if (useWindow) R.layout.live_tv_surface_player_view else R.layout.live_tv_texture_player_view
                AndroidView(
                    factory = { ctx ->
                        (LayoutInflater.from(ctx).inflate(layout, null) as PlayerView).apply {
                            useController = false
                            isFocusable = false
                            isFocusableInTouchMode = false
                            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                            setKeepContentOnPlayerReset(true)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    update = {
                        if (it.player !== pane.player) it.player = pane.player
                        it.videoSurfaceView?.visibility =
                            if (hideVideo && useWindow) View.INVISIBLE else View.VISIBLE
                    },
                    onRelease = { it.player = null },
                )
            }
        }

        // Board 20 (35/78): Loading state with single shared shimmer clock when not yet playing.
        if (pane.isBuffering && !pane.isReconnecting && pane.error == null && !pausedForMemory) {
            if (!pane.isPlaying) {
                MuiShimmer(shimmerPhase, Modifier.fillMaxSize(), paneShape)
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    MuiText(
                        text = pane.channelName?.let { "Loading $it" } ?: "Loading…",
                        size = 16,
                        color = Mui.Text,
                    )
                }
            } else {
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xD8141416))
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    MuiText("Loading…", size = 14, color = Mui.Text)
                }
            }
        }

        // Empty pane
        if (empty) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(14.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Mui.Raised)
                    .padding(horizontal = 9.dp, vertical = 3.dp)
            ) {
                MuiText("P${pane.id + 1}", size = 12, strong = true)
            }
            Column(
                Modifier.align(Alignment.Center).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).background(Mui.Raised),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = Mui.Text, modifier = Modifier.size(22.dp))
                }
                MuiText("Add a channel", size = 16, strong = true)
                MuiText(emptyHint, size = 13, color = Mui.Dim)
            }
        }

        // Board 20 (36/78): Reconnecting state (delayed briefly so micro-hiccups stay quiet).
        var showReconnecting by remember { mutableStateOf(false) }
        LaunchedEffect(pane.isReconnecting) {
            showReconnecting = false
            if (pane.isReconnecting) {
                delay(RECONNECT_MARK_AFTER_MS)
                showReconnecting = true
            }
        }
        if (showReconnecting && pane.isReconnecting && pane.error == null && !pausedForMemory) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xE6141416))
                    .padding(horizontal = 26.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Default.Pause, contentDescription = null, tint = Mui.Text, modifier = Modifier.size(22.dp))
                MuiText("Reconnecting", size = 16, strong = true)
                MuiText("Trying again…", size = 13, color = Mui.Dim)
            }
        }

        // Board 20 (37/78): Stream unavailable state with Retry & Change channel pills.
        if (pane.error != null) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(16.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xEB141416))
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = Mui.Text, modifier = Modifier.size(22.dp))
                MuiText("Stream unavailable", size = 16, strong = true)
                MuiText(
                    pane.error ?: pane.channelName?.let { "Could not play $it" } ?: "Stream unavailable",
                    size = 12,
                    color = Mui.Dim,
                    maxLines = 2,
                    align = TextAlign.Center,
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PaneCardPill(
                        text = "Retry",
                        selected = errorChoice == 0,
                        focused = focused && errorChoice == 0,
                        onClick = onRetry,
                    )
                    PaneCardPill(
                        text = "Change channel",
                        selected = errorChoice == 1,
                        focused = focused && errorChoice == 1,
                        onClick = onChangeChannel,
                    )
                }
            }
        }

        // Board 20 (38/78): Paused to save memory overlay (no existing engine signal; wired via optional flag).
        if (pausedForMemory && pane.error == null) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(16.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xEB141416))
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Default.Pause, contentDescription = null, tint = Mui.Text, modifier = Modifier.size(22.dp))
                MuiText("Paused to save memory", size = 16, strong = true)
                MuiText(
                    "This TV plays $pausedMaxVideos videos at once",
                    size = 13,
                    color = Mui.Dim,
                    align = TextAlign.Center,
                )
                PaneCardPill(
                    text = "Play this one",
                    selected = true,
                    focused = focused,
                    onClick = onPlayPaused,
                )
            }
        }

        // Board 19 top-right Sound on / Muted badge.
        if (pane.channelKey != null && overlayVisible && !fullScreen) {
            Row(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .graphicsLayer { alpha = overlay.value }
                    .clip(RoundedCornerShape(50))
                    .background(if (audible) Mui.accent else Color(0xB8141416))
                    .padding(horizontal = 11.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (audible) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                    contentDescription = null,
                    tint = if (audible) Mui.onAccent else Mui.Text.copy(alpha = 0.85f),
                    modifier = Modifier.size(13.dp),
                )
                MuiText(
                    text = if (audible) "Sound on" else "Muted",
                    size = 12,
                    strong = audible,
                    color = if (audible) Mui.onAccent else Mui.Text.copy(alpha = 0.85f),
                )
            }
        } else if (audible && pane.channelKey != null && overlayGone && !fullScreen) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .graphicsLayer { alpha = 1f - overlay.value }
                    .size(24.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0x55000000)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.VolumeUp, contentDescription = null, tint = Color.White.copy(alpha = 0.65f), modifier = Modifier.size(13.dp))
            }
        }

        // Board 19 bottom-left pane badge: P1 | Logo | Channel | LIVE | Show
        if (overlayVisible && pane.channelKey != null) {
            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(12.dp)
                    .graphicsLayer { alpha = overlay.value }
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xCC101012))
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Mui.Raised)
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    MuiText("P${pane.id + 1}", size = 12, strong = true)
                }
                MuiLogo(logo, 22.dp, name = pane.channelName)
                MuiText(pane.channelName ?: "Channel", size = 13, strong = true)
                MuiLiveTag(text = "LIVE")
                show?.let { MuiText(it.title, size = 13, color = Color(0xFFB4B4B4)) }
                if (focused && hint != null) {
                    MuiText("· $hint", size = 12, color = Mui.Dim)
                }
            }
        }
    }
}

@Composable
private fun PaneCardPill(
    text: String,
    selected: Boolean,
    focused: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    val bg = when {
        focused -> Mui.accent
        selected -> Mui.Raised
        else -> Mui.Card
    }
    val fg = if (focused) Mui.onAccent else Mui.Text
    Box(
        Modifier
            .clip(shape)
            .background(bg)
            .then(
                if (focused) Modifier.border(2.dp, Color(0xFF0D0D0D), shape).border(2.5.dp, Mui.accent, shape)
                else Modifier.border(1.dp, Mui.Line, shape)
            )
            .focusProperties { canFocus = false }
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        MuiText(text, size = 13, strong = focused, color = fg)
    }
}

@Composable
internal fun MuiMultiviewLayoutPicker(
    current: MultiviewLayout,
    onPick: (MultiviewLayout) -> Unit,
    onClose: () -> Unit,
) {
    var index by remember {
        mutableIntStateOf(MULTIVIEW_LAYOUT_CHOICES.indexOfFirst { it.layout == current }.coerceAtLeast(0))
    }
    var hasFocus by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(index) { muiKeepRowVisible(listState, index) }
    LaunchedEffect(Unit) {
        delay(60L)
        runCatching { focus.requestFocus() }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        MuiScale(1200f) {
            Box(Modifier.fillMaxSize().background(Mui.Veil).muiTrapSideKeys()) {
                Column(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .padding(18.dp)
                        .width(320.dp)
                        .muiCard(26.dp)
                        .padding(vertical = 16.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
                        MuiText("MULTIVIEW", size = 11, color = Mui.Dim, strong = true)
                        Spacer(Modifier.height(2.dp))
                        MuiText("Layout", size = 20, strong = true)
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .onPreviewKeyEvent { event ->
                                val key = event.key
                                val isArrowOrOk = key == Key.DirectionUp || key == Key.DirectionDown ||
                                    key == Key.DirectionLeft || key == Key.DirectionRight ||
                                    key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter
                                if (!isArrowOrOk) return@onPreviewKeyEvent false
                                if (event.type == KeyEventType.KeyDown) {
                                    when {
                                        key == Key.DirectionDown -> if (index < MULTIVIEW_LAYOUT_CHOICES.lastIndex) index++
                                        key == Key.DirectionUp -> if (index > 0) index--
                                        key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter -> {
                                            onPick(MULTIVIEW_LAYOUT_CHOICES[index].layout)
                                            onClose()
                                        }
                                    }
                                }
                                true
                            }
                            .onFocusChanged { hasFocus = it.hasFocus }
                            .focusRequester(focus)
                            .focusable()
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            itemsIndexed(MULTIVIEW_LAYOUT_CHOICES, key = { _, c -> c.layout.name }) { i, choice ->
                                val selected = i == index
                                val active = selected && hasFocus
                                val rowShape = RoundedCornerShape(14.dp)
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(58.dp)
                                        .clip(rowShape)
                                        .background(if (active) Mui.Focus else if (selected) Mui.Raised else Color.Transparent)
                                        .then(if (active) Modifier.border(2.5.dp, Mui.accent, rowShape) else Modifier)
                                        .clickable {
                                            onPick(choice.layout)
                                            onClose()
                                        }
                                        .padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    MultiviewLayoutIcon(
                                        choice.layout,
                                        Modifier.width(44.dp).height(26.dp),
                                        color = Mui.Text.copy(alpha = 0.85f),
                                    )
                                    Column(Modifier.weight(1f)) {
                                        MuiText(choice.title, size = 15, strong = selected)
                                        MuiText(choice.subtitle, size = 12, color = Mui.Dim)
                                    }
                                    if (choice.layout == current) {
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(Mui.Raised)
                                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                        ) {
                                            MuiText("CURRENT", size = 10, strong = true, color = Mui.Text)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    MuiText(
                        "OK: apply · Back: close",
                        size = 12,
                        color = Mui.Dim,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

private suspend fun muiKeepRowVisible(listState: androidx.compose.foundation.lazy.LazyListState, index: Int) {
    val info = listState.layoutInfo
    val full = info.visibleItemsInfo.filter {
        it.offset >= info.viewportStartOffset && it.offset + it.size <= info.viewportEndOffset
    }
    if (full.isEmpty()) return
    val first = full.first().index
    val last = full.last().index
    if (index < first) listState.scrollToItem((index - 1).coerceAtLeast(0))
    else if (index > last) listState.scrollToItem((index - (last - first)).coerceAtLeast(0))
}

private const val RECONNECT_MARK_AFTER_MS = 4_000L
private const val OK_LEFTOVER_GAP_MS = 300L
private const val ADDON_KEY = "addon:"

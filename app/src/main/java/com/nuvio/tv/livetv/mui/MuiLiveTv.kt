@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.livetv.mui

import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import androidx.compose.foundation.lazy.LazyColumn
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import com.nuvio.tv.livetv.modern.ModernPrefs
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.livetv.model.ChannelGroup
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.findNextProgramAt
import com.nuvio.tv.livetv.model.findProgramAt
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.ui.KeepScreenAwake
import com.nuvio.tv.livetv.ui.LivePlayerSurface
import com.nuvio.tv.livetv.ui.LiveTvFullscreen
import com.nuvio.tv.livetv.ui.LiveTvViewModel
import com.nuvio.tv.livetv.ui.PauseLiveTvInBackground
import com.nuvio.tv.livetv.ui.aspectModeOf
import com.nuvio.tv.livetv.ui.formatClock
import com.nuvio.tv.ui.components.BrandWordmark
import com.nuvio.tv.ui.components.placeholderCardShimmer
import com.nuvio.tv.ui.components.rememberPlaceholderShimmerOffsetState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

@Composable
private fun ChannelsBackHandler(
    active: Boolean,
    cardsHasFocus: androidx.compose.runtime.State<Boolean>,
    groupsHasFocus: androidx.compose.runtime.State<Boolean>,
    onBack: () -> Unit,
) {
    BackHandler(enabled = active && cardsHasFocus.value && !groupsHasFocus.value, onBack = onBack)
}

@Composable
private fun TopBarClock(nowMinuteState: androidx.compose.runtime.State<Long>, use24h: Boolean) {
    val nowMinute = nowMinuteState.value
    val clock = remember(nowMinute, use24h) {
        muiSimpleDate(if (use24h) "EEE d MMM · HH:mm" else "EEE d MMM · h:mm a").format(Date(nowMinute))
    }
    MuiText(clock, size = 15, weight = FontWeight.SemiBold, color = Mui.Dim)
}

@Composable
private fun ChannelRowProgramTitle(
    channelKey: String,
    programsState: androidx.compose.runtime.State<Map<String, List<EpgProgram>>>,
    nowMinuteState: androidx.compose.runtime.State<Long>,
) {
    val title by remember(channelKey, programsState, nowMinuteState) {
        androidx.compose.runtime.derivedStateOf {
            findProgramAt(programsState.value[channelKey], nowMinuteState.value)?.title
        }
    }
    if (title != null) MuiText(title!!, size = 15, color = Mui.Dim)
}

@Composable
private fun PreviewProgressBar(
    program: EpgProgram,
    nowState: androidx.compose.runtime.State<Long>,
) {
    MuiProgress(program.progress(nowState.value), Modifier.padding(top = 10.dp), height = 4.dp)
}

@Composable
private fun GuideTabContent(
    vm: LiveTvViewModel,
    channels: List<LiveChannel>,
    programsState: androidx.compose.runtime.State<Map<String, List<EpgProgram>>>,
    nowState: androidx.compose.runtime.State<Long>,
    use24h: Boolean,
    playingKey: String?,
    groupTitle: String,
    restoreTick: Int,
    showChannelNames: Boolean,
    twoLineChannelNames: Boolean,
    markPlayingChannel: Boolean,
    showProgramTimes: Boolean,
    showNowLine: Boolean,
    onWatch: (LiveChannel) -> Unit,
    onChannelMenu: (LiveChannel) -> Unit,
    onProgramMenu: (LiveChannel, EpgProgram?) -> Unit,
) {
    MuiGuide(
        vm = vm, channels = channels, programs = programsState.value, now = nowState.value, use24h = use24h,
        playingKey = playingKey, groupTitle = groupTitle, restoreTick = restoreTick,
        showChannelNames = showChannelNames, twoLineChannelNames = twoLineChannelNames,
        markPlayingChannel = markPlayingChannel, showProgramTimes = showProgramTimes,
        showNowLine = showNowLine, onWatch = onWatch, onChannelMenu = onChannelMenu,
        onProgramMenu = onProgramMenu,
    )
}

private val SIDE = 40.dp
private val RowShape = RoundedCornerShape(14.dp)
private val QualityBadgeShape = RoundedCornerShape(5.dp)

/**
 * Modern Live TV (Settings > Live TV > Look > Modern Interface). Written from scratch for this
 * design: Channels (categories | numbered channels | preview) and Guide (timeline) tabs, and its
 * own full screen. It only reads Live TV's data (channels, guide, favorites, playback).
 *
 * Remote:
 *   OK on a category: shows it and jumps to its first channel     Long OK on a category: category options
 *   OK on a channel: plays it in the preview; OK again: full screen   Long OK on a channel: channel options
 *   Full screen: see [MuiPlayer].
 */
@Composable
internal fun MuiLiveTvScreen(
    onOpenSettings: () -> Unit,
    onOpenRecordings: () -> Unit,
    onOpenMultiview: () -> Unit,
    onReturnTo: (String) -> Unit,
    onReturnToSports: () -> Unit,
    /** "Find and stream in Nuvio": the show's page when it is a known title, else Nuvio's search. */
    onFindInNuvio: (String) -> Unit = {},
    onOpenNuvioTitle: (com.nuvio.tv.livetv.ui.NuvioTitle) -> Unit = {},
    /** The player bar's Sports button. */
    onOpenSports: () -> Unit = {},
    /** True while the floating navigation pill sits in the top-left corner: the top bar starts after it. */
    reserveNavPill: Boolean = false,
    viewModel: LiveTvViewModel = hiltViewModel(),
) {
    val vm = viewModel
    val ui by vm.uiState.collectAsStateWithLifecycle()
    val pb by vm.playbackState.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val user by vm.userState.collectAsStateWithLifecycle()
    val all by vm.displayChannels.collectAsStateWithLifecycle()
    val shapes by vm.pictureShapes.collectAsStateWithLifecycle()

    // The picture quality a channel really played at, remembered per channel (shown at the end of its row).
    LaunchedEffect(pb.channelKey, pb.videoHeight, pb.catchupTitle) {
        val k = pb.channelKey
        if (k != null && pb.catchupTitle == null && pb.videoHeight > 0) vm.recordQuality(k, pb.videoHeight)
    }

    // One-time offer on low-heap TVs: Prioritize performance keeps Live TV smooth there. Strong TVs never see it.
    val appContext = androidx.compose.ui.platform.LocalContext.current
    var perfPrompt by remember {
        mutableStateOf(
            com.nuvio.tv.livetv.data.DevicePerformancePrefs.isLowHeap(appContext) &&
                !com.nuvio.tv.livetv.data.DevicePerformancePrefs.promptShown(appContext) &&
                !com.nuvio.tv.livetv.data.PerformanceModeController.prioritized
        )
    }
    if (perfPrompt) {
        MuiConfirmDialog(
            title = androidx.compose.ui.res.stringResource(com.nuvio.tv.R.string.mui_perf_prompt_title),
            message = androidx.compose.ui.res.stringResource(com.nuvio.tv.R.string.mui_perf_prompt_message),
            confirmLabel = androidx.compose.ui.res.stringResource(com.nuvio.tv.R.string.mui_perf_prompt_yes),
            onConfirm = {
                com.nuvio.tv.livetv.data.PerformanceModeController.setPrioritized(appContext, true)
                com.nuvio.tv.livetv.data.DevicePerformancePrefs.setPromptShown(appContext)
                perfPrompt = false
            },
            onClose = {
                com.nuvio.tv.livetv.data.DevicePerformancePrefs.setPromptShown(appContext)
                perfPrompt = false
            },
            danger = false,
        )
    }

    var full by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var firstRunActive by rememberSaveable { mutableStateOf(false) }
    var firstRunHasExisting by rememberSaveable { mutableStateOf(false) }
    val showFirstRun = !full && (firstRunActive || !ui.hasSources)
    LaunchedEffect(ui.hasSources, full) {
        if (!full && !ui.hasSources && !firstRunActive) {
            firstRunHasExisting = false
            firstRunActive = true
        }
    }
    var channelMenu by remember { mutableStateOf<LiveChannel?>(null) }
    var guideMenu by remember { mutableStateOf<Pair<LiveChannel, EpgProgram?>?>(null) }
    var groupMenu by remember { mutableStateOf<ChannelGroup?>(null) }
    var pinFor by remember { mutableStateOf<ChannelGroup?>(null) }
    var toolsOpen by remember { mutableStateOf(false) }
    var displayOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    // Set by the category list: the group whose first channel should take the focus once it has loaded.
    var jumpGroup by remember { mutableStateOf<String?>(null) }
    var focusKey by remember { mutableStateOf<String?>(null) }
    var groupFocusTick by remember { mutableIntStateOf(0) }
    var groupRestoreTick by remember { mutableIntStateOf(0) }
    var guideRestoreTick by remember { mutableIntStateOf(0) }
    var focusTick by remember { mutableIntStateOf(0) }
    val lastChannel = remember { object { var key: String? = null } }
    // Kept here (not inside the browse page) so coming back from full screen or from a menu keeps the
    // position instead of starting again from the top.
    val channelState = rememberLazyListState()
    val groupState = rememberLazyListState()

    DisposableEffect(Unit) {
        vm.playback.attach()
        onDispose { vm.playback.detach() }
    }
    PauseLiveTvInBackground(vm.playback)
    KeepScreenAwake(pb.channelKey != null)
    LaunchedEffect(full) { LiveTvFullscreen.active.value = full }
    // Which channel was playing when full screen opened. Coming back to the list with that same channel
    // still playing, the lists stay exactly where they were (no re-centring, no category change); only
    // when you zapped to another channel in full screen does the list move to the one you are watching.
    var fullEnteredOn by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(full) { if (full) fullEnteredOn = pb.channelKey }
    // Only when the list had been shown before: arriving straight in full screen (from Sports or Multiview)
    // there is no earlier position, so the list opens on the channel's own category.
    val screenScope = rememberCoroutineScope()
    var listWasShown by remember { mutableStateOf(false) }
    // (Not counted while the screen is only passing through the list on its way into full screen.)
    LaunchedEffect(full) { if (!full) { delay(700); listWasShown = true } }
    val keepListPosition = !full && listWasShown && fullEnteredOn != null && fullEnteredOn == pb.channelKey
    DisposableEffect(Unit) { onDispose { LiveTvFullscreen.active.value = false } }

    val playing = remember(pb.channelKey, all) { pb.channelKey?.let { k -> all.firstOrNull { it.key == k } } }
    // The channel the full-screen player shows: a live channel from the list, or the video now playing
    // (a highlight, which is not in the list). The list itself keeps `playing` (null for a video).
    val playerChannel = playing ?: vm.playback.playingChannel
    val effectiveTab = if (settings.hideGuideButton) 0 else tab
    LaunchedEffect(settings.hideGuideButton, tab) {
        if (settings.hideGuideButton && tab != 0) {
            tab = 0
            guideMenu = null
            if (!full && channelMenu == null && groupMenu == null && pinFor == null &&
                !searchOpen && !displayOpen && !toolsOpen
            ) {
                if (playing != null) {
                    focusKey = playing.key
                    focusTick++
                } else {
                    groupRestoreTick++
                }
            }
        }
    }
    var previewRect by remember { mutableStateOf<Rect?>(null) }
    var rootPos by remember { mutableStateOf(Offset.Zero) }

    fun goFull(force: Boolean = false) {
        if (!force && playing == null && pb.channelKey == null) return
        vm.markFullscreenOpened()
        full = true
    }

    // Leaving full screen, by Back or by OK, always lands in Live TV: the channel list opens on the channel that is
    // playing (its category selected, its row selected), also for a game that was opened from Sports. The way back
    // to Sports is then the navigation bar. (The same for every sport.)
    // A video opened from Sports is the exception: it has no channel to land on, so Back goes back to Sports,
    // where it came from, and the video is stopped.
    fun exitFull(viaBack: Boolean) {
        val isVideo = pb.channelKey?.startsWith("video:") == true
        if (isVideo && com.nuvio.tv.livetv.sports.SportsLaunch.takeReturnToSports()) {
            vm.playback.stop()
            // Navigate while still full screen, and do not clear the full flag: the navigation pops Live TV,
            // so the screen is gone before the list could show. Clearing it first flashed the Live TV
            // channel list for a frame before Sports appeared.
            onReturnToSports()
            return
        }
        com.nuvio.tv.livetv.sports.SportsLaunch.clearReturn()
        full = false
        val recordingReturn = com.nuvio.tv.livetv.record.RecordingLaunch.takeReturn()
        if (recordingReturn != null || vm.catchup.value?.recordingId != null) {
            vm.stopRecordingPlayback()
            if (recordingReturn != null) onReturnTo(recordingReturn)
        }
    }

    // A replay or highlight that played to its end goes back where it was opened (Sports), not Live TV.
    // finishClip already stopped the player, so the channel key is gone and exitFull's video check
    // cannot tell it was a video; takeReturnToSports is the signal that it was opened from Sports.
    LaunchedEffect(Unit) {
        vm.playback.videoFinished.collect {
            if (com.nuvio.tv.livetv.sports.SportsLaunch.takeReturnToSports()) {
                onReturnToSports()
            } else {
                exitFull(true)
            }
        }
    }

    // Opening: a full screen request from Sports / Home / Reminders, a recording or replay, the
    // "start in full screen" setting, or "resume the last channel in the preview".
    LaunchedEffect(Unit) {
        if (LiveTvFullscreen.pending) {
            LiveTvFullscreen.pending = false
            com.nuvio.tv.livetv.record.RecordingLaunch.take()?.let { r ->
                if (!vm.playRecording(r.recordingId, r.fromStart, r.poster)) {
                    LiveTvNotice.show(appContext.getString(com.nuvio.tv.R.string.mui_livetv_recording_unplayable))
                    com.nuvio.tv.livetv.record.RecordingLaunch.takeReturn()?.let { onReturnTo(it) }
                    return@LaunchedEffect
                }
            }
            com.nuvio.tv.livetv.sports.SportsLaunch.takeCatchup()?.let { c ->
                vm.channelByKey(c.channelKey)?.let { ch -> vm.playCatchup(ch, c.program) }
            }
            listWasShown = false // straight into full screen: no earlier list position to keep
            full = true
            return@LaunchedEffect
        }
        com.nuvio.tv.livetv.sports.SportsLaunch.takeCatchup()?.let { c ->
            val ch = vm.channelByKey(c.channelKey)
            if (ch != null && vm.playCatchup(ch, c.program)) { full = true; return@LaunchedEffect }
        }
        if (vm.playbackState.value.channelKey == null && vm.uiState.value.hasSources && !firstRunActive) {
            val auto = vm.autoPlayCandidate()
            if (auto != null) { vm.preview(auto); full = true; return@LaunchedEffect }
            vm.resumeCandidate()?.let { vm.preview(it) }
        }
    }
    val requests by LiveTvFullscreen.requests.collectAsStateWithLifecycle()
    LaunchedEffect(requests) {
        if (requests > 0 && LiveTvFullscreen.pending) {
            LiveTvFullscreen.pending = false
            full = true
        }
    }

    // Coming back from Multiview to one channel: the redesigned screen takes the hand-off itself (it used to
    // fall back to the classic Live TV for this).
    val handoff by com.nuvio.tv.livetv.sports.SportsWatchLaunch.singleHandoff.collectAsStateWithLifecycle()
    val pendingHandoff = handoff
    if (pendingHandoff != null) {
        val source: com.nuvio.tv.livetv.sports.SportsWatchViewModel = hiltViewModel()
        DisposableEffect(source, pendingHandoff) {
            val lease = source.acquireViewing()
            onDispose {
                lease.close()
                com.nuvio.tv.livetv.sports.SportsWatchLaunch.cancelSingleHandoff(pendingHandoff)
            }
        }
        LaunchedEffect(pendingHandoff) {
            val h = pendingHandoff
            val channel = kotlinx.coroutines.withTimeoutOrNull(15_000L) {
                kotlinx.coroutines.flow.combine(source.currentProfile, source.allowedChannels) { profile, allowed ->
                    profile to allowed.firstOrNull { it.key == h.channelKey && source.mayPlay(it) }
                }.first { (profile, channel) -> profile != h.profileId || channel != null }.second
            }
            if (com.nuvio.tv.livetv.sports.SportsWatchLaunch.singleHandoff.value != h) return@LaunchedEffect
            if (channel == null || source.currentProfile.value != h.profileId || !source.mayPlay(channel)) {
                vm.playback.stop()
                com.nuvio.tv.livetv.sports.SportsWatchLaunch.cancelSingleHandoff(h)
                LiveTvNotice.show(appContext.getString(com.nuvio.tv.R.string.mui_livetv_stream_unavailable_profile))
                return@LaunchedEffect
            }
            vm.preview(channel)
            // No "back to Sports" here: quitting full screen opens this list on the channel (category, selection, playing).
            com.nuvio.tv.livetv.sports.SportsLaunch.clearReturn()
            com.nuvio.tv.livetv.sports.SportsLaunch.pickGame(h.eventId, channel.key)
            listWasShown = false // the list may have shown while the hand-off waited: open it on the channel's own category
            full = true
            com.nuvio.tv.livetv.sports.SportsWatchLaunch.finishSingleHandoff(h, source.currentProfile.value)
        }
    }

    MuiTheme {
    // The player and the menus over it use a 1280 design, the rest 1200. Only those are rescaled, so
    // going full screen doesn't re-lay out the screen or hand the video surface a new density.
    val baseWidth = if (showFirstRun) 1280f else 1200f
    val overlayWidth = if (full || showFirstRun) 1280f else 1200f
    MuiScale(designWidthDp = baseWidth) {
    Box(Modifier.fillMaxSize().muiKeySound().background(if (full || showFirstRun) Color.Black else Mui.Bg).onGloballyPositioned { rootPos = it.positionInWindow() }) {
        Box(Modifier.fillMaxSize()) {
            if (showFirstRun) {
                FirstRunHost(
                    origin = FirstRunOrigin.LIVE_TV,
                    hasExistingPlaylist = firstRunHasExisting,
                    hasChannels = ui.channels.isNotEmpty(),
                    onFinished = {
                        firstRunActive = false
                        focusKey = ui.channels.firstOrNull()?.key
                        focusTick++
                    }
                )
            } else if (!full) {
                MuiBrowse(
                    vm = vm, ui = ui, use24h = settings.use24HourClock,
                    favorites = user.favorites, playing = playing, videoHeight = pb.videoHeight, tab = effectiveTab,
                    qualities = if (settings.showQualityBadges) user.channelQuality else emptyMap(),
                    guessQuality = settings.showQualityBadges,
                    followKey = channelMenu?.key,
                    followGroup = groupMenu?.id,
                    showChannelNames = settings.showChannelNames,
                    twoLineChannelNames = settings.twoLineChannelNames,
                    markPlayingChannel = settings.markPlayingChannel,
                    showProgramTimes = settings.showProgramTimes,
                    showNowLine = settings.showNowLine,
                    hideGuideButton = settings.hideGuideButton,
                    hideChannelsButton = settings.hideChannelsButton,
                    channelState = channelState, groupState = groupState, reserveNavPill = reserveNavPill,
                    keepPosition = keepListPosition,
                    focusKey = focusKey, onFocusKeyUsed = { focusKey = null },
                    jumpGroup = jumpGroup, onJumpUsed = { jumpGroup = null },
                    groupFocusTick = groupFocusTick,
                    groupRestoreTick = groupRestoreTick,
                    guideRestoreTick = guideRestoreTick,
                    focusTick = focusTick,
                    onGuideMenu = { ch, p -> guideMenu = ch to p },
                    onChannelFocus = { lastChannel.key = it },
                    onTab = { tab = if (settings.hideGuideButton) 0 else it },
                    onSearch = { searchOpen = true },
                    onTools = { toolsOpen = true },
                    onFocusRestored = { focusKey = null },
                    onPickGroup = { g ->
                        if (g.locked) pinFor = g
                        else {
                            vm.selectGroup(g.id)
                            if (settings.browseByChannelName) jumpGroup = g.id
                        }
                    },
                    onGroupMenu = { groupMenu = it },
                    onChannelOk = { ch ->
                        if (pb.channelKey == ch.key) goFull()
                        else if (settings.openFullscreenOnSelect) { vm.preview(ch); goFull(force = true) }
                        else vm.preview(ch)
                    },
                    onChannelMenu = { channelMenu = it },
                    onWatch = { ch -> if (pb.channelKey != ch.key) vm.preview(ch); goFull() },
                    onMounted = {
                // First run may have requested the first channel row; never wipe that request.
                if (focusKey == null) focusKey = playing?.key
                if (focusKey == null) groupFocusTick++
            },
                    onPreviewRect = { previewRect = it },
                )
            }
            val r = previewRect
            // Inside MuiScale a dp is bigger or smaller than a real one: size the video from the scaled density.
            val sd = LocalDensity.current
            val videoModifier = when {
                full -> Modifier.fillMaxSize()
                effectiveTab == 0 && r != null -> Modifier
                    .offset { IntOffset((r.left - rootPos.x).roundToInt(), (r.top - rootPos.y).roundToInt()) }
                    .size(with(sd) { r.width.toDp() }, with(sd) { r.height.toDp() })
                    .clip(RoundedCornerShape(14.dp))
                else -> Modifier.size(1.dp)
            }
            if (!showFirstRun) {
            LivePlayerSurface(
                player = vm.playback.player,
                subtitleAppearance = settings.subtitleAppearance,
                useSurfaceView = true,
                modifier = videoModifier,
                // The mini player has rounded corners like the panel around it; full screen is square.
                cornerRadiusPx = if (!full && effectiveTab == 0 && r != null) with(sd) { 14.dp.toPx() } else 0f,
                onAttached = { vm.playback.onSurfaceAttached() },
                aspectMode = if (full) aspectModeOf(settings.aspectMode) else null,
                pictureShape = com.nuvio.tv.livetv.player.PictureShape.of(pb.channelKey?.let { shapes[it] }),
            )
            }
            MuiRescale(overlayWidth, baseWidth) { if (full) {
                val programs by vm.programs.collectAsStateWithLifecycle()
                val now by vm.now.collectAsStateWithLifecycle()
                MuiPlayer(
                    vm = vm, channel = playerChannel, pb = pb, programs = programs, now = now,
                    isFavorite = playing?.key in user.favorites,
                    menuOpen = channelMenu != null,
                    barStyle = settings.modernFullBar, use24h = settings.use24HourClock,
                    hideGuideButton = settings.hideGuideButton,
                    onExit = { viaBack -> exitFull(viaBack) },
                    onGuide = { full = false; tab = 1 },
                    onOptions = { channelMenu = it },
                    onOpenSports = onOpenSports,
                )
            } }
        }

        MuiRescale(overlayWidth, baseWidth) {
        guideMenu?.let { (ch, p) ->
            val now by vm.now.collectAsStateWithLifecycle()
            MuiGuideProgramMenu(
                vm = vm, channel = ch, program = p, now = now, use24h = settings.use24HourClock,
                onClose = { guideMenu = null; guideRestoreTick++ },
                onWatch = { c -> guideMenu = null; if (pb.channelKey != c.key) vm.preview(c); goFull() },
                onChannelMenu = { c -> guideMenu = null; channelMenu = c },
            )
        }
        channelMenu?.let { ch ->
            MuiChannelOptions(vm, ch, isFavorite = ch.key in user.favorites, channels = ui.channels, groupId = ui.selectedGroupId,
                onWatchFull = { goFull() },
                onWatch = { c -> if (pb.channelKey != c.key) vm.preview(c); goFull() },
                onOpenSettings = onOpenSettings, onFindInNuvio = onFindInNuvio, onOpenNuvioTitle = onOpenNuvioTitle,
                onClose = { channelMenu = null; focusKey = lastChannel.key ?: playing?.key; focusTick++ })
        }
        groupMenu?.let { g -> MuiCategoryOptions(vm, g, onClose = { groupMenu = null; groupRestoreTick++ }) }
        pinFor?.let { g ->
            var pinWrong by remember(g.id) { mutableStateOf(0) }
            MuiPinDialog(
                title = stringResource(com.nuvio.tv.R.string.mui_livetv_enter_pin), subtitle = g.title, confirmLabel = stringResource(com.nuvio.tv.R.string.mui_livetv_unlock),
                wrongCount = pinWrong,
                onDone = { pin ->
                    if (vm.unlockGroup(g, pin)) { vm.selectGroup(g.id); if (settings.browseByChannelName) jumpGroup = g.id; pinFor = null }
                    else pinWrong++
                },
                onClose = { pinFor = null },
            )
        }
        if (searchOpen) {
            MuiTextPrompt(
                title = stringResource(R.string.mui_search_channels), initial = ui.searchQuery,
                onDone = { q ->
                    searchOpen = false
                    if (q.isBlank()) vm.leaveSearch() else { vm.setSearchQuery(q); jumpGroup = ChannelGroup.SEARCH }
                },
                onClose = { searchOpen = false },
            )
        }
        if (displayOpen) MuiGuideDisplayPanel(vm, onClose = { displayOpen = false })
        if (toolsOpen) {
            MuiMenu(
                title = stringResource(R.string.mui_live_tv), subtitle = stringResource(R.string.mui_tools), onClose = { toolsOpen = false },
                items = listOf(
                    MuiItem(stringResource(com.nuvio.tv.R.string.mui_livetv_guide_display), hint = stringResource(com.nuvio.tv.R.string.mui_livetv_guide_display_hint), icon = Icons.Filled.Tune) { toolsOpen = false; displayOpen = true },
                    MuiItem(stringResource(R.string.mui_live_tv_settings)) { toolsOpen = false; onOpenSettings() },
                    MuiItem(stringResource(R.string.mui_recordings)) { toolsOpen = false; onOpenRecordings() },
                    MuiItem(stringResource(R.string.mui_multiview)) { toolsOpen = false; onOpenMultiview() },
                    MuiItem(stringResource(R.string.mui_refresh_playlists_and_guide)) { toolsOpen = false; vm.refresh() },
                ),
            )
        }
        }
    }
    }
    }
}

@Composable
private fun MuiBrowse(
    vm: LiveTvViewModel,
    ui: com.nuvio.tv.livetv.ui.LiveTvUiState,
    use24h: Boolean,
    favorites: List<String>,
    playing: LiveChannel?,
    videoHeight: Int,
    qualities: Map<String, String> = emptyMap(),
    /** Show the quality a channel's name announces while no played quality is known yet. */
    guessQuality: Boolean = false,
    /** The channel whose options drawer is open: while it is moved up or down the list follows it. */
    followKey: String? = null,
    /** The category whose options drawer is open: while it is moved the category list follows it. */
    followGroup: String? = null,
    showChannelNames: Boolean = true,
    twoLineChannelNames: Boolean = false,
    markPlayingChannel: Boolean = false,
    showProgramTimes: Boolean = false,
    showNowLine: Boolean = true,
    hideGuideButton: Boolean = false,
    hideChannelsButton: Boolean = false,
    tab: Int,
    channelState: LazyListState,
    groupState: LazyListState,
    reserveNavPill: Boolean,
    /** Coming back from full screen on the same channel: do not move the lists. */
    keepPosition: Boolean = false,
    focusKey: String?,
    onFocusKeyUsed: () -> Unit,
    jumpGroup: String?,
    onJumpUsed: () -> Unit,
    groupFocusTick: Int,
    groupRestoreTick: Int,
    guideRestoreTick: Int,
    focusTick: Int,
    onGuideMenu: (LiveChannel, EpgProgram?) -> Unit,
    onChannelFocus: (String) -> Unit,
    onTab: (Int) -> Unit,
    onSearch: () -> Unit,
    onTools: () -> Unit,
    onFocusRestored: () -> Unit,
    onPickGroup: (ChannelGroup) -> Unit,
    onGroupMenu: (ChannelGroup) -> Unit,
    onChannelOk: (LiveChannel) -> Unit,
    onChannelMenu: (LiveChannel) -> Unit,
    onWatch: (LiveChannel) -> Unit,
    onMounted: () -> Unit,
    onPreviewRect: (Rect) -> Unit,
) {
    val channelReq = remember { FocusRequester() }
    val groupReq = remember { FocusRequester() }
    val tabReq0 = remember { FocusRequester() }
    val tabReq1 = remember { FocusRequester() }
    val toolsReq = remember { FocusRequester() }
    var guidePillFocused by remember { mutableStateOf(false) }
    var channelsPillFocused by remember { mutableStateOf(false) }
    val hideGuideNow by rememberUpdatedState(hideGuideButton)
    val hideChannelsNow by rememberUpdatedState(hideChannelsButton)
    val activeTabReq: FocusRequester? = when {
        hideGuideButton -> null
        hideChannelsButton -> tabReq1
        tab == 1 -> tabReq1
        else -> tabReq0
    }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val k = LocalMuiK.current
    val groupRowPx = with(density) { 53.dp.toPx() }
    val channelRowPx = with(density) { 55.dp.toPx() }

    // Moving a channel up or down from its options: the list keeps that channel in the middle, in view,
    // while the drawer is open (the rows underneath change places, the cursor does not jump).
    val followIdx = remember(followKey, ui.channels) {
        if (followKey != null) ui.channels.indexOfFirst { it.key == followKey } else -1
    }
    var followSeen by remember { androidx.compose.runtime.mutableIntStateOf(-1) }
    LaunchedEffect(followKey, followIdx) {
        if (followKey == null) { followSeen = -1; return@LaunchedEffect }
        val before = followSeen
        followSeen = followIdx
        if (before >= 0 && followIdx >= 0 && before != followIdx) {
            withFrameNanos { }
            channelState.centerOn(followIdx, channelRowPx)
        }
    }

    // While the navigation menu is open it owns the remote: nothing here may pull the focus back.
    val sidebarOpen by rememberUpdatedState(com.nuvio.tv.LocalSidebarExpanded.current)
    var browseHasFocus by remember { mutableStateOf(false) }
    val cardsHasFocus = remember { mutableStateOf(false) }
    val groupsHasFocus = remember { mutableStateOf(false) }
    val programsState = vm.programs.collectAsStateWithLifecycle()
    val nowState = vm.now.collectAsStateWithLifecycle()
    val nowMinuteState = remember(nowState) {
        androidx.compose.runtime.derivedStateOf { nowState.value - nowState.value % 60_000L }
    }

    /** Puts the focus on the first of [reqs] that takes it, retrying while rows are still being composed. */
    suspend fun grab(vararg reqs: FocusRequester): Boolean {
        repeat(10) {
            if (sidebarOpen) return false
            for (r in reqs) {
                runCatching { r.requestFocus() }
                withFrameNanos { }
                if (browseHasFocus) return true
            }
            delay(60)
        }
        return false
    }

    val groups = remember(ui.groups, ui.selectedGroupId) {
        ui.groups.filter { it.id != ChannelGroup.SEARCH || it.id == ui.selectedGroupId }
    }
    // Search is the first row of the category list, above Favorites; null stands for it until a search is on.
    val rows: List<ChannelGroup?> = remember(groups) {
        val search = groups.firstOrNull { it.id == ChannelGroup.SEARCH }
        listOf(search) + groups.filter { it.id != ChannelGroup.SEARCH }
    }

    // Moving a category from its options: the category list keeps that category in the middle, in view.
    val followGroupIdx = remember(followGroup, rows) {
        if (followGroup != null) rows.indexOfFirst { it?.id == followGroup } else -1
    }
    var followGroupSeen by remember { androidx.compose.runtime.mutableIntStateOf(-1) }
    LaunchedEffect(followGroup, followGroupIdx) {
        if (followGroup == null) { followGroupSeen = -1; return@LaunchedEffect }
        val before = followGroupSeen
        followGroupSeen = followGroupIdx
        if (before >= 0 && followGroupIdx >= 0 && before != followGroupIdx) {
            withFrameNanos { }
            groupState.centerOn(followGroupIdx, groupRowPx)
        }
    }

    // On arriving (also when coming back from full screen): show the playing channel's group, centre
    // it in the category list, and centre the playing channel in the channel list.
    var arrivalGroup by remember { mutableStateOf<String?>(null) }
    var arrivalKnown by remember { mutableStateOf(playing == null || keepPosition) }
    var arrival by remember { mutableStateOf(playing != null && !keepPosition) }
    var groupCentered by remember { mutableStateOf(keepPosition) }
    LaunchedEffect(Unit) {
        arrivalGroup = if (keepPosition) null else playing?.let { vm.groupToShow(it) }
        arrivalKnown = true
        arrivalGroup?.let { vm.selectGroup(it) }
        onMounted()
    }
    LaunchedEffect(ui.selectedGroupId, rows.size, arrivalKnown) {
        if (groupCentered || !arrivalKnown) return@LaunchedEffect
        val idx = rows.indexOfFirst { (it?.id ?: "") == ui.selectedGroupId }
        if (idx < 0) {
            // The remembered group is gone (playlist changed): show the list from the top instead
            // of leaving it hidden waiting for a group that will never arrive.
            if (rows.size > 1 && ui.hasSources) { delay(150); groupState.scrollToItem(0); groupCentered = true }
            return@LaunchedEffect
        }
        if (arrivalGroup != null && ui.selectedGroupId != arrivalGroup) return@LaunchedEffect
        // Groups arrive in waves on a cold start. Positioning on a half-loaded list, then again on
        // the full one, reads as the list racing from the bottom to the top. Wait until the list
        // stops growing (any growth restarts this effect), then jump straight to the place: the
        // list is hidden until then, so it simply appears where it belongs.
        delay(150)
        groupState.centerOn(idx, groupRowPx)
        withFrameNanos { }
        groupCentered = true
    }
    // OK on a category: once its channels are in, jump to the first one. Also when that category is the one
    // already selected (nothing loads then, so this runs straight away). The focus is taken BEFORE the request
    // is cleared: clearing it first restarted this effect and cancelled the focus move half way.
    LaunchedEffect(jumpGroup, ui.selectedGroupId, ui.channels) {
        val target = jumpGroup ?: return@LaunchedEffect
        if (ui.selectedGroupId == target && ui.channels.isNotEmpty()) {
            onFocusKeyUsed() // a stale "focus this channel" would leave the first row without the focus target
            channelState.scrollToItem(0)
            withFrameNanos { }
            withFrameNanos { }
            var landed = false
            repeat(10) {
                if (landed || sidebarOpen) return@repeat
                runCatching { channelReq.requestFocus() }
                withFrameNanos { }
                if (browseHasFocus && !groupsHasFocus.value) landed = true else delay(60)
            }
            onJumpUsed()
        }
    }
    LaunchedEffect(jumpGroup) { if (jumpGroup != null) channelState.scrollToItem(0) }
    // Focus a given channel (the playing one on arrival, the one you were on after a menu closes).
    // Falls back to the category list and then the tabs, so the focus is never left nowhere.
    LaunchedEffect(focusKey, focusTick, ui.channels) {
        val key = focusKey ?: return@LaunchedEffect
        val idx = ui.channels.indexOfFirst { it.key == key }
        if (idx >= 0) {
            val shown = channelState.layoutInfo.visibleItemsInfo.any { it.index == idx }
            if (arrival || !shown) channelState.centerOn(idx, channelRowPx)
            arrival = false
            withFrameNanos { }
            withFrameNanos { }
            if (activeTabReq != null) grab(channelReq, groupReq, activeTabReq)
            else grab(channelReq, groupReq)
        } else if (ui.channels.isNotEmpty() || !ui.hasSources) {
            if (!groupCentered) return@LaunchedEffect
            if (activeTabReq != null) grab(groupReq, activeTabReq) else grab(groupReq, channelReq)
        } else return@LaunchedEffect
        onFocusRestored()
    }
    LaunchedEffect(groupFocusTick) {
        if (groupFocusTick > 0 && playing == null) {
            val idx = rows.indexOfFirst { (it?.id ?: "") == ui.selectedGroupId }.coerceAtLeast(0)
            groupState.centerOn(idx, groupRowPx)
            delay(60)
            if (activeTabReq != null) grab(groupReq, activeTabReq) else grab(groupReq, channelReq)
        }
    }
    LaunchedEffect(groupRestoreTick) {
        if (groupRestoreTick > 0) {
            val idx = rows.indexOfFirst { (it?.id ?: "") == ui.selectedGroupId }
                .let { if (hideGuideButton || hideChannelsButton) it.coerceAtLeast(0) else it }
            if (idx >= 0 && groupState.layoutInfo.visibleItemsInfo.none { it.index == idx }) groupState.centerOn(idx, groupRowPx)
            delay(40)
            if (activeTabReq != null) grab(groupReq, activeTabReq) else grab(groupReq, channelReq)
        }
    }
    LaunchedEffect(hideGuideButton, hideChannelsButton) {
        val strandedOnGuide = hideGuideButton && guidePillFocused
        val strandedOnChannels = (hideGuideButton || hideChannelsButton) && channelsPillFocused
        if (strandedOnGuide || strandedOnChannels) {
            if (strandedOnGuide || hideGuideButton) guidePillFocused = false
            if (strandedOnChannels) channelsPillFocused = false
            if (tab == 1 && !hideGuideButton) {
                grab(tabReq1, toolsReq)
            } else {
                val idx = rows.indexOfFirst { (it?.id ?: "") == ui.selectedGroupId }.coerceAtLeast(0)
                if (groupState.layoutInfo.visibleItemsInfo.none { it.index == idx }) groupState.centerOn(idx, groupRowPx)
                withFrameNanos { }
                grab(groupReq, channelReq)
            }
        }
    }

    // Back inside the channel list (or the preview) goes to the categories; Back there does what it always did.
    ChannelsBackHandler(
        active = tab == 0,
        cardsHasFocus = cardsHasFocus,
        groupsHasFocus = groupsHasFocus,
    ) {
        scope.launch {
            val idx = rows.indexOfFirst { (it?.id ?: "") == ui.selectedGroupId }
                .let { if (hideGuideButton || hideChannelsButton) it.coerceAtLeast(0) else it }
            if (idx >= 0 && groupState.layoutInfo.visibleItemsInfo.none { it.index == idx }) groupState.centerOn(idx, groupRowPx)
            withFrameNanos { }
            if (activeTabReq != null) grab(groupReq, activeTabReq) else grab(groupReq, channelReq)
        }
    }

    // A view over the channels, not a copy: the prefetch only ever reads the rows near the screen.
    PrefetchLogos(channelState, remember(ui.channels) { LogosOf(ui.channels) }, logoHeight = 42.dp)
    // Built-in placeholder categories (Favorites/Recent/All) emit with count 0 before playlists finish loading.
    val hasRealPlaylistGroups = remember(rows) {
        rows.any { g ->
            g != null &&
                g.id != ChannelGroup.FAVORITES &&
                g.id != ChannelGroup.RECENT &&
                g.id != ChannelGroup.ALL &&
                g.id != ChannelGroup.SEARCH
        }
    }
    val selectedGroup = remember(groups, ui.selectedGroupId) { groups.firstOrNull { it.id == ui.selectedGroupId } }
    val expectChannels = ui.hasSources && (!hasRealPlaylistGroups || selectedGroup == null || selectedGroup.count > 0)
    val loadContext = androidx.compose.ui.platform.LocalContext.current
    val repository = remember(loadContext) {
        dagger.hilt.android.EntryPointAccessors.fromApplication(loadContext.applicationContext, com.nuvio.tv.livetv.ui.LoadingEntryPoint::class.java).liveTvRepository()
    }
    val repoLoading by remember(repository) {
        repository.status.map { it.loading }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = repository.status.value.loading)
    // Nothing loaded at all (first start after an update): allow much longer before saying "no channels".
    val nothingLoaded = groups.all { it.count == 0 }
    var groupsSettled by remember { mutableStateOf(false) }
    LaunchedEffect(ui.hasSources, hasRealPlaylistGroups, nothingLoaded) {
        if (!ui.hasSources || hasRealPlaylistGroups) { groupsSettled = false; return@LaunchedEffect }
        delay(if (nothingLoaded) 45_000L else 10_000L)
        groupsSettled = true
    }
    var channelsSettled by remember(ui.selectedGroupId) { mutableStateOf(false) }
    LaunchedEffect(ui.hasSources, ui.selectedGroupId, ui.channels.isEmpty(), expectChannels, nothingLoaded) {
        if (!expectChannels || ui.channels.isNotEmpty()) { channelsSettled = false; return@LaunchedEffect }
        delay(if (nothingLoaded) 45_000L else 6_000L)
        channelsSettled = true
    }
    val showGroupsShimmer = !groupCentered || (ui.hasSources && !hasRealPlaylistGroups && (repoLoading || !groupsSettled))
    val showChannelsShimmer = ui.hasSources && ui.channels.isEmpty() &&
        ((repoLoading && (expectChannels || nothingLoaded)) || (expectChannels && !channelsSettled))
    val shimmerState = rememberPlaceholderShimmerOffsetState(
        label = "liveTvShimmer",
        active = ModernPrefs.animationsOn && (showGroupsShimmer || showChannelsShimmer),
    )
    val favoriteSet = remember(favorites) { favorites.toHashSet() }
    val firstChannelKey = ui.channels.firstOrNull()?.key
    // Design frame: the same margin on both sides (and the bottom), so Channels and Guide line up and
    // nothing touches or passes the screen edge; the pills sit 27 from the top.
    Column(
        Modifier.fillMaxSize().muiTopBarInset(reserveNavPill, 27.dp, 50.dp).padding(start = MuiMargin, end = MuiMargin, bottom = MuiMargin)
            .onFocusChanged { browseHasFocus = it.hasFocus }
            .muiHoldLeftStopsAtEdge(),
    ) {
        // ---- top bar: coming up from the lists always lands on the tab you are on
        Row(
            // The floating navigation pill sits in the top-left corner: the tabs start after its measured edge.
            Modifier.fillMaxWidth().height(50.dp).muiNavPillInset(reserveNavPill, MuiMargin)
                .focusProperties {
                    enter = { activeTabReq ?: toolsReq }
                }
                .focusGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Down from the Channels tab lands on the category you are in, not on whichever row is below it.
            val downToList = Modifier.onPreviewKeyEvent { e ->
                if (tab == 0 && e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) {
                    scope.launch {
                        val idx = rows.indexOfFirst { (it?.id ?: "") == ui.selectedGroupId }
                        if (idx >= 0 && groupState.layoutInfo.visibleItemsInfo.none { it.index == idx }) groupState.centerOn(idx, groupRowPx)
                        withFrameNanos { }
                        grab(groupReq, channelReq)
                    }
                    true
                } else false
            }
            if (!hideChannelsButton) {
                MuiPill(
                    stringResource(R.string.mui_channels),
                    selected = tab == 0,
                    requester = tabReq0,
                    vector = Icons.Filled.Tv,
                    modifier = downToList
                        .focusProperties { canFocus = !hideGuideButton }
                        .onFocusChanged { if (it.hasFocus || (!hideGuideNow && !hideChannelsNow)) channelsPillFocused = it.hasFocus },
                    onClick = { onTab(0) },
                )
            }
            if (!hideChannelsButton && !hideGuideButton) {
                Spacer(Modifier.width(10.dp))
            }
            if (!hideGuideButton) {
                MuiPill(
                    stringResource(R.string.mui_guide),
                    selected = tab == 1,
                    requester = tabReq1,
                    vector = Icons.Filled.CalendarMonth,
                    modifier = downToList.onFocusChanged { if (it.hasFocus || !hideGuideNow) guidePillFocused = it.hasFocus },
                    onClick = { onTab(1) },
                )
            }
            if (com.nuvio.tv.BuildConfig.IS_IPTV_ONLY && hideGuideButton && hideChannelsButton) {
                muiTopBarLogoDrawable?.let { logoRes ->
                    BrandWordmark(
                        modifier = Modifier
                            .padding(start = 6.dp)
                            .offset(y = 3.dp)
                            .height(40.dp)
                            .widthIn(max = 120.dp),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        drawableOverride = logoRes,
                        colorFilter = ColorFilter.tint(Mui.Dim),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            MuiRoundButton(Icons.Filled.Tune, modifier = Modifier.focusRequester(toolsReq), size = 44.dp, onClick = onTools)
            Spacer(Modifier.width(18.dp))
            TopBarClock(nowMinuteState, use24h)
        }
        Spacer(Modifier.height(if (tab == 1) 16.dp else 29.dp))

        if (tab == 1) {
            GuideTabContent(
                vm = vm, channels = ui.channels, programsState = programsState, nowState = nowState, use24h = use24h,
                playingKey = playing?.key,
                groupTitle = groups.firstOrNull { it.id == ui.selectedGroupId }?.title ?: "",
                restoreTick = guideRestoreTick,
                showChannelNames = showChannelNames,
                twoLineChannelNames = twoLineChannelNames,
                markPlayingChannel = markPlayingChannel,
                showProgramTimes = showProgramTimes,
                showNowLine = showNowLine,
                onWatch = onWatch, onChannelMenu = onChannelMenu,
                onProgramMenu = onGuideMenu,
            )
            return@Column
        }

        val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val routeEndToTools = hideGuideButton && playing == null
        val routeCategoryEndToTools = routeEndToTools && ui.channels.isEmpty()
        Row(
            Modifier.fillMaxSize().onFocusChanged { cardsHasFocus.value = it.hasFocus },
            horizontalArrangement = Arrangement.spacedBy(17.dp),
        ) {
            // ---- categories
            val hasSelectedGroup = remember(rows, ui.selectedGroupId) {
                rows.any { it != null && it.id == ui.selectedGroupId }
            }
            Box(Modifier.weight(260f).fillMaxHeight().muiCard().onFocusChanged { groupsHasFocus.value = it.hasFocus }) {
                MuiCenterScroll {
                LazyColumn(
                    Modifier.fillMaxSize().alpha(if (showGroupsShimmer) 0f else 1f), state = groupState,
                    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 7.dp, bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    itemsIndexed(rows, key = { _, g -> g?.id ?: "*search" }, contentType = { _, _ -> "cat_row" }) { i, g ->
                        val selected = g != null && g.id == ui.selectedGroupId
                        val needsFocusProps = (i == 0 && (hideGuideButton || hideChannelsButton)) ||
                            i == rows.lastIndex || routeCategoryEndToTools
                        val rowMod = if (needsFocusProps) Modifier.focusProperties {
                            if (i == 0 && (hideGuideButton || hideChannelsButton)) {
                                up = activeTabReq ?: FocusRequester.Cancel
                            }
                            if (i == rows.lastIndex) down = FocusRequester.Cancel
                            if (routeCategoryEndToTools) {
                                if (isRtl) left = toolsReq else right = toolsReq
                            }
                        } else Modifier
                        CategoryRow(
                            g, selected, if (selected || ((hideGuideButton || hideChannelsButton) && !hasSelectedGroup && i == 0)) groupReq else null,
                            modifier = rowMod,
                            onOk = { if (g == null || g.id == ChannelGroup.SEARCH) onSearch() else onPickGroup(g) },
                            onLong = { if (g != null && g.id != ChannelGroup.SEARCH) onGroupMenu(g) },
                        )
                    }
                }
                }
                if (showGroupsShimmer) MuiCategoryShimmer(shimmerState)
                ListFade(Modifier.align(Alignment.BottomCenter))
            }

            // ---- channels
            val towardCategories = if (isRtl) Key.DirectionRight else Key.DirectionLeft
            Box(
                Modifier.weight(458f).fillMaxHeight().muiCard()
                    // Left (the way to the categories) goes to the category you are in, centred in its list,
                    // never to whichever category happens to sit level with the channel.
                    .onPreviewKeyEvent { e ->
                        if (e.key == towardCategories) {
                            if (e.type == KeyEventType.KeyDown) {
                                scope.launch {
                                    val idx = rows.indexOfFirst { (it?.id ?: "") == ui.selectedGroupId }
                                        .let { if (hideGuideButton || hideChannelsButton) it.coerceAtLeast(0) else it }
                                    if (idx >= 0) groupState.centerOn(idx, groupRowPx)
                                    withFrameNanos { }
                                    if (activeTabReq != null) grab(groupReq, activeTabReq) else grab(groupReq, channelReq)
                                }
                            }
                            true
                        } else false
                    },
            ) {
                if (showChannelsShimmer) {
                    MuiChannelShimmer(shimmerState)
                } else if (ui.channels.isEmpty()) {
                    MuiText(
                        stringResource(R.string.mui_no_channels_here),
                        size = 17, color = Mui.Dim, modifier = Modifier.padding(24.dp),
                    )
                }
                MuiCenterScroll {
                LazyColumn(
                    Modifier.fillMaxSize(), state = channelState,
                    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    itemsIndexed(ui.channels, key = { _, c -> c.key }, contentType = { _, _ -> "ch_row" }) { i, ch ->
                        val isFirstOrTarget = if (focusKey != null) ch.key == focusKey else ch.key == firstChannelKey
                        // Before it has ever played, the quality its own name or category announces (no network).
                        val guessedQuality = if (guessQuality) remember(ch.key, ch.name, ch.group) { com.nuvio.tv.livetv.model.QualityGuess.of(ch.name, ch.group) } else null
                        ChannelRow(
                            ch = ch, programsState = programsState, nowMinuteState = nowMinuteState,
                            playing = ch.key == playing?.key, favorite = ch.key in favoriteSet, quality = qualities[ch.key] ?: guessedQuality,
                            requester = if (isFirstOrTarget) channelReq else null,
                            // The ends of the list are ends: Down on the last channel does nothing; Up on the first
                            // channel does nothing on full or when the Guide button is hidden, otherwise jumps to the active tab on iptv.
                            modifier = if (i == 0 || i == ui.channels.lastIndex || routeEndToTools) Modifier.focusProperties {
                                if (i == 0) {
                                    up = if (!hideGuideButton && com.nuvio.tv.BuildConfig.IS_IPTV_ONLY) {
                                        activeTabReq ?: FocusRequester.Cancel
                                    } else {
                                        FocusRequester.Cancel
                                    }
                                }
                                if (i == ui.channels.lastIndex) down = FocusRequester.Cancel
                                if (routeEndToTools) {
                                    if (isRtl) left = toolsReq else right = toolsReq
                                }
                            } else Modifier,
                            onOk = { onChannelOk(ch) }, onLong = { onChannelMenu(ch) },
                            onFocus = { onChannelFocus(ch.key) },
                        )
                    }
                }
                }
                ListFade(Modifier.align(Alignment.BottomCenter))
            }

            // ---- preview + info
            Box(Modifier.weight(387f).fillMaxHeight().muiCard()) {
                PreviewInfo(
                    playing = playing, programsState = programsState, nowState = nowState, nowMinuteState = nowMinuteState, use24h = use24h,
                    quality = qualityLabel(videoHeight),
                    onOptions = { playing?.let(onChannelMenu) }, onRect = onPreviewRect,
                )
            }
        }
    }
}

/** Scrolls so that item [index] lands in the middle of the list (or as near as the ends allow). */
private suspend fun LazyListState.centerOn(index: Int, rowPx: Float) {
    val view = layoutInfo.viewportSize.height.toFloat()
    val rows = if (view > 0f) view / rowPx else 8f
    scrollToItem((index - ((rows - 1f) / 2f).toInt()).coerceAtLeast(0))
}

/** 1080 / 720 / 4K label from the stream's height, or null when it is not known yet. */
internal fun qualityLabel(height: Int): String? = when {
    height >= 2000 -> "4K"
    height >= 1000 -> "1080p"
    height >= 700 -> "720p"
    height > 0 -> "${height}p"
    else -> null
}

/** The soft fade where the lists run off the bottom of their card. */
@Composable
private fun ListFade(modifier: Modifier = Modifier) {
    val card = Mui.Card
    val brush = remember(card) { androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, card)) }
    Box(
        modifier.fillMaxWidth().height(70.dp)
            .background(brush),
    )
}

private val ICON_SPORT = listOf("sport", "football", "soccer", "match", "liga", "premier", "nba", "nfl", "ufc", "dazn", "bein")
private val ICON_MOVIE = listOf("movie", "cinema", "film", "vod")
private val ICON_NEWS = listOf("news", "info", "actualit")
private val ICON_KIDS = listOf("kid", "child", "cartoon", "junior", "anime")
private val ICON_MUSIC = listOf("music", "musique", "mtv", "hits")
private val ICON_RADIO = listOf("radio")
private val ICON_DOCS = listOf("doc", "discovery", "nature", "history", "explor")
private val ICON_WORLD = listOf("world", "global", "inter", "4k", "uhd", "hd")

/** A vector icon for categories that have no country flag, picked from the words in the title. */
private fun categoryIcon(title: String): ImageVector {
    val t = title.lowercase()
    return when {
        ICON_SPORT.any { it in t } -> Icons.Filled.SportsSoccer
        ICON_MOVIE.any { it in t } -> Icons.Filled.Movie
        ICON_NEWS.any { it in t } -> Icons.Filled.Info
        ICON_KIDS.any { it in t } -> Icons.Filled.ChildCare
        ICON_MUSIC.any { it in t } -> Icons.Filled.MusicNote
        ICON_RADIO.any { it in t } -> Icons.Filled.Radio
        ICON_DOCS.any { it in t } -> Icons.Filled.Explore
        ICON_WORLD.any { it in t } -> Icons.Filled.Public
        else -> Icons.Filled.Tv
    }
}

@Composable
private fun CategoryRow(
    g: ChannelGroup?,
    selected: Boolean,
    requester: FocusRequester?,
    modifier: Modifier = Modifier,
    onOk: () -> Unit,
    onLong: () -> Unit,
) {
    MuiFocusBox(
        modifier.fillMaxWidth(), shape = RowShape, scale = 1f, ring = false,
        requester = requester, onClick = onOk, onLong = onLong, fill = Mui.Focus,
    ) { focused ->
        val lit = selected || focused
        val accent = Mui.accent
        Row(
            Modifier.fillMaxWidth().height(48.dp)
                // The category you are in stays tinted in the accent colour with a bar at its edge,
                // whichever list the cursor is in.
                .then(
                    if (selected) Modifier.clip(RowShape).background(accent.copy(alpha = 0.16f)).drawBehind {
                        drawRoundRect(
                            accent, Offset(0f, size.height * 0.24f), Size(4.dp.toPx(), size.height * 0.52f),
                            androidx.compose.ui.geometry.CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                        )
                    } else Modifier
                )
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A 24 px slot so every name lines up: Search / Favorites / Recents / All channels have
            // their own icon, countries their flag, everything else an icon picked from its name.
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                val tint = if (lit) Mui.Text else Mui.Dim
                when (g?.id) {
                    null, ChannelGroup.SEARCH -> Icon(Icons.Filled.Search, null, tint = tint, modifier = Modifier.size(22.dp))
                    ChannelGroup.FAVORITES -> Icon(Icons.Filled.Star, null, tint = Mui.Star, modifier = Modifier.size(22.dp))
                    ChannelGroup.RECENT -> Icon(Icons.Filled.History, null, tint = tint, modifier = Modifier.size(22.dp))
                    ChannelGroup.ALL -> Icon(Icons.Filled.GridView, null, tint = tint, modifier = Modifier.size(20.dp))
                    else -> {
                        val title = g?.title.orEmpty()
                        val flagsOn = ModernPrefs.flags
                        val flag = remember(title, flagsOn) { if (flagsOn) MuiFlags.detect(title) else null }
                        when (flag) {
                            MuiFlags.GLOBE -> MuiGlobe(24.dp)
                            null -> {
                                val icon = remember(title) { categoryIcon(title) }
                                Icon(icon, null, tint = tint, modifier = Modifier.size(21.dp))
                            }
                            else -> MuiFlag(flag, 24.dp)
                        }
                    }
                }
            }
            Spacer(Modifier.width(15.dp))
            MuiText(
                when (g?.id) { null -> stringResource(R.string.mui_search); ChannelGroup.RECENT -> stringResource(R.string.mui_recents); else -> g?.title.orEmpty() },
                size = 17, weight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                color = if (lit) Mui.Text else Mui.Dim, modifier = Modifier.weight(1f),
            )
            if (g?.locked == true) Icon(Icons.Filled.Lock, null, tint = Mui.Dim, modifier = Modifier.padding(end = 6.dp).size(15.dp))
            if (g != null) MuiText("${g.count}", size = 16, weight = FontWeight.SemiBold, color = Mui.Dim)
        }
    }
}

private class LogosOf(private val channels: List<LiveChannel>) : AbstractList<String?>() {
    override val size: Int get() = channels.size
    override fun get(index: Int): String? = channels[index].logo
}

@Composable
private fun ChannelRow(
    ch: LiveChannel,
    programsState: androidx.compose.runtime.State<Map<String, List<EpgProgram>>>,
    nowMinuteState: androidx.compose.runtime.State<Long>,
    playing: Boolean,
    favorite: Boolean,
    quality: String? = null,
    requester: FocusRequester?,
    modifier: Modifier = Modifier,
    onOk: () -> Unit,
    onLong: () -> Unit,
    onFocus: () -> Unit,
) {
    MuiFocusBox(
        modifier.fillMaxWidth(), shape = RowShape, scale = 1f, ring = false,
        requester = requester, onClick = onOk, onLong = onLong, fill = Mui.Focus,
        onFocusChange = { if (it) onFocus() },
    ) { focused ->
        val accent = Mui.accent
        Row(
            Modifier.fillMaxWidth().height(52.dp)
                .then(if (focused) Modifier.clip(RowShape) else Modifier)
                .then(if (playing) Modifier.background(accent.copy(alpha = 0.16f), RowShape) else Modifier)
                .then(
                    // The cursor: a bold accent bar at the row's edge while you browse channels.
                    if (focused) Modifier.drawBehind {
                        drawRoundRect(
                            accent, Offset(0f, size.height * 0.18f), Size(5.dp.toPx(), size.height * 0.64f),
                            androidx.compose.ui.geometry.CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
                        )
                    } else Modifier
                )
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MuiText("${ch.number}", size = 16, weight = FontWeight.Medium, color = Mui.Dim, modifier = Modifier.width(57.dp))
            MuiLogo(ch.logo, 42.dp, name = ch.name)
            Spacer(Modifier.width(15.dp))
            Column(Modifier.weight(1f)) {
                MuiText(ch.name, size = 17, weight = FontWeight.SemiBold)
                ChannelRowProgramTitle(ch.key, programsState, nowMinuteState)
            }
            if (favorite) Icon(Icons.Filled.Star, null, tint = Mui.Star, modifier = Modifier.padding(start = 8.dp).size(20.dp))
            if (playing) MuiPlayingBars(Modifier.padding(start = 10.dp), color = accent, size = 22.dp)
            // SD / HD / FHD / 4K at the right end, from the last real picture size of this channel.
            if (quality != null) MuiQualityBadge(quality, focused, Modifier.padding(start = 10.dp))
        }
    }
}

/** A small outlined tag; always the last thing in a channel row so the tags line up. */
@Composable
internal fun MuiQualityBadge(text: String, emphasised: Boolean, modifier: Modifier = Modifier) {
    val c = if (emphasised) Mui.Text else Mui.Dim
    Box(
        modifier.border(1.dp, c.copy(alpha = 0.7f), QualityBadgeShape).padding(horizontal = 6.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) { MuiText(text, size = 12, weight = FontWeight.Bold, color = c) }
}

@Composable
private fun PreviewInfo(
    playing: LiveChannel?,
    programsState: androidx.compose.runtime.State<Map<String, List<EpgProgram>>>,
    nowState: androidx.compose.runtime.State<Long>,
    nowMinuteState: androidx.compose.runtime.State<Long>,
    use24h: Boolean,
    quality: String?,
    onOptions: () -> Unit,
    onRect: (Rect) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        // The video sits here (the screen draws it into this box).
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp)).background(Color.Black)
            .onGloballyPositioned { onRect(it.boundsInWindow()) }) {
            if (playing != null) MuiLiveTag(Modifier.align(Alignment.TopStart).padding(10.dp), dot = true, solid = true)
            if (playing != null && quality != null) {
                Box(Modifier.align(Alignment.BottomEnd).padding(10.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xCC000000))
                    .padding(horizontal = 9.dp, vertical = 3.dp)) { MuiText(quality, size = 14, weight = FontWeight.SemiBold) }
            }
        }
        Spacer(Modifier.height(14.dp))
        if (playing == null) {
            Column(Modifier.padding(horizontal = 6.dp)) {
                MuiText(stringResource(R.string.mui_pick_a_channel_to_watch), size = 17, weight = FontWeight.Bold)
                MuiText(stringResource(R.string.mui_ok_plays_it_here_ok_again_opens_it_ful), size = 14, color = Mui.Dim, maxLines = 2, modifier = Modifier.padding(top = 6.dp))
            }
            return@Column
        }
        val now = nowMinuteState.value
        val list by remember(playing.key, programsState) {
            androidx.compose.runtime.derivedStateOf { programsState.value[playing.key] }
        }
        val cur = remember(list, now) { findProgramAt(list, now) }
        val next = remember(list, now, cur) { findNextProgramAt(list, now, exclude = cur) }
        if (cur == null && next == null) {
            // No guide: the empty state sits at the left, straight under the picture.
            Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                MuiText(playing.name, size = 17, weight = FontWeight.Bold, maxLines = 2)
                MuiText(stringResource(R.string.mui_no_guide_for_this_channel), size = 14, color = Mui.Dim, modifier = Modifier.padding(top = 4.dp))
            }
        } else Row(Modifier.padding(horizontal = 0.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.width(75.dp).padding(start = 0.dp)) {
                if (cur != null) {
                    MuiText(formatClock(cur.startMs, use24h), size = 15, weight = FontWeight.SemiBold)
                    MuiLiveTag(Modifier.padding(top = 6.dp))
                }
            }
            Column(Modifier.weight(1f)) {
                MuiText(cur?.title ?: stringResource(com.nuvio.tv.R.string.mui_livetv_no_guide_channel), size = 17, weight = FontWeight.Bold, maxLines = 2)
                MuiText(listOfNotNull(cur?.category, playing.name).joinToString(" · "), size = 14, color = Mui.Dim, modifier = Modifier.padding(top = 2.dp))
                if (cur != null) {
                    PreviewProgressBar(cur, nowState)
                    MuiText(stringResource(com.nuvio.tv.R.string.mui_livetv_min_left, ((cur.stopMs - now) / 60_000L).coerceAtLeast(0).toInt()), size = 14, color = Mui.Dim, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
        if (next != null) {
            Box(Modifier.padding(top = 14.dp, bottom = 14.dp, start = 75.dp).fillMaxWidth().height(1.dp).background(Mui.Line))
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.width(75.dp)) {
                    MuiText(formatClock(next.startMs, use24h), size = 15, color = Mui.Dim, weight = FontWeight.SemiBold)
                    MuiNextTag(Modifier.padding(top = 6.dp))
                }
                Column(Modifier.weight(1f)) {
                    MuiText(next.title, size = 17, weight = FontWeight.Bold, color = Mui.Dim)
                    MuiText(next.category ?: "", size = 14, color = Mui.Dim, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Row(Modifier.padding(start = 6.dp, end = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            MuiText(stringResource(R.string.mui_hold_ok_for_channel_options), size = 14, color = Mui.Dim, maxLines = 2, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            MuiPill(stringResource(R.string.mui_options), selected = false, vector = Icons.Filled.MoreHoriz, height = 42.dp, off = Mui.Raised, onClick = onOptions)
        }
    }
}

/** Exact-geometry skeleton for the categories column; shares the single screen shimmer clock and takes no focus. */
@Composable
private fun MuiCategoryShimmer(shimmerState: androidx.compose.runtime.State<Float>, rows: Int = 14) {
    Column(
        Modifier.fillMaxSize().padding(start = 8.dp, end = 8.dp, top = 7.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        repeat(rows) { i ->
            val nameFraction = when (i % 4) {
                0 -> 0.56f
                1 -> 0.74f
                2 -> 0.48f
                else -> 0.66f
            }
            Row(
                Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(24.dp).clip(RoundedCornerShape(7.dp)).placeholderCardShimmer(shimmerState, Mui.Raised))
                Spacer(Modifier.width(15.dp))
                Box(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth(nameFraction).height(13.dp).clip(RoundedCornerShape(4.dp)).placeholderCardShimmer(shimmerState, Mui.Raised))
                }
                Spacer(Modifier.width(12.dp))
                Box(Modifier.width(26.dp).height(12.dp).clip(RoundedCornerShape(4.dp)).placeholderCardShimmer(shimmerState, Mui.Raised))
            }
        }
    }
}

/** Exact-geometry skeleton for the channels list; shares the single screen shimmer clock and takes no focus. */
@Composable
private fun MuiChannelShimmer(shimmerState: androidx.compose.runtime.State<Float>, rows: Int = 14) {
    Column(
        Modifier.fillMaxSize().padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        repeat(rows) { i ->
            val nameFraction = when (i % 4) {
                0 -> 0.52f
                1 -> 0.68f
                2 -> 0.44f
                else -> 0.60f
            }
            val subFraction = when (i % 3) {
                0 -> 0.40f
                1 -> 0.54f
                else -> 0.34f
            }
            Row(
                Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(57.dp), contentAlignment = Alignment.CenterStart) {
                    Box(Modifier.width(34.dp).height(12.dp).clip(RoundedCornerShape(4.dp)).placeholderCardShimmer(shimmerState, Mui.Raised))
                }
                Box(Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)).placeholderCardShimmer(shimmerState, Mui.Raised))
                Spacer(Modifier.width(15.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.fillMaxWidth(nameFraction).height(13.dp).clip(RoundedCornerShape(4.dp)).placeholderCardShimmer(shimmerState, Mui.Raised))
                    Box(Modifier.fillMaxWidth(subFraction).height(10.dp).clip(RoundedCornerShape(4.dp)).placeholderCardShimmer(shimmerState, Mui.Raised))
                }
                Box(
                    Modifier.padding(start = 10.dp).width(30.dp).height(18.dp)
                        .clip(RoundedCornerShape(5.dp)).placeholderCardShimmer(shimmerState, Mui.Raised)
                )
            }
        }
    }
}

package com.nuvio.tv.livetv.mui

import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.EnterExitState
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.movableContentOf
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.tv.livetv.modern.ModernPrefs
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.player.LivePlaybackState
import com.nuvio.tv.livetv.player.LiveTvPlaybackController
import com.nuvio.tv.livetv.player.LiveFrameRateStabilizer
import com.nuvio.tv.livetv.player.MatchFrameRate
import com.nuvio.tv.livetv.player.liveFrameRateForSession
import com.nuvio.tv.livetv.record.CommercialBreak
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.record.RecordingAutoSkip
import com.nuvio.tv.livetv.record.RecordingCommercials
import com.nuvio.tv.livetv.record.RecordingStatus
import com.nuvio.tv.livetv.record.recordingCommercialBreaks
import com.nuvio.tv.livetv.ui.LiveTvViewModel
import com.nuvio.tv.livetv.ui.formatClock
import com.nuvio.tv.livetv.ui.titleMarks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

private enum class MuiPanel { NONE, CHANNELS, AUDIO, QUALITY }

private class BarAction(
    val label: String, val icon: ImageVector, val tint: Color?, val showLabel: Boolean,
    /** Pushes this button and the ones after it to the right end of the bar. */
    val gapBefore: Boolean = false,
    /** The picture quality tag sits just before this button. */
    val qualityBefore: Boolean = false,
    /** Marks the football/Sports toggle button so Back and Up return directly to it. */
    val isSports: Boolean = false,
    /** While Following is expanded, this button renders as the white "All matches ›" pill. */
    val expandedPill: Boolean = false,
    val run: () -> Unit,
)

/**
 * Full screen. One screen, one set of rules:
 *   - the info bar shows when you arrive, on directional keys, and goes away by itself after a few seconds
 *   - Up / Down: previous / next channel          Left / Right: move through the bar's buttons
 *   - A video instead: Up focuses the progress bar, Left / Right scrub 10 s, drag jumps to a spot
 *   - OK on a button: do it                        OK in live TV (nothing picked): back to the channel list
 *   - OK in a video (bar hidden): show controls    Back: hide the bar, then back to the channel list
 * Bar styles (Settings > Live TV > Look): Fade (fades in and out, the only animated one), Panel, Full width.
 */
@Composable
internal fun MuiPlayer(
    vm: LiveTvViewModel,
    channel: LiveChannel?,
    pb: LivePlaybackState,
    programs: Map<String, List<EpgProgram>>,
    now: Long,
    isFavorite: Boolean,
    menuOpen: Boolean,
    barStyle: String,
    use24h: Boolean,
    hideGuideButton: Boolean = false,
    showCommercialSkip: Boolean = false,
    autoSkipCommercials: Boolean = false,
    matchFrameRate: Boolean = false,
    frameRateMode: String = "OFF",
    showFrameRate: Boolean = false,
    /** Leave full screen. `viaBack` is true for the Back key and the bar's Back button, false for OK. */
    onExit: (viaBack: Boolean) -> Unit,
    onGuide: () -> Unit,
    onOptions: (LiveChannel) -> Unit,
    onOpenSports: () -> Unit = {},
) {
    // While a video plays the Sports artwork and logo lookups wait (they would compete with the stream for the network and the
    // decoder); they carry on when the player closes.
    androidx.compose.runtime.DisposableEffect(Unit) {
        com.nuvio.tv.livetv.sports.SportsPosters.paused = true
        com.nuvio.tv.livetv.sports.SportsLogoResolver.paused = true
        com.nuvio.tv.livetv.sports.SportsUfcHeadshots.paused = true
        com.nuvio.tv.core.image.PlaybackDecodeGate.playing = true
        onDispose {
            com.nuvio.tv.livetv.sports.SportsPosters.paused = false
            com.nuvio.tv.livetv.sports.SportsLogoResolver.paused = false
            com.nuvio.tv.livetv.sports.SportsUfcHeadshots.paused = false
            com.nuvio.tv.core.image.PlaybackDecodeGate.playing = false
        }
    }

    val root = remember { FocusRequester() }
    val openedAt = remember { android.os.SystemClock.uptimeMillis() }
    var barVisible by remember { mutableStateOf(true) }
    var barTick by remember { mutableIntStateOf(0) }
    var option by remember { mutableIntStateOf(-1) }
    // Video scrub bar: Up focuses the progress bar, Left / Right move through the video, drag jumps to a spot.
    var scrubFocused by remember { mutableStateOf(false) }
    var scrubPreviewMs by remember { mutableStateOf<Long?>(null) }
    var panel by remember { mutableStateOf(MuiPanel.NONE) }
    // The player's other sheets (more options, subtitles, backups, recent channels...): see MuiPlayerPanels.
    var sheet by remember { mutableStateOf<PlayerSheet?>(null) }
    val anyPanel = panel != MuiPanel.NONE || sheet != null
    // Play-bar Following expansion (sports channels only); manual two-zone focus (-1 = bar buttons, >=0 = cards).
    var sportsExpanded by remember { mutableStateOf(false) }
    var sportsExpandedAt by remember { mutableStateOf(0L) }
    val sportsCardState = remember { mutableIntStateOf(-1) }
    var sportsCardIndex by sportsCardState
    // Only "are the cards focused" is read while composing: moving between cards must not recompose the player.
    val inCards by remember { derivedStateOf { sportsCardState.intValue >= 0 } }
    val sportsBridge = remember { PlayerSportsBridge() }

    // Catch-up and recordings: the session, the spot in it, its commercial breaks and the
    // "Up next" offer at its end (the same engine the classic player drives).
    val catchupSession by vm.catchup.collectAsStateWithLifecycle()
    val recordings by vm.recordings.collectAsStateWithLifecycle()
    val recordingEnd by vm.recordingEnded.collectAsStateWithLifecycle()
    val upNext = recordingEnd?.next
    var upNextSec by remember { mutableIntStateOf(UP_NEXT_SECONDS) }
    val isCatchup = pb.channelKey?.startsWith("video:") != true && pb.catchupTitle != null && catchupSession != null
    var positionMs by remember(catchupSession) { mutableStateOf(0L) }
    var readyUntilMs by remember(catchupSession) { mutableStateOf<Long?>(null) }
    // Scrub target for catch-up/recordings: presses move it, the seek happens once they stop.
    val scrubTargetMs = remember { mutableStateOf<Long?>(null) }
    val scrubToken = remember { mutableIntStateOf(0) }
    val recordingId = catchupSession?.recordingId
    val finishedRecording = if ((showCommercialSkip || autoSkipCommercials) && recordingId != null) {
        recordings.firstOrNull { it.id == recordingId && it.status == RecordingStatus.DONE }
    } else null
    var commercialBreaks by remember(recordingId, finishedRecording?.dir) { mutableStateOf(emptyList<CommercialBreak>()) }
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(recordingId, finishedRecording?.dir, finishedRecording?.detectedCommercials) {
        val recording = finishedRecording ?: return@LaunchedEffect
        commercialBreaks = withContext(Dispatchers.IO) {
            recordingCommercialBreaks(context, recording, vm.recorder.playlistFile(recording))
        }
    }
    val activeBreak = RecordingCommercials.active(commercialBreaks, positionMs)
    val commercial = activeBreak.takeIf { showCommercialSkip }
    val autoSkipper = remember(recordingId) { RecordingAutoSkip() }
    LaunchedEffect(activeBreak, autoSkipCommercials, pb.isPlaying, scrubTargetMs.value) {
        if (activeBreak == null || !autoSkipCommercials || !pb.isPlaying || scrubTargetMs.value != null ||
            recordingId == null || !vm.playback.awaitRecordingPosition(recordingId)) return@LaunchedEffect
        val current = vm.catchupPositionMs() ?: return@LaunchedEffect
        val actual = RecordingCommercials.active(commercialBreaks, current)
        if (actual != null && actual == activeBreak && autoSkipper.claim(actual)) vm.seekCatchupTo(actual.endMs)
    }
    fun skipCommercial() {
        if (recordingId == null || vm.playback.savedRecordingId != recordingId) return
        val position = vm.catchupPositionMs() ?: return
        val shown = commercial ?: return
        if (RecordingCommercials.active(commercialBreaks, position) != shown) return
        scrubTargetMs.value = null
        scrubToken.intValue++
        autoSkipper.claim(shown)
        vm.seekCatchupTo(shown.endMs)
    }
    // The loop the classic player runs: keeps the recording spot saved, grows a recording
    // still being made, carries catch-up into the next show, and emits recordingEnded.
    LaunchedEffect(pb.catchupTitle, catchupSession) {
        while (pb.catchupTitle != null && catchupSession != null) {
            vm.followCatchup()
            // While a scrub is pending the bar shows the scrub target; don't fight it.
            if (scrubTargetMs.value == null) vm.catchupPositionMs()?.let { positionMs = it }
            readyUntilMs = vm.catchupReadyUntilMs()
            delay(500)
        }
    }
    LaunchedEffect(scrubToken.intValue) {
        val target = scrubTargetMs.value ?: return@LaunchedEffect
        delay(700)
        vm.seekCatchupTo(target)
        positionMs = target
        scrubTargetMs.value = null
    }
    /** Move through the catch-up show / recording by [deltaMs] from the spot now showing. */
    fun scrubCatchup(deltaMs: Long) {
        val s = catchupSession ?: return
        val length = (s.program.stopMs - s.program.startMs).coerceAtLeast(0L)
        val from = scrubTargetMs.value ?: vm.catchupPositionMs() ?: positionMs
        scrubTargetMs.value = (from + deltaMs).coerceIn(0L, length)
        scrubToken.intValue++
        barTick++
    }
    // A recording that played to its end: the next episode after a countdown, or straight back.
    LaunchedEffect(recordingEnd) {
        val end = recordingEnd ?: return@LaunchedEffect
        if (end.next == null) { onExit(true); return@LaunchedEffect }
        panel = MuiPanel.NONE
        sheet = null
        barVisible = false
        option = -1
        scrubFocused = false
        scrubPreviewMs = null
        runCatching { root.requestFocus() }
        upNextSec = UP_NEXT_SECONDS
        while (upNextSec > 0) { delay(1_000); upNextSec-- }
        if (!vm.playNextRecording()) onExit(true)
    }
    // The Skip commercials pop-up: bottom right for the whole break, already highlighted so
    // OK skips. Not while auto-skip is about to jump the break by itself.
    val skipPopup = commercial?.takeIf {
        upNext == null && !(autoSkipCommercials && !autoSkipper.claimed(it))
    }
    // When it pops up it takes the highlight: an open bar closes, unless you're seeking on it.
    LaunchedEffect(skipPopup) {
        if (skipPopup == null || scrubFocused || scrubTargetMs.value != null || sportsExpanded) return@LaunchedEffect
        if (barVisible) { barVisible = false; option = -1 }
    }

    // Frame rate (for Match frame rate and the bar's FPS readout), as the classic player does.
    var videoFps by remember { mutableStateOf(-1f) }
    var shownFps by remember { mutableStateOf(-1f) }
    LaunchedEffect(pb.channelKey, pb.catchupTitle, matchFrameRate, showFrameRate) {
        if (!matchFrameRate && !showFrameRate) return@LaunchedEffect
        val frameRateStabilizer = LiveFrameRateStabilizer()
        val startedAt = android.os.SystemClock.elapsedRealtime()
        var hasMeasuredFrames = false
        shownFps = -1f
        videoFps = -1f
        while (true) {
            val p = vm.playback.player
            val f = p?.videoFormat
            val active = p != null && pb.channelKey != null
            val measured = if (active) vm.playback.measuredFps else -1f
            if (measured > 0f) hasMeasuredFrames = true
            val fps = liveFrameRateForSession(active, measured, f?.frameRate ?: -1f)
            if (fps > 0f) shownFps = fps
            val nowMs2 = android.os.SystemClock.elapsedRealtime()
            val matchingFps = liveFrameRateForSession(active, measured,
                if (!hasMeasuredFrames && nowMs2 - startedAt >= 6_000L) f?.frameRate ?: -1f else -1f)
            videoFps = frameRateStabilizer.update(matchingFps, nowMs2)
            delay(3_000)
        }
    }
    MatchFrameRate(
        enabled = matchFrameRate && pb.channelKey != null, fps = videoFps, restore = frameRateMode == "START_STOP",
        channelKey = pb.channelKey,
        diagnostics = { vm.playback.frameRateDiagnostics() },
        pause = { vm.playback.player?.let { pl -> pl.playWhenReady.also { pl.playWhenReady = false } } ?: false },
        resume = { wasPlaying -> if (wasPlaying) vm.playback.player?.playWhenReady = true }
    )

    val holdBar = anyPanel || sportsExpanded
    // The count of presses is watched from inside the effect: reading it here recomposed the whole player on each one.
    LaunchedEffect(holdBar) {
        snapshotFlow { barTick }.collectLatest {
            barVisible = true
            if (!holdBar) {
                delay(4_500)
                barVisible = false
                option = -1
                scrubFocused = false
                scrubPreviewMs = null
            }
        }
    }
    LaunchedEffect(anyPanel, menuOpen) {
        if (!anyPanel && !menuOpen) {
            delay(40)
            runCatching { root.requestFocus() }
        }
    }

    val audioLabel = remember(channel?.key, pb.isPlaying) {
        runCatching { vm.playback.audioTracks().firstOrNull { it.selected }?.label }.getOrNull()
    }
    val nowMs = now
    val upcomingShow = remember(channel?.key, nowMs / 60_000L, programs) {
        channel?.let { c -> programs[c.key]?.firstOrNull { it.startMs > nowMs } }
    }
    val hasBackups = remember(channel?.key) { channel?.let { vm.backupsFor(it).size > 1 } ?: false }
    val sportsChannel = remember(channel?.key, nowMs / 60_000L) {
        channel != null && runCatching {
            com.nuvio.tv.livetv.data.LiveTvPosterResolver.isSports(channel, programs[channel.key]?.firstOrNull { nowMs >= it.startMs && nowMs < it.stopMs })
        }.getOrDefault(false)
    }
    val bellNone = stringResource(R.string.mui7_bell_none)
    val bellOn = stringResource(R.string.mui7_reminder_on)
    val bellOff = stringResource(R.string.mui_player_reminder_off)
    val userState by vm.userState.collectAsStateWithLifecycle()
    val reminded = channel != null && upcomingShow != null &&
        userState.reminders.any { it.channelKey == channel.key && it.startMs == upcomingShow.startMs }
    val accentColor = Mui.accent
    val noLangs = stringResource(R.string.mui7_no_other_langs)
    // A video (a highlight or trailer), not a live channel: no EPG, no channel logo, no channel buttons,
    // and the user picks the picture quality instead.
    val isVideo = pb.channelKey?.startsWith("video:") == true
    val allMatchesLabel = stringResource(R.string.mui_player_all_matches)
    remember { ModernPrefs.loadLocal(context); true }
    val showMatches = sportsChannel || (channel != null && ModernPrefs.matchesOnAllChannels)
    val actions = remember(channel?.key, isFavorite, audioLabel, pb.isPlaying, hasBackups, showMatches, sportsExpanded, allMatchesLabel, upcomingShow?.startMs, isVideo, isCatchup, reminded, accentColor, hideGuideButton) {
        buildList {
            add(BarAction("Back", Icons.Filled.ChevronLeft, null, false) { onExit(true) })
            if (isVideo) {
                // The transport (30 back, pause, 30 forward) sits on the left, with Back,
                // Languages and Quality; only More is on the right.
                add(BarAction(audioLabel?.take(9) ?: "Languages", Icons.Filled.Headphones, null, true) {
                    if (vm.playback.audioTracks().size > 1) panel = MuiPanel.AUDIO else LiveTvNotice.show(noLangs)
                })
                add(BarAction("Quality", Icons.Filled.Tune, null, true, qualityBefore = true) { panel = MuiPanel.QUALITY })
                add(BarAction("Back 30 seconds", Icons.Filled.Replay30, null, false) { vm.playback.seekBy(-30_000L) })
                add(BarAction(if (pb.isPlaying) "Pause" else "Play", if (pb.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, false) { vm.playback.togglePause() })
                add(BarAction("Forward 30 seconds", Icons.Filled.Forward30, null, false) { vm.playback.seekBy(30_000L) })
                add(BarAction("More", Icons.Filled.MoreHoriz, null, false, gapBefore = true) { sheet = PlayerSheet.GEAR })
            } else {
            add(BarAction("Channels", Icons.Filled.Tv, null, true) { panel = MuiPanel.CHANNELS })
            add(BarAction("Favorite", if (isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder, if (isFavorite) Mui.Star else null, true) {
                channel?.let { vm.toggleFavorite(it) }
            })
            add(BarAction(audioLabel?.take(9) ?: "Languages", Icons.Filled.Headphones, null, true) {
                if (vm.playback.audioTracks().size > 1) panel = MuiPanel.AUDIO else LiveTvNotice.show(noLangs)
            })
            if (!hideGuideButton) add(BarAction("Guide", Icons.Filled.Layers, null, true, qualityBefore = true) { onGuide() })
            // Transport: 30 seconds back / play or pause / 30 seconds forward.
            add(BarAction("Back 30 seconds", Icons.Filled.Replay30, null, false, gapBefore = true, qualityBefore = hideGuideButton) { if (isCatchup) scrubCatchup(-30_000L) else vm.playback.seekBy(-30_000L) })
            add(BarAction(if (pb.isPlaying) "Pause" else "Play", if (pb.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, false) { vm.playback.togglePause() })
            add(BarAction("Forward 30 seconds", Icons.Filled.Forward30, null, false) { if (isCatchup) scrubCatchup(30_000L) else vm.playback.seekBy(30_000L) })
            if (hasBackups) add(BarAction("Backup feeds", Icons.Filled.SwapHoriz, null, false) { sheet = PlayerSheet.BACKUPS })
            add(BarAction("Remind me", if (reminded) Icons.Filled.NotificationsActive else Icons.Filled.Notifications, if (reminded) accentColor else null, false) {
                val c = channel
                if (c != null && upcomingShow != null) {
                    vm.toggleReminder(c, upcomingShow)
                    LiveTvNotice.show((if (reminded) bellOff else bellOn) + " · " + upcomingShow.title)
                } else LiveTvNotice.show(bellNone)
                barTick++
            })
            if (showMatches) add(
                BarAction(
                    label = if (sportsExpanded) allMatchesLabel else "Sports",
                    icon = Icons.Filled.SportsSoccer,
                    tint = null,
                    showLabel = false,
                    isSports = true,
                    expandedPill = sportsExpanded,
                ) {
                    if (sportsExpanded) {
                        sportsExpanded = false
                        sportsCardIndex = -1
                        onOpenSports()
                    } else {
                        sportsExpanded = true
                        sportsExpandedAt = android.os.SystemClock.uptimeMillis()
                        sportsCardIndex = -1
                        barTick++
                    }
                }
            )
            add(BarAction("Recent channels", Icons.Filled.History, null, false) { sheet = PlayerSheet.QUICK })
            add(BarAction("More", Icons.Filled.MoreHoriz, null, false) { sheet = PlayerSheet.GEAR })
            }
        }
    }
    val sportsActionIndex = remember(actions) { actions.indexOfFirst { it.isSports } }
    LaunchedEffect(actions.size) {
        if (option >= actions.size) option = (actions.size - 1).coerceAtLeast(-1)
    }
    LaunchedEffect(channel?.key, showMatches) {
        if (!showMatches && sportsExpanded) {
            sportsExpanded = false
            sportsCardIndex = -1
            option = option.coerceAtMost((actions.size - 1).coerceAtLeast(-1))
        }
    }
    val clock = remember(now / 60_000L, use24h) {
        SimpleDateFormat(if (use24h) "EEE d MMM · HH:mm" else "EEE d MMM · h:mm a", Locale.getDefault()).format(Date(now))
    }
    val quality = qualityLabel(pb.videoHeight)?.let {
        it + (if (showFrameRate && shownFps > 0f) " · ${kotlin.math.round(shownFps).toInt()} FPS" else "")
    }

    // The video progress bar moves while the bar is showing: the screen's clock only ticks every 30 s.
    var scrubTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(barVisible, isVideo) {
        while (barVisible && isVideo) { delay(1_000); scrubTick++ }
    }
    val videoTl = remember(scrubTick, isVideo, pb.isPlaying) {
        if (isVideo) vm.playback.ownTimelineNow() else null
    }

    /** Move through the video by [deltaMs] from the spot now showing (what the user just scrubbed to, else live). */
    fun scrubBy(deltaMs: Long) {
        val tl = vm.playback.ownTimelineNow() ?: return
        val next = ((scrubPreviewMs ?: tl.positionMs) + deltaMs).coerceIn(0L, tl.durationMs)
        scrubPreviewMs = next
        vm.playback.seekToMs(next)
        barTick++
    }

    /** Jump to a spot in the video from a fraction of its length (dragging the bar). */
    val onScrubFraction: (Float) -> Unit = { f ->
        val tl = vm.playback.ownTimelineNow()
        if (tl != null) {
            val ms = (f * tl.durationMs).toLong().coerceIn(0L, tl.durationMs)
            scrubPreviewMs = ms
            vm.playback.seekToMs(ms)
            barTick++
        }
    }

    fun zap(delta: Int) {
        val list = vm.zapList()
        if (list.isEmpty()) return
        val i = list.indexOfFirst { it.key == channel?.key }
        val next = list[if (i < 0) 0 else (i + delta).mod(list.size)]
        vm.preview(next)
    }

    // Back: collapses Following first (focus back on football), then leaves scrub bar, then hides info bar, then exits.
    BackHandler(enabled = !anyPanel && upNext == null) {
        when {
            sportsExpanded -> {
                sportsExpanded = false
                sportsCardIndex = -1
                if (sportsActionIndex >= 0) option = sportsActionIndex
                barTick++
            }
            scrubFocused -> { scrubFocused = false; scrubPreviewMs = null; barTick++ }
            barVisible -> { barVisible = false; option = -1 }
            else -> onExit(true)
        }
    }
    // While "Up next" shows, Back stops instead of playing the next episode.
    BackHandler(enabled = upNext != null) { onExit(true) }

    val keyRepeat = remember { MuiKeyRepeat() }
    Box(
        Modifier.fillMaxSize()
            .focusRequester(root)
            .onPreviewKeyEvent { e ->
                val code = e.key
                val handled = code in HANDLED_KEYS
                if (!handled) return@onPreviewKeyEvent false
                val isOk = code == Key.DirectionCenter || code == Key.Enter || code == Key.NumPadEnter
                // "Up next" at the end of a recording: OK plays it now, Back (handled above) stops.
                if (upNext != null) {
                    if (e.type == KeyEventType.KeyUp && isOk && !MuiOkGuard.swallowUp()) {
                        if (!vm.playNextRecording()) onExit(true)
                    }
                    return@onPreviewKeyEvent true
                }
                if (anyPanel) return@onPreviewKeyEvent false
                if (e.type == KeyEventType.KeyUp) {
                    keyRepeat.up(code)
                    if (isOk) {
                        // The Skip commercials pop-up, highlighted while the bar is down: OK skips on release.
                        if (skipPopup != null && !barVisible &&
                            android.os.SystemClock.uptimeMillis() - openedAt >= 300L) {
                            if (!MuiOkGuard.swallowUp()) skipCommercial()
                        } else {
                            MuiOkGuard.swallowUp()
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
                val repeat = keyRepeat.isRepeat(code)
                when (code) {
                    Key.ChannelUp -> {
                        if (isVideo) { barTick++; if (videoTl != null) scrubFocused = true }
                        else if (isCatchup) { barTick++; scrubFocused = true }
                        else { zap(-1); barTick++ }
                    }
                    Key.DirectionUp -> {
                        if (sportsExpanded) {
                            if (sportsCardIndex >= 0) {
                                sportsCardIndex = -1
                                if (sportsActionIndex >= 0) option = sportsActionIndex
                                barTick++
                            }
                        }
                        // A video has no channels to zap to: Up focuses its progress bar instead.
                        // Catch-up and recordings scrub the same way.
                        else if (isVideo) { barTick++; if (videoTl != null) scrubFocused = true }
                        else if (isCatchup) { barTick++; scrubFocused = true }
                        else { zap(-1); barTick++ }
                    }
                    Key.ChannelDown -> {
                        if (isVideo) {
                            barTick++
                            if (scrubFocused) { scrubFocused = false; scrubPreviewMs = null }
                            else if (videoTl != null) scrubFocused = true
                        }
                        else if (isCatchup) {
                            barTick++
                            if (scrubFocused) scrubFocused = false else scrubFocused = true
                        }
                        else { zap(1); barTick++ }
                    }
                    Key.DirectionDown -> {
                        if (sportsExpanded) {
                            if (sportsCardIndex < 0 && sportsBridge.events.isNotEmpty()) {
                                sportsCardIndex = 0
                                barTick++
                            }
                        }
                        // A video has no channels to zap to: Down goes to the progress bar so the
                        // video can be scrubbed, and leaves it when it is already focused.
                        else if (isVideo) {
                            barTick++
                            if (scrubFocused) { scrubFocused = false; scrubPreviewMs = null }
                            else if (videoTl != null) scrubFocused = true
                        }
                        else if (isCatchup) {
                            barTick++
                            if (scrubFocused) scrubFocused = false else scrubFocused = true
                        }
                        else { zap(1); barTick++ }
                    }
                    Key.DirectionLeft -> {
                        if (sportsExpanded && sportsCardIndex >= 0) {
                            sportsCardIndex = (sportsCardIndex - 1).coerceAtLeast(0)
                        }
                        else if (isVideo && scrubFocused && videoTl != null) scrubBy(-10_000L)
                        else if (isCatchup && scrubFocused) scrubCatchup(-10_000L)
                        else {
                            option = if (!barVisible || option < 0) 0 else (option - 1).coerceAtLeast(0)
                            barTick++
                        }
                    }
                    Key.DirectionRight -> {
                        if (sportsExpanded && sportsCardIndex >= 0) {
                            val last = (sportsBridge.events.size - 1).coerceAtLeast(0)
                            sportsCardIndex = (sportsCardIndex + 1).coerceAtMost(last)
                        }
                        else if (isVideo && scrubFocused && videoTl != null) scrubBy(10_000L)
                        else if (isCatchup && scrubFocused) scrubCatchup(10_000L)
                        else {
                            option = if (!barVisible || option < 0) 0 else (option + 1).coerceAtMost(actions.size - 1)
                            barTick++
                        }
                    }
                    Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> vm.playback.togglePause()
                    else -> if (!repeat && !MuiOkGuard.swallowDown()) { // OK
                        when {
                            // Guard against the remote press that opened the player bouncing.
                            android.os.SystemClock.uptimeMillis() - openedAt < 300L -> Unit
                            // Guard against OK bouncing immediately after expanding Following.
                            sportsExpanded && android.os.SystemClock.uptimeMillis() - sportsExpandedAt < 400L -> Unit
                            // Following card focused: tune in place or open its Sports game page.
                            sportsExpanded && sportsCardIndex >= 0 -> {
                                val idx = sportsCardIndex.coerceIn(0, (sportsBridge.events.size - 1).coerceAtLeast(0))
                                sportsBridge.events.getOrNull(idx)?.let { ev -> sportsBridge.onPick?.invoke(ev) }
                            }
                            // The scrub bar is focused: OK leaves it and goes back to the buttons.
                            barVisible && scrubFocused -> { scrubFocused = false; scrubPreviewMs = null; barTick++ }
                            // The Skip commercials pop-up is highlighted: the skip lands on release.
                            skipPopup != null && !barVisible -> Unit
                            // A bar button picked with Left / Right: OK runs it.
                            barVisible && option >= 0 -> actions.getOrNull(option)?.run()
                            // Keep the expanded Following bar open instead of exiting full screen on a stray OK.
                            sportsExpanded -> {
                                if (sportsActionIndex >= 0) option = sportsActionIndex
                                barTick++
                            }
                            // Live TV: OK leaves full screen, even while the info bar is showing.
                            !isVideo -> onExit(false)
                            // Videos/highlights: OK shows the controls and never leaves.
                            !barVisible -> barTick++
                            else -> Unit
                        }
                    }
                }
                true
            }
            .focusable()
    ) {
        if (pb.isBuffering && !pb.isPlaying) {
            CircularProgressIndicator(Modifier.align(Alignment.Center).size(46.dp), color = Mui.accent, strokeWidth = 4.dp)
        }
        if (pb.error != null && !pb.isBuffering) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                MuiText(stringResource(R.string.mui_this_channel_isn_t_playing), size = 22, weight = FontWeight.Bold)
                MuiText(stringResource(R.string.mui_press_up_or_down_for_another_channel), size = 15, color = Mui.Dim)
            }
        }

        val catchupLengthMs = if (isCatchup) catchupSession?.let { (it.program.stopMs - it.program.startMs).coerceAtLeast(1L) } else null
        val onCatchupScrubFraction: (Float) -> Unit = { f ->
            val length = catchupLengthMs
            if (length != null) {
                scrubTargetMs.value = (f * length).toLong().coerceIn(0L, length)
                scrubToken.intValue++
                barTick++
            }
        }
        val barOption = if (barVisible && !(sportsExpanded && inCards)) option else -1
        val sportsVisible = sportsExpanded && showMatches && !isVideo
        // The cursor resting on the football button: the row is built then, while nothing is moving.
        val onFootball = barVisible && !sportsExpanded && sportsActionIndex >= 0 && option == sportsActionIndex
        var sportsWarm by remember { mutableStateOf(false) }
        LaunchedEffect(onFootball, channel?.key) {
            sportsWarm = false
            if (onFootball) {
                delay(150)
                sportsWarm = true
            }
        }
        val latestChannel by rememberUpdatedState(channel)
        val latestOpenSports by rememberUpdatedState(onOpenSports)
        // One lambda for the life of the player, so the Following row is not recomposed along with the bar.
        val following: @Composable () -> Unit = remember(vm, sportsBridge) {
            {
                MuiPlayerSportsExpansion(
                    channel = latestChannel,
                    liveVm = vm,
                    focusedCardIndex = { sportsCardState.intValue },
                    bridge = sportsBridge,
                    panelOpen = { sportsExpanded },
                    onTuned = {
                        sportsExpanded = false
                        sportsCardIndex = -1
                        barTick++
                    },
                    onOpenGame = {
                        sportsExpanded = false
                        sportsCardIndex = -1
                        latestOpenSports()
                    },
                )
            }
        }
        val sportsContent = following.takeIf { showMatches && !isVideo }
        val body: @Composable () -> Unit = {
            BarBody(channel, programs, now, use24h, pb, actions, barOption, quality, barStyle == "full", isVideo, videoTl, scrubFocused, scrubPreviewMs, onScrubFraction,
                catchupLengthMs, positionMs, readyUntilMs, commercialBreaks, scrubTargetMs.value, onCatchupScrubFraction, sportsVisible, sportsContent, sportsWarm)
        }
        BarReveal(barVisible, Modifier.align(Alignment.TopEnd).padding(top = 47.dp, end = 63.dp), rise = 0.dp) {
            MuiText(clock, size = 17, weight = FontWeight.SemiBold, color = Color(0xFFBDBDC7))
        }
        when (barStyle) {
            // Floating panel: the same 24 gap on the left, right and bottom, wider and a little shorter.
            "panel" -> BarReveal(barVisible, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(solidBarFill())
                        .padding(start = 32.dp, end = 32.dp, top = 28.dp, bottom = 24.dp)
                ) { body() }
            }
            "full" -> BarReveal(barVisible, Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().background(solidBarFill())) { body() }
            }
            else -> BarReveal(barVisible, Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                Box(
                    Modifier.fillMaxWidth().barFade()
                        .padding(start = 63.dp, end = 63.dp, top = 130.dp, bottom = 40.dp)
                ) { body() }
            }
        }

        // Skip commercials: bottom right for the whole break, highlighted while the bar is down.
        AnimatedVisibility(
            visible = skipPopup != null && !barVisible && !anyPanel && upNext == null,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = 56.dp),
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
        ) {
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(Mui.accent)
                    .border(2.5.dp, Mui.accent, RoundedCornerShape(50))
                    .padding(horizontal = 22.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MuiText(stringResource(R.string.iptv_skip_commercials), size = 17, weight = FontWeight.Bold, color = Mui.onAccent)
                Spacer(Modifier.width(10.dp))
                Icon(Icons.Filled.SkipNext, null, tint = Mui.onAccent, modifier = Modifier.size(22.dp))
            }
        }
        // Up next: the next episode in the folder, counting down (OK plays it now, Back stops).
        upNext?.let { n ->
            Column(
                Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = 48.dp)
                    .widthIn(max = 420.dp)
                    .clip(RoundedCornerShape(26.dp)).background(Mui.Card)
                    .border(2.5.dp, Mui.accent, RoundedCornerShape(26.dp))
                    .padding(horizontal = 24.dp, vertical = 20.dp),
            ) {
                MuiText("Up next in $upNextSec", size = 14, color = Mui.Dim)
                MuiText(titleMarks(n.title).title, size = 20, weight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                MuiText(n.episode, size = 15, color = Mui.Text, modifier = Modifier.padding(top = 2.dp))
                MuiProgress(upNextSec / UP_NEXT_SECONDS.toFloat(), modifier = Modifier.padding(top = 12.dp), height = 4.dp)
                MuiText("OK to play now · Back to stop", size = 13, color = Mui.Dim, modifier = Modifier.padding(top = 10.dp))
            }
        }

        when (panel) {
            MuiPanel.CHANNELS -> {
                val list = remember(channel?.key) { vm.zapList().take(400) }
                MuiMenu(
                    title = stringResource(R.string.mui_channels),
                    subtitle = "${list.size} channels",
                    onClose = { panel = MuiPanel.NONE },
                    wide = true,
                    focusIndex = list.indexOfFirst { it.key == channel?.key }.coerceAtLeast(0),
                    items = list.map { c ->
                        val p = programs[c.key]?.firstOrNull { now >= it.startMs && now < it.stopMs }
                        MuiItem("${c.number}  ${c.name}", hint = p?.title, logo = c.logo, selected = c.key == channel?.key) {
                            vm.preview(c); panel = MuiPanel.NONE; barTick++
                        }
                    },
                )
            }
            MuiPanel.AUDIO -> {
                val tracks = remember { vm.playback.audioTracks() }
                MuiMenu(
                    title = stringResource(R.string.mui_languages),
                    subtitle = stringResource(R.string.mui_audio_tracks),
                    onClose = { panel = MuiPanel.NONE },
                    items = tracks.map { t ->
                        MuiItem(t.label, hint = t.language, selected = t.selected) {
                            vm.playback.selectTrack(androidx.media3.common.C.TRACK_TYPE_AUDIO, t); panel = MuiPanel.NONE
                        }
                    },
                )
            }
            MuiPanel.QUALITY -> {
                val tracks = remember { vm.playback.videoTracks() }
                val auto = remember { vm.playback.isVideoQualityAuto() }
                MuiMenu(
                    title = "Quality",
                    subtitle = "Picture quality",
                    onClose = { panel = MuiPanel.NONE },
                    items = listOf(
                        MuiItem("Auto", selected = auto) {
                            vm.playback.pickVideoQuality(null); panel = MuiPanel.NONE
                        }
                    ) + tracks.map { t ->
                        MuiItem(t.label, selected = !auto && t.selected) {
                            vm.playback.pickVideoQuality(t); panel = MuiPanel.NONE
                        }
                    },
                )
            }
            MuiPanel.NONE -> Unit
        }
        sheet?.let { sh ->
            if (channel != null) MuiPlayerSheet(
                sheet = sh, vm = vm, channel = channel, pb = pb, isFavorite = isFavorite,
                open = { sheet = it; if (it == null) barTick++ },
                onAudio = { sheet = null; panel = MuiPanel.AUDIO },
                onOptions = { sheet = null; onOptions(channel) },
                onPickChannel = { c -> vm.preview(c); sheet = null; barTick++ },
            )
        }
    }
}

private const val UP_NEXT_SECONDS = 10

/** The top of the fade, in dp from the top edge, to alpha: fixed, so the header always sits on the same shade. */
private val BAR_FADE_HEAD = arrayOf(
    20f to 0.05f, 40f to 0.16f, 60f to 0.33f, 80f to 0.52f, 100f to 0.70f,
    130f to 0.85f, 165f to 0.905f, 210f to 0.93f,
)

/**
 * The fade's two parts, each defined over one unit of height and stretched when drawn, so neither
 * brush is ever rebuilt while the panel moves.
 */
private val BAR_HEAD_BRUSH = Brush.verticalGradient(
    0f to Color.Transparent,
    *BAR_FADE_HEAD.map { (dp, alpha) -> dp / 210f to Color.Black.copy(alpha = alpha) }.toTypedArray(),
    startY = 0f, endY = 1f,
)
private val BAR_TAIL_BRUSH = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = 0.93f),
    0.45f to Color.Black.copy(alpha = 0.96f),
    1f to Color.Black.copy(alpha = 0.975f),
    startY = 0f, endY = 1f,
)

/**
 * The info bar's fade. Below the head it keeps deepening, ever more gently, down to the bottom edge
 * however tall the panel is: there is no point where it turns flat and reads as a block.
 */
private fun Modifier.barFade(): Modifier = drawBehind {
    // Whole pixels, so the two parts meet without a hairline.
    val head = kotlin.math.floor(minOf(210.dp.toPx(), 0.75f * size.height))
    val tail = size.height - head
    if (head > 0f) scale(1f, head, pivot = androidx.compose.ui.geometry.Offset.Zero) {
        drawRect(BAR_HEAD_BRUSH, size = androidx.compose.ui.geometry.Size(size.width, 1f))
    }
    if (tail > 0f) translate(top = head) {
        scale(1f, tail, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawRect(BAR_TAIL_BRUSH, size = androidx.compose.ui.geometry.Size(size.width, 1f))
        }
    }
}

/** The panel and full-width bars' fill: opaque enough lower down that the picture can't show around the cards. */
private fun solidBarFill(): Brush = Brush.verticalGradient(listOf(Mui.Bg.copy(alpha = 0.95f), Mui.Bg.copy(alpha = 0.995f)))

/**
 * Shows and hides a part of the bar. It is built while still invisible, then only moved and faded
 * on the GPU, and dropped once it has faded out.
 */
@Composable
private fun BarReveal(visible: Boolean, modifier: Modifier, rise: Dp = 20.dp, content: @Composable () -> Unit) {
    val shown = remember { Animatable(0f) }
    var present by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (visible) {
            present = true
            if (ModernPrefs.animationsOn) {
                withFrameNanos { }
                withFrameNanos { }
                shown.animateTo(1f, tween(240, easing = SportsGlideEasing))
            } else shown.snapTo(1f)
        } else {
            if (ModernPrefs.animationsOn) shown.animateTo(0f, tween(260, easing = SportsGlideEasing))
            else shown.snapTo(0f)
            present = false
        }
    }
    if (visible || present) {
        Box(
            modifier.graphicsLayer {
                alpha = shown.value
                translationY = (1f - shown.value) * rise.toPx()
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
        ) { content() }
    }
}

private val HANDLED_KEYS: Set<Key> = setOf(
    Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight,
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter,
    Key.ChannelUp, Key.ChannelDown,
    Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause,
)

@Composable
private fun BarBody(
    channel: LiveChannel?,
    programs: Map<String, List<EpgProgram>>,
    now: Long,
    use24h: Boolean,
    pb: LivePlaybackState,
    actions: List<BarAction>,
    option: Int,
    quality: String?,
    wide: Boolean,
    isVideo: Boolean = false,
    videoTimeline: LiveTvPlaybackController.OwnTimeline? = null,
    scrubFocused: Boolean = false,
    scrubPreviewMs: Long? = null,
    onScrubFraction: (Float) -> Unit = {},
    catchupLengthMs: Long? = null,
    catchupPositionMs: Long = 0L,
    catchupReadyUntilMs: Long? = null,
    commercialBreaks: List<CommercialBreak> = emptyList(),
    catchupScrubTargetMs: Long? = null,
    onCatchupScrubFraction: (Float) -> Unit = {},
    sportsVisible: Boolean = false,
    sportsContent: (@Composable () -> Unit)? = null,
    sportsWarm: Boolean = false,
) {
    val list = channel?.let { programs[it.key] }
    val cur = list?.firstOrNull { now >= it.startMs && now < it.stopMs }
    val next = list?.firstOrNull { it.startMs >= now && it !== cur }
    // A video has no guide: its title is the video's own name, not "No guide for this channel".
    val title = if (isVideo) channel?.name ?: "" else pb.catchupTitle ?: cur?.title ?: "No guide for this channel"
    if (wide) {
        // Full-width bar: channel + two guide lines on top, a line, then the buttons spread across.
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(Mui.Line))
            Box(Modifier.padding(start = 48.dp, end = 48.dp, top = 22.dp, bottom = 14.dp)) {
                BarHeader(channel, cur, next, title, pb, now, use24h, logoSize = 56.dp, stacked = true, isVideo = isVideo)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Mui.Line))
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 10.dp)) {
                val fit = fitBar(actions, option, quality != null, maxWidth.value, 44f, 8f)
                val hasExpanded = actions.any { it.expandedPill }
                val maxPillW = if (hasExpanded) {
                    val others = actions.count { !it.expandedPill } * 44f + (if (quality != null) 120f else 0f) + (actions.size - 1) * 8f
                    (maxWidth.value - others).coerceAtLeast(88f).dp
                } else null
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (fit.from > 0) Icon(Icons.Filled.ChevronLeft, null, tint = Mui.Dim, modifier = Modifier.size(28.dp))
                    for (i in fit.from until fit.to) {
                        val a = actions[i]
                        if (a.qualityBefore && quality != null) { QualityChip(quality); Spacer(Modifier.weight(1f)) }
                        BarButton(a, i == option, flat = true, labelOnlyWhenOn = !fit.labelsAll, showFocusedLabel = fit.focusedLabel, maxPillWidth = maxPillW)
                        if (i < fit.to - 1) Spacer(Modifier.weight(1f))
                    }
                    if (fit.to < actions.size) Icon(Icons.Filled.ChevronRight, null, tint = Mui.Dim, modifier = Modifier.size(28.dp))
                }
            }
            sportsContent?.let { content ->
                SportsExpansionSlot(
                    visible = sportsVisible,
                    warm = sportsWarm,
                    topSpace = 6.dp,
                    horizontalPad = 48.dp,
                    bottomSpace = 18.dp,
                    placeholder = { MuiPlayerSportsPlaceholder() },
                    content = content,
                )
            }
        }
        return
    }
    Column {
        BarHeader(channel, cur, next, title, pb, now, use24h, logoSize = 60.dp, stacked = false, isVideo = isVideo)
        Spacer(Modifier.height(16.dp))
        if (isVideo && videoTimeline != null) VideoScrubBar(videoTimeline, scrubPreviewMs, scrubFocused, onScrubFraction)
        else if (catchupLengthMs != null) CatchupScrubBar(catchupPositionMs, catchupLengthMs, catchupReadyUntilMs, commercialBreaks, catchupScrubTargetMs, scrubFocused, onCatchupScrubFraction)
        else if (cur != null && pb.catchupTitle == null) MuiProgress(cur.progress(now), height = 5.dp) else MuiProgress(0f, height = 5.dp)
        Spacer(Modifier.height(16.dp))
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fit = fitBar(actions, option, quality != null, maxWidth.value, 50f, 10f)
            val all = fit.from == 0 && fit.to == actions.size
            val gapIdx = actions.indexOfFirst { it.gapBefore }
            val hasExpanded = actions.any { it.expandedPill }
            val maxPillW = if (hasExpanded) {
                val others = actions.count { !it.expandedPill } * 50f + (if (quality != null) 128f else 0f) + (actions.size - 1) * 10f
                (maxWidth.value - others).coerceAtLeast(88f).dp
            } else null
            if (all && gapIdx > 0) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (i in 0 until gapIdx) {
                            val a = actions[i]
                            if (a.qualityBefore && quality != null) QualityPill(quality)
                            BarButton(a, i == option, flat = false, labelOnlyWhenOn = !fit.labelsAll, showFocusedLabel = fit.focusedLabel, maxPillWidth = maxPillW)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (i in gapIdx until actions.size) {
                            val a = actions[i]
                            if (a.qualityBefore && quality != null) QualityPill(quality)
                            BarButton(a, i == option, flat = false, labelOnlyWhenOn = !fit.labelsAll, showFocusedLabel = fit.focusedLabel, maxPillWidth = maxPillW)
                        }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (fit.from > 0) Icon(Icons.Filled.ChevronLeft, null, tint = Mui.Dim, modifier = Modifier.size(28.dp))
                    for (i in fit.from until fit.to) {
                        val a = actions[i]
                        if (a.qualityBefore && quality != null) QualityPill(quality)
                        BarButton(a, i == option, flat = false, labelOnlyWhenOn = !fit.labelsAll, showFocusedLabel = fit.focusedLabel, maxPillWidth = maxPillW)
                    }
                    if (fit.to < actions.size) Icon(Icons.Filled.ChevronRight, null, tint = Mui.Dim, modifier = Modifier.size(28.dp))
                }
            }
        }
        sportsContent?.let { content ->
            SportsExpansionSlot(sportsVisible, sportsWarm, topSpace = 14.dp, placeholder = { MuiPlayerSportsPlaceholder() }, content = content)
        }
    }
}

/** Shared snappy ease-out curve for focused-card resize. */
internal val SportsSnapEasing = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1.0f)
/** Smooth deceleration glide (soft landing, no overshoot) for Following panel expand/collapse. */
private val SportsGlideEasing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1.0f)

/**
 * Vertical expand/collapse for Following. Nothing is built while the panel moves. When [warm] (the football
 * button is highlighted) the row is built beforehand at zero height and carried into the panel as it opens,
 * so it opens with its games; otherwise the panel grows over the cheap [placeholder] and fills once still.
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
private fun SportsExpansionSlot(
    visible: Boolean,
    warm: Boolean,
    topSpace: Dp,
    horizontalPad: Dp = 0.dp,
    bottomSpace: Dp = 0.dp,
    placeholder: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val pad = Modifier.fillMaxWidth().padding(start = horizontalPad, end = horizontalPad, top = topSpace, bottom = bottomSpace)
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = visible
    val away = !visible && !shown.currentState && shown.isIdle
    val row = remember(content) { movableContentOf(content) }
    var built by remember { mutableStateOf(false) }
    LaunchedEffect(warm, away) { if (away) built = warm }
    if (warm && away) {
        Box(
            Modifier.fillMaxWidth().padding(start = horizontalPad, end = horizontalPad)
                .layout { measurable, constraints ->
                    // Measured so it is ready, never placed: takes no room and draws nothing.
                    measurable.measure(constraints.copy(minHeight = 0))
                    layout(constraints.maxWidth, 0) {}
                }
        ) { row() }
    }
    if (ModernPrefs.animationsOn) {
        AnimatedVisibility(
            visibleState = shown,
            enter = expandVertically(tween(durationMillis = 260, easing = SportsGlideEasing), expandFrom = Alignment.Top) +
                fadeIn(tween(durationMillis = 160, delayMillis = 40, easing = SportsGlideEasing)),
            exit = fadeOut(tween(durationMillis = 100, easing = SportsGlideEasing)) +
                shrinkVertically(tween(durationMillis = 260, easing = SportsGlideEasing), shrinkTowards = Alignment.Top),
        ) {
            var ready by remember { mutableStateOf(built) }
            val settled = transition.currentState == EnterExitState.Visible
            LaunchedEffect(settled) { if (settled) ready = true }
            Box(pad) { if (ready) row() else placeholder() }
        }
    } else if (visible) {
        Box(pad) { row() }
    }
}

/** The video progress bar: a plain bar while playing, with a time bubble and a ring when Up focuses it. */
@Composable
private fun VideoScrubBar(
    timeline: LiveTvPlaybackController.OwnTimeline,
    previewMs: Long?,
    focused: Boolean,
    onScrubFraction: (Float) -> Unit,
) {
    val positionMs = previewMs ?: timeline.positionMs
    val durationMs = timeline.durationMs.coerceAtLeast(1L)
    val fraction = (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    val density = LocalDensity.current
    var barWidthPx by remember { mutableStateOf(0) }
    var bubbleWidth by remember { mutableStateOf(0.dp) }
    Column(Modifier.fillMaxWidth()) {
        if (focused) {
            // Time bubble above the playhead: "24:10 / 48:32".
            BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                val x = ((maxWidth * fraction) - bubbleWidth / 2).coerceIn(0.dp, (maxWidth - bubbleWidth).coerceAtLeast(0.dp))
                Box(
                    Modifier.offset(x = x)
                        .onSizeChanged { bubbleWidth = with(density) { it.width.toDp() } }
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFF1C1F24))
                        .border(1.dp, Mui.accent, RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    MuiText("${formatScrubTime(positionMs)} / ${formatScrubTime(durationMs)}", size = 16, weight = FontWeight.SemiBold)
                }
            }
        }
        // The bar itself. Drag anywhere on it to jump to that spot; Left / Right move 10 s while it is focused.
        Box(
            Modifier.fillMaxWidth()
                .height(if (focused) 36.dp else 28.dp)
                .then(if (focused) Modifier.border(2.dp, Mui.accent, RoundedCornerShape(999.dp)) else Modifier)
        ) {
            Box(
                Modifier.fillMaxSize()
                    .onSizeChanged { barWidthPx = it.width }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { off -> if (barWidthPx > 0) onScrubFraction((off.x / barWidthPx).coerceIn(0f, 1f)) },
                            onDrag = { change, _ -> if (barWidthPx > 0) onScrubFraction((change.position.x / barWidthPx).coerceIn(0f, 1f)) },
                        )
                    }
            ) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val barH = if (focused) 10.dp else 6.dp
                    Box(Modifier.align(Alignment.Center).fillMaxWidth().height(barH).clip(RoundedCornerShape(50)).background(Mui.Track))
                    Box(Modifier.align(Alignment.CenterStart).fillMaxWidth(fraction).height(barH).clip(RoundedCornerShape(50)).background(Mui.accent))
                    Box(Modifier.align(Alignment.CenterStart).offset(x = (maxWidth - 18.dp) * fraction).size(18.dp).clip(CircleShape).background(Color.White))
                }
            }
        }
    }
}

/**
 * The catch-up / recording progress bar: where you are in the show, how far you can seek
 * without waiting (the lighter stretch), and the commercial breaks marked on it.
 * Up focuses it; Left / Right move 10 s, drag jumps to a spot (the seek lands once you stop).
 */
@Composable
private fun CatchupScrubBar(
    positionMs: Long,
    lengthMs: Long,
    readyUntilMs: Long?,
    breaks: List<CommercialBreak>,
    targetMs: Long?,
    focused: Boolean,
    onScrubFraction: (Float) -> Unit,
) {
    val shownMs = (targetMs ?: positionMs).coerceIn(0L, lengthMs)
    val fraction = (shownMs.toFloat() / lengthMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
    val readyFraction = readyUntilMs?.let { (it.toFloat() / lengthMs.coerceAtLeast(1L)).coerceIn(0f, 1f) }
    val density = LocalDensity.current
    var barWidthPx by remember { mutableStateOf(0) }
    var bubbleWidth by remember { mutableStateOf(0.dp) }
    Column(Modifier.fillMaxWidth()) {
        if (focused) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                val x = ((maxWidth * fraction) - bubbleWidth / 2).coerceIn(0.dp, (maxWidth - bubbleWidth).coerceAtLeast(0.dp))
                Box(
                    Modifier.offset(x = x)
                        .onSizeChanged { bubbleWidth = with(density) { it.width.toDp() } }
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFF1C1F24))
                        .border(1.dp, Mui.accent, RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    MuiText("${formatScrubTime(shownMs)} / ${formatScrubTime(lengthMs)}", size = 16, weight = FontWeight.SemiBold)
                }
            }
        }
        Box(
            Modifier.fillMaxWidth()
                .height(if (focused) 36.dp else 28.dp)
                .then(if (focused) Modifier.border(2.dp, Mui.accent, RoundedCornerShape(999.dp)) else Modifier)
        ) {
            Box(
                Modifier.fillMaxSize()
                    .onSizeChanged { barWidthPx = it.width }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { off -> if (barWidthPx > 0) onScrubFraction((off.x / barWidthPx).coerceIn(0f, 1f)) },
                            onDrag = { change, _ -> if (barWidthPx > 0) onScrubFraction((change.position.x / barWidthPx).coerceIn(0f, 1f)) },
                        )
                    }
            ) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val barH = if (focused) 10.dp else 6.dp
                    Box(Modifier.align(Alignment.Center).fillMaxWidth().height(barH).clip(RoundedCornerShape(50)).background(Mui.Track))
                    if (readyFraction != null) {
                        Box(Modifier.align(Alignment.CenterStart).fillMaxWidth(readyFraction).height(barH).clip(RoundedCornerShape(50)).background(Mui.Dim.copy(alpha = 0.55f)))
                    }
                    // Commercial breaks: a darker stretch of the bar where a break sits.
                    for (b in breaks) {
                        val from = (b.startMs.toFloat() / lengthMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
                        val width = ((b.endMs - b.startMs).toFloat() / lengthMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
                        Box(Modifier.align(Alignment.CenterStart).offset(x = maxWidth * from).width((maxWidth * width).coerceAtLeast(2.dp)).height(barH).background(Color(0xFFB3261E)))
                    }
                    Box(Modifier.align(Alignment.CenterStart).fillMaxWidth(fraction).height(barH).clip(RoundedCornerShape(50)).background(Mui.accent))
                    Box(Modifier.align(Alignment.CenterStart).offset(x = (maxWidth - 18.dp) * fraction).size(18.dp).clip(CircleShape).background(Color.White))
                }
            }
        }
    }
}

private fun formatScrubTime(ms: Long): String {
    val s = (ms / 1_000L).coerceAtLeast(0L)
    val h = s / 3_600L
    val m = (s % 3_600L) / 60L
    val sec = s % 60L
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
    else String.format(Locale.US, "%d:%02d", m, sec)
}

/** Which of the bar's buttons are drawn, and whether they all carry their words. */
private class BarFit(val labelsAll: Boolean, val from: Int, val to: Int, val focusedLabel: Boolean = true)

/**
 * No button is ever squeezed. Everything is measured against the width the bar really has:
 * 1) all buttons with their words, 2) else icons only with the picked one carrying its words,
 * 3) else icons only keeping expanded pills visible without clipping neighbours,
 * 4) else a window of icons that slides along with the picked button (arrows show there is more).
 */
private fun fitBar(actions: List<BarAction>, option: Int, hasQuality: Boolean, availDp: Float, h: Float, gap: Float): BarFit {
    val n = actions.size
    val hasExpanded = actions.any { it.expandedPill }
    fun labelW(a: BarAction) = if (a.expandedPill) 62f + a.label.length * 7.6f else 70f + a.label.length * 10.5f
    val q = if (hasQuality) 128f + gap else 0f
    val gaps = gap * (n - 1)
    val all = actions.sumOf { (if (it.showLabel || it.expandedPill) labelW(it) else h).toDouble() }.toFloat() + gaps + q
    if (all <= availDp) return BarFit(true, 0, n)
    // While Following is expanded, keep every left button and right anchor in place; pill width is capped by maxPillWidth.
    if (hasExpanded && n * h + gaps + q <= availDp) {
        return BarFit(false, 0, n, focusedLabel = false)
    }
    val pillExtra = actions.sumOf { (if (it.expandedPill) labelW(it) - h else 0f).toDouble() }.toFloat()
    val baseAll = n * h + pillExtra + gaps + q
    val extra = if (option in 0 until n && actions[option].showLabel && !actions[option].expandedPill) labelW(actions[option]) - h else 0f
    if (baseAll + extra <= availDp) return BarFit(false, 0, n)
    if (baseAll <= availDp) return BarFit(false, 0, n, focusedLabel = false)
    val k = ((availDp - (q + pillExtra + 60f) + gap) / (h + gap)).toInt().coerceIn(3, n)
    val centre = if (option >= 0) option else 0
    val from = (centre - (k - 1) / 2).coerceIn(0, n - k)
    return BarFit(false, from, from + k, focusedLabel = false)
}

/**
 * The top of the info bar. The wide bar keeps three fixed slots (30% / 46% / 24% of the width, like the design):
 * the channel on the left, LIVE and NEXT in the middle, the guide times of what is on on the right.
 * The info bar instead puts LIVE and NEXT on the middle of the bar itself: the start time is pushed left of
 * the tag, the title runs right of it, and the guide times sit at the far right of each line.
 * The slots never change size, so the middle stays exactly where it is whatever the title says: a long title
 * is cut with "…" inside its own space instead of moving or growing the block.
 */
@Composable
private fun BarHeader(
    channel: LiveChannel?,
    cur: EpgProgram?,
    next: EpgProgram?,
    title: String,
    pb: LivePlaybackState,
    now: Long,
    use24h: Boolean,
    logoSize: androidx.compose.ui.unit.Dp,
    stacked: Boolean,
    isVideo: Boolean = false,
) {
    if (isVideo) {
        // A video, not a live channel: just its title. No channel logo, no EPG, no LIVE / NEXT.
        MuiText(title, size = 26, weight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.fillMaxWidth())
        return
    }
    val curTime = cur?.let { formatClock(it.startMs, use24h) } ?: ""
    val nextTime = next?.let { formatClock(it.startMs, use24h) } ?: ""
    // The time column is as wide as the widest time ("12:59 PM") really is at this size: a time is never cut,
    // only the title next to it is.
    val tw = timeWidth(listOf(curTime, nextTime, if (use24h) "00:00" else "12:59 PM"), if (stacked) 17 else 19)
    // The guide (EPG) of what is on: when it started and ends, and how long is left.
    val guide1 = if (cur != null && pb.catchupTitle == null) stringResource(R.string.mui8_ends_at, formatClock(cur.startMs, use24h), formatClock(cur.stopMs, use24h)) else null
    val guide2 = if (cur != null && pb.catchupTitle == null) stringResource(R.string.mui8_min_left, ((cur.stopMs - now) / 60_000L).coerceAtLeast(0L).toInt()) else null
    if (stacked) {
        // The bar is split down the middle. The left half is only the channel (logo and name). Everything about the
        // programme starts on the middle line: the time, then LIVE / NEXT, then the title (the title is what gets cut).
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                MuiLogo(channel?.logo, logoSize, name = channel?.name)
                Spacer(Modifier.width(18.dp))
                ChannelName(channel, Modifier.weight(1f, fill = false))
            }
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    StackedLine(curTime, live = true, title = title, dim = false, timeWidth = tw)
                    if (next != null) StackedLine(nextTime, live = false, title = next.title, dim = true, timeWidth = tw)
                }
                if (guide1 != null) {
                    Column(Modifier.padding(start = 16.dp), horizontalAlignment = Alignment.End) {
                        MuiText(guide1, size = 17, weight = FontWeight.SemiBold, maxLines = 1)
                        if (guide2 != null) MuiText(guide2, size = 15, color = Mui.Dim, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
                    }
                }
            }
        }
        return
    }
    // LIVE / NEXT sit on the middle of the bar, not where the programme block starts. The channel is overlaid on
    // the left, capped so a long name never runs under the start time (which now sits left of the middle).
    Box(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            InlineLine(curTime, live = true, title = title, dim = false, showTag = pb.catchupTitle == null, timeWidth = tw, guide = guide1)
            if (next != null) InlineLine(nextTime, live = false, title = next.title, dim = true, showTag = true, timeWidth = tw, guide = guide2)
        }
        Row(Modifier.align(Alignment.CenterStart).fillMaxWidth(0.30f), verticalAlignment = Alignment.CenterVertically) {
            MuiLogo(channel?.logo, logoSize, name = channel?.name)
            Spacer(Modifier.width(18.dp))
            ChannelName(channel, Modifier.weight(1f, fill = false))
        }
    }
}

@Composable
private fun ChannelName(channel: LiveChannel?, modifier: Modifier) {
    Column(modifier) {
        Icon(Icons.Filled.KeyboardArrowUp, null, tint = Mui.Dim, modifier = Modifier.padding(start = 6.dp).size(24.dp))
        MuiText(if (channel != null) "${channel.number} ${channel.name}" else "", size = 26, weight = FontWeight.SemiBold, maxLines = 1)
        Icon(Icons.Filled.KeyboardArrowDown, null, tint = Mui.Dim, modifier = Modifier.padding(start = 6.dp).size(24.dp))
    }
}

/**
 * The width a column of times needs: the widest of [samples] measured at [size] (so LIVE and NEXT line up under each
 * other, and no time, with its AM or PM, is ever cut).
 */
@Composable
private fun timeWidth(samples: List<String>, size: Int): androidx.compose.ui.unit.Dp {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    return remember(samples, size, density) {
        val style = androidx.compose.ui.text.TextStyle(fontSize = size.sp, fontWeight = FontWeight.SemiBold)
        val px = samples.filter { it.isNotEmpty() }.maxOf { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width }
        with(density) { px.toDp() } + 10.dp
    }
}

@Composable
private fun InlineLine(time: String, live: Boolean, title: String, dim: Boolean, showTag: Boolean, timeWidth: androidx.compose.ui.unit.Dp, guide: String?) {
    // LIVE (or NEXT) sits on the middle of the bar: the time is pushed left of it, the title runs right of it and
    // the guide times sit at the far right. The two sides of the tag are the same width, so the tag stays on the
    // middle whatever the title says (the title is what gets cut).
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            MuiText(time, size = 19, weight = FontWeight.SemiBold, color = if (dim) Mui.Dim else Mui.Text, maxLines = 1, modifier = Modifier.width(timeWidth))
        }
        Box(Modifier.width(66.dp), contentAlignment = Alignment.Center) { if (showTag) { if (live) MuiLiveTag() else MuiNextTag() } }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            MuiText(title, size = 19, weight = FontWeight.SemiBold, color = if (dim) Mui.Dim else Mui.Text, modifier = Modifier.weight(1f))
            if (guide != null) {
                Spacer(Modifier.width(16.dp))
                MuiText(guide, size = if (live) 17 else 15, weight = if (live) FontWeight.SemiBold else FontWeight.Normal, color = if (live) Mui.Text else Mui.Dim, maxLines = 1)
            }
        }
    }
}

@Composable
private fun StackedLine(time: String, live: Boolean, title: String, dim: Boolean, timeWidth: androidx.compose.ui.unit.Dp) {
    Row(Modifier.fillMaxWidth().height(54.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(timeWidth), horizontalAlignment = Alignment.CenterHorizontally) {
            MuiText(time, size = 17, weight = FontWeight.SemiBold, color = if (dim) Mui.Dim else Mui.Text, maxLines = 1)
            Spacer(Modifier.height(3.dp))
            if (live) MuiLiveTag() else MuiNextTag()
        }
        Box(Modifier.padding(horizontal = 14.dp).width(1.dp).height(46.dp).background(Mui.Line))
        MuiText(title, size = 18, weight = FontWeight.SemiBold, color = if (dim) Mui.Dim else Mui.Text, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun QualityChip(q: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.clip(RoundedCornerShape(6.dp)).background(Color.White).padding(horizontal = 7.dp, vertical = 1.dp)) {
            MuiText("HD", size = 14, weight = FontWeight.Black, color = Color.Black)
        }
        Spacer(Modifier.width(10.dp))
        MuiText(q, size = 17, weight = FontWeight.SemiBold)
    }
}

@Composable
private fun QualityPill(q: String) {
    Box(Modifier.height(50.dp).clip(RoundedCornerShape(50)).background(Mui.Raised).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
        QualityChip(q)
    }
}

/** One bar button: the focused one turns white (like the design's selected pill). */
@Composable
private fun BarButton(
    a: BarAction,
    on: Boolean,
    flat: Boolean,
    labelOnlyWhenOn: Boolean = false,
    showFocusedLabel: Boolean = true,
    maxPillWidth: Dp? = null,
) {
    // The picked button takes the Appearance accent.
    val fg = if (on) Mui.onAccent else Mui.Text
    val tint = if (on) Mui.onAccent else (a.tint ?: Mui.Text)
    val h = if (flat) 44.dp else 50.dp
    if (a.expandedPill) {
        val pillFg = fg
        val pillBg = if (on) Mui.accent else if (flat) Color.Transparent else Mui.Raised
        val maxMod = if (maxPillWidth != null) Modifier.widthIn(max = maxPillWidth) else Modifier
        Row(
            Modifier.height(h)
                .then(maxMod)
                .clip(RoundedCornerShape(50))
                .background(pillBg)
                .padding(start = 14.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(a.icon, null, tint = pillFg, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            MuiText(a.label, modifier = Modifier.weight(1f, fill = false), size = 15, strong = true, color = pillFg, maxLines = 1)
            Spacer(Modifier.width(3.dp))
            Icon(Icons.Filled.ChevronRight, null, tint = pillFg, modifier = Modifier.size(18.dp))
        }
    } else if (!a.showLabel || (labelOnlyWhenOn && !(on && showFocusedLabel))) {
        val bg = if (on) Mui.accent else if (flat) Color.Transparent else Mui.Raised
        Box(Modifier.size(h).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
            Icon(a.icon, null, tint = tint, modifier = Modifier.size(24.dp))
        }
    } else {
        val bg = if (on) Mui.accent else if (flat) Color.Transparent else Mui.Raised
        Row(
            Modifier.height(h).clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(a.icon, null, tint = tint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            MuiText(a.label, size = 17, weight = FontWeight.SemiBold, color = fg)
        }
    }
}
package com.nuvio.tv.livetv.ui

import com.nuvio.tv.remote.RemoteAction
import com.nuvio.tv.remote.RemoteScreen
import com.nuvio.tv.remote.host.RemoteActionHost
import com.nuvio.tv.livetv.data.LiveTvRepository
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.ManageSearch
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Tune
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.livetv.data.CatchupUrlBuilder
import com.nuvio.tv.livetv.model.ChannelGroup
import com.nuvio.tv.livetv.model.ChannelNameSchedule
import com.nuvio.tv.livetv.guide.GuideEventTitles
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.descriptionText
import com.nuvio.tv.livetv.model.guideTitleWithSub
import com.nuvio.tv.livetv.model.subTitle
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.OpenGroup
import com.nuvio.tv.livetv.model.effectiveGuideSize
import com.nuvio.tv.ui.theme.NuvioTheme
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.hazeEffect
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withTimeoutOrNull
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalView
import androidx.media3.common.C
import androidx.media3.ui.AspectRatioFrameLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.nuvio.tv.livetv.record.CommercialBreak
import com.nuvio.tv.livetv.record.RecordingStatus
import com.nuvio.tv.livetv.record.RecordingAutoSkip
import com.nuvio.tv.livetv.record.RecordingCommercials
import com.nuvio.tv.livetv.record.recordingCommercialBreaks
import com.nuvio.tv.livetv.model.PanelRowLists
import com.nuvio.tv.livetv.model.matchFrameRate
import com.nuvio.tv.livetv.player.LiveTrackOption
import com.nuvio.tv.livetv.player.LiveFrameRateStabilizer
import com.nuvio.tv.livetv.player.liveFrameRateForSession
import com.nuvio.tv.remote.host.RemoteHostDefaults
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.FilterNone
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.tv.material3.Icon
import com.nuvio.tv.livetv.modern.modernBar
import com.nuvio.tv.livetv.model.LiveSubtitleAppearance
import android.view.LayoutInflater
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Text
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import coil3.request.allowHardware
import com.nuvio.tv.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Shared Live TV engine pieces, decoupled from the classic screens (Step 0 of the design-layer separation). */

/** Asks the Live TV guide to go full screen (from the home row, reminders, search…). */
object LiveTvFullscreen {
    /** True while Live TV is full screen (the loading bubble stays out of the way). */
    val active = kotlinx.coroutines.flow.MutableStateFlow(false)
    val requests = kotlinx.coroutines.flow.MutableStateFlow(0)
    var pending by mutableStateOf(false)
    fun request() {
        pending = true
        requests.value++
    }
}

/** The parts of the guide's info panel that can be switched off (⚙ → Guide display). Saved by these names. */
internal object GuideInfoPart {
    const val CHANNEL = "channel"
    const val TAGS = "tags"
    const val TITLE = "title"
    const val TIME = "time"
    const val LEFT = "left"
    const val CATEGORY = "category"
    const val PROGRESS = "progress"
    const val DESCRIPTION = "description"
}

/** The picture size saved in settings, as one of Nuvio's own player modes. */
internal fun aspectModeOf(name: String): com.nuvio.tv.ui.screens.player.AspectMode =
    com.nuvio.tv.ui.screens.player.AspectMode.entries.firstOrNull { it.name == name }
        ?: com.nuvio.tv.ui.screens.player.AspectMode.ORIGINAL


/** The parts of the bar you can switch off (⚙ → Play bar layout). Saved by these names. */
internal object BarPart {
    const val POSTER = "poster"
    const val CHANNEL = "channel"
    const val GROUP = "group"
    const val TAGS = "tags"
    const val DESCRIPTION = "description"
    const val PROGRESS = "progress"
    const val CLOCK = "clock"
    const val NEXT = "next"
    const val RECENT = "recent"
    const val BELL = "bell"

    /** In the order the toggles show, with what each is called there. */
    val ALL: List<Triple<String, String, String?>> = listOf(
        Triple(POSTER, "Poster", null),
        Triple(CHANNEL, "Channel name & logo", null),
        Triple(GROUP, "Group name", "On the bar and in the backups lists"),
        Triple(TAGS, "Tags", "Live, quality, sound, catch-up"),
        Triple(DESCRIPTION, "Description", null),
        Triple(PROGRESS, "Progress bar", "Always shown while paused"),
        Triple(CLOCK, "Clock", null),
        Triple(NEXT, "Up next", null),
        Triple(RECENT, "Quick channels tab", "The tab under the bar (▼ opens it)"),
        Triple(BELL, "Bell", "Follow the show, or put the movie on your Calendar")
    )

    fun parse(raw: String): Set<String> = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    /** Parts that start switched off: they're saved as "+name" once switched on (so older saved layouts keep them off). */
    private val OFF_BY_DEFAULT = setOf(GROUP)

    /** The parts that are off for this saved layout (use this, not [parse], for the full-screen bar). */
    fun hiddenOf(raw: String): Set<String> {
        val saved = parse(raw)
        return saved.filterNot { it.startsWith("+") }.toSet() + OFF_BY_DEFAULT.filter { "+$it" !in saved }
    }

    /** The saved layout after switching [part] on or off. */
    fun toggled(raw: String, part: String): String {
        val cur = parse(raw)
        val key = if (part in OFF_BY_DEFAULT) "+$part" else part
        return join(if (key in cur) cur - key else cur + key)
    }
    fun join(set: Set<String>): String = set.sorted().joinToString(",")
}

@Composable
internal fun LivePlayerSurface(
    player: Player?,
    subtitleAppearance: LiveSubtitleAppearance,
    modifier: Modifier = Modifier,
    useSurfaceView: Boolean,
    resizeMode: Int = AspectRatioFrameLayout.RESIZE_MODE_FIT,
    /** Nuvio's picture-size mode (full screen only); null keeps the plain [resizeMode]. */
    aspectMode: com.nuvio.tv.ui.screens.player.AspectMode? = null,
    /** Called when this view takes over the picture (the player's watchdog checks it starts). */
    onAttached: () -> Unit = {},
    pictureShape: com.nuvio.tv.livetv.player.PictureShape = com.nuvio.tv.livetv.player.PictureShape.AUTO,
    /** Rounded corners for the picture (the redesigned mini player); 0 keeps square corners. */
    cornerRadiusPx: Float = 0f
) {
    val layout = if (useSurfaceView) R.layout.live_tv_surface_player_view else R.layout.live_tv_texture_player_view
    var viewRef by remember { mutableStateOf<PlayerView?>(null) }
    val currentMode = androidx.compose.runtime.rememberUpdatedState(aspectMode)
    val currentShape = androidx.compose.runtime.rememberUpdatedState(pictureShape)
    fun reshape(view: PlayerView) = view.post {
        com.nuvio.tv.livetv.player.LivePictureShape.apply(view, currentShape.value, currentMode.value)
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            (LayoutInflater.from(ctx).inflate(layout, null) as LiveTvPlayerView).also { viewRef = it }
        },
        update = { view ->
            if (view.player !== player) {
                (view.videoSurfaceView as? android.view.SurfaceView)?.let { sv ->
                    view.player?.let { com.nuvio.tv.livetv.player.LivePictureCheck.detach(it, sv) }
                    player?.let { com.nuvio.tv.livetv.player.LivePictureCheck.attach(it, sv) }
                }
                view.player = player
                if (player != null) onAttached()
            }
            view.resizeMode = if (aspectMode != null) AspectRatioFrameLayout.RESIZE_MODE_FIT else resizeMode
            view.setSubtitleAppearance(subtitleAppearance)
            if (cornerRadiusPx > 0f) {
                // Clips the video itself (a SurfaceView ignores Compose's clip).
                if (view.tag != cornerRadiusPx) {
                    view.tag = cornerRadiusPx
                    view.outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(v: android.view.View, outline: android.graphics.Outline) {
                            outline.setRoundRect(0, 0, v.width, v.height, cornerRadiusPx)
                        }
                    }
                    view.clipToOutline = true
                }
            } else if (view.clipToOutline) {
                view.clipToOutline = false
                view.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                view.tag = null
            }
            reshape(view)
        }
    )
    // Re-apply when the video's shape changes (new channel, different resolution). Runs after the
    // player view's own sizing, which follows the stream's flag, and puts our shape back on top.
    DisposableEffect(viewRef, player) {
        val view = viewRef
        if (view == null || player == null) return@DisposableEffect onDispose { }
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) { reshape(view) }
            override fun onRenderedFirstFrame() { reshape(view) }
        }
        player.addListener(listener)
        val remove = com.nuvio.tv.ui.screens.player.addExoAspectLayoutChangeListener(view) { _, _, _, _, _, _, _, _, _ ->
            reshape(view)
        }
        reshape(view)
        onDispose { player.removeListener(listener); remove() }
    }
    androidx.compose.runtime.LaunchedEffect(pictureShape, aspectMode) { viewRef?.let { reshape(it) } }
    DisposableEffect(Unit) {
        onDispose {
            viewRef?.let { v ->
                val sv = v.videoSurfaceView as? android.view.SurfaceView
                val p = v.player
                if (sv != null && p != null) com.nuvio.tv.livetv.player.LivePictureCheck.detach(p, sv)
                v.player = null
            }
        }
    }
}

/** Pauses Live TV when the app goes to the background (Home button) and resumes on return. */
@Composable
internal fun PauseLiveTvInBackground(playback: com.nuvio.tv.livetv.player.LiveTvPlaybackController) {
    val context = androidx.compose.ui.platform.LocalContext.current
    DisposableEffect(context, playback) {
        var c: android.content.Context? = context
        while (c is android.content.ContextWrapper && c !is androidx.lifecycle.LifecycleOwner) c = c.baseContext
        val lifecycle = (c as? androidx.lifecycle.LifecycleOwner)?.lifecycle
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                // Pause as soon as the app stops being the one in front (not only once it's fully
                // hidden): some launchers, notably ones showing a live wallpaper, leave the app
                // "visible behind" them, so it never got the fully-hidden signal and kept playing.
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE, androidx.lifecycle.Lifecycle.Event.ON_STOP -> playback.onAppBackground()
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> playback.onAppForeground()
                else -> Unit
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
}

internal fun formatClock(ms: Long, use24h: Boolean): String {
    val locale = Locale.getDefault()
    val zone = java.util.TimeZone.getDefault()
    val pattern = if (use24h) "HH:mm" else "h:mm a"
    // Seconds never show, so one text per minute (and per language and time zone).
    val minute = Math.floorDiv(ms, 60_000L)
    return clockMemo.get("$minute|$pattern|$locale|${zone.id}") {
        clockFormatter(pattern, locale, zone).format(Date(minute * 60_000L))
    }
}

/**
 * Logo links the server said don't exist (404, 410…). Playlists are full of them, and the
 * picture loader doesn't remember failures: every time such a row scrolled back into view, the
 * logo was asked for again and failed again, a steady stream of wasted requests while scrolling
 * a big group. They're left alone for a while (30 minutes), then tried once more. Network
 * trouble (no connection yet, a timeout) doesn't count: those logos are tried again as usual.
 */
internal object DeadLogos {
    private const val RETRY_AFTER_MS = 30 * 60_000L
    private val dead = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun isDead(url: String): Boolean {
        val at = dead[url] ?: return false
        if (System.currentTimeMillis() - at < RETRY_AFTER_MS) return true
        dead.remove(url)
        return false
    }

    fun failed(url: String, error: Throwable) {
        // Coil's HttpException reads "HTTP 404": only answers that mean "not there" count.
        val code = error.message?.trim()?.takeIf { error.javaClass.simpleName == "HttpException" }
            ?.removePrefix("HTTP")?.trim()?.take(3)?.toIntOrNull() ?: return
        if (code in 400..499 && code != 408 && code != 429) {
            if (dead.size > 5_000) dead.clear()
            dead[url] = System.currentTimeMillis()
        }
    }
}

internal fun titleMarks(title: String): TitleMarks = titleMarksMemo.get(title) { workOutTitleMarks(it) }

/** The choices for the guide / Sports / On Demand background: the app icon colors, plus Onyx. */
internal object GuideBackdrops {
    val all: List<Pair<String, String>> = listOf(
        "auto" to "Match Theme",
        "onyx" to "Onyx",
        "original" to "Original",
        "arctic" to "Arctic Blue",
        "emerald" to "Emerald",
        "rose" to "Rose Gold",
        "copper" to "Copper",
        "graphite" to "Graphite"
    )

    /** Settings saved by earlier versions: Midnight Blue is now Arctic Blue, Dark Red is Rose Gold. */
    fun normalize(key: String): String = when {
        key == GuideColors.BLACK_BACKDROP -> key
        key.startsWith("auto:") -> key // already resolved to the theme's colors
        // "oled" was the default, so it follows the theme until someone picks Onyx themselves.
        key == "oled" -> "auto"
        key == "midnight" -> "arctic"
        key == "red" -> "rose"
        all.any { it.first == key } -> key
        else -> "auto"
    }

    fun label(key: String): String = all.firstOrNull { it.first == normalize(key) }?.second ?: "Match Theme"

    fun next(key: String): String {
        val i = all.indexOfFirst { it.first == normalize(key) }.coerceAtLeast(0)
        return all[(i + 1) % all.size].first
    }
}

/**
 * Detailed sampling for an explicit capture session. Normal use does not force a callback on
 * every display refresh or keep a stack-sampling thread awake on an otherwise idle screen.
 */
@Composable
internal fun FrameMeter(label: String) {
    val capture = frameCaptureActive()
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    var foreground by remember(lifecycle) {
        mutableStateOf(lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycle) {
        val listener = androidx.lifecycle.LifecycleEventObserver { _, _ ->
            foreground = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
        }
        lifecycle.addObserver(listener)
        onDispose { lifecycle.removeObserver(listener) }
    }
    if (!capture || !foreground) return
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(label, view) {
        val choreographer = android.view.Choreographer.getInstance()
        var last = 0L
        var total = 0; var slow = 0; var bad = 0; var worst = 0L
        // Times the screen was really redrawn. [total] counts every screen refresh while the
        // screen is open, so an idle screen still showed about 60 a second there.
        var drawn = 0
        val onDraw = android.view.ViewTreeObserver.OnDrawListener { drawn++ }
        val observer = view.viewTreeObserver
        runCatching { observer.addOnDrawListener(onDraw) }
        var reportedAt = System.currentTimeMillis()
        // Where the screen was stuck: while a frame is held up, the main thread's current
        // position in the code is noted (a few times a second at most), and the most common
        // places go into the report.
        val stuckAt = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val mainThread = android.os.Looper.getMainLooper().thread
        val alive = java.util.concurrent.atomic.AtomicBoolean(true)
        val watcher = Thread {
            while (alive.get()) {
                val answered = java.util.concurrent.atomic.AtomicBoolean(false)
                main.post { answered.set(true) }
                try { Thread.sleep(90) } catch (_: InterruptedException) { return@Thread }
                if (!answered.get()) {
                    val st = mainThread.stackTrace
                    // The top of the stack, as it is (no filtering), with a repeated call shown once.
                    val spot = st.map { it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber }
                        .fold(ArrayList<String>()) { acc, f -> if (acc.lastOrNull() != f) acc.add(f); acc }
                        .take(7).joinToString(" < ")
                    stuckAt.merge(spot, 1) { a, b -> a + b }
                }
                try { Thread.sleep(60) } catch (_: InterruptedException) { return@Thread }
            }
        }.also { it.isDaemon = true; it.name = "frame-watch"; it.start() }
        lateinit var cb: android.view.Choreographer.FrameCallback
        fun flush(final: Boolean) {
            if (total >= 30) {
                com.nuvio.tv.livetv.model.LiveTvLoadReport.add(
                    "$label frames: $drawn drawn of $total screen refreshes, $slow slower than 35 ms, $bad slower than 100 ms, worst $worst ms" + if (final) " (screen closed)" else ""
                )
                // How full the app's memory is (a full one makes everything stall while it cleans up).
                val rt = Runtime.getRuntime()
                com.nuvio.tv.livetv.model.LiveTvLoadReport.add(
                    "  memory: ${(rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)} MB used of ${rt.maxMemory() / (1024 * 1024)} MB allowed"
                )
                stuckAt.entries.sortedByDescending { it.value }.take(3).forEach {
                    com.nuvio.tv.livetv.model.LiveTvLoadReport.add("  stuck x${it.value}: ${it.key}")
                }
            }
            stuckAt.clear()
            total = 0; slow = 0; bad = 0; worst = 0; drawn = 0
            reportedAt = System.currentTimeMillis()
        }
        cb = android.view.Choreographer.FrameCallback { nanos ->
            if (last != 0L) {
                val ms = (nanos - last) / 1_000_000L
                // Long gaps are the screen sitting still, not slow drawing.
                if (ms in 1..700) {
                    total++
                    if (ms > 35) slow++
                    if (ms > 100) bad++
                    if (ms > worst) worst = ms
                }
            }
            last = nanos
            if (System.currentTimeMillis() - reportedAt > 20_000) flush(false)
            choreographer.postFrameCallback(cb)
        }
        choreographer.postFrameCallback(cb)
        onDispose {
            alive.set(false); watcher.interrupt(); choreographer.removeFrameCallback(cb)
            runCatching { if (observer.isAlive) observer.removeOnDrawListener(onDraw) else view.viewTreeObserver.removeOnDrawListener(onDraw) }
            flush(true)
        }
    }
}

/** What a show's title says about it: on live, or new. Many guides only mark these in the title. */
internal data class TitleMarks(val title: String, val live: Boolean, val isNew: Boolean)

private val LIVE_MARK = Regex("""^\s*live\s*[:\-–|]\s*""", RegexOption.IGNORE_CASE)
private val NEW_MARK = Regex("""^\s*new\s*[:\-–|]\s*|\s*[(\[]\s*new\s*[)\]]\s*""", RegexOption.IGNORE_CASE)

/**
 * A small least-recently-used memory, safe from any thread. The guide draws the same few hundred
 * titles and times over and over (every scroll, every highlight move); working each one out
 * again each time was a lot of wasted work on slower TV boxes.
 */
internal class LiveMemo<K, V>(private val max: Int) {
    private val map = object : java.util.LinkedHashMap<K, V>(max, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > max
    }
    @Synchronized fun get(key: K, make: (K) -> V): V = map[key] ?: make(key).also { map[key] = it }
}

private val titleMarksMemo = LiveMemo<String, TitleMarks>(4096)

private fun workOutTitleMarks(title: String): TitleMarks {
    var t = title
    // Small raised "ᴸᴵⱽᴱ" / "ᴺᴱᵂ" in the title: the same LIVE / NEW tags as "LIVE:" / "(NEW)".
    val small = LiveTvSearchBridge.smallWords(t)
    val smallLive = "live" in small
    val smallNew = "new" in small
    if (smallLive || smallNew) t = LiveTvSearchBridge.withoutSmallWords(t, setOf("live", "new"))
    val live = LIVE_MARK.containsMatchIn(t) || smallLive
    if (live) t = t.replace(LIVE_MARK, "")
    val isNew = NEW_MARK.containsMatchIn(t) || smallNew
    if (isNew) t = t.replace(NEW_MARK, " ").trim()
    return TitleMarks(t.ifBlank { title }, live, isNew)
}

/**
 * Clock times ("7:30 PM"). Making a date formatter is slow (it loads the language's data), and
 * the guide asked for two per show on every redraw: formatters are kept (one per thread, as
 * they aren't thread-safe), and each minute's text is remembered.
 */
private val clockFormatters = ThreadLocal<HashMap<String, SimpleDateFormat>>()
private val clockMemo = LiveMemo<String, String>(2048)

private fun clockFormatter(pattern: String, locale: Locale, zone: java.util.TimeZone): SimpleDateFormat {
    val all = clockFormatters.get() ?: HashMap<String, SimpleDateFormat>().also { clockFormatters.set(it) }
    val key = pattern + '|' + locale + '|' + zone.id
    return all.getOrPut(key) { SimpleDateFormat(pattern, locale).also { it.timeZone = zone } }
}

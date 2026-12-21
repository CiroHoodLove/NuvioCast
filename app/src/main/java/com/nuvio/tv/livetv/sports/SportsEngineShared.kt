package com.nuvio.tv.livetv.sports

import com.nuvio.tv.R
import com.nuvio.tv.remote.RemoteAction
import com.nuvio.tv.remote.RemoteScreen
import com.nuvio.tv.remote.host.RemoteActionHost
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.SettingsInputAntenna
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveSubtitleAppearance
import com.nuvio.tv.livetv.model.BackupOrder
import com.nuvio.tv.ui.screens.settings.BackupOrderDialog
import com.nuvio.tv.livetv.sports.probe.sportsGameChannelRows
import com.nuvio.tv.livetv.sports.probe.needsRecheck
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.ui.ChannelLogo
import com.nuvio.tv.livetv.ui.LivePlayerSurface
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.livetv.ui.guideBackdrop
import com.nuvio.tv.livetv.ui.drawGuideBackdrop
import com.nuvio.tv.livetv.ui.LiveTextField
import com.nuvio.tv.livetv.ui.ThemeGlow
import com.nuvio.tv.livetv.ui.drawThemeGlow
import com.nuvio.tv.livetv.ui.formatClock
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.runtime.collectAsState
import com.nuvio.tv.livetv.record.RecordingSchedule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.sports.SportsCatalog.hasWord
import androidx.compose.ui.focus.focusRestorer
import com.nuvio.tv.livetv.sports.SportsLook

/** Shared Sports engine pieces, decoupled from the classic screens (Step 0 of the design-layer separation). */

/** Asks the Sports page to do something when it opens (from Settings, a reminder…). */
object SportsLaunch {
    @Volatile private var openPicker = false
    @Volatile private var openEvent: String? = null

    fun openPicker() { openPicker = true }
    @Volatile private var openArrange = false
    /** Open Follow Teams & Leagues straight on Arrange My Sports (from Sports settings). */
    fun openArrange() { openArrange = true; openPicker = true }
    fun takeOpenArrange(): Boolean = openArrange.also { openArrange = false }
    fun takeOpenPicker(): Boolean = openPicker.also { openPicker = false }
    /** Where a game was opened from (a page's route and its name), for Back on the game page. */
    data class Origin(val route: String, val label: String)
    /** An [Origin] route meaning "Live TV, full screen" (a game opened from the player's Games list). */
    const val LIVE_FULLSCREEN = "livetv_fullscreen"
    @Volatile private var openFrom: Origin? = null
    /** Open a game. [from]: the page it was opened from; Back on the game goes back there. */
    fun openEvent(id: String, from: Origin? = null) { openEvent = id; openFrom = from }
    fun takeOpenEvent(): String? = openEvent.also { openEvent = null }
    /** The pending game to open, without clearing it: the Sports page only takes it once the game is loaded. */
    fun peekOpenEvent(): String? = openEvent
    fun takeOpenFrom(): Origin? = openFrom.also { openFrom = null }

    /** A replay from the start, for Live TV to start when it opens. */
    data class Catchup(val channelKey: String, val program: com.nuvio.tv.livetv.model.EpgProgram)

    /** A network channel can return to Sports without having an associated game. */
    private data class SportsReturn(val eventId: String?)
    /** Live TV was opened from the Sports page (Back goes back there), and on which game. */
    @Volatile private var returnTo: SportsReturn? = null
    @Volatile private var focusEvent: String? = null
    @Volatile private var returnSetAt = 0L
    fun openedFromSports(eventId: String? = null) { returnTo = SportsReturn(eventId); focusEvent = eventId; returnSetAt = System.currentTimeMillis() }
    /** Back goes to the game, even when this live channel has already moved on to another show. */
    fun openedLiveChannelFromEndedGame(eventId: String) {
        openedFromSports()
        focusEvent = eventId
        pickGame(null, null)
        catchup = null
    }
    fun takeReturnToSports(): Boolean = (returnTo != null).also { returnTo = null }
    val isWatchingFromSports: Boolean get() = returnTo != null
    val watchingEventId: String? get() = returnTo?.eventId
    fun clearReturn() { returnTo = null; focusEvent = null }
    /** Live TV closed some other way: Back there no longer goes to Sports. */
    fun dropReturn() {
        // Not while Live TV is still opening (its screens are swapped in once on the way).
        if (System.currentTimeMillis() - returnSetAt > 5_000) returnTo = null
    }
    fun takeFocusEvent(): String? = focusEvent.also { focusEvent = null }
    /** The replay or highlight last played from a game page: the highlight goes back on it. */
    @Volatile private var lastReplay: String? = null
    fun watchedReplay(channelKey: String) { lastReplay = channelKey }
    fun takeLastReplay(): String? = lastReplay.also { lastReplay = null }

    /**
     * The game picked to watch and its channel. One channel often carries several games (a league
     * channel, a network's whole afternoon), so only the picked game's card says PLAYING.
     */
    private var picked by mutableStateOf<Pair<String, String>?>(null)
    fun pickGame(eventId: String?, channelKey: String?) {
        picked = if (eventId != null && channelKey != null) channelKey to eventId else null
        SportsLive.picked.value = picked
    }
    /** The game picked on [channelKey], or null when that channel wasn't started from a game. */
    fun pickedGame(channelKey: String?): String? =
        picked?.takeIf { channelKey != null && it.first == channelKey }?.second

    @Volatile private var catchup: Catchup? = null
    fun catchup(c: Catchup) { catchup = c }
    fun takeCatchup(): Catchup? = catchup.also { catchup = null }
}

internal const val CHIP_MINE = "mine"

internal const val CHIP_LIVE = "live"

internal const val CHIP_ALL = "all"
/** A league from the top bar: "lg:" + its id. */

internal const val CHIP_LEAGUE = "lg:"
/** A sport you follow: My Teams' rows for that sport only ("sp:" + the sport's name). */

/**
 * Recording a game from Sports: the channel you pick, from a few minutes before the start, for
 * as long as you choose (overtime, extra time), using Live TV's own recordings.
 */
internal object SportsRecordings {
    /** Sports start a little early: 5 minutes before kick-off at least. */
    const val EARLY_MS = 5 * 60_000L
    val LENGTHS = (2..12).map { it * 30 } // 1:00 to 6:00

    private val _scheduled = MutableStateFlow<List<RecordingSchedule>>(emptyList())
    val scheduled: StateFlow<List<RecordingSchedule>> = _scheduled.asStateFlow()
    fun update(list: List<RecordingSchedule>) { _scheduled.value = list }

    /** How recordings name a show (the same clean-up Live TV's recordings use). */
    fun titleKey(title: String): String = com.nuvio.tv.livetv.ui.titleMarks(title).title.trim()

    /** The recording set for [ev] (by its title, starting up to the early padding before it). */
    fun forEvent(ev: SportsEvent, list: List<RecordingSchedule> = _scheduled.value): RecordingSchedule? {
        val key = titleKey(ev.title)
        return list.firstOrNull { it.title == key && it.startMs in (ev.startMs - 15 * 60_000L)..(ev.startMs + 60_000L) }
    }

    /** The usual length for the sport, rounded up to the half hour (football 2:00, NFL 3:30). */
    fun defaultLength(ev: SportsEvent): Int {
        val m = SportsCatalog.league(ev.leagueId)?.minutes ?: 180
        val rounded = ((m + 29) / 30) * 30
        return rounded.coerceIn(LENGTHS.first(), LENGTHS.last())
    }

    fun label(minutes: Int): String = "%d:%02d".format(minutes / 60, minutes % 60)
}

/**
 * "Channels from": which region's (or language's) channels a game's list shows.
 *
 * Worked out from what's already matched to a game (a dozen channels at most), never by
 * searching the guide again, so changing it is instant and costs no loading time. Saved in
 * [SportsSettings.channelRegion]: "" = all, "UK"/"US"/"IE"/"CA"/"AU", "EN" = any of those, or
 * "lang:es" and the like for a language.
 */
internal object ChannelRegions {
    const val ENGLISH = "EN"
    private val ENGLISH_REGIONS = setOf("UK", "US", "IE", "CA", "AU")

    private val LANGUAGES = listOf(
        "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian", "pt" to "Portuguese",
        "nl" to "Dutch", "pl" to "Polish", "tr" to "Turkish", "ar" to "Arabic", "ru" to "Russian"
    )

    /** Every choice, for Sports settings (the game page offers only the ones its channels have). */
    val all: List<Pair<String, String>> = listOf(
        "" to "All regions",
        ENGLISH to "English (UK, US, Ireland, Canada, Australia)",
        "UK" to "United Kingdom",
        "US" to "United States",
        "IE" to "Ireland",
        "CA" to "Canada",
        "AU" to "Australia & New Zealand"
    ) + LANGUAGES.map { (code, name) -> "lang:$code" to name }

    fun name(code: String): String = all.firstOrNull { it.first == code }?.second ?: code

    /** The short form, for the button on the game page. */
    fun shortName(code: String): String = when (code) {
        "" -> "All regions"
        ENGLISH -> "English"
        "UK" -> "UK"
        "US" -> "USA"
        "AU" -> "Australia"
        else -> name(code)
    }

    /** Does a channel from [channelCode] (see [SportsMatcher.channelRegionCode]) belong to [choice]? */
    fun includes(channelCode: String?, choice: String): Boolean = when {
        choice.isBlank() -> true
        channelCode == null -> false
        choice == ENGLISH -> channelCode in ENGLISH_REGIONS
        else -> channelCode == choice
    }

    fun includes(ch: LiveChannel, choice: String): Boolean =
        choice.isBlank() || includes(SportsMatcher.channelRegionCode(ch), choice)

    /**
     * [list] with the chosen region's channels moved up (your own picks stay on top; the order
     * is otherwise kept). Used for every game, so reminders, Watch now and the home rows pick a
     * channel from your region too.
     */
    fun regionFirst(list: List<ChannelMatch>, choice: String): List<ChannelMatch> {
        if (choice.isBlank() || list.size < 2) return list
        // A pair needs at most one comparison. Avoid the general grouping buffers (and
        // region parsing altogether when a manual pick alone determines its order).
        if (list.size == 2) {
            val first = list[0]
            val second = list[1]
            val firstManual = first.score >= 150
            val secondManual = second.score >= 150
            val swap = if (firstManual != secondManual) secondManual
                else !includes(first.channel, choice) && includes(second.channel, choice)
            return if (swap) listOf(second, first) else list
        }
        return regionFirst(list) { includes(it.channel, choice) }
    }

    /** Stable manual/region groups, without parsing the channel's region on every comparison. */
    internal fun regionFirst(list: List<ChannelMatch>, isPreferred: (ChannelMatch) -> Boolean): List<ChannelMatch> {
        if (list.size < 2) return list
        val manualCount = list.count { it.score >= 150 }
        val ranks = ByteArray(list.size)
        var previous = 4
        var ordered = true
        list.forEachIndexed { i, match ->
            val manual = match.score >= 150
            // Region has no effect when this is the only entry in its manual/automatic group.
            val groupSize = if (manual) manualCount else list.size - manualCount
            val rank = (if (manual) 2 else 0) + if (groupSize > 1 && isPreferred(match)) 1 else 0
            ranks[i] = rank.toByte()
            if (rank > previous) ordered = false
            previous = rank
        }
        if (ordered) return list
        val out = ArrayList<ChannelMatch>(list.size)
        for (rank in 3 downTo 0) {
            for (i in list.indices) if (ranks[i].toInt() == rank) out += list[i]
        }
        return out
    }

    /** The choices a game's channels offer, with how many of its channels each one has. */
    fun choicesFor(codes: Collection<String?>, current: String): List<Pair<String, Int>> {
        val counts = codes.filterNotNull().groupingBy { it }.eachCount()
        val out = ArrayList<Pair<String, Int>>()
        val english = codes.count { it != null && it in ENGLISH_REGIONS }
        // "English" is worth offering when it groups more than one region, or sets them apart from other languages.
        val englishRegions = counts.keys.count { it in ENGLISH_REGIONS }
        if (english > 0 && (englishRegions > 1 || counts.keys.any { it !in ENGLISH_REGIONS })) out += ENGLISH to english
        counts.entries.sortedByDescending { it.value }.forEach { (code, n) -> out += code to n }
        if (current.isNotBlank() && out.none { it.first == current }) out += current to 0
        return out
    }
}

internal object LeagueNetworks {
    /** In page order: sports in this order, a sport's networks in this order. */
    val all: List<LeagueNetwork> = listOf(
        LeagueNetwork("nfl", "FOOTBALL", "NFL Network", "NFL", 0xFF1C4F9C, listOf("nfl network"), listOf("redzone", "red zone")),
        LeagueNetwork("redzone", "FOOTBALL", "NFL RedZone", "RZ", 0xFFA8322D, listOf("redzone", "red zone")),
        LeagueNetwork("nbatv", "BASKETBALL", "NBA TV", "NBA", 0xFF8A3B1F, listOf("nba tv"), listOf("canada")),
        LeagueNetwork("nbatvca", "BASKETBALL", "NBA TV Canada", "NBA", 0xFF5A3A8F, listOf("nba tv canada")),
        LeagueNetwork("mlb", "BASEBALL", "MLB Network", "MLB", 0xFF1D6B5A, listOf("mlb network"), listOf("strike zone")),
        LeagueNetwork("strikezone", "BASEBALL", "MLB Strike Zone", "SZ", 0xFF4B5870, listOf("strike zone")),
        LeagueNetwork("nhl", "HOCKEY", "NHL Network", "NHL", 0xFF2F5D8A, listOf("nhl network")),
        LeagueNetwork("golf", "GOLF", "Golf Channel", "GC", 0xFF2E7D4F, listOf("golf channel")),
        LeagueNetwork("tennis", "TENNIS", "Tennis Channel", "TC", 0xFF7A8A22, listOf("tennis channel")),
        LeagueNetwork("laliga", "SOCCER", "LaLiga TV", "LL", 0xFFB5372E, listOf("laliga tv", "la liga tv")),
        LeagueNetwork("ligue1", "SOCCER", "Ligue 1+", "L1", 0xFF2A3F8F, listOf("ligue 1 plus"))
    )

    /** Names that are a replay or an archive of the channel, not the channel. */
    private val NOT_THE_CHANNEL = listOf("replay", "replays", "24 7", "classic", "vault", "encore", "highlights")

    /**
     * Which of [channels] are each network: by the channel's name only (never the guide), so this
     * is cheap and only needs doing again when the channel list changes.
     */
    fun find(channels: List<LiveChannel>): Map<String, List<LiveChannel>> {
        val out = LinkedHashMap<String, MutableList<LiveChannel>>()
        for (ch in channels) {
            if (SportsMatcher.isBanner(ch.name)) continue
            val n = SportsCatalog.norm(ch.name.replace("+", " plus "))
            for (net in all) {
                if (net.words.none { hasWord(n, it) }) continue
                if (net.not.any { hasWord(n, it) } || NOT_THE_CHANNEL.any { hasWord(n, it) }) continue
                out.getOrPut(net.id) { ArrayList() } += ch
            }
        }
        return out
    }

    /**
     * Every network as a tile. The channel you picked leads; otherwise the best of what was found
     * (your region and groups first, then the better picture). "Channels from" narrows the copies
     * when that leaves something.
     */
    fun tiles(found: Map<String, List<LiveChannel>>, settings: SportsSettings, byKey: Map<String, LiveChannel>): List<NetworkTile> {
        val rank = SportsMatcher.preferenceRank(settings)
        return all.map { net ->
            var list = found[net.id].orEmpty()
            if (settings.channelRegion.isNotBlank()) {
                val inRegion = list.filter { ChannelRegions.includes(it, settings.channelRegion) }
                if (inRegion.isNotEmpty()) list = inRegion
            }
            val sorted = list.sortedWith(compareByDescending<LiveChannel> { rank(it) }.thenByDescending { quality(it) })
            val pick = settings.leagueNetworkChannels[net.id]?.let { byKey[it] }
            val lead = pick ?: sorted.firstOrNull()
            NetworkTile(net, lead, sorted.filter { it.key != lead?.key }, pick != null)
        }
    }

    private fun quality(ch: LiveChannel): Int {
        val n = SportsCatalog.norm(ch.name)
        return when {
            hasWord(n, "4k") || hasWord(n, "uhd") -> 4
            hasWord(n, "fhd") || hasWord(n, "1080") || hasWord(n, "1080p") -> 3
            hasWord(n, "sd") || hasWord(n, "480") || hasWord(n, "576") -> 1
            else -> 2
        }
    }
}

/** How sure we are, from the guide, that tuning in now shows the game. */
internal enum class GuideKind { NOW, LATER, OTHER, UNKNOWN, ENDED }

/** One channel's guide line: a short [text] with its colour ([kind]) and, sometimes, what's on now ([detail]). */
internal class GuideLine(val kind: GuideKind, val text: String, val detail: String?)

/** The colour for a [GuideKind]: green showing it, the accent later, amber something else on, grey unknown. */
internal fun guideColor(kind: GuideKind, accent: Color): Color = when (kind) {
    GuideKind.NOW -> Color(0xFF5FD38D)
    GuideKind.LATER -> accent
    GuideKind.OTHER -> Color(0xFFF0C36A)
    GuideKind.UNKNOWN, GuideKind.ENDED -> (if (com.nuvio.tv.livetv.ui.ModernLook.on) com.nuvio.tv.livetv.ui.ModernLook.TextTertiary else Color(0xFF8B90A0))
}

/**
 * What [m]'s channel guide says about the game: on now, on later (and what's on until then),
 * something else on while the game is live, or no listing. [onNow]: the channel's programme on
 * now, from the guide (null: nothing listed). [m]'s own programme is the listing the game was
 * matched to, when there is one.
 */
internal fun guideLine(ev: SportsEvent, m: ChannelMatch, onNow: EpgProgram?, now: Long, use24h: Boolean): GuideLine {
    val p = m.program
    val nowTitle = onNow?.title?.takeIf { it.isNotBlank() }
    fun differs(a: EpgProgram?, b: EpgProgram?) = a == null || b == null || a.startMs != b.startMs || a.title != b.title
    return when {
        p != null && now >= p.startMs && now < p.stopMs -> GuideLine(GuideKind.NOW, "Showing it now", p.title.takeIf { it.isNotBlank() })
        p != null && p.startMs > now -> {
            val at = formatClock(p.startMs, use24h)
            val onNowTitle = nowTitle?.takeIf { differs(onNow, p) }
            // The game has started but this channel's listing is later: something else is on now.
            if (ev.state == GameState.LIVE && onNowTitle != null) GuideLine(GuideKind.OTHER, "Something else on now", "On now: $onNowTitle · the game is listed at $at")
            else GuideLine(GuideKind.LATER, "Shows it at $at", onNowTitle?.let { "On now: $it" })
        }
        p != null -> GuideLine(GuideKind.ENDED, "Its listing has ended", nowTitle?.let { "On now: $it" })
        nowTitle != null -> GuideLine(
            if (ev.state == GameState.LIVE) GuideKind.OTHER else GuideKind.UNKNOWN,
            "Not in this channel's guide", "On now: $nowTitle"
        )
        else -> GuideLine(GuideKind.UNKNOWN, "No guide info", null)
    }
}

/**
 * A league's (or a sport's) own channel: NFL Network, NBA TV, Golf Channel… [words] are what its
 * name says (lowercase, as [SportsCatalog.norm] writes them); a name with any of [not] is another
 * channel (RedZone isn't NFL Network).
 */
internal class LeagueNetwork(
    val id: String,
    val sport: String,
    val name: String,
    val mark: String,
    val color: Long,
    val words: List<String>,
    val not: List<String> = emptyList()
)

/** A network on the page: the channel it plays on now, and the other copies of it you have. */
internal class NetworkTile(
    val network: LeagueNetwork,
    val lead: LiveChannel?,
    val others: List<LiveChannel>,
    val picked: Boolean
)

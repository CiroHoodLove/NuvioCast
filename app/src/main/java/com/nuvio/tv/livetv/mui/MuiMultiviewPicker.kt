package com.nuvio.tv.livetv.mui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.multiview.MultiviewChannelOption
import com.nuvio.tv.livetv.multiview.MultiviewCollapseMemory
import com.nuvio.tv.livetv.multiview.MultiviewGroup
import com.nuvio.tv.livetv.multiview.MultiviewState
import com.nuvio.tv.livetv.multiview.searchMultiviewChannels
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.sports.ChannelMatch
import com.nuvio.tv.livetv.sports.PlayingBadge
import com.nuvio.tv.livetv.sports.SportsWatchFilter
import com.nuvio.tv.livetv.sports.SportsWatchGame
import com.nuvio.tv.livetv.sports.SportsWatchRow
import com.nuvio.tv.livetv.sports.StripGameCard
import com.nuvio.tv.livetv.ui.LONG_PRESS_MS
import com.nuvio.tv.livetv.ui.LiveTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PickerWidth = 360.dp
private val RowShape = RoundedCornerShape(14.dp)
private const val ALL_GROUP = "__all__"

private fun isMuiPickerKey(key: Key): Boolean =
    key == Key.DirectionUp || key == Key.DirectionDown || key == Key.DirectionLeft ||
        key == Key.DirectionRight || key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter

private fun isMuiPickerOk(key: Key): Boolean =
    key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter

private suspend fun LazyListState.keepVisible(index: Int) {
    val info = layoutInfo
    val full = info.visibleItemsInfo.filter {
        it.offset >= info.viewportStartOffset && it.offset + it.size <= info.viewportEndOffset
    }
    if (full.isEmpty()) return
    val first = full.first().index
    val last = full.last().index
    if (index < first) scrollToItem((index - 1).coerceAtLeast(0))
    else if (index > last) scrollToItem((index - (last - first)).coerceAtLeast(0))
}

private sealed interface MuiTreeItem {
    val key: String
    class Head(val sourceId: String, val name: String, val count: Int, val collapsed: Boolean) : MuiTreeItem {
        override val key get() = "h:$sourceId"
    }
    class Group(val id: String, val title: String, val count: Int, val isOpen: Boolean) : MuiTreeItem {
        override val key get() = "g:$id"
    }
    class Channel(val option: MultiviewChannelOption) : MuiTreeItem {
        override val key get() = "c:${option.key}"
    }
}

private sealed interface MuiPanelItem {
    class Title(val key: String, val text: String) : MuiPanelItem
    class Game(val game: SportsWatchGame, val rowKey: String) : MuiPanelItem
}

/**
 * Mui side-panel channel & sports picker for a Multiview pane. Keeps identical tree/search/sports
 * cursor behaviour and callbacks as classic MultiviewChannelPicker.
 */
@Composable
internal fun MuiMultiviewChannelPicker(
    state: MultiviewState,
    paneId: Int,
    dockRight: Boolean,
    optionsSource: List<LiveChannel>,
    groups: List<MultiviewGroup>,
    channelsIn: suspend (String?) -> List<MultiviewChannelOption>,
    group: String?,
    onGroup: (String?) -> Unit,
    sportsMode: Boolean,
    onSportsMode: (Boolean) -> Unit,
    rows: List<SportsWatchRow>,
    filters: List<SportsWatchFilter>,
    filterKey: String?,
    onFilter: (String) -> Unit,
    loadingGames: Boolean,
    selectedEventId: String?,
    hideScores: Boolean,
    onGame: (SportsWatchGame) -> Boolean,
    onGameFocus: (SportsWatchGame) -> Unit = {},
    onPlayGame: (SportsWatchGame) -> Boolean,
    onStream: (SportsWatchGame, String) -> Unit,
    onGameInfo: (SportsWatchGame) -> Unit,
    startGameId: String?,
    nowOn: suspend (Collection<String>) -> Map<String, EpgProgram>,
    onSelect: (MultiviewChannelOption) -> Unit,
    onClear: () -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    keepOpen: Boolean = false,
) {
    val context = LocalContext.current
    val selectedPane = state.panes.firstOrNull { it.id == paneId }
    fun closeAfterStream(channelKey: String) {
        if (!keepOpen || channelKey == selectedPane?.channelKey) onClose()
    }

    val logos by produceState(emptyMap<String, String>(), optionsSource) {
        value = withContext(Dispatchers.Default) {
            buildMap {
                optionsSource.forEachIndexed { i, c ->
                    if (i % 256 == 0) ensureActive()
                    c.logo?.takeIf { it.isNotBlank() }?.let { put(c.key, it) }
                }
            }
        }
    }

    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var collapsed by remember { mutableStateOf(MultiviewCollapseMemory.load(context.applicationContext)) }
    var openId by remember { mutableStateOf(group?.takeIf { it == ALL_GROUP || groups.any { g -> g.id == it } }) }

    val openChannels by produceState(null as Pair<String?, List<MultiviewChannelOption>>?, openId, groups, optionsSource) {
        val id = openId
        value = if (id == null) null else id to channelsIn(id.takeIf { it != ALL_GROUP })
    }
    val everything by produceState(emptyList<MultiviewChannelOption>(), searching, optionsSource) {
        value = if (searching) channelsIn(null) else emptyList()
    }
    val results by produceState(emptyList<MultiviewChannelOption>(), everything, searching, query) {
        value = if (searching) searchMultiviewChannels(everything, query, 5000) else emptyList()
    }
    val paneOf = remember(state.panes) {
        buildMap { state.panes.forEach { pane -> pane.channelKey?.let { k -> if (k !in this) put(k, pane.id) } } }
    }
    val paneKeys = remember(state.panes) { state.panes.map { it.channelKey } }

    val tree = remember(groups, collapsed, openId, openChannels, optionsSource.size) {
        val loaded = openChannels?.takeIf { it.first == openId }?.second.orEmpty()
        buildList<MuiTreeItem> {
            fun addGroup(id: String, title: String, count: Int) {
                val nowOpen = openId == id
                add(MuiTreeItem.Group(id, title, count, nowOpen))
                if (nowOpen) loaded.forEach { add(MuiTreeItem.Channel(it)) }
            }
            addGroup(ALL_GROUP, "All channels", optionsSource.size)
            groups.filter { it.sourceId == null }.forEach { addGroup(it.id, it.title, it.count) }
            val byList = LinkedHashMap<String, MutableList<MultiviewGroup>>()
            groups.filter { it.sourceId != null }.forEach { byList.getOrPut(it.sourceId!!) { ArrayList() }.add(it) }
            byList.forEach { (sourceId, list) ->
                val folded = sourceId in collapsed
                add(MuiTreeItem.Head(sourceId, list.first().sourceName ?: "Playlist", list.size, folded))
                if (!folded) list.forEach { addGroup(it.id, it.title, it.count) }
            }
        }
    }

    var index by remember { mutableIntStateOf(0) }
    var placed by remember { mutableStateOf(false) }
    var focusKey by remember { mutableStateOf<String?>(null) }
    var searchIndex by remember { mutableIntStateOf(0) }
    var hasFocus by remember { mutableStateOf(false) }
    val treeState = rememberLazyListState()
    val searchState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val listFocus = remember { FocusRequester() }
    val fieldFocus = remember { FocusRequester() }
    val actionFocus = remember { FocusRequester() }
    val tabFocus = remember { FocusRequester() }
    val hasChannel = selectedPane?.channelKey != null
    val failed = selectedPane?.error != null
    val showActions = searching || !sportsMode || hasChannel || failed
    val filterFocus = remember { FocusRequester() }
    var filterJump by remember { mutableStateOf(false) }

    val items = remember(rows) {
        buildList<MuiPanelItem> {
            rows.forEach { row ->
                if (row.games.isNotEmpty()) {
                    add(MuiPanelItem.Title(row.key, row.title))
                    row.games.forEach { add(MuiPanelItem.Game(it, row.key)) }
                }
            }
        }
    }
    val gameAt = remember(items) { items.indices.filter { items[it] is MuiPanelItem.Game } }
    val sportsState = rememberLazyListState()
    var gameCursor by remember { mutableIntStateOf(0) }
    var gamePlaced by remember { mutableStateOf(false) }
    var streamOpenGame by remember { mutableStateOf<SportsWatchGame?>(null) }
    val streamsGame: SportsWatchGame? = streamOpenGame?.let { g ->
        rows.firstNotNullOfOrNull { r -> r.games.firstOrNull { it.event.id == g.event.id } } ?: g
    }
    var streamIndex by remember { mutableIntStateOf(0) }
    val streamState = rememberLazyListState()
    val streams = streamsGame?.channels.orEmpty().distinctBy { it.channel.key }
    var optionsGame by remember { mutableStateOf<SportsWatchGame?>(null) }
    var optionIndex by remember { mutableIntStateOf(0) }
    val okHeld = remember { booleanArrayOf(false) }
    val holdJob = remember { arrayOfNulls<Job>(1) }

    val shows = remember { mutableStateMapOf<String, EpgProgram>() }
    val windowKeys by remember(tree, results, searching) {
        derivedStateOf {
            if (searching) {
                val from = searchState.firstVisibleItemIndex.coerceIn(0, results.size)
                results.subList(from, (from + 16).coerceAtMost(results.size)).map { it.key }
            } else {
                val from = treeState.firstVisibleItemIndex.coerceIn(0, tree.size)
                tree.subList(from, (from + 16).coerceAtMost(tree.size)).mapNotNull { (it as? MuiTreeItem.Channel)?.option?.key }
            }
        }
    }
    LaunchedEffect(windowKeys, sportsMode) {
        if (sportsMode) return@LaunchedEffect
        delay(150L)
        val missing = windowKeys.filter { it !in shows }
        if (missing.isNotEmpty()) shows.putAll(nowOn(missing))
    }
    val now = remember { System.currentTimeMillis() }

    LaunchedEffect(tree) {
        val moveTo = focusKey
        if (moveTo != null) {
            focusKey = null
            tree.indexOfFirst { it.key == moveTo }.takeIf { it >= 0 }?.let { index = it }
        } else if (!placed) {
            val loaded = openId == null || openChannels?.first == openId
            if (!loaded) return@LaunchedEffect
            placed = true
            val at = tree.indexOfFirst { it is MuiTreeItem.Channel && it.option.key == selectedPane?.channelKey }.takeIf { it >= 0 }
                ?: tree.indexOfFirst { it is MuiTreeItem.Group && it.id == openId }.takeIf { it >= 0 }
                ?: 0
            index = at
            treeState.scrollToItem((at - 2).coerceAtLeast(0))
        } else {
            index = index.coerceIn(0, (tree.size - 1).coerceAtLeast(0))
        }
    }
    LaunchedEffect(results) { searchIndex = searchIndex.coerceIn(0, (results.size - 1).coerceAtLeast(0)) }
    LaunchedEffect(query) {
        searchIndex = 0
        searchState.scrollToItem(0)
    }
    LaunchedEffect(items) {
        if (filterJump) {
            filterJump = false
            gameCursor = 0
            sportsState.scrollToItem(0)
            return@LaunchedEffect
        }
        if (gameAt.isEmpty()) return@LaunchedEffect
        if (!gamePlaced) {
            gamePlaced = true
            val target = items.indexOfFirst { it is MuiPanelItem.Game && it.game.event.id == startGameId }.takeIf { it >= 0 }
                ?: items.indexOfFirst { it is MuiPanelItem.Game && it.game.event.id == selectedEventId }.takeIf { it >= 0 }
                ?: items.indexOfFirst { it is MuiPanelItem.Game && it.game.channels.any { m -> m.channel.key == selectedPane?.channelKey } }.takeIf { it >= 0 }
                ?: items.indexOfFirst { it is MuiPanelItem.Game && it.game.channels.isNotEmpty() }.takeIf { it >= 0 }
                ?: gameAt.first()
            gameCursor = gameAt.indexOf(target).coerceAtLeast(0)
            sportsState.scrollToItem((target - 1).coerceAtLeast(0))
        } else {
            gameCursor = gameCursor.coerceIn(0, gameAt.lastIndex)
        }
    }
    LaunchedEffect(index) { treeState.keepVisible(index) }
    LaunchedEffect(searchIndex) { searchState.keepVisible(searchIndex) }
    LaunchedEffect(gameCursor, gameAt) {
        val at = gameAt.getOrNull(gameCursor) ?: return@LaunchedEffect
        sportsState.keepVisible(if (items.getOrNull(at - 1) is MuiPanelItem.Title) at - 1 else at)
    }
    val restingGameId = if (sportsMode) (items.getOrNull(gameAt.getOrNull(gameCursor) ?: -1) as? MuiPanelItem.Game)?.game?.event?.id else null
    LaunchedEffect(restingGameId) {
        val id = restingGameId ?: return@LaunchedEffect
        delay(600L)
        (items.getOrNull(gameAt.getOrNull(gameCursor) ?: -1) as? MuiPanelItem.Game)?.game
            ?.takeIf { it.event.id == id }?.let(onGameFocus)
    }
    LaunchedEffect(streamIndex) { streamState.keepVisible(streamIndex) }
    LaunchedEffect(Unit) {
        delay(60L)
        runCatching { listFocus.requestFocus() }
    }

    val filtersShown = sportsMode && !searching && optionsGame == null && streamsGame == null && filters.isNotEmpty()
    fun upFromList() {
        runCatching {
            (if (searching) fieldFocus else if (filtersShown) filterFocus else if (showActions) actionFocus else tabFocus).requestFocus()
        }
    }
    fun pickFilter(key: String) {
        if (key == filterKey) {
            runCatching { listFocus.requestFocus() }
            return
        }
        filterJump = true
        gameCursor = 0
        onFilter(key)
        scope.launch {
            sportsState.scrollToItem(0)
            delay(3_000L)
            filterJump = false
        }
        runCatching { listFocus.requestFocus() }
    }
    fun openSearch() { searching = true }
    fun closeSearch() {
        query = ""
        searching = false
        scope.launch {
            delay(60L)
            runCatching { actionFocus.requestFocus() }
        }
    }
    fun toggleList(head: MuiTreeItem.Head) {
        val next = if (head.collapsed) collapsed - head.sourceId else collapsed + head.sourceId
        collapsed = next
        MultiviewCollapseMemory.save(context.applicationContext, next)
        focusKey = head.key
    }
    fun toggleGroup(g: MuiTreeItem.Group) {
        openId = if (g.isOpen) null else g.id
        if (!g.isOpen) onGroup(g.id)
        focusKey = g.key
    }
    fun playGame(game: SportsWatchGame) {
        if (game.channels.isEmpty()) {
            LiveTvNotice.show("No matched channel for this game. Choose a broadcast on the Sports page first.")
        } else {
            val already = game.event.id == selectedEventId
            if (onPlayGame(game)) {
                if (!keepOpen || already) onClose()
            } else {
                LiveTvNotice.show("No available stream for this game right now. Choose another game or check its broadcasts on the Sports page.")
            }
        }
    }
    fun openStreams(game: SportsWatchGame) {
        if (game.channels.isNotEmpty() && onGame(game)) {
            streamOpenGame = game
            streamIndex = game.channels.distinctBy { it.channel.key }
                .indexOfFirst { it.channel.key == selectedPane?.channelKey }.coerceAtLeast(0)
        } else {
            LiveTvNotice.show("No other streams for this game right now.")
        }
    }
    fun back() {
        when {
            searching -> closeSearch()
            sportsMode && optionsGame != null -> optionsGame = null
            sportsMode && streamsGame != null -> streamOpenGame = null
            else -> onClose()
        }
    }

    val title = when {
        searching -> "Search"
        sportsMode && optionsGame != null -> optionsGame?.event?.title ?: "Game"
        sportsMode -> streamsGame?.event?.title?.let { "Other streams" } ?: "Games"
        else -> "Channels"
    }
    val hint = when {
        searching -> "OK: play in P${paneId + 1} · Back: close search"
        sportsMode && optionsGame != null -> "OK: choose · Back: games"
        sportsMode && streamsGame != null -> "OK: play this stream in P${paneId + 1} · Back: games"
        sportsMode -> "OK: play in P${paneId + 1} · Hold OK: more options · Back: close"
        else -> "OK: open or play in P${paneId + 1} · Left: fold · Back: close"
    }

    Dialog(
        onDismissRequest = ::back,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        MuiScale(1200f) {
            val shimmerPhase = rememberShimmerPhase()
            Box(Modifier.fillMaxSize().background(Mui.Veil).muiSideKeysContained()) {
                Column(
                    Modifier
                        .align(if (dockRight) Alignment.CenterEnd else Alignment.CenterStart)
                        .fillMaxHeight()
                        .padding(16.dp)
                        .width(PickerWidth)
                        .muiCard(26.dp)
                        .padding(vertical = 14.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
                        MuiText("PANE ${paneId + 1}", size = 11, color = Mui.Dim, strong = true)
                        Spacer(Modifier.height(2.dp))
                        MuiText(title, size = 20, strong = true)
                    }
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth()
                                .onPreviewKeyEvent { event ->
                                    if (event.key == Key.DirectionDown) {
                                        if (event.type == KeyEventType.KeyDown) {
                                            val target = when {
                                                searching -> fieldFocus
                                                showActions -> actionFocus
                                                filtersShown -> filterFocus
                                                else -> listFocus
                                            }
                                            if (!runCatching { target.requestFocus() }.isSuccess) runCatching { listFocus.requestFocus() }
                                        }
                                        true
                                    } else false
                                },
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MuiPill(
                                text = "Channels",
                                selected = !sportsMode,
                                modifier = Modifier.weight(1f),
                                requester = if (!sportsMode) tabFocus else null,
                                height = 38.dp,
                                off = Mui.Raised,
                                focusBg = Mui.Focus,
                                onClick = {
                                    if (searching) closeSearch()
                                    onSportsMode(false)
                                },
                            )
                            MuiPill(
                                text = "Sports",
                                selected = sportsMode,
                                modifier = Modifier.weight(1f),
                                requester = if (sportsMode) tabFocus else null,
                                vector = Icons.Default.SportsSoccer,
                                height = 38.dp,
                                off = Mui.Raised,
                                focusBg = Mui.Focus,
                                onClick = {
                                    if (searching) closeSearch()
                                    onSportsMode(true)
                                },
                            )
                        }
                        if (searching) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .onPreviewKeyEvent { event ->
                                        if (event.key == Key.DirectionDown) {
                                            if (event.type == KeyEventType.KeyDown) runCatching { listFocus.requestFocus() }
                                            true
                                        } else false
                                    },
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Mui.Raised)
                                ) {
                                    LiveTextField(
                                        value = query,
                                        onValueChange = { query = it },
                                        hint = "Search channels",
                                        focusRequester = fieldFocus,
                                        onDone = { if (results.isNotEmpty()) runCatching { listFocus.requestFocus() } },
                                    )
                                }
                                MuiPill(
                                    text = "Done",
                                    selected = false,
                                    height = 38.dp,
                                    off = Mui.Raised,
                                    focusBg = Mui.Focus,
                                    onClick = ::closeSearch,
                                )
                            }
                            LaunchedEffect(Unit) { runCatching { fieldFocus.requestFocus() } }
                        } else if (showActions) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .onPreviewKeyEvent { event ->
                                        if (event.key == Key.DirectionDown) {
                                            if (event.type == KeyEventType.KeyDown) {
                                                runCatching { (if (filtersShown) filterFocus else listFocus).requestFocus() }
                                            }
                                            true
                                        } else false
                                    },
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (!sportsMode) {
                                    MuiPill(
                                        text = "Search",
                                        selected = false,
                                        modifier = Modifier.weight(1f),
                                        requester = actionFocus,
                                        vector = Icons.Default.Search,
                                        height = 38.dp,
                                        off = Mui.Raised,
                                        focusBg = Mui.Focus,
                                        onClick = ::openSearch,
                                    )
                                }
                                if (hasChannel || failed) {
                                    MuiPill(
                                        text = "Clear",
                                        selected = false,
                                        requester = if (sportsMode) actionFocus else null,
                                        vector = Icons.Default.Close,
                                        height = 38.dp,
                                        off = Mui.Raised,
                                        focusBg = Mui.Focus,
                                        onClick = onClear,
                                    )
                                }
                                if (failed) {
                                    MuiPill(
                                        text = "Retry",
                                        selected = false,
                                        vector = Icons.Default.Refresh,
                                        height = 38.dp,
                                        off = Mui.Raised,
                                        focusBg = Mui.Focus,
                                        onClick = onRetry,
                                    )
                                }
                            }
                        }
                        if (filtersShown) {
                            val chipKey = filterKey?.takeIf { k -> filters.any { it.key == k } } ?: filters.first().key
                            val chipState = rememberLazyListState()
                            LaunchedEffect(chipKey, filters) {
                                val at = filters.indexOfFirst { it.key == chipKey }
                                if (at > 0) chipState.scrollToItem((at - 1).coerceAtLeast(0))
                            }
                            LazyRow(
                                Modifier.fillMaxWidth()
                                    .onPreviewKeyEvent { event ->
                                        when (event.key) {
                                            Key.DirectionDown -> {
                                                if (event.type == KeyEventType.KeyDown) runCatching { listFocus.requestFocus() }
                                                true
                                            }
                                            Key.DirectionUp -> {
                                                if (event.type == KeyEventType.KeyDown) {
                                                    runCatching { (if (showActions) actionFocus else tabFocus).requestFocus() }
                                                }
                                                true
                                            }
                                            else -> false
                                        }
                                    },
                                state = chipState,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                contentPadding = PaddingValues(horizontal = 2.dp),
                            ) {
                                itemsIndexed(filters, key = { _, f -> f.key }) { _, f ->
                                    MuiPill(
                                        text = "${f.icon}  ${f.label}",
                                        selected = f.key == filterKey,
                                        requester = if (f.key == chipKey) filterFocus else null,
                                        height = 34.dp,
                                        off = Mui.Raised,
                                        focusBg = Mui.Focus,
                                        onClick = { pickFilter(f.key) },
                                    )
                                }
                            }
                        }
                    }

                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .onPreviewKeyEvent { event ->
                                if (!isMuiPickerKey(event.key)) return@onPreviewKeyEvent false
                                val down = event.type == KeyEventType.KeyDown
                                val ok = isMuiPickerOk(event.key)
                                when {
                                    sportsMode && optionsGame != null -> if (down) when {
                                        event.key == Key.DirectionDown -> if (optionIndex < 1) optionIndex++
                                        event.key == Key.DirectionUp -> if (optionIndex > 0) optionIndex-- else upFromList()
                                        event.key == Key.DirectionLeft -> optionsGame = null
                                        ok && event.nativeKeyEvent.repeatCount == 0 -> optionsGame?.let { g ->
                                            if (optionIndex == 0) {
                                                optionsGame = null
                                                openStreams(g)
                                            } else onGameInfo(g)
                                        }
                                    }
                                    sportsMode && streamsGame != null -> if (down) when {
                                        event.key == Key.DirectionDown -> if (streamIndex < streams.lastIndex) streamIndex++
                                        event.key == Key.DirectionUp -> if (streamIndex > 0) streamIndex-- else upFromList()
                                        event.key == Key.DirectionLeft -> streamOpenGame = null
                                        ok && event.nativeKeyEvent.repeatCount == 0 -> streams.getOrNull(streamIndex)?.let { m ->
                                            streamsGame?.let { g ->
                                                val k = m.channel.key
                                                closeAfterStream(k)
                                                onStream(g, k)
                                            }
                                        }
                                    }
                                    sportsMode -> {
                                        val game = (items.getOrNull(gameAt.getOrNull(gameCursor) ?: -1) as? MuiPanelItem.Game)?.game
                                        when {
                                            ok -> {
                                                fun openOptions() {
                                                    okHeld[0] = false
                                                    holdJob[0]?.cancel()
                                                    game?.let {
                                                        optionsGame = it
                                                        optionIndex = 0
                                                    }
                                                }
                                                if (down) {
                                                    if (event.nativeKeyEvent.repeatCount == 0) {
                                                        okHeld[0] = true
                                                        holdJob[0]?.cancel()
                                                        holdJob[0] = scope.launch {
                                                            delay(LONG_PRESS_MS)
                                                            if (okHeld[0]) openOptions()
                                                        }
                                                    } else if (okHeld[0]) openOptions()
                                                } else if (okHeld[0]) {
                                                    okHeld[0] = false
                                                    holdJob[0]?.cancel()
                                                    game?.let(::playGame)
                                                }
                                            }
                                            !down -> Unit
                                            event.key == Key.DirectionDown -> if (gameCursor < gameAt.lastIndex) gameCursor++
                                            event.key == Key.DirectionUp -> if (gameCursor > 0) gameCursor-- else upFromList()
                                            event.key == Key.DirectionLeft -> if (event.nativeKeyEvent.repeatCount == 0) {
                                                if (gameCursor > 0) gameCursor = 0 else upFromList()
                                            }
                                        }
                                    }
                                    !down -> Unit
                                    searching -> when {
                                        event.key == Key.DirectionDown -> if (searchIndex < results.lastIndex) searchIndex++
                                        event.key == Key.DirectionUp -> if (searchIndex > 0) searchIndex-- else upFromList()
                                        ok -> results.getOrNull(searchIndex)?.let(onSelect)
                                    }
                                    else -> {
                                        val item = tree.getOrNull(index)
                                        when {
                                            event.key == Key.DirectionDown -> if (index < tree.lastIndex) index++
                                            event.key == Key.DirectionUp -> if (index > 0) index-- else upFromList()
                                            event.key == Key.DirectionLeft -> {
                                                val folded = when (item) {
                                                    is MuiTreeItem.Head -> if (!item.collapsed) { toggleList(item); true } else false
                                                    is MuiTreeItem.Group -> if (item.isOpen) { toggleGroup(item); true } else false
                                                    is MuiTreeItem.Channel -> tree.subList(0, index.coerceIn(0, tree.size))
                                                        .indexOfLast { it is MuiTreeItem.Group && it.isOpen }
                                                        .takeIf { it >= 0 }?.let { index = it; true } ?: false
                                                    null -> false
                                                }
                                                if (!folded && event.nativeKeyEvent.repeatCount == 0) {
                                                    if (index > 0) index = 0 else upFromList()
                                                }
                                            }
                                            event.key == Key.DirectionRight -> when (item) {
                                                is MuiTreeItem.Head -> if (item.collapsed) toggleList(item)
                                                is MuiTreeItem.Group -> if (!item.isOpen) toggleGroup(item)
                                                else -> Unit
                                            }
                                            ok -> when (item) {
                                                is MuiTreeItem.Head -> toggleList(item)
                                                is MuiTreeItem.Group -> toggleGroup(item)
                                                is MuiTreeItem.Channel -> onSelect(item.option)
                                                null -> Unit
                                            }
                                        }
                                    }
                                }
                                true
                            }
                            .onFocusChanged { hasFocus = it.hasFocus }
                            .focusRequester(listFocus)
                            .focusable()
                    ) {
                        when {
                            sportsMode && optionsGame != null -> Column(
                                Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                MuiPickerOptionRow("Change stream", "Pick another broadcast of this game", optionIndex == 0, hasFocus) {
                                    optionsGame?.let { g ->
                                        optionsGame = null
                                        openStreams(g)
                                    }
                                }
                                MuiPickerOptionRow("View in Sports hub", "Open the game's page; Back returns here", optionIndex == 1, hasFocus) {
                                    optionsGame?.let(onGameInfo)
                                }
                            }
                            sportsMode && streamsGame != null -> {
                                if (streams.isEmpty()) {
                                    MuiText("No streams available for this game.", Modifier.padding(20.dp), size = 14, color = Mui.Dim, maxLines = 3)
                                } else LazyColumn(
                                    state = streamState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    itemsIndexed(streams, key = { _, m -> m.channel.key }) { i, match ->
                                        MuiPickerStreamRow(
                                            match = match,
                                            selected = i == streamIndex,
                                            active = hasFocus,
                                            playing = match.channel.key == selectedPane?.channelKey,
                                            best = i == 0,
                                            onClick = {
                                                streamsGame?.let { g ->
                                                    val k = match.channel.key
                                                    closeAfterStream(k)
                                                    onStream(g, k)
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                            sportsMode -> {
                                if (gameAt.isEmpty()) {
                                    Column(
                                        Modifier.padding(20.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (loadingGames) {
                                            MuiText("Loading games…", size = 15, strong = true)
                                            repeat(4) {
                                                MuiShimmer(shimmerPhase, Modifier.fillMaxWidth().height(72.dp), RowShape)
                                            }
                                        } else {
                                            MuiText("No live games available", size = 15, strong = true)
                                            MuiText(
                                                "Your Sports games appear here when they are live or about to start.",
                                                size = 13,
                                                color = Mui.Dim,
                                                maxLines = 3,
                                            )
                                        }
                                    }
                                } else LazyColumn(
                                    state = sportsState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(vertical = 4.dp),
                                ) {
                                    itemsIndexed(items, key = { _, item ->
                                        when (item) {
                                            is MuiPanelItem.Title -> "t:${item.key}"
                                            is MuiPanelItem.Game -> "g:${item.rowKey}:${item.game.event.id}"
                                        }
                                    }) { i, item ->
                                        when (item) {
                                            is MuiPanelItem.Title -> MuiText(
                                                item.text,
                                                Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp),
                                                size = 12,
                                                strong = true,
                                                color = Mui.Dim,
                                            )
                                            is MuiPanelItem.Game -> StripGameCard(
                                                game = item.game,
                                                selected = item.game.event.id == selectedEventId,
                                                paneChannelKeys = paneKeys,
                                                focusedPane = paneId,
                                                hideScores = hideScores,
                                                onClick = {
                                                    gameCursor = gameAt.indexOf(i).coerceAtLeast(0)
                                                    playGame(item.game)
                                                },
                                                onLongClick = {
                                                    gameCursor = gameAt.indexOf(i).coerceAtLeast(0)
                                                    optionsGame = item.game
                                                    optionIndex = 0
                                                },
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                                cursorOn = hasFocus && gameAt.getOrNull(gameCursor) == i,
                                                cardHeight = 108.dp,
                                            )
                                        }
                                    }
                                }
                            }
                            searching -> {
                                if (results.isEmpty()) {
                                    MuiText(
                                        if (optionsSource.isEmpty()) "No available channels. Add a playlist in Live TV settings."
                                        else "No channel names match",
                                        Modifier.padding(20.dp),
                                        size = 14,
                                        color = Mui.Dim,
                                        maxLines = 3,
                                    )
                                } else LazyColumn(
                                    state = searchState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    itemsIndexed(results, key = { _, option -> option.key }) { i, option ->
                                        MuiPickerChannelRow(
                                            option = option,
                                            logo = logos[option.key],
                                            show = shows[option.key],
                                            now = now,
                                            selected = i == searchIndex,
                                            active = hasFocus,
                                            playingHere = selectedPane?.channelKey == option.key,
                                            otherPane = paneOf[option.key]?.takeIf { it != paneId },
                                            onClick = { onSelect(option) },
                                        )
                                    }
                                }
                            }
                            optionsSource.isEmpty() -> MuiText(
                                "No available channels. Add a playlist in Live TV settings.",
                                Modifier.padding(20.dp),
                                size = 14,
                                color = Mui.Dim,
                                maxLines = 3,
                            )
                            else -> LazyColumn(
                                state = treeState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                itemsIndexed(tree, key = { _, item -> item.key }) { i, item ->
                                    when (item) {
                                        is MuiTreeItem.Head -> MuiPickerHeadRow(item.name, item.count, item.collapsed, i == index, hasFocus) { toggleList(item) }
                                        is MuiTreeItem.Group -> MuiPickerGroupRow(item.title, item.count, item.isOpen, i == index, hasFocus) { toggleGroup(item) }
                                        is MuiTreeItem.Channel -> MuiPickerChannelRow(
                                            option = item.option,
                                            logo = logos[item.option.key],
                                            show = shows[item.option.key],
                                            now = now,
                                            selected = i == index,
                                            active = hasFocus,
                                            playingHere = selectedPane?.channelKey == item.option.key,
                                            otherPane = paneOf[item.option.key]?.takeIf { it != paneId },
                                            onClick = { onSelect(item.option) },
                                            indent = 12.dp,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    MuiText(
                        hint,
                        size = 11,
                        color = Mui.Dim,
                        maxLines = 2,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MuiPickerHeadRow(
    name: String,
    count: Int,
    collapsed: Boolean,
    selected: Boolean,
    active: Boolean,
    onClick: () -> Unit,
) {
    val bg = when {
        selected && active -> Mui.Focus
        selected -> Mui.Raised
        else -> Color.Transparent
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RowShape)
            .background(bg)
            .then(if (selected && active) Modifier.border(2.5.dp, Mui.accent, RowShape) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            if (collapsed) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Default.KeyboardArrowDown,
            contentDescription = if (collapsed) "Folded" else "Open",
            tint = Mui.Dim,
            modifier = Modifier.size(18.dp),
        )
        MuiText(name, Modifier.weight(1f), size = 13, color = Mui.Dim, strong = selected && active)
        MuiText(count.toString(), size = 12, color = Mui.Dim)
    }
}

@Composable
private fun MuiPickerGroupRow(
    title: String,
    count: Int,
    isOpen: Boolean,
    selected: Boolean,
    active: Boolean,
    onClick: () -> Unit,
) {
    val bg = when {
        selected && active -> Mui.Focus
        selected -> Mui.Raised
        else -> Color.Transparent
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RowShape)
            .background(bg)
            .then(if (selected && active) Modifier.border(2.5.dp, Mui.accent, RowShape) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            if (isOpen) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = Mui.Text,
            modifier = Modifier.size(16.dp),
        )
        MuiText(title, Modifier.weight(1f), size = 15, strong = isOpen || (selected && active))
        MuiText(count.toString(), size = 12, color = Mui.Dim)
    }
}

@Composable
private fun MuiPickerChannelRow(
    option: MultiviewChannelOption,
    logo: String?,
    show: EpgProgram?,
    now: Long,
    selected: Boolean,
    active: Boolean,
    playingHere: Boolean,
    otherPane: Int?,
    onClick: () -> Unit,
    indent: Dp = 0.dp,
) {
    val bg = when {
        selected && active -> Mui.Focus
        selected -> Mui.Raised
        else -> Color.Transparent
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(64.dp)
            .padding(start = indent)
            .clip(RowShape)
            .background(bg)
            .then(if (selected && active) Modifier.border(2.5.dp, Mui.accent, RowShape) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MuiText(
            option.number.toString(),
            modifier = Modifier.width(34.dp),
            align = TextAlign.End,
            color = Mui.Dim,
            size = 13,
        )
        MuiLogo(logo, 32.dp, name = option.title)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            MuiText(option.title, size = 15, strong = selected && active)
            MuiText(
                show?.title ?: "No program information",
                size = 12,
                color = if (show == null) Mui.Dim else Mui.accent,
            )
            if (show != null) MuiProgress(show.progress(now), height = 3.dp)
        }
        when {
            playingHere -> Icon(Icons.Default.PlayArrow, contentDescription = "Playing here", tint = Mui.accent, modifier = Modifier.size(20.dp))
            otherPane != null -> Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Mui.Raised)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                MuiText("P${otherPane + 1}", size = 11, strong = true)
            }
        }
    }
}

@Composable
private fun MuiPickerOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    active: Boolean,
    onClick: () -> Unit,
) {
    val bg = when {
        selected && active -> Mui.Focus
        selected -> Mui.Raised
        else -> Color.Transparent
    }
    Column(
        Modifier
            .fillMaxWidth()
            .height(60.dp)
            .clip(RowShape)
            .background(bg)
            .then(if (selected && active) Modifier.border(2.5.dp, Mui.accent, RowShape) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        MuiText(title, size = 15, strong = true)
        MuiText(subtitle, size = 12, color = Mui.Dim)
    }
}

@Composable
private fun MuiPickerStreamRow(
    match: ChannelMatch,
    selected: Boolean,
    active: Boolean,
    playing: Boolean,
    best: Boolean,
    onClick: () -> Unit,
) {
    val bg = when {
        selected && active -> Mui.Focus
        selected -> Mui.Raised
        else -> Color.Transparent
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(60.dp)
            .clip(RowShape)
            .background(bg)
            .then(if (selected && active) Modifier.border(2.5.dp, Mui.accent, RowShape) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        MuiLogo(match.channel.logo, 32.dp, name = match.channel.name)
        Column(Modifier.weight(1f)) {
            MuiText(match.channel.name, size = 14, strong = true)
            MuiText(
                listOfNotNull(match.quality?.takeIf { it.isNotBlank() }, match.channel.sourceName.takeIf { it.isNotBlank() })
                    .joinToString(" · "),
                size = 12,
                color = Mui.Dim,
            )
        }
        if (playing) PlayingBadge(text = "PLAYING")
        else if (best) Box(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(Mui.Raised)
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            MuiText("BEST MATCH", size = 10, strong = true)
        }
    }
}

package com.nuvio.tv.livetv.ondemand

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.livetv.mui.Mui
import com.nuvio.tv.livetv.mui.MuiFocusBox
import com.nuvio.tv.livetv.mui.MuiMargin
import com.nuvio.tv.livetv.mui.MuiPill
import com.nuvio.tv.livetv.mui.MuiScale
import com.nuvio.tv.livetv.mui.MuiScrollSpec
import com.nuvio.tv.livetv.mui.MuiShimmer
import com.nuvio.tv.livetv.mui.MuiText
import com.nuvio.tv.livetv.mui.muiCard
import com.nuvio.tv.livetv.mui.muiTrapSideKeys
import com.nuvio.tv.livetv.mui.rememberShimmerPhase
import com.nuvio.tv.ui.components.GridContentCard
import com.nuvio.tv.ui.components.PosterCardStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Board 25: "See all" for an On Demand row in Mui style, reusing Nuvio's [GridContentCard]
 * and [PosterCardStyle] inside a clean Mui header and sort bar.
 */
@Composable
internal fun MuiOnDemandSeeAll(
    row: CatalogRow?,
    posterCardStyle: PosterCardStyle,
    showLabels: Boolean,
    onOpen: (metaId: String) -> Unit,
    onFocus: (MetaPreview) -> Unit,
    onLoadMore: () -> Unit,
    onBack: () -> Unit,
    sortLabel: String? = null,
    onSort: () -> Unit = {},
    isWatched: (MetaPreview) -> Boolean = { false },
    onLongPress: (MetaPreview) -> Unit = {},
    title: String? = null,
    empty: Boolean = false,
    sortingOpen: Boolean = false,
    restoreSortFocusToken: Int = 0,
    headerExtra: (@Composable () -> Unit)? = null
) {
    BackHandler(enabled = !sortingOpen) { onBack() }

    val gridState = rememberLazyGridState()
    val firstFocus = remember { FocusRequester() }
    val sortFocus = remember { FocusRequester() }
    var focusedOnce by remember { mutableStateOf(false) }
    val items = row?.items.orEmpty()

    LaunchedEffect(gridState, items.size, row?.hasMore) {
        snapshotFlow {
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible to gridState.layoutInfo.totalItemsCount
        }
            .distinctUntilChanged()
            .collect { (lastVisible, total) ->
                if (total > 0 && lastVisible >= total - 10 && row?.hasMore == true) onLoadMore()
            }
    }

    var lastSort by remember { mutableStateOf(sortLabel) }
    var resortPending by remember { mutableStateOf(false) }
    LaunchedEffect(sortLabel) {
        if (sortLabel == lastSort) return@LaunchedEffect
        lastSort = sortLabel
        resortPending = true
    }
    LaunchedEffect(resortPending, items.firstOrNull()?.id) {
        if (!resortPending || items.isEmpty()) return@LaunchedEffect
        runCatching { gridState.scrollToItem(0) }
        repeat(2) { withFrameNanos { } }
        runCatching { firstFocus.requestFocus() }
        resortPending = false
    }

    LaunchedEffect(restoreSortFocusToken) {
        if (restoreSortFocusToken > 0 && sortLabel != null) {
            repeat(2) { withFrameNanos { } }
            runCatching { sortFocus.requestFocus() }
        }
    }

    LaunchedEffect(items.isNotEmpty()) {
        if (items.isEmpty() || focusedOnce) return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        runCatching { firstFocus.requestFocus(); focusedOnce = true }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Mui.Bg)
    ) {
        MuiScale {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = MuiMargin, end = MuiMargin, top = 24.dp, bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MuiText(
                        text = row?.catalogName ?: title ?: stringResource(R.string.home_rows_type_vod),
                        size = 26,
                        strong = true,
                        color = Mui.Text,
                        maxLines = 1
                    )
                    if (headerExtra != null) {
                        Spacer(Modifier.width(18.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { headerExtra() }
                    }
                    Spacer(Modifier.weight(1f))
                    if (sortLabel != null) {
                        MuiPill(
                            text = stringResource(R.string.iptv_od_sort_button, sortLabel),
                            selected = false,
                            requester = sortFocus,
                            vector = Icons.AutoMirrored.Filled.Sort,
                            height = 44.dp,
                            onClick = onSort
                        )
                    }
                }
            }
        }

        if (items.isEmpty()) {
            MuiScale {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (empty) {
                        MuiSurfaceStateCard(
                            title = stringResource(R.string.iptv_od_folder_empty),
                            width = 440.dp,
                            focusActionOnAppear = false
                        )
                    } else {
                        MuiOnDemandLoadingSkeleton()
                    }
                }
            }
            return@Column
        }

        val phase = rememberShimmerPhase()
        MuiScrollSpec {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = posterCardStyle.width),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 28.dp,
                    end = 28.dp,
                    top = 8.dp,
                    bottom = 32.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                itemsIndexed(items, key = { index, item -> "$index:${item.id}" }) { index, item ->
                    GridContentCard(
                        item = item,
                        posterCardStyle = posterCardStyle,
                        showLabel = showLabels,
                        focusRequester = if (index == 0) firstFocus else null,
                        isWatched = isWatched(item),
                        onLongPress = { onLongPress(item) },
                        onFocused = { onFocus(item) },
                        onClick = { onOpen(item.id) }
                    )
                }
                if (row?.hasMore == true) {
                    item(key = "loading_more") {
                        MuiShimmer(
                            phase = phase,
                            modifier = Modifier
                                .width(posterCardStyle.width)
                                .height(posterCardStyle.height),
                            shape = RoundedCornerShape(posterCardStyle.cornerRadius)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Board 25: Right-side Sort overlay over See All (or Manage groups).
 */
@Composable
internal fun MuiVodSortDrawer(
    title: String,
    current: VodSort?,
    useDefaultLabel: String,
    onPick: (VodSort?) -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler { onDismiss() }
    val selectedFocus = remember { FocusRequester() }
    val options = remember(useDefaultLabel) {
        listOf<Pair<VodSort?, String>>(null to useDefaultLabel) +
            VodSort.entries.map { sort -> sort to "" }
    }
    LaunchedEffect(Unit) {
        delay(60)
        runCatching { selectedFocus.requestFocus() }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Mui.Veil)
            .muiTrapSideKeys()
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = MuiMargin)
                .width(340.dp)
                .muiCard(26.dp)
                .padding(20.dp)
        ) {
            MuiText(
                text = title,
                size = 20,
                strong = true,
                color = Mui.Text,
                maxLines = 2
            )
            Spacer(Modifier.height(14.dp))
            LazyColumn(
                modifier = Modifier.heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(options, key = { it.first?.name ?: "__default__" }) { (sort, fixedLabel) ->
                    val label = if (sort == null) fixedLabel else stringResource(vodSortLabelResource(sort))
                    val selected = sort == current
                    MuiFocusBox(
                        shape = RoundedCornerShape(12.dp),
                        scale = 1.02f,
                        requester = if (selected) selectedFocus else null,
                        fill = Mui.Focus,
                        onClick = { onPick(sort) }
                    ) { focused ->
                        val bg = when {
                            focused -> Mui.Focus
                            selected -> Mui.Raised
                            else -> Mui.Card
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(bg)
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            MuiText(
                                text = label,
                                size = 16,
                                strong = selected,
                                color = Mui.Text,
                                maxLines = 1,
                                modifier = Modifier.weight(1f)
                            )
                            if (selected) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = null,
                                    tint = Mui.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

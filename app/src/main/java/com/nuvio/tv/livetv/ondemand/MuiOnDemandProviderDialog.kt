package com.nuvio.tv.livetv.ondemand

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.livetv.mui.Mui
import com.nuvio.tv.livetv.mui.MuiFocusBox
import com.nuvio.tv.livetv.mui.MuiMargin
import com.nuvio.tv.livetv.mui.MuiPill
import com.nuvio.tv.livetv.mui.MuiScale
import com.nuvio.tv.livetv.mui.ShimmerClockHost
import com.nuvio.tv.livetv.mui.MuiTheme
import com.nuvio.tv.livetv.mui.MuiScrollSpec
import com.nuvio.tv.livetv.mui.MuiShimmer
import com.nuvio.tv.livetv.mui.MuiText
import com.nuvio.tv.livetv.mui.muiSideKeysInside
import com.nuvio.tv.livetv.mui.rememberShimmerPhase
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Boards 26 & 27: Full-screen Mui provider detail overlay for movies and series not matched
 * in Nuvio's addons. Reuses [rememberPlaylistDownloadAction] and [vodDownloads] for downloads.
 */
@Composable
internal fun MuiProviderDetailDialog(
    item: VodItem,
    viewModel: OnDemandViewModel,
    onDismiss: () -> Unit,
    onPlay: (url: String, title: String, poster: String?, season: Int?, episode: Int?, episodeName: String?, adult: Boolean) -> Unit,
    onFixMatch: (() -> Unit)? = null,
    onRemoveFromHome: (() -> Unit)? = null,
    removeLabel: String = ""
) {
    BackHandler { onDismiss() }

    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val canDownload by produceState(false, item.uid) {
        value = runCatching { vodDownloads(context).canSave(item) }.getOrDefault(false)
    }
    val download = rememberPlaylistDownloadAction()
    val info by produceState<VodInfo?>(initialValue = null, item.uid) { value = viewModel.info(item) }
    val poster by produceState<String?>(initialValue = item.icon, item.uid) { viewModel.posterFor(item)?.let { value = it } }
    var season by remember(item.uid) { mutableStateOf<Int?>(null) }
    val firstFocus = remember { FocusRequester() }

    MuiTheme {
    MuiScale {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Mui.Bg)
                .muiSideKeysInside()
                .padding(MuiMargin)
        ) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(28.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(196.dp)
                        .aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Mui.Card),
                    contentAlignment = Alignment.Center
                ) {
                    val img = poster ?: info?.cover
                    if (!img.isNullOrBlank()) {
                        AsyncImage(
                            model = img,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    val meta = listOfNotNull(
                        item.year?.toString() ?: info?.releaseDate?.take(4),
                        info?.genre ?: item.genre,
                        info?.durationText,
                        item.rating?.let { "★ $it" }
                    ).joinToString("  ·  ")

                    if (item.kind == VodKind.MOVIE) {
                        MuiText(
                            text = OnDemandDatabase.displayTitle(item.name),
                            size = 28,
                            strong = true,
                            color = Mui.Text,
                            maxLines = 2
                        )
                        if (meta.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            MuiText(meta, size = 14, color = Mui.Dim, maxLines = 1)
                        }
                        if (onFixMatch != null || onRemoveFromHome != null) {
                            Spacer(Modifier.height(14.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                onFixMatch?.let { fix ->
                                    MuiPill(
                                        text = stringResource(R.string.iptv_od_fix_match),
                                        selected = false,
                                        height = 40.dp,
                                        onClick = fix
                                    )
                                }
                                onRemoveFromHome?.let { remove ->
                                    MuiPill(
                                        text = removeLabel,
                                        selected = false,
                                        height = 40.dp,
                                        onClick = remove
                                    )
                                }
                            }
                        }
                        val plotText = info?.plot ?: if (info == null) stringResource(R.string.iptv_od_loading_details) else ""
                        if (plotText.isNotBlank()) {
                            Spacer(Modifier.height(14.dp))
                            MuiText(plotText, size = 14, color = Mui.Dim, maxLines = 6)
                        }
                        Spacer(Modifier.height(18.dp))

                        val versions by produceState<List<OnDemandRepository.Version>>(initialValue = emptyList(), item.uid) {
                            value = viewModel.versions(item)
                        }
                        var selectedUid by remember(item.uid, versions) {
                            mutableStateOf(versions.firstOrNull()?.item?.uid ?: item.uid)
                        }
                        val activeItem = versions.firstOrNull { it.item.uid == selectedUid }?.item ?: item
                        val activeSize = formatVodBytes(
                            if (activeItem.uid == item.uid) info?.tech?.estimatedBytes ?: viewModel.cachedSizeEstimate(activeItem)
                            else viewModel.cachedSizeEstimate(activeItem)
                        )

                        if (versions.size > 1) {
                            MuiText(
                                text = stringResource(R.string.iptv_od_choose_version).uppercase(),
                                size = 12,
                                strong = true,
                                color = Mui.Dim
                            )
                            Spacer(Modifier.height(10.dp))
                            MuiScrollSpec {
                                LazyColumn(
                                    modifier = Modifier.weight(1f, fill = false),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    items(versions, key = { it.item.uid }) { v ->
                                        val vSize by produceState(
                                            initialValue = if (v.item.uid == item.uid) info?.tech?.estimatedBytes else viewModel.cachedSizeEstimate(v.item),
                                            v.item.uid,
                                            info
                                        ) {
                                            if (value == null) value = viewModel.movieSizeEstimate(v.item)
                                        }
                                        val label = buildString {
                                            append(v.label)
                                            if (v.detail.isNotBlank()) append("  —  ${v.detail}")
                                        }
                                        MuiDetailActionRow(
                                            label = label,
                                            trailing = formatVodBytes(vSize),
                                            selected = v.item.uid == selectedUid,
                                            requester = if (v == versions.first()) firstFocus else null,
                                            onFocused = { selectedUid = v.item.uid },
                                            onClick = {
                                                scope.launch {
                                                    val adult = viewModel.isAdult(item)
                                                    viewModel.movieUrl(v.item)?.let {
                                                        onPlay(it, item.name, poster, null, null, null, adult)
                                                    }
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(16.dp))
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val playLabel = if (activeSize != null) {
                                "${stringResource(R.string.iptv_od_play)} · $activeSize"
                            } else {
                                stringResource(R.string.iptv_od_play)
                            }
                            MuiPill(
                                text = playLabel,
                                selected = true,
                                vector = Icons.Default.PlayArrow,
                                requester = if (versions.size <= 1) firstFocus else null,
                                height = 46.dp,
                                onClick = {
                                    scope.launch {
                                        val adult = viewModel.isAdult(item)
                                        viewModel.movieUrl(activeItem)?.let {
                                            onPlay(it, item.name, poster, null, null, null, adult)
                                        }
                                    }
                                }
                            )
                            if (canDownload) {
                                MuiPill(
                                    text = stringResource(R.string.iptv_od_download),
                                    selected = false,
                                    vector = Icons.Default.Download,
                                    height = 46.dp,
                                    onClick = { download(PlaylistDownloadPick(activeItem.uid)) }
                                )
                            }
                        }
                    } else {
                        // Series (Board 27)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                MuiText(
                                    text = OnDemandDatabase.displayTitle(item.name),
                                    size = 28,
                                    strong = true,
                                    color = Mui.Text,
                                    maxLines = 2
                                )
                                if (meta.isNotBlank()) {
                                    Spacer(Modifier.height(6.dp))
                                    MuiText(meta, size = 14, color = Mui.Dim, maxLines = 1)
                                }
                            }
                            if (onFixMatch != null || onRemoveFromHome != null) {
                                Spacer(Modifier.width(12.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    onRemoveFromHome?.let { remove ->
                                        MuiPill(
                                            text = removeLabel,
                                            selected = false,
                                            height = 40.dp,
                                            onClick = remove
                                        )
                                    }
                                    onFixMatch?.let { fix ->
                                        MuiPill(
                                            text = stringResource(R.string.iptv_od_fix_match),
                                            selected = false,
                                            height = 40.dp,
                                            onClick = fix
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(16.dp))
                        val episodes = info?.episodes.orEmpty()
                        val seasons = episodes.map { it.season }.distinct()
                        val current = season ?: seasons.firstOrNull()

                        when {
                            info == null -> {
                                ShimmerClockHost()
                                val phase = rememberShimmerPhase()
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    repeat(2) {
                                        MuiShimmer(phase, Modifier.width(104.dp).height(40.dp), RoundedCornerShape(50))
                                    }
                                }
                                Spacer(Modifier.height(14.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    repeat(3) {
                                        MuiShimmer(phase, Modifier.fillMaxWidth().height(54.dp), RoundedCornerShape(16.dp))
                                    }
                                }
                            }
                            seasons.isNotEmpty() -> {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(seasons) { s ->
                                        MuiPill(
                                            text = stringResource(R.string.iptv_od_season, s),
                                            selected = s == current,
                                            height = 40.dp,
                                            onClick = { season = s }
                                        )
                                    }
                                }
                                Spacer(Modifier.height(14.dp))
                                val seasonEpisodes = episodes.filter { it.season == current }
                                MuiScrollSpec {
                                    LazyColumn(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        itemsIndexed(seasonEpisodes, key = { idx, ep -> "${ep.season}:${ep.episode}:${ep.id}:$idx" }) { _, ep ->
                                            val playFocus = remember { FocusRequester() }
                                            val dlFocus = remember { FocusRequester() }
                                            val isFirst = ep == seasonEpisodes.firstOrNull()
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                MuiDetailActionRow(
                                                    label = "${ep.episode}.  ${ep.title}",
                                                    trailing = formatVodBytes(ep.tech?.estimatedBytes),
                                                    selected = false,
                                                    requester = if (isFirst) firstFocus else null,
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .focusRequester(playFocus)
                                                        .focusProperties { if (canDownload) right = dlFocus },
                                                    onClick = {
                                                        scope.launch {
                                                            onPlay(
                                                                ep.url,
                                                                "${item.name} · S${ep.season}E${ep.episode}",
                                                                poster,
                                                                ep.season,
                                                                ep.episode,
                                                                ep.title,
                                                                viewModel.isAdult(item)
                                                            )
                                                        }
                                                    }
                                                )
                                                if (canDownload) {
                                                    MuiFocusBox(
                                                        shape = RoundedCornerShape(16.dp),
                                                        scale = 1.03f,
                                                        requester = dlFocus,
                                                        modifier = Modifier.focusProperties { left = playFocus },
                                                        fill = Mui.Focus,
                                                        onClick = {
                                                            download(PlaylistDownloadPick(item.uid, ep.season, ep.episode, ep.id))
                                                        }
                                                    ) { focused ->
                                                        Box(
                                                            modifier = Modifier
                                                                .height(52.dp)
                                                                .width(56.dp)
                                                                .clip(RoundedCornerShape(16.dp))
                                                                .background(if (focused) Mui.Focus else Mui.Card),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Icon(
                                                                Icons.Default.Download,
                                                                contentDescription = stringResource(R.string.iptv_od_download),
                                                                tint = Mui.Text,
                                                                modifier = Modifier.size(20.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            else -> {
                                MuiText(
                                    text = stringResource(R.string.iptv_od_no_episodes),
                                    size = 15,
                                    color = Mui.Dim
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    }

    LaunchedEffect(info) {
        delay(80)
        runCatching { firstFocus.requestFocus() }
    }
}

@Composable
private fun MuiDetailActionRow(
    label: String,
    trailing: String?,
    selected: Boolean,
    requester: FocusRequester?,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
    onClick: () -> Unit
) {
    MuiFocusBox(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        scale = 1.02f,
        glow = true,
        requester = requester,
        fill = Mui.Focus,
        onFocusChange = { if (it) onFocused() },
        onClick = onClick
    ) { focused ->
        val bg = when {
            focused -> Mui.Focus
            selected -> Mui.Raised
            else -> Mui.Card
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(bg)
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.PlayArrow,
                contentDescription = null,
                tint = Mui.Text,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(12.dp))
            MuiText(
                text = label,
                size = 16,
                strong = selected,
                color = Mui.Text,
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            if (!trailing.isNullOrBlank()) {
                Spacer(Modifier.width(12.dp))
                MuiText(
                    text = trailing,
                    size = 14,
                    color = Mui.Dim
                )
            }
        }
    }
}

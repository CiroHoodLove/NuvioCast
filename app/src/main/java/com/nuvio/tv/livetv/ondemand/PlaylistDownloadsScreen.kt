
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.livetv.ondemand

import com.nuvio.tv.R
import androidx.activity.compose.BackHandler
import androidx.compose.ui.res.stringResource
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Storage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.livetv.mui.Mui
import com.nuvio.tv.livetv.mui.MuiDialogButtons
import com.nuvio.tv.livetv.mui.MuiDialogFrame
import com.nuvio.tv.livetv.mui.MuiItem
import com.nuvio.tv.livetv.mui.MuiMargin
import com.nuvio.tv.livetv.mui.MuiMenu
import com.nuvio.tv.livetv.mui.MuiPill
import com.nuvio.tv.livetv.mui.MuiScale
import com.nuvio.tv.livetv.mui.MuiTheme
import com.nuvio.tv.livetv.mui.MuiText
import com.nuvio.tv.livetv.record.MuiMediaRow
import com.nuvio.tv.livetv.record.MuiShimmerList
import com.nuvio.tv.livetv.record.MuiSurfaceBanner
import com.nuvio.tv.livetv.record.MuiSurfaceStateCard
import com.nuvio.tv.livetv.record.ProgressThrottle
import com.nuvio.tv.livetv.record.RecordingStorage
import com.nuvio.tv.livetv.record.Surface2Danger
import com.nuvio.tv.livetv.record.Surface2Dim
import com.nuvio.tv.livetv.record.SurfaceListState
import com.nuvio.tv.livetv.record.nextFocusAfterDelete
import com.nuvio.tv.livetv.record.resolveSurfaceListState
import kotlinx.coroutines.launch
import java.util.Locale

// ============================================================================
// Build A — Surface 2 (Boards 12–13): Pure testable logic + Downloads Mui
// screen reusing shipped MuiKit, MuiDialogs, MuiMenus, and shared internal
// helpers from RecordingsScreen.kt.
// ============================================================================

internal enum class DownloadMenuItemId {
    PLAY_SAVED_FILE,
    MOVE_TO,
    RETRY_DOWNLOAD,
    CANCEL_DOWNLOAD,
    REMOVE_DOWNLOAD
}

internal enum class DownloadOkAction { PLAY, RETRY, MENU }

/** OK action on a Downloads row (spec binding). */
internal fun downloadOkAction(status: VodDownloadStatus): DownloadOkAction = when (status) {
    VodDownloadStatus.COMPLETE -> DownloadOkAction.PLAY
    VodDownloadStatus.FAILED -> DownloadOkAction.RETRY
    else -> DownloadOkAction.MENU
}

/** Menu order matching shipped code (FAILED shows Retry download + Remove download). */
internal fun downloadMenuOrder(status: VodDownloadStatus): List<DownloadMenuItemId> = when (status) {
    VodDownloadStatus.COMPLETE -> listOf(
        DownloadMenuItemId.PLAY_SAVED_FILE,
        DownloadMenuItemId.MOVE_TO,
        DownloadMenuItemId.REMOVE_DOWNLOAD
    )
    VodDownloadStatus.FAILED -> listOf(
        DownloadMenuItemId.RETRY_DOWNLOAD,
        DownloadMenuItemId.REMOVE_DOWNLOAD
    )
    VodDownloadStatus.QUEUED,
    VodDownloadStatus.DOWNLOADING -> listOf(DownloadMenuItemId.CANCEL_DOWNLOAD)
}

/** Downloads confirmation dialog using shipped MuiDialogFrame/MuiDialogButtons/MuiPill so default focus lands on Keep. */
@Composable
private fun DownloadsKeepConfirmDialog(
    title: String,
    message: String?,
    keepLabel: String,
    confirmLabel: String,
    onKeep: () -> Unit,
    onConfirm: () -> Unit
) {
    val keepReq = remember { FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { keepReq.requestFocus() } }
    MuiDialogFrame(title = title, onClose = onKeep, subtitle = message) {
        MuiDialogButtons {
            MuiPill(text = keepLabel, selected = false, height = 36.dp, requester = keepReq, onClick = onKeep)
            MuiPill(
                text = confirmLabel, selected = false, height = 36.dp,
                off = Color(0xFF7A1F25), offFg = Mui.Text, focusBg = Surface2Danger,
                onClick = onConfirm
            )
        }
    }
}

private sealed class DownloadsListItem(val key: String) {
    class Header(val label: String) : DownloadsListItem("hdr:$label")
    class Movie(val entry: VodDownload) : DownloadsListItem(entry.id)
    class Show(val show: DownloadedShow) : DownloadsListItem("show:${show.key}")
    class QueueEntry(val entry: VodDownload) : DownloadsListItem(entry.id)
}

@Composable
internal fun PlaylistDownloadsScreenMui(
    onLeave: (() -> Unit)? = null,
    onBrowseOnDemand: (() -> Unit)? = null,
    onPlay: (VodDownloadPlay) -> Unit,
    isLoading: Boolean = false,
    cannotWriteError: Boolean = false
) {
    val profile = activeDownloadProfile() ?: return
    key(profile) {
        val context = LocalContext.current
        val downloads = remember(context) { vodDownloads(context) }
        val saved by remember(downloads, profile) { downloads.entries(profile) }.collectAsStateWithLifecycle()
        val folder by remember(downloads, profile) { downloads.folder(profile) }.collectAsStateWithLifecycle()
        val playlistNames by remember(downloads) { downloads.playlistNames }.collectAsStateWithLifecycle(emptyMap())
        val moving by remember(downloads) { downloads.move }.collectAsStateWithLifecycle()
        val scope = rememberCoroutineScope()

        val launch = remember { DownloadsLaunch.take() }
        var pickFolder by rememberSaveable { mutableStateOf(false) }
        var selectedId by rememberSaveable { mutableStateOf(launch?.downloadId) }
        var confirmRemovalId by rememberSaveable { mutableStateOf<String?>(null) }
        var confirmShowKey by rememberSaveable { mutableStateOf<String?>(null) }
        var openShowKey by rememberSaveable { mutableStateOf(launch?.showKey) }
        var launchedShowKey by rememberSaveable { mutableStateOf(launch?.showKey) }
        var lastOpenedShowKey by remember { mutableStateOf<String?>(null) }
        var unavailable by remember { mutableStateOf(false) }
        var moveIds by remember { mutableStateOf<List<String>?>(null) }
        var moveChoose by remember { mutableStateOf(false) }
        var confirmStopMove by remember { mutableStateOf(false) }

        val offline by produceState(emptySet<String>(), saved.map { it.id to it.folderLabel }) {
            while (true) { value = downloads.disconnected(profile); kotlinx.coroutines.delay(5_000) }
        }
        val free by produceState<Long?>(null, folder, saved.count { it.status == VodDownloadStatus.COMPLETE }) {
            value = downloads.freeBytes(profile)
        }

        val rowThrottle = remember { ProgressThrottle(1_000L) }
        var throttledEntries by remember { mutableStateOf(saved) }
        LaunchedEffect(saved) {
            val statusChanged = saved.map { it.id to it.status } != throttledEntries.map { it.id to it.status }
            if (rowThrottle.shouldEmit(System.currentTimeMillis(), force = statusChanged || saved.isEmpty())) {
                throttledEntries = saved
            }
        }
        val moveThrottle = remember { ProgressThrottle(1_000L) }
        var throttledMoving by remember { mutableStateOf(moving) }
        LaunchedEffect(moving) {
            val m = moving
            if (m == null || moveThrottle.shouldEmit(System.currentTimeMillis(), force = m.stopping || m.bytes == 0L)) {
                throttledMoving = m
            }
        }

        val posters by remember(downloads, profile) { downloads.posters(profile) }.collectAsStateWithLifecycle(emptyMap())
        val entries = remember(throttledEntries, posters) { throttledEntries.map { it.withPoster(posters[it.id]) } }
        val shown = remember(entries) { entries.map { it to it.shown() } }
        val movies = remember(shown) {
            shown.filter { !it.second.series && it.first.status == VodDownloadStatus.COMPLETE }
                .map { it.first }.sortedByDescending { it.addedMs }
        }
        val shows = remember(shown) { groupShows(shown) }
        val queue = remember(entries) { entries.filter { it.status != VodDownloadStatus.COMPLETE } }
        val listItems = remember(movies, shows, queue) {
            buildList {
                if (movies.isNotEmpty()) { add(DownloadsListItem.Header("MOVIES")); movies.forEach { add(DownloadsListItem.Movie(it)) } }
                if (shows.isNotEmpty()) { add(DownloadsListItem.Header("EPISODES")); shows.forEach { add(DownloadsListItem.Show(it)) } }
                if (queue.isNotEmpty()) { add(DownloadsListItem.Header("QUEUE")); queue.forEach { add(DownloadsListItem.QueueEntry(it)) } }
            }
        }
        val focusableKeys = remember(listItems) { listItems.filterNot { it is DownloadsListItem.Header }.map { it.key } }
        val listStateKind = resolveSurfaceListState(isLoading = isLoading, hasError = cannotWriteError, isEmpty = focusableKeys.isEmpty())
        val overlayOpen = openShowKey != null || selectedId != null || confirmRemovalId != null ||
            confirmShowKey != null || moveIds != null || confirmStopMove || pickFolder

        val changeFolderReq = remember { FocusRequester() }
        val browseDrivesReq = remember { FocusRequester() }
        val stateBtnReq = remember { FocusRequester() }
        val rowReqs = remember { mutableStateMapOf<String, FocusRequester>() }
        val listState = rememberLazyListState()
        var pendingFocusKey by remember { mutableStateOf<String?>(null) }
        var menuReturnKey by remember { mutableStateOf<String?>(null) }

        fun notify(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        fun moveOrStop(ids: List<String>) { if (moving != null) confirmStopMove = true else if (ids.isNotEmpty()) moveIds = ids }
        fun restoreAfterMenu() {
            val k = menuReturnKey; menuReturnKey = null
            if (k != null) pendingFocusKey = k
        }
        fun showOptions(entry: VodDownload) { unavailable = false; menuReturnKey = entry.id; selectedId = entry.id }
        fun play(entry: VodDownload) {
            scope.launch {
                val target = downloads.playback(profile, entry.id)
                if (target == null) { unavailable = true; menuReturnKey = entry.id; selectedId = entry.id }
                else onPlay(target)
            }
        }
        fun handleOk(entry: VodDownload) {
            when (downloadOkAction(entry.status)) {
                DownloadOkAction.PLAY -> play(entry)
                DownloadOkAction.RETRY -> scope.launch {
                    pendingFocusKey = entry.id
                    downloads.retry(profile, entry.id)?.let { notify(it) }
                }
                DownloadOkAction.MENU -> showOptions(entry)
            }
        }

        LaunchedEffect(focusableKeys) { rowReqs.keys.retainAll(focusableKeys.toSet()) }
        LaunchedEffect(pendingFocusKey, focusableKeys, listStateKind) {
            val target = pendingFocusKey ?: return@LaunchedEffect
            if (overlayOpen) return@LaunchedEffect
            val idx = listItems.indexOfFirst { it.key == target }
            if (idx >= 0) {
                runCatching { listState.scrollToItem(idx) }
                kotlinx.coroutines.delay(40)
                runCatching { rowReqs[target]?.requestFocus() }
            } else {
                runCatching {
                    when {
                        focusableKeys.isNotEmpty() -> rowReqs[focusableKeys.first()]?.requestFocus()
                        listStateKind == SurfaceListState.EMPTY || listStateKind == SurfaceListState.ERROR -> stateBtnReq.requestFocus()
                        else -> changeFolderReq.requestFocus()
                    }
                }
            }
            pendingFocusKey = null
        }
        var initialFocusDone by remember { mutableStateOf(false) }
        LaunchedEffect(listStateKind, focusableKeys.isNotEmpty(), openShowKey) {
            if (initialFocusDone || overlayOpen) return@LaunchedEffect
            kotlinx.coroutines.delay(60)
            runCatching {
                when (listStateKind) {
                    SurfaceListState.CONTENT -> rowReqs[focusableKeys.first()]?.requestFocus()
                    SurfaceListState.EMPTY, SurfaceListState.ERROR -> stateBtnReq.requestFocus()
                    SurfaceListState.LOADING -> changeFolderReq.requestFocus()
                }
            }
            if (listStateKind != SurfaceListState.LOADING) initialFocusDone = true
        }
        LaunchedEffect(openShowKey) {
            if (openShowKey == null && lastOpenedShowKey != null) {
                pendingFocusKey = "show:$lastOpenedShowKey"
                lastOpenedShowKey = null
            }
        }
        LaunchedEffect(shows, openShowKey) {
            if (openShowKey != null && shows.none { it.key == openShowKey }) {
                if (shows.isEmpty()) kotlinx.coroutines.delay(1_500)
                openShowKey = null
            }
        }

        MuiTheme {
    MuiScale {
            Box(Modifier.fillMaxSize().background(Mui.Bg)) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .focusProperties { enter = { if (overlayOpen) FocusRequester.Cancel else FocusRequester.Default } }
                        .focusGroup()
                        .padding(MuiMargin),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(40.dp).focusProperties {
                            up = FocusRequester.Cancel
                            down = when (listStateKind) {
                                SurfaceListState.CONTENT -> FocusRequester.Default
                                SurfaceListState.EMPTY, SurfaceListState.ERROR -> stateBtnReq
                                SurfaceListState.LOADING -> FocusRequester.Cancel
                            }
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            MuiText(stringResource(R.string.iptv_od_downloads), size = 24, strong = true, maxLines = 1)
                            val sub = folder?.let { f ->
                                free?.let { stringResource(R.string.iptv_od_saving_to_free, f.label, RecordingStorage.sizeLabel(it)) }
                                    ?: stringResource(R.string.iptv_od_saving_to, f.label)
                            } ?: stringResource(R.string.iptv_od_choose_dl_folder)
                            MuiText(sub, size = 14, color = Surface2Dim, maxLines = 1)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            MuiPill("Change folder", selected = folder == null, height = 36.dp, vector = Icons.Filled.Folder, requester = changeFolderReq,
                                modifier = Modifier.focusProperties { left = FocusRequester.Cancel }, onClick = { pickFolder = true })
                            MuiPill("Browse drives", selected = false, height = 36.dp, vector = Icons.Filled.Storage, requester = browseDrivesReq,
                                modifier = Modifier.focusProperties { right = FocusRequester.Cancel }, onClick = { pickFolder = true })
                        }
                    }

                    throttledMoving?.let { m ->
                        val text = stringResource(if (m.stopping) R.string.iptv_od_moving_stopping else R.string.iptv_od_moving_title) +
                            " · " + m.title + " (${(m.done + 1).coerceAtMost(m.count)}/${m.count})"
                        MuiSurfaceBanner(text = text, fraction = if (m.total > 0) (m.bytes.toFloat() / m.total).coerceIn(0f, 1f) else 0f)
                    }

                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        when (listStateKind) {
                            SurfaceListState.LOADING -> MuiShimmerList(count = 4)
                            SurfaceListState.ERROR -> MuiSurfaceStateCard(
                                title = "Cannot write to the download folder", buttonLabel = "Change folder",
                                buttonRequester = stateBtnReq, onAction = { pickFolder = true }
                            )
                            SurfaceListState.EMPTY -> MuiSurfaceStateCard(
                                title = "No downloads yet", buttonLabel = "Browse On Demand",
                                buttonRequester = stateBtnReq,
                                onAction = { if (onBrowseOnDemand != null) onBrowseOnDemand() else pickFolder = true }
                            )
                            SurfaceListState.CONTENT -> LazyColumn(
                                state = listState, modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 5.dp, end = 5.dp, top = 5.dp, bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                itemsIndexed(listItems, key = { _, item -> item.key }) { _, item ->
                                    when (item) {
                                        is DownloadsListItem.Header -> MuiText(
                                            text = item.label, size = 12, color = Surface2Dim, strong = true, maxLines = 1,
                                            modifier = Modifier.padding(top = 6.dp, start = 4.dp, bottom = 2.dp)
                                        )
                                        is DownloadsListItem.Movie -> {
                                            val m = item.entry
                                            val isOffline = m.id in offline
                                            MuiMediaRow(
                                                poster = m.poster,
                                                title = m.shown().show,
                                                subtitle = if (isOffline) stringResource(R.string.iptv_od_not_connected, m.folderLabel)
                                                    else listOfNotNull("Saved", m.year?.toString()).joinToString(" · "),
                                                icon = if (isOffline) Icons.Filled.ErrorOutline else Icons.Filled.Check,
                                                iconTint = if (isOffline) Surface2Danger else Mui.Text,
                                                subtitleColor = if (isOffline) Surface2Danger else Surface2Dim,
                                                trailingText = if (isOffline) null else RecordingStorage.sizeLabel(m.bytes),
                                                requester = rowReqs.getOrPut(item.key) { FocusRequester() },
                                                modifier = Modifier.focusProperties {
                                                    if (item.key == focusableKeys.firstOrNull()) up = changeFolderReq
                                                    if (item.key == focusableKeys.lastOrNull()) down = FocusRequester.Cancel
                                                },
                                                onClick = { handleOk(m) }, onMenu = { showOptions(m) }
                                            )
                                        }
                                        is DownloadsListItem.Show -> {
                                            val s = item.show
                                            MuiMediaRow(
                                                poster = s.poster,
                                                title = s.name, subtitle = s.countLabel(), icon = Icons.Filled.Folder,
                                                trailingText = s.savedBytes().takeIf { it > 0 }?.let { RecordingStorage.sizeLabel(it) },
                                                requester = rowReqs.getOrPut(item.key) { FocusRequester() },
                                                modifier = Modifier.focusProperties {
                                                    if (item.key == focusableKeys.firstOrNull()) up = changeFolderReq
                                                    if (item.key == focusableKeys.lastOrNull()) down = FocusRequester.Cancel
                                                },
                                                onClick = { lastOpenedShowKey = s.key; openShowKey = s.key },
                                                onMenu = { lastOpenedShowKey = s.key; openShowKey = s.key }
                                            )
                                        }
                                        is DownloadsListItem.QueueEntry -> {
                                            val q = item.entry
                                            val sh = q.shown()
                                            val failed = q.status == VodDownloadStatus.FAILED
                                            val downloading = q.status == VodDownloadStatus.DOWNLOADING
                                            MuiMediaRow(
                                                poster = q.poster,
                                                title = if (sh.series) listOfNotNull(sh.show, sh.number(), sh.episodeName.ifBlank { null }).joinToString(" · ") else sh.show,
                                                subtitle = when {
                                                    failed -> "Download failed"
                                                    downloading -> if (q.total > 0) stringResource(R.string.iptv_od_downloading_pct, q.percent())
                                                        else stringResource(R.string.iptv_od_downloading_size, RecordingStorage.sizeLabel(q.bytes))
                                                    else -> "Queued"
                                                },
                                                icon = when { failed -> Icons.Filled.ErrorOutline; downloading -> Icons.Filled.Download; else -> Icons.Filled.Schedule },
                                                iconTint = if (failed) Surface2Danger else Mui.Text,
                                                subtitleColor = if (failed) Surface2Danger else Surface2Dim,
                                                progressFraction = if (downloading) q.fraction() else null,
                                                trailingText = when { failed -> "OK to retry"; downloading && q.total > 0 -> "${q.percent()}%"; else -> null },
                                                requester = rowReqs.getOrPut(item.key) { FocusRequester() },
                                                modifier = Modifier.focusProperties {
                                                    if (item.key == focusableKeys.firstOrNull()) up = changeFolderReq
                                                    if (item.key == focusableKeys.lastOrNull()) down = FocusRequester.Cancel
                                                },
                                                onClick = { handleOk(q) }, onMenu = { showOptions(q) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    MuiText("OK: open. Hold OK: options.", size = 13, color = Surface2Dim, maxLines = 1)
                }

                shows.firstOrNull { it.key == openShowKey }?.let { show ->
                    DownloadShowPageMui(
                        show = show, playlistName = playlistNames[show.playlist], offline = offline,
                        onOk = { handleOk(it) }, onMenu = { showOptions(it) },
                        onMoveAll = { moveOrStop(show.episodes.filter { it.status == VodDownloadStatus.COMPLETE }.map { it.id }) },
                        onRemoveAll = { confirmShowKey = show.key },
                        onClose = {
                            val leave = onLeave
                            if (leave != null && openShowKey != null && openShowKey == launchedShowKey) {
                                launchedShowKey = null; leave()
                            } else openShowKey = null
                        }
                    )
                }

                saved.firstOrNull { it.id == selectedId }?.let { entry ->
                    MuiMenu(
                        title = entry.title,
                        subtitle = if (unavailable) stringResource(R.string.iptv_od_reconnect_check, entry.folderLabel)
                            else entry.downloadStatusLabel(),
                        items = downloadMenuOrder(entry.status).map { id ->
                            when (id) {
                                DownloadMenuItemId.PLAY_SAVED_FILE -> MuiItem(stringResource(R.string.iptv_od_play_saved), icon = Icons.Filled.PlayArrow) {
                                    scope.launch {
                                        val target = downloads.playback(profile, entry.id)
                                        if (target == null) unavailable = true
                                        else { selectedId = null; unavailable = false; onPlay(target) }
                                    }
                                }
                                DownloadMenuItemId.MOVE_TO -> MuiItem(stringResource(R.string.iptv_od_move_to), icon = Icons.Filled.Folder) {
                                    selectedId = null; unavailable = false; moveOrStop(listOf(entry.id))
                                }
                                DownloadMenuItemId.RETRY_DOWNLOAD -> MuiItem(stringResource(R.string.iptv_od_retry_download), icon = Icons.Filled.Refresh) {
                                    scope.launch {
                                        val problem = downloads.retry(profile, entry.id)
                                        if (problem == null) { pendingFocusKey = entry.id; selectedId = null }
                                        else notify(problem)
                                    }
                                }
                                DownloadMenuItemId.CANCEL_DOWNLOAD -> MuiItem(stringResource(R.string.iptv_od_cancel_download), danger = true, icon = Icons.Filled.Close) {
                                    selectedId = null; confirmRemovalId = entry.id
                                }
                                DownloadMenuItemId.REMOVE_DOWNLOAD -> MuiItem(stringResource(R.string.iptv_od_remove_download), danger = true, icon = Icons.Filled.Delete) {
                                    selectedId = null; confirmRemovalId = entry.id
                                }
                            }
                        },
                        onClose = { selectedId = null; unavailable = false; restoreAfterMenu() }
                    )
                }

                confirmRemovalId?.let { id ->
                    val entry = saved.firstOrNull { it.id == id }
                    if (entry == null) confirmRemovalId = null
                    else {
                        val active = entry.status == VodDownloadStatus.QUEUED || entry.status == VodDownloadStatus.DOWNLOADING
                        val reconnect = stringResource(R.string.iptv_od_reconnect, entry.folderLabel)
                        DownloadsKeepConfirmDialog(
                            title = stringResource(if (active) R.string.iptv_od_cancel_q else R.string.iptv_od_remove_q),
                            message = entry.title,
                            keepLabel = stringResource(R.string.iptv_od_keep),
                            confirmLabel = stringResource(if (active) R.string.iptv_od_cancel_download else R.string.iptv_od_remove_download),
                            onKeep = { confirmRemovalId = null; restoreAfterMenu() },
                            onConfirm = {
                                scope.launch {
                                    if (downloads.remove(profile, entry.id)) {
                                        pendingFocusKey = nextFocusAfterDelete(focusableKeys, entry.id)
                                        confirmRemovalId = null
                                    } else notify(reconnect)
                                }
                            }
                        )
                    }
                }

                shows.firstOrNull { it.key == confirmShowKey }?.let { s ->
                    val removeFailed = stringResource(R.string.iptv_od_remove_failed)
                    DownloadsKeepConfirmDialog(
                        title = stringResource(R.string.iptv_od_remove_all_of, s.name),
                        message = stringResource(R.string.iptv_od_episodes_with_files, s.episodes.size),
                        keepLabel = stringResource(R.string.iptv_od_keep),
                        confirmLabel = stringResource(R.string.iptv_od_remove_all),
                        onKeep = { confirmShowKey = null; restoreAfterMenu() },
                        onConfirm = {
                            val ids = s.episodes.map { it.id }
                            pendingFocusKey = nextFocusAfterDelete(focusableKeys, "show:${s.key}")
                            confirmShowKey = null
                            if (openShowKey == s.key) openShowKey = null
                            scope.launch {
                                var ok = true
                                ids.forEach { if (!downloads.remove(profile, it)) ok = false }
                                if (!ok) notify(removeFailed)
                            }
                        }
                    )
                }

                // Move to: storage targets + Choose folder, no Cancel row, Back dismisses.
                moveIds?.let { ids ->
                    val picked = saved.filter { it.id in ids && it.status == VodDownloadStatus.COMPLETE }
                    val places by produceState<List<VodDownloadFolder>?>(null, ids) { value = downloads.moveTargets(profile, ids) }
                    val start: (VodDownloadFolder) -> Unit = { target ->
                        moveIds = null; moveChoose = false
                        scope.launch { downloads.startMove(profile, ids, target)?.let { notify(it) } }
                        restoreAfterMenu()
                    }
                    if (picked.isEmpty()) moveIds = null
                    else if (moveChoose) PlaylistDownloadFolderPicker(profile, onChosen = {}, onDismiss = { moveChoose = false }, onPicked = start)
                    else {
                        val from = picked.map { it.folderLabel }.distinct().joinToString(", ")
                        MuiMenu(
                            title = stringResource(R.string.iptv_od_move_title),
                            subtitle = if (places?.isEmpty() == true) stringResource(R.string.iptv_od_move_none_here)
                                else stringResource(R.string.iptv_od_move_subtitle, picked.size, RecordingStorage.sizeLabel(picked.sumOf { it.bytes }), from),
                            items = places.orEmpty().map { place ->
                                MuiItem(label = place.label, hint = if (place.id == folder?.id) stringResource(R.string.iptv_od_move_where_new) else null, icon = Icons.Filled.Storage) {
                                    start(place)
                                }
                            } + MuiItem(label = stringResource(R.string.iptv_od_move_choose_folder), hint = stringResource(R.string.iptv_od_move_choose_hint), icon = Icons.Filled.Folder) {
                                moveChoose = true
                            },
                            onClose = { moveIds = null; restoreAfterMenu() }
                        )
                    }
                }

                if (confirmStopMove) {
                    if (moving == null) confirmStopMove = false
                    else DownloadsKeepConfirmDialog(
                        title = stringResource(R.string.iptv_od_moving_q),
                        message = moving?.title,
                        keepLabel = stringResource(R.string.iptv_od_moving_keep),
                        confirmLabel = stringResource(R.string.iptv_od_moving_stop),
                        onKeep = { confirmStopMove = false; restoreAfterMenu() },
                        onConfirm = { confirmStopMove = false; downloads.stopMove(); restoreAfterMenu() }
                    )
                }

                if (pickFolder) PlaylistDownloadFolderPicker(profile, onChosen = { pickFolder = false }, onDismiss = { pickFolder = false })
            }
        }
    }
    }
}

@Composable
private fun DownloadShowPageMui(
    show: DownloadedShow,
    playlistName: String?,
    offline: Set<String>,
    onOk: (VodDownload) -> Unit,
    onMenu: (VodDownload) -> Unit,
    onMoveAll: () -> Unit,
    onRemoveAll: () -> Unit,
    onClose: () -> Unit
) {
    BackHandler(onBack = onClose)
    val firstReq = remember { FocusRequester() }
    val hasComplete = show.episodes.any { it.status == VodDownloadStatus.COMPLETE }
    LaunchedEffect(show.key) { kotlinx.coroutines.delay(60); runCatching { firstReq.requestFocus() } }
    Column(
        modifier = Modifier.fillMaxSize().background(Mui.Bg).focusProperties { exit = { FocusRequester.Cancel } }.focusGroup().padding(MuiMargin),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                MuiText(show.name, size = 24, strong = true, maxLines = 1)
                MuiText(
                    listOfNotNull(show.countLabel(), show.savedBytes().takeIf { it > 0 }?.let { RecordingStorage.sizeLabel(it) }, playlistName?.takeIf { it.isNotBlank() }).joinToString(" · "),
                    size = 14, color = Surface2Dim, maxLines = 1
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasComplete) MuiPill(stringResource(R.string.iptv_od_move_all), selected = false, height = 36.dp, onClick = onMoveAll)
                MuiPill(
                    stringResource(R.string.iptv_od_remove_all), selected = false, height = 36.dp,
                    off = Color(0xFF7A1F25), offFg = Mui.Text, focusBg = Surface2Danger, onClick = onRemoveAll
                )
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(start = 5.dp, end = 5.dp, top = 5.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(show.episodes, key = { _, e -> e.id }) { idx, e ->
                val sh = e.shown()
                val failed = e.status == VodDownloadStatus.FAILED
                val downloading = e.status == VodDownloadStatus.DOWNLOADING
                val isOffline = e.id in offline
                MuiMediaRow(
                    poster = e.poster ?: show.poster,
                    title = listOfNotNull(sh.number(), sh.episodeName.ifBlank { show.name }).joinToString(" · "),
                    subtitle = if (isOffline) stringResource(R.string.iptv_od_not_connected, e.folderLabel) else e.downloadStatusLabel(),
                    icon = when { failed || isOffline -> Icons.Filled.ErrorOutline; downloading -> Icons.Filled.Download; e.status == VodDownloadStatus.QUEUED -> Icons.Filled.Schedule; else -> Icons.Filled.PlayArrow },
                    iconTint = if (failed || isOffline) Surface2Danger else Mui.Text,
                    subtitleColor = if (failed || isOffline) Surface2Danger else Surface2Dim,
                    progressFraction = if (downloading) e.fraction() else null,
                    trailingText = when { failed -> "OK to retry"; downloading && e.total > 0 -> "${e.percent()}%"; e.status == VodDownloadStatus.COMPLETE && !isOffline -> RecordingStorage.sizeLabel(e.bytes); else -> null },
                    requester = if (idx == 0) firstReq else null,
                    modifier = if (idx == show.episodes.lastIndex) Modifier.focusProperties { down = FocusRequester.Cancel } else Modifier,
                    onClick = { onOk(e) }, onMenu = { onMenu(e) }
                )
            }
        }
        MuiText("OK: open. Hold OK: options. Back: return.", size = 13, color = Surface2Dim, maxLines = 1)
    }
}

// ---------------------------------------------------------------- what each download shows

/** A download as the page shows it: the title, and for episodes the show, numbers and name. */
internal data class VodDownloadShown(
    val show: String,
    val series: Boolean,
    val season: Int?,
    val episode: Int?,
    val episodeName: String
) {
    fun number(): String? = when {
        season != null && episode != null -> "S$season E$episode"
        episode != null -> "E$episode"
        else -> null
    }
}

/** Older downloads only kept "Show · S1 E2 · Name" as their title. */
private val OLD_EPISODE_TITLE = Regex("""^(.*) · S(\d+) E(\d+) · (.*)$""")

internal fun VodDownload.shown(): VodDownloadShown {
    if (show.isNotBlank()) return VodDownloadShown(show, series, season, episode, episodeName)
    OLD_EPISODE_TITLE.matchEntire(title)?.let { m ->
        return VodDownloadShown(m.groupValues[1], true, m.groupValues[2].toIntOrNull(), m.groupValues[3].toIntOrNull(), m.groupValues[4])
    }
    return VodDownloadShown(title, false, null, null, "")
}

/** One show's downloaded episodes, in order. */
internal data class DownloadedShow(
    val key: String,
    val name: String,
    val playlist: String,
    val poster: String?,
    val episodes: List<VodDownload>
) {
    fun savedBytes() = episodes.filter { it.status == VodDownloadStatus.COMPLETE }.sumOf { it.bytes }
    @Composable
    fun countLabel(): String {
        val n = episodes.size
        val busy = episodes.count { it.status == VodDownloadStatus.DOWNLOADING || it.status == VodDownloadStatus.QUEUED }
        val failed = episodes.count { it.status == VodDownloadStatus.FAILED }
        return listOfNotNull(
            stringResource(R.string.iptv_od_episode_count, n),
            if (busy > 0) stringResource(R.string.iptv_od_downloading_n, busy) else null,
            if (failed > 0) stringResource(R.string.iptv_od_failed_n, failed) else null
        ).joinToString(" · ")
    }
}

internal fun groupShows(shown: List<Pair<VodDownload, VodDownloadShown>>): List<DownloadedShow> =
    shown.filter { it.second.series }
        .groupBy { (d, s) -> s.show.trim().lowercase(Locale.ROOT) + "|" + d.playlist }
        .map { (key, list) ->
            val eps = list.sortedWith(compareBy({ it.second.season ?: 0 }, { it.second.episode ?: 0 })).map { it.first }
            DownloadedShow(key, list.first().second.show, list.first().first.playlist,
                list.firstNotNullOfOrNull { it.first.poster }, eps)
        }
        .sortedByDescending { s -> s.episodes.maxOf { it.addedMs } }

@Composable
private fun VodDownload.downloadStatusLabel(): String = when (status) {
    VodDownloadStatus.QUEUED -> stringResource(R.string.iptv_od_queued)
    VodDownloadStatus.DOWNLOADING -> if (total > 0) {
        stringResource(R.string.iptv_od_downloading_pct, percent())
    } else stringResource(R.string.iptv_od_downloading_size, RecordingStorage.sizeLabel(bytes))
    VodDownloadStatus.COMPLETE -> stringResource(R.string.iptv_od_saved_size, RecordingStorage.sizeLabel(bytes))
    VodDownloadStatus.FAILED -> error ?: stringResource(R.string.iptv_od_download_failed)
}

private fun VodDownload.percent(): Int = if (total > 0) (bytes.toDouble() / total * 100).toInt().coerceIn(0, 100) else 0
private fun VodDownload.fraction(): Float = if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f


@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.livetv.record

import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.Flow
import com.nuvio.tv.livetv.mui.muiSimpleDate
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.nuvio.tv.R
import com.nuvio.tv.livetv.model.guideDescriptionText
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.nuvio.tv.livetv.ui.okTapOrHold
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.nuvio.tv.livetv.mui.Mui
import com.nuvio.tv.livetv.mui.MuiConfirmDialog
import com.nuvio.tv.livetv.mui.MuiDialogButtons
import com.nuvio.tv.livetv.mui.MuiDialogFrame
import com.nuvio.tv.livetv.mui.MuiFocusBox
import com.nuvio.tv.livetv.mui.MuiItem
import com.nuvio.tv.livetv.mui.MuiMargin
import com.nuvio.tv.livetv.mui.MuiMenu
import com.nuvio.tv.livetv.mui.MuiPill
import com.nuvio.tv.livetv.mui.MuiProgress
import com.nuvio.tv.livetv.mui.MuiScale
import com.nuvio.tv.livetv.mui.MuiTheme
import com.nuvio.tv.livetv.mui.MuiShimmer
import com.nuvio.tv.livetv.mui.MuiText
import com.nuvio.tv.livetv.mui.ShimmerClockHost
import com.nuvio.tv.livetv.mui.rememberShimmerPhase
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import coil3.compose.AsyncImage
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.livetv.ui.liveCorner
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * A recording's artwork: the show's backdrop, and its title logo to put over it; plus the
 * matched title's id (for Home's details look-ups) and the show's own description.
 */
data class RecordingArt(val backdrop: String?, val logo: String?, val titleId: String? = null, val about: String? = null)

@HiltViewModel
class RecordingsViewModel @Inject constructor(
    val recorder: LiveTvRecorder,
    val scheduler: LiveTvRecordingScheduler,
    private val posterResolver: com.nuvio.tv.livetv.data.LiveTvPosterResolver,
    private val tmdbService: com.nuvio.tv.core.tmdb.TmdbService,
    private val tmdbMetadataService: com.nuvio.tv.core.tmdb.TmdbMetadataService,
    private val liveRepository: com.nuvio.tv.livetv.data.LiveTvRepository,
    private val livePrefs: com.nuvio.tv.livetv.data.LiveTvPreferences,
    private val matchFixes: com.nuvio.tv.livetv.data.TitleMatchFixes,
    private val tmdbApi: com.nuvio.tv.data.remote.api.TmdbApi
) : ViewModel() {
    val recordings = recorder.recordings
    internal val optimization = recorder.optimization
    /** How far a move between drives has got (null when nothing is moving). */
    val move = recorder.move

    // Other TVs' recordings on the network folder show up as soon as the page opens.
    init { recorder.refreshLibrary() }

    /**
     * The drives and folders recordings can be on, looked up in the background: a sleeping hard
     * drive can take several seconds to answer, and the page shouldn't wait for it to open.
     * Looked up again when recordings come or go (a drive plugged in, a move finished) or
     * Save Recordings To changes.
     */
    class Storage(
        val choices: List<RecordingStorage.Choice> = emptyList(),
        val places: List<RecordingStorage.Place> = emptyList(),
        /** Where new recordings go now (Save Recordings To). */
        val currentId: String = "",
        /** Room left there (Long.MAX_VALUE: not known yet, or a network folder that hasn't said). */
        val freeBytes: Long = Long.MAX_VALUE
    ) {
        /** The place id a recording is on ("" for this device), or null if its drive isn't plugged in. */
        fun idOf(rec: LiveTvRecording): String? = choiceOf(rec.dir)?.id
        fun choiceOf(dir: String): RecordingStorage.Choice? =
            choices.filter { dir.startsWith(it.dir.absolutePath + java.io.File.separator) }
                .maxByOrNull { it.dir.absolutePath.length }
    }
    private val _storage = MutableStateFlow(Storage())
    val storage: StateFlow<Storage> = _storage.asStateFlow()

    init {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.flow.combine(
                recorder.recordings.map { list -> list.map { it.dir } }.distinctUntilChanged(),
                recorder.move.map { it == null }.distinctUntilChanged(),
                livePrefs.settings.map { it.recordingStorage }.distinctUntilChanged()
            ) { _, _, wanted -> wanted }.collectLatest { wanted ->
                runCatching {
                    val context = recorder.appContext
                    val all = RecordingStorage.choices(context)
                    val current = all.firstOrNull { it.id == wanted } ?: all.firstOrNull { it.isDevice }
                    val free = when {
                        current == null -> Long.MAX_VALUE
                        current.id == NetworkFolderStore.STORAGE_ID -> NetworkFolderStore.cachedSpace(context)?.first ?: Long.MAX_VALUE
                        else -> current.freeBytes
                    }
                    val id = current?.id.orEmpty()
                    _storage.value = Storage(all, RecordingStorage.places(context, id, all), id, free)
                }
            }
        }
    }

    /** New Recording's channel list: favorites, then channels watched recently. */
    val pickerChannels: kotlinx.coroutines.flow.StateFlow<List<com.nuvio.tv.livetv.model.LiveChannel>> =
        kotlinx.coroutines.flow.combine(liveRepository.channels, livePrefs.userState) { all, user ->
            val byKey = all.associateBy { it.key }
            (user.favorites + user.recent).distinct().mapNotNull { byKey[it] }.take(80)
        }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Playlist id -> its name, to say which playlist a recording is from (and which it uses). */
    val playlistNames: kotlinx.coroutines.flow.StateFlow<Map<String, String>> = livePrefs.playlists
        .map { list -> list.associate { it.id to it.name } }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, emptyMap())

    /** The guide's look (background, panel darkness, highlight style), so this screen matches it. */
    val look: kotlinx.coroutines.flow.StateFlow<com.nuvio.tv.livetv.model.LiveTvSettings> = livePrefs.settings
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, com.nuvio.tv.livetv.model.LiveTvSettings())

    val use24h: kotlinx.coroutines.flow.StateFlow<Boolean> = livePrefs.settings
        .map { it.use24HourClock }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, false)

    fun scheduleManual(channel: com.nuvio.tv.livetv.model.LiveChannel, title: String, startMs: Long, stopMs: Long, days: Set<Int> = emptySet()) {
        LiveTvNotice.show(scheduler.addManual(channel, title, startMs, stopMs, days))
    }
    val schedules = scheduler.schedules
    val series = scheduler.series
    val repeats = scheduler.repeats

    init {
        // Anything that should have started already (catch-up saves included) starts now.
        scheduler.fireOverdue()
    }

    /** "Saving from catch-up at 7:10 PM", "Not ready yet: trying again at 7:40 PM (2 of 3)". */
    fun catchupNote(s: RecordingSchedule): String {
        val at = scheduler.startsAt(s)
        val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(at))
        return when {
            s.attempts > 0 -> "Not ready at the provider yet: trying again at $time (${s.attempts + 1} of ${LiveTvRecordingScheduler.MAX_TRIES + 1})"
            at <= System.currentTimeMillis() -> "Saving from catch-up now"
            else -> "Saved from catch-up at $time, after it ends"
        }
    }

    private val _posters = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Recording id -> poster, looked up by title the same way the guide does. */
    val posters: StateFlow<Map<String, String>> = _posters.asStateFlow()
    private val tried = HashSet<String>()

    /** A show set to record or recorded: its name, channel, and whether it's surely a show (an episode number, a series rule). */
    data class TitleAsk(val title: String, val channelName: String?, val series: Boolean = false, val description: String? = null)

    private fun hintFor(series: Boolean) =
        if (series) com.nuvio.tv.livetv.data.LiveTvPosterResolver.TypeHint(com.nuvio.tv.livetv.data.LiveTvPosterResolver.Kind.SERIES, strong = true) else null

    // ---- "Fix match": your pick wins; otherwise the channel's country can pick between same-named shows.
    private val countryPicks = java.util.concurrent.ConcurrentHashMap<String, Any>()
    private object NoPick

    /** The title picked with Fix match, or the one the channel's country points to; null = the automatic lookup. */
    private suspend fun pickedHit(title: String, channelName: String?, series: Boolean): com.nuvio.tv.livetv.data.LiveTvPosterResolver.Hit? {
        matchFixes.get(com.nuvio.tv.livetv.data.TitleMatchFixes.recordingKey(title))?.let { return it }
        val country = com.nuvio.tv.livetv.data.TitleMatchFixes.countryOf(channelName) ?: return null
        val key = posterKey(title) + "|" + country
        countryPicks[key]?.let { return it as? com.nuvio.tv.livetv.data.LiveTvPosterResolver.Hit }
        val clean = com.nuvio.tv.livetv.ui.LiveTvSearchBridge.cleanTitle(title).ifBlank { title.trim() }
        val c = runCatching { matchFixes.byCountry(clean, country) }.getOrNull()
        val hit = c?.let { runCatching { matchFixes.toHit(it) }.getOrNull() }
        countryPicks[key] = hit ?: NoPick
        return hit
    }

    private suspend fun posterOf(ask: TitleAsk): String? {
        if (com.nuvio.tv.livetv.data.LiveTvPosterResolver.isSportsRecording(ask.channelName, ask.title)) return null
        pickedHit(ask.title, ask.channelName, ask.series)?.meta?.let { m -> (m.rawPosterUrl ?: m.poster)?.let { return it } }
        return posterResolver.posterFor(
            ask.title, hintFor(ask.series),
            com.nuvio.tv.livetv.data.LiveTvPosterResolver.Clues(description = ask.description), urgent = false
        )
    }

    private fun askOf(r: LiveTvRecording) = TitleAsk(r.title, r.channelName, !r.episode.isNullOrBlank(), r.description)

    private var lastRecordings: List<LiveTvRecording> = emptyList()

    fun loadPosters(list: List<LiveTvRecording>) {
        val previous = lastRecordings.associateBy { it.id }
        invalidateRecordingArt(list.filter { r -> previous[r.id]?.let { it.title != r.title } == true })
        lastRecordings = list
        val todo = list.filter { tried.add(it.id) }
        if (todo.isEmpty()) return
        viewModelScope.launch {
            for (r in todo) {
                // Sports recordings: the channel's logo (game titles found random films).
                val poster = runCatching { posterOf(askOf(r)) }.getOrNull()
                if (poster != null && currentTitle(r)) _posters.value = _posters.value + (r.id to poster)
            }
        }
    }

    private val _titlePosters = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Show title (see [posterKey]) -> poster, for the Scheduled and Series tabs. */
    val titlePosters: StateFlow<Map<String, String>> = _titlePosters.asStateFlow()
    private val triedTitles = HashSet<String>()
    private var lastTitles: List<TitleAsk> = emptyList()

    /** Posters for shows set to record (sports keep the channel logo). */
    fun loadTitlePosters(list: List<TitleAsk>) {
        lastTitles = list
        val todo = list.filter { it.title.isNotBlank() && triedTitles.add(posterKey(it.title)) }
        if (todo.isEmpty()) return
        viewModelScope.launch {
            for (ask in todo) {
                val poster = runCatching { posterOf(ask) }.getOrNull()
                if (poster != null) _titlePosters.value = _titlePosters.value + (posterKey(ask.title) to poster)
            }
        }
    }

    // ---- Artwork: the show's backdrop with its logo over it, like Nuvio's landscape cards.
    private val _art = MutableStateFlow<Map<String, RecordingArt>>(emptyMap())
    /** Recording id -> backdrop and logo (from TMDB, else your addons). */
    val art: StateFlow<Map<String, RecordingArt>> = _art.asStateFlow()
    private val triedArt = HashSet<String>()
    private val artPrefs = recorder.appContext.getSharedPreferences("livetv_recording_art", android.content.Context.MODE_PRIVATE)

    fun loadArt(list: List<LiveTvRecording>) {
        val todo = list.filter { triedArt.add(it.id) }
        if (todo.isEmpty()) return
        val fixed = matchFixes.fixes.value
        viewModelScope.launch {
        // Found before: straight away, no lookup (not when a Fix match pick is set: the pick decides).
        // Read off the main thread: the first read waits for the preference file.
        val saved = HashMap<String, RecordingArt>()
        withContext(Dispatchers.IO) { todo.forEach { r ->
            if (fixed.containsKey(com.nuvio.tv.livetv.data.TitleMatchFixes.recordingKey(r.title))) return@forEach
            runCatching { artPrefs.getString(r.id, null) }.getOrNull()?.let { v ->
                val parts = v.split('\n')
                saved[r.id] = RecordingArt(
                    parts.getOrNull(0)?.ifBlank { null }, parts.getOrNull(1)?.ifBlank { null },
                    parts.getOrNull(2)?.ifBlank { null }, parts.getOrNull(3)?.ifBlank { null }?.replace('\u2028', '\n')
                )
            }
        } }
        if (saved.isNotEmpty()) _art.value = _art.value + saved
            for (r in todo) {
                // Saved before this kept the title's id: shown now, looked up once more to add it.
                if (saved[r.id]?.titleId != null) continue
                // Sports: no guessed artwork (the card shows the channel's logo).
                if (com.nuvio.tv.livetv.data.LiveTvPosterResolver.isSportsRecording(r.channelName, r.title)) continue
                val found = runCatching { findArt(askOf(r)) }.getOrNull() ?: continue
                if (!currentTitle(r)) continue
                _art.value = _art.value + (r.id to found)
                runCatching {
                    artPrefs.edit().putString(r.id, listOf(
                        found.backdrop.orEmpty(), found.logo.orEmpty(), found.titleId.orEmpty(),
                        found.about.orEmpty().replace('\n', '\u2028')
                    ).joinToString("\n")).apply()
                }
            }
        }
    }

    /** The picked title's artwork, else the show in your addons' catalogs, then its TMDB backdrop and logo. */
    private suspend fun findArt(ask: TitleAsk): RecordingArt? {
        pickedHit(ask.title, ask.channelName, ask.series)?.meta?.let { m ->
            val backdrop = m.background ?: m.landscapePoster ?: return null
            return RecordingArt(backdrop, m.logo, m.id.takeIf { it.isNotBlank() }, m.description?.takeIf { it.isNotBlank() })
        }
        val hit = posterResolver.titleFor(ask.title, hintFor(ask.series)) ?: return null
        val movie = hit.type.equals("movie", ignoreCase = true)
        val tmdb = runCatching {
            tmdbService.ensureTmdbId(hit.meta.id, if (movie) "movie" else "series")?.let { id ->
                tmdbMetadataService.fetchEnrichment(
                    tmdbId = id,
                    contentType = if (movie) com.nuvio.tv.domain.model.ContentType.MOVIE else com.nuvio.tv.domain.model.ContentType.SERIES
                )
            }
        }.getOrNull()
        val backdrop = tmdb?.backdrop ?: hit.meta.background ?: hit.meta.landscapePoster
        val logo = tmdb?.logo ?: hit.meta.logo
        if (backdrop == null) return null
        val about = (tmdb?.description ?: hit.meta.description)?.takeIf { it.isNotBlank() }
        return RecordingArt(backdrop, logo, hit.meta.id.takeIf { it.isNotBlank() }, about)
    }

    // ---- Episode names, for recordings whose guide gave none (shown first in a show's folder).
    private val _episodeNames = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Recording id -> the episode's name from Nuvio's own metadata (TMDB). */
    val episodeNames: StateFlow<Map<String, String>> = _episodeNames.asStateFlow()
    private val triedNames = HashSet<String>()
    private val namePrefs = recorder.appContext.getSharedPreferences("livetv_recording_episode_names", android.content.Context.MODE_PRIVATE)

    fun loadEpisodeNames(list: List<LiveTvRecording>) {
        val todo = list.filter { r ->
            r.title.isNotBlank() && recordingEpisodeName(r, emptyMap()) == null &&
                r.episode?.let { RECORDING_EPISODE_NUMBERS.containsMatchIn(it) } == true && triedNames.add(r.id)
        }
        if (todo.isEmpty()) return
        viewModelScope.launch {
            val saved = HashMap<String, String>()
            withContext(Dispatchers.IO) {
                todo.forEach { r ->
                    runCatching { namePrefs.getString(r.id, null) }.getOrNull()?.takeIf { it.isNotBlank() }?.let { saved[r.id] = it }
                }
            }
            if (saved.isNotEmpty()) _episodeNames.value = _episodeNames.value + saved
            for (r in todo) {
                if (r.id in saved) continue
                if (com.nuvio.tv.livetv.data.LiveTvPosterResolver.isSportsRecording(r.channelName, r.title)) continue
                val name = runCatching { findEpisodeName(r) }.getOrNull()?.trim()?.takeIf { it.isNotBlank() } ?: continue
                if (!currentTitle(r)) continue
                _episodeNames.value = _episodeNames.value + (r.id to name)
                runCatching { namePrefs.edit().putString(r.id, name).apply() }
            }
        }
    }

    /** The same show Nuvio would open (Fix match pick, else your addons' match), then TMDB's name for the episode. */
    private suspend fun findEpisodeName(r: LiveTvRecording): String? {
        val (season, episode) = r.episode?.let { RECORDING_EPISODE_NUMBERS.find(it) }
            ?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() } ?: return null
        val hit = pickedHit(r.title, r.channelName, true)
            ?: posterResolver.titleFor(r.title, hintFor(true)) ?: return null
        if (hit.type.equals("movie", ignoreCase = true)) return null
        val tmdbId = runCatching { tmdbService.ensureTmdbId(hit.meta.id, "series") }.getOrNull() ?: return null
        val episodes = runCatching { tmdbMetadataService.fetchEpisodeEnrichment(tmdbId, listOf(season)) }.getOrNull()
        return episodes?.get(season to episode)?.title
    }

    // ---- About: what the episode or movie is about, for recordings the guide gave no description.
    private val _about = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Recording id -> description from Nuvio's own metadata (TMDB, else your addons). */
    val about: StateFlow<Map<String, String>> = _about.asStateFlow()
    private val triedAbout = HashSet<String>()
    private val aboutPrefs = recorder.appContext.getSharedPreferences("livetv_recording_about", android.content.Context.MODE_PRIVATE)

    fun loadAbout(list: List<LiveTvRecording>) {
        val todo = list.filter { guideDescriptionText(it.description).isNullOrBlank() && it.title.isNotBlank() && triedAbout.add(it.id) }
        if (todo.isEmpty()) return
        val fixed = matchFixes.fixes.value
        viewModelScope.launch {
            val saved = HashMap<String, String>()
            withContext(Dispatchers.IO) {
                todo.forEach { r ->
                    if (fixed.containsKey(com.nuvio.tv.livetv.data.TitleMatchFixes.recordingKey(r.title))) return@forEach
                    runCatching { aboutPrefs.getString(r.id, null) }.getOrNull()?.takeIf { it.isNotBlank() }?.let { saved[r.id] = it }
                }
            }
            if (saved.isNotEmpty()) _about.value = _about.value + saved
            for (r in todo) {
                if (r.id in saved) continue
                // Sports: only the guide's own text (a title lookup finds the wrong things for games).
                val sports = com.nuvio.tv.livetv.data.LiveTvPosterResolver.isSportsRecording(r.channelName, r.title)
                val text = runCatching { if (sports) guideAbout(r) else findAbout(r) }.getOrNull()?.trim()?.takeIf { it.isNotBlank() } ?: continue
                if (!currentTitle(r)) continue
                _about.value = _about.value + (r.id to text)
                runCatching { aboutPrefs.edit().putString(r.id, text).apply() }
            }
        }
    }

    /**
     * The guide's own listing for this airing first (it may have had a description by the time
     * the recording finished, or one a guide update moved). Then the same title Nuvio would open
     * (Fix match pick, else your addons' match) and TMDB: an episode's own description by its
     * season and episode, else by the episode's name; a movie's description. A show with no
     * episode numbers or name gets nothing (its general description would read as if it were
     * this episode's).
     */
    private suspend fun findAbout(r: LiveTvRecording): String? {
        guideAbout(r)?.let { return it }
        val ask = askOf(r)
        val hit = pickedHit(ask.title, ask.channelName, ask.series)
            ?: posterResolver.titleFor(ask.title, hintFor(ask.series)) ?: return null
        val movie = hit.type.equals("movie", ignoreCase = true)
        val numbers = r.episode?.let { RECORDING_EPISODE_NUMBERS.find(it) }
            ?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        val episodeName = if (movie || numbers != null) null
            else (recordingEpisodeName(r, emptyMap()) ?: recordingTitleRest(r.title))
        if (!movie && numbers == null && episodeName == null) return null
        val tmdbId = runCatching { tmdbService.ensureTmdbId(hit.meta.id, if (movie) "movie" else "series") }.getOrNull()
        if (movie) {
            val tmdb = tmdbId?.let {
                runCatching { tmdbMetadataService.fetchEnrichment(it, com.nuvio.tv.domain.model.ContentType.MOVIE) }.getOrNull()
            }
            return tmdb?.description ?: hit.meta.description
        }
        val id = tmdbId ?: return null
        if (numbers == null) return episodeAboutByName(id, episodeName ?: return null)
        val episodes = runCatching { tmdbMetadataService.fetchEpisodeEnrichment(id, listOf(numbers.first)) }.getOrNull()
        return episodes?.get(numbers)?.overview
    }

    /** The guide's listing for the recorded airing, when it's still in the guide and has a description. */
    private suspend fun guideAbout(r: LiveTvRecording): String? {
        if (r.programStartMs <= 0L) return null
        val offset = runCatching { livePrefs.settings.first().epgOffsetMinutes * 60_000L }.getOrNull() ?: return null
        val listing = com.nuvio.tv.livetv.model.EpgProgram(r.programStartMs, r.programStopMs, r.title, r.description, episode = r.episode)
        val full = runCatching {
            listing.withRecordingGuideDetails(offset) { liveRepository.recordingProgramDetails(r.channelKey, it) }
        }.getOrNull() ?: return null
        return guideDescriptionText(full.description)?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** An episode found by its name across the show's seasons (for guides that give a name but no numbers). */
    private suspend fun episodeAboutByName(tmdbId: String, name: String): String? {
        fun key(t: String) = t.lowercase(java.util.Locale.ROOT).filter { it.isLetterOrDigit() }
        val wanted = key(name).takeIf { it.length >= 3 } ?: return null
        val seasons = runCatching {
            tmdbApi.getTvDetails(tmdbId.toInt(), com.nuvio.tv.BuildConfig.TMDB_API_KEY).body()?.seasons
        }.getOrNull().orEmpty().mapNotNull { it.seasonNumber }.filter { it >= 0 }
        if (seasons.isEmpty()) return null
        val episodes = runCatching { tmdbMetadataService.fetchEpisodeEnrichment(tmdbId, seasons) }.getOrNull() ?: return null
        return episodes.values.firstOrNull { e -> e.title?.let { key(it) == wanted } == true }?.overview?.takeIf { it.isNotBlank() }
    }

    // ---- Fix match

    /** Shows and movies for the Fix match search. */
    suspend fun searchMatches(text: String, series: Boolean?, year: Int?) = matchFixes.search(text, series, year)

    /** The pick for this show's name, if one is set. */
    fun fixFor(title: String) = matchFixes.fixes.value[com.nuvio.tv.livetv.data.TitleMatchFixes.recordingKey(title)]

    /** Every recording named [title] (and future ones) uses [picked]; null goes back to automatic. */
    fun setMatch(title: String, picked: com.nuvio.tv.livetv.data.TitleMatchFixes.Candidate?) {
        viewModelScope.launch {
            val hit = picked?.let { matchFixes.toHit(it) }
            matchFixes.set(com.nuvio.tv.livetv.data.TitleMatchFixes.recordingKey(title), hit, picked?.tmdbId)
            // The collector below redraws the cards (here and when a pick comes in from another TV).
        }
    }

    init {
        // A pick changed (here, or synced from another TV): look those shows up again.
        viewModelScope.launch {
            var before = matchFixes.fixes.value
            matchFixes.fixes.collect { now ->
                val changed = (before.keys + now.keys).filter { k -> k.startsWith("rec:") && before[k]?.meta != now[k]?.meta }.toSet()
                before = now
                if (changed.isNotEmpty()) redo(changed)
            }
        }
    }

    private fun redo(keys: Set<String>) {
        fun hit(title: String) = com.nuvio.tv.livetv.data.TitleMatchFixes.recordingKey(title) in keys
        val recs = lastRecordings.filter { hit(it.title) }
        invalidateRecordingArt(recs)
        val titles = lastTitles.filter { hit(it.title) }
        titles.forEach { triedTitles.remove(posterKey(it.title)) }
        _titlePosters.value = _titlePosters.value - titles.map { posterKey(it.title) }.toSet()
        if (recs.isNotEmpty()) { loadPosters(lastRecordings); loadArt(lastRecordings); loadAbout(lastRecordings); loadEpisodeNames(lastRecordings) }
        if (titles.isNotEmpty()) loadTitlePosters(lastTitles)
    }

    private fun currentTitle(rec: LiveTvRecording) = lastRecordings.any {
        it.id == rec.id && it.dir == rec.dir && it.title == rec.title
    }

    private fun invalidateRecordingArt(recs: List<LiveTvRecording>) {
        if (recs.isEmpty()) return
        recs.forEach { r ->
            tried.remove(r.id); triedArt.remove(r.id); triedAbout.remove(r.id); triedNames.remove(r.id)
            runCatching { artPrefs.edit().remove(r.id).apply() }
            runCatching { aboutPrefs.edit().remove(r.id).apply() }
            runCatching { namePrefs.edit().remove(r.id).apply() }
        }
        _posters.value = _posters.value - recs.map { it.id }.toSet()
        _art.value = _art.value - recs.map { it.id }.toSet()
        _about.value = _about.value - recs.map { it.id }.toSet()
        _episodeNames.value = _episodeNames.value - recs.map { it.id }.toSet()
    }

    fun playUrl(rec: LiveTvRecording): String = recorder.playUrl(rec)
    /** Where you left off (ms), if partly watched. */
    fun resume(rec: LiveTvRecording): Long? = RecordingResume.load(recorder.appContext, RecordingResume.contentIdFor(rec.id))?.first
    fun stop(rec: LiveTvRecording) = recorder.stop(rec.id)
    fun delete(rec: LiveTvRecording) {
        recorder.delete(rec.id)
        runCatching { artPrefs.edit().remove(rec.id).apply() }
        runCatching { aboutPrefs.edit().remove(rec.id).apply() }
    }

    fun requestCommercialScan(rec: LiveTvRecording) {
        viewModelScope.launch(Dispatchers.IO) { recorder.requestCommercialScan(rec.id) }
    }

    fun setKeepForever(rec: LiveTvRecording, keep: Boolean) = recorder.setKeepForever(rec.id, keep)
    suspend fun rename(rec: LiveTvRecording, title: String): String? = recorder.rename(rec, title)
    suspend fun refreshRecordingTitles() = recorder.refreshRecordingTitles()
    fun isWatched(rec: LiveTvRecording): Boolean = RecordingResume.isWatched(recorder.appContext, rec.id)
    fun markWatched(recs: List<LiveTvRecording>) = recs.forEach { RecordingResume.markWatched(recorder.appContext, it.id) }
    fun markUnwatched(recs: List<LiveTvRecording>) = recs.forEach { RecordingResume.clear(recorder.appContext, it.id) }
    fun moveTo(recs: List<LiveTvRecording>, target: RecordingStorage.Choice) = recorder.moveTo(recs.map { it.id }, target)
    fun stopMove() = recorder.stopMove()
}


/** A card's look: the guide's tile color, the theme's focus color and ring when highlighted. */
@Composable
internal fun cardColors(focused: Boolean): Pair<Color, Color> {
    val colors = NuvioTheme.colors
    return (if (focused) colors.FocusBackground else com.nuvio.tv.livetv.ui.guideSurface()) to
        (if (focused) colors.FocusRing else com.nuvio.tv.livetv.ui.GuideGlassEdge)
}

/**
 * A recording's picture, like Nuvio's landscape cards: the show's backdrop with its title logo
 * over the bottom (or the title in text when there's no logo). With no backdrop found, the
 * channel's logo on the tile color, with the title under it.
 */
@Composable
internal fun ArtThumb(
    art: RecordingArt?,
    channelLogo: String?,
    title: String,
    modifier: Modifier,
    /** Smaller title and logo (the Recording Now card). */
    compact: Boolean = false,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {}
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(liveCorner()))
            .background(com.nuvio.tv.livetv.ui.guideSurfaceVariant())
    ) {
        if (art?.backdrop != null) {
            AsyncImage(
                model = art.backdrop,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            // Darker toward the bottom, so the logo and the progress bar stand out.
            Box(
                Modifier.fillMaxSize().background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.45f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.8f)
                    )
                )
            )
            if (art.logo != null) {
                AsyncImage(
                    model = art.logo,
                    contentDescription = title,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.BottomStart,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 12.dp, end = 12.dp, bottom = if (compact) 10.dp else 16.dp)
                        .fillMaxWidth(if (compact) 0.75f else 0.6f)
                        .fillMaxHeight(0.36f)
                )
            } else {
                LiveText(
                    title,
                    size = if (compact) 13.sp else 17.sp,
                    weight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 2,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 12.dp, end = 12.dp, bottom = if (compact) 10.dp else 16.dp)
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize().padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                if (channelLogo != null) {
                    AsyncImage(
                        model = channelLogo,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth(0.5f).height(if (compact) 36.dp else 52.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                }
                LiveText(
                    title,
                    size = if (compact) 13.sp else 15.sp,
                    weight = FontWeight.SemiBold,
                    color = NuvioTheme.colors.TextSecondary,
                    maxLines = 2,
                    align = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
        content()
    }
}

@Composable
internal fun ProgressLine(fraction: Float, color: Color, modifier: Modifier) {
    Box(modifier.height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.18f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(color))
    }
}

@Composable
internal fun PillButton(
    label: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    onFocus: (Boolean) -> Unit,
    onClick: () -> Unit,
    onMenu: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val colors = NuvioTheme.colors
    val shape = RoundedCornerShape(50)
    val bg = when {
        primary -> colors.Secondary
        focused -> colors.FocusBackground
        else -> com.nuvio.tv.livetv.ui.guideSurfaceVariant()
    }
    val fg = if (primary) colors.OnSecondary else colors.TextPrimary
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(shape)
            .background(bg)
            .border(2.dp, if (focused) colors.FocusRing else com.nuvio.tv.livetv.ui.GuideGlassEdge, shape)
            .onFocusChanged { focused = it.isFocused; onFocus(it.isFocused) }
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.Menu) { onMenu(); true } else false
            }
            .okTapOrHold(onTap = onClick, onHold = onMenu)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
                onLongClick = onMenu
            )
            .padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center
    ) {
        LiveText(label, size = 16.sp, weight = FontWeight.SemiBold, color = fg)
    }
}

internal const val TAB_RECORDED = 0
internal const val TAB_SCHEDULED = 1
internal const val TAB_SERIES = 2

/** The same title written a little differently ("The Chase", "the chase ") finds the same poster. */
internal fun posterKey(title: String): String = title.trim().lowercase(Locale.ROOT).replace(POSTER_SPACES, " ")

private val POSTER_SPACES = Regex("\\s+")


/**
 * A show's portrait poster, like the guide's. With no poster found, the channel's logo on the
 * tile color with the title under it.
 */
@Composable
internal fun PosterThumb(
    poster: String?,
    channelLogo: String?,
    title: String,
    modifier: Modifier,
    onError: () -> Unit = {},
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {}
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(liveCorner()))
            .background(com.nuvio.tv.livetv.ui.guideSurfaceVariant())
    ) {
        if (poster != null) {
            AsyncImage(
                model = poster,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onError = { onError() }
            )
            // A little darker at the bottom, so the progress bar and labels stand out.
            Box(
                Modifier.fillMaxSize().background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.7f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.6f)
                    )
                )
            )
        } else {
            Column(
                modifier = Modifier.fillMaxSize().padding(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                if (channelLogo != null) {
                    AsyncImage(
                        model = channelLogo,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth(0.7f).height(48.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                }
                LiveText(
                    title,
                    size = 14.sp,
                    weight = FontWeight.SemiBold,
                    color = NuvioTheme.colors.TextSecondary,
                    maxLines = 3,
                    align = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
        content()
    }
}



/** "This Device" or the drive's name, for the folder a recording is in. */
private fun savedOnLabel(storage: RecordingsViewModel.Storage, dir: String): String {
    val choice = storage.choiceOf(dir)
    return choice?.label ?: if (dir.startsWith("/storage/emulated") || dir.startsWith("/data/")) "This Device" else "A drive that isn't plugged in"
}

internal fun dateLabel(ms: Long): String {
    val day = shortDayLabel(ms)
    return day + ", " + muiSimpleDate("h:mm a").format(Date(ms))
}

private val DAY_CALENDAR = object : ThreadLocal<java.util.Calendar>() {
    override fun initialValue(): java.util.Calendar = java.util.Calendar.getInstance()
}

/** "Today", "Tomorrow", "Yesterday", the weekday within a week, else the date. */
internal fun shortDayLabel(ms: Long): String {
    // Called for every row: one calendar per thread, re-pointed at the current time zone.
    val cal = DAY_CALENDAR.get()!!.apply { timeZone = java.util.TimeZone.getDefault() }
    fun dayIndex(t: Long): Long {
        cal.timeInMillis = t
        return cal.get(java.util.Calendar.YEAR) * 400L + cal.get(java.util.Calendar.DAY_OF_YEAR)
    }
    val diff = dayIndex(ms) - dayIndex(System.currentTimeMillis())
    return when {
        diff == 0L -> "Today"
        diff == 1L -> "Tomorrow"
        diff == -1L -> "Yesterday"
        diff in -6L..6L -> muiSimpleDate("EEE").format(Date(ms))
        else -> muiSimpleDate("EEE d MMM").format(Date(ms))
    }
}

internal fun durationLabel(sec: Double): String {
    val m = (sec / 60).toInt()
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
}

internal fun sizeLabel(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> String.format(Locale.US, "%.0f MB", bytes / (1024.0 * 1024))
    else -> "${bytes / 1024} KB"
}

/** "8:30 PM" / "20:30" for a time of day in minutes after midnight. */
private fun repeatTime(minuteOfDay: Int, use24h: Boolean): String {
    val c = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, minuteOfDay / 60); set(java.util.Calendar.MINUTE, minuteOfDay % 60)
    }
    return muiSimpleDate(if (use24h) "HH:mm" else "h:mm a").format(c.time)
}

// ============================================================================
// Build A — Surface 2 (Boards 9–11, 13): Pure testable logic, shared Mui row/
// banner/state helpers, and RecordingsScreenMui. Reuses shipped MuiKit,
// MuiDialogs (MuiDialogFrame/MuiDialogButtons/MuiConfirmDialog), and MuiMenus
// (MuiMenu/MuiItem).
// ============================================================================

/** Spec §1 colours not exposed on MuiKit.Mui. */
internal val Surface2Dim = Color(0xFF9A9A9A)
internal val Surface2Danger = Color(0xFFE5534B)

internal enum class RecordedMenuItemId {
    CANCEL_OPTIMISATION,
    RESUME_OR_PLAY,
    PLAY_FROM_BEGINNING,
    STOP_RECORDING,
    MARK_WATCHED_OR_UNWATCHED,
    MOVE_TO,
    KEEP_FOREVER,
    INFORMATION,
    COMMERCIAL_SCAN,
    RENAME,
    FIX_MATCH,
    DELETE,
    DELETE_ALL
}

internal enum class ScheduledMenuItemId { CANCEL_RECORDING, FIX_MATCH, CLOSE }
internal enum class RepeatMenuItemId { STOP_REPEATING, CLOSE }
internal enum class SeriesMenuItemId {
    STOP_SERIES,
    RECORD_MODE,
    EPISODES_TO_KEEP,
    START_EARLY,
    KEEP_AFTER,
    BACKUP_COPIES,
    FIX_MATCH,
    CLOSE
}

internal data class RecordedMenuInput(
    val isOptimisingAndCancellable: Boolean,
    val isFailed: Boolean,
    val hasResumePoint: Boolean,
    val isRecording: Boolean,
    val fromOtherTv: Boolean,
    val isWatched: Boolean,
    val storageChoiceCount: Int,
    val keepForever: Boolean,
    val detectCommercials: Boolean,
    val isDone: Boolean,
    val commercialScanPending: Boolean,
    val isSports: Boolean
)

/** Ordered menu items for a Recorded item (exact code conditions & order). */
internal fun recordedMenuOrder(input: RecordedMenuInput): List<RecordedMenuItemId> = buildList {
    if (input.isOptimisingAndCancellable) add(RecordedMenuItemId.CANCEL_OPTIMISATION)
    if (!input.isFailed) {
        add(RecordedMenuItemId.RESUME_OR_PLAY)
        if (input.hasResumePoint) add(RecordedMenuItemId.PLAY_FROM_BEGINNING)
    }
    if (input.isRecording && !input.fromOtherTv) add(RecordedMenuItemId.STOP_RECORDING)
    if (!input.isRecording && !input.isFailed) {
        add(RecordedMenuItemId.MARK_WATCHED_OR_UNWATCHED)
        if (input.storageChoiceCount > 1) add(RecordedMenuItemId.MOVE_TO)
        if (!input.fromOtherTv) add(RecordedMenuItemId.KEEP_FOREVER)
    }
    add(RecordedMenuItemId.INFORMATION)
    if (input.detectCommercials && !input.fromOtherTv && input.isDone && !input.commercialScanPending) {
        add(RecordedMenuItemId.COMMERCIAL_SCAN)
    }
    if (!input.isRecording) add(RecordedMenuItemId.RENAME)
    if (!input.isSports) add(RecordedMenuItemId.FIX_MATCH)
    add(RecordedMenuItemId.DELETE)
}

internal fun showMenuOrder(input: RecordedMenuInput): List<RecordedMenuItemId> =
    recordedMenuOrder(input) + RecordedMenuItemId.DELETE_ALL

internal fun scheduledMenuOrder(): List<ScheduledMenuItemId> = listOf(
    ScheduledMenuItemId.CANCEL_RECORDING,
    ScheduledMenuItemId.FIX_MATCH,
    ScheduledMenuItemId.CLOSE
)

internal fun repeatMenuOrder(): List<RepeatMenuItemId> = listOf(
    RepeatMenuItemId.STOP_REPEATING,
    RepeatMenuItemId.CLOSE
)

internal fun seriesMenuOrder(matchKeyword: Boolean): List<SeriesMenuItemId> = buildList {
    add(SeriesMenuItemId.STOP_SERIES)
    if (!matchKeyword) add(SeriesMenuItemId.RECORD_MODE)
    add(SeriesMenuItemId.EPISODES_TO_KEEP)
    add(SeriesMenuItemId.START_EARLY)
    add(SeriesMenuItemId.KEEP_AFTER)
    if (!matchKeyword) add(SeriesMenuItemId.BACKUP_COPIES)
    if (!matchKeyword) add(SeriesMenuItemId.FIX_MATCH)
    add(SeriesMenuItemId.CLOSE)
}

/** After deleting [deletedKey] from [keys], returns next, else previous, else null. */
internal fun nextFocusAfterDelete(keys: List<String>, deletedKey: String): String? {
    val idx = keys.indexOf(deletedKey)
    if (idx < 0) return keys.firstOrNull()
    return when {
        idx + 1 < keys.size -> keys[idx + 1]
        idx - 1 >= 0 -> keys[idx - 1]
        else -> null
    }
}

/** No-wrap D-pad index step helper. */
internal fun resolveNoWrapMove(currentIndex: Int, count: Int, delta: Int): Int {
    if (count <= 0) return 0
    return (currentIndex + delta).coerceIn(0, count - 1)
}

/** Board 13 list state mapping. */
internal enum class SurfaceListState { LOADING, EMPTY, ERROR, CONTENT }

internal fun resolveSurfaceListState(isLoading: Boolean, hasError: Boolean, isEmpty: Boolean): SurfaceListState = when {
    isLoading -> SurfaceListState.LOADING
    hasError -> SurfaceListState.ERROR
    isEmpty -> SurfaceListState.EMPTY
    else -> SurfaceListState.CONTENT
}

/** Banner state mapping (moving takes precedence over optimising). */
internal sealed class RecordingsBannerState {
    data object None : RecordingsBannerState()
    data class Moving(val text: String, val fraction: Float) : RecordingsBannerState()
    data class Optimizing(val text: String, val fraction: Float?) : RecordingsBannerState()
}

/** Limits progress/banner updates to at most once per [minIntervalMs] (spec §7). */
/**
 * Passes progress on at most once per [periodMs], so a running copy doesn't recompose the page on every
 * write. The first value and any [urgent] change go at once, and the latest value always arrives.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> Flow<T>.throttleProgress(periodMs: Long = 1_000L, urgent: (T, T) -> Boolean): Flow<T> = channelFlow {
    var hasSent = false
    var last: T? = null
    var sentAt = 0L
    collectLatest { value ->
        @Suppress("UNCHECKED_CAST")
        if (hasSent && !urgent(last as T, value)) {
            val wait = sentAt + periodMs - android.os.SystemClock.uptimeMillis()
            if (wait > 0) delay(wait)
        }
        last = value
        hasSent = true
        sentAt = android.os.SystemClock.uptimeMillis()
        send(value)
    }
}

internal class ProgressThrottle(private val minIntervalMs: Long = 1_000L) {
    private var lastEmitMs: Long = Long.MIN_VALUE / 2
    fun shouldEmit(nowMs: Long, force: Boolean = false): Boolean {
        if (force || nowMs - lastEmitMs >= minIntervalMs) {
            lastEmitMs = nowMs
            return true
        }
        return false
    }
}

/** Single-line 44 dp banner wrapping shipped MuiProgress (140x4). */
@Composable
internal fun MuiSurfaceBanner(text: String, fraction: Float?, modifier: Modifier = Modifier, color: Color = Mui.accent) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(shape)
            .background(Mui.Card)
            .then(if (Mui.deepMode) Modifier.border(1.dp, Mui.Line, shape) else Modifier)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        MuiText(text, size = 13, color = Mui.Text, maxLines = 1, modifier = Modifier.weight(1f))
        if (fraction != null) {
            Box(Modifier.width(140.dp)) {
                MuiProgress(fraction = fraction, height = 4.dp, color = color)
            }
        }
    }
}

@Composable
internal fun Surface2Badge(text: String, background: Color, contentColor: Color = Color.White) {
    Box(
        modifier = Modifier
            .height(24.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(background)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        MuiText(text, size = 12, color = contentColor, strong = true, maxLines = 1)
    }
}

/** Shared 56 dp list row for Recordings and Downloads (reuses MuiFocusBox/MuiOkGuard/MuiProgress). */
@Composable
internal fun MuiMediaRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    poster: String? = null,
    channelLogo: String? = null,
    modifier: Modifier = Modifier,
    iconTint: Color = Mui.Text,
    subtitleColor: Color = Surface2Dim,
    trailingText: String? = null,
    trailingBadge: (@Composable () -> Unit)? = null,
    progressFraction: Float? = null,
    progressColor: Color = Mui.accent,
    requester: FocusRequester? = null,
    onFocusChange: (Boolean) -> Unit = {},
    onClick: () -> Unit,
    onMenu: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    val pillShape = RoundedCornerShape(50)
    val ownReq = remember { FocusRequester() }
    val rowReq = requester ?: ownReq
    val pillReq = remember { FocusRequester() }
    var rowFocused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MuiFocusBox(
            modifier = modifier
                .weight(1f)
                .focusProperties { right = pillReq }
                .onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && (e.key == Key.Menu || e.key == Key.DirectionLeft)) {
                        onMenu(); true
                    } else false
                },
            shape = shape,
            scale = 1f,
            ring = true,
            requester = rowReq,
            onFocusChange = { focused ->
                rowFocused = focused
                onFocusChange(focused)
            },
            onClick = onClick,
            onLong = onMenu
        ) { focused ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(shape)
                    .background(if (focused) Mui.Focus else Mui.Card)
                    .then(if (Mui.deepMode && !focused) Modifier.border(1.dp, Mui.Line, shape) else Modifier)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                var posterFailed by remember(poster) { mutableStateOf(false) }
                var logoFailed by remember(channelLogo) { mutableStateOf(false) }
                val showPoster = !poster.isNullOrBlank() && !posterFailed
                val showLogo = !showPoster && !channelLogo.isNullOrBlank() && !logoFailed
                when {
                    showPoster -> PosterThumb(poster, null, title, Modifier.width(37.dp).height(56.dp), onError = { posterFailed = true })
                    showLogo -> Box(
                        Modifier.width(37.dp).height(37.dp).clip(RoundedCornerShape(8.dp)).background(Mui.LogoBg),
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(
                            model = channelLogo,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().padding(4.dp),
                            onError = { logoFailed = true }
                        )
                    }
                    else -> Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    MuiText(title, size = 15, color = Mui.Text, maxLines = 1)
                    MuiText(subtitle, size = 12, color = subtitleColor, maxLines = 1)
                }
                if (progressFraction != null) {
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.width(140.dp)) {
                        MuiProgress(fraction = progressFraction, height = 4.dp, color = progressColor)
                    }
                }
                if (trailingBadge != null) {
                    Spacer(Modifier.width(12.dp))
                    trailingBadge()
                } else if (!trailingText.isNullOrBlank()) {
                    Spacer(Modifier.width(12.dp))
                    MuiText(trailingText, size = 14, color = Surface2Dim, maxLines = 1)
                }
            }
        }
        MuiFocusBox(
            modifier = Modifier
                .size(36.dp)
                .focusProperties {
                    left = rowReq
                    right = FocusRequester.Cancel
                }
                .onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.key == Key.Menu) { onMenu(); true } else false
                },
            shape = pillShape,
            scale = 1f,
            ring = true,
            requester = pillReq,
            onClick = onMenu,
            onLong = onMenu
        ) { focused ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(pillShape)
                    .background(when { focused -> Mui.Focus; rowFocused -> Mui.Card; else -> Color.Transparent })
                    .then(if (Mui.deepMode && !focused && rowFocused) Modifier.border(1.dp, Mui.Line, pillShape) else Modifier),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = "Options",
                    tint = when { focused -> Mui.Text; rowFocused -> Mui.Text.copy(alpha = 0.8f); else -> Surface2Dim.copy(alpha = 0.55f) },
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/** Board 13 loading rows backed by MuiKit's single shared ShimmerClockHost. */
@Composable
internal fun MuiShimmerList(count: Int = 4, modifier: Modifier = Modifier) {
    ShimmerClockHost()
    val phase = rememberShimmerPhase()
    Column(modifier = modifier.fillMaxWidth().padding(5.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(count) {
            MuiShimmer(phase = phase, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(14.dp))
        }
    }
}

/** Board 13 empty/error state card reusing shipped MuiPill. */
@Composable
internal fun MuiSurfaceStateCard(
    title: String,
    buttonLabel: String,
    buttonRequester: FocusRequester,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null
) {
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(60)
        runCatching { buttonRequester.requestFocus() }
    }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            MuiText(title, size = 18, color = Mui.Text, strong = true, align = androidx.compose.ui.text.style.TextAlign.Center)
            if (!subtitle.isNullOrBlank()) {
                MuiText(subtitle, size = 13, color = Surface2Dim, maxLines = 3, align = androidx.compose.ui.text.style.TextAlign.Center)
            }
            Spacer(Modifier.height(4.dp))
            MuiPill(text = buttonLabel, selected = true, height = 36.dp, requester = buttonRequester, onClick = onAction)
        }
    }
}

/** Recording Information dialog using shipped MuiDialogFrame + MuiDialogButtons + MuiPill. */
@Composable
private fun MuiRecordingInfoDialog(
    rec: LiveTvRecording,
    savedOn: String,
    playlist: String?,
    about: String?,
    onDismiss: () -> Unit
) {
    val commercials = commercialStatusLabel(rec)
    val commercialsTitle = stringResource(R.string.iptv_dvr_status_title)
    val closeReq = remember { FocusRequester() }
    LaunchedEffect(rec.id) { kotlinx.coroutines.delay(60); runCatching { closeReq.requestFocus() } }
    val day = SimpleDateFormat("EEE d MMM", Locale.getDefault())
    val time = SimpleDateFormat("h:mm a", Locale.getDefault())
    val aired = if (rec.programStartMs > 0 && rec.programStopMs > rec.programStartMs) {
        day.format(Date(rec.programStartMs)) + ", " + time.format(Date(rec.programStartMs)) + " – " + time.format(Date(rec.programStopMs))
    } else day.format(Date(rec.startedAtMs)) + ", " + time.format(Date(rec.startedAtMs))
    val rows = remember(rec, savedOn, playlist, commercials, commercialsTitle, aired) {
        buildList {
            add("Channel" to rec.channelName)
            playlist?.let { add("Playlist" to it) }
            rec.episode?.let { add("Episode" to it) }
            add("Aired" to aired)
            add("Length" to if (rec.durationSec > 0) durationLabel(rec.durationSec) + (if (rec.isRecording) " so far" else "") else "—")
            add("Size" to if (rec.sizeBytes > 0) sizeLabel(rec.sizeBytes) + (if (rec.isRecording) " so far" else "") else "—")
            add("Recorded" to when {
                rec.isRecording && rec.fromCatchup -> "Saving from catch-up now"
                rec.isRecording && rec.fromOtherTv -> "Recording now, on another TV"
                rec.isRecording -> "Recording now"
                rec.fromCatchup -> "From catch-up"
                rec.fromOtherTv -> "Live, as it aired, on another TV"
                else -> "Live, as it aired"
            })
            add("Saved on" to savedOn)
            if (rec.keepForever) add("Kept" to "Forever (never deleted by age)")
            rec.problem?.let { add("Note" to it) }
            commercials?.let { add(commercialsTitle to it) }
        }
    }
    MuiDialogFrame(title = rec.title, onClose = onDismiss, subtitle = about, width = 520.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            rows.forEach { (k, v) ->
                Row(Modifier.fillMaxWidth()) {
                    MuiText(k, size = 13, color = Surface2Dim, modifier = Modifier.width(110.dp))
                    MuiText(v, size = 13, color = Mui.Text, maxLines = 2, modifier = Modifier.weight(1f))
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        MuiDialogButtons {
            MuiPill("Close", selected = true, height = 36.dp, requester = closeReq, onClick = onDismiss)
        }
    }
}

private data class RecordingRowUi(
    val key: String,
    val title: String,
    val subtitle: String,
    val trailing: String?,
    val isRecording: Boolean,
    val isFailed: Boolean,
    val isShow: Boolean,
    val entry: Any,
    val poster: String? = null,
    val channelLogo: String? = null
)

/**
 * Surface 2 Mui rebuild of Recordings (Boards 9–11, 13).
 * Uses existing [RecordingsViewModel], navigation, menus, and side effects unchanged.
 */
@Composable
fun RecordingsScreenMui(
    onPlay: (url: String, title: String, poster: String?, recordingId: String, fromStart: Boolean) -> Unit,
    onOpenSettings: () -> Unit = {},
    onLeave: (() -> Unit)? = null,
    viewModel: RecordingsViewModel = hiltViewModel(),
    isLoading: Boolean = false,
    hasError: Boolean = false,
    onRetry: () -> Unit = {}
) {
    val context = LocalContext.current
    val recordings by remember(viewModel) {
        viewModel.recordings.throttleProgress { a, b ->
            a.size != b.size || a.indices.any { a[it].id != b[it].id || a[it].isRecording != b[it].isRecording || a[it].title != b[it].title }
        }
    }.collectAsStateWithLifecycle(initialValue = viewModel.recordings.value)
    val schedules by viewModel.schedules.collectAsStateWithLifecycle()
    val seriesRules by viewModel.series.collectAsStateWithLifecycle()
    val repeatRules by viewModel.repeats.collectAsStateWithLifecycle()
    val posters by viewModel.posters.collectAsStateWithLifecycle()
    val titlePosters by viewModel.titlePosters.collectAsStateWithLifecycle()
    val about by viewModel.about.collectAsStateWithLifecycle()
    val liveSettings by viewModel.look.collectAsStateWithLifecycle()
    val playlistNames by viewModel.playlistNames.collectAsStateWithLifecycle()
    val pickerChannels by viewModel.pickerChannels.collectAsStateWithLifecycle()
    val use24h by viewModel.use24h.collectAsStateWithLifecycle()
    val storage by viewModel.storage.collectAsStateWithLifecycle()
    val moving by remember(viewModel) {
        viewModel.move.throttleProgress { a, b -> a == null || b == null || b.stopping || b.doneBytes == 0L }
    }.collectAsStateWithLifecycle(initialValue = viewModel.move.value)
    val optimization by remember(viewModel) {
        viewModel.optimization.throttleProgress { a, b -> a == null || b == null || b.progress == null || a.cancellable != b.cancellable }
    }.collectAsStateWithLifecycle(initialValue = viewModel.optimization.value)

    val keywordRuleIds = remember(seriesRules) { seriesRules.filter { it.matchKeyword }.map { it.id }.toSet() }
    val showPlaylist = playlistNames.size > 1
    fun playlistOf(sourceId: String): String? = playlistNames[sourceId]
    fun withPlaylist(channelName: String, sourceId: String): String =
        if (showPlaylist) listOfNotNull(channelName, playlistOf(sourceId)).joinToString(" · ") else channelName
    fun minLabel(m: Int): String = if (m <= 0) "Off" else "$m min"

    var resumeTick by remember { mutableStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumeTick++ }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(Unit) { viewModel.refreshRecordingTitles() }
    // Looked up again when a recording appears, goes or finishes, not on every size update.
    val recordingKeys = remember(recordings) { recordings.map { Triple(it.id, it.isRecording, it.title) } }
    LaunchedEffect(recordingKeys) { viewModel.loadPosters(recordings); viewModel.loadArt(recordings); viewModel.loadAbout(recordings); viewModel.loadEpisodeNames(recordings) }
    LaunchedEffect(schedules, seriesRules, repeatRules) {
        viewModel.loadTitlePosters(
            schedules.map { RecordingsViewModel.TitleAsk(it.title, it.channel.name, !it.episode.isNullOrBlank()) } +
                seriesRules.filterNot { it.matchKeyword }.map { RecordingsViewModel.TitleAsk(it.title, it.channel.name, series = true) } +
                repeatRules.map { RecordingsViewModel.TitleAsk(it.title, it.channel.name) }
        )
    }

    val now = remember(recordings) { recordings.filter { it.isRecording } }
    val done = remember(recordings) { recordings.filter { !it.isRecording } }
    val entries = remember(done, posters) { groupRecorded(done, posters) }

    val throttledMoving = moving
    val throttledOpt = optimization
    var showOptimization by remember(optimization) { mutableStateOf(true) }
    LaunchedEffect(optimization) {
        val shown = optimization
        if (shown?.cancellable == false) {
            kotlinx.coroutines.delay(10_000)
            showOptimization = false
            viewModel.recorder.dismissOptimization(shown)
        }
    }

    var pickedTab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(-1) }
    val hasSeries = seriesRules.isNotEmpty() || repeatRules.isNotEmpty()
    val tab = if (pickedTab >= 0) pickedTab else when {
        recordings.isNotEmpty() -> TAB_RECORDED
        schedules.isNotEmpty() -> TAB_SCHEDULED
        hasSeries -> TAB_SERIES
        else -> TAB_RECORDED
    }

    var openShowKey by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var launchedShowKey by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var lastOpenedShowKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { RecordingsLaunch.takeShow()?.let { openShowKey = it; launchedShowKey = it } }
    val openShow = entries.firstOrNull { it.key == openShowKey } as? RecordedShow

    var menuFor by remember { mutableStateOf<LiveTvRecording?>(null) }
    var menuForShow by remember { mutableStateOf<RecordedShow?>(null) }
    var scheduleMenu by remember { mutableStateOf<RecordingSchedule?>(null) }
    var seriesMenu by remember { mutableStateOf<SeriesRule?>(null) }
    var seriesKeepMenu by remember { mutableStateOf<SeriesRule?>(null) }
    var seriesBackupMenu by remember { mutableStateOf<String?>(null) }
    var seriesPadMenu by remember { mutableStateOf<Pair<SeriesRule, String>?>(null) }
    var repeatMenu by remember { mutableStateOf<RepeatRule?>(null) }
    var renameFor by remember { mutableStateOf<LiveTvRecording?>(null) }
    var fixMatchFor by remember { mutableStateOf<Pair<String, Boolean?>?>(null) }
    var confirmDelete by remember { mutableStateOf<LiveTvRecording?>(null) }
    var confirmDeleteShow by remember { mutableStateOf<RecordedShow?>(null) }
    var infoFor by remember { mutableStateOf<LiveTvRecording?>(null) }
    var movePick by remember { mutableStateOf<List<LiveTvRecording>?>(null) }
    var pickingChannel by remember { mutableStateOf(false) }
    var manualFor by remember { mutableStateOf<com.nuvio.tv.livetv.model.LiveChannel?>(null) }

    val overlayOpen = openShow != null || menuFor != null || menuForShow != null || scheduleMenu != null ||
        seriesMenu != null || seriesKeepMenu != null || seriesBackupMenu != null || seriesPadMenu != null ||
        repeatMenu != null || renameFor != null || fixMatchFor != null || confirmDelete != null ||
        confirmDeleteShow != null || infoFor != null || movePick != null || pickingChannel || manualFor != null

    val settingsBtnReq = remember { FocusRequester() }
    val newBtnReq = remember { FocusRequester() }
    val stateBtnReq = remember { FocusRequester() }
    val tabReqs = remember { List(3) { FocusRequester() } }
    val rowReqs = remember { mutableStateMapOf<String, FocusRequester>() }
    val listState = rememberLazyListState()
    var pendingFocusKey by remember { mutableStateOf<String?>(null) }
    var menuReturnKey by remember { mutableStateOf<String?>(null) }
    var focusedSchedule by remember { mutableStateOf<RecordingSchedule?>(null) }

    val timeFmt = remember(use24h) { SimpleDateFormat(if (use24h) "HH:mm" else "h:mm a", Locale.getDefault()) }
    val recordedRows = remember(now, entries, resumeTick, posters, titlePosters) {
        val liveRows = now.map { rec ->
            RecordingRowUi(
                key = "rec:${rec.id}",
                title = rec.title + (rec.episode?.let { " · $it" } ?: ""),
                subtitle = listOfNotNull("Recording now", rec.channelName, durationLabel(rec.durationSec).takeIf { rec.durationSec > 0 }).joinToString(" · "),
                trailing = null, isRecording = true, isFailed = false, isShow = false, entry = rec,
                poster = posters[rec.id]?.takeIf(String::isNotBlank) ?: titlePosters[posterKey(rec.title)]?.takeIf(String::isNotBlank),
                channelLogo = rec.channelLogo?.takeIf(String::isNotBlank)
            )
        }
        val shows = entries.filterIsInstance<RecordedShow>().map { show ->
            val totalBytes = show.episodes.sumOf { it.sizeBytes }
            val latestMs = show.episodes.maxOfOrNull { it.programStartMs.takeIf { ms -> ms > 0 } ?: it.startedAtMs } ?: 0L
            RecordingRowUi(
                key = show.key, title = show.title,
                subtitle = listOfNotNull("${show.episodes.size} episodes", latestMs.takeIf { it > 0 }?.let { shortDayLabel(it) }).joinToString(" · "),
                trailing = sizeLabel(totalBytes), isRecording = false, isFailed = false, isShow = true, entry = show,
                poster = show.episodes.firstNotNullOfOrNull { posters[it.id]?.takeIf(String::isNotBlank) } ?: titlePosters[posterKey(show.title)]?.takeIf(String::isNotBlank),
                channelLogo = show.episodes.firstNotNullOfOrNull { it.channelLogo?.takeIf(String::isNotBlank) }
            )
        }
        val singles = entries.filterIsInstance<SingleRecording>().map { s ->
            val rec = s.rec
            val failed = rec.status == RecordingStatus.FAILED
            val watched = viewModel.isWatched(rec)
            val sub = if (failed) rec.problem ?: "Couldn't be recorded" else listOfNotNull(
                shortDayLabel(rec.programStartMs.takeIf { it > 0 } ?: rec.startedAtMs),
                durationLabel(rec.durationSec).takeIf { rec.durationSec > 0 },
                if (watched) "Watched" else null
            ).joinToString(" · ")
            RecordingRowUi(
                key = s.key, title = rec.title + (rec.episode?.let { " · $it" } ?: ""),
                subtitle = sub, trailing = if (failed) null else sizeLabel(rec.sizeBytes),
                isRecording = false, isFailed = failed, isShow = false, entry = rec,
                poster = posters[rec.id]?.takeIf(String::isNotBlank) ?: titlePosters[posterKey(rec.title)]?.takeIf(String::isNotBlank),
                channelLogo = rec.channelLogo?.takeIf(String::isNotBlank)
            )
        }
        liveRows + shows + singles
    }

    val scheduledRows = remember(now, schedules, repeatRules, playlistNames, use24h, posters, titlePosters) {
        val liveItems = now.map { rec ->
            RecordingRowUi(
                key = "rec:${rec.id}",
                title = rec.title + (rec.episode?.let { " · $it" } ?: ""),
                subtitle = listOfNotNull(withPlaylist(rec.channelName, rec.channelKey.substringBefore('|')), durationLabel(rec.durationSec).takeIf { rec.durationSec > 0 }).joinToString(" · "),
                trailing = "Once", isRecording = true, isFailed = false, isShow = false, entry = rec,
                poster = posters[rec.id]?.takeIf(String::isNotBlank) ?: titlePosters[posterKey(rec.title)]?.takeIf(String::isNotBlank),
                channelLogo = rec.channelLogo?.takeIf(String::isNotBlank)
            )
        }
        val upcoming = schedules.sortedBy { it.startMs }.map { s ->
            val matchRepeat = repeatRules.firstOrNull {
                it.channel.sourceId == s.channel.sourceId && posterKey(it.title) == posterKey(s.title)
            }
            val repeatLabel = when {
                matchRepeat != null && matchRepeat.days.size == 1 -> "Repeats weekly"
                matchRepeat != null || s.seriesId != null -> "Repeats"
                else -> "Once"
            }
            RecordingRowUi(
                key = "sch:${s.id}", title = s.title + (s.episode?.let { " · $it" } ?: ""),
                subtitle = listOfNotNull(
                    shortDayLabel(s.startMs) + ", " + timeFmt.format(Date(s.startMs)) + " – " + timeFmt.format(Date(s.stopMs)),
                    withPlaylist(s.channel.name, s.channel.sourceId)
                ).joinToString(" · "),
                trailing = repeatLabel, isRecording = false, isFailed = false, isShow = false, entry = s,
                poster = titlePosters[posterKey(s.title)]?.takeIf(String::isNotBlank),
                channelLogo = s.channel.logo?.takeIf(String::isNotBlank)
            )
        }
        liveItems + upcoming
    }

    val seriesRows = remember(seriesRules, repeatRules, playlistNames, use24h, titlePosters) {
        val rules = seriesRules.map { r ->
            val mode = when {
                r.matchKeyword -> context.getString(R.string.iptv_keyword_recording_rule)
                r.newOnly -> "New episodes"
                else -> "All episodes"
            }
            val keep = if (r.keepLast > 0) "Keep last ${r.keepLast}" else "Keep all"
            RecordingRowUi(
                key = "ser:${r.id}", title = r.title,
                subtitle = listOf(mode, keep, withPlaylist(r.channel.name, r.channel.sourceId)).joinToString(" · "),
                trailing = null, isRecording = false, isFailed = false, isShow = false, entry = r,
                poster = if (r.matchKeyword) null else titlePosters[posterKey(r.title)]?.takeIf(String::isNotBlank),
                channelLogo = r.channel.logo?.takeIf(String::isNotBlank)
            )
        }
        val reps = repeatRules.map { r ->
            RecordingRowUi(
                key = "rep:${r.id}", title = r.title,
                subtitle = RepeatRule.daysLabel(r.days) + " · " + repeatTime(r.minuteOfDay, use24h) + " · " + withPlaylist(r.channel.name, r.channel.sourceId),
                trailing = if (r.days.size == 1) "Weekly" else "Repeats",
                isRecording = false, isFailed = false, isShow = false, entry = r,
                poster = titlePosters[posterKey(r.title)]?.takeIf(String::isNotBlank),
                channelLogo = r.channel.logo?.takeIf(String::isNotBlank)
            )
        }
        rules + reps
    }

    val currentRows = when (tab) {
        TAB_RECORDED -> recordedRows
        TAB_SCHEDULED -> scheduledRows
        else -> seriesRows
    }
    val currentKeys = remember(currentRows) { currentRows.map { it.key } }
    val allEmpty = recordings.isEmpty() && schedules.isEmpty() && !hasSeries
    val listStateKind = resolveSurfaceListState(isLoading = isLoading, hasError = hasError, isEmpty = currentRows.isEmpty())
    LaunchedEffect(tab) { runCatching { listState.scrollToItem(0) } }

    LaunchedEffect(currentKeys) { rowReqs.keys.retainAll(currentKeys.toSet()) }
    LaunchedEffect(pendingFocusKey, currentKeys, tab, listStateKind) {
        val target = pendingFocusKey ?: return@LaunchedEffect
        if (overlayOpen) return@LaunchedEffect
        val idx = currentKeys.indexOf(target)
        if (idx >= 0) {
            runCatching { listState.scrollToItem(idx) }
            kotlinx.coroutines.delay(40)
            runCatching { rowReqs[target]?.requestFocus() }
        } else {
            runCatching {
                when {
                    currentKeys.isNotEmpty() -> rowReqs[currentKeys.first()]?.requestFocus()
                    allEmpty -> newBtnReq.requestFocus()
                    else -> tabReqs[tab].requestFocus()
                }
            }
        }
        pendingFocusKey = null
    }

    var initialFocusDone by remember { mutableStateOf(false) }
    LaunchedEffect(listStateKind, currentKeys.isNotEmpty(), openShowKey) {
        if (initialFocusDone || overlayOpen) return@LaunchedEffect
        kotlinx.coroutines.delay(60)
        runCatching {
            when (listStateKind) {
                SurfaceListState.ERROR -> stateBtnReq.requestFocus()
                SurfaceListState.EMPTY -> if (allEmpty || tab == TAB_RECORDED) newBtnReq.requestFocus() else tabReqs[tab].requestFocus()
                SurfaceListState.CONTENT -> rowReqs[currentKeys.first()]?.requestFocus()
                SurfaceListState.LOADING -> newBtnReq.requestFocus()
            }
        }
        if (listStateKind != SurfaceListState.LOADING) initialFocusDone = true
    }

    LaunchedEffect(openShowKey) {
        if (openShowKey == null && lastOpenedShowKey != null) {
            pendingFocusKey = lastOpenedShowKey
            lastOpenedShowKey = null
        }
    }

    val bannerState = remember(throttledMoving, throttledOpt, showOptimization) {
        val m = throttledMoving
        val o = throttledOpt
        when {
            m != null -> RecordingsBannerState.Moving(
                text = (if (m.stopping) "Stopping move: " else "Moving ") + m.title + (if (m.count > 1) " (${m.index}/${m.count})" else "") +
                    " · " + sizeLabel(m.doneBytes) + " / " + sizeLabel(m.totalBytes),
                fraction = if (m.totalBytes > 0) (m.doneBytes.toFloat() / m.totalBytes).coerceIn(0f, 1f) else 0f
            )
            showOptimization && o != null -> RecordingsBannerState.Optimizing(
                text = o.title + " · " + o.message + (o.progress?.let { " · $it%" } ?: ""),
                fraction = o.progress?.let { (it / 100f).coerceIn(0f, 1f) }
            )
            else -> RecordingsBannerState.None
        }
    }

    val playNow: (LiveTvRecording) -> Unit = { rec ->
        if (rec.durationSec <= 0) LiveTvNotice.show(
            "\"${rec.title}\" hasn't recorded anything yet" + (rec.problem?.let { ": $it" } ?: ". Give it a few seconds.")
        ) else onPlay(viewModel.playUrl(rec), rec.title, posters[rec.id], rec.id, false)
    }

    fun restoreAfterMenu() {
        val key = menuReturnKey
        menuReturnKey = null
        if (key != null) pendingFocusKey = key
    }

    fun buildRecordedMenuItems(rec: LiveTvRecording, closeMenu: () -> Unit): List<MuiItem> {
        val isOpt = optimization?.id == rec.id && optimization?.cancellable == true
        val resumeAt = viewModel.resume(rec)
        val watched = viewModel.isWatched(rec)
        val isSports = com.nuvio.tv.livetv.data.LiveTvPosterResolver.isSportsRecording(rec.channelName, rec.title)
        val order = recordedMenuOrder(
            RecordedMenuInput(
                isOptimisingAndCancellable = isOpt,
                isFailed = rec.status == RecordingStatus.FAILED,
                hasResumePoint = resumeAt != null,
                isRecording = rec.isRecording,
                fromOtherTv = rec.fromOtherTv,
                isWatched = watched,
                storageChoiceCount = storage.choices.size,
                keepForever = rec.keepForever,
                detectCommercials = liveSettings.detectCommercials,
                isDone = rec.status == RecordingStatus.DONE,
                commercialScanPending = rec.commercialScanPending,
                isSports = isSports
            )
        )
        return order.mapNotNull { id ->
            when (id) {
                RecordedMenuItemId.CANCEL_OPTIMISATION -> MuiItem(context.getString(R.string.iptv_recording_optimization_cancel), icon = Icons.Filled.Close) {
                    closeMenu(); viewModel.recorder.cancelOptimization(rec.id); restoreAfterMenu()
                }
                RecordedMenuItemId.RESUME_OR_PLAY -> MuiItem(if (resumeAt != null) "Resume" else "Play", icon = Icons.Filled.PlayArrow) {
                    closeMenu(); onPlay(viewModel.playUrl(rec), rec.title, posters[rec.id], rec.id, false)
                }
                RecordedMenuItemId.PLAY_FROM_BEGINNING -> MuiItem("Play from Beginning", icon = Icons.Filled.Replay) {
                    closeMenu(); onPlay(viewModel.playUrl(rec), rec.title, posters[rec.id], rec.id, true)
                }
                RecordedMenuItemId.STOP_RECORDING -> MuiItem("Stop Recording", icon = Icons.Filled.Stop) {
                    // Fires immediately with no confirmation (spec binding).
                    closeMenu(); viewModel.stop(rec); restoreAfterMenu()
                }
                RecordedMenuItemId.MARK_WATCHED_OR_UNWATCHED -> MuiItem(if (watched) "Mark as Unwatched" else "Mark as Watched", icon = if (watched) Icons.Filled.VisibilityOff else Icons.Filled.Check) {
                    closeMenu()
                    if (watched) viewModel.markUnwatched(listOf(rec)) else viewModel.markWatched(listOf(rec))
                    resumeTick++
                    restoreAfterMenu()
                }
                RecordedMenuItemId.MOVE_TO -> MuiItem("Move To…", icon = Icons.Filled.Folder) {
                    closeMenu(); movePick = listOf(rec)
                }
                RecordedMenuItemId.KEEP_FOREVER -> MuiItem("Keep Forever", selected = rec.keepForever, icon = Icons.Filled.Star) {
                    closeMenu(); viewModel.setKeepForever(rec, !rec.keepForever); restoreAfterMenu()
                }
                RecordedMenuItemId.INFORMATION -> MuiItem("Information", icon = Icons.Filled.Info) {
                    closeMenu(); infoFor = rec
                }
                RecordedMenuItemId.COMMERCIAL_SCAN -> MuiItem(context.getString(R.string.iptv_dvr_scan_action), icon = Icons.Filled.Search) {
                    closeMenu(); viewModel.requestCommercialScan(rec); restoreAfterMenu()
                }
                RecordedMenuItemId.RENAME -> MuiItem(context.getString(R.string.iptv_rec_rename), icon = Icons.Filled.Edit) {
                    closeMenu(); renameFor = rec
                }
                RecordedMenuItemId.FIX_MATCH -> MuiItem("Fix Match", icon = Icons.Filled.Refresh) {
                    closeMenu(); fixMatchFor = rec.title to (if (rec.episode.isNullOrBlank()) null else true)
                }
                RecordedMenuItemId.DELETE -> MuiItem("Delete", danger = true, icon = Icons.Filled.Delete) {
                    closeMenu(); confirmDelete = rec
                }
                RecordedMenuItemId.DELETE_ALL -> null
            }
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = when {
                                !allEmpty -> tabReqs[tab]
                                listStateKind == SurfaceListState.EMPTY || listStateKind == SurfaceListState.ERROR -> stateBtnReq
                                else -> FocusRequester.Cancel
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        MuiText("Recordings", size = 24, strong = true, maxLines = 1)
                        val free = storage.freeBytes
                        if (free != Long.MAX_VALUE) MuiText("${sizeLabel(free)} free", size = 14, color = Surface2Dim, maxLines = 1)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        MuiPill(
                            text = "Settings", selected = false, height = 36.dp, vector = Icons.Filled.Settings,
                            requester = settingsBtnReq, modifier = Modifier.focusProperties { left = FocusRequester.Cancel },
                            onClick = onOpenSettings
                        )
                        MuiPill(
                            text = "New Recording", selected = allEmpty, height = 36.dp, vector = Icons.Filled.Add,
                            requester = newBtnReq, modifier = Modifier.focusProperties { right = FocusRequester.Cancel },
                            onClick = { pickingChannel = true }
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .focusProperties {
                            enter = { tabReqs[tab] }
                            up = newBtnReq
                            down = when (listStateKind) {
                                SurfaceListState.CONTENT -> FocusRequester.Default
                                SurfaceListState.EMPTY, SurfaceListState.ERROR -> stateBtnReq
                                SurfaceListState.LOADING -> FocusRequester.Cancel
                            }
                        }
                        .focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MuiPill(
                        text = if (done.size + now.size > 0) "Recorded ${done.size + now.size}" else "Recorded",
                        selected = tab == TAB_RECORDED, height = 36.dp, requester = tabReqs[TAB_RECORDED],
                        modifier = Modifier.focusProperties { left = FocusRequester.Cancel },
                        onFocusChange = { if (it && tab != TAB_RECORDED) pickedTab = TAB_RECORDED },
                        onClick = { pickedTab = TAB_RECORDED }
                    )
                    MuiPill(
                        text = if (schedules.isNotEmpty()) "Scheduled ${schedules.size}" else "Scheduled",
                        selected = tab == TAB_SCHEDULED, height = 36.dp, requester = tabReqs[TAB_SCHEDULED],
                        onFocusChange = { if (it && tab != TAB_SCHEDULED) pickedTab = TAB_SCHEDULED },
                        onClick = { pickedTab = TAB_SCHEDULED }
                    )
                    val seriesCount = seriesRules.size + repeatRules.size
                    MuiPill(
                        text = if (seriesCount > 0) "Series $seriesCount" else "Series",
                        selected = tab == TAB_SERIES, height = 36.dp, requester = tabReqs[TAB_SERIES],
                        modifier = Modifier.focusProperties { right = FocusRequester.Cancel },
                        onFocusChange = { if (it && tab != TAB_SERIES) pickedTab = TAB_SERIES },
                        onClick = { pickedTab = TAB_SERIES }
                    )
                }

                when (val b = bannerState) {
                    is RecordingsBannerState.Moving -> MuiSurfaceBanner(text = b.text, fraction = b.fraction)
                    is RecordingsBannerState.Optimizing -> MuiSurfaceBanner(text = b.text, fraction = b.fraction)
                    RecordingsBannerState.None -> Unit
                }

                Box(Modifier.fillMaxWidth().weight(1f)) {
                    when (listStateKind) {
                        SurfaceListState.LOADING -> MuiShimmerList(count = 4)
                        SurfaceListState.ERROR -> MuiSurfaceStateCard(
                            title = "Could not load recordings", buttonLabel = "Retry",
                            buttonRequester = stateBtnReq, onAction = onRetry
                        )
                        SurfaceListState.EMPTY -> MuiSurfaceStateCard(
                            title = when (tab) {
                                TAB_RECORDED -> "No recordings yet"
                                TAB_SCHEDULED -> "Nothing scheduled"
                                else -> "No series rules"
                            },
                            buttonLabel = "New Recording",
                            buttonRequester = stateBtnReq,
                            onAction = { pickingChannel = true }
                        )
                        SurfaceListState.CONTENT -> LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 5.dp, end = 5.dp, top = 5.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed(currentRows, key = { _, row -> row.key }) { index, row ->
                                val req = rowReqs.getOrPut(row.key) { FocusRequester() }
                                val icon = when {
                                    row.isRecording -> Icons.Filled.FiberManualRecord
                                    row.isShow -> Icons.Filled.Folder
                                    row.isFailed -> Icons.Filled.ErrorOutline
                                    tab == TAB_SCHEDULED -> Icons.Filled.Schedule
                                    tab == TAB_SERIES -> Icons.Filled.Repeat
                                    else -> Icons.Filled.PlayArrow
                                }
                                val openMenu = {
                                    menuReturnKey = row.key
                                    when (val e = row.entry) {
                                        is RecordedShow -> menuForShow = e
                                        is LiveTvRecording -> menuFor = e
                                        is RecordingSchedule -> scheduleMenu = e
                                        is SeriesRule -> seriesMenu = e
                                        is RepeatRule -> repeatMenu = e
                                    }
                                }
                                MuiMediaRow(
                                    title = row.title,
                                    subtitle = row.subtitle,
                                    icon = icon,
                                    poster = row.poster,
                                    channelLogo = row.channelLogo,
                                    iconTint = when { row.isRecording -> Mui.Live; row.isFailed -> Surface2Danger; else -> Mui.Text },
                                    subtitleColor = if (row.isFailed) Surface2Danger else Surface2Dim,
                                    trailingText = if (row.isRecording && tab == TAB_SCHEDULED) null else row.trailing,
                                    trailingBadge = if (row.isRecording) ({ Surface2Badge("REC", Mui.Live) }) else null,
                                    requester = req,
                                    modifier = Modifier.focusProperties {
                                        if (index == 0) up = tabReqs[tab]
                                        if (index == currentRows.lastIndex) down = FocusRequester.Cancel
                                    },
                                    onFocusChange = { focused ->
                                        if (focused && tab == TAB_SCHEDULED) focusedSchedule = row.entry as? RecordingSchedule
                                    },
                                    onClick = {
                                        when (val e = row.entry) {
                                            is RecordedShow -> { lastOpenedShowKey = e.key; openShowKey = e.key }
                                            is LiveTvRecording -> if (!row.isFailed) playNow(e) else openMenu()
                                            else -> openMenu()
                                        }
                                    },
                                    onMenu = openMenu
                                )
                            }
                        }
                    }
                }

                if (tab == TAB_SCHEDULED && listStateKind == SurfaceListState.CONTENT) {
                    val s = focusedSchedule ?: (scheduledRows.firstOrNull { it.entry is RecordingSchedule }?.entry as? RecordingSchedule)
                    if (s != null) {
                        val note = when {
                            s.useCatchup -> viewModel.catchupNote(s)
                            s.seriesId in keywordRuleIds && s.nextTryMs > 0L -> context.getString(R.string.iptv_keyword_recording_waiting)
                            else -> playlistOf(s.channel.sourceId)?.let { "Playlist: $it" }
                        }
                        val infoShape = RoundedCornerShape(14.dp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .clip(infoShape)
                                .background(Mui.Card)
                                .then(if (Mui.deepMode) Modifier.border(1.dp, Mui.Line, infoShape) else Modifier)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.Center
                        ) {
                            MuiText(s.title + (s.episode?.let { " · $it" } ?: ""), size = 14, strong = true, maxLines = 1)
                            MuiText(
                                listOfNotNull(withPlaylist(s.channel.name, s.channel.sourceId), dateLabel(s.startMs), note).joinToString(" · "),
                                size = 12, color = Surface2Dim, maxLines = 1
                            )
                        }
                    }
                }

                MuiText("OK: open. Hold OK: options.", size = 13, color = Surface2Dim, maxLines = 1)
            }

            openShow?.let { show ->
                val matchingRule = seriesRules.firstOrNull { posterKey(it.title) == posterKey(show.title) }
                MuiRecordedShowPage(
                    show = show,
                    matchingRule = matchingRule,
                    resumeTick = resumeTick,
                    isWatched = { viewModel.isWatched(it) },
                    onKeepLastClick = { rule -> seriesKeepMenu = rule },
                    posterOf = { rec -> posters[rec.id] ?: titlePosters[posterKey(rec.title)] },
                    onPlay = { playNow(it) },
                    onMenu = { rec -> menuFor = rec },
                    onClose = {
                        val leave = onLeave
                        if (leave != null && openShowKey != null && openShowKey == launchedShowKey) {
                            launchedShowKey = null; leave()
                        } else openShowKey = null
                    }
                )
            }

            // ---- Shipped MuiMenu & MuiConfirmDialog overlays ----

            menuFor?.let { rec ->
                MuiMenu(
                    title = rec.title,
                    subtitle = rec.problem,
                    items = buildRecordedMenuItems(rec) { menuFor = null },
                    onClose = { menuFor = null; restoreAfterMenu() }
                )
            }

            menuForShow?.let { show ->
                val rep = show.episodes.firstOrNull()
                MuiMenu(
                    title = show.title,
                    subtitle = "${show.episodes.size} episodes · ${sizeLabel(show.episodes.sumOf { it.sizeBytes })}",
                    items = buildList {
                        if (rep != null) addAll(buildRecordedMenuItems(rep) { menuForShow = null })
                        add(MuiItem("Delete All", danger = true, icon = Icons.Filled.Delete) { menuForShow = null; confirmDeleteShow = show })
                    },
                    onClose = { menuForShow = null; restoreAfterMenu() }
                )
            }

            scheduleMenu?.let { s ->
                MuiMenu(
                    title = s.title,
                    subtitle = s.channel.name + " · " + dateLabel(s.startMs) +
                        (playlistOf(s.channel.sourceId)?.let { " · $it" } ?: ""),
                    items = scheduledMenuOrder().map { id ->
                        when (id) {
                            ScheduledMenuItemId.CANCEL_RECORDING -> MuiItem("Cancel Recording", icon = Icons.Filled.Close) {
                                pendingFocusKey = nextFocusAfterDelete(currentKeys, "sch:${s.id}")
                                scheduleMenu = null
                                viewModel.scheduler.cancel(s.id)
                            }
                            ScheduledMenuItemId.FIX_MATCH -> MuiItem("Fix Match", icon = Icons.Filled.Refresh) {
                                scheduleMenu = null
                                fixMatchFor = s.title to (if (s.episode.isNullOrBlank()) null else true)
                            }
                            ScheduledMenuItemId.CLOSE -> MuiItem("Close", icon = Icons.Filled.Close) { scheduleMenu = null; restoreAfterMenu() }
                        }
                    },
                    onClose = { scheduleMenu = null; restoreAfterMenu() }
                )
            }

            repeatMenu?.let { r ->
                MuiMenu(
                    title = r.title,
                    subtitle = r.channel.name + " · " + RepeatRule.daysLabel(r.days) + " at " + repeatTime(r.minuteOfDay, use24h),
                    items = repeatMenuOrder().map { id ->
                        when (id) {
                            RepeatMenuItemId.STOP_REPEATING -> MuiItem("Stop Repeating", icon = Icons.Filled.Stop) {
                                pendingFocusKey = nextFocusAfterDelete(currentKeys, "rep:${r.id}")
                                repeatMenu = null
                                viewModel.scheduler.removeRepeat(r.id)
                            }
                            RepeatMenuItemId.CLOSE -> MuiItem("Close", icon = Icons.Filled.Close) { repeatMenu = null; restoreAfterMenu() }
                        }
                    },
                    onClose = { repeatMenu = null; restoreAfterMenu() }
                )
            }

            seriesMenu?.let { r ->
                val stopLabel = if (r.matchKeyword) context.getString(R.string.iptv_keyword_recording_stop) else "Stop Recording Series"
                val keepLabel = if (r.matchKeyword) context.getString(R.string.iptv_keyword_recording_keep) else "Episodes to Keep"
                var backupCopies by remember(r.id) { mutableStateOf<List<SeriesBackupCopy>?>(null) }
                LaunchedEffect(r) { if (!r.matchKeyword) backupCopies = runCatching { viewModel.scheduler.backupCopies(r) }.getOrNull() }
                val usableBackups = backupCopies.orEmpty().filter { it.usable && !it.skipped }
                val backupState = when {
                    r.backupsOff -> context.getString(R.string.iptv_series_backup_off)
                    backupCopies == null -> context.getString(R.string.iptv_series_backup_automatic)
                    usableBackups.isEmpty() -> context.getString(R.string.iptv_series_backup_none)
                    else -> context.getString(R.string.iptv_series_backup_automatic_count, usableBackups.size)
                }
                MuiMenu(
                    title = r.title,
                    subtitle = r.channel.name,
                    items = seriesMenuOrder(r.matchKeyword).map { id ->
                        when (id) {
                            SeriesMenuItemId.STOP_SERIES -> MuiItem(stopLabel, icon = Icons.Filled.Stop) {
                                pendingFocusKey = nextFocusAfterDelete(currentKeys, "ser:${r.id}")
                                seriesMenu = null
                                viewModel.scheduler.removeSeries(r.id)
                            }
                            SeriesMenuItemId.RECORD_MODE -> MuiItem("Record: " + (if (r.newOnly) "New Episodes Only" else "All Episodes"), icon = Icons.Filled.Repeat) {
                                seriesMenu = null; viewModel.scheduler.setNewOnly(r.id, !r.newOnly); restoreAfterMenu()
                            }
                            SeriesMenuItemId.EPISODES_TO_KEEP -> MuiItem("$keepLabel: " + (if (r.keepLast == 0) "All" else "Last ${r.keepLast}"), icon = Icons.Filled.History) {
                                seriesMenu = null; seriesKeepMenu = r
                            }
                            SeriesMenuItemId.START_EARLY -> MuiItem("Start Recording Early: " + (if (r.preMin < 0) "Default (${minLabel(liveSettings.recordPreMinutes)})" else minLabel(r.preMin)), icon = Icons.Filled.Schedule) {
                                seriesMenu = null; seriesPadMenu = r to "pre"
                            }
                            SeriesMenuItemId.KEEP_AFTER -> MuiItem("Keep Recording After: " + (if (r.postMin < 0) "Default (${minLabel(liveSettings.recordPostMinutes)})" else minLabel(r.postMin)), icon = Icons.Filled.Schedule) {
                                seriesMenu = null; seriesPadMenu = r to "post"
                            }
                            SeriesMenuItemId.BACKUP_COPIES -> MuiItem(context.getString(R.string.iptv_series_backup_row, backupState), icon = Icons.Filled.ContentCopy) {
                                seriesMenu = null; seriesBackupMenu = r.id
                            }
                            SeriesMenuItemId.FIX_MATCH -> MuiItem("Fix Match", icon = Icons.Filled.Refresh) {
                                seriesMenu = null; fixMatchFor = r.title to true
                            }
                            SeriesMenuItemId.CLOSE -> MuiItem("Close", icon = Icons.Filled.Close) { seriesMenu = null; restoreAfterMenu() }
                        }
                    },
                    onClose = { seriesMenu = null; restoreAfterMenu() }
                )
            }

            val backupRule = seriesBackupMenu?.let { id -> seriesRules.firstOrNull { it.id == id } }
            if (seriesBackupMenu != null && backupRule == null) LaunchedEffect(seriesBackupMenu) { seriesBackupMenu = null }
            backupRule?.let { r ->
                var copies by remember(r.id) { mutableStateOf<List<SeriesBackupCopy>?>(null) }
                LaunchedEffect(r) { copies = runCatching { viewModel.scheduler.backupCopies(r) }.getOrDefault(emptyList()) }
                MuiMenu(
                    title = context.getString(R.string.iptv_series_backup_title),
                    subtitle = context.getString(R.string.iptv_series_backup_help, r.title, playlistOf(r.channel.sourceId) ?: r.channel.name),
                    items = buildList {
                        add(MuiItem(context.getString(R.string.iptv_series_backup_automatic), selected = !r.backupsOff, icon = Icons.Filled.Check) {
                            viewModel.scheduler.setBackupsOff(r.id, false)
                        })
                        add(MuiItem(context.getString(R.string.iptv_series_backup_off), selected = r.backupsOff, icon = Icons.Filled.VisibilityOff) {
                            viewModel.scheduler.setBackupsOff(r.id, true)
                        })
                        val list = copies
                        if (list != null && list.isEmpty()) add(MuiItem(context.getString(R.string.iptv_series_backup_none_found), icon = Icons.Filled.Info))
                        var n = 0
                        list.orEmpty().forEach { c ->
                            val name = c.channel.name + " · " + c.playlistName
                            if (c.usable) {
                                n++
                                val used = !r.backupsOff && !c.skipped
                                add(MuiItem("$n. $name", selected = used, icon = Icons.Filled.ContentCopy) {
                                    viewModel.scheduler.setBackupUsed(r.id, com.nuvio.tv.livetv.model.ChannelPlacement.baseKeyOf(c.channel.key), !used)
                                })
                            } else {
                                add(MuiItem(context.getString(R.string.iptv_series_backup_no_catchup, name), icon = Icons.Filled.ErrorOutline) {
                                    LiveTvNotice.show(context.getString(R.string.iptv_series_backup_no_catchup_notice))
                                })
                            }
                        }
                        add(MuiItem(context.getString(R.string.iptv_series_backup_close), icon = Icons.Filled.Close) { seriesBackupMenu = null; restoreAfterMenu() })
                    },
                    onClose = { seriesBackupMenu = null; restoreAfterMenu() }
                )
            }

            seriesPadMenu?.let { (r, which) ->
                val pre = which == "pre"
                val current = if (pre) r.preMin else r.postMin
                val default = if (pre) liveSettings.recordPreMinutes else liveSettings.recordPostMinutes
                val choices = if (pre) listOf(0, 1, 2, 5, 10, 15, 30) else listOf(0, 2, 5, 10, 15, 20, 30, 45, 60)
                MuiMenu(
                    title = if (pre) "Start Recording Early" else "Keep Recording After",
                    items = (listOf(-1) + choices).map { m ->
                        MuiItem(if (m < 0) "Default (${minLabel(default)})" else minLabel(m), selected = current == m, icon = Icons.Filled.Schedule) {
                            seriesPadMenu = null
                            if (pre) viewModel.scheduler.setPadding(r.id, m, r.postMin) else viewModel.scheduler.setPadding(r.id, r.preMin, m)
                            restoreAfterMenu()
                        }
                    },
                    onClose = { seriesPadMenu = null; restoreAfterMenu() }
                )
            }

            seriesKeepMenu?.let { r ->
                MuiMenu(
                    title = if (r.matchKeyword) context.getString(R.string.iptv_keyword_recording_keep) else "Episodes to Keep",
                    items = listOf(0, 1, 3, 5, 10).map { n ->
                        val label = when {
                            n != 0 -> "Keep the Last $n"
                            r.matchKeyword -> context.getString(R.string.iptv_keyword_recording_keep_all)
                            else -> "Keep All Episodes"
                        }
                        MuiItem(label, selected = r.keepLast == n, icon = Icons.Filled.History) {
                            seriesKeepMenu = null; viewModel.scheduler.setKeep(r.id, n); restoreAfterMenu()
                        }
                    },
                    onClose = { seriesKeepMenu = null; restoreAfterMenu() }
                )
            }

            if (movePick != null && moving != null) {
                val m = moving!!
                MuiMenu(
                    title = "Moving recordings",
                    subtitle = "\"${m.title}\" · ${sizeLabel(m.doneBytes)} of ${sizeLabel(m.totalBytes)}",
                    items = buildList {
                        if (!m.stopping) add(MuiItem("Stop Moving", icon = Icons.Filled.Stop) { movePick = null; viewModel.stopMove(); restoreAfterMenu() })
                        add(MuiItem("Keep Going", icon = Icons.Filled.PlayArrow) { movePick = null; restoreAfterMenu() })
                    },
                    onClose = { movePick = null; restoreAfterMenu() }
                )
            } else movePick?.let { recs ->
                val places = storage.places.filter { p -> val c = p.choice; c != null && recs.any { storage.idOf(it) != c.id } }
                MuiMenu(
                    title = if (recs.size == 1) "Move \"${recs.first().title}\"" else "Move ${recs.size} recordings",
                    items = places.map { p ->
                        val c = p.choice!!
                        MuiItem(
                            label = p.label,
                            hint = if (!(c.isNetwork && c.totalBytes <= 0)) "${RecordingStorage.sizeLabel(c.freeBytes)} free" else null,
                            icon = Icons.Filled.Storage
                        ) { movePick = null; viewModel.moveTo(recs, c); restoreAfterMenu() }
                    } + listOf(MuiItem("Cancel", icon = Icons.Filled.Close) { movePick = null; restoreAfterMenu() }),
                    onClose = { movePick = null; restoreAfterMenu() }
                )
            }

            infoFor?.let { picked ->
                val rec = recordings.firstOrNull { it.id == picked.id } ?: picked
                MuiRecordingInfoDialog(
                    rec = rec,
                    savedOn = savedOnLabel(storage, rec.dir),
                    playlist = playlistOf(rec.channelKey.substringBefore('|')),
                    about = recordingAbout(rec, about),
                    onDismiss = { infoFor = null; restoreAfterMenu() }
                )
            }

            confirmDelete?.let { rec ->
                MuiConfirmDialog(
                    title = "Delete \"${rec.title}\"?",
                    message = if (rec.isRecording) "It's still recording. This stops it and deletes what's been recorded." else "This can't be undone.",
                    confirmLabel = "Delete",
                    danger = true,
                    onConfirm = {
                        val rowKey = if (rec.isRecording) "rec:${rec.id}" else rec.id
                        pendingFocusKey = nextFocusAfterDelete(currentKeys, rowKey)
                        confirmDelete = null
                        viewModel.delete(rec)
                    },
                    onClose = { confirmDelete = null; restoreAfterMenu() }
                )
            }

            confirmDeleteShow?.let { show ->
                MuiConfirmDialog(
                    title = "Delete all of \"${show.title}\"?",
                    message = "This deletes all ${show.episodes.size} episodes. It can't be undone.",
                    confirmLabel = "Delete All",
                    danger = true,
                    onConfirm = {
                        pendingFocusKey = nextFocusAfterDelete(currentKeys, show.key)
                        confirmDeleteShow = null
                        if (openShowKey == show.key) openShowKey = null
                        show.episodes.forEach { viewModel.delete(it) }
                    },
                    onClose = { confirmDeleteShow = null; restoreAfterMenu() }
                )
            }

            fixMatchFor?.let { (title, series) ->
                val fix = viewModel.fixFor(title)
                com.nuvio.tv.livetv.ui.FixMatchDialog(
                    title = title,
                    initialQuery = fix?.meta?.name ?: com.nuvio.tv.livetv.ui.LiveTvSearchBridge.cleanTitle(title).ifBlank { title },
                    initialSeries = series,
                    scopeNote = "Used for every recording of this show, now and later",
                    hasFix = fix != null,
                    current = com.nuvio.tv.livetv.data.TitleMatchFixes.currentOf(fix),
                    search = { q, kind, year -> viewModel.searchMatches(q, kind, year) },
                    onPick = { c -> fixMatchFor = null; viewModel.setMatch(title, c); restoreAfterMenu() },
                    onReset = { fixMatchFor = null; viewModel.setMatch(title, null); restoreAfterMenu() },
                    onDismiss = { fixMatchFor = null; restoreAfterMenu() }
                )
            }

            renameFor?.let { rec ->
                RecordingRenameDialog(rec, onDismiss = { renameFor = null; restoreAfterMenu() }, onSave = { viewModel.rename(rec, it) })
            }

            if (pickingChannel) ManualRecordingChannelPicker(
                channels = pickerChannels,
                onPick = { ch -> pickingChannel = false; manualFor = ch },
                onDismiss = { pickingChannel = false }
            )

            manualFor?.let { ch ->
                ManualRecordingDialog(
                    channel = ch, use24h = use24h,
                    onSchedule = { title, start, stop, days -> manualFor = null; viewModel.scheduleManual(ch, title, start, stop, days) },
                    onKeyword = { keyword ->
                        viewModel.scheduler.addKeyword(ch, keyword).also { if (it == KeywordRecordingResult.ADDED) pickedTab = TAB_SERIES }
                    },
                    onDismiss = { manualFor = null }
                )
            }
        }
    }
    }
}

@Composable
private fun MuiRecordedShowPage(
    show: RecordedShow,
    matchingRule: SeriesRule?,
    resumeTick: Int,
    isWatched: (LiveTvRecording) -> Boolean,
    posterOf: (LiveTvRecording) -> String? = { null },
    onKeepLastClick: (SeriesRule) -> Unit,
    onPlay: (LiveTvRecording) -> Unit,
    onMenu: (LiveTvRecording) -> Unit,
    onClose: () -> Unit
) {
    BackHandler(onBack = onClose)
    val firstReq = remember { FocusRequester() }
    val totalBytes = remember(show) { show.episodes.sumOf { it.sizeBytes } }
    LaunchedEffect(show.key) { kotlinx.coroutines.delay(60); runCatching { firstReq.requestFocus() } }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Mui.Bg)
            .focusProperties { exit = { FocusRequester.Cancel } }
            .focusGroup()
            .padding(MuiMargin),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                MuiText(show.title, size = 24, strong = true, maxLines = 1)
                MuiText("${show.episodes.size} episodes · ${sizeLabel(totalBytes)}", size = 14, color = Surface2Dim, maxLines = 1)
            }
            if (matchingRule != null) {
                MuiPill(
                    text = if (matchingRule.keepLast > 0) "Keep last ${matchingRule.keepLast}" else "Keep all",
                    selected = false, height = 36.dp, onClick = { onKeepLastClick(matchingRule) }
                )
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(start = 5.dp, end = 5.dp, top = 5.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(show.episodes, key = { _, rec -> rec.id }) { idx, rec ->
                val failed = rec.status == RecordingStatus.FAILED
                val watched = remember(rec.id, resumeTick) { isWatched(rec) }
                MuiMediaRow(
                    poster = posterOf(rec),
                    channelLogo = rec.channelLogo?.takeIf(String::isNotBlank),
                    title = rec.episode?.takeIf { it.isNotBlank() } ?: rec.title,
                    subtitle = if (failed) rec.problem ?: "Couldn't be recorded" else listOfNotNull(
                        shortDayLabel(rec.programStartMs.takeIf { it > 0 } ?: rec.startedAtMs),
                        durationLabel(rec.durationSec).takeIf { rec.durationSec > 0 },
                        if (watched) "Watched" else null
                    ).joinToString(" · "),
                    icon = when {
                        rec.isRecording -> Icons.Filled.FiberManualRecord
                        failed -> Icons.Filled.ErrorOutline
                        watched -> Icons.Filled.Check
                        else -> Icons.Filled.PlayArrow
                    },
                    iconTint = when { rec.isRecording -> Mui.Live; failed -> Surface2Danger; else -> Mui.Text },
                    subtitleColor = if (failed) Surface2Danger else Surface2Dim,
                    trailingText = if (failed) null else sizeLabel(rec.sizeBytes),
                    requester = if (idx == 0) firstReq else null,
                    modifier = if (idx == show.episodes.lastIndex) Modifier.focusProperties { down = FocusRequester.Cancel } else Modifier,
                    onClick = { if (!failed) onPlay(rec) else onMenu(rec) },
                    onMenu = { onMenu(rec) }
                )
            }
        }
        MuiText("OK: play. Hold OK: options. Back: return.", size = 13, color = Surface2Dim, maxLines = 1)
    }
}

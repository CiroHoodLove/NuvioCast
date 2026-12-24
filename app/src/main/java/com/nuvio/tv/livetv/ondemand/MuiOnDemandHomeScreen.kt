package com.nuvio.tv.livetv.ondemand

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.LocalOpenSidebar
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.LocaleCache
import com.nuvio.tv.R
import com.nuvio.tv.core.player.LocalTrailerPlayerPool
import com.nuvio.tv.core.player.TrailerPlayerPool
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.stableKey
import com.nuvio.tv.livetv.mui.Mui
import com.nuvio.tv.livetv.mui.MuiFocusBox
import com.nuvio.tv.livetv.mui.MuiMargin
import com.nuvio.tv.livetv.mui.MuiPill
import com.nuvio.tv.livetv.mui.MuiRoundButton
import com.nuvio.tv.livetv.mui.MuiScale
import com.nuvio.tv.livetv.mui.MuiTheme
import com.nuvio.tv.livetv.mui.MuiText
import com.nuvio.tv.livetv.mui.ShimmerClockHost
import com.nuvio.tv.livetv.mui.muiCard
import com.nuvio.tv.livetv.mui.muiNavPillInset
import com.nuvio.tv.livetv.mui.muiSideKeysInside
import com.nuvio.tv.livetv.mui.muiTopBarInset
import com.nuvio.tv.ui.components.PosterCardDefaults
import com.nuvio.tv.ui.components.PosterCardStyle
import com.nuvio.tv.ui.components.posteroptions.PosterOptionsHost
import com.nuvio.tv.ui.components.posteroptions.PosterOptionsViewModel
import com.nuvio.tv.ui.screens.home.ClassicHomeContent
import com.nuvio.tv.ui.screens.home.GridHomeContent
import com.nuvio.tv.ui.screens.home.GridItem
import com.nuvio.tv.ui.screens.home.HomeRow
import com.nuvio.tv.ui.screens.home.HomeScreenFocusState
import com.nuvio.tv.ui.screens.home.HomeUiState
import com.nuvio.tv.ui.screens.home.ModernCarouselRowBuildCache
import com.nuvio.tv.ui.screens.home.ModernHomeContent
import com.nuvio.tv.ui.screens.home.ModernHomePresentationInput
import com.nuvio.tv.ui.screens.home.ModernHomePresentationState
import com.nuvio.tv.ui.screens.home.buildModernHomePresentation
import com.nuvio.tv.ui.screens.home.contentId
import com.nuvio.tv.ui.screens.home.contentType
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Boards 24–29: On Demand in the Mui style, reusing Nuvio's catalogue layouts
 * ([ClassicHomeContent], [GridHomeContent], [ModernHomeContent]) and wired directly to
 * [OnDemandViewModel] and [NuvioNavHost].
 */
@Composable
fun MuiOnDemandHomeScreen(
    homeSettings: HomeUiState?,
    onOpenDetail: (itemId: String, itemType: String, addonBaseUrl: String?, onDemandUid: String) -> Unit,
    onPlay: (url: String, title: String, type: String, poster: String?, contentId: String, contentName: String, season: Int?, episode: Int?, episodeName: String?) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenDownloads: () -> Unit,
    reserveNavPill: Boolean = false,
    viewModel: OnDemandViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.home.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.loadHome() }
    DisposableEffect(viewModel) { onDispose { viewModel.stopHome() } }


    var showManage by remember { mutableStateOf(false) }
    var manageOpenedFromTopBar by remember { mutableStateOf(false) }
    var lastFocusedCard by remember { mutableStateOf<String?>(null) }
    var cardMenu by remember { mutableStateOf<VodItem?>(null) }
    var fixFor by remember { mutableStateOf<VodItem?>(null) }
    var providerItem by remember { mutableStateOf<VodItem?>(null) }
    var seeAllUid by remember { mutableStateOf<String?>(null) }
    var sortingUid by remember { mutableStateOf<String?>(null) }
    var restoreSortFocusToken by remember { mutableIntStateOf(0) }
    var folderId by remember { mutableStateOf<String?>(null) }
    var opening by remember { mutableStateOf(false) }

    val focusEpoch by viewModel.homeFocusEpoch.collectAsStateWithLifecycle()
    var focusState by remember(viewModel, focusEpoch) { mutableStateOf(viewModel.homeFocusState) }
    var gridFocusState by remember(viewModel, focusEpoch) { mutableStateOf(viewModel.homeGridFocusState) }

    val manageFocus = remember { FocusRequester() }
    val topFocusManager = LocalFocusManager.current
    val topContentFocus = LocalContentFocusRequester.current

    var trailersActive by remember { mutableStateOf(true) }
    val ownPool = remember {
        val entry = EntryPointAccessors.fromApplication(context.applicationContext, OnDemandPlayerEntryPoint::class.java)
        TrailerPlayerPool(
            context.applicationContext,
            entry.playerSettingsDataStore(),
            entry.trailerSettingsDataStore(),
            entry.youTubeExtractor()
        )
    }
    DisposableEffect(ownPool) { onDispose { runCatching { ownPool.release() } } }
    LaunchedEffect(Unit) { OnDemandBackdropGuard.enter() }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    trailersActive = false
                    viewModel.stopTrailers()
                    runCatching { ownPool.yield() }
                    OnDemandBackdropGuard.leave()
                }
                Lifecycle.Event.ON_RESUME -> {
                    runCatching { ownPool.reclaim() }
                    trailersActive = true
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val base = homeSettings ?: HomeUiState()
    var kind by remember { mutableStateOf(OnDemandHomeTab.last) }
    val hasMovies = remember(state.pendingKinds, state.rows) {
        VodKind.MOVIE in state.pendingKinds || state.rows.any { it.type == ContentType.MOVIE }
    }
    val hasSeries = remember(state.pendingKinds, state.rows) {
        VodKind.SERIES in state.pendingKinds || state.rows.any { it.type == ContentType.SERIES }
    }
    val shownKind = when {
        kind == VodKind.SERIES && !hasSeries && hasMovies -> VodKind.MOVIE
        kind == VodKind.MOVIE && !hasMovies && hasSeries -> VodKind.SERIES
        else -> kind
    }
    val wantedType = if (shownKind == VodKind.SERIES) ContentType.SERIES else ContentType.MOVIE

    val tidyOn = state.tidy
    LaunchedEffect(tidyOn) { if (!tidyOn) folderId = null }
    val inFolder = tidyOn && folderId != null
    val folderRowIds = remember(folderId, state.collections) { folderId?.let { viewModel.tidyFolderRows(it) }.orEmpty() }
    LaunchedEffect(folderId, state.collections) {
        val id = folderId ?: return@LaunchedEffect
        if (folderRowIds.isEmpty()) folderId = null else viewModel.openTidyFolderPage(id)
    }

    var folderWaited by remember(folderId) { mutableStateOf(false) }
    LaunchedEffect(folderId) {
        if (folderId != null) {
            delay(6_000)
            folderWaited = true
        }
    }
    val folderHeld = inFolder && !folderWaited && folderRowIds.firstOrNull()?.let { first ->
        state.rows.none { it.catalogId == first } && first !in state.emptyFolders
    } == true
    val rows = remember(state.rows, wantedType, tidyOn, folderRowIds, folderHeld) {
        when {
            folderHeld -> emptyList()
            inFolder -> folderRowIds.mapNotNull { uid -> state.rows.firstOrNull { it.catalogId == uid } }
            tidyOn -> state.rows.filter { TidyIds.isListUid(it.catalogId) }
            else -> state.rows.filter { it.type == wantedType }
        }
    }

    var focusedRowUid by remember { mutableStateOf<String?>(null) }
    val rowFocused: (String?) -> Unit = { key ->
        rows.firstOrNull { it.stableKey() == key }?.catalogId?.let { uid ->
            focusedRowUid = uid
            viewModel.focusHomeRow(uid)
        }
    }
    fun switchTo(k: VodKind) {
        if (k == kind) return
        kind = k
        OnDemandHomeTab.last = k
        focusState = HomeScreenFocusState()
        gridFocusState = HomeScreenFocusState()
        viewModel.homeFocusState = focusState
        viewModel.homeGridFocusState = gridFocusState
        focusedRowUid = null
    }

    val collections = if (tidyOn && !inFolder) state.collections else emptyList()
    var folderFocusState by remember(folderId) { mutableStateOf(HomeScreenFocusState()) }
    var folderGridFocusState by remember(folderId) { mutableStateOf(HomeScreenFocusState()) }
    val folderHero = remember(rows, inFolder) {
        if (!inFolder) emptyList() else rows.flatMap { it.items.take(6) }.filter { !it.background.isNullOrBlank() }.take(8)
    }
    val homeRows = remember(rows, collections) { rows.map { HomeRow.Catalog(it) } + collections.map { HomeRow.CollectionRow(it) } }
    val gridItems = remember(rows, collections, base.homeLayout) {
        if (base.homeLayout != HomeLayout.GRID) emptyList() else buildList {
            rows.forEach { r ->
                add(GridItem.SectionDivider(r.catalogName, r.catalogId, r.addonBaseUrl, r.addonId, r.apiType))
                r.items.forEach { add(GridItem.Content(it, r.addonBaseUrl, r.catalogId, r.catalogName, r.addonId)) }
                if (r.hasMore || r.items.size > 6) add(GridItem.SeeAll(r.catalogId, r.addonId, r.addonBaseUrl, r.apiType))
            }
            collections.forEach { c ->
                add(GridItem.CollectionHeader(c.id, c.title))
                c.folders.forEach { f -> add(GridItem.CollectionFolder(c.id, c.title, c.focusGlowEnabled, f)) }
            }
        }
    }
    val modernCache = remember { ModernCarouselRowBuildCache() }
    val modernPresentation by produceState(ModernHomePresentationState(), rows, collections, base.homeLayout) {
        if (base.homeLayout != HomeLayout.MODERN) return@produceState
        value = withContext(Dispatchers.Default) {
            buildModernHomePresentation(
                input = ModernHomePresentationInput(
                    homeRows = homeRows,
                    catalogRows = rows,
                    continueWatchingItems = emptyList(),
                    upcomingItems = emptyList(),
                    useLandscapePosters = base.modernLandscapePostersEnabled,
                    showCatalogTypeSuffix = false,
                    showFullReleaseDate = base.showFullReleaseDate,
                    showImdbRatings = base.homeImdbRatingsVisibility.showRatings,
                    localeTag = LocaleCache.localeTag
                ),
                cache = modernCache,
                context = context
            )
        }
    }

    val ui = base.copy(
        catalogRows = rows,
        homeRows = homeRows,
        gridItems = gridItems,
        continueWatchingItems = emptyList(),
        upcomingItems = emptyList(),
        heroItems = folderHero,
        heroSectionEnabled = inFolder && base.heroSectionEnabled && folderHero.isNotEmpty(),
        isLoading = state.loading,
        error = null,
        modernHomePresentation = modernPresentation,
        heroEnrichmentEnabled = false,
        focusedPosterBackdropTrailerEnabled = base.focusedPosterBackdropTrailerEnabled && trailersActive,
        catalogAddonNameEnabled = false,
        catalogTypeSuffixEnabled = false
    )
    val posterCardStyle = remember(ui.posterCardWidthDp, ui.posterCardCornerRadiusDp) {
        PosterCardStyle(
            width = ui.posterCardWidthDp.dp,
            height = (ui.posterCardWidthDp * 1.5f).roundToInt().dp,
            cornerRadius = ui.posterCardCornerRadiusDp.dp,
            focusedBorderWidth = PosterCardDefaults.Style.focusedBorderWidth,
            focusedScale = PosterCardDefaults.Style.focusedScale
        )
    }

    val open: (String) -> Unit = { metaId ->
        if (!opening) {
            opening = true
            scope.launch {
                try {
                    when (val t = viewModel.homeTarget(metaId) ?: return@launch) {
                        is OnDemandTarget.Details -> onOpenDetail(t.itemId, t.itemType, t.addonBaseUrl, t.uid)
                        is OnDemandTarget.Provider -> providerItem = t.item
                    }
                } finally {
                    opening = false
                }
            }
        }
    }
    val onNavigateToDetail: (String, String, String) -> Unit = { id, _, _ -> open(id) }

    var adultLockedPrompt by remember { mutableStateOf(false) }
    var adultPin by remember { mutableStateOf(false) }
    var adultPinWrong by remember { mutableStateOf(false) }
    var pendingFolder by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingFolder, state.collections) {
        val id = pendingFolder ?: return@LaunchedEffect
        if (!viewModel.isTidyFolderLocked(id) && viewModel.tidyFolderRows(id).isNotEmpty()) {
            pendingFolder = null
            viewModel.openTidyFolderPage(id)
            folderId = id
        }
    }

    val openFolder: (String, String) -> Unit = { collectionId, id ->
        if (collectionId == TidyIds.GENRES && viewModel.isTidyFolderLocked(id)) {
            adultLockedPrompt = true
        } else if ((collectionId == TidyIds.GENRES || collectionId == TidyIds.DIRECTORS) && viewModel.tidyFolderRows(id).isNotEmpty()) {
            viewModel.openTidyFolderPage(id)
            folderId = id
        }
    }

    var folderMenu by remember { mutableStateOf<String?>(null) }
    val folderLongPress: ((String, String) -> Unit)? = if (!tidyOn) null else { collectionId, id ->
        if ((collectionId == TidyIds.GENRES || collectionId == TidyIds.DIRECTORS) && viewModel.canHideTidyFolder(id)) folderMenu = id
    }
    val onItemFocus: (MetaPreview) -> Unit = {
        lastFocusedCard = it.id
        viewModel.focusHome(it.id, seeAllUid ?: focusedRowUid)
    }
    val homeHeader by viewModel.homeHeader.collectAsStateWithLifecycle()
    val loadMore: (String, String, String) -> Unit = { catalogId, _, _ -> viewModel.loadMoreHome(catalogId) }
    val watchedSets = viewModel.watched.collectAsStateWithLifecycle()
    val isWatched: (MetaPreview) -> Boolean = remember(viewModel) {
        { card: MetaPreview -> viewModel.isWatched(card, watchedSets.value) }
    }

    val posterOptions: PosterOptionsViewModel = hiltViewModel()
    val optionsState by posterOptions.controller.state.collectAsStateWithLifecycle()
    var optionsUid by remember { mutableStateOf<String?>(null) }
    var optionsItem by remember { mutableStateOf<VodItem?>(null) }
    val longPress: (MetaPreview) -> Unit = { card ->
        if (!opening) {
            opening = true
            scope.launch {
                try {
                    val options = viewModel.homeOptions(card.id) ?: return@launch
                    val target = options.details
                    if (target != null) {
                        optionsUid = options.item.uid
                        optionsItem = options.item
                        posterOptions.controller.show(target.first, target.second)
                    } else {
                        providerItem = options.item
                    }
                } finally {
                    opening = false
                }
            }
        }
    }
    val onCatalogLongPress: (MetaPreview, String) -> Unit = { card, _ -> longPress(card) }

    val trailerUrls: Map<String, String> = if (trailersActive) viewModel.trailerUrls else emptyMap()
    val trailerAudioUrls: Map<String, String> = if (trailersActive) viewModel.trailerAudioUrls else emptyMap()
    val requestTrailerById: (String, String, String?, String) -> Unit = { itemId, _, _, _ ->
        if (trailersActive) viewModel.requestTrailer(itemId)
    }
    val requestTrailerForItem: (MetaPreview) -> Unit = { item ->
        if (trailersActive) viewModel.requestTrailer(item.id)
    }

    val anyOverlayOpen = showManage || cardMenu != null || folderMenu != null ||
        fixFor != null || providerItem != null || adultLockedPrompt || adultPin ||
        sortingUid != null || optionsState.target != null
    var wasOverlayOpen by remember { mutableStateOf(false) }
    LaunchedEffect(anyOverlayOpen) {
        if (wasOverlayOpen && !anyOverlayOpen) {
            repeat(2) { withFrameNanos { } }
            when {
                seeAllUid != null -> Unit
                manageOpenedFromTopBar -> {
                    manageOpenedFromTopBar = false
                    runCatching { manageFocus.requestFocus() }
                }
                rows.isNotEmpty() || collections.isNotEmpty() -> runCatching { topContentFocus.requestFocus() }
            }
        }
        wasOverlayOpen = anyOverlayOpen
    }

    var wasInSeeAll by remember { mutableStateOf(false) }
    LaunchedEffect(seeAllUid) {
        if (wasInSeeAll && seeAllUid == null && !anyOverlayOpen) {
            repeat(2) { withFrameNanos { } }
            runCatching { topContentFocus.requestFocus() }
        }
        wasInSeeAll = seeAllUid != null
    }

    val openSidebar = LocalOpenSidebar.current
    val sidebarOpen = LocalSidebarExpanded.current
    BackHandler(enabled = !sidebarOpen && !inFolder && seeAllUid == null && !anyOverlayOpen) { openSidebar() }
    BackHandler(enabled = inFolder && seeAllUid == null && !anyOverlayOpen) { folderId = null }

    MuiTheme {
    CompositionLocalProvider(LocalTrailerPlayerPool provides ownPool) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Mui.Bg)
                .onPreviewKeyEvent { e ->
                    if (!anyOverlayOpen && seeAllUid == null && e.type == KeyEventType.KeyDown && e.key == Key.Menu) {
                        val item = lastFocusedCard?.let { viewModel.homeItem(it) }
                        if (item != null) cardMenu = item else {
                            manageOpenedFromTopBar = false
                            showManage = true
                        }
                        true
                    } else false
                }
        ) {
            val isLoading = (state.loading || (!tidyOn && shownKind in state.pendingKinds) || (tidyOn && state.pendingKinds.isNotEmpty())) &&
                rows.isEmpty() && collections.isEmpty() && seeAllUid == null

            // Shimmer clock only while a loading surface can show (frame loop is not free on this TV).
            val isFolderLoading = inFolder && rows.isEmpty() && seeAllUid == null &&
                !(folderRowIds.isNotEmpty() && folderRowIds.all { it in state.emptyFolders })
            if (isLoading || isFolderLoading || seeAllUid != null) ShimmerClockHost()

            // While a modal overlay is open nothing behind it may take focus.
            Box(Modifier.fillMaxSize().focusProperties { canFocus = !anyOverlayOpen }) {
            when {
                isLoading -> MuiScale { MuiOnDemandLoadingSkeleton() }

                inFolder && rows.isEmpty() && seeAllUid == null -> MuiScale {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (folderRowIds.isNotEmpty() && folderRowIds.all { it in state.emptyFolders }) {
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

                state.error && rows.isEmpty() && collections.isEmpty() && seeAllUid == null -> MuiScale {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        MuiSurfaceStateCard(
                            title = stringResource(R.string.iptv_od_load_failed),
                            actionLabel = stringResource(R.string.iptv_od_retry),
                            onAction = { viewModel.loadHome() },
                            width = 440.dp
                        )
                    }
                }

                rows.isEmpty() && collections.isEmpty() && seeAllUid == null -> MuiScale {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        MuiSurfaceStateCard(
                            title = stringResource(R.string.iptv_od_nothing_yet),
                            message = stringResource(R.string.iptv_od_nothing_yet_hint),
                            actionLabel = stringResource(R.string.iptv_od_refresh),
                            onAction = { viewModel.refreshNow() },
                            width = 440.dp
                        )
                    }
                }

                seeAllUid != null -> {
                    val seeAllRow = state.rows.firstOrNull { it.catalogId == seeAllUid }
                    LaunchedEffect(seeAllUid, seeAllRow?.items?.size) { seeAllUid?.let { viewModel.enrichSeeAll(it) } }
                    val trendSeeAll = seeAllUid?.let { TidyIds.isListUid(it) } == true
                    MuiOnDemandSeeAll(
                        title = seeAllUid?.let { viewModel.tidyFolderTitle(it) },
                        empty = seeAllUid in state.emptyFolders,
                        row = seeAllRow,
                        posterCardStyle = posterCardStyle,
                        showLabels = ui.posterLabelsEnabled,
                        onOpen = { open(it) },
                        onFocus = onItemFocus,
                        onLoadMore = { seeAllUid?.let { viewModel.loadMoreHome(it) } },
                        onBack = { viewModel.stopSeeAll(); seeAllUid = null },
                        sortLabel = seeAllUid?.takeIf { !trendSeeAll }?.let { uid ->
                            sortLabel(state.groups.firstOrNull { it.uid == uid }?.sort ?: viewModel.savedSort(uid))
                                ?: viewModel.defaultSortLabel()
                        },
                        onSort = { sortingUid = seeAllUid },
                        isWatched = isWatched,
                        onLongPress = longPress,
                        sortingOpen = sortingUid != null,
                        restoreSortFocusToken = restoreSortFocusToken
                    )
                }

                else -> {
                    val topClearance = if (!inFolder && ui.homeLayout != HomeLayout.MODERN) 72.dp else 0.dp
                    Box(Modifier.fillMaxSize().padding(top = topClearance)) {
                        key(focusEpoch, folderId) {
                            when (ui.homeLayout) {
                                HomeLayout.CLASSIC -> ClassicHomeContent(
                                    uiState = ui,
                                    posterCardStyle = posterCardStyle,
                                    focusState = if (inFolder) folderFocusState else focusState,
                                    trailerPreviewUrls = trailerUrls,
                                    trailerPreviewAudioUrls = trailerAudioUrls,
                                    onNavigateToDetail = onNavigateToDetail,
                                    onContinueWatchingClick = {},
                                    onContinueWatchingDetails = { item -> onNavigateToDetail(item.contentId(), item.contentType(), "") },
                                    onContinueWatchingStartFromBeginning = {},
                                    onContinueWatchingPlayManually = {},
                                    showContinueWatchingManualPlayOption = false,
                                    onNavigateToCatalogSeeAll = { catalogId, _, _ -> seeAllUid = catalogId },
                                    onNavigateToFolderDetail = openFolder,
                                    onFolderLongPress = folderLongPress,
                                    onRemoveContinueWatching = { _, _, _, _ -> },
                                    isCatalogItemWatched = isWatched,
                                    onCatalogItemLongPress = onCatalogLongPress,
                                    onRequestTrailerPreview = requestTrailerForItem,
                                    onItemFocus = onItemFocus,
                                    catalogSeeAllLabel = stringResource(R.string.iptv_od_see_all),
                                    onSaveFocusState = { vi, vo, rk, ikm, m, ma, ri, ii ->
                                        if (inFolder) {
                                            folderFocusState = folderFocusState.copy(
                                                verticalScrollIndex = vi, verticalScrollOffset = vo, focusedRowKey = rk,
                                                focusedItemKeyByRow = ikm, catalogRowScrollStates = m, catalogRowScrollAnchors = ma,
                                                focusedRowIndex = ri, focusedItemIndex = ii, hasSavedFocus = true
                                            )
                                        } else if (focusEpoch == viewModel.homeFocusEpoch.value) {
                                            focusState = focusState.copy(
                                                verticalScrollIndex = vi, verticalScrollOffset = vo, focusedRowKey = rk,
                                                focusedItemKeyByRow = ikm, catalogRowScrollStates = m, catalogRowScrollAnchors = ma,
                                                focusedRowIndex = ri, focusedItemIndex = ii, hasSavedFocus = true
                                            ).also { viewModel.homeFocusState = it }
                                        }
                                    },
                                    onFocusedRowKeyChanged = rowFocused,
                                    scrollToTopTrigger = 0,
                                    onRequestLazyCatalogLoad = {}
                                )
                                HomeLayout.GRID -> GridHomeContent(
                                    uiState = ui,
                                    gridFocusState = if (inFolder) folderGridFocusState else gridFocusState,
                                    onNavigateToDetail = onNavigateToDetail,
                                    onContinueWatchingClick = {},
                                    onContinueWatchingDetails = { item -> onNavigateToDetail(item.contentId(), item.contentType(), "") },
                                    onContinueWatchingStartFromBeginning = {},
                                    onContinueWatchingPlayManually = {},
                                    showContinueWatchingManualPlayOption = false,
                                    onNavigateToCatalogSeeAll = { catalogId, _, _ -> seeAllUid = catalogId },
                                    onNavigateToFolderDetail = openFolder,
                                    onFolderLongPress = folderLongPress,
                                    onRemoveContinueWatching = { _, _, _, _ -> },
                                    isCatalogItemWatched = isWatched,
                                    onCatalogItemLongPress = onCatalogLongPress,
                                    posterCardStyle = posterCardStyle,
                                    onItemFocus = onItemFocus,
                                    catalogSeeAllLabel = stringResource(R.string.iptv_od_see_all),
                                    stickyTitle = if (inFolder) folderId?.let { viewModel.tidyFolderName(it) } ?: homeHeader else homeHeader,
                                    onSaveGridFocusState = { vi, vo, key ->
                                        if (inFolder) {
                                            folderGridFocusState = folderGridFocusState.copy(verticalScrollIndex = vi, verticalScrollOffset = vo, focusedItemKey = key, hasSavedFocus = true)
                                        } else if (focusEpoch == viewModel.homeFocusEpoch.value) {
                                            gridFocusState = gridFocusState.copy(verticalScrollIndex = vi, verticalScrollOffset = vo, focusedItemKey = key, hasSavedFocus = true)
                                            viewModel.homeGridFocusState = gridFocusState
                                        }
                                    },
                                    onFocusedRowKeyChanged = rowFocused,
                                    scrollToTopTrigger = 0
                                )
                                HomeLayout.MODERN -> ModernHomeContent(
                                    uiState = ui,
                                    modernPresentation = modernPresentation,
                                    focusState = if (inFolder) folderFocusState else focusState,
                                    enrichingItemId = remember { mutableStateOf<String?>(null) },
                                    enrichedPreviews = remember { mutableStateOf(emptyMap<String, MetaPreview>()) },
                                    failedEnrichmentIds = remember { mutableStateOf(emptySet<String>()) },
                                    trailerPreviewUrls = trailerUrls,
                                    trailerPreviewAudioUrls = trailerAudioUrls,
                                    onNavigateToDetail = onNavigateToDetail,
                                    onContinueWatchingClick = {},
                                    onContinueWatchingDetails = { item -> onNavigateToDetail(item.contentId(), item.contentType(), "") },
                                    onContinueWatchingStartFromBeginning = {},
                                    onContinueWatchingPlayManually = {},
                                    showContinueWatchingManualPlayOption = false,
                                    onRequestTrailerPreview = requestTrailerById,
                                    onLoadMoreCatalog = loadMore,
                                    onRemoveContinueWatching = { _, _, _, _ -> },
                                    isCatalogItemWatched = isWatched,
                                    onCatalogItemLongPress = onCatalogLongPress,
                                    onNavigateToFolderDetail = openFolder,
                                    onFolderLongPress = folderLongPress,
                                    onItemFocus = onItemFocus,
                                    onPreloadAdjacentItem = {},
                                    onSaveFocusState = { vi, vo, rk, ikm, m, ma, ri, ii ->
                                        if (inFolder) {
                                            folderFocusState = folderFocusState.copy(
                                                verticalScrollIndex = vi, verticalScrollOffset = vo, focusedRowKey = rk,
                                                focusedItemKeyByRow = ikm, catalogRowScrollStates = m, catalogRowScrollAnchors = ma,
                                                focusedRowIndex = ri, focusedItemIndex = ii, hasSavedFocus = true
                                            )
                                        } else if (focusEpoch == viewModel.homeFocusEpoch.value) {
                                            focusState = focusState.copy(
                                                verticalScrollIndex = vi, verticalScrollOffset = vo, focusedRowKey = rk,
                                                focusedItemKeyByRow = ikm, catalogRowScrollStates = m, catalogRowScrollAnchors = ma,
                                                focusedRowIndex = ri, focusedItemIndex = ii, hasSavedFocus = true
                                            ).also { viewModel.homeFocusState = it }
                                        }
                                    },
                                    onFocusedRowKeyChanged = rowFocused,
                                    scrollToTopTrigger = 0,
                                    onRequestLazyCatalogLoad = {}
                                )
                            }
                        }
                    }
                }
            }

            if (seeAllUid == null && !inFolder) {
                MuiScale {
                    val choices by viewModel.playlistChoices.collectAsStateWithLifecycle()
                    val picked by viewModel.pickedPlaylist.collectAsStateWithLifecycle()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .muiNavPillInset(reserveNavPill, MuiMargin)
                            .muiTopBarInset(reserveNavPill, MuiMargin, 50.dp)
                            .padding(end = MuiMargin)
                            .onPreviewKeyEvent { e ->
                                if (e.type != KeyEventType.KeyDown || e.key != Key.DirectionDown) return@onPreviewKeyEvent false
                                if (topFocusManager.moveFocus(FocusDirection.Down)) true
                                else {
                                    runCatching { topContentFocus.requestFocus() }
                                    true
                                }
                            },
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (choices.count { !it.hidden } > 1) {
                            MuiPlaylistPicker(choices = choices, picked = picked, onPick = { viewModel.pickPlaylist(it) })
                        }
                        MuiPill(
                            text = stringResource(if (tidyOn) R.string.iptv_od_tidy_view_on else R.string.iptv_od_tidy_view_off),
                            selected = tidyOn,
                            vector = Icons.Default.GridView,
                            height = 46.dp,
                            onClick = { viewModel.setTidy(!tidyOn) }
                        )
                        if (hasMovies && hasSeries && !tidyOn) {
                            MuiPill(
                                text = stringResource(R.string.iptv_od_movies),
                                selected = shownKind == VodKind.MOVIE,
                                height = 46.dp,
                                onClick = { switchTo(VodKind.MOVIE) }
                            )
                            MuiPill(
                                text = stringResource(R.string.iptv_od_series),
                                selected = shownKind == VodKind.SERIES,
                                height = 46.dp,
                                onClick = { switchTo(VodKind.SERIES) }
                            )
                        }
                        MuiPill(
                            text = stringResource(R.string.iptv_od_downloads),
                            selected = false,
                            vector = Icons.Default.Download,
                            height = 46.dp,
                            onClick = onOpenDownloads
                        )
                        Spacer(Modifier.weight(1f))
                        MuiRoundButton(
                            vector = Icons.Default.Search,
                            size = 46.dp,
                            onClick = onOpenSearch
                        )
                        MuiPill(
                            text = stringResource(R.string.iptv_od_manage),
                            selected = false,
                            requester = manageFocus,
                            vector = Icons.Default.Tune,
                            height = 46.dp,
                            onClick = {
                                manageOpenedFromTopBar = true
                                showManage = true
                            }
                        )
                    }
                }
            }

            }

            sortingUid?.let { uid ->
                val saved = state.groups.firstOrNull { it.uid == uid }?.sort
                MuiScale {
                    MuiVodSortDrawer(
                        title = state.rows.firstOrNull { it.catalogId == uid }?.catalogName
                            ?.let { stringResource(R.string.iptv_od_sort_title, it) }
                            ?: stringResource(R.string.iptv_od_sort_this_group),
                        current = VodSort.parse(saved)?.first,
                        useDefaultLabel = stringResource(R.string.iptv_od_sort_default, viewModel.defaultSortLabel()),
                        onPick = { picked ->
                            sortingUid = null
                            viewModel.setGroupSort(uid, picked)
                        },
                        onDismiss = {
                            sortingUid = null
                            restoreSortFocusToken++
                        }
                    )
                }
            }

            cardMenu?.let { item ->
                MuiScale {
                    MuiCardActionMenu(
                        title = OnDemandDatabase.displayTitle(item.name),
                        actions = listOf(
                            stringResource(R.string.iptv_od_fix_match) to {
                                cardMenu = null
                                fixFor = item
                            },
                            stringResource(R.string.iptv_od_manage_groups) to {
                                cardMenu = null
                                manageOpenedFromTopBar = false
                                showManage = true
                            }
                        ),
                        onDismiss = { cardMenu = null }
                    )
                }
            }

            folderMenu?.let { id ->
                MuiScale {
                    MuiCardActionMenu(
                        title = viewModel.tidyFolderName(id).orEmpty(),
                        actions = listOf(
                            stringResource(R.string.iptv_od_hide) to {
                                folderMenu = null
                                viewModel.hideTidyFolder(id)
                            },
                            stringResource(R.string.iptv_od_manage_groups) to {
                                folderMenu = null
                                manageOpenedFromTopBar = false
                                showManage = true
                            }
                        ),
                        onDismiss = { folderMenu = null }
                    )
                }
            }

            if (adultLockedPrompt) {
                MuiScale {
                    MuiAdultLockedCard(
                        onUnlock = {
                            adultLockedPrompt = false
                            adultPinWrong = false
                            adultPin = true
                        },
                        onDismiss = { adultLockedPrompt = false }
                    )
                }
            }

            if (adultPin) {
                MuiScale {
                    MuiPinCard(
                        wrong = adultPinWrong,
                        onSubmit = { pin ->
                            if (viewModel.unlockAdult(pin)) {
                                adultPin = false
                                adultPinWrong = false
                                pendingFolder = TidyIds.ADULT_FOLDER
                            } else {
                                adultPinWrong = true
                            }
                        },
                        onDismiss = { adultPin = false }
                    )
                }
            }

            fixFor?.let { item ->
                FixMatchFor(item, viewModel) { fixFor = null }
            }

            if (showManage) {
                val tidySettings = remember { if (tidyOn) viewModel.tidySettings() else null }
                MuiManageVodGroupsPanel(
                    groups = state.groups,
                    defaultSortLabel = viewModel.defaultSortLabel(),
                    tidy = tidySettings,
                    onDone = { edited, tidyHidden ->
                        showManage = false
                        viewModel.saveGroups(edited, tidyHidden)
                    },
                    onReset = {
                        showManage = false
                        viewModel.resetGroups(tidyToo = tidySettings != null)
                    },
                    onDismiss = { showManage = false }
                )
            }

            PosterOptionsHost(
                state = optionsState,
                controller = posterOptions.controller,
                onNavigateToDetail = { id, type, addonBaseUrl ->
                    onOpenDetail(id, type, addonBaseUrl.ifBlank { null }, optionsUid.orEmpty())
                },
                extraLabel = stringResource(R.string.iptv_od_fix_match),
                onExtra = { optionsItem?.let { fixFor = it } }
            )

            providerItem?.let { item ->
                MuiProviderDetailDialog(
                    item = item,
                    viewModel = viewModel,
                    onDismiss = { providerItem = null },
                    onFixMatch = {
                        providerItem = null
                        fixFor = item
                    },
                    onPlay = { url, title, poster, season, episode, episodeName, adult ->
                        providerItem = null
                        onPlay(
                            url,
                            title,
                            if (item.kind == VodKind.SERIES) "series" else "movie",
                            poster,
                            if (adult) "" else VodHomeIds.metaId(item.uid),
                            OnDemandDatabase.displayTitle(item.name),
                            season,
                            episode,
                            episodeName
                        )
                    }
                )
            }
        }
    }
    }
}

@Composable
private fun MuiPlaylistPicker(
    choices: List<OnDemandViewModel.VodPlaylistChoice>,
    picked: String?,
    onPick: (String?) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    val buttonFocus = remember { FocusRequester() }
    val label = choices.firstOrNull { it.id == picked }?.name ?: stringResource(R.string.iptv_od_all_playlists)
    var wasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(open) {
        if (wasOpen && !open) {
            repeat(2) { withFrameNanos { } }
            runCatching { buttonFocus.requestFocus() }
        }
        wasOpen = open
    }

    Box {
        MuiPill(
            text = label,
            selected = false,
            requester = buttonFocus,
            vector = Icons.Default.Folder,
            height = 46.dp,
            onClick = { open = true }
        )
        if (open) {
            val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
            Popup(
                popupPositionProvider = remember(gap) { MuiBelowButton(gap) },
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true)
            ) {
                val first = remember { FocusRequester() }
                LaunchedEffect(Unit) {
                    delay(60)
                    runCatching { first.requestFocus() }
                }
                Column(
                    modifier = Modifier
                        .width(340.dp)
                        .muiCard(20.dp)
                        .muiSideKeysInside()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    MuiText(
                        text = stringResource(R.string.iptv_od_show_from),
                        size = 12,
                        strong = true,
                        color = Mui.Dim,
                        modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 6.dp)
                    )
                    MuiPlaylistChoiceRow(
                        name = stringResource(R.string.iptv_od_all_playlists),
                        detail = null,
                        selected = picked == null,
                        enabled = true,
                        requester = if (picked == null) first else null,
                        onClick = {
                            open = false
                            onPick(null)
                        }
                    )
                    choices.forEach { c ->
                        MuiPlaylistChoiceRow(
                            name = c.name,
                            detail = c.detail,
                            selected = c.id == picked,
                            enabled = !c.hidden,
                            requester = if (c.id == picked) first else null,
                            onClick = {
                                open = false
                                onPick(c.id)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MuiPlaylistChoiceRow(
    name: String,
    detail: String?,
    selected: Boolean,
    enabled: Boolean,
    requester: FocusRequester?,
    onClick: () -> Unit
) {
    MuiFocusBox(
        shape = RoundedCornerShape(12.dp),
        scale = 1.02f,
        requester = requester,
        fill = Mui.Focus,
        onClick = { if (enabled) onClick() }
    ) { focused ->
        val fg = if (!enabled) Mui.Dim.copy(alpha = 0.55f) else Mui.Text
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (focused) Mui.Focus else Mui.Card)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                if (selected) {
                    Icon(Icons.Default.Check, contentDescription = null, tint = Mui.accent, modifier = Modifier.size(18.dp))
                }
            }
            Column(Modifier.weight(1f)) {
                MuiText(name, size = 16, strong = selected, color = fg, maxLines = 1)
                if (detail != null) {
                    MuiText(detail, size = 12, color = Mui.Dim, maxLines = 1)
                }
            }
        }
    }
}

private class MuiBelowButton(private val gapPx: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize
    ): IntOffset {
        val x = anchorBounds.left.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        val y = (anchorBounds.bottom + gapPx).coerceAtMost((windowSize.height - popupContentSize.height).coerceAtLeast(0))
        return IntOffset(x, y)
    }
}

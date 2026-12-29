@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.livetv.mui

import android.graphics.Bitmap
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.stalker.StalkerConfig
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.livetv.crash.AddFromPhoneServer
import com.nuvio.tv.livetv.data.AddonChannels
import com.nuvio.tv.livetv.data.GuideUploads
import com.nuvio.tv.livetv.modern.ModernPrefs
import com.nuvio.tv.livetv.ui.KeepScreenAwake
import com.nuvio.tv.livetv.ui.LiveTvSettingsViewModel
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.brandWordmarkResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

// Locked AMOLED palette per spec-surface6.md (boards 30-32).
private val FirstRunBlack = Color(0xFF000000)
private val FirstRunCard = Color(0xFF242424)
private val FirstRunField = Color(0xFF2D2D2D)
private val FirstRunMuted = Color(0xFF9A9A9A)
private val FirstRunTrack = Color(0xFF444444)
private val FirstRunDanger = Color(0xFFE5534B)
private val FirstRunOk = Color(0xFF3FB950)

private const val PHONE_CONNECT_TIMEOUT_MS = 5 * 60_000L
private const val GUIDE_FOUND_MIN_MS = 1_000L
private const val ENTRY_SHIMMER_MAX_MS = 10_000L
private const val PROGRESS_THROTTLE_MS = 1_000L
private val CHANNEL_COUNT_REGEX = Regex("(\\d[\\d,]*)")

private fun animationsEnabled(context: android.content.Context): Boolean {
    if (!ModernPrefs.animationsOn) return false
    val scale = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f)
    return scale > 0f
}

/**
 * Surface 6 First-run host. Renders on locked #000000 background inside Live TV (Build A)
 * and Sports overlay (Build B). Never navigates away from its origin.
 */
@Composable
internal fun FirstRunHost(
    origin: FirstRunOrigin,
    hasExistingPlaylist: Boolean,
    hasChannels: Boolean,
    onFinished: (FirstRunOrigin) -> Unit,
    settingsViewModel: LiveTvSettingsViewModel = hiltViewModel(),
    tokenPolicy: AddFromPhoneServer.TokenPolicy = AddFromPhoneServer.DEFAULT_TOKEN_POLICY
) {
    val context = LocalContext.current
    val motionOn = remember(context, ModernPrefs.animationsOn) { animationsEnabled(context) }
    val machine = remember(origin, hasExistingPlaylist, tokenPolicy) {
        FirstRunStateMachine(
            origin = origin,
            hasExistingPlaylist = hasExistingPlaylist,
            allowPhoneEditDetails = AddFromPhoneServer.TokenFork.allowsEditDetails(tokenPolicy)
        )
    }
    var uiState by remember(machine) { mutableStateOf(machine.state) }
    val playlists by settingsViewModel.playlists.collectAsStateWithLifecycle()
    val epgSources by settingsViewModel.epgSources.collectAsStateWithLifecycle()
    val status by settingsViewModel.status.collectAsStateWithLifecycle()
    val latestPlaylists by rememberUpdatedState(playlists)
    val latestEpgs by rememberUpdatedState(epgSources)

    // Keep the phone server handle at host scope so Option 1 stays alive through Importing + ImportError.
    var phoneHandle by remember { mutableStateOf<AddFromPhoneServer.Handle?>(null) }
    var phoneRestartTick by remember { mutableIntStateOf(0) }
    var importBaselinePlaylistIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var importBaselineEpgIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var importSawLoading by remember { mutableStateOf(false) }
    var retryBaselinePlaylistUpdatedMs by remember { mutableLongStateOf(0L) }
    var retryBaselineEpgUpdatedMs by remember { mutableLongStateOf(0L) }
    var lastProgressPushMs by remember { mutableStateOf(0L) }
    var activePrompt by remember { mutableStateOf<PromptRequest?>(null) }
    val mainScope = rememberCoroutineScope()

    val validationMessages = remember(context) {
        ValidationMessages(
            playlistMissing = context.getString(R.string.iptv_phone_playlist_missing),
            playlistScheme = context.getString(R.string.iptv_phone_playlist_scheme),
            epgScheme = context.getString(R.string.iptv_phone_epg_scheme),
            serverMissing = context.getString(R.string.iptv_phone_server_missing),
            serverInvalid = context.getString(R.string.iptv_phone_server_invalid),
            credentialsMissing = context.getString(R.string.iptv_phone_credentials_missing),
            inclusionMissing = context.getString(R.string.iptv_phone_inclusion_missing),
            epgMissing = context.getString(R.string.iptv_phone_epg_missing),
            portalInvalid = context.getString(R.string.iptv_settings_enter_the_full_http_or_https_portal_url),
            macInvalid = context.getString(R.string.iptv_settings_enter_the_mac_address_supplied_by_your_provider)
        )
    }

    fun sync() {
        uiState = machine.state
    }

    fun stopPhoneServer() {
        phoneHandle?.stop()
        phoneHandle = null
    }

    // Stop phone server if the entire FirstRunHost leaves composition.
    DisposableEffect(Unit) {
        onDispose { stopPhoneServer() }
    }

    // Finish only closes this host and returns to origin.
    LaunchedEffect(uiState.step) {
        val step = uiState.step
        if (step is FirstRunStep.Finished) {
            stopPhoneServer()
            onFinished(step.origin)
        }
        // Leaving phone session flow stops server (except Option 1 during Importing / ImportError).
        val keepPhoneAlive = step == FirstRunStep.FromPhone ||
            (AddFromPhoneServer.TokenFork.keepSessionAliveAfterAccept(tokenPolicy) &&
                uiState.lastSource == FirstRunSource.PHONE &&
                (step is FirstRunStep.Importing || step is FirstRunStep.ImportError))
        if (!keepPhoneAlive && phoneHandle != null) {
            stopPhoneServer()
        }
    }

    // Keep screen awake during Importing (spec section 5).
    KeepScreenAwake(uiState.step is FirstRunStep.Importing)

    // Track newly-added playlist / EPG ids and observe import progress (throttled max 1/s).
    LaunchedEffect(uiState.step, status.loading, status.message, playlists, epgSources, importSawLoading) {
        val step = uiState.step as? FirstRunStep.Importing ?: return@LaunchedEffect
        val nowMs = android.os.SystemClock.uptimeMillis()
        if (status.loading) importSawLoading = true

        val newPl = playlists.firstOrNull { it.id !in importBaselinePlaylistIds }
        val newEpg = epgSources.firstOrNull { it.id !in importBaselineEpgIds }
        if (newPl != null || newEpg != null) {
            machine.onUpdateAddedIds(
                playlistId = newPl?.id ?: uiState.addedPlaylistId,
                epgId = newEpg?.id ?: uiState.addedEpgId
            )
        }

        if (status.loading || !importSawLoading) {
            val count = newPl?.channelCount?.takeIf { it > 0 }
                ?: status.message?.let { CHANNEL_COUNT_REGEX.find(it)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull() }
                ?: uiState.channelsFound
            val msg = status.message.orEmpty().lowercase(Locale.US)
            val guideStage = when {
                step.isGuide || "guide" in msg || "epg" in msg -> GuideImportStage.READING
                uiState.submittedEpgUrl.isNotBlank() -> GuideImportStage.WAITING
                else -> GuideImportStage.NONE
            }
            val frac = when {
                guideStage == GuideImportStage.READING -> 0.72f
                count > 0 -> 0.45f
                else -> 0.18f
            }
            if (nowMs - lastProgressPushMs >= PROGRESS_THROTTLE_MS || uiState.channelsFound == 0) {
                lastProgressPushMs = nowMs
                machine.onImportProgress(channelsFound = count, guideStage = guideStage, fraction = frac)
                sync()
                phoneHandle?.updateStatus(
                    phase = AddFromPhoneServer.ImportPhase.IMPORTING,
                    message = status.message.orEmpty(),
                    channelsFound = machine.state.channelsFound,
                    guideStage = when (guideStage) {
                        GuideImportStage.WAITING -> context.getString(R.string.first_run_guide_waiting)
                        GuideImportStage.READING -> context.getString(R.string.first_run_guide_reading)
                        else -> ""
                    }
                )
            }
            return@LaunchedEffect
        }

        // Import finished (!status.loading after having seen loading or record saved).
        // Only finish once the new record carries a completion timestamp or an error;
        // otherwise the repository is still writing it and finishing now would jump ahead.
        val finishedRecord = if (step.isGuide) {
            newEpg != null && (newEpg.lastUpdatedMs > retryBaselineEpgUpdatedMs || !newEpg.lastError.isNullOrBlank())
        } else {
            newPl != null && (newPl.lastUpdatedMs > retryBaselinePlaylistUpdatedMs || !newPl.lastError.isNullOrBlank())
        }
        if (!finishedRecord) return@LaunchedEffect
        if (step.isGuide) {
            val epgErr = newEpg?.lastError
            if (!epgErr.isNullOrBlank()) {
                machine.onImportFailed(epgErr)
                sync()
            } else {
                machine.onGuideImportSucceeded()
                sync()
            }
        } else {
            val plErr = newPl?.lastError
            if (!plErr.isNullOrBlank()) {
                machine.onImportFailed(plErr)
                sync()
                phoneHandle?.updateStatus(
                    phase = AddFromPhoneServer.ImportPhase.ERROR,
                    message = plErr,
                    canEdit = AddFromPhoneServer.TokenFork.allowsEditDetails(tokenPolicy)
                )
            } else {
                val ownGuideIds = settingsViewModel.playlistsWithOwnGuide(playlists)
                val hasOwnGuide = newPl != null && newPl.id in ownGuideIds
                val submittedEpg = uiState.submittedEpgUrl
                val matchedEpg = if (submittedEpg.isNotBlank()) epgSources.firstOrNull { it.url == submittedEpg } else newEpg
                val guideErr = matchedEpg?.lastError?.takeIf { it.isNotBlank() }
                val guideCount = when {
                    matchedEpg != null && matchedEpg.programCount > 0 -> matchedEpg.programCount
                    hasOwnGuide -> 1
                    else -> 0
                }
                val isAddon = step.source == FirstRunSource.ADDON || newPl?.isAddon == true
                machine.onPlaylistImportSucceeded(guideListingCount = guideCount, guideError = guideErr, isAddon = isAddon)
                sync()
                phoneHandle?.updateStatus(
                    phase = AddFromPhoneServer.ImportPhase.DONE,
                    message = context.getString(R.string.iptv_settings_done),
                    channelsFound = newPl?.channelCount ?: machine.state.channelsFound
                )
            }
        }
    }

    // Safety fallback if a fast import never flips status.loading=true before saving.
    // On a retry whose record still carries the old error, wait for real loading instead:
    // finishing on the stale error would fail the retry before it begins.
    LaunchedEffect(uiState.step) {
        if (uiState.step is FirstRunStep.Importing) {
            delay(2_500L)
            if (!status.loading && !importSawLoading) {
                val staleError = latestPlaylists.firstOrNull { it.id == uiState.addedPlaylistId }?.lastError?.isNotBlank() == true ||
                    latestEpgs.firstOrNull { it.id == uiState.addedEpgId }?.lastError?.isNotBlank() == true
                if (!staleError) importSawLoading = true
            }
        }
    }

    // Guide found holds ~1s (never <600ms) then enters shimmer screen.
    LaunchedEffect(uiState.step) {
        if (uiState.step == FirstRunStep.GuideFound) {
            delay(GUIDE_FOUND_MIN_MS)
            machine.onGuideFoundComplete()
            sync()
        }
    }

    // Entry shimmer finishes as soon as first rows exist (never waits for guide download).
    // A playlist with zero channels must not shimmer forever: finish after a bounded wait.
    LaunchedEffect(uiState.step, hasChannels) {
        if (uiState.step == FirstRunStep.EntryShimmer) {
            if (hasChannels) {
                machine.onFirstRowsArrived()
                sync()
            } else {
                delay(ENTRY_SHIMMER_MAX_MS)
                if (machine.state.step == FirstRunStep.EntryShimmer) {
                    machine.onFirstRowsArrived()
                    sync()
                }
            }
        }
    }

    fun beginImport(source: FirstRunSource, label: String, values: Map<String, String>, epgUrl: String, action: () -> Unit) {
        importBaselinePlaylistIds = latestPlaylists.mapTo(HashSet()) { it.id }
        importBaselineEpgIds = latestEpgs.mapTo(HashSet()) { it.id }
        importSawLoading = false
        retryBaselinePlaylistUpdatedMs = 0L
        retryBaselineEpgUpdatedMs = 0L
        lastProgressPushMs = 0L
        machine.onSubmitForm(source, label, values, epgUrl)
        sync()
        action()
    }

    fun beginGuideImport(name: String, url: String, ua: String) {
        importBaselineEpgIds = latestEpgs.mapTo(HashSet()) { it.id }
        importSawLoading = false
        retryBaselineEpgUpdatedMs = 0L
        lastProgressPushMs = 0L
        val safeName = name.ifBlank { context.getString(R.string.iptv_settings_guide) }
        machine.onSubmitGuide(safeName, mapOf("name" to safeName, "url" to url, "ua" to ua))
        sync()
        settingsViewModel.addEpg(safeName, url, ua)
    }

    fun cancelActiveImport() {
        val step = uiState.step as? FirstRunStep.Importing ?: return
        if (step.isGuide) {
            uiState.addedEpgId?.let { settingsViewModel.removeEpg(it) }
        } else {
            uiState.addedPlaylistId?.let { settingsViewModel.removePlaylist(it) }
            uiState.addedEpgId?.let { settingsViewModel.removeEpg(it) }
        }
        importSawLoading = false
        machine.onCancelImporting()
        sync()
    }

    // Manage phone server lifecycle while on FromPhone (or kept alive under Option 1).
    val accentArgb = Mui.accent.toArgb()
    val tvName = remember(context) {
        runCatching { Settings.Global.getString(context.contentResolver, "device_name") }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: android.os.Build.MODEL
            ?: context.getString(R.string.iptv_settings_your_tv)
    }
    val phoneTexts = remember(context, tvName) { AddFromPhoneServer.Texts.from(context.resources, tvName) }
    LaunchedEffect(uiState.step, phoneRestartTick) {
        if (uiState.step != FirstRunStep.FromPhone) return@LaunchedEffect
        // Option 1 returning from ImportError: reuse existing handle and reopen submit on same QR.
        val existing = phoneHandle
        if (existing != null && !existing.isStopped && !existing.isLocked) {
            existing.reopenForEdit()
            machine.onPhoneSessionState(PhoneSessionUiState.WAITING)
            sync()
            return@LaunchedEffect
        }
        stopPhoneServer()
        // Snapshot the baseline before the server can accept: capturing it in onAccepted
        // races the repository write and can hide the new record from the import tracker.
        importBaselinePlaylistIds = latestPlaylists.mapTo(HashSet()) { it.id }
        importBaselineEpgIds = latestEpgs.mapTo(HashSet()) { it.id }
        GuideUploads.init(context.filesDir)
        val h = AddFromPhoneServer.start(
            texts = phoneTexts,
            accent = String.format(Locale.US, "#%06X", accentArgb and 0xFFFFFF),
            logo = { null },
            tokenPolicy = tokenPolicy,
            onLocked = {
                mainScope.launch {
                    if (machine.state.step == FirstRunStep.FromPhone) {
                        machine.onPhoneSessionState(PhoneSessionUiState.TIMED_OUT)
                        sync()
                    }
                }
            },
            onConnected = {
                mainScope.launch {
                    if (machine.state.step == FirstRunStep.FromPhone) {
                        machine.onPhoneSessionState(PhoneSessionUiState.CONNECTED)
                        sync()
                    }
                }
            },
            onAccepted = { entry ->
                mainScope.launch {
                    val src = when (entry.kind) {
                        "xtream" -> FirstRunSource.XTREAM
                        "stalker" -> FirstRunSource.STALKER
                        else -> FirstRunSource.M3U
                    }
                    importSawLoading = false
                    lastProgressPushMs = 0L
                    machine.onPhoneAccepted(src, entry.name.ifBlank { context.getString(R.string.iptv_settings_playlist) }, entry.epgUrl)
                    sync()
                }
            },
            onEntry = { e ->
                when (e.kind) {
                    "xtream" -> {
                        val name = e.name.ifBlank { "Xtream" }
                        settingsViewModel.addXtream(name, e.server, e.username, e.password, importVod = e.includeVod, importLive = e.includeLive, epgUrl = e.epgUrl)
                        name
                    }
                    "stalker" -> {
                        val name = e.name.ifBlank { "Stalker portal" }
                        val cfg = e.stalker ?: error("no portal")
                        settingsViewModel.addStalker(name, cfg, importVod = e.includeVod, importLive = e.includeLive, epgUrl = e.epgUrl)
                        name
                    }
                    "epg" -> {
                        val name = e.name.ifBlank { "EPG" }
                        settingsViewModel.addEpg(name, e.url, e.userAgent)
                        name
                    }
                    "epgfile" -> {
                        val name = e.name.ifBlank { "EPG" }
                        val same = settingsViewModel.epgSources.value.firstOrNull {
                            GuideUploads.isUpload(it.url) && it.name.equals(name, ignoreCase = true)
                        }
                        if (same != null) settingsViewModel.saveEpg(same.copy(url = e.url, lastError = null))
                        else settingsViewModel.addEpg(name, e.url)
                        name
                    }
                    else -> {
                        val name = e.name.ifBlank { context.getString(R.string.iptv_settings_playlist) }
                        settingsViewModel.addPlaylist(name, e.url, e.userAgent, epgUrl = e.epgUrl, importVod = e.includeVod)
                        name
                    }
                }
            }
        )
        phoneHandle = h
        if (h == null) {
            machine.onPhoneSessionState(PhoneSessionUiState.NO_NETWORK)
            sync()
        } else {
            machine.onPhoneSessionState(PhoneSessionUiState.WAITING)
            sync()
            delay(PHONE_CONNECT_TIMEOUT_MS)
            if (machine.state.step == FirstRunStep.FromPhone && machine.state.phoneSessionState == PhoneSessionUiState.WAITING) {
                stopPhoneServer()
                machine.onPhoneSessionState(PhoneSessionUiState.TIMED_OUT)
                sync()
            }
        }
    }

    // One Back layer at a time; never dismiss both prompt and screen together.
    // The phone token dies when the app leaves the foreground (spec lifecycle rule).
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP && machine.state.step == FirstRunStep.FromPhone) {
                stopPhoneServer()
                machine.onPhoneSessionState(PhoneSessionUiState.TIMED_OUT)
                sync()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    BackHandler(enabled = activePrompt != null || uiState.step != FirstRunStep.Welcome) {
        if (activePrompt != null) {
            activePrompt?.onCancel?.invoke()
            activePrompt = null
        } else if (uiState.step is FirstRunStep.Importing) {
            cancelActiveImport()
        } else {
            machine.onBack()
            sync()
        }
    }

    // Locked #000000 background across every step (boards 30-32).
    Box(
        Modifier
            .fillMaxSize()
            .background(FirstRunBlack)
            .muiSideKeysContained()
            .muiHoldLeftStopsAtEdge()
    ) {
        if (uiState.step != FirstRunStep.EntryShimmer) {
            FirstRunStepBadgesSlot(
                step = uiState.step,
                modifier = Modifier.align(Alignment.TopStart)
            )
        }

        AnimatedContent(
            targetState = uiState.step,
            transitionSpec = {
                if (!motionOn) EnterTransition.None togetherWith ExitTransition.None
                else EnterTransition.None togetherWith fadeOut(tween(200))
            },
            label = "firstRunStep"
        ) { step ->
            FirstRunEnter(motionOn = motionOn) {
                when (step) {
                    FirstRunStep.Welcome -> WelcomeStep(onGetStarted = { machine.onGetStarted(); sync() })
                    FirstRunStep.SourceChoice -> SourceChoiceStep(
                        initialSource = uiState.lastSource,
                        onPick = { src -> machine.onSelectSource(src); sync() }
                    )
                    is FirstRunStep.Form -> when (step.source) {
                        FirstRunSource.M3U -> M3uFormStep(
                            initialValues = uiState.lastFormValues,
                            messages = validationMessages,
                            onPrompt = { activePrompt = it },
                            onCancel = { machine.onBack(); sync() },
                            onSave = { name, url, epg, ua, vod ->
                                beginImport(
                                    FirstRunSource.M3U,
                                    name.ifBlank { context.getString(R.string.iptv_settings_playlist) },
                                    mapOf("name" to name, "url" to url, "epg" to epg, "ua" to ua),
                                    epg
                                ) {
                                    settingsViewModel.addPlaylist(
                                        name.ifBlank { context.getString(R.string.iptv_settings_playlist) },
                                        url, ua, epgUrl = epg, importVod = vod
                                    )
                                }
                            }
                        )
                        FirstRunSource.XTREAM -> XtreamFormStep(
                            initialValues = uiState.lastFormValues,
                            messages = validationMessages,
                            onPrompt = { activePrompt = it },
                            onCancel = { machine.onBack(); sync() },
                            onSave = { name, server, user, pass, epg, live, vod ->
                                beginImport(
                                    FirstRunSource.XTREAM,
                                    name.ifBlank { "Xtream" },
                                    mapOf("name" to name, "server" to server, "user" to user, "epg" to epg),
                                    epg
                                ) {
                                    settingsViewModel.addXtream(
                                        name.ifBlank { "Xtream" },
                                        server, user, pass,
                                        importVod = vod, importLive = live, epgUrl = epg
                                    )
                                }
                            }
                        )
                        FirstRunSource.STALKER -> StalkerFormStep(
                            initialValues = uiState.lastFormValues,
                            messages = validationMessages,
                            onPrompt = { activePrompt = it },
                            onCancel = { machine.onBack(); sync() },
                            onSave = { name, config, epg, guide, live, vod ->
                                beginImport(
                                    FirstRunSource.STALKER,
                                    name.ifBlank { "Stalker portal" },
                                    mapOf("name" to name, "portal" to config.portalUrl, "mac" to config.mac, "epg" to epg),
                                    epg
                                ) {
                                    settingsViewModel.addStalker(
                                        name.ifBlank { "Stalker portal" },
                                        config,
                                        importVod = vod, importLive = live, useEmbeddedEpg = guide, epgUrl = epg
                                    )
                                }
                            }
                        )
                        FirstRunSource.ADDON -> if (BuildConfig.IS_IPTV_ONLY) {
                            LaunchedEffect(Unit) {
                                machine.onBack()
                                sync()
                            }
                        } else {
                            AddonListStep(
                                settingsViewModel = settingsViewModel,
                                onCancel = { machine.onBack(); sync() },
                                onPick = { choice ->
                                    beginImport(FirstRunSource.ADDON, choice.listName, mapOf("name" to choice.listName), "") {
                                        settingsViewModel.addAddonList(choice)
                                    }
                                }
                            )
                        }
                        FirstRunSource.PHONE -> Unit
                    }
                    FirstRunStep.FromPhone -> FromPhoneStep(
                        qrUrl = phoneHandle?.url,
                        displayAddress = phoneHandle?.displayAddress,
                        sessionState = uiState.phoneSessionState,
                        onShowCodeAgain = { phoneRestartTick++ },
                        onBack = { stopPhoneServer(); machine.onBack(); sync() }
                    )
                    is FirstRunStep.Importing -> ImportingStep(
                        title = if (step.isGuide) context.getString(R.string.iptv_settings_guide) else step.label,
                        channelsFound = uiState.channelsFound,
                        guideStage = uiState.guideStage,
                        fraction = uiState.progressFraction,
                        isGuide = step.isGuide,
                        motionOn = motionOn,
                        onCancel = { cancelActiveImport() }
                    )
                    is FirstRunStep.ImportError -> ImportErrorStep(
                        reason = step.reason,
                        canEditDetails = step.canEditDetails,
                        onRetry = {
                            importSawLoading = false
                            retryBaselinePlaylistUpdatedMs = latestPlaylists.firstOrNull { it.id == uiState.addedPlaylistId }?.lastUpdatedMs ?: 0L
                            retryBaselineEpgUpdatedMs = latestEpgs.firstOrNull { it.id == uiState.addedEpgId }?.lastUpdatedMs ?: 0L
                            machine.onRetry()
                            sync()
                            settingsViewModel.refreshAll()
                        },
                        onEditDetails = { machine.onEditDetails(); sync() },
                        onBack = { machine.onBack(); sync() }
                    )
                    FirstRunStep.GuideFound -> GuideFoundStep(origin = origin)
                    FirstRunStep.GuideStep -> GuideStepScreen(
                        initialValues = uiState.lastFormValues,
                        messages = validationMessages,
                        onPrompt = { activePrompt = it },
                        onAddGuide = { name, url -> beginGuideImport(name, url, "") },
                        onSkip = { machine.onSkipGuide(); sync() }
                    )
                    is FirstRunStep.GuideError -> GuideErrorStep(
                        reason = step.reason,
                        onRetry = {
                            importSawLoading = false
                            retryBaselinePlaylistUpdatedMs = latestPlaylists.firstOrNull { it.id == uiState.addedPlaylistId }?.lastUpdatedMs ?: 0L
                            retryBaselineEpgUpdatedMs = latestEpgs.firstOrNull { it.id == uiState.addedEpgId }?.lastUpdatedMs ?: 0L
                            machine.onRetry()
                            sync()
                            settingsViewModel.refreshAll()
                        },
                        onAddGuide = { machine.onAddGuideFromError(); sync() },
                        onSkip = { machine.onSkipGuide(); sync() }
                    )
                    FirstRunStep.EntryShimmer -> EntryShimmerScreen(motionOn = motionOn)
                    is FirstRunStep.Finished -> Box(Modifier.fillMaxSize().background(FirstRunBlack))
                }
            }
        }

        activePrompt?.let { p ->
            MuiTextPrompt(
                title = p.title,
                initial = p.initial,
                onDone = { text ->
                    activePrompt = null
                    p.onDone(text)
                },
                onClose = {
                    activePrompt = null
                    p.onCancel()
                },
                secret = p.secret
            )
        }
    }
}

private data class PromptRequest(
    val title: String,
    val initial: String,
    val onDone: (String) -> Unit,
    val onCancel: () -> Unit,
    val secret: Boolean = false
)

/** 350ms fade + 10 rise enter motion (alpha + translationY only; disabled when system animations off). */
@Composable
private fun FirstRunEnter(motionOn: Boolean, content: @Composable () -> Unit) {
    var entered by remember { mutableStateOf(!motionOn) }
    LaunchedEffect(motionOn) {
        if (motionOn) {
            withFrameNanos { }
            entered = true
        } else entered = true
    }
    val alpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = if (motionOn) tween(350) else snap(),
        label = "frAlpha"
    )
    val rise by animateFloatAsState(
        targetValue = if (entered) 0f else 10f,
        animationSpec = if (motionOn) tween(350) else snap(),
        label = "frRise"
    )
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                this.alpha = alpha
                translationY = rise * density
            }
    ) { content() }
}

@Composable
private fun FirstRunStepBadgesSlot(
    step: FirstRunStep,
    modifier: Modifier = Modifier
) {
    val startPad = if (BuildConfig.IS_IPTV_ONLY) {
        val remainingPillPx = (NavChrome.pillEndPx.intValue - NavChrome.sidebarInsetPx.intValue).coerceAtLeast(0)
        if (remainingPillPx > 0) maxOf(28.dp, with(LocalDensity.current) { remainingPillPx.toDp() } + 12.dp)
        else 28.dp
    } else {
        28.dp
    }
    StepBadges(
        step = step,
        modifier = modifier.padding(start = startPad, top = 28.dp)
    )
}

/** Two non-focusable step badges at top-left (28,28): 36 high, 16 side padding, 14 text, 18 icons, 8 gap. */
@Composable
private fun StepBadges(step: FirstRunStep, modifier: Modifier = Modifier) {
    val playlistDone = step == FirstRunStep.GuideStep || step is FirstRunStep.GuideError ||
        step == FirstRunStep.GuideFound || (step is FirstRunStep.Importing && step.isGuide)
    val guideActive = step == FirstRunStep.GuideStep || step is FirstRunStep.GuideError ||
        (step is FirstRunStep.Importing && step.isGuide)
    val guideDone = step == FirstRunStep.GuideFound
    Row(
        modifier = modifier.focusProperties { canFocus = FirstRunFocusOrder.BADGES_FOCUSABLE },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StepBadgePill(
            label = stringResource(R.string.iptv_settings_playlist),
            active = !playlistDone,
            done = playlistDone,
            icon = Icons.AutoMirrored.Filled.PlaylistPlay
        )
        StepBadgePill(
            label = stringResource(R.string.iptv_settings_guide),
            active = guideActive,
            done = guideDone,
            icon = Icons.Filled.Link
        )
    }
}

@Composable
private fun StepBadgePill(label: String, active: Boolean, done: Boolean, icon: ImageVector) {
    val bg = if (active) Mui.accent else FirstRunCard
    val fg = when {
        active -> Mui.onAccent
        done -> FirstRunOk
        else -> FirstRunMuted
    }
    Row(
        Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(50))
            .background(bg)
            .padding(horizontal = 16.dp)
            .focusProperties { canFocus = false },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(if (done) Icons.Filled.Check else icon, null, tint = fg, modifier = Modifier.size(18.dp))
        MuiText(label, size = 14, color = fg, strong = active)
    }
}

@Composable
private fun WelcomeStep(onGetStarted: () -> Unit) {
    val req = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { req.requestFocus() }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (BuildConfig.IS_IPTV_ONLY) {
                Image(
                    painter = painterResource(NuvioTheme.currentTheme.brandWordmarkResource),
                    contentDescription = stringResource(R.string.app_name),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .height(96.dp)
                        .widthIn(max = 260.dp)
                        .clip(RoundedCornerShape(18.dp))
                )
            } else {
                Box(
                    Modifier.size(84.dp).clip(RoundedCornerShape(26.dp)).background(FirstRunCard),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Tv, null, tint = Mui.accent, modifier = Modifier.size(40.dp))
                }
            }
            MuiText(stringResource(R.string.first_run_welcome), size = 38, strong = true, color = Mui.Text)
            MuiText(stringResource(R.string.first_run_welcome_line), size = 15, color = FirstRunMuted)
            MuiPill(
                text = stringResource(R.string.first_run_get_started),
                selected = true,
                requester = req,
                height = 36.dp,
                onClick = onGetStarted
            )
        }
    }
}

@Composable
private fun SourceChoiceStep(
    initialSource: FirstRunSource,
    onPick: (FirstRunSource) -> Unit
) {
    val fromPhoneLabel = stringResource(R.string.first_run_from_phone)
    val tiles = remember(fromPhoneLabel) {
        buildList {
            add(Triple(FirstRunSource.M3U, "M3U", Icons.AutoMirrored.Filled.PlaylistPlay))
            add(Triple(FirstRunSource.XTREAM, "Xtream", Icons.Filled.Cloud))
            add(Triple(FirstRunSource.STALKER, "Stalker", Icons.Filled.Router))
            if (!BuildConfig.IS_IPTV_ONLY) {
                add(Triple(FirstRunSource.ADDON, "Addon", Icons.Filled.Extension))
            }
            add(Triple(FirstRunSource.PHONE, fromPhoneLabel, Icons.Filled.PhoneAndroid))
        }
    }
    val reqs = remember(tiles) { tiles.associate { it.first to FocusRequester() } }
    LaunchedEffect(initialSource, tiles) {
        withFrameNanos { }
        val target = if (initialSource in reqs) initialSource else tiles.first().first
        runCatching { reqs.getValue(target).requestFocus() }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            MuiText(stringResource(R.string.first_run_add_playlist), size = 24, strong = true, color = Mui.Text)
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                tiles.forEachIndexed { idx, (source, label, icon) ->
                    MuiFocusBox(
                        requester = reqs.getValue(source),
                        shape = RoundedCornerShape(22.dp),
                        scale = 1.04f,
                        onClick = { onPick(source) },
                        modifier = Modifier.focusProperties {
                            up = FocusRequester.Cancel
                            down = FocusRequester.Cancel
                            if (idx == 0) left = FocusRequester.Cancel
                            if (idx == tiles.lastIndex) right = FocusRequester.Cancel
                        }
                    ) {
                        Column(
                            Modifier
                                .size(width = 150.dp, height = 116.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(FirstRunCard),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(icon, null, tint = Mui.accent, modifier = Modifier.size(30.dp))
                            Spacer(Modifier.height(12.dp))
                            MuiText(label, size = 15, color = Mui.Text)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FormFieldBox(
    label: String,
    value: String,
    hint: String,
    error: String?,
    requester: FocusRequester,
    secret: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        MuiText(label, size = 12, color = FirstRunMuted)
        MuiFocusBox(
            requester = requester,
            shape = RoundedCornerShape(14.dp),
            scale = 1f,
            onClick = onClick
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(FirstRunField)
                    .then(if (error != null) Modifier.border(1.5.dp, FirstRunDanger, RoundedCornerShape(14.dp)) else Modifier)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                val shown = when {
                    value.isEmpty() -> hint
                    secret -> "•".repeat(value.length.coerceAtMost(20))
                    else -> value
                }
                MuiText(shown, size = 15, color = if (value.isEmpty()) FirstRunMuted else Mui.Text)
            }
        }
        if (error != null) {
            MuiText(error, size = 12, color = FirstRunDanger)
        }
    }
}

@Composable
private fun FormToggleRow(
    label: String,
    checked: Boolean,
    requester: FocusRequester,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit
) {
    MuiFocusBox(
        requester = requester,
        shape = RoundedCornerShape(14.dp),
        scale = 1f,
        onClick = onToggle,
        modifier = modifier
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(FirstRunCard)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            MuiText(label, size = 14, color = Mui.Text, modifier = Modifier.weight(1f))
            Box(
                Modifier
                    .size(width = 40.dp, height = 22.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (checked) Mui.accent else FirstRunTrack)
                    .padding(3.dp),
                contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Box(Modifier.size(16.dp).clip(CircleShape).background(if (checked) Mui.onAccent else Mui.Text))
            }
        }
    }
}

@Composable
private fun M3uFormStep(
    initialValues: Map<String, String>,
    messages: ValidationMessages,
    onPrompt: (PromptRequest) -> Unit,
    onCancel: () -> Unit,
    onSave: (name: String, url: String, epg: String, ua: String, vod: Boolean) -> Unit
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(initialValues["name"].orEmpty()) }
    var url by remember { mutableStateOf(initialValues["url"].orEmpty()) }
    var epg by remember { mutableStateOf(initialValues["epg"].orEmpty()) }
    var ua by remember { mutableStateOf(initialValues["ua"].orEmpty()) }
    var includeVod by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<FieldError?>(null) }
    val rName = remember { FocusRequester() }
    val rUrl = remember { FocusRequester() }
    val rEpg = remember { FocusRequester() }
    val rUa = remember { FocusRequester() }
    val rVod = remember { FocusRequester() }
    val rSave = remember { FocusRequester() }
    val rCancel = remember { FocusRequester() }

    fun attemptSave() {
        val normUrl = FirstRunValidation.normalizeHttpUrl(url)
        val normEpg = FirstRunValidation.normalizeHttpUrl(epg)
        val err = FirstRunValidation.validateM3u(normUrl, normEpg, messages)
        error = err
        if (err != null) {
            runCatching { (if (err.fieldKey == "epg") rEpg else rUrl).requestFocus() }
            return
        }
        onSave(name.trim(), normUrl, normEpg, ua.trim(), includeVod)
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { rName.requestFocus() }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 28.dp, end = 28.dp, top = 82.dp, bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MuiText(stringResource(R.string.iptv_settings_add_m3u_playlist), size = 24, strong = true, color = Mui.Text)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FormFieldBox(
                    label = stringResource(R.string.iptv_settings_name),
                    value = name,
                    hint = stringResource(R.string.iptv_settings_my_provider),
                    error = null,
                    requester = rName,
                    modifier = Modifier.weight(1f).focusProperties { up = FocusRequester.Cancel; left = FocusRequester.Cancel; right = rUrl; down = rEpg }
                ) {
                    onPrompt(PromptRequest(context.getString(R.string.iptv_settings_name), name, { name = it; runCatching { rUrl.requestFocus() } }, { runCatching { rName.requestFocus() } }))
                }
                FormFieldBox(
                    label = stringResource(R.string.iptv_settings_playlist_url),
                    value = url,
                    hint = "http://…/playlist.m3u",
                    error = error?.takeIf { it.fieldKey == "url" }?.message,
                    requester = rUrl,
                    modifier = Modifier.weight(1f).focusProperties { up = FocusRequester.Cancel; left = rName; right = FocusRequester.Cancel; down = rUa }
                ) {
                    onPrompt(PromptRequest(context.getString(R.string.iptv_settings_playlist_url), url, { url = it; error = null; runCatching { rEpg.requestFocus() } }, { runCatching { rUrl.requestFocus() } }))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FormFieldBox(
                    label = stringResource(R.string.iptv_settings_guide_link_optional),
                    value = epg,
                    hint = "http://…/epg.xml.gz",
                    error = error?.takeIf { it.fieldKey == "epg" }?.message,
                    requester = rEpg,
                    modifier = Modifier.weight(1f).focusProperties { up = rName; left = FocusRequester.Cancel; right = rUa; down = rVod }
                ) {
                    onPrompt(PromptRequest(context.getString(R.string.iptv_settings_guide_link_optional), epg, { epg = it; error = null; runCatching { rUa.requestFocus() } }, { runCatching { rEpg.requestFocus() } }))
                }
                FormFieldBox(
                    label = stringResource(R.string.iptv_settings_user_agent_optional),
                    value = ua,
                    hint = stringResource(R.string.iptv_settings_leave_empty_for_default),
                    error = null,
                    requester = rUa,
                    modifier = Modifier.weight(1f).focusProperties { up = rUrl; left = rEpg; right = FocusRequester.Cancel; down = rVod }
                ) {
                    onPrompt(PromptRequest(context.getString(R.string.iptv_settings_user_agent_optional), ua, { ua = it; attemptSave() }, { runCatching { rUa.requestFocus() } }))
                }
            }
            FormToggleRow(
                label = stringResource(R.string.iptv_settings_include_movies_series_on_demand),
                checked = includeVod,
                requester = rVod,
                modifier = Modifier.focusProperties { up = rEpg; left = FocusRequester.Cancel; right = FocusRequester.Cancel; down = rSave },
                onToggle = { includeVod = !includeVod }
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MuiPill(
                    text = stringResource(R.string.action_save),
                    selected = true,
                    requester = rSave,
                    height = 42.dp,
                    modifier = Modifier.focusProperties { up = rVod; left = FocusRequester.Cancel; right = rCancel; down = FocusRequester.Cancel },
                    onClick = { attemptSave() }
                )
                MuiPill(
                    text = stringResource(R.string.action_cancel),
                    selected = false,
                    requester = rCancel,
                    height = 42.dp,
                    off = FirstRunCard,
                    modifier = Modifier.focusProperties { up = rVod; left = rSave; right = FocusRequester.Cancel; down = FocusRequester.Cancel },
                    onClick = onCancel
                )
            }
        }
    }
}

@Composable
private fun XtreamFormStep(
    initialValues: Map<String, String>,
    messages: ValidationMessages,
    onPrompt: (PromptRequest) -> Unit,
    onCancel: () -> Unit,
    onSave: (name: String, server: String, user: String, pass: String, epg: String, live: Boolean, vod: Boolean) -> Unit
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(initialValues["name"].orEmpty()) }
    var server by remember { mutableStateOf(initialValues["server"].orEmpty()) }
    var user by remember { mutableStateOf(initialValues["user"].orEmpty()) }
    var pass by remember { mutableStateOf("") }
    var epg by remember { mutableStateOf(initialValues["epg"].orEmpty()) }
    var includeLive by remember { mutableStateOf(true) }
    var includeVod by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<FieldError?>(null) }
    val rName = remember { FocusRequester() }
    val rServer = remember { FocusRequester() }
    val rUser = remember { FocusRequester() }
    val rPass = remember { FocusRequester() }
    val rEpg = remember { FocusRequester() }
    val rLive = remember { FocusRequester() }
    val rVod = remember { FocusRequester() }
    val rSave = remember { FocusRequester() }
    val rCancel = remember { FocusRequester() }

    fun attemptSave() {
        val normServer = FirstRunValidation.normalizeHttpUrl(server)
        val normEpg = FirstRunValidation.normalizeHttpUrl(epg)
        val err = FirstRunValidation.validateXtream(normServer, user.trim(), pass, normEpg, includeLive, includeVod, messages)
        error = err
        if (err != null) {
            val target = when (err.fieldKey) {
                "server" -> rServer
                "user" -> rUser
                    "pass" -> rPass
                "epg" -> rEpg
                else -> rLive
            }
            runCatching { target.requestFocus() }
            return
        }
        onSave(name.trim(), normServer, user.trim(), pass, normEpg, includeLive, includeVod)
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { rName.requestFocus() }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 28.dp, end = 28.dp, top = 82.dp, bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            Modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MuiText(stringResource(R.string.iptv_settings_add_xtream_codes_login_2), size = 24, strong = true, color = Mui.Text)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FormFieldBox(
                    stringResource(R.string.iptv_settings_name), name, stringResource(R.string.iptv_settings_my_provider), null, rName,
                    modifier = Modifier.weight(1f).focusProperties { up = FocusRequester.Cancel; left = FocusRequester.Cancel; right = rServer; down = rUser }
                ) { onPrompt(PromptRequest(context.getString(R.string.iptv_settings_name), name, { name = it; runCatching { rServer.requestFocus() } }, { runCatching { rName.requestFocus() } })) }
                FormFieldBox(
                    stringResource(R.string.iptv_settings_server), server, "host:port", error?.takeIf { it.fieldKey == "server" }?.message, rServer,
                    modifier = Modifier.weight(1f).focusProperties { up = FocusRequester.Cancel; left = rName; right = FocusRequester.Cancel; down = rPass }
                ) { onPrompt(PromptRequest(context.getString(R.string.iptv_settings_server), server, { server = it; error = null; runCatching { rUser.requestFocus() } }, { runCatching { rServer.requestFocus() } })) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FormFieldBox(
                    stringResource(R.string.iptv_settings_username), user, "", error?.takeIf { it.fieldKey == "user" }?.message, rUser,
                    modifier = Modifier.weight(1f).focusProperties { up = rName; left = FocusRequester.Cancel; right = rPass; down = rEpg }
                ) { onPrompt(PromptRequest(context.getString(R.string.iptv_settings_username), user, { user = it; error = null; runCatching { rPass.requestFocus() } }, { runCatching { rUser.requestFocus() } })) }
                FormFieldBox(
                    stringResource(R.string.iptv_settings_password), pass, "", error?.takeIf { it.fieldKey == "pass" }?.message, rPass, secret = true,
                    modifier = Modifier.weight(1f).focusProperties { up = rServer; left = rUser; right = FocusRequester.Cancel; down = rEpg }
                ) { onPrompt(PromptRequest(context.getString(R.string.iptv_settings_password), pass, { pass = it; error = null; runCatching { rEpg.requestFocus() } }, { runCatching { rPass.requestFocus() } }, secret = true)) }
            }
            FormFieldBox(
                stringResource(R.string.iptv_settings_guide_link_optional), epg, "http://…/epg.xml.gz", error?.takeIf { it.fieldKey == "epg" }?.message, rEpg,
                modifier = Modifier.fillMaxWidth().focusProperties { up = rUser; left = FocusRequester.Cancel; right = FocusRequester.Cancel; down = rLive }
            ) { onPrompt(PromptRequest(context.getString(R.string.iptv_settings_guide_link_optional), epg, { epg = it; error = null; attemptSave() }, { runCatching { rEpg.requestFocus() } })) }
            if (error?.fieldKey == "live") MuiText(error!!.message, size = 12, color = FirstRunDanger)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FormToggleRow(stringResource(R.string.iptv_settings_include_tv_channels), includeLive, rLive, Modifier.weight(1f).focusProperties { left = FocusRequester.Cancel; right = rVod; down = rSave }) { includeLive = !includeLive }
                FormToggleRow(stringResource(R.string.iptv_settings_include_movies_series_on_demand), includeVod, rVod, Modifier.weight(1f).focusProperties { left = rLive; right = FocusRequester.Cancel; down = rSave }) { includeVod = !includeVod }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MuiPill(stringResource(R.string.action_save), true, requester = rSave, height = 42.dp, modifier = Modifier.focusProperties { left = FocusRequester.Cancel; right = rCancel; down = FocusRequester.Cancel }, onClick = { attemptSave() })
                MuiPill(stringResource(R.string.action_cancel), false, requester = rCancel, height = 42.dp, off = FirstRunCard, modifier = Modifier.focusProperties { left = rSave; right = FocusRequester.Cancel; down = FocusRequester.Cancel }, onClick = onCancel)
            }
        }
    }
}

@Composable
private fun StalkerFormStep(
    initialValues: Map<String, String>,
    messages: ValidationMessages,
    onPrompt: (PromptRequest) -> Unit,
    onCancel: () -> Unit,
    onSave: (name: String, config: StalkerConfig, epg: String, guide: Boolean, live: Boolean, vod: Boolean) -> Unit
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(initialValues["name"].orEmpty()) }
    var portal by remember { mutableStateOf(initialValues["portal"].orEmpty()) }
    var mac by remember { mutableStateOf(initialValues["mac"].orEmpty()) }
    var epg by remember { mutableStateOf(initialValues["epg"].orEmpty()) }
    var suser by remember { mutableStateOf("") }
    var spass by remember { mutableStateOf("") }
    var serial by remember { mutableStateOf("") }
    var devid by remember { mutableStateOf("") }
    var devid2 by remember { mutableStateOf("") }
    var sig by remember { mutableStateOf("") }
    var tz by remember { mutableStateOf("UTC") }
    var lang by remember { mutableStateOf("en") }
    var showAdvanced by remember { mutableStateOf(false) }
    var guide by remember { mutableStateOf(true) }
    var live by remember { mutableStateOf(true) }
    var vod by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<FieldError?>(null) }

    val rName = remember { FocusRequester() }
    val rPortal = remember { FocusRequester() }
    val rMac = remember { FocusRequester() }
    val rEpg = remember { FocusRequester() }
    val rAdv = remember { FocusRequester() }
    val rSave = remember { FocusRequester() }
    val rCancel = remember { FocusRequester() }
    val rSuser = remember { FocusRequester() }
    val rSpass = remember { FocusRequester() }
    val rSerial = remember { FocusRequester() }
    val rDev1 = remember { FocusRequester() }
    val rDev2 = remember { FocusRequester() }
    val rSig = remember { FocusRequester() }
    val rTz = remember { FocusRequester() }
    val rLang = remember { FocusRequester() }
    val rLive = remember { FocusRequester() }
    val rGuide = remember { FocusRequester() }
    val rVod = remember { FocusRequester() }

    fun attemptSave() {
        val normEpg = FirstRunValidation.normalizeHttpUrl(epg)
        val err = FirstRunValidation.validateStalker(portal.trim(), mac, normEpg, live, vod, messages)
        error = err
        if (err != null) {
            val target = when (err.fieldKey) {
                "portal" -> rPortal
                "mac" -> rMac
                "epg" -> rEpg
                else -> rLive
            }
            runCatching { target.requestFocus() }
            return
        }
        val normMac = FirstRunValidation.normalizeMac(mac) ?: return
        mac = normMac
        val config = StalkerConfig(
            portal.trim(), normMac, suser, spass, serial, devid, devid2, sig,
            tz.ifBlank { "UTC" }, lang.ifBlank { "en" }
        )
        onSave(name.trim(), config, normEpg, guide, live, vod)
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { rName.requestFocus() }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 28.dp, end = 28.dp, top = 82.dp, bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            Modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MuiText(stringResource(R.string.iptv_settings_add_stalker_ministra_portal_2), size = 24, strong = true, color = Mui.Text)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FormFieldBox(stringResource(R.string.iptv_settings_name), name, stringResource(R.string.iptv_settings_my_provider), null, rName, modifier = Modifier.weight(1f).focusProperties { up = FocusRequester.Cancel; left = FocusRequester.Cancel; right = rPortal }) {
                    onPrompt(PromptRequest(context.getString(R.string.iptv_settings_name), name, { name = it; runCatching { rPortal.requestFocus() } }, { runCatching { rName.requestFocus() } }))
                }
                FormFieldBox(stringResource(R.string.iptv_settings_portal_url), portal, "https://…/stalker_portal/c/", error?.takeIf { it.fieldKey == "portal" }?.message, rPortal, modifier = Modifier.weight(1f).focusProperties { up = FocusRequester.Cancel; left = rName; right = FocusRequester.Cancel }) {
                    onPrompt(PromptRequest(context.getString(R.string.iptv_settings_portal_url), portal, { portal = it; error = null; runCatching { rMac.requestFocus() } }, { runCatching { rPortal.requestFocus() } }))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FormFieldBox(stringResource(R.string.iptv_settings_provider_issued_mac_address), mac, "00:00:00:00:00:00", error?.takeIf { it.fieldKey == "mac" }?.message, rMac, modifier = Modifier.weight(1f).focusProperties { left = FocusRequester.Cancel; right = rEpg }) {
                    onPrompt(PromptRequest(context.getString(R.string.iptv_settings_provider_issued_mac_address), mac, { mac = FirstRunValidation.normalizeMac(it) ?: it; error = null; runCatching { rEpg.requestFocus() } }, { runCatching { rMac.requestFocus() } }))
                }
                FormFieldBox(stringResource(R.string.iptv_settings_guide_link_optional), epg, "http://…/epg.xml.gz", error?.takeIf { it.fieldKey == "epg" }?.message, rEpg, modifier = Modifier.weight(1f).focusProperties { left = rMac; right = FocusRequester.Cancel }) {
                    onPrompt(PromptRequest(context.getString(R.string.iptv_settings_guide_link_optional), epg, { epg = it; error = null; attemptSave() }, { runCatching { rEpg.requestFocus() } }))
                }
            }
            FormToggleRow(stringResource(R.string.iptv_settings_advanced_provider_settings), showAdvanced, rAdv) { showAdvanced = !showAdvanced }
            if (showAdvanced) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FormFieldBox(stringResource(R.string.iptv_settings_username_optional), suser, "", null, rSuser, modifier = Modifier.weight(1f)) {
                        onPrompt(PromptRequest(context.getString(R.string.iptv_settings_username_optional), suser, { suser = it; runCatching { rSpass.requestFocus() } }, { runCatching { rSuser.requestFocus() } }))
                    }
                    FormFieldBox(stringResource(R.string.iptv_settings_password_optional), spass, "", null, rSpass, secret = true, modifier = Modifier.weight(1f)) {
                        onPrompt(PromptRequest(context.getString(R.string.iptv_settings_password_optional), spass, { spass = it; runCatching { rSerial.requestFocus() } }, { runCatching { rSpass.requestFocus() } }, secret = true))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FormFieldBox(stringResource(R.string.iptv_settings_serial_number_optional), serial, "", null, rSerial, modifier = Modifier.weight(1f)) {
                        onPrompt(PromptRequest(context.getString(R.string.iptv_settings_serial_number_optional), serial, { serial = it; runCatching { rDev1.requestFocus() } }, { runCatching { rSerial.requestFocus() } }))
                    }
                    FormFieldBox(stringResource(R.string.iptv_settings_device_id_optional), devid, "", null, rDev1, modifier = Modifier.weight(1f)) {
                        onPrompt(PromptRequest(context.getString(R.string.iptv_settings_device_id_optional), devid, { devid = it; runCatching { rDev2.requestFocus() } }, { runCatching { rDev1.requestFocus() } }))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FormFieldBox(stringResource(R.string.iptv_settings_device_id_2_optional), devid2, "", null, rDev2, modifier = Modifier.weight(1f)) {
                        onPrompt(PromptRequest(context.getString(R.string.iptv_settings_device_id_2_optional), devid2, { devid2 = it; runCatching { rSig.requestFocus() } }, { runCatching { rDev2.requestFocus() } }))
                    }
                    FormFieldBox(stringResource(R.string.iptv_settings_signature_optional), sig, "", null, rSig, modifier = Modifier.weight(1f)) {
                        onPrompt(PromptRequest(context.getString(R.string.iptv_settings_signature_optional), sig, { sig = it; runCatching { rTz.requestFocus() } }, { runCatching { rSig.requestFocus() } }))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FormFieldBox(stringResource(R.string.iptv_settings_provider_time_zone), tz, "UTC", null, rTz, modifier = Modifier.weight(1f)) {
                        onPrompt(PromptRequest(context.getString(R.string.iptv_settings_provider_time_zone), tz, { tz = it; runCatching { rLang.requestFocus() } }, { runCatching { rTz.requestFocus() } }))
                    }
                    FormFieldBox(stringResource(R.string.iptv_settings_language), lang, "en", null, rLang, modifier = Modifier.weight(1f)) {
                        onPrompt(PromptRequest(context.getString(R.string.iptv_settings_language), lang, { lang = it; runCatching { rLive.requestFocus() } }, { runCatching { rLang.requestFocus() } }))
                    }
                }
            }
            if (error?.fieldKey == "live") MuiText(error!!.message, size = 12, color = FirstRunDanger)
            FormToggleRow(stringResource(R.string.iptv_settings_include_tv_channels), live, rLive) { live = !live }
            FormToggleRow(stringResource(R.string.iptv_settings_load_built_in_guide), guide, rGuide) { guide = !guide }
            FormToggleRow(stringResource(R.string.iptv_settings_include_movies_series_on_demand), vod, rVod) { vod = !vod }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MuiPill(stringResource(R.string.action_save), true, requester = rSave, height = 42.dp, modifier = Modifier.focusProperties { left = FocusRequester.Cancel; right = rCancel; down = FocusRequester.Cancel }, onClick = { attemptSave() })
                MuiPill(stringResource(R.string.action_cancel), false, requester = rCancel, height = 42.dp, off = FirstRunCard, modifier = Modifier.focusProperties { left = rSave; right = FocusRequester.Cancel; down = FocusRequester.Cancel }, onClick = onCancel)
            }
        }
    }
}

@Composable
private fun AddonListStep(
    settingsViewModel: LiveTvSettingsViewModel,
    onCancel: () -> Unit,
    onPick: (AddonChannels.ListChoice) -> Unit
) {
    var lists by remember { mutableStateOf<List<AddonChannels.ListChoice>?>(null) }
    val backReq = remember { FocusRequester() }
    val firstReq = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        lists = settingsViewModel.addonChannelLists()
        withFrameNanos { }
        if (lists.isNullOrEmpty()) runCatching { backReq.requestFocus() }
        else runCatching { firstReq.requestFocus() }
    }
    Column(
        Modifier.fillMaxSize().padding(start = 28.dp, end = 28.dp, top = 82.dp, bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(Modifier.widthIn(max = 620.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MuiText(stringResource(R.string.iptv_addon_pick_title), size = 24, strong = true, color = Mui.Text)
            val found = lists
            when {
                found == null -> MuiText(stringResource(R.string.iptv_addon_pick_loading), size = 15, color = FirstRunMuted)
                found.isEmpty() -> MuiText(stringResource(R.string.iptv_addon_pick_empty), size = 15, color = FirstRunMuted)
                else -> Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    found.forEachIndexed { i, choice ->
                        MuiFocusBox(
                            requester = if (i == 0) firstReq else null,
                            shape = RoundedCornerShape(14.dp),
                            scale = 1f,
                            onClick = { onPick(choice) }
                        ) {
                            Row(
                                Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp)).background(FirstRunCard).padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                MuiText(choice.listName, size = 15, color = Mui.Text, modifier = Modifier.weight(1f))
                                MuiText(choice.addonName, size = 13, color = FirstRunMuted)
                            }
                        }
                    }
                }
            }
            MuiPill(stringResource(R.string.action_cancel), false, requester = backReq, height = 42.dp, off = FirstRunCard, onClick = onCancel)
        }
    }
}

@Composable
private fun FromPhoneStep(
    qrUrl: String?,
    displayAddress: String?,
    sessionState: PhoneSessionUiState,
    onShowCodeAgain: () -> Unit,
    onBack: () -> Unit
) {
    val backReq = remember { FocusRequester() }
    val againReq = remember { FocusRequester() }
    val qrPx = with(LocalDensity.current) { 210.dp.roundToPx() }.coerceAtLeast(210)
    var qrBitmap by remember(qrUrl) { mutableStateOf<Bitmap?>(null) }

    // Build QR once off the main thread with 4-module quiet zone; release reference on leave.
    LaunchedEffect(qrUrl, qrPx) {
        if (qrUrl.isNullOrBlank()) {
            qrBitmap = null
            return@LaunchedEffect
        }
        qrBitmap = withContext(Dispatchers.Default) {
            runCatching { QrCodeGenerator.generate(qrUrl, qrPx, margin = 4) }.getOrNull()
        }
    }
    DisposableEffect(Unit) {
        onDispose { qrBitmap = null }
    }

    LaunchedEffect(sessionState) {
        withFrameNanos { }
        if (sessionState == PhoneSessionUiState.TIMED_OUT) runCatching { againReq.requestFocus() }
        else runCatching { backReq.requestFocus() }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            MuiText(stringResource(R.string.iptv_settings_add_from_your_phone), size = 24, strong = true, color = Mui.Text)
            if (sessionState == PhoneSessionUiState.NO_NETWORK) {
                MuiText(stringResource(R.string.iptv_settings_connect_this_tv_to_your_home_wi_fi), size = 15, color = FirstRunMuted, align = TextAlign.Center)
            } else if (sessionState == PhoneSessionUiState.TIMED_OUT) {
                MuiText(stringResource(R.string.first_run_phone_timeout), size = 15, color = FirstRunMuted)
                MuiPill(stringResource(R.string.first_run_show_code_again), true, requester = againReq, height = 40.dp, onClick = onShowCodeAgain)
            } else {
                Box(
                    Modifier
                        .size(210.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White),
                    contentAlignment = Alignment.Center
                ) {
                    qrBitmap?.let { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = stringResource(R.string.iptv_settings_qr_code),
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit
                        )
                    }
                }
                val caption = when (sessionState) {
                    PhoneSessionUiState.CONNECTED -> stringResource(R.string.first_run_phone_connected)
                    else -> stringResource(R.string.first_run_scan_phone)
                }
                MuiText(caption, size = 15, color = FirstRunMuted)
                // Show host:port ONLY — never the secret token.
                displayAddress?.let { MuiText(it, size = 12, color = FirstRunMuted) }
            }
            MuiPill(
                text = stringResource(R.string.first_run_back),
                selected = false,
                vector = Icons.AutoMirrored.Filled.ArrowBack,
                requester = backReq,
                height = 40.dp,
                off = FirstRunCard,
                onClick = onBack
            )
        }
    }
}

@Composable
private fun ImportingStep(
    title: String,
    channelsFound: Int,
    guideStage: GuideImportStage,
    fraction: Float,
    isGuide: Boolean,
    motionOn: Boolean,
    onCancel: () -> Unit
) {
    val cancelReq = remember { FocusRequester() }
    val animFraction by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = if (motionOn) tween(300, easing = LinearEasing) else snap(),
        label = "importBar"
    )
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { cancelReq.requestFocus() }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            MuiText(title, size = 24, strong = true, color = Mui.Text)
            if (!isGuide) {
                MuiText(stringResource(R.string.first_run_channels_found, channelsFound), size = 15, color = Mui.Text)
            }
            Box(Modifier.width(520.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(FirstRunTrack)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(animFraction).clip(RoundedCornerShape(3.dp)).background(Mui.accent))
            }
            val guideLine = when {
                isGuide -> stringResource(R.string.first_run_guide_reading)
                guideStage == GuideImportStage.WAITING -> stringResource(R.string.first_run_guide_waiting)
                guideStage == GuideImportStage.READING -> stringResource(R.string.first_run_guide_reading)
                guideStage == GuideImportStage.DONE -> stringResource(R.string.first_run_guide_found_stage)
                else -> stringResource(R.string.first_run_guide_waiting)
            }
            MuiText(guideLine, size = 15, color = FirstRunMuted)
            Spacer(Modifier.height(6.dp))
            MuiPill(stringResource(R.string.action_cancel), false, requester = cancelReq, height = 40.dp, off = FirstRunCard, onClick = onCancel)
        }
    }
}

@Composable
private fun ImportErrorStep(
    reason: String,
    canEditDetails: Boolean,
    onRetry: () -> Unit,
    onEditDetails: () -> Unit,
    onBack: () -> Unit
) {
    val rRetry = remember { FocusRequester() }
    val rEdit = remember { FocusRequester() }
    val rBack = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { rRetry.requestFocus() }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(horizontal = 40.dp)
        ) {
            Icon(Icons.Filled.ErrorOutline, null, tint = FirstRunDanger, modifier = Modifier.size(34.dp))
            MuiText(stringResource(R.string.first_run_could_not_import), size = 24, strong = true, color = Mui.Text)
            MuiText(reason, size = 15, color = FirstRunMuted, maxLines = 3, align = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MuiPill(
                    stringResource(R.string.first_run_retry), true, requester = rRetry, height = 40.dp,
                    modifier = Modifier.focusProperties { left = FocusRequester.Cancel; right = if (canEditDetails) rEdit else rBack; up = FocusRequester.Cancel; down = FocusRequester.Cancel },
                    onClick = onRetry
                )
                if (canEditDetails) {
                    MuiPill(
                        stringResource(R.string.first_run_edit_details), false, requester = rEdit, height = 40.dp, off = FirstRunCard,
                        modifier = Modifier.focusProperties { left = rRetry; right = rBack; up = FocusRequester.Cancel; down = FocusRequester.Cancel },
                        onClick = onEditDetails
                    )
                }
                MuiPill(
                    stringResource(R.string.first_run_back), false, requester = rBack, height = 40.dp, off = FirstRunCard,
                    modifier = Modifier.focusProperties { left = if (canEditDetails) rEdit else rRetry; right = FocusRequester.Cancel; up = FocusRequester.Cancel; down = FocusRequester.Cancel },
                    onClick = onBack
                )
            }
        }
    }
}

@Composable
private fun GuideFoundStep(origin: FirstRunOrigin) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(Icons.Filled.CheckCircle, null, tint = FirstRunOk, modifier = Modifier.size(34.dp))
            MuiText(stringResource(R.string.first_run_guide_found), size = 24, strong = true, color = Mui.Text)
            val dest = if (origin == FirstRunOrigin.SPORTS) stringResource(R.string.first_run_opening_sports) else stringResource(R.string.first_run_opening_live_tv)
            MuiText(dest, size = 15, color = FirstRunMuted)
        }
    }
}

@Composable
private fun GuideStepScreen(
    initialValues: Map<String, String>,
    messages: ValidationMessages,
    onPrompt: (PromptRequest) -> Unit,
    onAddGuide: (name: String, url: String) -> Unit,
    onSkip: () -> Unit
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(initialValues["name"].orEmpty()) }
    var url by remember { mutableStateOf(initialValues["url"].orEmpty()) }
    var error by remember { mutableStateOf<FieldError?>(null) }
    val rName = remember { FocusRequester() }
    val rAddr = remember { FocusRequester() }
    val rAdd = remember { FocusRequester() }
    val rSkip = remember { FocusRequester() }

    fun attemptAdd() {
        val norm = FirstRunValidation.normalizeHttpUrl(url)
        val err = FirstRunValidation.validateEpg(norm, messages)
        error = err
        if (err != null) {
            runCatching { rAddr.requestFocus() }
            return
        }
        onAddGuide(name.trim(), norm)
    }

    // Initial focus: Address (spec section 3).
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { rAddr.requestFocus() }
    }

    Column(
        Modifier.fillMaxSize().padding(start = 28.dp, end = 28.dp, top = 82.dp, bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(Modifier.widthIn(max = 620.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            MuiText(stringResource(R.string.first_run_add_tv_guide), size = 24, strong = true, color = Mui.Text)
            FormFieldBox(
                stringResource(R.string.iptv_settings_name), name, stringResource(R.string.iptv_settings_guide), null, rName,
                modifier = Modifier.fillMaxWidth().focusProperties { up = FocusRequester.Cancel; left = FocusRequester.Cancel; right = FocusRequester.Cancel; down = rAddr }
            ) { onPrompt(PromptRequest(context.getString(R.string.iptv_settings_name), name, { name = it; runCatching { rAddr.requestFocus() } }, { runCatching { rName.requestFocus() } })) }
            FormFieldBox(
                stringResource(R.string.iptv_settings_xmltv_url), url, "http://…/epg.xml.gz", error?.message, rAddr,
                modifier = Modifier.fillMaxWidth().focusProperties { up = rName; left = FocusRequester.Cancel; right = FocusRequester.Cancel; down = rAdd }
            ) { onPrompt(PromptRequest(context.getString(R.string.iptv_settings_xmltv_url), url, { url = it; error = null; attemptAdd() }, { runCatching { rAddr.requestFocus() } })) }
            // Same size and weight for Add guide and Skip for now (spec section 1).
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MuiPill(
                    stringResource(R.string.first_run_add_guide), false, requester = rAdd, height = 42.dp, off = FirstRunCard,
                    modifier = Modifier.focusProperties { up = rAddr; left = FocusRequester.Cancel; right = rSkip; down = FocusRequester.Cancel },
                    onClick = { attemptAdd() }
                )
                MuiPill(
                    stringResource(R.string.first_run_skip_for_now), false, requester = rSkip, height = 42.dp, off = FirstRunCard,
                    modifier = Modifier.focusProperties { up = rAddr; left = rAdd; right = FocusRequester.Cancel; down = FocusRequester.Cancel },
                    onClick = onSkip
                )
            }
            MuiText(stringResource(R.string.first_run_guide_note), size = 13, color = FirstRunMuted)
        }
    }
}

@Composable
private fun GuideErrorStep(
    reason: String,
    onRetry: () -> Unit,
    onAddGuide: () -> Unit,
    onSkip: () -> Unit
) {
    val rRetry = remember { FocusRequester() }
    val rAdd = remember { FocusRequester() }
    val rSkip = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { rRetry.requestFocus() }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(horizontal = 40.dp)
        ) {
            Icon(Icons.Filled.ErrorOutline, null, tint = FirstRunDanger, modifier = Modifier.size(34.dp))
            MuiText(stringResource(R.string.first_run_could_not_read_guide), size = 24, strong = true, color = Mui.Text)
            MuiText(
                if (reason.isBlank()) stringResource(R.string.first_run_channels_still_play) else stringResource(R.string.first_run_reason_channels_still_play, reason),
                size = 15, color = FirstRunMuted, align = TextAlign.Center, maxLines = 3
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MuiPill(
                    stringResource(R.string.first_run_retry), true, requester = rRetry, height = 40.dp,
                    modifier = Modifier.focusProperties { left = FocusRequester.Cancel; right = rAdd; up = FocusRequester.Cancel; down = FocusRequester.Cancel },
                    onClick = onRetry
                )
                MuiPill(
                    stringResource(R.string.first_run_add_a_guide), false, requester = rAdd, height = 40.dp, off = FirstRunCard,
                    modifier = Modifier.focusProperties { left = rRetry; right = rSkip; up = FocusRequester.Cancel; down = FocusRequester.Cancel },
                    onClick = onAddGuide
                )
                MuiPill(
                    stringResource(R.string.first_run_skip_for_now), false, requester = rSkip, height = 40.dp, off = FirstRunCard,
                    modifier = Modifier.focusProperties { left = rAdd; right = FocusRequester.Cancel; up = FocusRequester.Cancel; down = FocusRequester.Cancel },
                    onClick = onSkip
                )
            }
        }
    }
}

/**
 * Entry screen: real Live TV layout in shimmer using the single shared ShimmerClockHost.
 * (Static skeleton when animations are disabled.)
 */
@Composable
private fun EntryShimmerScreen(motionOn: Boolean) {
    if (motionOn) ShimmerClockHost()
    val phase = rememberShimmerPhase()

    @Composable
    fun placeholder(modifier: Modifier, shape: RoundedCornerShape) {
        if (motionOn) MuiShimmer(phase = phase, modifier = modifier, shape = shape)
        else Box(modifier.clip(shape).background(FirstRunCard))
    }

    Column(
        Modifier.fillMaxSize().background(FirstRunBlack).padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // Top bar icons/pills
        Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            placeholder(Modifier.width(116.dp).height(40.dp), RoundedCornerShape(50))
            placeholder(Modifier.width(104.dp).height(40.dp), RoundedCornerShape(50))
            Spacer(Modifier.weight(1f))
            placeholder(Modifier.size(40.dp), RoundedCornerShape(50))
            placeholder(Modifier.width(96.dp).height(20.dp), RoundedCornerShape(6.dp))
        }
        // Main 3-column layout: 200 groups card, channel rows 46 high, 300 preview card
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(
                Modifier.width(200.dp).fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(FirstRunCard).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                repeat(10) {
                    placeholder(Modifier.fillMaxWidth().height(36.dp), RoundedCornerShape(10.dp))
                }
            }
            Column(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(FirstRunCard).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                repeat(11) {
                    placeholder(Modifier.fillMaxWidth().height(46.dp), RoundedCornerShape(12.dp))
                }
            }
            Column(
                Modifier.width(300.dp).fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(FirstRunCard).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                placeholder(Modifier.fillMaxWidth().height(156.dp), RoundedCornerShape(14.dp))
                placeholder(Modifier.fillMaxWidth(0.75f).height(20.dp), RoundedCornerShape(6.dp))
                placeholder(Modifier.fillMaxWidth(0.55f).height(14.dp), RoundedCornerShape(6.dp))
                placeholder(Modifier.fillMaxWidth().height(4.dp), RoundedCornerShape(2.dp))
                placeholder(Modifier.fillMaxWidth(0.65f).height(16.dp), RoundedCornerShape(6.dp))
            }
        }
    }
}

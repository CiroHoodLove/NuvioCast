package com.nuvio.tv.livetv.ondemand

import com.nuvio.tv.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.nuvio.tv.domain.model.stableKey
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.PosterCardDefaults
import com.nuvio.tv.ui.components.PosterCardStyle
import com.nuvio.tv.ui.screens.home.ClassicHomeContent
import com.nuvio.tv.ui.screens.home.GridHomeContent
import com.nuvio.tv.ui.screens.home.GridItem
import com.nuvio.tv.domain.model.HomeLayout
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
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// Shared On Demand pieces, moved out of the classic On Demand home screen when it was
// removed (design independence round): the Mui On Demand screens and NuvioNavHost use them.

/** Fix Match for an On Demand title: search and pick the right movie or show. */
@Composable
internal fun FixMatchFor(item: VodItem, viewModel: OnDemandViewModel, onDone: () -> Unit) {
    val pin = viewModel.pinnedNow(item)
    com.nuvio.tv.livetv.ui.FixMatchDialog(
        title = OnDemandDatabase.displayTitle(item.name),
        initialQuery = pin?.meta?.name ?: OnDemandDatabase.displayTitle(item.name).let { OnDemandDatabase.withoutTrailingYear(it) ?: it },
        initialSeries = item.kind == VodKind.SERIES,
        initialYear = if (pin == null) item.year else null,
        scopeNote = stringResource(R.string.iptv_od_fix_scope),
        hasFix = pin != null,
        current = com.nuvio.tv.livetv.data.TitleMatchFixes.currentOf(pin),
        search = { q, kind, year -> viewModel.searchMatches(q, kind, year) },
        onPick = { c -> onDone(); viewModel.pickMatch(item, c) },
        onReset = { onDone(); viewModel.pickMatch(item, null) },
        onDismiss = onDone
    )
}

/** The Movies / Series choice, remembered while the app runs. */
object OnDemandHomeTab {
    @Volatile var last: VodKind = VodKind.MOVIE
}

/** "Tidy View" with a small on/off switch: Trending rows and Genres / Directors instead of the groups. */

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface OnDemandPlayerEntryPoint {
    fun playerSettingsDataStore(): com.nuvio.tv.data.local.PlayerSettingsDataStore
    fun trailerSettingsDataStore(): com.nuvio.tv.data.local.TrailerSettingsDataStore
    fun youTubeExtractor(): com.nuvio.tv.data.trailer.InAppYouTubeExtractor
}

/**
 * Home's hero keeps one app-wide "last backdrop shown" (for a seamless return to Home). This
 * page uses the same layout, so it would leave its own backdrop there: Home then showed the On
 * Demand picture. The backdrop Home had is kept on entering and put back on leaving.
 */

/**
 * Home's hero keeps one app-wide "last backdrop shown" (for a seamless return to Home). This
 * page uses the same layout, so it would leave its own backdrop there: Home then showed the On
 * Demand picture. The backdrop Home had is kept on entering and put back on leaving.
 */
object OnDemandBackdropGuard {
    @Volatile private var homeBackdrop: String? = null
    @Volatile private var inside = false

    fun enter() {
        if (inside) return
        inside = true
        homeBackdrop = com.nuvio.tv.ui.screens.home.HeroBackdropState.lastDisplayedUrl
    }

    fun leave() {
        if (!inside) return
        com.nuvio.tv.ui.screens.home.HeroBackdropState.lastDisplayedUrl = homeBackdrop
    }

    /** Called as Home is shown: make sure it starts from its own backdrop. */
    fun restoreForHome() {
        if (!inside) return
        inside = false
        com.nuvio.tv.ui.screens.home.HeroBackdropState.lastDisplayedUrl = homeBackdrop
    }
}

/** "Dune (2021)" or "Dune 2021" -> ("Dune", 2021); a name without a year -> (name, null). */

private val FIX_YEAR = Regex("\\s*\\(?((?:19|20)\\d{2})\\)?\\s*$")

/** "Dune (2021)" or "Dune 2021" -> ("Dune", 2021); a name without a year -> (name, null). */
internal fun splitFixYear(text: String): Pair<String, Int?> {
    val t = text.trim()
    val m = FIX_YEAR.find(t) ?: return t to null
    val name = t.substring(0, m.range.first).trim()
    if (name.isEmpty()) return t to null
    return name to m.groupValues[1].toIntOrNull()
}

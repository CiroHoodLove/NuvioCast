
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.livetv.sports

import com.nuvio.tv.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.ui.ChannelLogo
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.livetv.ui.LiveTextField
import com.nuvio.tv.livetv.ui.formatClock
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect




/** A rounded pill button, in the Sports look (Pick Your Teams uses it too). */
@Composable
internal fun SportsPill(
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    @Suppress("UNUSED_PARAMETER") small: Boolean = false,
    onClick: () -> Unit
) = SportsAction(text, modifier, selected, onClick = onClick)

/** The video's height on a wide game page (16:9), leaving room for the tabs under it. */





/** A channel in a Sports pop-up: logo, name, and a note on the right; white when highlighted. */
@Composable
internal fun ChannelLine(
    channel: LiveChannel,
    detail: String,
    modifier: Modifier = Modifier,
    /** A game's replay or highlight: the two teams' colours, split, beside its name. */
    teams: List<Color>? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .clip(SportsLook.SmallShape)
            .background(if (focused) NuvioTheme.colors.FocusBackground.copy(alpha = 0.25f) else Color.Transparent)
            .border(if (focused) NuvioTheme.focusRing.border(2.dp) else androidx.compose.foundation.BorderStroke(0.dp, Color.Transparent), SportsLook.SmallShape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (teams != null && teams.size == 2) {
            Row(Modifier.size(width = 34.dp, height = 22.dp).clip(RoundedCornerShape(5.dp))) {
                Box(Modifier.weight(1f).fillMaxHeight().background(teams[0]))
                Box(Modifier.weight(1f).fillMaxHeight().background(teams[1]))
            }
            Spacer(Modifier.width(10.dp))
        }
        // Highlights and replays have no logo: the team colours stand in, so no empty space for one.
        if (teams == null || !channel.logo.isNullOrBlank()) {
            ChannelLogo(channel.logo, backup = channel.logoBackup, size = 22.dp)
            Spacer(Modifier.width(10.dp))
        }
        // Long names scroll on the highlighted line so the whole thing can be read.
        LiveText(channel.name, color = Color.White, size = 14.sp, weight = FontWeight.SemiBold, marquee = focused, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        LiveText(detail, color = SportsLook.Dim, size = 11.sp)
    }
}

/** Type part of a channel's name; OK on one picks it. */
@Composable
internal fun ChannelPickerDialog(
    title: String,
    initial: String,
    viewModel: SportsViewModel,
    onPick: (LiveChannel) -> Unit,
    onDismiss: () -> Unit,
    channels: List<LiveChannel>? = null,
    suggested: List<LiveChannel> = emptyList(),
    hint: String? = null,
) {
    var q by remember { mutableStateOf(initial) }
    val all = channels ?: remember(viewModel.repo) { viewModel.repo.channelsForPicker() }
    var result by remember(all) { mutableStateOf<ChannelPickerSearchResult<LiveChannel>?>(null) }
    LaunchedEffect(all) {
        channelPickerSearchResults(all, snapshotFlow { q }) { it.name }.collect { result = it }
    }
    val list = if (q.isBlank()) suggested else result?.forQuery(q).orEmpty()
    val searching = result?.query != q
    var focusResultsFor by remember { mutableStateOf<String?>(null) }
    val field = remember { FocusRequester() }
    val firstResult = remember { FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    SportsDialog(onDismiss = onDismiss, width = 640.dp) {
        LiveText(title, size = 18.sp, weight = FontWeight.Bold, maxLines = 2)
        if (hint != null) LiveText(hint, color = SportsLook.Dim, size = 12.sp, maxLines = 3)
        Spacer(Modifier.height(10.dp))
        // ✓ on the keyboard: down to the channels found (no need to press Back first).
        LiveTextField(
            value = q, onValueChange = { q = it; focusResultsFor = null }, hint = "Type part of the channel's name", focusRequester = field,
            onDone = {
                keyboard?.hide()
                if (list.isNotEmpty()) runCatching { firstResult.requestFocus() }
                else if (searching) focusResultsFor = q
            }
        )
        Spacer(Modifier.height(8.dp))
        if (q.trim().length >= 2 && list.isEmpty() && !searching) {
            LiveText("No channel names match.", color = SportsLook.Dim, size = 12.sp)
        }
        LazyColumn(Modifier.heightIn(max = 330.dp).keepFocusWhileHeld(horizontal = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            itemsIndexed(list, key = { _, ch -> ch.key }) { i, ch ->
                ChannelLine(channel = ch, detail = listOf(ch.sourceName, ch.group).filter { it.isNotBlank() }.joinToString(" · "), modifier = if (i == 0) Modifier.focusRequester(firstResult) else Modifier, onClick = { onPick(ch) })
            }
        }
    }
    LaunchedEffect(q, result, focusResultsFor) {
        if (focusResultsFor == q && !searching) {
            focusResultsFor = null
            if (list.isNotEmpty()) runCatching { firstResult.requestFocus() }
        }
    }
    val hasSuggestions = rememberUpdatedState(suggested.isNotEmpty())
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { if (q.isBlank() && hasSuggestions.value) firstResult.requestFocus() else field.requestFocus() }
    }
}

/** "1:00 PM" etc., also used by the picker and host. */
internal fun clock(ms: Long, use24h: Boolean): String = formatClock(ms, use24h)

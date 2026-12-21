package com.nuvio.tv.livetv.sports

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay

/** The small "🌐 UK ▾" button beside WATCH ON YOUR CHANNELS. */
@Composable
internal fun RegionButton(choice: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    // Same size and look as the Sort channels button beside it (SportsAction).
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    LiveText(
        ChannelRegions.shortName(choice) + "  ▾",
        modifier = modifier
            .clip(shape)
            .background(if (choice.isNotBlank()) Color.White.copy(alpha = 0.14f) else SportsLook.Card)
            .border(
                if (focused) NuvioTheme.focusRing.border(2.dp)
                else androidx.compose.foundation.BorderStroke(1.dp, if (choice.isNotBlank()) Color.White.copy(alpha = 0.35f) else SportsLook.Border),
                shape
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        color = Color.White,
        size = 12.sp, weight = FontWeight.ExtraBold
    )
}

/** Pick which region's channels the game page shows (remembered for every game). */
@Composable
internal fun RegionDialog(
    codes: Collection<String?>,
    current: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val choices = remember(codes, current) { ChannelRegions.choicesFor(codes, current) }
    val selected = remember { FocusRequester() }
    fun count(n: Int) = if (n == 1) "1 channel" else "$n channels"
    SportsDialog(onDismiss = onDismiss, width = 520.dp) {
        LiveText("Channels from", color = Color.White, size = 20.sp, weight = FontWeight.Bold)
        LiveText(
            "Shows only that region's channels for every game (handy for commentary in your language). " +
                "Reminders and Watch now use them first too. The others are one click away.",
            color = SportsLook.Dim, size = 12.sp, maxLines = 3
        )
        Spacer(Modifier.height(10.dp))
        SportsMenuRow(
            (if (current.isBlank()) "✓  " else "     ") + "All regions",
            if (current.isBlank()) Modifier.focusRequester(selected) else Modifier,
            detail = count(codes.size)
        ) { onPick("") }
        choices.forEach { (code, n) ->
            SportsMenuRow(
                (if (code == current) "✓  " else "     ") + ChannelRegions.name(code),
                if (code == current) Modifier.focusRequester(selected) else Modifier,
                detail = if (n == 0) "None for this game" else count(n)
            ) { onPick(code) }
        }
    }
    LaunchedEffect(Unit) { delay(80); runCatching { selected.requestFocus() } }
}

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.livetv.mui.Mui
import com.nuvio.tv.livetv.mui.MuiFocusBox
import com.nuvio.tv.livetv.mui.MuiMargin
import com.nuvio.tv.livetv.mui.MuiPill
import com.nuvio.tv.livetv.mui.MuiShimmer
import com.nuvio.tv.livetv.mui.MuiText
import com.nuvio.tv.livetv.mui.muiCard
import com.nuvio.tv.livetv.mui.muiSideKeysInside
import com.nuvio.tv.livetv.mui.muiTrapSideKeys
import com.nuvio.tv.livetv.mui.rememberShimmerPhase
import java.util.Locale
import kotlinx.coroutines.delay


/**
 * Centered Mui state card (Board 29: Nothing to show yet, Could not load titles, Adult locked).
 */
@Composable
internal fun MuiSurfaceStateCard(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    icon: ImageVector? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    width: Dp = 440.dp,
    focusActionOnAppear: Boolean = true
) {
    val actionFocus = remember { FocusRequester() }
    Column(
        modifier = modifier
            .width(width)
            .muiCard(26.dp)
            .padding(horizontal = 36.dp, vertical = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = Mui.Text, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(14.dp))
        }
        MuiText(
            text = title,
            size = 22,
            strong = true,
            color = Mui.Text,
            maxLines = 2,
            align = TextAlign.Center
        )
        if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            MuiText(
                text = message,
                size = 15,
                color = Mui.Dim,
                maxLines = 4,
                align = TextAlign.Center
            )
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(22.dp))
            MuiPill(
                text = actionLabel,
                selected = true,
                requester = actionFocus,
                onClick = onAction,
                height = 46.dp
            )
        }
    }
    if (focusActionOnAppear && actionLabel != null && onAction != null) {
        LaunchedEffect(actionLabel) {
            delay(60)
            runCatching { actionFocus.requestFocus() }
        }
    }
}

/**
 * Board 29 loading placeholder: single shared-clock shimmer row (header bar + 5 portrait cards).
 */
@Composable
internal fun MuiOnDemandLoadingSkeleton(modifier: Modifier = Modifier) {
    val phase = rememberShimmerPhase()
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = MuiMargin),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .width(960.dp)
                .muiCard(26.dp)
                .padding(24.dp)
        ) {
            MuiShimmer(
                phase = phase,
                modifier = Modifier
                    .width(150.dp)
                    .height(22.dp),
                shape = RoundedCornerShape(8.dp)
            )
            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                repeat(5) {
                    MuiShimmer(
                        phase = phase,
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(2f / 3f),
                        shape = RoundedCornerShape(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * Board 29: Adult content is locked card over a satin veil.
 */
@Composable
internal fun MuiAdultLockedCard(
    onUnlock: () -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler { onDismiss() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Mui.Veil)
            .muiTrapSideKeys(),
        contentAlignment = Alignment.Center
    ) {
        MuiSurfaceStateCard(
            icon = Icons.Default.Lock,
            title = stringResource(R.string.iptv_od_adult_locked),
            actionLabel = stringResource(R.string.iptv_od_unlock),
            onAction = onUnlock,
            width = 660.dp
        )
    }
}

/**
 * Board 29: Enter PIN card with 4+ indicator dots, wrong-PIN message, D-pad keypad, and
 * direct TV remote number-key support.
 */
@Composable
internal fun MuiPinCard(
    wrong: Boolean,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler { onDismiss() }
    var pin by remember { mutableStateOf("") }
    val firstKey = remember { FocusRequester() }
    LaunchedEffect(wrong) {
        if (wrong) pin = ""
    }
    LaunchedEffect(Unit) {
        delay(60)
        runCatching { firstKey.requestFocus() }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Mui.Veil)
            .muiSideKeysInside()
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val digit = keyDigit(e.key)
                when {
                    digit != null -> {
                        if (pin.length < 12) pin += digit
                        true
                    }
                    e.key == Key.Backspace || e.key == Key.Delete -> {
                        if (pin.isNotEmpty()) pin = pin.dropLast(1)
                        true
                    }
                    else -> false
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .width(360.dp)
                .muiCard(26.dp)
                .padding(horizontal = 32.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            MuiText(
                text = stringResource(R.string.iptv_od_enter_pin),
                size = 22,
                strong = true,
                color = Mui.Text
            )
            Spacer(Modifier.height(20.dp))
            val dotCount = maxOf(4, pin.length)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(dotCount) { idx ->
                    val filled = idx < pin.length
                    Box(
                        Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(if (filled) Mui.accent else Mui.Dim.copy(alpha = 0.45f))
                    )
                }
            }
            if (wrong) {
                Spacer(Modifier.height(12.dp))
                MuiText(
                    text = stringResource(R.string.iptv_od_wrong_pin),
                    size = 14,
                    color = Mui.Dim,
                    maxLines = 2,
                    align = TextAlign.Center
                )
            }
            Spacer(Modifier.height(22.dp))
            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf("DEL", "0", "OK")
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                rows.forEachIndexed { rIdx, row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEachIndexed { cIdx, key ->
                            val req = if (rIdx == 0 && cIdx == 0) firstKey else null
                            PinKeyButton(
                                key = key,
                                requester = req,
                                onClick = {
                                    when (key) {
                                        "DEL" -> if (pin.isNotEmpty()) pin = pin.dropLast(1)
                                        "OK" -> if (pin.isNotEmpty()) onSubmit(pin)
                                        else -> if (pin.length < 12) pin += key
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PinKeyButton(
    key: String,
    requester: FocusRequester?,
    onClick: () -> Unit
) {
    val isSubmit = key == "OK"
    MuiFocusBox(
        shape = RoundedCornerShape(12.dp),
        scale = 1.04f,
        requester = requester,
        fill = if (isSubmit) Mui.accent else Mui.Focus,
        onClick = onClick
    ) { focused ->
        val bg = when {
            isSubmit -> Mui.accent
            focused -> Mui.Focus
            else -> Mui.Raised
        }
        val fg = if (isSubmit) Mui.onAccent else Mui.Text
        Box(
            modifier = Modifier
                .width(86.dp)
                .height(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(bg),
            contentAlignment = Alignment.Center
        ) {
            when (key) {
                "DEL" -> Icon(
                    Icons.AutoMirrored.Filled.Backspace,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(18.dp)
                )
                "OK" -> Icon(
                    Icons.Default.Check,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(20.dp)
                )
                else -> MuiText(key, size = 18, strong = true, color = fg)
            }
        }
    }
}

private fun keyDigit(key: Key): Char? = when (key) {
    Key.Zero, Key.NumPad0 -> '0'
    Key.One, Key.NumPad1 -> '1'
    Key.Two, Key.NumPad2 -> '2'
    Key.Three, Key.NumPad3 -> '3'
    Key.Four, Key.NumPad4 -> '4'
    Key.Five, Key.NumPad5 -> '5'
    Key.Six, Key.NumPad6 -> '6'
    Key.Seven, Key.NumPad7 -> '7'
    Key.Eight, Key.NumPad8 -> '8'
    Key.Nine, Key.NumPad9 -> '9'
    else -> null
}

internal fun formatVodBytes(bytes: Long?): String? {
    if (bytes == null || bytes <= 0L) return null
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    if (gb >= 1.0) return String.format(Locale.US, "%.1f GB", gb)
    val mb = bytes / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.0f MB", mb.coerceAtLeast(1.0))
}

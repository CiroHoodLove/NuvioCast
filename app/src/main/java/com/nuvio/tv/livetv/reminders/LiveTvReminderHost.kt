package com.nuvio.tv.livetv.reminders

import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.model.Reminder
import com.nuvio.tv.livetv.player.LiveTvPlaybackController
import com.nuvio.tv.livetv.ui.LiveDialog
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.livetv.ui.MenuItem
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ReminderEntryPoint {
    fun liveTvPreferences(): LiveTvPreferences
    fun liveTvRepository(): LiveTvRepository
    fun liveTvPlayback(): LiveTvPlaybackController
}

/**
 * Shows "Remind me" messages anywhere in Nuvio: a minute before the show starts, with Watch
 * (switches to the channel, full screen) or Dismiss. Lives next to the app's navigation.
 */
@Composable
fun LiveTvReminderHost(navController: NavController) {
    val context = LocalContext.current
    val entry = remember {
        runCatching { EntryPointAccessors.fromApplication(context.applicationContext, ReminderEntryPoint::class.java) }.getOrNull()
    } ?: return
    val scope = rememberCoroutineScope()
    // A show's page asked for Live TV (Watch live on its next episode).
    LaunchedEffect(Unit) {
        com.nuvio.tv.livetv.calendar.CalendarNav.openLive.collect {
            com.nuvio.tv.livetv.sports.openLiveTvFullscreen(navController)
        }
    }
    var due by remember { mutableStateOf<Reminder?>(null) }
    val shown = remember { HashSet<String>() }

    LaunchedEffect(Unit) {
        val prefs = entry.liveTvPreferences()
        var loaded = false
        // Nothing runs while there are no reminders; a change to them restarts the wait at once.
        prefs.userState.map { it.reminders }.distinctUntilChanged().catch { }.collectLatest { reminders ->
            if (reminders.isEmpty()) return@collectLatest
            // Load channels in the background once there's a reminder, so Watch can tune in.
            if (!loaded) {
                entry.liveTvRepository().ensureLoaded(updateCheckDelayMs = 20_000)
                loaded = true
            }
            while (true) {
                val now = System.currentTimeMillis()
                runCatching { prefs.pruneReminders(now) }
                if (due == null) {
                    due = reminders.firstOrNull { r ->
                        "${r.channelKey}|${r.startMs}" !in shown && now >= r.startMs - 60_000 && now < r.startMs + 10 * 60_000
                    }?.also { shown += "${it.channelKey}|${it.startMs}" }
                }
                val next = reminders
                    .filter { "${it.channelKey}|${it.startMs}" !in shown && now < it.startMs + 10 * 60_000 }
                    .minOfOrNull { it.startMs - 60_000 }
                // Until the next one is a minute away, at most a minute at a time (the clock can jump
                // while the TV sleeps). One already due, waiting behind an open message: every 10 s.
                delay(if (next == null) 60_000L else if (next > now) minOf(next - now, 60_000L) else 10_000L)
            }
        }
    }

    val r = due ?: return
    fun finish() {
        due = null
        scope.launch { entry.liveTvPreferences().removeReminder(r.channelKey, r.startMs) }
    }
    // Goes away by itself after a couple of minutes.
    LaunchedEffect(r) { delay(120_000); if (due == r) finish() }
    fun watch() {
        val channel = entry.liveTvRepository().channels.value.firstOrNull { it.key == r.channelKey }
        finish()
        if (channel != null) {
            entry.liveTvPlayback().play(channel)
            navController.navigate(Screen.LiveTv.route) {
                popUpTo(navController.graph.startDestinationId) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
            navController.navigate(Screen.LiveTvPlayer.route) { launchSingleTop = true }
        }
    }
    // Modern Interface: the redesigned message. Off: the original dialog below, unchanged.
    if (com.nuvio.tv.livetv.ui.ModernLook.on) {
        val logo = entry.liveTvRepository().channels.value.firstOrNull { it.key == r.channelKey }?.logo
        com.nuvio.tv.livetv.mui.MuiReminderPopup(r, logo, onWatch = { watch() }, onDismiss = { finish() })
        return
    }
    val first = remember(r) { FocusRequester() }
    LiveDialog(onDismiss = { finish() }, width = 460.dp) {
        val now = System.currentTimeMillis()
        LiveText(
            if (now < r.startMs) "Starting in a minute" else "Starting now",
            color = NuvioTheme.colors.Secondary, size = 13.sp, weight = FontWeight.SemiBold
        )
        LiveText(r.title, size = 22.sp, weight = FontWeight.Bold, maxLines = 2)
        LiveText(
            "${SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(r.startMs))} · ${r.channelName}",
            color = NuvioTheme.colors.TextSecondary, size = 14.sp
        )
        Spacer(Modifier.height(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MenuItem("Watch", Modifier.focusRequester(first)) { watch() }
            MenuItem("Dismiss") { finish() }
        }
    }
    LaunchedEffect(r) { delay(80); runCatching { first.requestFocus() } }
}

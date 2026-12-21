@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.livetv.mui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.sports.ChannelMatch
import com.nuvio.tv.livetv.sports.ChannelPickerSearchResult
import com.nuvio.tv.livetv.sports.LeagueKind
import com.nuvio.tv.livetv.sports.Sport
import com.nuvio.tv.livetv.sports.SportsAddonSource
import com.nuvio.tv.livetv.sports.SportsCatalog
import com.nuvio.tv.livetv.sports.SportsEvent
import com.nuvio.tv.livetv.sports.SportsFollows
import com.nuvio.tv.livetv.sports.SportsMatcher
import com.nuvio.tv.livetv.sports.SportsSettings
import com.nuvio.tv.livetv.sports.SportsViewModel
import com.nuvio.tv.livetv.sports.channelPickerSearchResults
import kotlinx.coroutines.CancellationException

// Parity ports for the classic Sports page's Fix channel and Edit League List, in Mui language.
// Engine calls are the classic ones unchanged (SportsRepository / SportsCatalog); only the
// presentation is new. See PORTS-NOTES.md for the wiring and what remains (probe checks).

/**
 * Pick a channel by name (the Mui equivalent of the classic ChannelPickerDialog): a search row
 * opens the text prompt, results come from [channelPickerSearchResults] off the UI thread and
 * are capped at 60 rows so a huge playlist never stalls the TV. [suggested] shows while the
 * search is blank. Reusable: SportsLeagueNetworks can move onto this before Step 3.
 */
@Composable
internal fun MuiChannelPickerMenu(
    vm: SportsViewModel,
    title: String,
    onPick: (LiveChannel) -> Unit,
    onClose: () -> Unit,
    suggested: List<LiveChannel> = emptyList(),
    /** Shown under the title while the search is blank (e.g. the game the channel is for). */
    context: String? = null,
) {
    var query by remember { mutableStateOf("") }
    var asking by remember { mutableStateOf(false) }
    val all = remember(vm.repo) { vm.repo.channelsForPicker() }
    var result by remember(all) { mutableStateOf<ChannelPickerSearchResult<LiveChannel>?>(null) }
    LaunchedEffect(all) {
        channelPickerSearchResults(all, snapshotFlow { query }) { it.name }.collect { result = it }
    }
    if (asking) {
        MuiTextPrompt(
            "Search channels", query,
            hint = "Type part of the channel's name",
            onDone = { query = it; asking = false },
            onClose = { asking = false },
        )
        return
    }
    val list = if (query.isBlank()) suggested else result?.forQuery(query).orEmpty()
    val searching = result?.query != query
    MuiMenu(
        title = title,
        subtitle = if (query.isBlank()) context ?: "Type part of the channel's name" else "Search: $query",
        onClose = onClose,
        wide = true,
        items = buildList {
            add(MuiItem(if (query.isBlank()) "Search channels…" else "Search: $query", hint = "Change filter", icon = Icons.Filled.Search) { asking = true })
            if (query.trim().length >= 2 && list.isEmpty() && !searching) {
                add(MuiItem("No channel names match.", header = true))
            }
            list.take(60).forEach { ch ->
                add(MuiItem(
                    ch.name,
                    hint = listOf(ch.sourceName, ch.group).filter { it.isNotBlank() }.joinToString(" · "),
                    logo = ch.logo,
                    key = ch.key,
                ) { onPick(ch) })
            }
        },
    )
}

private enum class FixStep { MAIN, PICK, SCOPE }

/**
 * Fix the channel for [ev] (classic FixChannelDialog): search again, block a wrong channel, or
 * pick the right one by name and say how far the pick reaches. State is hoisted by the caller
 * (fixFor in MuiSportsScreen) so the match drawer suspends while this is open.
 */
@Composable
internal fun MuiFixChannel(
    vm: SportsViewModel,
    ev: SportsEvent,
    matches: List<ChannelMatch>,
    onClose: () -> Unit,
) {
    var step by remember(ev.id) { mutableStateOf(FixStep.MAIN) }
    var chosen by remember(ev.id) { mutableStateOf<LiveChannel?>(null) }
    var searching by remember(ev.id) { mutableStateOf(false) }
    var searchMessage by remember(ev.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(ev.id, searching) {
        if (searching) {
            try {
                if (vm.repo.findChannelsForGame(ev) > 0) {
                    LiveTvNotice.show("Channel list updated for ${ev.title}")
                    onClose()
                } else {
                    searchMessage = "No channels matched this game. You can still pick one by name."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                searchMessage = "Channel search failed. Try again."
            } finally {
                searching = false
            }
        }
    }

    when (step) {
        FixStep.MAIN -> MuiMenu(
            title = "Fix the channel",
            subtitle = searchMessage ?: ev.title,
            onClose = onClose,
            wide = true,
            items = buildList {
                add(MuiItem(if (searching) "Finding channels…" else "Find Channels", hint = "Search your channels and TV guide", icon = Icons.Filled.Search, key = "find") {
                    if (!searching) {
                        searchMessage = null
                        searching = true
                    }
                })
                val blockable = matches.filter { it.channel.sourceId != SportsAddonSource.SOURCE_ID }
                if (blockable.isNotEmpty()) {
                    add(MuiItem("Not this channel", header = true, key = "not-this"))
                    blockable.forEach { m ->
                        add(MuiItem(m.channel.name, hint = "Tap to block", logo = m.channel.logo, key = m.channel.key) {
                            vm.repo.blockChannel(ev, m.channel.key)
                            LiveTvNotice.show("${m.channel.name} won't be used for this game")
                        })
                    }
                }
                add(MuiItem("Pick the right channel…", hint = "Choose a channel by name", icon = Icons.Filled.Tv, key = "pick") { step = FixStep.PICK })
                add(MuiItem("Done", icon = Icons.Filled.Check, key = "done") { onClose() })
            },
        )
        FixStep.PICK -> MuiChannelPickerMenu(
            vm = vm,
            title = "Pick the channel",
            context = ev.title,
            onPick = { chosen = it; step = FixStep.SCOPE },
            onClose = { step = FixStep.MAIN },
        )
        FixStep.SCOPE -> {
            val pick = chosen ?: return
            val networks = ev.broadcasts
            val league = SportsCatalog.league(ev.leagueId)
            val teams = ev.ordered(league?.sport ?: Sport.OTHER).map { it.team }
            if (networks.isEmpty() && teams.isEmpty() && league?.kind != LeagueKind.EVENT) {
                LaunchedEffect(pick.key) {
                    vm.repo.pickChannel(ev, pick.key)
                    LiveTvNotice.show("Saved: ${ev.title} on ${pick.name}")
                    onClose()
                }
                return
            }
            MuiMenu(
                title = "Use ${pick.name} for more games?",
                subtitle = (if (networks.isNotEmpty()) "On ${networks.take(3).joinToString(", ")}${if (networks.size > 3) "…" else ""}. " else "") +
                    "Their games will use ${pick.name} too.",
                onClose = { step = FixStep.PICK },
                wide = true,
                items = buildList {
                    networks.distinctBy { SportsMatcher.networkKey(it) }.take(6).forEach { n ->
                        add(MuiItem("Yes, every $n game", key = "net:$n") {
                            vm.repo.pickChannel(ev, pick.key, forNetwork = n)
                            LiveTvNotice.show("Saved: $n games use ${pick.name}")
                            onClose()
                        })
                    }
                    // A race series, a golf tour, a fight promotion: every event of it on this channel.
                    if (league?.kind == LeagueKind.EVENT) {
                        add(MuiItem("Yes, every ${league.name} event", key = "league") {
                            vm.repo.pickChannel(ev, pick.key, forLeague = true)
                            LiveTvNotice.show("Saved: ${league.name} events use ${pick.name}")
                            onClose()
                        })
                    }
                    teams.forEach { t ->
                        add(MuiItem("Yes, every ${t.name} game", key = "team:${t.id}") {
                            vm.repo.pickChannel(ev, pick.key, forTeam = t)
                            LiveTvNotice.show("Saved: ${t.name} games use ${pick.name}")
                            onClose()
                        })
                    }
                    add(MuiItem("Just this game", key = "just") {
                        vm.repo.pickChannel(ev, pick.key)
                        LiveTvNotice.show("Saved: ${ev.title} on ${pick.name}")
                        onClose()
                    })
                },
            )
        }
    }
}

/**
 * Edit League List (classic LeaguesPicker): turn leagues on or off for All Events
 * ([SportsSettings.hiddenLeagues] via [SportsCatalog]). The grouping is frozen when the menu
 * opens so rows never jump under the highlight; leagues you follow are locked on. Distinct from
 * the "Top bar" menu, which only edits which sport pills sit in the Mui top bar.
 */
@Composable
internal fun MuiEditLeaguesMenu(
    vm: SportsViewModel,
    settings: SportsSettings,
    follows: SportsFollows,
    onClose: () -> Unit,
) {
    val followed = remember(follows) { vm.repo.followedLeagueIds(follows) }
    // Frozen at open: toggling a league never reorders the list under the highlight.
    val groups = remember {
        val all = SportsCatalog.ordered(settings)
        Sport.entries.mapNotNull { s -> all.filter { it.sport == s }.takeIf { it.isNotEmpty() }?.let { s to it } }
    }
    var query by remember { mutableStateOf("") }
    var asking by remember { mutableStateOf(false) }
    var openSports by remember { mutableStateOf(emptySet<Sport>()) }

    if (asking) {
        MuiTextPrompt(
            "Search leagues", query,
            hint = "Filter by league or sport",
            onDone = { query = it; asking = false },
            onClose = { asking = false },
        )
        return
    }

    val q = query.trim().lowercase()
    val searching = q.isNotEmpty()
    val shown = if (!searching) groups else groups.mapNotNull { (s, list) ->
        val hits = if (s.label.lowercase().contains(q)) list else list.filter { it.name.lowercase().contains(q) || it.short.lowercase().contains(q) }
        if (hits.isEmpty()) null else s to hits
    }
    val scope = shown.flatMap { it.second }
    val kept = scope.count { it.id in followed }

    MuiMenu(
        title = "Edit League List",
        subtitle = "Leagues you follow always show. OK turns a league on or off.",
        onClose = onClose,
        wide = true,
        items = buildList {
            add(MuiItem(
                if (query.isBlank()) "Search leagues" else "Search: $query",
                hint = if (query.isBlank()) "Filter by league or sport" else "Tap to change or clear",
                icon = Icons.Filled.Search, key = "search",
            ) { asking = true })
            add(MuiItem(if (searching) "Turn these on" else "Turn all on", icon = Icons.Filled.Check, key = "all-on") {
                vm.repo.updateSettings { SportsCatalog.setShown(scope, true, followed, it) }
            })
            add(MuiItem(
                if (searching) "Turn these off" else "Turn all off",
                hint = if (kept > 0) "$kept you follow stay on" else null,
                icon = Icons.Filled.VisibilityOff, key = "all-off",
            ) {
                vm.repo.updateSettings { SportsCatalog.setShown(scope, false, followed, it) }
            })
            if (searching && shown.isEmpty()) {
                add(MuiItem("No leagues match that search.", header = true, key = "none"))
            }
            shown.forEach { (sport, list) ->
                val isOpen = searching || sport in openSports
                val total = groups.first { it.first == sport }.second
                val on = total.count { it.id in followed || SportsCatalog.shown(it, settings) }
                // Any league here that can be turned on and isn't: the row turns them on; otherwise off.
                val someOff = list.any { it.id !in followed && !SportsCatalog.shown(it, settings) }
                add(MuiItem(
                    "${sport.icon}  ${sport.label}",
                    hint = if (searching) "${list.size} found" else "$on of ${total.size} on",
                    key = "sport:${sport.name}",
                    expanded = isOpen,
                ) {
                    if (!searching) openSports = if (sport in openSports) openSports - sport else openSports + sport
                })
                if (isOpen) {
                    add(MuiItem(
                        if (someOff) "Turn all ${sport.label} on" else "Turn all ${sport.label} off",
                        key = "all:${sport.name}",
                        indent = true,
                    ) {
                        vm.repo.updateSettings { SportsCatalog.setShown(list, someOff, followed, it) }
                    })
                    list.forEach { l ->
                        val mine = l.id in followed
                        val leagueOn = mine || SportsCatalog.shown(l, settings)
                        add(MuiItem(
                            l.name,
                            hint = when {
                                mine -> "Following"
                                l.guideOnly -> "From your guide"
                                else -> null
                            },
                            selected = leagueOn,
                            key = "lg:${l.id}",
                            indent = true,
                        ) {
                            if (!mine) vm.repo.updateSettings { SportsCatalog.toggleShown(l, it) }
                        })
                    }
                }
            }
            add(MuiItem("Done", icon = Icons.Filled.Check, key = "done") { onClose() })
        },
    )
}

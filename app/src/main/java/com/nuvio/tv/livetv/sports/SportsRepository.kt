package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.mui.sameMatch
import com.nuvio.tv.livetv.mui.selectFollowingMatches
import com.nuvio.tv.livetv.mui.PLAYER_FOLLOWING_QUERY
import kotlinx.coroutines.flow.conflate
import com.nuvio.tv.livetv.ui.filterOrSame
import com.nuvio.tv.R
import android.content.Context
import android.util.Log
import com.nuvio.tv.livetv.data.EpgDatabase
import com.nuvio.tv.livetv.data.LiveTvChannelStore
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvLoadReport
import com.nuvio.tv.livetv.parental.ParentalControls
import com.nuvio.tv.livetv.player.LiveTvPlaybackController
import com.nuvio.tv.livetv.sports.probe.SportsProbeHistory
import com.nuvio.tv.livetv.sports.load.CrestProvider
import com.nuvio.tv.livetv.sports.load.RosterTeamBadge
import com.nuvio.tv.livetv.sports.load.SportsIdentityRuntime
import com.nuvio.tv.livetv.sports.load.SportsTsdbRuntime
import com.nuvio.tv.livetv.sports.load.TeamKind
import com.nuvio.tv.livetv.sports.load.TsdbRoundStoreMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Everything behind the Sports page: today's games from ESPN (refreshed every 30 seconds while
 * a game is on and you're looking, much less otherwise), sports found in your guide, and which
 * of your channels show each one. Kept on the device so the page opens straight away.
 */
@Singleton
class SportsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: LiveTvPreferences,
    private val liveRepo: LiveTvRepository,
    private val channelStore: LiveTvChannelStore,
    private val guideDb: EpgDatabase,
    private val playback: LiveTvPlaybackController,
    private val addonSource: SportsAddonSource,
    youTube: com.nuvio.tv.data.trailer.InAppYouTubeExtractor,
    private val probeHistory: SportsProbeHistory,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val feeds = SportsFeeds()
    // Official highlights and condensed games (ESPN, NHL, MLB, YouTube via TheSportsDB).
    private val videos = SportsVideos({ feeds.dataRaw(it) }, youTube)
    // In the app's cache (see SportsDiskCache); made again if "Clear cache" emptied it meanwhile.
    private val sportsDir = SportsDiskCache.directory(context.filesDir, context.cacheDir)
    private val dir: File get() = sportsDir.apply { mkdirs() }
    // Keep the optional guide index and parity checks on the existing test-channel gate.
    private val matcher = SportsMatcher(guideDb, sportsDir, sportsTable = com.nuvio.tv.BuildConfig.NUVIO_CHANNEL == "test",
        validateSportsTable = com.nuvio.tv.BuildConfig.NUVIO_CHANNEL == "test",
        checkpoint = ::matchingCheckpoint)

    private fun matchingCheckpoint() {
        if (com.nuvio.tv.livetv.data.BackgroundWork.onDemandPlaying.value) throw SportsMatchDeferred()
    }

    private fun requiredDuringPlayback(): Set<String> {
        val now = System.currentTimeMillis()
        val f = follows.value
        val current = events.value
        val restored = reminderContext.value
        val requiredEvents = if (restored.isEmpty()) current else object : AbstractList<SportsEvent>() {
            override val size: Int get() = current.size + restored.size
            override fun get(index: Int): SportsEvent =
                if (index < current.size) current[index] else restored[index - current.size]
        }
        return SportsPlaybackPolicy.requiredLeagues(settings.value, f, requiredEvents, SportsLive.pins.value, now)
    }

    private class ScoreRefreshDeferred : RuntimeException(null, null, false, false)

    private fun scoreCheckpoint(leagueId: String) {
        if (com.nuvio.tv.livetv.data.BackgroundWork.onDemandPlaying.value && leagueId !in requiredDuringPlayback()) {
            throw ScoreRefreshDeferred()
        }
    }

    // Sports on/off is chosen per profile (Settings → Menu & Features): the shared settings
    // carry the first profile's choice, and each other profile's own choice sits on top.
    val settings: StateFlow<SportsSettings> = combine(prefs.sportsSettingsJson, prefs.sportsShowInSidebar) { json, flag ->
        SportsSettings.fromJson(json).let { if (flag == null) it else it.copy(showInSidebar = flag) }
    }.stateIn(scope, SharingStarted.Eagerly, SportsSettings())

    private val savedFollows = prefs.sportsMineJson.map { SportsFollows.fromJson(it) }
        .shareIn(scope, SharingStarted.Eagerly, replay = 1)
    val follows: StateFlow<SportsFollows> = savedFollows.stateIn(scope, SharingStarted.Eagerly, SportsFollows())

    /**
     * League Networks: the channels whose names say they're a league's own channel (NFL Network,
     * NBA TV…), by network id. Found by name only, so it's redone only when the channel list
     * changes; channels you've hidden or locked are left out.
     */
    val leagueNetworks: StateFlow<Map<String, List<LiveChannel>>> = combine(
        channelStore.displayChannels
            .distinctUntilChangedBy { list -> list.size to list.fold(0) { h, c -> h * 31 + c.name.hashCode() } }
            .map { LeagueNetworks.find(it) }
            .flowOn(Dispatchers.Default),
        prefs.userState,
        prefs.settings
    ) { found, user, live ->
        found.mapValues { (_, list) ->
            list.filter { ch ->
                ch.key !in user.hiddenChannels && ch.groupId !in user.hiddenGroups && !user.hidesPlaylistOf(ch) &&
                    !ParentalControls.isLocked(ch.groupId, ch.group, live, user.lockedGroups) &&
                    !(ParentalControls.enabled(live) && live.lockAdultContent && ParentalControls.isAdult(ch.name))
            }
        }.filterValues { it.isNotEmpty() }
    }.stateIn(scope, SharingStarted.Lazily, emptyMap())

    private class LeagueData(val events: List<SportsEvent>, val fetchedAt: Long, val error: String?)

    private val leagueData = MutableStateFlow<Map<String, LeagueData>>(emptyMap())
    /** ESPN games from the day after tomorrow to a week ahead (updated a few times a day). */
    private val weekData = MutableStateFlow<Map<String, LeagueData>>(emptyMap())
    private val fixtureData = MutableStateFlow<Map<String, LeagueData>>(emptyMap())
    /**
     * Leagues you follow or show on My Teams: their games from a week ahead to five weeks ahead
     * (the week before that is in [weekData]), so a league's row runs well past this week; and
     * their results from the last [LEAGUE_BACK_DAYS] days, so a league that doesn't play every
     * week (Formula 1, the Champions League) still has its last race or round in its row.
     */
    private val aheadData = MutableStateFlow<Map<String, LeagueData>>(emptyMap())
    /** Followed teams' whole seasons from ESPN, by followed team key. */
    private val scheduleData = MutableStateFlow<Map<String, LeagueData>>(emptyMap())
    /** Non-league football (nuvio-data files): whole seasons, by league id. */
    private val tsdbData = MutableStateFlow<Map<String, LeagueData>>(emptyMap())
    private val tsdbTeams = java.util.concurrent.ConcurrentHashMap<String, List<TeamInfo>>()
    /** The app's own leagues filled from the nuvio-data files (WWE, MotoGP…): league id -> TheSportsDB id. */
    @Volatile private var tsdbAlias: Map<String, String> = emptyMap()
    private fun fromTsdb(id: String) = id.startsWith("tsdb/") || id in tsdbAlias
    private fun tsdbFileId(id: String) = tsdbAlias[id] ?: id.removePrefix("tsdb/")
    /** Games of teams looked up on a table (their card), by team key: so their game pages open. */
    private val lookedUp = MutableStateFlow<Map<String, LeagueData>>(emptyMap())
    /** Shows found in the guide, by day (the day's start). */
    private val guideListings = MutableStateFlow<SportsMatcher.GuideListings?>(null)
    private val titleExclusions = savedFollows.map { it.excludedGuideTitles }
        .distinctUntilChanged().map(::SportsGuideTitleExclusions)
    /**
     * The guide's sports with excluded titles left out. Set together with [guideListings], so a
     * search round works with its own guide hits; excluded titles changing regroups the last hits.
     */
    private val guideData = MutableStateFlow<Map<Long, List<SportsEvent>>>(emptyMap())

    private fun guideEvents(listings: SportsMatcher.GuideListings?, exclusions: SportsGuideTitleExclusions) =
        if (listings == null) emptyMap() else sportsCatching { listings.events(exclusions) }.getOrDefault(emptyMap())

    /** Only when something in it changed: everything built from the games is worked out again on a change. */
    private fun publishGuide(listings: SportsMatcher.GuideListings?) {
        val days = guideEvents(listings, SportsGuideTitleExclusions(follows.value.excludedGuideTitles))
        guideListings.value = listings
        if (days != guideData.value) guideData.value = days
    }
    /** Source choices are available offline, and also for leagues supplied by a later index. */
    private val _listingSourceLeagues = MutableStateFlow(
        SportsCatalog.all.filter(SportsEventListings::hasSourceChoice).mapTo(HashSet()) { it.id }.toSet()
    )
    val listingSourceLeagues: StateFlow<Set<String>> = _listingSourceLeagues.asStateFlow()

    /**
     * Some guide/fixture cards are replaced before `known`. Restore only an explicitly chosen
     * source; keep the normal event/known projections and SportsDB precedence unchanged.
     */
    internal val listingContext: Flow<List<SportsEvent>> = combine(
        fixtureData, tsdbData, guideData,
        follows.map { f -> f.listingSources.filterValues { it != SportsListingSource.BOTH } }.distinctUntilChanged()
    ) { fixtures, tsdb, guide, choices -> selectedListingContext(fixtures, tsdb, guide, choices) }
        .distinctUntilChanged().flowOn(Dispatchers.Default)

    private fun selectedListingContext(
        fixtures: Map<String, LeagueData>, tsdb: Map<String, LeagueData>,
        guide: Map<Long, List<SportsEvent>>, choices: Map<String, SportsListingSource>
    ): List<SportsEvent> {
        if (choices.isEmpty()) return emptyList()
        val scheduled = choices.filterValues { it == SportsListingSource.SCHEDULE }.keys
        val guideOnly = choices.filterValues { it == SportsListingSource.GUIDE }.keys
        val fixturesChosen = selectedFixtureEvents(fixtures, tsdb, scheduled)
        val guideChosen = if (guideOnly.isEmpty()) emptyList() else guide.values.asSequence().flatten()
            .filter { it.leagueId in guideOnly }.toList()
        return fixturesChosen + guideChosen
    }

    private fun selectedFixtureEvents(
        fixtures: Map<String, LeagueData>, tsdb: Map<String, LeagueData>, leagues: Set<String>
    ): List<SportsEvent> = if (leagues.isEmpty()) emptyList() else leagues.flatMap { id ->
        if (tsdb[id]?.events.isNullOrEmpty()) fixtures[id]?.events.orEmpty() else emptyList()
    }

    private val reminderContext: StateFlow<List<SportsEvent>> = combine(
        fixtureData, guideData, follows.map { it.reminders }.distinctUntilChanged()
    ) { fixtures, guide, reminders -> reminderEvents(fixtures, guide, reminders, System.currentTimeMillis()) }
        .distinctUntilChanged().flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private fun reminderEvents(
        fixtures: Map<String, LeagueData>, guide: Map<Long, List<SportsEvent>>,
        reminders: List<SportsReminder>, now: Long
    ): List<SportsEvent> {
        val ids = reminders.asSequence().filter { it.startMs in (now - 8 * HOUR)..(now + SportsMatcher.AHEAD_MS) }
            .map { it.eventId }.toSet()
        if (ids.isEmpty()) return emptyList()
        return (fixtures.values.asSequence().flatMap { it.events.asSequence() } + guide.values.asSequence().flatten())
            .filter { it.id in ids && SportsMatchingEvents.inWindow(it, now) }.distinctBy { it.id }.toList()
    }

    /** Resolve an explicitly opened cached card even after its source is hidden from listings. */
    fun eventById(eventId: String): SportsEvent? {
        events.value.firstOrNull { it.id == eventId }?.let { return it }
        known.value.firstOrNull { it.id == eventId }?.let { return it }
        val found = fixtureData.value.values.asSequence().flatMap { it.events.asSequence() }.firstOrNull { it.id == eventId }
            ?: guideData.value.values.asSequence().flatten().firstOrNull { it.id == eventId }
            ?: return null
        return SportsEventListings.withContext(emptyList(), listOf(found), System.currentTimeMillis()).first()
    }

    private fun matchingInputEvents(now: Long, s: SportsSettings, requested: Set<String> = emptySet()): List<SportsEvent> {
        val f = follows.value
        val choices = f.listingSources.filterValues { it != SportsListingSource.BOTH }
        val reminders = reminderEvents(fixtureData.value, guideData.value, f.reminders, now)
        val opened = addonJobs.keys.filter { id -> events.value.none { it.id == id } && known.value.none { it.id == id } }
            .mapNotNull(::eventById).filter { SportsMatchingEvents.inWindow(it, now) }
        if (choices.isEmpty() && reminders.isEmpty() && opened.isEmpty())
            return SportsMatchingEvents.select(events.value, known.value, s, now, requested)
        val context = selectedListingContext(fixtureData.value, tsdbData.value, guideData.value, choices)
        val guideLeagues = choices.filterValues { it == SportsListingSource.SCHEDULE }.keys +
            (reminders + opened).filter { it.source != EventSource.GUIDE }.map { it.leagueId }
        fun chosenGuide(event: SportsEvent) = event.source == EventSource.GUIDE &&
            (event.leagueId in choices || event.leagueId in guideLeagues)
        val all = SportsEventListings.withContext(known.value.filterNot(::chosenGuide), context + reminders + opened, now)
        // plainEvents is debounced. Use this scan's guide hits now, not the previous published
        // copies, so a newly restored schedule card gets channels in this same matching round.
        val guide = guideData.value.values.asSequence().flatten().filter { event ->
            event.source == EventSource.GUIDE && event.leagueId in guideLeagues
        }.toList()
        return SportsMatchingEvents.select(events.value.filterNot(::chosenGuide), all + guide, s, now, requested)
    }

    /** TheSportsDB's live rugby (match minute), read while a rugby game is on: see [RugbyLive]. */
    private val rugbyLive = MutableStateFlow<RugbyLive.Snapshot?>(null)
    @Volatile private var rugbyLiveReadAt = 0L

    /** TheSportsDB's TV listings (nuvio-data's sportsdb/tv.json): channels in many countries, for [events]. */
    private val tvData = MutableStateFlow<List<TvListing>>(emptyList())
    private val tvCache = SportsTvListings.Cache()
    private val tvCountries = settings.map { SportsTvListings.countriesFor(it) }.distinctUntilChanged()

    /** Last round's clock copies of schedule and guide events, by the event they were made from. */
    @Volatile private var timedCopies: Map<SportsEvent, SportsEvent> = java.util.IdentityHashMap()

    /** The newest data, before Score Delay: only [events] reads it. */
    private val withChannels: StateFlow<List<SportsEvent>> = combine(plainEvents(), tvData, tvCountries, TeamColors.version) { ev, tv, countries, _ ->
        val listed = runCatching { SportsTvListings.addChannels(ev, tv, countries, tvCache) }.getOrDefault(ev)
        // Each team in the same colours everywhere (see TeamColors).
        TeamColors.learnAll(listed)
        TeamColors.paintAll(listed)
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The artwork key typed in Sports settings reaches the poster lookups (see [SportsPosters]). */
    init {
        SportsPosters.setUserKey(settings.value.tsdbKey)
        scope.launch { settings.map { it.tsdbKey }.distinctUntilChanged().collect { SportsPosters.setUserKey(it) } }
        // The match card design and the logo provider reach the drawing code the same way.
        SportsLookPrefs.cardDesign = settings.value.cardDesign
        SportsLookPrefs.logoProvider = settings.value.logoProvider
        scope.launch { settings.map { it.cardDesign }.distinctUntilChanged().collect { SportsLookPrefs.cardDesign = it } }
        scope.launch {
            settings.map { it.logoProvider }.distinctUntilChanged().collect {
                SportsLookPrefs.logoProvider = it
                SportsLogoResolver.providerChanged()
            }
        }
    }

    /** Score Delay (Sports settings), see [SportsScoreDelay]. */
    private val scoreDelay = SportsScoreDelay()
    private val scoreDelayMs: StateFlow<Long> = settings.map { it.scoreDelaySeconds * 1_000L }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, settings.value.scoreDelaySeconds * 1_000L)
    /** Moves on when a held-back change is due, so it shows without waiting for new data. */
    private val delayTick = MutableStateFlow(0)

    /**
     * Every game and event on the page's days (yesterday to a week ahead), with your country's
     * channels from the TV listings, and scores as late as Score Delay says.
     */
    val events: StateFlow<List<SportsEvent>> = combine(withChannels, scoreDelayMs, delayTick) { ev, delayMs, _ ->
        scoreDelay.apply(ev, delayMs, System.currentTimeMillis())
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** What [plainEvents] worked out for everything that isn't an ESPN game, and what it was worked out from. */
    private class RestMemo(
        val f: Map<String, LeagueData>, val g: Map<Long, List<SportsEvent>>, val t: Map<String, LeagueData>,
        val minute: Long, val fp: Long, val rest: List<SportsEvent>
    )
    @Volatile private var restMemo: RestMemo? = null

    /** A number that changes when an ESPN or TheSportsDB game is added, moved or renamed, not when its score moves. */
    private fun restFingerprint(espn: List<SportsEvent>, t: Map<String, LeagueData>): Long {
        var h = espn.size.toLong()
        fun add(ev: SportsEvent) {
            val a = ev.away ?: return
            val b = ev.home ?: return
            h = h * 1_000_003L + ev.startMs
            h = h * 31L + a.team.name.hashCode()
            h = h * 31L + b.team.name.hashCode()
            h = h * 31L + ev.leagueId.hashCode()
        }
        espn.forEach(::add)
        t.values.forEach { d -> d.events.forEach(::add) }
        return h
    }

    private data class EventInputs(
        val l: Map<String, LeagueData>, val w: Map<String, LeagueData>, val f: Map<String, LeagueData>,
        val g: Map<Long, List<SportsEvent>>, val t: Map<String, LeagueData>
    )

    /**
     * Every game and event on the page's days (yesterday to a week ahead). Worked out once things
     * settle (a short pause after the last change), not once for every one of ~150 leagues as each
     * comes in: on slower boxes that alone kept the processor busy through a whole update round.
     */
    @OptIn(FlowPreview::class)
    private fun plainEvents(): StateFlow<List<SportsEvent>> = combine(
        combine(leagueData, weekData, fixtureData, guideData, tsdbData) { l, w, f, g, t -> EventInputs(l, w, f, g, t) },
        rugbyLive
    ) { inputs, rugby -> inputs to rugby }.debounce(400).map { (inputs, rugby) ->
        val (l, w, f, g, t) = inputs
        val now = System.currentTimeMillis()
        val workStart = System.nanoTime()
        val espn = RugbyLive.fixAll(l.values.flatMap { it.events } + w.values.flatMap { it.events }, rugby, now)
        // Only a score moving (the usual change, every few seconds while games are on) leaves
        // everything that isn't an ESPN game exactly as it was: reused instead of worked out again.
        val minute = now / 60_000L
        val fp = restFingerprint(espn, t)
        val memo = restMemo
        val rest: List<SportsEvent> = if (memo != null && memo.f === f && memo.g === g && memo.t === t && memo.minute == minute && memo.fp == fp) memo.rest else run {
        val copies = java.util.IdentityHashMap<SportsEvent, SportsEvent>()
        val guide = mergeWrestlingAirings(g.values.flatten()).map { timed(it, now, copies) }
        val from = dayStart(-DAYS_BACK - 1)
        val to = dayStart(DAYS_AHEAD + 2)
        val tsdbAll = t.values.flatMap { it.events }.filter { it.startMs in from until to || isPostponed(it) }.map { timed(it, now, copies) }
        // A league with TheSportsDB's schedule (WWE, MotoGP…) doesn't also take the older one.
        val tsdbLeagues = t.filterValues { it.events.isNotEmpty() }.keys
        val (tsdbNamed, tsdb) = tsdbAll.partition { it.home == null }
        // A scheduled event (sporting-events.org, TheSportsDB's races and shows) gives way to the
        // same event found in the guide: one of its league within 3 hours of its start (or, for
        // events with a date only, that day). Anything else in the guide doesn't hide it.
        val guideByLeague = guide.groupBy { it.leagueId }
        // Fights: only a listing of the same fight (both fighters named) counts as the same event;
        // the guide's general "Boxing" or another fight doesn't hide it. And when that listing has
        // already ended (a preview or early replay) while the fight is still on, the schedule's
        // entry is the one kept, so the fight shows as live with its own channels.
        val replacedGuide = HashSet<String>()
        val fixtures = (f.values.flatMap { it.events }.map { timed(it, now, copies) }.filter { it.leagueId !in tsdbLeagues } + tsdbNamed).filter { fx ->
            val same = guideByLeague[fx.leagueId].orEmpty()
            if (fx.hasTime) {
                val near = same.filter { kotlin.math.abs(it.startMs - fx.startMs) <= 3 * HOUR || sameShowShifted(it, fx) }
                val sides = if (SportsCatalog.league(fx.leagueId)?.sport == Sport.FIGHTING) SportsCatalog.fightSides(fx.title) else null
                if (sides == null) near.isEmpty()
                else {
                    val sameFight = near.filter { gEv ->
                        val text = SportsCatalog.norm(gEv.title + " " + (gEv.subtitle ?: ""))
                        sides.first.any { SportsCatalog.hasWord(text, it) } && sides.second.any { SportsCatalog.hasWord(text, it) }
                    }
                    val ended = sameFight.filter { it.state == GameState.POST && fx.state != GameState.POST }
                    if (sameFight.isNotEmpty() && ended.size == sameFight.size) { ended.forEach { replacedGuide += it.id }; true }
                    else sameFight.isEmpty()
                }
            }
            else {
                // A date only: anything of its league that day stands in for it, except for a fight
                // (a Zuffa card, say), which only gives way to a listing of the same fight.
                val sides = if (SportsCatalog.league(fx.leagueId)?.sport == Sport.FIGHTING) SportsCatalog.fightSides(fx.title) else null
                same.none { gEv ->
                    dayOf(gEv.startMs) == dayOf(fx.startMs) && (sides == null || SportsCatalog.norm(gEv.title + " " + (gEv.subtitle ?: "")).let { text ->
                        sides.first.any { SportsCatalog.hasWord(text, it) } && sides.second.any { SportsCatalog.hasWord(text, it) }
                    })
                }
            }
        }
        // Rugby: ESPN's match minute stays at 1', so TheSportsDB's minute (or the half) instead.

        // A match ESPN lists, found again in the guide (or a schedule file) under a guide-only
        // league of the same sport, shows once: the ESPN one, with its score. "The same match":
        // within 3 hours, with one of ESPN's team names in the title. Any sport, not just rugby.
        // (TheSportsDB's leagues count too: rugby league and cricket are also in the guide.)
        // Each game's team names made searchable once (not again for every guide show compared).
        val espnBySport = (espn + tsdb).filter { it.away != null && it.home != null }
            .groupBy { SportsCatalog.league(it.leagueId)?.sport }
            .mapValues { (_, list) ->
                list.map { r -> r.startMs to listOfNotNull(r.away, r.home).map { sd -> SportsCatalog.norm(sd.team.name).trim() }.filter { it.length >= 3 } }
                    .sortedBy { it.first }
            }
        fun coveredByEspn(ev: SportsEvent): Boolean {
            val league = SportsCatalog.league(ev.leagueId) ?: return false
            if (league.espnPath != null) return false
            val same = espnBySport[league.sport] ?: return false
            // Only games within 3 hours (the list is in start order).
            var i = same.binarySearchBy(ev.startMs - 3 * HOUR) { it.first }.let { if (it < 0) -it - 1 else it }
            while (i > 0 && same[i - 1].first >= ev.startMs - 3 * HOUR) i--
            var t: String? = null
            while (i < same.size && same[i].first <= ev.startMs + 3 * HOUR) {
                val text = t ?: SportsCatalog.norm(ev.title + " " + (ev.subtitle ?: "")).also { t = it }
                if (same[i].second.any { text.contains(it) }) return true
                i++
            }
            return false
        }
        timedCopies = copies
        ((fixtures + guide.filterNot { it.id in replacedGuide }).filterNot(::coveredByEspn) + tsdb).also { restMemo = RestMemo(f, g, t, minute, fp, it) }
        }
        // A game the feed last saw live that started long ago is over, whatever the saved copy says.
        SportsStale.fixAll((espn + rest).distinctBy { it.id }, now).also { out ->
            // Every change to any league works the whole list out again: how long that takes, for tuning.
            val ms = (System.nanoTime() - workStart) / 1_000_000
            if (ms >= 150) Log.i(TAG, "plainEvents: $ms ms for ${out.size} games")
        }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * A scheduled or guide event's state from the clock: these were worked out once, when the
     * file or guide was read (schedule files only every 12 hours), so a fight read in the morning
     * never went live, and one read mid-card could stay live too long.
     */
    private fun timed(ev: SportsEvent, now: Long, next: java.util.IdentityHashMap<SportsEvent, SportsEvent>): SportsEvent {
        // Only events without two teams (fights, races, shows): a team game's state comes from its feed.
        if (ev.source == EventSource.ESPN || !ev.hasTime || ev.state == GameState.OFF || ev.home != null || ev.away != null) return ev
        val end = ev.endMs ?: return ev
        val state = when {
            now >= end -> GameState.POST
            now >= ev.startMs -> GameState.LIVE
            else -> GameState.PRE
        }
        if (state == ev.state) return ev
        // The same copy as last round while its state hasn't moved, not a new one every round.
        val copy = timedCopies[ev]?.takeIf { it.state == state } ?: ev.copy(state = state)
        next[ev] = copy
        return copy
    }

    /**
     * Everything we know, for My Teams: the page's days plus your teams' whole seasons and the
     * non-league seasons. A game in both counts once (the fresher copy, from the page's days).
     */
    /** Moves on every minute, so games that are over by the clock stop showing as live without new data. */
    private val minuteTick: StateFlow<Long> = flow { while (true) { emit(System.currentTimeMillis() / 60_000L); delay(60_000L) } }
        .stateIn(scope, SharingStarted.Eagerly, System.currentTimeMillis() / 60_000L)

    private class KnownInputs(val ev: List<SportsEvent>, val extra: List<SportsEvent>)

    /**
     * Painted copies of [known]'s games, kept while the colours stay the same. Season games
     * used to be painted again every minute: thousands of new copies a minute, and a new list
     * each time, which made the Sports pages and the channel search work everything out again.
     */
    private object KnownPaint {
        var version = -1
        var lastEv: List<SportsEvent>? = null
        var lastExtra: List<SportsEvent>? = null
        var painted = java.util.IdentityHashMap<SportsEvent, SportsEvent>()
        /** Saved games shown as ended because they were live too long ago, by the saved copy. */
        var ended = java.util.IdentityHashMap<SportsEvent, SportsEvent>()
        var result: List<SportsEvent>? = null
    }

    val known: StateFlow<List<SportsEvent>> = combine(
        combine(events, scheduleData, tsdbData, aheadData, lookedUp) { ev, s, t, a, lu ->
            val seen = HashSet<String>(ev.size * 2)
            ev.forEach { seen += dedupeKey(it) }
            val extra = (a.values.flatMap { it.events } + s.values.flatMap { it.events } + t.values.flatMap { it.events } + lu.values.flatMap { it.events })
                .filter { seen.add(dedupeKey(it)) }
            KnownInputs(ev, extra)
        },
        TeamColors.version,
        minuteTick
    ) { inp, version, _ ->
        val k = KnownPaint
        // Saved schedules can be days old: a game they still call live is over, and one they
        // still call upcoming that started hours ago is left out (the scoreboard, in `ev`,
        // has the real result for recent days). Checked every minute, by the clock.
        val now = System.currentTimeMillis()
        val fresh = k.version != version || k.lastEv !== inp.ev || k.lastExtra !== inp.extra
        if (k.lastExtra !== inp.extra) k.ended = java.util.IdentityHashMap()
        // (What SportsStale.fixSaved does, keeping each ended copy so it isn't made again every minute.)
        val all = ArrayList<SportsEvent>(inp.ev.size + inp.extra.size)
        all.addAll(inp.ev)
        for (e in inp.extra) {
            if (!isPostponed(e) && SportsStale.isStalePre(e, now)) continue
            all += if (SportsStale.isStaleLive(e, now)) k.ended.getOrPut(e) { SportsStale.fix(e, now) } else e
        }
        if (fresh) {
            // Games further ahead come from team schedules and season files, which often have no
            // colours: the same ones as the page's own days and the rest of the app.
            TeamColors.learnAll(all)
            val keep = java.util.IdentityHashMap<SportsEvent, SportsEvent>(all.size * 2)
            if (k.version == version) for (e in all) {
                val p = k.painted[e]
                if (p != null) keep[e] = p
            }
            k.painted = keep
            k.version = version; k.lastEv = inp.ev; k.lastExtra = inp.extra
        }
        val out = all.map { e -> k.painted.getOrPut(e) { TeamColors.paint(e) } }
        // Nothing changed since last minute: the same list, so nothing downstream runs again.
        val last = k.result
        if (last != null && last.size == out.size && last.indices.all { last[it] === out[it] }) last
        else out.also { k.result = it }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * The same weekly wrestling show in the schedule file and in your guide, up to a day and a
     * bit apart: TheSportsDB sometimes files a US evening show under the wrong day (SmackDown,
     * Friday 8 pm Eastern, listed as Thursday 8 pm: midnight UTC put on the Friday date).
     * Your guide's airing is the real one, so the schedule's copy gives way to it.
     */
    private fun sameShowShifted(guide: SportsEvent, fx: SportsEvent): Boolean {
        if (SportsCatalog.league(fx.leagueId)?.sport != Sport.WRESTLING) return false
        if (kotlin.math.abs(guide.startMs - fx.startMs) > 30 * HOUR) return false
        val a = SportsCatalog.norm(wrestlingHeadline(guide.title)).trim()
        val b = SportsCatalog.norm(wrestlingHeadline(fx.title)).trim()
        return a.length >= 3 && b.length >= 3 && (a == b || a.contains(b) || b.contains(a))
    }

    /**
     * One wrestling show aired at different times (USA at 8 pm, a later or overseas feed at 1 am):
     * one entry, at the earliest airing, with every channel and its time. Airings of the same show
     * within 12 hours of the first count as one; next week's episode never does.
     */
    private fun mergeWrestlingAirings(guide: List<SportsEvent>): List<SportsEvent> {
        val (wrestling, rest) = guide.partition { SportsCatalog.league(it.leagueId)?.sport == Sport.WRESTLING }
        if (wrestling.size < 2) return guide
        val out = ArrayList<SportsEvent>(wrestling.size)
        val byShow = wrestling.groupBy { it.leagueId + "|" + SportsCatalog.norm(wrestlingHeadline(it.title)).trim() }
        for ((_, airings) in byShow) {
            var run = ArrayList<SportsEvent>()
            fun flush() {
                if (run.isEmpty()) return
                val first = run.first()
                out += if (run.size == 1) first else first.copy(
                    // On now if any airing is; otherwise the first airing's state.
                    state = if (run.any { it.state == GameState.LIVE }) GameState.LIVE else first.state,
                    guideHits = run.flatMap { it.guideHits }.distinctBy { (key, p) -> key + "|" + p.startMs },
                    endMs = run.mapNotNull { it.endMs }.maxOrNull() ?: first.endMs,
                    subtitle = first.subtitle ?: run.firstNotNullOfOrNull { it.subtitle },
                    word = first.word ?: run.firstNotNullOfOrNull { it.word }
                )
                run = ArrayList()
            }
            for (ev in airings.sortedBy { it.startMs }) {
                if (run.isNotEmpty() && ev.startMs - run.first().startMs > 12 * HOUR) flush()
                run += ev
            }
            flush()
        }
        return rest + out
    }

    private fun dedupeKey(ev: SportsEvent): String = ev.espnId?.let { "e:$it" } ?: ev.id

    private val _matches = MutableStateFlow<Map<String, List<ChannelMatch>>>(emptyMap())
    // The normal round honours these requests too (notably prelims and games with a saved link).
    // A pass that was already underway cannot replace a newer explicit result.
    private class GameSearch(val expiresAt: Long)
    private val gameSearches = mutableMapOf<String, GameSearch>()
    private val gameSearchLock = Mutex()
    private val matchSaveLock = Mutex()
    @Volatile private var initialMatchesRead = false
    private var channelEdits = 0L
    private val _addonLive = MutableStateFlow<Map<String, List<ChannelMatch>>>(emptyMap())

    /** Your channel order (Live TV › Playback › Backups & Game Channels), as Sports uses it. */
    val channelOrder: StateFlow<SportsChannelSort> = prefs.settings.map { SportsChannelSort.from(it) }
        .distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, SportsChannelSort())

    private class RankedMatches(
        val order: Pair<String, SportsChannelSort>,
        val playlists: Map<String, List<ChannelMatch>>,
        val addons: Map<String, List<ChannelMatch>>,
        val matches: Map<String, List<ChannelMatch>>,
    )

    // Used only by the single matches collector. Add-on lookups can update one game at a time.
    private var lastRankedMatches: RankedMatches? = null
    /**
     * Event id -> the channels showing it, best first, with your "Channels from" region's
     * channels moved up. That's done here, on what's already matched, so changing the region
     * never searches the guide again (with no region chosen this is the list as it was).
     */
    private val visiblePlaylistMatches = combine(_matches, titleExclusions) { existing, exclusions -> exclusions.visibleMatches(existing) }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())
    val matches: StateFlow<Map<String, List<ChannelMatch>>> = combine(
        visiblePlaylistMatches,
        settings.map { it.channelRegion }.distinctUntilChanged(),
        channelOrder,
        _addonLive
    ) { visible, region, sort, addon ->
        if (sort.enabled) return@combine rankGameMatches(visible, region, sort, addon)
        lastRankedMatches = null
        val m = if (region.isBlank()) visible else visible.mapValues { (_, list) -> ChannelRegions.regionFirst(list, region) }
        // Streams from your sports addons (HighFly…) go after your own channels.
        if (addon.isEmpty()) m else {
            val out = HashMap(m)
            for ((id, extra) in addon) if (extra.isNotEmpty()) out[id] = m[id].orEmpty() + extra
            out
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    private fun rankGameMatches(
        visible: Map<String, List<ChannelMatch>>,
        region: String,
        sort: SportsChannelSort,
        addons: Map<String, List<ChannelMatch>>,
    ): Map<String, List<ChannelMatch>> {
        val order = region to sort
        val previous = lastRankedMatches?.takeIf { it.order == order }
        val heights = HashMap<Pair<String, String?>, Int>()
        val ids = visible.keys + addons.keys
        val ranked = buildMap(ids.size) {
            for (id in ids) {
                val playlistMatches = visible[id].orEmpty()
                val addonMatches = addons[id].orEmpty()
                if (playlistMatches.isEmpty() && addonMatches.isEmpty()) continue
                val saved = previous?.takeIf { it.playlists[id] == visible[id] && it.addons[id] == addons[id] }
                    ?.matches?.get(id)
                val ordered = saved ?: sort.ordered(ChannelRegions.regionFirst(playlistMatches, region) + addonMatches) { match ->
                    val name = match.channel.name
                    heights.getOrPut(name to match.quality) { sportsMatchQuality(name, match.quality)?.height ?: 0 }
                }
                put(id, ordered)
            }
        }
        lastRankedMatches = RankedMatches(order, visible, addons, ranked)
        return ranked
    }

    /** Add-ons that give live game streams (Backups & Game Channels' order). */
    suspend fun liveStreamAddonNames(): List<String> = addonSource.liveStreamAddonNames()

    /** An explicit live lookup for one game, independent of the replay cache. */
    internal suspend fun liveAddonsForEndedGame(ev: SportsEvent): List<LiveChannel> = withContext(Dispatchers.IO) {
        addonSource.findLive(ev).map { it.channel }
    }

    // ---- games from the sports addons you have installed (see SportsAddonSource)

    private val _addonVod = MutableStateFlow<Map<String, List<ChannelMatch>>>(emptyMap())
    /** Finished games: event id -> their replays and highlights from your sports addons. */
    val vodMatches: StateFlow<Map<String, List<ChannelMatch>>> = _addonVod.asStateFlow()
    private val _vodAddons = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    /** Finished games, once looked for: event id -> names of your addons that offer replays at all (empty: none). */
    val vodAddons: StateFlow<Map<String, List<String>>> = _vodAddons.asStateFlow()
    private val _suggestNuvioSports = MutableStateFlow(false)
    /** Nuvio Live Sports isn't installed: a finished game with no replays recommends it. */
    val suggestNuvioSports: StateFlow<Boolean> = _suggestNuvioSports.asStateFlow()
    private val addonJobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    /**
     * A game page opened: look for it in your sports addons (live streams, or for a finished game its
     * replays and highlights). Nothing is asked until a game is opened; while it's open and nothing
     * is found yet, it looks again every minute and a half (streams appear close to the start).
     */
    fun openGame(ev: SportsEvent) {
        // Pre-warm schedule competitions for unfollowed teams in this match so Follow's
        // competition picker only shows competitions the team actually plays in this season.
        for (sd in ev.sides) {
            if (follows.value.followedTeam(sd.team) == null) {
                scope.launch(Dispatchers.IO) { runCatching { resolveCompetitionsFor(sd.team) } }
            }
        }
        findChannelsNow(ev)
        addonJobs.remove(ev.id)?.cancel()
        if (ev.state == GameState.POST) lookForVideos(ev)
        if (ev.state == GameState.POST) {
            // Already being looked for since the card was highlighted: carry on with that.
            synchronized(warmLock) {
                val w = warmJob
                if (warmId == ev.id && w != null && w.isActive) {
                    warmJob = null
                    warmId = null
                    if (warmAsking) {
                        addonJobs[ev.id] = w
                        return
                    }
                    // Still waiting its moment: ask right away instead.
                    w.cancel()
                }
            }
            if (vodFresh(ev.id)) return
        }
        addonJobs[ev.id] = scope.launch {
            var round = 0
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                val got = lookInAddons(ev)
                if (ev.state == GameState.POST || got || ++round >= 20) break
                delay(90_000L)
            }
        }
    }

    private val findJobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    /**
     * A game that's on (or about to be) with no channel yet was opened, or asked for with Hold OK:
     * look for its channels right now, on their own, instead of waiting for the next full search
     * (which can be ten minutes off), and keep looking every minute while the page is open.
     */
    fun findChannelsNow(ev: SportsEvent) {
        if (ev.state == GameState.POST || !ev.hasTime) return
        if (ev.startMs > System.currentTimeMillis() + SportsMatcher.AHEAD_MS) return
        if (!_matches.value[ev.id].isNullOrEmpty()) return
        if (findJobs[ev.id]?.isActive == true) return
        findJobs[ev.id] = scope.launch {
            var round = 0
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                if (findOnce(ev) || ++round >= 10 || viewers.value == 0) break
                delay(60_000L)
            }
        }
    }

    private suspend fun findOnce(ev: SportsEvent): Boolean = withContext(Dispatchers.Default) {
        val live = prefs.settings.first()
        val user = prefs.userState.first()
        val channels = matchChannels(live, user)
        if (channels.isEmpty()) return@withContext false
        _finding.update { it + 1 }
        try {
            val now = System.currentTimeMillis()
            val picks = SportsPickedChannels.resolve(settings.value, channelStore.displayChannels.value)
            val current = events.value.firstOrNull { it.id == ev.id } ?: ev
            val result = sportsCatching {
                matcher.match(SportsMatcher.Input(
                    events = listOf(current), channels = channels, quality = user.channelQuality,
                    shiftMs = live.epgOffsetMinutes * MINUTE, settings = picks, now = now, cacheSlots = false
                ))
            }.getOrNull() ?: return@withContext false
            val found = result.matches[ev.id].orEmpty()
            val took = System.currentTimeMillis() - now
            if (found.isEmpty()) {
                LiveTvLoadReport.add("Sports: looked for ${ev.title} directly: nothing yet (${took} ms)")
                return@withContext false
            }
            LiveTvLoadReport.add("Sports: found ${found.size} channels for ${ev.title} by looking for it directly in ${took} ms (${found.first().how})")
            _matches.update { it + (ev.id to found) }
            rebuildLiveScores()
            true
        } finally {
            _finding.update { it - 1 }
        }
    }

    private val vodAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val warmLock = Any()
    private var warmJob: kotlinx.coroutines.Job? = null
    private var warmId: String? = null
    @Volatile private var warmAsking = false

    /** Replays found for this game a few minutes ago at most: no need to ask again. */
    private fun vodFresh(eventId: String): Boolean =
        _addonVod.value[eventId]?.isNotEmpty() == true &&
            System.currentTimeMillis() - (vodAt[eventId] ?: 0L) < VOD_FRESH_MS

    /**
     * A finished game's card is highlighted: start looking for its replays now (after a moment, so
     * moving across cards asks for nothing), so they're there when the game is opened. Only the
     * card you're on is looked for.
     */
    fun warmGame(ev: SportsEvent) {
        if (ev.state != GameState.POST) return
        synchronized(warmLock) {
            if (warmId == ev.id && warmJob?.isActive == true) return
            if (addonJobs.containsKey(ev.id) || vodFresh(ev.id)) return
            warmJob?.cancel()
            warmId = ev.id
            warmAsking = false
            warmJob = scope.launch {
                delay(WARM_DELAY_MS)
                warmAsking = true
                lookForVideos(ev)
                lookInAddons(ev)
            }
        }
    }

    // ---- official videos (see SportsVideos)

    private val _videos = MutableStateFlow<Map<String, List<ChannelMatch>>>(emptyMap())
    /** Finished games: event id -> their official highlights, recaps and condensed games. */
    val videoMatches: StateFlow<Map<String, List<ChannelMatch>>> = _videos.asStateFlow()
    private val videoAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val videoJobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    /** A finished game's official videos, looked for once (again after a while: they keep coming for a few hours). */
    private fun lookForVideos(ev: SportsEvent) {
        if (ev.state != GameState.POST) return
        val at = videoAt[ev.id]
        val have = _videos.value[ev.id]
        val fresh = if (have.isNullOrEmpty()) VIDEO_EMPTY_FRESH_MS else VIDEO_FRESH_MS
        if (at != null && System.currentTimeMillis() - at < fresh) return
        if (videoJobs[ev.id]?.isActive == true) return
        videoJobs[ev.id] = scope.launch {
            try {
                val espn = runCatching { summaryFor(ev)?.videos }.getOrNull().orEmpty()
                val found = videos.find(ev, espn).map { SportsVideos.match(it) }
                _videos.update { it + (ev.id to found) }
                videoAt[ev.id] = System.currentTimeMillis()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                _videos.update { if (it.containsKey(ev.id)) it else it + (ev.id to emptyList()) }
            } finally {
                videoJobs.remove(ev.id)
            }
        }
    }

    /** A picked video ready to play (NHL's and YouTube's links are worked out now); null: it can't be. */
    suspend fun playableVideo(ch: LiveChannel): LiveChannel? =
        if (SportsVideos.needsResolving(ch)) videos.playable(ch) else ch

    /** One look through your sports addons for [ev], shown add-on by add-on as each answers; true when something was found. */
    private suspend fun lookInAddons(ev: SportsEvent): Boolean {
        fun show(found: SportsAddonSource.Found, done: Boolean) {
            if (done || found.live.isNotEmpty()) _addonLive.update { it + (ev.id to found.live) }
            if (done || found.vod.isNotEmpty()) _addonVod.update { it + (ev.id to found.vod) }
            _vodAddons.update { it + (ev.id to found.vodAddons) }
            _suggestNuvioSports.value = found.suggestNuvioSports
        }
        val found = try {
            addonSource.find(ev) { show(it, false) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        if (found != null) {
            show(found, true)
            if (ev.state == GameState.POST) vodAt[ev.id] = System.currentTimeMillis()
        } else if (ev.state == GameState.POST) {
            // Couldn't ask: show the "nothing found" text rather than "looking" forever.
            _addonVod.update { it + (ev.id to emptyList()) }
        }
        return found != null && (found.live.isNotEmpty() || found.vod.isNotEmpty())
    }

    /** The game page was closed: stop looking. */
    fun closeGame(eventId: String) {
        findJobs.remove(eventId)?.cancel()
        addonJobs.remove(eventId)?.cancel()
    }

    /** Live TV's "Switch to a backup channel" setting: also covers moving to another channel showing the game. */
    private val backupOn: StateFlow<Boolean> = prefs.settings.map { it.autoBackupChannel }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, true)

    init {
        // A channel showing a live game won't play or keeps freezing: the player asks here for
        // the next one showing it (wherever the game was started from: here, the Calendar, a
        // reminder, the guide).
        playback.gameFailover = ::nextChannelForGame
        playback.onBackupSwitched = { failed -> probeHistory.recordBackup(prefs.currentProfile, failed) }
        watchDelayedScores()
        // A game picked to watch, or streams found in your sports add-ons: the player's score,
        // game card and game panel follow them straight away.
        scope.launch(com.nuvio.tv.livetv.data.BackgroundWork.quiet) {
            combine(_addonLive, SportsLive.picked) { _, _ -> Unit }.collect { runCatching { rebuildLiveScores() } }
        }
        // Excluded titles changed: regroup the last guide hits without searching the guide again.
        scope.launch(com.nuvio.tv.livetv.data.BackgroundWork.quiet) {
            titleExclusions.drop(1).collect { exclusions ->
                val days = guideEvents(guideListings.value, exclusions)
                if (days != guideData.value) guideData.value = days
            }
        }
    }

    /**
     * The next channel for the game [failedKey] is showing: its other copies (FHD, HD, SD) first,
     * then the other channels sure to be showing it, in the game page's order (your region first).
     */
    private fun nextChannelForGame(failedKey: String, canTry: (LiveChannel) -> Boolean): LiveChannel? {
        if (!backupOn.value) return null
        val now = System.currentTimeMillis()
        val evs = events.value.associateBy { it.id }
        val list = matches.value.entries.firstOrNull { (id, l) ->
            val ev = evs[id] ?: return@firstOrNull false
            val on = ev.state == GameState.LIVE || (ev.state == GameState.PRE && ev.startMs - now < 15 * MINUTE)
            on && l.any { it.channel.key == failedKey && (it.sure || it.score >= 150) }
        }?.value ?: return null
        val failed = list.first { it.channel.key == failedKey }
        val copyKey = SportsMatcher.copyKey(failed.channel)
        val left = list.filter { canTry(it.channel) }
        val copies = left.filter { SportsMatcher.copyKey(it.channel) == copyKey }
        val others = left.filter { (it.sure || it.score >= 150) && it !in copies }
        return (copies + others).firstOrNull()?.channel
    }

    /** A live game and the other channels showing it (see [gameChannelsFor]). */
    data class GameChannels(
        val title: String,
        val channels: List<LiveChannel>,
        /** The game, and how each channel was matched to it (for what its guide says). */
        val event: SportsEvent? = null,
        val matched: Map<String, ChannelMatch> = emptyMap(),
        private val addonStreamLabel: String = "Add-on stream"
    ) {
        /** What [ch]'s guide says about the game ([onNow]: what's on it now), for the backup lists. */
        internal fun guideFor(ch: LiveChannel, onNow: com.nuvio.tv.livetv.model.EpgProgram?, now: Long, use24h: Boolean): GuideLine? {
            val ev = event ?: return null
            val m = matched[ch.key] ?: return null
            // An add-on's stream of the game has no guide: it's the game itself.
            if (ch.sourceId == SportsAddonSource.SOURCE_ID) return GuideLine(GuideKind.NOW, addonStreamLabel, null)
            return guideLine(ev, m, onNow, now, use24h)
        }
    }

    /** The live game (or one starting within 15 minutes) [channelKey] is sure to be showing, and its channel list. */
    private fun liveGameOn(channelKey: String): Pair<SportsEvent, List<ChannelMatch>>? {
        val now = System.currentTimeMillis()
        val evs = events.value.associateBy { it.id }
        var game: SportsEvent? = null
        val list = matches.value.entries.firstOrNull { (id, l) ->
            val ev = evs[id] ?: return@firstOrNull false
            val on = ev.state == GameState.LIVE || (ev.state == GameState.PRE && ev.startMs - now < 15 * MINUTE)
            (on && l.any { it.channel.key == channelKey && (it.sure || it.score >= 150) }).also { if (it) game = ev }
        }?.value ?: return null
        return (game ?: return null) to list
    }

    /**
     * The player's backup lists (Right twice, the bar's Backups button): the live game (or one
     * starting within 15 minutes) that [channelKey] is showing, and every other channel showing it
     * in the game page's order (your region first), the same channels "won't play" moves through,
     * then the game's streams from your sports add-ons. [exclude]: channels the list already shows
     * (this channel's own copies). Null when the channel isn't showing a game we know of, Sports is
     * off, or there is nothing else.
     */
    fun gameChannelsFor(channelKey: String, exclude: Set<String> = emptySet()): GameChannels? {
        if (!settings.value.showInSidebar) return null
        val (ev, list) = liveGameOn(channelKey) ?: return null
        val playing = list.first { it.channel.key == channelKey }
        val copyKey = SportsMatcher.copyKey(playing.channel)
        val picked = list.asSequence()
            .filter { it.channel.key != channelKey && it.channel.key !in exclude }
            // Your channels, then the game's streams from your sports add-ons (official videos stay on the game page).
            .filter { it.channel.sourceId != SportsVideos.SOURCE_ID }
            .filter { it.sure || it.score >= 150 || SportsMatcher.copyKey(it.channel) == copyKey }
            .distinctBy { it.channel.key }
            .toList()
        val others = picked.map { it.channel }
        if (others.isEmpty()) return null
        val league = SportsCatalog.league(ev.leagueId)
        val sides = if (league != null) ev.ordered(league.sport) else ev.sides
        val title = if (sides.size == 2) sides.joinToString(" vs ") { it.team.name } else ev.title
        return GameChannels(title, others, ev, picked.associateBy { it.channel.key }, context.getString(R.string.sports_repo_addon_stream))
    }

    private val liveLookAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val liveLookJobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    /**
     * A live game (or one starting within half an hour) is being watched or picked somewhere other
     * than its game page (the player, Quick Channels' Games list, Multiview): its streams from your
     * sports add-ons are looked for, so they show next to your channels. Asked once every few
     * minutes at most; nothing when the game page is already looking.
     */
    fun lookForLiveStreams(ev: SportsEvent) {
        if (!settings.value.showInSidebar) return
        val now = System.currentTimeMillis()
        val on = ev.state == GameState.LIVE || (ev.state == GameState.PRE && ev.startMs - now < 30 * MINUTE)
        if (!on) return
        if (addonJobs[ev.id]?.isActive == true || liveLookJobs[ev.id]?.isActive == true) return
        if (now - (liveLookAt[ev.id] ?: 0L) < LIVE_LOOK_MS) return
        liveLookAt[ev.id] = now
        liveLookJobs[ev.id] = scope.launch {
            try { lookInAddons(ev) } finally { liveLookJobs.remove(ev.id) }
        }
    }

    fun lookForLiveStreams(eventId: String) {
        events.value.firstOrNull { it.id == eventId }?.let { lookForLiveStreams(it) }
    }

    /** The game [channelKey] is showing (if any): its add-on streams (see [lookForLiveStreams]). */
    fun lookForStreamsOn(channelKey: String) {
        if (!settings.value.showInSidebar) return
        liveGameOn(channelKey)?.first?.let { lookForLiveStreams(it) }
    }

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()
    private val _matching = MutableStateFlow(false)
    /** Looking through your channels and guide (the first time takes a few seconds). */
    /** Games being looked for one at a time (see [findChannelsNow]). */
    private val _finding = MutableStateFlow(0)
    val matching: StateFlow<Boolean> = combine(_matching, _finding) { all, one -> all || one > 0 }
        .stateIn(scope, SharingStarted.Eagerly, false)
    private val _problem = MutableStateFlow<String?>(null)
    /** Something went wrong getting scores (shown quietly on the page). */
    val problem: StateFlow<String?> = _problem.asStateFlow()
    private val _updatedAt = MutableStateFlow(0L)
    val updatedAt: StateFlow<Long> = _updatedAt.asStateFlow()

    private val _playerFollowing = MutableStateFlow<List<SportsEvent>?>(null)
    /** The play bar's Following games, kept ready in the background; null until the saved games are read. */
    internal val playerFollowing: StateFlow<List<SportsEvent>?> = _playerFollowing.asStateFlow()

    private val _playerChannels = MutableStateFlow<Map<String, LiveChannel>>(emptyMap())
    /** The channel for each of [playerFollowing]'s games, also one matched under another provider's id. */
    internal val playerChannels: StateFlow<Map<String, LiveChannel>> = _playerChannels.asStateFlow()

    /** Only reads last session's games, for a play bar opened before anything has read them. */
    internal fun prepareFollowing() {
        scope.launch {
            runCatching { readSavedOwn() }.onSuccess { startPlayerFollowing() }
                .onFailure { Log.w(TAG, "Saved games not read", it) }
        }
    }

    private var shownMatchJob: kotlinx.coroutines.Job? = null
    private val shownMatchTried = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Channels for the few games the play bar is showing that have none yet, in one pass. Stands in for
     * the full search, which opening Sports runs and a playing video should not.
     */
    internal fun findChannelsForShown(shown: List<SportsEvent>) {
        if (shownMatchJob?.isActive == true) return
        val now = System.currentTimeMillis()
        val wanted = shown.filter {
            it.state != GameState.POST && it.hasTime && it.startMs <= now + SportsMatcher.AHEAD_MS &&
                _matches.value[it.id].isNullOrEmpty() && now - (shownMatchTried[it.id] ?: 0L) > 10 * MINUTE
        }
        if (wanted.isEmpty()) return
        wanted.forEach { shownMatchTried[it.id] = now }
        shownMatchJob = scope.launch(Dispatchers.Default) {
            sportsCatching {
                val live = prefs.settings.first()
                val user = prefs.userState.first()
                val channels = matchChannels(live, user)
                if (channels.isNotEmpty()) {
                    val picks = SportsPickedChannels.resolve(settings.value, channelStore.displayChannels.value)
                    val found = matcher.match(SportsMatcher.Input(
                        events = wanted, channels = channels, quality = user.channelQuality,
                        shiftMs = live.epgOffsetMinutes * MINUTE, settings = picks,
                        now = System.currentTimeMillis(), cacheSlots = false
                    )).matches.filterValues { it.isNotEmpty() }
                    if (found.isNotEmpty()) {
                        _matches.update { it + found }
                        rebuildLiveScores()
                    }
                }
            }.onFailure { Log.w(TAG, "Channels for the shown games not found", it) }
        }
    }

    /** Set while the play bar is building its row, so the list is brought up to date for it. */
    internal val playerFollowingWanted = MutableStateFlow(false)
    private val followingStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun startPlayerFollowing() {
        if (followingStarted.compareAndSet(false, true)) {
            scope.launch(com.nuvio.tv.livetv.data.BackgroundWork.quiet) { keepPlayerFollowingReady() }
        }
    }

    /**
     * Rebuilds [playerFollowing] as games, scores or follows change. Never under a playing video,
     * unless the play bar or the Sports page is asking for it.
     */
    private suspend fun keepPlayerFollowingReady() {
        val mayBuild = combine(
            combine(viewers, playerFollowingWanted) { v, wanted -> v > 0 || wanted },
            com.nuvio.tv.livetv.data.BackgroundWork.onDemandPlaying,
            com.nuvio.tv.livetv.data.BackgroundWork.nuvioPlaying,
            com.nuvio.tv.livetv.ui.LiveTvFullscreen.active,
        ) { asked, onDemand, nuvio, fullscreen -> asked || !(onDemand || nuvio || fullscreen) }
        // The games read from disk take a moment to reach [known].
        delay(500)
        merge<Any>(events, known, matches, follows, settings, listingContext, minuteTick).conflate().collect {
            mayBuild.first { it }
            sportsCatching {
                val now = System.currentTimeMillis()
                val f = follows.value
                val all = SportsEventListings.withContext(known.value, listingContext.first(), now)
                // The play bar only exists over a playing channel, so there are channels.
                val page = SportsPageLists.build(
                    this@SportsRepository, PLAYER_FOLLOWING_QUERY, events.value, all, matches.value, f, settings.value, true, now
                )
                val list = selectFollowingMatches(sportsPageFor(PLAYER_FOLLOWING_QUERY, page)?.rows, f, now)
                // Worked out here so the bar doesn't search all games for each card as it draws.
                val found = matches.value
                val pool by lazy { events.value + all }
                _playerChannels.value = buildMap {
                    for (ev in list) {
                        val channel = found[ev.id]?.firstOrNull()?.channel ?: pool.firstNotNullOfOrNull { other ->
                            if (other.id != ev.id && sameMatch(other, ev)) found[other.id]?.firstOrNull()?.channel else null
                        }
                        if (channel != null) put(ev.id, channel)
                    }
                }
                list
            }.onSuccess { _playerFollowing.value = it }
                .onFailure { Log.w(TAG, "Play bar games not rebuilt", it) }
            // Several leagues land one after another during a refresh: rebuild at most every 2 s.
            delay(2_000)
        }
    }

    private val savedOwnLock = Mutex()
    private var savedOwn: Set<String>? = null

    /** Reads last session's games for your own and the page's leagues, once. Returns those leagues' ids. */
    private suspend fun readSavedOwn(): Set<String> = savedOwnLock.withLock {
        savedOwn?.let { return@withLock it }
        // The Sports page's own leagues (yours and your region's) first, at normal speed: the
        // background threads are busy with the guide at start-up, and reading everything there
        // took over 20 seconds before the page had anything to show.
        val first = runCatching {
            val f = SportsFollows.fromJson(prefs.sportsMineJson.first())
            val st = SportsSettings.fromJson(prefs.sportsSettingsJson.first())
                .copy(showInSidebar = prefs.sportsShowInSidebarNow())
            SportsCatalog.leagues.filter { it.espnPath != null && (isMine(it, f) || SportsCatalog.shown(it, st)) }.map { it.id }.toSet()
        }.getOrDefault(emptySet())
        withContext(Dispatchers.IO) { runCatching { leagueData.update { it + readSavedScores(first) } } }
        withContext(Dispatchers.IO) {
            runCatching {
                val mine = SportsFollows.fromJson(prefs.sportsMineJson.first())
                val saved = readSavedAhead(mine)
                // Anything fetched meanwhile is newer than the saved copy.
                if (saved.isNotEmpty()) aheadData.update { saved + it }
                readSavedMine(mine)
            }
        }
        savedOwn = first
        first
    }

    private val viewers = MutableStateFlow(0)
    private val foreground = MutableStateFlow(true)
    private val kick = MutableStateFlow(0)
    @Volatile private var started = false
    /** The saved games are read (see [start]); channel searching waits for it. */
    private val cacheLoaded = MutableStateFlow(false)

    /** Starts the background updates (once). Called by the app as it starts. */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch {
            com.nuvio.tv.livetv.data.BackgroundWork.onDemandPlaying.collect { playing ->
                kick.value++
                if (!playing && matchMissed) matchKick.value++
            }
        }
        scope.launch {
            // Reading the saved scores is a lot of work at start-up: low priority, so the screen
            // and the video come first.
            val t0 = System.currentTimeMillis()
            val first = readSavedOwn()
            scope.launch(Dispatchers.IO) { runCatching { preloadSavedTables(SportsFollows.fromJson(prefs.sportsMineJson.first())) } }
            val tFirst = System.currentTimeMillis()
            startPlayerFollowing()
            scope.launch(com.nuvio.tv.livetv.data.BackgroundWork.quiet) { loadSavedTv() }
            // The other leagues' saved scores (well over a hundred files) are read when something
            // needs them (the Sports page, a Home Sports row, a followed game) or a few minutes after
            // Home is drawn, not at start-up: that read took the processor and memory Home needed.
            awaitOtherLeaguesWanted()
            withContext(com.nuvio.tv.livetv.data.BackgroundWork.quiet) { runCatching { loadCache(skip = first) } }
            cacheLoaded.value = true
            LiveTvLoadReport.add(
                "Sports: saved scores read in ${(System.currentTimeMillis() - t0) / 1000.0} s (${leagueData.value.size} leagues; " +
                    "${first.size} of the page's own in ${(tFirst - t0) / 1000.0} s)"
            )
            awaitFirstRound()
            runCatching { updateLoop() }.onFailure { Log.w(TAG, "Sports updates stopped", it) }
        }
        scope.launch { matchLoop() }
    }

    /** A Home Sports row is shown: it lists games from every league, so their saved scores are read now. */
    fun wantAllSavedScores() { otherLeaguesWanted.value = true }

    private val otherLeaguesWanted = MutableStateFlow(false)

    private suspend fun awaitOtherLeaguesWanted() {
        val t0 = System.currentTimeMillis()
        while (viewers.value == 0 && !otherLeaguesWanted.value && !followedGameOn() && SportsLive.pins.value.isEmpty() &&
            !com.nuvio.tv.livetv.startup.AppSettled.settledFor(OTHER_LEAGUES_AFTER_HOME, OTHER_LEAGUES_FALLBACK)
        ) {
            withTimeoutOrNull(1_000) { combine(viewers, otherLeaguesWanted) { v, w -> v > 0 || w }.first { it } }
        }
        val waited = System.currentTimeMillis() - t0
        if (waited > 1_000) LiveTvLoadReport.add("Sports: other leagues' saved scores read ${waited / 1000} s after start-up")
    }

    /**
     * The first scores round (network) waits, so it doesn't land while Home is loading: until
     * the Sports page opens, a followed team is playing with Scoring Alerts on, or Home has been
     * up for a while (or the app has been, when it opened straight on Live TV). The saved scores
     * show meanwhile.
     */
    private suspend fun awaitFirstRound() {
        val t0 = System.currentTimeMillis()
        while (viewers.value == 0 && !followedGameOn() &&
            !com.nuvio.tv.livetv.startup.AppSettled.settledFor(FIRST_ROUND_AFTER_HOME, FIRST_ROUND_FALLBACK)
        ) {
            withTimeoutOrNull(1_000) { viewers.first { it > 0 } }
        }
        LiveTvLoadReport.add("Sports: first update ${(System.currentTimeMillis() - t0) / 1000} s after the saved scores")
    }

    /** A followed team's game on now (by the clock, from the saved scores), with Scoring Alerts on. */
    private fun followedGameOn(): Boolean {
        val f = follows.value
        val alerts = settings.value.scoringAlerts && f.teams.isNotEmpty()
        val picked = f.alertGames.mapTo(HashSet()) { it.eventId }
        if (!alerts && picked.isEmpty()) return false
        val now = System.currentTimeMillis()
        return (leagueData.value.values + weekData.value.values).any { d ->
            d.events.any { ev ->
                ev.hasTime && ev.state != GameState.POST && now >= ev.startMs - 5 * MINUTE && now < endEstimate(ev) &&
                    (ev.id in picked || (alerts && ev.sides.any { f.followsTeam(ev.leagueId, it.team.id) }))
            }
        }
    }

    /** The page shows every league (anything but My Sports), not only what you follow. */
    @Volatile private var viewAll = false

    /** What the page shows decides which leagues are kept fresh every half minute (see [updateOnce]). */
    fun setViewScope(all: Boolean) {
        if (viewAll == all) return
        viewAll = all
        kick.value++
    }

    /** The Sports page (or a game) is on screen: keep scores fresh. */
    fun setViewing(on: Boolean) {
        if (!on && viewers.value <= 1) viewAll = false
        viewers.update { (it + if (on) 1 else -1).coerceAtLeast(0) }
        if (on) {
            // L2: crest index loads off the main thread on first Sports surface open.
            SportsLogoResolver.warm(context)
            scope.launch(Dispatchers.IO) { SportsIdentityRuntime.ensureStoreLoadedOffMain(context) }
            liveRepo.ensureLoaded(updateCheckDelayMs = 20_000)
            kick.value++
            // Nothing matched yet (or not for a while): do it now, don't wait for the next round.
            // (or one was put off while the app was away / video was playing, or the last one is
            // hours old).
            if (_matches.value.isEmpty() || matchMissed || System.currentTimeMillis() - lastMatchAt > SAFETY_ROUND) kickMatch("Sports page opened")
        }
    }

    fun setForeground(on: Boolean) {
        foreground.value = on
        if (on) {
            kick.value++
            // Something changed while the app was away: find channels for it now.
            if (matchMissed) kickMatch("app back in front")
        }
    }

    /** Update now (the page's refresh, a day picked). */
    fun refreshNow() {
        forceAll = true
        forceExtras = true
        kick.value++
    }

    /**
     * Single background pass for [SportsBackgroundRefreshWorker].
     * Reuses the real playback gate ([BackgroundWork.onDemandPlaying], [watching], [videoBusy]),
     * memory/disk guards ([memoryTight], [enforceWorkingSetCaps]), and picture/priority gates.
     */
    suspend fun runBackgroundRefresh(): Result<Unit> = withContext(com.nuvio.tv.livetv.data.BackgroundWork.quiet) {
        if (!settings.value.showInSidebar && viewers.value == 0) return@withContext Result.success(Unit)
        if (com.nuvio.tv.livetv.data.BackgroundWork.onDemandPlaying.value || videoBusy()) {
            return@withContext Result.success(Unit)
        }
        if (memoryTight()) return@withContext Result.success(Unit)
        val now = System.currentTimeMillis()
        sportsCatching {
            // Refresh v2 Step 3: cancellation lands at phase boundaries.
            // sportsCatching rethrows CancellationException, so an ensureActive
            // throw unwinds the whole pass. Blocking OkHttp execute() calls
            // inside a phase still run to their socket timeout; per-unit HTTP
            // cancellation arrives with the Step 4 unit engine.
            ensureActive()
            enforceWorkingSetCaps()
            ensureActive()
            liveRepo.ensureLoaded(updateCheckDelayMs = 20_000)
            ensureActive()
            liveRepo.refreshIfStale()
            ensureActive()
            updateOnce(now)
            ensureActive()
            updateRugbyLive(now)
            ensureActive()
            if (!com.nuvio.tv.livetv.data.BackgroundWork.onDemandPlaying.value && !videoBusy()) {
                updateWeek(now, force = false)
                ensureActive()
                updateTsdb(now, force = false)
                ensureActive()
                updateFixtures(requiredOnly = false)
                ensureActive()
                // Warm team crests (P1/P3/P4), league/design marks (P2), and Live TV channel logos (P5).
                if (com.nuvio.tv.livetv.data.PerformanceModeController.showPictures.value &&
                    !com.nuvio.tv.livetv.data.BackgroundWork.onDemandPlaying.value &&
                    !videoBusy()
                ) {
                    ensureActive()
                    val teamsToWarm = buildBackgroundCrestList(now)
                    if (teamsToWarm.isNotEmpty()) {
                        SportsLogoResolver.prefetch(context, teamsToWarm)
                    }
                    ensureActive()

                    // Priority 2: league & design marks for followed, pinned, and smart-pinned leagues (cap 20).
                    val f = follows.value
                    val priorityLeagueIds = (followedLeagueIds(f) + smartPinIds(f)).distinct().take(20)
                    SportsLeagueLogos.install(context)
                    val leagueUrls = buildList {
                        for (id in priorityLeagueIds) {
                            SportsLeagueLogos.urlFor(id)?.takeIf { it.isNotBlank() }?.let(::add)
                            SportsLeagueLogos.cardUrl(id)?.takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                    if (leagueUrls.isNotEmpty()) {
                        SportsLogoResolver.prefetchUrls(context, leagueUrls, maxCount = 40)
                    }
                    ensureActive()

                    // Priority 5: Live TV channel logos (cap 60), matched-to-live-games first.
                    if (!com.nuvio.tv.livetv.data.PerformanceModeController.prioritized &&
                        !com.nuvio.tv.livetv.data.BackgroundWork.onDemandPlaying.value &&
                        !videoBusy()
                    ) {
                        val matchedKeys = matches.value.values.asSequence()
                            .flatMap { it.asSequence() }
                            .map { it.channel.key }
                            .toHashSet()
                        val allChannels = channelStore.displayChannels.value
                        val prioritizedLogoUrls = buildList(60) {
                            for (ch in allChannels) {
                                if (ch.key in matchedKeys) {
                                    ch.logo?.takeIf { it.isNotBlank() }?.let(::add)
                                }
                            }
                            for (ch in allChannels) {
                                if (ch.key !in matchedKeys) {
                                    ch.logo?.takeIf { it.isNotBlank() }?.let(::add)
                                }
                            }
                        }
                        if (prioritizedLogoUrls.isNotEmpty()) {
                            SportsLogoResolver.prefetchUrls(context, prioritizedLogoUrls, maxCount = 60)
                        }
                        ensureActive()
                    }
                }
            }
            saveCompactSeen()
        }
    }

    /**
     * Priority order:
     * 1. Followed teams (all).
     * 2. Teams on match cards in followed, pinned, and smart-pinned leagues (capped at 80).
     * 3. Other upcoming fixture-window teams (capped at 40).
     * When [PerformanceModeController.prioritized] is true, returns followed teams only.
     */
    private fun buildBackgroundCrestList(now: Long): List<TeamInfo> {
        val f = follows.value
        val followedTeams = f.teams.map { t ->
            TeamInfo(t.leagueId, t.teamId, t.name, t.name, t.abbr, null, t.color, null, t.logo)
        }.distinctBy { it.key }
        if (com.nuvio.tv.livetv.data.PerformanceModeController.prioritized) {
            return followedTeams
        }

        val windowEnd = now + DAYS_AHEAD * DAY
        val seen = followedTeams.mapTo(HashSet()) { it.key }
        val priorityLeagues = followedLeagueIds(f) + smartPinIds(f)
        val pinnedTeams = ArrayList<TeamInfo>(MAX_BG_PINNED_CRESTS)
        val upcoming = ArrayList<TeamInfo>(MAX_BG_UPCOMING_CRESTS)

        val pools = sequenceOf(
            events.value.asSequence(),
            leagueData.value.values.asSequence().flatMap { it.events.asSequence() },
            weekData.value.values.asSequence().flatMap { it.events.asSequence() },
            aheadData.value.values.asSequence().flatMap { it.events.asSequence() },
        ).flatten()

        for (ev in pools) {
            if (ev.startMs < now - 2 * HOUR || ev.startMs > windowEnd) continue
            val isPriorityLeague = ev.leagueId in priorityLeagues
            for (sd in ev.sides) {
                val team = sd.team
                if (team.id.isBlank() || team.name.isBlank()) continue
                if (seen.add(team.key)) {
                    if (isPriorityLeague && pinnedTeams.size < MAX_BG_PINNED_CRESTS) {
                        pinnedTeams += team
                    } else if (upcoming.size < MAX_BG_UPCOMING_CRESTS) {
                        upcoming += team
                    }
                    if (pinnedTeams.size >= MAX_BG_PINNED_CRESTS && upcoming.size >= MAX_BG_UPCOMING_CRESTS) {
                        return followedTeams + pinnedTeams + upcoming
                    }
                }
            }
        }
        return followedTeams + pinnedTeams + upcoming
    }

    @Volatile private var forceAll = false
    @Volatile private var forceExtras = false

    // ------------------------------------------------------------------ which leagues

    /**
     * Leagues shown on the Sports page by default (your region), plus any league you follow a
     * team or the whole league in, or have chosen to show from the Leagues dialog. This is a
     * display scope, not a fetch one: every built-in league with live data is fetched for
     * everyone (see [allEspnLeagues], [updateOnce]) so browsing to a league outside this list
     * still works, just without the "your region" head start on the Hub's default view.
     */
    fun activeLeagues(s: SportsSettings = settings.value, f: SportsFollows = follows.value): List<League> {
        val mine = followedLeagueIds(f)
        return SportsCatalog.ordered(s).filter { SportsCatalog.shown(it, s) || it.id in mine }
    }

    /** Every built-in league ESPN has data for, region and follows aside: the fetch scope. */
    fun allEspnLeagues(): List<League> = SportsCatalog.leagues.filter { it.espnPath != null }

    /**
     * Leagues you follow something in: your teams' leagues and the other competitions they play
     * in (cups, European games, a country's qualifiers), whole leagues, and top-bar leagues.
     */
    /** Smart-pinned leagues right now: the competitions your teams' fixtures put them in. */
    fun smartPinIds(f: SportsFollows = follows.value): Set<String> = SportsRows.smartPins(known.value, f).keys

    fun followedLeagueIds(f: SportsFollows = follows.value): Set<String> {
        val out = LinkedHashSet<String>()
        f.teams.forEach { t -> out += t.leagueId; out += SportsCatalog.relatedLeagues(t.leagueId) }
        out += f.leagues
        out += f.pins
        return out
    }

    private fun isMine(l: League, f: SportsFollows) = l.id in followedLeagueIds(f) || l.id in alertLeagueIds(f)

    /** Leagues of single games with score alerts on that haven't long finished (kept as up to date as your teams'). */
    private fun alertLeagueIds(f: SportsFollows): Set<String> {
        if (f.alertGames.isEmpty()) return emptySet()
        val since = System.currentTimeMillis() - ALERT_GAME_KEEP
        return f.alertGames.filter { it.startMs > since }.mapTo(HashSet()) { it.leagueId }
    }

    // ------------------------------------------------------------------ updates

    /**
     * How old nuvio-data's list of ready-made score files may get before it's asked for again.
     * Every minute while someone is looking at scores (the Sports page or a game, a followed
     * team's game on, pinned scores, a game with an alert or reminder on now); otherwise every
     * 5 minutes. With nobody looking, the leagues that use it are only checked every 45 minutes
     * or more anyway, so asking every minute only cost requests (most TVs just play a channel).
     */
    @Volatile private var indexMaxAge = MINUTE

    private fun scoresWatched(now: Long): Boolean {
        if (viewers.value > 0 || followedGameOn() || SportsLive.pins.value.isNotEmpty()) return true
        val required = requiredDuringPlayback()
        if (required.isEmpty()) return false
        for (map in listOf(leagueData.value, weekData.value)) {
            for (id in required) {
                val events = map[id]?.events ?: continue
                if (events.any { ev ->
                        ev.state == GameState.LIVE || (ev.state == GameState.PRE && ev.startMs in (now - 15 * MINUTE)..(now + 10 * MINUTE))
                    }) return true
            }
        }
        return false
    }

    private suspend fun updateLoop() {
        var lastKick = -1
        var lastFixtures = 0L
        var lastTv = 0L
        var lastColors = 0L
        var extrasJob: kotlinx.coroutines.Job? = null
        while (true) {
            val active = foreground.value && (settings.value.showInSidebar || viewers.value > 0)
            if (active) indexMaxAge = if (sportsCatching { scoresWatched(System.currentTimeMillis()) }.getOrDefault(true)) MINUTE else 5 * MINUTE
            // While video plays (Multiview, Live TV full screen, a movie) the scores are read on
            // the low-priority threads, so the players get to the processor first. With four
            // Multiview panes, score rounds at full priority every 10 s made every pane skip frames.
            val ctx = if (watching()) com.nuvio.tv.livetv.data.BackgroundWork.quiet else Dispatchers.IO
            if (active) withContext(ctx) { sportsCatching { updateOnce(System.currentTimeMillis()) } }.onFailure { Log.w(TAG, "Sports update failed", it) }
            if (active) withContext(ctx) { sportsCatching { updateRugbyLive(System.currentTimeMillis()) } }.onFailure { Log.w(TAG, "Live rugby update failed", it) }
            // Requested scoreboards and notifications keep their feeds. The catalogue that
            // only helps future browsing waits until the movie or episode closes.
            if (active && com.nuvio.tv.livetv.data.BackgroundWork.onDemandPlaying.value && requiredDuringPlayback().isNotEmpty()) {
                sportsCatching { updateTsdb(System.currentTimeMillis(), false, requiredOnly = true) }
                    .onFailure { Log.w(TAG, "Required sports update failed", it) }
                sportsCatching { updateFixtures(requiredOnly = true) }
                    .onFailure { Log.w(TAG, "Required sports fixtures update failed", it) }
            }
            // Week, past, and non-league requests can take minutes. Keep the live-score
            // round on its own clock even while those requests are still in progress.
            if (active && !com.nuvio.tv.livetv.data.BackgroundWork.onDemandPlaying.value && extrasJob?.isActive != true) extrasJob = scope.launch {
                val force = forceExtras.also { forceExtras = false }
                com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
                // Followed schedules and league rows come first in their lanes; the rest runs side by side,
                // rather than eight jobs one after another with yours in the middle.
                suspend fun lane(name: String, block: suspend () -> Unit) {
                    awaitVideoIdleIfSmall()
                    val t0 = System.currentTimeMillis()
                    sportsCatching { block() }.onFailure { Log.w(TAG, "Sports $name failed", it) }
                    val took = System.currentTimeMillis() - t0
                    if (took > 3_000) LiveTvLoadReport.add("Sports: $name took ${took / 1000.0} s")
                }
                val mine: suspend () -> Unit = {
                    lane("team schedules") { updateSchedules(System.currentTimeMillis(), force) }
                    com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
                    lane("non-league update") { updateTsdb(System.currentTimeMillis(), force) }
                }
                val windows: suspend () -> Unit = {
                    lane("weeks further ahead") { updateAhead(System.currentTimeMillis(), force) }
                    com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
                    lane("past days") { updatePast(System.currentTimeMillis()) }
                    com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
                    lane("week ahead") { updateWeek(System.currentTimeMillis(), force) }
                }
                val extras: suspend () -> Unit = {
                    if (System.currentTimeMillis() - lastTv > 4 * HOUR) {
                        com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
                        lastTv = System.currentTimeMillis()
                        lane("TV listings") { updateTv() }
                    }
                    if (System.currentTimeMillis() - lastColors > 12 * HOUR) {
                        com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
                        lastColors = System.currentTimeMillis()
                        lane("team colours") { updateTeamColors() }
                    }
                    if (System.currentTimeMillis() - lastFixtures > 12 * HOUR) {
                        com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
                        lastFixtures = System.currentTimeMillis()
                        lane("fixtures") { updateFixtures() }
                    }
                }
                if (smallMemory) { mine(); windows(); extras() }
                else kotlinx.coroutines.coroutineScope {
                    launch { mine() }
                    launch { windows() }
                    launch { extras() }
                }
            }
            // Every 10 s with Sports on screen; every 20 s while video plays over it (Multiview,
            // full screen), which still keeps the scores on screen current.
            val wait = when {
                viewers.value > 0 && !watching() -> 10_000L
                viewers.value > 0 -> 20_000L
                else -> 30_000L
            }
            lastKick = kick.value
            withTimeoutOrNull(wait) { kick.first { it != lastKick } }
        }
    }

    private val updateOnceLock = Mutex()

    private suspend fun updateOnce(now: Long) = updateOnceLock.withLock {
        enforceWorkingSetCaps()
        val s = settings.value
        val f = follows.value
        val viewing = viewers.value > 0
        val required = requiredDuringPlayback()
        val force = forceAll.also { forceAll = false }
        val data = leagueData.value
        val playingKey = playback.state.value.channelKey
        val playingLeagues = if (playingKey == null) emptySet() else visiblePlaylistMatches.value
            .filter { (_, list) -> list.any { it.channel.key == playingKey && it.sure } }
            .keys.mapNotNull { id -> events.value.firstOrNull { it.id == id && it.state == GameState.LIVE }?.leagueId }.toSet()
        // A league counts as "fast" when it needs to be right-up-to-date: one you follow, one
        // whose game is on screen, or one on the Hub's default view while you're looking at it.
        // Fast leagues are asked directly, exactly as before. Every other league — including
        // every one outside your region, which used never to be fetched at all — is kept warm
        // through the shared cache in nuvio-data instead, so "every league, not just your
        // region's" costs nothing extra against ESPN itself (see fetchViaSharedCache below).
        fun fastLeague(l: League) = isMine(l, f) || l.id in playingLeagues || SportsCatalog.shown(l, s)
        // Low-memory TVs while a channel or video plays (and Sports isn't open): only the leagues
        // that are needed now (yours, the one on screen, score alerts). The rest wait until it stops.
        val videoHold = smallMemory && !viewing && videoBusy()
        val due = allEspnLeagues().filter { l ->
            if (com.nuvio.tv.livetv.data.BackgroundWork.onDemandPlaying.value && l.id !in required) return@filter false
            if (videoHold && l.id !in required && l.id !in playingLeagues && !isMine(l, f)) return@filter false
            val d = data[l.id]
            val age = now - lastChecked(l.id, d)
            val live = d?.events?.any { it.state == GameState.LIVE || (it.state == GameState.PRE && it.startMs in (now - 15 * MINUTE)..(now + 10 * MINUTE)) } == true
            val nearNow = d?.events?.any { it.startMs in (now - 6 * HOUR)..(now + 6 * HOUR) } == true
            val mine = isMine(l, f)
            when {
                com.nuvio.tv.livetv.data.BackgroundWork.onDemandPlaying.value -> age > (if (live) 45_000L else 5 * MINUTE)
                force -> age > 15_000
                // Every league with a game around now only when the page shows every league; on My
                // Sports, the leagues you follow and the page's own (the rest on their slower round).
                viewing && (viewAll || fastLeague(l)) && (live || nearNow) -> age > (if (live) 30_000 else 5 * MINUTE)
                viewing && fastLeague(l) -> age > (if (live) 30_000 else 5 * MINUTE)
                l.id in playingLeagues && s.scoreOnInfoBar -> age > 60_000
                mine && live -> age > (if (s.scoringAlerts || l.id in alertLeagueIds(f)) 45_000 else 90_000)
                mine -> age > 30 * MINUTE
                // Nobody's watching it and it isn't yours: a slow trickle through the shared
                // cache keeps it from staying empty forever once someone does browse to it.
                d == null -> age > 6 * HOUR
                else -> age > otherLeagueEvery(d, now)
            }
        }.sortedWith(compareByDescending<League> { l ->
            val evs = data[l.id]?.events.orEmpty()
            when {
                l.id in playingLeagues || isMine(l, f) -> 4
                evs.any { it.state == GameState.LIVE } -> 3
                evs.any { it.startMs in (now - HOUR)..(now + HOUR) } -> 2
                SportsCatalog.shown(l, s) -> 1
                else -> 0
            }
        })
        if (due.isEmpty()) return
        _loading.value = true
        val roundStart = System.currentTimeMillis()
        val read = java.util.concurrent.atomic.AtomicInteger()
        val same = java.util.concurrent.atomic.AtomicInteger()
        val ready = java.util.concurrent.atomic.AtomicInteger()
        try {
            val (from, to) = espnRange(now)
            val days = espnDays(now)
            val gate = Semaphore(if (smallMemory) 1 else 4)
            val failed = ArrayList<String>()
            val reasons = LinkedHashSet<String>()
            coroutineScopeFetch(due) { l ->
                gate.withPermit {
                    // Playback may have started after the list of due leagues was made.
                    if (com.nuvio.tv.livetv.data.BackgroundWork.onDemandPlaying.value && l.id !in required) return@withPermit
                    val nearNow = data[l.id]?.events?.any { it.startMs in (now - 6 * HOUR)..(now + 6 * HOUR) } == true
                    val useDirect = isMine(l, f) || l.id in playingLeagues ||
                        (com.nuvio.tv.livetv.data.BackgroundWork.onDemandPlaying.value && l.id in required) ||
                        (viewing && (SportsCatalog.shown(l, s) || (viewAll && nearNow)))
                    // This build has no shared score files (they're nuvio-data's, for the official app).
                    // A league you don't follow and aren't looking at isn't fetched one by one in the
                    // background (that was ~150 leagues, three days each, parsed at once: the app
                    // froze for a moment on a fresh install). It's fetched the moment it's on screen.
                    if (!useDirect && feeds.sharedDead(now)) {
                        checkedAt[l.id] = System.currentTimeMillis()
                        noteSkipped()
                        return@withPermit
                    }
                    // Leagues nobody is looking at wait while the guide is being built or channels
                    // are being found for games, rather than all three running at once.
                    // While Sports is open, defer them to the next round instead of holding
                    // the live-score round behind a guide search that can take minutes.
                    if (!useDirect && viewing && com.nuvio.tv.livetv.data.BackgroundWork.heavyJobs.value > 0) return@withPermit
                    if (!useDirect) com.nuvio.tv.livetv.data.BackgroundWork.awaitNoHeavy()
                    if (!useDirect && memoryTight()) {
                        // Memory nearly full: leagues nobody is looking at wait for a later round.
                        val old = leagueData.value[l.id]
                        leagueData.update { m -> m + (l.id to LeagueData(old?.events.orEmpty(), System.currentTimeMillis() - 30 * MINUTE, old?.error)) }
                        noteSkipped()
                        return@withPermit
                    }
                    // Leagues nobody is looking at: nuvio-data's ready-made file when it's fresh
                    // (already read, and only downloaded when it changed); otherwise as before.
                    // Leagues asked directly use it too while none of their games is on, has just
                    // been on or is about to start: it's far smaller than ESPN's own reply. Games
                    // that are on are always asked directly, so scores stay right up to date.
                    val held = data[l.id]?.events
                    val quietNow = held != null && held.none {
                        it.state == GameState.LIVE || it.startMs in (now - 6 * HOUR)..(now + 30 * MINUTE)
                    }
                    // ESPN turning this TV away (e.g. behind some VPNs): the shared copy for every league.
                    val espnRefused = feeds.espnRefused(now) && !feeds.sharedDead(now)
                    val compact = if (useDirect && !quietNow && !espnRefused) null else sportsCatching {
                        fromCompact(l, "d", days, now, leagueData.value[l.id] != null) { i -> if (i == 1) 20 * MINUTE else 90 * MINUTE }
                    }.getOrNull()
                    val r = sportsCatching<List<SportsEvent>?> {
                        scoreCheckpoint(l.id)
                        if (l.tsdbId != null) {
                            // ESPN does not carry this league: TheSportsDB is its only source.
                            fetchTsdbLeagueEvents(l)
                        } else if (compact != null) compact.games
                        else {
                            // A league being asked directly while a game is on: today alone is enough
                            // most of the time (yesterday and tomorrow hardly change), a third of the requests.
                            val busy = data[l.id]?.events?.any { it.state == GameState.LIVE || (it.state == GameState.PRE && it.startMs in (now - 15 * MINUTE)..(now + 10 * MINUTE)) } == true
                            var direct = (useDirect && !espnRefused) || feeds.sharedDead(now)
                            var askDays = if (direct) SportsFetchPlan.daysToFetch(days, busy, leagueData.value[l.id] != null, fullAt[l.id] ?: 0L, now) else days
                            val raws = if (!direct) fetchViaSharedCache(l, days, now)
                            else try {
                                fetchScoreboard(l, from, to, askDays)
                            } catch (e: java.io.IOException) {
                                // ESPN wouldn't answer: the shared copy instead of nothing.
                                if (feeds.sharedDead(now)) {
                                    if (SportsTsdbRuntime.threeSixFive.supports(l)) return@sportsCatching SportsTsdbRuntime.threeSixFive.fetchLeagueEvents(dir, l, f.teams)
                                    throw e
                                }
                                direct = false
                                askDays = days
                                fetchViaSharedCache(l, days, now, espnProblem = describe(e))
                            }
                            if (direct && askDays.size == days.size) fullAt[l.id] = now
                            // Same answer as last time (or the shared file hasn't changed): nothing to read or save.
                            if (raws == null || sameAsLast("sb|" + l.id, raws) && leagueData.value[l.id] != null) null
                            else withContext(if (direct) Dispatchers.IO else com.nuvio.tv.livetv.data.BackgroundWork.quiet) {
                                tsdbFallback(l, raws.flatMap { raw -> sportsCatching { SportsFeeds.parseScoreboard(l, raw) }.getOrElse { emptyList() } }.let { fixCafFixtureDates(l.id, it) }
                                    .distinctBy { it.id })
                            }?.let { fresh ->
                                if (askDays.size < days.size) SportsFetchPlan.merge(leagueData.value[l.id]?.events, fresh, askDays, SportsFetchPlan::espnDay) else fresh
                            }
                        }
                    }
                    r.onSuccess { parsed ->
                        if (parsed == null) {
                            checkedAt[l.id] = System.currentTimeMillis()
                            touch(File(dir, "sb_${safe(l.id)}.json"))
                            same.incrementAndGet()
                            return@onSuccess
                        }
                        ingestTeamBadges(parsed, crestProviderFor(l))
                        if (compact != null) { compact.hash?.let { compactSeen["d|" + l.id] = it }; ready.incrementAndGet() }
                        else compactSeen.remove("d|" + l.id)
                        compactDirty = true
                        read.incrementAndGet()
                        val before = leagueData.value[l.id]?.events
                        val at = System.currentTimeMillis()
                        checkedAt[l.id] = at
                        // Only when a game actually changed: everything built from the games
                        // (the page, rows, finding channels) is worked out again on every change.
                        if (before != parsed || leagueData.value[l.id]?.error != null) leagueData.update { it + (l.id to LeagueData(parsed, at, null)) }
                        val file = File(dir, "sb_${safe(l.id)}.json")
                        if (before != parsed || resave.remove("sb|" + l.id)) saveGames(file, at, parsed) else touch(file)
                        // With Score Delay on, alerts come from the delayed scores instead (see watchDelayedScores).
                        if (before != null && scoreDelayMs.value <= 0) noticeScoring(l, before, parsed)
                    }.onFailure { e ->
                        if (e is ScoreRefreshDeferred) return@onFailure
                        synchronized(failed) { failed += l.name; reasons += describe(e) }
                        leagueData.update { m ->
                            val old = m[l.id]
                            m + (l.id to LeagueData(old?.events.orEmpty(), old?.fetchedAt ?: (System.currentTimeMillis() - 4 * MINUTE), e.message))
                        }
                    }
                }
            }
            val why = reasons.take(2).joinToString(", ")
            _problem.value = if (failed.size >= due.size && due.isNotEmpty()) context.getString(R.string.sports_repo_scores_error, why) else null
            if (failed.isNotEmpty()) {
                val line = "Sports: couldn't get scores for ${failed.take(6).joinToString(", ")}${if (failed.size > 6) " and ${failed.size - 6} more" else ""} ($why)"
                if (line != lastFailLine) { lastFailLine = line; LiveTvLoadReport.add(line) }
            } else lastFailLine = null
            _updatedAt.value = System.currentTimeMillis()
            saveCompactSeen()
            rebuildLiveScores()
            // How long a bigger round took and how much of it could be skipped (for the Start-Up Report).
            val took = System.currentTimeMillis() - roundStart
            if (took > 5_000 || due.size >= 10) {
                LiveTvLoadReport.add("Sports scores: ${due.size} leagues checked in ${took / 1000.0} s (${same.get()} unchanged, ${read.get()} read, ${ready.get()} of them ready-made, ${failed.size} failed)")
            }
        } finally {
            _loading.value = false
        }
    }

    private var lastFailLine: String? = null

    /**
     * While a rugby game is on: TheSportsDB's live rugby file (its match minute), read every minute
     * while Sports is open and every 3 minutes otherwise. Each reading moves the minute on, even
     * when the file hasn't changed. Nothing is read when no rugby is on.
     */
    private suspend fun updateRugbyLive(now: Long) {
        val on = (leagueData.value.values.asSequence() + weekData.value.values.asSequence())
            .flatMap { it.events.asSequence() }.any(RugbyLive::applies)
        if (!on) {
            if (rugbyLive.value != null) rugbyLive.value = null
            return
        }
        val every = if (viewers.value > 0) 60_000L else 3 * MINUTE
        if (now - rugbyLiveReadAt < every) return
        rugbyLiveReadAt = now
        val raw = withContext(Dispatchers.IO) { sportsCatching { feeds.rugbyLiveRaw() }.getOrNull() }
        // Not there (yet) or unreadable: the half is shown instead, from the last reading's age.
        rugbyLive.value = raw?.let { RugbyLive.parse(it, now) } ?: rugbyLive.value?.let { RugbyLive.Snapshot(it.atMs, now, it.games) }
    }

    /**
     * How often a league nobody follows or is looking at is checked. Every 45 minutes for all
     * ~150 of them kept slower boxes busy for minutes at a time, mostly re-reading leagues with
     * nothing on. Now: a game on or about to start, every 45 minutes (its score shows in the
     * guide); games later today or tomorrow, every 2 hours; nothing still to come, every 4
     * hours; nothing at all (out of season), every 6. Small boxes: never more than every 3 hours.
     */
    private fun otherLeagueEvery(d: LeagueData, now: Long): Long {
        val evs = d.events
        val base = when {
            evs.any { it.state == GameState.LIVE || (it.state == GameState.PRE && it.startMs in (now - 30 * MINUTE)..(now + 2 * HOUR)) } -> 45 * MINUTE
            evs.isEmpty() -> 6 * HOUR
            evs.none { it.state == GameState.PRE || it.state == GameState.LIVE } -> 4 * HOUR
            else -> 2 * HOUR
        }
        return if (smallMemory) maxOf(base, 3 * HOUR) else base
    }

    /** When a league's games were last looked at (they may not have changed, so weren't replaced). */
    private val checkedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** When each league last had all its days read (see [SportsFetchPlan]). */
    private val fullAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun lastChecked(key: String, d: LeagueData?): Long = maxOf(d?.fetchedAt ?: 0L, checkedAt[key] ?: 0L)

    /** A short fingerprint of the last answer per league: the same answer isn't read or saved again. */
    private val lastAnswer = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun sameAsLast(key: String, raws: List<String>): Boolean {
        var h = raws.size.toLong()
        for (r in raws) h = h * 1_000_003L + r.length * 31L + r.hashCode()
        return lastAnswer.put(key, h) == h
    }

    /** Leagues still saved the old way: saved again in the short form at their next check. */
    private val resave = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Checked and unchanged: the saved copy counts as this fresh (see loadCache). */
    private fun touch(file: File) { sportsCatching { if (file.exists()) file.setLastModified(System.currentTimeMillis()) } }

    /** Saves games in the app's own short form (see [SportsEventCodec]). */
    private fun saveGames(file: File, at: Long, games: List<SportsEvent>) {
        sportsCatching { file.writeText("P$at\n" + SportsEventCodec.encode(games)) }
    }

    /** Games saved by [saveGames], or by older versions as the feed's answer (read the old way). */
    private fun readGames(l: League, text: String, key: String): Pair<Long, List<SportsEvent>>? {
        val nl = text.indexOf('\n')
        if (nl <= 0) return null
        val head = text.substring(0, nl)
        return if (head.startsWith("P")) {
            val at = head.substring(1).toLongOrNull() ?: return null
            at to (SportsEventCodec.decode(text.substring(nl + 1)) ?: return null)
        } else {
            val at = head.toLongOrNull() ?: return null
            resave += key
            at to text.substring(nl + 1).split(RAW_SEP).flatMap { sportsCatching { SportsFeeds.parseScoreboard(l, it) }.getOrDefault(emptyList()) }.distinctBy { it.id }.let { fixCafFixtureDates(l.id, it) }
        }
    }

    /**
     * Boxes that give the app 256 MB or less (Android 7 boxes such as the Formuler Z8): one
     * league at a time, and leagues you don't follow or look at less often. Fetching and reading
     * several leagues at once filled their memory and the app froze.
     */
    private val smallMemory: Boolean
        get() = com.nuvio.tv.livetv.data.PerformanceModeController.prioritized || run {
            val max = Runtime.getRuntime().maxMemory()
            max in 1 until Long.MAX_VALUE && max <= 300L * 1024 * 1024
        }

    /** Memory more than 70% used: leave leagues nobody is looking at for a later round. */
    private fun memoryTight(): Boolean {
        val rt = Runtime.getRuntime()
        val max = rt.maxMemory().takeIf { it in 1 until Long.MAX_VALUE } ?: return false
        val profile = com.nuvio.tv.livetv.data.PerformanceModeController.profile.value
        val threshold = if (profile.prioritized) profile.heapPressurePct / 100.0 else 0.70
        return rt.totalMemory() - rt.freeMemory() > max * threshold
    }

    @Volatile private var lastDiskPruneAt = 0L

    /**
     * Prioritize performance, amendment 4: on a TV with under 300 MB free, the sports and
     * artwork disk caches shrink to 32 MB (oldest files first). Recordings, downloads and the
     * core index files are never touched.
     */
    private fun pruneDiskCacheIfLowSpace() {
        if (!com.nuvio.tv.livetv.data.PerformanceModeController.prioritized) return
        val now = System.currentTimeMillis()
        if (now - lastDiskPruneAt < 5 * 60_000L) return
        lastDiskPruneAt = now
        sportsCatching {
            val root = dir
            val freeBytes = root.usableSpace.takeIf { it > 0L } ?: context.cacheDir.usableSpace
            if (freeBytes !in 1 until 300L * 1024 * 1024) return@sportsCatching
            val keepNames = setOf("matches.json", "compact_seen.json", "tsdb_index.json")
            val candidateDirs = buildList {
                add(root)
                context.cacheDir.listFiles()?.forEach { sub ->
                    if (sub.isDirectory && sub != root) {
                        val n = sub.name.lowercase(java.util.Locale.ROOT)
                        if ("recording" !in n && "download" !in n && ("image" in n || "coil" in n || "art" in n || "logo" in n || "poster" in n || "sports" in n)) add(sub)
                    }
                }
            }
            val files = ArrayList<java.io.File>()
            var totalBytes = 0L
            for (d in candidateDirs) {
                d.walkTopDown().filter { it.isFile }.forEach { f ->
                    totalBytes += f.length()
                    if (f.name !in keepNames) files += f
                }
            }
            val cap = 32L * 1024 * 1024
            if (totalBytes <= cap) return@sportsCatching
            files.sortBy { it.lastModified() }
            for (f in files) {
                if (totalBytes <= cap) break
                val len = f.length()
                if (f.delete()) totalBytes -= len
            }
        }
    }

    /** Bounds the memo maps and team cache: tightly with performance prioritised, generously otherwise. */
    private fun enforceWorkingSetCaps() {
        val prioritized = com.nuvio.tv.livetv.data.PerformanceModeController.prioritized
        // The normal limit is far above a day's use: it only stops growth over very long sessions.
        val cap = if (prioritized) com.nuvio.tv.livetv.data.PerformanceModeController.profile.value.sportsMemoEntries else 2_000
        fun trim(map: MutableMap<*, *>) {
            if (map.size <= cap) return
            val drop = map.size - cap
            val it = map.keys.iterator()
            var n = 0
            while (it.hasNext() && n < drop) { it.next(); it.remove(); n++ }
        }
        trim(checkedAt); trim(fullAt); trim(lastAnswer); trim(vodAt); trim(videoAt); trim(liveLookAt); trim(competitionProbeAt)
        synchronized(teamCache) {
            val teams = if (prioritized) 16 else 64
            while (teamCache.size > teams) teamCache.remove(teamCache.keys.first())
        }
        // Walking and deleting files never happens on the caller's thread.
        if (prioritized) scope.launch(Dispatchers.IO) { pruneDiskCacheIfLowSpace() }
    }

    @Volatile private var skipNotedAt = 0L

    private fun noteSkipped() {
        val now = System.currentTimeMillis()
        if (now - skipNotedAt < HOUR) return
        skipNotedAt = now
        val rt = Runtime.getRuntime()
        LiveTvLoadReport.add("Sports: memory nearly full (${(rt.totalMemory() - rt.freeMemory()) / 1048576} of ${rt.maxMemory() / 1048576} MB), other leagues' scores put off for now")
    }

    // ------------------------------------------------------------------ the week ahead, seasons

    /** ESPN games from the day after tomorrow to a week ahead: a few times a day. */
    private suspend fun updateWeek(now: Long, force: Boolean) {
        com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
        val s = settings.value
        val f = follows.value
        val viewing = viewers.value > 0
        // Same split as updateOnce: a league you follow, or shown on the Hub's default view
        // while you're looking, is asked directly; every other league — region or not — is kept
        // warm through the shared cache instead (see fetchWeekViaSharedCache below).
        val due = allEspnLeagues().filter { l ->
            val age = now - lastChecked("wk|" + l.id, weekData.value[l.id])
            when {
                force -> age > 30 * MINUTE
                viewing && (isMine(l, f) || SportsCatalog.shown(l, s)) -> age > 3 * HOUR
                isMine(l, f) -> age > 6 * HOUR
                // A schedule nobody follows: twice a day is plenty (it was every 5 hours, for ~150 leagues).
                else -> age > 12 * HOUR
            }
        }
        if (due.isEmpty()) return
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("America/New_York") }
        val singleDays = (2..DAYS_AHEAD).map { d -> fmt.format(java.util.Date(now + d * DAY)) }
        val gate = Semaphore(if (smallMemory) 1 else 3)
        coroutineScopeFetch(due) { l ->
            gate.withPermit {
                com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
                if (l.tsdbId != null) {
                    val at = System.currentTimeMillis()
                    val games = fetchTsdbLeagueEvents(l).filter { it.startMs in now until now + (DAYS_AHEAD + 1) * DAY || isPostponed(it) }
                    ingestTeamBadges(games, CrestProvider.TSDB)
                    checkedAt["wk|" + l.id] = at
                    weekData.update { it + (l.id to LeagueData(games, at, null)) }
                    saveGames(File(dir, "wk_${safe(l.id)}.json"), at, games)
                    return@withPermit
                }
                val useDirect = isMine(l, f) || (viewing && SportsCatalog.shown(l, s))
                // No shared week files in this build: not fetched in the background unless it's yours or on screen.
                if (!useDirect && feeds.sharedDead(now)) {
                    checkedAt["wk|" + l.id] = System.currentTimeMillis()
                    noteSkipped()
                    return@withPermit
                }
                if (!useDirect) com.nuvio.tv.livetv.data.BackgroundWork.awaitNoHeavy()
                if (!useDirect && memoryTight()) {
                    weekData.update { m -> m + (l.id to LeagueData(m[l.id]?.events.orEmpty(), System.currentTimeMillis() - 4 * HOUR, m[l.id]?.error)) }
                    noteSkipped()
                    return@withPermit
                }
                // nuvio-data's ready-made week file when it's fresh, for every league (it's a
                // schedule, not live scores); asked directly only when it can't be used.
                val compact = sportsCatching {
                    fromCompact(l, "w", singleDays, now, weekData.value[l.id] != null) { 6 * HOUR }
                }.getOrNull()
                if (compact != null) {
                    val at = System.currentTimeMillis()
                    checkedAt["wk|" + l.id] = at
                    val file = File(dir, "wk_${safe(l.id)}.json")
                    val games = compact.games
                    if (games == null) { touch(file); return@withPermit }
                    ingestTeamBadges(games, CrestProvider.ESPN)
                    val before = weekData.value[l.id]?.events
                    if (before != games || weekData.value[l.id]?.error != null) weekData.update { it + (l.id to LeagueData(games, at, null)) }
                    if (before != games || resave.remove("wk|" + l.id)) saveGames(file, at, games) else touch(file)
                    compact.hash?.let { compactSeen["w|" + l.id] = it }
                    compactDirty = true
                    return@withPermit
                }
                // One request for the whole week; a feed that won't take a range of days: a day at a time.
                // A day at a time (ESPN turns down a range of days).
                val askEspn = feeds.sharedDead(now) || (useDirect && !feeds.espnRefused(now))
                val raws: List<String>? = if (askEspn) singleDays.mapNotNull { d ->
                    com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
                    sportsCatching { feeds.scoreboardDayRaw(l, d) }.getOrNull()
                }
                    // ESPN wouldn't answer for any day: the shared copy instead of nothing.
                    .takeIf { it.isNotEmpty() || feeds.sharedDead(now) } ?: fetchWeekViaSharedCache(l, singleDays, now)
                    else fetchWeekViaSharedCache(l, singleDays, now)
                val at = System.currentTimeMillis()
                // Same as last time: nothing to read or save.
                if (raws == null || raws.isNotEmpty() && sameAsLast("wk|" + l.id, raws) && weekData.value[l.id] != null) {
                    checkedAt["wk|" + l.id] = at
                    touch(File(dir, "wk_${safe(l.id)}.json"))
                    return@withPermit
                }
                if (raws.isEmpty()) {
                    // Try again in an hour, not straight away.
                    weekData.update { m -> m + (l.id to LeagueData(m[l.id]?.events.orEmpty(), at - 2 * HOUR, "failed")) }
                    LiveTvLoadReport.add("Sports: couldn't get the week ahead for ${l.name}")
                    return@withPermit
                }
                val parsed = withContext(com.nuvio.tv.livetv.data.BackgroundWork.quiet) {
                    tsdbFallback(l, raws.flatMap { raw -> sportsCatching { SportsFeeds.parseScoreboard(l, raw) }.getOrDefault(emptyList()) }.distinctBy { it.id }.let { fixCafFixtureDates(l.id, it) })
                }
                ingestTeamBadges(parsed, CrestProvider.ESPN)
                checkedAt["wk|" + l.id] = at
                val before = weekData.value[l.id]?.events
                if (before != parsed || weekData.value[l.id]?.error != null) weekData.update { it + (l.id to LeagueData(parsed, at, null)) }
                val file = File(dir, "wk_${safe(l.id)}.json")
                if (before != parsed || resave.remove("wk|" + l.id)) saveGames(file, at, parsed) else touch(file)
                if (compactSeen.remove("w|" + l.id) != null) compactDirty = true
            }
        }
        saveCompactSeen()
    }

    // ------------------------------------------------------------------ ready-made score files (nuvio-data)

    /** What a ready-made file gave: new [games], or null games when it's the same file as last time. */
    private class Compact(val games: List<SportsEvent>?, val hash: String?)

    /**
     * The fingerprint of the ready-made file each league's games last came from ("d|<id>" for
     * yesterday to tomorrow, "w|<id>" for the week ahead). Saved, so after a restart a league
     * that hasn't changed isn't downloaded again.
     */
    private val compactSeen = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile private var compactDirty = false

    /**
     * [l]'s games for [days] from nuvio-data's ready-made files: already read by the same code as
     * the app's, so nothing to work through here. Null when they can't be used (not made yet, a
     * day missing, not fresh enough by [maxAgeFor], other days than wanted, or can't be reached):
     * the caller then reads the old way. [have]: there are games for this league already, so the
     * same file as last time needn't be downloaded.
     */
    private fun fromCompact(l: League, window: String, days: List<String>, now: Long, have: Boolean, maxAgeFor: (Int) -> Long): Compact? {
        val index = feeds.compactIndex(now, indexMaxAge) ?: return null
        if ((if (window == "d") index.day else index.week) != days) return null
        val entry = index.leagues[l.id] ?: return null
        val hash = (if (window == "d") entry.dayHash else entry.weekHash) ?: return null
        val stamps = if (window == "d") entry.dayStamps else entry.weekStamps
        if (stamps.size != days.size || stamps.withIndex().any { (i, at) -> at <= 0L || now - at > maxAgeFor(i) }) return null
        if (have && compactSeen["$window|${l.id}"] == hash) return Compact(null, hash)
        val file = feeds.compactFile(l.id, if (window == "d") "day" else "week") ?: return null
        file.logo?.let { SportsFeeds.leagueLogos.putIfAbsent(l.id, it) }
        return Compact(file.games, file.hash)
    }

    private fun saveCompactSeen() {
        if (!compactDirty) return
        compactDirty = false
        sportsCatching {
            val o = org.json.JSONObject()
            compactSeen.forEach { (k, v) -> o.put(k, v) }
            File(dir, "compact_seen.json").writeText(o.toString())
        }
    }

    private fun loadCompactSeen() {
        sportsCatching {
            val file = File(dir, "compact_seen.json")
            if (!file.exists()) return
            val o = org.json.JSONObject(file.readText())
            o.keys().forEach { k -> o.optString(k).ifBlank { null }?.let { compactSeen[k] = it } }
        }
    }

    /**
     * Leagues you follow or show on My Teams: up to five weeks ahead (one request each, a few
     * times a day), so their rows aren't only this week. Not for feeds that need asking a day at a time.
     */
    private suspend fun updateAhead(now: Long, force: Boolean) {
        com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
        val f = follows.value
        // Plus your teams' competitions where ESPN gives no team schedule (rugby): their games
        // further ahead come from the league's months instead.
        val noSchedule = f.teams.flatMap { listOf(it.leagueId) + SportsCatalog.relatedLeagues(it.leagueId) }
            .filter { it.startsWith("rugby/") || it.startsWith("rugby-league/") || it.startsWith("australian-football/") }
        // Smart-pinned leagues load too: without their fixtures a smart row shows only the
        // followed team's own games, and nothing at all in a quiet week.
        val ids = (f.pins + f.leagues + noSchedule + smartPinIds(f)).toSet()
        val dropped = aheadData.value.keys.filter { it.removePrefix(SEASON_KEY) !in ids }
        if (dropped.isNotEmpty()) {
            aheadData.update { m -> m.filterKeys { it.removePrefix(SEASON_KEY) in ids } }
            dropped.forEach { k -> sportsCatching { aheadFile(k).delete() } }
        }
        val dueAll = ids.mapNotNull { SportsCatalog.league(it) }.filter { l ->
            l.espnPath != null && now - (aheadData.value[l.id]?.fetchedAt ?: 0L) > (if (force) HOUR else 6 * HOUR)
        }
        for (l in dueAll.filter { it.tsdbId != null }) {
            val games = fetchTsdbLeagueEvents(l).filter { it.startMs >= now || isPostponed(it) }
            ingestTeamBadges(games, CrestProvider.TSDB)
            aheadData.update { it + (l.id to LeagueData(games, System.currentTimeMillis(), null)) }
        }
        val due = dueAll.filter { it.tsdbId == null }
        // Nothing due here still checks the seasons (they have their own clock, and may not be saved yet).
        if (due.isEmpty()) { updateSeasonPast(now, ids); return }
        // ESPN takes a whole month ("202611") though not a range of days: the months the next
        // five weeks touch, kept from a week ahead on (the week before is in [weekData]), and the
        // months the last [LEAGUE_BACK_DAYS] days touch, for their results.
        val months = SimpleDateFormat("yyyyMM", Locale.US).apply { timeZone = TimeZone.getTimeZone("America/New_York") }
        val wanted = listOf(now - LEAGUE_BACK_DAYS * DAY, now, now + (DAYS_AHEAD + 1) * DAY, now + 35 * DAY).map { months.format(java.util.Date(it)) }.distinct()
        val keepFrom = dayStart(DAYS_AHEAD + 1)
        val keepTo = now + 36 * DAY
        val backFrom = now - LEAGUE_BACK_DAYS * DAY
        val backTo = now - DAY
        for (l in due) {
            val raws = wanted.mapNotNull { m ->
                com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
                sportsCatching { feeds.scoreboardDayRaw(l, m) }.getOrNull()
            }
            val at = System.currentTimeMillis()
            if (raws.isEmpty()) {
                aheadData.update { m -> m + (l.id to LeagueData(m[l.id]?.events.orEmpty(), at - 5 * HOUR, "failed")) }
                continue
            }
            val parsed = withContext(com.nuvio.tv.livetv.data.BackgroundWork.quiet) {
                tsdbFallback(l, raws.flatMap { raw -> sportsCatching { SportsFeeds.parseScoreboard(l, raw) }.getOrDefault(emptyList()) }.let { fixCafFixtureDates(l.id, it) })
                    .filter { it.startMs in keepFrom until keepTo || (it.startMs in backFrom until backTo && it.state != GameState.PRE) }
                    .distinctBy { it.id }
                    .let { list ->
                        // Of the results, only the last race or round (a few days): a busy league
                        // like the NBA would otherwise keep hundreds of games no row shows.
                        val newest = list.filter { it.startMs < backTo }.maxOfOrNull { it.startMs } ?: 0L
                        list.filter { it.startMs >= keepFrom || it.startMs >= newest - 4 * DAY }
                    }
            }
            ingestTeamBadges(parsed, CrestProvider.ESPN)
            aheadData.update { it + (l.id to LeagueData(parsed, at, null)) }
            saveGames(aheadFile(l.id), at, parsed)
        }
        updateSeasonPast(now, ids)
    }

    /**
     * Followed leagues made of a few big events (Formula 1, NASCAR, UFC, golf and tennis tours):
     * every result of the last year, so their row goes back through the whole season (each with
     * its highlights and replays). Months that are over don't change: once a day is plenty.
     */
    private suspend fun updateSeasonPast(now: Long, ids: Set<String>) {
        val due = ids.mapNotNull { SportsCatalog.league(it) }.filter { l ->
            l.kind == LeagueKind.EVENT && l.espnPath != null && now - (aheadData.value[SEASON_KEY + l.id]?.fetchedAt ?: 0L) > DAY
        }
        if (due.isEmpty()) return
        val months = SimpleDateFormat("yyyyMM", Locale.US).apply { timeZone = TimeZone.getTimeZone("America/New_York") }
        val thisMonth = months.format(java.util.Date(now))
        // The months before this one (this month's results come with the weeks ahead above).
        val wanted = (1..SEASON_MONTHS).map { months.format(java.util.Date(now - it * 30L * DAY)) }.distinct().filter { it != thisMonth }
        val from = now - SEASON_MONTHS * 31L * DAY
        for (l in due) {
            val raws = wanted.mapNotNull { m ->
                com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
                sportsCatching { feeds.scoreboardDayRaw(l, m) }.getOrNull()
            }
            val at = System.currentTimeMillis()
            if (raws.isEmpty()) {
                aheadData.update { m -> m + (SEASON_KEY + l.id to LeagueData(m[SEASON_KEY + l.id]?.events.orEmpty(), at - 20 * HOUR, "failed")) }
                continue
            }
            val parsed = withContext(com.nuvio.tv.livetv.data.BackgroundWork.quiet) {
                tsdbFallback(l, raws.flatMap { raw -> sportsCatching { SportsFeeds.parseScoreboard(l, raw) }.getOrDefault(emptyList()) }.let { fixCafFixtureDates(l.id, it) })
                    .filter { it.startMs in from until now - DAY && it.state != GameState.PRE }
                    .distinctBy { it.id }
            }
            ingestTeamBadges(parsed, CrestProvider.ESPN)
            aheadData.update { it + (SEASON_KEY + l.id to LeagueData(parsed, at, null)) }
            saveGames(aheadFile(SEASON_KEY + l.id), at, parsed)
        }
    }

    @Volatile private var pastWanted = 0L

    /** A day before yesterday is on screen: get the week back (once, then every couple of hours while looked at). */
    fun wantPast() {
        val now = System.currentTimeMillis()
        if (now - pastWanted > 60_000L) {
            pastWanted = now
            kick.value++
        }
    }

    /**
     * The week before yesterday: for the page's past days when someone has looked at one, and for
     * My Sports' league rows (they keep the last week's results, so a weekly league like the NFL
     * still has last weekend's games midweek): only those leagues, every 6 hours.
     */
    private suspend fun updatePast(now: Long) {
        com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
        val pageWants = now - pastWanted <= 30 * MINUTE
        val f = follows.value
        val rowLeagues = HashSet<String>().apply {
            addAll(f.pins); addAll(f.leagues)
            // Smart pins: every competition a followed team plays in loads too.
            addAll(smartPinIds(f))
        }
        if (!pageWants && rowLeagues.isEmpty()) return
        val pool = if (pageWants) activeLeagues() else allEspnLeagues().filter { it.id in rowLeagues }
        val due = pool.filter { l ->
            l.espnPath != null && now - (weekData.value["p|" + l.id]?.fetchedAt ?: 0L) > (if (pageWants) 2 * HOUR else 6 * HOUR)
        }
        if (due.isEmpty()) return
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("America/New_York") }
        val from = fmt.format(java.util.Date(now - DAYS_BACK * DAY))
        val to = fmt.format(java.util.Date(now - 2 * DAY))
        val singleDays = (2..DAYS_BACK).map { d -> fmt.format(java.util.Date(now - d * DAY)) }
        val gate = Semaphore(if (smallMemory) 1 else 3)
        coroutineScopeFetch(due) { l ->
            gate.withPermit {
                if (l.tsdbId != null) {
                    val at = System.currentTimeMillis()
                    val parsed = fetchTsdbLeagueEvents(l).filter { it.startMs in (now - DAYS_BACK * DAY) until (now - DAY) && !isPostponed(it) }
                    ingestTeamBadges(parsed, CrestProvider.TSDB)
                    weekData.update { it + ("p|" + l.id to LeagueData(parsed, at, null)) }
                    return@withPermit
                }
                val raws: List<String> = singleDays.mapNotNull { d ->
                    com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
                    sportsCatching { feeds.scoreboardDayRaw(l, d) }.getOrNull()
                }
                val at = System.currentTimeMillis()
                val parsed = tsdbFallback(l, raws.flatMap { raw -> sportsCatching { SportsFeeds.parseScoreboard(l, raw) }.getOrDefault(emptyList()) }.distinctBy { it.id }.let { fixCafFixtureDates(l.id, it) })
                ingestTeamBadges(parsed, CrestProvider.ESPN)
                weekData.update { it + ("p|" + l.id to LeagueData(parsed, if (raws.isEmpty()) at - HOUR else at, null)) }
                // A league with a My Sports row: kept for next time (see readSavedMine).
                if (raws.isNotEmpty() && l.id in rowLeagues) saveGames(pastFile(l.id), at, parsed)
            }
        }
    }

    /** Your teams' whole seasons (every competition), from ESPN: every 6 hours. */
    private suspend fun updateSchedules(now: Long, force: Boolean) {
        com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
        val f = follows.value
        val keys = f.teams.map { it.key }.toSet()
        if (scheduleData.value.keys.any { it !in keys }) scheduleData.update { m -> m.filterKeys { it in keys } }
        // Followed teams' schedules a few at a time instead of one after another.
        val gate = Semaphore(if (smallMemory) 1 else 3)
        kotlinx.coroutines.coroutineScope {
            f.teams.map { t -> async { gate.withPermit { updateOneSchedule(t, now, force) } } }.awaitAll()
        }
    }

    private suspend fun updateOneSchedule(t: FollowedTeam, now: Long, force: Boolean) {
        com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
        val l = SportsCatalog.league(t.leagueId) ?: return
        val path = l.espnPath ?: return
        val cur = scheduleData.value[t.key]
        // A saved schedule that still holds a game gone stale (live for days, or never started) is fetched again now.
        if (cur != null && now - cur.fetchedAt < (if (force) HOUR else 6 * HOUR) && cur.events.none { SportsStale.isStale(it, now) }) return
        if (l.tsdbId != null) {
            val leagueGames = fetchTsdbLeagueEvents(l).filter { ev -> ev.sides.any { it.team.id == t.teamId || it.team.name.equals(t.name, ignoreCase = true) } }
            ingestTeamBadges(leagueGames, CrestProvider.TSDB)
            // The club's continental games live under ESPN ids: match them by name from what is already loaded.
            val clubTeam = TeamInfo(l.id, t.teamId, t.name, t.name, t.abbr, null, t.color, null, t.logo)
            val clubKind = SportsIdentityRuntime.resolveTeam(context, clubTeam).kind
            val continental = known.value.filter { ev ->
                ev.leagueId in SportsCatalog.relatedLeagues(l.id) && ev.sides.any { sd ->
                    SportsLogoResolver.scoreClubMatch(clubTeam, sd.team.fullName.ifBlank { sd.team.name }, candidateSport = "Soccer", resolvedKind = clubKind) >= 0.78
                }
            }
            ingestTeamBadges(continental, CrestProvider.ESPN)
            val mine = (leagueGames + continental).distinctBy { it.id }.sortedBy { it.startMs }
            val atTsdb = System.currentTimeMillis()
            scheduleData.update { it + (t.key to LeagueData(mine, atTsdb, null)) }
            sportsCatching { File(dir, "ts2_${safe(t.key)}.json").writeText("P$atTsdb\n" + SportsEventCodec.encode(mine)) }
            return
        }
        val raws = ArrayList<Pair<League, String>>()
        sportsCatching { feeds.teamScheduleRaw(path, t.teamId, fixtures = false) }.getOrNull()?.let { raws += l to it }
        val related = SportsCatalog.relatedLeagues(l.id)
        if (related.isNotEmpty() || path.startsWith("soccer/") || l.national) {
            com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
            sportsCatching { feeds.teamScheduleRaw(path, t.teamId, fixtures = true) }.getOrNull()?.let { raws += l to it }
            // The team's other competitions: results as well as games to come (ESPN gives a
            // league's results only when asked for that league, so England's Nations League
            // games and friendlies, or a club's cup games, need their own request).
            for (rid in related) {
                val rl = SportsCatalog.league(rid) ?: continue
                val rp = rl.espnPath ?: continue
                for (fixtures in listOf(false, true)) {
                    com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
                    sportsCatching { feeds.teamScheduleRaw(rp, t.teamId, fixtures = fixtures) }.getOrNull()?.let { raws += rl to it }
                }
            }
        }
        val at = System.currentTimeMillis()
        // The league's team list (saved for a week): where the colours come from.
        if (raws.isNotEmpty()) sportsCatching { leagueTeams(l) }
        if (raws.isEmpty()) {
            scheduleData.update { m -> m + (t.key to LeagueData(m[t.key]?.events.orEmpty(), at - 5 * HOUR, "failed")) }
            return
        }
        val list = withContext(com.nuvio.tv.livetv.data.BackgroundWork.quiet) { mergeSchedule(raws) }
        ingestTeamBadges(list, CrestProvider.ESPN)
        scheduleData.update { it + (t.key to LeagueData(list, at, null)) }
        sportsCatching {
            File(dir, "ts_${safe(t.key)}.json").writeText("$at\n" + raws.joinToString(RAW_SEP) { (rl, raw) -> rl.id + "\t" + raw })
            File(dir, "ts2_${safe(t.key)}.json").writeText("P$at\n" + SportsEventCodec.encode(list))
        }
    }

    /** One list from a team's schedule answers: each game once, under the first competition it came with. */
    private fun mergeSchedule(raws: List<Pair<League, String>>): List<SportsEvent> {
        val byId = LinkedHashMap<String, SportsEvent>()
        for ((rl, raw) in raws) {
            // First answer wins: the team's main league is asked first, and only has its own
            // games (or, when the feed says which competition a game is in, it's under that one).
            sportsCatching { SportsFeeds.parseSchedule(rl, raw) }.getOrDefault(emptyList()).let { fixCafFixtureDates(rl.id, it) }.forEach { ev ->
                byId.putIfAbsent(ev.espnId ?: ev.id, ev)
            }
        }
        // A team's schedule from ESPN leaves out the teams' colours (the scoreboard has them):
        // filled in from the league's team list and today's games, so every card has its colours.
        val known = HashMap<String, TeamInfo>()
        fun learn(t: TeamInfo) {
            // Only real colours: the feed's stand-in for a team it gave none for doesn't count.
            if (!TeamColors.isReal(t)) return
            TeamColors.learn(t)
            known.putIfAbsent(SportsCatalog.teamFamily(t.leagueId) + "|" + t.id, t)
        }
        raws.map { it.first }.distinctBy { it.id }.forEach { l -> cachedTeams(l).forEach(::learn) }
        (leagueData.value.values + weekData.value.values).forEach { d -> d.events.forEach { ev -> ev.sides.forEach { learn(it.team) } } }
        synchronized(teamCache) { teamCache.values.toList() }.forEach { list -> list.forEach(::learn) }
        fun fill(side: Side?): Side? {
            // The schedule has no colours, so each team got a stand-in from its name: replaced
            // with the real ones whenever the league's list or today's games have them.
            if (side == null || TeamColors.isReal(side.team)) return side
            val k = known[SportsCatalog.teamFamily(side.team.leagueId) + "|" + side.team.id] ?: return side
            return side.copy(team = side.team.copy(color = k.color, altColor = k.altColor, logo = side.team.logo ?: k.logo))
        }
        return byId.values.map { ev -> if (ev.sides.all { TeamColors.isReal(it.team) }) ev else ev.copy(away = fill(ev.away), home = fill(ev.home)) }
            .sortedBy { it.startMs }
    }

    /** A league's teams as already saved (no download): for colours. */
    private fun cachedTeams(league: League): List<TeamInfo> {
        synchronized(teamCache) { teamCache[league.id] }?.let { return it }
        val file = File(dir, "teams_${safe(league.id)}.json")
        if (!file.exists()) return emptyList()
        // Kept once read: each followed team of a league asked for it again, reading and parsing a
        // file of hundreds of teams every time at start-up.
        val teams = sportsCatching { SportsFeeds.parseTeams(league, file.readText()) }.getOrDefault(emptyList())
        if (teams.isNotEmpty()) synchronized(teamCache) { teamCache[league.id] = teams }
        return teams
    }

    @Volatile private var tsdbIndexAt = 0L

    /**
     * Non-league football: the list of leagues and teams (twice a day, for Pick Your Teams),
     * and the seasons of leagues you follow a team in or have on the top bar (every few minutes
     * while one of their games is on).
     */
    /** Crest provider for a league's feed badges: TheSportsDB leagues carry TSDB badges, the rest ESPN's. */
    private fun crestProviderFor(l: League): CrestProvider =
        if (l.tsdbId != null || l.id.startsWith("tsdb/")) CrestProvider.TSDB else CrestProvider.ESPN

    /**
     * Registers free badge URLs carried by freshly ingested [events] at EVENT_RESPONSE
     * precedence (L2, design section 8.1). ESPN marks are never registered for soccer
     * NATIONAL identities: ESPN's soccer national marks must never serve as match-card
     * crests. Other sports' ESPN national logos are union/board crests and stay
     * wall-validated by CrestFetcher (kind + provider id must agree).
     */
    private fun ingestTeamBadges(events: List<SportsEvent>, provider: CrestProvider) {
        for (ev in events) {
            for (sd in ev.sides) {
                val team = sd.team
                if (team.logo.isNullOrBlank()) continue
                if (provider == CrestProvider.ESPN && isSoccerNational(team)) {
                    continue
                }
                SportsIdentityRuntime.registerEventBadge(context, team, team.logo, provider)
            }
        }
    }

    private fun isSoccerNational(team: TeamInfo): Boolean {
        val soccer = SportsCatalog.league(team.leagueId)?.sport == Sport.FOOTBALL ||
            team.leagueId.startsWith("soccer/") || team.leagueId.startsWith("tsdb/")
        return soccer && SportsIdentityRuntime.resolveTeam(context, team).kind == TeamKind.NATIONAL
    }

    private suspend fun updateTsdb(now: Long, force: Boolean, requiredOnly: Boolean = false) {
        if (!requiredOnly) com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
        val viewing = viewers.value > 0
        val f = follows.value
        val indexAge = now - tsdbIndexAt
        if (!requiredOnly && ((viewing && indexAge > 12 * HOUR) || (force && indexAge > 30 * MINUTE))) {
            sportsCatching { feeds.footballIndexRaw() }.getOrNull()?.let { raw ->
                if (applyTsdbIndex(raw)) {
                    tsdbIndexAt = System.currentTimeMillis()
                    sportsCatching { File(dir, "tsdb_index.json").writeText(raw) }
                }
            } ?: run { tsdbIndexAt = now - 11 * HOUR }
        }
        // Every one of these (non-league football, rugby league and cricket outside the big
        // competitions...), not just your region's: they're nuvio-data's own files, already
        // fetched once a day by its shared job, so reading one more of them costs nothing extra
        // against TheSportsDB itself — the region gate here was only ever about tidiness.
        val wanted = (followedLeagueIds(f) + SportsCatalog.all.map { it.id }).distinct().filter { fromTsdb(it) }
        val required = if (requiredOnly) requiredDuringPlayback() else emptySet()
        for (id in wanted) {
            if (requiredOnly && id !in required) continue
            if (!requiredOnly) com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
            val l = SportsCatalog.league(id) ?: continue
            val cur = tsdbData.value[id]
            val busy = cur?.events?.any { it.state == GameState.LIVE || (it.state == GameState.PRE && it.startMs in (now - 20 * MINUTE)..(now + 15 * MINUTE)) } == true
            val maxAge = when {
                busy && (viewing || force) -> 4 * MINUTE
                busy -> 10 * MINUTE
                force -> 30 * MINUTE
                else -> 3 * HOUR
            }
            if (cur != null && now - cur.fetchedAt < maxAge) continue
            val tid = tsdbFileId(id)
            val raw = sportsCatching { feeds.footballLeagueRaw(tid) }.getOrNull()
            val at = System.currentTimeMillis()
            if (raw == null) {
                tsdbData.update { m -> m + (id to LeagueData(m[id]?.events.orEmpty(), at - maxAge + 5 * MINUTE, "failed")) }
                continue
            }
            val teams = tsdbTeams[id].orEmpty().associateBy { it.id }
            val list = sportsCatching { SportsFeeds.parseFootballLeague(l, raw, teams) }.getOrDefault(emptyList())
            ingestTeamBadges(list, CrestProvider.TSDB)
            tsdbData.update { it + (id to LeagueData(list, at, null)) }
            sportsCatching { File(dir, "tsdb_$tid.json").writeText(raw) }
        }
        // Only tidy up once the league list has loaded: without it, every league that only comes
        // from that list looks unwanted, and their games (already fetched) were thrown away.
        if (!requiredOnly && SportsCatalog.extra.isNotEmpty() && tsdbData.value.keys.any { it !in wanted }) {
            tsdbData.update { m -> m.filterKeys { it in wanted } }
        }
    }

    /** The non-league leagues and their teams, from the list file. False if it couldn't be read. */
    private fun applyTsdbIndex(raw: String): Boolean {
        val list = sportsCatching { SportsFeeds.parseFootballIndex(raw) }.getOrNull() ?: return false
        if (list.isEmpty()) return false
        list.forEach { if (!it.alias) tsdbTeams[it.league.id] = it.teams }
        tsdbAlias = list.filter { it.alias }.associate { it.league.id to it.tsdbId }
        _listingSourceLeagues.value = SportsCatalog.all.filter(SportsEventListings::hasSourceChoice)
            .mapTo(HashSet()) { it.id }.apply { addAll(tsdbAlias.keys) }
        SportsCatalog.setExtra(list.filterNot { it.alias }.map { it.league })
        return true
    }

    /** Leagues whose feed wouldn't take a range of days (asked one day at a time from then on). */
    private val dayByDay: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    /**
     * A league's games for the three days around today: one request for the whole range; if the
     * feed won't take that, one request per day; failing that, whatever day the feed picks.
     */
    private suspend fun fetchScoreboard(l: League, @Suppress("UNUSED_PARAMETER") from: String, @Suppress("UNUSED_PARAMETER") to: String, days: List<String>): List<String> {
        // ESPN turns down a range of days ("20261019-20261021": HTTP 400, in every league), so
        // a day at a time (the ESPN check in nuvio-data showed it). The days are independent
        // requests, so they go out together: the wait is one round trip, not three.
        val firstError = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        val singles = if (smallMemory || days.size < 2) days.mapNotNull { d ->
            scoreCheckpoint(l.id)
            sportsCatching { feeds.scoreboardDayRaw(l, d) }.onFailure { firstError.compareAndSet(null, it) }.getOrNull()
        } else kotlinx.coroutines.coroutineScope {
            days.map { d ->
                async(Dispatchers.IO) {
                    scoreCheckpoint(l.id)
                    sportsCatching { feeds.scoreboardDayRaw(l, d) }.onFailure { firstError.compareAndSet(null, it) }.getOrNull()
                }
            }.awaitAll().filterNotNull()
        }
        if (singles.isNotEmpty()) return singles
        scoreCheckpoint(l.id)
        sportsCatching { feeds.scoreboardDefaultRaw(l) }.getOrNull()?.let { return listOf(it) }
        throw firstError.get() ?: java.io.IOException("no answer")
    }

    /**
     * [l]'s scoreboard for [days], from the shared cache nuvio-data's own job keeps (one GitHub
     * file, read by every TV, instead of every TV asking ESPN itself): yesterday, today and
     * tomorrow for every built-in league that isn't being followed, played, or shown right now.
     * Falls back to asking ESPN directly only for a day the cache hasn't reached yet, and only
     * once this league's own data has gone properly stale — so a brand-new league, or the shared
     * job being a few minutes behind, doesn't turn into a direct ESPN call for every one of the
     * ~150 leagues this covers, every few minutes.
     */
    private fun fetchViaSharedCache(l: League, days: List<String>, now: Long, espnProblem: String? = null): List<String>? {
        scoreCheckpoint(l.id)
        // days = [yesterday, today, tomorrow]; today can go a little longer between shared
        // refreshes than the app would ask for it itself, edge days much longer still.
        // The file is read once for all three days, and not at all when it hasn't changed.
        val read = feeds.espnSharedRead(l.id, "day", days, now) { i -> if (i == 1) 20 * MINUTE else 90 * MINUTE }
        if (read?.unchanged == true) {
            if (leagueData.value[l.id] != null) return null
            feeds.forgetShared(l.id, "day")
            return fetchViaSharedCache(l, days, now, espnProblem)
        }
        val found = read?.raws.orEmpty()
        val byDay = days.map { d -> d to found[d] }
        val have = byDay.mapNotNull { it.second }
        val missing = byDay.filter { it.second == null }.map { it.first }
        if (missing.isEmpty()) return have
        val longStale = now - lastChecked(l.id, leagueData.value[l.id]) > 90 * MINUTE
        // ESPN asked only when it hasn't just turned this TV away (or was asked a moment ago).
        var espnWhy = espnProblem
        val direct = if (espnProblem == null && !feeds.espnRefused(now) && (longStale || have.isEmpty())) missing.mapNotNull { d ->
            scoreCheckpoint(l.id)
            sportsCatching { feeds.scoreboardDayRaw(l, d) }.onFailure { if (espnWhy == null) espnWhy = describe(it) }.getOrNull()
        } else emptyList()
        val all = have + direct
        if (all.isEmpty()) {
            val espn = espnWhy ?: if (feeds.espnRefused(now)) "HTTP 403" else "no answer"
            throw java.io.IOException("ESPN: $espn; ${read?.problem ?: "the shared copy didn't have it yet"}")
        }
        return all
    }

    /**
     * The same idea as [fetchViaSharedCache], for the day-after-tomorrow-to-a-week-ahead window:
     * the shared cache's own week-ahead days are allowed to go longer between refreshes (they're
     * a schedule, not a live score), falling back to a direct day-at-a-time ESPN call only for a
     * day the cache hasn't reached yet, once this league's own week data has gone stale.
     */
    private suspend fun fetchWeekViaSharedCache(l: League, singleDays: List<String>, now: Long): List<String>? {
        com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
        val read = feeds.espnSharedRead(l.id, "week", singleDays, now) { 6 * HOUR }
        if (read?.unchanged == true) {
            if (weekData.value[l.id] != null) return null
            feeds.forgetShared(l.id, "week")
            return fetchWeekViaSharedCache(l, singleDays, now)
        }
        val found = read?.raws.orEmpty()
        val byDay = singleDays.map { d -> d to found[d] }
        val have = byDay.mapNotNull { it.second }
        val missing = byDay.filter { it.second == null }.map { it.first }
        if (missing.isEmpty()) return have
        val longStale = now - lastChecked("wk|" + l.id, weekData.value[l.id]) > 8 * HOUR
        val direct = if (!feeds.espnRefused(now) && (longStale || have.isEmpty())) missing.mapNotNull { d ->
            com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
            sportsCatching { feeds.scoreboardDayRaw(l, d) }.getOrNull()
        } else emptyList()
        return have + direct
    }

    private fun describe(e: Throwable): String = when (e) {
        is java.net.UnknownHostException -> "no internet or the address can't be found"
        is java.net.SocketTimeoutException -> "timed out"
        is javax.net.ssl.SSLException -> "secure connection failed: ${e.message?.take(60)}"
        else -> e.message?.take(80)?.ifBlank { null } ?: e.javaClass.simpleName
    }

    private suspend fun coroutineScopeFetch(list: List<League>, block: suspend (League) -> Unit) {
        kotlinx.coroutines.coroutineScope { list.map { l -> async { block(l) } }.awaitAll() }
    }

    /** TheSportsDB's team colours (nuvio-data's sportsdb/colors.json); the saved copy when it can't be reached. */
    private fun updateTeamColors() {
        val raw = sportsCatching { feeds.teamColorsRaw() }.getOrNull() ?: return
        if (TeamColors.loadFile(raw)) sportsCatching { File(dir, "team_colors.json").writeText(raw) }
    }

    /** TheSportsDB's TV listings (a few hundred games' channels in many countries); the last saved copy when the file can't be reached. */
    private suspend fun updateTv() {
        val file = File(dir, "tv.json")
        val raw = sportsCatching { feeds.tvListingsRaw() }.onSuccess { sportsCatching { file.writeText(it) } }.getOrNull() ?: return
        val list = sportsCatching { SportsTvListings.parse(raw) }.getOrDefault(emptyList())
        if (list.isNotEmpty()) tvData.value = list
    }

    private var playersIndex: List<SportsPlayers.Entry>? = null

    /**
     * [team]'s players, or null when we have none for it. The files change weekly, so a saved copy under
     * a week old is used as it is; an older one only when the file can't be reached.
     */
    suspend fun teamPlayers(team: TeamInfo): Roster? = withContext(Dispatchers.IO) {
        runCatching {
            fun cached(f: File): String? = f.takeIf { it.exists() }?.let { runCatching { it.readText() }.getOrNull() }
            fun fresh(f: File) = f.exists() && System.currentTimeMillis() - f.lastModified() < 7L * 24 * 3600 * 1000
            val iFile = File(dir, "players_index.json")
            val index = playersIndex ?: run {
                val raw = (if (fresh(iFile)) cached(iFile) else null)
                    ?: runCatching { feeds.playersIndexRaw() }.onSuccess { runCatching { iFile.writeText(it) } }.getOrNull()
                    ?: cached(iFile)
                SportsPlayers.parseIndex(raw ?: return@runCatching null)
            }.also { playersIndex = it }
            val entry = SportsPlayers.find(team, index) ?: return@runCatching null
            val tFile = File(dir, "pl_${entry.id}.json")
            val raw = (if (fresh(tFile)) cached(tFile) else null)
                ?: runCatching { feeds.playersRaw(entry.id) }.onSuccess { runCatching { tFile.writeText(it) } }.getOrNull()
                ?: cached(tFile) ?: return@runCatching null
            SportsPlayers.parseRoster(raw).takeIf { it.players.isNotEmpty() }
        }.getOrNull()
    }

    private suspend fun updateFixtures(requiredOnly: Boolean = false) {
        if (!requiredOnly) com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
        val required = if (requiredOnly) requiredDuringPlayback() else emptySet()
        val now = System.currentTimeMillis()
        // Every one of these, not just your region's: one request per slug regardless of how
        // many leagues or regions use it, so there's no traffic reason to hold any of them back.
        // (Leagues TheSportsDB's files fill, WWE or MotoGP, are read with those instead.)
        val leagues = SportsCatalog.all.filter { it.fixtureSlug != null && it.id !in tsdbAlias }
        for (l in leagues) {
            if (requiredOnly && (l.id !in required || now - (fixtureData.value[l.id]?.fetchedAt ?: 0L) < 10 * MINUTE)) continue
            if (!requiredOnly) com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
            val slug = l.fixtureSlug ?: continue
            val file = File(dir, "fx_$slug.json")
            val raw = sportsCatching { feeds.fixturesRaw(slug) }.onSuccess { sportsCatching { file.writeText(it) } }.getOrNull()
                ?: sportsCatching { file.readText() }.getOrNull() ?: continue
            val list = sportsCatching { SportsFeeds.parseFixtures(l, raw) }.getOrDefault(emptyList())
            fixtureData.update { it + (l.id to LeagueData(list, System.currentTimeMillis(), null)) }
        }
        // Wrestling's schedule (from TheSportsDB, through a file a GitHub job keeps up to date).
        // (Boxing's fight cards come in the same file.) One request total, whoever asks for it.
        val wrestling = SportsCatalog.all.filter {
            (it.sport == Sport.WRESTLING || it.id == "guide/boxing") && it.id !in tsdbAlias &&
                (!requiredOnly || (it.id in required && now - (fixtureData.value[it.id]?.fetchedAt ?: 0L) >= 10 * MINUTE))
        }.map { it.id }.toSet()
        if (wrestling.isNotEmpty()) {
            if (!requiredOnly) com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
            val file = File(dir, "fx_wrestling.json")
            val raw = sportsCatching { feeds.wrestlingRaw() }.onSuccess { sportsCatching { file.writeText(it) } }.getOrNull()
                ?: sportsCatching { file.readText() }.getOrNull()
            if (raw != null) {
                val byLeague = sportsCatching { SportsFeeds.parseWrestling(raw) }.getOrDefault(emptyMap())
                val at = System.currentTimeMillis()
                fixtureData.update { cur ->
                    cur + byLeague.filterKeys { it in wrestling }.mapValues { (_, list) -> LeagueData(list, at, null) }
                }
            }
        }
    }

    /** Where a followed league's weeks ahead ("ah_") or season ("as_", [SEASON_KEY]) are saved. */
    private fun aheadFile(key: String): File =
        if (key.startsWith(SEASON_KEY)) File(dir, "as_${safe(key.removePrefix(SEASON_KEY))}.json") else File(dir, "ah_${safe(key)}.json")

    /**
     * Your leagues' weeks ahead and seasons as last saved, so their My Sports rows (UFC, F1,
     * golf: nothing this week) show as soon as the page opens instead of after every league's
     * week has been fetched. Kept at their saved time, so they're fetched again when due.
     */
    private fun readSavedAhead(f: SportsFollows): Map<String, LeagueData> {
        val now = System.currentTimeMillis()
        val out = HashMap<String, LeagueData>()
        for (id in (f.pins + f.leagues).toSet()) {
            val l = SportsCatalog.league(id) ?: continue
            if (l.espnPath == null) continue
            for (key in listOf(id, SEASON_KEY + id)) {
                val file = aheadFile(key)
                if (!file.exists()) continue
                runCatching {
                    if (now - file.lastModified() > 7 * DAY) return@runCatching
                    val (savedAt, games) = readGames(l, file.readText(), "ah|$key") ?: return@runCatching
                    out[key] = LeagueData(games, savedAt, null)
                }
            }
        }
        return out
    }

    /** A league's week ahead as last saved (left out when over 3 days old). */
    private fun readSavedWeek(l: League, now: Long): LeagueData? {
        val file = File(dir, "wk_${safe(l.id)}.json")
        if (!file.exists()) return null
        return runCatching {
            if (now - file.lastModified() > 3 * DAY + HOUR) return@runCatching null
            val (savedAt, games) = readGames(l, file.readText(), "wk|" + l.id) ?: return@runCatching null
            // Checked since without a change: as fresh as that check.
            val at = maxOf(savedAt, file.lastModified())
            if (now - at > 3 * DAY) return@runCatching null
            LeagueData(games, at, null)
        }.getOrNull()
    }

    /** Where a followed league's last week of results (2 to 7 days back) is saved. */
    private fun pastFile(leagueId: String): File = File(dir, "pa_${safe(leagueId)}.json")

    /**
     * Everything you follow, as last saved, read straight away so My Sports has it when the
     * page opens: your leagues' week ahead and last week's results, and your teams' seasons
     * (these used to wait for the slow pass over every league, and last week's results
     * weren't saved at all).
     */
    private fun readSavedMine(f: SportsFollows) {
        val now = System.currentTimeMillis()
        val leagues = followedLeagueIds(f).mapNotNull { SportsCatalog.league(it) }.filter { it.espnPath != null }
        val wk = HashMap<String, LeagueData>()
        for (l in leagues) readSavedWeek(l, now)?.let { wk[l.id] = it }
        // Last week's results, for the leagues with a row of their own.
        for (id in (f.pins + f.leagues).toSet()) {
            val l = SportsCatalog.league(id)?.takeIf { it.espnPath != null } ?: continue
            val file = pastFile(id)
            if (!file.exists()) continue
            runCatching {
                if (now - file.lastModified() > 2 * DAY) return@runCatching
                val (savedAt, games) = readGames(l, file.readText(), "pa|$id") ?: return@runCatching
                wk["p|$id"] = LeagueData(games, savedAt, null)
            }
        }
        if (wk.isNotEmpty()) weekData.update { wk + it }
        val sched = HashMap<String, LeagueData>()
        for (t in f.teams) {
            // The schedule as already worked out (short form), when it's as new as the raw answers:
            // reading and parsing ESPN's whole season answers for every followed team took seconds.
            val quick = File(dir, "ts2_${safe(t.key)}.json")
            val rawFile = File(dir, "ts_${safe(t.key)}.json")
            if (quick.exists() && (!rawFile.exists() || quick.lastModified() >= rawFile.lastModified() - 5_000L)) {
                val got = runCatching {
                    val text = quick.readText()
                    val nl = text.indexOf('\n')
                    val at = text.substring(1, nl).toLong()
                    SportsEventCodec.decode(text.substring(nl + 1))?.let { LeagueData(it, at, null) }
                }.getOrNull()
                if (got != null) { sched[t.key] = got; continue }
            }
            val file = rawFile
            if (!file.exists()) continue
            runCatching {
                val text = file.readText()
                val nl = text.indexOf('\n')
                val at = text.substring(0, nl).toLong()
                val raws = text.substring(nl + 1).split(RAW_SEP).mapNotNull { part ->
                    val tab = part.indexOf('\t')
                    if (tab <= 0) null else SportsCatalog.league(part.substring(0, tab))?.let { it to part.substring(tab + 1) }
                }
                if (raws.isNotEmpty()) {
                    val worked = LeagueData(mergeSchedule(raws), at, null)
                    sched[t.key] = worked
                    sportsCatching { quick.writeText("P$at\n" + SportsEventCodec.encode(worked.events)) }
                }
            }
        }
        if (sched.isNotEmpty()) scheduleData.update { sched + it }
    }

    /** The saved scores of [ids] (leagues read from their files; too old ones are left out). */
    private fun readSavedScores(ids: Set<String>): Map<String, LeagueData> {
        val now = System.currentTimeMillis()
        val m = HashMap<String, LeagueData>()
        for (l in SportsCatalog.leagues) {
            if (l.espnPath == null || l.id !in ids) continue
            readSavedLeague(l, now)?.let { m[l.id] = it }
        }
        return m
    }

    private fun readSavedLeague(l: League, now: Long): LeagueData? {
        val file = File(dir, "sb_${safe(l.id)}.json")
        if (!file.exists()) return null
        return runCatching {
            // Too old to be worth reading (saved more than 2 days ago).
            if (now - file.lastModified() > 2 * DAY + HOUR) return@runCatching null
            val (savedAt, games) = readGames(l, file.readText(), "sb|" + l.id) ?: return@runCatching null
            // Checked since without a change: as fresh as that check.
            val at = maxOf(savedAt, file.lastModified())
            if (now - at > 2 * DAY) return@runCatching null
            // Saved a while ago: counts as old, so it's checked again when wanted.
            LeagueData(games, at, null)
        }.getOrNull()
    }

    /** TheSportsDB's TV listings as last saved: on their own, so the rest needn't wait for them (1.4 s on a Shield). */
    private fun loadSavedTv() {
        val t0 = System.currentTimeMillis()
        runCatching {
            File(dir, "tv.json").takeIf { it.exists() }?.readText()?.let { raw ->
                val list = SportsTvListings.parse(raw)
                if (list.isNotEmpty()) tvData.value = list
            }
        }
        val took = System.currentTimeMillis() - t0
        if (took >= 300) LiveTvLoadReport.add("Sports: reading saved TV listings took $took ms (in the background)")
    }

    /** The saved week-ahead files: league -> games (too old ones left out). */
    private fun readSavedWeeks(now: Long): HashMap<String, LeagueData> {
        val wk = HashMap<String, LeagueData>()
        for (l in SportsCatalog.leagues) {
            if (l.espnPath == null || l.id in weekData.value) continue
            readSavedWeek(l, now)?.let { wk[l.id] = it }
        }
        return wk
    }

    /** Everything else saved last time ([skip]: leagues whose scores were already read). */
    private fun loadCache(skip: Set<String> = emptySet()) {
        val now = System.currentTimeMillis()
        // Which saved files take long to read at start-up (shown in the Start-Up Report when over 0.3 s).
        var lapAt = System.currentTimeMillis()
        fun lap(what: String) {
            val t = System.currentTimeMillis()
            if (t - lapAt >= 300) LiveTvLoadReport.add("Sports: reading saved $what took ${t - lapAt} ms")
            lapAt = t
        }
        loadCompactSeen()
        // The week files are read on a second thread beside the league files (two separate sets of
        // files, nothing shared), instead of one set after the other.
        val pool = java.util.concurrent.Executors.newFixedThreadPool(3) { r -> Thread(r, "sports-saved").apply { priority = Thread.NORM_PRIORITY - 1 } }
        val wkTask = pool.submit<HashMap<String, LeagueData>> { readSavedWeeks(now) }
        // The league files in two halves, each on its own thread (separate files, nothing shared).
        val toRead = SportsCatalog.leagues.filter { it.espnPath != null && it.id !in skip }
        val halves = listOf(toRead.filterIndexed { i, _ -> i % 2 == 0 }, toRead.filterIndexed { i, _ -> i % 2 == 1 })
        val tasks = halves.map { part ->
            pool.submit<HashMap<String, LeagueData>> {
                val r = HashMap<String, LeagueData>()
                for (l in part) readSavedLeague(l, now)?.let { r[l.id] = it }
                r
            }
        }
        val m = HashMap<String, LeagueData>()
        tasks.forEach { t -> runCatching { m.putAll(t.get()) } }
        lap("league scores")
        // TheSportsDB's list first: which of the app's leagues it fills.
        runCatching { File(dir, "tsdb_index.json").takeIf { it.exists() }?.readText()?.let { applyTsdbIndex(it) } }
        lap("non-league list")
        val fx = HashMap<String, LeagueData>()
        for (l in SportsCatalog.leagues) {
            val slug = l.fixtureSlug ?: continue
            val file = File(dir, "fx_$slug.json")
            if (!file.exists()) continue
            runCatching { fx[l.id] = LeagueData(SportsFeeds.parseFixtures(l, file.readText()), 0L, null) }
        }
        runCatching {
            val file = File(dir, "fx_wrestling.json")
            if (file.exists()) SportsFeeds.parseWrestling(file.readText()).forEach { (id, list) -> fx[id] = LeagueData(list, 0L, null) }
        }
        lap("fixtures")
        // Added to the page's own leagues, read first (see start).
        leagueData.update { it + m }
        fixtureData.value = fx
        // The week ahead, team seasons and non-league football, as last saved.
        val wk = runCatching { wkTask.get() }.getOrElse { HashMap() }
        pool.shutdown()
        // Preserve followed leagues and recent results loaded first, or newer fetched data.
        weekData.update { wk + it }
        lap("week files")
        val f = follows.value
        val ts = HashMap<String, LeagueData>()
        for (id in (followedLeagueIds(f).filter { it.startsWith("tsdb/") } + tsdbAlias.keys).distinct()) {
            val l = SportsCatalog.league(id) ?: continue
            val file = File(dir, "tsdb_${tsdbFileId(id)}.json")
            if (!file.exists()) continue
            runCatching {
                ts[id] = LeagueData(SportsFeeds.parseFootballLeague(l, file.readText(), tsdbTeams[id].orEmpty().associateBy { it.id }), 0L, null)
            }
        }
        tsdbData.value = ts
        lap("non-league leagues")
        runCatching { File(dir, "team_colors.json").takeIf { it.exists() }?.readText()?.let { TeamColors.loadFile(it) } }
    }

    // ------------------------------------------------------------------ matching channels

    /**
     * Finding channels for the games is heavy (it reads the whole guide), so it only runs when
     * something it depends on has really changed: the games (a new game, a start time moved, a
     * network added), your channels, the guide itself being replaced, Sports settings or
     * follows, a new day, or a Fix Channel pick. Plus one round every few hours as a safety
     * net. It used to run every 15 minutes and after every automatic playlist / guide check,
     * even when nothing was new, and that work made video stutter on slower boxes.
     * Never while video is playing full screen (Live TV or Nuvio's player), unless you're on the
     * Sports page: it waits until you're back in the guide or the menus.
     */
    @OptIn(FlowPreview::class)
    private suspend fun matchLoop() {
        val trigger = combine(
            // The games: only what changes the search (not scores or clocks). Numbers instead of
            // a list of ~1000 strings each time the feed updates: which games there are, and their
            // details (start times, how many networks listed). The details move often while games
            // are on (a network added, a time nudged), so on their own they only get a quick match.
            combine(events, known, settings, listingContext, reminderContext) { current, all, s, context, reminders ->
                val now = System.currentTimeMillis()
                SportsMatchingEvents.select(current, SportsEventListings.withContext(all, context + reminders, now), s, now)
            }.map { list ->
                var games = 17L
                var details = 17L
                var n = 0
                for (e in list) {
                    if (e.source == EventSource.GUIDE) continue
                    games = games * 31 + e.id.hashCode()
                    details = details * 31 + e.startMs; details = details * 31 + e.broadcasts.size
                    n++
                }
                GamesKey(n, games, details)
            }.distinctUntilChanged(),
            // Your channels (any added, removed or renamed in a playlist update).
            channelStore.displayChannels.map { list ->
                var h = 17L
                for (c in list) h = h * 31 + c.key.hashCode()
                list.size to h
            }.distinctUntilChanged(),
            // Changing your channel order doesn't search again: the shown lists follow it at once
            // (see [matches]), and the next search uses it to pick which channels a game keeps.
            settings.map {
                listOf(it.networkChannels, it.eventChannels, it.teamChannels, it.leagueChannels, it.blocked,
                    it.bestChannelFirst, it.hiddenLeagues, it.region, it.preferredGroups)
            }.distinctUntilChanged(),
            follows.map { Triple(it.words, it.leagues, it.excludedGuideTitles) }.distinctUntilChanged(),
            // Live TV ready, and the guide really replaced (not every update check that found nothing new).
            combine(liveRepo.status.map { it.loadedOnce }, liveRepo.guideGeneration) { a, b -> a to b }.distinctUntilChanged()
        ) { a, b, c, d, e -> listOf(a, b, c, d, e) }
        var lastRun = 0L
        scope.launch {
            // Safety net: a round every few hours, in case something changed that we didn't hear about.
            while (true) {
                delay(15 * MINUTE)
                if (System.currentTimeMillis() - lastRun > SAFETY_ROUND) kickMatch("a few hours since the last search")
            }
        }
        scope.launch {
            // A new day: "yesterday to tomorrow" moves on, so other games come into range.
            while (true) {
                delay((dayStart(1) + MINUTE - System.currentTimeMillis()).coerceAtLeast(MINUTE))
                kickMatch("a new day")
            }
        }
        scope.launch {
            // A round put off because Live TV was busy updating: run it once the update is done.
            liveRepo.status.map { it.loading }.distinctUntilChanged().collect { loading ->
                if (!loading && matchMissed) kickMatch("Live TV update done")
            }
        }
        // A playlist turned off (or its live channels switched off) or deleted: its channels leave
        // every game right now, and the full search follows without waiting its usual 10 minutes.
        // The quick search only ever adds channels, so without this they stayed until the next
        // full search.
        scope.launch {
            var known: Set<String>? = null
            prefs.playlists.collect { list ->
                val ids = list.mapTo(HashSet()) { it.id }
                val gone = list.filter { !it.liveEnabled }.mapTo(HashSet()) { it.id }
                known?.let { gone += it - ids }
                known = ids
                if (gone.isNotEmpty() && dropMatchesOf(gone)) {
                    playlistOffPending = true
                    pickPending = true
                    kickMatch("a playlist was turned off")
                }
            }
        }
        // Last time's matches straight away (the games, the channels), so the page isn't empty
        // while the new round runs.
        scope.launch {
            val saved = withContext(Dispatchers.IO) { runCatching { File(dir, "matches.json").takeIf { it.exists() }?.readText() }.getOrNull() }
            if (saved != null) {
                val all = channelStore.displayChannels.first { it.isNotEmpty() }
                if (_matches.value.isEmpty() || synchronized(gameSearches) { gameSearches.isNotEmpty() }) runCatching { restoreMatches(saved, all) }
            }
            val searchedDuringRestore = synchronized(gameSearches) { initialMatchesRead = true; gameSearches.isNotEmpty() }
            if (searchedDuringRestore) sportsCatching { saveMatches() }
            // The guide-only sports those matches belong to, from the last search of this guide.
            runCatching { restoreSavedGuideEvents() }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                Log.w(TAG, "Saved guide events unavailable", it)
            }
        }
        // Not before the saved games are read: a search with no games found nothing, then ran again.
        cacheLoaded.first { it }
        // What the last full search was run for, to tell a real change from games' details moving.
        var lastFullKey: List<Any?>? = null
        var lastFullKick = -1
        var lastFullAt = 0L
        var lastQuickAt = 0L
        combine(trigger, matchKick) { t, k -> t to k }.debounce { if (_matches.value.isEmpty()) 0L else 1_500L }.collect { (key, kick) ->
            // Put off (not lost): it runs when the app is back in front / the update is done.
            if (!foreground.value && viewers.value == 0) { matchMissed = true; return@collect }
            if (!settings.value.showInSidebar && viewers.value == 0) { matchMissed = true; return@collect }
            val status = liveRepo.status.value
            // Never the very first match against a playlist that's still importing: it would
            // both fight the import for the database (which is what made this take minutes) and
            // match against a guide that isn't fully there yet (so real channels get missed).
            if (!status.loadedOnce) { matchMissed = true; return@collect }
            if (status.loading && !status.quiet && _matches.value.isNotEmpty() && !pickPending) { matchMissed = true; return@collect }
            // Optional matching waits outside the shared heavy-work lock while a movie plays;
            // recordings and required score updates remain free to run.
            com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
            // Cleared when the full search starts (below), so a pick made while it waits still counts.
            val picked = pickPending
            val firstSearch = _matches.value.isEmpty()
            // The first guide build can take minutes. Show simple matches for live games
            // as soon as the playlist is ready, then wait for the guide to finish.
            if (firstSearch &&
                (com.nuvio.tv.livetv.data.BackgroundWork.guideBuilding.value || liveRepo.guideReadBusy())) {
                if (!matchOrDefer(quickOnly = true)) return@collect
            }
            // The very first search (nothing shown yet) waits for the start-up guide read to finish:
            // both work on the same guide database, which made the search take many minutes, and
            // the guide isn't all there yet anyway.
            // Same while the guide is being built (a first setup, or new guide files): searching
            // before it's in found channels for only a few games.
            if (firstSearch && com.nuvio.tv.livetv.data.BackgroundWork.guideBuilding.value) {
                _matching.value = true
                val w0 = System.currentTimeMillis()
                kotlinx.coroutines.withTimeoutOrNull(10 * 60_000L) {
                    com.nuvio.tv.livetv.data.BackgroundWork.guideBuilding.first { !it }
                }
                _matching.value = false
                LiveTvLoadReport.add("Sports matching waited ${(System.currentTimeMillis() - w0) / 1000} s for the guide to be built")
            }
            if (firstSearch && liveRepo.guideReadBusy()) {
                _matching.value = true
                var waited = 0
                while (liveRepo.guideReadBusy() && waited < 300_000) { delay(1_000); waited += 1_000 }
                _matching.value = false
                if (waited > 0) LiveTvLoadReport.add("Sports matching waited ${waited / 1000} s for the guide to finish loading")
            }
            // "Start in Full Screen": not while the last channel is starting / playing full screen.
            com.nuvio.tv.livetv.data.BackgroundWork.awaitLiveHold()
            // Not while video is playing full screen (unless you're on the Sports page).
            awaitNotWatching()
            matchMissed = false
            // Only the details of games already listed moved (a score update brought a network or
            // a nudged start time): the quick match (no guide read), at most every 2 minutes. The
            // next full search picks the details up. A full search for every such wiggle ran one
            // after another all afternoon on busy sports days, keeping slower boxes busy.
            val games = key.firstOrNull() as? GamesKey
            val lastGames = lastFullKey?.firstOrNull() as? GamesKey
            val sameAsLastFull = lastFullKey != null && kick == lastFullKick &&
                key.drop(1) == lastFullKey?.drop(1) && games?.count == lastGames?.count && games?.games == lastGames?.games
            if (!firstSearch && !picked && sameAsLastFull) {
                if (System.currentTimeMillis() - lastQuickAt >= QUICK_MATCH_GAP) {
                    lastQuickAt = System.currentTimeMillis()
                    if (!matchOrDefer(quickOnly = true)) return@collect
                }
                return@collect
            }
            val why = when {
                firstSearch -> "first search"
                picked -> if (playlistOffPending) "a playlist was turned off" else "a channel pick"
                lastFullKey == null -> kickReason ?: "app start"
                kick != lastFullKick -> kickReason ?: "asked again"
                games?.count != lastGames?.count || games?.games != lastGames?.games -> "games added or removed"
                key.getOrNull(1) != lastFullKey?.getOrNull(1) -> "your channels changed"
                key.getOrNull(2) != lastFullKey?.getOrNull(2) -> "Sports settings changed"
                key.getOrNull(3) != lastFullKey?.getOrNull(3) -> "follows changed"
                else -> "new guide"
            }
            // A real change soon after the last full search: quick channels now, the full search
            // once 10 minutes have passed since the last one (a channel pick doesn't wait).
            val wait = MIN_FULL_MATCH_GAP - (System.currentTimeMillis() - lastFullAt)
            if (!firstSearch && !picked && lastFullAt > 0L && wait > 0L) {
                if (System.currentTimeMillis() - lastQuickAt >= QUICK_MATCH_GAP) {
                    lastQuickAt = System.currentTimeMillis()
                    if (!matchOrDefer(quickOnly = true)) return@collect
                }
                val until = System.currentTimeMillis() + wait
                while (System.currentTimeMillis() < until && !pickPending) delay(1_000)
                if (!foreground.value && viewers.value == 0) { matchMissed = true; return@collect }
                awaitNotWatching()
            }
            lastFullKey = key
            lastFullKick = kick
            lastFullAt = System.currentTimeMillis()
            lastQuickAt = lastFullAt
            pickPending = false
            playlistOffPending = false
            lastRun = System.currentTimeMillis()
            val t0 = System.currentTimeMillis()
            if (!matchOrDefer()) return@collect
            lastMatchAt = System.currentTimeMillis()
            val took = lastMatchAt - t0
            if (took > 2_000) LiveTvLoadReport.add("Sports matching took ${took / 1000.0} s (page open: ${viewers.value > 0}; for: $why)")
            runCatching { saveMatches() }
        }
    }

    /** The games, for telling a new or removed game from details moving (see [matchLoop]). */
    private data class GamesKey(val count: Int, val games: Long, val details: Long)
    private val matchKick = MutableStateFlow(0)
    /** What asked for the next search (shown in the start-up report). */
    @Volatile private var kickReason: String? = null
    private fun kickMatch(reason: String) { kickReason = reason; matchKick.value++ }
    @Volatile private var lastMatchAt = 0L
    /** A round was put off (app in the background, Live TV updating): run it at the next chance. */
    @Volatile private var matchMissed = false

    private suspend fun matchOrDefer(quickOnly: Boolean = false): Boolean = try {
        if (quickOnly) runMatch(quickOnly = true)
        else com.nuvio.tv.livetv.data.BackgroundWork.heavy { runMatch() }
        true
    } catch (deferred: SportsMatchDeferred) {
        // The matcher has already closed its cursor and released the heavy lock. Keep the
        // last complete result; closing the movie kicks a fresh search over every channel.
        matchMissed = true
        if (!com.nuvio.tv.livetv.data.BackgroundWork.onDemandPlaying.value) matchKick.value++
        false
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Log.w(TAG, "Sports matching failed", failure)
        false
    }

    /** Live TV full screen or Nuvio's player open: someone is watching. */
    private fun watching(): Boolean =
        com.nuvio.tv.livetv.data.BackgroundWork.nuvioPlaying.value || com.nuvio.tv.livetv.ui.LiveTvFullscreen.active.value

    /**
     * Video is playing: full screen or Nuvio's player, and on low-memory TVs also a Live TV
     * channel playing or starting anywhere (the guide's preview too).
     */
    private fun videoBusy(): Boolean =
        watching() || (smallMemory && playback.state.value.let { it.channelKey != null && (it.isPlaying || it.isBuffering) })

    /** Waits while [videoBusy]; the Sports page being open ends the wait. */
    private suspend fun awaitVideoIdle() {
        if (viewers.value > 0 || !videoBusy()) return
        combine(
            com.nuvio.tv.livetv.data.BackgroundWork.nuvioPlaying,
            com.nuvio.tv.livetv.ui.LiveTvFullscreen.active,
            playback.state,
            viewers
        ) { _, _, _, v -> v > 0 || !videoBusy() }.first { it }
    }

    /** Low-memory TVs: the slower Sports work (week ahead, past days, schedules) waits for video to stop. */
    private suspend fun awaitVideoIdleIfSmall() {
        if (smallMemory) awaitVideoIdle()
    }

    /** Waits while video plays full screen; the Sports page being open ends the wait. */
    private suspend fun awaitNotWatching() {
        if (viewers.value > 0 || !videoBusy()) return
        val t0 = System.currentTimeMillis()
        awaitVideoIdle()
        // Back from the video: a moment for the guide / menu to settle first.
        if (viewers.value == 0) delay(5_000)
        LiveTvLoadReport.add("Sports matching waited ${(System.currentTimeMillis() - t0) / 1000} s while video was playing")
    }

    /** Saves which channels were matched to which games, to show right away next time. */
    private suspend fun saveMatches() = withContext(Dispatchers.IO) { matchSaveLock.withLock { writeMatches() } }

    // Written as it goes, so the whole list is never also held as a JSON tree and one long string.
    // To a temporary file first: a save cut short leaves last time's file in place.
    private fun writeMatches() {
        val file = File(dir, "matches.json")
        val part = File(dir, "matches.json.part")
        android.util.JsonWriter(part.bufferedWriter()).use { out ->
            out.beginArray()
            for ((id, list) in _matches.value) {
                out.beginObject().name("id").value(id).name("m").beginArray()
                for (m in list) {
                    out.beginObject()
                        .name("k").value(m.channel.key)
                        .name("s").value(m.score.toLong())
                        .name("h").value(m.how)
                        .name("q").value(m.quality)
                        .name("c").value(m.catchup)
                    val title = m.program?.title ?: m.cachedGuideTitle
                    if (title != null) out.name("gt").value(title)
                    out.endObject()
                }
                out.endArray().endObject()
            }
            out.endArray()
        }
        if (!part.renameTo(file)) throw java.io.IOException("Could not replace ${file.name}")
    }

    private fun restoreMatches(text: String, all: List<LiveChannel>) {
        val arr = org.json.JSONArray(text)
        // Only the channels last time's games used, not a lookup of every channel.
        val wanted = HashSet<String>()
        for (i in 0 until arr.length()) {
            val items = arr.getJSONObject(i).getJSONArray("m")
            for (j in 0 until items.length()) wanted += items.getJSONObject(j).getString("k")
        }
        val chans = HashMap<String, LiveChannel>(wanted.size * 2)
        if (wanted.isNotEmpty()) all.forEach { if (it.key in wanted) chans[it.key] = it }
        val out = HashMap<String, List<ChannelMatch>>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val items = o.getJSONArray("m")
            val list = ArrayList<ChannelMatch>()
            for (j in 0 until items.length()) {
                val it = items.getJSONObject(j)
                val ch = chans[it.getString("k")] ?: continue
                list += ChannelMatch(ch, it.getInt("s"), it.getString("h"), null, if (it.isNull("q")) null else it.getString("q"),
                    it.optBoolean("c"), it.optString("gt").takeIf(String::isNotEmpty))
            }
            if (list.isNotEmpty()) out[o.getString("id")] = list
        }
        if (out.isNotEmpty()) synchronized(gameSearches) {
            // A manual lookup can finish during startup, including a valid empty result.
            // Restore the other games without replacing what was just searched.
            _matches.update { current ->
                if (current.keys.any { it !in gameSearches }) current else (out - gameSearches.keys) + current
            }
            LiveTvLoadReport.add("Sports: read last time's channels for ${out.size} games while matching again")
        }
    }
    @Volatile private var pickPending = false
    /** The pending search is for a playlist turned off, not a channel pick (only the report's wording differs). */
    @Volatile private var playlistOffPending = false

    /** Takes the channels of these playlists off every game; true when any game lost one. */
    private fun dropMatchesOf(sourceIds: Set<String>): Boolean {
        var changed = false
        _matches.update { prev ->
            val next = HashMap<String, List<ChannelMatch>>(prev.size)
            for ((id, list) in prev) {
                val kept = list.filter { it.channel.sourceId !in sourceIds }
                if (kept.size != list.size) changed = true
                if (kept.isNotEmpty()) next[id] = kept
            }
            if (changed) next else prev
        }
        return changed
    }
    private var lastSummary: String? = null

    // Nobody on the Sports page: low priority, out of the way of the guide and the video.
    /** The channels Sports may show: not hidden or locked (channels you picked yourself always count). */
    private fun matchChannels(live: com.nuvio.tv.livetv.model.LiveTvSettings, user: com.nuvio.tv.livetv.model.LiveUserState,
                              sp: SportsSettings = settings.value): List<LiveChannel> {
        // Channels you picked yourself (Fix Channel) count even in a hidden group (also
        // after the provider renamed them).
        val all = channelStore.displayChannels.value
        val picked = SportsPickedChannels.keys(SportsPickedChannels.resolve(sp, all))
        // Nothing hidden or locked: the channel list itself, not another copy of it.
        return all.filterOrSame { ch ->
            !user.hidesPlaylistOf(ch) &&
            (ch.key in picked || (ch.key !in user.hiddenChannels && ch.groupId !in user.hiddenGroups)) &&
                !ParentalControls.isLocked(ch.groupId, ch.group, live, user.lockedGroups) &&
                !(ParentalControls.enabled(live) && live.lockAdultContent && ParentalControls.isAdult(ch.name))
        }
    }

    /**
     * At start: the sports found only in the guide last time (saved for this same guide) show
     * straight away with their channels, instead of after the first search round. Never reads
     * the guide; the next round replaces them.
     */
    private suspend fun restoreSavedGuideEvents() = withContext(Dispatchers.Default) {
        channelStore.displayChannels.first { it.isNotEmpty() }
        if (guideListings.value != null) return@withContext
        val live = prefs.settings.first()
        val user = prefs.userState.first()
        val channels = matchChannels(live, user, SportsSettings.fromJson(prefs.sportsSettingsJson.first())
            .copy(showInSidebar = prefs.sportsShowInSidebarNow()))
        if (channels.isEmpty()) return@withContext
        val f = SportsFollows.fromJson(prefs.sportsMineJson.first())
        val now = System.currentTimeMillis()
        val listings = matcher.guideListingsDays((-1..1).map { dayStart(it) to dayStart(it + 1) },
            SportsCatalog.all.filter { it.guideOnly }, f.words, channels.associateBy { it.key },
            live.epgOffsetMinutes * MINUTE, now, savedOnly = true)
        if (listings != null && guideListings.compareAndSet(null, listings)) {
            val days = guideEvents(listings, SportsGuideTitleExclusions(f.excludedGuideTitles))
            // A search round that finished meanwhile has newer hits: keep those.
            if (guideListings.value === listings) guideData.value = days
            LiveTvLoadReport.add("Sports: restored guide listings from the last search")
        }
    }

    /** The Sports page is open and nothing is playing: searches may use the full processor. */
    private fun pageOnly(): Boolean = viewers.value > 0 && !watching()

    /** Read the loaded guide for one event and immediately publish its playlist channels. */
    suspend fun findChannelsForGame(event: SportsEvent): Int = withContext(Dispatchers.IO) {
        gameSearchLock.withLock {
            val job = coroutineContext
            val profile = prefs.currentProfile
            val edits = synchronized(gameSearches) { channelEdits }
            val live = prefs.settings.first()
            val user = prefs.userState.first()
            val saved = settings.value
            val all = channelStore.displayChannels.value
            val channels = matchChannels(live, user, saved)
            val rules = SportsPickedChannels.resolve(saved, all)
            val now = System.currentTimeMillis()
            val selected = events.value.firstOrNull { it.id == event.id } ?: event
            val context = SportsMatchingEvents.select(events.value, known.value, rules, now)
            val guideVersion = guideDb.changes
            // A dedicated reader has no slot cache or optional index to reuse or evict.
            val fresh = SportsMatcher(guideDb, checkpoint = { job.ensureActive() }).match(SportsMatcher.Input(
                events = listOf(selected) + context.filterNot { it.id == selected.id }, channels = channels,
                quality = user.channelQuality, shiftMs = live.epgOffsetMinutes * MINUTE,
                settings = rules, now = now, requestedGames = setOf(event.id), onlyGame = event.id,
                exclusions = SportsGuideTitleExclusions(follows.value.excludedGuideTitles),
                channelSort = SportsChannelSort.from(live)
            )).matches[event.id].orEmpty()
            // A profile or playlist switch must never publish channels from the old search.
            val latestLive = prefs.settings.first()
            check(live.epgOffsetMinutes == latestLive.epgOffsetMinutes &&
                channels == matchChannels(latestLive, prefs.userState.first())) {
                "The guide or channel settings changed during the search"
            }
            job.ensureActive()
            synchronized(gameSearches) {
                check(all === channelStore.displayChannels.value && guideVersion == guideDb.changes &&
                    saved == settings.value && edits == channelEdits && profile == prefs.currentProfile) {
                    "The guide or channel settings changed during the search"
                }
                gameSearches[event.id] = GameSearch(maxOf(now, selected.endMs ?: selected.startMs) + 8 * HOUR)
                _matches.update { if (fresh.isEmpty()) it - event.id else it + (event.id to fresh) }
            }
            rebuildLiveScores()
            if (initialMatchesRead) sportsCatching { saveMatches() }.onFailure { Log.w(TAG, "Could not save game channel matches", it) }
            fresh.size
        }
    }

    private suspend fun runMatch(quickOnly: Boolean = false) = withContext(if (pageOnly()) Dispatchers.Default else com.nuvio.tv.livetv.data.BackgroundWork.quiet) {
        matchingCheckpoint()
        val live = prefs.settings.first()
        val user = prefs.userState.first()
        val channels: List<LiveChannel> = matchChannels(live, user)
        if (channels.isEmpty()) return@withContext
        _matching.value = true
        try {
            val now = System.currentTimeMillis()
            val shift = live.epgOffsetMinutes * MINUTE
            val saved = settings.value
            // Your picks on channels the provider has since renamed: on the renamed channel.
            val s = SportsPickedChannels.resolve(saved, channelStore.displayChannels.value)
            // My Sports also shows saved cards that plainEvents replaced with a guide card.
            // They need the same channel search and saved choices, within the existing horizon.
            val requested = synchronized(gameSearches) {
                gameSearches.entries.removeAll { it.value.expiresAt < now }
                gameSearches.toMap()
            }
            val matchingEvents = matchingInputEvents(now, s, requested.keys)
            val f = follows.value
            val exclusions = SportsGuideTitleExclusions(f.excludedGuideTitles)
            // Sports ESPN doesn't cover, from the guide: yesterday to tomorrow, every one of
            // them, not just your region's (this is a local guide search, not an API call, so
            // there's no traffic reason to leave any of them out) — plus names you follow.
            val guideLeagues = SportsCatalog.all.filter { it.guideOnly }
            val keys = channels.associateBy { it.key }
            // Put channels found from names, listed networks and the user's picks on game cards
            // before the much larger guide scan, which can take minutes on a busy day. Channel
            // names (event channels like "SMU @ Notre Dame") are looked for in every game, since
            // that's quick and such channels rarely have guide listings; networks only for games
            // on now or starting within 3 hours (that step reads the guide a little). Added to
            // what's already shown; the full round's results replace them when it finishes.
            if (matchingEvents.isNotEmpty()) {
                val quickAt = System.currentTimeMillis()
                sportsCatching {
                    matcher.match(SportsMatcher.Input(
                        events = matchingEvents, channels = channels, quality = user.channelQuality,
                        shiftMs = shift, settings = s, now = now, readGuide = false,
                        networksUntil = now + 3 * HOUR, exclusions = exclusions,
                        channelSort = SportsChannelSort.from(live), byKey = keys
                    ))
                }.onSuccess { quick ->
                    if (quick.matches.isNotEmpty()) {
                        addMatches(quick.matches, s)
                        rebuildLiveScores()
                    }
                    LiveTvLoadReport.add("Sports quick channels: ${quick.matches.size} games in ${System.currentTimeMillis() - quickAt} ms")
                }.onFailure { Log.w(TAG, "Sports quick matching failed", it) }
            }
            if (quickOnly) return@withContext
            // Let a live score round already in progress finish before spending minutes
            // searching the guide. This avoids immediately repeating the guide scan for
            // the newly arrived games while the quick results remain visible.
            if (_loading.value) {
                withTimeoutOrNull(10_000) { _loading.first { !it } }
                delay(500)
            }
            matcher.configureTable(matchingEvents, guideLeagues, f.words, now, gentle = !pageOnly())
            // All three days from one read of the guide (none at all when it hasn't changed).
            val listings = sportsCatching {
                matcher.guideListingsDays((-1..1).map { dayStart(it) to dayStart(it + 1) }, guideLeagues, f.words, keys, shift, now)
            }.getOrNull()
            matchingCheckpoint()
            publishGuide(listings)
            val result = matcher.match(
                SportsMatcher.Input(
                    events = matchingInputEvents(now, s, requested.keys),
                    channels = channels,
                    quality = user.channelQuality,
                    shiftMs = shift,
                    settings = s,
                    now = now,
                    gentle = !pageOnly(), requestedGames = requested.keys,
                    exclusions = exclusions,
                    channelSort = SportsChannelSort.from(live), byKey = keys
                ),
                onUrgent = { early ->
                    matchingCheckpoint()
                    // Games on now: the guide's channels as soon as their half-hours are read,
                    // added to what's already shown (the quick matches), before the rest of the day.
                    addMatches(early, s)
                    rebuildLiveScores()
                }
            )
            matchingCheckpoint()
            synchronized(gameSearches) {
                val updatedDuringRound = gameSearches.filter { (id, version) -> requested[id] != version }.keys
                val found = keepPicksMadeMeanwhile(result.matches, saved)
                _matches.update { previous ->
                    if (updatedDuringRound.isEmpty()) found
                    else (found - updatedDuringRound) + previous.filterKeys { it in updatedDuringRound }
                }
                // Once the schedule drops a game, normal rounds can forget its manual request.
                if (requested.isNotEmpty()) {
                    val scheduled = (events.value.asSequence() + known.value.asSequence()).map { it.id }.toHashSet()
                    gameSearches.keys.removeAll { it !in scheduled && it !in updatedDuringRound }
                }
            }
            if (result.summary != lastSummary) {
                lastSummary = result.summary
                LiveTvLoadReport.add(result.summary)
            }
            rebuildLiveScores()
        } finally {
            _matching.value = false
        }
    }

    /** [found] added to the channels already shown for each game (a channel already there keeps the higher score). */
    private fun addMatches(found: Map<String, List<ChannelMatch>>, s: SportsSettings) = synchronized(gameSearches) {
        val rank = SportsMatcher.preferenceRank(s)
        _matches.update { prev ->
            val next = prev.toMutableMap()
            for ((id, list) in found) {
                // A complete on-demand result is already visible until the full round publishes.
                if (id in gameSearches) continue
                val byChannel = prev[id].orEmpty().associateByTo(LinkedHashMap()) { it.channel.key }
                for (m in list) {
                    val old = byChannel[m.channel.key]
                    if (old == null || m.score > old.score) byChannel[m.channel.key] = m
                }
                val ranked = SportsMatcher.sortMatches(byChannel.values.toList(), s.bestChannelFirst, rank)
                next[id] = SportsMatcher.capMatches(ranked, channelOrder.value)
            }
            next
        }
    }

    /**
     * A channel you fixed (or said isn't showing a game) while a search was already running:
     * that search started before your fix, so its results put the old channels back and your
     * fix looked wiped until the next search, which waits while video plays full screen.
     * Your fixes made since [before] go back on top of the results straight away.
     */
    private fun keepPicksMadeMeanwhile(found: Map<String, List<ChannelMatch>>, before: SportsSettings): Map<String, List<ChannelMatch>> {
        val latest = settings.value
        if (latest.eventChannels == before.eventChannels && latest.blocked == before.blocked) return found
        val channels = channelStore.displayChannels.value
        val now = SportsPickedChannels.resolve(latest, channels)
        // Only the picks that changed, not a lookup of every channel.
        val wanted = now.eventChannels.filter { (id, _) -> before.eventChannels[id] != latest.eventChannels[id] }
            .values.mapTo(HashSet()) { it.substringBeforeLast('|') }
        val byKey = HashMap<String, LiveChannel>()
        if (wanted.isNotEmpty()) channels.forEach { if (it.key in wanted) byKey[it.key] = it }
        val out = HashMap(found)
        for ((id, v) in now.eventChannels) {
            if (before.eventChannels[id] == latest.eventChannels[id]) continue
            val ch = byKey[v.substringBeforeLast('|')] ?: continue
            val mine = ChannelMatch(ch, 200, context.getString(R.string.sports_repo_your_pick), null, SportsMatcher.nameQuality(ch.name), false)
            out[id] = listOf(mine) + out[id].orEmpty().filter { it.channel.key != ch.key }
        }
        val newlyBlocked = latest.blocked - before.blocked
        for (b in newlyBlocked) {
            val id = out.keys.firstOrNull { b.startsWith("$it|") } ?: continue
            val key = b.removePrefix("$id|")
            out[id] = out[id].orEmpty().filter { it.channel.key != key }
        }
        return out
    }

    // ------------------------------------------------------------------ scores elsewhere in the app

    /**
     * Channel key -> the live game it's showing, for the Live TV info bar, the guide, the corner
     * card and the game panel:
     *  - the game you picked to watch on that channel (from a game's page, the Games list…),
     *    with or without a guide;
     *  - else a sure match;
     *  - else a likely one when it's the only live game that channel could be showing (a network
     *    channel like ESPN with a game on);
     *  - else any match the Sports page shows when it's the only live game on that channel (a
     *    channel with no guide, matched only by its network's name), so a channel listed under
     *    a game shows that game wherever it's opened from. Two live games on one channel and
     *    nothing we're sure of: no game, rather than the wrong score.
     * Streams from your sports add-ons belong to their game, so they count as that game too.
     */
    private fun rebuildLiveScores() {
        val evs = events.value.associateBy { it.id }
        val perChannel = HashMap<String, MutableList<Pair<SportsEvent, ChannelMatch>>>()
        fun collect(all: Map<String, List<ChannelMatch>>) {
            for ((id, list) in all) {
                val ev = evs[id] ?: continue
                if (ev.state != GameState.LIVE) continue
                list.forEach { m -> if (m.score > 0) perChannel.getOrPut(m.channel.key) { ArrayList() } += ev to m }
            }
        }
        collect(_matches.value)
        collect(_addonLive.value)
        val out = HashMap<String, SportsEvent>()
        val cards = HashMap<String, SportsEvent>()
        for ((key, found) in perChannel) {
            val sure = found.filter { it.second.sure }
            val likely = found.filter { it.second.score >= LIKELY_SCORE }
            val ev = when {
                sure.isNotEmpty() -> sure.maxByOrNull { it.second.score }?.first
                likely.isNotEmpty() -> likely.takeIf { l -> l.map { it.first.id }.distinct().size == 1 }?.first()?.first
                found.map { it.first.id }.distinct().size == 1 -> found.first().first
                else -> null
            } ?: continue
            cards[key] = ev
            if (ev.hasScore) out[key] = ev
        }
        // The game you picked on this channel wins: you told us what it's showing.
        SportsLive.picked.value?.let { (key, id) ->
            val ev = evs[id]?.takeIf { it.state == GameState.LIVE } ?: return@let
            cards[key] = ev
            if (ev.hasScore) out[key] = ev else out.remove(key)
        }
        SportsLive.byChannel.value = out
        SportsLive.cardByChannel.value = cards
    }

    /**
     * Score Delay: held-back changes show when they're due, scores elsewhere in the app follow
     * what the Sports page shows, and Scoring Alerts go off when the delayed score moves.
     */
    private fun watchDelayedScores() {
        scope.launch {
            scoreDelay.nextChangeAt.collectLatest { at ->
                if (at == null) return@collectLatest
                delay((at - System.currentTimeMillis()).coerceAtLeast(0L) + 50L)
                delayTick.value++
            }
        }
        scope.launch {
            var before: Map<String, SportsEvent> = emptyMap()
            events.collect { list ->
                val now = list.associateBy { it.id }
                if (scoreDelayMs.value > 0 && before.isNotEmpty()) {
                    runCatching { rebuildLiveScores() }
                    list.filter { ev -> before[ev.id].let { it != null && it !== ev && (it.sides != ev.sides || it.state != ev.state) } }
                        .groupBy { it.leagueId }
                        .forEach { (leagueId, changed) ->
                            val league = SportsCatalog.league(leagueId) ?: return@forEach
                            noticeScoring(league, changed.mapNotNull { before[it.id] }, changed)
                        }
                }
                before = now
            }
        }
    }

    /**
     * A team you follow (or a game you asked alerts for) scored, or its game just finished:
     * tell the app (Scoring Alerts; full time comes with the final score).
     */
    private fun noticeScoring(league: League, before: List<SportsEvent>, after: List<SportsEvent>) {
        val f = follows.value
        val alerts = settings.value.scoringAlerts
        val picked = f.alertGames.mapTo(HashSet()) { it.eventId }
        if (!alerts && picked.isEmpty()) return
        val old = before.associateBy { it.id }
        for (ev in after) {
            val prev = old[ev.id] ?: continue
            val chosen = ev.id in picked
            fun mine(teamId: String) = alerts && (f.followsTeam(league.id, teamId) || league.id in f.leagues)
            // Full time: once, as the game goes from live to finished.
            if (ev.state == GameState.POST && prev.state == GameState.LIVE) {
                if (ev.hasScore && (chosen || ev.sides.any { mine(it.team.id) })) {
                    val side = ev.sides.firstOrNull { mine(it.team.id) } ?: ev.sides.firstOrNull() ?: continue
                    SportsLive.alert(SportsAlert(ev, side.team, league, final = true))
                }
                continue
            }
            if (ev.state != GameState.LIVE || !ev.hasScore) continue
            if (!prev.hasScore) continue
            for (side in ev.sides) {
                if (!chosen && !mine(side.team.id)) continue
                val was = prev.sides.firstOrNull { it.team.id == side.team.id }?.score?.toDoubleOrNull() ?: continue
                val nowScore = side.score?.toDoubleOrNull() ?: continue
                if (nowScore > was) SportsLive.alert(SportsAlert(RugbyLive.fix(ev, rugbyLive.value, System.currentTimeMillis()), side.team, league))
            }
        }
    }

    // ------------------------------------------------------------------ teams, details

    private val teamCache = HashMap<String, List<TeamInfo>>()

    /** A league's teams (for Pick Your Teams): saved for a week, then fetched again. */
    // ------------------------------------------------------------------ tables

    private val _standings = MutableStateFlow<Map<String, Standings>>(emptyMap())
    /** League tables looked at (or needed for My Sports' row headers), by league id. */
    val standings: StateFlow<Map<String, Standings>> = _standings.asStateFlow()
    /** Leagues without a table (a cup, golf…): when we found out, so they aren't asked again for a while. */
    private val noTable = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val tableLocks = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()

    /** Whether [league] might have a table (it's asked once; one without is left out after that). */
    fun mayHaveTable(league: League): Boolean {
        if (noTable.containsKey(league.id) && System.currentTimeMillis() - (noTable[league.id] ?: 0L) < 12 * HOUR) return false
        if (league.guideOnly) return false
        if (league.id.startsWith("tsdb/")) return league.kind != LeagueKind.EVENT
        if (league.espnPath == null) return false
        // International cricket: tours, not a league with a table.
        if (league.espnPath == "cricket/panel") return false
        if (league.kind == LeagueKind.EVENT) return league.sport == Sport.RACING && league.id in RACING_TABLES
        return league.sport !in setOf(Sport.GOLF, Sport.TENNIS, Sport.FIGHTING, Sport.WRESTLING, Sport.DARTS, Sport.SNOOKER)
    }

    /**
     * Leagues for the Tables page, in My Sports' order: your teams' leagues (and the European
     * club competitions they play in), the leagues you follow and the ones on your top bar.
     */
// ------------------------------------------------------------------ CAF fixture dates via TheSportsDB

    private data class CafTsdbFixture(
        val homeNorm: String,
        val awayNorm: String,
        val startMs: Long,
        val hasTime: Boolean,
    )

    private val cafTsdbLock = Any()
    private val cafTsdbSeasonCache = HashMap<String, Pair<Long, List<CafTsdbFixture>>>()
    private val cafTsdbTeamNextCache = HashMap<String, Pair<Long, List<CafTsdbFixture>>>()
    private val cafTsdbTeamIdCache = HashMap<String, String>()

    private fun cafTsdbGet(pathAndQuery: String, apiKey: String): String? =
        SportsTsdbRuntime.client.getPathBlocking(pathAndQuery, apiKey).bodyOrNull()

    /**
     * ESPN's CAF Champions League (`soccer/caf.champions`) and CAF Confederation Cup (`soccer/caf.confed`)
     * often carry placeholder fixture dates. Cross-checks unplayed fixtures against TheSportsDB
     * (`eventsseason.php` / `eventsnext.php`) and prefers TheSportsDB's date when the same pairing exists.
     * Zero-cost no-op for all other leagues.
     */
    private fun fixCafFixtureDates(leagueId: String, events: List<SportsEvent>): List<SportsEvent> {
        val tsdbLeagueId = when (leagueId) {
            "soccer/caf.champions" -> "4720"
            "soccer/caf.confed" -> "5057"
            else -> return events
        }
        if (events.none { it.state == GameState.PRE && it.home != null && it.away != null }) return events
        val apiKey = SportsPosters.apiKeyForLogos()
        val fixtures = ArrayList<CafTsdbFixture>()
        fixtures.addAll(loadCafSeasonFixtures(leagueId, tsdbLeagueId, apiKey))

        var changed = false
        val updated = events.map { ev ->
            if (ev.state != GameState.PRE) return@map ev
            val home = ev.home?.team ?: return@map ev
            val away = ev.away?.team ?: return@map ev
            var match = findCafPairing(fixtures, home, away, ev.startMs)
            if (match == null) {
                val teamFixtures = loadCafTeamNextFixtures(home, tsdbLeagueId, apiKey)
                    .ifEmpty { loadCafTeamNextFixtures(away, tsdbLeagueId, apiKey) }
                if (teamFixtures.isNotEmpty()) {
                    fixtures.addAll(teamFixtures)
                    match = findCafPairing(teamFixtures, home, away, ev.startMs)
                }
            }
            // Never clobber a real ESPN kickoff time with a date-only TSDB entry on the same day.
            val sameDay = kotlin.math.abs(match?.startMs?.minus(ev.startMs) ?: Long.MAX_VALUE) < 24 * HOUR
            if (match != null && kotlin.math.abs(match.startMs - ev.startMs) > 60_000L && !(ev.hasTime && !match.hasTime && sameDay)) {
                changed = true
                ev.copy(startMs = match.startMs, hasTime = match.hasTime || ev.hasTime)
            } else ev
        }
        return if (changed) updated else events
    }

    private fun loadCafThreeSixFiveFixtures(leagueId: String): List<CafTsdbFixture> {
        val now = System.currentTimeMillis()
        synchronized(cafTsdbLock) {
            cafTsdbSeasonCache[leagueId]?.let { (at, list) -> if (now - at < 30 * MINUTE && list.isNotEmpty()) return list }
        }
        val list = runCatching {
            kotlinx.coroutines.runBlocking { SportsTsdbRuntime.fetchCafFixtures(dir, leagueId) }
        }.getOrDefault(emptyList())
        if (list.isEmpty()) return emptyList()
        val mapped = list.map { CafTsdbFixture(it.homeName, it.awayName, it.startMs, it.hasTime) }
        synchronized(cafTsdbLock) { cafTsdbSeasonCache[leagueId] = now to mapped }
        return mapped
    }

    private fun loadCafSeasonFixtures(leagueId: String, tsdbLeagueId: String, apiKey: String): List<CafTsdbFixture> {
        loadCafThreeSixFiveFixtures(leagueId).takeIf { it.isNotEmpty() }?.let { return it }
        val now = System.currentTimeMillis()
        synchronized(cafTsdbLock) {
            cafTsdbSeasonCache[leagueId]?.let { (at, list) -> if (now - at < 6 * HOUR) return list }
        }
        val diskFile = File(sportsDir, "caf_tsdb_${safe(leagueId)}.json")
        if (diskFile.exists() && now - diskFile.lastModified() < 6 * HOUR) {
            val cached = parseTsdbEventsJson(runCatching { diskFile.readText() }.getOrNull(), tsdbLeagueId)
            if (cached.isNotEmpty()) {
                synchronized(cafTsdbLock) { cafTsdbSeasonCache[leagueId] = diskFile.lastModified() to cached }
                return cached
            }
        }
        val cal = Calendar.getInstance()
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH)
        val season = if (month >= Calendar.JULY) "$year-${year + 1}" else "${year - 1}-$year"
        var raw = cafTsdbGet("eventsseason.php?id=$tsdbLeagueId&s=$season", apiKey)
        var parsed = parseTsdbEventsJson(raw, tsdbLeagueId)
        if (parsed.isEmpty()) {
            raw = cafTsdbGet("eventsseason.php?id=$tsdbLeagueId", apiKey)
            parsed = parseTsdbEventsJson(raw, tsdbLeagueId)
        }
        // The demo key caps eventsseason at the earliest rounds; the next-fixtures feed carries what is coming.
        val nextRaw = cafTsdbGet("eventsnextleague.php?id=$tsdbLeagueId", apiKey)
        val nextParsed = parseTsdbEventsJson(nextRaw, tsdbLeagueId)
        if (nextParsed.isNotEmpty()) {
            val seenKeys = parsed.map { it.homeNorm + "|" + it.awayNorm + "|" + it.startMs }.toHashSet()
            parsed = parsed + nextParsed.filter { (it.homeNorm + "|" + it.awayNorm + "|" + it.startMs) !in seenKeys }
        }
        if (!raw.isNullOrBlank() && parsed.isNotEmpty()) {
            runCatching { diskFile.writeText(raw) }
        }
        synchronized(cafTsdbLock) { cafTsdbSeasonCache[leagueId] = now to parsed }
        return parsed
    }

    private fun loadCafTeamNextFixtures(team: TeamInfo, tsdbLeagueId: String, apiKey: String): List<CafTsdbFixture> {
        val now = System.currentTimeMillis()
        synchronized(cafTsdbLock) {
            cafTsdbTeamNextCache[team.key]?.let { (at, list) -> if (now - at < 6 * HOUR) return list }
        }
        val tsdbTeamId = synchronized(cafTsdbLock) { cafTsdbTeamIdCache[team.key] } ?: run {
            val resolved = SportsTsdbRuntime.resolveCafTeamTsdbId(
                context = context,
                team = team,
                cachedTsdbTeams = tsdbTeams.values.flatten(),
                knownEvents = known.value,
            )
            if (resolved.isNullOrBlank()) {
                synchronized(cafTsdbLock) { cafTsdbTeamIdCache[team.key] = "" }
                return emptyList()
            }
            synchronized(cafTsdbLock) { cafTsdbTeamIdCache[team.key] = resolved }
            resolved
        }
        if (tsdbTeamId.isBlank()) return emptyList()
        val body = cafTsdbGet("eventsnext.php?id=$tsdbTeamId", apiKey)
        val parsed = parseTsdbEventsJson(body, tsdbLeagueId)
        synchronized(cafTsdbLock) { cafTsdbTeamNextCache[team.key] = now to parsed }
        return parsed
    }

    private fun parseTsdbEventsJson(raw: String?, expectedTsdbLeagueId: String): List<CafTsdbFixture> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = runCatching {
            val root = JSONObject(raw)
            root.optJSONArray("events") ?: root.optJSONArray("results")
        }.getOrNull() ?: return emptyList()
        val out = ArrayList<CafTsdbFixture>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val lid = o.optString("idLeague")
            if (lid.isNotBlank() && lid != expectedTsdbLeagueId) continue
            val home = o.optString("strHomeTeam").trim()
            val away = o.optString("strAwayTeam").trim()
            if (home.isEmpty() || away.isEmpty()) continue
            val (ms, hasTime) = parseTsdbEventTime(
                dateEvent = o.optString("dateEvent"),
                strTime = o.optString("strTime"),
                strTimestamp = o.optString("strTimestamp"),
            ) ?: continue
            out.add(CafTsdbFixture(home, away, ms, hasTime))
        }
        return out
    }

    private fun parseTsdbEventTime(dateEvent: String, strTime: String, strTimestamp: String): Pair<Long, Boolean>? {
        val utc = TimeZone.getTimeZone("UTC")
        if (strTimestamp.isNotBlank() && strTimestamp != "null") {
            val clean = strTimestamp.trim().removeSuffix("Z").substringBefore('+')
            for (pat in listOf("yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm")) {
                val ms = runCatching {
                    SimpleDateFormat(pat, Locale.US).apply { timeZone = utc }.parse(clean)?.time
                }.getOrNull()
                if (ms != null) {
                    val hasTime = !clean.endsWith("00:00:00") && !clean.endsWith("00:00")
                    return ms to hasTime
                }
            }
        }
        val d = dateEvent.trim().takeIf { it.length >= 10 && it != "null" } ?: return null
        val t = strTime.trim().takeIf { it.isNotBlank() && it != "null" && it != "00:00:00" }
        return if (t != null) {
            val hms = if (t.length == 5) "$t:00" else t.take(8)
            val ms = runCatching {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = utc }.parse("$d $hms")?.time
            }.getOrNull() ?: return null
            ms to true
        } else {
            val ms = runCatching {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = utc }.parse("$d 12:00:00")?.time
            }.getOrNull() ?: return null
            ms to false
        }
    }

    private fun findCafPairing(
        fixtures: List<CafTsdbFixture>,
        espnHome: TeamInfo,
        espnAway: TeamInfo,
        espnStartMs: Long,
    ): CafTsdbFixture? {
        val windowMs = 200L * 24 * HOUR
        var best: CafTsdbFixture? = null
        var bestScore = 0.0
        val homeKind = SportsIdentityRuntime.resolveTeam(context, espnHome).kind
        val awayKind = SportsIdentityRuntime.resolveTeam(context, espnAway).kind
        for (f in fixtures) {
            if (kotlin.math.abs(f.startMs - espnStartMs) > windowMs) continue
            val hh = SportsLogoResolver.scoreClubMatch(espnHome, f.homeNorm, candidateSport = "Soccer", resolvedKind = homeKind)
            val aa = SportsLogoResolver.scoreClubMatch(espnAway, f.awayNorm, candidateSport = "Soccer", resolvedKind = awayKind)
            if (hh >= 0.78 && aa >= 0.78) {
                val combined = (hh + aa) / 2.0
                if (combined > bestScore) {
                    bestScore = combined
                    best = f
                }
            }
        }
        if (best != null) return best
        // Neutral-venue single fixtures can list the sides swapped: accept a swapped pair near the date.
        for (f in fixtures) {
            if (kotlin.math.abs(f.startMs - espnStartMs) > 14L * 24 * HOUR) continue
            val ha = SportsLogoResolver.scoreClubMatch(espnHome, f.awayNorm, candidateSport = "Soccer", resolvedKind = homeKind)
            val ah = SportsLogoResolver.scoreClubMatch(espnAway, f.homeNorm, candidateSport = "Soccer", resolvedKind = awayKind)
            if (ha >= 0.78 && ah >= 0.78) {
                val combined = (ha + ah) / 2.0
                if (combined > bestScore) { bestScore = combined; best = f }
            }
        }
        return best
    }
    fun tableLeagues(f: SportsFollows = follows.value): List<League> {
        val ids = LinkedHashSet<String>()
        for (key in SportsRows.rowKeys(f, smartPinIds(f))) {
            when {
                key.startsWith("t:") -> f.teams.firstOrNull { "t:${it.key}" == key }?.let { t ->
                    // Hidden leagues keep no table, even through a followed team.
                    if (t.leagueId !in f.unpinned) ids += t.leagueId
                    SportsCatalog.relatedLeagues(t.leagueId).filter { it in EUROPEAN_TABLES && it !in f.unpinned }.forEach { ids += it }
                }
                key.startsWith("l:") -> ids += key.removePrefix("l:")
            }
        }
        return ids.mapNotNull { SportsCatalog.league(it) }.filter { mayHaveTable(it) }
    }

    /**
     * [leagueId]'s table: from memory when it's under an hour old ([force]: fetched again),
     * otherwise from ESPN or the nuvio-data file, with recent form and places moved since the
     * last round. Null when the league has no table (or it can't be had right now).
     */
    private suspend fun tsdbTable(league: League, now: Long): Standings? = runCatching {
        val raw = SportsTsdbRuntime.fetchStandingsJson(dir, league, follows.value.teams) ?: return@runCatching null
        if (SportsTsdbTable.isIncompleteJson(raw)) return@runCatching null
        Standings.parseTsdb(league, raw, now)
    }.getOrNull()

    private fun isCompleteTable(league: League, s: Standings): Boolean =
        s.groups.any { it.rows.isNotEmpty() } &&
            !(league.id == "soccer/alg.1" && s.groups.sumOf { it.rows.size } < 16)

    private fun readCachedTable(league: League, file: File): Standings? = runCatching {
        val old = file.takeIf { it.exists() }?.readText()
        val at = old?.substringBefore('\n')?.toLongOrNull()
        if (old != null && at != null) {
            val rawDisk = old.substringAfter('\n')
            val tsdbStyle = league.tsdbId != null || SportsTsdbRuntime.threeSixFive.supports(league)
            if (tsdbStyle && SportsTsdbTable.isIncompleteJson(rawDisk)) {
                runCatching { file.delete() }
                null
            } else if (tsdbStyle) {
                Standings.parseTsdb(league, rawDisk, at)
            } else {
                parseTable(league, rawDisk, at)
            }
        } else null
    }.getOrNull()?.takeIf { s -> isCompleteTable(league, s) }

    private fun writeFileAtomic(target: File, content: String) {
        runCatching {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.${Thread.currentThread().id}.${System.nanoTime()}.tmp")
            try {
                tmp.writeText(content)
                try {
                    java.nio.file.Files.move(
                        tmp.toPath(),
                        target.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    )
                } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                    java.nio.file.Files.move(
                        tmp.toPath(),
                        target.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    )
                }
            } catch (e: Throwable) {
                runCatching { tmp.delete() }
                throw e
            }
        }
    }

    private fun validFormLen(form: String?): Int =
        if (form.isNullOrBlank()) 0 else form.count { it == 'W' || it == 'D' || it == 'L' || it == 'w' || it == 'd' || it == 'l' }

    private suspend fun finishTsdbTable(league: League, st: Standings, savedMoves: String?, memFile: File): Standings {
        val enriched = if (st.groups.any { g -> g.rows.any { validFormLen(it.form) < 5 } }) {
            val recent = known.value.filter { it.leagueId == league.id }
            if (recent.isNotEmpty()) {
                val cleared = st.copy(groups = st.groups.map { g -> g.copy(rows = g.rows.map { r -> r.copy(form = null) }) })
                val computed = Standings.withForm(cleared, Standings.formFrom(recent, league.id))
                st.copy(groups = st.groups.mapIndexed { gi, g ->
                    val altById = computed.groups.getOrNull(gi)?.rows?.associateBy { it.id }
                    g.copy(rows = g.rows.map { r ->
                        val alt = altById?.get(r.id)?.form
                        if (validFormLen(alt) > validFormLen(r.form)) r.copy(form = alt) else r
                    })
                })
            } else st
        } else st
        val listed = if (SportsTsdbRuntime.tableMode == TsdbRoundStoreMode.ACTIVE ||
            SportsTsdbRuntime.threeSixFive.supports(league)
        ) {
            emptyMap()
        } else {
            runCatching { SportsTsdbTable.teams(league) }.getOrDefault(emptyList()).associateBy { it.id }
        }
        val currentSeasonMemberIds = enriched.groups.flatMap { g -> g.rows.map { it.id } }.toSet()
        val rosterEntries = if (listed.isNotEmpty()) {
            listed.values.map { t ->
                val id = SportsIdentityRuntime.resolveTeam(context, t)
                RosterTeamBadge(
                    tsdbId = t.id,
                    name = t.fullName.ifBlank { t.name },
                    country = t.location,
                    badgeUrl = t.logo,
                    kind = id.kind
                )
            }
        } else {
            enriched.groups.flatMap { g ->
                g.rows.map { r ->
                    val team = TeamInfo(league.id, r.id, r.shortName, r.name, r.abbr, null, r.color, r.altColor, r.logo)
                    val id = SportsIdentityRuntime.resolveTeam(context, team)
                    RosterTeamBadge(
                        tsdbId = r.id,
                        name = r.name,
                        country = null,
                        badgeUrl = r.logo,
                        kind = id.kind
                    )
                }
            }
        }
        SportsIdentityRuntime.urlRegistry.putFromRoster(rosterEntries, currentSeasonMemberIds)
        val coloured = enriched.copy(groups = enriched.groups.map { g ->
            g.copy(rows = g.rows.map { r ->
                val t = listed[r.id]
                if (t == null) r else r.copy(color = t.color, altColor = t.altColor, logo = r.logo ?: t.logo)
            })
        })
        val (moved, save) = Standings.withChanges(coloured, savedMoves)
        writeFileAtomic(memFile, save)
        return moved
    }

    suspend fun standings(leagueId: String, force: Boolean = false): Standings? = withContext(Dispatchers.IO) {
        val league = SportsCatalog.league(leagueId) ?: return@withContext null
        val now = System.currentTimeMillis()
        if (!force) {
            _standings.value[leagueId]?.let { if (now - it.fetchedAt < HOUR) return@withContext it }
        }
        if (!mayHaveTable(league)) return@withContext null
        val file = File(dir, "table_${safe(leagueId)}.json")
        val memFile = File(dir, "table_moves_${safe(leagueId)}.json")
        val savedMoves = runCatching { memFile.takeIf { it.exists() }?.readText() }.getOrNull()
        // Stale-while-revalidate BEFORE acquiring tableLocks so an in-flight background
        // refresh/games crawl can never stall warm disk paint.
        if (!force) {
            val diskTable = readCachedTable(league, file)
            if (diskTable != null) {
                val (movedDisk, _) = Standings.withChanges(diskTable, savedMoves)
                _standings.update { it + (leagueId to movedDisk) }
                val maxDiskAge = if (SportsTsdbRuntime.threeSixFive.supports(league)) {
                    15 * MINUTE
                } else {
                    HOUR
                }
                val hasShortForm = diskTable.groups.any { g ->
                    g.rows.any { row ->
                        val playedCount = row.values["gamesPlayed"]?.toIntOrNull()
                            ?: ((row.values["wins"]?.toIntOrNull() ?: 0) + (row.values["ties"]?.toIntOrNull() ?: 0) + (row.values["losses"]?.toIntOrNull() ?: 0))
                        val expected = minOf(5, playedCount)
                        expected > 0 && validFormLen(row.form) < expected
                    }
                }
                if ((hasShortForm || now - diskTable.fetchedAt >= maxDiskAge) && standingsRefreshing.add(leagueId)) {
                    scope.launch {
                        try { standings(leagueId, force = true) }
                        finally { standingsRefreshing.remove(leagueId) }
                    }
                }
                return@withContext movedDisk
            }
            // Standings-first cold paint for 365Scores-backed leagues: paint immediately from
            // the single standings request (zero games pagination wait), then enrich in background.
            if (SportsTsdbRuntime.threeSixFive.supports(league)) {
                val rawFast = runCatching {
                    SportsTsdbRuntime.threeSixFive.fetchStandingsJsonFast(dir, league, follows.value.teams)
                }.getOrNull()
                val incompleteFast = rawFast != null && SportsTsdbTable.isIncompleteJson(rawFast)
                val parsedFast = if (rawFast != null && !incompleteFast) {
                    runCatching { Standings.parseTsdb(league, rawFast, now) }.getOrNull()
                        ?.takeIf { s -> isCompleteTable(league, s) }
                } else null
                if (parsedFast != null && rawFast != null) {
                    writeFileAtomic(file, "$now\n$rawFast")
                    val movedFast = finishTsdbTable(league, parsedFast, savedMoves, memFile)
                    _standings.update { it + (leagueId to movedFast) }
                    if (standingsRefreshing.add(leagueId)) {
                        scope.launch {
                            try { standings(leagueId, force = true) }
                            finally { standingsRefreshing.remove(leagueId) }
                        }
                    }
                    return@withContext movedFast
                }
            }
        }
        val lock = tableLocks.getOrPut(leagueId) { kotlinx.coroutines.sync.Mutex() }
        lock.lock()
        try {
            if (!force) {
                _standings.value[leagueId]?.let { if (now - it.fetchedAt < HOUR) return@withContext it }
            }
            if (league.tsdbId != null || SportsTsdbRuntime.threeSixFive.supports(league)) {
                // 365Scores runs ACTIVE directly for covered leagues; TSDB round store / legacy
                // remains fallback only. A partial/incomplete table is NEVER cached or displayed.
                val rawTsdb = runCatching {
                    SportsTsdbRuntime.fetchStandingsJson(dir, league, follows.value.teams)
                }.getOrNull()
                val incomplete = rawTsdb != null && SportsTsdbTable.isIncompleteJson(rawTsdb)
                val parsed = if (rawTsdb != null && !incomplete) {
                    runCatching { Standings.parseTsdb(league, rawTsdb, now) }.getOrNull()
                        ?.takeIf { s -> isCompleteTable(league, s) }
                } else null
                val st = parsed ?: readCachedTable(league, file) ?: return@withContext _standings.value[leagueId]
                if (parsed != null && !incomplete && rawTsdb != null) {
                    writeFileAtomic(file, "$now\n$rawTsdb")
                }
                val moved = finishTsdbTable(league, st, savedMoves, memFile)
                _standings.update { it + (leagueId to moved) }
                return@withContext moved
            }
            val raw = runCatching {
                if (leagueId.startsWith("tsdb/")) feeds.footballLeagueRaw(leagueId.removePrefix("tsdb/"))
                else feeds.standingsRaw(Standings.espnUrl(league) ?: return@withContext null)
            }.getOrElse { e ->
                Log.w(TAG, "Table for $leagueId failed: ${describe(e)}")
                // No connection: the last copy (it says how old it is on the page).
                val old = runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull()
                // ESPN answered with an error (HTTP 400 for the leagues it has no table for) and there is no copy: 365Scores/TSDB fallback.
                if (old == null) tsdbTable(league, now)?.let { st -> _standings.update { it + (leagueId to st) }; return@withContext st }
                val at = old?.substringBefore('\n')?.toLongOrNull() ?: return@withContext _standings.value[leagueId]
                return@withContext (parseTable(league, old!!.substringAfter('\n'), at) ?: _standings.value[leagueId])
                    ?.also { st -> _standings.update { it + (leagueId to st) } }
            }
            var table = parseTable(league, raw, now)
            if (table == null) {
                // ESPN has no rows for this league: 365Scores/TSDB fallback, when available.
                tsdbTable(league, now)?.let { st -> _standings.update { it + (leagueId to st) }; return@withContext st }
                noTable[leagueId] = now
                return@withContext null
            }
            writeFileAtomic(file, "$now\n$raw")
            // Form (the last five as squares): ESPN's tables don't have it, so it comes from the last
            // six weeks' results (one request).
            if (table.kind != StandingsKind.RACING && table.source == "ESPN") {
                val recent = known.value.filter { it.leagueId == leagueId }
                // Month slices, not one 42-day range: ESPN answers ranges with 400/empty for
                // some leagues, while a yyyyMM day request returns the whole month.
                val monthsFmt = SimpleDateFormat("yyyyMM", Locale.US).apply { timeZone = TimeZone.getTimeZone("America/New_York") }
                val past = listOf(now - 42 * DAY, now - 21 * DAY, now)
                    .map { monthsFmt.format(it) }.distinct()
                    .flatMap { m ->
                        runCatching { SportsFeeds.parseScoreboard(league, feeds.scoreboardDayRaw(league, m)) }.getOrDefault(emptyList())
                    }
                table = Standings.withForm(table, Standings.formFrom((past + recent).distinctBy { it.espnId ?: it.id }, leagueId))
            }
            // Team colours for the rows: the league's team list (kept for a week), else games we know.
            if (table.kind != StandingsKind.RACING) {
                val listed = if (league.espnPath != null) runCatching { leagueTeams(league) }.getOrDefault(emptyList()).associateBy { it.id } else emptyMap()
                val fam = SportsCatalog.teamFamily(leagueId)
                val seen = HashMap<String, TeamInfo>()
                if (listed.size < table.groups.sumOf { it.rows.size }) known.value.forEach { ev ->
                    ev.sides.forEach { sd -> if (sd.team.color != null && SportsCatalog.teamFamily(sd.team.leagueId) == fam) seen.putIfAbsent(sd.team.id, sd.team) }
                }
                table = table.copy(groups = table.groups.map { g ->
                    g.copy(rows = g.rows.map { r ->
                        val t = listed[r.id]?.takeIf { it.color != null || it.altColor != null } ?: seen[r.id]
                        if (t == null) r else r.copy(color = t.color, altColor = t.altColor, logo = r.logo ?: t.logo)
                    })
                })
            }
            // Places moved since the last round (remembered on this TV).
            val (moved, save) = Standings.withChanges(table, savedMoves)
            writeFileAtomic(memFile, save)
            _standings.update { it + (leagueId to moved) }
            // CAF crests: harvest club badges from TSDB round events asynchronously so
            // cold CAF table open never stalls behind paced TSDB round syncs.
            val rowTeams = moved.groups.flatMap { g ->
                g.rows.map { r -> TeamInfo(leagueId, r.id, r.shortName, r.name, r.abbr, null, r.color, r.altColor, r.logo) }
            }
            scope.launch(Dispatchers.IO) {
                runCatching { SportsTsdbRuntime.harvestCafBadges(context, dir, league, rowTeams) }
            }
            moved
        } finally {
            lock.unlock()
        }
    }

    private fun parseTable(league: League, raw: String, at: Long): Standings? = runCatching {
        if (league.id.startsWith("tsdb/")) Standings.parseTsdb(league, raw, at) else Standings.parseEspn(league, raw, at)
    }.getOrNull()?.takeIf { s -> isCompleteTable(league, s) }

    /** The tables My Sports' row headers need ("2nd in Premier League"): your teams' own leagues. */
    /**
     * Seeds [_standings] off the main thread from complete cached `table_*.json` files
     * so opening Tables paints immediately without waiting on disk/network round-trips.
     */
    private suspend fun preloadSavedTables(f: SportsFollows = follows.value) = withContext(Dispatchers.IO) {
        val pool = tableLeagues(f)
        if (pool.isEmpty()) return@withContext
        val updates = HashMap<String, Standings>()
        for (league in pool) {
            if (_standings.value.containsKey(league.id)) continue
            val file = File(dir, "table_${safe(league.id)}.json")
            if (!file.exists()) continue
            val parsed = readCachedTable(league, file) ?: continue
            val memFile = File(dir, "table_moves_${safe(league.id)}.json")
            val savedMoves = runCatching { memFile.takeIf { it.exists() }?.readText() }.getOrNull()
            val (moved, _) = Standings.withChanges(parsed, savedMoves)
            updates[league.id] = moved
        }
        if (updates.isNotEmpty()) _standings.update { updates + it }
    }

    suspend fun loadTeamTables() {
        preloadSavedTables()
        val ids = follows.value.teams.map { it.leagueId }.distinct()
        for (id in ids) {
            val l = SportsCatalog.league(id) ?: continue
            if (!mayHaveTable(l)) continue
            runCatching { standings(id) }
        }
    }

    /** Leagues with a background standings refresh already in flight (SWR guard). */
    private val standingsRefreshing: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * Postponed fixtures keep their original (past) dateEvent in TSDB until the
     * source reschedules them: they must stay listed as postponed, never dropped
     * by the upcoming-window date filters and never counted as results.
     */
    private fun isPostponed(ev: SportsEvent): Boolean =
        ev.status.equals("PST", ignoreCase = true) || ev.status.equals("POSTPONED", ignoreCase = true)

    /**
     * A team as the app knows it (colours and logo from its league's team list), for a row of a
     * table: so following it from the table is the same as following it anywhere else.
     */
    fun teamFor(leagueId: String, row: StandingsRow): TeamInfo {
        val league = SportsCatalog.league(leagueId)
        // Cache-only: teamFor runs on the UI path (table row actions) and must never
        // block on network (the old runBlocking teams() fetch could stall the main
        // thread across TSDB pacing). Colours/logos enrich asynchronously via
        // standings(); a cache miss falls back to the row's own data.
        val info = league?.let { l -> (synchronized(teamCache) { teamCache[l.id] } ?: cachedTeams(l)).firstOrNull { it.id == row.id } }
            ?: tsdbTeams[leagueId]?.firstOrNull { it.id == row.id }
            ?: known.value.asSequence().flatMap { it.sides.asSequence() }.map { it.team }
                .firstOrNull { it.id == row.id && SportsCatalog.teamFamily(it.leagueId) == SportsCatalog.teamFamily(leagueId) }
        return info?.copy(leagueId = leagueId, logo = info.logo ?: row.logo)
            ?: TeamInfo(leagueId, row.id, row.shortName, row.name, row.abbr, null, null, null, row.logo)
    }

    /**
     * A team's games for its card: results and games to come. A followed team's season is
     * already here; another team's is fetched (and kept for an hour, so its games open).
     */
    suspend fun teamGames(team: TeamInfo): List<SportsEvent> = withContext(Dispatchers.IO) {
        val fam = SportsCatalog.teamFamily(team.leagueId)
        fun mine(ev: SportsEvent) = ev.sides.any { it.team.id == team.id && SportsCatalog.teamFamily(it.team.leagueId) == fam }
        val now = System.currentTimeMillis()
        val league = SportsCatalog.league(team.leagueId)
        val followed = follows.value.teams.any { it.leagueId == team.leagueId && it.teamId == team.id }
        val cur = lookedUp.value[team.key]
        val path = league?.espnPath
        if (!followed && league != null && path != null && (cur == null || now - cur.fetchedAt > HOUR)) {
            val raws = ArrayList<Pair<League, String>>()
            runCatching { feeds.teamScheduleRaw(path, team.id, fixtures = false) }.getOrNull()?.let { raws += league to it }
            if (path.startsWith("soccer/") || league.national) {
                runCatching { feeds.teamScheduleRaw(path, team.id, fixtures = true) }.getOrNull()?.let { raws += league to it }
            }
            if (raws.isNotEmpty()) {
                val list = mergeSchedule(raws)
                // Only a few teams at a time (the most recent ones).
                lookedUp.update { m -> (m + (team.key to LeagueData(list, now, null))).entries.sortedByDescending { it.value.fetchedAt }.take(if (com.nuvio.tv.livetv.data.PerformanceModeController.prioritized) 2 else 6).associate { it.key to it.value } }
            }
        }
        known.value.filter(::mine).distinctBy { dedupeKey(it) }.sortedBy { it.startMs }
    }

    /**
     * The teams to follow inside a competition. A super cup only ever holds two to four clubs, often none before
     * they qualify, so it offers its country's top flight (UEFA and CAF: the Champions League). Other cups do
     * that only when no feed lists their own teams.
     */
    suspend fun teams(league: League): List<TeamInfo> {
        if (SUPER_CUP_ID.containsMatchIn(league.id)) {
            val clubs = topFlightTeams(league)
            if (clubs.isNotEmpty()) return clubs
        }
        return ownTeams(league).ifEmpty { if (CUP_ID.containsMatchIn(league.id)) topFlightTeams(league) else emptyList() }
    }

    private suspend fun topFlightTeams(league: League): List<TeamInfo> {
        if (league.women || !league.id.startsWith("soccer/")) return emptyList()
        val parentId = when (val code = league.id.substringAfter('/').substringBefore('.')) {
            "uefa", "caf" -> "soccer/$code.champions"
            else -> "soccer/$code.1"
        }
        if (parentId == league.id) return emptyList()
        return SportsCatalog.league(parentId)?.let { ownTeams(it) }.orEmpty()
    }

    private val SUPER_CUP_ID = Regex("super_?cup|supercopa|supercoppa|supertaca|shield|charity|campeon_campeones")
    private val CUP_ID = Regex("cup|copa|coppa|pokal|taca|super|shield|charity")

    private suspend fun ownTeams(league: League): List<TeamInfo> = withContext(Dispatchers.IO) {
        if (league.id.startsWith("tsdb/")) {
            if (tsdbTeams[league.id] == null) runCatching { feeds.footballIndexRaw() }.getOrNull()?.let { raw ->
                if (applyTsdbIndex(raw)) {
                    tsdbIndexAt = System.currentTimeMillis()
                    runCatching { File(dir, "tsdb_index.json").writeText(raw) }
                }
            }
            return@withContext tsdbTeams[league.id].orEmpty()
        }
        // Every competition (including national-team tournaments/qualifiers in any sport) returns
        // only its own participants, never every country across the whole nationalGroup.
        val espnTeams = leagueTeams(league)
        if (espnTeams.isNotEmpty()) return@withContext espnTeams
        if (league.tsdbId != null) {
            val tsdb = SportsTsdbTable.teams(league)
            if (tsdb.isNotEmpty()) return@withContext tsdb
        }
        if (SportsTsdbRuntime.threeSixFive.supports(league)) {
            val threeSixFiveTeams = teamsFromThreeSixFive(league)
            if (threeSixFiveTeams.isNotEmpty()) return@withContext threeSixFiveTeams
        }
        teamsFromOwnEvents(league)
    }

    /** Distinct participants from 365Scores fixtures/results (also works for knockout super cups with no table). */
    private suspend fun teamsFromThreeSixFive(league: League): List<TeamInfo> {
        synchronized(teamCache) { teamCache[league.id] }?.takeIf { it.isNotEmpty() }?.let { return it }
        val games = runCatching {
            SportsTsdbRuntime.threeSixFive.fetchLeagueEvents(dir, league, follows.value.teams)
        }.getOrDefault(emptyList())
        val byId = LinkedHashMap<String, TeamInfo>()
        for (ev in games) {
            for (sd in ev.sides) {
                val t = sd.team
                if (t.id.isNotBlank() && t.name.isNotBlank()) {
                    byId.putIfAbsent(t.id, if (t.leagueId == league.id) t else t.copy(leagueId = league.id))
                }
            }
        }
        for (b in runCatching { SportsTsdbRuntime.threeSixFive.collectTeamBadges(dir, league) }.getOrDefault(emptyList())) {
            if (b.id.isNotBlank() && b.name.isNotBlank()) {
                val abbr = b.shortName.ifBlank { b.name }.filter { it.isLetterOrDigit() }.take(4).uppercase(Locale.ROOT).ifBlank { "CLB" }
                byId.putIfAbsent(b.id, TeamInfo(league.id, b.id, b.shortName.ifBlank { b.name }, b.name, abbr, null, null, null, b.crestUrl))
            }
        }
        val sorted = byId.values.sortedBy { (it.location ?: it.fullName).lowercase(Locale.ROOT) }
        if (sorted.isNotEmpty()) synchronized(teamCache) { teamCache[league.id] = sorted }
        return sorted
    }

    /** Fallback when a competition's `/teams` endpoint is empty: distinct sides from that competition's own events. */
    private fun teamsFromOwnEvents(league: League): List<TeamInfo> {
        val byId = LinkedHashMap<String, TeamInfo>()
        val sources = sequenceOf(
            leagueData.value[league.id]?.events.orEmpty().asSequence(),
            weekData.value[league.id]?.events.orEmpty().asSequence(),
            aheadData.value[league.id]?.events.orEmpty().asSequence(),
            tsdbData.value[league.id]?.events.orEmpty().asSequence(),
        ).flatten()
        for (ev in sources) {
            if (ev.leagueId != league.id) continue
            for (sd in ev.sides) {
                val t = sd.team
                if (t.id.isNotBlank() && t.name.isNotBlank()) {
                    byId.putIfAbsent(t.id, if (t.leagueId == league.id) t else t.copy(leagueId = league.id))
                }
            }
        }
        return byId.values.sortedBy { (it.location ?: it.fullName).lowercase(Locale.ROOT) }
    }

    /**
     * Every country ESPN lists across international competitions in [nationalGroup]
     * (e.g. "FOOTBALL", "FOOTBALL|w", "RUGBY"). Used only where the flow is genuinely
     * "pick a country to follow" across competitions, never as a competition's team list.
     */
    suspend fun allCountries(nationalGroup: String, anchorLeagueId: String? = null): List<TeamInfo> = withContext(Dispatchers.IO) {
        val matching = SportsCatalog.leagues.filter { it.national && it.nationalGroup == nationalGroup }
        val anchor = anchorLeagueId?.takeIf { id -> matching.any { it.id == id } } ?: matching.firstOrNull()?.id
        val all = LinkedHashMap<String, TeamInfo>()
        for (l in matching) {
            leagueTeams(l).forEach { t ->
                val targetLeagueId = anchor ?: l.id
                all.putIfAbsent(t.id, if (t.leagueId == targetLeagueId) t else t.copy(leagueId = targetLeagueId))
            }
        }
        all.values.sortedBy { (it.location ?: it.fullName).lowercase(Locale.ROOT) }
    }

    /** TheSportsDB events for a league ESPN does not carry (empty ESPN answer + a tsdbId). */
    private suspend fun fetchTsdbLeagueEvents(league: League): List<SportsEvent> =
        SportsTsdbRuntime.fetchLeagueEvents(dir, league, follows.value.teams)

    private suspend fun tsdbFallback(league: League, events: List<SportsEvent>): List<SportsEvent> =
        when {
            events.isNotEmpty() -> events
            league.tsdbId != null -> fetchTsdbLeagueEvents(league)
            SportsTsdbRuntime.threeSixFive.supports(league) ->
                runCatching { SportsTsdbRuntime.threeSixFive.fetchLeagueEvents(dir, league, follows.value.teams) }.getOrDefault(emptyList())
            else -> events
        }

    private fun leagueTeams(league: League): List<TeamInfo> {
        synchronized(teamCache) { teamCache[league.id] }?.let { return it }
        if (league.espnPath == null) return emptyList()
        val file = File(dir, "teams_${safe(league.id)}.json")
        val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < 7 * DAY
        val raw = (if (fresh) runCatching { file.readText() }.getOrNull() else null)
            ?: runCatching { feeds.teamsRaw(league).also { runCatching { file.writeText(it) } } }.getOrNull()
            ?: runCatching { file.readText() }.getOrNull()
            ?: return emptyList()
        val list = runCatching { SportsFeeds.parseTeams(league, raw) }.getOrDefault(emptyList())
            .sortedBy { (it.location ?: it.fullName).lowercase(Locale.ROOT) }
        if (list.isNotEmpty()) synchronized(teamCache) { teamCache[league.id] = list }
        return list
    }

    /** A game's summary as last asked: when, the score then, its scoring plays and the rest. */
    private class GameSummary(
        val at: Long, val sig: String, val plays: List<ScoringPlay>, val extras: GameExtras,
        /** The game's videos in ESPN's summary (highlights, big plays). */
        val videos: List<SportsVideos.Video> = emptyList()
    )
    // The 50 games last opened; older ones are asked again if opened later.
    private val summaryCache = object : LinkedHashMap<String, GameSummary>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, GameSummary>?) =
            size > if (com.nuvio.tv.livetv.data.PerformanceModeController.prioritized) 12 else SUMMARY_CACHE_SIZE
    }

    /** A summary being fetched right now: the game page asks for its plays and its extras at once, and both share one request. */
    private val summaryInFlight = HashMap<String, kotlinx.coroutines.Deferred<GameSummary?>>()

    /**
     * The game's ESPN summary, one request for the latest scoring and everything under it (team
     * stats, leaders, form, the table…). Asked again after 25 seconds while it's on (straight away
     * when the score changes), otherwise after half an hour.
     */
    private suspend fun summaryFor(ev: SportsEvent): GameSummary? {
        val key = "${ev.id}|${ev.away?.score}-${ev.home?.score}-${ev.state}"
        val job = synchronized(summaryCache) {
            summaryInFlight[key]?.takeIf { it.isActive } ?: scope.async { loadSummary(ev) }.also { d ->
                summaryInFlight[key] = d
                d.invokeOnCompletion { synchronized(summaryCache) { if (summaryInFlight[key] === d) summaryInFlight.remove(key) } }
            }
        }
        return job.await()
    }

    private suspend fun loadSummary(ev: SportsEvent): GameSummary? = withContext(Dispatchers.IO) {
        val league = SportsCatalog.league(ev.leagueId) ?: return@withContext null
        if (league.kind != LeagueKind.TEAMS) return@withContext null
        // TheSportsDB's games: the details the nuvio-data job keeps (finished and live games).
        val tsdbId = if (league.espnPath == null && ev.id.startsWith("tsdb:") && ev.home != null) ev.id.substringAfterLast(':') else null
        val id = ev.espnId ?: tsdbId ?: return@withContext null
        if (league.espnPath == null && tsdbId == null) return@withContext null
        val sig = "${ev.away?.score}-${ev.home?.score}-${ev.state}"
        val cached = synchronized(summaryCache) { summaryCache[ev.id] }
        if (cached != null && cached.sig == sig && System.currentTimeMillis() - cached.at < (if (ev.state == GameState.LIVE) 25_000 else 30 * MINUTE)) return@withContext cached
        if (tsdbId != null && ev.state == GameState.PRE) return@withContext null
        val root = runCatching {
            if (tsdbId != null) SportsFeeds.tsdbSummary(feeds.tsdbGameRaw(tsdbId), ev) else feeds.summaryJson(league, id)
        }.getOrNull() ?: return@withContext cached
        val plays = if (ev.state == GameState.PRE) emptyList() else runCatching { SportsFeeds.parseSummary(root) }.getOrDefault(emptyList())
        val extras = runCatching { SportsExtras.parse(root, ev, league.sport) }.getOrDefault(GameExtras())
        // Highlights are only looked for once a game is over (see lookForVideos): a live game's
        // details are fetched every 30 seconds while watched, so they skip reading the videos.
        val clips = if (tsdbId != null || ev.state != GameState.POST) emptyList() else runCatching { SportsVideos.espn(root) }.getOrDefault(emptyList())
        GameSummary(System.currentTimeMillis(), sig, plays, extras, clips).also { synchronized(summaryCache) { summaryCache[ev.id] = it } }
    }

    /** The game's scoring plays (touchdowns, goals…), when ESPN has them. */
    suspend fun scoringPlays(ev: SportsEvent): List<ScoringPlay> {
        if (ev.state == GameState.PRE) return emptyList()
        val plays = summaryFor(ev)?.plays.orEmpty()
        // Score Delay: a play past the score shown waits until that score shows.
        return if (scoreDelayMs.value > 0) SportsScoreDelay.playsUpTo(plays, ev) else plays
    }

    /** Everything else about the game ESPN has (see [GameExtras]); null when there's nothing to ask. */
    suspend fun gameExtras(ev: SportsEvent): GameExtras? = heldExtras(ev)?.shown

    /**
     * Score Delay: what a live game's details look like while they're held back. [shown] is what
     * may be shown now (null until the details are as old as the delay), [waiting] the newest
     * details (only to know which tabs the game has, never shown) and [readyInMs] how long until
     * something can be shown.
     */
    class HeldExtras(val shown: GameExtras?, val waiting: GameExtras?, val readyInMs: Long)

    suspend fun heldExtras(ev: SportsEvent): HeldExtras? {
        val summary = summaryFor(ev) ?: return null
        val delayMs = scoreDelayMs.value
        if (delayMs <= 0 || ev.state != GameState.LIVE) return HeldExtras(summary.extras, summary.extras, 0L)
        // Score Delay: live stats and win chances as they were that long ago (none until then).
        return synchronized(delayedExtras) {
            val l = delayedExtras.getOrPut(ev.id) { ArrayDeque() }
            if (l.lastOrNull()?.first != summary.at) l.addLast(summary.at to summary.extras)
            val cutoff = System.currentTimeMillis() - delayMs
            while (l.size > 1 && l[1].first <= cutoff) l.removeFirst()
            val oldest = l.first()
            if (oldest.first <= cutoff) HeldExtras(oldest.second, summary.extras, 0L)
            else HeldExtras(null, summary.extras, oldest.first - cutoff)
        }
    }

    /** Score Delay: a live game's extras by when they arrived, oldest first. */
    private val delayedExtras = object : LinkedHashMap<String, ArrayDeque<Pair<Long, GameExtras>>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ArrayDeque<Pair<Long, GameExtras>>>?) =
            size > if (com.nuvio.tv.livetv.data.PerformanceModeController.prioritized) 4 else 12
    }

    // ------------------------------------------------------------------ your choices

    fun updateSettings(transform: (SportsSettings) -> SportsSettings) {
        scope.launch {
            // The change starts from what this profile sees (its own Sports on/off included);
            // saving keeps the shared settings' on/off as the first profile's (see
            // LiveTvPreferences.editSportsSettings).
            val flag = prefs.sportsShowInSidebarNow()
            prefs.editSportsSettings { raw -> transform(SportsSettings.fromJson(raw).copy(showInSidebar = flag)).toJson() }
        }
    }

    fun updateFollows(transform: (SportsFollows) -> SportsFollows) {
        scope.launch {
            prefs.editSportsMine { raw -> transform(SportsFollows.fromJson(raw)).toJson() }
            kick.value++
        }
    }

    fun toggleTeam(team: TeamInfo) = updateFollows { f ->
        val had = f.followedTeam(team)
        if (had != null) f.copy(teams = f.teams - had)
        // Just the team (its league isn't followed with it: following the NFL is a separate choice).
        else f.copy(teams = f.teams + FollowedTeam(team.leagueId, team.id, team.name, team.abbr, team.color, team.logo), setUp = true)
    }

    /** Moves a row of My Sports up ([by] -1) or down (+1). */
    fun moveRow(key: String, by: Int) = updateFollows { f ->
        val keys = SportsRows.rowKeys(f).toMutableList()
        val i = keys.indexOf(key)
        val j = i + by
        if (i < 0 || j !in keys.indices) f
        else {
            keys.add(j, keys.removeAt(i))
            f.copy(order = keys)
        }
    }

    /** A league's own button on the Sports top bar (and its row under My Teams): on or off. */
    fun togglePin(leagueId: String) = updateFollows { f ->
        if (leagueId in f.pins) f.copy(pins = f.pins - leagueId, unpinned = f.unpinned + leagueId, myTeamsPins = f.myTeamsPins - leagueId)
        else f.copy(pins = f.pins + leagueId, unpinned = f.unpinned - leagueId, myTeamsPins = f.myTeamsPins - leagueId, setUp = true)
    }

    /** Pins [leagueId] with [scope] ("All games" or "My teams only"), or updates an already-pinned league's scope. */
    fun setPinScope(leagueId: String, scope: PinScope) = updateFollows { f ->
        f.withPinScope(leagueId, scope)
    }

    /** Follows (or stops following) every one of [ids] at once: a whole sport's leagues from the Follow screen. */
    fun setPins(ids: Collection<String>, on: Boolean) = updateFollows { f ->
        val set = ids.toSet()
        if (on) f.copy(pins = f.pins + ids.filter { it !in f.pins }, unpinned = f.unpinned - set, setUp = true)
        else f.copy(pins = f.pins.filter { it !in set }, unpinned = f.unpinned + set, myTeamsPins = f.myTeamsPins - set)
    }

    /** Hides a smart pin (a league pinned only because a followed team plays in it). */
    fun hideSmartPin(leagueId: String) = updateFollows { f ->
        f.copy(unpinned = f.unpinned + leagueId)
    }

    /**
     * Hides a league outright: its row, button and table go, smart pins cannot bring it back,
     * and team follows are kept. Show (below) undoes it.
     */
    fun hideLeague(leagueId: String) = updateFollows { f ->
        f.copy(pins = f.pins - leagueId, leagues = f.leagues - leagueId, unpinned = f.unpinned + leagueId, myTeamsPins = f.myTeamsPins - leagueId)
    }

    /** Shows a hidden league again (it returns through its pins and followed teams as before). */
    fun showLeague(leagueId: String) = updateFollows { f ->
        f.copy(unpinned = f.unpinned - leagueId)
    }

    /** Every competition a team is known to play in: its league, fixture-proven ones, related ones. */
    private val competitionProbeAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val competitionProbeLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()

    private fun sameTeamSource(leagueA: String, leagueB: String): Boolean =
        (SportsCatalog.league(leagueA)?.tsdbId == null) == (SportsCatalog.league(leagueB)?.tsdbId == null)

    private fun teamMatchesCandidate(evLeagueId: String, candidate: TeamInfo, team: TeamInfo, family: String): Boolean {
        if (SportsCatalog.teamFamily(candidate.leagueId) != family) return false
        if (evLeagueId == team.leagueId) {
            return candidate.id == team.id
        }
        val candFull = SportsCatalog.norm(candidate.fullName).trim()
        val teamFull = SportsCatalog.norm(team.fullName).trim()
        val candShort = SportsCatalog.norm(candidate.name).trim()
        val teamShort = SportsCatalog.norm(team.name).trim()
        val exactNameMatch =
            (candFull.length >= 3 && (candFull == teamFull || candFull == teamShort)) ||
            (candShort.length >= 3 && (candShort == teamFull || candShort == teamShort))
        if (exactNameMatch) return true

        val sameSrc = sameTeamSource(evLeagueId, team.leagueId)
        if (sameSrc && candidate.id == team.id) {
            // Guard against numeric ID collisions across unrelated leagues in the same sport family
            // (e.g. pro vs. college IDs) by requiring matching abbreviation or name similarity.
            val abbrMatch = team.abbr.length >= 2 && candidate.abbr.equals(team.abbr, ignoreCase = true)
            if (abbrMatch) return true
            val sportHint = SportsCatalog.league(team.leagueId)?.sport?.name
            return SportsLogoResolver.scoreClubMatch(
                team = team,
                candidateName = candidate.fullName.ifBlank { candidate.name },
                candidateSport = sportHint ?: "",
                resolvedKind = SportsIdentityRuntime.resolveTeam(context, team).kind,
            ) >= 0.65
        }

        val sportHint = SportsCatalog.league(team.leagueId)?.sport?.name
        return SportsLogoResolver.scoreClubMatch(
            team = team,
            candidateName = candidate.fullName.ifBlank { candidate.name },
            candidateSport = sportHint ?: "",
            resolvedKind = SportsIdentityRuntime.resolveTeam(context, team).kind,
        ) >= 0.78
    }

    private fun teamPlaysInEvent(ev: SportsEvent, team: TeamInfo, family: String): Boolean {
        if (ev.sides.isEmpty()) return false
        if (SportsCatalog.teamFamily(ev.leagueId) != family) return false
        return ev.sides.any { sd -> teamMatchesCandidate(ev.leagueId, sd.team, team, family) }
    }

    /**
     * Competitions [team] actually plays in this season: its own league plus competitions proven
     * by its current-season fixtures (loaded events / fetched team schedules), never generic
     * related competitions — across every sport.
     */
    fun competitionsFor(team: TeamInfo): List<League> {
        val fam = SportsCatalog.teamFamily(team.leagueId)
        val seasonCutoff = System.currentTimeMillis() - 300 * DAY
        val proven = LinkedHashSet<String>()
        proven += team.leagueId
        val pool = sequenceOf(
            known.value.asSequence(),
            lookedUp.value[team.key]?.events.orEmpty().asSequence(),
            scheduleData.value[team.key]?.events.orEmpty().asSequence(),
        ).flatten()
        for (ev in pool) {
            if (ev.startMs < seasonCutoff) continue
            if (!teamPlaysInEvent(ev, team, fam)) continue
            val lg = SportsCatalog.league(ev.leagueId) ?: continue
            if (!lg.guideOnly) proven += lg.id
        }
        val ordered = ArrayList<League>(proven.size)
        SportsCatalog.league(team.leagueId)?.let { ordered += it }
        for (lg in SportsCatalog.all) {
            if (lg.id != team.leagueId && lg.id in proven) ordered += lg
        }
        return ordered
    }

    /**
     * Resolves the competitions [team] actually plays in this season at follow time across any
     * sport. Queries the team's own league and candidate competitions' schedules when fixture
     * evidence is not yet cached, rather than guessing from relatedLeagues.
     */
    suspend fun resolveCompetitionsFor(team: TeamInfo): List<League> {
        val league = SportsCatalog.league(team.leagueId) ?: return competitionsFor(team)
        val candidates = SportsCatalog.relatedLeagues(league.id)
            .mapNotNull { SportsCatalog.league(it) }
            .filter { !it.guideOnly }
        if (candidates.isEmpty()) return competitionsFor(team)
        return competitionProbeLocks.getOrPut(team.key) { Mutex() }.withLock {
            val now = System.currentTimeMillis()
            val lastProbed = competitionProbeAt[team.key] ?: 0L
            val followedFresh = scheduleData.value[team.key]?.let { now - it.fetchedAt < HOUR && it.events.isNotEmpty() } == true
            if (now - lastProbed < HOUR || followedFresh) {
                return@withLock competitionsFor(team)
            }
            withContext(Dispatchers.IO) {
                val fam = SportsCatalog.teamFamily(league.id)
                val toQuery = (listOf(league) + candidates).distinctBy { it.id }
                val espnTargets = toQuery.filter { it.espnPath != null }
                val tsdbTargets = toQuery.filter { it.tsdbId != null }

                val gate = Semaphore(if (smallMemory) 3 else 6)
                val raws = if (espnTargets.isNotEmpty()) kotlinx.coroutines.coroutineScope {
                    espnTargets.flatMap { rl ->
                        val rp = rl.espnPath ?: return@flatMap emptyList()
                        listOf(false, true).map { fixtures ->
                            async {
                                gate.withPermit {
                                    sportsCatching { feeds.teamScheduleRaw(rp, team.id, fixtures = fixtures) }
                                        .getOrNull()?.let { rl to it }
                                }
                            }
                        }
                    }.awaitAll().filterNotNull()
                } else emptyList()

                val espnEvents = if (raws.isNotEmpty()) {
                    mergeSchedule(raws).filter { teamPlaysInEvent(it, team, fam) }
                } else emptyList()

                val tsdbEvents = if (tsdbTargets.isNotEmpty()) {
                    tsdbTargets.flatMap { rl ->
                        fetchTsdbLeagueEvents(rl).filter { teamPlaysInEvent(it, team, fam) }
                    }
                } else emptyList()

                ingestTeamBadges(espnEvents, CrestProvider.ESPN)
                ingestTeamBadges(tsdbEvents, CrestProvider.TSDB)
                val merged = (espnEvents + tsdbEvents).distinctBy { dedupeKey(it) }.sortedBy { it.startMs }
                if (merged.isNotEmpty()) {
                    val cap = if (com.nuvio.tv.livetv.data.PerformanceModeController.prioritized) 2 else 6
                    lookedUp.update { m ->
                        (m + (team.key to LeagueData(merged, now, null))).entries
                            .sortedByDescending { it.value.fetchedAt }
                            .take(cap)
                            .associate { it.key to it.value }
                    }
                }
                competitionProbeAt[team.key] = System.currentTimeMillis()
            }
            competitionsFor(team)
        }
    }

    /**
     * Follows a team with the competitions the person ticked in the picker: ticked become stored
     * pins (they survive unfollowing), unticked are blocked from smart re-adding.
     */
    fun followTeamWithPins(team: TeamInfo, ticked: Set<String>, all: Set<String>) = updateFollows { f ->
        val had = f.followedTeam(team)
        val base = if (had != null) f else f.copy(
            teams = f.teams + FollowedTeam(team.leagueId, team.id, team.name, team.abbr, team.color, team.logo), setUp = true,
        )
        val blocked = (all - ticked) - base.pins.toSet()
        base.copy(
            pins = base.pins + ticked.filter { it !in base.pins },
            unpinned = (base.unpinned + blocked) - ticked,
        )
    }

    fun toggleLeague(leagueId: String) = updateFollows { f ->
        f.copy(leagues = if (leagueId in f.leagues) f.leagues - leagueId else f.leagues + leagueId, setUp = true)
    }

    fun addWord(word: String) {
        val w = word.trim()
        if (w.length < 3) return
        updateFollows { f -> if (f.words.any { it.equals(w, true) }) f else f.copy(words = f.words + w, setUp = true) }
    }

    fun removeWord(word: String) = updateFollows { f -> f.copy(words = f.words.filterNot { it.equals(word, true) }) }

    fun markSetUp() = updateFollows { it.copy(setUp = true) }

    fun isReminded(ev: SportsEvent): Boolean = follows.value.reminders.any { it.eventId == ev.id }

    fun toggleReminder(ev: SportsEvent) = updateFollows { f ->
        if (f.reminders.any { it.eventId == ev.id }) f.copy(reminders = f.reminders.filterNot { it.eventId == ev.id })
        else f.copy(reminders = (f.reminders.filter { it.startMs > System.currentTimeMillis() - 3 * HOUR } + SportsReminder(ev.id, ev.title, ev.startMs)))
    }

    /** This game's reminder: switch to it by itself, or ask (sets a reminder if there wasn't one). */
    fun setAutoSwitch(ev: SportsEvent, on: Boolean) = updateFollows { f ->
        val has = f.reminders.any { it.eventId == ev.id }
        f.copy(reminders = if (has) f.reminders.map { if (it.eventId == ev.id) it.copy(autoSwitch = on) else it }
            else f.reminders + SportsReminder(ev.id, ev.title, ev.startMs, on))
    }

    /** Whether [ev]'s reminder switches by itself: its own choice, else the setting. */
    fun switchesFor(ev: SportsEvent): Boolean =
        follows.value.reminders.firstOrNull { it.eventId == ev.id }?.autoSwitch ?: settings.value.autoSwitch

    fun dropReminder(eventId: String) = updateFollows { f -> f.copy(reminders = f.reminders.filterNot { it.eventId == eventId }) }

    /** Score alerts for just this game (its scores and the final result), without following its teams. */
    fun toggleGameAlerts(ev: SportsEvent) = updateFollows { f ->
        val since = System.currentTimeMillis() - ALERT_GAME_KEEP
        if (f.alertGames.any { it.eventId == ev.id }) f.copy(alertGames = f.alertGames.filterNot { it.eventId == ev.id })
        else f.copy(alertGames = f.alertGames.filter { it.startMs > since } + GameAlertPick(ev.id, ev.leagueId, ev.startMs))
    }

    /** Whether this game's scores come as alerts already: a team or league you follow, with Scoring Alerts on. */
    fun alertsFromFollows(ev: SportsEvent, f: SportsFollows = follows.value): Boolean =
        settings.value.scoringAlerts && (ev.leagueId in f.leagues || ev.sides.any { f.followsTeam(ev.leagueId, it.team.id) })

    /**
     * "This is the right channel" for [ev]. With [forNetwork] (one of its networks), also for
     * every game that network has from now on (FOX on your FOX 4K channel, say).
     */
    fun pickChannel(ev: SportsEvent, channelKey: String, forNetwork: String? = null, forTeam: TeamInfo? = null, forLeague: Boolean = false) = updateSettings { s ->
        val keep = s.eventChannels.filterValues { v -> (v.substringAfterLast('|').toLongOrNull() ?: 0L) > System.currentTimeMillis() - 3 * DAY }
        s.copy(
            eventChannels = keep + (ev.id to "$channelKey|${ev.startMs}"),
            networkChannels = if (forNetwork != null) s.networkChannels + (SportsMatcher.networkKey(forNetwork) to channelKey) else s.networkChannels,
            teamChannels = if (forTeam != null) s.teamChannels + (teamChannelKey(ev.leagueId, forTeam.id) to channelKey) else s.teamChannels,
            leagueChannels = if (forLeague) s.leagueChannels + (ev.leagueId to channelKey) else s.leagueChannels,
            blocked = s.blocked - "${ev.id}|$channelKey"
        )
    }.also {
        // Show it on the game straight away (the next channel search keeps it there), and
        // search again now rather than waiting for the guide to finish loading.
        channelStore.displayChannels.value.firstOrNull { it.key == channelKey }?.let { ch ->
            val mine = ChannelMatch(ch, 200, context.getString(R.string.sports_repo_your_pick), null, SportsMatcher.nameQuality(ch.name), false)
            synchronized(gameSearches) {
                channelEdits++
                _matches.update { prev -> prev + (ev.id to (listOf(mine) + prev[ev.id].orEmpty().filter { it.channel.key != channelKey })) }
            }
        }
        pickPending = true
        kickMatch("a channel pick")
    }

    /** "Not this channel" for [ev] (and it stops being used for its network). */
    fun blockChannel(ev: SportsEvent, channelKey: String) = updateSettings { s ->
        s.copy(
            blocked = (s.blocked + "${ev.id}|$channelKey").toList().takeLast(400).toSet(),
            eventChannels = s.eventChannels.filterNot { (id, v) -> id == ev.id && v.substringBeforeLast('|') == channelKey },
            networkChannels = s.networkChannels.filterNot { (n, key) -> key == channelKey && ev.broadcasts.any { SportsMatcher.networkKey(it) == n } },
            teamChannels = s.teamChannels.filterNot { (t, key) -> key == channelKey && ev.sides.any { teamChannelKey(ev.leagueId, it.team.id) == t } },
            leagueChannels = s.leagueChannels.filterNot { (l, key) -> key == channelKey && l == ev.leagueId }
        )
    }.also {
        synchronized(gameSearches) {
            channelEdits++
            _matches.update { prev -> prev[ev.id]?.let { prev + (ev.id to it.filter { m -> m.channel.key != channelKey }) } ?: prev }
        }
        pickPending = true
        kickMatch("a channel pick")
    }

    /** Your channel links: forget one (games of it go back to finding their channel by themselves). */
    fun removeLink(link: ChannelLink) = updateSettings { s ->
        when (link.kind) {
            ChannelLink.Kind.NETWORK -> s.copy(networkChannels = s.networkChannels - link.key)
            ChannelLink.Kind.TEAM -> s.copy(teamChannels = s.teamChannels - link.key)
            ChannelLink.Kind.LEAGUE -> s.copy(leagueChannels = s.leagueChannels - link.key)
            ChannelLink.Kind.GAME -> s.copy(eventChannels = s.eventChannels - link.key)
        }
    }.also {
        synchronized(gameSearches) {
            channelEdits++
            if (link.kind == ChannelLink.Kind.GAME) _matches.update { prev ->
                prev[link.key]?.let { prev + (link.key to it.filter { m -> m.score < 150 }) } ?: prev
            }
        }
        pickPending = true
        kickMatch("a channel pick")
    }

    /**
     * Every channel link you saved, with names to show: networks, teams, leagues and single games
     * (games already over are left out). [channelName] is null for a channel no longer in your playlists.
     */
    fun channelLinks(): List<ChannelLink> {
        val s = settings.value
        val channels = channelStore.displayChannels.value.associateBy({ it.key }, { it.name })
        val games = known.value.associateBy { it.id }
        val teams = HashMap<String, String>()
        follows.value.teams.forEach { teams[teamChannelKey(it.leagueId, it.teamId)] = it.name }
        known.value.forEach { ev -> ev.sides.forEach { side -> teams.putIfAbsent(teamChannelKey(ev.leagueId, side.team.id), side.team.name) } }
        val now = System.currentTimeMillis()
        val out = ArrayList<ChannelLink>()
        s.networkChannels.forEach { (n, key) -> out += ChannelLink(ChannelLink.Kind.NETWORK, n, ChannelLink.networkLabel(n), channels[key]) }
        s.teamChannels.forEach { (t, key) -> out += ChannelLink(ChannelLink.Kind.TEAM, t, teams[t] ?: context.getString(R.string.sports_repo_team_fallback, t.substringAfter('|')), channels[key]) }
        s.leagueChannels.forEach { (l, key) -> out += ChannelLink(ChannelLink.Kind.LEAGUE, l, SportsCatalog.league(l)?.name ?: l, channels[key]) }
        s.eventChannels.forEach { (id, v) ->
            val start = v.substringAfterLast('|').toLongOrNull() ?: 0L
            if (start > now - 6 * HOUR) {
                val ev = games[id]
                val day = java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault()).format(java.util.Date(start))
                out += ChannelLink(ChannelLink.Kind.GAME, id, (ev?.title ?: context.getString(R.string.sports_repo_game_fallback)) + ", " + day, channels[v.substringBeforeLast('|')])
            }
        }
        return out.sortedWith(compareBy<ChannelLink> { it.kind.ordinal }.thenBy { it.label.lowercase() })
    }

    fun clearFixes() = updateSettings { it.copy(networkChannels = emptyMap(), eventChannels = emptyMap(), blocked = emptySet(), teamChannels = emptyMap(), leagueChannels = emptyMap()) }

    /** The channel to tune for a reminder or "watch now": the best match, if any. */
    fun bestChannel(eventId: String, requireSure: Boolean = false): ChannelMatch? {
        val settings = settings.value
        if (channelOrder.value.enabled) {
            return matches.value[eventId]?.firstOrNull {
                it.channel.sourceId != SportsAddonSource.SOURCE_ID && (!requireSure || it.sure)
            }
        }
        return visiblePlaylistMatches.value[eventId]?.let { ChannelRegions.regionFirst(it, settings.channelRegion) }
            ?.firstOrNull()?.takeIf { !requireSure || it.sure }
    }

    fun channelsForPicker(): List<LiveChannel> = channelStore.displayChannels.value

    /** League Networks: use this channel for the network (saved, and synced with the other Sports settings). */
    fun pickLeagueNetwork(networkId: String, channelKey: String) =
        updateSettings { it.copy(leagueNetworkChannels = it.leagueNetworkChannels + (networkId to channelKey)) }

    /** League Networks: back to the automatic channel. */
    fun resetLeagueNetwork(networkId: String) =
        updateSettings { it.copy(leagueNetworkChannels = it.leagueNetworkChannels - networkId) }

    /**
     * What's on now and what's next on each channel, from the stored guide (however far ahead,
     * so a channel that's only on some nights still says when). Times are shifted by the guide
     * offset. Only the two shows needed are read for each channel: this is asked every minute
     * on a game's page, and it used to read a whole week of listings for up to 40 channels.
     */
    suspend fun nowAndNext(keys: Collection<String>): Map<String, Pair<com.nuvio.tv.livetv.model.EpgProgram?, com.nuvio.tv.livetv.model.EpgProgram?>> =
        withContext(Dispatchers.IO) {
            if (keys.isEmpty()) return@withContext emptyMap()
            val shift = prefs.settings.first().epgOffsetMinutes * MINUTE
            val now = System.currentTimeMillis()
            val listings = runCatching { guideDb.nowNext(now - shift, channels = keys) }
                .recoverCatching { guideDb.range(now - shift, now - shift + 7 * DAY, channels = keys) }
                .getOrDefault(emptyMap())
            keys.associateWith { k ->
                val list = listings[k].orEmpty()
                    .map { p -> if (shift == 0L) p else p.copy(startMs = p.startMs + shift, stopMs = p.stopMs + shift) }
                    .sortedBy { it.startMs }
                list.firstOrNull { it.isLive(now) } to list.firstOrNull { it.startMs > now }
            }
        }

    // ------------------------------------------------------------------ days

    fun dayStart(offset: Int): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_MONTH, offset)
    }.timeInMillis

    private fun dayOf(ms: Long): Long = Calendar.getInstance().apply {
        timeInMillis = ms
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** ESPN groups games by US Eastern days: yesterday to tomorrow there covers the page's three days. */
    private fun espnRange(now: Long): Pair<String, String> {
        val f = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("America/New_York") }
        return f.format(java.util.Date(now - DAY)) to f.format(java.util.Date(now + DAY))
    }

    /** The ESPN (US Eastern) dates for yesterday, today and tomorrow. */
    private fun espnDays(now: Long): List<String> {
        val f = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("America/New_York") }
        return listOf(now - DAY, now, now + DAY).map { f.format(java.util.Date(it)) }
    }

    private fun safe(id: String) = id.replace(Regex("[^a-zA-Z0-9]+"), "_")

    // Last in the class, so everything it touches exists. For anyone who follows something, reads the saved
    // games once the app has drawn and nothing is playing, so the play bar has them before it is first
    // opened. No network and no channel search here: opening the bar or Sports starts those.
    init {
        scope.launch(com.nuvio.tv.livetv.data.BackgroundWork.quiet) {
            while (!com.nuvio.tv.livetv.startup.AppSettled.settledFor(PREPARE_AFTER_HOME_MS, PREPARE_FALLBACK_MS) ||
                watching() || com.nuvio.tv.livetv.data.BackgroundWork.onDemandPlaying.value
            ) delay(1_000)
            if (savedFollows.first().isEmpty) return@launch
            runCatching { readSavedOwn() }.onSuccess { startPlayerFollowing() }
                .onFailure { Log.w(TAG, "Saved games not read ahead", it) }
        }
    }

    companion object {
        private const val PREPARE_AFTER_HOME_MS = 3_000L
        private const val PREPARE_FALLBACK_MS = 10_000L
        private const val TAG = "Sports"
        /** A game card must keep the highlight this long before its replays are looked for. */
        private const val WARM_DELAY_MS = 600L
        /** Replays found this recently aren't asked for again when the game is opened. */
        private const val VOD_FRESH_MS = 10 * 60_000L
        /** Add-on streams of a live game watched outside its page: looked for again after this. */
        private const val LIVE_LOOK_MS = 3 * 60_000L
        /** Official videos found: asked again after half an hour (more get added for a few hours). */
        private const val VIDEO_FRESH_MS = 30 * 60_000L
        /** None found yet: asked again after five minutes. */
        private const val VIDEO_EMPTY_FRESH_MS = 5 * 60_000L
        /** Racing series with a drivers' table on ESPN. */
        private val RACING_TABLES = setOf("racing/f1", "racing/nascar-premier", "racing/nascar-secondary", "racing/nascar-truck", "racing/irl")
        /** Club competitions with a table of their own (the league phase), shown with your team's league. */
        private val EUROPEAN_TABLES = setOf("soccer/uefa.champions", "soccer/uefa.europa", "soccer/uefa.europa.conf")
        private const val MINUTE = 60_000L
        private const val HOUR = 60 * MINUTE
        private const val SUMMARY_CACHE_SIZE = 50
        /** Sports' first scores round: this long after Home is drawn… */
        /** The other leagues' saved scores: this long after Home is drawn… */
        private const val OTHER_LEAGUES_AFTER_HOME = 180_000L
        /** …or this long after the app started, when Home never shows. */
        private const val OTHER_LEAGUES_FALLBACK = 240_000L
        private const val FIRST_ROUND_AFTER_HOME = 35_000L
        /** …or this long after the app started, when Home never shows. */
        private const val FIRST_ROUND_FALLBACK = 55_000L
        /** The safety-net round: this long after the last one. */
        private const val SAFETY_ROUND = 4 * HOUR
        /** Full channel searches (they read the whole guide) at most this often, except a channel pick. */
        private const val MIN_FULL_MATCH_GAP = 10 * MINUTE
        /** Quick matches (names and networks only) for games' details moving, at most this often. */
        private const val QUICK_MATCH_GAP = 2 * MINUTE
        private const val DAY = 24 * HOUR
        /** A single game's score alerts are dropped this long after it started. */
        private const val ALERT_GAME_KEEP = 12 * HOUR
        /** The page's days run from this many days back to [DAYS_AHEAD] ahead. */
        const val DAYS_AHEAD = 7
        private const val MAX_BG_PINNED_CRESTS = 80
        private const val MAX_BG_UPCOMING_CRESTS = 40
        /** How far back followed leagues keep results (for leagues that play every few weeks). */
        const val LEAGUE_BACK_DAYS = 45
        /** Event leagues (races, fight cards, tournaments) keep this many months of results. */
        const val SEASON_MONTHS = 12
        private const val SEASON_KEY = "s|"
        const val DAYS_BACK = 7
        /** Between saved answers when a league was asked one day at a time. */
        private const val RAW_SEP = "\n\u0001\n"
    }
}

/** A team you follow just scored, or its game finished ([final]) (shown for a few seconds wherever you are). */
data class SportsAlert(val event: SportsEvent, val team: TeamInfo, val league: League, val final: Boolean = false, val id: Long = System.nanoTime())

/** Sports data the rest of the app shows: scores on Live TV's info bar, scoring alerts. */
/** A "maybe" channel match good enough to show its game's score when nothing else could be on it. */
private const val LIKELY_SCORE = 52

object SportsLive {
    val byChannel = MutableStateFlow<Map<String, SportsEvent>>(emptyMap())
    /** Channel key -> the live game on it (with or without a score), for the card on the info panel. */
    val cardByChannel = MutableStateFlow<Map<String, SportsEvent>>(emptyMap())
    /** Channel key to the game picked to watch on it (set by [SportsLaunch.pickGame]). */
    val picked = MutableStateFlow<Pair<String, String>?>(null)
    /** The alert on screen now; others wait their turn (several games can score or finish in one update). */
    val alerts = MutableStateFlow<SportsAlert?>(null)
    /** The game being watched full screen: no Scoring Alerts for it (you're already seeing it). */
    val watching = MutableStateFlow<String?>(null)
    private val waiting = ArrayDeque<SportsAlert>()
    fun alert(a: SportsAlert) = synchronized(waiting) {
        if (a.event.id == watching.value) return@synchronized
        if (alerts.value == null) alerts.value = a else if (waiting.size < 8) waiting.addLast(a)
    }
    /** [a] has been on screen long enough: the next one, if any. */
    fun done(a: SportsAlert) = synchronized(waiting) {
        if (alerts.value == a) alerts.value = waiting.removeFirstOrNull()
    }

    /** Games pinned to the corner (event ids, oldest first). Kept in memory only: a new start clears them. */
    val pins = MutableStateFlow<List<String>>(emptyList())
    /** The full-screen player sets this while its panel, channel list or a menu covers the corner. */
    val pinsHidden = MutableStateFlow(false)
    const val MAX_PINS = 3

    /** Pins or unpins the game; true = it's pinned now. A fourth pin replaces the oldest. */
    fun togglePin(id: String): Boolean {
        val cur = pins.value
        return if (id in cur) {
            pins.value = cur - id
            false
        } else {
            pins.value = (cur + id).takeLast(MAX_PINS)
            true
        }
    }
}


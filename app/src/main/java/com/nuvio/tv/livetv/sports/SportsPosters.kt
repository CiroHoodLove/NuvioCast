package com.nuvio.tv.livetv.sports

import android.content.Context
import com.nuvio.tv.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Real event posters and fanart for the Sports page, from TheSportsDB's free v1 API. Used for the
 * events that have no two crests to draw (UFC, tennis, golf, racing, fight cards, shows). Each ESPN
 * event is matched to its TheSportsDB event by name and date ([PosterEngine]); what is found, and what
 * is not found, is kept in the app's cache, so a card asks the network at most once a week.
 * Nothing found means the card stays the drawn one.
 *
 * The API key is the one typed in Sports settings, else the build secret THESPORTSDB_API_KEY (written
 * into BuildConfig by Gradle, for a build of one's own). Only without either is the public demo key
 * "123" used. No key is ever part of the source.
 */
internal object SportsPosters {
    private const val DEMO_KEY = "123"
    private const val MAX_ENTRIES = 800
    private const val SAVE_DELAY_MS = 4_000L

    /** Games of two teams keep their crest card. Set to true to look for posters for them too. */
    private const val POSTERS_FOR_TEAM_GAMES = false

    /** The key the person typed in Sports settings (""= none). */
    @Volatile private var userKey = ""

    /**
     * The person's own key first, then the build secret THESPORTSDB_API_KEY (for a build of one's own),
     * and only then the shared public demo key, which is rate-limited for everyone.
     */
    private val apiKey: String
        get() = userKey.ifEmpty { BuildConfig.THESPORTSDB_API_KEY.trim().ifEmpty { DEMO_KEY } }

    /** The same key, for the logo lookups (see [SportsLogoResolver]). */
    fun apiKeyForLogos(): String = apiKey

    /** Called when Sports settings change. A different key starts the lookups afresh. */
    fun setUserKey(key: String) {
        val k = key.trim()
        if (k == userKey) return
        userKey = k
        pausedUntil = 0L
        engine?.reset()
    }

    /** After a "too many requests" answer nothing is asked for a while (a minute on the shared demo key, less on a personal one). */
    @Volatile private var pausedUntil = 0L

    private val ownKey: Boolean get() = apiKey != DEMO_KEY

    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Fetch today's and tomorrow's day lists for the main sports in the background, so the Sports
     * page's cards find their posters in the cache instead of queueing for the network one by one.
     */
    fun warm(context: Context) {
        if (paused) return
        val app = context.applicationContext
        bgScope.launch {
            runCatching {
                val e = engine(app)
                val today = System.currentTimeMillis()
                val days = listOf(PosterEngine.utcDay(today), PosterEngine.utcDay(today + PosterEngine.DAY_MS))
                e.warmDayLists(listOf("Fighting", "Motorsport", "Golf", "Tennis", "Soccer", "Rugby", "Cricket", "Basketball"), days)
            }
        }
    }

    /** True while a video plays (see MuiPlayer): background lookups wait, what is cached still shows. */
    @Volatile var paused = false

    @Volatile private var engine: PosterEngine? = null
    @Volatile private var store: DiskArtStore? = null

    /** Whether this event is one that gets a poster (not a two-crest game, unless asked for). */
    fun wants(ev: SportsEvent, league: League?): Boolean =
        POSTERS_FOR_TEAM_GAMES || league?.kind == LeagueKind.EVENT || ev.sides.size != 2

    /** What is already known for [ev], with no waiting: lets a card that was seen before draw straight away. */
    fun peek(ev: SportsEvent): EventArt? = store?.get(keyOf(ev))?.art?.takeIf { it.hasAny }

    /** The artwork for [ev], or null (none found, no network, or not an event that gets one). Safe to cancel. */
    suspend fun artFor(context: Context, ev: SportsEvent, league: League?): EventArt? {
        if (!wants(ev, league)) return null
        val e = engine(context.applicationContext)
        val sides = ev.ordered(league?.sport ?: Sport.OTHER)
        val two = sides.size == 2
        return e.artFor(
            PosterQuery(
                key = keyOf(ev),
                title = ev.title.takeIf { it.isNotBlank() },
                home = if (two) sides[0].team.name else null,
                away = if (two) sides[1].team.name else null,
                startMs = ev.startMs,
                sport = league?.sport?.let { tsdbSport(it) },
                multiDay = league?.kind == LeagueKind.EVENT || ev.sessions.isNotEmpty(),
                leagueName = league?.name,
                leagueFallback = league?.sport == Sport.FIGHTING, // tennis: no tour poster on a match card (it would flood every card)
            )
        )
    }

    private fun keyOf(ev: SportsEvent) = "${ev.leagueId}|${ev.id}"

    /** TheSportsDB's name for a sport; null where we are not sure (those events are found by name alone). */
    private fun tsdbSport(s: Sport): String? = when (s) {
        Sport.AMERICAN_FOOTBALL -> "American Football"
        Sport.BASKETBALL -> "Basketball"
        Sport.HOCKEY -> "Ice Hockey"
        Sport.BASEBALL -> "Baseball"
        Sport.FOOTBALL -> "Soccer"
        Sport.RUGBY -> "Rugby"
        Sport.FIGHTING, Sport.WRESTLING -> "Fighting"
        Sport.RACING -> "Motorsport"
        Sport.GOLF -> "Golf"
        Sport.TENNIS -> "Tennis"
        Sport.CRICKET -> "Cricket"
        Sport.DARTS -> "Darts"
        Sport.SNOOKER -> "Snooker"
        Sport.HANDBALL -> "Handball"
        Sport.VOLLEYBALL -> "Volleyball"
        else -> null
    }

    private suspend fun engine(app: Context): PosterEngine {
        engine?.let { return it }
        return withContext(Dispatchers.IO) {
            synchronized(this@SportsPosters) {
                engine ?: run {
                    val dir = SportsDiskCache.directory(app.filesDir, app.cacheDir)
                    val s = DiskArtStore(File(dir, "tsdb-art.json")).also { it.load() }
                    store = s
                    PosterEngine(
                        fetch = { path -> request(path) },
                        store = s,
                        ownKey = { ownKey },
                        lists = DiskListStore(File(dir, "tsdb-lists.json")).also { it.load() },
                        scope = bgScope,
                    ).also { engine = it }
                }
            }
        }
    }

    /** One call to the API; null when it failed (so the engine does not remember "none"). A network
     *  failure (a flaky route to TheSportsDB) is retried once before giving up. */
    private suspend fun request(path: String): List<TsdbEvent>? = withContext(Dispatchers.IO) {
        if (System.currentTimeMillis() < pausedUntil) return@withContext null
        // L3: every TSDB call rides the shared TsdbClient limiter (3s + jitter, 429/transient
        // retries inside the client), so poster lookups can never burst past the demo-key pace.
        when (val res = com.nuvio.tv.livetv.sports.load.SportsTsdbRuntime.client.getPath(path, apiKey)) {
            is com.nuvio.tv.livetv.sports.load.TsdbApiResult.Success -> parse(res.body)
            is com.nuvio.tv.livetv.sports.load.TsdbApiResult.RateLimited -> {
                pausedUntil = System.currentTimeMillis() + if (ownKey) 10_000L else 60_000L
                null
            }
            else -> null
        }
    }

    /** Day and league lists in one small JSON file, so a restart does not fetch them again. */
    private class DiskListStore(private val file: File) : ListStore {
        private val entries = LinkedHashMap<String, Pair<Long, List<TsdbEvent>>>()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var saving = false

        fun load() {
            try {
                if (!file.exists()) return
                val root = JSONObject(file.readText())
                val e = root.optJSONObject("e") ?: return
                for (k in e.keys()) {
                    val o = e.optJSONObject(k) ?: continue
                    val arr = o.optJSONArray("v") ?: continue
                    val events = ArrayList<TsdbEvent>(arr.length())
                    for (i in 0 until arr.length()) {
                        val v = arr.optJSONObject(i) ?: continue
                        fun text(n: String): String? = if (v.isNull(n)) null else v.optString(n).takeIf { it.isNotEmpty() && it != "null" }
                        events += TsdbEvent(
                            id = text("i") ?: continue,
                            name = text("n") ?: continue,
                            alt = text("a"),
                            dateMs = if (v.has("d")) v.optLong("d") else null,
                            art = EventArt(text("p"), text("t"), text("f"), text("b"), text("v")),
                        )
                    }
                    synchronized(this) { entries[k] = o.optLong("at") to events }
                }
            } catch (_: Exception) {
                // A damaged cache is only a cache: start empty.
            }
        }

        @Synchronized
        override fun get(key: String): Pair<Long, List<TsdbEvent>>? = entries[key]

        override fun put(key: String, at: Long, events: List<TsdbEvent>) {
            synchronized(this) {
                entries.remove(key)
                entries[key] = at to events
                while (entries.size > 80) entries.remove(entries.keys.first())
                if (saving) return
                saving = true
            }
            scope.launch { delay(SAVE_DELAY_MS); save() }
        }

        private fun save() {
            val snapshot: Map<String, Pair<Long, List<TsdbEvent>>>
            synchronized(this) {
                snapshot = LinkedHashMap(entries)
                saving = false
            }
            try {
                val e = JSONObject()
                for ((k, v) in snapshot) {
                    val arr = org.json.JSONArray()
                    for (ev in v.second) {
                        arr.put(JSONObject().apply {
                            put("i", ev.id)
                            put("n", ev.name)
                            ev.alt?.let { put("a", it) }
                            ev.dateMs?.let { put("d", it) }
                            ev.art.poster?.let { put("p", it) }
                            ev.art.thumb?.let { put("t", it) }
                            ev.art.fanart?.let { put("f", it) }
                            ev.art.banner?.let { put("b", it) }
                            ev.art.video?.let { put("v", it) }
                        })
                    }
                    e.put(k, JSONObject().put("at", v.first).put("v", arr))
                }
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(JSONObject().put("v", 1).put("e", e).toString())
                if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            } catch (_: Exception) {
                // Not being able to save the cache costs one more lookup next time, nothing else.
            }
        }
    }

    /** {"events": [...]} or {"events": null}. Anything else (an error page, an invalid-key message) is a failure, not "none". */
    internal fun parse(body: String): List<TsdbEvent>? {
        val root = try { JSONObject(body) } catch (_: Exception) { return null }
        // A real answer always carries one of these lists, even when it is null ("nothing found"). Without any of them it is
        // an error message (a bad key, a limit, a maintenance page): a failure, never "none".
        if (!root.has("events") && !root.has("leagues") && !root.has("countries")) return null
        // Events, or (the league list) leagues, which TheSportsDB's old league call files under "countries".
        val arr = root.optJSONArray("events") ?: root.optJSONArray("leagues") ?: root.optJSONArray("countries") ?: return emptyList()
        val out = ArrayList<TsdbEvent>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            fun text(name: String): String? =
                if (o.isNull(name)) null else o.optString(name).trim().takeIf { it.isNotEmpty() && it != "null" }
            if (text("idEvent") == null && text("idLeague") != null) {
                val lid = text("idLeague") ?: continue
                val lname = text("strLeague") ?: continue
                out += TsdbEvent(
                    id = "L$lid", name = lname, alt = text("strLeagueAlternate"), dateMs = null,
                    art = EventArt(
                        poster = text("strPoster")?.let { https(it) },
                        fanart = (text("strFanart1") ?: text("strFanart2") ?: text("strFanart3"))?.let { https(it) },
                        banner = text("strBanner")?.let { https(it) },
                    ),
                )
                continue
            }
            val id = text("idEvent") ?: continue
            val name = text("strEvent") ?: continue
            out += TsdbEvent(
                id = id,
                name = name,
                alt = text("strEventAlternate"),
                dateMs = PosterEngine.parseTime(text("strTimestamp"), text("dateEvent")),
                art = EventArt(
                    poster = text("strPoster")?.let { https(it) },
                    thumb = text("strThumb")?.let { https(it) },
                    fanart = text("strFanart")?.let { https(it) },
                    banner = text("strBanner")?.let { https(it) },
                    video = text("strVideo")?.let { https(it) },
                ),
            )
        }
        return out
    }

    /** Cleartext is blocked on Android; TheSportsDB's pictures are on https. */
    private fun https(url: String) = (if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url).replace("https://www.thesportsdb.com/images/", "https://r2.thesportsdb.com/images/")

    // ------------------------------------------------------------------ the cache file

    /** In memory while the app runs, in one small JSON file between runs; written a few seconds after a change. */
    private class DiskArtStore(private val file: File) : ArtStore {
        private val entries = LinkedHashMap<String, ArtStore.Entry>()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var saving = false

        fun load() {
            try {
                if (!file.exists()) return
                val root = JSONObject(file.readText())
                val e = root.optJSONObject("e") ?: return
                for (k in e.keys()) {
                    val o = e.optJSONObject(k) ?: continue
                    fun text(n: String): String? = if (o.isNull(n)) null else o.optString(n).takeIf { it.isNotEmpty() && it != "null" }
                    synchronized(this) {
                        entries[k] = ArtStore.Entry(
                            EventArt(text("p"), text("t"), text("f"), text("b"), text("v")),
                            o.optLong("at"),
                        )
                    }
                }
            } catch (_: Exception) {
                // A damaged cache is only a cache: start empty.
            }
        }

        @Synchronized
        // Least recently used goes first: a look moves the entry to the end of the order.
        override fun get(key: String): ArtStore.Entry? = entries.remove(key)?.also { entries[key] = it }

        override fun forgetMissing() {
            val schedule: Boolean
            synchronized(this) {
                entries.entries.removeAll { !it.value.art.hasAny }
                schedule = !saving
                if (schedule) saving = true
            }
            // The forgetting is written out too, or the old "none" answers would come back at the next start.
            if (schedule) scope.launch { delay(SAVE_DELAY_MS); save() }
        }

        override fun put(key: String, art: EventArt, at: Long) {
            synchronized(this) {
                entries.remove(key)
                entries[key] = ArtStore.Entry(art, at)
                while (entries.size > MAX_ENTRIES) entries.remove(entries.keys.first())
                if (saving) return
                saving = true
            }
            scope.launch {
                delay(SAVE_DELAY_MS)
                save()
            }
        }

        private fun save() {
            val snapshot: Map<String, ArtStore.Entry>
            synchronized(this) {
                snapshot = LinkedHashMap(entries)
                saving = false
            }
            try {
                val e = JSONObject()
                for ((k, v) in snapshot) {
                    e.put(k, JSONObject().apply {
                        put("at", v.at)
                        v.art.poster?.let { put("p", it) }
                        v.art.thumb?.let { put("t", it) }
                        v.art.fanart?.let { put("f", it) }
                        v.art.banner?.let { put("b", it) }
                        v.art.video?.let { put("v", it) }
                    })
                }
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(JSONObject().put("v", 1).put("e", e).toString())
                if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            } catch (_: Exception) {
                // Not being able to save the cache costs one more lookup next time, nothing else.
            }
        }
    }
}

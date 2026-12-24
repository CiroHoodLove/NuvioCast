package com.nuvio.tv.livetv.sports

import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.nuvio.tv.livetv.data.ForkHttp
import com.nuvio.tv.livetv.sports.load.CrestAttemptState
import com.nuvio.tv.livetv.sports.load.CrestFallback
import com.nuvio.tv.livetv.sports.load.CrestFetchOutcome
import com.nuvio.tv.livetv.sports.load.CrestProvider
import com.nuvio.tv.livetv.sports.load.CrestRequest
import com.nuvio.tv.livetv.sports.load.CrestRouter
import com.nuvio.tv.livetv.sports.load.CrestStatus
import com.nuvio.tv.livetv.sports.load.CrestStore
import com.nuvio.tv.livetv.sports.load.SportsIdentityRuntime
import com.nuvio.tv.livetv.sports.load.TeamCrest
import com.nuvio.tv.livetv.sports.load.TeamCrestResult
import com.nuvio.tv.livetv.sports.load.TeamIdentity
import com.nuvio.tv.livetv.sports.load.TeamKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.util.concurrent.TimeUnit

private val TSDB_IMAGE_HOST = Regex("^https?://www\\.thesportsdb\\.com/images/", RegexOption.IGNORE_CASE)
private val NORM_MARKS = Regex("\\p{M}+")
private val NORM_APOSTROPHES = Regex("['’]")
private val NORM_SEPARATORS = Regex("[^a-z0-9]+")

/*
 * One place that answers "which logo for this team?" (v8.4).
 *
 * Five providers, in this order when the choice is Automatic (the first that has a real logo wins):
 *   1. TheSportsDB       its search API gives a badge; a short table of checked badge URLs covers the teams the API
 *                        answers with nothing for (the badge files exist on its CDN regardless).
 *   2. footylogos        no scraping and no guessing: a bundled index (assets/footylogos-index.json, name to slug) gives the
 *                        slug and the 512 px PNG is loaded from footylogos.com, the SVG only if the PNG fails.
 *   3. football-logos    a website, not an API: a club's page embeds its logo URLs, and the file name carries a hash that
 *                        differs per size, so the URL is READ from the page, never built from the name. One club at a
 *                        time, cached; a club whose page can't be read is a miss.
 *   4. SportsDataverse   a CSV manifest on GitHub plus a CDN, keyed by ESPN team id. Downloaded once, boiled down to a
 *                        small index on disk, refreshed once a week.
 *   5. ESPN              the logo the feed already carries: the weakest (limited coverage, some outdated), so last.
 * A provider picked in Sports settings is tried FIRST; the others follow in the order above, so a miss never leaves
 * a black circle while another provider has the crest.
 *
 * Nothing is bundled: every logo stays on its own CDN. Every candidate is checked by what it really is (the bytes
 * decode to an image of a sensible size), never by HTTP status alone, because ESPN answers a missing logo with a
 * 1-byte body. Answers (hits and misses) are kept on disk with a time limit, so outdated badges refresh by themselves,
 * and are dropped when the provider choice changes.
 */
internal object SportsLogoResolver {
    enum class Provider(val id: String, val label: String) {
        TSDB("tsdb", "TheSportsDB"),
        FOOTYLOGOS("footylogos", "footylogos"),
        FOOTBALL_LOGOS("footballlogos", "football-logos"),
        SDV("sdv", "SportsDataverse"),
        ESPN("espn", "ESPN"),
    }

    class Hit(val url: String, val provider: Provider)

    /** Tri-state consumed by Compose so transient failures or playback pauses never flash a flag. */
    sealed class LogoState {
        object Resolving : LogoState()
        class Hit(val url: String) : LogoState()
        object ConfirmedMiss : LogoState()
    }

    private val AUTO_ORDER = listOf(Provider.TSDB, Provider.FOOTYLOGOS, Provider.FOOTBALL_LOGOS, Provider.SDV, Provider.ESPN)

    /** The order for a stored choice: the picked provider first, the rest in the automatic order. */
    fun orderFor(choice: String): List<Provider> {
        val first = AUTO_ORDER.firstOrNull { it.id == choice } ?: return AUTO_ORDER
        return listOf(first) + AUTO_ORDER.filter { it != first }
    }

    /** Bumped when the provider choice changes: composables that resolved a logo resolve it again. */
    var generation by mutableIntStateOf(0)
        private set

    private const val HIT_TTL_MS = 14L * 24 * 3_600_000
    /** A confirmed "no such logo" is remembered for a few hours only (it used to be two days, which kept a late-added crest away). */
    private const val MISS_TTL_MS = 6L * 3_600_000
    /** A network failure or timeout is retried after this, and is never written to disk. */
    private const val FAIL_RETRY_MS = 5L * 60_000
    /** On-screen (P0) demand may retry a failed lookup after this, inside the 8/min allowance. */
    private const val DEMAND_RETRY_MS = 30_000L
    private const val MANIFEST_TTL_MS = 7L * 24 * 3_600_000
    private const val MANIFEST_URL = "https://raw.githubusercontent.com/sportsdataverse/sdv-assets/main/manifest/marks.csv"
    private const val MIN_BYTES = 400
    private const val MAX_BYTES = 1_500_000

    private val http: OkHttpClient by lazy {
        ForkHttp.builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS).followRedirects(true).build()
    }

    // ------------------------------------------------------------------ memory + disk cache of answers

    private class Entry(val url: String?, val provider: String?, val at: Long)

    /** Least recently used answers go first; fewer are held on a small-heap TV. */
    private val memoryCap = if (Runtime.getRuntime().maxMemory() <= 192L * 1024 * 1024) 1_500 else 6_000
    private val memory = object : LinkedHashMap<String, Entry>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>): Boolean = size > memoryCap
    }
    private val lock = Any()
    private var loaded = false
    /** Last application context seen, so the ctx-less [retryAfterMs] overload can still key by identity. */
    @Volatile private var appCtx: Context? = null
    @Volatile private var dirty = false
    @Volatile private var lastSaveAt = 0L

    private fun cacheFile(ctx: Context) = File(ctx.cacheDir, "sports_logo_answers.json")

    private fun ensureLoaded(ctx: Context) = synchronized(lock) {
        appCtx = ctx.applicationContext
        if (loaded) return@synchronized
        loaded = true
        runCatching {
            val f = cacheFile(ctx)
            if (!f.exists()) return@runCatching
            val o = JSONObject(f.readText())
            val now = System.currentTimeMillis()
            for (k in o.keys()) {
                val e = o.getJSONObject(k)
                val at = e.optLong("at")
                val url = e.optString("url").takeIf { it.isNotBlank() }
                if (now - at < (if (url != null) HIT_TTL_MS else MISS_TTL_MS)) memory[k] = Entry(url, e.optString("p").takeIf { it.isNotBlank() }, at)
            }
        }
    }

    // ------------------------------------------------------------------ warm-up, off the main thread

    /**
     * True once the answer cache and the identity assets are read. Until then crests read as
     * [LogoState.Resolving]; composables that read this recompose when it turns true.
     */
    var isWarm by mutableStateOf(false)
        private set
    private val warmStarted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val warmScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /** Reads everything a crest lookup needs, once, on a background thread. */
    fun warm(ctx: Context) {
        if (isWarm || !warmStarted.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        warmScope.launch {
            runCatching { warmNow(app) }.onFailure { warmStarted.set(false) }
        }
    }

    private fun warmNow(app: Context) {
        ensureLoaded(app)
        topLogosIndex(app)
        SportsIdentityRuntime.seed(app)
        SportsIdentityRuntime.competitions(app)
        isWarm = true
    }

    private fun save(ctx: Context, force: Boolean = false) {
        if (!dirty) return
        val now = System.currentTimeMillis()
        if (!force && now - lastSaveAt < 1500) return
        lastSaveAt = now
        dirty = false
        runCatching {
            val o = JSONObject()
            synchronized(lock) {
                for ((k, e) in memory) o.put(k, JSONObject().put("url", e.url ?: "").put("p", e.provider ?: "").put("at", e.at))
            }
            cacheFile(ctx).writeText(o.toString())
        }
    }

    /** Frees the indexes that can be read again from disk (the answers are small and kept). */
    fun trim() {
        footyIndex = null
        footyKeyNames = null
    }

    /** The provider choice changed: forget the answers (they came from the old order) and tell the cards to ask again. */
    fun providerChanged() {
        synchronized(lock) { memory.clear(); dirty = false }
        failedUntil.clear()
        generation++
    }


    /** TheSportsDB serves its badge files from the r2 CDN host; the www host in API answers 404s. */
    private fun tsdbImage(url: String): String =
        url.replace(TSDB_IMAGE_HOST, "https://r2.thesportsdb.com/images/")

    /** Soccer (association football) team: catalog sport, ESPN soccer slug, or a tsdb football-index league. */
    private fun isSoccerTeam(t: TeamInfo): Boolean =
        SportsCatalog.league(t.leagueId)?.sport == Sport.FOOTBALL ||
            t.leagueId.startsWith("soccer/") || t.leagueId.startsWith("tsdb/")

    private fun cacheKey(ctx: Context, t: TeamInfo): String {
        // Identity-scoped (L1): national/unknown namespaces are versioned so answers cached
        // under the old league-flag gate (national-v4) never serve for a reclassified team.
        val identity = SportsIdentityRuntime.resolveTeam(ctx, t)
        val scope = when (identity.kind) {
            TeamKind.NATIONAL -> "national-v5"
            TeamKind.CLUB -> SportsLookPrefs.logoProvider + "-r2"
            TeamKind.UNKNOWN -> "unknown-v5"
        }
        return "$scope|${identity.key}|${t.leagueId}|${t.id}|${norm(t.name)}"
    }

    // ------------------------------------------------------------------ the public call

    /** Three lookups at once, so different teams resolve in parallel without hammering any one host. */
    private val gate = kotlinx.coroutines.sync.Semaphore(3)
    /** TheSportsDB's shared demo key allows about 30 requests a minute for everybody: searches are paced 2 s apart. */
    private const val TSDB_MIN_INTERVAL_MS = 2_000L
    private val tsdbPaceLock = Any()
    @Volatile private var lastTsdbAt = 0L

    /** Waits until the next TheSportsDB search may go out. IO threads only (callers are already off the main thread). */
    private fun paceTsdb() = synchronized(tsdbPaceLock) {
        val wait = lastTsdbAt + TSDB_MIN_INTERVAL_MS - System.currentTimeMillis()
        if (wait > 0) runCatching { Thread.sleep(wait) }
        lastTsdbAt = System.currentTimeMillis()
    }
    /** The same team asked for twice at the same moment is looked up once. */
    private val pending = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<Hit?>>()
    private class FailBackoff(val failedAtMs: Long, val untilMs: Long, val hard429: Boolean = false)

    /** Keys whose last lookup failed on the network: tried again after [FAIL_RETRY_MS] (or [DEMAND_RETRY_MS] on demand). Memory only. */
    private val failedUntil = java.util.concurrent.ConcurrentHashMap<String, FailBackoff>()
    @Volatile var paused = false

    /** The three ways one provider can answer. */
    private sealed class Answer {
        class Found(val url: String) : Answer()
        /** The provider answered and has nothing for this team. */
        object None : Answer()
        /** The provider could not be reached (network error, timeout, a 5xx): says nothing about the logo. */
        object Failed : Answer()
    }

    /**
     * The best logo for [team], trying CrestRouter/CrestIndex first (L1+L2), then the legacy
     * provider chain strictly inside the resolved TeamKind wall. Returns null if none has
     * one (the card then shows the crest the feed gave, or its letters as the very last resort).
     */
    /**
     * [demand] = the crest is on screen now (P0 visible): it resolves immediately,
     * outside every background-refresh budget. Demand requests get the visible byte
     * cap, may retry a throttled failure after 30 s (not the 5-minute background
     * backoff), and never wait on the refresh governor (2-minute quiet period /
     * 15-minute floor govern background cycles only, design P0 allowance 8/min).
     */
    suspend fun resolve(ctx: Context, team: TeamInfo, bypassPause: Boolean = false, demand: Boolean = false): Hit? {
        val app = ctx.applicationContext
        if (!isWarm) withContext(Dispatchers.IO) { warmNow(app) }
        val identity = SportsIdentityRuntime.resolveTeam(app, team)
        // UNKNOWN never gets a crest or a flag (invariant I8): no provider runs for it.
        if (identity.kind == TeamKind.UNKNOWN) return null

        // Register any free badge carried by the feed at EVENT_RESPONSE precedence.
        // ESPN feed marks are never registered for soccer NATIONAL identities: ESPN's
        // soccer national marks must never serve as match-card crests (user-set
        // 2026-12-18). Other sports' ESPN national logos are union/board crests and
        // stay wall-validated by CrestFetcher (kind + provider id must agree).
        val feedLogo = team.logo
        if (!feedLogo.isNullOrBlank()) {
            val src = if (feedLogo.contains("thesportsdb.com", ignoreCase = true)) {
                CrestProvider.TSDB
            } else {
                CrestProvider.ESPN
            }
            val soccerNational = identity.kind == TeamKind.NATIONAL && isSoccerTeam(team)
            if (src == CrestProvider.TSDB || !soccerNational) {
                SportsIdentityRuntime.registerEventBadge(app, team, feedLogo, src)
            }
        }

        // L2 fast path: a resolved crest in CrestIndex costs zero network (invariant I9).
        // The store load itself stays off the main thread (design section 8.2).
        withContext(Dispatchers.IO) { SportsIdentityRuntime.ensureStoreLoadedOffMain(app) }
        val display = TeamCrest.resolveForDisplay(identity, SportsIdentityRuntime.crestIndex)
        if (display is TeamCrestResult.ShowCrest) {
            val p = if (display.provider == CrestProvider.ESPN) Provider.ESPN else Provider.TSDB
            return Hit(display.url, p)
        }

        val key = cacheKey(app, team)
        val now = System.currentTimeMillis()
        synchronized(lock) { memory[key] }?.let { e ->
            if (now - e.at < (if (e.url != null) HIT_TTL_MS else MISS_TTL_MS)) {
                return e.url?.let { u -> Provider.values().firstOrNull { it.id == e.provider }?.let { Hit(u, it) } }
            }
        }
        failedUntil[key]?.let { backoff ->
            if (backoff.untilMs > now) {
                if (!demand || backoff.hard429) return null
                if (now - backoff.failedAtMs < DEMAND_RETRY_MS) return null
            }
        }
        // Background lookups wait while a video plays (see MuiPlayer): a card that is already cached is not affected.
        // Foreground reminders pass bypassPause = true so their 2 crests aren't stuck on skeleton for the dialog's life.
        if (paused && !bypassPause) return null
        val mine = kotlinx.coroutines.CompletableDeferred<Hit?>()
        val other = pending.putIfAbsent(key, mine)
        if (other != null) return other.await()
        try {
            // Single-GET CrestFetcher first when a free event/roster/seed URL exists.
            val fetched = withContext(Dispatchers.IO) {
                SportsIdentityRuntime.crestFetcher(app).fetch(
                    CrestRequest(identity = identity, isVisible = demand || bypassPause, isFollowed = false)
                )
            }
            when (fetched) {
                is CrestFetchOutcome.Downloaded -> {
                    val ref = fetched.ref
                    val p = if (ref.provider == CrestProvider.ESPN) Provider.ESPN else Provider.TSDB
                    val hit = ref.url?.let { Hit(it, p) }
                    if (hit != null) {
                        synchronized(lock) { memory[key] = Entry(hit.url, hit.provider.id, System.currentTimeMillis()) }
                        dirty = true
                        withContext(Dispatchers.IO) { save(app) }
                        mine.complete(hit)
                        return hit
                    }
                }
                is CrestFetchOutcome.CacheHit -> {
                    val ref = fetched.ref
                    val p = if (ref.provider == CrestProvider.ESPN) Provider.ESPN else Provider.TSDB
                    val hit = ref.url?.let { Hit(it, p) }
                    mine.complete(hit)
                    return hit
                }
                is CrestFetchOutcome.RetryableFailure -> {
                    // A retryable fetcher failure (throttle, policy cap, I/O) says nothing
                    // about the crest: fall through to the legacy provider chain, whose
                    // own byte check may still resolve it in this same demand cycle.
                    // Only a hard HTTP 429 short-circuits, to respect the shared key.
                    if (fetched.reason == "HTTP_429") {
                        val t = System.currentTimeMillis()
                        failedUntil[key] = FailBackoff(t, t + (fetched.retryAfterMs ?: FAIL_RETRY_MS), hard429 = true)
                        mine.complete(null)
                        return null
                    }
                }
                else -> Unit
            }

            val result = gate.withPermit { withContext(Dispatchers.IO) { lookup(app, team, identity) } }
            val hit = (result as? Hit)
            when {
                hit != null -> {
                    synchronized(lock) { memory[key] = Entry(hit.url, hit.provider.id, System.currentTimeMillis()) }
                    dirty = true
                }
                result === CONFIRMED_MISS -> {
                    // Record the definitive miss in CrestStore so CrestRouter may allow the
                    // NATIONAL flag fallback. Providers CrestFetcher already marked missed
                    // in this same resolve are not recorded twice (the 24h/3d/14d ladder
                    // counts miss cycles, not provider calls).
                    val plan = CrestRouter.plan(identity, CrestAttemptState.NONE)
                    val sig = CrestStore.candidateSignature(plan)
                    val attempt = SportsIdentityRuntime.crestIndex.get(identity.key)?.toAttemptState()
                        ?: CrestAttemptState.NONE
                    // One ladder step per resolve cycle (review M2): the first recordMiss
                    // in this loop advances the ladder; closing the remaining candidate
                    // of a two-candidate national only records its attempt.
                    var alreadyMissed = SportsIdentityRuntime.crestIndex.get(identity.key)?.status == CrestStatus.MISS
                    for (cand in plan.candidates) {
                        if (attempt.isCandidateDefinitivelyMissed(cand.provider)) continue
                        SportsIdentityRuntime.crestStore(app).recordMiss(
                            key = identity.key,
                            kind = identity.kind,
                            provider = cand.provider,
                            reason = "ALL_PROVIDERS_MISSED",
                            candidateSignature = sig,
                            advanceLadder = !alreadyMissed
                        )
                        alreadyMissed = true
                    }
                    synchronized(lock) { memory[key] = Entry(null, null, System.currentTimeMillis()) }
                    dirty = true
                }
                else -> {
                    val t = System.currentTimeMillis()
                    failedUntil[key] = FailBackoff(t, t + FAIL_RETRY_MS)
                }
            }
            withContext(Dispatchers.IO) { save(app) }
            mine.complete(hit)
            return hit
        } catch (e: Throwable) {
            mine.complete(null)
            throw e
        } finally {
            pending.remove(key)
        }
    }

    /**
     * Warms the answer cache for [teams] (the first screenful of cards) so crests are already
     * resolved when their cards compose. Only missing or stale answers are looked up, through
     * the same [gate] as on-demand lookups: no extra parallelism, no hardware cost beyond the
     * lookups the cards would have made anyway.
     */
    suspend fun prefetch(ctx: Context, teams: List<TeamInfo>) {
        if (paused || teams.isEmpty()) return
        val app = ctx.applicationContext
        if (!isWarm) withContext(Dispatchers.IO) { warmNow(app) }
        val now = System.currentTimeMillis()
        val missing = teams.distinctBy { it.key }.filter { t ->
            val key = cacheKey(app, t)
            val e = synchronized(lock) { memory[key] }
            val fresh = e != null && now - e.at < (if (e.url != null) HIT_TTL_MS else MISS_TTL_MS)
            !fresh && (failedUntil[key]?.untilMs ?: 0L) <= now
        }
        for (t in missing) {
            if (paused) return
            runCatching { resolve(app, t) }
        }
    }

    /**
     * Warms Coil's disk cache only for raw image URLs (league/design marks and Live TV channel logos).
     * Memory cache is disabled so background warming never allocates decoded bitmaps on the heap.
     */
    suspend fun prefetchUrls(ctx: Context, urls: List<String>, maxCount: Int = 60) {
        if (paused || urls.isEmpty() || maxCount <= 0) return
        val app = ctx.applicationContext
        val loader = coil3.SingletonImageLoader.get(app)
        val unique = urls.asSequence()
            .map { it.trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .distinct()
            .take(maxCount)
            .toList()
        for (url in unique) {
            if (paused) return
            runCatching {
                val req = coil3.request.ImageRequest.Builder(app)
                    .data(url)
                    .memoryCachePolicy(coil3.request.CachePolicy.DISABLED)
                    .diskCachePolicy(coil3.request.CachePolicy.ENABLED)
                    .build()
                loader.execute(req)
            }
        }
    }

    /** Marks "every provider answered, none has it" (a [Hit] is a hit; null is "at least one provider could not be reached"). */
    private val CONFIRMED_MISS = Any()

    private suspend fun lookup(ctx: Context, team: TeamInfo, identity: TeamIdentity): Any? {
        var anyFailed = false
        val plan = CrestRouter.plan(identity, CrestAttemptState.NONE)
        if (plan.kind == TeamKind.UNKNOWN) return CONFIRMED_MISS
        // National teams: crests only, never ESPN (user-set 2026-12-18). TheSportsDB first,
        // then footylogos, football-logos, SportsDataverse; when none has a crest the card
        // falls back to the flag (see MuiTeamLogo), not to ESPN's flag-style mark.
        // Design section 7.3: nationals never run runtime name search (searchteams).
        val order = if (plan.kind == TeamKind.NATIONAL) {
            listOf(Provider.TSDB, Provider.FOOTYLOGOS, Provider.FOOTBALL_LOGOS, Provider.SDV)
        } else {
            orderFor(SportsLookPrefs.logoProvider)
        }
        for (p in order) {
            val answer = runCatching {
                when (p) {
                    Provider.TSDB -> {
                        if (plan.kind == TeamKind.NATIONAL) {
                            // Seed/event/roster badge only; never searchteams for nationals.
                            // The registry record must agree on kind (hard wall, section 7.3).
                            val seeded = SportsIdentityRuntime.urlRegistry.get(identity.key, CrestProvider.TSDB)
                                ?.takeIf { it.record.kind == identity.kind }?.url
                                ?: team.logo?.takeIf { it.contains("thesportsdb.com") }?.let(::tsdbImage)
                            if (seeded != null) Answer.Found(seeded) else Answer.None
                        } else {
                            fromTsdb(team, identity)
                        }
                    }
                    Provider.FOOTYLOGOS -> fromFootylogos(ctx, team, identity)
                    Provider.FOOTBALL_LOGOS -> fromFootballLogos(team, identity)
                    Provider.SDV -> fromSdv(ctx, team, identity)
                    Provider.ESPN -> if (team.logo.isNullOrBlank()) Answer.None else Answer.Found(team.logo)
                }
            }.getOrDefault(Answer.Failed)
            when (answer) {
                is Answer.Found -> when (check(answer.url)) {
                    1 -> return Hit(answer.url, p)
                    -1 -> anyFailed = true
                    else -> {}
                }
                Answer.Failed -> anyFailed = true
                Answer.None -> {}
            }
        }
        return if (anyFailed) null else CONFIRMED_MISS
    }

    // ------------------------------------------------------------------ checking a candidate by its bytes

    /**
     * 1 when [url] really is an image of a sensible size, 0 when it is not (a 404, a 1-byte body, a page of text), -1 when
     * it could not be reached at all (network error, timeout, 5xx). Never trusts the status code alone.
     */
    private fun check(url: String): Int = try {
        http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
            when {
                r.code >= 500 || r.code == 429 -> -1
                !r.isSuccessful -> 0
                else -> {
                    val body = r.body ?: return@use 0
                    val len = body.contentLength()
                    if (len in 0 until MIN_BYTES) return@use 0
                    if (len > MAX_BYTES) return@use -1
                    val bytes = body.source().let { src -> src.request(MAX_BYTES.toLong() + 1); src.buffer.snapshot().toByteArray() }
                    if (bytes.size < MIN_BYTES) return@use 0
                    if (bytes.size > MAX_BYTES) return@use -1
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                    // An SVG does not decode here: it is accepted when it starts like one and is big enough to be a drawing.
                    val svg = o.outWidth <= 0 && String(bytes, 0, minOf(bytes.size, 400)).let { it.contains("<svg", true) }
                    if (svg || (o.outWidth >= 24 && o.outHeight >= 24)) 1 else 0
                }
            }
        }
    } catch (_: java.io.IOException) { -1 } catch (_: RuntimeException) { -1 }

    private const val UA = "NuvioTV-Sports/1.0"

    /** (status, body): status -1 when the host could not be reached. */
    private fun get(url: String): Pair<Int, String?> = try {
        http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
            r.code to (if (r.isSuccessful) r.body?.string() else null)
        }
    } catch (_: java.io.IOException) { -1 to null } catch (_: RuntimeException) { -1 to null }

    private fun answerOf(status: Int, found: String?): Answer = when {
        found != null -> Answer.Found(found)
        status == -1 || status >= 500 || status == 429 -> Answer.Failed
        else -> Answer.None
    }

    // ------------------------------------------------------------------ names & scored club matching

    private fun norm(s: String): String {
        val folded = s.lowercase()
            .replace("ø", "o").replace("æ", "ae").replace("œ", "oe")
            .replace("ß", "ss").replace("ł", "l").replace("đ", "d").replace("ı", "i")
        return Normalizer.normalize(folded, Normalizer.Form.NFD)
            .replace(NORM_MARKS, "")
            .replace(NORM_APOSTROPHES, "")
            .replace(NORM_SEPARATORS, " ")
            .trim()
    }

    private fun slug(s: String) = norm(s).replace(' ', '-')

    /** Canonical abbreviation -> primary multi-word expansion (used bidirectionally). */
    private val ABBR_TO_EXPANSION: Map<String, List<String>> = mapOf(
        "cs" to listOf("club", "sportif"),
        "tp" to listOf("tout", "puissant"),
        "css" to listOf("club", "sportif", "sfaxien"),
        "usm" to listOf("union", "sportive", "medina"),
        "usma" to listOf("union", "sportive", "medina", "alger"),
        "us" to listOf("union", "sportive"),
        "js" to listOf("jeunesse", "sportive"),
        "jsk" to listOf("jeunesse", "sportive", "kabylie"),
        "cr" to listOf("chabab", "riadhi"),
        "crb" to listOf("chabab", "riadhi", "belouizdad"),
        "mc" to listOf("mouloudia", "club"),
        "mca" to listOf("mouloudia", "club", "alger"),
        "es" to listOf("entente", "sportive"),
        "ess" to listOf("entente", "sportive", "setif"),
        "est" to listOf("esperance", "sportive", "tunis"),
        "ca" to listOf("club", "africain"),
        "as" to listOf("association", "sportive"),
        "fc" to listOf("football", "club"),
        "sc" to listOf("sporting", "club"),
        "fk" to listOf("fotballklubb"),
        "sk" to listOf("sportklub"),
        "bk" to listOf("boldklub"),
        "if" to listOf("idrottsforening"),
        "sv" to listOf("sportverein"),
        "cd" to listOf("club", "deportivo"),
        "ac" to listOf("associazione", "calcio"),
        "afc" to listOf("association", "football", "club"),
        "ssc" to listOf("societa", "sportiva", "calcio"),
        "rc" to listOf("racing", "club"),
        "rcd" to listOf("club", "deportivo"),
        "ud" to listOf("union", "deportiva"),
        "sd" to listOf("sociedad", "deportiva"),
        "cf" to listOf("club", "de", "futbol"),
        "sl" to listOf("sport", "lisboa"),
        "ogc" to listOf("olympique", "gymnaste", "club"),
        "psg" to listOf("paris", "saint", "germain"),
        "rb" to listOf("rasenballsport"),
        "vfb" to listOf("verein", "fur", "bewegungsspiele"),
        "vfl" to listOf("verein", "fur", "leibesubungen"),
        "tsv" to listOf("turn", "und", "sportverein"),
        "tsg" to listOf("turn", "und", "sportgemeinschaft"),
        "nk" to listOf("nogometni", "klub"),
        "gnk" to listOf("gradanski", "nogometni", "klub"),
        "hnk" to listOf("hrvatski", "nogometni", "klub"),
        "pfc" to listOf("professional", "football", "club"),
        "cska" to listOf("central", "sports", "club", "of", "the", "army"),
    )

    /** Additional multi-word phrase variants -> canonical abbreviation for reverse contraction. */
    private val PHRASE_TO_ABBR: List<Pair<List<String>, String>> = buildList {
        ABBR_TO_EXPANSION.forEach { (abbr, phrase) -> add(phrase to abbr) }
        add(listOf("club", "sportive") to "cs")
        add(listOf("club", "sportivo") to "cs")
        add(listOf("clube", "sportivo") to "cs")
        add(listOf("union", "sportive", "musulmane") to "usm")
        add(listOf("unione", "sportiva") to "us")
        add(listOf("esperance", "sportive") to "es")
        add(listOf("etoile", "sportive") to "es")
        add(listOf("club", "atletico") to "ca")
        add(listOf("clube", "atletico") to "ca")
        add(listOf("associazione", "sportiva") to "as")
        add(listOf("futbol", "club") to "fc")
        add(listOf("futebol", "clube") to "fc")
        add(listOf("fussball", "club") to "fc")
        add(listOf("sport", "club") to "sc")
        add(listOf("sports", "club") to "sc")
        add(listOf("sport", "clube") to "sc")
        add(listOf("fotbollsklubb") to "fk")
        add(listOf("fudbalski", "klub") to "fk")
        add(listOf("sport", "klub") to "sk")
        add(listOf("bollklubb") to "bk")
        add(listOf("idrettsforening") to "if")
        add(listOf("clube", "desportivo") to "cd")
        add(listOf("athletic", "club") to "ac")
        add(listOf("athletic", "football", "club") to "afc")
        
        add(listOf("club", "futbol") to "cf")
        add(listOf("red", "bull") to "rb")
    }.sortedByDescending { it.first.size }

    /**
     * Club-prefix / suffix acronyms: treated as low-weight boilerplate when only one name carries an acronym
     * (e.g. "AS Roma" vs "Roma", "Arsenal" vs "Arsenal FC"), but as distinctive identity tokens when both
     * names carry acronyms (e.g. "USM Alger" vs "MC Alger", "CS Sfaxien" vs "ES Sfaxien").
     */
    private val CLUB_ACRONYMS = setOf(
        "fc", "sc", "cf", "ac", "afc", "cd", "ca", "fk", "sk", "bk", "if", "sv", "ssc", "as", "us", "cs",
        "usm", "usma", "usmh", "usmb", "usmk", "js", "jsk", "jsm", "jss", "cr", "crb", "mc", "mca", "mco",
        "es", "ess", "est", "esm", "css", "csc", "cab", "aso", "asm", "ir", "irt", "mo", "wa", "wac",
        "rc", "rcd", "rca", "rck", "rs", "rsb", "oc", "ocs", "na", "nahd", "nc", "mb",
        "far", "mas", "fus", "husa", "dhj", "mat", "kacm",
        "ud", "sd", "sl", "nk", "gnk", "hnk", "pfc", "cska",
        "rb", "vfb", "vfl", "tsv", "tsg", "ogc", "ss", "aj", "losc", "sm", "fsv", "spvgg",
        "psv", "az", "nec", "nac", "rkc", "ado", "krc", "kaa", "kv", "rsc", "usg", "bvb", "gd", "ad",
    )

    /** Generic boilerplate tokens given low weight compared to distinctive club/city names. */
    private val GENERIC_TOKENS = setOf(
        "club", "clube", "clubs", "klub", "klubb",
        "associacao", "association", "asociacion", "associazione",
        "football", "futbol", "futebol", "calcio", "fotball", "fotboll", "fussball",
        "sport", "sports", "sporting", "sportif", "sportive", "sportivo", "sportiva",
        "athletic", "atletica", "athletique",
        "utd", "wanderers", "villa",
        "olympique", "olympic", "olympiakos", "dynamo", "dinamo", "lokomotiv", "spartak",
        "union", "unione", "jeunesse", "chabab", "riadhi", "mouloudia", "entente", "esperance", "etoile",
        "deportivo", "desportivo", "deportiva", "sociedad", "societa", "verein",
        "de", "da", "do", "dos", "das", "del", "di", "du", "des", "la", "le", "les", "el", "al", "of", "the", "and", "und", "fur",
        "saint", "st", "san", "sankt", "ii", "b", "u23", "u21", "u19", "women", "feminine", "femenino",
    )

    private fun rawTokens(s: String): List<String> = norm(s).split(' ').filter { it.isNotEmpty() }

    /** Expands known abbreviations in [tokens] into their full words (e.g. `cs sfaxien` -> `club sportif sfaxien`). */
    private fun expandTokens(tokens: List<String>): List<String> {
        if (tokens.isEmpty()) return tokens
        val out = ArrayList<String>(tokens.size + 3)
        for (t in tokens) {
            val exp = ABBR_TO_EXPANSION[t]
            if (exp != null) out.addAll(exp) else out.add(t)
        }
        return out
    }

    /** Contracts known multi-word phrases in [tokens] into their canonical abbreviation (e.g. `club sportif sfaxien` -> `cs sfaxien`). */
    private fun contractTokens(tokens: List<String>): List<String> {
        if (tokens.size < 2) return tokens
        val out = ArrayList<String>(tokens.size)
        var i = 0
        while (i < tokens.size) {
            var matched = false
            for ((phrase, abbr) in PHRASE_TO_ABBR) {
                val len = phrase.size
                if (i + len <= tokens.size && tokens.subList(i, i + len) == phrase) {
                    out.add(abbr)
                    i += len
                    matched = true
                    break
                }
            }
            if (!matched) {
                out.add(tokens[i])
                i++
            }
        }
        return out
    }

    /** All normalized token representations (raw, expanded, contracted) for a name string. */
    private fun nameRepresentations(name: String): List<List<String>> {
        val raw = rawTokens(name)
        if (raw.isEmpty()) return emptyList()
        return listOf(raw, expandTokens(raw), contractTokens(raw)).distinct()
    }

    /** Meaningful distinctive words (generic prefixes/suffixes stripped, abbreviations expanded first). */
    private fun tokens(name: String): List<String> =
        expandTokens(rawTokens(name)).filter { it.isNotEmpty() && it !in GENERIC_TOKENS && it !in CLUB_ACRONYMS }

    /** Expected country keywords from an ESPN leagueId (e.g. `soccer/tun.1` -> `tunisia`). */
    private val LEAGUE_COUNTRIES: Map<String, Set<String>> = mapOf(
        "eng" to setOf("england", "united kingdom", "uk"),
        "esp" to setOf("spain"),
        "ita" to setOf("italy"),
        "ger" to setOf("germany"),
        "fra" to setOf("france"),
        "ned" to setOf("netherlands"),
        "por" to setOf("portugal"),
        "bel" to setOf("belgium"),
        "tur" to setOf("turkey"),
        "sco" to setOf("scotland", "united kingdom", "uk"),
        "gre" to setOf("greece"),
        "aut" to setOf("austria"),
        "den" to setOf("denmark"),
        "swe" to setOf("sweden"),
        "nor" to setOf("norway"),
        "sui" to setOf("switzerland"),
        "pol" to setOf("poland"),
        "rus" to setOf("russia"),
        "ukr" to setOf("ukraine"),
        "cro" to setOf("croatia"),
        "srb" to setOf("serbia"),
        "bra" to setOf("brazil"),
        "arg" to setOf("argentina"),
        "mex" to setOf("mexico"),
        "usa" to setOf("united states", "usa"),
        "can" to setOf("canada"),
        "alg" to setOf("algeria"),
        "tun" to setOf("tunisia"),
        "mar" to setOf("morocco"),
        "egy" to setOf("egypt"),
        "rsa" to setOf("south africa"),
        "nga" to setOf("nigeria"),
        "gha" to setOf("ghana"),
        "sen" to setOf("senegal"),
        "civ" to setOf("ivory coast", "cote d ivoire"),
        "cmr" to setOf("cameroon"),
        "cod" to setOf("dr congo", "congo dr"),
        "tan" to setOf("tanzania"),
        "sud" to setOf("sudan"),
        "lby" to setOf("libya"),
        "ksa" to setOf("saudi arabia"),
        "uae" to setOf("united arab emirates"),
        "qat" to setOf("qatar"),
        "jpn" to setOf("japan"),
        "kor" to setOf("south korea", "korea republic"),
        "aus" to setOf("australia"),
    )

    private val CONTINENTAL_CODES = setOf("uefa", "caf", "conmebol", "concacaf", "afc", "ofc", "fifa")

    private const val MATCH_THRESHOLD = 0.78

    // Rule ranks map to scores 0.03-0.04 apart (see scoreClubMatch), so the
    // margin only has to separate "a stronger rule fired" from "two candidates
    // tied on the same rule" (a tie stays a miss: a wrong crest is worse).
    private const val MARGIN_THRESHOLD = 0.02

    /**
     * Scores [team] against a candidate club name (and optional alternate names, sport, country, short code).
     * The name decision is [TeamLogoMatcher]'s (rule-based, nationals and clubs
     * in separate universes); its rank maps to a score in [0.0, 1.0] so every
     * accepted rule clears [MATCH_THRESHOLD] and stronger rules outrank weaker
     * ones. The country/short-code context delta then applies as a tiebreak.
     */
    internal fun scoreClubMatch(
        team: TeamInfo,
        candidateName: String,
        candidateAlt: String = "",
        candidateSport: String = "",
        candidateCountry: String = "",
        candidateShort: String = "",
        resolvedKind: TeamKind? = null,
    ): Double {
        if (candidateSport.isNotBlank() && !tsdbSportMatches(team.leagueId, candidateSport)) return 0.0

        val candNames = buildList {
            if (candidateName.isNotBlank()) add(candidateName)
            if (candidateAlt.isNotBlank()) {
                candidateAlt.split(',', ';', '/').map { it.trim() }.filter { it.isNotEmpty() }.forEach { add(it) }
            }
        }
        if (candNames.isEmpty()) return 0.0

        // The matcher universe comes from the resolved identity (L1), never from the
        // fixture league's national flag: a national team in a tsdb/<id> league is
        // still scored as a national, and a club in a national competition as a club.
        val universe = when (resolvedKind) {
            TeamKind.NATIONAL -> TeamLogoMatcher.Universe.NATIONAL
            else -> TeamLogoMatcher.Universe.CLUB
        }
        val decision = TeamLogoMatcher.decide(universe, listOf(team.fullName, team.name), candNames)
        if (!decision.accepted) return 0.0
        val base = when (decision.rank) {
            100 -> 1.00
            95 -> 0.97
            90 -> 0.94
            85 -> 0.91
            75 -> 0.85
            70 -> 0.81
            else -> 0.0
        }
        if (base <= 0.0) return 0.0

        // Context tiebreak: country / league family & short code.
        var delta = 0.0
        val leagueCode = team.leagueId.substringAfter('/', "").substringBefore('.').lowercase()
        val expectedCountries = LEAGUE_COUNTRIES[leagueCode]
        val candCountryNorm = norm(candidateCountry)
        if (expectedCountries != null && candCountryNorm.isNotBlank()) {
            delta += if (candCountryNorm in expectedCountries) 0.05 else -0.12
        } else if (leagueCode in CONTINENTAL_CODES && candCountryNorm.isNotBlank()) {
            delta += 0.02
        }
        if (!team.location.isNullOrBlank() && candCountryNorm.isNotBlank()) {
            val loc = norm(team.location)
            if (loc == candCountryNorm || loc in candNames.map { norm(it) }) delta += 0.03
        }
        if (team.abbr.isNotBlank() && candidateShort.isNotBlank() && norm(team.abbr) == norm(candidateShort)) {
            delta += 0.03
        }

        return (base + delta).coerceIn(0.0, 1.0)
    }

    /** True when [team] matches [key] under [TeamLogoMatcher]'s rules (nationals: exact/alias only, never a club key). */
    private fun nameMatches(team: TeamInfo, key: String, resolvedKind: TeamKind? = null): Boolean {
        val universe = when (resolvedKind) {
            TeamKind.NATIONAL -> TeamLogoMatcher.Universe.NATIONAL
            else -> TeamLogoMatcher.Universe.CLUB
        }
        return TeamLogoMatcher.decide(universe, listOf(team.fullName, team.name), listOf(key)).accepted
    }

    // ------------------------------------------------------------------ 1. TheSportsDB

    /**
     * Badges checked by hand for teams the search API answers with nothing for. The files exist on the CDN.
     * (Keyed by the team's meaningful words; see [nameMatches].)
     */
    private val TSDB_DIRECT = mapOf(
        "Georgia" to "https://r2.thesportsdb.com/images/media/team/badge/bhwotj1654205067.png",
        "Jordan" to "https://r2.thesportsdb.com/images/media/team/badge/59fo2s1742100034.png",
        "black bulls" to "https://r2.thesportsdb.com/images/media/team/badge/jrrbkt1732237858.png",
        "usm alger" to "https://r2.thesportsdb.com/images/media/team/badge/8tf8my1776275531.png",
    )

    /** TheSportsDB's name for the sport of a league id ("soccer/..." is Soccer, "basketball/nba" is Basketball, "football/nfl" is American Football...). */
    private fun tsdbSportMatches(leagueId: String, sport: String): Boolean {
        val prefix = leagueId.substringBefore('/')
        val want = when (prefix) {
            "soccer" -> "Soccer"; "basketball" -> "Basketball"; "football" -> "American Football"; "hockey" -> "Ice Hockey"
            "baseball" -> "Baseball"; "rugby", "rugby-league" -> "Rugby"; "cricket" -> "Cricket"; "volleyball" -> "Volleyball"
            "lacrosse" -> "Lacrosse"; "australian-football" -> "Australian Football"; else -> return true
        }
        return sport.equals(want, true) || sport.startsWith(want, true)
    }

    /** Generates deduplicated search variants: full name, abbreviation-contracted/expanded forms, distinctive tokens, short name. */
    private fun tsdbSearchVariants(team: TeamInfo): List<String> {
        val out = LinkedHashSet<String>()
        fun addVariant(s: String) {
            val clean = s.trim()
            if (clean.length >= 2) out.add(clean)
        }
        val primary = team.fullName.ifBlank { team.name }
        addVariant(primary)

        // Abbreviation-contracted and expanded forms (e.g. "Club Sportif Sfaxien" <-> "CS Sfaxien").
        for (source in listOf(team.fullName, team.name)) {
            val raw = rawTokens(source)
            if (raw.isEmpty()) continue
            val contracted = contractTokens(raw).joinToString(" ")
            val expanded = expandTokens(raw).joinToString(" ")
            if (contracted != norm(source)) addVariant(contracted)
            if (expanded != norm(source)) addVariant(expanded)
        }

        // Distinctive tokens only (e.g. "Sfaxien" from "Club Sportif Sfaxien").
        val distinctive = tokens(primary).ifEmpty { tokens(team.name) }
        if (distinctive.isNotEmpty()) {
            val distQuery = distinctive.joinToString(" ")
            if (distQuery.length >= 4) addVariant(distQuery)
        }

        if (team.name.isNotBlank()) addVariant(team.name)
        return out.toList().take(3)
    }

    private fun fromTsdb(team: TeamInfo, identity: TeamIdentity): Answer {
        // A badge the team already carries from TheSportsDB (tsdb leagues) needs no search.
        // Clubs only: nationals never reach searchteams (see lookup, design section 7.3).
        team.logo?.takeIf { it.contains("thesportsdb.com") }?.let { return Answer.Found(tsdbImage(it)) }
        TSDB_DIRECT.entries.firstOrNull { nameMatches(team, it.key, identity.kind) }?.let { return Answer.Found(it.value) }
        val apiKey = SportsPosters.apiKeyForLogos()
        val variants = tsdbSearchVariants(team)
        if (variants.isEmpty()) return Answer.None

        // Candidate id -> (score, badgeUrl)
        val candidates = LinkedHashMap<String, Pair<Double, String>>()
        var anyFailed = false
        var anySucceeded = false

        for (query in variants) {
            paceTsdb()
            val (status, body) = get(
                "https://www.thesportsdb.com/api/v1/json/$apiKey/searchteams.php?t=" +
                    java.net.URLEncoder.encode(query, "UTF-8")
            )
            if (body == null) {
                if (status == -1 || status >= 500 || status == 429) anyFailed = true
                continue
            }
            anySucceeded = true
            val teams = runCatching { JSONObject(body).optJSONArray("teams") }.getOrNull()
            if (teams != null) {
                for (i in 0 until teams.length()) {
                    val t = teams.optJSONObject(i) ?: continue
                    val sport = t.optString("strSport")
                    if (!tsdbSportMatches(team.leagueId, sport)) continue
                    val badge = tsdbImage(t.optString("strBadge")).takeIf { it.isNotBlank() } ?: continue
                    val name = t.optString("strTeam")
                    val alt = t.optString("strTeamAlternate")
                    val country = t.optString("strCountry")
                    val shortName = t.optString("strTeamShort")
                    val cid = t.optString("idTeam").ifBlank { norm(name) + "|" + badge }
                    val score = scoreClubMatch(team, name, alt, sport, country, shortName, resolvedKind = identity.kind)
                    val prev = candidates[cid]
                    if (prev == null || score > prev.first) candidates[cid] = score to badge
                }
            }
            // Stop issuing extra search variants if we already have a clear, high-margin match.
            val ranked = candidates.values.sortedByDescending { it.first }
            val top = ranked.firstOrNull()
            val runnerUp = ranked.getOrNull(1)
            if (top != null && top.first >= 0.90 && (runnerUp == null || top.first - runnerUp.first >= MARGIN_THRESHOLD)) {
                return Answer.Found(top.second)
            }
        }

        val ranked = candidates.values.sortedByDescending { it.first }
        val best = ranked.firstOrNull()
        val second = ranked.getOrNull(1)
        if (best != null && best.first >= MATCH_THRESHOLD && (second == null || best.first - second.first >= MARGIN_THRESHOLD)) {
            return Answer.Found(best.second)
        }
        return if (anyFailed) Answer.Failed else Answer.None
    }

    // ------------------------------------------------------------------ 2. footylogos (a bundled index, no scraping)

    /**
     * assets/footylogos-index.json: footylogos.com's own slugs, one per club or competition (the {"clubs": {...}} object form
     * still loads); replaceable by a newer copy in the app's files. The slug is never guessed on the TV: a name that is not
     * in the index is a miss.
     */
    private class FootyIndex(val clubs: Map<String, String>, val competitions: Map<String, String>)

    @Volatile private var footyIndex: FootyIndex? = null

    /**
     * The bundled index (assets/footylogos-index.json) is a list of footylogos.com's own slugs; a slug is its name in words
     * ("1-fc-koln" is "1 fc koln"), so the name is read from the slug. The older {"clubs": {...}} object form still loads.
     * A newer copy in the app's files folder wins over the bundled one.
     */
    private fun footy(ctx: Context): FootyIndex = footyIndex ?: synchronized(this) {
        footyIndex ?: run {
            val text = runCatching { File(ctx.filesDir, "footylogos-index.json").takeIf { it.exists() }?.readText() }.getOrNull()
                ?: runCatching { ctx.assets.open("footylogos-index.json").bufferedReader().use { it.readText() } }.getOrNull()
            val all = HashMap<String, String>()
            runCatching {
                val t = (text ?: "[]").trimStart()
                if (t.startsWith("[")) {
                    val arr = org.json.JSONArray(t)
                    for (i in 0 until arr.length()) { val slug = arr.optString(i); if (slug.isNotBlank()) all.putIfAbsent(norm(slug.replace('-', ' ')), slug) }
                } else {
                    val root = JSONObject(t)
                    for (n in listOf("clubs", "competitions")) root.optJSONObject(n)?.let { o -> for (k in o.keys()) all.putIfAbsent(k, o.optString(k)) }
                }
            }
            FootyIndex(all, all).also { footyIndex = it }
        }
    }

    /** A competition's footylogos logo: its SVG (the PNG download answers 404 for leagues and competitions). */
    private fun footyCompetitionUrl(slug: String) = "https://assets.footylogos.com/logos/$slug/$slug-logo-footylogos.svg"

    private fun footyUrl(slug: String) = "https://www.footylogos.com/dls/logo/rgba-v1/$slug.png"

    /**
     * A team's footylogos slug from its name, or null when the name is not in the bundled index.
     * The slug is never guessed: a name that is not in the index is a miss.
     */
    internal fun footySlug(ctx: Context, team: TeamInfo, resolvedKind: TeamKind? = null): String? {
        val idx = footy(ctx).clubs
        for (candidate in listOf(team.fullName, team.name)) {
            if (candidate.isBlank()) continue
            idx[norm(candidate)]?.let { return it }
            for (rep in nameRepresentations(candidate)) {
                idx[rep.joinToString(" ")]?.let { return it }
            }
        }
        val keys = footyKeyNames ?: synchronized(this) {
            footyKeyNames ?: idx.entries.map { it.key to it.value }.also { footyKeyNames = it }
        }
        // One rule-based pass over the index: the strongest accepted rule wins;
        // two different slugs tied on the same rule is ambiguous, so it misses
        // rather than guess (a wrong crest is worse than none).
        val universe = when (resolvedKind) {
            TeamKind.NATIONAL -> TeamLogoMatcher.Universe.NATIONAL
            else -> TeamLogoMatcher.Universe.CLUB
        }
        val teamNames = listOf(team.fullName, team.name)
        var bestSlug: String? = null
        var bestRank = 0
        var tied = false
        for ((keyName, slugVal) in keys) {
            val d = TeamLogoMatcher.decide(universe, teamNames, listOf(keyName))
            if (!d.accepted) continue
            if (d.rank > bestRank) {
                bestRank = d.rank
                bestSlug = slugVal
                tied = false
            } else if (d.rank == bestRank && slugVal != bestSlug) {
                tied = true
            }
        }
        return if (!tied) bestSlug else null
    }

    @Volatile private var footyKeyNames: List<Pair<String, String>>? = null

    private fun fromFootylogos(ctx: Context, team: TeamInfo, identity: TeamIdentity): Answer {
        val slugFound = footySlug(ctx, team, identity.kind) ?: return Answer.None
        val png = footyUrl(slugFound)
        // The 512 px PNG first; the SVG only if the PNG fails.
        return when (check(png)) {
            1 -> Answer.Found(png)
            -1 -> Answer.Failed
            else -> Answer.Found("https://www.footylogos.com/dls/logo/svg/$slugFound.svg")
        }
    }

    // ------------------------------------------------------------------ 3. football-logos

    /** Clubs whose page address and logo were checked by hand. */
    private val FL_DIRECT = mapOf(
        "usm alger" to "https://assets.football-logos.cc/logos/algeria/512x512/usm-alger.8fa7f7e1.png",
    )

    /** The site groups clubs by country; the league id of the game says which. */
    private val FL_COUNTRY = mapOf(
        "eng" to "england", "esp" to "spain", "ita" to "italy", "ger" to "germany", "fra" to "france",
        "ned" to "netherlands", "por" to "portugal", "bel" to "belgium", "tur" to "turkey", "sco" to "scotland",
        "gre" to "greece", "aut" to "austria", "den" to "denmark", "swe" to "sweden", "nor" to "norway",
        "bra" to "brazil", "arg" to "argentina", "mex" to "mexico", "usa" to "united-states", "alg" to "algeria",
        "mar" to "morocco", "rsa" to "south-africa", "ksa" to "saudi-arabia", "tun" to "tunisia", "egy" to "egypt",
    )

    private val FL_URL = Regex("""https://assets\.football-logos\.cc/logos/[a-z0-9-]+/(\d+)x\1/[a-z0-9-]+\.[0-9a-f]{8}\.png""")

    private fun fromFootballLogos(team: TeamInfo, identity: TeamIdentity): Answer {
        FL_DIRECT.entries.firstOrNull { nameMatches(team, it.key, identity.kind) }?.let { return Answer.Found(it.value) }
        val code = team.leagueId.substringAfter('/', "").substringBefore('.')
        val country = FL_COUNTRY[code] ?: return Answer.None
        val slugs = buildList {
            for (cand in listOf(team.fullName, team.name)) {
                if (cand.isBlank()) continue
                add(slug(cand))
                for (rep in nameRepresentations(cand)) add(rep.joinToString("-"))
            }
        }.filter { it.isNotBlank() }.distinct().take(3)
        var lastStatus = 404
        for (s in slugs) {
            val (status, page) = get("https://football-logos.cc/$country/$s/")
            lastStatus = status
            if (page == null) {
                if (status == -1 || status >= 500 || status == 429) return Answer.Failed
                continue
            }
            // The page embeds the logo's URLs (a hash per size): read them, take the size nearest 512.
            val found = FL_URL.findAll(page).map { it.value to it.groupValues[1].toInt() }.toList()
            val best = found.minByOrNull { kotlin.math.abs(it.second - 512) }?.first
            if (best != null) return Answer.Found(best)
        }
        return answerOf(lastStatus, null)
    }

    // ------------------------------------------------------------------ 3. SportsDataverse

    private var sdvIndex: Map<String, String>? = null
    private val sdvLock = Mutex()

    private fun sdvFile(ctx: Context) = File(ctx.cacheDir, "sdv_soccer_index.tsv")

    private suspend fun sdv(ctx: Context): Map<String, String> {
        sdvIndex?.let { return it }
        return sdvLock.withLock {
            sdvIndex?.let { return@withLock it }
            val f = sdvFile(ctx)
            val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < MANIFEST_TTL_MS
            if (!fresh) runCatching { downloadManifest(f) }
            val map = HashMap<String, String>()
            if (f.exists()) runCatching {
                f.forEachLine { line -> val i = line.indexOf('\t'); if (i > 0) map[line.substring(0, i)] = line.substring(i + 1) }
            }
            // An empty index (the download failed) is not kept: the next lookup tries the manifest again.
            if (map.isNotEmpty()) sdvIndex = map
            map
        }
    }

    /**
     * Streams the manifest (about 20 MB) and keeps only what is needed: one line per soccer team,
     * "espnId TAB archive_url", the default logo that is still current. Written to a temp file and renamed, so a
     * half-finished download never replaces a good index. Nothing but this small index stays on the device.
     */
    private fun downloadManifest(target: File) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        http.newCall(Request.Builder().url(MANIFEST_URL).header("User-Agent", UA).build()).execute().use { r ->
            if (!r.isSuccessful) return
            val reader = (r.body ?: return).charStream().buffered()
            val header = readCsvRow(reader) ?: return
            fun col(n: String) = header.indexOf(n)
            val cLevel = col("level"); val cLeague = col("league"); val cId = col("entity_id"); val cType = col("mark_type")
            val cVar = col("variant"); val cUrl = col("archive_url"); val cTo = col("valid_to"); val cSeen = col("last_seen")
            if (listOf(cLevel, cLeague, cId, cType, cVar, cUrl).any { it < 0 }) return
            // espnId -> (url, last_seen, current)
            val best = HashMap<String, Triple<String, String, Boolean>>()
            while (true) {
                val row = readCsvRow(reader) ?: break
                if (row.size <= cUrl || row[cLevel] != "team" || row[cType] != "logo" || row[cVar] != "default") continue
                val id = row[cLeague] + ":" + row[cId]; val url = row[cUrl]
                if (id.isBlank() || url.isBlank()) continue
                val current = cTo < 0 || row.getOrNull(cTo).isNullOrBlank()
                val seen = row.getOrNull(cSeen).orEmpty()
                val old = best[id]
                if (old == null || (current && !old.third) || (current == old.third && seen > old.second)) best[id] = Triple(url, seen, current)
            }
            if (best.isEmpty()) return
            tmp.bufferedWriter().use { w -> for ((id, v) in best) { w.write(id); w.write("\t"); w.write(v.first); w.write("\n") } }
            tmp.renameTo(target)
        }
    }

    /** One CSV row (quotes and commas inside quotes handled); null at the end of the stream. */
    private fun readCsvRow(r: java.io.BufferedReader): List<String>? {
        val out = ArrayList<String>(24)
        val sb = StringBuilder()
        var quoted = false
        var any = false
        while (true) {
            val c = r.read()
            if (c < 0) { if (!any) return null; out.add(sb.toString()); return out }
            any = true
            val ch = c.toChar()
            when {
                quoted -> if (ch == '"') { r.mark(1); val n = r.read(); if (n == '"'.code) sb.append('"') else { quoted = false; if (n >= 0) r.reset() } } else sb.append(ch)
                ch == '"' -> quoted = true
                ch == ',' -> { out.add(sb.toString()); sb.setLength(0) }
                ch == '\n' -> { out.add(sb.toString()); return out }
                ch == '\r' -> {}
                else -> sb.append(ch)
            }
        }
    }

    private suspend fun fromSdv(ctx: Context, team: TeamInfo, identity: TeamIdentity): Answer {
        // Every sport the manifest holds, keyed "<league>:<ESPN team id>": soccer teams are under "soccer", the others under
        // their league name ("nba", "nfl"...). Look up by the identity's ESPN id only
        // (review M1): team.id may be a TSDB id, which would miss or collide.
        val espnId = identity.espnId ?: return Answer.None
        val idx = sdv(ctx)
        val url = listOf(team.leagueId.substringBefore('/'), team.leagueId.substringAfter('/'))
            .firstNotNullOfOrNull { idx[it + ":" + espnId] }
        return url?.let { Answer.Found(it) } ?: Answer.None
    }

    // ------------------------------------------------------------------ league logos (LeagueLogoResolver)

    private var tsdbLeagues: List<Triple<List<String>, String, String>>? = null // (name tokens, alternate names, badge)

    /** TheSportsDB's soccer league list once (name, alternates, badge), kept for the run. */
    private fun tsdbLeagueList(): List<Triple<List<String>, String, String>>? {
        tsdbLeagues?.let { return it }
        val (_, body) = get("https://www.thesportsdb.com/api/v1/json/${SportsPosters.apiKeyForLogos()}/search_all_leagues.php?s=Soccer")
        val arr = runCatching { JSONObject(body ?: return null).optJSONArray("countries") ?: JSONObject(body).optJSONArray("leagues") }.getOrNull() ?: return null
        val out = ArrayList<Triple<List<String>, String, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val badge = tsdbImage(o.optString("strBadge").ifBlank { o.optString("strLogo") })
            if (badge.isBlank()) continue
            out += Triple(tokens(o.optString("strLeague")), o.optString("strLeagueAlternate"), badge)
        }
        return out.also { if (it.isNotEmpty()) tsdbLeagues = it }
    }

    /**
     * The league logo through the same chain as the teams: 1 hand-checked overrides, 2 the footylogos competition index,
     * 3 football-logos (it has no league data to read: a miss), 4 TheSportsDB's league badges, 5 SportsDataverse (its index
     * holds teams only: a miss), 6 ESPN's own league logo. Returns null when nothing has one (the caller keeps what it had).
     */
    suspend fun resolveLeague(ctx: Context, leagueId: String, leagueName: String, feedLogo: String?): String? = withContext(Dispatchers.IO) {
        val app = ctx.applicationContext
        SportsLeagueLogos.install(app)
        SportsLeagueLogos.urlFor(leagueId)?.let { return@withContext it }
        ensureLoaded(app)
        val key = "L3|$leagueId"
        val now = System.currentTimeMillis()
        synchronized(lock) { memory[key] }?.let { e -> if (now - e.at < (if (e.url != null) HIT_TTL_MS else MISS_TTL_MS)) return@withContext e.url }
        if ((failedUntil[key]?.untilMs ?: 0L) > now || paused) return@withContext null
        var failed = false
        var found: String? = null
        val explicitTsdb = SportsCatalog.league(leagueId)?.tsdbId
        if (!explicitTsdb.isNullOrBlank()) {
            SportsTsdbTable.leagueLogo(explicitTsdb)?.let { u ->
                when (check(u)) { 1 -> found = u; -1 -> failed = true; else -> {} }
            }
        }
        val want = tokens(leagueName)
        if (found == null && want.isNotEmpty()) {
            footy(app).competitions[norm(leagueName)]?.let { slug -> val u = footyCompetitionUrl(slug); if (check(u) == 1) found = u }
            if (found == null) {
                val list = tsdbLeagueList()
                if (list == null) failed = true
                else list.firstOrNull { it.first == want || norm(it.second).split(',').any { alt -> tokens(alt) == want } }?.third?.let { u ->
                    when (check(u)) { 1 -> found = u; -1 -> failed = true; else -> {} }
                }
            }
        }
        if (found == null && !feedLogo.isNullOrBlank()) found = tsdbImage(feedLogo)
        when {
            found != null -> { synchronized(lock) { memory[key] = Entry(found, "league", System.currentTimeMillis()) }; dirty = true; save(app) }
            failed -> {
                val t = System.currentTimeMillis()
                failedUntil[key] = FailBackoff(t, t + FAIL_RETRY_MS)
            }
            else -> { synchronized(lock) { memory[key] = Entry(null, null, System.currentTimeMillis()) }; dirty = true; save(app) }
        }
        found
    }

    /**
     * Reads the current tri-state for [team] without network I/O.
     * - [LogoState.Hit]: fresh disk/memory hit or bundled `top-logos.json` instant crest.
     * - [LogoState.ConfirmedMiss]: fresh `Entry(url = null)` written only when every provider answered cleanly.
     * - [LogoState.Resolving]: absent, expired, in [failedUntil] backoff, or [paused].
     */
    fun stateOf(ctx: Context, team: TeamInfo): LogoState {
        val app = ctx.applicationContext
        // Never read files on the caller's (the main) thread.
        if (!isWarm) {
            warm(app)
            return LogoState.Resolving
        }
        val identity = SportsIdentityRuntime.resolveTeam(app, team)
        // UNKNOWN is a settled monogram, never a resolving crest (invariant I8).
        if (identity.kind == TeamKind.UNKNOWN) return LogoState.ConfirmedMiss
        // A fresh legacy memory hit wins before any CrestIndex miss short-circuit:
        // a CLUB whose crest the legacy chain already resolved must not be masked
        // as ConfirmedMiss by a stale recorded miss (review C2).
        val now = System.currentTimeMillis()
        val key = cacheKey(app, team)
        val memHit = synchronized(lock) { memory[key] }?.takeIf { it.url != null && now - it.at < HIT_TTL_MS }
        if (memHit != null) return LogoState.Hit(memHit.url!!)
        // CrestIndex (L2): a resolved crest or an in-window recorded miss answers
        // without touching the legacy answer cache.
        val ref = SportsIdentityRuntime.crestIndex.get(identity.key)
        if (ref != null && ref.kind == identity.kind) {
            if (ref.status == CrestStatus.RESOLVED && !ref.url.isNullOrBlank()) {
                return LogoState.Hit(ref.url)
            }
            if (ref.status == CrestStatus.MISS &&
                ref.reason == "ALL_PROVIDERS_MISSED" &&
                ref.toAttemptState().let { CrestRouter.plan(identity, it).fallback is CrestFallback.Flag || identity.kind == TeamKind.CLUB }
            ) {
                if (now < ref.missUntil) return LogoState.ConfirmedMiss
            }
        }
        synchronized(lock) { memory[key] }?.let { e ->
            if (e.url == null && now - e.at < MISS_TTL_MS) return LogoState.ConfirmedMiss
        }
        // Only serve bundled club instant crests for CLUB identities (never for NATIONAL).
        if (identity.kind == TeamKind.CLUB) {
            instant(app, team)?.let { return LogoState.Hit(it) }
        }
        return LogoState.Resolving
    }

    /** Milliseconds until [team]'s failed-lookup backoff expires (0 when a retry may go now). */
    fun retryAfterMs(ctx: Context, team: TeamInfo): Long {
        if (!isWarm) return 0L
        val until = failedUntil[cacheKey(ctx.applicationContext, team)]?.untilMs ?: 0L
        return (until - System.currentTimeMillis()).coerceAtLeast(0L)
    }

    /** Ctx-less overload kept for callers outside the grafted surfaces; keys by identity via the last seen context. */
    fun retryAfterMs(team: TeamInfo): Long {
        val ctx = appCtx ?: return 0L
        return retryAfterMs(ctx, team)
    }

    // ------------------------------------------------------------------ instant crests for a cold start

    @Volatile private var topLogos: Map<List<String>, String>? = null

    /**
     * A crest from the in-memory/disk answer cache or the bundled assets/top-logos.json (name to footylogos slug),
     * with no network wait: the card or follow row shows it at once, and the provider chain still replaces it if it finds a better one.
     */
    fun instant(ctx: Context, team: TeamInfo): String? {
        val app = ctx.applicationContext
        if (!isWarm) {
            warm(app)
            return null
        }
        val now = System.currentTimeMillis()
        val key = cacheKey(app, team)
        synchronized(lock) { memory[key] }?.let { e ->
            if (e.url != null && now - e.at < HIT_TTL_MS) return e.url
        }
        // The bundled top-logos index holds club crests: never serve one to a national
        // or unknown identity (the memory hit above is already identity-scoped).
        if (SportsIdentityRuntime.resolveTeam(app, team).kind != TeamKind.CLUB) return null
        val idx = topLogosIndex(app)
        val name = tokens(team.name); val full = tokens(team.fullName)
        return idx[name] ?: idx[full]
    }

    private fun topLogosIndex(app: Context): Map<List<String>, String> = topLogos ?: synchronized(this) {
        topLogos ?: run {
            val m = HashMap<List<String>, String>()
            runCatching {
                val o = JSONObject(app.assets.open("top-logos.json").bufferedReader().use { it.readText() })
                val base = o.optString("png"); val clubs = o.optJSONObject("clubs")
                if (clubs != null) for (k in clubs.keys()) m[tokens(k)] = base + clubs.optString(k) + ".png"
            }
            topLogos = m
            m
        }
    }
}

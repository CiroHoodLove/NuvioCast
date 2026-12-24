package com.nuvio.tv.livetv.sports.load

import android.content.Context
import android.util.Log
import coil3.SingletonImageLoader
import com.nuvio.tv.livetv.data.ForkHttp
import com.nuvio.tv.livetv.sports.SportsCatalog
import com.nuvio.tv.livetv.sports.TeamInfo
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Lazy Android runtime wiring L1 (Identity + CrestRouter) and L2 (CrestIndex + CrestStore + CrestFetcher).
 * Never loads crest_index.jsonl at cold start; call ensureStoreLoadedOffMain(ctx) on first Sports/TV surface.
 */
internal object SportsIdentityRuntime {
    private const val TAG = "SportsIdentity"

    private val initLock = Any()
    private val storeLoadStarted = AtomicBoolean(false)

    @Volatile private var seedInstance: NationalSeed? = null
    @Volatile private var cachedCompetitions: Pair<List<com.nuvio.tv.livetv.sports.League>, CompetitionIndex>? = null
    @Volatile private var storeInstance: CrestStore? = null
    @Volatile private var fetcherInstance: CrestFetcher? = null

    val identityStore = TeamIdentityStore { msg -> Log.w(TAG, msg) }
    val urlRegistry = CrestUrlRegistry()
    val crestIndex = CrestIndex()
    val indexVersion = AtomicLong(0L)

    /** Compose-observable twin of [indexVersion]: crest rows swap shimmer -> crest
     *  the moment any path (demand, table loop, background refresh) resolves them. */
    private val _indexVersionFlow = MutableStateFlow(0L)
    val indexVersionFlow: StateFlow<Long> = _indexVersionFlow

    init {
        crestIndex.setChangeListener { v ->
            indexVersion.set(v)
            _indexVersionFlow.value = v
        }
    }

    private val httpClient: OkHttpClient by lazy {
        ForkHttp.builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun seed(ctx: Context): NationalSeed = seedInstance ?: synchronized(initLock) {
        seedInstance ?: run {
            val assets = ctx.applicationContext.assets
            val loaded = runCatching {
                assets.open(NationalSeed.ASSET_PATH).use(NationalSeed::fromStream)
            }.recoverCatching {
                assets.open(NationalSeed.ASSET_PATH_ALT).use(NationalSeed::fromStream)
            }.getOrElse {
                Log.w(TAG, "national_seed.json missing/unreadable; using empty seed", it)
                NationalSeed.empty()
            }
            urlRegistry.putFromSeed(loaded)
            loaded.also { seedInstance = it }
        }
    }

    @Volatile private var baseCompetitionsInstance: CompetitionIndex? = null

    fun competitions(ctx: Context): CompetitionIndex {
        // Merge the runtime tsdb/<id> extra leagues (nuvio-data index) into the asset
        // classification so extra national competitions classify NATIONAL without a
        // TSDB league-list audit (L-2). The asset index is parsed once and cached;
        // the merge rebuilds only when SportsCatalog.extra is replaced (setExtra
        // swaps the list reference), never on every call.
        val extra = SportsCatalog.extra
        cachedCompetitions?.let { (ref, cached) -> if (extra === ref) return cached }
        return synchronized(initLock) {
            cachedCompetitions?.let { (ref, cached) -> if (extra === ref) return cached }
            val base = baseCompetitionsInstance ?: runCatching {
                ctx.applicationContext.assets.open(CompetitionIndex.ASSET_PATH).use(CompetitionIndex::fromStream)
            }.getOrElse {
                Log.w(TAG, "competitions.json missing/unreadable; using empty index", it)
                CompetitionIndex.empty()
            }.also { baseCompetitionsInstance = it }
            val merged = base.mergedWithExtraLeagues(extra.map { it.id to it.national })
            cachedCompetitions = extra to merged
            merged
        }
    }

    @Volatile private var resolverCache: Pair<CompetitionIndex, IdentityResolver>? = null

    /** One resolver per competition index: it only changes when the extra leagues are replaced. */
    fun resolver(ctx: Context): IdentityResolver {
        val competitions = competitions(ctx)
        resolverCache?.let { (built, resolver) -> if (built === competitions) return resolver }
        return IdentityResolver(
            seed = seed(ctx),
            competitions = competitions,
            store = identityStore,
            logger = { msg -> Log.w(TAG, msg) }
        ).also { resolverCache = competitions to it }
    }

    fun crestStore(ctx: Context): CrestStore = storeInstance ?: synchronized(initLock) {
        storeInstance ?: CrestStore(
            file = File(ctx.applicationContext.filesDir, CrestStore.FILE_NAME),
            index = crestIndex,
            logger = { msg -> Log.w(TAG, msg) }
        ).also { storeInstance = it }
    }

    fun crestFetcher(ctx: Context): CrestFetcher = fetcherInstance ?: synchronized(initLock) {
        val app = ctx.applicationContext
        fetcherInstance ?: CrestFetcher(
            store = crestStore(app),
            urlRegistry = urlRegistry,
            httpClient = OkHttpCrestHttpClient(httpClient),
            diskCache = CoilDiskCacheSink(app),
            allowSvg = false
        ).also { fetcherInstance = it }
    }

    /** Off-main-thread load of crest_index.jsonl; safe to call repeatedly. */
    fun ensureStoreLoadedOffMain(ctx: Context) {
        val app = ctx.applicationContext
        seed(app)
        competitions(app)
        val store = crestStore(app)
        if (!store.isLoaded() && storeLoadStarted.compareAndSet(false, true)) {
            runCatching { store.load() }
                .onFailure {
                    storeLoadStarted.set(false)
                    Log.w(TAG, "CrestStore load failed", it)
                }
        }
    }

    /**
     * Resolves a [TeamInfo] into a [TeamIdentity] without reading `League.national`.
     * Correctly assigns `tsdbId` vs `espnId` based on whether the team's league uses TheSportsDB IDs,
     * while ignoring synthetic `"365:"`, `"tsdb_h_"`, and `"tsdb_a_"` prefixes.
     */
    fun resolveTeam(ctx: Context, team: TeamInfo): TeamIdentity {
        val isTsdbSource = team.leagueId.startsWith("tsdb/") ||
            SportsCatalog.league(team.leagueId)?.tsdbId != null
        val cleanId = team.id.trim().takeIf {
            it.isNotEmpty() &&
                !it.startsWith("tsdb_h_") &&
                !it.startsWith("tsdb_a_") &&
                !it.startsWith("365:")
        }
        val tsdbLeagueId = if (team.leagueId.startsWith("tsdb/")) {
            team.leagueId
        } else {
            SportsCatalog.league(team.leagueId)?.tsdbId ?: team.leagueId
        }
        val obs = TeamObservation(
            tsdbId = if (isTsdbSource) cleanId else null,
            espnId = if (!isTsdbSource) cleanId else null,
            name = team.fullName.ifBlank { team.name },
            country = team.location,
            leagueId = tsdbLeagueId,
            espnLeagueSlug = if (!isTsdbSource) team.leagueId else null,
            catalogLeagueFlag = SportsCatalog.league(team.leagueId)?.national == true
        )
        return resolver(ctx).resolve(obs)
    }

    /**
     * Ingests a free badge URL carried in an event response (`strHomeTeamBadge` / `strAwayTeamBadge`)
     * or an ESPN feed logo into [urlRegistry] at EVENT_RESPONSE precedence.
     */
    fun registerEventBadge(
        ctx: Context,
        team: TeamInfo,
        rawBadgeUrl: String?,
        sourceProvider: CrestProvider
    ): TeamIdentity {
        val identity = resolveTeam(ctx, team)
        val badge = rawBadgeUrl?.trim()?.ifEmpty { null } ?: return identity
        if (!identity.isResolved) return identity
        val providerId = when (sourceProvider) {
            CrestProvider.TSDB -> identity.tsdbId
            CrestProvider.ESPN -> identity.espnId
        }
        urlRegistry.putFromEvent(
            teamKey = identity.key,
            provider = sourceProvider,
            url = badge,
            record = ProviderTeamRecord(
                provider = sourceProvider,
                providerId = providerId,
                kind = identity.kind,
                normalizedName = NameNormalizer.normalize(team.fullName.ifBlank { team.name }),
                country = team.location
            )
        )
        return identity
    }

    private class OkHttpCrestHttpClient(private val client: OkHttpClient) : CrestHttpClient {
        override fun get(url: String): CrestHttpResponse {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "NuvioTV-Sports/1.0")
                .build()
            val resp = client.newCall(req).execute()
            val body = resp.body
            val len = body?.contentLength()?.takeIf { it >= 0L }
            val retryAfter = resp.header("Retry-After")?.trim()?.toLongOrNull()
            if (body == null) {
                // No stream to hand over: release the connection now instead of leaking it.
                resp.close()
            }
            return CrestHttpResponse(
                code = resp.code,
                contentType = resp.header("Content-Type"),
                contentLength = len,
                retryAfterSeconds = retryAfter,
                body = body?.byteStream()
            )
        }
    }

    /**
     * Coil 3.3.0 Path A: writes validated bytes straight into DiskCache via openEditor().
     */
    private class CoilDiskCacheSink(private val app: Context) : CrestDiskCacheSink {
        override fun contains(diskKey: String): Boolean {
            val dc = SingletonImageLoader.get(app).diskCache ?: return false
            val snap = dc.openSnapshot(diskKey) ?: return false
            snap.close()
            return true
        }

        override fun put(diskKey: String, bytes: ByteArray): Boolean {
            val dc = SingletonImageLoader.get(app).diskCache ?: return false
            val editor = dc.openEditor(diskKey) ?: return false
            return try {
                editor.data.toFile().outputStream().use { it.write(bytes) }
                editor.commit()
                true
            } catch (_: Exception) {
                runCatching { editor.abort() }
                false
            }
        }
    }
}
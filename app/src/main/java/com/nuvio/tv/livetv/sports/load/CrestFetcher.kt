package com.nuvio.tv.livetv.sports.load

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

enum class CrestUrlOrigin(val priority: Int) {
    /** Free badge URLs carried in eventsround / eventsnextleague responses (Gate P P1). */
    EVENT_RESPONSE(0),
    /** Filtered league roster URLs (lookup_all_teams filtered by current-season membership, Gate P P2). */
    ROSTER(1),
    /** Verified national-team badge URLs bundled in assets/national_seed.json. */
    SEED(2),
    /** Single-team lookup allowed ONLY for followed or visible teams. */
    TEAM_ID(3)
}

data class CrestCandidateUrl(
    val url: String,
    val origin: CrestUrlOrigin,
    val record: ProviderTeamRecord
)

/**
 * In-memory index of candidate crest URLs enforcing precedence:
 * EVENT_RESPONSE -> ROSTER (filtered to current-season members) -> SEED -> TEAM_ID (followed/visible only).
 */
class CrestUrlRegistry {
    // LinkedHashMap: insertion order makes the MAX_ENTRIES eviction oldest-first.
    private val byKeyAndProvider = LinkedHashMap<Pair<String, CrestProvider>, CrestCandidateUrl>()
    private val lock = Any()

    fun putFromEvent(teamKey: String, provider: CrestProvider, url: String, record: ProviderTeamRecord) {
        put(teamKey, CrestCandidateUrl(tsdbImage(url), CrestUrlOrigin.EVENT_RESPONSE, record))
    }

    /**
     * Gate P P2: `lookup_all_teams` returns historical clubs too; filter strictly to
     * teams present in the current season's rounds.
     */
    fun putFromRoster(
        rosterEntries: List<RosterTeamBadge>,
        currentSeasonMemberIds: Set<String>
    ) {
        for (entry in rosterEntries) {
            if (entry.tsdbId !in currentSeasonMemberIds) continue
            val url = entry.badgeUrl?.trim()?.ifEmpty { null } ?: continue
            val key = TeamIdentity.canonicalKey(entry.tsdbId, null)
            put(
                key,
                CrestCandidateUrl(
                    url = tsdbImage(url),
                    origin = CrestUrlOrigin.ROSTER,
                    record = ProviderTeamRecord(
                        provider = CrestProvider.TSDB,
                        providerId = entry.tsdbId,
                        kind = entry.kind,
                        normalizedName = NameNormalizer.normalize(entry.name),
                        country = entry.country
                    )
                )
            )
        }
    }

    /** Seeds verified national-team badge URLs from `national_seed.json` (zero network lookups). */
    fun putFromSeed(seed: NationalSeed) {
        for (entry in seed.entries) {
            val tid = entry.tsdbId ?: continue
            val badge = entry.badge ?: continue
            val key = TeamIdentity.canonicalKey(tid, entry.espnId)
            put(
                key,
                CrestCandidateUrl(
                    url = tsdbImage(badge),
                    origin = CrestUrlOrigin.SEED,
                    record = ProviderTeamRecord(
                        provider = CrestProvider.TSDB,
                        providerId = tid,
                        kind = TeamKind.NATIONAL,
                        normalizedName = NameNormalizer.normalize(entry.tsdbName ?: entry.espnName),
                        country = entry.espnName
                    )
                )
            )
        }
    }

    /**
     * TEAM_ID lookups are restricted to followed or currently visible teams (design section 8.1).
     */
    fun putFromTeamIdLookup(
        teamKey: String,
        provider: CrestProvider,
        url: String,
        record: ProviderTeamRecord,
        isFollowedOrVisible: Boolean
    ): Boolean {
        if (!isFollowedOrVisible) return false
        put(teamKey, CrestCandidateUrl(tsdbImage(url), CrestUrlOrigin.TEAM_ID, record))
        return true
    }

    fun get(teamKey: String, provider: CrestProvider): CrestCandidateUrl? =
        synchronized(lock) { byKeyAndProvider[teamKey to provider] }

    private fun put(teamKey: String, candidate: CrestCandidateUrl) {
        if (candidate.url.isEmpty()) return
        synchronized(lock) {
            val mapKey = teamKey to candidate.record.provider
            val existing = byKeyAndProvider[mapKey]
            // Higher-priority origin wins (lower priority ordinal)
            if (existing == null || candidate.origin.priority <= existing.origin.priority) {
                // Cap non-SEED growth (review M3): at MAX_ENTRIES, evict the oldest
                // non-SEED entry before inserting a new key; SEED entries (the 204
                // verified nationals) are never evicted.
                if (byKeyAndProvider.size >= MAX_ENTRIES && mapKey !in byKeyAndProvider) {
                    val victim = byKeyAndProvider.entries.firstOrNull { it.value.origin != CrestUrlOrigin.SEED }?.key
                    if (victim != null) byKeyAndProvider.remove(victim)
                }
                byKeyAndProvider[mapKey] = candidate
            }
        }
    }

    companion object {
        const val MAX_ENTRIES = 3000

        private val TSDB_WWW_IMAGES = Regex("^https?://www\\.thesportsdb\\.com/images/", RegexOption.IGNORE_CASE)

        /** Matches SportsLogoResolver/SportsTsdbTable: r2 CDN host serves images; www host 404s. */
        fun tsdbImage(raw: String): String =
            raw.trim().replace(TSDB_WWW_IMAGES, "https://r2.thesportsdb.com/images/")
    }
}

data class RosterTeamBadge(
    val tsdbId: String,
    val name: String,
    val country: String?,
    val badgeUrl: String?,
    val kind: TeamKind
)

data class CrestRequest(
    val identity: TeamIdentity,
    val isVisible: Boolean,
    val isFollowed: Boolean,
    val rowIndex: Int = Int.MAX_VALUE
)

/**
 * Deterministic visible-first ordering (design section 8.4):
 * - Visible rows (plus 2 rows lookahead): followed first, then ascending rowIndex.
 * - Non-visible followed teams next.
 * - Non-visible other teams last.
 */
object CrestOrderQueue {
    const val DEFAULT_LOOKAHEAD_ROWS = 2

    fun order(
        requests: List<CrestRequest>,
        visibleRowRange: IntRange?,
        lookaheadRows: Int = DEFAULT_LOOKAHEAD_ROWS
    ): List<CrestRequest> {
        val expanded = visibleRowRange?.let { it.first..(it.last + lookaheadRows) }
        return requests.sortedWith(
            compareBy<CrestRequest>(
                { req ->
                    val inWindow = req.isVisible || (expanded != null && req.rowIndex in expanded)
                    when {
                        inWindow && req.isFollowed -> 0
                        inWindow -> 1
                        req.isFollowed -> 2
                        else -> 3
                    }
                },
                { it.rowIndex },
                { it.identity.key }
            )
        )
    }
}

data class CrestHttpResponse(
    val code: Int,
    val contentType: String?,
    val contentLength: Long?,
    val retryAfterSeconds: Long?,
    val body: InputStream?
) : Closeable {
    override fun close() {
        runCatching { body?.close() }
    }
}

interface CrestHttpClient {
    @Throws(IOException::class)
    fun get(url: String): CrestHttpResponse
}

/**
 * Adapter around Coil 3.3.0 DiskCache (`openEditor` Path A).
 */
interface CrestDiskCacheSink {
    fun contains(diskKey: String): Boolean
    fun put(diskKey: String, bytes: ByteArray): Boolean
}

sealed class CrestFetchOutcome {
    data class CacheHit(val ref: CrestRef) : CrestFetchOutcome()
    data class NegativeCached(val ref: CrestRef) : CrestFetchOutcome()
    data class Downloaded(val ref: CrestRef) : CrestFetchOutcome()
    data class Missed(val ref: CrestRef) : CrestFetchOutcome()
    data class RetryableFailure(val reason: String, val retryAfterMs: Long?) : CrestFetchOutcome()
    data class SkippedNoPlan(val key: String) : CrestFetchOutcome()
}

/**
 * Single-GET crest downloader and validator (design section 8.3 & 8.5).
 */
class CrestFetcher(
    private val store: CrestStore,
    private val urlRegistry: CrestUrlRegistry,
    private val httpClient: CrestHttpClient,
    private val diskCache: CrestDiskCacheSink,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val sleepMs: (Long) -> Unit = { Thread.sleep(it) },
    private val minSpacingMs: Long = DEFAULT_MIN_SPACING_MS,
    private val allowSvg: Boolean = false
) {
    private val fetchLock = Any()
    private var nextAllowedStartMs: Long = 0L

    fun fetch(request: CrestRequest): CrestFetchOutcome {
        val identity = request.identity
        val existing = store.index.get(identity.key)

        // I9: Resolved crest costs zero network on revisit
        if (existing != null &&
            existing.status == CrestStatus.RESOLVED &&
            existing.kind == identity.kind &&
            existing.diskKey != null &&
            diskCache.contains(existing.diskKey)
        ) {
            return CrestFetchOutcome.CacheHit(existing)
        }

        val attemptState = existing?.toAttemptState() ?: CrestAttemptState.NONE
        val plan = CrestRouter.plan(identity, attemptState)
        if (plan.candidates.isEmpty()) {
            return CrestFetchOutcome.SkippedNoPlan(identity.key)
        }

        val signature = CrestStore.candidateSignature(plan)
        if (store.isNegativeCached(identity.key, identity.kind, signature, clockMs())) {
            val cached = store.index.get(identity.key)
            if (cached != null) return CrestFetchOutcome.NegativeCached(cached)
        }

        val maxBytes = if (request.isVisible) MAX_BYTES_VISIBLE else MAX_BYTES_REFRESH
        var lastMissRef: CrestRef? = null
        // One ladder step per fetch cycle (review M2): closing the second candidate
        // of a two-candidate national records its attempt without advancing 24h -> 3d.
        var alreadyMissed = existing?.status == CrestStatus.MISS

        for (candidate in plan.candidates) {
            val candidateUrl = urlRegistry.get(identity.key, candidate.provider) ?: continue

            // Hard club/national wall check before making any HTTP call
            if (!CrestRouter.acceptsCandidate(identity, candidate, candidateUrl.record)) {
                lastMissRef = store.recordMiss(
                    key = identity.key,
                    kind = identity.kind,
                    provider = candidate.provider,
                    reason = "WALL_REJECTED",
                    candidateSignature = signature,
                    advanceLadder = !alreadyMissed
                )
                alreadyMissed = true
                continue
            }

            val outcome = executeSingleGet(
                identity = identity,
                candidate = candidate,
                url = candidateUrl.url,
                maxBytes = maxBytes,
                signature = signature,
                advanceLadder = !alreadyMissed
            )
            when (outcome) {
                is CrestFetchOutcome.Downloaded,
                is CrestFetchOutcome.RetryableFailure -> return outcome
                is CrestFetchOutcome.Missed -> { lastMissRef = outcome.ref; alreadyMissed = true }
                else -> {}
            }
        }

        return if (lastMissRef != null) {
            CrestFetchOutcome.Missed(lastMissRef)
        } else {
            CrestFetchOutcome.SkippedNoPlan(identity.key)
        }
    }

    private fun executeSingleGet(
        identity: TeamIdentity,
        candidate: CrestCandidate,
        url: String,
        maxBytes: Int,
        signature: String,
        advanceLadder: Boolean
    ): CrestFetchOutcome {
        // Reserve the next start slot under the lock, then sleep and fetch outside it:
        // start spacing (>= minSpacingMs) still holds, but one slow GET no longer
        // serialises every other crest behind its full network latency.
        val waitMs = synchronized(fetchLock) {
            val now = clockMs()
            val startAt = maxOf(now, nextAllowedStartMs)
            nextAllowedStartMs = startAt + minSpacingMs
            startAt - now
        }
        if (waitMs > 0L) sleepMs(waitMs)
        val response: CrestHttpResponse = try {
            httpClient.get(url)
        } catch (e: IOException) {
            return CrestFetchOutcome.RetryableFailure("IO_ERROR:${e.message}", null)
        }

        response.use { resp ->
            when {
                resp.code == 429 -> {
                    val retryMs = resp.retryAfterSeconds?.takeIf { it > 0 }?.times(1000L)
                    return CrestFetchOutcome.RetryableFailure("HTTP_429", retryMs)
                }
                resp.code in 500..599 -> {
                    return CrestFetchOutcome.RetryableFailure("HTTP_${resp.code}", null)
                }
                resp.code !in 200..299 -> {
                    return CrestFetchOutcome.Missed(
                        store.recordMiss(identity.key, identity.kind, candidate.provider, "HTTP_${resp.code}", signature, advanceLadder)
                    )
                }
            }

            val normalizedContentType = normalizeContentType(resp.contentType)
            if (!isAllowedContentType(normalizedContentType)) {
                return CrestFetchOutcome.Missed(
                    store.recordMiss(identity.key, identity.kind, candidate.provider, "BAD_CONTENT_TYPE", signature, advanceLadder)
                )
            }

            if (resp.contentLength != null && resp.contentLength > maxBytes) {
                // Our own size policy, not a provider absence: never a definitive miss.
                return CrestFetchOutcome.RetryableFailure("CONTENT_LENGTH_OVER_CAP", null)
            }

            val body = resp.body ?: return CrestFetchOutcome.Missed(
                store.recordMiss(identity.key, identity.kind, candidate.provider, "EMPTY_BODY", signature, advanceLadder)
            )

            val bytes = readBounded(body, maxBytes)
                ?: return CrestFetchOutcome.RetryableFailure("STREAM_OVER_CAP", null)

            if (normalizedContentType != "image/svg+xml") {
                val bounds = ImageBoundsReader.readBounds(bytes, normalizedContentType)
                    ?: return CrestFetchOutcome.Missed(
                        store.recordMiss(identity.key, identity.kind, candidate.provider, "BAD_IMAGE_HEADER", signature, advanceLadder)
                    )
                if (!bounds.isValidCrest()) {
                    return CrestFetchOutcome.Missed(
                        store.recordMiss(
                            identity.key,
                            identity.kind,
                            candidate.provider,
                            "BAD_DIMENSIONS_${bounds.width}x${bounds.height}",
                            signature,
                            advanceLadder
                        )
                    )
                }
            }

            val diskKey = buildDiskKey(candidate.provider, identity.key, url)
            // Best-effort warm of Coil's disk cache only: a validated crest is recorded
            // even when the sink write fails, so reopen serves the URL from the index
            // (zero network for identity; Coil fetches the bytes by URL if needed).
            runCatching { diskCache.put(diskKey, bytes) }

            val ref = store.recordResolved(
                key = identity.key,
                kind = identity.kind,
                provider = candidate.provider,
                url = url,
                diskKey = diskKey,
                bytes = bytes.size,
                candidateSignature = signature
            )
            return CrestFetchOutcome.Downloaded(ref)
        }
    }

    private fun readBounded(stream: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
        val buffer = ByteArray(4096)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                return null
            }
            out.write(buffer, 0, read)
        }
        return if (total == 0) null else out.toByteArray()
    }

    private fun normalizeContentType(raw: String?): String? =
        raw?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)?.ifEmpty { null }

    private fun isAllowedContentType(contentType: String?): Boolean = when (contentType) {
        "image/png", "image/jpeg", "image/webp" -> true
        "image/svg+xml" -> allowSvg
        else -> false
    }

    companion object {
        const val DEFAULT_MIN_SPACING_MS = 250L
        // Caps match the legacy byte check (SportsLogoResolver.MAX_BYTES). Real TSDB
        // federation badges exceed the old 96 KB / 256 KB caps (Zambia 280 KB,
        // Burundi 209 KB, Togo 127 KB at 512x512; Algeria 71 KB passed), so the old
        // caps rejected valid crests and recorded definitive misses for them.
        // Bytes are transient (header-only bounds decode, then disk cache), so the
        // larger cap costs no decoded-bitmap heap.
        const val MAX_BYTES_REFRESH = 1_500_000
        const val MAX_BYTES_VISIBLE = 1_500_000

        fun buildDiskKey(provider: CrestProvider, teamKey: String, url: String): String {
            // DiskLruCache keys allow only [a-z0-9_-]{1,120}: no colons, no team key.
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$teamKey|$url".toByteArray(Charsets.UTF_8))
            val hex = buildString(32) {
                for (i in 0 until 16) {
                    val v = digest[i].toInt() and 0xFF
                    append(HEX_CHARS[v ushr 4])
                    append(HEX_CHARS[v and 0x0F])
                }
            }
            return "crest_${provider.name.lowercase(Locale.ROOT)}_$hex"
        }

        private const val HEX_CHARS = "0123456789abcdef"
    }
}

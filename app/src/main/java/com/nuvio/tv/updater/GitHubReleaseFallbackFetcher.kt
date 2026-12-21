package com.nuvio.tv.updater

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.TimeZone

data class UpdaterHttpResponse(
    val code: Int,
    val body: String? = null,
    val etag: String? = null,
    val retryAfter: String? = null,
    val rateLimitReset: String? = null,
)

interface UpdaterWebTransport {
    fun get(url: String, headers: Map<String, String> = emptyMap()): UpdaterHttpResponse
}

class OkHttpUpdaterWebTransport(private val http: OkHttpClient) : UpdaterWebTransport {
    override fun get(url: String, headers: Map<String, String>): UpdaterHttpResponse = try {
        val builder = Request.Builder().url(url)
        for ((k, v) in headers) builder.header(k, v)
        http.newCall(builder.build()).execute().use { r ->
            UpdaterHttpResponse(
                code = r.code,
                body = if (r.isSuccessful) r.body?.string() else null,
                etag = r.header("ETag"),
                retryAfter = r.header("Retry-After"),
                rateLimitReset = r.header("X-RateLimit-Reset"),
            )
        }
    } catch (_: IOException) {
        UpdaterHttpResponse(code = -1)
    }
}

sealed class UpdateFetchResult {
    data class Success(
        val releases: List<ParsedRelease>,
        val fromCache: Boolean,
        val fromAtomFallback: Boolean,
    ) : UpdateFetchResult()

    data class Failure(val userMessage: String) : UpdateFetchResult()
}

/**
 * Coordinates GitHub update checks with:
 * 1. Manual 5-minute cache reuse (bypassed if forced twice).
 * 2. Conditional ETag (`If-None-Match`) on `api.github.com` (304 reuses cached releases at zero quota).
 * 3. Transparent fallback to `https://github.com/{owner}/{repo}/releases.atom` +
 *    `/releases/tag/{tag}` + `/releases/expanded_assets/{tag}` on HTTP 403/429.
 * 4. Rate-limit message formatting (`"GitHub is rate-limiting update checks, retry at HH:MM"`),
 *    never surfacing raw HTTP status codes.
 */
class GitHubReleaseFallbackFetcher(
    private val cache: UpdateCheckCache,
    private val webTransport: UpdaterWebTransport,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val timeZone: TimeZone = TimeZone.getDefault(),
) {

    fun fetch(
        owner: String,
        repo: String,
        manualCheck: Boolean,
        includePrereleases: Boolean,
        apiFetcher: (ifNoneMatch: String?) -> Pair<UpdaterHttpResponse, List<ParsedRelease>?>,
    ): UpdateFetchResult {
        val now = nowMs()
        if (manualCheck) {
            cache.tryReuseForManualCheck(now)?.let { reused ->
                return UpdateFetchResult.Success(
                    releases = reused.releases,
                    fromCache = true,
                    fromAtomFallback = false,
                )
            }
        }

        val previous = cache.load()
        val (apiResp, parsedApiReleases) = apiFetcher(previous?.etag)

        when {
            apiResp.code == 304 && previous != null && previous.releases.isNotEmpty() -> {
                cache.touchTimestamp(now)
                return UpdateFetchResult.Success(
                    releases = previous.releases,
                    fromCache = true,
                    fromAtomFallback = false,
                )
            }
            apiResp.code in 200..299 && parsedApiReleases != null -> {
                cache.save(apiResp.etag ?: previous?.etag, now, parsedApiReleases)
                return UpdateFetchResult.Success(
                    releases = parsedApiReleases,
                    fromCache = false,
                    fromAtomFallback = false,
                )
            }
            apiResp.code == 403 || apiResp.code == 429 -> {
                val atomResult = fetchFromAtomFallback(owner, repo, includePrereleases)
                if (atomResult != null) {
                    cache.save(previous?.etag, now, atomResult)
                    return UpdateFetchResult.Success(
                        releases = atomResult,
                        fromCache = false,
                        fromAtomFallback = true,
                    )
                }
                return UpdateFetchResult.Failure(
                    UpdateErrorFormatter.formatRateLimitMessage(
                        retryAfterHeader = apiResp.retryAfter,
                        rateLimitResetHeader = apiResp.rateLimitReset,
                        nowMs = now,
                        timeZone = timeZone,
                    )
                )
            }
            else -> {
                if (previous != null && previous.releases.isNotEmpty()) {
                    return UpdateFetchResult.Success(
                        releases = previous.releases,
                        fromCache = true,
                        fromAtomFallback = false,
                    )
                }
                return UpdateFetchResult.Failure(
                    UpdateErrorFormatter.sanitizeUserMessage("Unable to check for updates right now")
                )
            }
        }
    }

    private fun fetchFromAtomFallback(
        owner: String,
        repo: String,
        includePrereleases: Boolean,
    ): List<ParsedRelease>? {
        val atomUrl = "https://github.com/$owner/$repo/releases.atom"
        val atomResp = webTransport.get(atomUrl, mapOf("Accept" to "application/atom+xml,application/xml"))
        if (atomResp.code !in 200..299 || atomResp.body.isNullOrBlank()) return null

        val parsed = GitHubAtomFeedParser.parseAtom(atomResp.body)
        if (parsed.isEmpty()) return null

        // Hydrate top candidate entries with /releases/tag/{tag} prerelease badge & /releases/expanded_assets/{tag}.
        val hydrated = ArrayList<ParsedRelease>(parsed.size)
        var tagLookups = 0
        for (entry in parsed) {
            if (tagLookups >= MAX_FALLBACK_TAG_LOOKUPS) {
                hydrated += entry
                continue
            }
            tagLookups++
            var isPre = entry.prerelease
            if (!isPre) {
                val tagResp = webTransport.get("https://github.com/$owner/$repo/releases/tag/${entry.tagName}")
                if (tagResp.code in 200..299 && !tagResp.body.isNullOrBlank()) {
                    if (GitHubAtomFeedParser.isTagHtmlPrerelease(tagResp.body)) {
                        isPre = true
                    }
                }
            }
            val assets = if (entry.assets.isNotEmpty() || (!includePrereleases && isPre)) {
                entry.assets
            } else {
                val assetsResp = webTransport.get(
                    "https://github.com/$owner/$repo/releases/expanded_assets/${entry.tagName}"
                )
                if (assetsResp.code in 200..299 && !assetsResp.body.isNullOrBlank()) {
                    GitHubAtomFeedParser.parseExpandedAssetsHtml(assetsResp.body, entry.tagName)
                } else {
                    emptyList()
                }
            }
            hydrated += entry.copy(prerelease = isPre, assets = assets)
        }
        return hydrated
    }

    companion object {
        private const val MAX_FALLBACK_TAG_LOOKUPS = 6
    }
}
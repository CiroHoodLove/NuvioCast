package com.nuvio.tv.livetv.sports.load

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder

data class TsdbRawResponse(
    val code: Int,
    val body: String?,
    val retryAfterSeconds: Long? = null,
)

interface TsdbTransport {
    fun execute(url: String): TsdbRawResponse
}

class OkHttpTsdbTransport(private val http: OkHttpClient) : TsdbTransport {
    override fun execute(url: String): TsdbRawResponse = try {
        http.newCall(
            Request.Builder()
                .url(url)
                .header("User-Agent", "NuvioTV-Sports/1.0")
                .build()
        ).execute().use { r ->
            val retryAfter = r.header("Retry-After")?.trim()?.toLongOrNull()
            TsdbRawResponse(
                code = r.code,
                body = if (r.isSuccessful) r.body?.string() else null,
                retryAfterSeconds = retryAfter,
            )
        }
    } catch (_: IOException) {
        TsdbRawResponse(code = -1, body = null)
    }
}

sealed class TsdbApiResult {
    data class Success(val code: Int, val body: String) : TsdbApiResult()
    data class RateLimited(val code: Int) : TsdbApiResult()
    data class TransientFailure(val code: Int) : TsdbApiResult()
    data class PermanentFailure(val code: Int) : TsdbApiResult()

    fun bodyOrNull(): String? = (this as? Success)?.body
}

/**
 * Single L3 TheSportsDB HTTP client.
 * Every TSDB call in the app goes through [TsdbClient] so the shared [TsdbLimiter]
 * paces all requests (3s + 25% jitter). Rejects `searchteams.php` and `lookup_all_teams.php`
 * per L4 addendum 2 and Gate A static checks.
 */
class TsdbClient(
    private val transport: TsdbTransport,
    val limiter: TsdbLimiter,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val maxRetries: Int = 3,
    private val shadowObserver: ((String) -> Unit)? = null,
) {
    suspend fun eventsRound(leagueId: String, round: Int, season: String, apiKey: String): TsdbApiResult =
        getPath("eventsround.php?id=${enc(leagueId)}&r=$round&s=${enc(season)}", apiKey)

    suspend fun eventsNextLeague(leagueId: String, apiKey: String): TsdbApiResult =
        getPath("eventsnextleague.php?id=${enc(leagueId)}", apiKey)

    suspend fun eventsPastLeague(leagueId: String, apiKey: String): TsdbApiResult =
        getPath("eventspastleague.php?id=${enc(leagueId)}", apiKey)

    suspend fun eventsSeason(leagueId: String, season: String, apiKey: String): TsdbApiResult =
        getPath("eventsseason.php?id=${enc(leagueId)}&s=${enc(season)}", apiKey)

    suspend fun lookupTable(leagueId: String, season: String?, apiKey: String): TsdbApiResult {
        val path = if (season.isNullOrBlank()) {
            "lookuptable.php?l=${enc(leagueId)}"
        } else {
            "lookuptable.php?l=${enc(leagueId)}&s=${enc(season)}"
        }
        return getPath(path, apiKey)
    }

    suspend fun lookupLeague(leagueId: String, apiKey: String): TsdbApiResult =
        getPath("lookupleague.php?id=${enc(leagueId)}", apiKey)

    suspend fun eventsNextTeam(teamId: String, apiKey: String): TsdbApiResult =
        getPath("eventsnext.php?id=${enc(teamId)}", apiKey)

    suspend fun searchAllLeagues(country: String?, sport: String, apiKey: String): TsdbApiResult {
        val path = if (country.isNullOrBlank()) {
            "search_all_leagues.php?s=${enc(sport)}"
        } else {
            "search_all_leagues.php?c=${enc(country)}&s=${enc(sport)}"
        }
        return getPath(path, apiKey)
    }

    suspend fun searchAllTeamsByLeagueName(leagueName: String, apiKey: String): TsdbApiResult =
        getPath("search_all_teams.php?l=${enc(leagueName)}", apiKey)

    suspend fun getPath(pathAndQuery: String, apiKey: String): TsdbApiResult {
        val url = buildUrl(pathAndQuery, apiKey)
        var rateLimited = 0
        var transient = 0
        while (true) {
            val waitMs = limiter.acquireSuspend()
            val resp = transport.execute(url)
            shadowObserver?.invoke("TSDB GET $pathAndQuery -> ${resp.code} (wait=${waitMs}ms)")
            when {
                resp.code == 429 -> {
                    rateLimited++
                    if (rateLimited >= maxRetries) return TsdbApiResult.RateLimited(429)
                    limiter.backoffAfter429Suspend(rateLimited, resp.retryAfterSeconds)
                }
                resp.code == -1 || resp.code == 408 || resp.code in 500..599 -> {
                    transient++
                    if (transient >= maxRetries) return TsdbApiResult.TransientFailure(resp.code)
                    limiter.backoffTransientSuspend(transient)
                }
                resp.code in 200..299 && resp.body != null -> {
                    return TsdbApiResult.Success(resp.code, resp.body)
                }
                resp.code in 200..299 -> {
                    transient++
                    if (transient >= maxRetries) return TsdbApiResult.TransientFailure(resp.code)
                    limiter.backoffTransientSuspend(transient)
                }
                else -> {
                    return TsdbApiResult.PermanentFailure(resp.code)
                }
            }
        }
    }

    fun getPathBlocking(pathAndQuery: String, apiKey: String): TsdbApiResult {
        val url = buildUrl(pathAndQuery, apiKey)
        var rateLimited = 0
        var transient = 0
        while (true) {
            val waitMs = limiter.acquireBlocking()
            val resp = transport.execute(url)
            shadowObserver?.invoke("TSDB GET(blocking) $pathAndQuery -> ${resp.code} (wait=${waitMs}ms)")
            when {
                resp.code == 429 -> {
                    rateLimited++
                    if (rateLimited >= maxRetries) return TsdbApiResult.RateLimited(429)
                    limiter.backoffAfter429Blocking(rateLimited, resp.retryAfterSeconds)
                }
                resp.code == -1 || resp.code == 408 || resp.code in 500..599 -> {
                    transient++
                    if (transient >= maxRetries) return TsdbApiResult.TransientFailure(resp.code)
                    limiter.backoffTransientBlocking(transient)
                }
                resp.code in 200..299 && resp.body != null -> {
                    return TsdbApiResult.Success(resp.code, resp.body)
                }
                resp.code in 200..299 -> {
                    transient++
                    if (transient >= maxRetries) return TsdbApiResult.TransientFailure(resp.code)
                    limiter.backoffTransientBlocking(transient)
                }
                else -> {
                    return TsdbApiResult.PermanentFailure(resp.code)
                }
            }
        }
    }

    private fun buildUrl(pathAndQuery: String, apiKey: String): String {
        val clean = pathAndQuery.trimStart('/')
        require(!clean.contains("searchteams.php", ignoreCase = true)) {
            "searchteams.php is restricted to the identity layer"
        }
        require(!clean.contains("lookup_all_teams.php", ignoreCase = true)) {
            "lookup_all_teams.php ignores league id on demo key; never use for rosters"
        }
        val key = apiKey.ifBlank { DEMO_KEY }
        return "$baseUrl$key/$clean"
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        const val DEFAULT_BASE_URL = "https://www.thesportsdb.com/api/v1/json/"
        const val DEMO_KEY = "123"

        fun normalizeBadgeUrl(url: String?): String? {
            val raw = url?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) } ?: return null
            return raw.replace(
                Regex("^https?://www\\.thesportsdb\\.com/images/", RegexOption.IGNORE_CASE),
                "https://r2.thesportsdb.com/images/"
            )
        }
    }
}
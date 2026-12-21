package com.nuvio.tv.updater

import android.content.Context
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.remote.api.GitHubReleaseApi
import com.nuvio.tv.data.remote.dto.GitHubAssetDto
import com.nuvio.tv.data.remote.dto.GitHubReleaseDto
import com.nuvio.tv.updater.model.AppUpdate
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import retrofit2.Response

internal class NoEligibleUpdateException(channel: UpdateChannel) :
    IllegalStateException("No compatible APK release found for ${channel.storedValue} channel")

@Singleton
class UpdateRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gitHubReleaseApi: GitHubReleaseApi,
    private val okHttpClient: OkHttpClient
) {

    private val fetcherLock = Any()
    private val fallbackFetchers = HashMap<UpdateChannel, GitHubReleaseFallbackFetcher>()

    private fun fallbackFetcherFor(channel: UpdateChannel): GitHubReleaseFallbackFetcher =
        synchronized(fetcherLock) {
            fallbackFetchers.getOrPut(channel) {
                GitHubReleaseFallbackFetcher(
                    cache = UpdateCheckCache(
                        FileUpdateCacheStorage(
                            File(context.filesDir, "update_check_cache_${channel.storedValue}.json")
                        )
                    ),
                    webTransport = OkHttpUpdaterWebTransport(okHttpClient)
                )
            }
        }

    suspend fun getLatestUpdate(channel: UpdateChannel, manualCheck: Boolean = false): Result<AppUpdate> {
        // Test builds are their own app: they update only from the tester-only service, never from
        // the public releases.
        if (BuildConfig.NUVIO_CHANNEL == "test") {
            return runCatching { latestTestBuild(channel) }
        }
        return withContext(Dispatchers.IO) {
            runCatching {
                val owner = BuildConfig.GITHUB_OWNER
                val repo = BuildConfig.GITHUB_REPO

                // L3-style resilient check: ETag-conditional API call, 5-minute manual cache reuse,
                // and a releases.atom fallback when GitHub rate-limits the unauthenticated API (403/429
                // on shared/CGNAT addresses). Raw HTTP codes never reach the user.
                val fetchResult = fallbackFetcherFor(channel).fetch(
                    owner = owner,
                    repo = repo,
                    manualCheck = manualCheck,
                    includePrereleases = channel == UpdateChannel.BETA,
                    // Lazy: the fetcher only invokes this when the manual-cache window does not
                    // already answer the check, so a first manual click costs zero API calls.
                    apiFetcher = { etag ->
                        kotlinx.coroutines.runBlocking { fetchViaApi(owner, repo, channel, etag) }
                    }
                )
                val parsedReleases = when (fetchResult) {
                    is UpdateFetchResult.Success -> fetchResult.releases
                    is UpdateFetchResult.Failure -> error(fetchResult.userMessage)
                }
                val releases = parsedReleases.map { it.toDto() }

                val releaseWithAsset = ReleaseSelector
                    .eligibleReleases(releases, channel)
                    .firstNotNullOfOrNull { release ->
                        AbiSelector.chooseBestApkAsset(release.assets)?.let { asset ->
                            release to asset
                        }
                    }
                    ?: throw NoEligibleUpdateException(channel)
                val (dto, asset) = releaseWithAsset

                val tag = dto.tagName?.takeIf { it.isNotBlank() }
                    ?: dto.name?.takeIf { it.isNotBlank() }
                    ?: error("Release has no tag/name")

                AppUpdate(
                    tag = tag,
                    title = dto.name?.takeIf { it.isNotBlank() } ?: tag,
                    notes = dto.body.orEmpty(),
                    releaseUrl = dto.htmlUrl,
                    assetName = asset.name,
                    assetUrl = asset.browserDownloadUrl,
                    assetSizeBytes = asset.size,
                    assetSha256 = Checksum.fromDigest(asset.digest)
                )
            }
        }
    }

    /** One ETag-conditional GitHub API call, mapped to the fetcher's transport-neutral shape. */
    private suspend fun fetchViaApi(
        owner: String,
        repo: String,
        channel: UpdateChannel,
        ifNoneMatch: String?
    ): Pair<UpdaterHttpResponse, List<ParsedRelease>?> {
        val response: Response<*> = try {
            when (channel) {
                UpdateChannel.STABLE -> gitHubReleaseApi.getLatestRelease(owner, repo, ifNoneMatch)
                UpdateChannel.BETA -> gitHubReleaseApi.getReleases(owner, repo, ifNoneMatch = ifNoneMatch)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            return UpdaterHttpResponse(code = -1) to null
        }
        val headers = response.headers()
        val httpResponse = UpdaterHttpResponse(
            code = response.code(),
            body = null,
            etag = headers["ETag"],
            retryAfter = headers["Retry-After"],
            rateLimitReset = headers["X-RateLimit-Reset"]
        )
        val parsed = if (response.isSuccessful) {
            when (channel) {
                UpdateChannel.STABLE -> (response.body() as? GitHubReleaseDto)?.let { listOf(it.toParsed()) }
                UpdateChannel.BETA -> (response.body() as? List<*>)?.filterIsInstance<GitHubReleaseDto>()?.map { it.toParsed() }
            }
        } else {
            null
        }
        return httpResponse to parsed
    }

    private fun GitHubReleaseDto.toParsed(): ParsedRelease = ParsedRelease(
        tagName = tagName.orEmpty(),
        name = name.orEmpty(),
        body = body.orEmpty(),
        prerelease = prerelease,
        draft = draft,
        htmlUrl = htmlUrl,
        updatedAt = null,
        assets = assets.map { a ->
            ParsedReleaseAsset(
                name = a.name,
                downloadUrl = a.browserDownloadUrl,
                sizeBytes = a.size,
                digest = a.digest
            )
        }
    )

    private fun ParsedRelease.toDto(): GitHubReleaseDto = GitHubReleaseDto(
        tagName = tagName,
        name = name,
        body = body,
        draft = draft,
        prerelease = prerelease,
        htmlUrl = htmlUrl,
        assets = assets.map { a ->
            GitHubAssetDto(
                name = a.name,
                browserDownloadUrl = a.downloadUrl,
                size = a.sizeBytes,
                contentType = null,
                digest = a.digest
            )
        }
    )

    /** The newest test build, from the tester-only service (needs the tester key the build was made with). */
    private suspend fun latestTestBuild(channel: UpdateChannel): AppUpdate = withContext(Dispatchers.IO) {
        val key = BuildConfig.TESTER_KEY
        if (key.isBlank()) throw NoEligibleUpdateException(channel)
        val base = BuildConfig.TEST_UPDATES_URL.trimEnd('/')
        val request = Request.Builder()
            .url("$base/v1/updates/test/latest")
            .header("X-Tester-Key", key)
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            // 404: no test build yet, or this build's key is no longer accepted.
            if (response.code == 404) throw NoEligibleUpdateException(channel)
            if (!response.isSuccessful) error("Couldn't check for test builds (${response.code})")
            val json = JSONObject(response.body?.string() ?: error("Empty test update response"))
            val versionName = json.optString("versionName")
            if (VersionUtils.parse(versionName) == null) error("Test update has no usable version")
            val apk = json.getJSONObject("apk")
            val url = apk.optString("url").takeIf { it.startsWith("https://") }
                ?: error("Test update has no download address")
            AppUpdate(
                tag = versionName,
                title = versionName,
                notes = json.optString("notes"),
                releaseUrl = null,
                assetName = apk.optString("name").ifBlank { "NuvioIPTV-Test.apk" },
                // The download needs the key too; it is sent in the address because the downloader
                // makes a plain request.
                assetUrl = url + (if ('?' in url) "&" else "?") + "key=" + URLEncoder.encode(key, "UTF-8"),
                assetSizeBytes = apk.optLong("size", -1L).takeIf { it > 0 },
                assetSha256 = Checksum.fromDigest(apk.optString("sha256"))
            )
        }
    }
}

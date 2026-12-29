package com.nuvio.tv.updater

import android.content.Context
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.remote.api.GitHubReleaseApi
import com.nuvio.tv.data.remote.dto.GitHubAssetDto
import com.nuvio.tv.data.remote.dto.GitHubReleaseDto
import com.nuvio.tv.updater.model.AppUpdate
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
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
        return withContext(Dispatchers.IO) {
            runCatching {
                check(BuildConfig.IS_IPTV_ONLY) {
                    "Refusing to run Mistral updater in non-IPTV build"
                }
                val pkg = context.packageName
                check(pkg == "dev.mistral.tv" || pkg.startsWith("dev.mistral.tv.")) {
                    "Refusing to check Mistral updates from unexpected package: $pkg"
                }
                val owner = BuildConfig.GITHUB_OWNER
                val repo = BuildConfig.GITHUB_REPO
                check(repo == "Mistral-Releases") {
                    "Refusing to check updates from unexpected repository: $owner/$repo"
                }

                // Never falls back to NuvioCast's tester service.
                val fetchResult = fallbackFetcherFor(channel).fetch(
                    owner = owner,
                    repo = repo,
                    manualCheck = manualCheck,
                    includePrereleases = channel == UpdateChannel.BETA,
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
}
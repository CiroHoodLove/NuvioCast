package com.nuvio.tv.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicLong

class UpdaterFallbackGateATest {

    private val sampleAtom = """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <title>Release notes from nuvio</title>
          <entry>
            <id>tag:github.com,2008:Repository/1/v2.1.0-beta.2</id>
            <updated>2026-12-19T10:00:00Z</updated>
            <link rel="alternate" type="text/html" href="https://github.com/nuvio/nuvio-tv/releases/tag/v2.1.0-beta.2"/>
            <title>v2.1.0-beta.2 Test Build</title>
            <content type="html">&lt;p&gt;Test notes&lt;/p&gt;</content>
          </entry>
          <entry>
            <id>tag:github.com,2008:Repository/1/v2.0.5</id>
            <updated>2026-12-15T10:00:00Z</updated>
            <link rel="alternate" type="text/html" href="https://github.com/nuvio/nuvio-tv/releases/tag/v2.0.5"/>
            <title>Nuvio v2.0.5</title>
            <content type="html">&lt;p&gt;Stable release&lt;/p&gt;</content>
          </entry>
        </feed>
    """.trimIndent()

    private val betaAssetsHtml = """
        <ul>
          <li><a href="/nuvio/nuvio-tv/releases/download/v2.1.0-beta.2/nuvio-v2.1.0-beta.2-arm64-v8a.apk">arm64</a></li>
          <li><a href="/nuvio/nuvio-tv/releases/download/v2.1.0-beta.2/nuvio-v2.1.0-beta.2-armeabi-v7a.apk">armv7</a></li>
        </ul>
    """.trimIndent()

    private val stableAssetsHtml = """
        <ul>
          <li><a href="/nuvio/nuvio-tv/releases/download/v2.0.5/nuvio-v2.0.5-arm64-v8a.apk">arm64</a></li>
          <li><a href="/nuvio/nuvio-tv/releases/download/v2.0.5/nuvio-v2.0.5-universal.apk">universal</a></li>
        </ul>
    """.trimIndent()

    @Test
    fun `atom parsing extracts tags prerelease markers and ABI-matched assets`() {
        val entries = GitHubAtomFeedParser.parseAtom(sampleAtom)
        assertEquals(2, entries.size)
        assertEquals("v2.1.0-beta.2", entries[0].tagName)
        assertTrue(entries[0].prerelease)
        assertEquals("v2.0.5", entries[1].tagName)
        assertFalse(entries[1].prerelease)

        // HTML tag badge fallback catches prereleases without semver suffix
        assertTrue(GitHubAtomFeedParser.isTagHtmlPrerelease("""<span class="Label Label--warning">Pre-release</span>"""))
        assertFalse(GitHubAtomFeedParser.isTagHtmlPrerelease("""<span class="Label">Latest</span>"""))

        val betaAssets = GitHubAtomFeedParser.parseExpandedAssetsHtml(betaAssetsHtml, "v2.1.0-beta.2")
        assertEquals(2, betaAssets.size)
        assertEquals(
            "nuvio-v2.1.0-beta.2-arm64-v8a.apk",
            AbiAssetPicker.pickBestApk(betaAssets, listOf("arm64-v8a", "armeabi-v7a"))?.name,
        )
        assertEquals(
            "nuvio-v2.1.0-beta.2-armeabi-v7a.apk",
            AbiAssetPicker.pickBestApk(betaAssets, listOf("armeabi-v7a"))?.name,
        )

        val stableAssets = GitHubAtomFeedParser.parseExpandedAssetsHtml(stableAssetsHtml, "v2.0.5")
        assertEquals(
            "nuvio-v2.0.5-universal.apk",
            AbiAssetPicker.pickBestApk(stableAssets, listOf("x86_64"))?.name,
        )
    }

    @Test
    fun `403 and 429 from API transparently fall back to releases atom`() {
        val now = AtomicLong(1_797_681_600_000L)
        val cache = UpdateCheckCache(InMemoryUpdateCacheStorage())
        val transport = object : UpdaterWebTransport {
            override fun get(url: String, headers: Map<String, String>): UpdaterHttpResponse = when {
                url.endsWith("/releases.atom") -> UpdaterHttpResponse(200, sampleAtom)
                url.endsWith("/releases/tag/v2.0.5") -> UpdaterHttpResponse(200, "<html>Latest</html>")
                url.endsWith("/releases/expanded_assets/v2.1.0-beta.2") -> UpdaterHttpResponse(200, betaAssetsHtml)
                url.endsWith("/releases/expanded_assets/v2.0.5") -> UpdaterHttpResponse(200, stableAssetsHtml)
                else -> UpdaterHttpResponse(404)
            }
        }
        val fetcher = GitHubReleaseFallbackFetcher(cache, transport, nowMs = { now.get() })

        val result = fetcher.fetch(
            owner = "nuvio",
            repo = "nuvio-tv",
            manualCheck = false,
            includePrereleases = true,
        ) {
            UpdaterHttpResponse(code = 403, rateLimitReset = "1797685200") to null
        }

        assertTrue(result is UpdateFetchResult.Success)
        val ok = result as UpdateFetchResult.Success
        assertTrue(ok.fromAtomFallback)
        assertFalse(ok.fromCache)
        assertEquals(2, ok.releases.size)
        // Stable vs Beta filtering preserves prerelease flags
        val stableOnly = ok.releases.filterNot { it.prerelease }
        assertEquals(listOf("v2.0.5"), stableOnly.map { it.tagName })
        assertEquals(2, ok.releases[0].assets.size)
    }

    @Test
    fun `ETag 304 reuses cached releases and 5-minute manual cache only bypasses when forced twice`() {
        val now = AtomicLong(1_797_681_600_000L)
        val cache = UpdateCheckCache(InMemoryUpdateCacheStorage())
        val emptyWeb = object : UpdaterWebTransport {
            override fun get(url: String, headers: Map<String, String>) = UpdaterHttpResponse(503)
        }
        val fetcher = GitHubReleaseFallbackFetcher(cache, emptyWeb, nowMs = { now.get() })

        val initialReleases = listOf(
            ParsedRelease("v2.0.5", "v2.0.5", "notes", prerelease = false)
        )

        // 1. Initial 200 OK caches ETag "etag-1"
        val first = fetcher.fetch("nuvio", "nuvio-tv", manualCheck = false, includePrereleases = false) {
            UpdaterHttpResponse(code = 200, etag = "\"etag-1\"") to initialReleases
        }
        assertTrue(first is UpdateFetchResult.Success)

        // 2. Manual check 2 minutes later -> reuses cache without hitting API
        now.addAndGet(2 * 60_000L)
        var apiCalls = 0
        val manual1 = fetcher.fetch("nuvio", "nuvio-tv", manualCheck = true, includePrereleases = false) {
            apiCalls++
            UpdaterHttpResponse(code = 200) to emptyList()
        }
        assertEquals(0, apiCalls)
        assertTrue((manual1 as UpdateFetchResult.Success).fromCache)

        // 3. Second manual check inside 5 minutes ("forced twice") -> hits API with If-None-Match, gets 304
        now.addAndGet(30_000L)
        var seenIfNoneMatch: String? = null
        val manual2 = fetcher.fetch("nuvio", "nuvio-tv", manualCheck = true, includePrereleases = false) { etag ->
            apiCalls++
            seenIfNoneMatch = etag
            UpdaterHttpResponse(code = 304) to null
        }
        assertEquals(1, apiCalls)
        assertEquals("\"etag-1\"", seenIfNoneMatch)
        assertTrue((manual2 as UpdateFetchResult.Success).fromCache)
        assertEquals("v2.0.5", manual2.releases.single().tagName)
    }

    @Test
    fun `rate limit error formats Retry-After or X-RateLimit-Reset without raw HTTP codes`() {
        val now = AtomicLong(1_797_681_600_000L) // 2026-12-19 12:00:00 UTC
        val cache = UpdateCheckCache(InMemoryUpdateCacheStorage())
        val failingWeb = object : UpdaterWebTransport {
            override fun get(url: String, headers: Map<String, String>) = UpdaterHttpResponse(503)
        }
        val fetcher = GitHubReleaseFallbackFetcher(
            cache = cache,
            webTransport = failingWeb,
            nowMs = { now.get() },
            timeZone = TimeZone.getTimeZone("UTC"),
        )

        // Reset at 12:45 UTC (1_797_684_300)
        val res = fetcher.fetch("nuvio", "nuvio-tv", manualCheck = false, includePrereleases = false) {
            UpdaterHttpResponse(code = 403, rateLimitReset = "1797684300") to null
        }
        assertTrue(res is UpdateFetchResult.Failure)
        val msg = (res as UpdateFetchResult.Failure).userMessage
        assertEquals("GitHub is rate-limiting update checks, retry at 12:45", msg)
        assertFalse(msg.contains("403"))
        assertFalse(msg.contains("429"))

        // Retry-After: 900 seconds -> 12:15 UTC
        val msgRetryAfter = UpdateErrorFormatter.formatRateLimitMessage(
            retryAfterHeader = "900",
            rateLimitResetHeader = null,
            nowMs = now.get(),
            timeZone = TimeZone.getTimeZone("UTC"),
        )
        assertEquals("GitHub is rate-limiting update checks, retry at 12:15", msgRetryAfter)
        assertNotNull(UpdateErrorFormatter.sanitizeUserMessage("error 403 github api"))
        assertFalse(UpdateErrorFormatter.sanitizeUserMessage("error 403 github api").contains("403"))
    }
}
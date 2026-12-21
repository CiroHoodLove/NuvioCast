package com.nuvio.tv.livetv.sports.load

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

/**
 * .43 verdict Gate A: federation-badge byte caps, policy rejections, disk-key
 * legality, sink-failure tolerance, and start-spacing pipelining.
 */
class CrestDemandGateATest {

    private class FakeClock(var nowMs: Long = 1_000_000L) {
        fun get(): Long = nowMs
        fun sleep(ms: Long) { nowMs += ms }
    }

    private class FakeDiskCache(private val failPuts: Boolean = false) : CrestDiskCacheSink {
        val data = LinkedHashMap<String, ByteArray>()
        override fun contains(diskKey: String): Boolean = diskKey in data
        override fun put(diskKey: String, bytes: ByteArray): Boolean {
            if (failPuts) return false
            data[diskKey] = bytes
            return true
        }
    }

    private class FakeHttpClient(
        private val handler: (String) -> CrestHttpResponse
    ) : CrestHttpClient {
        val requestedUrls = mutableListOf<String>()
        override fun get(url: String): CrestHttpResponse {
            requestedUrls.add(url)
            return handler(url)
        }
    }

    private fun pngBytes(width: Int, height: Int, totalSize: Int): ByteArray {
        val bytes = ByteArray(totalSize)
        bytes[0] = 0x89.toByte(); bytes[1] = 0x50.toByte(); bytes[2] = 0x4E.toByte(); bytes[3] = 0x47.toByte()
        bytes[4] = 0x0D.toByte(); bytes[5] = 0x0A.toByte(); bytes[6] = 0x1A.toByte(); bytes[7] = 0x0A.toByte()
        bytes[11] = 13
        bytes[12] = 'I'.code.toByte(); bytes[13] = 'H'.code.toByte(); bytes[14] = 'D'.code.toByte(); bytes[15] = 'R'.code.toByte()
        bytes[16] = ((width ushr 24) and 0xFF).toByte(); bytes[17] = ((width ushr 16) and 0xFF).toByte()
        bytes[18] = ((width ushr 8) and 0xFF).toByte(); bytes[19] = (width and 0xFF).toByte()
        bytes[20] = ((height ushr 24) and 0xFF).toByte(); bytes[21] = ((height ushr 16) and 0xFF).toByte()
        bytes[22] = ((height ushr 8) and 0xFF).toByte(); bytes[23] = (height and 0xFF).toByte()
        return bytes
    }

    private fun nationalIdentity(tsdbId: String, espnId: String, iso: String): TeamIdentity = TeamIdentity(
        key = "tsdb:$tsdbId",
        kind = TeamKind.NATIONAL,
        iso = iso,
        tsdbId = tsdbId,
        espnId = espnId,
        evidence = setOf(Evidence.SEED_ID),
        verifiedAt = 1000L,
        normalizedName = "national $iso",
        country = iso,
    )

    private fun tempFile(): File {
        val dir = Files.createTempDirectory("crest-demand-test").toFile()
        dir.deleteOnExit()
        return File(dir, CrestStore.FILE_NAME)
    }

    private fun fetcherFor(
        clock: FakeClock,
        disk: FakeDiskCache,
        http: FakeHttpClient,
        identity: TeamIdentity,
        url: String,
    ): CrestFetcher = fetcherAndStore(clock, disk, http, identity, url).first

    private fun fetcherAndStore(
        clock: FakeClock,
        disk: FakeDiskCache,
        http: FakeHttpClient,
        identity: TeamIdentity,
        url: String,
    ): Pair<CrestFetcher, CrestStore> {
        val store = CrestStore(tempFile(), CrestIndex(clockMs = clock::get), clockMs = clock::get)
        val urls = CrestUrlRegistry()
        urls.putFromEvent(
            identity.key, CrestProvider.TSDB, url,
            ProviderTeamRecord(CrestProvider.TSDB, identity.tsdbId, identity.kind, identity.normalizedName, identity.country),
        )
        return CrestFetcher(store, urls, http, disk, clock::get, clock::sleep) to store
    }

    @Test
    fun zambiaSizedFederationBadgeDownloadsUnderNewCap() {
        val clock = FakeClock()
        val png = pngBytes(512, 512, 286_950) // Zambia's real TSDB badge size
        val http = FakeHttpClient {
            CrestHttpResponse(200, "image/png", png.size.toLong(), null, ByteArrayInputStream(png))
        }
        val id = nationalIdentity("136476", "4277", "ZAM")
        val fetcher = fetcherFor(clock, FakeDiskCache(), http, id, "https://r2.thesportsdb.com/zambia.png")
        // Both demand (visible) and refresh requests must accept the badge now.
        assertTrue(fetcher.fetch(CrestRequest(id, isVisible = true, isFollowed = false)) is CrestFetchOutcome.Downloaded)
    }

    @Test
    fun overCapIsRetryablePolicyNeverDefinitiveMiss() {
        val clock = FakeClock()
        val png = pngBytes(512, 512, 64)
        val http = FakeHttpClient {
            // Declared length over the cap: policy rejection, not a provider miss.
            CrestHttpResponse(200, "image/png", 2_000_000L, null, ByteArrayInputStream(png))
        }
        val id = nationalIdentity("136499", "5779", "BDI")
        val fetcher = fetcherFor(clock, FakeDiskCache(), http, id, "https://r2.thesportsdb.com/burundi.png")
        val outcome = fetcher.fetch(CrestRequest(id, isVisible = true, isFollowed = false))
        assertTrue(outcome is CrestFetchOutcome.RetryableFailure)
        assertFalse(outcome is CrestFetchOutcome.Missed)
    }

    @Test
    fun diskSinkFailureStillRecordsResolvedCrest() {
        val clock = FakeClock()
        val png = pngBytes(512, 512, 129_790) // Togo's real TSDB badge size
        val http = FakeHttpClient {
            CrestHttpResponse(200, "image/png", png.size.toLong(), null, ByteArrayInputStream(png))
        }
        val id = nationalIdentity("136484", "4356", "TOG")
        val fetcher = fetcherFor(clock, FakeDiskCache(failPuts = true), http, id, "https://r2.thesportsdb.com/togo.png")
        val outcome = fetcher.fetch(CrestRequest(id, isVisible = true, isFollowed = false))
        assertTrue(outcome is CrestFetchOutcome.Downloaded)
        assertEquals(CrestStatus.RESOLVED, (outcome as CrestFetchOutcome.Downloaded).ref.status)
    }

    @Test
    fun diskKeyIsDiskLruCacheLegal() {
        val key = CrestFetcher.buildDiskKey(CrestProvider.TSDB, "tsdb:136476", "https://r2.thesportsdb.com/x.png")
        assertTrue(key.matches(Regex("[a-z0-9_-]{1,120}")))
    }

    @Test
    fun burundiAndTogoSizedBadgesDownloadOnRefreshPath() {
        // Refresh (isVisible=false) previously capped at 96 KB, rejecting both
        // real badges; the refresh cap is now legacy parity (1.5 MB).
        val clock = FakeClock()
        val burundi = pngBytes(512, 512, 213_958)
        val httpB = FakeHttpClient {
            CrestHttpResponse(200, "image/png", burundi.size.toLong(), null, ByteArrayInputStream(burundi))
        }
        val idB = nationalIdentity("136499", "5779", "BDI")
        val fetcherB = fetcherFor(clock, FakeDiskCache(), httpB, idB, "https://r2.thesportsdb.com/burundi.png")
        assertTrue(fetcherB.fetch(CrestRequest(idB, isVisible = false, isFollowed = false)) is CrestFetchOutcome.Downloaded)

        val togo = pngBytes(512, 512, 129_790)
        val httpT = FakeHttpClient {
            CrestHttpResponse(200, "image/png", togo.size.toLong(), null, ByteArrayInputStream(togo))
        }
        val idT = nationalIdentity("136484", "4356", "TOG")
        val fetcherT = fetcherFor(clock, FakeDiskCache(), httpT, idT, "https://r2.thesportsdb.com/togo.png")
        assertTrue(fetcherT.fetch(CrestRequest(idT, isVisible = false, isFollowed = false)) is CrestFetchOutcome.Downloaded)
    }

    @Test
    fun overCapRecordsNoIndexEntry() {
        val clock = FakeClock()
        val png = pngBytes(512, 512, 64)
        val http = FakeHttpClient {
            CrestHttpResponse(200, "image/png", 2_000_000L, null, ByteArrayInputStream(png))
        }
        val id = nationalIdentity("136499", "5779", "BDI")
        val (fetcher, store) = fetcherAndStore(clock, FakeDiskCache(), http, id, "https://r2.thesportsdb.com/burundi.png")
        val outcome = fetcher.fetch(CrestRequest(id, isVisible = false, isFollowed = false))
        assertTrue(outcome is CrestFetchOutcome.RetryableFailure)
        // Policy rejection must leave no trace in the index: no miss, no
        // negative cache, nothing for ConfirmedMiss gating to latch onto.
        assertNull(store.index.get(id.key))
    }

    @Test
    fun chunkedStreamOverCapIsRetryableAndRecordsNothing() {
        val clock = FakeClock()
        // Chunked transfer: no declared length, stream itself exceeds the cap.
        val big = pngBytes(512, 512, 1_600_000)
        val http = FakeHttpClient {
            CrestHttpResponse(200, "image/png", null, null, ByteArrayInputStream(big))
        }
        val id = nationalIdentity("136476", "4277", "ZAM")
        val (fetcher, store) = fetcherAndStore(clock, FakeDiskCache(), http, id, "https://r2.thesportsdb.com/zambia.png")
        val outcome = fetcher.fetch(CrestRequest(id, isVisible = true, isFollowed = false))
        assertTrue(outcome is CrestFetchOutcome.RetryableFailure)
        assertEquals("STREAM_OVER_CAP", (outcome as CrestFetchOutcome.RetryableFailure).reason)
        assertNull(store.index.get(id.key))
    }

    @Test
    fun cap2SignatureClearsPoisonedMiss() {
        val clock = FakeClock()
        val store = CrestStore(tempFile(), CrestIndex(clockMs = clock::get), clockMs = clock::get)
        val id = nationalIdentity("136476", "4277", "ZAM")
        // A miss recorded under the old (pre-cap2) signature, as .41 wrote it.
        store.recordMiss(id.key, id.kind, CrestProvider.TSDB, "CONTENT_LENGTH_OVER_CAP", "TSDB:136476|ESPN:4277")
        val plan = CrestRouter.plan(id, CrestAttemptState.NONE)
        val newSig = CrestStore.candidateSignature(plan)
        assertTrue(newSig.endsWith("|cap2"))
        assertFalse(store.isNegativeCached(id.key, id.kind, newSig, clock.nowMs))
    }
}

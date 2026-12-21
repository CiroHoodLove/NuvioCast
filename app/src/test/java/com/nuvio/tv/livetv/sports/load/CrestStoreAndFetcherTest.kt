package com.nuvio.tv.livetv.sports.load

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

class CrestStoreAndFetcherTest {

    private class FakeClock(var nowMs: Long = 1_000_000L) {
        fun get(): Long = nowMs
        fun sleep(ms: Long) {
            nowMs += ms
        }
    }

    private class FakeDiskCache : CrestDiskCacheSink {
        val data = LinkedHashMap<String, ByteArray>()
        override fun contains(diskKey: String): Boolean = diskKey in data
        override fun put(diskKey: String, bytes: ByteArray): Boolean {
            data[diskKey] = bytes
            return true
        }
    }

    private class FakeHttpClient(
        private val handler: (String) -> CrestHttpResponse
    ) : CrestHttpClient {
        val requestedUrls = mutableListOf<String>()
        val startTimesMs = mutableListOf<Long>()
        var clock: FakeClock? = null

        override fun get(url: String): CrestHttpResponse {
            requestedUrls.add(url)
            clock?.let { startTimesMs.add(it.nowMs) }
            return handler(url)
        }
    }

    private fun validPngBytes(width: Int = 64, height: Int = 64): ByteArray {
        val bytes = ByteArray(32)
        // PNG signature
        bytes[0] = 0x89.toByte()
        bytes[1] = 0x50.toByte()
        bytes[2] = 0x4E.toByte()
        bytes[3] = 0x47.toByte()
        bytes[4] = 0x0D.toByte()
        bytes[5] = 0x0A.toByte()
        bytes[6] = 0x1A.toByte()
        bytes[7] = 0x0A.toByte()
        // IHDR length = 13
        bytes[11] = 13
        bytes[12] = 'I'.code.toByte()
        bytes[13] = 'H'.code.toByte()
        bytes[14] = 'D'.code.toByte()
        bytes[15] = 'R'.code.toByte()
        // Width big-endian
        bytes[16] = ((width ushr 24) and 0xFF).toByte()
        bytes[17] = ((width ushr 16) and 0xFF).toByte()
        bytes[18] = ((width ushr 8) and 0xFF).toByte()
        bytes[19] = (width and 0xFF).toByte()
        // Height big-endian
        bytes[20] = ((height ushr 24) and 0xFF).toByte()
        bytes[21] = ((height ushr 16) and 0xFF).toByte()
        bytes[22] = ((height ushr 8) and 0xFF).toByte()
        bytes[23] = (height and 0xFF).toByte()
        return bytes
    }

    private fun clubIdentity(tsdbId: String, espnId: String? = null): TeamIdentity = TeamIdentity(
        key = "tsdb:$tsdbId",
        kind = TeamKind.CLUB,
        iso = null,
        tsdbId = tsdbId,
        espnId = espnId,
        evidence = setOf(Evidence.DOMESTIC_LEAGUE),
        verifiedAt = 1000L,
        normalizedName = "club $tsdbId",
        country = "Algeria"
    )

    private fun tempFile(): File {
        val dir = Files.createTempDirectory("crest-store-test").toFile()
        dir.deleteOnExit()
        return File(dir, CrestStore.FILE_NAME)
    }

    @Test
    fun resolvedCrestCostsZeroNetworkOnRevisit() {
        val clock = FakeClock()
        val file = tempFile()
        val index = CrestIndex(clockMs = clock::get)
        val store = CrestStore(file, index, clockMs = clock::get)
        val urls = CrestUrlRegistry()
        val disk = FakeDiskCache()
        val png = validPngBytes(64, 64)
        val http = FakeHttpClient {
            CrestHttpResponse(200, "image/png", png.size.toLong(), null, ByteArrayInputStream(png))
        }.also { it.clock = clock }

        val id = clubIdentity("139001")
        urls.putFromEvent(
            id.key,
            CrestProvider.TSDB,
            "https://cdn.example/usma.png",
            ProviderTeamRecord(CrestProvider.TSDB, "139001", TeamKind.CLUB, id.normalizedName, id.country)
        )

        val fetcher = CrestFetcher(store, urls, http, disk, clock::get, clock::sleep)

        val first = fetcher.fetch(CrestRequest(id, isVisible = true, isFollowed = true, rowIndex = 0))
        assertTrue(first is CrestFetchOutcome.Downloaded)
        assertEquals(1, http.requestedUrls.size)

        // Simulate app restart: reload store from disk JSONL
        val reloadedIndex = CrestIndex(clockMs = clock::get)
        val reloadedStore = CrestStore(file, reloadedIndex, clockMs = clock::get)
        assertEquals(1, reloadedStore.load())
        val reloadedFetcher = CrestFetcher(reloadedStore, urls, http, disk, clock::get, clock::sleep)

        val second = reloadedFetcher.fetch(CrestRequest(id, isVisible = true, isFollowed = true, rowIndex = 0))
        assertTrue(second is CrestFetchOutcome.CacheHit)
        assertEquals(1, http.requestedUrls.size) // I9: ZERO additional network calls
    }

    @Test
    fun negativeCacheLadderAndClearOnCandidateChange() {
        val clock = FakeClock(nowMs = 10_000L)
        val store = CrestStore(tempFile(), CrestIndex(clockMs = clock::get), clockMs = clock::get)

        val m1 = store.recordMiss("tsdb:1", TeamKind.CLUB, CrestProvider.TSDB, "HTTP_404", "TSDB:1")
        assertEquals(1, m1.missCount)
        assertEquals(10_000L + CrestStore.MISS_WAIT_1_MS, m1.missUntil)
        assertTrue(store.isNegativeCached("tsdb:1", TeamKind.CLUB, "TSDB:1", clock.nowMs + 1000L))

        clock.nowMs += CrestStore.MISS_WAIT_1_MS + 1L
        assertFalse(store.isNegativeCached("tsdb:1", TeamKind.CLUB, "TSDB:1", clock.nowMs))

        val m2 = store.recordMiss("tsdb:1", TeamKind.CLUB, CrestProvider.TSDB, "HTTP_404", "TSDB:1")
        assertEquals(2, m2.missCount)
        assertEquals(clock.nowMs + CrestStore.MISS_WAIT_2_MS, m2.missUntil)

        clock.nowMs += CrestStore.MISS_WAIT_2_MS + 1L
        val m3 = store.recordMiss("tsdb:1", TeamKind.CLUB, CrestProvider.TSDB, "HTTP_404", "TSDB:1")
        assertEquals(3, m3.missCount)
        assertEquals(clock.nowMs + CrestStore.MISS_WAIT_3_MS, m3.missUntil)

        // New candidate signature clears the negative cache immediately
        assertFalse(store.isNegativeCached("tsdb:1", TeamKind.CLUB, "TSDB:1|ESPN:999", clock.nowMs))
        assertFalse(store.index.get("tsdb:1") != null)
    }

    @Test
    fun http429IsRetryableAndNeverRecordsMiss() {
        val clock = FakeClock()
        val store = CrestStore(tempFile(), CrestIndex(clockMs = clock::get), clockMs = clock::get)
        val urls = CrestUrlRegistry()
        val disk = FakeDiskCache()
        val http = FakeHttpClient {
            CrestHttpResponse(429, "text/plain", 0L, 12L, ByteArrayInputStream(ByteArray(0)))
        }
        val id = clubIdentity("139005")
        urls.putFromEvent(
            id.key,
            CrestProvider.TSDB,
            "https://cdn.example/429.png",
            ProviderTeamRecord(CrestProvider.TSDB, "139005", TeamKind.CLUB, id.normalizedName, id.country)
        )

        val fetcher = CrestFetcher(store, urls, http, disk, clock::get, clock::sleep)
        val out = fetcher.fetch(CrestRequest(id, isVisible = true, isFollowed = false))
        assertTrue(out is CrestFetchOutcome.RetryableFailure)
        assertEquals(12_000L, (out as CrestFetchOutcome.RetryableFailure).retryAfterMs)
        assertEquals(0, store.index.size())
    }

    @Test
    fun indexEnforcesMaxEntriesAndMaxBytesCaps() {
        val clock = FakeClock()
        val entryCapIndex = CrestIndex(maxEntries = 3000, maxBytes = 10_000_000L, clockMs = clock::get)
        for (i in 0 until 3050) {
            entryCapIndex.put(
                CrestRef(
                    key = "tsdb:$i",
                    kind = TeamKind.CLUB,
                    provider = CrestProvider.TSDB,
                    url = "https://cdn/$i.png",
                    diskKey = "d:$i",
                    bytes = 1000,
                    status = if (i < 100) CrestStatus.MISS else CrestStatus.RESOLVED,
                    resolvedAt = i.toLong(),
                    missUntil = if (i < 100) clock.nowMs - 10L else 0L, // expired MISS evicted first
                    missCount = if (i < 100) 1 else 0
                ),
                emitChange = false
            )
        }
        assertEquals(3000, entryCapIndex.size())
        // First 50 expired MISS entries were evicted before any RESOLVED entry
        assertEquals(null, entryCapIndex.get("tsdb:0"))
        assertNotNull(entryCapIndex.get("tsdb:3049"))

        val byteCapIndex = CrestIndex(maxEntries = 3000, maxBytes = 1_048_576L, clockMs = clock::get)
        val bigUrl = "https://cdn.example/" + "a".repeat(2000)
        for (i in 0 until 500) {
            byteCapIndex.put(
                CrestRef(
                    key = "tsdb:$i",
                    kind = TeamKind.CLUB,
                    provider = CrestProvider.TSDB,
                    url = bigUrl,
                    diskKey = "dk:$i",
                    bytes = 5000,
                    status = CrestStatus.RESOLVED,
                    resolvedAt = i.toLong(),
                    missUntil = 0L,
                    missCount = 0
                ),
                emitChange = false
            )
        }
        assertTrue(byteCapIndex.estimatedHeapBytes() <= 1_048_576L)
    }

    @Test
    fun jsonlCompactionAndCrashMidAppendTolerance() {
        val clock = FakeClock()
        val file = tempFile()
        val index = CrestIndex(clockMs = clock::get)
        val store = CrestStore(file, index, clockMs = clock::get, minCompactRecords = 4)

        // Repeatedly overwrite same key to force compaction at 2x live size.
        // With minCompactRecords=4 the 4th append compacts (4 -> 1 record) and the
        // 7th appends compacts again, leaving exactly 1 record on disk.
        for (i in 1..7) {
            store.recordResolved(
                key = "tsdb:1",
                kind = TeamKind.CLUB,
                provider = CrestProvider.TSDB,
                url = "https://cdn/$i.png",
                diskKey = "dk:$i",
                bytes = 1234,
                candidateSignature = "TSDB:1"
            )
        }
        assertTrue(store.diskRecordCount() <= 2)

        // Simulate mid-append crash leaving a truncated JSON line at EOF
        file.appendText("{\"op\":\"put\",\"key\":\"tsdb:corrupt")

        val reloaded = CrestStore(file, CrestIndex(clockMs = clock::get), clockMs = clock::get)
        assertEquals(1, reloaded.load())
        assertEquals("https://cdn/7.png", reloaded.index.get("tsdb:1")?.url)
    }

    @Test
    fun validationRejectsBadContentTypeOverCapAndSmallDimensions() {
        val clock = FakeClock()
        val store = CrestStore(tempFile(), CrestIndex(clockMs = clock::get), clockMs = clock::get)
        val urls = CrestUrlRegistry()
        val disk = FakeDiskCache()
        val tooBig = validPngBytes(64, 64) + ByteArray(CrestFetcher.MAX_BYTES_REFRESH + 10)
        val tooSmall = validPngBytes(16, 16)

        val responses = mapOf(
            "https://cdn/html" to CrestHttpResponse(200, "text/html", 10L, null, ByteArrayInputStream("hi".toByteArray())),
            "https://cdn/big" to CrestHttpResponse(200, "image/png", null, null, ByteArrayInputStream(tooBig)),
            "https://cdn/small" to CrestHttpResponse(200, "image/png", tooSmall.size.toLong(), null, ByteArrayInputStream(tooSmall))
        )
        val http = FakeHttpClient { responses.getValue(it) }.also { it.clock = clock }
        val fetcher = CrestFetcher(store, urls, http, disk, clock::get, clock::sleep, minSpacingMs = 250L)

        for ((idx, pair) in listOf("html", "big", "small").withIndex()) {
            val id = clubIdentity("${200 + idx}")
            urls.putFromEvent(
                id.key,
                CrestProvider.TSDB,
                "https://cdn/$pair",
                ProviderTeamRecord(CrestProvider.TSDB, id.tsdbId, TeamKind.CLUB, id.normalizedName, id.country)
            )
            // Refresh (isVisible = false) enforces 96 KB cap
            val out = fetcher.fetch(CrestRequest(id, isVisible = false, isFollowed = false))
            assertTrue("Expected miss for $pair, got $out", out is CrestFetchOutcome.Missed)
        }

        // Verify >= 250 ms spacing between starts
        assertTrue(http.startTimesMs[1] - http.startTimesMs[0] >= 250L)
        assertTrue(http.startTimesMs[2] - http.startTimesMs[1] >= 250L)
    }

    @Test
    fun visibleFirstOrderingAndRosterFilteringAndPrecedence() {
        val requests = listOf(
            CrestRequest(clubIdentity("1"), isVisible = false, isFollowed = false, rowIndex = 12),
            CrestRequest(clubIdentity("2"), isVisible = false, isFollowed = false, rowIndex = 6),  // within +2 lookahead!
            CrestRequest(clubIdentity("3"), isVisible = true, isFollowed = false, rowIndex = 2),
            CrestRequest(clubIdentity("4"), isVisible = true, isFollowed = true, rowIndex = 4),
            CrestRequest(clubIdentity("5"), isVisible = false, isFollowed = true, rowIndex = 15)
        )
        val ordered = CrestOrderQueue.order(requests, visibleRowRange = 0..4, lookaheadRows = 2)
            .map { it.identity.tsdbId }
        assertEquals(listOf("4", "3", "2", "5", "1"), ordered)

        // Roster filtering (Gate P P2: 24 rows -> only current-season members)
        val registry = CrestUrlRegistry()
        registry.putFromRoster(
            rosterEntries = listOf(
                RosterTeamBadge("10", "Current Club", "Algeria", "https://cdn/roster10.png", TeamKind.CLUB),
                RosterTeamBadge("99", "Historical Club", "Algeria", "https://cdn/roster99.png", TeamKind.CLUB)
            ),
            currentSeasonMemberIds = setOf("10")
        )
        assertNotNull(registry.get("tsdb:10", CrestProvider.TSDB))
        assertEquals(null, registry.get("tsdb:99", CrestProvider.TSDB))

        // Event URL overrides roster URL (EVENT_RESPONSE precedence)
        registry.putFromEvent(
            "tsdb:10",
            CrestProvider.TSDB,
            "https://cdn/event10.png",
            ProviderTeamRecord(CrestProvider.TSDB, "10", TeamKind.CLUB, "current club", "Algeria")
        )
        assertEquals("https://cdn/event10.png", registry.get("tsdb:10", CrestProvider.TSDB)?.url)

        // TEAM_ID rejected for unfollowed, non-visible team
        assertFalse(
            registry.putFromTeamIdLookup(
                "tsdb:77",
                CrestProvider.TSDB,
                "https://cdn/team77.png",
                ProviderTeamRecord(CrestProvider.TSDB, "77", TeamKind.CLUB, "other", "Algeria"),
                isFollowedOrVisible = false
            )
        )
    }

    @Test
    fun tsdbImageNormalisationAndSeedPrecedence() {
        // Host normalisation: www.thesportsdb.com/images 404s; r2 serves (matches SportsLogoResolver/SportsTsdbTable).
        assertEquals(
            "https://r2.thesportsdb.com/images/media/team/badge/x.png",
            CrestUrlRegistry.tsdbImage("http://www.thesportsdb.com/images/media/team/badge/x.png")
        )
        assertEquals(
            "https://r2.thesportsdb.com/images/media/team/badge/x.png",
            CrestUrlRegistry.tsdbImage("https://www.thesportsdb.com/images/media/team/badge/x.png")
        )
        assertEquals(
            "https://r2.thesportsdb.com/images/media/team/badge/x.png",
            CrestUrlRegistry.tsdbImage("https://r2.thesportsdb.com/images/media/team/badge/x.png")
        )
        assertEquals("https://cdn.example/a.png", CrestUrlRegistry.tsdbImage("https://cdn.example/a.png"))

        val seed = NationalSeed.fromJson(
            """
            [
              {"iso": "ALG", "espnId": "624", "espnName": "Algeria", "tsdbId": "134516", "tsdbName": "Algeria", "aliases": [], "badge": "http://www.thesportsdb.com/images/media/team/badge/seed.png"}
            ]
            """.trimIndent()
        )
        val registry = CrestUrlRegistry()
        registry.putFromSeed(seed)
        val seeded = registry.get("tsdb:134516", CrestProvider.TSDB)
        assertNotNull(seeded)
        assertEquals(CrestUrlOrigin.SEED, seeded!!.origin)
        assertEquals("https://r2.thesportsdb.com/images/media/team/badge/seed.png", seeded.url)
        assertEquals(TeamKind.NATIONAL, seeded.record.kind)

        // EVENT_RESPONSE overrides SEED and is host-normalised on the way in.
        registry.putFromEvent(
            "tsdb:134516",
            CrestProvider.TSDB,
            "http://www.thesportsdb.com/images/media/team/badge/event.png",
            ProviderTeamRecord(CrestProvider.TSDB, "134516", TeamKind.NATIONAL, "algeria", "Algeria")
        )
        val event = registry.get("tsdb:134516", CrestProvider.TSDB)
        assertEquals(CrestUrlOrigin.EVENT_RESPONSE, event!!.origin)
        assertEquals("https://r2.thesportsdb.com/images/media/team/badge/event.png", event.url)

        // Re-seeding must never clobber the higher-precedence event URL.
        registry.putFromSeed(seed)
        assertEquals(
            "https://r2.thesportsdb.com/images/media/team/badge/event.png",
            registry.get("tsdb:134516", CrestProvider.TSDB)?.url
        )

        // Roster entries for non-members are ignored even when they carry badges.
        registry.putFromRoster(
            rosterEntries = listOf(
                RosterTeamBadge("134516", "Algeria", "Algeria", "https://cdn/roster-alg.png", TeamKind.NATIONAL),
                RosterTeamBadge("999999", "Historical Club", "Algeria", "https://cdn/roster-hist.png", TeamKind.CLUB)
            ),
            currentSeasonMemberIds = setOf("134516")
        )
        assertEquals(null, registry.get("tsdb:999999", CrestProvider.TSDB))
        // ROSTER (priority 1) still loses to the stored EVENT_RESPONSE (priority 0).
        assertEquals(
            "https://r2.thesportsdb.com/images/media/team/badge/event.png",
            registry.get("tsdb:134516", CrestProvider.TSDB)?.url
        )
    }

    @Test
    fun twoCandidateFirstMissStaysOnFirstLadderStep() {
        // Review M2 regression: one resolve cycle closing both candidates of a
        // two-candidate national is ONE miss cycle (24 h), not two (3 d).
        val clock = FakeClock(nowMs = 10_000L)
        val store = CrestStore(tempFile(), CrestIndex(clockMs = clock::get), clockMs = clock::get)
        val sig = "TSDB:134516|ESPN:624"

        val first = store.recordMiss("tsdb:134516", TeamKind.NATIONAL, CrestProvider.TSDB, "HTTP_404", sig)
        assertEquals(1, first.missCount)
        assertEquals(10_000L + CrestStore.MISS_WAIT_1_MS, first.missUntil)

        // Second candidate closed in the same cycle: attempt recorded, ladder held.
        val second = store.recordMiss(
            "tsdb:134516", TeamKind.NATIONAL, CrestProvider.ESPN, "HTTP_404", sig, advanceLadder = false
        )
        assertEquals(1, second.missCount)
        assertEquals(10_000L + CrestStore.MISS_WAIT_1_MS, second.missUntil)
        assertTrue(second.tsdbMissed)
        assertTrue(second.espnMissed)

        // Next cycle advances to step 2 as usual.
        clock.nowMs += CrestStore.MISS_WAIT_1_MS + 1L
        val third = store.recordMiss("tsdb:134516", TeamKind.NATIONAL, CrestProvider.TSDB, "HTTP_404", sig)
        assertEquals(2, third.missCount)
        assertEquals(clock.nowMs + CrestStore.MISS_WAIT_2_MS, third.missUntil)
    }

    @Test
    fun urlRegistryCapsNonSeedEntriesAtMaxEntries() {
        // Review M3 regression: at the cap, inserting a new key evicts the oldest
        // non-SEED entry; SEED entries are never evicted.
        val registry = CrestUrlRegistry()
        fun record(id: String) = ProviderTeamRecord(
            provider = CrestProvider.TSDB,
            providerId = id,
            kind = TeamKind.CLUB,
            normalizedName = "club $id",
            country = null
        )
        registry.putFromEvent("tsdb:seedlike", CrestProvider.TSDB, "https://cdn/seed.png", record("seedlike"))
        // Fill to the cap with EVENT_RESPONSE entries, then insert one more.
        for (i in 1 until CrestUrlRegistry.MAX_ENTRIES) {
            registry.putFromEvent("tsdb:$i", CrestProvider.TSDB, "https://cdn/$i.png", record("$i"))
        }
        registry.putFromEvent("tsdb:new", CrestProvider.TSDB, "https://cdn/new.png", record("new"))
        assertEquals("https://cdn/new.png", registry.get("tsdb:new", CrestProvider.TSDB)?.url)
        // The oldest non-SEED entry was evicted to make room.
        assertEquals(null, registry.get("tsdb:seedlike", CrestProvider.TSDB))
        assertEquals("https://cdn/1.png", registry.get("tsdb:1", CrestProvider.TSDB)?.url)
    }
}

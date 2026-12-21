package com.nuvio.tv.refresh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshGateATest {

    private val mb = 1024L * 1024L
    private val gb = 1024L * mb

    // ---- Tier placement (design Gate A: table-driven tier test) ----

    @Test
    fun `target TV lands in T0`() {
        val profile = DeviceProfiler.compute(
            DeviceProfiler.Signals(
                memoryClassMb = 128,
                maxMemoryMb = 512, // largeHeap on: maxMemory reports the large heap
                largeMemoryClassMb = 512,
                totalRamMb = 1400,
                lowRam = false,
                cores = 4,
                only32Bit = true,
                freeStorageBytes = 1024L * mb,
            ),
        )
        assertEquals(Tier.T0, profile.tier)
    }

    @Test
    fun `any missing or zero signal forces T0`() {
        val base = DeviceProfiler.Signals(512, 512, 512, 4096, false, 8, false, 8L * gb)
        assertEquals(Tier.T3, DeviceProfiler.compute(base).tier)
        assertEquals(Tier.T0, DeviceProfiler.compute(base.copy(memoryClassMb = 0)).tier)
        assertEquals(Tier.T0, DeviceProfiler.compute(base.copy(totalRamMb = 0)).tier)
        assertEquals(Tier.T0, DeviceProfiler.compute(base.copy(cores = 0)).tier)
        assertEquals(Tier.T0, DeviceProfiler.compute(base.copy(freeStorageBytes = 0L)).tier)
        assertEquals(Tier.T0, DeviceProfiler.compute(base.copy(lowRam = true)).tier)
    }

    @Test
    fun `32-bit only caps at T1`() {
        val profile = DeviceProfiler.compute(
            DeviceProfiler.Signals(512, 512, 512, 4096, false, 8, true, 8L * gb),
        )
        assertEquals(Tier.T1, profile.tier)
    }

    @Test
    fun `tier boundaries match section 2_1`() {
        fun tier(memoryClass: Int = 512, ram: Int = 4096, cores: Int = 8, storage: Long = 8L * gb) =
            DeviceProfiler.compute(
                DeviceProfiler.Signals(memoryClass, 512, 512, ram, false, cores, false, storage),
            ).tier
        assertEquals(Tier.T0, tier(memoryClass = 160))
        assertEquals(Tier.T1, tier(memoryClass = 161))
        assertEquals(Tier.T1, tier(memoryClass = 256))
        assertEquals(Tier.T2, tier(memoryClass = 257))
        assertEquals(Tier.T2, tier(memoryClass = 384))
        assertEquals(Tier.T3, tier(memoryClass = 385))
        assertEquals(Tier.T0, tier(ram = 1799))
        assertEquals(Tier.T1, tier(ram = 1800))
        assertEquals(Tier.T1, tier(ram = 2799))
        assertEquals(Tier.T2, tier(ram = 2800))
        assertEquals(Tier.T2, tier(ram = 3799))
        assertEquals(Tier.T3, tier(ram = 3800))
        assertEquals(Tier.T0, tier(cores = 2))
        assertEquals(Tier.T1, tier(cores = 4))
        assertEquals(Tier.T2, tier(cores = 6))
        assertEquals(Tier.T3, tier(cores = 7))
        assertEquals(Tier.T0, tier(storage = 499L * mb))
        assertEquals(Tier.T1, tier(storage = 1024L * mb))
        assertEquals(Tier.T2, tier(storage = 3L * gb))
        assertEquals(Tier.T3, tier(storage = 4L * gb))
    }

    // ---- F3: heap limit under largeHeap ----

    @Test
    fun `heap limit is memoryClass under largeHeap`() {
        val tv = DeviceProfiler.compute(
            DeviceProfiler.Signals(128, 512, 512, 1400, false, 4, true, 1024L * mb),
        )
        assertEquals(128, tv.heapLimitMb)
        assertEquals(128, tv.heapMaxMb)
        val mid = DeviceProfiler.compute(
            DeviceProfiler.Signals(256, 512, 512, 4096, false, 8, false, 8L * gb),
        )
        assertEquals(256, mid.heapLimitMb)
        val noLarge = DeviceProfiler.compute(
            DeviceProfiler.Signals(256, 256, 256, 4096, false, 8, false, 8L * gb),
        )
        assertEquals(256, noLarge.heapLimitMb)
        val unreadable = DeviceProfiler.compute(
            DeviceProfiler.Signals(0, 512, 512, 4096, false, 8, false, 8L * gb),
        )
        assertEquals(0, unreadable.heapLimitMb)
        assertEquals(Tier.T0, unreadable.tier)
    }

    // ---- F5: TTLs are the design section 5.3 values ----

    @Test
    fun `TTLs match design section 5_3`() {
        val hour = 3_600_000L
        val day = 24L * hour
        assertEquals(12L * hour, DataClass.FOLLOWED_TEAMS.ttlMs)
        assertEquals(6L * hour, DataClass.FIXTURES.ttlMs)
        assertEquals(6L * hour, DataClass.TABLES.ttlMs)
        assertEquals(6L * hour, DataClass.EPG.ttlMs)
        assertEquals(14L * day, DataClass.TEAM_CRESTS.ttlMs)
        assertEquals(14L * day, DataClass.LEAGUE_MARKS.ttlMs)
        assertEquals(14L * day, DataClass.CHANNEL_LOGOS.ttlMs)
    }

    // ---- Planner (design Gate A) ----

    @Test
    fun `missing data freshness is MISSING and clock backwards is FRESH`() {
        val now = 1_000_000_000L
        assertEquals(Freshness.MISSING, StalenessPlanner.freshness(RefreshLedger.ClassState(), 60_000L, now))
        val future = RefreshLedger.ClassState(lastAttemptAt = now + 10_000L, lastSuccessAt = now + 10_000L, lastCompleteEpoch = 1L)
        assertEquals(Freshness.FRESH, StalenessPlanner.freshness(future, 60_000L, now))
        assertFalse(StalenessPlanner.isAttemptAllowed(future, 60_000L, now))
    }

    @Test
    fun `planner never yields run now for missing data and respects min gap`() {
        val ledger = RefreshLedger(InMemoryPrefs())
        val budget = TierBudgets.T0
        val now = 1_000_000L
        val planned = StalenessPlanner.plan(ledger, budget, now)
        assertTrue(planned.isNotEmpty())
        assertTrue(planned.all { it.freshness == Freshness.MISSING })
        assertEquals(DataClass.FOLLOWED_TEAMS, planned.first().cls)
        ledger.cycleStart(now, planned.map { it.cls })
        assertTrue(StalenessPlanner.plan(ledger, budget, now + 60_000L).isEmpty())
        // Clock moved backwards after a success: nothing is planned.
        planned.forEach { ledger.recordClassSuccess(it.cls, now, now) }
        assertTrue(StalenessPlanner.plan(ledger, budget, now - 60_000L).isEmpty())
    }

    @Test
    fun `missing data is planned but never admits a cold-start cycle`() {
        // The .38 conflation, split: the planner wants a first fill, the Governor
        // still refuses at cold start. Missing data has no vote on admission.
        AppHealthGate.markProcessStart(0L)
        val ledger = RefreshLedger(InMemoryPrefs())
        val profile = DeviceProfiler.compute(DeviceProfiler.Signals(128, 512, 512, 1400, false, 4, true, 1024L * mb))
        val budget = TierBudgets.forTier(profile.tier)
        val planned = StalenessPlanner.plan(ledger, budget, 1_000_000L)
        assertTrue(planned.isNotEmpty())
        val gov = governor(elapsedMs = 10_000L)
        val res = gov.admit(UnitSpec(DataClass.FOLLOWED_TEAMS, "k", 1024L, 1000L, 64))
        assertTrue(res is Admission.Stop)
    }

    // ---- Governor deny reasons (design Gate A: one per Deny branch) ----

    @Test
    fun `governor deny reasons cover every branch`() {
        val openElapsed = AppHealthGate.PROCESS_FLOOR_MS + 200_000L
        val spec = UnitSpec(DataClass.FOLLOWED_TEAMS, "k", 1024L, 1000L, 64)
        val imageSpec = UnitSpec(DataClass.TEAM_CRESTS, "k", 1024L, 1000L, 64)

        // UI_STARTING: fresh process, no first frame.
        AppHealthGate.markProcessStart(0L)
        assertStop(governor(elapsedMs = 10_000L).admit(spec), Deny.UI_STARTING)

        // GATE_CLOSED: first frame seen, 15-minute floor not yet passed.
        AppHealthGate.onFirstFrame(1_000L)
        assertStop(governor(elapsedMs = 200_000L).admit(spec), Deny.GATE_CLOSED)

        // PLAYBACK: gate open, playback intent raised.
        AppHealthGate.onPlaybackIntent()
        assertStop(governor(elapsedMs = openElapsed).admit(spec), Deny.PLAYBACK)
        AppHealthGate.onPlaybackState(false, openElapsed)
        assertStop(governor(elapsedMs = openElapsed + 30_000L).admit(spec), Deny.PLAYBACK) // zap grace
        val afterGrace = openElapsed + AppHealthGate.PLAYBACK_GRACE_MS + 20_000L

        // Baseline Go once every signal is healthy.
        assertTrue(governor(elapsedMs = afterGrace).admit(spec) is Admission.Go)

        assertStop(governor(elapsedMs = afterGrace, net = false).admit(spec), Deny.NO_NETWORK)
        assertStop(governor(elapsedMs = afterGrace, free = 150L * mb).admit(spec), Deny.STORAGE_LOW)
        assertStop(governor(elapsedMs = afterGrace, free = 300L * mb).admit(imageSpec), Deny.STORAGE_LOW)
        assertTrue(governor(elapsedMs = afterGrace, free = 300L * mb).admit(spec) is Admission.Go)
        assertStop(governor(elapsedMs = afterGrace, thMod = true).admit(spec), Deny.THERMAL)
        assertStop(governor(elapsedMs = afterGrace, lowMem = true).admit(spec), Deny.MEM_LOW)
        assertStop(governor(elapsedMs = afterGrace, heap = 71).admit(spec), Deny.HEAP_HIGH)
        assertWait(governor(elapsedMs = afterGrace, heap = 56).admit(spec), Deny.HEAP_HIGH)
        assertTrue(governor(elapsedMs = afterGrace, heap = 55).admit(spec) is Admission.Go)
        assertWait(governor(elapsedMs = afterGrace, thLight = true).admit(spec), Deny.THERMAL)
        assertStop(governor(elapsedMs = afterGrace, extPlay = true).admit(spec), Deny.PLAYBACK)

        // INPUT_ACTIVE: input inside the idle window waits.
        AppHealthGate.onUserInput(afterGrace - 1_000L)
        assertWait(governor(elapsedMs = afterGrace).admit(spec), Deny.INPUT_ACTIVE)
        AppHealthGate.onUserInput(0L)

        // DISABLED / BACKOFF / CYCLE_LIMIT from ledger state.
        val wall = 100_000_000L
        val disabledPrefs = InMemoryPrefs().apply {
            edit().putLong("disabledUntilVersion", 1L).commit()
        }
        assertStop(
            governor(ledger = RefreshLedger(disabledPrefs), elapsedMs = afterGrace, wallMs = wall).admit(spec),
            Deny.DISABLED,
        )
        val backoffPrefs = InMemoryPrefs().apply {
            edit().putLong("backoffUntil", wall + 60_000L).commit()
        }
        assertStop(
            governor(ledger = RefreshLedger(backoffPrefs), elapsedMs = afterGrace, wallMs = wall).admit(spec),
            Deny.BACKOFF,
        )
        val cappedPrefs = InMemoryPrefs().apply {
            val starts = (0 until TierBudgets.T0.maxCyclesPer24h).joinToString(",") { (wall - 1_000L - it).toString() }
            edit().putString("cycleStarts", starts).commit()
        }
        assertStop(
            governor(ledger = RefreshLedger(cappedPrefs), elapsedMs = afterGrace, wallMs = wall).admit(spec),
            Deny.CYCLE_LIMIT,
        )
    }

    @Test
    fun `1000 lifecycle events admit at most one cycle`() {
        AppHealthGate.markProcessStart(0L)
        AppHealthGate.onFirstFrame(1_000L)
        val elapsed = AppHealthGate.PROCESS_FLOOR_MS + 200_000L
        // A storm of lifecycle/input events only sets flags; while the UI is
        // starting the Governor never admits.
        repeat(1000) { i ->
            AppHealthGate.onUiStarting()
            AppHealthGate.onUserInput(elapsed - 1_000L)
            if (i % 2 == 0) AppHealthGate.onUiStopped()
        }
        AppHealthGate.onUiStarting()
        assertStop(governor(elapsedMs = elapsed).admit(UnitSpec(DataClass.FOLLOWED_TEAMS, "k", 1024L, 1000L, 64)), Deny.UI_STARTING)
        // Settle: UI up, input idle. Exactly one cycle is admitted; its attempt
        // stamps then keep the planner empty inside the min gap.
        AppHealthGate.onUiStopped()
        AppHealthGate.onUserInput(0L)
        val ledger = RefreshLedger(InMemoryPrefs())
        val gov = governor(ledger = ledger, elapsedMs = elapsed)
        assertTrue(gov.admit(UnitSpec(DataClass.FOLLOWED_TEAMS, "k", 1024L, 1000L, 64)) is Admission.Go)
        val planned = StalenessPlanner.plan(ledger, TierBudgets.T0, 1_000_000L)
        ledger.cycleStart(1_000_000L, planned.map { it.cls })
        assertTrue(StalenessPlanner.plan(ledger, TierBudgets.T0, 1_000_000L + 60_000L).isEmpty())
    }

    // ---- F1: outcome semantics ----

    @Test
    fun `cancelled failed and interrupted cycles never burn probation or drop backoff`() {
        val prefs = InMemoryPrefs().apply {
            edit().putInt("probationLeft", 3).putInt("backoffLevel", 2).putLong("backoffUntil", 999L).commit()
        }
        val ledger = RefreshLedger(prefs)
        for (outcome in listOf(Outcome.CANCELLED, Outcome.PARTIAL, Outcome.INTERRUPTED, Outcome.OOM)) {
            ledger.cycleStart(1_000L, listOf(DataClass.EPG))
            ledger.cycleEnd(outcome, 2_000L)
            val s = ledger.readState()
            assertEquals("$outcome must not burn probation", 3, s.probationLeft)
            assertEquals("$outcome must not drop backoff", 2, s.backoffLevel)
            assertFalse(s.refreshActive)
        }
        ledger.cycleStart(3_000L, listOf(DataClass.EPG))
        ledger.cycleEnd(Outcome.CLEAN, 4_000L)
        val s = ledger.readState()
        assertEquals(2, s.probationLeft)
        assertEquals(1, s.backoffLevel)
    }

    // ---- F2: single launch guard ----

    @Test
    fun `concurrent applyOnce records at most one strike`() {
        val prefs = InMemoryPrefs().apply {
            edit().putBoolean("refreshActive", true).putLong("lastVersionCode", 1L).commit()
        }
        val ledger = RefreshLedger(prefs)
        LaunchRules.resetForTest()
        try {
            val threads = (1..8).map {
                Thread { LaunchRules.applyOnce(ledger, 1L, 50_000L) }
            }
            threads.forEach { it.start() }
            threads.forEach { it.join() }
            // A late second call site (bootstrap after worker, or vice versa)
            // must not strike again even though the active mark is now clear.
            LaunchRules.applyOnce(ledger, 1L, 60_000L)
            val s = ledger.readState()
            assertEquals(1, s.strikes)
            assertEquals(3, s.backoffLevel)
            assertFalse(s.refreshActive)
        } finally {
            LaunchRules.resetForTest()
        }
    }

    // ---- Ledger ladder / gate floor ----

    @Test
    fun `backoff ladder matches section 4`() {
        assertEquals(0L, RefreshLedger.backoffDurationMs(0))
        assertEquals(30L * 60_000L, RefreshLedger.backoffDurationMs(1))
        assertEquals(3L * 3_600_000L, RefreshLedger.backoffDurationMs(2))
        assertEquals(12L * 3_600_000L, RefreshLedger.backoffDurationMs(3))
        assertEquals(24L * 3_600_000L, RefreshLedger.backoffDurationMs(4))
    }

    @Test
    fun `gate stays closed through the 15 minute floor`() {
        AppHealthGate.markProcessStart(0L)
        AppHealthGate.onFirstFrame(5_000L)
        val quiet = TierBudgets.T0.quietPeriodAfterFirstFrameMs
        assertFalse(AppHealthGate.isGateOpen(5_000L + quiet + 1_000L, quiet))
        assertTrue(AppHealthGate.isGateOpen(AppHealthGate.PROCESS_FLOOR_MS + 1_000L, quiet))
    }

    // ---- helpers ----

    private fun assertStop(admission: Admission, why: Deny) {
        assertTrue("expected Stop($why), was $admission", admission is Admission.Stop && admission.why == why)
    }

    private fun assertWait(admission: Admission, why: Deny) {
        assertTrue("expected Wait($why), was $admission", admission is Admission.Wait && admission.why == why)
    }

    private fun governor(
        ledger: RefreshLedger = RefreshLedger(InMemoryPrefs()),
        elapsedMs: Long,
        wallMs: Long = 1_000_000L,
        net: Boolean = true,
        heap: Int = 20,
        lowMem: Boolean = false,
        free: Long = 1024L * mb,
        thLight: Boolean = false,
        thMod: Boolean = false,
        extPlay: Boolean = false,
    ): DefaultGovernor {
        val profile = DeviceProfiler.compute(DeviceProfiler.Signals(128, 512, 512, 1400, false, 4, true, 1024L * mb))
        return DefaultGovernor(
            profile = profile,
            budget = TierBudgets.forTier(profile.tier),
            ledger = ledger,
            currentVersionCode = 1L,
            nowWallMs = { wallMs },
            nowElapsedMs = { elapsedMs },
            hasValidatedNetwork = { net },
            usedHeapPct = { heap },
            isLowMemory = { lowMem },
            freeStorageBytes = { free },
            isThermalLightOrAbove = { thLight },
            isThermalModerateOrAbove = { thMod },
            isPlaybackExternalActive = { extPlay },
        )
    }

    private class InMemoryPrefs : android.content.SharedPreferences {
        private val map = HashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = map
        override fun getString(key: String?, defValue: String?) = map[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?) = defValues
        override fun getInt(key: String?, defValue: Int) = map[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long) = map[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float) = map[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean) = map[key] as? Boolean ?: defValue
        override fun contains(key: String?) = map.containsKey(key)
        override fun edit(): android.content.SharedPreferences.Editor = Editor(map)
        override fun registerOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        private class Editor(private val map: HashMap<String, Any?>) : android.content.SharedPreferences.Editor {
            private val pending = HashMap<String, Any?>()
            override fun putString(k: String?, v: String?) = apply { if (k != null) pending[k] = v }
            override fun putStringSet(k: String?, v: MutableSet<String>?) = this
            override fun putInt(k: String?, v: Int) = apply { if (k != null) pending[k] = v }
            override fun putLong(k: String?, v: Long) = apply { if (k != null) pending[k] = v }
            override fun putFloat(k: String?, v: Float) = apply { if (k != null) pending[k] = v }
            override fun putBoolean(k: String?, v: Boolean) = apply { if (k != null) pending[k] = v }
            override fun remove(k: String?) = apply { if (k != null) pending[k] = null }
            override fun clear() = apply { map.clear() }
            override fun commit(): Boolean { map.putAll(pending); return true }
            override fun apply() { commit() }
        }
    }
}

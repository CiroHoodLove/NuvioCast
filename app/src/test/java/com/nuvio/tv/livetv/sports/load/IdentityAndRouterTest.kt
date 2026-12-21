package com.nuvio.tv.livetv.sports.load

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class IdentityAndRouterTest {

    private fun sampleSeed(): NationalSeed = NationalSeed.fromJson(
        """
        [
          {
            "iso": "DZ",
            "espnId": "624",
            "espnName": "Algeria",
            "tsdbId": "134516",
            "tsdbName": "Algeria",
            "aliases": ["Algérie", "ALG", "Fennecs"],
            "badge": "https://cdn.example/dz.png"
          },
          {
            "iso": "ZM",
            "espnId": "625",
            "espnName": "Zambia",
            "tsdbId": "134555",
            "tsdbName": "Zambia",
            "aliases": ["ZAM", "Chipolopolo"],
            "badge": "https://cdn.example/zm.png"
          },
          {
            "iso": "BI",
            "espnId": "626",
            "espnName": "Burundi",
            "tsdbId": "134599",
            "tsdbName": "Burundi",
            "aliases": ["BDI"],
            "badge": "https://cdn.example/bi.png"
          }
        ]
        """.trimIndent()
    )

    private fun sampleCompetitions(): CompetitionIndex = CompetitionIndex.fromJson(
        """
        {
          "clubLeagueIds": ["4753"],
          "nationalCompetitionIds": ["4499"],
          "espnNationalSlugs": ["fifa.worldq.caf"],
          "espnClubSlugs": []
        }
        """.trimIndent()
    )

    @Test
    fun extraLeagueNationalFixtureResolvesNationalViaSeedId() {
        val store = TeamIdentityStore()
        val resolver = IdentityResolver(sampleSeed(), sampleCompetitions(), store, clockMs = { 1000L })

        // Defect B exact reproduction: Zambia vs Algeria 2027-03-24 inside an UNKNOWN tsdb/<id> extra league
        val algeria = resolver.resolve(
            TeamObservation(
                tsdbId = "134516",
                name = "Algeria",
                leagueId = "tsdb/99999", // unlisted extra league
                catalogLeagueFlag = false
            )
        )
        val zambia = resolver.resolve(
            TeamObservation(
                tsdbId = "134555",
                name = "Zambia",
                leagueId = "tsdb/99999",
                catalogLeagueFlag = false
            )
        )
        val burundi = resolver.resolve(
            TeamObservation(
                tsdbId = "134599",
                name = "Burundi",
                leagueId = "tsdb/99999",
                catalogLeagueFlag = false
            )
        )

        assertEquals(TeamKind.NATIONAL, algeria.kind)
        assertEquals("DZ", algeria.iso)
        assertTrue(Evidence.SEED_ID in algeria.evidence)

        assertEquals(TeamKind.NATIONAL, zambia.kind)
        assertEquals("ZM", zambia.iso)

        assertEquals(TeamKind.NATIONAL, burundi.kind)
        assertEquals("BI", burundi.iso)
    }

    @Test
    fun algeriaVsAlgerianClubsHardWall() {
        val logs = mutableListOf<String>()
        val store = TeamIdentityStore(logger = logs::add)
        val resolver = IdentityResolver(sampleSeed(), sampleCompetitions(), store, clockMs = { 1000L }, logger = logs::add)

        val algeria = resolver.resolve(TeamObservation(tsdbId = "134516", name = "Algeria", leagueId = "tsdb/88888"))
        val usmAlger = resolver.resolve(TeamObservation(tsdbId = "139001", name = "USM Alger", leagueId = "tsdb/4753", country = "Algeria"))
        val mcAlger = resolver.resolve(TeamObservation(tsdbId = "139002", name = "MC Alger", leagueId = "tsdb/4753", country = "Algeria"))
        val crBelouizdad = resolver.resolve(TeamObservation(tsdbId = "139003", name = "CR Belouizdad", leagueId = "tsdb/4753", country = "Algeria"))

        assertEquals(TeamKind.NATIONAL, algeria.kind)
        for (club in listOf(usmAlger, mcAlger, crBelouizdad)) {
            assertEquals(TeamKind.CLUB, club.kind)
            assertNull(club.iso)
            val clubPlan = CrestRouter.plan(club)
            val clubCandidate = clubPlan.candidates.first()
            // Hard wall: Algeria's national record must NEVER be accepted for any club
            val algeriaRecord = ProviderTeamRecord(
                provider = CrestProvider.TSDB,
                providerId = "134516",
                kind = TeamKind.NATIONAL,
                normalizedName = "algeria",
                country = "Algeria"
            )
            assertFalse(CrestRouter.acceptsCandidate(club, clubCandidate, algeriaRecord))
        }

        // Reverse wall: USM Alger's club record must NEVER be accepted for Algeria national team
        val natPlan = CrestRouter.plan(algeria)
        val natCandidate = natPlan.candidates.first()
        val usmRecord = ProviderTeamRecord(
            provider = CrestProvider.TSDB,
            providerId = "139001",
            kind = TeamKind.CLUB,
            normalizedName = "usm alger",
            country = "Algeria"
        )
        assertFalse(CrestRouter.acceptsCandidate(algeria, natCandidate, usmRecord))

        // Same ID with wrong kind must also be rejected
        val forgedKindRecord = ProviderTeamRecord(
            provider = CrestProvider.TSDB,
            providerId = "134516",
            kind = TeamKind.CLUB,
            normalizedName = "algeria",
            country = "Algeria"
        )
        assertFalse(CrestRouter.acceptsCandidate(algeria, natCandidate, forgedKindRecord))
    }

    @Test
    fun nameOnlyGivesUnknownAndDoesNotClassifyClubAsNational() {
        val store = TeamIdentityStore()
        val resolver = IdentityResolver(sampleSeed(), sampleCompetitions(), store, clockMs = { 1000L })

        val nameOnly = resolver.resolve(
            TeamObservation(
                tsdbId = "555001",
                name = "Algérie",
                leagueId = "tsdb/77777" // unlisted league
            )
        )
        assertEquals(TeamKind.UNKNOWN, nameOnly.kind)
        assertEquals(setOf(Evidence.NAME_ONLY), nameOnly.evidence)

        val plan = CrestRouter.plan(nameOnly)
        assertTrue(plan.candidates.isEmpty())
        assertEquals(CrestFallback.Monogram, plan.fallback)

        // Club whose name collides with a country alias stays CLUB when in a domestic league
        val collidingClub = resolver.resolve(
            TeamObservation(
                tsdbId = "555002",
                name = "Algeria",
                leagueId = "tsdb/4753",
                country = "Algeria"
            )
        )
        assertEquals(TeamKind.CLUB, collidingClub.kind)
    }

    @Test
    fun conflictBetweenStrongNationalAndDomesticLeagueYieldsUnknown() {
        val logs = mutableListOf<String>()
        val store = TeamIdentityStore(logger = logs::add)
        val resolver = IdentityResolver(sampleSeed(), sampleCompetitions(), store, logger = logs::add)

        val conflicted = resolver.resolve(
            TeamObservation(
                tsdbId = "134516",
                name = "Algeria",
                leagueId = "tsdb/4753" // domestic CLUB league contradicts SEED_ID!
            )
        )
        assertEquals(TeamKind.UNKNOWN, conflicted.kind)
        assertTrue(logs.any { it.contains("CONFLICT") })
    }

    @Test
    fun flagShownOnlyAfterCrestAttemptedAndBothCandidatesMissed() {
        val algeria = TeamIdentity(
            key = "tsdb:134516",
            kind = TeamKind.NATIONAL,
            iso = "DZ",
            tsdbId = "134516",
            espnId = "624",
            evidence = setOf(Evidence.SEED_ID),
            verifiedAt = 1000L
        )

        // Not attempted yet -> Monogram (NEVER flag)
        assertEquals(
            CrestFallback.Monogram,
            CrestRouter.plan(algeria, CrestAttemptState.NONE).fallback
        )

        // Only TSDB missed, ESPN not attempted -> still Monogram
        assertEquals(
            CrestFallback.Monogram,
            CrestRouter.plan(
                algeria,
                CrestAttemptState(
                    crestAttempted = true,
                    tsdbAttempted = true,
                    tsdbMissed = true,
                    espnAttempted = false,
                    espnMissed = false
                )
            ).fallback
        )

        // Both TSDB and ESPN attempted and definitively missed -> Flag("DZ")
        assertEquals(
            CrestFallback.Flag("DZ"),
            CrestRouter.plan(
                algeria,
                CrestAttemptState(
                    crestAttempted = true,
                    tsdbAttempted = true,
                    tsdbMissed = true,
                    espnAttempted = true,
                    espnMissed = true
                )
            ).fallback
        )

        // Clubs NEVER fall back to a flag even after all attempts miss
        val club = algeria.copy(key = "tsdb:139001", kind = TeamKind.CLUB, iso = null)
        assertEquals(
            CrestFallback.Monogram,
            CrestRouter.plan(
                club,
                CrestAttemptState(
                    crestAttempted = true,
                    tsdbAttempted = true,
                    tsdbMissed = true,
                    espnAttempted = true,
                    espnMissed = true
                )
            ).fallback
        )
    }

    @Test
    fun duplicateIsoInSeedNeverSilentlyOverwrites() {
        // Real-seed defect class: Guam and Guatemala both carried iso "GUA".
        // ID lookups must keep resolving both; the ambiguous ISO lookup must return null.
        val seed = NationalSeed.fromJson(
            """
            [
              {"iso": "GUA", "espnId": "10529", "espnName": "Guam", "tsdbId": "140029", "tsdbName": "Guam", "aliases": [], "badge": null},
              {"iso": "GUA", "espnId": "2652", "espnName": "Guatemala", "tsdbId": "140260", "tsdbName": "Guatemala", "aliases": [], "badge": null},
              {"iso": "ALG", "espnId": "624", "espnName": "Algeria", "tsdbId": "134516", "tsdbName": "Algeria", "aliases": [], "badge": null}
            ]
            """.trimIndent()
        )

        assertNull(seed.findByIso("GUA"))
        assertEquals("Guam", seed.findByTsdbId("140029")?.espnName)
        assertEquals("Guatemala", seed.findByTsdbId("140260")?.espnName)
        assertEquals("Guam", seed.findByEspnId("10529")?.espnName)
        assertEquals("Guatemala", seed.findByEspnId("2652")?.espnName)
        // Unambiguous codes still resolve normally.
        assertEquals("Algeria", seed.findByIso("ALG")?.espnName)
        assertEquals("Algeria", seed.findByIso("alg")?.espnName)
    }

    @Test
    fun seedBackfillUnifiesEspnAndTsdbSightings() {
        val seed = NationalSeed.fromJson(
            """
            [
              {"iso": "ALG", "espnId": "624", "espnName": "Algeria", "tsdbId": "134516", "tsdbName": "Algeria", "aliases": ["Algerien"], "badge": "https://r2.thesportsdb.com/images/media/team/badge/rrwpry1455460218.png"}
            ]
            """.trimIndent()
        )
        val competitions = CompetitionIndex.fromJson(
            """
            {
              "clubLeagueIds": ["4753"],
              "nationalCompetitionIds": [],
              "espnNationalSlugs": ["soccer/caf.nations"],
              "espnClubSlugs": ["soccer/alg.1"]
            }
            """.trimIndent()
        )

        // ESPN sighting first: espn:624 must backfill to the canonical tsdb:134516 key.
        val store = TeamIdentityStore()
        val resolver = IdentityResolver(seed, competitions, store, clockMs = { 1000L })
        val fromEspn = resolver.resolve(
            TeamObservation(espnId = "624", name = "Algeria", leagueId = "soccer/caf.nations", espnLeagueSlug = "soccer/caf.nations")
        )
        assertEquals(TeamKind.NATIONAL, fromEspn.kind)
        assertEquals("ALG", fromEspn.iso)
        assertEquals("tsdb:134516", fromEspn.key)
        assertEquals("134516", fromEspn.tsdbId)
        assertEquals("624", fromEspn.espnId)

        // TSDB extra-league sighting (defect B shape) lands on the same record.
        val fromTsdb = resolver.resolve(
            TeamObservation(tsdbId = "134516", name = "Algeria", leagueId = "tsdb/99999")
        )
        assertEquals(TeamKind.NATIONAL, fromTsdb.kind)
        assertEquals("ALG", fromTsdb.iso)
        assertEquals("tsdb:134516", fromTsdb.key)
        assertEquals(1, store.size())

        // Reverse order on a fresh store unifies identically.
        val store2 = TeamIdentityStore()
        val resolver2 = IdentityResolver(seed, competitions, store2, clockMs = { 1000L })
        val tsdbFirst = resolver2.resolve(TeamObservation(tsdbId = "134516", name = "Algeria", leagueId = "tsdb/99999"))
        val espnSecond = resolver2.resolve(
            TeamObservation(espnId = "624", name = "Algeria", leagueId = "soccer/caf.nations", espnLeagueSlug = "soccer/caf.nations")
        )
        assertEquals("tsdb:134516", tsdbFirst.key)
        assertEquals("tsdb:134516", espnSecond.key)
        assertEquals(TeamKind.NATIONAL, espnSecond.kind)
        assertEquals("ALG", espnSecond.iso)
        assertEquals(1, store2.size())
    }

    @Test
    fun realCompetitionsAssetSmoke() {
        val candidates = listOf(
            File("src/main/assets/competitions.json"),
            File("app/src/main/assets/competitions.json"),
            File("../app/src/main/assets/competitions.json")
        )
        val asset = candidates.firstOrNull { it.isFile }
        assertNotNull("competitions.json not found from ${File(".").absolutePath}; tried $candidates", asset)

        val index = CompetitionIndex.fromJson(asset!!.readText(Charsets.UTF_8))
        assertEquals(CompetitionKind.NATIONAL, index.classifyLeague("soccer/caf.nations"))
        assertEquals(CompetitionKind.NATIONAL, index.classifyLeague("fifa.world"))
        assertEquals(CompetitionKind.NATIONAL, index.classifyLeague("rugby/180659"))
        assertEquals(CompetitionKind.CLUB, index.classifyLeague("tsdb/4753"))
        assertEquals(CompetitionKind.CLUB, index.classifyLeague("soccer/alg.1"))
        assertEquals(CompetitionKind.CLUB, index.classifyLeague("soccer/fifa.cwc"))
        // Bare rugby numeric ID must never leak into the TSDB league-ID namespace.
        assertEquals(CompetitionKind.UNKNOWN, index.classifyLeague("180659"))
        assertTrue(index.classifyLeague("tsdb/99999") == CompetitionKind.UNKNOWN)
    }

    @Test
    fun mergedExtraLeaguesNeverPoisonSeededNationals() {
        // Review C1 regression: runtime tsdb/<id> extra leagues whose catalog
        // national flag is false (the default) must stay UNKNOWN after the merge.
        // Classifying them CLUB gave seeded nationals DOMESTIC_LEAGUE evidence,
        // conflicting with SEED_ID and forcing UNKNOWN (defect B re-opened).
        val merged = sampleCompetitions().mergedWithExtraLeagues(
            listOf(
                "tsdb/5520" to false, // unlisted extra league carrying the failing cards
                "tsdb/4498" to true,  // catalog-flagged national competition
                "tsdb/4753" to true   // asset already classifies 4753 CLUB; asset wins
            )
        )
        assertEquals(CompetitionKind.UNKNOWN, merged.classifyLeague("tsdb/5520"))
        assertEquals(CompetitionKind.NATIONAL, merged.classifyLeague("tsdb/4498"))
        assertEquals(CompetitionKind.CLUB, merged.classifyLeague("tsdb/4753"))

        val resolver = IdentityResolver(sampleSeed(), merged, TeamIdentityStore(), clockMs = { 1000L })
        val algeria = resolver.resolve(
            TeamObservation(tsdbId = "134516", name = "Algeria", leagueId = "tsdb/5520", catalogLeagueFlag = false)
        )
        val zambia = resolver.resolve(
            TeamObservation(tsdbId = "134555", name = "Zambia", leagueId = "tsdb/5520", catalogLeagueFlag = false)
        )
        val burundi = resolver.resolve(
            TeamObservation(tsdbId = "134599", name = "Burundi", leagueId = "tsdb/5520", catalogLeagueFlag = false)
        )
        assertEquals(TeamKind.NATIONAL, algeria.kind)
        assertEquals(TeamKind.NATIONAL, zambia.kind)
        assertEquals(TeamKind.NATIONAL, burundi.kind)
        assertFalse(Evidence.DOMESTIC_LEAGUE in algeria.evidence)
    }
}

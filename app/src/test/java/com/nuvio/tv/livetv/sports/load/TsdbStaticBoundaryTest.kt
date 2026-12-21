package com.nuvio.tv.livetv.sports.load

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Gate A static boundary checks:
 * - No TSDB HTTP calls outside the TsdbClient path (in SportsRepository & L4 store).
 * - No searchteams.php outside the identity layer.
 * - No lookup_all_teams.php in L4 or SportsTsdbTable roster path.
 */
class TsdbStaticBoundaryTest {

    private fun resolveSource(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app", relativePath),
            File("..", relativePath),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate source file $relativePath from ${File(".").absolutePath}")
    }

    private fun codeLinesWithoutComments(text: String): List<String> =
        text.replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
            .lines()
            .filterNot { line ->
                val trimmed = line.trimStart()
                trimmed.startsWith("//") || trimmed.startsWith("*")
            }

    @Test
    fun `SportsRepository contains zero direct TSDB URLs and zero searchteams`() {
        val file = resolveSource("src/main/java/com/nuvio/tv/livetv/sports/SportsRepository.kt")
        val codeLines = codeLinesWithoutComments(file.readText())
        assertFalse("SportsRepository must not contain direct thesportsdb.com HTTP URLs", codeLines.any { it.contains("thesportsdb.com/api/") })
        assertFalse("SportsRepository must not call searchteams outside identity layer", codeLines.any { it.contains("searchteams.php") })
        assertFalse("SportsRepository must not call lookup_all_teams", codeLines.any { it.contains("lookup_all_teams.php") })
    }

    @Test
    fun `SportsTsdbTable has no direct OkHttp client and no lookup_all_teams`() {
        val file = resolveSource("src/main/java/com/nuvio/tv/livetv/sports/SportsTsdbTable.kt")
        val codeLines = codeLinesWithoutComments(file.readText())
        assertFalse("SportsTsdbTable must route HTTP via SportsTsdbRuntime.client, not ForkHttp", codeLines.any { it.contains("ForkHttp") })
        assertFalse("SportsTsdbTable must not call searchteams", codeLines.any { it.contains("searchteams.php") })
        assertFalse(
            "SportsTsdbTable must not call lookup_all_teams.php",
            codeLines.any { it.contains("lookup_all_teams.php") },
        )
    }

    @Test
    fun `TsdbClient rejects searchteams and lookup_all_teams at runtime`() {
        val limiter = TsdbLimiter(sleepSuspend = {}, sleepBlocking = {})
        val client = TsdbClient(
            transport = object : TsdbTransport {
                override fun execute(url: String) = TsdbRawResponse(200, "{}")
            },
            limiter = limiter,
        )
        val searchBlocked = runCatching { client.getPathBlocking("searchteams.php?t=Algeria", "123") }.isFailure
        val rosterBlocked = runCatching { client.getPathBlocking("lookup_all_teams.php?id=4753", "123") }.isFailure
        assertTrue(searchBlocked)
        assertTrue(rosterBlocked)
    }
}
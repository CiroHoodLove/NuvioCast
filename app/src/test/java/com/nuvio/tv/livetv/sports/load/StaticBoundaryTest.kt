package com.nuvio.tv.livetv.sports.load

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Gate A static boundary tests:
 * 1. No `searchteams` call outside the identity layer, except the two documented
 *    legacy call sites in [LEGACY_SEARCHTEAMS_ALLOWLIST] (pre-L7).
 * 2. No `national` decision outside `IdentityResolver` inside the new L1/L2 package.
 *
 * The legacy allowlist is deliberately narrow and enforced, not a silent pass:
 * each entry names ONE file and ONE function, and this test verifies that every
 * `searchteams` occurrence in that file lies inside that function's body. A new
 * occurrence anywhere else in the file (or any new file) fails the test. Entries
 * must be deleted when L7 removes the legacy call sites:
 * - `SportsLogoResolver.kt` `fromTsdb()` — CLUB-only name search; nationals never
 *   reach it once L1 routing lands (IdentityResolver/CrestRouter wall).
 * - `SportsRepository.kt` `loadCafTeamNextFixtures()` — CAF fixture date
 *   cross-check; not a crest path, scheduled for removal with the L4 round store.
 */
class StaticBoundaryTest {

    /** Files in the identity layer permitted to reference `searchteams` (none do today). */
    private val identityLayerFiles = setOf(
        "IdentityResolver.kt",
        "TeamIdentityStore.kt",
        "NationalSeed.kt"
    )

    /** Pre-L7 legacy exceptions: file name -> the single function allowed to contain `searchteams`. */
    private val legacySearchTeamsAllowlist = mapOf(
        "SportsLogoResolver.kt" to "fromTsdb",
        "SportsRepository.kt" to "loadCafTeamNextFixtures"
    )

    private val nationalDecisionAllowlist = setOf(
        "IdentityResolver.kt"
    )

    private fun locateMainJavaRoot(): File {
        val candidates = listOf(
            File("src/main/java"),
            File("app/src/main/java"),
            File("../app/src/main/java")
        )
        val root = candidates.firstOrNull { it.exists() && it.isDirectory }
        assertTrue(
            "Main java root not found from ${File(".").absolutePath}; tried $candidates — " +
                "boundary tests must not silently pass",
            root != null
        )
        return root!!
    }

    /**
     * Removes line/block comments while preserving string literals verbatim and
     * keeping every character position stable (comment chars become spaces).
     * A naive `substringBefore("//")` would truncate URL literals such as
     * `"https://www.thesportsdb.com/.../searchteams.php"` and hide the very
     * occurrences this test exists to catch.
     */
    private fun stripComments(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        while (i < source.length) {
            val c = source[i]
            val next = if (i + 1 < source.length) source[i + 1] else ' '
            when {
                c == '"' && next == '"' && i + 2 < source.length && source[i + 2] == '"' -> {
                    // Raw string: copy through the closing triple quote.
                    val end = source.indexOf("\"\"\"", i + 3)
                    val stop = if (end < 0) source.length else end + 3
                    out.append(source, i, stop)
                    i = stop
                }
                c == '"' -> {
                    out.append(c); i++
                    while (i < source.length) {
                        val sc = source[i]
                        out.append(sc); i++
                        if (sc == '\\' && i < source.length) {
                            out.append(source[i]); i++
                        } else if (sc == '"') {
                            break
                        }
                    }
                }
                c == '\'' -> {
                    out.append(c); i++
                    while (i < source.length) {
                        val sc = source[i]
                        out.append(sc); i++
                        if (sc == '\\' && i < source.length) {
                            out.append(source[i]); i++
                        } else if (sc == '\'') {
                            break
                        }
                    }
                }
                c == '/' && next == '/' -> {
                    while (i < source.length && source[i] != '\n') {
                        out.append(' '); i++
                    }
                }
                c == '/' && next == '*' -> {
                    var depth = 0
                    while (i < source.length) {
                        val bc = source[i]
                        val bn = if (i + 1 < source.length) source[i + 1] else ' '
                        if (bc == '/' && bn == '*') {
                            depth++; out.append("  "); i += 2
                        } else if (bc == '*' && bn == '/') {
                            depth--; out.append("  "); i += 2
                            if (depth == 0) break
                        } else {
                            out.append(if (bc == '\n') '\n' else ' '); i++
                        }
                    }
                }
                else -> {
                    out.append(c); i++
                }
            }
        }
        return out.toString()
    }

    /** Blanks string/char literal contents (positions preserved) so brace counting is literal-safe. */
    private fun blankLiterals(code: String): String {
        val out = StringBuilder(code.length)
        var i = 0
        while (i < code.length) {
            val c = code[i]
            if (c == '"' || c == '\'') {
                out.append(c); i++
                while (i < code.length) {
                    val sc = code[i]
                    if (sc == '\\' && i + 1 < code.length) {
                        out.append("  "); i += 2
                    } else if (sc == c) {
                        out.append(sc); i++
                        break
                    } else {
                        out.append(if (sc == '\n') '\n' else ' '); i++
                    }
                }
            } else {
                out.append(c); i++
            }
        }
        return out.toString()
    }

    /** Character span of `fun <name>(...) { ... }` in comment-stripped [code], or null if absent. */
    private fun functionBodySpan(code: String, functionName: String): IntRange? {
        val blanked = blankLiterals(code)
        val decl = Regex("\\bfun\\s+" + Regex.escape(functionName) + "\\s*\\(").find(blanked) ?: return null
        val openBrace = blanked.indexOf('{', decl.range.first)
        if (openBrace < 0) return null
        var depth = 0
        for (i in openBrace until blanked.length) {
            when (blanked[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return openBrace..i
                }
            }
        }
        return null
    }

    @Test
    fun noSearchTeamsOutsideIdentityLayer() {
        val root = locateMainJavaRoot()
        val violations = mutableListOf<String>()
        var scanned = 0
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                scanned++
                if (file.name in identityLayerFiles) return@forEach
                val code = stripComments(file.readText(Charsets.UTF_8))
                val occurrences = Regex("searchteams", RegexOption.IGNORE_CASE)
                    .findAll(code).map { it.range.first }.toList()
                if (occurrences.isEmpty()) return@forEach

                val allowedFunction = legacySearchTeamsAllowlist[file.name]
                if (allowedFunction == null) {
                    violations.add("${file.path}: `searchteams` outside identity layer and not in legacy allowlist")
                    return@forEach
                }
                val span = functionBodySpan(code, allowedFunction)
                if (span == null) {
                    violations.add("${file.path}: allowlisted function $allowedFunction not found; allowlist entry is stale")
                    return@forEach
                }
                val outside = occurrences.filter { it !in span }
                if (outside.isNotEmpty()) {
                    violations.add(
                        "${file.path}: `searchteams` outside allowlisted $allowedFunction " +
                            "(${outside.size} of ${occurrences.size} occurrence(s) escape the legacy exception)"
                    )
                }
            }
        assertTrue("Boundary scan found no Kotlin files under ${root.path}", scanned > 0)
        assertTrue(
            "Found `searchteams` outside identity layer / legacy allowlist: $violations",
            violations.isEmpty()
        )
    }

    @Test
    fun noNationalDecisionOutsideIdentityResolverInLoadPackage() {
        val root = locateMainJavaRoot()
        val loadPkgDir = root.walkTopDown()
            .firstOrNull { it.isDirectory && it.path.endsWith("livetv${File.separator}sports${File.separator}load") }
        assertTrue(
            "Load package dir not found under ${root.path} — boundary test must not silently pass",
            loadPkgDir != null
        )

        val nationalDecisionRegex = Regex("\\.\\s*national\\b|\\bisNational\\b")
        val violations = mutableListOf<String>()
        loadPkgDir!!.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                if (file.name in nationalDecisionAllowlist) return@forEach
                val code = stripComments(file.readText(Charsets.UTF_8))
                if (nationalDecisionRegex.containsMatchIn(code)) {
                    violations.add(file.path)
                }
            }
        assertTrue(
            "Found national decision outside IdentityResolver: $violations",
            violations.isEmpty()
        )
    }
}

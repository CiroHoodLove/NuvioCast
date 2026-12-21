package com.nuvio.tv.livetv.sports

import java.text.Normalizer

/**
 * Rule-based team-name matcher for logo resolution (round 4; replaces the fuzzy scorer).
 *
 * Nationals and clubs are separate universes by construction: a national team
 * only ever matches an exact or aliased country name, and a bare national name
 * is never accepted as a club candidate. Club matching is a ranked list of
 * explainable rules (exact, expanded-exact, acronym+city, distinctive-sequence,
 * safe extension, soft extension, safe city-drop); there is no similarity
 * threshold to clear, so a prefix resemblance ("algeria" vs "alger") can never
 * produce a match. A miss is always preferred over a wrong crest.
 *
 * Round-4 guards (app-scale sweep, matcher_test/RESULTS5.md — 5,568 clubs x
 * 210 nationals, 0 wrong accepts): hard identity words are excluded from the
 * distinctive set and carry an asymmetric guard that tolerates acronym-derived
 * asymmetry (SC->sporting, USM->union); a single shared distinctive token
 * never accepts when the stripped non-boilerplate tokens differ; multi-token
 * distinctive sets must agree in sequence; bare national names reject in the
 * club universe.
 */
internal object TeamLogoMatcher {

    enum class Universe { NATIONAL, CLUB }

    data class MatchDecision(val accepted: Boolean, val rank: Int, val rule: String)

    private class ParsedName(
        val norm: String,
        val raw: List<String>,
        val expanded: List<String>,
        val contracted: List<String>,
        val acronyms: Set<String>,
        val variants: Set<String>,
        val hasClubMarker: Boolean,
        val distinctive: List<String>,
        val distinctiveSet: Set<String>,
        /** Hard+soft identity words present via raw+expanded+contracted (canonicalised). */
        val identity: Set<String>,
        /** Hard identity words literally present in the raw name (canonicalised). */
        val rawIdentity: Set<String>,
        /** Raw generic tokens that are not pure boilerplate (central, deportivo, ...): they still distinguish clubs. */
        val removedTokens: Set<String>,
    )

    // ------------------------------------------------------------------ tables

    /** Canonical abbreviation -> primary multi-word expansion (used bidirectionally). */
    private val ABBR_TO_EXPANSION: Map<String, List<String>> = mapOf(
        "cs" to listOf("club", "sportif"),
        "tp" to listOf("tout", "puissant"),
        "css" to listOf("club", "sportif", "sfaxien"),
        "usm" to listOf("union", "sportive", "medina"),
        "usma" to listOf("union", "sportive", "medina", "alger"),
        "us" to listOf("union", "sportive"),
        "js" to listOf("jeunesse", "sportive"),
        "jsk" to listOf("jeunesse", "sportive", "kabylie"),
        "cr" to listOf("chabab", "riadhi"),
        "crb" to listOf("chabab", "riadhi", "belouizdad"),
        "mc" to listOf("mouloudia", "club"),
        "mca" to listOf("mouloudia", "club", "alger"),
        "es" to listOf("entente", "sportive"),
        "ess" to listOf("entente", "sportive", "setif"),
        "est" to listOf("esperance", "sportive", "tunis"),
        "ca" to listOf("club", "africain"),
        "as" to listOf("association", "sportive"),
        "fc" to listOf("football", "club"),
        "sc" to listOf("sporting", "club"),
        "fk" to listOf("fotballklubb"),
        "sk" to listOf("sportklub"),
        "bk" to listOf("boldklub"),
        "if" to listOf("idrottsforening"),
        "sv" to listOf("sportverein"),
        "cd" to listOf("club", "deportivo"),
        "ac" to listOf("associazione", "calcio"),
        "afc" to listOf("association", "football", "club"),
        "ssc" to listOf("societa", "sportiva", "calcio"),
        "rc" to listOf("racing", "club"),
        "rcd" to listOf("club", "deportivo"),
        "ud" to listOf("union", "deportiva"),
        "sd" to listOf("sociedad", "deportiva"),
        "cf" to listOf("club", "de", "futbol"),
        "sl" to listOf("sport", "lisboa"),
        "ogc" to listOf("olympique", "gymnaste", "club"),
        "psg" to listOf("paris", "saint", "germain"),
        "rb" to listOf("rasenballsport"),
        "vfb" to listOf("verein", "fur", "bewegungsspiele"),
        "vfl" to listOf("verein", "fur", "leibesubungen"),
        "tsv" to listOf("turn", "und", "sportverein"),
        "tsg" to listOf("turn", "und", "sportgemeinschaft"),
        "nk" to listOf("nogometni", "klub"),
        "gnk" to listOf("gradanski", "nogometni", "klub"),
        "hnk" to listOf("hrvatski", "nogometni", "klub"),
        "pfc" to listOf("professional", "football", "club"),
        "cska" to listOf("central", "sports", "club", "of", "the", "army"),
    )

    /** Multi-word phrases -> canonical abbreviation for reverse contraction (longest first). */
    private val PHRASE_TO_ABBR: List<Pair<List<String>, String>> = buildList {
        ABBR_TO_EXPANSION.forEach { (abbr, phrase) -> add(phrase to abbr) }
        add(listOf("club", "sportive") to "cs")
        add(listOf("club", "sportivo") to "cs")
        add(listOf("clube", "sportivo") to "cs")
        add(listOf("union", "sportive", "musulmane") to "usm")
        add(listOf("unione", "sportiva") to "us")
        add(listOf("esperance", "sportive") to "es")
        add(listOf("etoile", "sportive") to "es")
        add(listOf("club", "atletico") to "ca")
        add(listOf("clube", "atletico") to "ca")
        add(listOf("associazione", "sportiva") to "as")
        add(listOf("futbol", "club") to "fc")
        add(listOf("futebol", "clube") to "fc")
        add(listOf("fussball", "club") to "fc")
        add(listOf("sport", "club") to "sc")
        add(listOf("sports", "club") to "sc")
        add(listOf("sport", "clube") to "sc")
        add(listOf("fotbollsklubb") to "fk")
        add(listOf("fudbalski", "klub") to "fk")
        add(listOf("sport", "klub") to "sk")
        add(listOf("bollklubb") to "bk")
        add(listOf("idrettsforening") to "if")
        add(listOf("clube", "desportivo") to "cd")
        add(listOf("athletic", "club") to "ac")
        add(listOf("athletic", "football", "club") to "afc")
        add(listOf("club", "futbol") to "cf")
        add(listOf("red", "bull") to "rb")
    }.sortedByDescending { it.first.size }

    private val CLUB_ACRONYMS = setOf(
        "fc", "sc", "cf", "ac", "afc", "cd", "ca", "fk", "sk", "bk", "if", "sv", "ssc", "as", "us", "cs",
        "usm", "usma", "usmh", "usmb", "usmk", "js", "jsk", "jsm", "jss", "cr", "crb", "mc", "mca", "mco",
        "es", "ess", "est", "esm", "css", "csc", "cab", "aso", "asm", "ir", "irt", "mo", "wa", "wac",
        "rc", "rcd", "rca", "rck", "rs", "rsb", "oc", "ocs", "na", "nahd", "nc", "mb",
        "far", "mas", "fus", "husa", "dhj", "mat", "kacm",
        "ud", "sd", "sl", "nk", "gnk", "hnk", "pfc", "cska",
        "rb", "vfb", "vfl", "tsv", "tsg", "ogc", "ss", "aj", "losc", "sm", "fsv", "spvgg",
        "psv", "az", "nec", "nac", "rkc", "ado", "krc", "kaa", "kv", "rsc", "usg", "bvb", "gd", "ad",
    )

    /** Acronym forms of the same club prefix (contracted longest-phrase variants) count as compatible. */
    private val ACRONYM_EQUIVALENCE: List<Set<String>> = listOf(
        setOf("cs", "css"),
        setOf("cr", "crb"),
        setOf("es", "ess"),
        setOf("usm", "usma"),
        setOf("mc", "mca"),
        setOf("js", "jsk"),
        setOf("ca", "rca"),
        setOf("wa", "wac"),
    )

    private fun acronymsCompatible(a: Set<String>, b: Set<String>): Boolean {
        if (a.isEmpty() || b.isEmpty()) return true
        if (a.intersect(b).isNotEmpty()) return true
        return ACRONYM_EQUIVALENCE.any { g -> a.intersect(g).isNotEmpty() && b.intersect(g).isNotEmpty() }
    }

    /** Words that mark a name as a club's, never a national team's. */
    private val CLUB_WORDS = setOf(
        "club", "clube", "klub", "klubb", "fc", "sc", "cf", "ac",
        "union", "jeunesse", "chabab", "mouloudia", "entente", "esperance", "etoile",
        "dinamo", "dynamo", "zenit", "olimpia", "spartak", "lokomotiv", "racing", "sporting",
    )

    /**
     * Hard identity words differentiate same-city clubs (Spartak vs Dynamo).
     * Excluded from the distinctive set; the asymmetric guard rejects when the
     * hard sets differ by a token literally in the raw name, or are disjoint.
     */
    private val HARD_IDENTITY_WORDS = setOf(
        "spartak", "dynamo", "lokomotiv", "torpedo", "zenit",
        "olympique", "olympiacos", "union", "jeunesse", "chabab", "mouloudia",
        "entente", "esperance", "etoile", "racing", "sporting", "olimpia",
        "inter", "internacional", "internazionale", "nacional",
    )

    /** Soft identity tokens stay in the distinctive set (they distinguish, but a bare-name feed variant may drop them). */
    private val SOFT_IDENTITY = setOf("united", "wanderers", "athletic", "atletico", "real", "sociedad", "cp", "cska")

    private val IDENTITY_WORDS = HARD_IDENTITY_WORDS + SOFT_IDENTITY

    /** Boilerplate tokens stripped before distinctive comparison (identity words are NOT here; they are handled separately). */
    private val GENERIC_TOKENS = setOf(
        "club", "clube", "clubs", "klub", "klubb",
        "associacao", "association", "asociacion", "associazione",
        "football", "futbol", "futebol", "calcio", "fotball", "fotboll", "fussball",
        "sport", "sports", "sportif", "sportive", "sportivo", "sportiva",
        "atletica", "athletique",
        "deportivo", "desportivo", "deportiva", "societa", "verein",
        "de", "da", "do", "dos", "das", "del", "di", "du", "des", "d", "la", "le", "les", "el", "al", "of", "the", "and", "und", "fur",
        "saint", "st", "san", "sankt",
        "sportklub", "gradanski", "nogometni", "hrvatski", "professional", "central", "army",
        "tout", "puissant", "fotballklubb", "boldklub", "idrottsforening", "sportverein",
        "rasenballsport", "gymnaste", "bewegungsspiele", "leibesubungen", "sportgemeinschaft",
        "riadhi",
        "ii", "b", "u23", "u21", "u19", "women", "feminine", "femenino", "reserves", "academy", "castilla", "filial", "beti",
    )

    /**
     * Raw generic tokens that are pure boilerplate and never distinguish clubs.
     * Raw generics NOT in this set (central, deportivo, deportiva, ...) still
     * distinguish: they land in [ParsedName.removedTokens] and block
     * single-token distinctive accepts when they differ.
     */
    private val BOILERPLATE_TOKENS = setOf(
        "club", "clube", "clubs", "klub", "klubb", "associacao", "association",
        "asociacion", "associazione", "football", "futbol", "futebol", "calcio",
        "fotball", "fotboll", "fussball", "sportif",
        "sportive", "sportivo", "sportiva", "sportklub", "fotballklubb",
        "boldklub", "idrottsforening", "sportverein", "nogometni", "gradanski",
        "hrvatski", "professional", "army", "tout", "puissant", "rasenballsport",
        "gymnaste", "bewegungsspiele", "leibesubungen", "sportgemeinschaft",
        "de", "da", "do", "dos", "das", "del", "di", "du", "des", "d", "la",
        "le", "les", "el", "al", "of", "the", "and", "und", "fur", "saint",
        "st", "san", "sankt", "riadhi", "societa", "verein",
    )

    /** Women's / reserve / youth markers: a marked side is a different team unless both sides carry the same markers. */
    private val VARIANT_MARKERS = setOf(
        "women", "feminine", "femenino", "ii", "b", "u23", "u21", "u19", "reserves", "academy", "castilla", "filial", "beti",
    )

    /** Token canonicalisation, applied BEFORE the generic/identity filter. */
    private val CANONICAL_TOKEN = mapOf(
        "algiers" to "alger",
        "utd" to "united",
        "st" to "saint",
        "sankt" to "saint",
        "ath" to "athletic",
        "dep" to "deportivo",
        "desportivo" to "deportivo",
        "ind" to "independiente",
        "lyonnais" to "lyon",
        "olympic" to "olympiacos",
        "olympiakos" to "olympiacos",
        "man" to "manchester",
        "munchen" to "munich",
        "warszawa" to "warsaw",
        "dinamo" to "dynamo",
    )

    /** National-team name aliases (normalised whole name -> canonical). */
    private val NATIONAL_ALIASES = mapOf(
        "congo dr" to "dr congo",
        "democratic republic of congo" to "dr congo",
        "democratic republic of the congo" to "dr congo",
        "cote d ivoire" to "ivory coast",
        "korea republic" to "south korea",
        "republic of ireland" to "ireland",
        "usa" to "united states",
        "us" to "united states",
        "turkiye" to "turkey",
        "czech republic" to "czechia",
    )

    /** Whole-name club aliases, canonicalised before matching (club universe only). */
    private val CLUB_ALIASES = mapOf(
        "fc internazionale milano" to "inter",
        "internazionale milano" to "inter",
        "internazionale" to "inter",
        "fk crvena zvezda" to "red star belgrade",
        "crvena zvezda" to "red star belgrade",
        "paris sg" to "paris saint germain",
        "raja ca" to "raja casablanca",
        "club atletico river plate" to "river plate",
        "sl benfica" to "benfica",
        "ca cerro" to "cerro",
        "ca lisieux pays d auge" to "ca lisieux",
        "lisieux pays d auge" to "ca lisieux",
        "maniema union" to "maniema",
        "as maniema union" to "maniema",
        "as maniema" to "maniema",
        "olympique de marseille" to "marseille",
        "olympique marseille" to "marseille",
        "olympique lyonnais" to "lyon",
        "sporting clube de portugal" to "sporting cp",
        "cd el nacional" to "el nacional",
    )

    /** Extra distinctive tokens a single-token club name may safely gain (explicit only; no general soft-extension). */
    private val CLUB_SAFE_EXTENSIONS: Map<String, Set<String>> = mapOf(
        "brighton" to setOf("hove", "albion"),
        "tottenham" to setOf("hotspur"),
        "wolverhampton" to setOf("wanderers"),
        "sundowns" to setOf("mamelodi"),
        "hilal" to setOf("saudi"),
        "kotoko" to setOf("asante"),
        "pirates" to setOf("orlando"),
        "chiefs" to setOf("kaizer"),
        "newcastle" to setOf("united"),
        "leeds" to setOf("united"),
        "bilbao" to setOf("athletic"),
        "eibar" to setOf("sociedad"),
    )

    /** City tokens that may be dropped when a shared distinctive (or shared hard-identity) token identifies the club. */
    private val CLUB_SAFE_CITY_DROP: Map<String, Set<String>> = mapOf(
        "olimpia" to setOf("asuncion"),
        "zenit" to setOf("petersburg"),
        "wydad" to setOf("casablanca"),
        "raja" to setOf("casablanca", "athletic"),
        "olympiacos" to setOf("piraeus"),
        "bayern" to setOf("munich"),
        "hearts" to setOf("accra"),
    )

    /**
     * Bare national names (normalised): the app's 210 national teams plus
     * national-alias keys/values. In the club universe a candidate whose norm
     * is one of these is never a club (San Marino Calcio must not take the
     * San Marino crest). Bundled constant, not runtime-injected: the set is
     * fixed, and a constant keeps the reverse wall deterministic and testable.
     */
    private val NATIONAL_BARE: Set<String> = setOf(
        "afghanistan", "albania", "algeria", "american samoa", "andorra", "angola",
        "anguilla", "antigua and barbuda", "argentina", "armenia", "aruba", "australia",
        "austria", "azerbaijan", "bahamas", "bahrain", "bangladesh", "barbados",
        "belarus", "belgium", "belize", "benin", "bermuda", "bhutan",
        "bolivia", "bosnia herzegovina", "botswana", "brazil", "british virgin islands", "brunei darussalam",
        "bulgaria", "burkina faso", "burundi", "cambodia", "cameroon", "canada",
        "cape verde", "cayman islands", "central african republic", "chad", "chile", "china",
        "chinese taipei", "colombia", "comoros", "congo", "congo dr", "cook islands",
        "costa rica", "cote d ivoire", "croatia", "cuba", "curacao", "cyprus",
        "czech republic", "czechia", "democratic republic of congo", "democratic republic of the congo", "denmark", "djibouti",
        "dominica", "dominican republic", "dr congo", "ecuador", "egypt", "el salvador",
        "england", "equatorial guinea", "eritrea", "estonia", "eswatini", "ethiopia",
        "faroe islands", "fiji", "finland", "france", "gabon", "gambia",
        "georgia", "germany", "ghana", "gibraltar", "greece", "grenada",
        "guam", "guatemala", "guinea", "guinea bissau", "guyana", "haiti",
        "honduras", "hong kong", "hungary", "iceland", "india", "indonesia",
        "iran", "iraq", "ireland", "israel", "italy", "ivory coast",
        "jamaica", "japan", "jordan", "kazakhstan", "kenya", "korea republic",
        "kosovo", "kuwait", "kyrgyz republic", "laos", "latvia", "lebanon",
        "lesotho", "liberia", "libya", "liechtenstein", "lithuania", "luxembourg",
        "macau", "madagascar", "malawi", "malaysia", "maldives", "mali",
        "malta", "mauritania", "mauritius", "mexico", "moldova", "mongolia",
        "montenegro", "montserrat", "morocco", "mozambique", "myanmar", "namibia",
        "nepal", "netherlands", "new caledonia", "new zealand", "nicaragua", "niger",
        "nigeria", "north korea", "north macedonia", "northern ireland", "norway", "oman",
        "pakistan", "palestine", "panama", "papua new guinea", "paraguay", "peru",
        "philippines", "poland", "portugal", "puerto rico", "qatar", "republic of ireland",
        "romania", "rwanda", "samoa", "san marino", "sao tome and principe", "saudi arabia",
        "scotland", "senegal", "serbia", "seychelles", "sierra leone", "singapore",
        "slovakia", "slovenia", "solomon islands", "somalia", "south africa", "south korea",
        "south sudan", "spain", "sri lanka", "st kitts and nevis", "st lucia", "st vincent and the grenadines",
        "sudan", "suriname", "sweden", "switzerland", "syria", "tahiti",
        "tajikistan", "tanzania", "thailand", "timor leste", "togo", "tonga",
        "trinidad and tobago", "tunisia", "turkey", "turkiye", "turkmenistan", "turks and caicos islands",
        "uganda", "ukraine", "united arab emirates", "united states", "uruguay", "us",
        "us virgin islands", "usa", "uzbekistan", "vanuatu", "venezuela", "vietnam",
        "wales", "yemen", "zambia", "zimbabwe",
    )

    // ------------------------------------------------------------------ normalisation & parsing

    private val SPECIAL = mapOf(
        'ø' to "o", 'æ' to "ae", 'œ' to "oe", 'ß' to "ss", 'ł' to "l", 'đ' to "d", 'ı' to "i",
    )

    /**
     * Lowercase, fold diacritics, keep [a-z0-9] words. An apostrophe is a
     * separator ("d'Alger" -> "d alger"; "Côte d'Ivoire" -> "cote d ivoire").
     */
    private fun norm(s: String): String {
        if (s.isEmpty()) return ""
        val nfd = Normalizer.normalize(s, Normalizer.Form.NFD)
        val sb = StringBuilder(nfd.length)
        var pendingSpace = false
        for (c in nfd) {
            if (Character.getType(c) == Character.NON_SPACING_MARK.toInt()) continue
            if (c == '\'' || c == '’') {
                if (sb.isNotEmpty()) pendingSpace = true
                continue
            }
            val lower = c.lowercaseChar()
            val special = SPECIAL[lower]
            if (special != null) {
                if (pendingSpace && sb.isNotEmpty()) sb.append(' ')
                sb.append(special)
                pendingSpace = false
            } else if (lower in 'a'..'z' || lower in '0'..'9') {
                if (pendingSpace && sb.isNotEmpty()) sb.append(' ')
                sb.append(lower)
                pendingSpace = false
            } else if (sb.isNotEmpty()) {
                pendingSpace = true
            }
        }
        return sb.toString()
    }

    private fun expandTokens(tokens: List<String>): List<String> {
        if (tokens.isEmpty()) return tokens
        val out = ArrayList<String>(tokens.size + 3)
        for (t in tokens) {
            val exp = ABBR_TO_EXPANSION[t]
            if (exp != null) out.addAll(exp) else out.add(t)
        }
        return out
    }

    private fun contractTokens(tokens: List<String>): List<String> {
        if (tokens.size < 2) return tokens
        val out = ArrayList<String>(tokens.size)
        var i = 0
        while (i < tokens.size) {
            var matched = false
            for ((phrase, abbr) in PHRASE_TO_ABBR) {
                val len = phrase.size
                if (i + len <= tokens.size && tokens.subList(i, i + len) == phrase) {
                    out.add(abbr)
                    i += len
                    matched = true
                    break
                }
            }
            if (!matched) {
                out.add(tokens[i])
                i++
            }
        }
        return out
    }

    private fun parseName(s: String): ParsedName {
        val n = norm(s)
        val raw = if (n.isEmpty()) emptyList() else n.split(' ')
        val expanded = expandTokens(raw)
        val contracted = contractTokens(raw)
        val acronyms = HashSet<String>()
        for (it in raw) if (it in CLUB_ACRONYMS) acronyms.add(it)
        for (it in expanded) if (it in CLUB_ACRONYMS) acronyms.add(it)
        for (it in contracted) if (it in CLUB_ACRONYMS) acronyms.add(it)
        val variants = HashSet<String>()
        for (it in raw) if (it in VARIANT_MARKERS) variants.add(it)
        // Trailing "atletico" is the Spanish reserve-side convention (Sevilla
        // Atletico); leading atletico (Atletico Madrid) is a senior name.
        if (raw.size > 1 && raw.last() == "atletico") variants.add("atletico-reserve")
        val hasClubMarker = raw.any { it in CLUB_ACRONYMS || it in CLUB_WORDS }
        // Canonicalisation BEFORE the generic/identity filter.
        val canonExpanded = expanded.map { CANONICAL_TOKEN[it] ?: it }
        // Identity presence via raw+expanded+contracted (canonicalised), so
        // acronym identities (cska, cp) fire even though expansion erases them.
        val identity = HashSet<String>()
        for (it in raw + expanded + contracted) {
            val c = CANONICAL_TOKEN[it] ?: it
            if (c in IDENTITY_WORDS) identity.add(c)
        }
        // Hard identity literally in the raw name: only these carry asymmetry.
        val rawIdentity = HashSet<String>()
        for (it in raw) {
            val c = CANONICAL_TOKEN[it] ?: it
            if (c in HARD_IDENTITY_WORDS) rawIdentity.add(c)
        }
        // Soft identity tokens stay in distinctive; hard ones are excluded.
        val distinctive = canonExpanded.filter {
            it.isNotEmpty() && it !in GENERIC_TOKENS && it !in CLUB_ACRONYMS &&
                it !in VARIANT_MARKERS && it !in HARD_IDENTITY_WORDS
        }
        // Raw generic tokens that are not pure boilerplate still distinguish
        // clubs (Central Espanol vs Deportivo Espanol). Expansion-derived
        // generics (CD -> deportivo) do not count.
        val removedTokens = HashSet<String>()
        for (it in raw) {
            val c = CANONICAL_TOKEN[it] ?: it
            if (c in GENERIC_TOKENS && c !in BOILERPLATE_TOKENS) removedTokens.add(c)
        }
        return ParsedName(
            norm = n,
            raw = raw,
            expanded = expanded,
            contracted = contracted,
            acronyms = acronyms,
            variants = variants,
            hasClubMarker = hasClubMarker,
            distinctive = distinctive,
            distinctiveSet = distinctive.toSet(),
            identity = identity,
            rawIdentity = rawIdentity,
            removedTokens = removedTokens,
        )
    }

    /** True when [name] carries a club acronym or club word: a national team must never resolve to it. */
    fun looksLikeClubName(name: String): Boolean = parseName(name).hasClubMarker

    // ------------------------------------------------------------------ decision

    private fun prep(names: List<String>, clubAlias: Boolean): List<ParsedName> {
        val seen = LinkedHashSet<String>()
        for (x in names) if (x.isNotBlank()) seen.add(x)
        val parsed = seen.map { x ->
            val p = parseName(x)
            if (clubAlias) CLUB_ALIASES[p.norm]?.let { parseName(it) } ?: p else p
        }
        return parsed.filter { it.norm.isNotEmpty() }
    }

    /**
     * Decides whether any of [candidateNames] is the team named by [teamNames]
     * in [universe]. Ranks: 100 exact, 95 alias/expanded-exact, 90
     * acronym+city, 85 distinctive-sequence, 75 safe extension, 70 soft
     * extension / safe city-drop; 0 rejected (rule says why).
     */
    fun decide(universe: Universe, teamNames: List<String>, candidateNames: List<String>): MatchDecision {
        val teams = prep(teamNames, clubAlias = universe == Universe.CLUB)
        if (teams.isEmpty()) return MatchDecision(false, 0, "REJECT_EMPTY_TEAM")
        val cands = prep(candidateNames, clubAlias = universe == Universe.CLUB)
        if (cands.isEmpty()) return MatchDecision(false, 0, "REJECT_EMPTY_CANDIDATE")

        if (universe == Universe.NATIONAL) {
            for (c in cands) {
                // Exact/alias matching runs before any club-marker consideration;
                // only variant-marked candidates are skipped (US Virgin Islands
                // must match itself despite the "us" token).
                if (c.variants.isNotEmpty()) continue
                val cCanon = NATIONAL_ALIASES[c.norm] ?: c.norm
                for (t in teams) {
                    if (t.norm == c.norm) return MatchDecision(true, 100, "NAT_EXACT")
                    val tCanon = NATIONAL_ALIASES[t.norm] ?: t.norm
                    if (tCanon == cCanon) return MatchDecision(true, 95, "NAT_ALIAS")
                }
            }
            return MatchDecision(false, 0, "REJECT_NATIONAL_NO_EXACT")
        }

        var best = MatchDecision(false, 0, "REJECT_NO_RULE")
        for (t in teams) {
            for (c in cands) {
                if (t.variants != c.variants) {
                    if (best.rank == 0) best = MatchDecision(false, 0, "REJECT_VARIANT_MISMATCH")
                    continue
                }
                // Hard-identity guard: reject when the hard sets differ by a
                // token literally in the raw name of the side carrying it
                // (acronym-derived asymmetry is tolerated: SC->sporting,
                // CR->chabab), or when both sides carry hard identity and
                // share none.
                val tHard = t.identity.intersect(HARD_IDENTITY_WORDS)
                val cHard = c.identity.intersect(HARD_IDENTITY_WORDS)
                val diffRaw = (tHard - cHard).intersect(t.rawIdentity) + (cHard - tHard).intersect(c.rawIdentity)
                if (diffRaw.isNotEmpty() || (tHard.isNotEmpty() && cHard.isNotEmpty() && tHard.intersect(cHard).isEmpty())) {
                    if (best.rank == 0) best = MatchDecision(false, 0, "REJECT_IDENTITY_CONFLICT")
                    continue
                }
                // A bare national name is never a club candidate (San Marino
                // Calcio must not take the San Marino crest).
                if (c.norm in NATIONAL_BARE && t.norm != c.norm) {
                    if (best.rank == 0) best = MatchDecision(false, 0, "REJECT_BARE_NATION")
                    continue
                }
                if (t.norm == c.norm) return MatchDecision(true, 100, "CLUB_EXACT")
                // Expanded-equality BEFORE acronym-conflict: "CS Sfaxien" IS "Club Sportif Sfaxien".
                if (t.expanded == c.expanded || t.contracted == c.contracted) {
                    if (95 > best.rank) best = MatchDecision(true, 95, "CLUB_EXACT_EXPANDED")
                    continue
                }
                if (t.acronyms.isNotEmpty() && c.acronyms.isNotEmpty() && !acronymsCompatible(t.acronyms, c.acronyms)) {
                    if (best.rank == 0) best = MatchDecision(false, 0, "REJECT_ACRONYM_CONFLICT")
                    continue
                }
                if (
                    t.acronyms.isNotEmpty() && c.acronyms.isNotEmpty() &&
                    acronymsCompatible(t.acronyms, c.acronyms) &&
                    (t.acronyms.intersect(c.acronyms).isNotEmpty() ||
                        ACRONYM_EQUIVALENCE.any { g -> t.acronyms.intersect(g).isNotEmpty() && c.acronyms.intersect(g).isNotEmpty() }) &&
                    t.distinctiveSet.isNotEmpty() && t.distinctiveSet == c.distinctiveSet
                ) {
                    if (90 > best.rank) best = MatchDecision(true, 90, "CLUB_ACRONYM_AND_CITY")
                    continue
                }
                if (t.distinctiveSet.isNotEmpty() && t.distinctiveSet == c.distinctiveSet) {
                    // A single shared token never accepts when the stripped
                    // non-boilerplate tokens differ (Central Espanol vs
                    // Deportivo Espanol; Pena Deportiva vs Pena Sport).
                    if (t.distinctiveSet.size == 1 && t.removedTokens != c.removedTokens) {
                        if (best.rank == 0) best = MatchDecision(false, 0, "REJECT_REMOVED_TOKEN_CONFLICT")
                        continue
                    }
                    // Multi-token distinctive sets must also agree in sequence
                    // (FC United of Manchester != Manchester United).
                    if (t.distinctive == c.distinctive || t.distinctiveSet.size == 1) {
                        if (85 > best.rank) best = MatchDecision(true, 85, "CLUB_DISTINCTIVE_EXACT_SEQ")
                        continue
                    }
                    if (best.rank == 0) best = MatchDecision(false, 0, "REJECT_DISTINCTIVE_ORDER")
                    continue
                }
                val tOnly = t.distinctiveSet - c.distinctiveSet
                val cOnly = c.distinctiveSet - t.distinctiveSet
                val shared = t.distinctiveSet.intersect(c.distinctiveSet)
                // One-sided "sociedad" only (SD boilerplate: SD Ponferradina is
                // Ponferradina). No general soft-extension: Dundee United is
                // not Dundee.
                if ((shared - SOFT_IDENTITY).isNotEmpty() &&
                    ((tOnly == setOf("sociedad") && cOnly.isEmpty()) || (cOnly == setOf("sociedad") && tOnly.isEmpty()))
                ) {
                    if (70 > best.rank) best = MatchDecision(true, 70, "CLUB_SOFT_EXTENSION")
                    continue
                }
                // Safe extension (single-token base gains only listed tokens).
                if (t.distinctiveSet.size == 1 && t.distinctiveSet.all { it in c.distinctiveSet }) {
                    val safe = CLUB_SAFE_EXTENSIONS[t.distinctive[0]]
                    if (safe != null && safe.containsAll(cOnly) && 75 > best.rank) {
                        best = MatchDecision(true, 75, "CLUB_SAFE_EXTENSION")
                        continue
                    }
                }
                if (c.distinctiveSet.size == 1 && c.distinctiveSet.all { it in t.distinctiveSet }) {
                    val safe = CLUB_SAFE_EXTENSIONS[c.distinctive[0]]
                    if (safe != null && safe.containsAll(tOnly) && 75 > best.rank) {
                        best = MatchDecision(true, 75, "CLUB_SAFE_EXTENSION")
                        continue
                    }
                }
                // Safe city-drop: sets differ only by droppable city tokens
                // for a shared distinctive token — or a shared hard-identity
                // token (olimpia/zenit/olympiacos live outside distinctive).
                val sharedKeys = shared + t.identity.intersect(c.identity).intersect(HARD_IDENTITY_WORDS)
                if (sharedKeys.isNotEmpty() && (tOnly.isNotEmpty() || cOnly.isNotEmpty())) {
                    val droppable = HashSet<String>()
                    for (tok in sharedKeys) {
                        CLUB_SAFE_CITY_DROP[tok]?.let { droppable.addAll(it) }
                        CLUB_SAFE_EXTENSIONS[tok]?.let { droppable.addAll(it) }
                    }
                    if (droppable.isNotEmpty() && droppable.containsAll(tOnly) && droppable.containsAll(cOnly)) {
                        if (70 > best.rank) best = MatchDecision(true, 70, "CLUB_SAFE_CITY_DROP")
                    }
                }
            }
        }
        return best
    }
}

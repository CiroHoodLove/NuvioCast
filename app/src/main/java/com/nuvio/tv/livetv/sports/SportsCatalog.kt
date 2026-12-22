package com.nuvio.tv.livetv.sports

import java.text.Normalizer
import java.util.Locale

/**
 * Every league and sport the Sports page knows. ESPN's free feed covers most of them (scores,
 * logos, team colors, US networks); sports it doesn't cover are found in your own TV guide.
 */
object SportsCatalog {

    private val US = setOf("US")
    private val UK = setOf("UK", "IE")
    private val NA = setOf("US", "CA")
    private val EVERYWHERE = League.ALL_REGIONS

    val leagues: List<League> = listOf(
        // ---- American football
        // NFL and NBA: on by default in the US and Canada only (elsewhere, add them in Leagues or follow a team).
        League("football/nfl", Sport.AMERICAN_FOOTBALL, "NFL", "NFL", "football/nfl", guideWords = listOf("NFL"),
            regions = NA, minutes = 195, color = 0xFF013369),
        League("football/college-football", Sport.AMERICAN_FOOTBALL, "College Football", "NCAAF", "football/college-football",
            guideWords = listOf("College Football", "NCAA Football", "NCAAF", "CFB"), regions = NA, minutes = 210,
            schoolNames = true, espnQuery = "&groups=80", color = 0xFF1E3A5F),
        // ---- Basketball
        League("basketball/nba", Sport.BASKETBALL, "NBA", "NBA", "basketball/nba", guideWords = listOf("NBA"),
            regions = EVERYWHERE, minutes = 150, color = 0xFF1D428A),
        League("basketball/wnba", Sport.BASKETBALL, "WNBA", "WNBA", "basketball/wnba", guideWords = listOf("WNBA"),
            regions = EVERYWHERE, minutes = 120, color = 0xFFC8102E),
        League("basketball/mens-college-basketball", Sport.BASKETBALL, "Men's College Basketball", "NCAAM",
            "basketball/mens-college-basketball", guideWords = listOf("College Basketball", "NCAA Basketball", "NCAAM"),
            regions = US, minutes = 125, schoolNames = true, espnQuery = "&groups=50", color = 0xFF2B4C7E),
        League("basketball/womens-college-basketball", Sport.BASKETBALL, "Women's College Basketball", "NCAAW",
            "basketball/womens-college-basketball", guideWords = listOf("Women's College Basketball", "NCAAW"),
            regions = US, minutes = 125, schoolNames = true, espnQuery = "&groups=50", color = 0xFF5B3A8C),
        // ---- Hockey and baseball
        League("hockey/nhl", Sport.HOCKEY, "NHL", "NHL", "hockey/nhl", guideWords = listOf("NHL"),
            regions = setOf("US", "CA", "OTHER"), minutes = 160, color = 0xFF111111),
        League("baseball/mlb", Sport.BASEBALL, "MLB", "MLB", "baseball/mlb", guideWords = listOf("MLB", "Baseball", "Ligue Majeure de Baseball"),
            regions = setOf("US", "CA", "OTHER"), minutes = 185, color = 0xFF002D72),
        // ---- Football (soccer)
        League("soccer/eng.1", Sport.FOOTBALL, "Premier League", "EPL", "soccer/eng.1",
            guideWords = listOf("Premier League", "EPL", "Premier League Anglaise"),
            regions = EVERYWHERE, minutes = 115, color = 0xFF3D195B),
        League("soccer/eng.2", Sport.FOOTBALL, "Championship", "EFL", "soccer/eng.2", guideWords = listOf("Championship", "EFL"),
            regions = UK, minutes = 115, color = 0xFF1C2C5B),
        League("soccer/eng.3", Sport.FOOTBALL, "League One", "L1", "soccer/eng.3", guideWords = listOf("League One", "EFL"),
            regions = UK, minutes = 115, color = 0xFF1C2C5B),
        League("soccer/eng.4", Sport.FOOTBALL, "League Two", "L2", "soccer/eng.4", guideWords = listOf("League Two", "EFL"),
            regions = UK, minutes = 115, color = 0xFF1C2C5B),
        League("soccer/eng.fa", Sport.FOOTBALL, "FA Cup", "FA CUP", "soccer/eng.fa",
            guideWords = listOf("FA Cup", "Coupe d'Angleterre"),
            regions = UK, minutes = 125, color = 0xFF7A0019),
        League("soccer/eng.league_cup", Sport.FOOTBALL, "Carabao Cup", "EFL CUP", "soccer/eng.league_cup",
            guideWords = listOf("Carabao Cup", "EFL Cup", "League Cup", "Coupe de la Ligue Anglaise"), regions = UK, minutes = 125, color = 0xFF00563F),
        League("soccer/sco.1", Sport.FOOTBALL, "Scottish Premiership", "SPFL", "soccer/sco.1",
            guideWords = listOf("Scottish Premiership", "SPFL", "Championnat d'Écosse"), regions = UK, minutes = 115, color = 0xFF2B2D7A),
        League("soccer/eng.w.1", Sport.FOOTBALL, "Women's Super League", "WSL", "soccer/eng.w.1",
            guideWords = listOf("Women's Super League", "WSL"), regions = UK, minutes = 115, color = 0xFF2C1E5A),
        League("soccer/uefa.champions", Sport.FOOTBALL, "Champions League", "UCL", "soccer/uefa.champions",
            guideWords = listOf("Champions League", "UEFA Champions League", "UCL", "UEFA CL", "Ligue des Champions", "Liga de Campeones"),
            regions = EVERYWHERE, minutes = 120, color = 0xFF0B1E5B),
        League("soccer/uefa.europa", Sport.FOOTBALL, "Europa League", "UEL", "soccer/uefa.europa",
            guideWords = listOf("Europa League", "UEL", "Ligue Europa", "Liga Europa"),
            regions = setOf("UK", "IE", "US", "OTHER"), minutes = 120, color = 0xFFF26522),
        League("soccer/uefa.europa.conf", Sport.FOOTBALL, "Conference League", "UECL", "soccer/uefa.europa.conf",
            guideWords = listOf("Conference League", "Europa Conference League", "UECL", "Ligue Conférence", "Ligue Europa Conférence", "Liga Conferencia"),
            regions = UK, minutes = 120, color = 0xFF00A859),
        League("soccer/esp.1", Sport.FOOTBALL, "LaLiga", "LALIGA", "soccer/esp.1",
            guideWords = listOf("LaLiga", "La Liga", "Liga EA Sports", "Liga Española", "Primera División", "Championnat d'Espagne"),
            regions = EVERYWHERE, minutes = 115, color = 0xFFEE3524),
        League("soccer/ita.1", Sport.FOOTBALL, "Serie A", "SERIE A", "soccer/ita.1",
            guideWords = listOf("Serie A", "Lega Serie A", "Calcio Serie A", "Championnat d'Italie"),
            regions = setOf("UK", "IE", "US", "AU", "OTHER"), minutes = 115, color = 0xFF024494),
        League("soccer/ger.1", Sport.FOOTBALL, "Bundesliga", "BUNDES", "soccer/ger.1",
            guideWords = listOf("Bundesliga", "Fußball Bundesliga", "Championnat d'Allemagne"),
            regions = setOf("UK", "IE", "US", "AU", "OTHER"), minutes = 115, color = 0xFFD20515),
        League("soccer/fra.1", Sport.FOOTBALL, "Ligue 1", "LIGUE 1", "soccer/fra.1",
            guideWords = listOf("Ligue 1", "Ligue 1 McDonald's", "L1 McDonald's", "Championnat de France"),
            regions = setOf("UK", "IE", "OTHER"), minutes = 115, color = 0xFF091C3E),
        League("soccer/usa.1", Sport.FOOTBALL, "MLS", "MLS", "soccer/usa.1", guideWords = listOf("MLS"),
            regions = NA, minutes = 115, color = 0xFF001F5B),
        League("soccer/usa.nwsl", Sport.FOOTBALL, "NWSL", "NWSL", "soccer/usa.nwsl", guideWords = listOf("NWSL"),
            regions = US, minutes = 115, color = 0xFF0A2240),
        League("soccer/mex.1", Sport.FOOTBALL, "Liga MX", "LIGA MX", "soccer/mex.1",
            guideWords = listOf("Liga MX", "Liga BBVA MX", "Championnat du Mexique"),
            regions = US, minutes = 115, color = 0xFF1A7F3C),
        // ---- International (national teams: following one covers all of these)
        League("soccer/fifa.world", Sport.FOOTBALL, "World Cup", "WORLD CUP", "soccer/fifa.world",
            guideWords = listOf("World Cup", "FIFA World Cup", "Coupe du Monde", "Copa del Mundo", "Mondiale", "Mundial"),
            regions = EVERYWHERE, minutes = 120, color = 0xFF56042C, national = true),
        League("soccer/uefa.euro", Sport.FOOTBALL, "European Championship", "EURO", "soccer/uefa.euro",
            guideWords = listOf("European Championship", "UEFA Euro", "Euro UEFA", "Championnat d'Europe", "Eurocopa"),
            regions = setOf("UK", "IE", "OTHER"), minutes = 120, color = 0xFF143CDB, national = true),
        League("soccer/uefa.nations", Sport.FOOTBALL, "Nations League", "UNL", "soccer/uefa.nations",
            guideWords = listOf("Nations League", "Ligue des Nations", "Liga de Naciones"),
            regions = setOf("UK", "IE", "OTHER"), minutes = 120, color = 0xFF0E1B4D, national = true),
        League("soccer/fifa.worldq.uefa", Sport.FOOTBALL, "World Cup Qualifying (Europe)", "WCQ", "soccer/fifa.worldq.uefa",
            guideWords = listOf("World Cup Qualifier", "World Cup Qualifying", "Éliminatoires Coupe du Monde", "Qualifications Coupe du Monde"),
            regions = setOf("UK", "IE", "OTHER"), minutes = 120, color = 0xFF56042C, national = true),
        League("soccer/uefa.euroq", Sport.FOOTBALL, "Euro Qualifying", "EURO Q", "soccer/uefa.euroq",
            guideWords = listOf("Euro Qualifier", "European Qualifier", "Éliminatoires Euro", "Qualifications Euro"),
            regions = setOf("UK", "IE", "OTHER"), minutes = 120, color = 0xFF143CDB, national = true),
        League("soccer/fifa.friendly", Sport.FOOTBALL, "International Friendlies", "FRIENDLY", "soccer/fifa.friendly",
            guideWords = listOf("International Friendly", "Match Amical International", "Amistoso Internacional"),
            regions = emptySet(), minutes = 120, color = 0xFF33415C, national = true),
        League("soccer/fifa.worldq.concacaf", Sport.FOOTBALL, "World Cup Qualifying (CONCACAF)", "WCQ", "soccer/fifa.worldq.concacaf",
            guideWords = listOf("World Cup Qualifier", "World Cup Qualifying", "Éliminatoires Coupe du Monde", "Eliminatorias"),
            regions = NA, minutes = 120, color = 0xFF56042C, national = true),
        League("soccer/concacaf.nations.league", Sport.FOOTBALL, "CONCACAF Nations League", "CNL", "soccer/concacaf.nations.league",
            guideWords = listOf("Nations League", "Ligue des Nations", "Liga de Naciones"),
            regions = NA, minutes = 120, color = 0xFF002F6C, national = true),
        League("soccer/concacaf.gold", Sport.FOOTBALL, "Gold Cup", "GOLD CUP", "soccer/concacaf.gold",
            guideWords = listOf("Gold Cup", "Copa Oro"), regions = NA, minutes = 120, color = 0xFFB8860B, national = true),
        League("soccer/conmebol.america", Sport.FOOTBALL, "Copa América", "COPA", "soccer/conmebol.america",
            guideWords = listOf("Copa America", "Coupe d'Amérique du Sud"), regions = setOf("US", "OTHER"), minutes = 120, color = 0xFF003DA5, national = true),
        // ---- Rugby union internationals (ESPN; national teams: following England covers all of these)
        League("rugby/180659", Sport.RUGBY, "Six Nations", "6N", "rugby/180659",
            guideWords = listOf("Six Nations", "6 Nations", "Tournoi des Six Nations", "Tournoi des 6 Nations", "Sei Nazioni"),
            regions = setOf("UK", "IE", "OTHER"), minutes = 110, color = 0xFF0A2463, national = true),
        League("rugby/289234", Sport.RUGBY, "Rugby Test Matches", "TESTS", "rugby/289234",
            guideWords = listOf("Summer Tour", "Rugby Union", "Test Match", "Lions Tour"),
            regions = setOf("UK", "IE", "AU", "OTHER"), minutes = 110, color = 0xFF1B4332, national = true),
        League("rugby/244293", Sport.RUGBY, "The Rugby Championship", "TRC", "rugby/244293",
            guideWords = listOf("Rugby Championship", "Four Nations Rugby"), regions = setOf("AU", "OTHER"), minutes = 110, color = 0xFF002B5C, national = true),
        League("rugby/164205", Sport.RUGBY, "Rugby World Cup", "RWC", "rugby/164205",
            guideWords = listOf("Rugby World Cup", "Coupe du Monde de Rugby", "Copa del Mundo de Rugby", "Mondiale Rugby"),
            regions = setOf("UK", "IE", "AU", "US", "OTHER"), minutes = 110, color = 0xFF0B4F2E, national = true),
        League("rugby/17567", Sport.RUGBY, "Nations Championship", "NATIONS", "rugby/17567",
            guideWords = listOf("Nations Championship", "Autumn Nations", "Autumn Internationals"), regions = setOf("UK", "IE", "AU", "OTHER"), minutes = 110, color = 0xFF14213D, national = true),
        rug("289237", "Women's Rugby World Cup", "WRWC", listOf("Women's Rugby World Cup", "Coupe du Monde Féminine de Rugby"), color = 0xFF6A1B4D, women = true, national = true),
        // ---- Rugby union clubs
        rug("267979", "Premiership Rugby", "PREM", listOf("Premiership Rugby", "Gallagher Prem", "Gallagher Premiership"), setOf("UK", "IE"), 0xFF00205B),
        rug("270557", "United Rugby Championship", "URC", listOf("United Rugby Championship", "URC"), setOf("UK", "IE"), 0xFF0E2A47),
        rug("271937", "Champions Cup", "EPCR", listOf("Champions Cup", "Investec Champions Cup", "Coupe d'Europe Rugby"), setOf("UK", "IE", "OTHER"), 0xFF0A1F44),
        rug("272073", "Challenge Cup", "CHALL", listOf("Challenge Cup", "EPCR Challenge Cup", "Challenge Européen Rugby"), color = 0xFF2E4057),
        rug("270559", "Top 14", "TOP 14", listOf("Top 14", "Rugby Top 14"), setOf("OTHER"), 0xFF003F87),
        rug("242041", "Super Rugby Pacific", "SUPER", listOf("Super Rugby"), setOf("AU"), 0xFF00395D),
        rug("270563", "NPC (New Zealand)", "NPC", listOf("NPC", "Bunnings NPC", "Mitre 10 Cup"), setOf("AU"), 0xFF111111),
        rug("270555", "Currie Cup", "CURRIE", listOf("Currie Cup"), color = 0xFF006400),
        rug("289262", "Major League Rugby", "MLR", listOf("Major League Rugby", "MLR"), setOf("US"), 0xFF0B2545),
        // ---- Rugby league
        League("rugby-league/3", Sport.RUGBY, "NRL", "NRL", "rugby-league/3", guideWords = listOf("NRL", "National Rugby League", "NRL Premiership"),
            regions = setOf("AU"), minutes = 110, color = 0xFF1E2A5E),
        // ---- Cricket (live scores from ESPN; the guide's "Cricket" still finds the rest)
        League("cricket/8048", Sport.CRICKET, "Indian Premier League", "IPL", "cricket/8048", guideWords = listOf("IPL", "Indian Premier League"),
            regions = setOf("UK", "IE", "AU", "OTHER"), minutes = 230, color = 0xFF19398A),
        League("cricket/8044", Sport.CRICKET, "Big Bash League", "BBL", "cricket/8044", guideWords = listOf("Big Bash", "BBL", "KFC BBL"),
            regions = setOf("AU"), minutes = 200, color = 0xFF00A3E0),
        League("cricket/21275", Sport.CRICKET, "SA20", "SA20", "cricket/21275", guideWords = listOf("SA20", "Betway SA20"),
            regions = emptySet(), minutes = 220, color = 0xFF003B71),
        League("cricket/21266", Sport.CRICKET, "Major League Cricket", "MLC", "cricket/21266", guideWords = listOf("Major League Cricket", "MLC"),
            regions = US, minutes = 220, color = 0xFF0A2240),
        League("cricket/panel", Sport.CRICKET, "International Cricket", "INTL", "cricket/panel",
            guideWords = listOf("Test Match", "ODI", "One Day International", "T20 International", "The Ashes"),
            regions = setOf("UK", "IE", "AU", "OTHER"), minutes = 480, color = 0xFF0E5A3A),
        // ---- Aussie rules
        League("australian-football/afl", Sport.AUSSIE_RULES, "AFL", "AFL", "australian-football/afl", guideWords = listOf("AFL", "Aussie Rules"),
            regions = setOf("AU"), minutes = 150, color = 0xFF01285E),
        // ---- More football (soccer): followable everywhere, in All Events where they're watched
        soc("eng.5", "National League", "NL", listOf("National League", "Vanarama National League"), UK, 0xFF2C3E50),
        soc("eng.trophy", "EFL Trophy", "EFL TR", listOf("EFL Trophy", "Vertu Trophy"), color = 0xFF1C2C5B),
        soc("eng.w.fa", "Women's FA Cup", "WFA", listOf("Women's FA Cup"), color = 0xFF7A0019),
        soc("eng.w.league_cup", "Women's League Cup", "WLC", listOf("Women's League Cup", "Subway Cup"), color = 0xFF2C1E5A),
        soc("sco.2", "Scottish Championship", "SCO 2", listOf("Scottish Championship"), color = 0xFF2B2D7A),
        soc("sco.tennents", "Scottish Cup", "SCO CUP", listOf("Scottish Cup"), UK, 0xFF1F3A93),
        soc("sco.cis", "Scottish League Cup", "SCO LC", listOf("Scottish League Cup", "Premier Sports Cup"), UK, 0xFF2B2D7A),
        soc("uefa.wchampions", "Women's Champions League", "UWCL",
            listOf("Women's Champions League", "UWCL", "Ligue des Champions Féminine"), setOf("UK", "IE", "US"), 0xFF0B1E5B),
        soc("esp.2", "LaLiga 2", "LALIGA2", listOf("LaLiga 2", "LaLiga2", "LaLiga Hypermotion", "Segunda", "Segunda División"), color = 0xFFEE3524),
        soc("ita.2", "Serie B", "SERIE B", listOf("Serie B"), color = 0xFF024494),
        soc("ger.2", "2. Bundesliga", "BUNDES2", listOf("2. Bundesliga", "Bundesliga 2", "Zweite Bundesliga"), color = 0xFFD20515),
        soc("fra.2", "Ligue 2", "LIGUE 2", listOf("Ligue 2", "Ligue 2 BKT", "Championnat de France L2"), color = 0xFF091C3E),
        soc("ned.1", "Eredivisie", "ERE", listOf("Eredivisie", "Championnat des Pays-Bas"), setOf("OTHER"), 0xFFE4002B),
        soc("por.1", "Primeira Liga", "POR", listOf("Primeira Liga", "Liga Portugal", "Liga Betclic", "Championnat du Portugal"), setOf("OTHER"), 0xFF003D7C),
        soc("bel.1", "Belgian Pro League", "BEL", listOf("Pro League", "Jupiler Pro League", "Championnat de Belgique", "Division 1A"), color = 0xFF1A1A1A),
        soc("tur.1", "Süper Lig", "TUR", listOf("Super Lig", "Süper Lig", "Trendyol Süper Lig", "Championnat de Turquie"), color = 0xFFE30A17),
        soc("gre.1", "Greek Super League", "GRE", listOf("Greek Super League", "Super League Greece", "Championnat de Grèce"), color = 0xFF0D5EAF),
        soc("aut.1", "Austrian Bundesliga", "AUT", listOf("Austrian Bundesliga"), color = 0xFFED2939),
        soc("den.1", "Danish Superliga", "DEN", listOf("Superliga"), color = 0xFFC8102E),
        soc("swe.1", "Allsvenskan", "SWE", listOf("Allsvenskan"), color = 0xFF005293),
        soc("nor.1", "Eliteserien", "NOR", listOf("Eliteserien"), color = 0xFFBA0C2F),
        soc("rus.1", "Russian Premier League", "RUS", listOf("Russian Premier League"), color = 0xFF2B2D7A),
        soc("ksa.1", "Saudi Pro League", "SPL", listOf("Saudi Pro League", "Roshn Saudi League", "Saudi League", "Dawri Roshan", "Championnat d'Arabie Saoudite"), color = 0xFF006C35),
        soc("esp.copa_del_rey", "Copa del Rey", "CDR", listOf("Copa del Rey", "Coupe du Roi"), color = 0xFFAA151B),
        soc("ger.dfb_pokal", "DFB-Pokal", "POKAL", listOf("DFB-Pokal", "DFB Pokal", "German Cup", "Coupe d'Allemagne"), color = 0xFF1A1A1A),
        soc("ita.coppa_italia", "Coppa Italia", "COPPA", listOf("Coppa Italia", "Coupe d'Italie"), color = 0xFF009246),
        soc("fra.coupe_de_france", "Coupe de France", "CDF", listOf("Coupe de France", "CdF Football"), color = 0xFF002395),
        soc("ned.cup", "KNVB Cup", "KNVB", listOf("KNVB Cup", "KNVB Beker", "Coupe des Pays-Bas"), color = 0xFFE4002B),
        soc("por.taca.portugal", "Taça de Portugal", "TACA", listOf("Taca de Portugal", "Taça de Portugal", "Coupe du Portugal"), color = 0xFF003D7C),
        soc("uefa.super_cup", "UEFA Super Cup", "SUPER C", listOf("UEFA Super Cup", "Super Cup", "Supercoupe UEFA", "Supercoupe d'Europe", "Supercopa de Europa", "Supercoppa Europea"), color = 0xFF0B1E5B),
        soc("eng.charity", "Community Shield", "SHIELD", listOf("Community Shield"), color = 0xFF7A0019),
        sup("esp.supercopa", "Supercopa de España", "SUPERCOPA", listOf("Spanish Super Cup", "Supercoupe d'Espagne", "Supercopa de España", "Supercopa de Espana"), color = 0xFFAA151B),
        sup("ita.supercoppa", "Supercoppa Italiana", "SUPERCOPPA", listOf("Italian Super Cup", "Supercoupe d'Italie", "Supercoppa Italiana", "Supercoppa"), color = 0xFF024494),
        sup("ger.supercup", "DFL-Supercup", "SUPERCUP", listOf("German Super Cup", "Supercoupe d'Allemagne", "DFL-Supercup", "DFL Supercup"), color = 0xFFD20515),
        sup("fra.supercup", "Trophée des Champions", "TDC", listOf("French Super Cup", "Trophée des Champions", "Trophee des Champions"), color = 0xFF091C3E),
        sup("por.supertaca", "Supertaça Cândido de Oliveira", "SUPERTAÇA", listOf("Portuguese Super Cup", "Supercoupe du Portugal", "Supertaça Cândido de Oliveira", "Supertaca"), color = 0xFF003D7C),
        sup("ned.supercup", "Johan Cruyff Shield", "JCS", listOf("Dutch Super Cup", "Johan Cruyff Shield", "Supercoupe des Pays-Bas", "Johan Cruijff Schaal"), color = 0xFFE4002B),
        sup("bel.super_cup", "Belgian Super Cup", "BEL SC", listOf("Belgian Super Cup", "Supercoupe de Belgique", "Belgische Supercup"), color = 0xFF1A1A1A),
        sup("tur.super_cup", "Turkish Super Cup", "TUR SC", listOf("Turkish Super Cup", "Supercoupe de Turquie", "TFF Süper Kupa", "Süper Kupa"), color = 0xFFE30A17),
        sup("rus.super_cup", "Russian Super Cup", "RUS SC", listOf("Russian Super Cup", "Supercoupe de Russie", "Суперкубок России", "Superkubok Rossii"), color = 0xFF2B2D7A),
        sup("caf.super_cup", "CAF Super Cup", "CAF SC", listOf("CAF Super Cup", "Supercoupe de la CAF", "Supercoupe d'Afrique", "كأس السوبر الأفريقي"), color = 0xFF006233),
        sup("alg.super_cup", "Algerian Super Cup", "DZ SC", listOf("Algerian Super Cup", "Supercoupe d'Algérie", "Supercoupe d'Algerie", "كأس السوبر الجزائري"), color = 0xFF006233),
        sup("egy.super_cup", "Egyptian Super Cup", "EGY SC", listOf("Egyptian Super Cup", "Supercoupe d'Égypte", "Supercoupe d'Egypte", "كأس السوبر المصري"), color = 0xFFC8102E),
        sup("tun.super_cup", "Tunisian Super Cup", "TUN SC", listOf("Tunisian Super Cup", "Supercoupe de Tunisie", "كأس السوبر التونسي"), color = 0xFFE70013),
        sup("ksa.super_cup", "Saudi Super Cup", "KSA SC", listOf("Saudi Super Cup", "Supercoupe d'Arabie Saoudite", "كأس السوبر السعودي"), color = 0xFF006C35),
        sup("uae.super_cup", "UAE Super Cup", "UAE SC", listOf("UAE Super Cup", "Supercoupe des Émirats Arabes Unis", "كأس السوبر الإماراتي"), color = 0xFF00732F),
        sup("arg.supercopa", "Supercopa Argentina", "ARG SC", listOf("Argentine Super Cup", "Supercoupe d'Argentine", "Supercopa Argentina"), color = 0xFF75AADB),
        sup("mex.super_cup", "Supercopa MX", "MEX SC", listOf("Super Cup MX", "Supercoupe du Mexique", "Supercopa MX", "Supercopa de la Liga MX"), color = 0xFF1A7F3C),
        sup("bra.supercopa", "Supercopa Rei", "BRA SC", listOf("Brazilian Super Cup", "Supercoupe du Brésil", "Supercopa Rei", "Supercopa do Brasil"), color = 0xFF009C3B),
        sup("cze.super_cup", "Czech Supercup", "CZE SC", listOf("Czech Super Cup", "Supercoupe de Tchéquie", "Český Superpohár", "Cesky Superpohar"), color = 0xFF11457E),
        sup("den.super_cup", "Danish Super Cup", "DEN SC", listOf("Danish Super Cup", "Supercoupe du Danemark", "Dansk Super Cup"), color = 0xFFC8102E),
        sup("swe.super_cup", "Swedish Super Cup", "SWE SC", listOf("Swedish Super Cup", "Supercoupe de Suède", "Svenska Supercupen"), color = 0xFF005293),
        sup("nor.super_cup", "Norwegian Super Cup", "NOR SC", listOf("Norwegian Super Cup", "Supercoupe de Norvège", "Mesterfinalen"), color = 0xFFBA0C2F),
        sup("pol.super_cup", "Polish Super Cup", "POL SC", listOf("Polish Super Cup", "Supercoupe de Pologne", "Superpuchar Polski"), color = 0xFFDC143C),
        sup("cro.super_cup", "Croatian Super Cup", "CRO SC", listOf("Croatian Super Cup", "Supercoupe de Croatie", "Hrvatski superkup"), color = 0xFFFF0000),
        sup("rou.super_cup", "Romanian Super Cup", "ROU SC", listOf("Romanian Super Cup", "Supercoupe de Roumanie", "Supercupa României"), color = 0xFF002B7F),
        sup("ukr.super_cup", "Ukrainian Super Cup", "UKR SC", listOf("Ukrainian Super Cup", "Supercoupe d'Ukraine", "Суперкубок України", "Superkubok Ukrayiny"), color = 0xFF005BBB),
        sup("ind.super_cup", "Hero Super Cup", "IND SC", listOf("Hero Super Cup", "Indian Super Cup", "Supercoupe d'Inde", "AIFF Super Cup"), color = 0xFFFF9933),
        sup("chn.super_cup", "Chinese FA Super Cup", "CHN SC", listOf("Chinese Super Cup", "Supercoupe de Chine", "Chinese FA Super Cup", "中国足协超级杯"), color = 0xFFDE2910),
        sup("irn.super_cup", "Iranian Super Cup", "IRN SC", listOf("Iranian Super Cup", "Supercoupe d'Iran", "سوپر جام فوتبال ایران"), color = 0xFF239F40),
        // ---- Verify-first top flight (365 ID 552 already mapped in SportsThreeSixFiveSource)
        soc("egy.1", "Egyptian Premier League", "EGY", listOf("Egyptian Premier League", "Premier League Egypt", "Championnat d'Égypte", "الدوري المصري"), color = 0xFFC8102E),
        soc("sui.1", "Swiss Super League", "SUI", listOf("Swiss Super League", "Super League Switzerland", "Super League Suisse", "Brack Super League"), color = 0xFFDA291C),
        soc("rou.1", "Liga 1 (Romania)", "ROU", listOf("Liga 1", "SuperLiga Romania", "Championnat de Roumanie"), color = 0xFF002B7F),
        soc("ukr.1", "Ukrainian Premier League", "UKR", listOf("Ukrainian Premier League", "UPL", "Championnat d'Ukraine", "УПЛ"), color = 0xFF005BBB),
        soc("tun.1", "Tunisian Ligue 1", "TUN", listOf("Tunisian Ligue 1", "Ligue 1 Tunisia", "Ligue 1 Tunisie", "الرابطة المحترفة الأولى"), color = 0xFFE70013),
        soc("sen.1", "Senegal Ligue 1", "SEN", listOf("Senegal Ligue 1", "Ligue 1 Sénégal", "Ligue 1 Senegal"), color = 0xFF00853F),
        sup("tun.cup", "Coupe de Tunisie", "TUN CUP", listOf("Tunisian Cup", "Coupe de Tunisie", "كأس تونس"), color = 0xFFE70013),
        // ---- Missing competitions audit shortlist (67: 59 men's + 8 women's)
        sup("egy.cup", "Egypt Cup", "EGY CUP", listOf("Egypt Cup", "Coupe d'Égypte", "كأس مصر"), color = 0xFFC8102E),
        sup("bra.copa_nordeste", "Copa do Nordeste", "NORDESTE", listOf("Copa do Nordeste"), color = 0xFF009C3B),
        soc("uae.1", "UAE Pro League", "UAE", listOf("UAE Pro League", "Championnat des Émirats"), color = 0xFF00732F),
        sup("egy.league_cup", "Egypt League Cup", "EGY LC", listOf("Egypt League Cup", "Coupe de la Ligue égyptienne"), color = 0xFFC8102E),
        soc("ksa.2", "Saudi First Division", "KSA 2", listOf("Saudi First Division", "Division 1 saoudienne"), color = 0xFF006C35),
        soc("egy.2", "Egypt Second Division", "EGY 2", listOf("Egypt Second Division"), color = 0xFFC8102E),
        soc("mar.1", "Botola Pro", "MAR", listOf("Botola Pro", "البطولة الاحترافية"), color = 0xFFC1272D),
        soc("qat.1", "Qatar Stars League", "QSL", listOf("Qatar Stars League", "Championnat du Qatar"), color = 0xFF8A1538),
        sup("alg.cup", "Algerian Cup", "DZ CUP", listOf("Algerian Cup", "Coupe d'Algérie", "كأس الجزائر"), color = 0xFF006233),
        sup("tur.cup", "Turkiye Cup", "TUR CUP", listOf("Turkish Cup", "Coupe de Turquie", "Türkiye Kupası"), color = 0xFFE30A17),
        sup("rus.cup", "Russian Cup", "RUS CUP", listOf("Russian Cup", "Coupe de Russie"), color = 0xFF2B2D7A),
        soc("mar.2", "Botola 2", "MAR 2", listOf("Botola 2"), color = 0xFFC1272D),
        sup("uae.presidents_cup", "UAE President's Cup", "UAE CUP", listOf("UAE President's Cup", "Coupe du Président"), color = 0xFF00732F),
        soc("por.2", "Liga Portugal 2", "POR 2", listOf("Liga Portugal 2"), color = 0xFF003D7C),
        soc("cro.1", "HNL", "CRO", listOf("HNL", "Championnat de Croatie"), color = 0xFFFF0000),
        soc("pol.1", "Ekstraklasa", "POL", listOf("Ekstraklasa", "Championnat de Pologne"), color = 0xFFDC143C),
        sup("bel.cup", "Belgian Cup", "BEL CUP", listOf("Belgian Cup", "Coupe de Belgique"), color = 0xFF1A1A1A),
        soc("nor.2", "OBOS-ligaen", "NOR 2", listOf("OBOS-ligaen"), color = 0xFFBA0C2F),
        soc("cze.1", "Chance Liga", "CZE", listOf("Chance Liga", "Championnat de Tchéquie"), color = 0xFF11457E),
        soc("irn.1", "Persian Gulf Pro League", "IRN", listOf("Persian Gulf Pro League", "Championnat d'Iran"), color = 0xFF239F40),
        sup("gre.cup", "Greece Cup", "GRE CUP", listOf("Greek Cup", "Coupe de Grèce"), color = 0xFF0D5EAF),
        soc("tur.2", "1. Lig", "TUR 2", listOf("1. Lig"), color = 0xFFE30A17),
        soc("ger.3", "3. Liga", "GER 3", listOf("3. Liga"), color = 0xFFD20515),
        soc("kor.1", "K League 1", "K1", listOf("K League 1", "Championnat de Corée du Sud"), color = 0xFF003478),
        sup("qat.cup", "Qatar Cup", "QAT CUP", listOf("Qatar Cup", "Coupe du Qatar"), color = 0xFF8A1538),
        soc("nga.1", "NPFL", "NGA", listOf("NPFL", "Championnat du Nigeria"), color = 0xFF008751),
        soc("bel.2", "Challenger Pro League", "BEL 2", listOf("Challenger Pro League"), color = 0xFF1A1A1A),
        sup("qat.amir_cup", "Amir Cup", "AMIR", listOf("Amir Cup", "Coupe de l'Émir"), color = 0xFF8A1538),
        soc("jpn.2", "J2 League", "J2", listOf("J2 League"), color = 0xFFC8102E),
        sup("den.cup", "DBU Pokalen", "DEN CUP", listOf("Danish Cup", "Coupe du Danemark", "DBU Pokalen"), color = 0xFFC8102E),
        sup("swe.cup", "Svenska Cupen", "SWE CUP", listOf("Swedish Cup", "Coupe de Suède", "Svenska Cupen"), color = 0xFF005293),
        sup("chn.cup", "Chinese FA Cup", "CHN CUP", listOf("Chinese FA Cup", "Coupe de Chine"), color = 0xFFDE2910),
        soc("fra.3", "Ligue 3 (National)", "FRA 3", listOf("National", "Ligue 3"), color = 0xFF091C3E),
        soc("tun.2", "Tunisia Division 2", "TUN 2", listOf("Ligue 2 Tunisie"), color = 0xFFE70013),
        soc("sui.2", "Challenge League", "SUI 2", listOf("Challenge League"), color = 0xFFDA291C),
        soc("qat.2", "Q League", "QAT 2", listOf("Q League"), color = 0xFF8A1538),
        soc("aut.2", "Austria 2. Liga", "AUT 2", listOf("2. Liga Autriche"), color = 0xFFED2939),
        soc("wal.1", "Cymru Premier", "WAL", listOf("Cymru Premier"), color = 0xFFD30731),
        sup("aut.cup", "ÖFB Pokal", "AUT CUP", listOf("Austrian Cup", "Coupe d'Autriche", "ÖFB Cup"), color = 0xFFED2939),
        sup("ukr.cup", "Ukrainian Cup", "UKR CUP", listOf("Ukrainian Cup", "Coupe d'Ukraine"), color = 0xFF005BBB),
        sup("jpn.cup", "Emperor's Cup", "JPN CUP", listOf("Emperor's Cup", "Coupe de l'Empereur"), color = 0xFFC8102E),
        sup("cro.cup", "Croatia Cup", "CRO CUP", listOf("Croatian Cup", "Coupe de Croatie"), color = 0xFFFF0000),
        sup("rsa.cup", "Nedbank Cup", "RSA CUP", listOf("Nedbank Cup"), color = 0xFF007A4D),
        sup("irn.cup", "Hazfi Cup", "IRN CUP", listOf("Hazfi Cup", "Coupe d'Iran"), color = 0xFF239F40),
        sup("rou.cup", "Cupa României", "ROU CUP", listOf("Romanian Cup", "Coupe de Roumanie"), color = 0xFF002B7F),
        sup("ita.coppa_serie_c", "Coppa Italia Serie C", "COPPA C", listOf("Coppa Italia Serie C"), color = 0xFF009246),
        soc("gre.2", "Super League 2", "GRE 2", listOf("Super League 2 Grèce"), color = 0xFF0D5EAF),
        soc("cmr.1", "Cameroon Premier Division", "CMR", listOf("Elite One", "Championnat du Cameroun"), color = 0xFF007A5E),
        sup("esp.copa_catalunya", "Copa Catalunya", "CATAL", listOf("Copa Catalunya"), color = 0xFFAA151B),
        sup("mex.campeon_campeones", "Campeón de Campeones", "CDC MX", listOf("Campeón de Campeones"), color = 0xFF1A7F3C),
        sup("aus.cup", "Australia Cup", "AUS CUP", listOf("Australia Cup", "Coupe d'Australie"), color = 0xFF0E2D5A),
        sup("cze.cup", "MOL Cup", "CZE CUP", listOf("Czech Cup", "Coupe de Tchéquie", "MOL Cup"), color = 0xFF11457E),
        soc("swe.2", "Superettan", "SWE 2", listOf("Superettan"), color = 0xFF005293),
        sup("esp.copa_federacion", "Copa Federación", "FEDER", listOf("Copa Federación"), color = 0xFFAA151B),
        sup("nor.cup", "NM Cupen", "NOR CUP", listOf("Norwegian Cup", "Coupe de Norvège", "NM Cupen"), color = 0xFFBA0C2F),
        sup("wal.cup", "Welsh Cup", "WAL CUP", listOf("Welsh Cup", "Coupe du Pays de Galles"), color = 0xFFD30731),
        sup("rsa.mtn8", "MTN 8 Cup", "MTN 8", listOf("MTN 8"), color = 0xFF007A4D),
        sup("arg.trofeo_campeones", "Trofeo de Campeones", "TDC ARG", listOf("Trofeo de Campeones"), color = 0xFF75AADB),
        sup("qat.qsl_cup", "QSL Cup", "QSL CUP", listOf("QSL Cup"), color = 0xFF8A1538),
        // ---- Women's competitions from audit shortlist (strictly separated with women = true)
        soc("bra.w.1", "Brasileirão Women", "BRA W", listOf("Brasileirão Feminino"), color = 0xFF009C3B, women = true),
        soc("arg.w.1", "Campeonato Femenino", "ARG W", listOf("Campeonato Femenino"), color = 0xFF75AADB, women = true),
        soc("ger.w.1", "Frauen Bundesliga", "GER W", listOf("Frauen Bundesliga"), color = 0xFFD20515, women = true),
        soc("ita.w.1", "Serie A Women", "ITA W", listOf("Serie A Femminile"), color = 0xFF024494, women = true),
        sup("ger.w.cup", "DFB Pokal Women", "GER WC", listOf("DFB-Pokal Frauen"), color = 0xFFD20515, women = true),
        sup("esp.w.supercopa", "Spain Super Cup Women", "ESP WSC", listOf("Supercopa Femenina"), color = 0xFF7A1F5C, women = true),
        soc("swe.w.1", "Damallsvenskan", "SWE W", listOf("Damallsvenskan"), color = 0xFF005293, women = true),
        sup("usa.nwsl_challenge", "NWSL Challenge Cup", "NWSL CC", listOf("NWSL Challenge Cup"), color = 0xFF0A2240, women = true),
        soc("fifa.cwc", "Club World Cup", "CWC", listOf("Club World Cup", "Coupe du Monde des Clubs", "Mundial de Clubes"), color = 0xFF56042C),
        soc("bra.1", "Brasileirão", "BRA", listOf("Brasileirao", "Brasileirão", "Brasileirão Série A", "Campeonato Brasileiro", "Serie A Brazil", "Championnat du Brésil"), setOf("OTHER"), 0xFF009C3B),
        soc("arg.1", "Liga Profesional (Argentina)", "ARG", listOf("Liga Profesional", "Liga Profesional Argentina", "Primera División Argentina", "Argentine", "Championnat d'Argentine"), setOf("OTHER"), 0xFF75AADB),
        soc("col.1", "Colombian Primera A", "COL", listOf("Primera A", "Liga BetPlay", "Liga BetPlay Dimayor", "Primera A Colombia"), color = 0xFFFCD116),
        soc("chi.1", "Chilean Primera", "CHI", listOf("Chilean Primera"), color = 0xFFD52B1E),
        soc("conmebol.libertadores", "Copa Libertadores", "LIBERT", listOf("Copa Libertadores", "CONMEBOL Libertadores", "Libertadores", "Coupe Libertadores"), setOf("US", "OTHER"), 0xFF1D1D1B),
        soc("conmebol.sudamericana", "Copa Sudamericana", "SUDAM", listOf("Copa Sudamericana", "CONMEBOL Sudamericana", "Sudamericana", "Coupe Sudamericana"), color = 0xFF1D3C8F),
        soc("usa.usl.1", "USL Championship", "USL", listOf("USL Championship", "USL"), setOf("US"), 0xFF002F6C),
        soc("usa.usl.l1", "USL League One", "USL1", listOf("USL League One"), color = 0xFF002F6C),
        soc("usa.w.usl.1", "USL Super League", "USLS", listOf("USL Super League"), color = 0xFF5B2C6F),
        soc("usa.open", "U.S. Open Cup", "USOC", listOf("U.S. Open Cup", "US Open Cup"), setOf("US"), 0xFFB22234),
        soc("concacaf.champions", "CONCACAF Champions Cup", "CCC", listOf("Champions Cup", "Concacaf Champions", "Concachampions"), setOf("US"), 0xFF002F6C),
        soc("concacaf.leagues.cup", "Leagues Cup", "LGS CUP", listOf("Leagues Cup"), setOf("US"), 0xFF001F5B),
        soc("mex.w.1", "Liga MX Femenil", "MX FEM", listOf("Liga MX Femenil"), color = 0xFF1A7F3C),
        soc("jpn.1", "J1 League", "J1", listOf("J1 League", "J.League"), color = 0xFFC8102E),
        soc("chn.1", "Chinese Super League", "CSL", listOf("Chinese Super League"), color = 0xFFDE2910),
        soc("ind.1", "Indian Super League", "ISL", listOf("Indian Super League", "ISL"), color = 0xFFFF9933),
        soc("aus.1", "A-League Men", "ALM", listOf("A-League"), setOf("AU"), 0xFF0E2D5A),
        soc("aus.w.1", "A-League Women", "ALW", listOf("A-League Women"), setOf("AU"), 0xFF0E2D5A),
        soc("afc.champions", "AFC Champions League Elite", "ACL",
            listOf("AFC Champions League", "ACL Elite", "Ligue des Champions Asie", "Ligue des Champions AFC"), color = 0xFF003876),
        soc("caf.champions", "CAF Champions League", "CAF CL",
            listOf(
                "CAF Champions League", "CAF CL",
                "Ligue des Champions CAF", "Ligue des Champions de la CAF",
                "Ligue des Champions Africaine", "LdC CAF",
                "Dawri Abtal Ifriqiya", "Dawri Al Abtal", "Abtal Ifriqiya"
            ), setOf("OTHER"), 0xFF006233),
        soc("alg.1", "Algerian Ligue 1", "DZ L1",
            listOf(
                "Ligue 1 Mobilis", "L1 Mobilis", "D1 Mobilis", "Mobilis Ligue 1",
                "Algerian Ligue 1", "Algerian League", "Ligue 1 Algérie", "Ligue 1 DZ",
                "Championnat d'Algérie", "Championnat Algérie", "Ligue Professionnelle 1"
            ), setOf("OTHER"), 0xFF006233, tsdbId = "4753"),
        soc("rsa.1", "South African Premiership", "PSL", listOf("Betway Premiership", "DStv Premiership", "South African Premiership", "PSL South Africa"), color = 0xFF007A4D),
        // Women's internationals: their own countries list (the Lionesses, the USWNT…)
        soc("fifa.wwc", "Women's World Cup", "WWC", listOf("Women's World Cup", "Coupe du Monde Féminine", "Copa del Mundo Femenina"), color = 0xFF56042C, women = true, national = true),
        soc("uefa.weuro", "Women's Euro", "WEURO", listOf("Women's Euro", "Women's European Championship", "Euro Féminin"), color = 0xFF143CDB, women = true, national = true),
        soc("uefa.w.nations", "Women's Nations League", "WUNL", listOf("Women's Nations League", "Ligue des Nations Féminine"), color = 0xFF0E1B4D, women = true, national = true),
        soc("fifa.friendly.w", "Women's International Friendlies", "W FRIEND", listOf("Women's International", "Women's Friendly", "Match Amical Féminin"), color = 0xFF33415C, women = true, national = true),
        soc("concacaf.womens.championship", "CONCACAF W Championship", "W CHAMP", listOf("Concacaf W Championship", "CONCACAF Women's Championship"), color = 0xFF7A1F5C, women = true, national = true),
        // More from ESPN: Brazil's state leagues, the other World Cup qualifiers and continental
        // cups, US college soccer. (Ireland, Northern Ireland, Wales, Scottish League One and Two
        // and Switzerland aren't on ESPN any more: they come from TheSportsDB's files.)
        soc("bra.camp.paulista", "Campeonato Paulista", "PAULISTA", listOf("Paulista", "Paulistão"), color = 0xFF111111),
        soc("bra.camp.carioca", "Campeonato Carioca", "CARIOCA", listOf("Carioca", "Cariocão"), color = 0xFF0B4F2E),
        soc("bra.camp.mineiro", "Campeonato Mineiro", "MINEIRO", listOf("Mineiro"), color = 0xFF1A1A1A),
        soc("bra.camp.gaucho", "Campeonato Gaúcho", "GAUCHO", listOf("Gaúcho", "Gauchão"), color = 0xFF0B5394),
        soc("fifa.worldq.conmebol", "World Cup Qualifying (South America)", "WCQ SA",
            listOf("World Cup Qualifier", "World Cup Qualifying", "Éliminatoires Coupe du Monde", "Eliminatorias"), color = 0xFF003876, national = true),
        soc("fifa.worldq.afc", "World Cup Qualifying (Asia)", "WCQ AS",
            listOf("World Cup Qualifier", "World Cup Qualifying", "Éliminatoires Coupe du Monde", "Qualifications Coupe du Monde"), color = 0xFF1A3C6E, national = true),
        soc("fifa.worldq.caf", "World Cup Qualifying (Africa)", "WCQ AF",
            listOf("World Cup Qualifier", "World Cup Qualifying", "Éliminatoires Coupe du Monde", "Qualifications Coupe du Monde"), color = 0xFF006233, national = true),
        soc("fifa.worldq.ofc", "World Cup Qualifying (Oceania)", "WCQ OC",
            listOf("World Cup Qualifier", "World Cup Qualifying", "Éliminatoires Coupe du Monde"), color = 0xFF1B4F72, national = true),
        soc("caf.nations", "Africa Cup of Nations", "AFCON",
            listOf("Africa Cup of Nations", "AFCON", "TotalEnergies AFCON", "Coupe d'Afrique des Nations", "Coupe d'Afrique", "CAN 2025", "CAN 2027"),
            setOf("OTHER"), 0xFF006233, national = true),
        soc("caf.nations_qual", "AFCON Qualifying", "AFCON Q",
            listOf(
                "AFCON Qualifier", "AFCON Qualifying",
                "Africa Cup of Nations Qualifier", "Africa Cup of Nations Qualifying",
                "Qualifications CAN", "Éliminatoires CAN", "Qualif CAN", "Éliminatoires Coupe d'Afrique"
            ), color = 0xFF006233, national = true),
        soc("afc.asian.cup", "AFC Asian Cup", "ASIAN", listOf("Asian Cup", "Coupe d'Asie", "Coupe d'Asie AFC"), color = 0xFF1A3C6E, national = true),
        soc("fifa.olympics", "Olympic Football", "OLY", listOf("Olympic Football", "Olympics Football", "Tournoi Olympique Football", "JO Football"), color = 0xFF0081C8),
        soc("club.friendly", "Club Friendlies", "FRIENDLY", listOf("Club Friendly", "Pre-Season Friendly", "Friendly", "Match Amical", "Amistoso"), color = 0xFF33415C),
        soc("eng.fa_qual", "FA Cup Qualifying", "FA Q", listOf("FA Cup Qualifying"), color = 0xFF7A0019),
        soc("sco.challenge", "Scottish Challenge Cup", "SCO CC", listOf("Scottish Challenge Cup", "SPFL Trust Trophy"), color = 0xFF2B2D7A),
        soc("ned.2", "Eerste Divisie", "NED 2", listOf("Eerste Divisie", "Keuken Kampioen Divisie"), color = 0xFFE87722),
        soc("esp.w.1", "Liga F", "LIGA F", listOf("Liga F"), color = 0xFF7A1F5C, women = true),
        soc("fra.w.1", "Première Ligue (Women)", "FRA W", listOf("Première Ligue", "Arkema Première Ligue", "D1 Arkema", "D1 Féminine"), color = 0xFF1F3A93, women = true),
        soc("ned.w.1", "Vrouwen Eredivisie", "NED W", listOf("Vrouwen Eredivisie"), color = 0xFFE87722, women = true),
        soc("esp.copa_de_la_reina", "Copa de la Reina", "REINA", listOf("Copa de la Reina", "Coupe de la Reine"), color = 0xFF7A1F5C, women = true),
        soc("uefa.w.europa", "Women's Europa Cup", "UWEC", listOf("Women's Europa Cup"), color = 0xFF0E1B4D, women = true),
        soc("can.w.nsl", "Northern Super League", "NSL", listOf("Northern Super League"), setOf("CA"), 0xFF8B0000, women = true),
        soc("bra.2", "Brasileirão Série B", "BRA 2", listOf("Serie B Brazil", "Brasileirão Série B"), color = 0xFF009C3B),
        soc("bra.copa_do_brazil", "Copa do Brasil", "CDB", listOf("Copa do Brasil", "Coupe du Brésil"), color = 0xFF009C3B),
        soc("arg.2", "Primera Nacional (Argentina)", "ARG 2", listOf("Primera Nacional", "Nacional B"), color = 0xFF6CACE4),
        soc("arg.3", "Primera B (Argentina)", "ARG 3", listOf("Primera B Metropolitana"), color = 0xFF6CACE4),
        soc("arg.copa", "Copa Argentina", "COPA ARG", listOf("Copa Argentina", "Coupe d'Argentine"), color = 0xFF6CACE4),
        soc("col.copa", "Copa Colombia", "COPA COL", listOf("Copa Colombia"), color = 0xFFFCD116),
        soc("chi.copa_chi", "Copa Chile", "COPA CHI", listOf("Copa Chile"), color = 0xFFD52B1E),
        soc("per.1", "Liga 1 (Peru)", "PER", listOf("Liga 1 Peru", "Liga1"), color = 0xFFD91023),
        soc("par.1", "Paraguayan Primera", "PAR", listOf("Primera División Paraguay"), color = 0xFFD52B1E),
        soc("par.1.supercopa", "Supercopa Paraguay", "SUPERCOPA", listOf("Supercopa Paraguay"), color = 0xFFD52B1E),
        soc("uru.1", "Liga AUF (Uruguay)", "URU", listOf("Liga AUF", "Uruguayan Primera"), color = 0xFF0038A8),
        soc("ecu.1", "LigaPro (Ecuador)", "ECU", listOf("LigaPro", "Liga Pro Ecuador"), color = 0xFFFFD100),
        soc("bol.1", "Bolivian Primera", "BOL", listOf("Liga Profesional Boliviana"), color = 0xFF007934),
        soc("ven.1", "Venezuelan Primera", "VEN", listOf("Liga FUTVE"), color = 0xFF8B1A1A),
        soc("mex.2", "Liga de Expansión MX", "MX 2", listOf("Liga de Expansión"), color = 0xFF00543D),
        soc("gua.1", "Liga Nacional (Guatemala)", "GUA", listOf("Liga Nacional Guatemala"), color = 0xFF4997D0),
        soc("hon.1", "Liga Nacional (Honduras)", "HON", listOf("Liga Nacional Honduras"), color = 0xFF0073CF),
        soc("crc.1", "Primera División (Costa Rica)", "CRC", listOf("Liga Promérica", "Costa Rica Primera"), color = 0xFF002B7F),
        soc("slv.1", "Primera División (El Salvador)", "SLV", listOf("Primera División El Salvador"), color = 0xFF0047AB),
        // On by default in the US and "Somewhere else" (Central America); named as Concacaf does, so searching "Concacaf" finds it.
        soc("concacaf.central.american.cup", "Concacaf Central American Cup", "CAC", listOf("Central American Cup", "Copa Centroamericana"), setOf("US", "OTHER"), color = 0xFF0B2545),
        soc("ksa.kings.cup", "King's Cup (Saudi)", "KINGS", listOf("King's Cup", "Coupe du Roi d'Arabie Saoudite"), color = 0xFF006C35),
        soc("ind.2", "I-League", "I-LEAGUE", listOf("I-League"), color = 0xFFFF9933),
        soc("afc.cup", "AFC Champions League Two", "ACL2", listOf("AFC Champions League Two", "ACL Two", "ACL2", "AFC Cup"), color = 0xFF1A3C6E),
        soc("caf.confed", "CAF Confederation Cup", "CAF CC",
            listOf(
                "CAF Confederation Cup", "Confederation Cup", "CAF CC",
                "Coupe de la Confédération", "Coupe de la Confédération CAF",
                "Coupe de la Confédération Africaine", "Coupe CAF", "Coupe de la CAF",
                "CC CAF", "Kas Al Konfidiralia", "Kas El Konfidiralia", "Konfidiralia"
            ), setOf("OTHER"), 0xFF006233),
        soc("fifa.world.u17", "U-17 World Cup", "U17 WC", listOf("U-17 World Cup", "Under-17 World Cup"), color = 0xFF326295),
        soc("fifa.wworld.u17", "Women's U-17 World Cup", "WU17", listOf("Women's U-17 World Cup"), color = 0xFF56042C, women = true),
        soc("uefa.euro_u21_qual", "U-21 Euro Qualifying", "U21 Q", listOf("Under-21", "U21 Euro"), color = 0xFF143CDB),
        soc("fifa.wworldq.uefa", "Women's World Cup Qualifying (Europe)", "WWCQ", listOf("Women's World Cup Qualifier"), color = 0xFF56042C, women = true, national = true),
        League("soccer/usa.ncaa.m.1", Sport.FOOTBALL, "Men's College Soccer", "NCAAS", "soccer/usa.ncaa.m.1",
            guideWords = listOf("College Soccer", "NCAA Soccer"), regions = emptySet(), minutes = 120, schoolNames = true, color = 0xFF2B4C7E),
        League("soccer/usa.ncaa.w.1", Sport.FOOTBALL, "Women's College Soccer", "NCAAWS", "soccer/usa.ncaa.w.1",
            guideWords = listOf("Women's College Soccer", "NCAA Women's Soccer"), regions = emptySet(), minutes = 120, schoolNames = true, color = 0xFF5B3A8C, women = true),
        // ---- More basketball, hockey, American football, baseball
        League("basketball/nba-development", Sport.BASKETBALL, "NBA G League", "G LEAGUE", "basketball/nba-development",
            guideWords = listOf("G League"), regions = emptySet(), minutes = 130, color = 0xFF002B5C),
        League("basketball/nbl", Sport.BASKETBALL, "NBL (Australia)", "NBL", "basketball/nbl",
            guideWords = listOf("NBL"), regions = setOf("AU"), minutes = 130, color = 0xFF1A1A1A),
        League("hockey/mens-college-hockey", Sport.HOCKEY, "Men's College Hockey", "NCAAH", "hockey/mens-college-hockey",
            guideWords = listOf("College Hockey", "NCAA Hockey"), regions = emptySet(), minutes = 160, schoolNames = true, color = 0xFF2B4C7E),
        League("football/cfl", Sport.AMERICAN_FOOTBALL, "CFL", "CFL", "football/cfl",
            guideWords = listOf("CFL", "Grey Cup"), regions = setOf("CA"), minutes = 195, color = 0xFFC8102E),
        League("football/ufl", Sport.AMERICAN_FOOTBALL, "UFL", "UFL", "football/ufl",
            guideWords = listOf("UFL"), regions = emptySet(), minutes = 190, color = 0xFF0B2545),
        League("baseball/college-baseball", Sport.BASEBALL, "College Baseball", "NCAAB", "baseball/college-baseball",
            guideWords = listOf("College Baseball", "NCAA Baseball"), regions = emptySet(), minutes = 190, schoolNames = true, color = 0xFF2B4C7E),
        League("volleyball/womens-college-volleyball", Sport.VOLLEYBALL, "Women's College Volleyball", "NCAAV", "volleyball/womens-college-volleyball",
            guideWords = listOf("College Volleyball", "NCAA Volleyball"), regions = emptySet(), minutes = 120, schoolNames = true, color = 0xFF5B3A8C),
        League("lacrosse/pll", Sport.LACROSSE, "Premier Lacrosse League", "PLL", "lacrosse/pll",
            guideWords = listOf("Premier Lacrosse", "PLL"), regions = emptySet(), minutes = 120, color = 0xFF111111),
        League("lacrosse/nll", Sport.LACROSSE, "National Lacrosse League", "NLL", "lacrosse/nll",
            guideWords = listOf("National Lacrosse League", "NLL"), regions = emptySet(), minutes = 150, color = 0xFF1D3C8F),
        // ---- More US college sports (ESPN)
        League("hockey/womens-college-hockey", Sport.HOCKEY, "Women's College Hockey", "NCAAWH", "hockey/womens-college-hockey",
            guideWords = listOf("Women's College Hockey", "NCAA Women's Hockey"), regions = emptySet(), minutes = 160, schoolNames = true, color = 0xFF5B3A8C, women = true),
        League("baseball/college-softball", Sport.BASEBALL, "College Softball", "NCAASB", "baseball/college-softball",
            guideWords = listOf("College Softball", "NCAA Softball", "Softball"), regions = emptySet(), minutes = 150, schoolNames = true, color = 0xFF5B3A8C, women = true),
        League("volleyball/mens-college-volleyball", Sport.VOLLEYBALL, "Men's College Volleyball", "NCAAMV", "volleyball/mens-college-volleyball",
            guideWords = listOf("Men's College Volleyball", "NCAA Men's Volleyball"), regions = emptySet(), minutes = 120, schoolNames = true, color = 0xFF2B4C7E),
        League("lacrosse/mens-college-lacrosse", Sport.LACROSSE, "Men's College Lacrosse", "NCAAL", "lacrosse/mens-college-lacrosse",
            guideWords = listOf("College Lacrosse", "NCAA Lacrosse"), regions = emptySet(), minutes = 140, schoolNames = true, color = 0xFF2B4C7E),
        League("lacrosse/womens-college-lacrosse", Sport.LACROSSE, "Women's College Lacrosse", "NCAAWL", "lacrosse/womens-college-lacrosse",
            guideWords = listOf("Women's College Lacrosse", "NCAA Women's Lacrosse"), regions = emptySet(), minutes = 130, schoolNames = true, color = 0xFF5B3A8C, women = true),
        // ---- Big tournaments (ESPN): only while they're on
        League("hockey/olympics-mens-ice-hockey", Sport.HOCKEY, "Olympic Hockey", "OLY", "hockey/olympics-mens-ice-hockey",
            guideWords = listOf("Olympic Hockey", "Olympics Ice Hockey", "Men's Ice Hockey"), regions = emptySet(), minutes = 160, color = 0xFF0081C8, national = true),
        League("hockey/olympics-womens-ice-hockey", Sport.HOCKEY, "Olympic Women's Hockey", "OLY W", "hockey/olympics-womens-ice-hockey",
            guideWords = listOf("Women's Olympic Hockey", "Women's Ice Hockey"), regions = emptySet(), minutes = 160, color = 0xFF0081C8, women = true, national = true),
        League("baseball/world-baseball-classic", Sport.BASEBALL, "World Baseball Classic", "WBC", "baseball/world-baseball-classic",
            guideWords = listOf("World Baseball Classic", "WBC"), regions = emptySet(), minutes = 190, color = 0xFF0A2240, national = true),
        // ---- Winter baseball (from late October) and more college sports
        League("baseball/dominican-winter-league", Sport.BASEBALL, "Dominican Winter League", "LIDOM", "baseball/dominican-winter-league",
            guideWords = listOf("LIDOM", "Dominican Winter League", "Liga Dominicana"), regions = emptySet(), minutes = 190, color = 0xFF002D62),
        League("baseball/puerto-rican-winter-league", Sport.BASEBALL, "Puerto Rican Winter League", "LBPRC", "baseball/puerto-rican-winter-league",
            guideWords = listOf("LBPRC", "Puerto Rico Winter League"), regions = emptySet(), minutes = 190, color = 0xFFED0A3F),
        League("baseball/venezuelan-winter-league", Sport.BASEBALL, "Venezuelan Winter League", "LVBP", "baseball/venezuelan-winter-league",
            guideWords = listOf("LVBP", "Venezuelan Winter League"), regions = emptySet(), minutes = 190, color = 0xFF8B1A1A),
        League("baseball/mexican-winter-league", Sport.BASEBALL, "Mexican Pacific League", "LMP", "baseball/mexican-winter-league",
            guideWords = listOf("LMP", "Liga Mexicana del Pacífico", "Mexican Pacific League"), regions = emptySet(), minutes = 190, color = 0xFF00543D),
        League("baseball/caribbean-series", Sport.BASEBALL, "Caribbean Series", "SERIE C", "baseball/caribbean-series",
            guideWords = listOf("Caribbean Series", "Serie del Caribe"), regions = emptySet(), minutes = 190, color = 0xFF0B5394),
        League("field-hockey/womens-college-field-hockey", Sport.OTHER, "College Field Hockey", "NCAAFH", "field-hockey/womens-college-field-hockey",
            guideWords = listOf("Field Hockey"), regions = emptySet(), minutes = 100, schoolNames = true, color = 0xFF5B3A8C, women = true),
        League("golf/ntw", Sport.GOLF, "Korn Ferry Tour", "KFT", "golf/ntw", LeagueKind.EVENT, guideWords = listOf("Korn Ferry Tour"),
            regions = emptySet(), minutes = 300, color = 0xFF003865),
        League("baseball/llb", Sport.BASEBALL, "Little League World Series", "LLWS", "baseball/llb",
            guideWords = listOf("Little League World Series", "Little League"), regions = emptySet(), minutes = 150, color = 0xFF0B5394),
        // ---- Hockey below the NHL and juniors (HockeyTech: the leagues' own live scores)
        League("hockeytech/ahl", Sport.HOCKEY, "AHL", "AHL", "hockeytech/ahl", guideWords = listOf("AHL", "American Hockey League"),
            regions = NA, minutes = 150, color = 0xFF003E7E),
        League("hockeytech/pwhl", Sport.HOCKEY, "PWHL", "PWHL", "hockeytech/pwhl", guideWords = listOf("PWHL", "Professional Women's Hockey"),
            regions = NA, minutes = 150, color = 0xFF2E1A47, women = true),
        League("hockeytech/echl", Sport.HOCKEY, "ECHL", "ECHL", "hockeytech/echl", guideWords = listOf("ECHL"),
            regions = emptySet(), minutes = 150, color = 0xFF1C3F94),
        League("hockeytech/ohl", Sport.HOCKEY, "OHL", "OHL", "hockeytech/ohl", guideWords = listOf("OHL", "Ontario Hockey League"),
            regions = emptySet(), minutes = 150, color = 0xFF0B3D91),
        League("hockeytech/whl", Sport.HOCKEY, "WHL", "WHL", "hockeytech/whl", guideWords = listOf("WHL", "Western Hockey League"),
            regions = emptySet(), minutes = 150, color = 0xFF111111),
        League("hockeytech/lhjmq", Sport.HOCKEY, "QMJHL", "QMJHL", "hockeytech/lhjmq", guideWords = listOf("QMJHL", "LHJMQ"),
            regions = emptySet(), minutes = 150, color = 0xFF003DA5),
        League("hockeytech/ushl", Sport.HOCKEY, "USHL", "USHL", "hockeytech/ushl", guideWords = listOf("USHL"),
            regions = emptySet(), minutes = 150, color = 0xFF002868),
        // ---- Minor League Baseball (MLB's own live scores)
        League("milb/11", Sport.BASEBALL, "Triple-A", "AAA", "milb/11", guideWords = listOf("Triple-A", "MiLB", "Minor League Baseball"),
            regions = emptySet(), minutes = 170, color = 0xFF0A2240),
        League("milb/12", Sport.BASEBALL, "Double-A", "AA", "milb/12", guideWords = listOf("Double-A", "MiLB"),
            regions = emptySet(), minutes = 170, color = 0xFF0A2240),
        League("milb/13", Sport.BASEBALL, "High-A", "HIGH-A", "milb/13", guideWords = listOf("High-A", "MiLB"),
            regions = emptySet(), minutes = 170, color = 0xFF0A2240),
        League("milb/14", Sport.BASEBALL, "Single-A", "A", "milb/14", guideWords = listOf("Single-A", "MiLB"),
            regions = emptySet(), minutes = 170, color = 0xFF0A2240),
        // ---- More events
        League("mma/pfl", Sport.FIGHTING, "PFL", "PFL", "mma/pfl", LeagueKind.EVENT, guideWords = listOf("PFL", "Professional Fighters League"),
            regions = emptySet(), minutes = 240, color = 0xFF111111),
        League("racing/nascar-secondary", Sport.RACING, "NASCAR O'Reilly Series", "NXS", "racing/nascar-secondary", LeagueKind.EVENT,
            guideWords = listOf("O'Reilly Auto Parts Series", "Xfinity Series"), regions = emptySet(), minutes = 150, color = 0xFF007AC2),
        League("racing/nascar-truck", Sport.RACING, "NASCAR Truck Series", "TRUCKS", "racing/nascar-truck", LeagueKind.EVENT,
            guideWords = listOf("Truck Series"), regions = emptySet(), minutes = 120, color = 0xFF007AC2),
        League("golf/liv", Sport.GOLF, "LIV Golf", "LIV", "golf/liv", LeagueKind.EVENT, guideWords = listOf("LIV Golf"),
            regions = emptySet(), minutes = 300, color = 0xFF111111),
        League("golf/champions-tour", Sport.GOLF, "PGA Tour Champions", "CHAMPS", "golf/champions-tour", LeagueKind.EVENT,
            guideWords = listOf("PGA Tour Champions"), regions = emptySet(), minutes = 300, color = 0xFF003865),
        // ---- Fighting
        League("mma/ufc", Sport.FIGHTING, "UFC", "UFC", "mma/ufc", LeagueKind.EVENT, guideWords = listOf("UFC", "MMA UFC"),
            regions = EVERYWHERE, minutes = 300, color = 0xFFD20A0A),
        // A fight card's listed time is when the card starts; the main event is often 5 or 6 hours later.
        League("guide/boxing", Sport.FIGHTING, "Boxing", "BOXING", guideWords = listOf("Boxing", "Boxe", "Boxeo", "Boxen"), regions = EVERYWHERE,
            guideOnly = true, fixtureSlug = "boxing", kind = LeagueKind.EVENT, minutes = 420, color = 0xFF7A1F1F),
        // ---- Wrestling (from the guide: weekly shows and big events)
        League("guide/wwe", Sport.WRESTLING, "WWE", "WWE",
            guideWords = listOf("WWE", "SmackDown", "Monday Night Raw", "WWE Raw", "NXT", "WrestleMania", "Royal Rumble", "SummerSlam", "Survivor Series"),
            regions = EVERYWHERE, guideOnly = true, kind = LeagueKind.EVENT, minutes = 120, color = 0xFF1C1C1C, liveByDefault = true),
        League("guide/aew", Sport.WRESTLING, "AEW", "AEW",
            guideWords = listOf("AEW", "AEW Dynamite", "AEW Collision", "AEW Rampage", "All Elite Wrestling"),
            regions = EVERYWHERE, guideOnly = true, kind = LeagueKind.EVENT, minutes = 120, color = 0xFF8C6D1F, liveByDefault = true),
        League("guide/wrestling", Sport.WRESTLING, "Wrestling", "WRESTLING", guideWords = listOf("TNA Wrestling", "TNA iMPACT", "NJPW", "Wrestling", "Catch", "Lucha Libre"),
            regions = setOf("US", "CA", "UK", "OTHER"), guideOnly = true, kind = LeagueKind.EVENT, color = 0xFF3A3A3A),
        // ---- Racing
        League("racing/f1", Sport.RACING, "Formula 1", "F1", "racing/f1", LeagueKind.EVENT,
            guideWords = listOf("Formula 1", "Formule 1", "Fórmula 1", "F1", "GP F1", "Grand Prix"), regions = EVERYWHERE, minutes = 120, color = 0xFFE10600),
        League("racing/nascar-premier", Sport.RACING, "NASCAR Cup", "NASCAR", "racing/nascar-premier", LeagueKind.EVENT,
            guideWords = listOf("NASCAR"), regions = US, minutes = 210, color = 0xFF007AC2),
        League("racing/irl", Sport.RACING, "IndyCar", "INDY", "racing/irl", LeagueKind.EVENT, guideWords = listOf("IndyCar"),
            regions = US, minutes = 180, color = 0xFF1E1E1E),
        League("guide/motogp", Sport.RACING, "MotoGP", "MOTOGP", guideWords = listOf("MotoGP", "Moto GP", "Championnat MotoGP"), regions = setOf("UK", "IE", "AU", "OTHER"),
            guideOnly = true, fixtureSlug = "motogp", kind = LeagueKind.EVENT, color = 0xFF231F20),
        // ---- Golf and tennis
        League("golf/pga", Sport.GOLF, "PGA Tour", "PGA", "golf/pga", LeagueKind.EVENT, guideWords = listOf("PGA Tour", "Golf PGA", "Golf"),
            regions = EVERYWHERE, minutes = 360, color = 0xFF003865),
        League("golf/eur", Sport.GOLF, "DP World Tour", "DPWT", "golf/eur", LeagueKind.EVENT, guideWords = listOf("DP World Tour", "Golf"),
            regions = setOf("UK", "IE", "OTHER"), minutes = 360, color = 0xFF0A1F44),
        League("golf/lpga", Sport.GOLF, "LPGA Tour", "LPGA", "golf/lpga", LeagueKind.EVENT, guideWords = listOf("LPGA", "Golf"),
            regions = US, minutes = 300, color = 0xFF00205B),
        League("tennis/atp", Sport.TENNIS, "ATP Tour", "ATP", "tennis/atp", LeagueKind.EVENT, guideWords = listOf("ATP", "Tournoi ATP", "Circuit ATP", "Tennis ATP", "Tennis"),
            regions = EVERYWHERE, minutes = 600, color = 0xFF003A70),
        League("tennis/wta", Sport.TENNIS, "WTA Tour", "WTA", "tennis/wta", LeagueKind.EVENT, guideWords = listOf("WTA", "Tournoi WTA", "Circuit WTA", "Tennis WTA", "Tennis"),
            regions = EVERYWHERE, minutes = 600, color = 0xFF6A1B9A),
        // ---- Found in your guide (ESPN doesn't cover these)
        League("guide/rugby-union", Sport.RUGBY, "Rugby Union", "RUGBY",
            guideWords = listOf("Rugby Union", "Rugby à XV", "Rugby a 15"),
            regions = setOf("UK", "IE", "AU", "OTHER"), guideOnly = true, fixtureSlug = "rugby-union", kind = LeagueKind.EVENT, color = 0xFF0B4F2E),
        League("guide/rugby-league", Sport.RUGBY, "Rugby League", "RL",
            guideWords = listOf("Rugby League", "Rugby à XIII", "Rugby a 13", "Super League", "NRL", "Challenge Cup", "State of Origin"),
            regions = setOf("UK", "AU", "OTHER"), guideOnly = true, fixtureSlug = "rugby-league", kind = LeagueKind.EVENT, color = 0xFF1D3C8F),
        League("guide/cricket", Sport.CRICKET, "Cricket", "CRICKET",
            guideWords = listOf("Cricket", "Test Match", "The Ashes", "IPL", "T20", "The Hundred", "ODI"),
            regions = setOf("UK", "IE", "AU", "OTHER"), guideOnly = true, fixtureSlug = "cricket", kind = LeagueKind.EVENT, color = 0xFF0E5A3A),
        League("guide/darts", Sport.DARTS, "Darts", "DARTS", guideWords = listOf("Darts", "Fléchettes"),
            regions = setOf("UK", "IE", "AU", "OTHER"), guideOnly = true, fixtureSlug = "darts", kind = LeagueKind.EVENT, color = 0xFF0F3D2E),
        League("guide/snooker", Sport.SNOOKER, "Snooker", "SNOOKER", guideWords = listOf("Snooker", "Billard Snooker"),
            regions = setOf("UK", "IE", "OTHER"), guideOnly = true, fixtureSlug = "snooker", kind = LeagueKind.EVENT, color = 0xFF145A32),
        League("guide/horse-racing", Sport.OTHER, "Horse Racing", "RACING",
            guideWords = listOf("Horse Racing", "Courses Hippiques", "ITV Racing", "Racing TV", "Live Racing"),
            regions = setOf("UK", "IE", "AU", "OTHER"), guideOnly = true, fixtureSlug = "horse-racing", kind = LeagueKind.EVENT, color = 0xFF5D4037),
        League("guide/cycling", Sport.OTHER, "Cycling", "CYCLING",
            guideWords = listOf("Cycling", "Cyclisme", "Ciclismo", "Radsport", "Tour de France", "Giro", "Giro d'Italia", "Vuelta", "Vuelta a España"),
            regions = setOf("UK", "IE", "OTHER"), guideOnly = true, fixtureSlug = "cycling", kind = LeagueKind.EVENT, color = 0xFFF2C200)
    )

    private val byId = leagues.associateBy { it.id }
    fun league(id: String): League? = byId[id] ?: extraById[id]

    /**
     * Leagues that arrive with the data rather than being built in: non-league football from
     * the nuvio-data files (ids "tsdb/<TheSportsDB id>"). Set when that data loads.
     */
    @Volatile var extra: List<League> = emptyList()
        private set
    @Volatile private var extraById: Map<String, League> = emptyMap()

    fun setExtra(list: List<League>) {
        extraById = list.associateBy { it.id }
        extra = list
    }

    /** Every league, built in and from the data. */
    val all: List<League> get() = leagues + extra

    private val UEFA_CLUB = listOf("soccer/uefa.champions", "soccer/uefa.europa", "soccer/uefa.europa.conf")
    private val EURO_MORE = setOf("soccer/ned.1", "soccer/por.1", "soccer/bel.1", "soccer/tur.1", "soccer/gre.1", "soccer/aut.1", "soccer/den.1", "soccer/swe.1", "soccer/nor.1", "soccer/cro.1", "soccer/pol.1", "soccer/cze.1", "soccer/sui.1", "soccer/rou.1", "soccer/ukr.1")
    /** A club's own country's cups. */
    private val DOMESTIC_CUPS = mapOf(
        "soccer/esp.1" to listOf("soccer/esp.copa_del_rey", "soccer/esp.supercopa", "soccer/esp.copa_catalunya", "soccer/esp.copa_federacion"),
        "soccer/esp.2" to listOf("soccer/esp.copa_del_rey", "soccer/esp.copa_federacion"),
        "soccer/esp.copa_del_rey" to listOf("soccer/esp.supercopa"),
        "soccer/ger.1" to listOf("soccer/ger.dfb_pokal", "soccer/ger.supercup"), "soccer/ger.2" to listOf("soccer/ger.dfb_pokal"),
        "soccer/ger.3" to listOf("soccer/ger.dfb_pokal"),
        "soccer/ger.dfb_pokal" to listOf("soccer/ger.supercup"),
        "soccer/ger.w.1" to listOf("soccer/ger.w.cup", "soccer/uefa.wchampions"),
        "soccer/ita.1" to listOf("soccer/ita.coppa_italia", "soccer/ita.supercoppa"), "soccer/ita.2" to listOf("soccer/ita.coppa_italia"),
        "soccer/ita.coppa_italia" to listOf("soccer/ita.supercoppa"),
        "soccer/ita.w.1" to listOf("soccer/uefa.wchampions"),
        "soccer/fra.1" to listOf("soccer/fra.coupe_de_france", "soccer/fra.supercup"), "soccer/fra.2" to listOf("soccer/fra.coupe_de_france"),
        "soccer/fra.3" to listOf("soccer/fra.coupe_de_france"),
        "soccer/fra.coupe_de_france" to listOf("soccer/fra.supercup"),
        "soccer/ned.1" to listOf("soccer/ned.cup", "soccer/ned.supercup"), "soccer/ned.cup" to listOf("soccer/ned.supercup"),
        "soccer/por.1" to listOf("soccer/por.taca.portugal", "soccer/por.supertaca"), "soccer/por.taca.portugal" to listOf("soccer/por.supertaca"),
        "soccer/por.2" to listOf("soccer/por.taca.portugal"),
        "soccer/bel.1" to listOf("soccer/bel.cup", "soccer/bel.super_cup"), "soccer/bel.2" to listOf("soccer/bel.cup"),
        "soccer/bel.cup" to listOf("soccer/bel.super_cup"),
        "soccer/tur.1" to listOf("soccer/tur.cup", "soccer/tur.super_cup"), "soccer/tur.2" to listOf("soccer/tur.cup"),
        "soccer/tur.cup" to listOf("soccer/tur.super_cup"),
        "soccer/gre.1" to listOf("soccer/gre.cup"), "soccer/gre.2" to listOf("soccer/gre.cup"),
        "soccer/aut.1" to listOf("soccer/aut.cup"), "soccer/aut.2" to listOf("soccer/aut.cup"),
        "soccer/rus.1" to listOf("soccer/rus.cup", "soccer/rus.super_cup"), "soccer/rus.cup" to listOf("soccer/rus.super_cup"),
        "soccer/den.1" to listOf("soccer/den.cup", "soccer/den.super_cup"), "soccer/den.cup" to listOf("soccer/den.super_cup"),
        "soccer/swe.1" to listOf("soccer/swe.cup", "soccer/swe.super_cup"), "soccer/swe.2" to listOf("soccer/swe.cup"),
        "soccer/swe.cup" to listOf("soccer/swe.super_cup"),
        "soccer/swe.w.1" to listOf("soccer/uefa.wchampions"),
        "soccer/nor.1" to listOf("soccer/nor.cup", "soccer/nor.super_cup"), "soccer/nor.2" to listOf("soccer/nor.cup"),
        "soccer/nor.cup" to listOf("soccer/nor.super_cup"),
        "soccer/cro.1" to listOf("soccer/cro.cup", "soccer/cro.super_cup"), "soccer/cro.cup" to listOf("soccer/cro.super_cup"),
        "soccer/cze.1" to listOf("soccer/cze.cup", "soccer/cze.super_cup"), "soccer/cze.cup" to listOf("soccer/cze.super_cup"),
        "soccer/pol.1" to listOf("soccer/pol.super_cup"),
        "soccer/wal.1" to listOf("soccer/wal.cup"),
        "soccer/rou.1" to listOf("soccer/rou.cup", "soccer/rou.super_cup"),
        "soccer/rou.cup" to listOf("soccer/rou.super_cup"),
        "soccer/ukr.1" to listOf("soccer/ukr.cup", "soccer/ukr.super_cup"),
        "soccer/ukr.cup" to listOf("soccer/ukr.super_cup"),
        "soccer/usa.1" to listOf("soccer/usa.open", "soccer/concacaf.champions", "soccer/concacaf.leagues.cup"),
        "soccer/usa.nwsl" to listOf("soccer/usa.nwsl_challenge"),
        "soccer/mex.1" to listOf("soccer/concacaf.champions", "soccer/concacaf.leagues.cup", "soccer/mex.super_cup", "soccer/mex.campeon_campeones"),
        "soccer/usa.usl.1" to listOf("soccer/usa.open"), "soccer/usa.usl.l1" to listOf("soccer/usa.open"),
        "soccer/bra.1" to listOf("soccer/conmebol.libertadores", "soccer/conmebol.sudamericana", "soccer/bra.copa_do_brazil", "soccer/bra.supercopa", "soccer/bra.copa_nordeste"),
        "soccer/bra.copa_do_brazil" to listOf("soccer/bra.supercopa"),
        "soccer/bra.2" to listOf("soccer/bra.copa_do_brazil", "soccer/bra.copa_nordeste"),
        "soccer/arg.1" to listOf("soccer/conmebol.libertadores", "soccer/conmebol.sudamericana", "soccer/arg.copa", "soccer/arg.supercopa", "soccer/arg.trofeo_campeones"),
        "soccer/arg.copa" to listOf("soccer/arg.supercopa"),
        "soccer/arg.2" to listOf("soccer/arg.copa"),
        "soccer/col.1" to listOf("soccer/conmebol.libertadores", "soccer/conmebol.sudamericana", "soccer/col.copa"),
        "soccer/chi.1" to listOf("soccer/conmebol.libertadores", "soccer/conmebol.sudamericana", "soccer/chi.copa_chi"),
        "soccer/per.1" to listOf("soccer/conmebol.libertadores", "soccer/conmebol.sudamericana"),
        "soccer/par.1" to listOf("soccer/conmebol.libertadores", "soccer/conmebol.sudamericana", "soccer/par.1.supercopa"),
        "soccer/uru.1" to listOf("soccer/conmebol.libertadores", "soccer/conmebol.sudamericana"),
        "soccer/ecu.1" to listOf("soccer/conmebol.libertadores", "soccer/conmebol.sudamericana"),
        "soccer/bol.1" to listOf("soccer/conmebol.libertadores", "soccer/conmebol.sudamericana"),
        "soccer/ven.1" to listOf("soccer/conmebol.libertadores", "soccer/conmebol.sudamericana"),
        "soccer/esp.w.1" to listOf("soccer/esp.copa_de_la_reina", "soccer/esp.w.supercopa", "soccer/uefa.wchampions"),
        "soccer/esp.copa_de_la_reina" to listOf("soccer/esp.w.supercopa"),
        "soccer/jpn.1" to listOf("soccer/afc.champions", "soccer/afc.cup", "soccer/jpn.cup"),
        "soccer/jpn.2" to listOf("soccer/jpn.cup"),
        "soccer/ksa.1" to listOf("soccer/afc.champions", "soccer/afc.cup", "soccer/ksa.kings.cup", "soccer/ksa.super_cup"),
        "soccer/ksa.2" to listOf("soccer/ksa.kings.cup"),
        "soccer/ksa.kings.cup" to listOf("soccer/ksa.super_cup"),
        "soccer/chn.1" to listOf("soccer/afc.champions", "soccer/chn.cup", "soccer/chn.super_cup"),
        "soccer/chn.cup" to listOf("soccer/chn.super_cup"),
        "soccer/aus.1" to listOf("soccer/afc.champions", "soccer/aus.cup"),
        "soccer/ind.1" to listOf("soccer/ind.super_cup"), "soccer/ind.2" to listOf("soccer/ind.super_cup"),
        "soccer/uae.1" to listOf("soccer/afc.champions", "soccer/afc.cup", "soccer/uae.presidents_cup", "soccer/uae.super_cup"),
        "soccer/uae.presidents_cup" to listOf("soccer/uae.super_cup"),
        "soccer/qat.1" to listOf("soccer/afc.champions", "soccer/afc.cup", "soccer/qat.cup", "soccer/qat.amir_cup", "soccer/qat.qsl_cup"),
        "soccer/qat.2" to listOf("soccer/qat.amir_cup"),
        "soccer/irn.1" to listOf("soccer/afc.champions", "soccer/afc.cup", "soccer/irn.cup", "soccer/irn.super_cup"),
        "soccer/irn.cup" to listOf("soccer/irn.super_cup"),
        "soccer/kor.1" to listOf("soccer/afc.champions", "soccer/afc.cup"),
        "soccer/rsa.1" to listOf("soccer/caf.champions", "soccer/caf.confed", "soccer/rsa.cup", "soccer/rsa.mtn8", "soccer/caf.super_cup"),
        "soccer/alg.1" to listOf("soccer/caf.champions", "soccer/caf.confed", "soccer/alg.cup", "soccer/alg.super_cup", "soccer/caf.super_cup"),
        "soccer/alg.cup" to listOf("soccer/alg.super_cup"),
        "soccer/egy.1" to listOf("soccer/caf.champions", "soccer/caf.confed", "soccer/egy.cup", "soccer/egy.league_cup", "soccer/egy.super_cup", "soccer/caf.super_cup"),
        "soccer/egy.2" to listOf("soccer/egy.cup"),
        "soccer/egy.cup" to listOf("soccer/egy.super_cup"),
        "soccer/mar.1" to listOf("soccer/caf.champions", "soccer/caf.confed", "soccer/caf.super_cup"),
        "soccer/tun.1" to listOf("soccer/caf.champions", "soccer/caf.confed", "soccer/tun.cup", "soccer/tun.super_cup", "soccer/caf.super_cup"),
        "soccer/tun.2" to listOf("soccer/tun.cup"),
        "soccer/tun.cup" to listOf("soccer/tun.super_cup"),
        "soccer/sen.1" to listOf("soccer/caf.champions", "soccer/caf.confed"),
        "soccer/nga.1" to listOf("soccer/caf.champions", "soccer/caf.confed"),
        "soccer/cmr.1" to listOf("soccer/caf.champions", "soccer/caf.confed"),
        "soccer/caf.champions" to listOf("soccer/caf.super_cup"),
        "soccer/caf.confed" to listOf("soccer/caf.super_cup"),
        "rugby/267979" to listOf("rugby/271937", "rugby/272073"), "rugby/270557" to listOf("rugby/271937", "rugby/272073"),
        "rugby/270559" to listOf("rugby/271937", "rugby/272073")
    )
    private val EURO_TOP = setOf("soccer/esp.1", "soccer/ita.1", "soccer/ger.1", "soccer/fra.1", "soccer/sco.1") + UEFA_CLUB

    /**
     * The other competitions a team followed in [leagueId] plays in: a country's every
     * international competition; an English club's European games and cups; a club from another
     * top European league, its European games.
     */
    fun relatedLeagues(leagueId: String): List<String> {
        val l = league(leagueId) ?: return emptyList()
        val out = when {
            l.national -> leagues.filter { it.national && it.nationalGroup == l.nationalGroup }.map { it.id }
            leagueId.startsWith("soccer/eng.w") -> listOf("soccer/eng.w.fa", "soccer/eng.w.league_cup", "soccer/uefa.wchampions")
            leagueId in setOf("soccer/eng.2", "soccer/eng.3", "soccer/eng.4", "soccer/eng.5") ->
                listOf("soccer/eng.fa", "soccer/eng.league_cup", "soccer/eng.trophy")
            leagueId.startsWith("soccer/eng.") ->
                UEFA_CLUB + listOf("soccer/eng.fa", "soccer/eng.league_cup", "soccer/uefa.super_cup", "soccer/eng.charity", "soccer/fifa.cwc")
            leagueId.startsWith("soccer/sco.") -> UEFA_CLUB + listOf("soccer/sco.tennents", "soccer/sco.cis")
            else -> (if (leagueId in EURO_TOP || leagueId in EURO_MORE) UEFA_CLUB + listOf("soccer/uefa.super_cup", "soccer/fifa.cwc") else emptyList()) +
                DOMESTIC_CUPS[leagueId].orEmpty()
        }
        return out.filter { it != leagueId }
    }

    /**
     * Leagues whose team ids are shared: ESPN's football (soccer) competitions all use the same
     * club and country ids; the non-league files use TheSportsDB's. Other sports: the league itself.
     */
    fun teamFamily(leagueId: String): String = when {
        leagueId.startsWith("tsdb/") -> "tsdb"
        leagueId.startsWith("soccer/") -> "soccer"
        // ESPN's rugby competitions share team ids too (England is 1 in all of them).
        leagueId.startsWith("rugby/") -> "rugby"
        leagueId.startsWith("lacrosse/") -> "lacrosse"
        else -> leagueId
    }

    /** The TV's country, as a Sports region. */
    fun deviceRegion(): String = when (Locale.getDefault().country.uppercase()) {
        "US", "PR" -> "US"
        "GB", "UK" -> "UK"
        "IE" -> "IE"
        "CA" -> "CA"
        "AU", "NZ" -> "AU"
        else -> "OTHER"
    }

    fun regionOf(s: SportsSettings): String = s.region.ifBlank { deviceRegion() }

    val regions: List<Pair<String, String>> = listOf(
        "US" to "United States",
        "UK" to "United Kingdom",
        "IE" to "Ireland",
        "CA" to "Canada",
        "AU" to "Australia & New Zealand",
        "OTHER" to "Somewhere else"
    )

    fun regionName(code: String): String = regions.firstOrNull { it.first == code }?.second ?: code

    /**
     * In All Events: the region's leagues, with your own choices from the Leagues dialog applied
     * on top (anything you follow is added separately, see SportsRepository.activeLeagues).
     * [SportsSettings.hiddenLeagues] holds a plain league id for one taken off that's normally
     * shown in your region, and "+id" for one added from outside it.
     */
    fun shown(league: League, s: SportsSettings): Boolean {
        val inRegion = regionOf(s) in league.regions
        return when {
            inRegion && league.id in s.hiddenLeagues -> false
            !inRegion && "+${league.id}" in s.hiddenLeagues -> true
            else -> inRegion
        }
    }

    /**
     * Turns a league on or off for All Events: in-region ones are taken off by id; ones from
     * elsewhere are added with "+id" (see [shown]).
     */
    fun toggleShown(l: League, s: SportsSettings): SportsSettings {
        val inRegion = regionOf(s) in l.regions
        val set = s.hiddenLeagues.toMutableSet()
        if (shown(l, s)) {
            set.remove("+${l.id}")
            if (inRegion) set.add(l.id)
        } else {
            set.remove(l.id)
            if (!inRegion) set.add("+${l.id}")
        }
        return s.copy(hiddenLeagues = set)
    }

    /**
     * Turns every one of [leagues] on or off for All Events in one go. Leagues you follow are left
     * as they are (they always show, see [shown]).
     */
    fun setShown(leagues: Collection<League>, on: Boolean, followed: Set<String>, s: SportsSettings): SportsSettings {
        var out = s
        for (l in leagues) if (l.id !in followed && shown(l, out) != on) out = toggleShown(l, out)
        return out
    }

    /** Leagues in the order the region cares about them. */
    fun ordered(s: SportsSettings): List<League> {
        val region = regionOf(s)
        val first: List<Sport> = when (region) {
            "UK", "IE" -> listOf(Sport.FOOTBALL, Sport.RUGBY, Sport.CRICKET, Sport.DARTS, Sport.SNOOKER, Sport.RACING, Sport.FIGHTING, Sport.WRESTLING, Sport.GOLF, Sport.TENNIS)
            "AU" -> listOf(Sport.AUSSIE_RULES, Sport.RUGBY, Sport.CRICKET, Sport.FOOTBALL, Sport.BASKETBALL)
            "CA" -> listOf(Sport.HOCKEY, Sport.AMERICAN_FOOTBALL, Sport.BASKETBALL, Sport.BASEBALL)
            else -> listOf(Sport.AMERICAN_FOOTBALL, Sport.BASKETBALL, Sport.BASEBALL, Sport.HOCKEY, Sport.FOOTBALL)
        }
        return all.sortedBy { l -> first.indexOf(l.sport).let { if (it < 0) 100 + l.sport.ordinal else it } }
    }

    /** The sports in the region's order. */
    fun sportsOrder(s: SportsSettings): List<Sport> = ordered(s).map { it.sport }.distinct()

    // ------------------------------------------------------------------ names, for the guide

    /**
     * Small raised letters some guides put in titles ("ᴸᴵⱽᴱ", "ᴺᴱᵂ", "ʟɪᴠᴇ"): superscript and
     * small-capital letters, and the ordinary letter each one stands for.
     */
    private const val SMALL = "ᴬᴮᴰᴱᴳᴴᴵᴶᴷᴸᴹᴺᴼᴾᴿᵀᵁⱽᵂᵃᵇᶜᵈᵉᶠᵍʰⁱʲᵏˡᵐⁿᵒᵖʳˢᵗᵘᵛʷˣʸᶻᶦᶫᶰᶸᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘʀꜱᴛᴜᴠᴡʏᴢ⁰¹²³⁴⁵⁶⁷⁸⁹⁺"
    private const val PLAIN = "abdeghijklmnoprtuvwabcdefghijklmnoprstuvwxyzilnuabcdefghijklmnoprstuvwyz0123456789+"
    private val SMALL_RUN by lazy { Regex("[$SMALL]+(?:\\s*[$SMALL]+)*") }

    /** The word a run of small raised letters spells ("ᴸᴵⱽᴱ" -> "live"). */
    private fun plainOf(run: String): String = buildString {
        run.forEach { ch -> val i = SMALL.indexOf(ch); if (i >= 0) append(PLAIN[i]) else if (ch.isWhitespace()) append(' ') }
    }

    /** Small raised letters as ordinary ones, as their own word ("Collision ᴸᴵⱽᴱ" -> "Collision live"). */
    fun plainSmall(s: String): String =
        if (s.none { it in SMALL }) s else s.replace(SMALL_RUN) { m -> " " + plainOf(m.value) + " " }

    private val SMALL_MARKS = setOf("live", "new", "hd", "fhd", "uhd", "4k")

    /** [s] without small raised "ᴸᴵⱽᴱ", "ᴺᴱᵂ" and "ᴴᴰ" (they're marks, not part of the name). */
    fun withoutSmallMarks(s: String): String =
        if (s.none { it in SMALL }) s
        else s.replace(SMALL_RUN) { m -> if (plainOf(m.value).split(' ').filter { it.isNotBlank() }.all { it in SMALL_MARKS }) " " else m.value }
            .replace(Regex("\\s+"), " ").trim()

    fun norm(s: String): String {
        // Plain English text (nearly every guide title and description): the same result in one
        // quick pass. The full way below, for letters with accents and the like, is much slower,
        // and Sports runs this for every show in the guide.
        if (s.all { it.code < 128 }) return asciiNorm(s)
        val plain = Normalizer.normalize(plainSmall(s), Normalizer.Form.NFD).replace(MARKS, "")
        return " " + plain.lowercase(Locale.ROOT).replace("&", " and ").replace(NOT_WORD, " ").trim().replace(SPACES, " ") + " "
    }

    /** [norm] for text with no letters outside plain ASCII: the same result, without the slow steps. */
    private fun asciiNorm(s: String): String {
        val sb = StringBuilder(s.length + 8).append(' ')
        var space = true
        for (c0 in s) {
            val c = if (c0 in 'A'..'Z') c0 + 32 else c0
            when {
                c in 'a'..'z' || c in '0'..'9' -> { sb.append(c); space = false }
                c == '&' -> { if (!space) sb.append(' '); sb.append("and "); space = true }
                !space -> { sb.append(' '); space = true }
            }
        }
        if (!space || sb.length == 1) sb.append(' ')
        return sb.toString()
    }

    /**
     * A fight's two sides, from a title like "Canelo Álvarez vs Christian Mbilli", "UFC 310: Pantoja
     * vs. Asakura" or "Boxing : Canelo v Mbilli": each side's name words (4 letters or more, without
     * card or promoter words), or null when the title isn't "someone vs someone".
     */
    fun fightSides(title: String): Pair<List<String>, List<String>>? {
        val parts = norm(title).trim().split(" vs ", " v ", " versus ")
        if (parts.size != 2) return null
        fun words(part: String) = part.trim().split(' ')
            .filter { w -> w.length >= 4 && w.any { it.isLetter() } && w !in FIGHT_NOISE }
            .distinct()
        val a = words(parts[0])
        val b = words(parts[1])
        return if (a.isEmpty() || b.isEmpty()) null else a to b
    }

    private val FIGHT_NOISE = setOf(
        "boxing", "fight", "fights", "night", "card", "main", "event", "live", "title", "world", "championship",
        "undercard", "prelims", "preliminary", "presents", "from", "replay", "full", "saturday", "friday", "sunday",
        "season", "riyadh", "zuffa", "showdown", "heavyweight", "middleweight", "welterweight", "lightweight",
        "featherweight", "bantamweight", "flyweight", "cruiserweight", "rematch", "undisputed", "unified", "bout"
    )

    /** [term] (already normalized, no padding) as whole words in [normText] (from [norm]). */
    fun hasWord(normText: String, term: String): Boolean {
        if (term.isBlank()) return false
        // Check the same literal space boundaries without allocating a padded term on every lookup.
        var at = normText.indexOf(term)
        while (at >= 0) {
            val end = at + term.length
            if (at > 0 && end < normText.length && normText[at - 1] == ' ' && normText[end] == ' ') return true
            // A later whole-word match must begin after an ASCII space.
            val boundary = normText.indexOf(' ', at)
            if (boundary < 0) return false
            at = normText.indexOf(term, boundary + 1)
        }
        return false
    }

    private val MARKS = Regex("\\p{M}+")
    private val NOT_WORD = Regex("[^a-z0-9]+")
    private val SPACES = Regex(" +")

    /**
     * Wrestling's real live programmes and big events. A WWE or AEW show the guide doesn't call
     * live only counts as a live event when its title names one of these (so "WWE's Greatest
     * Moments" or a talk show with a wrestler on it isn't one).
     */
    val WRESTLING_SHOWS = listOf(
        "raw", "smackdown", "nxt", "evolution", "dynamite", "collision", "rampage", "battle of the belts",
        "impact", "tna", "njpw"
    )

    /** Big wrestling events (WrestleMania, All In…): live shows, and the Premium Live Event label. */
    val PREMIUM_EVENTS = listOf(
        "wrestlemania", "royal rumble", "summerslam", "survivor series", "elimination chamber", "money in the bank",
        "saturday night's main event", "saturday nights main event", "night of champions", "crown jewel", "backlash",
        "bad blood", "clash in paris", "wrestlepalooza", "all in", "all out", "full gear", "revolution", "double or nothing",
        "worlds end", "forbidden door", "grand slam", "bound for glory", "slammiversary", "hard to kill", "rebellion",
        "halloween havoc", "wargames", "dynasty", "great american bash", "stand and deliver", "vengeance day"
    )

    /** Wrestling titles that are looks back, documentaries or talk shows, never the show itself. */
    val WRESTLING_NOT_LIVE = listOf(
        "greatest moments", "moments", "documentary", "countdown", "top 10", "top 25", "top 50", "story of",
        "the deal with", "legends", "icons", "rivals", "chronicle", "most wanted", "in the 70s", "in the 80s",
        "in the 90s", "in the 2000s", "ruthless aggression", "table for 3", "broken skull", "break it down",
        "wwe 24", "behind the", "inside the", "retrospective", "anthology", "unreleased"
    )

    /** A wrestling title that's a real live show or big event, not a look back or a talk show. */
    fun wrestlingLiveShow(normTitle: String): Boolean =
        WRESTLING_NOT_LIVE.none { hasWord(normTitle, norm(it).trim()) } &&
            (WRESTLING_SHOWS + PREMIUM_EVENTS).any { hasWord(normTitle, norm(it).trim()) }

    /** Words that make a show a replay or a highlights show rather than the game itself. */
    val NOT_LIVE_WORDS = listOf(
        "highlights", "replay", "classic", "classics", "rewind", "recap", "review", "reaction",
        "condensed", "mini match", "extended", "best of", "in 60", "in 90", "encore", "re air", "reair",
        "magazine", "preview show", "goals", "match of the day", "motd", "uncut", "repeat",
        "this week in", "bottom line", "untold", "vault", "biography",
        // UK guides shorten highlights ("PL: Brighton v Leeds Hlts"); re-runs of a game shown "as live".
        "hlts", "highlight", "rerun", "re run", "as live",
        // French, Spanish and German replays, highlights and documentaries
        "rediffusion", "rediff", "en differe", "differe", "resume", "meilleurs moments",
        "temps forts", "documentaire", "resumen", "repeticion", "diferido",
        "wiederholung", "zusammenfassung"
    )

    /** Other names guides use for teams (and the start of names that need them). */
    private val ALIASES: Map<String, List<String>> = mapOf(
        "manchester united" to listOf("man utd", "man united", "man u"),
        "manchester city" to listOf("man city"),
        "tottenham hotspur" to listOf("tottenham", "spurs"),
        "wolverhampton wanderers" to listOf("wolves", "wolverhampton"),
        "brighton and hove albion" to listOf("brighton"),
        "west ham united" to listOf("west ham"),
        "newcastle united" to listOf("newcastle"),
        "nottingham forest" to listOf("nottm forest", "nottingham f"),
        "leicester city" to listOf("leicester"),
        "leeds united" to listOf("leeds"),
        "sheffield united" to listOf("sheff utd", "sheffield utd"),
        "sheffield wednesday" to listOf("sheff wed", "sheffield wed"),
        "queens park rangers" to listOf("qpr"),
        "west bromwich albion" to listOf("west brom", "wba"),
        "afc bournemouth" to listOf("bournemouth"),
        "ipswich town" to listOf("ipswich"),
        "luton town" to listOf("luton"),
        "aston villa" to listOf("villa"),
        "crystal palace" to listOf("palace"),
        "paris saint germain" to listOf("psg", "paris sg", "paris st germain"),
        "internazionale" to listOf("inter milan", "internazionale milano"),
        "bayern munich" to listOf("bayern", "fc bayern", "bayern munchen"),
        "borussia dortmund" to listOf("dortmund", "bvb"),
        "bayer leverkusen" to listOf("leverkusen"),
        "atletico madrid" to listOf("atletico", "atleti"),
        "barcelona" to listOf("barca", "fc barcelona"),
        "celtic" to listOf("celtic fc"),
        "rangers" to listOf("rangers fc"),
        "inter miami cf" to listOf("inter miami"),
        "la galaxy" to listOf("galaxy"),
        "los angeles fc" to listOf("lafc"),
        "new york red bulls" to listOf("red bulls", "ny red bulls"),
        "new york city fc" to listOf("nycfc", "nyc fc"),
        // ---- Algerian clubs (never bare "alger", "oran", "constantine", "usb" or "rca")
        "usm alger" to listOf("usma", "union sportive medina alger", "usm d alger"),
        "union sportive de la medina d alger" to listOf("usm alger", "usma"),
        "mc alger" to listOf("mca", "mouloudia alger", "mouloudia club alger", "mouloudia d alger"),
        "mouloudia club d alger" to listOf("mc alger", "mca", "mouloudia alger"),
        "cr belouizdad" to listOf("crb", "belouizdad", "chabab belouizdad", "chabab riadhi belouizdad"),
        "chabab riadhi de belouizdad" to listOf("cr belouizdad", "crb", "belouizdad", "chabab belouizdad"),
        "js kabylie" to listOf("jsk", "kabylie", "jeunesse sportive kabylie", "jeunesse sportive de kabylie"),
        "jeunesse sportive de kabylie" to listOf("js kabylie", "jsk", "kabylie"),
        "es setif" to listOf("ess", "entente setif", "setif"),
        "entente sportive de setif" to listOf("es setif", "ess", "entente setif", "setif"),
        "mc oran" to listOf("mco", "mouloudia oran"),
        "mouloudia club d oran" to listOf("mc oran", "mco", "mouloudia oran"),
        "cs constantine" to listOf("csc", "club sportif constantine"),
        "club sportif constantinois" to listOf("cs constantine", "csc"),
        "paradou ac" to listOf("pac", "paradou"),
        "usm khenchela" to listOf("usmk", "khenchela"),
        "olympique akbou" to listOf("akbou", "olympique d akbou"),
        "js saoura" to listOf("jss", "saoura"),
        "aso chlef" to listOf("asoc", "chlef"),
        "mc el bayadh" to listOf("mceb", "el bayadh"),
        "nc magra" to listOf("ncm", "magra"),
        "us biskra" to listOf("biskra"),
        "es mostaganem" to listOf("esm", "mostaganem"),
        "es ben aknoun" to listOf("esba", "ben aknoun"),
        "mb rouissat" to listOf("mbr", "rouissat"),
        "usm el harrach" to listOf("usmh", "el harrach"),
        "na hussein dey" to listOf("nahd", "hussein dey"),
        "rc arbaa" to listOf("arbaa", "rc arba"),
        "rc arba" to listOf("arbaa", "rc arbaa"),
        "om medea" to listOf("omm", "medea"),
        // ---- Frequent CAF Champions League / Confederation Cup opponents
        "al ahly" to listOf("ahly", "al ahly sc"),
        "zamalek" to listOf("zamalek sc"),
        "pyramids" to listOf("pyramids fc"),
        "esperance de tunis" to listOf("esperance", "esperance tunis", "es tunis"),
        "esperance sportive de tunis" to listOf("esperance", "esperance tunis", "es tunis"),
        "es tunis" to listOf("esperance", "esperance tunis"),
        "etoile du sahel" to listOf("etoile sahel", "ess sahel"),
        "etoile sportive du sahel" to listOf("etoile du sahel", "etoile sahel", "ess sahel"),
        "club africain" to listOf("club africain"),
        "wydad casablanca" to listOf("wydad", "wac"),
        "wydad ac" to listOf("wydad", "wac", "wydad casablanca"),
        "wydad athletic club" to listOf("wydad", "wac", "wydad casablanca"),
        "raja casablanca" to listOf("raja"),
        "raja club athletic" to listOf("raja", "raja casablanca"),
        "rs berkane" to listOf("rsb", "berkane"),
        "renaissance sportive de berkane" to listOf("rs berkane", "rsb", "berkane"),
        "as far" to listOf("far rabat", "as far rabat"),
        "far rabat" to listOf("as far rabat"),
        "mamelodi sundowns" to listOf("sundowns", "mamelodi"),
        "orlando pirates" to listOf("pirates"),
        "tp mazembe" to listOf("mazembe"),
        "asec mimosas" to listOf("asec"),
        "simba sc" to listOf("simba"),
        "young africans" to listOf("yanga"),
        "al hilal omdurman" to listOf("al hilal"),
        "petro de luanda" to listOf("petro luanda", "petro atletico"),
        "petro atletico" to listOf("petro luanda", "petro de luanda"),
        "us monastir" to listOf("monastir"),
        "cs sfaxien" to listOf("sfaxien"),
        "stade malien" to listOf("stade malien"),
        "djoliba ac" to listOf("djoliba"),
        "al masry" to listOf("masry")
    )

    /** "FC", "AFC" and similar on the end or start of names: guides often leave them off. */
    private val CLUB_BITS = Regex("""^(fc|afc|cf|sc|ac|ss|ssc|as|rc|cd|ca|sv|vfb|vfl|tsg|1 fc) | (fc|afc|cf|sc)$""")

    /** Handball club letters and words that guides leave off ("THW", "SG", "HSG", "Handball", "HB"). */
    private val HANDBALL_BITS = Regex("""^(thw|sg|hsg|tbv|tvb|tsv|mt|sc|hc|hb|hbc|rk|ks|kc|vfl|fc|tus|sv|bsv|gwd|ehv|usam|pauc) |\b(handball club|handball|hbc|hb|hc)\b""")

    /** Football club-type prefixes stripped when looking for a distinctive standalone core name. */
    private val FOOTBALL_PREFIXES = listOf(
        "union sportive de la medina d ", "union sportive medina ", "union sportive de ", "union sportive ",
        "chabab riadhi de ", "chabab riadhi ", "mouloudia club d ", "mouloudia club ", "mouloudia d ",
        "jeunesse sportive de ", "jeunesse sportive ", "entente sportive de ", "entente sportive ",
        "club sportif ", "olympique d ", "olympique de ", "olympique ", "renaissance sportive de ",
        "usm ", "cr ", "mc ", "js ", "es ", "cs ", "aso ", "nc ", "om ", "mb ", "rc ", "rs ",
        "as ", "us ", "fc ", "afc ", "sc ", "ac ", "cf ", "cd ", "ca ", "ss ", "ssc ", "sv ", "vfb ", "vfl ", "tsg "
    )

    private val FOOTBALL_SUFFIXES = listOf(" fc", " afc", " cf", " sc", " ac", " sport", " club", " sporting")

    /** Short club-type prefixes eligible for safe weak-only 4+ letter auto-initialisms. */
    private val INITIALISM_PREFIXES = setOf("usm", "cr", "mc", "js", "es", "cs", "aso", "nc", "om", "mb", "rs")

    /** Shared cities / generic club words: never promoted to strong aliases on their own. */
    private val AMBIGUOUS_CORE_WORDS = setOf(
        "alger", "algiers", "oran", "tunis", "casablanca", "rabat", "cairo", "le caire", "constantine",
        "milan", "milano", "london", "manchester", "madrid", "paris", "rome", "roma", "lyon", "marseille",
        "bordeaux", "bristol", "sheffield", "birmingham", "glasgow", "dublin", "belfast", "sydney", "melbourne",
        "united", "city", "sport", "sports", "sporting", "athletic", "atletico", "real", "inter", "nacional",
        "racing", "dynamo", "olympic", "olympique", "stars", "wanderers", "rovers", "rangers", "county",
        "town", "albion", "villa", "palace", "union", "america", "africa", "african", "europe", "champions",
        "junior", "juniors", "youth", "women", "reserve", "reserves", "francais", "algerie", "tunisie",
        "maroc", "egypt", "tripoli", "alexandria", "santos", "palmas", "salem", "angeles", "diego", "antonio",
        "francisco", "carlos", "pedro", "benfica"
    )

    /** Curated / colliding initialisms that auto-generation must never emit. */
    private val RESERVED_INITIALISMS = setOf(
        // Curated club acronyms (owned by specific entries in ALIASES; prevents USM Annaba -> usma, CR Beni Thour -> crb)
        "usma", "usmk", "mceb", "esba", "asoc", "usmh", "nahd", "crb", "mca", "jsk", "ess", "mco", "csc", "pac", "jss", "esm", "ncm", "mbr", "omm", "wac", "rsb",
        // Collisions with other clubs, words, timezones, countries or competitions
        "est", "usb", "rca", "fcb", "asm", "css", "usa", "eng", "fra", "esp", "ita", "ger", "por", "ned",
        "bel", "alg", "mar", "tun", "egy", "ksa", "bra", "arg", "mex", "caf", "ucl", "uel", "epl", "mls",
        "nba", "nfl", "nhl", "mlb", "can", "cup", "pro", "top", "max", "vip", "raw", "now", "air", "end",
        "one", "all", "new", "sat", "sun", "mon", "tue", "wed", "thu", "fri", "red", "sky", "tnt", "fox",
        "cbs", "nbc", "abc", "bbc", "itv", "tsn", "com", "org", "net", "app", "api", "pdf", "men", "win",
        "won", "old", "big", "fan", "fit", "fun", "hot", "box", "day", "run", "set", "get", "hit", "out",
        "own", "pay", "see", "try", "use", "way", "who", "why", "yes", "yet", "far"
    )

    /**
     * Derives safe extra football aliases without risking collisions:
     *  - Distinctive core place/name token after a club prefix (single token len >= 6 or multi-word len >= 8,
     *    never in [AMBIGUOUS_CORE_WORDS]) -> strong.
     *  - 4+ letter initialism from a known club prefix (never in [RESERVED_INITIALISMS]) -> weak only
     *    (requires the opponent's strong name to match).
     */
    private fun addSafeFootballAliases(rawNorm: String, strong: MutableSet<String>, weak: MutableSet<String>) {
        var core = rawNorm
        for (p in FOOTBALL_PREFIXES) {
            if (core.startsWith(p)) {
                core = core.removePrefix(p).trim()
                break
            }
        }
        for (s in FOOTBALL_SUFFIXES) {
            if (core.endsWith(s)) {
                core = core.removeSuffix(s).trim()
                break
            }
        }
        if (core != rawNorm && core.isNotEmpty() && core !in AMBIGUOUS_CORE_WORDS) {
            val words = core.split(' ').filter { it.isNotEmpty() }
            val singleDistinctive = words.size == 1 && core.length >= 6
            val multiDistinctive = words.size >= 2 && core.length >= 8 && words.none { it in AMBIGUOUS_CORE_WORDS }
            if (singleDistinctive || multiDistinctive) strong += core
        }
        val tokens = rawNorm.split(' ').filter { it.isNotEmpty() }
        if (tokens.size in 2..4 && tokens[0] in INITIALISM_PREFIXES) {
            val rest = tokens.drop(1)
            val acr = tokens[0] + rest.joinToString("") { it.take(1) }
            if (acr.length >= 4 && acr !in RESERVED_INITIALISMS) weak += acr
        }
    }

    /**
     * How a guide might name [team]: strong names (enough on their own, with the other team) and
     * weak ones (a city: Detroit plays four sports). College teams go by their school.
     */
    fun teamNames(team: TeamInfo, league: League): Pair<List<String>, List<String>> {
        val strong = LinkedHashSet<String>()
        val weak = LinkedHashSet<String>()
        fun n(s: String?) = s?.let { norm(it).trim() }?.takeIf { it.length >= 3 }
        val full = n(team.fullName)
        val fullNoClub = full?.replace(CLUB_BITS, "")?.trim()?.takeIf { it.length >= 3 && (it == full || it !in RESERVED_INITIALISMS) }
        full?.let { strong += it }
        fullNoClub?.let { strong += it }
        val nick = n(team.name)
        val nickNoClub = nick?.replace(CLUB_BITS, "")?.trim()?.takeIf { it.length >= 3 && (it == nick || it !in RESERVED_INITIALISMS) }
        val loc = n(team.location)
        if (league.schoolNames) {
            loc?.let { strong += it }
            nick?.let { if (loc == null || nick != loc) weak += it }
        } else if (league.sport == Sport.FOOTBALL) {
            nick?.let { strong += it }
            nickNoClub?.let { strong += it }
            loc?.let { if (loc != nick && loc !in AMBIGUOUS_CORE_WORDS) weak += it }
        } else if (league.sport == Sport.HANDBALL) {
            // "Fenix Toulouse Handball", "SG Flensburg-Handewitt", "THW Kiel": guides usually
            // drop the club letters and "Handball" ("Toulouse v Montpellier", "Flensburg-Handewitt").
            nick?.let { n ->
                strong += n
                val core = n.replace(HANDBALL_BITS, " ").trim().replace(Regex(" +"), " ")
                if (core.length >= 4) strong += core
                core.split(' ').filter { it.length >= 4 && it != core }.forEach { weak += it }
            }
            loc?.let { if (loc != nick) weak += it }
        } else {
            nick?.let { if (it != loc) strong += it }
            loc?.let { weak += it }
        }
        listOfNotNull(full, fullNoClub, nick, nickNoClub).distinct().forEach { k ->
            ALIASES[k]?.let { strong += it }
        }
        if (league.sport == Sport.FOOTBALL) {
            listOfNotNull(full, nick).distinct().forEach { k ->
                addSafeFootballAliases(k, strong, weak)
            }
        }
        strong.removeAll { it.length < 3 }
        weak.removeAll(strong)
        return strong.toList() to weak.toList()
    }
}

/**
 * A show's name without the date some schedules put in it: "NXT - October 20th 2026" -> "NXT",
 * "Raw: 20/10/2026" -> "Raw", "SmackDown (Oct 24, 2026)" -> "SmackDown". The card shows the date
 * anyway. A name that's only a date is left as it is.
 */
internal fun withoutAirDate(title: String): String {
    val month = """(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?"""
    val day = """\d{1,2}(?:st|nd|rd|th)?"""
    val date = listOf(
        """$month\s+$day,?\s+\d{4}""",        // October 20th 2026, Oct 20, 2026
        """$day\s+$month,?\s+\d{4}""",        // 20th October 2026
        """\d{4}-\d{2}-\d{2}""",              // 2026-10-20
        """\d{1,2}[/.]\d{1,2}[/.]\d{2,4}"""   // 20/10/2026, 10.20.26
    ).joinToString("|")
    val trailing = Regex("""\s*(?:[\-–—:|,]\s*)?\(?(?:$date)\)?\s*$""", RegexOption.IGNORE_CASE)
    val out = title.replace(trailing, "").trim().trimEnd('-', '–', '—', ':', '|', ',').trim()
    return out.ifBlank { title }
}

/**
 * A wrestling show's headline: without the promotion in front (its logo is beside it) and without
 * the episode number. A special episode's own name wins: "Collision #168 Fright Night Collision"
 * -> "Fright Night Collision", "RAW #1743" -> "RAW", "WWE Friday Night SmackDown" -> "Friday Night SmackDown".
 */
internal fun wrestlingHeadline(title: String): String {
    val t = withoutAirDate(title).replace(Regex("""(?i)^\s*(wwe|aew|tna|njpw)(?![\w'’])\s*[:\-–]?\s*"""), "").trim()
    val m = Regex("""^(.*?)\s*#\s*\d+\s*(.*)$""").find(t)
    val out = if (m != null) m.groupValues[2].trim().ifBlank { m.groupValues[1].trim() } else t
    return out.ifBlank { title }
}

private fun soc(path: String, name: String, short: String, words: List<String>, regions: Set<String> = emptySet(), color: Long = 0xFF2A2F3A, women: Boolean = false, national: Boolean = false, tsdbId: String? = null) =
    League("soccer/$path", Sport.FOOTBALL, name, short, "soccer/$path", guideWords = words, regions = regions, minutes = if (path.contains("cup") || path.contains("copa") || path.contains("pokal") || path.contains("taca") || path.contains("coupe")) 125 else 115,
        color = color, women = women, national = national, tsdbId = tsdbId)

private fun sup(path: String, name: String, short: String, words: List<String>, regions: Set<String> = emptySet(), color: Long = 0xFF2A2F3A, women: Boolean = false) =
    League("soccer/$path", Sport.FOOTBALL, name, short, "soccer/$path", guideWords = words, regions = regions, minutes = 125, color = color, women = women)

private fun rug(id: String, name: String, short: String, words: List<String>, regions: Set<String> = emptySet(), color: Long = 0xFF1B4332, women: Boolean = false, national: Boolean = false) =
    League("rugby/$id", Sport.RUGBY, name, short, "rugby/$id", guideWords = words, regions = regions, minutes = 110, color = color, women = women, national = national)
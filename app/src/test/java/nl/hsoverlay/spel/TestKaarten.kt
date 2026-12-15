package nl.hsoverlay.spel

/** Kleine kaartendatabase voor de tests. Namen zijn uniek, zodat volgordes eenduidig zijn. */
object TestKaarten {
    val alle = listOf(
        KaartInfo("CS2_029", 1, "Vuurbal", 4, "SPELL", "FREE"),
        KaartInfo("EX1_029", 2, "Leprakabouter", 1, "MINION", "COMMON"),
        KaartInfo("EX1_289", 3, "IJsblok", 3, "SPELL", "EPIC"),
        KaartInfo("EX1_554", 4, "Slangenval", 2, "SPELL", "EPIC"),
        KaartInfo("GAME_005", 5, "De Munt", 0, "SPELL", "FREE"),
        KaartInfo("ENCH_1", 6, "Kracht van de Wildernis", 0, "ENCHANTMENT", ""),
        KaartInfo("HERO_08", 7, "Jaina", 0, "HERO", ""),
        KaartInfo("HERO_01", 8, "Garrosh", 0, "HERO", ""),
        KaartInfo("CS2_106", 9, "Vurige Strijdbijl", 2, "WEAPON", "FREE"),
        KaartInfo("CS2_112", 10, "Arcanietmaaier", 5, "WEAPON", "FREE"),
        KaartInfo("QUEST_1", 11, "Zoektocht naar Goud", 1, "SPELL", "LEGENDARY"),
        KaartInfo("CS2_024", 12, "IJsschicht", 2, "SPELL", "COMMON"),
        KaartInfo("CS2_182", 13, "Yeti", 4, "MINION", "FREE"),
        KaartInfo("EX1_015", 14, "Ingenieur", 2, "MINION", "FREE"),
        KaartInfo("HERO_08bp", 15, "Vuurstoot", 2, "HERO_POWER", ""),
        KaartInfo("HERO_01bp", 16, "Pantser op", 2, "HERO_POWER", ""),
        KaartInfo("ENCH_2", 17, "Bevroren", 0, "ENCHANTMENT", ""),
    )

    private val perId = alle.associateBy { it.id }
    private val perDbf = alle.associateBy { it.dbf }

    val bron = object : KaartBron {
        override fun opId(id: String) = perId[id]
        override fun opDbf(dbf: Int) = perDbf[dbf]
    }

    /** Een regel zoals GameState.DebugPrintPower() hem schrijft. */
    fun p(s: String) = "D 20:00:00.0000000 GameState.DebugPrintPower() - $s"

    /** Een regel zoals GameState.DebugPrintGame() hem schrijft. */
    fun g(s: String) = "D 20:00:00.0000000 GameState.DebugPrintGame() - $s"

    /** Begin van een potje: spel, twee spelers (held 10 en 11) en hun helden. */
    val opzet = listOf(
        p("CREATE_GAME"),
        p("    GameEntity EntityID=1"),
        p("    Player EntityID=2 PlayerID=1 GameAccountId=[hi=1 lo=2]"),
        p("        tag=HERO_ENTITY value=10"),
        p("    Player EntityID=3 PlayerID=2 GameAccountId=[hi=1 lo=3]"),
        p("        tag=HERO_ENTITY value=11"),
        p("    FULL_ENTITY - Creating ID=10 CardID=HERO_08"),
        p("        tag=ZONE value=PLAY"), p("        tag=CONTROLLER value=1"),
        p("        tag=CARDTYPE value=HERO"), p("        tag=HEALTH value=30"),
        p("    FULL_ENTITY - Creating ID=11 CardID=HERO_01"),
        p("        tag=ZONE value=PLAY"), p("        tag=CONTROLLER value=2"),
        p("        tag=CARDTYPE value=HERO"), p("        tag=HEALTH value=30"),
    )
}

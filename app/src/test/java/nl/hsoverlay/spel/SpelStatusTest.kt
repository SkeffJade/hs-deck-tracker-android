package nl.hsoverlay.spel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpelStatusTest {

    private val kaarten = listOf(
        KaartInfo("CS2_029", 1, "Vuurbal", 4, "SPELL", "FREE"),
        KaartInfo("EX1_029", 2, "Leprakabouter", 1, "MINION", "COMMON"),
        KaartInfo("EX1_289", 3, "IJsblok", 3, "SPELL", "EPIC"),
        KaartInfo("EX1_554", 4, "Slangenval", 2, "SPELL", "EPIC"),
        KaartInfo("GAME_005", 5, "De Munt", 0, "SPELL", "FREE"),
        KaartInfo("ENCH_1", 6, "Kracht van de Wildernis", 0, "ENCHANTMENT", ""),
        KaartInfo("HERO_08", 7, "Jaina", 0, "HERO", ""),
    )
    private val bron = object : KaartBron {
        override fun opId(id: String) = kaarten.firstOrNull { it.id == id }
        override fun opDbf(dbf: Int) = kaarten.firstOrNull { it.dbf == dbf }
    }

    private fun p(s: String) = "D 20:00:00.0000000 GameState.DebugPrintPower() - $s"

    private val log = listOf(
        "D 20:00:00.0000000 GameState.DebugPrintGame() - PlayerID=1, PlayerName=Kees#1234",
        "D 20:00:00.0000000 GameState.DebugPrintGame() - PlayerID=2, PlayerName=UNKNOWN HUMAN PLAYER",
        p("CREATE_GAME"),
        p("    GameEntity EntityID=1"),
        p("        tag=TURN value=0"),
        p("    Player EntityID=2 PlayerID=1 GameAccountId=[hi=1 lo=2]"),
        p("        tag=HERO_ENTITY value=10"),
        p("        tag=RESOURCES value=0"),
        p("    Player EntityID=3 PlayerID=2 GameAccountId=[hi=1 lo=3]"),
        p("        tag=HERO_ENTITY value=11"),
        // mijn deck: 3 kaarten, verborgen
        p("    FULL_ENTITY - Creating ID=4 CardID="),
        p("        tag=ZONE value=DECK"), p("        tag=CONTROLLER value=1"),
        p("    FULL_ENTITY - Creating ID=5 CardID="),
        p("        tag=ZONE value=DECK"), p("        tag=CONTROLLER value=1"),
        p("    FULL_ENTITY - Creating ID=6 CardID="),
        p("        tag=ZONE value=DECK"), p("        tag=CONTROLLER value=1"),
        // deck tegenstander
        p("    FULL_ENTITY - Creating ID=7 CardID="),
        p("        tag=ZONE value=DECK"), p("        tag=CONTROLLER value=2"),
        p("    FULL_ENTITY - Creating ID=8 CardID="),
        p("        tag=ZONE value=DECK"), p("        tag=CONTROLLER value=2"),
        p("    FULL_ENTITY - Creating ID=10 CardID=HERO_08"),
        p("        tag=ZONE value=PLAY"), p("        tag=CONTROLLER value=1"),
        p("        tag=CARDTYPE value=HERO"), p("        tag=HEALTH value=30"),
        p("    FULL_ENTITY - Creating ID=11 CardID=HERO_08"),
        p("        tag=ZONE value=PLAY"), p("        tag=CONTROLLER value=2"),
        p("        tag=CARDTYPE value=HERO"), p("        tag=HEALTH value=30"),
        // begin spel; ik trek 2 kaarten (zichtbaar), tegenstander 1 (verborgen)
        p("BLOCK_START BlockType=TRIGGER Entity=GameEntity EffectCardId= EffectIndex=-1 Target=0 SubOption=-1 TriggerKeyword=0"),
        p("    TAG_CHANGE Entity=GameEntity tag=TURN value=1 "),
        p("    SHOW_ENTITY - Updating Entity=[entityName=UNKNOWN ENTITY [cardType=INVALID] id=4 zone=DECK zonePos=0 cardId= player=1] CardID=CS2_029"),
        p("        tag=CARDTYPE value=SPELL"), p("        tag=ZONE value=HAND"), p("        tag=ZONE_POSITION value=1"),
        p("    SHOW_ENTITY - Updating Entity=[entityName=UNKNOWN ENTITY [cardType=INVALID] id=5 zone=DECK zonePos=0 cardId= player=1] CardID=EX1_029"),
        p("        tag=CARDTYPE value=MINION"), p("        tag=ZONE value=HAND"), p("        tag=ZONE_POSITION value=2"),
        p("    TAG_CHANGE Entity=[entityName=UNKNOWN ENTITY [cardType=INVALID] id=7 zone=DECK zonePos=0 cardId= player=2] tag=ZONE value=HAND "),
        p("    FULL_ENTITY - Creating ID=20 CardID="),
        p("        tag=ZONE value=HAND"), p("        tag=CONTROLLER value=2"),
        p("BLOCK_END"),
        // ik speel de Leprakabouter, hij gaat dood
        p("BLOCK_START BlockType=PLAY Entity=[entityName=Leprakabouter id=5 zone=HAND zonePos=2 cardId=EX1_029 player=1] EffectCardId= EffectIndex=0 Target=0 SubOption=-1 "),
        p("    TAG_CHANGE Entity=[entityName=Leprakabouter id=5 zone=HAND zonePos=2 cardId=EX1_029 player=1] tag=ZONE value=PLAY "),
        p("BLOCK_END"),
        p("TAG_CHANGE Entity=[entityName=Leprakabouter id=5 zone=PLAY zonePos=1 cardId=EX1_029 player=1] tag=ZONE value=GRAVEYARD "),
        // tegenstander: geheim + betovering op zijn held + schade aan mij
        p("TAG_CHANGE Entity=GameEntity tag=TURN value=2 "),
        p("BLOCK_START BlockType=PLAY Entity=[entityName=UNKNOWN ENTITY [cardType=INVALID] id=8 zone=HAND zonePos=1 cardId= player=2] EffectCardId= EffectIndex=0 Target=0 SubOption=-1 "),
        p("    TAG_CHANGE Entity=UNKNOWN HUMAN PLAYER tag=NUM_CARDS_PLAYED_THIS_TURN value=1 "),
        p("    TAG_CHANGE Entity=8 tag=ZONE value=SECRET "),
        p("    FULL_ENTITY - Creating ID=21 CardID=ENCH_1"),
        p("        tag=ZONE value=PLAY"), p("        tag=CONTROLLER value=2"),
        p("        tag=CARDTYPE value=ENCHANTMENT"), p("        tag=ATTACHED value=11"),
        p("BLOCK_END"),
        p("TAG_CHANGE Entity=[entityName=Jaina id=10 zone=PLAY zonePos=0 cardId=HERO_08 player=1] tag=DAMAGE value=6 "),
        p("TAG_CHANGE Entity=Kees#1234 tag=RESOURCES value=2 "),
        p("TAG_CHANGE Entity=Kees#1234 tag=PLAYSTATE value=WON "),
        // PowerTaskList-regels moeten genegeerd worden
        "D 20:00:01.0000000 PowerTaskList.DebugPrintPower() -     TAG_CHANGE Entity=GameEntity tag=TURN value=99",
    )

    private fun status(): SpelStatus {
        val s = SpelStatus(bron)
        s.zetDeck(mapOf(1 to 2, 2 to 1))  // 2x Vuurbal, 1x Leprakabouter
        log.forEach(s::verwerk)
        return s
    }

    @Test fun herkentJezelf() = assertEquals(1, status().ik)

    @Test fun resterendeKaarten() {
        val rijen = status().eigenResterend().associate { it.naam to it.over }
        assertEquals(mapOf("Leprakabouter" to 0, "Vuurbal" to 1), rijen)
    }

    @Test fun handEnTegenstander() {
        val s = status()
        assertEquals(listOf("Vuurbal"), s.hand(1).map { it.naam })
        val tgst = s.hand(2)
        assertEquals(2, tgst.size)
        assertTrue(tgst.any { it.gemaakt != null })  // De Munt-achtige gemaakte kaart
        assertEquals(1, s.deckGrootte(1))
        assertEquals(0, s.deckGrootte(2))
    }

    @Test fun effectenEnStatistieken() {
        val s = status()
        val e = s.effecten(2)
        assertEquals(listOf("Onbekend geheim"), e.geheimen)
        assertEquals(listOf("Kracht van de Wildernis" to 1), e.betoveringen)
        val st = s.statistieken(1)
        assertEquals("24", st["Leven"])
        assertEquals("1", st["Minions gestorven"])
        assertEquals("2", st["Getrokken"])
        assertEquals("Gewonnen!", s.resultaat)
        assertEquals(1, s.beurt)
        assertEquals(listOf(1 to "Leprakabouter"), s.gespeeldeKaarten(1))
    }

    @Test fun geenProblemenBijKloppendDeck() {
        val s = SpelStatus(bron)
        s.zetDeck(mapOf(1 to 2, 2 to 1), betrouwbaar = true)
        log.forEach(s::verwerk)
        assertEquals(emptyList<Probleem>(), s.controleer())
    }

    @Test fun meldtKaartDieNietInDeckStaat() {
        val s = SpelStatus(bron)
        s.zetDeck(mapOf(1 to 2, 3 to 1), betrouwbaar = true) // Leprakabouter ontbreekt
        log.forEach(s::verwerk)
        val p = s.controleer()
        assertEquals(listOf("te-vaak-EX1_029"), p.map { it.sleutel })
        assertEquals(setOf(5), p[0].entiteiten)
    }

    @Test fun onbetrouwbaarDeckGeeftGeenMeldingen() {
        val s = SpelStatus(bron)
        s.zetDeck(mapOf(3 to 3)) // handmatig geplakt, mogelijk ander deck
        log.forEach(s::verwerk)
        assertEquals(emptyList<Probleem>(), s.controleer())
    }

    @Test fun veranderdeKaartTeltAlsOrigineel() {
        val s = status()
        s.verwerk(p("CHANGE_ENTITY - Updating Entity=[entityName=Vuurbal id=4 zone=HAND zonePos=1 cardId=CS2_029 player=1] CardID=EX1_289"))
        val rijen = s.eigenResterend().associate { it.naam to it.over }
        assertEquals(1, rijen["Vuurbal"])
        assertEquals(listOf("IJsblok"), s.hand(1).map { it.naam })
    }

    @Test fun logFragmentIsAnoniemEnBevatEntiteit() {
        val s = status()
        val tekst = LogFragment.maak(log, setOf(5), s.namen.values)
        assertTrue(tekst.contains("id=5"))
        assertTrue(!tekst.contains("Kees#1234"))
        assertTrue(!tekst.contains("hi=1 lo=2"))
        assertTrue(tekst.contains("Speler"))
        // Het fragment moet zelf weer verwerkt kunnen worden.
        val opnieuw = SpelStatus(bron)
        tekst.lines().forEach(opnieuw::verwerk)
        assertEquals(1, opnieuw.gespeeldeKaarten(1).size)
    }

    @Test fun deckcodeHeenEnTerug() {
        val code = DeckCode.codeer(listOf(7), mapOf(1 to 2, 2 to 1, 3 to 3))
        val geplakt = "### Mijn deck\n# Klasse: Magiër\n#\n$code\n#\n# Om dit deck te gebruiken..."
        val deck = DeckCode.decodeer(DeckCode.zoekCode(geplakt)!!)
        assertEquals(listOf(7), deck.helden)
        assertEquals(mapOf(1 to 2, 2 to 1, 3 to 3), deck.kaarten)
    }
}

package nl.hsoverlay.spel

import nl.hsoverlay.spel.TestKaarten.g
import nl.hsoverlay.spel.TestKaarten.opzet
import nl.hsoverlay.spel.TestKaarten.p
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Karakteriseringstests: leggen gedrag vast dat eerst alleen impliciet werkte.
 *
 * De eerste groep gebruikt alleen de publieke API die vóór de refactor al bestond en geeft op de
 * oude en de nieuwe code hetzelfde resultaat. De groepen "nieuw vastgelegd" beschrijven de bewuste
 * keuzes van de refactor (vaste volgorde, versie alleen bij een echte wijziging).
 */
class KarakteriseringTest {

    private fun spel(regels: List<String>, deck: Map<Int, Int>? = null): SpelStatus {
        val s = SpelStatus(TestKaarten.bron)
        deck?.let { s.zetDeck(it) }
        regels.forEach(s::verwerk)
        return s
    }

    private fun SpelStatus.verwerkAlle(vararg regels: String) = regels.forEach { verwerk(it) }

    // ------------------------------------------------------------ bestaand gedrag

    @Test fun entiteitZonderZoneEnOnbekendeZone() {
        val s = spel(opzet + listOf(
            // 4 krijgt nooit een ZONE in de opzet; 5 begint in een zone die de tracker niet kent.
            p("    FULL_ENTITY - Creating ID=4 CardID=EX1_029"), p("        tag=CONTROLLER value=1"),
            p("    FULL_ENTITY - Creating ID=5 CardID=CS2_029"), p("        tag=CONTROLLER value=1"),
            p("        tag=ZONE value=SETASIDE"),
            p("BLOCK_START BlockType=TRIGGER Entity=GameEntity EffectCardId= EffectIndex=-1 Target=0 SubOption=-1"),
            p("BLOCK_END"),
        ))
        assertEquals(0, s.deckGrootte(1))
        assertEquals(0, s.hand(1).size)

        s.verwerkAlle(
            p("TAG_CHANGE Entity=4 tag=ZONE value=DECK "),  // had nog geen zone: niet "geschud"
            p("TAG_CHANGE Entity=5 tag=ZONE value=DECK "),  // SETASIDE -> DECK: wel "geschud"
        )
        assertEquals(2, s.deckGrootte(1))
        assertEquals("1", s.statistieken(1)["In deck geschud"])
    }

    @Test fun controllerWisseltVanEigenaar() {
        val s = spel(opzet + listOf(
            // ZONE komt vóór CONTROLLER, zoals in echte logs.
            p("    FULL_ENTITY - Creating ID=4 CardID=EX1_029"),
            p("        tag=ZONE value=HAND"), p("        tag=CONTROLLER value=1"), p("        tag=ZONE_POSITION value=1"),
        ))
        assertEquals(listOf("Leprakabouter"), s.hand(1).map { it.naam })
        assertEquals(0, s.hand(2).size)

        s.verwerk(p("TAG_CHANGE Entity=4 tag=CONTROLLER value=2 "))
        assertEquals(0, s.hand(1).size)
        assertEquals(listOf("Leprakabouter"), s.hand(2).map { it.naam })
        assertEquals("0", s.statistieken(1)["Hand"])
        assertEquals("1", s.statistieken(2)["Hand"])
    }

    @Test fun showEntityVultCardIdLaterIn() {
        val s = spel(opzet + listOf(
            p("    FULL_ENTITY - Creating ID=4 CardID="),
            p("        tag=ZONE value=HAND"), p("        tag=CONTROLLER value=2"),
        ))
        assertEquals(listOf(HandKaart(null, 0, null)), s.hand(2))

        s.verwerk(p("SHOW_ENTITY - Updating Entity=[entityName=UNKNOWN ENTITY [cardType=INVALID] id=4 zone=HAND zonePos=1 cardId= player=2] CardID=CS2_029"))
        assertEquals(listOf("Vuurbal"), s.hand(2).map { it.naam })
    }

    @Test fun ongeldigeGetallen() {
        val s = spel(opzet + listOf(
            p("TAG_CHANGE Entity=GameEntity tag=TURN value=3 "),
            p("TAG_CHANGE Entity=11 tag=DAMAGE value=5 "),
        ))
        assertEquals(3, s.turn)
        assertEquals("25", s.statistieken(2)["Leven"])

        s.verwerkAlle(
            p("TAG_CHANGE Entity=11 tag=DAMAGE value=abc "),       // ongeldig getal telt als 0
            p("TAG_CHANGE Entity=GameEntity tag=TURN value=xyz "),  // ongeldige TURN wordt genegeerd
        )
        assertEquals("30", s.statistieken(2)["Leven"])
        assertEquals(3, s.turn)
    }

    @Test fun createGameHalverwegeBegintOpnieuw() {
        val s = spel(opzet + listOf(
            p("    FULL_ENTITY - Creating ID=4 CardID=CS2_029"),
            p("        tag=ZONE value=DECK"), p("        tag=CONTROLLER value=1"),
            p("BLOCK_START BlockType=TRIGGER Entity=GameEntity EffectCardId= EffectIndex=-1 Target=0 SubOption=-1"),
            p("    TAG_CHANGE Entity=4 tag=ZONE value=HAND "),
            p("BLOCK_END"),
            p("TAG_CHANGE Entity=GameEntity tag=TURN value=2 "),
            p("TAG_CHANGE Entity=GameEntity tag=STATE value=COMPLETE "),
            // namen die tussen twee potjes gelogd worden, horen bij het volgende potje
            g("PlayerID=1, PlayerName=Kees#1234"),
            g("PlayerID=2, PlayerName=Piet#5678"),
        ), deck = mapOf(1 to 2))
        assertEquals("1", s.statistieken(1)["Getrokken"])
        assertEquals(2, s.turn)
        assertFalse(s.bezig)
        s.nieuwSpel = false

        s.verwerk(p("CREATE_GAME"))
        assertTrue(s.bezig)
        assertTrue(s.nieuwSpel)
        assertEquals(0, s.turn)
        assertEquals(null, s.ik)
        assertEquals(0, s.hand(1).size)
        assertEquals("0", s.statistieken(1)["Getrokken"])
        assertEquals(emptyList<String>(), s.gebeurtenissen)
        assertEquals(mapOf(1 to "Kees#1234", 2 to "Piet#5678"), s.namen)
        assertEquals(mapOf("CS2_029" to 2), s.deckLijst)  // het deck blijft staan
    }

    @Test fun onbekendeRegelsoortSluitTagLijstAf() {
        val s = spel(opzet + listOf(
            p("    FULL_ENTITY - Creating ID=4 CardID=EX1_029"),
            p("        tag=ZONE value=HAND"), p("        tag=CONTROLLER value=1"),
            p("    META_DATA - Meta=TARGET Data=0 InfoCount=1"),
            p("        tag=CONTROLLER value=2"),  // hoort niet meer bij entiteit 4
        ))
        assertEquals(1, s.hand(1).size)
        assertEquals(0, s.hand(2).size)
    }

    /** Bestaande eigenaardigheid, bewust niet veranderd: zie het refactor-document. */
    @Test fun fullEntityZonderBekendeEntiteitHoudtVorigeVast() {
        val s = spel(opzet + listOf(
            p("    FULL_ENTITY - Creating ID=5 CardID=CS2_029"),
            p("        tag=ZONE value=HAND"), p("        tag=CONTROLLER value=1"),
            p("    FULL_ENTITY - Updating Entity=Niemand CardID=EX1_289"),
            p("        tag=CONTROLLER value=2"),  // komt bij entiteit 5 terecht
        ))
        assertEquals(0, s.hand(1).size)
        assertEquals(listOf("Vuurbal"), s.hand(2).map { it.naam })
    }

    @Test fun zonderSpelerIsAllesLeeg() {
        val s = spel(opzet)
        assertEquals(emptyList<HandKaart>(), s.hand(null))
        assertEquals(0, s.deckGrootte(null))
        assertEquals(Effecten(emptyList(), null, emptyList()), s.effecten(null))
        assertEquals(emptyList<Pair<Int, String>>(), s.gespeeldeKaarten(null))
        assertEquals(
            listOf("Hand" to "0", "Deck" to "0", "Getrokken" to "0", "Spreuken gespeeld" to "0", "Minions gestorven" to "0"),
            s.statistieken(null).toList(),
        )
    }

    // ------------------------------------------------------------ nieuw vastgelegd: volgorde

    @Test fun effectenInVasteVolgorde() {
        val s = spel(opzet + listOf(
            p("    FULL_ENTITY - Creating ID=30 CardID=EX1_554"), p("        tag=ZONE value=SECRET"), p("        tag=CONTROLLER value=2"),
            p("    FULL_ENTITY - Creating ID=31 CardID=EX1_289"), p("        tag=ZONE value=SECRET"), p("        tag=CONTROLLER value=2"),
            p("    FULL_ENTITY - Creating ID=25 CardID="), p("        tag=ZONE value=SECRET"), p("        tag=CONTROLLER value=2"),
            p("    FULL_ENTITY - Creating ID=40 CardID=QUEST_1"), p("        tag=ZONE value=SECRET"), p("        tag=CONTROLLER value=2"),
            p("        tag=QUEST_PROGRESS value=2"), p("        tag=QUEST_PROGRESS_TOTAL value=5"),
            // twee wapens: het wapen met het hoogste entiteit-id telt
            p("    FULL_ENTITY - Creating ID=32 CardID=CS2_106"), p("        tag=ZONE value=PLAY"), p("        tag=CONTROLLER value=2"),
            p("        tag=CARDTYPE value=WEAPON"), p("        tag=ATK value=3"), p("        tag=DURABILITY value=2"),
            p("    FULL_ENTITY - Creating ID=33 CardID=CS2_112"), p("        tag=ZONE value=PLAY"), p("        tag=CONTROLLER value=2"),
            p("        tag=CARDTYPE value=WEAPON"), p("        tag=ATK value=5"), p("        tag=DURABILITY value=2"), p("        tag=DAMAGE value=1"),
            // betoveringen tellen bij wie ze vastzitten, ongeacht wie ze beheert
            p("    FULL_ENTITY - Creating ID=41 CardID=ENCH_1"), p("        tag=ZONE value=PLAY"), p("        tag=CONTROLLER value=1"),
            p("        tag=CARDTYPE value=ENCHANTMENT"), p("        tag=ATTACHED value=11"),
            p("    FULL_ENTITY - Creating ID=42 CardID=ENCH_1"), p("        tag=ZONE value=PLAY"),
            p("        tag=CARDTYPE value=ENCHANTMENT"), p("        tag=ATTACHED value=3"),
            p("    FULL_ENTITY - Creating ID=43 CardID=ENCH_2"), p("        tag=ZONE value=PLAY"), p("        tag=CONTROLLER value=2"),
            p("        tag=CARDTYPE value=ENCHANTMENT"), p("        tag=ATTACHED value=11"),
            p("    FULL_ENTITY - Creating ID=44 CardID="), p("        tag=ZONE value=PLAY"), p("        tag=CONTROLLER value=2"),
            p("        tag=CARDTYPE value=ENCHANTMENT"), p("        tag=ATTACHED value=11"),
            p("    FULL_ENTITY - Creating ID=45 CardID=ENCH_2"), p("        tag=ZONE value=PLAY"), p("        tag=CONTROLLER value=2"),
            p("        tag=CARDTYPE value=ENCHANTMENT"), p("        tag=ATTACHED value=10"),
        ))
        assertEquals(
            Effecten(
                geheimen = listOf("Onbekend geheim", "Slangenval", "IJsblok", "Zoektocht naar Goud (2/5)"),
                wapen = "Arcanietmaaier (5/1)",
                betoveringen = listOf("Kracht van de Wildernis" to 2, "Bevroren" to 1),
            ),
            s.effecten(2),
        )
        assertEquals(Effecten(emptyList(), null, listOf("Bevroren" to 1)), s.effecten(1))
    }

    @Test fun handOpPositieEnDanOpId() {
        val s = spel(opzet + listOf(
            p("    FULL_ENTITY - Creating ID=9 CardID=CS2_029"), p("        tag=ZONE value=HAND"), p("        tag=CONTROLLER value=1"),
            p("    FULL_ENTITY - Creating ID=8 CardID=EX1_029"), p("        tag=ZONE value=HAND"), p("        tag=CONTROLLER value=1"),
            p("    FULL_ENTITY - Creating ID=7 CardID=EX1_289"), p("        tag=ZONE value=HAND"), p("        tag=CONTROLLER value=1"),
            p("        tag=ZONE_POSITION value=1"),
        ))
        // 8 en 9 hebben geen ZONE_POSITION (0) en komen dus eerst, op id; daarna 7 op positie 1.
        assertEquals(listOf("Leprakabouter", "Vuurbal", "IJsblok"), s.hand(1).map { it.naam })
    }

    // ------------------------------------------------------------ nieuw vastgelegd: versie

    @Test fun ruisVerandertVersieNiet() {
        val s = spel(opzet)
        val v = s.versie
        s.verwerkAlle(
            "D 20:00:01.0000000 PowerTaskList.DebugPrintPower() -     TAG_CHANGE Entity=GameEntity tag=TURN value=99",
            "D 20:00:01.0000000 GameState.DebugPrintPowerList() - Count=3",
            "D 20:00:01.0000000 GameState.DebugPrintOptions() - id=3",
            g("BuildNumber=12345"),
            p("TAG_CHANGE Entity=GameEntity tag=NUM_CARDS_PLAYED_THIS_TURN value=1 "),  // onbekende tag
            p("TAG_CHANGE Entity=10 tag=HEALTH value=30 "),                              // zelfde waarde
            p("BLOCK_START BlockType=TRIGGER Entity=GameEntity EffectCardId= EffectIndex=-1 Target=0 SubOption=-1"),
            p("    META_DATA - Meta=TARGET Data=0 InfoCount=1"),
            p("BLOCK_END"),
        )
        assertEquals(v, s.versie)
    }

    @Test fun zichtbareWijzigingVerhoogtVersie() {
        val s = spel(opzet)
        fun verandert(stap: () -> Unit) {
            val v = s.versie
            stap()
            assertNotEquals(v, s.versie)
        }
        verandert { s.verwerk(p("TAG_CHANGE Entity=10 tag=DAMAGE value=3 ")) }
        verandert { s.verwerk(g("PlayerID=2, PlayerName=Piet#5678")) }
        verandert { s.verwerk(p("TAG_CHANGE Entity=GameEntity tag=TURN value=1 ")) }
        verandert { s.zetDeck(mapOf(1 to 2)) }
        verandert { s.verwerk(p("SHOW_ENTITY - Updating Entity=10 CardID=HERO_01")) }
    }
}

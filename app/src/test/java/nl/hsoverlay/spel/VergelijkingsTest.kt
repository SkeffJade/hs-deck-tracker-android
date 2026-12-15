package nl.hsoverlay.spel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/**
 * Vergelijkt de nieuwe [SpelStatus] regel voor regel met de referentie [OudeSpelStatus].
 *
 * Na elke logregel moeten alle publieke resultaten gelijk zijn. Daarnaast wordt het
 * versie-contract gecontroleerd: als [SpelStatus.versie] niet verandert, mag ook niets
 * zichtbaars veranderd zijn (anders zou de overlay een verouderd beeld laten staan).
 *
 * Invoer:
 *  - alle *.log-bestanden in src/test/resources/replay/ (zet daar een geanonimiseerde echte Power.log bij);
 *  - willekeurig gegenereerde logs met een vaste seed, zodat een fout altijd reproduceerbaar is.
 */
class VergelijkingsTest {

    private data class SpelerBeeld(
        val deck: Int,
        val hand: List<HandKaart>,
        val effecten: Effecten,
        val statistieken: List<Pair<String, String>>,
        val gespeeld: List<Pair<Int, String>>,
    )

    private data class Beeld(
        val ik: Int?, val tegenstander: Int?, val turn: Int, val beurt: Int,
        val resultaat: String, val bezig: Boolean, val gameId: Int?, val nieuwSpel: Boolean,
        val namen: Map<Int, String>, val gebeurtenissen: List<String>,
        val deckLijst: Map<String, Int>, val deckNaam: String,
        val resterend: List<DeckRij>,
        val perSpeler: List<SpelerBeeld>,
    )

    /** Ook 0 en 3: daar mag niets anders uitkomen dan vroeger. */
    private val spelers = listOf(null, 0, 1, 2, 3)

    private fun beeld(s: SpelStatus) = Beeld(
        s.ik, s.tegenstander(), s.turn, s.beurt, s.resultaat, s.bezig, s.gameId, s.nieuwSpel,
        s.namen.toMap(), s.gebeurtenissen.toList(), s.deckLijst, s.deckNaam, s.eigenResterend(),
        spelers.map { p ->
            SpelerBeeld(s.deckGrootte(p), s.hand(p), s.effecten(p), s.statistieken(p).toList(), s.gespeeldeKaarten(p))
        },
    )

    private fun beeld(s: OudeSpelStatus) = Beeld(
        s.ik, s.tegenstander(), s.turn, s.beurt, s.resultaat, s.bezig, s.gameId, s.nieuwSpel,
        s.namen.toMap(), s.gebeurtenissen.toList(), s.deckLijst, s.deckNaam, s.eigenResterend(),
        spelers.map { p ->
            SpelerBeeld(s.deckGrootte(p), s.hand(p), s.effecten(p), s.statistieken(p).toList(), s.gespeeldeKaarten(p))
        },
    )

    /** Speelt [regels] af op oud en nieuw; roept [elkeRegel] aan met het nieuwe beeld. */
    private fun vergelijk(naam: String, regels: List<String>, elkeRegel: (Beeld) -> Unit = {}) {
        val nieuw = SpelStatus(TestKaarten.bron)
        val oud = OudeSpelStatus(TestKaarten.bron)
        val deck = mapOf(1 to 2, 2 to 2, 3 to 1, 12 to 2, 13 to 2, 14 to 1)
        nieuw.zetDeck(deck, "Testdeck")
        oud.zetDeck(deck, "Testdeck")

        var vorig = beeld(nieuw)
        var vorigeVersie = nieuw.versie
        for ((i, regel) in regels.withIndex()) {
            nieuw.verwerk(regel)
            oud.verwerk(regel)
            val b = beeld(nieuw)
            assertEquals("$naam, regel ${i + 1}: $regel", beeld(oud), b)
            if (nieuw.versie == vorigeVersie) {
                assertEquals("$naam, regel ${i + 1}: zichtbare wijziging zonder nieuwe versie: $regel", vorig, b)
            }
            assertTrue("$naam, regel ${i + 1}: versie mag niet dalen", nieuw.versie >= vorigeVersie)
            elkeRegel(b)
            vorig = b
            vorigeVersie = nieuw.versie
        }
    }

    private fun replayBestanden(): List<File> {
        val map = javaClass.getResource("/replay") ?: error("map src/test/resources/replay ontbreekt")
        return File(map.toURI()).listFiles { f -> f.name.endsWith(".log") }.orEmpty().sortedBy { it.name }
    }

    @Test fun replayBestandenGevenHetzelfdeResultaat() {
        val bestanden = replayBestanden()
        assertTrue("geen replay-bestanden gevonden", bestanden.isNotEmpty())
        for (f in bestanden) vergelijk(f.name, f.readLines())
    }

    /** Controleert dat de synthetische fixture echt de interessante gevallen raakt. */
    @Test fun synthetischPotjeRaaktAlleGevallen() {
        val gezien = HashSet<String>()
        val regels = replayBestanden().first { it.name == "synthetisch-potje.log" }.readLines()
        vergelijk("synthetisch-potje.log", regels) { b ->
            val mij = b.perSpeler[spelers.indexOf(1)]
            val tgst = b.perSpeler[spelers.indexOf(2)]
            if (b.ik == 1) gezien += "ik bepaald"
            if (tgst.effecten.geheimen.isNotEmpty()) gezien += "geheim"
            if (tgst.effecten.geheimen.any { it.endsWith("(2/6)") }) gezien += "quest"
            if (tgst.effecten.wapen != null) gezien += "wapen"
            if (tgst.effecten.betoveringen.isNotEmpty()) gezien += "betovering tegenstander"
            if (mij.effecten.betoveringen.isNotEmpty()) gezien += "betovering op speler"
            if (mij.statistieken.contains("In deck geschud" to "1")) gezien += "in deck geschud"
            if (mij.statistieken.contains("Minions gestorven" to "1")) gezien += "minion dood"
            if (b.resterend.any { it.extra }) gezien += "extra kaart in deck"
            if (tgst.hand.any { it.gemaakt != null }) gezien += "gemaakte kaart"
            if (tgst.gespeeld.isNotEmpty()) gezien += "tegenstander speelt"
            if (b.resultaat == "Gewonnen!") gezien += "gewonnen"
            if (b.namen[2] == "Tegenstander#5678") gezien += "naam tegenstander"
        }
        val verwacht = setOf(
            "ik bepaald", "geheim", "quest", "wapen", "betovering tegenstander", "betovering op speler",
            "in deck geschud", "minion dood", "extra kaart in deck", "gemaakte kaart", "tegenstander speelt",
            "gewonnen", "naam tegenstander",
        )
        assertEquals(verwacht, gezien)
    }

    @Test fun willekeurigeLogsGevenHetzelfdeResultaat() {
        for (seed in 1..80) vergelijk("seed $seed", WillekeurigLog(Random(seed)).maak(250))
    }
}

/** Maakt logregels die op Power.log lijken, inclusief rommel en randgevallen. */
private class WillekeurigLog(private val rnd: Random) {
    private val uit = ArrayList<String>()
    private val kaarten = TestKaarten.alle.map { it.id } + listOf("ONBEKEND_01", "", "")
    private val namen = listOf("Kees#1234", "Piet#5678", "UNKNOWN HUMAN PLAYER")

    private fun p(s: String) = uit.add("D 20:00:00.0000000 GameState.DebugPrintPower() - " + " ".repeat(rnd.nextInt(0, 9)) + s)
    private fun id() = rnd.nextInt(1, 41)
    private fun kaart() = kaarten.random(rnd)

    private fun verwijzing(): String = when (rnd.nextInt(12)) {
        0 -> "GameEntity"
        1 -> namen.random(rnd)
        2 -> "Onbekend#${rnd.nextInt(3)}"
        3, 4 -> "${id()}"
        else -> "[entityName=${listOf("UNKNOWN ENTITY [cardType=INVALID]", "Vuurbal", "Yeti").random(rnd)} " +
            "id=${id()} zone=${listOf("DECK", "HAND", "PLAY").random(rnd)} zonePos=${rnd.nextInt(5)} cardId= player=${rnd.nextInt(1, 3)}]"
    }

    private fun getal(max: Int) = when (rnd.nextInt(12)) {
        0 -> "abc"
        1 -> "-1"
        else -> "${rnd.nextInt(max + 1)}"
    }

    private fun tag(): Pair<String, String> = when (rnd.nextInt(20)) {
        0, 1, 2, 3, 4 -> "ZONE" to listOf("DECK", "HAND", "PLAY", "SECRET", "GRAVEYARD", "SETASIDE", "REMOVEDFROMGAME").random(rnd)
        5, 6 -> "CONTROLLER" to listOf("1", "2", "1", "2", "0", "3", "x").random(rnd)
        7, 8 -> "CARDTYPE" to listOf("MINION", "SPELL", "WEAPON", "HERO", "HERO_POWER", "ENCHANTMENT", "INVALID", "LOCATION").random(rnd)
        9 -> "TURN" to getal(12)
        10 -> "PLAYSTATE" to listOf("WON", "LOST", "TIED", "PLAYING").random(rnd)
        11 -> "STATE" to listOf("COMPLETE", "RUNNING").random(rnd)
        12 -> listOf("HERO_ENTITY", "ATTACHED").random(rnd) to "${id()}"
        13 -> "NUM_CARDS_PLAYED_THIS_TURN" to getal(5)
        else -> listOf(
            "HEALTH", "DAMAGE", "ARMOR", "ATK", "DURABILITY", "RESOURCES", "RESOURCES_USED",
            "FATIGUE", "CORPSES", "QUEST_PROGRESS", "QUEST_PROGRESS_TOTAL", "ZONE_POSITION",
        ).random(rnd) to getal(10)
    }

    private fun tagRegels() = repeat(rnd.nextInt(0, 5)) { val (t, v) = tag(); p("tag=$t value=$v") }

    private fun opzet() {
        p("CREATE_GAME")
        p("GameEntity EntityID=1")
        p("tag=TURN value=0")
        p("Player EntityID=2 PlayerID=1 GameAccountId=[hi=1 lo=2]")
        p("tag=HERO_ENTITY value=${id()}")
        p("Player EntityID=3 PlayerID=2 GameAccountId=[hi=1 lo=3]")
        p("tag=HERO_ENTITY value=${id()}")
        for (eid in 4..rnd.nextInt(8, 30)) {
            p("FULL_ENTITY - Creating ID=$eid CardID=${kaart()}")
            p("tag=ZONE value=${if (rnd.nextInt(5) == 0) "PLAY" else "DECK"}")
            p("tag=CONTROLLER value=${rnd.nextInt(1, 3)}")
            if (rnd.nextBoolean()) p("tag=CARDTYPE value=${listOf("MINION", "SPELL", "WEAPON", "HERO").random(rnd)}")
        }
    }

    fun maak(stappen: Int): List<String> {
        if (rnd.nextBoolean()) uit.add("D 20:00:00.0000000 GameState.DebugPrintGame() - PlayerID=1, PlayerName=${namen.random(rnd)}")
        opzet()
        repeat(stappen) {
            when (rnd.nextInt(100)) {
                in 0..29 -> {
                    val (t, v) = tag()
                    p("TAG_CHANGE Entity=${verwijzing()} tag=$t value=$v" + listOf("", " ", " DEF CHANGE").random(rnd))
                }
                in 30..41 -> { p("FULL_ENTITY - Creating ID=${id()} CardID=${kaart()}"); tagRegels() }
                in 42..43 -> { p("FULL_ENTITY - Updating Entity=${verwijzing()} CardID=${kaart()}"); tagRegels() }
                in 44..53 -> { p("SHOW_ENTITY - Updating Entity=${verwijzing()} CardID=${kaart()}"); tagRegels() }
                in 54..56 -> { p("CHANGE_ENTITY - Updating Entity=${verwijzing()} CardID=${kaart()}"); tagRegels() }
                in 57..59 -> p("HIDE_ENTITY - Entity=${verwijzing()} tag=ZONE value=${listOf("DECK", "HAND").random(rnd)}")
                in 60..69 -> p(
                    "BLOCK_START BlockType=${listOf("PLAY", "PLAY", "TRIGGER", "POWER", "ATTACK").random(rnd)} " +
                        "Entity=${verwijzing()} EffectCardId= EffectIndex=0 Target=0 SubOption=-1",
                )
                in 70..77 -> p("BLOCK_END")
                in 78..82 -> { val (t, v) = tag(); p("tag=$t value=$v") }
                in 83..84 -> uit.add(
                    "D 20:00:00.0000000 GameState.DebugPrintGame() - PlayerID=${rnd.nextInt(1, 3)}, PlayerName=${namen.random(rnd)}",
                )
                in 85..86 -> p(listOf("GameEntity EntityID=1", "Player EntityID=2 PlayerID=1", "Player EntityID=3 PlayerID=2").random(rnd))
                in 87..96 -> when (rnd.nextInt(6)) {
                    0 -> uit.add("D 20:00:00.0000000 PowerTaskList.DebugPrintPower() -     TAG_CHANGE Entity=GameEntity tag=TURN value=9")
                    1 -> p("META_DATA - Meta=TARGET Data=0 InfoCount=1")
                    2 -> p("SUB_SPELL_START - SpellPrefabGUID=x Source=4 TargetCount=0")
                    3 -> uit.add("D 20:00:00.0000000 GameState.DebugPrintOptions() - id=3")
                    4 -> p("")
                    else -> p("Iets onbekends value=3 tag=ZONE")
                }
                else -> if (rnd.nextInt(3) == 0) opzet() else p("CREATE_GAME")
            }
        }
        return uit
    }
}

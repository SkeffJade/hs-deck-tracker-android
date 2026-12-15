package nl.hsoverlay.spel

import nl.hsoverlay.spel.TestKaarten.p
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Eenvoudige meting, geen echte test: er staan bewust geen tijdsgrenzen in (die zijn flaky).
 * Draait alleen als HS_BENCH gezet is:
 *
 *     HS_BENCH=1 ./gradlew testDebugUnitTest --tests '*SpelStatusBenchmark*' -i
 *
 * Gebruikt alleen publieke functies die ook vóór de refactor bestonden, zodat je dit bestand
 * op een oudere commit kunt zetten om een vergelijkingscijfer te krijgen.
 */
class SpelStatusBenchmark {

    private fun potje(kaartenPerSpeler: Int, beurten: Int): List<String> {
        val r = ArrayList<String>()
        r += p("CREATE_GAME")
        r += p("    GameEntity EntityID=1")
        r += p("    Player EntityID=2 PlayerID=1 GameAccountId=[hi=1 lo=2]")
        r += p("        tag=HERO_ENTITY value=1000")
        r += p("    Player EntityID=3 PlayerID=2 GameAccountId=[hi=1 lo=3]")
        r += p("        tag=HERO_ENTITY value=1001")
        for (speler in 1..2) {
            val held = 999 + speler  // 1000 en 1001, zie HERO_ENTITY hierboven
            r += p("    FULL_ENTITY - Creating ID=$held CardID=HERO_08")
            r += p("        tag=ZONE value=PLAY"); r += p("        tag=CONTROLLER value=$speler")
            r += p("        tag=CARDTYPE value=HERO"); r += p("        tag=HEALTH value=30")
        }
        val kaarten = TestKaarten.alle.filter { it.type == "SPELL" || it.type == "MINION" }.map { it.id }
        var volgende = 4
        val deck = mapOf(1 to ArrayList<Int>(), 2 to ArrayList())
        for (speler in 1..2) repeat(kaartenPerSpeler) {
            r += p("    FULL_ENTITY - Creating ID=$volgende CardID=")
            r += p("        tag=ZONE value=DECK"); r += p("        tag=CONTROLLER value=$speler")
            deck[speler]!!.add(volgende++)
        }
        for (beurt in 1..beurten) {
            val speler = 2 - beurt % 2
            r += p("TAG_CHANGE Entity=GameEntity tag=TURN value=$beurt ")
            val id = deck[speler]!!.removeFirstOrNull() ?: continue
            val kaart = kaarten[beurt % kaarten.size]
            r += p("BLOCK_START BlockType=TRIGGER Entity=GameEntity EffectCardId= EffectIndex=-1 Target=0 SubOption=-1")
            r += p("    SHOW_ENTITY - Updating Entity=[entityName=UNKNOWN ENTITY [cardType=INVALID] id=$id zone=DECK zonePos=0 cardId= player=$speler] CardID=$kaart")
            r += p("        tag=CARDTYPE value=MINION"); r += p("        tag=ZONE value=HAND"); r += p("        tag=ZONE_POSITION value=1")
            r += p("BLOCK_END")
            r += "D 20:00:00.0000000 PowerTaskList.DebugPrintPower() -     TAG_CHANGE Entity=GameEntity tag=TURN value=$beurt"
            r += p("BLOCK_START BlockType=PLAY Entity=[entityName=X id=$id zone=HAND zonePos=1 cardId=$kaart player=$speler] EffectCardId= EffectIndex=0 Target=0 SubOption=-1")
            r += p("    TAG_CHANGE Entity=$id tag=ZONE value=PLAY ")
            r += p("    TAG_CHANGE Entity=${if (speler == 1) 1001 else 1000} tag=DAMAGE value=${beurt % 20} ")
            r += p("    TAG_CHANGE Entity=$id tag=NUM_TURNS_IN_PLAY value=1 ")
            r += p("BLOCK_END")
            r += p("TAG_CHANGE Entity=$id tag=ZONE value=GRAVEYARD ")
        }
        return r
    }

    private inline fun meet(naam: String, herhalingen: Int, werk: () -> Unit) {
        repeat(herhalingen / 5) { werk() }  // opwarmen (JIT)
        val start = System.nanoTime()
        repeat(herhalingen) { werk() }
        val ns = (System.nanoTime() - start) / herhalingen
        println("BENCH %-40s %,10d ns".format(naam, ns))
    }

    @Test fun meten() {
        assumeTrue("zet HS_BENCH=1 om te meten", System.getenv("HS_BENCH") != null)
        val regels = potje(kaartenPerSpeler = 40, beurten = 60)
        println("BENCH ${regels.size} logregels per potje")

        meet("verwerk: heel potje", 300) {
            val s = SpelStatus(TestKaarten.bron)
            regels.forEach(s::verwerk)
        }

        val s = SpelStatus(TestKaarten.bron)
        s.zetDeck(mapOf(1 to 2, 2 to 2, 3 to 2, 12 to 2, 13 to 2, 14 to 2))
        regels.take(regels.size / 2).forEach(s::verwerk)  // halverwege het potje meten
        meet("eigenResterend()", 20_000) { s.eigenResterend() }
        meet("hand(2)", 20_000) { s.hand(2) }
        meet("deckGrootte(1)", 20_000) { s.deckGrootte(1) }
        meet("effecten(2)", 20_000) { s.effecten(2) }
        meet("statistieken(2)", 20_000) { s.statistieken(2) }
        meet("alles voor één verversing", 20_000) {
            s.deckGrootte(1); s.eigenResterend(); s.hand(1)
            s.statistieken(2); s.hand(2); s.gespeeldeKaarten(2)
            s.effecten(1); s.effecten(2); s.statistieken(1)
        }
    }
}

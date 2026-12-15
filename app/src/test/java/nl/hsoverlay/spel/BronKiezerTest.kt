package nl.hsoverlay.spel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BronKiezerTest {

    @Test fun inhalenGaatAltijdViaHetBestand() {
        val k = BronKiezer()
        assertEquals(listOf("a"), k.uitBestand("a", 0))
        assertEquals(emptyList<String>(), k.uitLogcat("x", 0)) // wacht nog
        assertEquals(BronKiezer.Bron.ONBEKEND, k.bron)
    }

    @Test fun bestandWintAlsHetMeteenBijwerkt() {
        val k = BronKiezer(wachttijdMs = 2000)
        k.live(1000)
        assertEquals(emptyList<String>(), k.uitLogcat("L1", 1100))
        assertEquals(listOf("B1"), k.uitBestand("B1", 1300))
        assertEquals(BronKiezer.Bron.BESTAND, k.bron)
        // Logcat telt daarna niet meer mee; niets dubbel.
        assertEquals(emptyList<String>(), k.uitLogcat("L2", 1400))
        assertEquals(emptyList<String>(), k.tik(9000))
    }

    @Test fun logcatWintAlsHetBestandAchterblijft() {
        val k = BronKiezer(wachttijdMs = 2000)
        k.live(1000)
        assertEquals(emptyList<String>(), k.uitLogcat("L1", 1100))
        assertEquals(emptyList<String>(), k.uitLogcat("L2", 2000))
        assertEquals(emptyList<String>(), k.tik(3000))
        // Na de wachttijd: alles wat in de wachtrij stond, in volgorde.
        assertEquals(listOf("L1", "L2"), k.tik(3200))
        assertEquals(BronKiezer.Bron.LOGCAT, k.bron)
        assertEquals(listOf("L3"), k.uitLogcat("L3", 3300))
        // Wat het bestand later alsnog aanlevert, wordt genegeerd.
        assertEquals(emptyList<String>(), k.uitBestand("L1", 5000))
    }

    @Test fun wachttijdTeltPasVanafLive() {
        val k = BronKiezer(wachttijdMs = 2000)
        k.uitLogcat("L1", 0)          // komt binnen tijdens het inhalen
        k.live(10_000)                // inhalen duurde lang
        assertEquals(emptyList<String>(), k.tik(11_000))
        assertEquals(listOf("B"), k.uitBestand("B", 11_500))
        assertEquals(BronKiezer.Bron.BESTAND, k.bron)
    }

    @Test fun legeRegelsKiezenGeenBron() {
        val k = BronKiezer()
        k.live(0)
        assertEquals(emptyList<String>(), k.uitBestand("  ", 10))
        assertEquals(BronKiezer.Bron.ONBEKEND, k.bron)
    }

    @Test fun filtertLogcat() {
        assertTrue(BronKiezer.isSpelRegel("12-15 20:00:00.000 I Unity: GameState.DebugPrintPower() - TAG_CHANGE Entity=GameEntity tag=TURN value=2"))
        assertFalse(BronKiezer.isSpelRegel("PowerTaskList.DebugPrintPower() - TAG_CHANGE Entity=GameEntity tag=TURN value=2"))
        assertFalse(BronKiezer.isSpelRegel("ActivityManager: Start proc 1234"))
    }
}

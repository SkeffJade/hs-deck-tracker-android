package nl.hsoverlay.spel

/**
 * Kiest waar de live regels vandaan komen: uit Power.log of uit logcat.
 *
 * Het bestand wordt altijd eerst helemaal ingelezen ('inhalen'). Daarna kijken we welke bron
 * nieuwe regels het eerst aanlevert. Schrijft Hearthstone het bestand meteen bij, dan winnen we
 * het bestand. Komen regels wel via logcat binnen maar blijft het bestand [wachttijdMs] achter,
 * dan schakelen we over op logcat. Er wordt maar één bron tegelijk verwerkt, zodat niets dubbel telt.
 *
 * Pure Kotlin zonder Android, zodat het getest kan worden. Tijden in milliseconden.
 */
class BronKiezer(private val wachttijdMs: Long = 2000) {
    enum class Bron { ONBEKEND, BESTAND, LOGCAT }

    var bron = Bron.ONBEKEND
        private set
    private var liveSinds = -1L
    private val wachtrij = ArrayDeque<Pair<Long, String>>()

    val isLive get() = liveSinds >= 0

    /** Het bestand is helemaal ingelezen; vanaf nu is alles live. */
    fun live(nu: Long) {
        if (liveSinds < 0) liveSinds = nu
    }

    /** Een regel uit Power.log. Geeft de regels terug die verwerkt moeten worden. */
    fun uitBestand(regel: String, nu: Long): List<String> {
        if (regel.isBlank()) return emptyList()
        if (!isLive) return listOf(regel)
        return when (bron) {
            Bron.BESTAND -> listOf(regel)
            Bron.LOGCAT -> emptyList()
            Bron.ONBEKEND -> {
                bron = Bron.BESTAND
                wachtrij.clear()
                listOf(regel)
            }
        }
    }

    /** Een (al gefilterde) spelregel uit logcat. */
    fun uitLogcat(regel: String, nu: Long): List<String> = when (bron) {
        Bron.LOGCAT -> listOf(regel)
        Bron.BESTAND -> emptyList()
        Bron.ONBEKEND -> {
            wachtrij.addLast(nu to regel)
            tik(nu)
        }
    }

    /** Regelmatig aanroepen: schakelt over op logcat als het bestand te lang achterblijft. */
    fun tik(nu: Long): List<String> {
        if (bron != Bron.ONBEKEND || !isLive || wachtrij.isEmpty()) return emptyList()
        val vanaf = maxOf(liveSinds, wachtrij.first().first)
        if (nu - vanaf < wachttijdMs) return emptyList()
        bron = Bron.LOGCAT
        val uit = wachtrij.map { it.second }
        wachtrij.clear()
        return uit
    }

    companion object {
        /** Is dit een logcat-regel die we nodig hebben? */
        fun isSpelRegel(regel: String) =
            regel.contains("GameState.DebugPrintPower()") || regel.contains("GameState.DebugPrintGame()")
    }
}

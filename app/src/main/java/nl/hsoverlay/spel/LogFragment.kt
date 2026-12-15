package nl.hsoverlay.spel

/**
 * Maakt van de logregels van één potje een fragment voor een foutmelding:
 * klein genoeg voor een GitHub-issue, met alles wat nodig is om de fout na te bootsen,
 * en zonder spelersnamen of account-ID's.
 */
object LogFragment {
    private val ACCOUNT = Regex("""GameAccountId=\[hi=\d+ lo=\d+]""")

    /**
     * @param regels   alle Power.log-regels van het potje (vanaf CREATE_GAME)
     * @param ids      entiteiten waar het probleem over gaat (leeg = laatste regels nemen)
     * @param namen    spelersnamen die vervangen moeten worden
     * @param maxTekens maximale lengte van het resultaat
     */
    fun maak(regels: List<String>, ids: Set<Int>, namen: Collection<String>, maxTekens: Int = 40000): String {
        val gekozen = sortedSetOf<Int>()
        // Begin van het potje: spel- en spelersentiteiten (tot de eerste kaart).
        for ((i, r) in regels.withIndex()) {
            if (r.contains("FULL_ENTITY")) break
            gekozen.add(i)
        }
        if (ids.isNotEmpty()) {
            val patronen = ids.map { Regex("""(?:\bid=|Entity=|ID=)$it\b""") }
            var inBlok = false
            for ((i, r) in regels.withIndex()) {
                val rest = r.substringAfter("DebugPrintPower() - ", "").trimStart()
                if (patronen.any { it.containsMatchIn(r) }) {
                    gekozen.add(i)
                    inBlok = rest.startsWith("FULL_ENTITY") || rest.startsWith("SHOW_ENTITY") || rest.startsWith("CHANGE_ENTITY")
                } else if (inBlok && rest.startsWith("tag=")) {
                    gekozen.add(i)
                } else {
                    inBlok = false
                    // Beurtwissels geven context.
                    if (rest.contains("Entity=GameEntity tag=TURN")) gekozen.add(i)
                }
            }
            for (i in maxOf(0, regels.size - 40) until regels.size) gekozen.add(i)
        } else {
            for (i in maxOf(0, regels.size - 300) until regels.size) gekozen.add(i)
        }

        val uit = ArrayList<String>()
        var vorige = -1
        for (i in gekozen) {
            if (vorige >= 0 && i != vorige + 1) uit.add("... (${i - vorige - 1} regels weggelaten)")
            uit.add(anonimiseer(regels[i], namen))
            vorige = i
        }
        // Te lang? Dan van voren inkorten, maar de kop (eerste 40 regels) houden.
        var tekst = uit.joinToString("\n")
        if (tekst.length > maxTekens) {
            val kop = uit.take(40).joinToString("\n")
            val staart = tekst.takeLast(maxTekens - kop.length - 40)
            tekst = kop + "\n... (ingekort)\n" + staart.substringAfter('\n')
        }
        return tekst
    }

    fun anonimiseer(regel: String, namen: Collection<String>): String {
        var r = ACCOUNT.replace(regel, "GameAccountId=[hi=0 lo=0]")
        namen.filter { it.isNotBlank() }.sortedByDescending { it.length }.forEachIndexed { i, n ->
            r = r.replace(n, "Speler${i + 1}")
        }
        return r
    }
}

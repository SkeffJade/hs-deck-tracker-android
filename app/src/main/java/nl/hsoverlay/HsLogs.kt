package nl.hsoverlay

import android.util.Base64

/** Alles rond Hearthstone's logbestanden op de telefoon. */
object HsLogs {
    const val PAKKET = "com.blizzard.wtcg.hearthstone"
    const val MAP = "/sdcard/Android/data/$PAKKET/files"

    /** Zet het loggen aan dat we nodig hebben. */
    private val LOG_CONFIG = """
        [Power]
        LogLevel=1
        FilePrinting=true
        ConsolePrinting=false
        ScreenPrinting=false
        Verbose=true
        [Decks]
        LogLevel=1
        FilePrinting=true
        ConsolePrinting=false
        ScreenPrinting=false
        Verbose=false
        [LoadingScreen]
        LogLevel=1
        FilePrinting=true
        ConsolePrinting=false
        ScreenPrinting=false
        Verbose=false
    """.trimIndent() + "\n"

    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** Schrijft log.config. Hearthstone moet daarna opnieuw gestart worden. */
    fun schrijfLogConfig(): String {
        val b64 = Base64.encodeToString(LOG_CONFIG.toByteArray(), Base64.NO_WRAP)
        val (code, uit) = Shell.voerUit(
            "[ -d ${q(MAP)} ] || { echo 'Hearthstone-map niet gevonden. Start Hearthstone één keer.'; exit 2; }; " +
                "echo $b64 | base64 -d > ${q("$MAP/log.config")} && echo OK",
        )
        return if (code == 0) "log.config geschreven. Sluit Hearthstone helemaal af en start het opnieuw."
        else "Mislukt: $uit"
    }

    /** Het nieuwste bestand met deze naam (bv. Power.log) onder de Logs-map, of null. */
    fun nieuwste(naam: String): String? {
        val (_, uit) = Shell.voerUit(
            "f=\$(find ${q(MAP)} -name ${q(naam)} -type f 2>/dev/null); [ -n \"\$f\" ] && ls -t \$f 2>/dev/null | head -n 1",
        )
        return uit.lines().firstOrNull { it.startsWith("/") }
    }

    /** Aantal regels dat nu in het bestand staat. */
    fun aantalRegels(pad: String): Long =
        Shell.voerUit("wc -l < ${q(pad)}").second.trim().toLongOrNull() ?: 0L

    /** Volgt een logbestand vanaf het begin (tail -F blijft lezen als het bestand groeit). */
    fun volg(pad: String): Process = Shell.start("tail -n +1 -F ${q(pad)} 2>/dev/null")

    /** Zoekt in Decks.log het deck waarmee je het laatst een potje zocht. Geeft (naam, code) terug. */
    fun laatsteDeck(): Pair<String, String>? {
        val pad = nieuwste("Decks.log") ?: return null
        val (_, uit) = Shell.voerUit("tail -n 300 ${q(pad)}")
        var resultaat: Pair<String, String>? = null
        var zoeken = false
        var naam = ""
        for (regel in uit.lines()) {
            val tekst = regel.substringAfter(" ", regel).substringAfter(" ", regel).trim()
            when {
                regel.contains("Finding Game With Deck") -> { zoeken = true; naam = "" }
                zoeken && tekst.startsWith("###") -> naam = tekst.removePrefix("###").trim()
                zoeken && tekst.startsWith("AA") -> {
                    resultaat = naam to tekst
                    zoeken = false
                }
            }
        }
        return resultaat
    }

    /** Overzicht voor de diagnoseknop. */
    fun diagnose(): String {
        val (_, uit) = Shell.voerUit(
            "ls -la ${q(MAP)} 2>&1; echo; echo '--- logbestanden ---'; find ${q(MAP)} -name '*.log' -type f -exec ls -la {} + 2>&1 | tail -n 20",
        )
        return uit.ifEmpty { "Geen uitvoer" }
    }
}

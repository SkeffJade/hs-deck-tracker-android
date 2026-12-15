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
        ConsolePrinting=true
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

    /**
     * Zorgt dat log.config de juiste inhoud heeft (bijvoorbeeld na een update van de app).
     * Geeft true als hij is aangepast; Hearthstone moet dan opnieuw gestart worden.
     */
    fun zorgVoorLogConfig(): Boolean {
        val (code, huidig) = Shell.voerUit("cat ${q("$MAP/log.config")} 2>/dev/null")
        if (code == 0 && huidig.trim() == LOG_CONFIG.trim()) return false
        if (!schrijfLogConfig().startsWith("log.config geschreven")) return false
        return true
    }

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

    const val MARKER_LIVE = "@@HS_LIVE@@"
    const val MARKER_WEG = "@@HS_WEG@@"

    /**
     * Volgt een logbestand vanaf het begin. Eerst komt de hele inhoud, dan [MARKER_LIVE],
     * daarna alles wat erbij komt.
     *
     * Bewust geen 'tail -f': dat wacht op inotify-meldingen, en die komen op /sdcard vaak
     * niet door als een andere app (Hearthstone) het bestand bijschrijft. Daarom kijken we
     * zelf 4x per seconde of het bestand gegroeid is.
     */
    fun volg(pad: String): Process {
        val script = """
            f=${q(pad)}; pos=0; eerst=1
            while :; do
              size=${'$'}(stat -c %s "${'$'}f" 2>/dev/null) || { printf '%s\n' '$MARKER_WEG'; exit 0; }
              if [ "${'$'}size" -lt "${'$'}pos" ]; then pos=0; fi
              if [ "${'$'}size" -gt "${'$'}pos" ]; then
                tail -c +${'$'}((pos + 1)) "${'$'}f" | head -c ${'$'}((size - pos))
                pos=${'$'}size
              fi
              if [ "${'$'}eerst" = 1 ]; then printf '%s\n' '$MARKER_LIVE'; eerst=0; fi
              sleep 0.25
            done
        """.trimIndent()
        return Shell.start(script)
    }

    /**
     * Volgt logcat vanaf nu (de eerste regel is de laatste oude en moet overgeslagen worden).
     * Hearthstone schrijft met ConsolePrinting=true dezelfde regels naar logcat, en dat komt
     * direct door, ook als het bestand achterloopt.
     */
    fun volgLogcat(): Process = Shell.start("exec logcat -v raw -T 1 2>/dev/null")

    /**
     * Test 30 seconden lang of het logbestand en logcat meelopen. Speel intussen een paar kaarten.
     */
    fun liveTest(): String {
        val pad = nieuwste("Power.log") ?: return "Geen Power.log gevonden. Zet eerst logging aan en herstart Hearthstone."
        val tmp = "/data/local/tmp/hs-overlay-livetest.txt"
        val script = """
            f=${q(pad)}
            stappen=0; groei=0; vorige=${'$'}(stat -c %s "${'$'}f")
            begin=${'$'}vorige
            logcat -v raw -T 1 > $tmp 2>/dev/null &
            lc=${'$'}!
            while [ ${'$'}stappen -lt 30 ]; do
              sleep 1
              nu=${'$'}(stat -c %s "${'$'}f")
              if [ "${'$'}nu" -gt "${'$'}vorige" ]; then groei=${'$'}((groei + 1)); fi
              vorige=${'$'}nu
              stappen=${'$'}((stappen + 1))
            done
            kill ${'$'}lc 2>/dev/null
            echo "bestand=${'$'}((vorige - begin))"
            echo "groeimomenten=${'$'}groei"
            echo "logcat=${'$'}(grep -c 'GameState.DebugPrintPower' $tmp)"
            rm -f $tmp
        """.trimIndent()
        val (_, uit) = Shell.voerUit(script)
        val w = uit.lines().mapNotNull { r -> r.split('=', limit = 2).takeIf { it.size == 2 } }
            .associate { it[0].trim() to (it[1].trim().toLongOrNull() ?: 0L) }
        val bytes = w["bestand"] ?: 0
        val momenten = w["groeimomenten"] ?: 0
        val logcat = w["logcat"] ?: 0
        val oordeel = when {
            bytes == 0L && logcat == 0L ->
                "Er kwam niets binnen. Speelde je tijdens de test? Zo ja: sluit Hearthstone helemaal af en start het opnieuw (nodig na 'Logging aanzetten')."
            logcat > 0 && momenten <= 3 ->
                "Het bestand loopt achter, maar logcat werkt: de overlay gebruikt logcat en loopt live mee."
            momenten > 3 ->
                "Het bestand wordt live bijgewerkt; de overlay loopt mee." +
                    if (logcat == 0L) " (Logcat geeft geen regels; niet nodig.)" else ""
            else ->
                "Het bestand werd maar ${momenten}x bijgewerkt en logcat geeft niets. Hearthstone schrijft het log in brokken; de overlay loopt dan achter."
        }
        return "$oordeel\n\nBestand: $bytes bytes erbij, ${momenten}x gegroeid in 30 s.\nLogcat: $logcat spelregels.\n\n$pad"
    }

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

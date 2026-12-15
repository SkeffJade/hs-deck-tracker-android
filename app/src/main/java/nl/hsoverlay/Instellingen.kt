package nl.hsoverlay

import android.content.Context

/** Kleine wrapper rond SharedPreferences. */
object Instellingen {
    private fun prefs(c: Context) = c.getSharedPreferences("instellingen", Context.MODE_PRIVATE)

    fun deckCode(c: Context): String? = prefs(c).getString("deckcode", null)
    fun deckNaam(c: Context): String = prefs(c).getString("decknaam", "") ?: ""
    fun zetDeck(c: Context, code: String?, naam: String) =
        prefs(c).edit().putString("deckcode", code).putString("decknaam", naam).apply()

    fun autoDeck(c: Context) = prefs(c).getBoolean("autodeck", true)
    fun zetAutoDeck(c: Context, aan: Boolean) = prefs(c).edit().putBoolean("autodeck", aan).apply()

    fun taal(c: Context): String = prefs(c).getString("taal", "nlNL") ?: "nlNL"
    fun zetTaal(c: Context, taal: String) = prefs(c).edit().putString("taal", taal).apply()

    // ---- updates en foutmeldingen ----
    fun githubToken(c: Context): String? = prefs(c).getString("github_token", null)?.takeIf { it.isNotBlank() }
    fun zetGithubToken(c: Context, token: String?) = prefs(c).edit().putString("github_token", token?.trim()).apply()

    fun autoUpdate(c: Context) = prefs(c).getBoolean("auto_update", true)
    fun zetAutoUpdate(c: Context, aan: Boolean) = prefs(c).edit().putBoolean("auto_update", aan).apply()

    fun foutenMelden(c: Context) = prefs(c).getBoolean("fouten_melden", true)
    fun zetFoutenMelden(c: Context, aan: Boolean) = prefs(c).edit().putBoolean("fouten_melden", aan).apply()

    fun laatsteMelding(c: Context): String = prefs(c).getString("laatste_melding", "") ?: ""
    fun zetLaatsteMelding(c: Context, tekst: String) = prefs(c).edit().putString("laatste_melding", tekst).apply()

    fun verwachteVersie(c: Context) = prefs(c).getLong("verwachte_versie", 0)
    fun zetVerwachteVersie(c: Context, v: Long) = prefs(c).edit().putLong("verwachte_versie", v).apply()

    /**
     * Mag deze fout gemeld worden? Elke fout één keer per app-versie, en hooguit
     * [maxPerDag] meldingen per dag (zodat een kapotte versie niet alles volspamt).
     */
    @Synchronized
    fun magMelden(c: Context, sleutel: String, maxPerDag: Int): Boolean {
        val p = prefs(c)
        val versie = runCatching { Updater.versieCode(c) }.getOrDefault(0L)
        val volledig = "$versie|$sleutel"
        val gemeld = p.getStringSet("gemeld", emptySet())!!
        if (volledig in gemeld) return false
        val vandaag = (System.currentTimeMillis() / 86_400_000L).toInt()
        val aantal = if (p.getInt("meld_dag", -1) == vandaag) p.getInt("meld_aantal", 0) else 0
        if (aantal >= maxPerDag) return false
        p.edit()
            .putStringSet("gemeld", (gemeld.filter { it.startsWith("$versie|") } + volledig).toSet())
            .putInt("meld_dag", vandaag)
            .putInt("meld_aantal", aantal + 1)
            .apply()
        return true
    }

    fun vensterX(c: Context) = prefs(c).getInt("x", 20)
    fun vensterY(c: Context) = prefs(c).getInt("y", 120)
    fun zetVenster(c: Context, x: Int, y: Int) = prefs(c).edit().putInt("x", x).putInt("y", y).apply()
}

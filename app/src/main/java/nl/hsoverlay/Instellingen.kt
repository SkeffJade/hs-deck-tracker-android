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

    fun vensterX(c: Context) = prefs(c).getInt("x", 20)
    fun vensterY(c: Context) = prefs(c).getInt("y", 120)
    fun zetVenster(c: Context, x: Int, y: Int) = prefs(c).edit().putInt("x", x).putInt("y", y).apply()
}

package nl.hsoverlay

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import nl.hsoverlay.spel.KaartBron
import nl.hsoverlay.spel.KaartInfo
import java.io.File
import java.net.HttpURLConnection
import java.net.URI

/** Kaartnamen en -kosten van HearthstoneJSON, lokaal gecachet. */
class KaartDB private constructor(
    private val opId: Map<String, KaartInfo>,
    private val opDbf: Map<Int, KaartInfo>,
) : KaartBron {
    override fun opId(id: String) = opId[id]
    override fun opDbf(dbf: Int) = opDbf[dbf]
    val aantal get() = opId.size

    companion object {
        private const val URL_SJABLOON = "https://api.hearthstonejson.com/v1/latest/%s/cards.json"
        private const val MAX_LEEFTIJD_MS = 3L * 24 * 3600 * 1000

        /** Laadt de database; downloadt hem als hij ontbreekt of ouder is dan 3 dagen. Niet op de UI-thread aanroepen. */
        fun laad(ctx: Context, taal: String = "nlNL", log: (String) -> Unit = {}): KaartDB {
            val bestand = File(ctx.filesDir, "cards-$taal.json")
            val verouderd = !bestand.exists() || System.currentTimeMillis() - bestand.lastModified() > MAX_LEEFTIJD_MS
            if (verouderd) {
                try {
                    log("Kaartdata downloaden…")
                    download(String.format(URL_SJABLOON, taal), bestand)
                } catch (e: Exception) {
                    log(if (bestand.exists()) "Download mislukt, oude kaartdata gebruikt" else "Geen kaartdata: ${e.message}")
                }
            }
            if (!bestand.exists()) return KaartDB(emptyMap(), emptyMap())
            return try {
                lees(bestand)
            } catch (e: Exception) {
                bestand.delete()
                log("Kaartdata beschadigd; wordt de volgende keer opnieuw gedownload")
                KaartDB(emptyMap(), emptyMap())
            }
        }

        private fun download(url: String, doel: File) {
            val tijdelijk = File(doel.path + ".tmp")
            val con = URI(url).toURL().openConnection() as HttpURLConnection
            con.connectTimeout = 15000
            con.readTimeout = 60000
            con.instanceFollowRedirects = true
            try {
                if (con.responseCode != 200) throw IllegalStateException("HTTP ${con.responseCode}")
                con.inputStream.use { inp -> tijdelijk.outputStream().use { inp.copyTo(it) } }
            } finally {
                con.disconnect()
            }
            lees(tijdelijk) // controleren of het geldige JSON is
            if (!tijdelijk.renameTo(doel)) throw IllegalStateException("Kan bestand niet opslaan")
        }

        private fun lees(bestand: File): KaartDB {
            val opId = HashMap<String, KaartInfo>(40000)
            val opDbf = HashMap<Int, KaartInfo>(40000)
            JsonReader(bestand.bufferedReader()).use { r ->
                r.beginArray()
                while (r.hasNext()) {
                    var id = ""; var dbf = 0; var naam = ""; var kosten = 0; var type = ""; var zeld = ""
                    r.beginObject()
                    while (r.hasNext()) {
                        val veld = r.nextName()
                        if (r.peek() == JsonToken.NULL) { r.skipValue(); continue }
                        when (veld) {
                            "id" -> id = r.nextString()
                            "dbfId" -> dbf = r.nextInt()
                            "name" -> naam = r.nextString()
                            "cost" -> kosten = r.nextInt()
                            "type" -> type = r.nextString()
                            "rarity" -> zeld = r.nextString()
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                    if (id.isNotEmpty()) {
                        val k = KaartInfo(id, dbf, naam.ifEmpty { id }, kosten, type, zeld)
                        opId[id] = k
                        if (dbf != 0) opDbf[dbf] = k
                    }
                }
                r.endArray()
            }
            return KaartDB(opId, opDbf)
        }
    }
}

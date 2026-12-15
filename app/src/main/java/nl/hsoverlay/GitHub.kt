package nl.hsoverlay

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI

/** Kleine GitHub-API-client voor foutmeldingen en updates. */
object GitHub {
    /** De repository met de broncode, de releases en de foutmeldingen. */
    const val REPO = "SkeffJade/hs-deck-tracker-android"
    private const val API = "https://api.github.com/repos/$REPO"

    class Antwoord(val code: Int, val tekst: String)

    private fun verbind(url: String, token: String?, methode: String = "GET"): HttpURLConnection {
        val con = URI(url).toURL().openConnection() as HttpURLConnection
        con.requestMethod = methode
        con.connectTimeout = 15000
        con.readTimeout = 60000
        con.setRequestProperty("Accept", "application/vnd.github+json")
        con.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        con.setRequestProperty("User-Agent", "hs-overlay-app")
        if (!token.isNullOrBlank()) con.setRequestProperty("Authorization", "Bearer ${token.trim()}")
        return con
    }

    private fun lees(con: HttpURLConnection): Antwoord {
        val code = con.responseCode
        val stroom = if (code in 200..299) con.inputStream else con.errorStream
        val tekst = stroom?.bufferedReader()?.use { it.readText() } ?: ""
        con.disconnect()
        return Antwoord(code, tekst)
    }

    fun maakIssue(token: String, titel: String, tekst: String, labels: List<String>): Antwoord {
        val con = verbind("$API/issues", token, "POST")
        con.doOutput = true
        con.setRequestProperty("Content-Type", "application/json")
        val json = JSONObject().put("title", titel).put("body", tekst).put("labels", JSONArray(labels))
        con.outputStream.use { it.write(json.toString().toByteArray()) }
        return lees(con)
    }

    data class Release(val versieCode: Long, val tag: String, val assetUrl: String, val grootte: Long)

    /** Nieuwste release met een APK, of null. Tags hebben de vorm v<versionCode>. */
    fun nieuwsteRelease(token: String?): Release? {
        val a = lees(verbind("$API/releases/latest", token))
        if (a.code == 404) return null
        if (a.code !in 200..299) throw IllegalStateException("GitHub antwoordt ${a.code}" + if (a.code == 401) " (token ongeldig?)" else "")
        val json = JSONObject(a.tekst)
        val tag = json.getString("tag_name")
        val code = tag.removePrefix("v").toLongOrNull() ?: return null
        val assets = json.getJSONArray("assets")
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            if (asset.getString("name").endsWith(".apk")) {
                return Release(code, tag, asset.getString("url"), asset.getLong("size"))
            }
        }
        return null
    }

    /** Download een release-bestand. GitHub stuurt door naar opslag; daar mag het token niet mee. */
    fun download(assetUrl: String, token: String?, doel: File) {
        var con = verbind(assetUrl, token)
        con.setRequestProperty("Accept", "application/octet-stream")
        con.instanceFollowRedirects = false
        var code = con.responseCode
        if (code in 300..399) {
            val volgende = con.getHeaderField("Location") ?: throw IllegalStateException("Doorverwijzing zonder adres")
            con.disconnect()
            con = URI(volgende).toURL().openConnection() as HttpURLConnection
            con.connectTimeout = 15000
            con.readTimeout = 120000
            code = con.responseCode
        }
        if (code !in 200..299) throw IllegalStateException("Download mislukt: HTTP $code")
        val tijdelijk = File(doel.path + ".tmp")
        con.inputStream.use { inp -> tijdelijk.outputStream().use { inp.copyTo(it) } }
        con.disconnect()
        if (!tijdelijk.renameTo(doel)) throw IllegalStateException("Kan update niet opslaan")
    }

    fun token(ctx: Context): String? = Instellingen.githubToken(ctx)
}

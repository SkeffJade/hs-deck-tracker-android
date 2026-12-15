package nl.hsoverlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.net.URLEncoder
import kotlin.concurrent.thread

/**
 * Meldt fouten als GitHub-issue met het label 'auto-fout'. Een GitHub Action laat
 * Claude de fout dan repareren, testen en een nieuwe versie uitbrengen.
 *
 * Met een GitHub-token gaat dat vanzelf; zonder token krijg je een melding waarmee
 * je de (al ingevulde) foutmelding in je browser verstuurt.
 */
object FoutMelder {
    const val LABEL = "auto-fout"
    private const val KANAAL = "fouten"
    private const val MAX_PER_DAG = 5
    private const val TAG = "FoutMelder"

    enum class Soort(val omschrijving: String) {
        CRASH("App gecrasht"),
        PARSER("Fout bij het lezen van Power.log"),
        INCONSISTENTIE("Bijgehouden status klopt niet"),
    }

    class Fout(
        val soort: Soort,
        /** Korte, stabiele omschrijving; samen met de soort bepaalt dit of hij al gemeld is. */
        val sleutel: String,
        val titel: String,
        val beschrijving: String,
        val stacktrace: String? = null,
        val logFragment: String? = null,
        val deckCode: String? = null,
    )

    fun stack(t: Throwable): String = StringWriter().also { t.printStackTrace(PrintWriter(it)) }.toString()

    /** Unieke sleutel van een exception: type plus de eerste regel uit onze eigen code. */
    fun sleutelVan(t: Throwable): String {
        val eigen = t.stackTrace.firstOrNull { it.className.startsWith("nl.hsoverlay") }
        return t.javaClass.simpleName + "@" + (eigen?.let { "${it.fileName}:${it.lineNumber}" } ?: "?")
    }

    // ----------------------------------------------------------------- crashes
    private fun crashBestand(ctx: Context) = File(ctx.filesDir, "crash.txt")

    /** Wordt vanuit de crash-handler aangeroepen: alleen snel wegschrijven. */
    fun bewaarCrash(ctx: Context, t: Throwable) {
        runCatching { crashBestand(ctx).writeText(sleutelVan(t) + "\n" + stack(t)) }
    }

    /** Meldt een crash van de vorige keer (als die er is). */
    fun meldOpgeslagenCrash(ctx: Context) {
        val f = crashBestand(ctx)
        if (!f.exists()) return
        val inhoud = runCatching { f.readText() }.getOrNull()
        f.delete()
        if (inhoud.isNullOrBlank()) return
        val sleutel = inhoud.substringBefore('\n')
        val stack = inhoud.substringAfter('\n')
        meld(ctx, Fout(
            Soort.CRASH, sleutel, "Crash: ${stack.lineSequence().firstOrNull()?.take(80) ?: sleutel}",
            "De app is gecrasht.", stacktrace = stack, deckCode = Instellingen.deckCode(ctx),
        ))
    }

    // ----------------------------------------------------------------- melden
    fun meld(ctx: Context, fout: Fout) {
        if (!Instellingen.foutenMelden(ctx)) return
        val volledigeSleutel = "${fout.soort.name}:${fout.sleutel}"
        if (!Instellingen.magMelden(ctx, volledigeSleutel, MAX_PER_DAG)) return
        val titel = "[auto] ${fout.titel}".take(200)
        val tekst = maakTekst(ctx, fout, volledigeSleutel)
        val token = GitHub.token(ctx)
        thread(name = "fout-melden") {
            var gelukt = false
            if (!token.isNullOrBlank()) {
                try {
                    val a = GitHub.maakIssue(token, titel, tekst, listOf(LABEL))
                    gelukt = a.code in 200..299
                    if (!gelukt) Log.w(TAG, "Issue maken mislukt: ${a.code} ${a.tekst.take(200)}")
                } catch (e: Exception) {
                    Log.w(TAG, "Issue maken mislukt", e)
                }
            }
            if (gelukt) {
                Instellingen.zetLaatsteMelding(ctx, "Automatisch gemeld: ${fout.titel}")
            } else {
                Instellingen.zetLaatsteMelding(ctx, "Wacht op versturen: ${fout.titel}")
                toonMeldingMetLink(ctx, titel, tekst)
            }
        }
    }

    private fun maakTekst(ctx: Context, f: Fout, sleutel: String): String = buildString {
        appendLine("Automatisch gemelde fout uit de app.")
        appendLine()
        appendLine("- **Soort:** ${f.soort.omschrijving}")
        appendLine("- **App-versie:** ${Updater.versieNaam(ctx)} (${Updater.versieCode(ctx)})")
        appendLine("- **Android:** ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine()
        appendLine("### Beschrijving")
        appendLine(f.beschrijving)
        f.deckCode?.let { appendLine(); appendLine("### Deckcode"); appendLine("`$it`") }
        f.stacktrace?.let {
            appendLine(); appendLine("### Stacktrace")
            appendLine("```"); appendLine(it.take(8000)); appendLine("```")
        }
        f.logFragment?.let {
            appendLine(); appendLine("### Log-fragment (Power.log, geanonimiseerd)")
            appendLine("```"); appendLine(it); appendLine("```")
        }
        appendLine()
        appendLine("<!-- sleutel: $sleutel -->")
    }

    /** Zonder token: melding die een ingevuld GitHub-formulier opent. */
    private fun toonMeldingMetLink(ctx: Context, titel: String, tekst: String) {
        // Een URL mag niet te lang zijn; het log-fragment wordt zo nodig ingekort.
        val ingekort = if (tekst.length > 5500) tekst.take(5500) + "\n```\n(ingekort)" else tekst
        val url = "https://github.com/${GitHub.REPO}/issues/new?labels=$LABEL" +
            "&title=" + URLEncoder.encode(titel, "UTF-8") + "&body=" + URLEncoder.encode(ingekort, "UTF-8")
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(KANAAL, "Foutmeldingen", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(
            ctx, titel.hashCode(), Intent(Intent.ACTION_VIEW, Uri.parse(url)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(ctx, KANAAL)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Fout gevonden in de deck-tracker")
            .setContentText("Tik om hem te melden, dan wordt hij automatisch gerepareerd")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(titel.hashCode(), n) }
    }
}

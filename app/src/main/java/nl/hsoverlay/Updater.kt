package nl.hsoverlay

import android.content.Context
import android.os.Build
import java.io.File

/**
 * Zoekt op GitHub naar een nieuwere versie en installeert die via Shizuku
 * (pm install), zodat er niets bevestigd hoeft te worden.
 */
object Updater {
    private const val TMP_APK = "/data/local/tmp/hs-overlay-update.apk"
    const val UPDATE_LOG = "/data/local/tmp/hs-overlay-update.log"

    fun versieCode(ctx: Context): Long {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    }

    fun versieNaam(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"

    /** Geeft de nieuwere release terug, of null als je al de nieuwste hebt. */
    fun zoekUpdate(ctx: Context): GitHub.Release? {
        val r = GitHub.nieuwsteRelease(GitHub.token(ctx)) ?: return null
        return if (r.versieCode > versieCode(ctx)) r else null
    }

    /**
     * Downloadt en installeert. De app wordt daarbij afgesloten; als de overlay aan stond
     * wordt die na de installatie weer gestart.
     */
    fun installeer(ctx: Context, r: GitHub.Release, overlayHerstarten: Boolean): String {
        check(Shell.heeftToestemming()) { "Shizuku is nodig om te installeren" }
        val map = ctx.getExternalFilesDir(null) ?: throw IllegalStateException("Geen opslag beschikbaar")
        val apk = File(map, "update.apk")
        apk.delete()
        GitHub.download(r.assetUrl, GitHub.token(ctx), apk)
        if (apk.length() != r.grootte) throw IllegalStateException("Download onvolledig")
        Instellingen.zetVerwachteVersie(ctx, r.versieCode)

        val pakket = ctx.packageName
        val herstart = if (overlayHerstarten) "; am start-foreground-service -n $pakket/.OverlayService" else ""
        // Los van de app laten draaien (setsid), want pm install sluit de app af.
        val script = "sleep 1; cp '${apk.absolutePath}' $TMP_APK && pm install -r -t $TMP_APK > $UPDATE_LOG 2>&1; " +
            "rm -f $TMP_APK$herstart"
        Shell.start("setsid sh -c \"$script\" </dev/null >/dev/null 2>&1 &").waitFor()
        return "Versie ${r.tag} wordt geïnstalleerd…"
    }

    /** Na een herstart: is de verwachte update gelukt? Geeft een bericht of null. */
    fun resultaatVorigeUpdate(ctx: Context): String? {
        val verwacht = Instellingen.verwachteVersie(ctx)
        if (verwacht <= 0) return null
        Instellingen.zetVerwachteVersie(ctx, 0)
        if (versieCode(ctx) >= verwacht) return "Bijgewerkt naar versie ${versieNaam(ctx)}"
        val log = runCatching { Shell.voerUit("cat $UPDATE_LOG").second }.getOrDefault("")
        return "Update mislukt" + if (log.isNotBlank()) ": ${log.take(300)}" else ""
    }
}

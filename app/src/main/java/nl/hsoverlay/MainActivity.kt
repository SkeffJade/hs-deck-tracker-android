package nl.hsoverlay

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import nl.hsoverlay.spel.DeckCode
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread

/** Instelscherm: stap voor stap alles klaarzetten en de overlay starten. */
class MainActivity : Activity() {

    private lateinit var shizukuStatus: TextView
    private lateinit var overlayStatus: TextView
    private lateinit var deckStatus: TextView
    private lateinit var deckInvoer: EditText
    private lateinit var startKnop: Button

    private val binderListener = Shizuku.OnBinderReceivedListener { runOnUiThread { ververs() } }
    private val toestemmingListener = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { ververs() } }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val kolom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(16f), dp(16f), dp(32f))
        }
        setContentView(ScrollView(this).apply { addView(kolom) })

        fun kop(t: String) = kolom.addView(TextView(this).apply {
            text = t; setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f); typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(18f), 0, dp(4f))
        })
        fun uitleg(t: String) = TextView(this).apply { text = t }.also { kolom.addView(it) }
        fun knop(t: String, actie: () -> Unit) = Button(this).apply {
            text = t; isAllCaps = false; setOnClickListener { actie() }
        }.also { kolom.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }

        kolom.addView(TextView(this).apply {
            text = "Deck-tracker overlay"; setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f); typeface = Typeface.DEFAULT_BOLD
        })

        kop("1. Shizuku")
        uitleg("Nodig om Hearthstone's logbestanden te lezen. Installeer Shizuku, start het via 'Draadloze foutopsporing' (staat uitgelegd in Shizuku zelf) en geef deze app toestemming. Na een herstart van je telefoon moet je Shizuku opnieuw starten.")
        shizukuStatus = uitleg("")
        knop("Shizuku installeren (Play Store)") {
            open("market://details?id=moe.shizuku.privileged.api", "https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api")
        }
        knop("Toestemming geven") {
            if (!Shell.draait()) toast("Start eerst Shizuku") else Shell.vraagToestemming()
        }

        kop("2. Logging aanzetten")
        uitleg("Schrijft log.config in de map van Hearthstone. Eén keer nodig. Start Hearthstone daarna helemaal opnieuw.")
        knop("Logging aanzetten") { opAchtergrond { HsLogs.schrijfLogConfig() } }
        knop("Diagnose: logbestanden tonen") { opAchtergrond { HsLogs.diagnose() } }

        kop("3. Weergeven over andere apps")
        overlayStatus = uitleg("")
        knop("Toestemming instellen") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }

        kop("4. Je deck")
        uitleg("Kopieer in Hearthstone je deck ('Deck kopiëren') en plak het hier. Of laat de app het deck automatisch herkennen zodra je een potje zoekt.")
        deckStatus = uitleg("")
        deckInvoer = EditText(this).apply {
            hint = "Plak hier je deckcode"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 2
        }
        kolom.addView(deckInvoer)
        knop("Plakken uit klembord") {
            val clip = getSystemService(ClipboardManager::class.java).primaryClip
            deckInvoer.setText(clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString() ?: "")
        }
        knop("Deck opslaan") { slaDeckOp() }
        kolom.addView(CheckBox(this).apply {
            text = "Deck automatisch herkennen (Decks.log)"
            isChecked = Instellingen.autoDeck(this@MainActivity)
            setOnCheckedChangeListener { _, aan -> Instellingen.zetAutoDeck(this@MainActivity, aan) }
        })
        kolom.addView(CheckBox(this).apply {
            text = "Engelse kaartnamen"
            isChecked = Instellingen.taal(this@MainActivity) == "enUS"
            setOnCheckedChangeListener { _, aan -> Instellingen.zetTaal(this@MainActivity, if (aan) "enUS" else "nlNL") }
        })

        kop("5. Overlay")
        startKnop = knop("Overlay starten") {
            if (OverlayService.actief) OverlayService.stop(this) else startOverlay()
            kolom.postDelayed({ ververs() }, 300)
        }
        uitleg("Tip: sleep het venster aan de titel. Tik op de titel om het in te klappen.")

        Shizuku.addBinderReceivedListenerSticky(binderListener)
        Shizuku.addRequestPermissionResultListener(toestemmingListener)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        ververs()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderListener)
        Shizuku.removeRequestPermissionResultListener(toestemmingListener)
        super.onDestroy()
    }

    private fun ververs() {
        val ok = Shell.heeftToestemming()
        shizukuStatus.text = (if (ok) "✅ " else "❌ ") + Shell.status()
        val overlayOk = Settings.canDrawOverlays(this)
        overlayStatus.text = if (overlayOk) "✅ Toegestaan" else "❌ Nog niet toegestaan"
        val code = Instellingen.deckCode(this)
        deckStatus.text = if (code == null) "Nog geen deck opgeslagen" else
            "Opgeslagen: ${Instellingen.deckNaam(this).ifEmpty { "deck" }} (${runCatching { DeckCode.decodeer(code).kaarten.values.sum() }.getOrDefault(0)} kaarten)"
        startKnop.text = if (OverlayService.actief) "Overlay stoppen" else "Overlay starten"
    }

    private fun slaDeckOp() {
        val tekst = deckInvoer.text.toString()
        val code = DeckCode.zoekCode(tekst)
        if (code == null) { toast("Geen geldige deckcode gevonden"); return }
        val deck = runCatching { DeckCode.decodeer(code) }.getOrElse { toast("Ongeldige deckcode: ${it.message}"); return }
        val naam = tekst.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("###") }?.removePrefix("###")?.trim() ?: ""
        Instellingen.zetDeck(this, code, naam)
        toast("Deck opgeslagen (${deck.kaarten.values.sum()} kaarten)")
        if (OverlayService.actief) toast("Herstart de overlay om het nieuwe deck te laden")
        ververs()
    }

    private fun startOverlay() {
        when {
            !Settings.canDrawOverlays(this) -> toast("Geef eerst toestemming voor 'Weergeven over andere apps' (stap 3)")
            !Shell.heeftToestemming() -> toast("Shizuku is nog niet klaar (stap 1)")
            else -> OverlayService.start(this)
        }
    }

    private fun opAchtergrond(werk: () -> String) {
        if (!Shell.heeftToestemming()) { toast("Shizuku is nog niet klaar (stap 1)"); return }
        thread {
            val uit = runCatching(werk).getOrElse { "Fout: ${it.message}" }
            runOnUiThread {
                AlertDialog.Builder(this).setMessage(uit).setPositiveButton("OK", null).show()
            }
        }
    }

    private fun open(vararg urls: String) {
        for (u in urls) {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))); return } catch (_: Exception) { }
        }
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
}

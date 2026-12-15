package nl.hsoverlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import nl.hsoverlay.spel.BronKiezer
import nl.hsoverlay.spel.DeckCode
import nl.hsoverlay.spel.LogFragment
import nl.hsoverlay.spel.SpelStatus
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Leest Hearthstone's Power.log (via Shizuku) en toont een zwevend venster boven het spel.
 */
class OverlayService : Service() {

    companion object {
        private const val KANAAL = "overlay"
        private const val ACTIE_STOP = "nl.hsoverlay.STOP"
        @Volatile var actief = false
            private set

        fun start(ctx: Context) {
            val i = Intent(ctx, OverlayService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, OverlayService::class.java))
        }
    }

    private enum class Tab(val label: String) { DECK("Deck"), TGST("Tegenst."), EFFECT("Effecten") }

    private val hoofd = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var spel: SpelStatus? = null
    @Volatile private var melding = "Opstarten…"
    @Volatile private var bezig = true

    private lateinit var wm: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var wortel: LinearLayout
    private lateinit var tabsRij: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var lijst: LinearLayout
    private lateinit var statusRegel: TextView
    private val tabKnoppen = HashMap<Tab, TextView>()
    private var tab = Tab.DECK
    private var ingeklapt = false
    private val verversingGepland = AtomicBoolean(false)
    private var laatstGetoond = -1L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTIE_STOP) stopSelf()
        return START_NOT_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        actief = true
        startVoorgrond()
        maakVenster()
        thread(name = "hs-log-lezer", isDaemon = true) { leesLus() }
        thread(name = "updates", isDaemon = true) { updateLus() }
    }

    override fun onDestroy() {
        actief = false
        bezig = false
        hoofd.removeCallbacksAndMessages(null)
        if (::wortel.isInitialized) runCatching { wm.removeView(wortel) }
        super.onDestroy()
    }

    // ------------------------------------------------------------------ melding
    private fun startVoorgrond() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(KANAAL, "Overlay", NotificationManager.IMPORTANCE_LOW))
        val stopIntent = PendingIntent.getService(
            this, 0, Intent(this, OverlayService::class.java).setAction(ACTIE_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val openIntent = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, KANAAL)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Deck-tracker actief")
            .setContentText("Tik om de instellingen te openen")
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "Stoppen", stopIntent).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
    }

    // ------------------------------------------------------------------ log lezen
    /** Eén regel uit een van de twee bronnen, of een signaal. */
    private class Invoer(val tekst: String, val vanLogcat: Boolean)
    private val LIVE = Invoer("", false)
    private val EINDE_BESTAND = Invoer("", false)
    private val EINDE_LOGCAT = Invoer("", true)

    @Volatile private var bronTekst = ""

    private fun leesLus() {
        val db = KaartDB.laad(this, Instellingen.taal(this)) { zetMelding(it) }
        if (db.aantal == 0) zetMelding("Geen kaartnamen (geen internet?); kaart-ID's worden getoond")
        var logConfigGecontroleerd = false
        while (bezig) {
            val processen = ArrayList<Process>()
            val lezers = ArrayList<Thread>()
            try {
                if (!Shell.heeftToestemming()) {
                    zetMelding(Shell.status() + ". Open de app.")
                    Thread.sleep(3000); continue
                }
                if (!logConfigGecontroleerd) {
                    logConfigGecontroleerd = true
                    if (runCatching { HsLogs.zorgVoorLogConfig() }.getOrDefault(false)) {
                        zetMelding("Logging bijgewerkt: sluit Hearthstone helemaal af en start het opnieuw")
                        Thread.sleep(4000)
                    }
                }
                val pad = HsLogs.nieuwste("Power.log")
                if (pad == null) {
                    zetMelding("Geen Power.log. Zet logging aan in de app en herstart Hearthstone.")
                    Thread.sleep(5000); continue
                }
                spelRegels.clear()
                gecontroleerd = true
                val nieuw = SpelStatus(db)
                laadOpgeslagenDeck(nieuw)
                synchronized(lock) { spel = nieuw }
                zetMelding("Inlezen: ${pad.substringAfter("/files/")}")

                val wachtrij = LinkedBlockingQueue<Invoer>()
                val bestand = HsLogs.volg(pad).also { processen.add(it) }
                lezers.add(thread(isDaemon = true, name = "lees-bestand") { leesBestand(bestand, wachtrij) })
                val logcat = runCatching { HsLogs.volgLogcat() }.getOrNull()?.also { processen.add(it) }
                if (logcat != null) lezers.add(thread(isDaemon = true, name = "lees-logcat") { leesLogcat(logcat, wachtrij) })
                // Begint Hearthstone een nieuw logbestand (nieuwe sessie), dan opnieuw beginnen.
                lezers.add(thread(isDaemon = true, name = "nieuw-bestand") {
                    try {
                        while (bezig && bestand.isAlive) {
                            Thread.sleep(15000)
                            if (HsLogs.nieuwste("Power.log") != pad) { wachtrij.put(EINDE_BESTAND); break }
                        }
                    } catch (_: Exception) { }
                })

                val kiezer = BronKiezer()
                bronTekst = ""
                var live = false
                while (bezig) {
                    val invoer = wachtrij.poll(500, TimeUnit.MILLISECONDS)
                    val nu = System.currentTimeMillis()
                    val regels: List<String> = when {
                        invoer == null -> kiezer.tik(nu)
                        invoer === LIVE -> { kiezer.live(nu); live = true; zetMelding("Wacht op het volgende potje of de volgende zet"); emptyList() }
                        invoer === EINDE_BESTAND -> if (kiezer.bron == BronKiezer.Bron.LOGCAT) emptyList() else break
                        invoer === EINDE_LOGCAT -> if (kiezer.bron == BronKiezer.Bron.LOGCAT) break else emptyList()
                        invoer.vanLogcat -> kiezer.uitLogcat(invoer.tekst, nu)
                        else -> kiezer.uitBestand(invoer.tekst, nu)
                    }
                    if (live && bronTekst.isEmpty() && kiezer.bron != BronKiezer.Bron.ONBEKEND) {
                        if (kiezer.bron == BronKiezer.Bron.BESTAND) {
                            bronTekst = "Live via logbestand"
                            logcat?.destroy()
                        } else {
                            bronTekst = "Live via logcat (logbestand liep achter)"
                            bestand.destroy()
                            // Het lopende potje kan een gat hebben; niet als fout melden.
                            gecontroleerd = true
                        }
                        zetMelding(bronTekst)
                    }
                    for (regel in regels) verwerkRegel(nieuw, regel, live)
                }
            } catch (e: InterruptedException) {
                return
            } catch (e: Exception) {
                zetMelding("Fout: ${e.message}")
                try { Thread.sleep(3000) } catch (_: InterruptedException) { return }
            } finally {
                processen.forEach { it.destroy() }
                lezers.forEach { it.interrupt() }
            }
        }
    }

    /** Leest de uitvoer van [HsLogs.volg]; houdt rekening met een regel die over de markering heen loopt. */
    private fun leesBestand(p: Process, wachtrij: LinkedBlockingQueue<Invoer>) {
        try {
            var rest = ""
            p.inputStream.bufferedReader().useLines { regels ->
                for (r in regels) {
                    when {
                        r.endsWith(HsLogs.MARKER_LIVE) -> { rest += r.removeSuffix(HsLogs.MARKER_LIVE); wachtrij.put(LIVE) }
                        r.endsWith(HsLogs.MARKER_WEG) -> break
                        else -> { wachtrij.put(Invoer(rest + r, false)); rest = "" }
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            wachtrij.put(EINDE_BESTAND)
        }
    }

    private fun leesLogcat(p: Process, wachtrij: LinkedBlockingQueue<Invoer>) {
        try {
            var eerste = true
            p.inputStream.bufferedReader().useLines { regels ->
                for (r in regels) {
                    if (eerste) { eerste = false; continue } // oude regel van 'logcat -T 1'
                    if (BronKiezer.isSpelRegel(r)) wachtrij.put(Invoer(r, true))
                }
            }
        } catch (_: Exception) {
        } finally {
            wachtrij.put(EINDE_LOGCAT)
        }
    }

    private fun verwerkRegel(s: SpelStatus, regel: String, live: Boolean) {
        val isSpelRegel = regel.contains("GameState.")
        if (isSpelRegel && regel.trimEnd().endsWith("CREATE_GAME")) {
            if (!gecontroleerd) controleerSpel(s, live)
            spelRegels.clear()
            gecontroleerd = false
        }
        if (isSpelRegel) {
            spelRegels.add(regel)
            if (spelRegels.size > 30000) spelRegels.subList(0, 5000).clear()
        }
        var nieuwSpel = false
        try {
            synchronized(lock) {
                s.verwerk(regel)
                if (s.nieuwSpel) { s.nieuwSpel = false; nieuwSpel = true }
            }
        } catch (e: Exception) {
            meldParserFout(s, e, regel)
        }
        if (nieuwSpel) herkenDeck(s)
        if (!gecontroleerd && !s.bezig && s.turn > 0) controleerSpel(s, live)
        vraagVerversing()
    }

    private fun laadOpgeslagenDeck(s: SpelStatus) {
        val code = Instellingen.deckCode(this) ?: return
        runCatching { s.zetDeck(DeckCode.decodeer(code).kaarten, Instellingen.deckNaam(this)) }
            .onSuccess { huidigeDeckCode = code }
    }

    /** Bij een nieuw potje: deck uit Decks.log halen (als dat aan staat). */
    private fun herkenDeck(s: SpelStatus) {
        if (!Instellingen.autoDeck(this)) return
        val gevonden = runCatching { HsLogs.laatsteDeck() }.getOrNull() ?: return
        val deck = runCatching { DeckCode.decodeer(gevonden.second) }.getOrNull() ?: return
        synchronized(lock) { s.zetDeck(deck.kaarten, gevonden.first, betrouwbaar = true) }
        huidigeDeckCode = gevonden.second
    }

    // ------------------------------------------------------------------ fouten
    /** Alleen gebruikt op de lezer-thread. */
    private val spelRegels = ArrayList<String>()
    private var gecontroleerd = true
    @Volatile private var huidigeDeckCode: String? = null

    /** Einde van een potje: klopt alles wat we hebben bijgehouden? */
    private fun controleerSpel(s: SpelStatus, live: Boolean) {
        gecontroleerd = true
        if (!live) return
        val (problemen, namen) = synchronized(lock) {
            runCatching { s.controleer() }.getOrElse { e -> meldParserFout(s, e, "(controle)"); emptyList() } to s.namen.values.toList()
        }
        for (p in problemen) {
            FoutMelder.meld(this, FoutMelder.Fout(
                FoutMelder.Soort.INCONSISTENTIE, p.sleutel, p.titel,
                p.beschrijving + "\n\nDeck: ${s.deckNaam.ifEmpty { "(geen naam)" }}, uit Decks.log: ${s.deckBetrouwbaar}",
                logFragment = LogFragment.maak(spelRegels, p.entiteiten, namen),
                deckCode = huidigeDeckCode,
            ))
        }
    }

    private fun meldParserFout(s: SpelStatus, e: Throwable, regel: String) {
        val namen = synchronized(lock) { s.namen.values.toList() }
        FoutMelder.meld(this, FoutMelder.Fout(
            FoutMelder.Soort.PARSER, FoutMelder.sleutelVan(e),
            "Parserfout: ${e.javaClass.simpleName}" + (e.message?.let { ": ${it.take(60)}" } ?: ""),
            "Exception bij het verwerken van deze regel:\n\n```\n${LogFragment.anonimiseer(regel, namen)}\n```",
            stacktrace = FoutMelder.stack(e),
            logFragment = LogFragment.maak(spelRegels, emptySet(), namen),
            deckCode = huidigeDeckCode,
        ))
    }

    // ------------------------------------------------------------------ updates
    /** Zoekt elk half uur naar een nieuwe versie en installeert die tussen potjes door. */
    private fun updateLus() {
        try {
            Thread.sleep(5_000)
            Updater.resultaatVorigeUpdate(this)?.let { zetMelding(it) }
            Thread.sleep(15_000)
            var wacht: GitHub.Release? = null
            var geprobeerd = -1L
            while (actief) {
                if (Instellingen.autoUpdate(this) && Shell.heeftToestemming()) {
                    if (wacht == null) wacht = runCatching { Updater.zoekUpdate(this) }.getOrNull()
                    val r = wacht
                    if (r != null && r.versieCode != geprobeerd) {
                        val inSpel = synchronized(lock) { spel?.bezig == true }
                        if (inSpel) {
                            zetMelding("Nieuwe versie ${r.tag} klaar; installeren na dit potje")
                        } else {
                            geprobeerd = r.versieCode
                            zetMelding("Nieuwe versie ${r.tag} installeren…")
                            runCatching { Updater.installeer(this, r, overlayHerstarten = true) }
                                .onFailure { zetMelding("Update mislukt: ${it.message}") }
                            wacht = null
                        }
                    }
                }
                Thread.sleep(if (wacht != null) 60_000L else 30 * 60_000L)
            }
        } catch (_: InterruptedException) {
        }
    }

    private fun zetMelding(tekst: String) {
        melding = tekst
        vraagVerversing()
    }

    /** Hooguit ongeveer 3x per seconde het venster opnieuw opbouwen. */
    private fun vraagVerversing() {
        if (verversingGepland.compareAndSet(false, true)) {
            hoofd.postDelayed({ verversingGepland.set(false); toon() }, 300)
        }
    }

    // ------------------------------------------------------------------ venster
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    private fun tekst(t: String, kleur: Int = Color.WHITE, sp: Float = 12f, vet: Boolean = false) =
        TextView(this).apply {
            text = t
            setTextColor(kleur)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            if (vet) typeface = Typeface.DEFAULT_BOLD
        }

    private class MaxHoogteScroll(ctx: Context, val max: Int) : ScrollView(ctx) {
        override fun onMeasure(w: Int, h: Int) =
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun maakVenster() {
        wm = getSystemService(WindowManager::class.java)
        params = WindowManager.LayoutParams(
            dp(230f), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = Instellingen.vensterX(this@OverlayService)
            y = Instellingen.vensterY(this@OverlayService)
            alpha = 0.92f
        }

        wortel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6f), dp(4f), dp(6f), dp(6f))
            background = GradientDrawable().apply {
                setColor(0xE0101418.toInt()); cornerRadius = dp(10f).toFloat()
                setStroke(dp(1f), 0x80C8A040.toInt())
            }
        }

        // Kop: sleepgreep (tik = in-/uitklappen) en sluitknop
        val kop = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val greep = tekst("⠿ Deck-tracker", 0xFFE8C070.toInt(), 13f, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(0, dp(4f), 0, dp(4f))
        }
        var startX = 0; var startY = 0; var raakX = 0f; var raakY = 0f
        greep.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { startX = params.x; startY = params.y; raakX = ev.rawX; raakY = ev.rawY; true }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (ev.rawX - raakX).toInt()
                    params.y = startY + (ev.rawY - raakY).toInt()
                    wm.updateViewLayout(wortel, params); true
                }
                MotionEvent.ACTION_UP -> {
                    if (abs(ev.rawX - raakX) < dp(6f) && abs(ev.rawY - raakY) < dp(6f)) {
                        ingeklapt = !ingeklapt; toon()
                    } else {
                        Instellingen.zetVenster(this, params.x, params.y)
                    }
                    true
                }
                else -> false
            }
        }
        val sluit = tekst("✕", 0xFFAAAAAA.toInt(), 14f).apply {
            setPadding(dp(8f), dp(2f), dp(2f), dp(2f))
            setOnClickListener { stopSelf() }
        }
        kop.addView(greep); kop.addView(sluit)
        wortel.addView(kop)

        tabsRij = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (t in Tab.values()) {
            val k = tekst(t.label, Color.WHITE, 12f, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { tab = t; laatstGetoond = -1; toon() }
            }
            tabKnoppen[t] = k
            tabsRij.addView(k)
        }
        wortel.addView(tabsRij)

        lijst = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll = MaxHoogteScroll(this, (resources.displayMetrics.heightPixels * 0.6).toInt()).apply { addView(lijst) }
        wortel.addView(scroll)
        statusRegel = tekst("", 0xFF888888.toInt(), 10f)
        wortel.addView(statusRegel)

        wm.addView(wortel, params)
        toon()
    }

    // ------------------------------------------------------------------ weergave
    private fun kleur(zeldzaamheid: String) = when (zeldzaamheid) {
        "RARE" -> 0xFF5AA9FF.toInt()
        "EPIC" -> 0xFFC58CFF.toInt()
        "LEGENDARY" -> 0xFFFFA94D.toInt()
        else -> Color.WHITE
    }

    private fun kopje(t: String) = lijst.addView(tekst(t, 0xFFE8C070.toInt(), 12f, true).apply { setPadding(0, dp(6f), 0, dp(2f)) })
    private fun regel(t: String, k: Int = Color.WHITE) = lijst.addView(tekst(t, k))

    private fun toon() {
        if (!::lijst.isInitialized) return
        tabsRij.visibility = if (ingeklapt) View.GONE else View.VISIBLE
        scroll.visibility = if (ingeklapt) View.GONE else View.VISIBLE
        statusRegel.visibility = if (ingeklapt) View.GONE else View.VISIBLE
        params.width = if (ingeklapt) WindowManager.LayoutParams.WRAP_CONTENT else dp(230f)
        runCatching { wm.updateViewLayout(wortel, params) }
        statusRegel.text = melding
        if (ingeklapt) return
        for ((t, k) in tabKnoppen) k.setBackgroundColor(if (t == tab) 0x40C8A040 else Color.TRANSPARENT)

        synchronized(lock) {
            val s = spel
            if (s != null && s.versie == laatstGetoond) return
            laatstGetoond = s?.versie ?: -1
            lijst.removeAllViews()
            if (s == null) { regel("Wachten op Hearthstone…", 0xFFAAAAAA.toInt()); return }
            if (s.resultaat.isNotEmpty()) regel(s.resultaat, 0xFF7CFC7C.toInt())
            when (tab) {
                Tab.DECK -> toonDeck(s)
                Tab.TGST -> toonTegenstander(s)
                Tab.EFFECT -> toonEffecten(s)
            }
        }
    }

    private fun toonDeck(s: SpelStatus) {
        val ik = s.ik
        val inDeck = s.deckGrootte(ik)
        kopje((s.deckNaam.ifEmpty { "Jouw deck" }) + " • $inDeck in deck • beurt ${s.beurt}")
        if (s.deckLijst.isEmpty()) {
            regel("Geen deck ingesteld. Plak je deckcode in de app, of zet automatisch herkennen aan.", 0xFFAAAAAA.toInt())
        }
        if (ik == null && s.deckLijst.isNotEmpty()) regel("(nog niet bepaald welke speler jij bent)", 0xFFAAAAAA.toInt())
        val rijen = s.eigenResterend()
        var bekend = 0
        for (r in rijen) {
            bekend += r.over
            val kans = if (inDeck > 0 && r.over > 0) " ${100 * r.over / inDeck}%" else ""
            val kosten = if (r.kosten in 0..98) "${r.kosten}" else "?"
            val kl = if (r.over == 0) 0xFF555555.toInt() else kleur(r.zeldzaamheid)
            regel("[$kosten] ${if (r.extra) "+ " else ""}${r.naam} ×${r.over}$kans", kl)
        }
        if (ik != null && inDeck > bekend) regel("+ ${inDeck - bekend} onbekende kaart(en) in je deck", 0xFFAAAAAA.toInt())
        val hand = s.hand(ik)
        if (hand.isNotEmpty()) {
            kopje("Jouw hand (${hand.size})")
            hand.forEach { regel("• ${it.naam ?: "?"}" + (it.gemaakt?.let { g -> "  ← $g" } ?: ""), 0xFFDDDDDD.toInt()) }
        }
    }

    private fun toonTegenstander(s: SpelStatus) {
        val t = s.tegenstander()
        kopje("Tegenstander" + (t?.let { s.namen[it]?.let { n -> " ($n)" } } ?: ""))
        s.statistieken(t).forEach { (k, v) -> regel("$k: $v") }
        val hand = s.hand(t)
        kopje("Hand (${hand.size})")
        hand.forEachIndexed { i, h ->
            val wat = h.naam ?: "Kaart ${i + 1}"
            val sinds = if (h.beurt <= 1) "start" else "beurt ${h.beurt}"
            regel("• $wat — $sinds" + (h.gemaakt?.let { "  ← $it" } ?: ""), if (h.naam != null) 0xFF7CC8FF.toInt() else Color.WHITE)
        }
        val gespeeld = s.gespeeldeKaarten(t)
        kopje("Gespeeld (${gespeeld.size})")
        gespeeld.asReversed().forEach { (b, naam) -> regel("B$b  $naam", 0xFFDDDDDD.toInt()) }
    }

    private fun toonEffecten(s: SpelStatus) {
        for ((wie, p) in listOf("Jij" to s.ik, "Tegenstander" to s.tegenstander())) {
            kopje(wie)
            val e = s.effecten(p)
            if (e.geheimen.isEmpty() && e.wapen == null && e.betoveringen.isEmpty()) regel("Geen actieve effecten", 0xFF888888.toInt())
            e.geheimen.forEach { regel("? $it", 0xFFFF77AA.toInt()) }
            e.wapen?.let { regel("⚔ $it", 0xFFFFD27C.toInt()) }
            e.betoveringen.forEach { (naam, n) -> regel("✦ $naam" + (if (n > 1) " ×$n" else ""), 0xFF9CE29C.toInt()) }
            if (wie == "Jij") s.statistieken(p).forEach { (k, v) -> regel("$k: $v", 0xFFBBBBBB.toInt()) }
        }
        kopje("Laatste gebeurtenissen")
        s.gebeurtenissen.asReversed().take(15).forEach { regel(it, 0xFFBBBBBB.toInt()) }
    }
}

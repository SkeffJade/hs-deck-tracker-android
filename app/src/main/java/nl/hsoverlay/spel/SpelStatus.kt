package nl.hsoverlay.spel

/**
 * Leest regels uit Hearthstone's Power.log en houdt de spelstatus bij.
 * Alleen regels van "GameState.DebugPrintPower()" worden gebruikt: PowerTaskList
 * herhaalt dezelfde gebeurtenissen en dan zou alles dubbel geteld worden.
 *
 * Deze klasse gebruikt geen Android-code, zodat hij op de pc getest kan worden.
 * Niet thread-safe: de aanroeper zorgt voor een lock.
 */
data class KaartInfo(
    val id: String, val dbf: Int, val naam: String,
    val kosten: Int, val type: String, val zeldzaamheid: String,
)

interface KaartBron {
    fun opId(id: String): KaartInfo?
    fun opDbf(dbf: Int): KaartInfo?
}

enum class Herkomst { ONBEKEND, DECK, GEMAAKT }

class Entiteit(val id: Int) {
    var cardId = ""
    /** Eerste kaart-ID die we zagen. CHANGE_ENTITY (bv. een kaart die in je hand verandert) laat dit staan. */
    var eersteCardId = ""
    val tags = HashMap<String, String>()
    var herkomst = Herkomst.ONBEKEND
    var beurtInHand = -1
    var gemaaktDoor: Int? = null

    fun tag(n: String) = tags[n] ?: ""
    fun int(n: String) = tags[n]?.toIntOrNull() ?: 0
    val zone get() = tag("ZONE")
    val eigenaar get() = int("CONTROLLER")
    val type get() = tag("CARDTYPE")
}

data class DeckRij(
    val cardId: String, val naam: String, val kosten: Int, val zeldzaamheid: String,
    val over: Int, val totaal: Int, val extra: Boolean,
)

/** Iets wat niet klopt in de bijgehouden status; wordt als fout gemeld. */
data class Probleem(val sleutel: String, val titel: String, val beschrijving: String, val entiteiten: Set<Int>)

data class HandKaart(val naam: String?, val beurt: Int, val gemaakt: String?)

data class Effecten(
    val geheimen: List<String>,
    val wapen: String?,
    val betoveringen: List<Pair<String, Int>>,
)

class SpelStatus(private val bron: KaartBron) {

    // ---- deck (van de deckcode) ----
    var deckLijst: Map<String, Int> = emptyMap(); private set
    var deckNaam = ""; private set
    /** True als het deck uit Decks.log komt (dus zeker het gespeelde deck is). */
    var deckBetrouwbaar = false; private set

    fun zetDeck(kaartenPerDbf: Map<Int, Int>, naam: String = "", betrouwbaar: Boolean = false) {
        val m = LinkedHashMap<String, Int>()
        for ((dbf, n) in kaartenPerDbf) {
            val id = bron.opDbf(dbf)?.id ?: "dbf:$dbf"
            m[id] = (m[id] ?: 0) + n
        }
        deckLijst = m
        deckNaam = naam
        deckBetrouwbaar = betrouwbaar
        versie++
    }

    // ---- spelstatus ----
    val entiteiten = HashMap<Int, Entiteit>()
    val spelers = HashMap<Int, Int>() // PlayerID -> entity id
    val namen = HashMap<Int, String>()
    private val namenVoorSpel = HashMap<Int, String>() // namen die vóór CREATE_GAME gelogd zijn
    var gameId: Int? = null; private set
    var ik: Int? = null; private set
    private val stemmen = IntArray(3)
    private var opzet = true
    private var huidige: Entiteit? = null
    private val blokken = ArrayList<Pair<String, Int?>>()
    var turn = 0; private set
    var resultaat = ""; private set
    var bezig = false; private set
    private val gespeeld = hashMapOf(1 to ArrayList<Pair<Int, Int>>(), 2 to ArrayList())
    private val tellers = hashMapOf(1 to HashMap<String, Int>(), 2 to HashMap())
    val gebeurtenissen = ArrayList<String>()
    var versie = 0L; private set
    /** Wordt true bij CREATE_GAME; de aanroeper zet hem terug (bv. na deckherkenning). */
    var nieuwSpel = false

    /** Beurtnummer per speler zoals in het spel (TURN telt beide spelers). */
    val beurt get() = (turn + 1) / 2

    private fun reset() {
        entiteiten.clear(); spelers.clear(); namen.clear()
        namen.putAll(namenVoorSpel); namenVoorSpel.clear()
        gameId = null; ik = null; stemmen.fill(0); opzet = true; huidige = null
        blokken.clear(); turn = 0; resultaat = ""; bezig = false
        gespeeld.values.forEach { it.clear() }; tellers.values.forEach { it.clear() }
        gebeurtenissen.clear()
    }

    private fun ent(id: Int) = entiteiten.getOrPut(id) { Entiteit(id) }
    private fun tel(p: Int, sleutel: String) {
        val t = tellers[p] ?: return
        t[sleutel] = (t[sleutel] ?: 0) + 1
    }
    fun naam(cardId: String) = bron.opId(cardId)?.naam ?: cardId.ifEmpty { "?" }
    private fun kosten(cardId: String) = bron.opId(cardId)?.kosten ?: 99

    fun tegenstander(): Int? = ik?.let { if (it == 1) 2 else 1 }

    private fun log(tekst: String) {
        gebeurtenissen.add("B$beurt $tekst")
        while (gebeurtenissen.size > 40) gebeurtenissen.removeAt(0)
    }

    private fun stem(p: Int) {
        if (p !in 1..2) return
        stemmen[p]++
        val ander = if (p == 1) 2 else 1
        if (stemmen[p] >= 2 && stemmen[p] > stemmen[ander]) ik = p
    }

    /** '[entityName=... id=14 ...]', '14', 'GameEntity' of een spelersnaam -> entity id. */
    private fun verwijzing(tekst0: String): Int? {
        val tekst = tekst0.trim()
        if (tekst.startsWith("[")) return R_ID.find(tekst)?.groupValues?.get(1)?.toInt()
        tekst.toIntOrNull()?.let { return it }
        if (tekst == "GameEntity") return gameId
        for ((pid, n) in namen) if (n == tekst) spelers[pid]?.let { return it }
        // Onbekende naam (bv. 'UNKNOWN HUMAN PLAYER'): koppel aan de speler zonder naam.
        val zonder = spelers.keys.filter { it !in namen }
        if (zonder.size == 1) {
            namen[zonder[0]] = tekst
            return spelers[zonder[0]]
        }
        return null
    }

    private fun spelerVan(eid: Int) = spelers.entries.firstOrNull { it.value == eid }?.key

    // ---------------- tags ----------------
    private fun zetTag(e: Entiteit, tag: String, waarde: String, inBlok: Boolean) {
        val oud = e.tags[tag]
        e.tags[tag] = waarde
        if (tag == "ZONE") {
            if (oud == null && inBlok) {
                if (opzet && waarde == "DECK") e.herkomst = Herkomst.DECK
                if (waarde == "HAND") e.beurtInHand = beurt
            } else if (oud != waarde) {
                zoneWissel(e, oud ?: "", waarde)
            }
            return
        }
        if (inBlok) return
        when (tag) {
            "TURN" -> if (e.id == gameId) waarde.toIntOrNull()?.let { turn = it }
            "PLAYSTATE" -> if (waarde == "WON" || waarde == "LOST" || waarde == "TIED") {
                if (spelerVan(e.id) == ik && ik != null) {
                    resultaat = when (waarde) { "WON" -> "Gewonnen!"; "LOST" -> "Verloren"; else -> "Gelijkspel" }
                    log("Einde: $resultaat")
                }
            }
            "STATE" -> if (waarde == "COMPLETE" && e.id == gameId) bezig = false
        }
    }

    private fun zoneWissel(e: Entiteit, oud: String, nieuw: String) {
        val p = e.eigenaar
        if (p !in 1..2) return
        if (nieuw == "HAND") e.beurtInHand = beurt
        if (oud == "DECK" && nieuw == "HAND") {
            tel(p, "getrokken")
            // Een getrokken kaart waarvan je de naam kunt zien, is van jou.
            if (e.cardId.isNotEmpty()) stem(p)
        }
        if (oud == "PLAY" && nieuw == "GRAVEYARD" && e.type == "MINION") tel(p, "minions_dood")
        if (nieuw == "DECK" && oud != "HAND" && oud.isNotEmpty() && e.herkomst != Herkomst.DECK) tel(p, "in_deck_geschud")
    }

    // ---------------- regels ----------------
    fun verwerk(regel: String) {
        SPELERNAAM.find(regel)?.let {
            val pid = it.groupValues[1].toInt()
            namen[pid] = it.groupValues[2].trim()
            if (!bezig) namenVoorSpel[pid] = namen[pid]!!
            return
        }
        val m = PREFIX.find(regel) ?: return
        val rest = m.groupValues[2].trimEnd()
        versie++

        if (rest == "CREATE_GAME") {
            reset()
            bezig = true
            nieuwSpel = true
            return
        }
        // Regels als "tag=ZONE value=DECK" horen bij de laatst aangemaakte/getoonde entiteit.
        // (Alle regels binnen een BLOCK zijn ingesprongen, dus inspringing zegt niets.)
        if (rest.startsWith("tag=")) {
            val t = R_TAG.find(rest)
            if (t != null) huidige?.let { zetTag(it, t.groupValues[1], t.groupValues[2], inBlok = true) }
            return
        }
        R_GAME.find(rest)?.takeIf { it.range.first == 0 }?.let {
            gameId = it.groupValues[1].toInt(); huidige = ent(gameId!!); return
        }
        R_SPELER.find(rest)?.takeIf { it.range.first == 0 }?.let {
            val eid = it.groupValues[1].toInt()
            spelers[it.groupValues[2].toInt()] = eid
            huidige = ent(eid); return
        }
        R_FULL.find(rest)?.takeIf { it.range.first == 0 }?.let {
            val eid = it.groupValues[1].toIntOrNull() ?: verwijzing(it.groupValues[2]) ?: return
            val e = ent(eid)
            if (it.groupValues[3].isNotEmpty()) {
                e.cardId = it.groupValues[3]
                if (e.eersteCardId.isEmpty()) e.eersteCardId = e.cardId
            }
            if (!opzet) {
                e.herkomst = Herkomst.GEMAAKT
                e.gemaaktDoor = blokken.lastOrNull()?.second
            }
            huidige = e; return
        }
        R_SHOW.find(rest)?.takeIf { it.range.first == 0 }?.let {
            val eid = verwijzing(it.groupValues[1]) ?: run { huidige = null; return }
            val e = ent(eid)
            if (it.groupValues[2].isNotEmpty()) {
                e.cardId = it.groupValues[2]
                if (e.eersteCardId.isEmpty()) e.eersteCardId = e.cardId
            }
            huidige = e; return
        }
        R_CHANGE.find(rest)?.takeIf { it.range.first == 0 }?.let {
            val eid = verwijzing(it.groupValues[1]) ?: run { huidige = null; return }
            val e = ent(eid)
            if (it.groupValues[2].isNotEmpty()) e.cardId = it.groupValues[2]
            huidige = e; return
        }
        huidige = null
        R_HIDE.find(rest)?.takeIf { it.range.first == 0 }?.let {
            verwijzing(it.groupValues[1])?.let { eid -> zetTag(ent(eid), it.groupValues[2], it.groupValues[3], false) }
            return
        }
        R_TAG_CHANGE.find(rest)?.takeIf { it.range.first == 0 }?.let {
            val eid = verwijzing(it.groupValues[1]) ?: return
            zetTag(ent(eid), it.groupValues[2], it.groupValues[3], false)
            return
        }
        R_BLOCK.find(rest)?.takeIf { it.range.first == 0 }?.let {
            opzet = false
            val soort = it.groupValues[1]
            val eid = verwijzing(it.groupValues[2])
            blokken.add(soort to eid)
            if (soort == "PLAY" && eid != null) gespeeldDoor(ent(eid))
            return
        }
        if (rest.startsWith("BLOCK_END")) {
            if (blokken.isNotEmpty()) blokken.removeAt(blokken.size - 1)
        }
    }

    private fun gespeeldDoor(e: Entiteit) {
        val p = e.eigenaar
        if (p !in 1..2 || e.type == "HERO_POWER" || e.type == "ENCHANTMENT") return
        gespeeld[p]!!.add(beurt to e.id)
        if (e.type == "SPELL") tel(p, "spreuken")
        val wie = if (p == ik) "Jij" else "Tgst"
        log("$wie: ${if (e.cardId.isNotEmpty()) naam(e.cardId) else "onbekende kaart"}")
    }

    // ---------------- afgeleide gegevens ----------------
    fun deckGrootte(p: Int?) = entiteiten.values.count {
        it.eigenaar == p && it.zone == "DECK" && it.type != "ENCHANTMENT"
    }

    /** Resterende kaarten van je eigen deck, gesorteerd op kosten. */
    fun eigenResterend(): List<DeckRij> {
        val mij = ik
        val uitDeck = HashMap<String, Int>()
        val extra = HashMap<String, Int>()
        if (mij != null) for (e in entiteiten.values) {
            // Tel op de kaart zoals hij uit het deck kwam, niet wat hij daarna is geworden.
            val id = e.eersteCardId.ifEmpty { e.cardId }
            if (e.eigenaar != mij || e.type == "ENCHANTMENT" || id.isEmpty()) continue
            if (e.herkomst == Herkomst.DECK && e.zone != "DECK") uitDeck.merge(id, 1, Int::plus)
            else if (e.herkomst != Herkomst.DECK && e.zone == "DECK") extra.merge(e.cardId, 1, Int::plus)
        }
        val rijen = ArrayList<DeckRij>()
        fun rij(id: String, over: Int, totaal: Int, isExtra: Boolean) {
            val k = bron.opId(id)
            rijen.add(DeckRij(id, k?.naam ?: id, k?.kosten ?: 99, k?.zeldzaamheid ?: "", over, totaal, isExtra))
        }
        for ((id, totaal) in deckLijst) rij(id, maxOf(0, totaal - (uitDeck[id] ?: 0)), totaal, false)
        for ((id, n) in extra) rij(id, n, n, true)
        rijen.sortWith(compareBy({ it.kosten }, { it.naam }))
        return rijen
    }

    fun hand(p: Int?): List<HandKaart> = entiteiten.values
        .filter { it.eigenaar == p && it.zone == "HAND" }
        .sortedBy { it.int("ZONE_POSITION") }
        .map { e ->
            HandKaart(
                naam = if (e.cardId.isNotEmpty()) naam(e.cardId) else null,
                beurt = e.beurtInHand,
                gemaakt = if (e.herkomst == Herkomst.GEMAAKT)
                    e.gemaaktDoor?.let { entiteiten[it]?.cardId }?.takeIf { it.isNotEmpty() }?.let { naam(it) } ?: "gemaakt"
                else null,
            )
        }

    /** (beurt, kaartnaam) van alle gespeelde kaarten van speler p. */
    fun gespeeldeKaarten(p: Int?): List<Pair<Int, String>> =
        (gespeeld[p] ?: emptyList<Pair<Int, Int>>()).mapNotNull { (b, eid) ->
            entiteiten[eid]?.let { b to (if (it.cardId.isNotEmpty()) naam(it.cardId) else "onbekend") }
        }

    private fun spelerEnHeld(p: Int?): Pair<Entiteit?, Entiteit?> {
        val speler = spelers[p]?.let { entiteiten[it] }
        val held = speler?.let { entiteiten[it.int("HERO_ENTITY")] }
        return speler to held
    }

    /** Geheimen/quests (met voortgang), wapen en betoveringen op held of speler. */
    fun effecten(p: Int?): Effecten {
        val (speler, held) = spelerEnHeld(p)
        val doelen = setOfNotNull(speler?.id, held?.id)
        val geheimen = ArrayList<String>()
        val betoveringen = LinkedHashMap<String, Int>()
        var wapen: String? = null
        for (e in entiteiten.values) {
            if (e.zone == "SECRET" && e.eigenaar == p) {
                val totaal = e.int("QUEST_PROGRESS_TOTAL")
                val voortgang = if (totaal > 0) " (${e.int("QUEST_PROGRESS")}/$totaal)" else ""
                geheimen.add((if (e.cardId.isNotEmpty()) naam(e.cardId) else "Onbekend geheim") + voortgang)
            } else if (e.zone == "PLAY" && e.type == "WEAPON" && e.eigenaar == p) {
                wapen = "${naam(e.cardId)} (${e.int("ATK")}/${e.int("DURABILITY") - e.int("DAMAGE")})"
            } else if (e.zone == "PLAY" && e.type == "ENCHANTMENT" && e.int("ATTACHED") in doelen && e.cardId.isNotEmpty()) {
                betoveringen.merge(naam(e.cardId), 1, Int::plus)
            }
        }
        return Effecten(geheimen, wapen, betoveringen.toList())
    }

    fun statistieken(p: Int?): LinkedHashMap<String, String> {
        val (speler, held) = spelerEnHeld(p)
        val t = tellers[p] ?: HashMap()
        val s = LinkedHashMap<String, String>()
        if (held != null) {
            s["Leven"] = "${held.int("HEALTH") - held.int("DAMAGE")}" +
                (if (held.int("ARMOR") > 0) " +${held.int("ARMOR")} pantser" else "")
        }
        if (speler != null) {
            s["Mana"] = "${speler.int("RESOURCES") - speler.int("RESOURCES_USED")}/${speler.int("RESOURCES")}"
        }
        s["Hand"] = "${hand(p).size}"
        s["Deck"] = "${deckGrootte(p)}"
        s["Getrokken"] = "${t["getrokken"] ?: 0}"
        s["Spreuken gespeeld"] = "${t["spreuken"] ?: 0}"
        s["Minions gestorven"] = "${t["minions_dood"] ?: 0}"
        if ((t["in_deck_geschud"] ?: 0) > 0) s["In deck geschud"] = "${t["in_deck_geschud"]}"
        if (speler != null) {
            if (speler.int("FATIGUE") > 0) s["Vermoeidheid"] = "${speler.int("FATIGUE")}"
            if (speler.int("CORPSES") > 0) s["Lijken"] = "${speler.int("CORPSES")}"
        }
        return s
    }

    /**
     * Zoekt dingen die niet kunnen kloppen. Bedoeld voor het einde van een potje;
     * elk probleem wordt als fout gemeld zodat de parser verbeterd kan worden.
     */
    fun controleer(): List<Probleem> {
        val uit = ArrayList<Probleem>()
        val mij = ik
        if (mij == null) {
            if (turn >= 4) uit.add(Probleem(
                "speler-onbekend", "Eigen speler niet herkend",
                "Na beurt $beurt is nog niet bepaald welke speler jij bent (stemmen: ${stemmen[1]}/${stemmen[2]}).",
                emptySet(),
            ))
            return uit
        }
        if (!deckBetrouwbaar || deckLijst.isEmpty()) return uit
        val startdeck = entiteiten.values.filter {
            it.eigenaar == mij && it.herkomst == Herkomst.DECK && it.type != "ENCHANTMENT"
        }
        val totaal = deckLijst.values.sum()
        if (startdeck.size != totaal) uit.add(Probleem(
            "deckgrootte-${startdeck.size}-$totaal", "Startdeck heeft ${startdeck.size} kaarten, decklijst $totaal",
            "Het aantal kaarten dat aan het begin in je deck zat komt niet overeen met de deckcode.",
            emptySet(),
        ))
        val gezien = HashMap<String, MutableList<Int>>()
        for (e in startdeck) {
            val id = e.eersteCardId
            if (id.isEmpty()) continue
            gezien.getOrPut(id) { ArrayList() }.add(e.id)
        }
        for ((id, ids) in gezien) {
            val inLijst = deckLijst[id] ?: 0
            if (ids.size > inLijst) uit.add(Probleem(
                "te-vaak-$id", "Kaart vaker uit deck dan in decklijst: ${naam(id)} ($id)",
                "${ids.size}x gezien vanuit je startdeck, maar ${inLijst}x in de deckcode.",
                ids.toSet(),
            ))
        }
        return uit
    }

    companion object {
        private val PREFIX = Regex("""GameState\.DebugPrintPower\(\) - (\s*)(.*)$""")
        private val SPELERNAAM = Regex("""GameState\.DebugPrintGame\(\) - PlayerID=(\d+), PlayerName=(.*)$""")
        private val R_GAME = Regex("""GameEntity EntityID=(\d+)""")
        private val R_SPELER = Regex("""Player EntityID=(\d+) PlayerID=(\d+)""")
        private val R_FULL = Regex("""FULL_ENTITY - (?:Creating|Updating) (?:ID=(\d+)|Entity=(.+?)) CardID=(\S*)""")
        private val R_SHOW = Regex("""SHOW_ENTITY - Updating Entity=(.+) CardID=(\S*)$""")
        private val R_CHANGE = Regex("""CHANGE_ENTITY - Updating Entity=(.+) CardID=(\S*)$""")
        private val R_HIDE = Regex("""HIDE_ENTITY - Entity=(.+) tag=(\S+) value=(\S+)""")
        private val R_TAG_CHANGE = Regex("""TAG_CHANGE Entity=(.+) tag=(\S+) value=(\S+)""")
        private val R_TAG = Regex("""tag=(\S+) value=(\S+)""")
        private val R_BLOCK = Regex("""BLOCK_START BlockType=(\S+) Entity=(.+?) EffectCardId=""")
        private val R_ID = Regex("""(?:^|[\s\[])id=(\d+)""")
    }
}

package nl.hsoverlay.spel

import java.util.EnumMap

data class KaartInfo(
    val id: String, val dbf: Int, val naam: String,
    val kosten: Int, val type: String, val zeldzaamheid: String,
)

interface KaartBron {
    fun opId(id: String): KaartInfo?
    fun opDbf(dbf: Int): KaartInfo?
}

enum class Herkomst { ONBEKEND, DECK, GEMAAKT }

data class DeckRij(
    val cardId: String, val naam: String, val kosten: Int, val zeldzaamheid: String,
    val over: Int, val totaal: Int, val extra: Boolean,
)

data class HandKaart(val naam: String?, val beurt: Int, val gemaakt: String?)

data class Effecten(
    val geheimen: List<String>,
    val wapen: String?,
    val betoveringen: List<Pair<String, Int>>,
)

/**
 * Leest regels uit Hearthstone's Power.log en houdt de spelstatus bij.
 * Alleen regels van "GameState.DebugPrintPower()" worden gebruikt: PowerTaskList
 * herhaalt dezelfde gebeurtenissen en dan zou alles dubbel geteld worden.
 *
 * Deze klasse gebruikt geen Android-code, zodat hij op de pc getest kan worden.
 *
 * Opbouw:
 *  1. Datamodel (privé): [Zone], [KaartType], [GetalTag], [Teller] en [Entiteit].
 *     Logtekst wordt één keer omgezet naar enums en getallen ("parse at the boundary").
 *  2. Toestand en mutaties: alleen de functies in het blok "mutaties" passen entiteiten,
 *     de index en tellers aan. Elke zichtbare wijziging loopt via [wijzig].
 *  3. De logparser: [verwerk] kiest op het begin van de regel direct de juiste handler.
 *  4. Afgeleide gegevens voor de overlay (hand, effecten, statistieken, ...).
 *
 * Contract:
 *  - Niet thread-safe: de aanroeper houdt een lock vast voor [verwerk], [zetDeck] én alle queries.
 *  - [versie] stijgt precies wanneer iets dat via de publieke functies en velden zichtbaar is,
 *    veranderd kan zijn. Blijft [versie] gelijk, dan geven alle queries hetzelfde resultaat.
 *  - Volgorde is vast: hand op ZONE_POSITION (dan entiteit-id), geheimen en betoveringen op
 *    entiteit-id, en bij meerdere wapens telt het wapen met het hoogste entiteit-id.
 */
class SpelStatus(private val bron: KaartBron) {

    // ================================================================ datamodel

    /** De zones die de tracker gebruikt. Alle andere (SETASIDE, REMOVEDFROMGAME, ...) zijn OVERIG. */
    private enum class Zone {
        DECK, HAND, PLAY, SECRET, GRAVEYARD, OVERIG;

        companion object {
            fun van(waarde: String): Zone = when (waarde) {
                "DECK" -> Zone.DECK
                "HAND" -> Zone.HAND
                "PLAY" -> Zone.PLAY
                "SECRET" -> Zone.SECRET
                "GRAVEYARD" -> Zone.GRAVEYARD
                else -> Zone.OVERIG
            }
        }
    }

    private enum class KaartType {
        MINION, SPELL, WEAPON, HERO, HERO_POWER, ENCHANTMENT, ONBEKEND;

        companion object {
            fun van(waarde: String): KaartType = when (waarde) {
                "MINION" -> KaartType.MINION
                "SPELL" -> KaartType.SPELL
                "WEAPON" -> KaartType.WEAPON
                "HERO" -> KaartType.HERO
                "HERO_POWER" -> KaartType.HERO_POWER
                "ENCHANTMENT" -> KaartType.ENCHANTMENT
                else -> KaartType.ONBEKEND
            }
        }
    }

    /**
     * Tags met een getal als waarde die de tracker leest. Een ongeldig getal telt als 0.
     * ZONE, CARDTYPE, TURN, PLAYSTATE en STATE hebben een eigen behandeling in [zetTag];
     * alle andere tags worden genegeerd.
     */
    private enum class GetalTag {
        CONTROLLER, HERO_ENTITY, ZONE_POSITION,
        HEALTH, DAMAGE, ARMOR, ATK, DURABILITY,
        RESOURCES, RESOURCES_USED, FATIGUE, CORPSES,
        ATTACHED, QUEST_PROGRESS, QUEST_PROGRESS_TOTAL;

        companion object {
            private val opNaam: Map<String, GetalTag> = GetalTag.entries.associateBy { it.name }
            fun van(naam: String): GetalTag? = opNaam[naam]
        }
    }

    private enum class Teller { GETROKKEN, SPREUKEN, MINIONS_DOOD, IN_DECK_GESCHUD }

    /**
     * Eén kaart, held, speler of het spel zelf. Privé: alleen de mutaties hieronder passen
     * de velden aan, zodat de index altijd klopt.
     */
    private class Entiteit(val id: Int) {
        var cardId = ""
        /** null = nog nooit een ZONE gezien; [Zone.OVERIG] = een zone die we niet gebruiken. */
        var zone: Zone? = null
        var type = KaartType.ONBEKEND
        val getallen = IntArray(GetalTag.entries.size)
        var herkomst = Herkomst.ONBEKEND
        var beurtInHand = -1
        var gemaaktDoor: Int? = null

        fun getal(t: GetalTag) = getallen[t.ordinal]
        val eigenaar get() = getal(GetalTag.CONTROLLER)
    }

    // ================================================================ deck (van de deckcode)
    var deckLijst: Map<String, Int> = emptyMap(); private set
    var deckNaam = ""; private set

    fun zetDeck(kaartenPerDbf: Map<Int, Int>, naam: String = "") {
        val m = LinkedHashMap<String, Int>()
        for ((dbf, n) in kaartenPerDbf) {
            val id = bron.opDbf(dbf)?.id ?: "dbf:$dbf"
            m[id] = (m[id] ?: 0) + n
        }
        deckLijst = m
        deckNaam = naam
        wijzig()
    }

    // ================================================================ toestand
    private val entiteiten = HashMap<Int, Entiteit>()
    /** eigenaar (CONTROLLER) -> zone -> entiteiten. Alleen entiteiten met een zone staan erin. */
    private val index = HashMap<Int, EnumMap<Zone, HashSet<Entiteit>>>()
    private val spelers = HashMap<Int, Int>() // PlayerID -> entity id
    private val spelerNamen = HashMap<Int, String>()
    /** PlayerID -> naam. */
    val namen: Map<Int, String> get() = spelerNamen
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
    private val tellers = Array(3) { IntArray(Teller.entries.size) } // index = PlayerID (1 of 2)
    private val logRegels = ArrayList<String>()
    /** De laatste (hooguit 40) gebeurtenissen, oudste eerst. */
    val gebeurtenissen: List<String> get() = logRegels
    /** Stijgt bij elke zichtbare wijziging; zie het contract bovenaan de klasse. */
    var versie = 0L; private set
    /** Wordt true bij CREATE_GAME; de aanroeper zet hem terug (bv. na deckherkenning). */
    var nieuwSpel = false

    /** Beurtnummer per speler zoals in het spel (TURN telt beide spelers). */
    val beurt get() = (turn + 1) / 2

    fun naam(cardId: String) = bron.opId(cardId)?.naam ?: cardId.ifEmpty { "?" }

    fun tegenstander(): Int? = ik?.let { if (it == 1) 2 else 1 }

    // ================================================================ mutaties
    // Alleen deze functies passen de toestand aan. Ze roepen wijzig() alleen aan als er echt
    // iets verandert, zodat de overlay niet voor niets opnieuw tekent.

    private fun wijzig() {
        versie++
    }

    private fun startSpel() {
        entiteiten.clear(); index.clear(); spelers.clear()
        spelerNamen.clear(); spelerNamen.putAll(namenVoorSpel); namenVoorSpel.clear()
        gameId = null; ik = null; stemmen.fill(0); opzet = true; huidige = null
        blokken.clear(); turn = 0; resultaat = ""
        gespeeld.values.forEach { it.clear() }; tellers.forEach { it.fill(0) }
        logRegels.clear()
        bezig = true
        nieuwSpel = true
        wijzig()
    }

    private fun entiteit(id: Int): Entiteit =
        entiteiten[id] ?: Entiteit(id).also { entiteiten[id] = it; wijzig() }

    private fun bakVoor(e: Entiteit): HashSet<Entiteit>? {
        val z = e.zone ?: return null
        return index.getOrPut(e.eigenaar) { EnumMap<Zone, HashSet<Entiteit>>(Zone::class.java) }
            .getOrPut(z) { HashSet() }
    }

    /** Verandert zone of eigenaar van [e] en houdt de index bij. */
    private fun verplaats(e: Entiteit, wijziging: () -> Unit) {
        bakVoor(e)?.remove(e)
        wijziging()
        bakVoor(e)?.add(e)
        wijzig()
    }

    private fun zetGetal(e: Entiteit, tag: GetalTag, waarde: Int) {
        if (e.getal(tag) == waarde) return
        if (tag == GetalTag.CONTROLLER) {
            verplaats(e) { e.getallen[tag.ordinal] = waarde }
        } else {
            e.getallen[tag.ordinal] = waarde
            wijzig()
        }
    }

    private fun zetType(e: Entiteit, type: KaartType) {
        if (e.type != type) { e.type = type; wijzig() }
    }

    private fun zetCardId(e: Entiteit, cardId: String) {
        if (cardId.isNotEmpty() && cardId != e.cardId) { e.cardId = cardId; wijzig() }
    }

    private fun zetBeurtInHand(e: Entiteit, b: Int) {
        if (e.beurtInHand != b) { e.beurtInHand = b; wijzig() }
    }

    private fun markeerAlsUitDeck(e: Entiteit) {
        if (e.herkomst != Herkomst.DECK) { e.herkomst = Herkomst.DECK; wijzig() }
    }

    private fun markeerAlsGemaakt(e: Entiteit, door: Int?) {
        if (e.herkomst != Herkomst.GEMAAKT || e.gemaaktDoor != door) {
            e.herkomst = Herkomst.GEMAAKT; e.gemaaktDoor = door; wijzig()
        }
    }

    private fun zetGameId(id: Int) {
        if (gameId != id) { gameId = id; wijzig() }
    }

    private fun zetSpeler(pid: Int, eid: Int) {
        if (spelers[pid] != eid) { spelers[pid] = eid; wijzig() }
    }

    private fun zetNaam(pid: Int, naam: String) {
        if (spelerNamen[pid] != naam) { spelerNamen[pid] = naam; wijzig() }
    }

    private fun zetTurn(t: Int) {
        if (turn != t) { turn = t; wijzig() }
    }

    private fun zetBezig(b: Boolean) {
        if (bezig != b) { bezig = b; wijzig() }
    }

    private fun zetResultaat(r: String) {
        if (resultaat != r) { resultaat = r; wijzig() }
    }

    private fun tel(p: Int, t: Teller) {
        if (p !in 1..2) return
        tellers[p][t.ordinal]++
        wijzig()
    }

    private fun stem(p: Int) {
        if (p !in 1..2) return
        stemmen[p]++
        val ander = if (p == 1) 2 else 1
        if (stemmen[p] >= 2 && stemmen[p] > stemmen[ander] && ik != p) { ik = p; wijzig() }
    }

    private fun log(tekst: String) {
        logRegels.add("B$beurt $tekst")
        while (logRegels.size > 40) logRegels.removeAt(0)
        wijzig()
    }

    // ---------------- tags ----------------
    private fun zetTag(e: Entiteit, naam: String, waarde: String, inBlok: Boolean) {
        when (naam) {
            "ZONE" -> zetZone(e, Zone.van(waarde), inBlok)
            "CARDTYPE" -> zetType(e, KaartType.van(waarde))
            "TURN" -> if (!inBlok && e.id == gameId) waarde.toIntOrNull()?.let { zetTurn(it) }
            "PLAYSTATE" -> if (!inBlok) speelstatus(e, waarde)
            "STATE" -> if (!inBlok && waarde == "COMPLETE" && e.id == gameId) zetBezig(false)
            else -> GetalTag.van(naam)?.let { zetGetal(e, it, waarde.toIntOrNull() ?: 0) }
        }
    }

    private fun zetZone(e: Entiteit, nieuw: Zone, inBlok: Boolean) {
        val oud = e.zone
        if (oud == nieuw) return
        verplaats(e) { e.zone = nieuw }
        if (oud == null && inBlok) {
            // Opzet van een nieuwe entiteit: dit is de beginzone, geen echte verplaatsing.
            if (opzet && nieuw == Zone.DECK) markeerAlsUitDeck(e)
            if (nieuw == Zone.HAND) zetBeurtInHand(e, beurt)
        } else {
            zoneWissel(e, oud, nieuw)
        }
    }

    private fun zoneWissel(e: Entiteit, oud: Zone?, nieuw: Zone) {
        val p = e.eigenaar
        if (p !in 1..2) return
        if (nieuw == Zone.HAND) zetBeurtInHand(e, beurt)
        if (oud == Zone.DECK && nieuw == Zone.HAND) {
            tel(p, Teller.GETROKKEN)
            // Een getrokken kaart waarvan je de naam kunt zien, is van jou.
            if (e.cardId.isNotEmpty()) stem(p)
        }
        if (oud == Zone.PLAY && nieuw == Zone.GRAVEYARD && e.type == KaartType.MINION) tel(p, Teller.MINIONS_DOOD)
        // oud == null: de entiteit had nog geen zone, dus hij wordt niet "in het deck geschud".
        if (nieuw == Zone.DECK && oud != Zone.HAND && oud != null && e.herkomst != Herkomst.DECK) {
            tel(p, Teller.IN_DECK_GESCHUD)
        }
    }

    private fun speelstatus(e: Entiteit, waarde: String) {
        val tekst = when (waarde) {
            "WON" -> "Gewonnen!"
            "LOST" -> "Verloren"
            "TIED" -> "Gelijkspel"
            else -> return
        }
        if (ik != null && spelerVan(e.id) == ik) {
            zetResultaat(tekst)
            log("Einde: $tekst")
        }
    }

    private fun gespeeldDoor(e: Entiteit) {
        val p = e.eigenaar
        if (p !in 1..2 || e.type == KaartType.HERO_POWER || e.type == KaartType.ENCHANTMENT) return
        gespeeld[p]!!.add(beurt to e.id)
        wijzig()
        if (e.type == KaartType.SPELL) tel(p, Teller.SPREUKEN)
        val wie = if (p == ik) "Jij" else "Tgst"
        log("$wie: ${if (e.cardId.isNotEmpty()) naam(e.cardId) else "onbekende kaart"}")
    }

    // ================================================================ logparser

    /** '[entityName=... id=14 ...]', '14', 'GameEntity' of een spelersnaam -> entity id. */
    private fun verwijzing(tekst0: String): Int? {
        val tekst = tekst0.trim()
        if (tekst.startsWith("[")) return R_ID.find(tekst)?.groupValues?.get(1)?.toInt()
        tekst.toIntOrNull()?.let { return it }
        if (tekst == "GameEntity") return gameId
        for ((pid, n) in spelerNamen) if (n == tekst) spelers[pid]?.let { return it }
        // Onbekende naam (bv. 'UNKNOWN HUMAN PLAYER'): koppel aan de speler zonder naam.
        val zonder = spelers.keys.filter { it !in spelerNamen }
        if (zonder.size == 1) {
            zetNaam(zonder[0], tekst)
            return spelers[zonder[0]]
        }
        return null
    }

    private fun spelerVan(eid: Int) = spelers.entries.firstOrNull { it.value == eid }?.key

    fun verwerk(regel: String) {
        if (regel.contains(SPEL_MARKER)) {
            SPELERNAAM.find(regel)?.let {
                val pid = it.groupValues[1].toInt()
                val naam = it.groupValues[2].trim()
                zetNaam(pid, naam)
                if (!bezig) namenVoorSpel[pid] = naam
                return
            }
        }
        val start = regel.indexOf(POWER_MARKER)
        if (start < 0) return
        val rest = regel.substring(start + POWER_MARKER.length).trim()

        // Eerst goedkoop op het begin van de regel kiezen, dan pas één (verankerde) regex.
        when {
            rest == "CREATE_GAME" -> startSpel()
            // Regels als "tag=ZONE value=DECK" horen bij de laatst aangemaakte/getoonde entiteit.
            // (Alle regels binnen een BLOCK zijn ingesprongen, dus inspringing zegt niets.)
            rest.startsWith("tag=") -> {
                val t = R_TAG.find(rest)
                if (t != null) huidige?.let { zetTag(it, t.groupValues[1], t.groupValues[2], inBlok = true) }
            }
            rest.startsWith("TAG_CHANGE") -> { huidige = null; tagChange(rest) }
            rest.startsWith("BLOCK_START") -> { huidige = null; blokStart(rest) }
            rest.startsWith("BLOCK_END") -> {
                huidige = null
                if (blokken.isNotEmpty()) blokken.removeAt(blokken.size - 1)
            }
            rest.startsWith("SHOW_ENTITY") -> huidige = toonEntiteit(R_SHOW, rest)
            rest.startsWith("CHANGE_ENTITY") -> huidige = toonEntiteit(R_CHANGE, rest)
            rest.startsWith("FULL_ENTITY") -> volledigeEntiteit(rest)
            rest.startsWith("HIDE_ENTITY") -> { huidige = null; verberg(rest) }
            rest.startsWith("GameEntity") -> huidige = spelEntiteit(rest)
            rest.startsWith("Player") -> huidige = spelerEntiteit(rest)
            // Onbekende regelsoorten (META_DATA, SUB_SPELL_START, ...) sluiten de tag-lijst af.
            else -> huidige = null
        }
    }

    private fun spelEntiteit(rest: String): Entiteit? {
        val m = R_GAME.find(rest) ?: return null
        val id = m.groupValues[1].toInt()
        zetGameId(id)
        return entiteit(id)
    }

    private fun spelerEntiteit(rest: String): Entiteit? {
        val m = R_SPELER.find(rest) ?: return null
        val eid = m.groupValues[1].toInt()
        zetSpeler(m.groupValues[2].toInt(), eid)
        return entiteit(eid)
    }

    private fun volledigeEntiteit(rest: String) {
        val m = R_FULL.find(rest)
        if (m == null) { huidige = null; return }
        // Let op: kan de entiteit niet bepaald worden, dan blijft 'huidige' staan (zoals altijd al).
        val eid = m.groupValues[1].toIntOrNull() ?: verwijzing(m.groupValues[2]) ?: return
        val e = entiteit(eid)
        zetCardId(e, m.groupValues[3])
        if (!opzet) markeerAlsGemaakt(e, blokken.lastOrNull()?.second)
        huidige = e
    }

    private fun toonEntiteit(patroon: Regex, rest: String): Entiteit? {
        val m = patroon.find(rest) ?: return null
        val eid = verwijzing(m.groupValues[1]) ?: return null
        val e = entiteit(eid)
        zetCardId(e, m.groupValues[2])
        return e
    }

    private fun verberg(rest: String) {
        val m = R_HIDE.find(rest) ?: return
        val eid = verwijzing(m.groupValues[1]) ?: return
        zetTag(entiteit(eid), m.groupValues[2], m.groupValues[3], inBlok = false)
    }

    private fun tagChange(rest: String) {
        val m = R_TAG_CHANGE.find(rest) ?: return
        val eid = verwijzing(m.groupValues[1]) ?: return
        zetTag(entiteit(eid), m.groupValues[2], m.groupValues[3], inBlok = false)
    }

    private fun blokStart(rest: String) {
        val m = R_BLOCK.find(rest) ?: return
        opzet = false
        val soort = m.groupValues[1]
        val eid = verwijzing(m.groupValues[2])
        blokken.add(soort to eid)
        if (soort == "PLAY" && eid != null) gespeeldDoor(entiteit(eid))
    }

    // ================================================================ afgeleide gegevens

    /** Entiteiten van speler [p] in zone [z] (leeg als p null is). */
    private fun bak(p: Int?, z: Zone): Set<Entiteit> =
        if (p == null) emptySet() else index[p]?.get(z) ?: emptySet()

    /** Alle entiteiten van speler [p] die een zone hebben, op entiteit-id. */
    private fun vanSpeler(p: Int): List<Entiteit> =
        index[p]?.values?.flatten()?.sortedBy { it.id } ?: emptyList()

    fun deckGrootte(p: Int?) = bak(p, Zone.DECK).count { it.type != KaartType.ENCHANTMENT }

    /** Resterende kaarten van je eigen deck, gesorteerd op kosten. */
    fun eigenResterend(): List<DeckRij> {
        val mij = ik
        val uitDeck = HashMap<String, Int>()
        val extra = LinkedHashMap<String, Int>()
        if (mij != null) for (e in vanSpeler(mij)) {
            if (e.type == KaartType.ENCHANTMENT || e.cardId.isEmpty()) continue
            if (e.herkomst == Herkomst.DECK && e.zone != Zone.DECK) uitDeck.merge(e.cardId, 1, Int::plus)
            else if (e.herkomst != Herkomst.DECK && e.zone == Zone.DECK) extra.merge(e.cardId, 1, Int::plus)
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

    fun hand(p: Int?): List<HandKaart> = bak(p, Zone.HAND)
        .sortedWith(compareBy<Entiteit> { it.getal(GetalTag.ZONE_POSITION) }.thenBy { it.id })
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
        (p?.let { gespeeld[it] } ?: emptyList<Pair<Int, Int>>()).mapNotNull { (b, eid) ->
            entiteiten[eid]?.let { b to (if (it.cardId.isNotEmpty()) naam(it.cardId) else "onbekend") }
        }

    private fun spelerEnHeld(p: Int?): Pair<Entiteit?, Entiteit?> {
        val speler = p?.let { spelers[it] }?.let { entiteiten[it] }
        val held = speler?.let { entiteiten[it.getal(GetalTag.HERO_ENTITY)] }
        return speler to held
    }

    /** Geheimen/quests (met voortgang), wapen en betoveringen op held of speler. */
    fun effecten(p: Int?): Effecten {
        val (speler, held) = spelerEnHeld(p)
        val geheimen = bak(p, Zone.SECRET).sortedBy { it.id }.map { e ->
            val totaal = e.getal(GetalTag.QUEST_PROGRESS_TOTAL)
            val voortgang = if (totaal > 0) " (${e.getal(GetalTag.QUEST_PROGRESS)}/$totaal)" else ""
            (if (e.cardId.isNotEmpty()) naam(e.cardId) else "Onbekend geheim") + voortgang
        }
        val wapen = bak(p, Zone.PLAY).filter { it.type == KaartType.WEAPON }.maxByOrNull { it.id }?.let { e ->
            val over = e.getal(GetalTag.DURABILITY) - e.getal(GetalTag.DAMAGE)
            "${naam(e.cardId)} (${e.getal(GetalTag.ATK)}/$over)"
        }
        // Betoveringen horen bij wie ze vastzitten (ATTACHED), niet bij wie ze beheert:
        // daarom alle PLAY-bakken bekijken, van elke eigenaar.
        val doelen = setOfNotNull(speler?.id, held?.id)
        val betoveringen = LinkedHashMap<String, Int>()
        if (doelen.isNotEmpty()) {
            val inSpel = index.values.flatMap { it[Zone.PLAY] ?: emptySet() }.sortedBy { it.id }
            for (e in inSpel) {
                if (e.type == KaartType.ENCHANTMENT && e.cardId.isNotEmpty() && e.getal(GetalTag.ATTACHED) in doelen) {
                    betoveringen.merge(naam(e.cardId), 1, Int::plus)
                }
            }
        }
        return Effecten(geheimen, wapen, betoveringen.toList())
    }

    fun statistieken(p: Int?): LinkedHashMap<String, String> {
        val (speler, held) = spelerEnHeld(p)
        val t = if (p != null && p in 1..2) tellers[p] else GEEN_TELLERS
        fun teller(x: Teller) = t[x.ordinal]
        val s = LinkedHashMap<String, String>()
        if (held != null) {
            val armor = held.getal(GetalTag.ARMOR)
            s["Leven"] = "${held.getal(GetalTag.HEALTH) - held.getal(GetalTag.DAMAGE)}" +
                (if (armor > 0) " +$armor pantser" else "")
        }
        if (speler != null) {
            val mana = speler.getal(GetalTag.RESOURCES)
            s["Mana"] = "${mana - speler.getal(GetalTag.RESOURCES_USED)}/$mana"
        }
        s["Hand"] = "${bak(p, Zone.HAND).size}"
        s["Deck"] = "${deckGrootte(p)}"
        s["Getrokken"] = "${teller(Teller.GETROKKEN)}"
        s["Spreuken gespeeld"] = "${teller(Teller.SPREUKEN)}"
        s["Minions gestorven"] = "${teller(Teller.MINIONS_DOOD)}"
        if (teller(Teller.IN_DECK_GESCHUD) > 0) s["In deck geschud"] = "${teller(Teller.IN_DECK_GESCHUD)}"
        if (speler != null) {
            if (speler.getal(GetalTag.FATIGUE) > 0) s["Vermoeidheid"] = "${speler.getal(GetalTag.FATIGUE)}"
            if (speler.getal(GetalTag.CORPSES) > 0) s["Lijken"] = "${speler.getal(GetalTag.CORPSES)}"
        }
        return s
    }

    companion object {
        private const val SPEL_MARKER = "GameState.DebugPrintGame() - "
        private const val POWER_MARKER = "GameState.DebugPrintPower() - "
        private val SPELERNAAM = Regex("""GameState\.DebugPrintGame\(\) - PlayerID=(\d+), PlayerName=(.*)$""")
        // Met '^' verankerd: Java probeert een verankerd patroon alleen op positie 0.
        private val R_GAME = Regex("""^GameEntity EntityID=(\d+)""")
        private val R_SPELER = Regex("""^Player EntityID=(\d+) PlayerID=(\d+)""")
        private val R_FULL = Regex("""^FULL_ENTITY - (?:Creating|Updating) (?:ID=(\d+)|Entity=(.+?)) CardID=(\S*)""")
        private val R_SHOW = Regex("""^SHOW_ENTITY - Updating Entity=(.+) CardID=(\S*)$""")
        private val R_CHANGE = Regex("""^CHANGE_ENTITY - Updating Entity=(.+) CardID=(\S*)$""")
        private val R_HIDE = Regex("""^HIDE_ENTITY - Entity=(.+) tag=(\S+) value=(\S+)""")
        private val R_TAG_CHANGE = Regex("""^TAG_CHANGE Entity=(.+) tag=(\S+) value=(\S+)""")
        private val R_TAG = Regex("""tag=(\S+) value=(\S+)""")
        private val R_BLOCK = Regex("""^BLOCK_START BlockType=(\S+) Entity=(.+?) EffectCardId=""")
        private val R_ID = Regex("""(?:^|[\s\[])id=(\d+)""")
        private val GEEN_TELLERS = IntArray(Teller.entries.size)
    }
}

package nl.hsoverlay.spel

import java.util.Base64

/** Hearthstone-deckcodes (de tekst van 'Deck kopiëren') decoderen. */
object DeckCode {
    private val CODE = Regex("^AA[A-Za-z0-9+/=]{10,}$")

    data class Deck(val format: Int, val helden: List<Int>, val kaarten: Map<Int, Int>)

    /** Haalt de code uit geplakte tekst; regels met # (naam, mana-curve) worden overgeslagen. */
    fun zoekCode(tekst: String): String? =
        tekst.lineSequence().map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") && CODE.matches(it) }

    fun decodeer(code: String): Deck {
        val schoon = code.trim()
        val data = Base64.getDecoder().decode(schoon + "=".repeat((4 - schoon.length % 4) % 4))
        var i = 0
        fun vi(): Int {
            var waarde = 0
            var shift = 0
            while (true) {
                if (i >= data.size) throw IllegalArgumentException("Deckcode is te kort")
                val b = data[i++].toInt() and 0xFF
                waarde = waarde or ((b and 0x7F) shl shift)
                shift += 7
                if (b and 0x80 == 0) return waarde
            }
        }
        require(vi() == 0) { "Ongeldige deckcode" }
        vi() // versie
        val format = vi()
        val helden = List(vi()) { vi() }
        val kaarten = LinkedHashMap<Int, Int>()
        repeat(vi()) { kaarten[vi()] = 1 }
        repeat(vi()) { kaarten[vi()] = 2 }
        repeat(vi()) { val dbf = vi(); kaarten[dbf] = vi() }
        // Daarna kan nog een 'sideboard'-sectie volgen; die negeren we.
        return Deck(format, helden, kaarten)
    }

    /** Omgekeerd; vooral voor tests. */
    fun codeer(helden: List<Int>, kaarten: Map<Int, Int>, format: Int = 2): String {
        val out = java.io.ByteArrayOutputStream()
        fun vi(n0: Int) {
            var n = n0
            while (true) {
                val b = n and 0x7F
                n = n ushr 7
                out.write(if (n != 0) b or 0x80 else b)
                if (n == 0) return
            }
        }
        out.write(0); vi(1); vi(format)
        vi(helden.size); helden.forEach { vi(it) }
        val enkel = kaarten.filter { it.value == 1 }.keys.sorted()
        val dubbel = kaarten.filter { it.value == 2 }.keys.sorted()
        val meer = kaarten.filter { it.value > 2 }.toSortedMap()
        vi(enkel.size); enkel.forEach { vi(it) }
        vi(dubbel.size); dubbel.forEach { vi(it) }
        vi(meer.size); meer.forEach { (d, n) -> vi(d); vi(n) }
        return Base64.getEncoder().encodeToString(out.toByteArray())
    }
}

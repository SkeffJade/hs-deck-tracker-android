package nl.hsoverlay

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

/**
 * Voert shell-commando's uit met de rechten van Shizuku (dezelfde als ADB).
 * Zo kunnen we Hearthstone's logbestanden in Android/data lezen, wat gewone apps
 * sinds Android 11 niet meer mogen.
 */
object Shell {
    const val VERZOEK_CODE = 4242

    fun draait(): Boolean = try { Shizuku.pingBinder() } catch (e: Throwable) { false }

    fun heeftToestemming(): Boolean = draait() && !Shizuku.isPreV11() &&
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

    fun vraagToestemming() {
        if (draait() && !heeftToestemming()) Shizuku.requestPermission(VERZOEK_CODE)
    }

    fun status(): String = when {
        !draait() -> "Shizuku draait niet"
        Shizuku.isPreV11() -> "Shizuku is te oud; werk het bij"
        !heeftToestemming() -> "Shizuku draait, maar deze app heeft nog geen toestemming"
        else -> "Shizuku OK"
    }

    /** Shizuku.newProcess is in API 13 niet publiek; daarom via reflectie. */
    private val newProcess by lazy {
        Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java,
        ).apply { isAccessible = true }
    }

    /** Start een commando (via sh -c) en geef het Process terug. */
    fun start(commando: String): Process {
        check(heeftToestemming()) { status() }
        return newProcess.invoke(null, arrayOf("sh", "-c", commando), null, null) as Process
    }

    /** Voert een commando uit en geeft (exitcode, uitvoer) terug. */
    fun voerUit(commando: String): Pair<Int, String> {
        val p = start(commando)
        val uit = p.inputStream.bufferedReader().readText()
        val fout = p.errorStream.bufferedReader().readText()
        val code = p.waitFor()
        return code to (uit + fout).trim()
    }
}

package nl.hsoverlay

import android.app.Application

/** Vangt crashes op, zodat ze bij de volgende start gemeld kunnen worden. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val standaard = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, fout ->
            FoutMelder.bewaarCrash(this, fout)
            standaard?.uncaughtException(thread, fout)
        }
        FoutMelder.meldOpgeslagenCrash(this)
    }
}

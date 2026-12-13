package app.hausrunde

import android.content.Context
import app.hausrunde.ble.Ble
import java.io.File

/** Prozessweite Objekte (Bluetooth-Verbindungen überleben den Wechsel zwischen den Activities). */
object Hub {
    lateinit var prefs: Prefs; private set
    lateinit var ble: Ble; private set
    lateinit var rides: Rides; private set
    lateinit var strava: Strava; private set
    lateinit var rydr: Strava; private set
    /** Dienste, zu denen Fahrten hochgeladen werden */
    val services get() = listOf(strava, rydr)
    lateinit var routesDir: File; private set

    fun init(ctx: Context) {
        if (::ble.isInitialized) return
        val app = ctx.applicationContext
        prefs = Prefs(app)
        ble = Ble(app, prefs)
        rides = Rides(app.filesDir)
        strava = Strava(app, prefs, rides, Strava.STRAVA, "Strava") { ble.log(it) }
        rydr = Strava(app, prefs, rides, Strava.RYDR, "Rydr") { ble.log(it) }
        routesDir = File(app.filesDir, "routes").apply { mkdirs() }
    }
}

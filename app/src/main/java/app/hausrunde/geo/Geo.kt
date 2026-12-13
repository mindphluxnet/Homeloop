package app.hausrunde.geo

import app.hausrunde.route.Route
import java.io.File
import java.net.HttpURLConnection

/**
 * Lädt Straßen (OpenStreetMap über Overpass) und Höhen (Terrarium-Kacheln) für den Korridor um die
 * Strecke und speichert sie unter `filesDir/geo` bzw. `filesDir/dem`. Beim zweiten Mal geht es offline.
 */
object Geo {
    /** Umkreis um die Strecke in m */
    const val RADIUS = 550
    internal val PUBLIC = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
    )

    /** Eigener Server (Einstellungen), z. B. „http://192.168.1.20:12345“; wird zuerst gefragt. */
    @Volatile var ownServer = ""

    internal fun own(): String? {
        var u = ownServer.trim().trimEnd('/')
        if (u.isEmpty()) return null
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://$u"
        if (!u.endsWith("/api/interpreter")) u += "/api/interpreter"
        return u
    }
    internal const val TERRARIUM = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium"
    internal const val UA = "Homeloop/1.0 (Android; +https://github.com/mindphluxnet/Homeloop)"

    /** Vom Nutzer übersprungen: restliche Abfragen sofort abbrechen (nichts wird zwischengespeichert). */
    @Volatile var skipped = false; internal set
    @Volatile internal var conn: HttpURLConnection? = null

    fun skip() { skipped = true; conn?.disconnect() }

    fun load(route: Route, filesDir: File, status: (String) -> Unit, log: (String) -> Unit): GeoData? {
        skipped = false
        // Landschaft zuerst: Windräder stehen weit außerhalb des Korridors und brauchen dort Höhendaten
        val features = try {
            loadFeatures(route, File(filesDir, "geo"), status, log)
        } catch (e: Exception) { log("Landschaft: ${e.message}"); null }
        val extra = features?.turbines?.map { floatArrayOf(it.x, it.z) } ?: emptyList()
        val nrw = try {
            Nrw.load(route, File(filesDir, "dgm_nrw"), RADIUS + 250f, extra, status, log)
        } catch (e: Exception) { log("DGM NRW: ${e.message}"); null }
        val ni = try {
            Ni.load(route, File(filesDir, "dgm_ni"), RADIUS + 250f, extra, nrw, status, log)
        } catch (e: Exception) { log("DGM NI: ${e.message}"); null }
        val srtm = try {
            loadDem(route, File(filesDir, "dem"), extra, status, log)
        } catch (e: Exception) { log("Höhendaten: ${e.message}"); emptyMap() }
        val dem = if (nrw == null && ni == null && srtm.isEmpty()) null else Dem(srtm, nrw, ni)
        if (dem != null) {
            // Diagnose: Streckenhöhe − Modell (Mittel, Streuung)
            val d = ArrayList<Double>()
            for (i in 0 until route.n step 10) {
                val ll = route.toLatLon(route.x[i], route.z[i])
                val v = dem.at(ll[0], ll[1]); if (!v.isNaN()) d.add((route.h[i] - v).toDouble())
            }
            if (d.isNotEmpty()) {
                val m = d.average(); val sd = kotlin.math.sqrt(d.sumOf { (it - m) * (it - m) } / d.size)
                log(String.format(java.util.Locale.GERMANY, "Höhe Strecke − Modell%s: Ø %.1f m, Streuung %.1f m",
                    listOfNotNull(nrw?.let { "NRW" }, ni?.let { "NI" }).joinToString("+").let { if (it.isEmpty()) " (SRTM)" else " (DGM $it)" }, m, sd))
            }
        }
        val ways = try {
            loadWays(route, File(filesDir, "geo"), status, log)
        } catch (e: Exception) { log("Kartendaten: ${e.message}"); null }
        val areas = try {
            loadAreas(route, File(filesDir, "geo"), status, log)
        } catch (e: Exception) { log("Wald/Wasser: ${e.message}"); null }
        val buildings = try {
            loadBuildings(route, File(filesDir, "geo"), status, log)
        } catch (e: Exception) { log("Gebäude: ${e.message}"); null }
        val places = try {
            loadPlaces(route, File(filesDir, "geo"), status, log)
        } catch (e: Exception) { log("Orte: ${e.message}"); null }
        val water = try {
            loadRailWater(route, File(filesDir, "geo"), status, log)
        } catch (e: Exception) { log("Bahn/Bäche: ${e.message}"); null }
        if (dem == null && ways == null && areas == null && buildings == null) return null
        return GeoData(ways ?: emptyList(), dem, areas, buildings, places, features,
            water?.rails ?: emptyList(), water?.streams ?: emptyList(), water?.crossings ?: emptyList(), water?.masts ?: emptyList())
    }

    // ---------------- Landschaft ----------------

    /** Windräder: so weit wie die Sicht (Dunst bis 1,7 km), mit etwas Reserve */
    internal const val WIND_RADIUS = 2000f

    // ---------------- Gebäude ----------------

    /** Gebäude nur im näheren Umkreis (weiter weg verschluckt sie ohnehin der Dunst) */
    internal const val BUILDING_RADIUS = 350f

    /** Gebäude je Abschnitt dieser Streckenlänge abfragen (kleine Antworten, einzeln gespeichert) */
    internal const val BUILDING_CHUNK = 10_000.0

    /** Zwischengespeicherte Kartendaten nach so vielen Tagen neu holen (der eigene Overpass-Server ist schnell) */
    internal const val REFRESH_MS = 7L * 24 * 3600 * 1000

    internal const val QCELL = 500f

}

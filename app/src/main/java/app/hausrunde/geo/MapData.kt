package app.hausrunde.geo

import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.tan

/** Weg in lokalen Metern; y = NaN außer bei Brücken (feste Höhe). */
/**
 * [oneway]: Einbahnweg (Richtung = Fahrtrichtung, etwa eine Richtungsfahrbahn oder ein Kreisel);
 * [noBike]: für Räder gesperrt bzw. Radwegpflicht (`bicycle=no|use_sidepath`, Autobahn).
 */
/**
 * [name]: Straßenname bzw. Nummer („L 545“); [id]: OSM-Id; [electric]: Bahnstrecke mit Oberleitung.
 * [routes]: Radrouten, zu denen der Weg gehört (wird nach dem Laden gesetzt).
 * [nodes]: OSM-Knoten je Punkt (nur unveränderte Wege aus den Kartendaten; Kopien mit neuer Geometrie haben keine),
 * [layer]: OSM-Ebene (Brücken > 0, Tunnel < 0).
 * [crossing]: Fußweg-Querung einer Fahrbahn – nur als Verbindung im Netz (Radweg ↔ Fahrbahn), wird nicht gezeichnet.
 * [marked]: Fahrbahnmarkierungen (false bei lane_markings=no), [lanes]: Spurzahl laut OSM (0 = unbekannt).
 * [reversed]: Punkte gegen die OSM-Richtung gespeichert (oneway=-1) – wichtig für direction=forward/backward an Knoten.
 */
class Way(val kind: Int, val x: FloatArray, val z: FloatArray, val bridge: Boolean, val half: Float = Kind.HALF[kind],
          val oneway: Boolean = false, val noBike: Boolean = false, val lit: Boolean = false,
          val name: String? = null, val id: Long = 0, val electric: Boolean = false,
          val nodes: LongArray? = null, val layer: Int = 0, val crossing: Boolean = false,
          val marked: Boolean = true, val lanes: Int = 0, val reversed: Boolean = false) {
    var y: FloatArray? = null
    var routes: String? = null
    /** geschlossener Ring (Kreisel) */
    val closed get() = x.size > 3 && x[0] == x[x.size - 1] && z[0] == z[z.size - 1]
    fun copy(x: FloatArray, z: FloatArray) = Way(kind, x, z, bridge, half, oneway, noBike, lit, name, id, electric, layer = layer, crossing = crossing, marked = marked, lanes = lanes).also { it.routes = routes }
}

/**
 * Höhenmodell: amtliches DGM NRW bzw. Niedersachsen (ohne Bäume/Gebäude), sonst Terrarium-Kacheln (AWS Open Data, SRTM-basiert,
 * Zoom [Dem.Z]; misst Baumkronen und Dächer teilweise mit).
 */
class Dem(private val tiles: Map<Long, FloatArray>, private val nrw: Nrw?, private val ni: Ni? = null) {
    /** Höhe in m, NaN wenn keine Daten */
    fun at(lat: Double, lon: Double): Float {
        nrw?.at(lat, lon)?.let { if (!it.isNaN()) return it }
        ni?.at(lat, lon)?.let { if (!it.isNaN()) return it }
        val n = (1 shl Z) * 256.0
        val px = (lon + 180.0) / 360.0 * n - 0.5
        val py = (1.0 - asinh(tan(Math.toRadians(lat))) / PI) / 2.0 * n - 0.5
        val ix = floor(px).toInt(); val iy = floor(py).toInt()
        val fx = (px - ix).toFloat(); val fy = (py - iy).toFloat()
        val a = pix(ix, iy); val b = pix(ix + 1, iy); val c = pix(ix, iy + 1); val d = pix(ix + 1, iy + 1)
        return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy
    }

    /** nur amtliches DGM (NRW, Niedersachsen), NaN sonst – Terrarium ist für Straßenhöhen zu grob */
    fun fine(lat: Double, lon: Double): Float {
        nrw?.at(lat, lon)?.let { if (!it.isNaN()) return it }
        ni?.at(lat, lon)?.let { if (!it.isNaN()) return it }
        return Float.NaN
    }

    private fun pix(x: Int, y: Int): Float {
        val t = tiles[key(x shr 8, y shr 8)] ?: return Float.NaN
        return t[(y and 255) * 256 + (x and 255)]
    }

    companion object {
        const val Z = 13
        fun key(tx: Int, ty: Int) = (tx.toLong() shl 32) or (ty.toLong() and 0xFFFFFFFFL)
    }
}

/**
 * [rails]/[streams]: Gleise und Bäche (nur Darstellung, nicht zum Einpassen der Strecke); [crossings]: Bahnübergänge;
 * [masts]: eingetragene Oberleitungsmasten (x, z)
 */
class GeoData(val ways: List<Way>, val dem: Dem?, val areas: Areas?, val buildings: Buildings?, val places: Places?, val features: Features?,
              val rails: List<Way> = emptyList(), val streams: List<Way> = emptyList(), val crossings: List<Crossing> = emptyList(),
              val masts: List<FloatArray> = emptyList())

/** Gleise, Bäche, Bahnübergänge und Oberleitungsmasten (x, z) aus einer Abfrage */
class RailWater(val rails: List<Way>, val streams: List<Way>, val crossings: List<Crossing>, val masts: List<FloatArray>)

/** Bahnübergang (OSM-Knoten railway=level_crossing|crossing): Schranken, Blinklicht */
class Crossing(val x: Float, val z: Float, val barrier: Boolean, val light: Boolean)

package app.hausrunde.render

import app.hausrunde.render.World.Piece
import app.hausrunde.render.World.Companion.ROAD_HALF
import app.hausrunde.geo.Kind
import app.hausrunde.route.Route
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

private const val PIECE_POINTS = 100

/**
 * Streckenband, wo [roads] es nicht zeichnet: Stücke ohne Weg im Netz und Sprünge zwischen Wegen, die in OSM
 * nicht verbunden sind (Pfad endet neben der Straße) – schmal wie ein Weg; ohne Netz die ganze Strecke nach
 * ihrer Art.
 */
internal fun buildRoad(route: Route, roads: Roads?): List<Piece> {
    val onlyOff = roads != null
    // Segment i liegt (außer auf Brücken) irgendwo mehr als 1,5 m neben jeder gezeichneten Fahrbahn
    fun jump(i: Int): Boolean {
        if (roads == null || ((route.kind?.get(i)?.toInt() ?: 0) and Kind.BRIDGE) != 0) return false
        for (t in floatArrayOf(0.25f, 0.5f, 0.75f)) {
            val x = route.x[i] + (route.x[i + 1] - route.x[i]) * t; val z = route.z[i] + (route.z[i + 1] - route.z[i]) * t
            if (!roads.covered(x, z, 1.5f)) return true
        }
        return false
    }
    val out = ArrayList<Piece>()
    var start = 0
    while (start < route.n - 1) {
        // Stücke enden an der Grenze eines Teils (Abzweige liegen dahinter, ohne Verbindung)
        val pe = route.partEnd(start)
        if (pe <= start) { start = pe + 1; continue }
        val end = min(start + PIECE_POINTS, pe)
        val vb = VB((end - start) * 6)
        var cy = 0f
        for (i in start until end) {
            cy += route.h[i]
            val ki = route.kind?.get(i)?.toInt() ?: -1; val kj = route.kind?.get(i + 1)?.toInt() ?: -1
            val off = (ki >= 0 && (ki and Kind.OFF) != 0) || (kj >= 0 && (kj and Kind.OFF) != 0) || (onlyOff && route.joined(i) && jump(i))
            if (onlyOff && !off) continue
            val k = if (off) Kind.CYCLE else if (ki < 0) -1 else ki and Kind.MASK
            val hw = if (off) Ground.OFF_HALF else if (k < 0) ROAD_HALF else Kind.HALF[k]
            val c = Kind.COLOR[if (k < 0) Kind.MAJOR else k]
            strip(vb, route, i, side(route, i), side(route, i + 1), -hw, hw, 0f, c[0], c[1], c[2],
                if (k < 0 || Kind.PAVED[k]) Gl.MAT_ASPHALT else Gl.MAT_PLAIN)
        }
        val mid = (start + end) / 2
        val count = vb.count
        if (count > 0) out.add(Piece(route.x[mid], cy / (end - start), route.z[mid], vb.finish(), count, start * Route.STEP, end * Route.STEP))
        start = if (end == pe) pe + 1 else end
    }
    return out
}

/** Querrichtung (rechts) am Punkt i */
private fun side(route: Route, i: Int): FloatArray {
    val h = route.heading(i)
    // Richtung (sin h, cos h) → rechts davon (−cos h, sin h) bei z = −Nord
    return floatArrayOf(-cos(h), sin(h))
}

/** Streifen von l0 bis l1 quer zur Strecke im Stück i → i+1 */
private fun strip(vb: VB, r: Route, i: Int, a: FloatArray, b: FloatArray, l0: Float, l1: Float, dy: Float, cr: Float, cg: Float, cb: Float, mat: Float) {
    val j = i + 1
    fun pt(t: Float, l: Float): FloatArray {
        val sx = a[0] + (b[0] - a[0]) * t; val sz = a[1] + (b[1] - a[1]) * t
        return floatArrayOf(r.x[i] + (r.x[j] - r.x[i]) * t + sx * l, r.h[i] + (r.h[j] - r.h[i]) * t + dy, r.z[i] + (r.z[j] - r.z[i]) * t + sz * l)
    }
    quad(vb, pt(0f, l0), pt(0f, l1), pt(1f, l1), pt(1f, l0), cr, cg, cb, mat)
}

/**
 * Viereck a-b-c-d mit echter, nach oben zeigender Flächennormale. Eine pauschale (0, 1, 0) wird
 * an Anstiegen über Kamerahöhe als Unterseite schattiert (fast schwarz → „schwebende Platte“).
 */
fun quad(vb: VB, a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray, cr: Float, cg: Float, cb: Float, mat: Float) {
    val ux = c[0] - a[0]; val uy = c[1] - a[1]; val uz = c[2] - a[2]
    val vx = d[0] - b[0]; val vy = d[1] - b[1]; val vz = d[2] - b[2]
    var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
    val l = sqrt(nx * nx + ny * ny + nz * nz)
    if (l < 1e-6f) { nx = 0f; ny = 1f; nz = 0f } else { nx /= l; ny /= l; nz /= l }
    if (ny < 0) { nx = -nx; ny = -ny; nz = -nz }
    for (p in arrayOf(a, b, c, a, c, d)) vb.put(p[0], p[1], p[2], nx, ny, nz, cr, cg, cb, mat)
}

package app.hausrunde.render

import app.hausrunde.geo.Kind
import app.hausrunde.geo.RoadGraph
import kotlin.math.sqrt

/**
 * Linien der Netzkanten mit Darstellungshöhen: die Wegpunkte und dazu die Stützpunkte der Straßenhöhen (≤ 4 m) –
 * gemeinsame Grundlage für Gelände ([Ground]) und Fahrbahn ([Roads]), damit beide genau aufeinander passen.
 * [prof]: Stützpunkte (Lage, Höhe in echten Metern) je Kante, [show]: echte → Darstellungshöhe.
 */
class RoadLines(val g: RoadGraph, prof: (Int) -> Pair<FloatArray, FloatArray>, show: (Float) -> Float) {
    val s: Array<FloatArray>
    val x: Array<FloatArray>
    val z: Array<FloatArray>
    val h: Array<FloatArray>

    init {
        val n = g.edgeCount
        val ss = arrayOfNulls<FloatArray>(n); val xs = arrayOfNulls<FloatArray>(n)
        val zs = arrayOfNulls<FloatArray>(n); val hs = arrayOfNulls<FloatArray>(n)
        for (e in 0 until n) {
            val w = g.ways[g.way[e]]
            val m = g.j1[e] - g.j0[e] + 1
            val cum = FloatArray(m)
            for (q in 1 until m) {
                val j = g.j0[e] + q
                val dx = w.x[j] - w.x[j - 1]; val dz = w.z[j] - w.z[j - 1]
                cum[q] = cum[q - 1] + sqrt(dx * dx + dz * dz)
            }
            val (sp, sh) = prof(e)
            // Lagen zusammenführen (aufsteigend, ohne Fast-Doppelte)
            val out = FloatArray(m + sp.size)
            var k = 0; var a = 0; var b = 0
            while (a < m || b < sp.size) {
                val v = if (b >= sp.size || (a < m && cum[a] <= sp[b])) cum[a++] else sp[b++]
                if (k > 0 && v - out[k - 1] < 0.05f) continue
                out[k++] = v
            }
            val sv = out.copyOf(k)
            sv[k - 1] = cum[m - 1]
            val xv = FloatArray(k); val zv = FloatArray(k); val hv = FloatArray(k)
            var p = 0; var q = 0
            for (i in 0 until k) {
                val t = sv[i]
                while (p < m - 2 && cum[p + 1] < t) p++
                val l = (cum[p + 1] - cum[p]).coerceAtLeast(1e-6f)
                val f = ((t - cum[p]) / l).coerceIn(0f, 1f)
                val j = g.j0[e] + p
                xv[i] = w.x[j] + (w.x[j + 1] - w.x[j]) * f; zv[i] = w.z[j] + (w.z[j + 1] - w.z[j]) * f
                while (q < sp.size - 2 && sp[q + 1] < t) q++
                val hh = if (sp.size < 2) sh[0] else {
                    val lq = (sp[q + 1] - sp[q]).coerceAtLeast(1e-6f)
                    sh[q] + (sh[q + 1] - sh[q]) * ((t - sp[q]) / lq).coerceIn(0f, 1f)
                }
                hv[i] = show(hh)
            }
            ss[e] = sv; xs[e] = xv; zs[e] = zv; hs[e] = hv
        }
        s = Array(n) { ss[it]!! }; x = Array(n) { xs[it]!! }; z = Array(n) { zs[it]!! }; h = Array(n) { hs[it]!! }
    }

    /** Kante wird gezeichnet (Fußweg-Querungen dienen nur als Verbindung) */
    fun drawn(e: Int): Boolean { val w = g.ways[g.way[e]]; return !w.crossing && w.kind < Kind.RAIL }
    fun half(e: Int) = g.ways[g.way[e]].half
    fun bridge(e: Int) = g.ways[g.way[e]].bridge
}

/**
 * Gezeichnetes Gelände für die Böschungsstreifen an Bandrändern: Höhe des Netzes, Bodenfarbe (r, g, b) und ob die
 * Stelle nah genug an der Strecke liegt (weiter weg fällt eine Lücke nicht auf, die Streifen kosten aber Speicher)
 */
class Verge(val height: (Float, Float) -> Float, val near: (Float, Float) -> Boolean, val color: (Float, Float, FloatArray) -> Unit)

package app.hausrunde.geo

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Straßenhöhen für das ganze Netz (echte Meter): eine Unbekannte je Knoten (gemeinsam für alle anschließenden Wege –
 * an Kreuzungen also von selbst gleich hoch) und je Stützpunkt alle ≤ [STEP] m entlang der Kanten. Gesucht ist die
 * Höhenlinie, die dem DGM folgt und dabei glatt ist (Datenterm + Glättung zwischen Nachbarn, gelöst mit SOR):
 * - amtliches DGM (NRW/NI, Gelände ohne Bewuchs, Straßenkörper enthalten) voll gewichtet,
 * - sonst das grobe Höhenmodell (SRTM) schwach – also stark geglättet,
 * - auf Brücken und 6 m in die Rampen hinein gar nicht (das DGM zeigt dort das Tal bzw. verschmiert die Kante):
 *   dort ergibt sich die Höhe aus den Rampen, linear über die Brücke.
 */
class RoadHeights(private val g: RoadGraph, dem: Dem, toLatLon: (Float, Float) -> DoubleArray, log: (String) -> Unit = {}) {
    /** je Kante: Lage der Stützpunkte (m ab Anfangsknoten, erster = 0, letzter = Länge) und Index der Unbekannten */
    private val pos: Array<FloatArray>
    private val ids: Array<IntArray>
    /** Lösung je Unbekannter */
    private val h: FloatArray
    /** OSM-Weg-Id → Kanten */

    init {
        val t0 = System.currentTimeMillis()
        val nNodes = g.nodeCount
        var next = nNodes
        val ps = arrayOfNulls<FloatArray>(g.edgeCount)
        val is_ = arrayOfNulls<IntArray>(g.edgeCount)
        for (e in 0 until g.edgeCount) {
            val l = g.len[e]
            val k = maxOf(1, ceil(l / STEP).toInt())
            ps[e] = FloatArray(k + 1) { l * it / k }
            is_[e] = IntArray(k + 1) { q -> when (q) { 0 -> g.from[e]; k -> g.to[e]; else -> next++ } }
        }
        pos = Array(g.edgeCount) { ps[it]!! }
        ids = Array(g.edgeCount) { is_[it]!! }
        val n = next
        // Daten und Gewichte
        val d = FloatArray(n); val w = FloatArray(n)
        val bridgeNode = BooleanArray(nNodes)
        for (e in 0 until g.edgeCount) if (g.ways[g.way[e]].bridge) { bridgeNode[g.from[e]] = true; bridgeNode[g.to[e]] = true }
        val p = FloatArray(2)
        var official = 0; var coarse = 0; var none = 0
        val done = BooleanArray(n)
        for (e in 0 until g.edgeCount) {
            val bridge = g.ways[g.way[e]].bridge
            val ps0 = pos[e]; val id = ids[e]; val l = g.len[e]
            for (q in ps0.indices) {
                val u = id[q]
                if (done[u]) continue
                done[u] = true
                g.pointAt(e, ps0[q], p)
                val ll = toLatLon(p[0], p[1])
                val f = dem.fine(ll[0], ll[1])
                if (!f.isNaN()) { d[u] = f; w[u] = 1f; official++ } else {
                    val c = dem.at(ll[0], ll[1])
                    if (!c.isNaN()) { d[u] = c; w[u] = 0.1f; coarse++ } else { w[u] = 0f; none++ }
                }
                // Brücke und Rampenkante: Höhe aus der Umgebung
                val nearBridgeEnd = (bridgeNode[g.from[e]] && ps0[q] < RAMP) || (bridgeNode[g.to[e]] && l - ps0[q] < RAMP)
                if (bridge || (u < nNodes && bridgeNode[u]) || nearBridgeEnd) w[u] = 0f
            }
        }
        // Nachbarn (Kette entlang jeder Kante; Knoten verbinden die Ketten), Kopplung je nach Abstand
        val nbCount = IntArray(n)
        for (e in 0 until g.edgeCount) { val id = ids[e]; for (q in 0 until id.size - 1) { nbCount[id[q]]++; nbCount[id[q + 1]]++ } }
        val start = IntArray(n + 1)
        for (i in 0 until n) start[i + 1] = start[i] + nbCount[i]
        val nb = IntArray(start[n]); val kw = FloatArray(start[n])
        val fill = IntArray(n)
        for (e in 0 until g.edgeCount) {
            val id = ids[e]; val ps0 = pos[e]
            for (q in 0 until id.size - 1) {
                val a = id[q]; val b = id[q + 1]
                val s = (ps0[q + 1] - ps0[q]).coerceAtLeast(0.5f)
                val k = LAMBDA * (STEP / s) * (STEP / s)
                nb[start[a] + fill[a]] = b; kw[start[a] + fill[a]] = k; fill[a]++
                nb[start[b] + fill[b]] = a; kw[start[b] + fill[b]] = k; fill[b]++
            }
        }
        // Startwerte: Daten, sonst Mittel der Nachbarn mit Daten
        h = FloatArray(n) { if (w[it] > 0f) d[it] else Float.NaN }
        for (pass in 0 until 50) {
            var open = false
            for (i in 0 until n) {
                if (!h[i].isNaN()) continue
                var s = 0f; var c = 0
                for (q in start[i] until start[i + 1]) { val v = h[nb[q]]; if (!v.isNaN()) { s += v; c++ } }
                if (c > 0) h[i] = s / c else open = true
            }
            if (!open) break
        }
        for (i in 0 until n) if (h[i].isNaN()) h[i] = if (w[i] > 0f) d[i] else 0f
        // SOR
        var maxDelta = 0f
        for (it in 0 until ITER) {
            maxDelta = 0f
            for (i in 0 until n) {
                var num = w[i] * d[i]; var den = w[i]
                for (q in start[i] until start[i + 1]) { num += kw[q] * h[nb[q]]; den += kw[q] }
                if (den <= 0f) continue
                val nv = num / den
                val dv = (nv - h[i]) * OMEGA
                h[i] += dv
                if (abs(dv) > maxDelta) maxDelta = abs(dv)
            }
            if (maxDelta < 0.002f) break
        }
        // Diagnose: wie weit liegt die Lösung neben dem amtlichen DGM (ohne Brücken)
        var sum = 0.0; var cnt = 0; var mx = 0f
        for (i in 0 until n) if (w[i] == 1f) { val dd = abs(h[i] - d[i]); sum += dd; cnt++; if (dd > mx) mx = dd }
        log(String.format(Locale.GERMANY,
            "Straßenhöhen: %d Punkte (%.0f %% amtliches DGM, %.0f %% grob, %d ohne), Abweichung zum DGM Ø %.2f m, max. %.1f m, Rest %.3f m, %d ms",
            n, official * 100.0 / n, coarse * 100.0 / n, none, if (cnt > 0) sum / cnt else 0.0, mx, maxDelta, System.currentTimeMillis() - t0))
    }

    /** Höhe auf Kante [e] bei Lage [s] (m ab Anfangsknoten) */
    fun at(e: Int, s: Float): Float {
        val ps = pos[e]; val id = ids[e]
        val sc = s.coerceIn(0f, ps.last())
        var q = 0
        while (q < ps.size - 2 && ps[q + 1] < sc) q++
        val f = ((sc - ps[q]) / (ps[q + 1] - ps[q]).coerceAtLeast(1e-3f)).coerceIn(0f, 1f)
        return h[id[q]] + (h[id[q + 1]] - h[id[q]]) * f
    }

    /** Höhe an Punkt (x, z), auf Kante [e] projiziert */
    fun onEdge(e: Int, x: Float, z: Float): Float = at(e, project(e, x, z)[1])

    /** Stützpunkte der Kante [e]: Lage (m ab Anfangsknoten, aufsteigend) und Höhe */
    fun samples(e: Int): Pair<FloatArray, FloatArray> = pos[e] to FloatArray(ids[e].size) { h[ids[e][it]] }

    /** (Abstand², Lage auf der Kante) des Fußpunkts von (x, z) auf Kante [e] */
    private fun project(e: Int, x: Float, z: Float): FloatArray {
        val w = g.ways[g.way[e]]
        var acc = 0f; var bd = Float.MAX_VALUE; var bs = 0f
        for (j in g.j0[e] until g.j1[e]) {
            val ax = w.x[j]; val az = w.z[j]
            val sx = w.x[j + 1] - ax; val sz = w.z[j + 1] - az
            val l2 = sx * sx + sz * sz
            val l = sqrt(l2)
            val t = if (l2 < 1e-6f) 0f else (((x - ax) * sx + (z - az) * sz) / l2).coerceIn(0f, 1f)
            val px = ax + sx * t - x; val pz = az + sz * t - z
            val dd = px * px + pz * pz
            if (dd < bd) { bd = dd; bs = acc + l * t }
            acc += l
        }
        return floatArrayOf(bd, bs)
    }

    companion object {
        private const val STEP = 4f
        /** Glättung: Kopplung benachbarter Punkte relativ zum Datengewicht (≈ (Glättungslänge / STEP)²) */
        private const val LAMBDA = 4f
        private const val RAMP = 6f
        private const val ITER = 400
        private const val OMEGA = 1.7f
    }
}

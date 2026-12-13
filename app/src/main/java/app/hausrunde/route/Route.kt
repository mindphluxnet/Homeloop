package app.hausrunde.route

import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Aufbereitete Strecke: alle [STEP] m ein Punkt in lokalen Metern
 * (x = Ost, z = −Nord, y = Höhe), geglättet, mit Steigung.
 */
class Route(
    val name: String,
    val x: FloatArray, val z: FloatArray, val h: FloatArray, val grade: FloatArray,
    val lat0: Double, val lon0: Double,
    /** Straßenart je Punkt (siehe [app.hausrunde.geo.Kind]), −1 = unbekannt; null ohne Kartendaten */
    val kind: ByteArray? = null,
    /**
     * Nur für die Weltgeometrie aus mehreren Linien (Strecke + Abzweige, siehe [concat]): erster Punkt jedes
     * Teils (aufsteigend, beginnt mit 0). Zwischen zwei Teilen gibt es kein Streckenstück. null = ein Teil.
     */
    val parts: IntArray? = null,
    /** Abstand der rechten Spurmitte von der Wegmitte je Punkt (m, siehe [laned]); null = Mitte */
    val lane: FloatArray? = null,
) {
    val n get() = x.size
    val length: Double = (n - 1) * STEP
    val ascent: Double = run {
        var a = 0.0
        for (i in 1 until n) { val d = h[i] - h[i - 1]; if (d > 0) a += d }
        a
    }
    val minH = h.minOrNull() ?: 0f
    val maxH = h.maxOrNull() ?: 0f

    /** Position bei Strecke d (m), linear interpoliert. */
    class Pos { var x = 0f; var y = 0f; var z = 0f; var grade = 0f; var heading = 0f; var index = 0 }

    fun at(d: Double, out: Pos = Pos()): Pos {
        val t = (d / STEP).coerceIn(0.0, (n - 1).toDouble())
        val i = minOf(floor(t).toInt(), n - 2).coerceAtLeast(0)
        val f = (t - i).toFloat()
        val j = minOf(i + 1, n - 1)
        out.y = h[i] + (h[j] - h[i]) * f
        out.grade = grade[i] + (grade[j] - grade[i]) * f
        out.index = i
        // Lage auf einer Catmull-Rom-Kurve durch die Punkte (stetige Richtung, keine Knicke alle 5 m), Richtung aus
        // ihrer Tangente; an Teilgrenzen und Enden der Nachbarpunkt gespiegelt
        val p0 = if (i - 1 >= partStart(i)) i - 1 else -1
        val p3 = if (j + 1 <= partEnd(i) && j > i) j + 1 else -1
        if (j == i || !joined(i)) {
            out.x = x[i]; out.z = z[i]; out.heading = heading(i); return out
        }
        val x0 = if (p0 >= 0) x[p0] else 2 * x[i] - x[j]; val z0 = if (p0 >= 0) z[p0] else 2 * z[i] - z[j]
        val x3 = if (p3 >= 0) x[p3] else 2 * x[j] - x[i]; val z3 = if (p3 >= 0) z[p3] else 2 * z[j] - z[i]
        val f2 = f * f; val f3 = f2 * f
        fun cr(a: Float, b: Float, c: Float, d: Float) =
            0.5f * (2 * b + (-a + c) * f + (2 * a - 5 * b + 4 * c - d) * f2 + (-a + 3 * b - 3 * c + d) * f3)
        fun dcr(a: Float, b: Float, c: Float, d: Float) =
            0.5f * ((-a + c) + 2 * (2 * a - 5 * b + 4 * c - d) * f + 3 * (-a + 3 * b - 3 * c + d) * f2)
        out.x = cr(x0, x[i], x[j], x3); out.z = cr(z0, z[i], z[j], z3)
        val tx = dcr(x0, x[i], x[j], x3); val tz = dcr(z0, z[i], z[j], z3)
        out.heading = if (tx * tx + tz * tz > 1e-6f) atan2(tx.toDouble(), tz.toDouble()).toFloat() else heading(i)
        return out
    }

    /** Fahrtrichtung (Winkel in x/z) gemittelt über ±10 m. */
    fun heading(i: Int): Float {
        val a = (i - 2).coerceAtLeast(partStart(i))
        val b = (i + 2).coerceAtMost(partEnd(i))
        return atan2((x[b] - x[a]).toDouble(), (z[b] - z[a]).toDouble()).toFloat()
    }

    /** erster Punkt des Teils, zu dem Punkt i gehört */
    fun partStart(i: Int): Int {
        val p = parts ?: return 0
        var k = java.util.Arrays.binarySearch(p, i)
        if (k < 0) k = -k - 2
        return p[k.coerceAtLeast(0)]
    }

    /** letzter Punkt des Teils, zu dem Punkt i gehört */
    fun partEnd(i: Int): Int {
        val p = parts ?: return n - 1
        var k = java.util.Arrays.binarySearch(p, i)
        if (k < 0) k = -k - 2
        return if (k + 1 < p.size) p[k + 1] - 1 else n - 1
    }

    /** Punkte i und i + 1 bilden ein Streckenstück (nicht über die Grenze zweier Teile hinweg) */
    fun joined(i: Int): Boolean {
        if (i < 0 || i >= n - 1) return false
        val p = parts ?: return true
        return java.util.Arrays.binarySearch(p, i + 1) < 0
    }

    fun toLatLon(px: Float, pz: Float): DoubleArray {
        val lat = lat0 + (-pz / R) * DEG
        val lon = lon0 + (px / (R * cos(Math.toRadians(lat0)))) * DEG
        return doubleArrayOf(lat, lon)
    }

    /** Lat/Lon → lokale Meter (x, z) in derselben Projektion wie die Strecke. */
    fun project(lat: Double, lon: Double, out: FloatArray) {
        out[0] = ((lon - lon0) * R * cos(Math.toRadians(lat0)) / DEG).toFloat()
        out[1] = (-(lat - lat0) * R / DEG).toFloat()
    }

    /**
     * Kopie nur für die Darstellung: Höhen um [k] überhöht (um die tiefste Stelle), Steigung entsprechend.
     * Auf dem Bildschirm wirken echte Steigungen viel flacher als draußen (kein Gleichgewichtssinn, enges Sichtfeld).
     */
    fun exaggerated(k: Float, ref: Float = minH): Route {
        if (k == 1f) return this
        return Route(name, x, z, FloatArray(n) { ref + (h[it] - ref) * k }, FloatArray(n) { grade[it] * k }, lat0, lon0, kind, parts, lane)
    }

    /** Ausschnitt [from] … [to] (einschließlich) als eigene Strecke */
    fun slice(from: Int, to: Int, name: String = this.name): Route = slices(name, listOf(this to from..to))

    /** Höhen ersetzt (Steigung neu berechnet) */
    fun withHeights(nh: FloatArray): Route =
        Route(name, x, z, nh, grades(DoubleArray(n) { nh[it].toDouble() }), lat0, lon0, kind, parts, lane)

    /**
     * Nur für die Darstellung: auf die rechte Spur gelegt ([lane] je Punkt, über ±10 m geglättet – keine Sprünge an
     * Knoten – und höchstens halb so weit wie der Kurvenradius, damit enge Kehren keine Schleife bekommen). Höhe,
     * Steigung und Art bleiben je Punkt (die Fahrbahn ist quer eben); Physik, Profil und Export bleiben auf der Mitte.
     */
    fun laned(): Route {
        val l = lane ?: FloatArray(n)
        val lim = FloatArray(n) { i ->
            val a = (i - 1).coerceAtLeast(partStart(i)); val b = (i + 1).coerceAtMost(partEnd(i))
            var dh = heading(b) - heading(a)
            while (dh > PI) dh -= (2 * PI).toFloat(); while (dh < -PI) dh += (2 * PI).toFloat()
            val r = if (abs(dh) < 1e-4f) Float.MAX_VALUE else ((b - a) * STEP).toFloat() / abs(dh)
            minOf(l[i], 0.5f * r)
        }
        val off = FloatArray(n) { i ->
            val a = (i - 2).coerceAtLeast(partStart(i)); val b = (i + 2).coerceAtMost(partEnd(i))
            var s = 0f
            for (j in a..b) s += lim[j]
            minOf(s / (b - a + 1), lim[i] + 0.3f)
        }
        val nx = FloatArray(n); val nz = FloatArray(n)
        // Parallele: an jedem Punkt entlang der Winkelhalbierenden der rechten Normalen beider Segmente (an Knicken
        // – Abbiegen an Kreuzungen – sonst ein Versatz quer zur neuen Richtung, der Fahrer rutscht in die Kurve)
        fun right(a: Int, b: Int, out: FloatArray): Boolean {
            val dx = x[b] - x[a]; val dz = z[b] - z[a]
            val l = kotlin.math.sqrt(dx * dx + dz * dz)
            if (l < 1e-3f) return false
            // rechts von der Fahrtrichtung (dx, dz) ist (−dz, dx)
            out[0] = -dz / l; out[1] = dx / l
            return true
        }
        val ni = FloatArray(2); val no = FloatArray(2)
        for (i in 0 until n) {
            val hasIn = i > partStart(i) && right(i - 1, i, ni)
            val hasOut = i < partEnd(i) && right(i, i + 1, no)
            var mx: Float; var mz: Float
            when {
                hasIn && hasOut -> {
                    mx = ni[0] + no[0]; mz = ni[1] + no[1]
                    val ml = kotlin.math.sqrt(mx * mx + mz * mz)
                    // ohne Gehrung: außen herum schnitte die Ecke sonst bis an den Rand der neuen Straße
                    if (ml < 1e-3f) { mx = no[0]; mz = no[1] } else { mx /= ml; mz /= ml }
                }
                hasIn -> { mx = ni[0]; mz = ni[1] }
                hasOut -> { mx = no[0]; mz = no[1] }
                else -> { val hd = heading(i); mx = -kotlin.math.cos(hd); mz = kotlin.math.sin(hd) }
            }
            nx[i] = x[i] + mx * off[i]
            nz[i] = z[i] + mz * off[i]
        }
        // Knicke (Abbiegen an Kreuzungen: die OSM-Mitte knickt scharf) als Bogen über etwa ±10 m – sonst dreht sich
        // der Fahrer (Richtung über ±10 m gemittelt) schon vor dem Knick quer und rutscht dann um die Ecke. Höchstens
        // halbe Wegbreite + 0,5 m neben der Spur (enge Ecken auf Pfaden nicht über die Wiese).
        // höchstens so weit neben der Wegmitte (nächstes Stück vor oder nach der Ecke), dass der Fahrer 0,3 m vor dem
        // Rand bleibt – innen in der Kurve liegt schon die rechte Spur
        val maxDev = FloatArray(n) { i ->
            val k = kind?.get(i)?.toInt() ?: -1
            val hw = if (k < 0) 2f else if ((k and app.hausrunde.geo.Kind.OFF) != 0) 1.5f else app.hausrunde.geo.Kind.HALF.getOrElse(k and app.hausrunde.geo.Kind.MASK) { 2f }
            maxOf(hw - 0.3f, l[i], 0.3f)
        }
        repeat(4) {
            val sx = nx.copyOf(); val sz = nz.copyOf()
            for (i in 0 until n) {
                if (i <= partStart(i) || i >= partEnd(i)) continue
                var px = (sx[i - 1] + 2 * sx[i] + sx[i + 1]) / 4
                var pz = (sz[i - 1] + 2 * sz[i] + sz[i + 1]) / 4
                // nächster Punkt der Wegmitte auf den Stücken um i
                var qx = x[i]; var qz = z[i]; var qd = Float.MAX_VALUE
                for (j in maxOf(i - 2, partStart(i)) until minOf(i + 2, partEnd(i))) {
                    val ax = x[j]; val az = z[j]; val ex = x[j + 1] - ax; val ez = z[j + 1] - az
                    val l2 = (ex * ex + ez * ez).coerceAtLeast(1e-6f)
                    val t = (((px - ax) * ex + (pz - az) * ez) / l2).coerceIn(0f, 1f)
                    val cx = ax + ex * t; val cz = az + ez * t
                    val dd = (px - cx) * (px - cx) + (pz - cz) * (pz - cz)
                    if (dd < qd) { qd = dd; qx = cx; qz = cz }
                }
                val d = kotlin.math.sqrt(qd)
                if (d > maxDev[i]) { px = qx + (px - qx) * maxDev[i] / d; pz = qz + (pz - qz) * maxDev[i] / d }
                nx[i] = px; nz[i] = pz
            }
        }
        return Route(name, nx, nz, h, grade, lat0, lon0, kind, parts, lane)
    }

    companion object {
        const val STEP = 5.0
        private const val R = 6371000.0
        private const val DEG = 180.0 / Math.PI

        /** „Runde_am_See_80K.gpx“ → „Runde am See 80K“ */
        fun displayName(fileName: String) = fileName.substringBeforeLast('.').replace('_', ' ').trim()

        /** [origin]: Lat/Lon des Projektionsursprungs (sonst der erste Punkt), damit andere Strecken dazu passen */
        fun load(file: File, origin: DoubleArray? = null): Route {
            val raw = when (file.extension.lowercase()) {
                "fit" -> FitParser.parse(file.readBytes())
                else -> file.inputStream().buffered().use { GpxParser.parse(it) }
            }
            return build(displayName(file.name), raw, origin)
        }

        /**
         * Teilstücke (Strecke, Bereich) hintereinander zu einer Linie; alle in derselben Projektion. Steigung neu
         * aus der Höhe. Mit [keepParts] bleiben die Teile getrennt (Weltgeometrie), sonst eine befahrbare Strecke.
         */
        fun slices(name: String, pieces: List<Pair<Route, IntRange>>, keepParts: Boolean = false): Route {
            val n = pieces.sumOf { it.second.last - it.second.first + 1 }
            val x = FloatArray(n); val z = FloatArray(n); val h = FloatArray(n)
            // Teile ohne Kartendaten (nicht eingepasst) gelten als Nebenstraße
            val withKind = pieces.any { it.first.kind != null }
            val k = if (withKind) ByteArray(n) else null
            val ln = if (pieces.any { it.first.lane != null }) FloatArray(n) else null
            val starts = IntArray(pieces.size)
            var o = 0
            for ((pi, pc) in pieces.withIndex()) {
                val (r, rg) = pc
                starts[pi] = o
                for (i in rg) { x[o] = r.x[i]; z[o] = r.z[i]; h[o] = r.h[i]; if (k != null) k[o] = r.kind?.get(i) ?: app.hausrunde.geo.Kind.MINOR.toByte(); if (ln != null) ln[o] = r.lane?.get(i) ?: 0f; o++ }
            }
            val first = pieces[0].first
            val g = if (keepParts) {
                // Steigung je Teil (nicht über die Lücke hinweg)
                val out = FloatArray(n)
                for (pi in starts.indices) {
                    val a = starts[pi]; val b = if (pi + 1 < starts.size) starts[pi + 1] else n
                    val gp = grades(DoubleArray(b - a) { h[a + it].toDouble() })
                    System.arraycopy(gp, 0, out, a, b - a)
                }
                out
            } else grades(DoubleArray(n) { h[it].toDouble() })
            return Route(name, x, z, h, g, first.lat0, first.lon0, k, if (keepParts && starts.size > 1) starts else null, ln)
        }

        fun build(name: String, raw: List<RawPoint>, origin: DoubleArray? = null): Route {
            if (raw.size < 2) throw IOException("zu wenige Punkte")
            val lat0 = origin?.get(0) ?: raw[0].lat; val lon0 = origin?.get(1) ?: raw[0].lon
            val kx = R * cos(Math.toRadians(lat0)) / DEG
            val kn = R / DEG
            // Projektion, doppelte Punkte weg
            val px = ArrayList<Double>(); val pz = ArrayList<Double>(); val pe = ArrayList<Double>()
            for (p in raw) {
                val x = (p.lon - lon0) * kx
                val z = -(p.lat - lat0) * kn
                if (px.isNotEmpty()) {
                    val dx = x - px.last(); val dz = z - pz.last()
                    if (dx * dx + dz * dz < 0.25) continue
                }
                px.add(x); pz.add(z); pe.add(p.ele)
            }
            val m = px.size
            if (m < 2) throw IOException("zu wenige Punkte")
            val cum = DoubleArray(m)
            for (i in 1 until m) {
                val dx = px[i] - px[i - 1]; val dz = pz[i] - pz[i - 1]
                cum[i] = cum[i - 1] + sqrt(dx * dx + dz * dz)
            }
            // fehlende Höhen interpolieren
            val e = DoubleArray(m) { pe[it] }
            val known = (0 until m).filter { !e[it].isNaN() }
            if (known.isEmpty()) e.fill(0.0) else {
                var k = 0
                for (i in 0 until m) {
                    if (!e[i].isNaN()) continue
                    while (k < known.size - 1 && known[k + 1] < i) k++
                    val a = known[k]
                    val b = known.firstOrNull { it > i }
                    e[i] = when {
                        a > i || b == null -> e[if (a > i) a else known.last()]
                        else -> e[a] + (e[b] - e[a]) * (cum[i] - cum[a]) / (cum[b] - cum[a]).coerceAtLeast(1e-6)
                    }
                }
            }
            // neu abtasten
            val total = cum[m - 1]
            val n = (total / STEP).toInt() + 1
            val rx = DoubleArray(n); val rz = DoubleArray(n); val rh = DoubleArray(n)
            var seg = 0
            for (i in 0 until n) {
                val d = i * STEP
                while (seg < m - 2 && cum[seg + 1] < d) seg++
                val len = (cum[seg + 1] - cum[seg]).coerceAtLeast(1e-6)
                val f = ((d - cum[seg]) / len).coerceIn(0.0, 1.0)
                rx[i] = px[seg] + (px[seg + 1] - px[seg]) * f
                rz[i] = pz[seg] + (pz[seg + 1] - pz[seg]) * f
                rh[i] = e[seg] + (e[seg + 1] - e[seg]) * f
            }
            // Rundstrecke: Höhendrift (GPS/Baro) linear ausgleichen, damit Start und Ziel zusammenpassen
            val gap = sqrt((rx[n - 1] - rx[0]) * (rx[n - 1] - rx[0]) + (rz[n - 1] - rz[0]) * (rz[n - 1] - rz[0]))
            if (gap < 100 && n > 1) {
                val drift = rh[n - 1] - rh[0]
                for (i in 0 until n) rh[i] -= drift * i / (n - 1)
            }
            val sx = smooth(rx, 2); val sz = smooth(rz, 2)
            val sh = smooth(smooth(rh, 6), 6)
            return Route(
                name,
                FloatArray(n) { sx[it].toFloat() }, FloatArray(n) { sz[it].toFloat() },
                FloatArray(n) { sh[it].toFloat() }, grades(sh), lat0, lon0,
            )
        }

        /** Steigung aus der Höhe über ±10 m, begrenzt auf ±25 %. */
        internal fun grades(sh: DoubleArray): FloatArray {
            val n = sh.size
            val g = FloatArray(n)
            for (i in 0 until n) {
                val a = (i - 2).coerceAtLeast(0); val b = (i + 2).coerceAtMost(n - 1)
                g[i] = if (b > a) ((sh[b] - sh[a]) / ((b - a) * STEP)).coerceIn(-0.25, 0.25).toFloat() else 0f
            }
            return g
        }

        /** gleitender Mittelwert ±r Punkte, an den Rändern verkürzt */
        private fun smooth(v: DoubleArray, r: Int): DoubleArray {
            val n = v.size
            val pre = DoubleArray(n + 1)
            for (i in 0 until n) pre[i + 1] = pre[i] + v[i]
            return DoubleArray(n) {
                val a = (it - r).coerceAtLeast(0); val b = (it + r).coerceAtMost(n - 1)
                (pre[b + 1] - pre[a]) / (b - a + 1)
            }
        }
    }
}

package app.hausrunde.render

import app.hausrunde.geo.Dem
import app.hausrunde.geo.Kind
import app.hausrunde.render.World.Companion.ROAD_HALF
import app.hausrunde.render.World.Companion.BUCKET
import app.hausrunde.render.World.Companion.RAW_SHIFT
import app.hausrunde.render.World.Companion.RAW_STEP
import app.hausrunde.route.Route
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Rasterindex der Streckenpunkte für Abstand und (ohne Höhenmodell) weich gewichtete Straßenhöhe. */
internal class RouteIndex(val r: Route, private val demData: Dem?, val relief: Float,
                         private val level: ((Float, Float) -> Boolean)? = null) {
    /** Rohhöhen-Gitter (siehe [raw]) */
    private val rawChunks = java.util.concurrent.ConcurrentHashMap<Long, FloatArray>()
    private val lastChunk = ThreadLocal.withInitial { LastChunk() }

    /**
     * Höhenmodell bei (x, z), NaN ohne Daten. Geglättet: das 8-m-Raster des DGM zeigt Böschungen und Stufen,
     * die mit der Überhöhung als Buckel im 12-m-Geländenetz erscheinen. Parkplätze und Einzelhandelsflächen
     * ([level]) sind planiert: dort über ±20 m gemittelt.
     */
    fun dem(x: Float, z: Float): Float {
        if (demData == null) return Float.NaN
        val wide = level?.invoke(x, z) == true
        val n = if (wide) 2 else 1
        val st = if (wide) 10f else 6f
        var s = 0f; var w = 0f
        for (a in -n..n) for (b in -n..n) {
            val h = raw(x + a * st, z + b * st)
            if (h.isNaN()) continue
            val k = if (wide) 1f else ((2 - abs(a)) * (2 - abs(b))).toFloat()
            s += h * k; w += k
        }
        return if (w == 0f) Float.NaN else s / w
    }

    /**
     * Rohhöhe bei (x, z): bilinear aus einem 8-m-Gitter in Weltkoordinaten (so fein wie das DGM), das in
     * 256-m-Blöcken bei Bedarf gefüllt wird. Direkt abgefragt kostet jeder Punkt Koordinatenumrechnungen
     * (UTM für NRW und Niedersachsen) – bei Millionen Abfragen war das der größte Posten beim Weltaufbau.
     */
    private fun raw(x: Float, z: Float): Float {
        val u = x / RAW_STEP; val v = z / RAW_STEP
        val i = floor(u).toInt(); val j = floor(v).toInt()
        val fx = u - i; val fz = v - j
        val a = rawAt(i, j); val b = rawAt(i + 1, j); val c = rawAt(i, j + 1); val d = rawAt(i + 1, j + 1)
        return (a + (b - a) * fx) * (1 - fz) + (c + (d - c) * fx) * fz
    }

    /** zuletzt benutzter Block je Thread (Folgeabfragen liegen fast immer im selben) */
    private class LastChunk { var ci = Int.MIN_VALUE; var cj = 0; var v: FloatArray? = null }

    private fun rawAt(i: Int, j: Int): Float {
        val ci = i shr RAW_SHIFT; val cj = j shr RAW_SHIFT
        val n = 1 shl RAW_SHIFT
        val lc = lastChunk.get()!!
        lc.v?.let { if (lc.ci == ci && lc.cj == cj) return it[(j - (cj shl RAW_SHIFT)) * n + (i - (ci shl RAW_SHIFT))] }
        val k = ((ci.toLong() shl 32) or (cj.toLong() and 0xFFFFFFFFL)) * -7046029254386353131L
        val ch = rawChunks[k] ?: FloatArray(n * n) { q ->
            rawExact(((ci shl RAW_SHIFT) + q % n) * RAW_STEP, ((cj shl RAW_SHIFT) + q / n) * RAW_STEP)
        }.also { rawChunks.putIfAbsent(k, it) }
        lc.ci = ci; lc.cj = cj; lc.v = ch
        return ch[(j - (cj shl RAW_SHIFT)) * n + (i - (ci shl RAW_SHIFT))]
    }

    private fun rawExact(x: Float, z: Float): Float {
        val ll = r.toLatLon(x, z)
        // gleiche Überhöhung wie die Strecke (um deren tiefste Stelle), sonst passt der Versatz nicht
        return r.minH + (demData!!.at(ll[0], ll[1]) - r.minH) * relief
    }

    /** Gelände an allen Straßen (mit Höhenmodell, siehe [height]) */
    @Volatile var ground: Ground? = null
    /** Gewässer; gesetzt, sobald die Spiegelhöhen feststehen (vorher: Gelände ohne Ufer) */
    @Volatile var water: Water? = null

    /** halbe Straßenbreite am Streckenpunkt i */
    fun half(i: Int): Float {
        val k = r.kind?.getOrNull(i)?.toInt()?.and(Kind.MASK) ?: -1
        return if (k < 0) ROAD_HALF else Kind.HALF[k]
    }

    /** Höhe auf der Strecke am Fußpunkt von (x, z) neben Punkt i (Segment davor oder danach) */
    fun heightNear(i: Int, x: Float, z: Float): Float {
        var best = r.h[i]; var bd = Float.MAX_VALUE
        for (a in intArrayOf(i - 1, i)) {
            if (!r.joined(a)) continue
            val sx = r.x[a + 1] - r.x[a]; val sz = r.z[a + 1] - r.z[a]
            val l2 = sx * sx + sz * sz
            val t = if (l2 < 1e-6f) 0f else (((x - r.x[a]) * sx + (z - r.z[a]) * sz) / l2).coerceIn(0f, 1f)
            val px = r.x[a] + sx * t - x; val pz = r.z[a] + sz * t - z
            val dd = px * px + pz * pz
            if (dd < bd) { bd = dd; best = r.h[a] + (r.h[a + 1] - r.h[a]) * t }
        }
        return best
    }

    fun bridge(i: Int): Boolean = ((r.kind?.getOrNull(i)?.toInt() ?: 0) and Kind.BRIDGE) != 0

    val minX = r.x.min() - BUCKET; val minZ = r.z.min() - BUCKET
    val w = ((r.x.max() - minX) / BUCKET).toInt() + 2
    val hgt = ((r.z.max() - minZ) / BUCKET).toInt() + 2
    val cells: Array<IntArray?> = run {
        val lists = arrayOfNulls<ArrayList<Int>>(w * hgt)
        for (i in 0 until r.n) {
            val c = cell(r.x[i], r.z[i])
            (lists[c] ?: ArrayList<Int>().also { lists[c] = it }).add(i)
        }
        Array(w * hgt) { lists[it]?.toIntArray() }
    }

    fun cell(x: Float, z: Float): Int {
        val cx = ((x - minX) / BUCKET).toInt().coerceIn(0, w - 1)
        val cz = ((z - minZ) / BUCKET).toInt().coerceIn(0, hgt - 1)
        return cz * w + cx
    }

    fun nearest(x: Float, z: Float): Float = FloatArray(5).also { nearestPoint(x, z, it) }[1]

    /** nächster Streckenpunkt (Rückgabe); out[1] = Abstand, out[4] = Punkt */
    fun nearestPoint(x: Float, z: Float, out: FloatArray): Int {
        val cx = ((x - minX) / BUCKET).toInt(); val cz = ((z - minZ) / BUCKET).toInt()
        var dmin = Float.MAX_VALUE
        var imin = 0
        var ring = 0
        while (true) {
            forRing(cx, cz, ring) { i ->
                val dx = r.x[i] - x; val dz = r.z[i] - z
                val d = dx * dx + dz * dz
                if (d < dmin) { dmin = d; imin = i }
            }
            if (dmin < Float.MAX_VALUE && (ring - 1) * BUCKET > sqrt(dmin)) break
            if (ring > max(w, hgt)) break
            ring++
        }
        out[1] = sqrt(dmin); out[4] = imin.toFloat()
        return imin
    }

    /**
     * Ohne Höhenmodell: weich gewichtete Straßenhöhe (Gelände zwischen Streckenteilen); out[1] = kleinster
     * Abstand, out[2] = tiefste Straßenhöhe anderer Streckenteile im Umkreis von 14 m, out[4] = nächster Punkt.
     */
    fun roadHeight(x: Float, z: Float, out: FloatArray): Float {
        val cx = ((x - minX) / BUCKET).toInt(); val cz = ((z - minZ) / BUCKET).toInt()
        val imin = nearestPoint(x, z, out)
        val dmin = out[1]
        val s = max(5f, 0.3f * dmin)
        val reach = dmin + min(5f * s, 60f)
        val rings = (reach / BUCKET).toInt() + 1
        var sw = 0.0; var sh = 0.0
        var low = Float.MAX_VALUE
        for (rr in 0..rings) forRing(cx, cz, rr) { i ->
            val dx = r.x[i] - x; val dz = r.z[i] - z
            val d = sqrt(dx * dx + dz * dz)
            // nur andere Streckenteile (Serpentinen), nicht dasselbe Stück vor/hinter der Kuppe
            if (d < 14f && abs(i - imin) > 6 && r.h[i] < low) low = r.h[i]
            if (d <= reach) {
                val wgt = exp(-((d - dmin) / s).toDouble())
                sw += wgt; sh += wgt * r.h[i]
            }
        }
        out[2] = if (low < Float.MAX_VALUE) low else Float.MAX_VALUE
        return if (sw > 0) (sh / sw).toFloat() else 0f
    }

    private inline fun forRing(cx: Int, cz: Int, ring: Int, f: (Int) -> Unit) {
        for (j in cz - ring..cz + ring) {
            if (j < 0 || j >= hgt) continue
            val edge = j == cz - ring || j == cz + ring
            var i = cx - ring
            while (i <= cx + ring) {
                if (i in 0 until w) cells[j * w + i]?.let { for (p in it) f(p) }
                i += if (edge || ring == 0) 1 else 2 * ring
            }
        }
    }
}

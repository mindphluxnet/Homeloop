package app.hausrunde.geo

import app.hausrunde.R
import app.hausrunde.str
import app.hausrunde.route.Route
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** Straßennamen entlang der Strecke (Anzeige) und verdichtete Wege. */
object Snap {
    private const val CELL = 40f
    private const val MIN_PAR = 0.75f

    /** Straße an einem Streckenpunkt: Name (oder Art, wenn unbenannt) und Radrouten */
    class Street(val name: String, val routes: String?) {
        override fun equals(other: Any?) = other is Street && other.name == name && other.routes == routes
        override fun hashCode() = name.hashCode() * 31 + (routes?.hashCode() ?: 0)
    }

    private val UNNAMED by lazy { str(R.string.unnamed_roads).split(',') }

    /**
     * Straße je Punkt der (eingepassten) Strecke: der nächste ungefähr parallele Weg bis 8 m. Kurze Wechsel
     * (< 40 m, etwa an Kreuzungen) werden dem vorigen Abschnitt zugeschlagen.
     */
    fun streets(route: Route, ways: List<Way>): Array<Street?> {
        val idx = SegIndex(ways)
        val p = FloatArray(4)
        val out = arrayOfNulls<Street>(route.n)
        var prev = -1
        for (i in 0 until route.n) {
            val h = route.heading(i)
            val fx = sin(h); val fz = cos(h)
            var best = Float.MAX_VALUE; var bw = -1
            idx.near(route.x[i], route.z[i]) { w, j ->
                val way = ways[w]
                project(route.x[i], route.z[i], way.x[j], way.z[j], way.x[j + 1], way.z[j + 1], p)
                if (p[2] > 8f) return@near
                val sx = way.x[j + 1] - way.x[j]; val sz = way.z[j + 1] - way.z[j]
                val sl = sqrt(sx * sx + sz * sz).coerceAtLeast(1e-3f)
                val pa = abs((sx * fx + sz * fz) / sl)
                if (pa < MIN_PAR) return@near
                var cost = p[2] + (1 - pa) * 25f
                if (w == prev) cost -= 2f
                if (cost < best) { best = cost; bw = w }
            }
            prev = bw
            if (bw < 0) continue
            val way = ways[bw]
            out[i] = Street(way.name ?: UNNAMED[way.kind.coerceIn(0, UNNAMED.size - 1)], way.routes)
        }
        // Lücken füllen, kurze Abschnitte glätten
        for (i in 1 until out.size) if (out[i] == null) out[i] = out[i - 1]
        val min = (40 / Route.STEP).toInt()
        var i = 0
        while (i < out.size) {
            var j = i
            while (j < out.size && out[j] == out[i]) j++
            if (i > 0 && j < out.size && j - i < min) for (k in i until j) out[k] = out[i - 1]
            i = j
        }
        return out
    }

    /** Wege auf höchstens 5 m Punktabstand verdichten. */
    fun densify(ways: List<Way>): List<Way> = ways.map { w ->
        val xs = ArrayList<Float>(); val zs = ArrayList<Float>()
        for (j in 0 until w.x.size - 1) {
            val dx = w.x[j + 1] - w.x[j]; val dz = w.z[j + 1] - w.z[j]
            val k = maxOf(1, (sqrt(dx * dx + dz * dz) / 5f).toInt() + 1)
            for (s in 0 until k) { xs.add(w.x[j] + dx * s / k); zs.add(w.z[j] + dz * s / k) }
        }
        xs.add(w.x.last()); zs.add(w.z.last())
        w.copy(xs.toFloatArray(), zs.toFloatArray())
    }

    /** Fußpunkt von (x, z) auf Strecke a–b: out = (px, pz, Abstand, t) */
    private fun project(x: Float, z: Float, ax: Float, az: Float, bx: Float, bz: Float, out: FloatArray) {
        val dx = bx - ax; val dz = bz - az
        val l2 = dx * dx + dz * dz
        val t = if (l2 < 1e-6f) 0f else (((x - ax) * dx + (z - az) * dz) / l2).coerceIn(0f, 1f)
        val px = ax + dx * t; val pz = az + dz * t
        out[0] = px; out[1] = pz
        out[2] = sqrt((px - x) * (px - x) + (pz - z) * (pz - z)); out[3] = t
    }

    /** Rasterindex aller Wegsegmente */
    private class SegIndex(ways: List<Way>) {
        private val map = HashMap<Long, ArrayList<Long>>()

        init {
            for ((w, way) in ways.withIndex()) for (j in 0 until way.x.size - 1) {
                val x0 = cell(minOf(way.x[j], way.x[j + 1])); val x1 = cell(maxOf(way.x[j], way.x[j + 1]))
                val z0 = cell(minOf(way.z[j], way.z[j + 1])); val z1 = cell(maxOf(way.z[j], way.z[j + 1]))
                if ((x1 - x0 + 1).toLong() * (z1 - z0 + 1) > 400) continue // absurd lange Segmente
                val v = (w.toLong() shl 32) or j.toLong()
                for (cx in x0..x1) for (cz in z0..z1) map.getOrPut(key(cx, cz)) { ArrayList(4) }.add(v)
            }
        }

        private fun cell(v: Float) = floor(v / CELL).toInt()
        private fun key(a: Int, b: Int) = (a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)

        inline fun near(x: Float, z: Float, f: (Int, Int) -> Unit) {
            val cx = floor(x / CELL).toInt(); val cz = floor(z / CELL).toInt()
            val seen = HashSet<Long>()
            for (a in cx - 1..cx + 1) for (b in cz - 1..cz + 1) {
                val l = lookup(a, b) ?: continue
                for (v in l) if (seen.add(v)) f((v shr 32).toInt(), v.toInt())
            }
        }

        fun lookup(a: Int, b: Int): List<Long>? = map[key(a, b)]
    }
}

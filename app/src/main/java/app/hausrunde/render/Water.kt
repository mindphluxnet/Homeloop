package app.hausrunde.render

import app.hausrunde.geo.Areas
import java.util.concurrent.ConcurrentHashMap
import java.util.stream.IntStream
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Gewässer als ebene Wasserspiegel. Je Gewässer (OSM-Fläche oder Fluss als Linie mit Breite):
 * - vorzeichenbehafteter Abstand zum Ufer (innen positiv, auf ±[R] begrenzt), daraus die Uferlinie im Shader;
 * - Spiegelhöhe: niedriges Quantil der Geländehöhe am Ufer im Umkreis von [NEAR] (Flüsse: [RIVER_NEAR], sie fallen
 *   über die Strecke ab), auf einem [GRID]-Raster bestimmt und bilinear interpoliert, also stetig über Kachelgrenzen.
 *   Flüsse und Kanäle liegen tiefer unter dem Ufer als Seen (selten randvoll).
 * [keep]: nur Uferpunkte, für die das gilt (Umgebung der Strecke); [ground]: Geländehöhe ohne Wasser.
 */
internal class Water(areas: Areas, keep: (Float, Float) -> Boolean, private val ground: (Float, Float) -> Float) {
    private class Body(val ex: FloatArray, val ez: FloatArray, val fx: FloatArray, val fz: FloatArray,
                       val line: Boolean, val half: Float, val river: Boolean) {
        val minX = min(ex.min(), fx.min()) - half
        val maxX = max(ex.max(), fx.max()) + half
        val minZ = min(ez.min(), fz.min()) - half
        val maxZ = max(ez.max(), fz.max()) + half
        /** Kanten je [CELL]-Zelle (um Reichweite erweitert) für den Abstand */
        val cells = HashMap<Long, IntArray>()
        /** Kanten je [CELL]-Streifen in z für den Innen-Test (nur Flächen) */
        val bands = HashMap<Int, IntArray>()
        /** Uferpunkte (x, z, Höhe, 0) je [NEAR]-Zelle */
        val shore = HashMap<Long, FloatList>()

        init {
            val c = HashMap<Long, ArrayList<Int>>(); val b = HashMap<Int, ArrayList<Int>>()
            val pad = R + half
            for (i in ex.indices) {
                val i0 = floor((min(ex[i], fx[i]) - pad) / CELL).toInt(); val i1 = floor((max(ex[i], fx[i]) + pad) / CELL).toInt()
                val j0 = floor((min(ez[i], fz[i]) - pad) / CELL).toInt(); val j1 = floor((max(ez[i], fz[i]) + pad) / CELL).toInt()
                for (j in j0..j1) for (k in i0..i1) c.getOrPut(ck(k, j)) { ArrayList() }.add(i)
                if (!line) for (j in floor(min(ez[i], fz[i]) / CELL).toInt()..floor(max(ez[i], fz[i]) / CELL).toInt())
                    b.getOrPut(j) { ArrayList() }.add(i)
            }
            for ((k, l) in c) cells[k] = l.toIntArray()
            for ((k, l) in b) bands[k] = l.toIntArray()
        }

        /** Schnittpunkte (x, sortiert) der Waagerechten z mit den Kanten (innen: ungerade Anzahl rechts) */
        fun crossings(z: Float): FloatArray {
            val edges = bands[floor(z / CELL).toInt()] ?: return FloatArray(0)
            val out = FloatArray(edges.size); var n = 0
            for (e in edges) {
                val az = ez[e]; val bz = fz[e]
                if ((az <= z) == (bz <= z)) continue
                out[n++] = ex[e] + (z - az) * (fx[e] - ex[e]) / (bz - az)
            }
            return out.copyOf(n).also { it.sort() }
        }

        /** Abstand zur nächsten Kante (bzw. Mittellinie); ab R + half nur „weit“ */
        fun dist(x: Float, z: Float): Float {
            val edges = cells[ck(floor(x / CELL).toInt(), floor(z / CELL).toInt())] ?: return Float.MAX_VALUE
            var best = Float.MAX_VALUE
            for (e in edges) {
                val ax = ex[e]; val az = ez[e]; val dx = fx[e] - ax; val dz = fz[e] - az
                val t = (((x - ax) * dx + (z - az) * dz) / (dx * dx + dz * dz).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
                val qx = ax + dx * t - x; val qz = az + dz * t - z
                best = min(best, qx * qx + qz * qz)
            }
            return sqrt(best)
        }
    }

    private val bodies = ArrayList<Body>()
    private val levels = ConcurrentHashMap<Long, Float>()
    /** [AREA]-Zellen → Gewässer, deren Rechteck (mit Reichweite) sie berührt (für [lower]) */
    private val byCell = HashMap<Long, IntArray>()
    val isEmpty get() = bodies.isEmpty()

    init {
        for ((p, river) in areas.waterPolys()) if (p[0].size >= 3) bodies.add(Body(p[0], p[1], p[2], p[3], false, 0f, river))
        for ((half, x, z) in areas.waterLines()) if (x.size >= 2) {
            val n = x.size - 1
            bodies.add(Body(x.copyOf(n), z.copyOf(n), x.copyOfRange(1, n + 1), z.copyOfRange(1, n + 1), true, half, true))
        }
        // Uferpunkte alle ~12 m (Flüsse als Linie: beide Ufer), Höhen parallel
        val pts = ArrayList<FloatArray>() // x, z, Gewässer
        for ((k, b) in bodies.withIndex()) for (e in b.ex.indices) {
            val ax = b.ex[e]; val az = b.ez[e]; val dx = b.fx[e] - ax; val dz = b.fz[e] - az
            val len = sqrt(dx * dx + dz * dz)
            if (len < 1e-3f) continue
            val n = max(1, (len / 12f).toInt())
            val sx = -dz / len * b.half; val sz = dx / len * b.half
            for (q in 0 until n) {
                val t = (q + 0.5f) / n
                val px = ax + dx * t; val pz = az + dz * t
                for (s in if (b.line) floatArrayOf(-1f, 1f) else floatArrayOf(0f)) {
                    val x = px + sx * s; val z = pz + sz * s
                    if (keep(x, z)) pts.add(floatArrayOf(x, z, k.toFloat()))
                }
            }
        }
        val tmp = HashMap<Long, ArrayList<Int>>()
        for ((k, b) in bodies.withIndex()) {
            for (j in floor((b.minZ - R) / AREA).toInt()..floor((b.maxZ + R) / AREA).toInt())
                for (i in floor((b.minX - R) / AREA).toInt()..floor((b.maxX + R) / AREA).toInt()) tmp.getOrPut(ck(i, j)) { ArrayList(2) }.add(k)
        }
        for ((c, l) in tmp) byCell[c] = l.toIntArray()
        val hs = FloatArray(pts.size)
        IntStream.range(0, pts.size).parallel().forEach { hs[it] = ground(pts[it][0], pts[it][1]) }
        for ((i, p) in pts.withIndex()) bodies[p[2].toInt()].shore.getOrPut(cellKey(p[0], p[1])) { FloatList() }.add(p[0], p[1], hs[i], 0f)
    }

    /** Ergebnis von [field]: je Punkt Uferabstand, Gewässer (−1 = keins in Reichweite) und Spiegelhöhe */
    class Field(val sd: FloatArray, val body: IntArray, val level: FloatArray) {
        /** Spiegelhöhe vor dem Angleichen an die Strecke (für [World.waterMesh]) */
        var level0 = level
    }

    /** Raster von nv × nv Punkten ab (x0, z0) im Abstand cell; null, wenn kein Gewässer in der Nähe ist */
    fun field(x0: Float, z0: Float, cell: Float, nv: Int): Field? {
        val x1 = x0 + (nv - 1) * cell; val z1 = z0 + (nv - 1) * cell
        val near = bodies.indices.filter { val b = bodies[it]; b.maxX + R >= x0 && b.minX - R <= x1 && b.maxZ + R >= z0 && b.minZ - R <= z1 }
        if (near.isEmpty()) return null
        val sd = FloatArray(nv * nv) { -R }; val body = IntArray(nv * nv) { -1 }; val level = FloatArray(nv * nv)
        var any = false
        for (j in 0 until nv) {
            val z = z0 + j * cell
            for (k in near) {
                val b = bodies[k]
                if (z < b.minZ - R || z > b.maxZ + R) continue
                val xs = if (b.line) null else b.crossings(z)
                var c = 0 // Schnittpunkte links von x
                for (i in 0 until nv) {
                    val x = x0 + i * cell
                    val s = if (xs == null) (b.half - b.dist(x, z)).coerceIn(-R, R) else {
                        while (c < xs.size && xs[c] <= x) c++
                        val d = min(b.dist(x, z), R)
                        if ((xs.size - c) % 2 == 1) d else -d
                    }
                    val a = j * nv + i
                    if (s > sd[a] || (body[a] < 0 && s > -R)) { sd[a] = s; body[a] = k }
                }
            }
            for (i in 0 until nv) {
                val a = j * nv + i
                if (body[a] >= 0) { level[a] = level(body[a], x0 + i * cell, z); any = true }
            }
        }
        return if (any) Field(sd, body, level) else null
    }

    /**
     * Geländehöhe h bei (x, z) unter dem Wasser: im Gewässer unter den Spiegel (zur Mitte hin tiefer). Außerhalb
     * bei Flüssen bis 4 m auch noch darunter (das 12-m-Geländeraster hat in schmalen Flüssen sonst keinen Punkt
     * im Wasser → Gelände ragt durch), bei Seen nur sanft aufs Ufer angeglichen.
     */
    fun lower(x: Float, z: Float, h: Float): Float {
        val l = byCell[ck(floor(x / AREA).toInt(), floor(z / AREA).toInt())] ?: return h
        var best = -R; var bi = -1
        for (k in l) {
            val b = bodies[k]
            if (x < b.minX - R || x > b.maxX + R || z < b.minZ - R || z > b.maxZ + R) continue
            val d = min(b.dist(x, z), R + b.half)
            val s = if (b.line) b.half - d else {
                var inside = false
                for (e in b.bands[floor(z / CELL).toInt()] ?: IntArray(0)) {
                    val az = b.ez[e]; val bz = b.fz[e]
                    if ((az <= z) != (bz <= z) && b.ex[e] + (z - az) * (b.fx[e] - b.ex[e]) / (bz - az) > x) inside = !inside
                }
                if (inside) min(d, R) else -min(d, R)
            }
            if (s > best) { best = s; bi = k }
        }
        if (bi < 0) return h
        val lv = level(bi, x, z)
        val t = when {
            best >= 0f -> lv - 0.4f - min(best * 0.15f, 2.5f)
            bodies[bi].river -> lv - 0.4f + max(0f, -best - 4f) * 0.5f
            else -> lv + 0.2f - best * 0.3f
        }
        return min(h, t)
    }

    /** Spiegelhöhe des Gewässers b bei (x, z): bilinear aus dem [GRID]-Raster */
    private fun level(b: Int, x: Float, z: Float): Float {
        val u = x / GRID; val v = z / GRID
        val i = floor(u).toInt(); val j = floor(v).toInt()
        val fx = u - i; val fz = v - j
        val a = gridLevel(b, i, j); val c = gridLevel(b, i + 1, j)
        val d = gridLevel(b, i, j + 1); val e = gridLevel(b, i + 1, j + 1)
        return (a + (c - a) * fx) * (1 - fz) + (d + (e - d) * fx) * fz
    }

    private fun gridLevel(b: Int, i: Int, j: Int): Float {
        val key = (b.toLong() shl 42) xor ((i.toLong() and 0x1FFFFF) shl 21) xor (j.toLong() and 0x1FFFFF)
        levels[key]?.let { return it }
        val x = i * GRID; val z = j * GRID
        val body = bodies[b]
        // Flüsse fallen: nur Ufer in der Nähe (sonst liegt der Spiegel weit unter dem Ufer hier → Schlucht)
        val rad = if (body.river) RIVER_NEAR else NEAR
        // Uferhöhen im Umkreis; zu wenige → die nächsten
        val hs = ArrayList<Float>(); val all = ArrayList<FloatArray>()
        val ci = floor(x / NEAR).toInt(); val cj = floor(z / NEAR).toInt()
        for (dj in -1..1) for (di in -1..1) body.shore[ck(ci + di, cj + dj)]?.let { l ->
            var k = 0
            while (k < l.n) {
                val dx = l.a[k] - x; val dz = l.a[k + 1] - z
                val d2 = dx * dx + dz * dz
                if (d2 < rad * rad) hs.add(l.a[k + 2])
                all.add(floatArrayOf(d2, l.a[k + 2]))
                k += 4
            }
        }
        if (hs.size < 4) {
            if (all.size < 4) { all.clear(); for (l in body.shore.values) { var k = 0; while (k < l.n) {
                val dx = l.a[k] - x; val dz = l.a[k + 1] - z; all.add(floatArrayOf(dx * dx + dz * dz, l.a[k + 2])); k += 4 } } }
            hs.clear(); all.sortBy { it[0] }
            for (p in all.take(8)) hs.add(p[1])
        }
        hs.sort()
        // ohne Uferpunkte (weit weg von der Strecke): tief, also unsichtbar
        val h = if (hs.isEmpty()) -1000f else hs[(hs.size * 0.2f).toInt().coerceAtMost(hs.size - 1)] - if (body.river) RIVER_DROP else LAKE_DROP
        levels[key] = h
        return h
    }

    /** Gewässer, Uferpunkte, Spiegelhöhe in der Mitte der größten drei */
    fun summary(): String {
        val big = bodies.indices.sortedByDescending { val b = bodies[it]; (b.maxX - b.minX) * (b.maxZ - b.minZ) }.take(3)
        return "${bodies.size} Gewässer, ${bodies.sumOf { b -> b.shore.values.sumOf { it.n / 4 } }} Uferpunkte; " + big.joinToString(" | ") { k ->
            val b = bodies[k]; val x = (b.minX + b.maxX) / 2; val z = (b.minZ + b.maxZ) / 2
            "%.0f×%.0f m%s: Spiegel %.1f".format(b.maxX - b.minX, b.maxZ - b.minZ, if (b.river) " Fluss" else "", level(k, x, z))
        }
    }

    private fun cellKey(x: Float, z: Float) = ck(floor(x / NEAR).toInt(), floor(z / NEAR).toInt())

    companion object {
        /** Reichweite des Uferabstands (m) */
        const val R = 8f
        private const val CELL = 32f
        private const val AREA = 192f
        private const val GRID = 64f
        private const val NEAR = 300f
        private const val RIVER_NEAR = 80f
        /** Spiegel unter dem (niedrigen) Ufer: See, Fluss/Kanal */
        private const val LAKE_DROP = 0.4f
        private const val RIVER_DROP = 1.1f
        /** Zellschlüssel, gemischt (Long.hashCode = hi xor lo kollidiert bei Nachbarzellen ständig) */
        private fun ck(i: Int, j: Int) = ((i.toLong() shl 32) or (j.toLong() and 0xFFFFFFFFL)) * -7046029254386353131L
    }
}

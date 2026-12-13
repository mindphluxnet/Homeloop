package app.hausrunde.geo

import java.util.Locale
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Straßennetz aus den Kartendaten: Knoten = OSM-Knoten, an denen sich Wege treffen (oder Wegenden), Kanten =
 * Wegstücke zwischen zwei solchen Knoten. Grundlage für das Einpassen der Strecke (Map-Matching), Straßenhöhen und
 * Kreuzungen. Nur Wege mit Knoten-Ids (unverändert aus den Kartendaten), keine Gleise/Bäche.
 */
class RoadGraph(val ways: List<Way>) {
    /** OSM-Id, Lage und Grad (Anzahl anschließender Kantenenden) je Knoten */
    val osm: LongArray
    val nx: FloatArray
    val nz: FloatArray
    val degree: IntArray
    /** je Kante: Anfangs-/Endknoten, Weg (Index in [ways]) und dessen Punktbereich [j0, j1], Länge in m */
    val from: IntArray
    val to: IntArray
    val way: IntArray
    val j0: IntArray
    val j1: IntArray
    val len: FloatArray
    /** Kanten je Knoten */
    val adj: Array<IntArray>
    /** Zusammenhangskomponente je Knoten */
    val comp: IntArray
    val comps: Int
    /** Wege ohne Knoten-Ids (nicht im Netz) */
    val skipped: Int

    private val index = HashMap<Long, Int>()
    /** 16-m-Zellen → Segmente (Kante << 32 | Punktindex im Weg) */
    private val cells = HashMap<Long, ArrayList<Long>>()

    init {
        // 1) wie oft kommt jeder Knoten vor (in verschiedenen Wegen oder mehrfach im selben)
        val count = HashMap<Long, Int>()
        var skip = 0
        for (w in ways) {
            val nd = w.nodes
            if (nd == null || w.kind >= Kind.RAIL) { skip++; continue }
            for (id in nd) count[id] = (count[id] ?: 0) + 1
        }
        skipped = skip
        val ids = ArrayList<Long>(); val xs = ArrayList<Float>(); val zs = ArrayList<Float>()
        fun node(w: Way, j: Int): Int {
            val id = w.nodes!![j]
            return index.getOrPut(id) { ids.add(id); xs.add(w.x[j]); zs.add(w.z[j]); ids.size - 1 }
        }
        // 2) Wege an Kreuzungsknoten und Enden zerlegen
        val ef = ArrayList<Int>(); val et = ArrayList<Int>(); val ew = ArrayList<Int>()
        val ea = ArrayList<Int>(); val eb = ArrayList<Int>(); val el = ArrayList<Float>()
        for ((wi, w) in ways.withIndex()) {
            val nd = w.nodes ?: continue
            if (w.kind >= Kind.RAIL) continue
            val m = nd.size
            var a = 0
            var acc = 0f
            for (j in 1 until m) {
                val dx = w.x[j] - w.x[j - 1]; val dz = w.z[j] - w.z[j - 1]
                acc += sqrt(dx * dx + dz * dz)
                if (j == m - 1 || (count[nd[j]] ?: 0) >= 2) {
                    ef.add(node(w, a)); et.add(node(w, j)); ew.add(wi); ea.add(a); eb.add(j); el.add(acc)
                    a = j; acc = 0f
                }
            }
        }
        osm = ids.toLongArray(); nx = xs.toFloatArray(); nz = zs.toFloatArray()
        from = ef.toIntArray(); to = et.toIntArray(); way = ew.toIntArray()
        j0 = ea.toIntArray(); j1 = eb.toIntArray(); len = el.toFloatArray()
        val n = osm.size
        degree = IntArray(n)
        for (e in from.indices) { degree[from[e]]++; degree[to[e]]++ }
        val lists = Array(n) { ArrayList<Int>(degree[it]) }
        for (e in from.indices) { lists[from[e]].add(e); if (to[e] != from[e]) lists[to[e]].add(e) }
        adj = Array(n) { lists[it].toIntArray() }
        // 3) Komponenten (Union-Find)
        val parent = IntArray(n) { it }
        fun find(i: Int): Int { var r = i; while (parent[r] != r) { parent[r] = parent[parent[r]]; r = parent[r] }; return r }
        for (e in from.indices) { val a = find(from[e]); val b = find(to[e]); if (a != b) parent[a] = b }
        val label = HashMap<Int, Int>()
        comp = IntArray(n) { label.getOrPut(find(it)) { label.size } }
        comps = label.size
        // 4) Segmentindex
        for (e in from.indices) {
            val w = ways[way[e]]
            for (j in j0[e] until j1[e]) {
                val x0 = cell(minOf(w.x[j], w.x[j + 1])); val x1 = cell(maxOf(w.x[j], w.x[j + 1]))
                val z0 = cell(minOf(w.z[j], w.z[j + 1])); val z1 = cell(maxOf(w.z[j], w.z[j + 1]))
                if ((x1 - x0 + 1).toLong() * (z1 - z0 + 1) > 400) continue
                val v = (e.toLong() shl 32) or j.toLong()
                for (a in x0..x1) for (b in z0..z1) cells.getOrPut(key(a, b)) { ArrayList(4) }.add(v)
            }
        }
    }

    val nodeCount get() = osm.size
    val edgeCount get() = from.size

    fun nodeOf(osmId: Long): Int? = index[osmId]

    /**
     * Treffer einer Umkreissuche: Kante, Fußpunkt, Abstand, Lage auf der Kante (m ab Anfangsknoten),
     * Richtung des Segments (Einheitsvektor, vom Anfangs- zum Endknoten)
     */
    class Hit(val edge: Int, val x: Float, val z: Float, val dist: Float, val along: Float, val dx: Float, val dz: Float)

    /** nächster Punkt je Kante bis [reach] m, nach Abstand sortiert */
    fun near(x: Float, z: Float, reach: Float): List<Hit> {
        val best = HashMap<Int, Hit>()
        val r = (reach / CELL).toInt() + 1
        val cx = cell(x); val cz = cell(z)
        for (a in cx - r..cx + r) for (b in cz - r..cz + r) {
            val l = cells[key(a, b)] ?: continue
            for (v in l) {
                val e = (v shr 32).toInt(); val j = v.toInt()
                val w = ways[way[e]]
                val ax = w.x[j]; val az = w.z[j]
                val sx = w.x[j + 1] - ax; val sz = w.z[j + 1] - az
                val l2 = sx * sx + sz * sz
                val t = if (l2 < 1e-6f) 0f else (((x - ax) * sx + (z - az) * sz) / l2).coerceIn(0f, 1f)
                val px = ax + sx * t; val pz = az + sz * t
                val d = sqrt((px - x) * (px - x) + (pz - z) * (pz - z))
                if (d > reach) continue
                val cur = best[e]
                if (cur == null || d < cur.dist) {
                    val sl = sqrt(l2).coerceAtLeast(1e-3f)
                    best[e] = Hit(e, px, pz, d, along(e, j) + sl * t, sx / sl, sz / sl)
                }
            }
        }
        return best.values.sortedBy { it.dist }
    }

    /** nächster Knoten bis [reach] m oder −1 */
    fun nearestNode(x: Float, z: Float, reach: Float): Int {
        var bi = -1; var bd = reach * reach
        for (h in near(x, z, reach)) for (k in intArrayOf(from[h.edge], to[h.edge])) {
            val dx = nx[k] - x; val dz = nz[k] - z
            val d = dx * dx + dz * dz
            if (d <= bd) { bd = d; bi = k }
        }
        return bi
    }

    /** Länge der Kante [e] vom Anfangsknoten bis zum Punkt [j] des Wegs */
    private fun along(e: Int, j: Int): Float {
        val w = ways[way[e]]
        var s = 0f
        for (q in j0[e] until j) { val dx = w.x[q + 1] - w.x[q]; val dz = w.z[q + 1] - w.z[q]; s += sqrt(dx * dx + dz * dz) }
        return s
    }

    /** Kante [e] ist nur vom Anfangs- zum Endknoten befahrbar (Einbahn, Kreisel) */
    fun oneway(e: Int): Boolean = ways[way[e]].oneway

    /** Punkt bei [s] m ab Anfangsknoten auf Kante [e] → out (x, z) */
    fun pointAt(e: Int, s: Float, out: FloatArray) {
        val w = ways[way[e]]
        var acc = 0f
        for (j in j0[e] until j1[e]) {
            val dx = w.x[j + 1] - w.x[j]; val dz = w.z[j + 1] - w.z[j]
            val l = sqrt(dx * dx + dz * dz)
            if (acc + l >= s || j == j1[e] - 1) {
                val t = if (l < 1e-6f) 0f else ((s - acc) / l).coerceIn(0f, 1f)
                out[0] = w.x[j] + dx * t; out[1] = w.z[j] + dz * t
                return
            }
            acc += l
        }
        out[0] = w.x[j0[e]]; out[1] = w.z[j0[e]]
    }

    /**
     * Linie auf Kante [e] von Lage [a] bis [b] (m ab Anfangsknoten; b < a = gegen die Kantenrichtung), angehängt an
     * xs/zs (ohne Doppelpunkt am Anfang, falls der schon dasteht)
     */
    fun appendLine(e: Int, a: Float, b: Float, xs: MutableList<Float>, zs: MutableList<Float>) {
        val w = ways[way[e]]
        val m = j1[e] - j0[e] + 1
        val cum = FloatArray(m)
        for (q in 1 until m) {
            val j = j0[e] + q
            cum[q] = cum[q - 1] + sqrt((w.x[j] - w.x[j - 1]).let { it * it } + (w.z[j] - w.z[j - 1]).let { it * it })
        }
        val p = FloatArray(2)
        fun add(x: Float, z: Float) {
            if (xs.isNotEmpty() && kotlin.math.abs(xs.last() - x) < 0.01f && kotlin.math.abs(zs.last() - z) < 0.01f) return
            xs.add(x); zs.add(z)
        }
        pointAt(e, a, p); add(p[0], p[1])
        if (b >= a) { for (q in 0 until m) if (cum[q] > a && cum[q] < b) add(w.x[j0[e] + q], w.z[j0[e] + q]) }
        else for (q in m - 1 downTo 0) if (cum[q] < a && cum[q] > b) add(w.x[j0[e] + q], w.z[j0[e] + q])
        pointAt(e, b, p); add(p[0], p[1])
    }

    /** Kurzbeschreibung einer Kante für Log/Diagnose */
    fun describe(e: Int): String {
        val w = ways[way[e]]
        val flags = buildString {
            if (w.bridge) append(" Brücke")
            if (w.layer != 0) append(" layer ${w.layer}")
            if (w.oneway) append(" Einbahn")
            if (w.noBike) append(" ohne Rad")
        }
        return String.format(Locale.US, "%s „%s“ (Weg %d, Kante %d: Knoten %d → %d, %.0f m, halbe Breite %.1f%s)",
            KIND_NAMES.getOrElse(w.kind) { "?" }, w.name ?: "–", w.id, e, osm[from[e]], osm[to[e]], len[e], w.half, flags)
    }

    fun summary(): String {
        val size = IntArray(comps)
        for (c in comp) size[c]++
        val big = size.maxOrNull() ?: 0
        val ends = degree.count { it == 1 }
        val junctions = degree.count { it >= 3 }
        val total = len.sum()
        return String.format(Locale.GERMANY,
            "Straßennetz: %d Knoten (%d Kreuzungen, %d Sackgassen/Enden), %d Kanten, %.0f km, %d Komponenten (größte %d Knoten = %.0f %%), %d Wege ohne Knoten",
            nodeCount, junctions, ends, edgeCount, total / 1000, comps, big, if (nodeCount > 0) big * 100.0 / nodeCount else 0.0, skipped)
    }

    private fun cell(v: Float) = floor(v / CELL).toInt()
    private fun key(a: Int, b: Int) = ((a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)) * -7046029254386353131L

    companion object {
        private const val CELL = 16f
        val KIND_NAMES = arrayOf("Hauptstraße", "Kreisstraße", "Nebenstraße", "Zufahrt", "Radweg", "Wirtschaftsweg", "Pfad", "Gleis", "Bach")
    }
}

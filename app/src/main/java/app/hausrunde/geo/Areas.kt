package app.hausrunde.geo

import app.hausrunde.route.Route
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Flächennutzung aus OSM (Wald, Wasser, Felder, Wiesen, Obstwiesen, Wohn- und Gewerbegebiete, Steinbrüche,
 * Gebüsch, Heide, Friedhöfe/Kleingärten, Weiden). Wald- und Wasserflächen aus OSM (Flächen und Multipolygone, dazu Flüsse/Kanäle als Linien mit Breite).
 * [mask] füllt für ein Rechteck ein Raster per Scanline (gerade-ungerade-Regel über alle Ringe einer Fläche,
 * so zählen innere Ringe automatisch als Loch).
 */
class Areas private constructor(private val polys: List<Poly>, private val lines: List<Line>, val pastures: List<Pasture>) {
    val count get() = polys.size + lines.size

    private class Poly(val kind: Int, val river: Boolean, val ex: FloatArray, val ez: FloatArray, val fx: FloatArray, val fz: FloatArray) {
        // Kanten (ex,ez)→(fx,fz); je 192-m-Band in z die Kanten, die es berühren
        val bands = HashMap<Int, IntArray>()
        val minX: Float = min(ex.minOrNull() ?: 0f, fx.minOrNull() ?: 0f)
        val maxX: Float = max(ex.maxOrNull() ?: 0f, fx.maxOrNull() ?: 0f)
        val minZ: Float = min(ez.minOrNull() ?: 0f, fz.minOrNull() ?: 0f)
        val maxZ: Float = max(ez.maxOrNull() ?: 0f, fz.maxOrNull() ?: 0f)

        init {
            val tmp = HashMap<Int, ArrayList<Int>>()
            for (i in ex.indices) {
                val b0 = floor(min(ez[i], fz[i]) / BAND).toInt(); val b1 = floor(max(ez[i], fz[i]) / BAND).toInt()
                for (b in b0..b1) tmp.getOrPut(b) { ArrayList() }.add(i)
            }
            for ((b, l) in tmp) bands[b] = l.toIntArray()
        }
    }

    private class Line(val half: Float, val x: FloatArray, val z: FloatArray) {
        val minX = x.min() - half; val maxX = x.max() + half
        val minZ = z.min() - half; val maxZ = z.max() + half
    }

    /** Wasserflächen als Kanten (ex, ez, fx, fz; alle Ringe, gerade-ungerade-Regel) und ob es ein Fluss/Kanal ist */
    fun waterPolys(): List<Pair<Array<FloatArray>, Boolean>> =
        polys.filter { it.kind and WATER != 0 }.map { arrayOf(it.ex, it.ez, it.fx, it.fz) to it.river }

    /** Flüsse/Kanäle als Linien: halbe Breite, x, z */
    fun waterLines(): List<Triple<Float, FloatArray, FloatArray>> = lines.map { Triple(it.half, it.x, it.z) }

    /** Punkttest für Flächen mit einem der [bits] (gerade/ungerade Kantenzahl); null, wenn es keine gibt */
    fun tester(bits: Int): ((Float, Float) -> Boolean)? {
        val sel = polys.filter { it.kind and bits != 0 }
        if (sel.isEmpty()) return null
        // je 64-m-Zelle die Flächen, deren Rechteck sie berührt (sonst bei langen Strecken Tausende je Abfrage)
        val grid = HashMap<Long, ArrayList<Poly>>()
        for (p in sel) for (j in floor(p.minZ / 64f).toInt()..floor(p.maxZ / 64f).toInt())
            for (i in floor(p.minX / 64f).toInt()..floor(p.maxX / 64f).toInt())
                grid.getOrPut(gk(i, j)) { ArrayList(2) }.add(p)
        return { x, z ->
            val cell = grid[gk(floor(x / 64f).toInt(), floor(z / 64f).toInt())]
            cell != null && cell.any { p ->
                if (x < p.minX || x > p.maxX || z < p.minZ || z > p.maxZ) false else {
                    var inside = false
                    for (e in p.bands[floor(z / BAND).toInt()] ?: IntArray(0)) {
                        val az = p.ez[e]; val bz = p.fz[e]
                        if ((az <= z) == (bz <= z)) continue
                        if (p.ex[e] + (z - az) * (p.fx[e] - p.ex[e]) / (bz - az) > x) inside = !inside
                    }
                    inside
                }
            }
        }
    }

    /** Zellschlüssel, gemischt (Long.hashCode = hi xor lo kollidiert bei Nachbarzellen ständig) */
    private fun gk(i: Int, j: Int) = ((i.toLong() shl 32) or (j.toLong() and 0xFFFFFFFFL)) * -7046029254386353131L

    /** Raster ab (x0, z0) mit n × n Zellen der Größe cell; Wert = FOREST/WATER-Bits */
    class Mask(val x0: Float, val z0: Float, val cell: Float, val n: Int, val v: ShortArray) {
        fun at(x: Float, z: Float): Int {
            val i = floor((x - x0) / cell).toInt().coerceIn(0, n - 1)
            val j = floor((z - z0) / cell).toInt().coerceIn(0, n - 1)
            return v[j * n + i].toInt() and 0xFFFF
        }
    }

    fun mask(x0: Float, z0: Float, cell: Float, n: Int): Mask {
        val v = ShortArray(n * n)
        val x1 = x0 + n * cell; val z1 = z0 + n * cell
        val xs = FloatArray(256)
        for (p in polys) {
            if (p.maxX < x0 || p.minX > x1 || p.maxZ < z0 || p.minZ > z1) continue
            val bit = p.kind
            // Wald überschreibt Bits 5–7 (Baumart statt Feldfrucht); Wälder kommen zuletzt, siehe parse
            val keep = if (p.kind and FOREST != 0) 0xFF1F else 0xFFFF
            for (j in 0 until n) {
                val z = z0 + (j + 0.5f) * cell
                val edges = p.bands[floor(z / BAND).toInt()] ?: continue
                var k = 0
                var buf = xs
                for (e in edges) {
                    val az = p.ez[e]; val bz = p.fz[e]
                    if ((az <= z) == (bz <= z)) continue
                    val x = p.ex[e] + (z - az) * (p.fx[e] - p.ex[e]) / (bz - az)
                    if (k == buf.size) buf = buf.copyOf(k * 2)
                    buf[k++] = x
                }
                if (k < 2) continue
                java.util.Arrays.sort(buf, 0, k)
                var q = 0
                while (q + 1 < k) {
                    val a = buf[q]; val b = buf[q + 1]
                    val i0 = max(0, kotlin.math.ceil((a - x0) / cell - 0.5f).toInt())
                    val i1 = min(n - 1, floor((b - x0) / cell - 0.5f).toInt())
                    for (i in i0..i1) v[j * n + i] = ((v[j * n + i].toInt() and keep) or bit).toShort()
                    q += 2
                }
            }
        }
        for (l in lines) {
            if (l.maxX < x0 || l.minX > x1 || l.maxZ < z0 || l.minZ > z1) continue
            for (s in 0 until l.x.size - 1) {
                val ax = l.x[s]; val az = l.z[s]; val bx = l.x[s + 1]; val bz = l.z[s + 1]
                val i0 = max(0, floor((min(ax, bx) - l.half - x0) / cell).toInt())
                val i1 = min(n - 1, floor((max(ax, bx) + l.half - x0) / cell).toInt())
                val j0 = max(0, floor((min(az, bz) - l.half - z0) / cell).toInt())
                val j1 = min(n - 1, floor((max(az, bz) + l.half - z0) / cell).toInt())
                val dx = bx - ax; val dz = bz - az; val l2 = (dx * dx + dz * dz).coerceAtLeast(1e-6f)
                for (j in j0..j1) for (i in i0..i1) {
                    val px = x0 + (i + 0.5f) * cell; val pz = z0 + (j + 0.5f) * cell
                    val t = (((px - ax) * dx + (pz - az) * dz) / l2).coerceIn(0f, 1f)
                    val qx = ax + dx * t - px; val qz = az + dz * t - pz
                    if (qx * qx + qz * qz <= l.half * l.half) v[j * n + i] = (v[j * n + i].toInt() or WATER).toShort()
                }
            }
        }
        return Mask(x0, z0, cell, n, v)
    }

    companion object {
        const val FOREST = 1
        const val WATER = 2
        const val FARMLAND = 4
        const val MEADOW = 8
        const val ORCHARD = 16
        /** Bits 8–13: Wohngebiet, Gewerbe, Steinbruch, Gebüsch, Heide, Friedhof/Kleingärten */
        const val RESIDENTIAL = 256
        const val INDUSTRIAL = 512
        const val QUARRY = 1024
        const val SCRUB = 2048
        const val HEATH = 4096
        const val GARDEN = 8192
        /** Parkplatz (Asphalt), Einzelhandelsfläche (Läden erkennen) */
        const val PARKING = 16384
        const val RETAIL = 32768
        /** Bits 5–7: Feldfrucht (je Fläche fest, aus der OSM-Id) */
        const val CROP_SHIFT = 5
        /** Bei Wiese (ohne Wald/Acker) in den Bits 5–6: Weide (kurz gefressen) bzw. Auslauf (zertreten) */
        const val GRAZED = 32
        const val PADDOCK = 64
        /** Bei Wald Bits 5–6: Baumart aus leaf_type (ersatzweise wood=*) */
        const val LEAF_SHIFT = 5
        const val LEAF_UNKNOWN = 0
        const val LEAF_NEEDLE = 1
        const val LEAF_BROAD = 2
        const val LEAF_MIXED = 3

        private fun leafOf(tags: JSONObject): Int = when (tags.optString("leaf_type")) {
            "needleleaved" -> LEAF_NEEDLE
            "broadleaved", "leafless" -> LEAF_BROAD
            "mixed" -> LEAF_MIXED
            else -> when (tags.optString("wood")) {
                "coniferous" -> LEAF_NEEDLE
                "deciduous" -> LEAF_BROAD
                "mixed" -> LEAF_MIXED
                else -> LEAF_UNKNOWN
            }
        }
        private const val BAND = 192f

        private fun kindOf(tags: JSONObject, id: Long): Int {
            val lu = tags.optString("landuse"); val nat = tags.optString("natural"); val ww = tags.optString("waterway")
            return when {
                lu == "forest" || nat == "wood" -> FOREST or (leafOf(tags) shl LEAF_SHIFT)
                nat == "water" || ww == "riverbank" || lu == "reservoir" || lu == "water" -> WATER
                isPaddock(tags) -> MEADOW or PADDOCK
                isPasture(tags) -> MEADOW or GRAZED
                lu == "farmland" -> FARMLAND or (((id * 2654435761L) ushr 13).toInt() and 7 shl CROP_SHIFT)
                lu == "meadow" || lu == "grass" -> MEADOW
                lu == "orchard" -> ORCHARD
                lu == "residential" -> RESIDENTIAL
                tags.optString("amenity") == "parking" || tags.optString("amenity") == "fuel" -> PARKING
                lu == "retail" -> INDUSTRIAL or RETAIL
                lu == "industrial" || lu == "commercial" -> INDUSTRIAL
                lu == "quarry" -> QUARRY
                lu == "cemetery" || lu == "allotments" -> GARDEN
                nat == "scrub" -> SCRUB
                nat == "heath" -> HEATH
                else -> 0
            }
        }

        private fun isPaddock(tags: JSONObject) = tags.optString("landuse") == "paddock" || tags.optString("meadow") == "paddock"
        private fun isPasture(tags: JSONObject) =
            tags.optString("landuse").let { it == "pasture" || it == "animal_keeping" } || tags.optString("meadow") == "pasture"

        fun parse(docs: List<JSONObject>, route: Route): Areas {
            val polys = ArrayList<Poly>(); val lines = ArrayList<Line>()
            val pastures = ArrayList<Pasture>()
            val seen = HashSet<String>()
            for (json in docs) {
            val els = json.optJSONArray("elements") ?: continue
            val p = FloatArray(2)
            fun geom(g: JSONArray): Pair<FloatArray, FloatArray>? {
                val xs = ArrayList<Float>(g.length()); val zs = ArrayList<Float>(g.length())
                for (j in 0 until g.length()) {
                    val pt = g.optJSONObject(j) ?: continue // Knoten außerhalb des Ausschnitts: null
                    route.project(pt.getDouble("lat"), pt.getDouble("lon"), p)
                    xs.add(p[0]); zs.add(p[1])
                }
                return if (xs.size < 2) null else xs.toFloatArray() to zs.toFloatArray()
            }
            for (i in 0 until els.length()) {
                val e = els.getJSONObject(i)
                val tags = e.optJSONObject("tags") ?: continue
                val type = e.optString("type")
                if (!seen.add(type + e.optLong("id"))) continue
                val ww = tags.optString("waterway")
                if (type == "way" && (ww == "river" || ww == "canal")) {
                    // Durchlass/Tunnel (unter einem Straßendamm): kein offenes Wasser
                    if (tags.optString("tunnel") in setOf("yes", "culvert", "flooded") || tags.optString("covered") == "yes") continue
                    val g = geom(e.optJSONArray("geometry") ?: continue) ?: continue
                    // ohne Breite: kleiner Fluss (die großen haben meist eine Fläche oder eine Breite)
                    val w = tags.optString("width").replace(',', '.').takeWhile { it.isDigit() || it == '.' }.toFloatOrNull()
                        ?: if (ww == "river") 8f else 12f
                    lines.add(Line(w.coerceIn(3f, 300f) / 2, g.first, g.second))
                    continue
                }
                val kind = kindOf(tags, e.optLong("id"))
                if (kind == 0) continue
                val parts = ArrayList<Pair<FloatArray, FloatArray>>()
                if (type == "way") {
                    geom(e.optJSONArray("geometry") ?: continue)?.let { parts.add(it) }
                } else if (type == "relation") {
                    if (tags.optString("type") != "multipolygon") continue
                    val mem = e.optJSONArray("members") ?: continue
                    for (m in 0 until mem.length()) {
                        val mo = mem.optJSONObject(m) ?: continue
                        if (mo.optString("type") != "way") continue
                        geom(mo.optJSONArray("geometry") ?: continue)?.let { parts.add(it) }
                    }
                }
                val rings = rings(parts)
                if (rings.isEmpty()) continue
                if (kind and FOREST == 0 && (isPaddock(tags) || isPasture(tags)))
                    pastures.add(Pasture(e.optLong("id"), Pasture.animal(tags, e.optLong("id")), rings))
                // Kanten aller Ringe (jeweils geschlossen)
                var cnt = 0
                for ((xs, _) in rings) cnt += xs.size
                val ex = FloatArray(cnt); val ez = FloatArray(cnt); val fx = FloatArray(cnt); val fz = FloatArray(cnt)
                var k = 0
                for ((xs, zs) in rings) for (j in xs.indices) {
                    val nj = (j + 1) % xs.size
                    ex[k] = xs[j]; ez[k] = zs[j]; fx[k] = xs[nj]; fz[k] = zs[nj]; k++
                }
                val river = ww == "riverbank" || tags.optString("water") in setOf("river", "canal", "stream", "oxbow", "ditch")
                polys.add(Poly(kind, river, ex, ez, fx, fz))
            }
            }
            // Wälder zuletzt ins Raster, damit ihre Baumart nicht von darunterliegenden Feldern verfälscht wird
            return Areas(polys.sortedBy { it.kind and FOREST }, lines, pastures)
        }

        /** Wegstücke an gleichen Endpunkten zu Ringen verbinden; offene Reste werden geschlossen. */
        private fun rings(parts: List<Pair<FloatArray, FloatArray>>): List<Pair<FloatArray, FloatArray>> {
            val left = parts.toMutableList()
            val out = ArrayList<Pair<FloatArray, FloatArray>>()
            fun same(ax: Float, az: Float, bx: Float, bz: Float) = (ax - bx) * (ax - bx) + (az - bz) * (az - bz) < 0.01f
            while (left.isNotEmpty()) {
                val (x0, z0) = left.removeAt(0)
                val xs = ArrayList<Float>(x0.toList()); val zs = ArrayList<Float>(z0.toList())
                var grown = true
                while (grown && !same(xs.first(), zs.first(), xs.last(), zs.last())) {
                    grown = false
                    val it = left.iterator()
                    while (it.hasNext()) {
                        val (px, pz) = it.next()
                        val ex = xs.last(); val ez = zs.last()
                        when {
                            same(px.first(), pz.first(), ex, ez) -> { for (j in 1 until px.size) { xs.add(px[j]); zs.add(pz[j]) } }
                            same(px.last(), pz.last(), ex, ez) -> { for (j in px.size - 2 downTo 0) { xs.add(px[j]); zs.add(pz[j]) } }
                            else -> continue
                        }
                        it.remove(); grown = true; break
                    }
                }
                if (same(xs.first(), zs.first(), xs.last(), zs.last())) { xs.removeAt(xs.size - 1); zs.removeAt(zs.size - 1) }
                if (xs.size >= 3) out.add(xs.toFloatArray() to zs.toFloatArray())
            }
            return out
        }
    }
}

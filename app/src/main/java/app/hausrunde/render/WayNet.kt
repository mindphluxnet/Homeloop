package app.hausrunde.render

import app.hausrunde.geo.Kind
import app.hausrunde.geo.Way
import app.hausrunde.render.World.Companion.TILE
import java.util.stream.IntStream
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Wege aus den Kartendaten neben dem Straßennetz: Gleise und Bäche werden je Geländekachel als Bänder gezeichnet
 * (Straßen zeichnet [Roads]); alle Wege dienen außerdem für Abstände (Bäume, Hecken, Laternen, Masten).
 * - Bäche liegen auf dem Geländenetz
 * - Gleise haben ein entlang des Wegs geglättetes Höhenprofil aus dem Höhenmodell (steigen kaum, liegen auf
 *   Dämmen und in Einschnitten); an Straßen bleiben sie unter der Fahrbahn (Bahnübergang)
 * - Bahnbrücken: fest zwischen den Rampen, über der Strecke mit Durchfahrtshöhe und Widerlagern
 */
internal class Net(private val ways: List<Way>, private val idx: RouteIndex, realMasts: List<FloatArray> = emptyList()) {
    /** Kachel → Segmente (Weg << 32 | Index), nur Gleise und Bäche */
    private val byTile = HashMap<Long, LongList>()
    /** 32-m-Zellen → Wegpunkte, für den Baumabstand */
    private val grid = HashMap<Long, LongList>()
    /** Brücke führt über die Strecke */
    private val over = BooleanArray(ways.size)
    /** Höhenprofil je Wegpunkt (Gleise) oder null (Band folgt dem Geländenetz) */
    private val prof = arrayOfNulls<FloatArray>(ways.size)
    /** 16-m-Zellen → Segmente, deren Band die Zelle berührt */
    private val segs = HashMap<Long, LongList>()
    /** Oberleitungsmasten je Gleissegment (Weg << 32 | Index): Mast x, z und Fußpunkt am Gleis x, z, Anteil t */
    private val masts = HashMap<Long, ArrayList<FloatArray>>()
    /** Streckenlänge bis zu jedem Wegpunkt (für die Oberleitungsmasten, bei Bedarf berechnet) */
    private val cums = arrayOfNulls<FloatArray>(ways.size)
    /** Zahl der eingetragenen und der ergänzten Oberleitungsmasten */
    var mastCount = intArrayOf(0, 0); private set

    init {
        for ((w, way) in ways.withIndex()) {
            for (j in 0 until way.x.size) {
                val v = (w.toLong() shl 32) or j.toLong()
                grid.getOrPut(key(floor(way.x[j] / 32f).toInt(), floor(way.z[j] / 32f).toInt())) { LongList(8) }.add(v)
                if (j == way.x.size - 1) continue
                if (way.kind >= Kind.RAIL) {
                    val mx = (way.x[j] + way.x[j + 1]) / 2; val mz = (way.z[j] + way.z[j + 1]) / 2
                    byTile.getOrPut(key(floor(mx / TILE).toInt(), floor(mz / TILE).toInt())) { LongList(64) }.add(v)
                }
                val h = way.half
                val x0 = floor((min(way.x[j], way.x[j + 1]) - h) / SEG).toInt(); val x1 = floor((max(way.x[j], way.x[j + 1]) + h) / SEG).toInt()
                val z0 = floor((min(way.z[j], way.z[j + 1]) - h) / SEG).toInt(); val z1 = floor((max(way.z[j], way.z[j + 1]) + h) / SEG).toInt()
                for (a in x0..x1) for (b in z0..z1) segs.getOrPut(key(a, b)) { LongList(4) }.add(v)
            }
        }
        // Bahnbrücken; Enden merken (Punkt auf 10 cm gerundet → Höhe)
        val tmp = FloatArray(8)
        val ends = HashMap<Long, Float>()
        for ((w, way) in ways.withIndex()) if (way.kind == Kind.RAIL && way.bridge) {
            val p = bridge(w, tmp)
            prof[w] = p
            for (j in intArrayOf(0, way.x.size - 1)) {
                val k = pk(way.x[j], way.z[j])
                ends[k] = max(ends[k] ?: Float.NEGATIVE_INFINITY, p[j])
            }
        }
        // übrige Gleise: geglättetes Höhenmodell, an Brückenenden Rampe
        IntStream.range(0, ways.size).parallel().forEach { w ->
            val way = ways[w]; if (way.kind != Kind.RAIL || way.bridge) return@forEach
            val m = way.x.size
            val e0 = ends[pk(way.x[0], way.z[0])]; val e1 = ends[pk(way.x[m - 1], way.z[m - 1])]
            val p = rail(w) ?: return@forEach
            if (e0 != null || e1 != null) ramp(way, p, e0, e1)
            prof[w] = p
        }
        placeMasts(realMasts)
    }

    /**
     * Oberleitungsmasten: eingetragene (OSM power=catenary_mast) am nächsten elektrifizierten Gleis bis [MAST_REACH] m,
     * sonst etwa alle [MAST_STEP] m einer rechts neben dem Gleis – nicht dort, wo schon ein eingetragener steht
     * (die Strecke ist dann wohl erfasst), und nicht auf Straßen oder Wegen (Bahnübergänge): dann einige Meter
     * versetzt oder gar nicht.
     */
    private fun placeMasts(real: List<FloatArray>) {
        val el = ways.indices.filter { ways[it].kind == Kind.RAIL && ways[it].electric }
        if (el.isEmpty()) return
        val used = ArrayList<FloatArray>()
        for (m in real) {
            var bw = -1; var bj = 0; var bd = MAST_REACH; var bt = 0f
            for (w in el) {
                val way = ways[w]
                for (j in 0 until way.x.size - 1) {
                    val ax = way.x[j]; val az = way.z[j]
                    if (kotlin.math.abs(ax - m[0]) > 20f || kotlin.math.abs(az - m[1]) > 20f) continue
                    val ex = way.x[j + 1] - ax; val ez = way.z[j + 1] - az
                    val l2 = (ex * ex + ez * ez).coerceAtLeast(1e-6f)
                    val t = (((m[0] - ax) * ex + (m[1] - az) * ez) / l2).coerceIn(0f, 1f)
                    val dx = ax + ex * t - m[0]; val dz = az + ez * t - m[1]
                    val d = sqrt(dx * dx + dz * dz)
                    if (d < bd) { bd = d; bw = w; bj = j; bt = t }
                }
            }
            if (bw < 0) continue
            val way = ways[bw]
            val fx = way.x[bj] + (way.x[bj + 1] - way.x[bj]) * bt; val fz = way.z[bj] + (way.z[bj + 1] - way.z[bj]) * bt
            addMast(bw, bj, floatArrayOf(m[0], m[1], fx, fz, bt))
            used.add(m)
            mastCount[0]++
        }
        // eingetragene Masten im 16-m-Raster, für die Lückenprüfung
        val near = HashMap<Long, ArrayList<FloatArray>>()
        for (m in used) near.getOrPut(key(floor(m[0] / 16f).toInt(), floor(m[1] / 16f).toInt())) { ArrayList(2) }.add(m)
        fun realNear(x: Float, z: Float): Boolean {
            val r = (MAST_COVER / 16f).toInt() + 1
            val cx = floor(x / 16f).toInt(); val cz = floor(z / 16f).toInt()
            for (a in cx - r..cx + r) for (b in cz - r..cz + r) for (m in near[key(a, b)] ?: continue) {
                val dx = m[0] - x; val dz = m[1] - z
                if (dx * dx + dz * dz < MAST_COVER * MAST_COVER) return true
            }
            return false
        }
        val out = FloatArray(5)
        fun blocked(x: Float, z: Float): Boolean {
            if (onRoad(x, z, 1.2f, Kind.PATH)) return true
            val i = idx.nearestPoint(x, z, out)
            return out[1] < idx.half(i) + 1.2f
        }
        for (w in el) {
            val way = ways[w]
            val c = cums[w] ?: cum(way).also { cums[w] = it }
            val len = c[c.size - 1]
            var s = MAST_STEP / 2
            while (s < len) {
                for (o in MAST_SHIFT) {
                    val q = s + o
                    if (q < 0f || q > len) continue
                    // Segment und Anteil an Weglänge q
                    var j = java.util.Arrays.binarySearch(c, q).let { if (it >= 0) it else -it - 2 }.coerceIn(0, way.x.size - 2)
                    while (j < way.x.size - 2 && c[j + 1] - c[j] < 1e-3f) j++
                    val dl = (c[j + 1] - c[j]).coerceAtLeast(1e-3f)
                    val t = ((q - c[j]) / dl).coerceIn(0f, 1f)
                    val ex = (way.x[j + 1] - way.x[j]) / dl; val ez = (way.z[j + 1] - way.z[j]) / dl
                    val fx = way.x[j] + ex * dl * t; val fz = way.z[j] + ez * dl * t
                    val mx = fx - ez * 3.2f; val mz = fz + ex * 3.2f
                    if (realNear(fx, fz)) break
                    if (blocked(mx, mz)) continue
                    addMast(w, j, floatArrayOf(mx, mz, fx, fz, t))
                    mastCount[1]++
                    break
                }
                s += MAST_STEP
            }
        }
    }

    private fun addMast(w: Int, j: Int, m: FloatArray) {
        masts.getOrPut((w.toLong() shl 32) or j.toLong()) { ArrayList(1) }.add(m)
    }

    /**
     * Nächster Weg bis [reach] m mit Art höchstens [maxKind] (Standard: keine Gleise/Bäche): (Fußpunkt x, z,
     * Richtung x, z, halbe Breite, Abstand) oder null.
     */
    fun nearestWay(x: Float, z: Float, reach: Float, maxKind: Int = Kind.PATH): FloatArray? {
        var best: FloatArray? = null; var bd = reach
        val r = (reach / SEG).toInt() + 1
        val cx = floor(x / SEG).toInt(); val cz = floor(z / SEG).toInt()
        for (a in cx - r..cx + r) for (b in cz - r..cz + r) {
            val l = segs[key(a, b)] ?: continue
            for (v in l) {
                val way = ways[(v shr 32).toInt()]; val j = v.toInt()
                if (way.kind > maxKind) continue
                val ax = way.x[j]; val az = way.z[j]
                val ex = way.x[j + 1] - ax; val ez = way.z[j + 1] - az
                val l2 = ex * ex + ez * ez
                if (l2 < 1e-4f) continue
                val t = (((x - ax) * ex + (z - az) * ez) / l2).coerceIn(0f, 1f)
                val px = ax + ex * t; val pz = az + ez * t
                val d = sqrt((px - x) * (px - x) + (pz - z) * (pz - z))
                if (d < bd) { bd = d; val el = sqrt(l2); best = floatArrayOf(px, pz, ex / el, ez / el, way.half, d) }
            }
        }
        return best
    }

    /** Diagnose: Gleise und Bäche bis [reach] m um (x, z) – Art, OSM-Id, Abstand zur Mitte, Bandhöhe */
    fun describeNear(x: Float, z: Float, reach: Float): List<String> {
        val best = HashMap<Int, FloatArray>()
        val r = (reach / SEG).toInt() + 1
        val cx = floor(x / SEG).toInt(); val cz = floor(z / SEG).toInt()
        for (a in cx - r..cx + r) for (b in cz - r..cz + r) {
            val l = segs[key(a, b)] ?: continue
            for (v in l) {
                val w = (v shr 32).toInt(); val way = ways[w]; val j = v.toInt()
                if (way.kind < Kind.RAIL) continue
                val ax = way.x[j]; val az = way.z[j]
                val ex = way.x[j + 1] - ax; val ez = way.z[j + 1] - az
                val l2 = (ex * ex + ez * ez).coerceAtLeast(1e-6f)
                val t = (((x - ax) * ex + (z - az) * ez) / l2).coerceIn(0f, 1f)
                val px = ax + ex * t - x; val pz = az + ez * t - z
                val d = sqrt(px * px + pz * pz)
                if (d > reach) continue
                val h = prof[w]?.let { p -> p[j] + (p[j + 1] - p[j]) * t } ?: Float.NaN
                if (best[w]?.let { d < it[0] } != false) best[w] = floatArrayOf(d, h)
            }
        }
        return best.entries.sortedBy { it.value[0] }.map { (w, v) ->
            val way = ways[w]
            String.format(java.util.Locale.US, "%s „%s“ (Weg %d): Mitte %.1f m, halbe Breite %.1f, Band %s%s",
                app.hausrunde.geo.RoadGraph.KIND_NAMES.getOrElse(way.kind) { "?" }, way.name ?: "–", way.id, v[0], way.half,
                if (v[1].isNaN()) "auf Gelände" else String.format(java.util.Locale.US, "%.2f", v[1]), if (way.bridge) " Brücke" else "")
        }
    }

    /** Liegt (x, z) auf einem Weg (Art höchstens [maxKind]) oder näher als [margin] an seinem Rand? */
    fun onRoad(x: Float, z: Float, margin: Float, maxKind: Int = Int.MAX_VALUE): Boolean {
        val cx = floor(x / SEG).toInt(); val cz = floor(z / SEG).toInt()
        for (a in cx - 1..cx + 1) for (b in cz - 1..cz + 1) {
            val l = segs[key(a, b)] ?: continue
            for (v in l) {
                val way = ways[(v shr 32).toInt()]; val j = v.toInt()
                if (way.kind > maxKind) continue
                val ax = way.x[j]; val az = way.z[j]
                val ex = way.x[j + 1] - ax; val ez = way.z[j + 1] - az
                val l2 = (ex * ex + ez * ez).coerceAtLeast(1e-6f)
                val t = (((x - ax) * ex + (z - az) * ez) / l2).coerceIn(0f, 1f)
                val qx = ax + ex * t - x; val qz = az + ez * t - z
                val r = way.half + margin
                if (qx * qx + qz * qz < r * r) return true
            }
        }
        return false
    }

    /** Nachbarpunkte von j für die Richtung; ein Ring läuft über den Anfangspunkt hinweg */
    private fun around(way: Way, j: Int): Pair<Int, Int> {
        val n = way.x.size
        if (way.closed && (j == 0 || j == n - 1)) return Pair(n - 2, 1)
        return Pair(maxOf(0, j - 1), minOf(n - 1, j + 1))
    }

    /** Zellschlüssel, gemischt: Long.hashCode (hi xor lo) gäbe für Nachbarzellen ständig Kollisionen */
    private fun key(a: Int, b: Int) = ((a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)) * -7046029254386353131L
    private fun pk(x: Float, z: Float) = key(Math.round(x * 10f), Math.round(z * 10f))

    /** Gleis: Höhenmodell entlang des Wegs über ±50 m geglättet, Enden unverändert; null ohne Höhenmodell */
    private fun rail(w: Int): FloatArray? {
        val way = ways[w]
        val m = way.x.size
        val raw = FloatArray(m) { j -> idx.dem(way.x[j], way.z[j]) }
        if (raw.any { it.isNaN() }) return null
        val rad = 10
        return FloatArray(m) { j ->
            val r = minOf(rad, j, m - 1 - j)
            var a = 0f
            for (q in j - r..j + r) a += raw[q]
            a / (2 * r + 1)
        }
    }

    /** Brücke: Enden aus dem Höhenmodell auf der Rampe (unter der Brücke zeigt es das Tal), dazwischen linear */
    private fun bridge(w: Int, tmp: FloatArray): FloatArray {
        val way = ways[w]
        val m = way.x.size
        fun at(x: Float, z: Float): Float { height(x, z, idx, tmp); return if (tmp[5].isNaN()) tmp[0] else tmp[5] }
        fun end(j: Int, k: Int): Float {
            val dx = way.x[j] - way.x[k]; val dz = way.z[j] - way.z[k]
            val l = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-3f)
            return max(at(way.x[j], way.z[j]), at(way.x[j] + dx / l * 8f, way.z[j] + dz / l * 8f))
        }
        val h0 = end(0, 1); val h1 = end(m - 1, m - 2)
        val cum = cum(way)
        // über der Strecke: mindestens 5,5 m über deren Fahrbahn
        var floor = Float.NEGATIVE_INFINITY
        for (j in 0 until m) {
            height(way.x[j], way.z[j], idx, tmp)
            if (tmp[1] < idx.half(tmp[4].toInt()) + 1.5f) { floor = max(floor, tmp[6] + 5.5f); over[w] = true }
        }
        return FloatArray(m) { j -> max(h0 + (h1 - h0) * cum[j] / cum[m - 1].coerceAtLeast(1f) + 0.3f, floor) }
    }

    private fun cum(way: Way): FloatArray {
        val c = FloatArray(way.x.size)
        for (j in 1 until way.x.size) c[j] = c[j - 1] + sqrt((way.x[j] - way.x[j - 1]).let { it * it } + (way.z[j] - way.z[j - 1]).let { it * it })
        return c
    }

    /** Profil zu den Brückenenden hin anheben: höchstens 6 % Gefälle von dort */
    private fun ramp(way: Way, p: FloatArray, e0: Float?, e1: Float?) {
        val c = cum(way); val m = p.size
        for (j in 0 until m) {
            if (e0 != null) p[j] = max(p[j], e0 - 0.06f * c[j])
            if (e1 != null) p[j] = max(p[j], e1 - 0.06f * (c[m - 1] - c[j]))
        }
    }

    /** Liegt (x, z) mindestens [margin] m neben jedem Weg? */
    fun clear(x: Float, z: Float, margin: Float): Boolean {
        val cx = floor(x / 32f).toInt(); val cz = floor(z / 32f).toInt()
        for (a in cx - 1..cx + 1) for (b in cz - 1..cz + 1) {
            val l = grid[key(a, b)] ?: continue
            for (v in l) {
                val way = ways[(v shr 32).toInt()]; val j = v.toInt()
                val dx = way.x[j] - x; val dz = way.z[j] - z
                // Punkte liegen ≤ 5 m auseinander; Bahn mit Lichtraum, an Bächen dürfen Bäume dicht stehen
                val r = when (way.kind) {
                    Kind.STREAM -> way.half + 1.5f
                    Kind.RAIL -> way.half + margin + 5f
                    else -> way.half + margin + 2.5f
                }
                if (dx * dx + dz * dz < r * r) return false
            }
        }
        return true
    }

    /**
     * Gleis- und Bachbänder der Kachel; Höhe vom Geländenetz [mesh] bzw. vom Profil. [cap]: Fahrbahnhöhe einer
     * Straße an (x, z), NaN daneben – dort bleiben Gleise darunter (Bahnübergang), außer auf Brücken.
     */
    fun build(tx: Int, tz: Int, mesh: (Float, Float) -> Float, cap: (Float, Float) -> Float): VB? {
        val segs = byTile[key(tx, tz)] ?: return null
        val vb = VB(segs.size * 12)
        for (v in segs) {
            val w = (v shr 32).toInt(); val j = v.toInt()
            val way = ways[w]
            val k = way.kind
            val hw = way.half; val c = Kind.COLOR[k]
            val p = prof[w]
            val c2 = if (way.bridge) null else cap
            val dy = 0.12f + (Kind.PATH - k) * 0.015f
            band(vb, way, j, p, way.bridge, mesh, -hw, hw, dy, c[0], c[1], c[2], Gl.MAT_PLAIN, c2, way.bridge && p != null)
            if (k == Kind.RAIL) {
                // Schwellen (dunkles Band) und zwei Schienen; mit Oberleitung Masten und Fahrdraht
                band(vb, way, j, p, way.bridge, mesh, -1.3f, 1.3f, dy + 0.06f, SLEEPER[0], SLEEPER[1], SLEEPER[2], Gl.MAT_PLAIN, c2)
                for (o in floatArrayOf(-0.72f, 0.72f))
                    band(vb, way, j, p, way.bridge, mesh, o - 0.04f, o + 0.04f, dy + 0.17f, STEEL[0], STEEL[1], STEEL[2], Gl.MAT_PLAIN, c2)
                if (way.electric) catenary(vb, way, w, j, p, mesh)
            }
            if (over[w] && p != null) {
                if (j == 0) abutment(vb, way, 0, 1, p[0], hw, mesh)
                if (j == way.x.size - 2) abutment(vb, way, j + 1, j, p[j + 1], hw, mesh)
            }
        }
        return if (vb.count > 0) vb else null
    }

    /** Oberleitung: Fahrdraht und Tragseil über dem Gleis, Masten mit Ausleger (siehe [placeMasts]) */
    private fun catenary(vb: VB, way: Way, w: Int, j: Int, p: FloatArray?, mesh: (Float, Float) -> Float) {
        val ax = way.x[j]; val az = way.z[j]; val bx = way.x[j + 1]; val bz = way.z[j + 1]
        val ya = p?.get(j) ?: mesh(ax, az); val yb = p?.get(j + 1) ?: mesh(bx, bz)
        val ta = max(ya, mesh(ax, az)); val tb = max(yb, mesh(bx, bz))
        Props.beam(vb, floatArrayOf(ax, ta + 5.6f, az), floatArrayOf(bx, tb + 5.6f, bz), 0.035f, WIRE)
        Props.beam(vb, floatArrayOf(ax, ta + 6.9f, az), floatArrayOf(bx, tb + 6.9f, bz), 0.035f, WIRE)
        for (m in masts[(w.toLong() shl 32) or j.toLong()] ?: return) {
            val mx = m[0]; val mz = m[1]; val fx = m[2]; val fz = m[3]
            val ty = ta + (tb - ta) * m[4]
            // Ausleger vom Mast über das Gleis hinaus (bis 0,3 m dahinter)
            val ox = fx - mx; val oz = fz - mz
            val ol = sqrt(ox * ox + oz * oz).coerceAtLeast(1e-3f)
            val ux = ox / ol; val uz = oz / ol
            Props.beam(vb, floatArrayOf(mx, min(mesh(mx, mz), ty) - 0.4f, mz), floatArrayOf(mx, ty + 7.4f, mz), 0.26f, MAST)
            Props.beam(vb, floatArrayOf(mx, ty + 7.0f, mz), floatArrayOf(fx + ux * 0.3f, ty + 7.0f, fz + uz * 0.3f), 0.1f, MAST)
            Props.beam(vb, floatArrayOf(mx, ty + 6.0f, mz), floatArrayOf(fx, ty + 5.65f, fz), 0.07f, MAST)
        }
    }

    /**
     * Widerlager am Brückenende j (k: Nachbarpunkt auf der Brücke): Betonwand quer zur Brücke von der
     * Fahrbahnplatte bis zum Boden – die Strecke führt so durch eine Unterführung statt unter einer freien Platte.
     */
    private fun abutment(vb: VB, way: Way, j: Int, k: Int, y: Float, hw: Float, mesh: (Float, Float) -> Float) {
        val dx = way.x[j] - way.x[k]; val dz = way.z[j] - way.z[k]
        val l = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-3f)
        val sx = -dz / l; val sz = dx / l
        val x = way.x[j]; val z = way.z[j]
        val top = y + 0.12f
        val wing = (top - mesh(x, z)).coerceIn(1f, 14f)
        fun pt(o: Float, yy: Float) = floatArrayOf(x + sx * o, yy, z + sz * o)
        fun ground(o: Float) = pt(o, mesh(x + sx * o, z + sz * o) - 0.3f)
        val c = WALL_DECK
        // unter der Fahrbahn: in 4 Streifen bis zum Boden (Gelände ist nicht eben)
        val n = 4
        for (s in 0 until n) {
            val a = -hw + 2 * hw * s / n; val b = -hw + 2 * hw * (s + 1) / n
            quad(vb, pt(a, top), pt(b, top), ground(b), ground(a), c[0], c[1], c[2], Gl.MAT_PLAIN)
        }
        // Flügel: Dreiecke von der Plattenkante schräg hinunter bis zum Fuß
        for (sg in floatArrayOf(-1f, 1f)) {
            val e = sg * hw; val f = sg * (hw + wing)
            quad(vb, pt(e, top), pt(e, top), ground(f), ground(e), c[0], c[1], c[2], Gl.MAT_PLAIN)
        }
    }

    /**
     * Band quer von l0 bis l1. Höhe: ohne [prof] das Geländenetz; mit Profil dessen Höhe (Brücken, [fixed])
     * bzw. mindestens das Profil; höchstens knapp unter [cap]. [deck]: Ränder als Brückenplatte mit Unterseite.
     */
    private fun band(vb: VB, way: Way, j: Int, prof: FloatArray?, fixed: Boolean, mesh: (Float, Float) -> Float,
                     l0: Float, l1: Float, dy: Float, r: Float, g: Float, b: Float, mat: Float,
                     cap: ((Float, Float) -> Float)? = null, deck: Boolean = false) {
        // Querrichtung an beiden Enden (rechts von (dx, dz) ist (−dz, dx))
        val sd = FloatArray(4)
        for ((s, i) in intArrayOf(j, j + 1).withIndex()) {
            val (a, e) = around(way, i)
            val dx = way.x[e] - way.x[a]; val dz = way.z[e] - way.z[a]
            val l = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-3f)
            sd[s * 2] = -dz / l; sd[s * 2 + 1] = dx / l
        }
        // fein unterteilt (längs ≤ 2 m, breite Bänder auch quer), damit das 12-m-Geländenetz nicht
        // zwischen den Stützpunkten durchsticht
        val len = sqrt((way.x[j + 1] - way.x[j]).let { it * it } + (way.z[j + 1] - way.z[j]).let { it * it })
        val k = maxOf(1, kotlin.math.ceil(len / 2f).toInt())
        val m = if (l1 - l0 > 1.5f) 2 else 1
        var prev: Array<FloatArray>? = null
        var prevW: Array<FloatArray>? = null
        for (q in 0..k) {
            val t = q.toFloat() / k
            val cx = way.x[j] + (way.x[j + 1] - way.x[j]) * t; val cz = way.z[j] + (way.z[j + 1] - way.z[j]) * t
            var sx = sd[0] + (sd[2] - sd[0]) * t; var sz = sd[1] + (sd[3] - sd[1]) * t
            val sl = sqrt(sx * sx + sz * sz).coerceAtLeast(1e-3f); sx /= sl; sz /= sl
            val pT = prof?.let { it[j] + (it[j + 1] - it[j]) * t }
            val row = Array(m + 1) { a ->
                val off = l0 + (l1 - l0) * a / m
                val x = cx + sx * off; val z = cz + sz * off
                val y = when {
                    pT == null -> mesh(x, z)
                    fixed -> pT
                    else -> max(pT, mesh(x, z))
                } + dy
                val top = cap?.invoke(x, z) ?: Float.NaN
                floatArrayOf(x, if (top.isNaN()) y else min(y, top - 0.03f), z)
            }
            prev?.let { pr -> for (a in 0 until m) quad(vb, pr[a], pr[a + 1], row[a + 1], row[a], r, g, b, mat) }
            // Brückenplatte: Ränder 1 m senkrecht, Unterseite aus Beton
            val wl = if (!deck) null else Array(2) { e -> val pe = row[if (e == 0) 0 else m]; floatArrayOf(pe[0], pe[1] - 1f, pe[2]) }
            if (prev != null && wl != null && prevW != null) {
                val wc = WALL_DECK
                quad(vb, prev!![0], prevW!![0], wl[0], row[0], wc[0], wc[1], wc[2], Gl.MAT_PLAIN)
                quad(vb, prev!![m], prevW!![1], wl[1], row[m], wc[0], wc[1], wc[2], Gl.MAT_PLAIN)
                quad(vb, prevW!![0], prevW!![1], wl[1], wl[0], wc[0] * 0.85f, wc[1] * 0.85f, wc[2] * 0.85f, Gl.MAT_PLAIN)
            }
            prev = row; prevW = wl
        }
    }

    private companion object {
        const val SEG = 16f
        val WALL_DECK = floatArrayOf(0.62f, 0.62f, 0.60f)
        val SLEEPER = floatArrayOf(0.33f, 0.28f, 0.24f)
        val STEEL = floatArrayOf(0.58f, 0.56f, 0.54f)
        val WIRE = floatArrayOf(0.20f, 0.20f, 0.21f)
        /** Abstand ergänzter Oberleitungsmasten längs des Gleises (m) */
        private const val MAST_STEP = 55f
        /** Versatz, falls die Regelstelle auf einer Straße liegt (m) */
        private val MAST_SHIFT = floatArrayOf(0f, 5f, -5f, 10f, -10f, 15f, -15f)
        /** eingetragener Mast gehört zum Gleis bis zu diesem Abstand (m) */
        private const val MAST_REACH = 8f
        /** im Umkreis eines eingetragenen Masts wird keiner ergänzt (m): dort ist die Strecke wohl erfasst */
        private const val MAST_COVER = 40f
        val MAST = floatArrayOf(0.45f, 0.49f, 0.46f)
    }
}

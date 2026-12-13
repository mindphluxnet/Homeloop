package app.hausrunde.render

import app.hausrunde.geo.Kind
import app.hausrunde.render.Roads.Companion.SKIRT
import app.hausrunde.render.Roads.Companion.SKIRT_GAP
import app.hausrunde.render.Roads.Companion.SKIRT_SINK
import app.hausrunde.render.Roads.Companion.TOL
import app.hausrunde.render.Roads.Companion.WALL_DECK
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// Straßennetz: Dreiecke der Fahrbahnen je Kachel

/**
 * Bänder der Kachel: [side] für alle anderen Straßen, [main] für die der Strecke. [ground]: Geländehöhe
 * (Widerlager unter Brückenenden), [verge]: gezeichnetes Geländenetz (Böschungsstreifen).
 */
fun Roads.build(tx: Int, tz: Int, side: VB, main: VB, ground: (Float, Float) -> Float, verge: Verge) {
    byTile[key(tx, tz)]?.let { l -> for (q in 0 until l.n) segment(l.a[q], side, main, ground, verge) }
    disksByTile[key(tx, tz)]?.forEach { i ->
        val d = disks[i]; val top = d[4].toInt()
        val k = g.ways[g.way[top]].kind
        val c = Kind.COLOR[k]
        val vb = if (onRoute[top]) main else side
        val y = d[2] + dy[top] - 0.005f
        val segs = 16
        for (s in 0 until segs) {
            val a0 = (s * 2 * Math.PI / segs).toFloat(); val a1 = ((s + 1) * 2 * Math.PI / segs).toFloat()
            val p0 = floatArrayOf(d[0], y, d[1])
            val p1 = floatArrayOf(d[0] + cos(a0) * d[3], y, d[1] + sin(a0) * d[3])
            val p2 = floatArrayOf(d[0] + cos(a1) * d[3], y, d[1] + sin(a1) * d[3])
            vb.tri(p0, p2, p1, c[0], c[1], c[2], if (Kind.PAVED[k]) Gl.MAT_ASPHALT else Gl.MAT_PLAIN)
        }
    }
}

internal fun Roads.segment(v: Long, side: VB, main: VB, ground: (Float, Float) -> Float, verge: Verge) {
    val e = (v shr 32).toInt(); val i = v.toInt()
    val way = g.ways[g.way[e]]
    val vb = if (onRoute[e]) main else side
    val k = way.kind; val hw = way.half; val col = Kind.COLOR[k]
    val mat = if (Kind.PAVED[k]) Gl.MAT_ASPHALT else Gl.MAT_PLAIN
    val xs = L.x[e]; val zs = L.z[e]; val hs = L.h[e]; val ss = L.s[e]
    val sa = FloatArray(2); val sb = FloatArray(2)
    sideAt(e, i, sa); sideAt(e, i + 1, sb)
    val len = ss[i + 1] - ss[i]
    val steps0 = maxOf(1, kotlin.math.ceil(len / 2f).toInt())
    val cols0 = if (2 * hw > 1.5f) floatArrayOf(-hw, 0f, hw) else floatArrayOf(-hw, hw)
    val bridge = way.bridge
    // Zeilen: Lage, Mitte, Querrichtung, Höhen je Spalte
    val rows0 = Array(steps0 + 1) { FloatArray(5 + cols0.size) }
    val steps = steps0; val cols = cols0; val rows = rows0
    for (q in 0..steps) {
        val t = q.toFloat() / steps
        val r = rows[q]
        r[0] = ss[i] + len * t
        r[1] = xs[i] + (xs[i + 1] - xs[i]) * t; r[2] = zs[i] + (zs[i + 1] - zs[i]) * t
        r[3] = sa[0] + (sb[0] - sa[0]) * t; r[4] = sa[1] + (sb[1] - sa[1]) * t
        val y = hs[i] + (hs[i + 1] - hs[i]) * t + dy[e]
        for ((c, o) in cols.withIndex()) {
            val px = r[1] + r[3] * o; val pz = r[2] + r[4] * o
            r[5 + c] = clamp(e, px, pz, y - tilt(e, px, pz))
        }
    }
    return emit(e, i, way, vb, col, mat, hw, bridge, xs, zs, hs, ground, verge, reduce(rows, cols, hw), if (simple(rows, cols)) floatArrayOf(-hw, hw) else cols)
}

/** Mittelspalte entbehrlich: überall höchstens [TOL] neben der Geraden zwischen den Rändern */
internal fun Roads.simple(rows: Array<FloatArray>, cols: FloatArray): Boolean =
    cols.size == 2 || rows.all { abs(it[6] - (it[5] + it[7]) / 2) < TOL }

/**
 * Zeilen ohne entbehrliche Zwischenzeilen (alle höchstens [TOL] neben der Geraden zwischen erster und letzter)
 * und – falls [simple] – ohne Mittelspalte. Spart auf ebenen Stücken die Hälfte bis drei Viertel der Ecken.
 */
internal fun Roads.reduce(rows: Array<FloatArray>, cols: FloatArray, hw: Float): Array<FloatArray> {
    var r = rows
    if (cols.size == 3 && simple(rows, cols)) r = Array(rows.size) { q -> val a = rows[q]; floatArrayOf(a[0], a[1], a[2], a[3], a[4], a[5], a[7]) }
    if (r.size > 2) {
        val a = r[0]; val b = r[r.size - 1]
        val ok = (1 until r.size - 1).all { q ->
            val f = (r[q][0] - a[0]) / (b[0] - a[0]).coerceAtLeast(1e-6f)
            (5 until a.size).all { c -> abs(r[q][c] - (a[c] + (b[c] - a[c]) * f)) < TOL }
        }
        if (ok) r = arrayOf(a, b)
    }
    return r
}

internal fun Roads.emit(e: Int, i: Int, way: app.hausrunde.geo.Way, vb: VB, col: FloatArray, mat: Float, hw: Float, bridge: Boolean,
                 xs: FloatArray, zs: FloatArray, hs: FloatArray, ground: (Float, Float) -> Float, verge: Verge,
                 rows: Array<FloatArray>, cols: FloatArray) {
    val steps = rows.size - 1
    val k = way.kind; val ss = L.s[e]
    fun pt(r: FloatArray, o: Float, lift: Float): FloatArray {
        // Höhe linear zwischen den Spalten (wie das Band)
        var c = 0
        while (c < cols.size - 2 && o > cols[c + 1]) c++
        val f = ((o - cols[c]) / (cols[c + 1] - cols[c])).coerceIn(0f, 1f)
        val y = r[5 + c] + (r[6 + c] - r[5 + c]) * f
        return floatArrayOf(r[1] + r[3] * o, y + lift, r[2] + r[4] * o)
    }
    fun lerpRow(a: FloatArray, b: FloatArray, s: Float): FloatArray {
        val f = ((s - a[0]) / (b[0] - a[0]).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
        return FloatArray(a.size) { a[it] + (b[it] - a[it]) * f }
    }
    for (q in 0 until steps) {
        val a = rows[q]; val b = rows[q + 1]
        for (c in 0 until cols.size - 1)
            quad(vb, pt(a, cols[c], 0f), pt(a, cols[c + 1], 0f), pt(b, cols[c + 1], 0f), pt(b, cols[c], 0f), col[0], col[1], col[2], mat)
        if (bridge) {
            // Brückenplatte: Seiten 1 m senkrecht, Unterseite aus Beton
            val wc = WALL_DECK
            val la = pt(a, -hw, 0f); val lb = pt(b, -hw, 0f); val ra = pt(a, hw, 0f); val rb = pt(b, hw, 0f)
            val la1 = floatArrayOf(la[0], la[1] - 1f, la[2]); val lb1 = floatArrayOf(lb[0], lb[1] - 1f, lb[2])
            val ra1 = floatArrayOf(ra[0], ra[1] - 1f, ra[2]); val rb1 = floatArrayOf(rb[0], rb[1] - 1f, rb[2])
            quad(vb, la, la1, lb1, lb, wc[0], wc[1], wc[2], Gl.MAT_PLAIN)
            quad(vb, ra, ra1, rb1, rb, wc[0], wc[1], wc[2], Gl.MAT_PLAIN)
            quad(vb, la1, ra1, rb1, lb1, wc[0] * 0.85f, wc[1] * 0.85f, wc[2] * 0.85f, Gl.MAT_PLAIN)
        }
    }
    // Böschungsstreifen: wo das Geländenetz (3-m-Raster) am Rand deutlich unter dem Band liegt, schräg vom Rand
    // [SKIRT] m nach außen bis knapp unter das Netz. Das Raster kann steile Übergänge zwischen dicht benachbarten
    // Wegen nicht abbilden (Stichweg 5 m neben und 1,7 m über der Strecke an der L 712n: Netz am Rand 0,9 m
    // unter dem Weg, er schwebte); [Ground] rechnet dort richtig.
    if (!bridge) for (sg in intArrayOf(-1, 1)) {
        fun gap(r: FloatArray): Float {
            val p = pt(r, sg * hw, -0.01f)
            return p[1] - verge.height(p[0] + r[3] * sg * 0.3f, p[2] + r[4] * sg * 0.3f)
        }
        val gaps = FloatArray(steps + 1) { gap(rows[it]) }
        val on = BooleanArray(steps) {
            max(gaps[it], gaps[it + 1]) >= SKIRT_GAP && (verge.near(rows[it][1], rows[it][2]) || verge.near(rows[it + 1][1], rows[it + 1][2]))
        }
        /**
         * Querschnitt bei Zeile r: Bandrand, Mitte, außen auf dem Netz – nie über dem Bandrand (bergseitig liegt
         * er dann flach im Hang und verschwindet, statt als Lappen aus ihm zu ragen)
         */
        fun section(r: FloatArray): Array<FloatArray> {
            val p0 = pt(r, sg * hw, -0.01f)
            val x2 = r[1] + r[3] * sg * (hw + SKIRT); val z2 = r[2] + r[4] * sg * (hw + SKIRT)
            // klar unter dem Netz (knapp darunter oder darüber flackerten beide auf Entfernung)
            val y2 = min(verge.height(x2, z2), p0[1]) - SKIRT_SINK
            val x1 = (p0[0] + x2) / 2; val z1 = (p0[2] + z2) / 2
            val y1 = min((p0[1] + y2) / 2, verge.height(x1, z1) - SKIRT_SINK)
            return arrayOf(p0, floatArrayOf(x1, y1, z1), floatArrayOf(x2, y2, z2))
        }
        /** Kappe am Ende eines Abschnitts: vom Querschnitt senkrecht bis knapp unter das Netz (sonst hohl) */
        fun cap(c: Array<FloatArray>) {
            fun foot(p: FloatArray) = floatArrayOf(p[0], min(p[1], verge.height(p[0], p[2]) - SKIRT_SINK), p[2])
            skirtQuad(vb, c[0], c[1], foot(c[1]), foot(c[0]), verge)
            skirtQuad(vb, c[1], c[2], c[2], foot(c[1]), verge)
        }
        for (q in 0 until steps) {
            if (!on[q]) continue
            val a = rows[q]; val b = rows[q + 1]
            // längs je ~3 m (wie das Geländenetz), quer in 2 Teilen nur, wo die Mitte dem Netz nach unten folgt;
            // Farbe je Punkt wie das Gelände dort (marmoriert), Normale zur Senkrechten geneigt (steil schattiert
            // fiele der Streifen als dunkle Kante auf)
            val n = maxOf(1, kotlin.math.ceil((b[0] - a[0]) / 3f).toInt())
            val grid = Array(n + 1) { u -> section(lerpRow(a, b, a[0] + (b[0] - a[0]) * u / n)) }
            for (u in 0 until n) {
                val bent = (0..1).any { k -> val c = grid[u + k]; (c[0][1] + c[2][1]) / 2 - c[1][1] > 0.1f }
                if (bent) for (w in 0 until 2) skirtQuad(vb, grid[u][w], grid[u][w + 1], grid[u + 1][w + 1], grid[u + 1][w], verge)
                else skirtQuad(vb, grid[u][0], grid[u][2], grid[u + 1][2], grid[u + 1][0], verge)
            }
            if (q == 0 || !on[q - 1]) cap(grid[0])
            if (q == steps - 1 || !on[q + 1]) cap(grid[n])
        }
    }
    // Markierungen
    // lane_markings=no: keine Fahrstreifen (Mittellinie), Randlinien gibt es trotzdem
    val edgeLines = Kind.LINES[k]
    if (edgeLines) {
        val c0 = cut[2 * e]; val c1 = ss.last() - cut[2 * e + 1]
        val centre = way.marked && !way.oneway && way.lanes != 1 && 2 * hw >= 5.5f
        val dsh = dash[e]
        for (q in 0 until steps) {
            val a = rows[q]; val b = rows[q + 1]
            for (sg in intArrayOf(-1, 1)) {
                val o = sg * (hw - 0.3f)
                // Abschnitte von a bis b: durchgezogen, an Einmündungen gestrichelt (1,5 m Strich, 1 m Lücke)
                var s = max(a[0], c0); val sEnd = min(b[0], c1)
                while (s < sEnd - 1e-3f) {
                    var inDash = false; var next = sEnd
                    if (dsh != null) {
                        var p = 0
                        while (p < dsh.size) {
                            if (dsh[p] == sg.toFloat()) {
                                if (s >= dsh[p + 1] && s < dsh[p + 2]) { inDash = true; next = min(next, dsh[p + 2]) }
                                else if (dsh[p + 1] > s) next = min(next, dsh[p + 1])
                            }
                            p += 3
                        }
                    }
                    if (!inDash) { strip(vb, a, b, s, next, o, ::lerpRow, ::pt) ; s = next; continue }
                    // gestrichelt: Muster ab dem Kantenanfang
                    var u = s
                    while (u < next - 1e-3f) {
                        val ph = u - floor(u / 2.5f) * 2.5f
                        val stop = if (ph < 1.5f) min(next, u + (1.5f - ph)) else min(next, u + (2.5f - ph))
                        if (ph < 1.5f) strip(vb, a, b, u, stop, o, ::lerpRow, ::pt)
                        u = stop
                    }
                    s = next
                }
            }
            if (centre) {
                // Leitlinie: 5 m Strich, 5 m Lücke; an Einmündungen 1 m vor dem Rand der anderen Straße zu Ende
                var u = max(a[0], c0 + if (c0 > 0f) 1f else 0f); val end = min(b[0], c1 - if (cut[2 * e + 1] > 0f) 1f else 0f)
                while (u < end - 1e-3f) {
                    val ph = u - floor(u / 10f) * 10f
                    val stop = if (ph < 5f) min(end, u + (5f - ph)) else min(end, u + (10f - ph))
                    if (ph < 5f) strip(vb, a, b, u, stop, 0f, ::lerpRow, ::pt, 0.08f)
                    u = stop
                }
            }
        }
    }
    // Widerlager an Brückenenden (Gelände deutlich tiefer)
    if (bridge) for (end in intArrayOf(if (i == 0) 0 else -1, if (i == xs.size - 2) xs.size - 1 else -1)) {
        if (end < 0) continue
        val inner = if (end == 0) 1 else end - 1
        abutment(vb, xs[end], zs[end], xs[inner], zs[inner], hs[end] + dy[e], hw, ground)
    }
}

/** Viereck des Böschungsstreifens: Farbe je Punkt aus [Verge.color], Normale halb zur Senkrechten geneigt */
internal fun Roads.skirtQuad(vb: VB, a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray, verge: Verge) {
    val ux = c[0] - a[0]; val uy = c[1] - a[1]; val uz = c[2] - a[2]
    val vx = d[0] - b[0]; val vy = d[1] - b[1]; val vz = d[2] - b[2]
    var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
    val l = sqrt(nx * nx + ny * ny + nz * nz)
    if (l < 1e-6f) { nx = 0f; ny = 1f; nz = 0f } else { nx /= l; ny /= l; nz /= l }
    if (ny < 0) { nx = -nx; ny = -ny; nz = -nz }
    ny += 1.5f
    val m = sqrt(nx * nx + ny * ny + nz * nz); nx /= m; ny /= m; nz /= m
    val col = FloatArray(3)
    for (p in arrayOf(a, b, c, a, c, d)) {
        verge.color(p[0], p[2], col)
        vb.put(p[0], p[1], p[2], nx, ny, nz, col[0], col[1], col[2], Gl.MAT_PLAIN)
    }
}

/** Linie von Lage s0 bis s1 bei Querlage [o] (halbe Breite [w]) zwischen den Zeilen a und b */
internal fun Roads.strip(vb: VB, a: FloatArray, b: FloatArray, s0: Float, s1: Float, o: Float,
                         lerp: (FloatArray, FloatArray, Float) -> FloatArray, pt: (FloatArray, Float, Float) -> FloatArray, w: Float = 0.1f) {
    if (s1 - s0 < 0.05f) return
    val r0 = lerp(a, b, s0); val r1 = lerp(a, b, s1)
    quad(vb, pt(r0, o - w, 0.02f), pt(r0, o + w, 0.02f), pt(r1, o + w, 0.02f), pt(r1, o - w, 0.02f), 0.92f, 0.92f, 0.9f, Gl.MAT_PLAIN)
}

/** Widerlager: Betonwand quer zur Brücke von der Platte bis zum Boden, mit Flügeln */
internal fun Roads.abutment(vb: VB, x: Float, z: Float, ix: Float, iz: Float, y: Float, hw: Float, ground: (Float, Float) -> Float) {
    val dx = x - ix; val dz = z - iz
    val l = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-3f)
    // nur wo unter der Platte wirklich Luft ist
    if (y - ground(x - dx / l * 2f, z - dz / l * 2f) < 1.5f) return
    val sx = -dz / l; val sz = dx / l
    val top = y
    val wing = (top - ground(x, z)).coerceIn(1f, 14f)
    fun p(o: Float, yy: Float) = floatArrayOf(x + sx * o, yy, z + sz * o)
    fun gp(o: Float) = p(o, ground(x + sx * o, z + sz * o) - 0.3f)
    val c = WALL_DECK
    val nS = 4
    for (s in 0 until nS) {
        val a = -hw + 2 * hw * s / nS; val b = -hw + 2 * hw * (s + 1) / nS
        quad(vb, p(a, top), p(b, top), gp(b), gp(a), c[0], c[1], c[2], Gl.MAT_PLAIN)
    }
    for (sg in floatArrayOf(-1f, 1f)) {
        val e = sg * hw; val f = sg * (hw + wing)
        quad(vb, p(e, top), p(e, top), gp(f), gp(e), c[0], c[1], c[2], Gl.MAT_PLAIN)
    }
}

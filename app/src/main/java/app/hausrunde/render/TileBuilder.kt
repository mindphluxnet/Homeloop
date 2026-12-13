package app.hausrunde.render

import app.hausrunde.render.World.Tile
import app.hausrunde.geo.Areas
import app.hausrunde.geo.Buildings
import app.hausrunde.render.World.Companion.CELL
import app.hausrunde.render.World.Companion.N
import app.hausrunde.render.World.Companion.SUBC
import app.hausrunde.render.World.Companion.TILE
import app.hausrunde.render.World.Companion.key
import app.hausrunde.render.World.Companion.refinedCells
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Böschungsstreifen an Bandrändern nur bis zu diesem Abstand von der Strecke (m) */
private const val SKIRT_NEAR = 150f

internal fun buildTile(tx: Int, tz: Int, idx: RouteIndex, net: Net, roads: Roads?, areas: Areas?, bld: Buildings?, houses: List<Buildings.B>?, land: Land, water: Water?): Tile {
    val ox = tx * TILE; val oz = tz * TILE
    val cover = TileCover(areas, ox, oz)
    val m = N + 3 // mit Rand für Normalen
    val hs = FloatArray(m * m)
    val ds = FloatArray(m * m)
    val ds2 = IntArray(m * m)
    val tmp = FloatArray(8)
    for (j in 0 until m) for (i in 0 until m) {
        val x = ox + (i - 1) * CELL; val z = oz + (j - 1) * CELL
        height(x, z, idx, tmp)
        hs[j * m + i] = tmp[0]; ds[j * m + i] = tmp[1]; ds2[j * m + i] = tmp[4].toInt()
    }
    val gr = idx.ground
    val vb = VB((N + 1) * (N + 1) * 2)
    fun vertex(x: Float, z: Float, h: Float, nx: Float, ny: Float, nz: Float, d: Float, ri: Int) =
        terrainVertex(vb, cover, idx, x, z, h, nx, ny, nz, d, ri)
    var sy = 0f
    for (j in 0..N) for (i in 0..N) {
        val a = (j + 1) * m + (i + 1)
        val x = ox + i * CELL; val z = oz + j * CELL
        val h = hs[a]
        sy += h
        // Normale aus Nachbarn
        var nx = hs[a - 1] - hs[a + 1]; var nz = hs[a - m] - hs[a + m]; var ny = 2 * CELL
        val l = sqrt(nx * nx + ny * ny + nz * nz); nx /= l; ny /= l; nz /= l
        vertex(x, z, h, nx, ny, nz, ds[a], ds2[a])
    }
    val mesh = TileMesh(ox, oz, hs, m)
    val tris = ShortList()
    if (gr != null) {
        // Zellen, in denen das 12-m-Netz das Gelände an Straßen um mehr als 12 cm verfehlt, in 3-m-Zellen
        // teilen (Entscheidung nur von der Lage abhängig → Nachbarkacheln entscheiden an der Grenze gleich)
        val g8 = FloatArray(8)
        fun gh(x: Float, z: Float): Float = groundHeight(x, z, idx, gr, g8)
        val fineMemo = HashMap<Int, FloatArray?>()
        fun fine(i: Int, j: Int): FloatArray? = fineMemo.getOrPut((j + 2) * (N + 4) + (i + 2)) {
            val x0 = ox + i * CELL; val z0 = oz + j * CELL
            gr.apply(x0 + CELL / 2, z0 + CELL / 2, 0f, g8)
            if (g8[0] > CELL * 0.71f + 6f) return@getOrPut null
            val c00 = hs[(j + 1) * m + i + 1]; val c10 = hs[(j + 1) * m + i + 2]
            val c01 = hs[(j + 2) * m + i + 1]; val c11 = hs[(j + 2) * m + i + 2]
            val f = FloatArray(25)
            var err = 0f
            for (b in 0..4) for (a in 0..4) {
                val v = when {
                    a == 0 && b == 0 -> c00; a == 4 && b == 0 -> c10; a == 0 && b == 4 -> c01; a == 4 && b == 4 -> c11
                    else -> gh(x0 + a * SUBC, z0 + b * SUBC)
                }
                f[b * 5 + a] = v
                val fx = a / 4f; val fz = b / 4f
                val lin = if (fx + fz <= 1f) c00 + (c10 - c00) * fx + (c01 - c00) * fz else c11 + (c01 - c11) * (1 - fx) + (c10 - c11) * (1 - fz)
                err = max(err, abs(v - lin))
            }
            if (err > 0.12f) f else null
        }
        // Punkte im 3-m-Raster der Kachel: Ecken der 12-m-Zellen sind die vorhandenen Punkte
        val extra = HashMap<Int, Int>()
        // Abstand zur Strecke (nur für die Farbe): aus den Ecken der groben Zelle interpoliert
        fun routeDist(u: Int, v: Int): Float {
            val i = (u / 4).coerceAtMost(N - 1); val j = (v / 4).coerceAtMost(N - 1)
            val fx = (u - i * 4) / 4f; val fz = (v - j * 4) / 4f
            val a = (j + 1) * m + i + 1
            return (ds[a] * (1 - fx) + ds[a + 1] * fx) * (1 - fz) + (ds[a + m] * (1 - fx) + ds[a + m + 1] * fx) * fz
        }
        fun routeIdx(u: Int, v: Int): Int = ds2[((v + 2) / 4 + 1) * m + (u + 2) / 4 + 1]
        /** Punkt im 3-m-Raster; [f]/[fa]/[fb]: feine Zelle und Lage darin (Normale aus ihren Nachbarn, sonst neu) */
        fun sub(u: Int, v: Int, f: FloatArray? = null, fa: Int = 0, fb: Int = 0, hv: () -> Float): Short {
            if (u % 4 == 0 && v % 4 == 0) return ((v / 4) * (N + 1) + u / 4).toShort()
            return extra.getOrPut(v * (4 * N + 1) + u) {
                val x = ox + u * SUBC; val z = oz + v * SUBC
                val h = hv()
                var nx: Float; var nz: Float; var ny: Float
                if (f != null && fa in 1..3 && fb in 1..3) {
                    nx = f[fb * 5 + fa - 1] - f[fb * 5 + fa + 1]; nz = f[(fb - 1) * 5 + fa] - f[(fb + 1) * 5 + fa]; ny = 2 * SUBC
                } else {
                    val e = 1.5f
                    nx = gh(x - e, z) - gh(x + e, z); nz = gh(x, z - e) - gh(x, z + e); ny = 2 * e
                }
                val l = sqrt(nx * nx + ny * ny + nz * nz); nx /= l; ny /= l; nz /= l
                vertex(x, z, h, nx, ny, nz, routeDist(u, v), routeIdx(u, v))
                vb.count - 1
            }.toShort()
        }
        var fineCells = 0
        for (j in 0 until N) for (i in 0 until N) {
            val f = fine(i, j)
            if (f != null) {
                fineCells++
                mesh.fine[j * N + i] = f
                for (b in 0 until 4) for (a in 0 until 4) {
                    val u = i * 4 + a; val v = j * 4 + b
                    val p00 = sub(u, v, f, a, b) { f[b * 5 + a] }; val p10 = sub(u + 1, v, f, a + 1, b) { f[b * 5 + a + 1] }
                    val p01 = sub(u, v + 1, f, a, b + 1) { f[(b + 1) * 5 + a] }; val p11 = sub(u + 1, v + 1, f, a + 1, b + 1) { f[(b + 1) * 5 + a + 1] }
                    tris.add(p00, p01, p10); tris.add(p10, p01, p11)
                }
                continue
            }
            val left = fine(i - 1, j); val right = fine(i + 1, j); val up = fine(i, j - 1); val down = fine(i, j + 1)
            val u0 = i * 4; val v0 = j * 4
            if (left == null && right == null && up == null && down == null) {
                val a = sub(u0, v0) { 0f }; val b = sub(u0 + 4, v0) { 0f }; val c = sub(u0, v0 + 4) { 0f }; val d = sub(u0 + 4, v0 + 4) { 0f }
                tris.add(a, c, b); tris.add(b, c, d)
                continue
            }
            // Fächer um die Zellmitte über alle Randpunkte (die feinen Nachbarn haben dort Punkte: keine Risse)
            val ring = ArrayList<IntArray>() // (u, v) relativ, Höhe aus Nachbar
            val hsAt = { uu: Int, vv: Int -> hs[(j + 1 + vv / 4) * m + i + 1 + uu / 4] }
            ring.add(intArrayOf(0, 0)); if (left != null) for (q in 1..3) ring.add(intArrayOf(0, q))
            ring.add(intArrayOf(0, 4)); if (down != null) for (q in 1..3) ring.add(intArrayOf(q, 4))
            ring.add(intArrayOf(4, 4)); if (right != null) for (q in 3 downTo 1) ring.add(intArrayOf(4, q))
            ring.add(intArrayOf(4, 0)); if (up != null) for (q in 3 downTo 1) ring.add(intArrayOf(q, 0))
            fun hRing(p: IntArray): Float = when {
                p[0] % 4 == 0 && p[1] % 4 == 0 -> hsAt(p[0], p[1])
                p[0] == 0 -> left!![p[1] * 5 + 4]
                p[0] == 4 -> right!![p[1] * 5]
                p[1] == 0 -> up!![20 + p[0]]
                else -> down!![p[0]]
            }
            val cxw = ox + i * CELL + CELL / 2; val czw = oz + j * CELL + CELL / 2
            val ch = gh(cxw, czw)
            val ci = run {
                val e = 1.5f
                var nx = gh(cxw - e, czw) - gh(cxw + e, czw); var nz = gh(cxw, czw - e) - gh(cxw, czw + e); var ny = 2 * e
                val l = sqrt(nx * nx + ny * ny + nz * nz); nx /= l; ny /= l; nz /= l
                vertex(cxw, czw, ch, nx, ny, nz, routeDist(i * 4 + 2, j * 4 + 2), routeIdx(i * 4 + 2, j * 4 + 2))
                (vb.count - 1).toShort()
            }
            val hr = FloatArray(ring.size) { hRing(ring[it]) }
            mesh.fans[j * N + i] = Fan(ring.map { it[0] * 0.25f }.toFloatArray(), ring.map { it[1] * 0.25f }.toFloatArray(), hr, ch)
            for (k in ring.indices) {
                val p = ring[k]; val q = ring[(k + 1) % ring.size]
                val pi = sub(u0 + p[0], v0 + p[1]) { hr[k] }
                val qi = sub(u0 + q[0], v0 + q[1]) { hr[(k + 1) % ring.size] }
                tris.add(pi, qi, ci)
            }
        }
        if (fineCells > 0) refinedCells.addAndGet(fineCells)
    } else {
        for (j in 0 until N) for (i in 0 until N) {
            val a = (j * (N + 1) + i).toShort(); val b = (a + 1).toShort()
            val c = (a + N + 1).toShort(); val d = (c + 1).toShort()
            tris.add(a, c, b); tris.add(b, c, d)
        }
    }
    // kleinster Abstand der Kachel zum Fahrbahnrand (aus dem Geländeraster)
    var dmin0 = Float.MAX_VALUE
    for (a in 0 until m * m) dmin0 = min(dmin0, ds[a] - idx.half(ds2[a]))
    val tr = placeTrees(tx, tz, cover, idx, net, bld, land, tmp, dmin0)
    val cnt = (N + 1) * (N + 1)
    // Schnelltest „sicher weit weg von der Fahrbahn der Strecke“ aus den Abständen am Geländeraster: ein Punkt
    // liegt höchstens 8,5 m vom nächsten Rasterpunkt
    val far = { x: Float, z: Float ->
        val gi = Math.round((x - ox) / CELL) + 1; val gj = Math.round((z - oz) / CELL) + 1
        gi in 0 until m && gj in 0 until m && ds[gj * m + gi] > 20f
    }
    // Fahrbahnhöhe an (x, z) für Gleise (Bahnübergänge): aus dem Netz, ohne Netz von der Strecke
    val cap: (Float, Float) -> Float = if (roads != null) { x, z -> roads.top(x, z) } else { x, z ->
        if (far(x, z)) Float.NaN else {
            val i = idx.nearestPoint(x, z, tmp)
            if (tmp[1] < idx.half(i) + 0.3f) idx.heightNear(i, x, z) else Float.NaN
        }
    }
    val g8 = FloatArray(8)
    val ground = { x: Float, z: Float -> if (gr != null) groundHeight(x, z, idx, gr, g8) else mesh.at(x, z) }
    // Gleise und Bäche; das Straßennetz dazu, die Strecke in einen eigenen Puffer (liegt obendrauf)
    var rv = net.build(tx, tz, { x, z -> mesh.at(x, z) }, cap)
    var mv: VB? = null
    if (roads != null) {
        val side = rv ?: VB(1024)
        val main = VB(256)
        roads.build(tx, tz, side, main, ground, Verge({ x, z -> mesh.at(x, z) }, { x, z ->
            // Abstand zur Strecke am nächsten Rasterpunkt (höchstens 8,5 m daneben)
            val gi = Math.round((x - ox) / CELL) + 1; val gj = Math.round((z - oz) / CELL) + 1
            gi in 0 until m && gj in 0 until m && ds[gj * m + gi] < SKIRT_NEAR
        }) { x, z, c ->
            // wie das Gelände (Wiese mit Rauschen, Waldboden), dazu feine Marmorierung
            val v = Noise.fbm(x * 0.02f, z * 0.02f, 3) * 0.5f + 0.5f
            val f = 0.9f + 0.2f * (Noise.fbm(x * 0.6f + 11f, z * 0.6f - 7f, 2) * 0.5f + 0.5f)
            val ft = smooth(-0.02f, 0.12f, cover.forestAt(x, z))
            c[0] = mix(0.30f + 0.10f * v, 0.19f, ft) * f; c[1] = mix(0.48f + 0.12f * v, 0.31f, ft) * f; c[2] = mix(0.20f + 0.05f * v, 0.13f, ft) * f
        })
        rv = side.takeIf { it.count > 0 }
        mv = main.takeIf { it.count > 0 }
    }
    val rc = rv?.count ?: 0
    val mc = mv?.count ?: 0
    val extra = land.props[key(tx, tz)]
    val hedges = land.hedges[key(tx, tz)]
    val fences = land.fences[key(tx, tz)]
    val hv = if (houses == null && extra == null && hedges == null && fences == null) null else VB((houses?.size ?: 4) * 48, Gl.HOUSE_STRIDE).also { v ->
        houses?.forEach { b -> house(v, b, idx, tmp, areas) }
        extra?.forEach { it(v, tmp) }
        fences?.let { fences(v, it) { x, z -> mesh.at(x, z) } }
        hedges?.let { hedge(v, it, idx, net) { x, z -> mesh.at(x, z) } }
    }.takeIf { it != null && it.count > 0 }
    val hc = hv?.count ?: 0
    // Abstand der Kachel zur Strecke (aus dem Geländeraster): weit weg entfällt die Höhenprüfung am Wasser
    val wv = water?.let { waterMesh(it, ox, oz, idx, dmin0 < 30f) }
    val wc = wv?.count ?: 0 // vor finish() (danach steht die Position auf 0)
    return Tile(ox + TILE / 2, sy / cnt, oz + TILE / 2, vb.finish(), tr.buffers, tr.counts, tr.base, rv?.finish(), rc, hv?.finish(), hc,
        wv?.finish(), wc, tris.buffer(), tris.n, mv?.finish(), mc)
}

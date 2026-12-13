package app.hausrunde.render

import app.hausrunde.render.World.Companion.TILE
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private const val WATER_CELL = 4f

/**
 * Wasserspiegel einer Kachel im 4-m-Raster: eben auf Spiegelhöhe, Uferabstand in der Maske (Shader schneidet
 * dort ab, wo er < 0 wird → glatte Uferlinie). An der Strecke höchstens knapp unter dem Gelände dort.
 */
internal fun waterMesh(water: Water, ox: Float, oz: Float, idx: RouteIndex, nearRoute: Boolean): VB? {
    val n = (TILE / WATER_CELL).toInt()
    val nv = n + 1
    val f = water.field(ox, oz, WATER_CELL, nv) ?: return null
    val tmp = FloatArray(8)
    val lv = f.level
    f.level0 = lv.copyOf()
    if (nearRoute) for (a in 0 until nv * nv) if (f.body[a] >= 0 && f.sd[a] > -Water.R) {
        val x = ox + (a % nv) * WATER_CELL; val z = oz + (a / nv) * WATER_CELL
        height(x, z, idx, tmp)
        if (tmp[1] < idx.half(tmp[4].toInt()) + 12f) lv[a] = min(lv[a], tmp[6] - 0.5f)
    }
    val vb = VB(1024)
    val c = IntArray(4)
    // Inneres (alle Punkte eines 16-m-Blocks tief im selben Gewässer, Spiegel unverändert): ein Viereck je Block
    val bs = 4
    val big = BooleanArray((n / bs) * (n / bs))
    for (bj in 0 until n / bs) for (bi in 0 until n / bs) {
        var ok = true
        val b0 = f.body[bj * bs * nv + bi * bs]
        for (q in 0..bs) for (p in 0..bs) {
            val a = (bj * bs + q) * nv + bi * bs + p
            if (f.body[a] != b0 || b0 < 0 || f.sd[a] < Water.R - 0.01f || lv[a] != f.level0[a]) { ok = false; break }
        }
        if (!ok) continue
        big[bj * (n / bs) + bi] = true
        c[0] = bj * bs * nv + bi * bs; c[1] = c[0] + bs; c[2] = c[0] + bs * nv; c[3] = c[2] + bs
        for (q in intArrayOf(0, 2, 1, 1, 2, 3)) {
            val a = c[q]
            vb.put(ox + (a % nv) * WATER_CELL, lv[a], oz + (a / nv) * WATER_CELL, 0f, 1f, 0f, 0f, 0f, 0f, Gl.MAT_WATER, 1f)
        }
    }
    for (j in 0 until n) for (i in 0 until n) {
        if (big[(j / bs) * (n / bs) + i / bs]) continue
        c[0] = j * nv + i; c[1] = c[0] + 1; c[2] = c[0] + nv; c[3] = c[2] + 1
        var top = -Float.MAX_VALUE; var sum = 0f; var cnt = 0
        for (a in c) { top = max(top, f.sd[a]); if (f.body[a] >= 0) { sum += lv[a]; cnt++ } }
        if (top <= 0f || cnt == 0) continue
        val avg = sum / cnt
        for (q in intArrayOf(0, 2, 1, 1, 2, 3)) {
            val a = c[q]
            vb.put(ox + (a % nv) * WATER_CELL, if (f.body[a] >= 0) lv[a] else avg, oz + (a / nv) * WATER_CELL,
                0f, 1f, 0f, 0f, 0f, 0f, Gl.MAT_WATER, f.sd[a] / Water.R)
        }
    }
    return vb.takeIf { it.count > 0 }
}

/** Hecke: grüner Wall (1,7 m) auf dem Geländenetz; Segmente (ax, az, bx, bz) */
/**
 * Hecken: Querschnitt unten eingezogen, Flanken bauchig, oben gerundet; Höhe, Breite und Flanken wellen sich
 * im Abstand ~1,2 m (stetiges Rauschen nach Weltposition, damit Teilstücke an den Stößen zusammenpassen),
 * Farbe fleckig und unten dunkel. Offene Enden (kein anschließendes Teilstück in der Kachel) werden geschlossen.
 */
internal fun hedge(vb: VB, l: FloatList, idx: RouteIndex, net: Net, mesh: (Float, Float) -> Float) {
    val tmp = FloatArray(8)
    // Querschnitt: seitlicher Anteil der halben Breite, Höhenanteil, Normale (seitlich, oben)
    val po = floatArrayOf(-0.8f, -1f, -0.72f, 0f, 0.72f, 1f, 0.8f)
    val ph = floatArrayOf(0f, 0.45f, 0.86f, 1f, 0.86f, 0.45f, 0f)
    val pn = floatArrayOf(-0.95f, -0.15f, -1f, 0.15f, -0.65f, 0.75f, 0f, 1f, 0.65f, 0.75f, 1f, 0.15f, 0.95f, -0.15f)
    val np = po.size
    val ring = Array(2) { FloatArray(np * 9) } // je Punkt: x y z, nx ny nz, r g b
    fun station(x: Float, z: Float, sx: Float, sz: Float, out: FloatArray) {
        val y0 = mesh(x, z) - 0.2f
        val h = (1.5f + 0.6f * Noise.fbm(x * 0.03f + 11f, z * 0.03f - 4f, 2) + 0.45f * Noise.fbm(x * 0.65f, z * 0.65f + 3f, 2)).coerceIn(0.9f, 2.6f)
        val w = (0.6f + 0.22f * Noise.fbm(x * 0.8f + 7f, z * 0.8f, 2)).coerceAtLeast(0.35f)
        val tone = 0.85f + 0.3f * (Noise.fbm(x * 0.05f - 9f, z * 0.05f + 2f, 2) + 0.5f)
        for (k in 0 until np) {
            // Flanken einzeln ausgebeult (je Seite eigenes Rauschen)
            val bulge = 1f + 0.35f * Noise.fbm(x * 1.1f + k * 3.7f, z * 1.1f - k * 2.3f, 2)
            val o = po[k] * w * bulge
            // Oberkante mit kleinen Buckeln (einzelne Triebe), Flanken weniger
            // Fußpunkte auf dem Gelände an ihrer eigenen Stelle (am Hang sonst ein Spalt unter der Hecke)
            val yb = if (ph[k] == 0f) mesh(x + sx * o, z + sz * o) - 0.3f else y0
            val yy = yb + ph[k] * h + ph[k] * ph[k] * 0.5f * Noise.fbm(x * 1.9f + k * 0.4f, z * 1.9f - k * 0.3f, 2)
            var nx = sx * pn[k * 2]; var ny = pn[k * 2 + 1]; var nz = sz * pn[k * 2]
            val nl = sqrt(nx * nx + ny * ny + nz * nz); nx /= nl; ny /= nl; nz /= nl
            // Licht: unten dunkler, fleckig
            val f = Noise.fbm(x * 2.2f + k * 5.1f, z * 2.2f + yy, 2)
            val sh = (0.6f + 0.45f * ph[k] + 0.4f * f) * tone
            val b = k * 9
            out[b] = x + sx * o; out[b + 1] = yy; out[b + 2] = z + sz * o
            out[b + 3] = nx; out[b + 4] = ny; out[b + 5] = nz
            out[b + 6] = 0.21f * sh * (1f + 0.3f * f); out[b + 7] = 0.40f * sh; out[b + 8] = 0.15f * sh
        }
    }
    fun v(r: FloatArray, k: Int) {
        val b = k * 9
        vb.put(r[b], r[b + 1], r[b + 2], r[b + 3], r[b + 4], r[b + 5], r[b + 6], r[b + 7], r[b + 8], Gl.MAT_FOLIAGE)
        vb.wall(0f, 0f, 0f, 0f)
    }
    // offenes Ende schließen: Fächer um die etwas vorgezogene Mitte, Normale längs (dx/dz)
    fun cap(r: FloatArray, dx: Float, dz: Float) {
        var cx = 0f; var cy = 0f; var cz = 0f
        for (k in 0 until np) { cx += r[k * 9]; cy += r[k * 9 + 1]; cz += r[k * 9 + 2] }
        cx /= np; cy /= np; cz /= np
        for (k in 0 until np) {
            val k2 = (k + 1) % np
            vb.put(cx + dx * 0.25f, cy, cz + dz * 0.25f, dx, 0.3f, dz, r[6] * 1.3f, r[7] * 1.3f, r[8] * 1.3f, Gl.MAT_FOLIAGE); vb.wall(0f, 0f, 0f, 0f)
            v(r, k); v(r, k2)
        }
    }
    // erst klären, welche Teilstücke gebaut werden (zu nah an Strecke/Wegen fallen weg), dann schließen nur an
    // gebauten Nachbarn an; sonst bleibt ein offenes Ende und man sieht in die hohle Hecke
    val cnt = l.n / 4
    val built = BooleanArray(cnt) { q ->
        val mx = (l.a[q * 4] + l.a[q * 4 + 2]) / 2; val mz = (l.a[q * 4 + 1] + l.a[q * 4 + 3]) / 2
        height(mx, mz, idx, tmp)
        tmp[1] >= idx.half(tmp[4].toInt()) + 1.5f && net.clear(mx, mz, 1f)
    }
    // Seitenrichtung am Punkt (x, z) des Stücks q: gemittelt mit einem gebauten Nachbarn (gleiche Gehrung auf
    // beiden Seiten des Stoßes, kein Spalt im Knick); out[2] = 1, wenn ein Nachbar anschließt
    val sv = FloatArray(3)
    fun side(q: Int, x: Float, z: Float) {
        fun dir(r: Int, o: FloatArray, oi: Int) {
            val dx = l.a[r * 4 + 2] - l.a[r * 4]; val dz = l.a[r * 4 + 3] - l.a[r * 4 + 1]
            val len = sqrt(dx * dx + dz * dz).coerceAtLeast(0.01f)
            o[oi] = -dz / len; o[oi + 1] = dx / len
        }
        dir(q, sv, 0); sv[2] = 0f
        val ox = sv[0]; val oz = sv[1]
        for (r in 0 until cnt) {
            if (r == q || !built[r]) continue
            val atStart = abs(l.a[r * 4] - x) < 0.05f && abs(l.a[r * 4 + 1] - z) < 0.05f
            val atEnd = abs(l.a[r * 4 + 2] - x) < 0.05f && abs(l.a[r * 4 + 3] - z) < 0.05f
            if (!atStart && !atEnd) continue
            val t = FloatArray(2); dir(r, t, 0)
            // gleich orientiert, wenn der Nachbar hier beginnt und wir hier enden (oder umgekehrt)
            val qEnds = abs(l.a[q * 4 + 2] - x) < 0.05f && abs(l.a[q * 4 + 3] - z) < 0.05f
            val sg = if (atStart == qEnds) 1f else -1f
            var ax = ox + t[0] * sg; var az = oz + t[1] * sg
            val al = sqrt(ax * ax + az * az)
            if (al < 0.3f) continue // fast kehrt: nicht mitteln
            ax /= al; az /= al
            // Gehrung: Querschnitt um 1/cos(halber Knick) breiter, damit die Wanddicke stimmt
            val c = (ax * ox + az * oz).coerceAtLeast(0.5f)
            sv[0] = ax / c; sv[1] = az / c; sv[2] = 1f
            return
        }
    }
    for (q in 0 until cnt) {
        if (!built[q]) continue
        val ax = l.a[q * 4]; val az = l.a[q * 4 + 1]; val bx = l.a[q * 4 + 2]; val bz = l.a[q * 4 + 3]
        val dx = bx - ax; val dz = bz - az
        val len = sqrt(dx * dx + dz * dz).coerceAtLeast(0.01f)
        val ux = dx / len; val uz = dz / len
        val n = (len / 1.2f).toInt().coerceAtLeast(1)
        side(q, ax, az); val s0x = sv[0]; val s0z = sv[1]; val j0 = sv[2] > 0f
        side(q, bx, bz); val s1x = sv[0]; val s1z = sv[1]; val j1 = sv[2] > 0f
        station(ax, az, s0x, s0z, ring[0])
        if (!j0) cap(ring[0], -ux, -uz)
        for (st in 1..n) {
            val t = st.toFloat() / n
            // innen die eigene Querrichtung, an den Enden die gemittelte
            val sx = if (st == n) s1x else -uz; val sz = if (st == n) s1z else ux
            station(ax + dx * t, az + dz * t, sx, sz, ring[1])
            val r0 = ring[0]; val r1 = ring[1]
            for (p in 0 until np - 1) {
                v(r0, p); v(r1, p); v(r1, p + 1)
                v(r0, p); v(r1, p + 1); v(r0, p + 1)
            }
            ring[0] = r1; ring[1] = r0
        }
        if (!j1) cap(ring[0], ux, uz)
    }
}

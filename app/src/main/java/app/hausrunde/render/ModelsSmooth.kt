package app.hausrunde.render

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

// Modelle: runde Grundkörper mit weichen Normalen (Schlauch durch Punkte, Ellipsoid, Drehkörper)

/**
 * Pfad eines Schlauchs: je Ring Mitte, Halbachsen (rx quer – möglichst entlang x –, ry senkrecht dazu) und Farbe.
 * Die Farbe eines Rings gilt für den Abschnitt bis zum nächsten Ring (harte Farbkanten ohne Aufdruck).
 * [mask]: Bit k gesetzt = Feld k des Umfangs bekommt die Zweitfarbe des Rings (Streifen, Lüftungsschlitze, Sohle).
 * [k0]..[k1]: nur diese Felder des Umfangs ausgeben (offene Schale); k1 < 0 = alle.
 */
internal class Path(max: Int = 24) {
    val d = FloatArray(max * 8)
    val alt = arrayOfNulls<FloatArray>(max)
    var m = 0; var mask = 0; var k0 = 0; var k1 = -1
    fun clear(): Path { m = 0; mask = 0; k0 = 0; k1 = -1; return this }
    fun add(x: Float, y: Float, z: Float, rx: Float, ry: Float, c: FloatArray, a: FloatArray? = null): Path {
        val o = m * 8
        d[o] = x; d[o + 1] = y; d[o + 2] = z; d[o + 3] = rx; d[o + 4] = ry; d[o + 5] = c[0]; d[o + 6] = c[1]; d[o + 7] = c[2]
        alt[m] = a; m++
        return this
    }
}

private const val MAXN = 32
private val TAB = arrayOfNulls<FloatArray>(65)
private val RA = FloatArray((MAXN + 1) * 6)
private val RB = FloatArray((MAXN + 1) * 6)
private val TP = Path(24)

/** Einheitskreis mit n Teilen: (cos, sin) für k = 0..n, einmal berechnet. */
internal fun tab(n: Int): FloatArray {
    var t = TAB[n]
    if (t == null) {
        t = FloatArray(2 * (n + 1))
        for (k in 0..n) { val a = 2 * PI.toFloat() * k / n; t[2 * k] = cos(a); t[2 * k + 1] = sin(a) }
        TAB[n] = t
    }
    return t
}

private fun pv(vb: VB, r: FloatArray, q: Int, cr: Float, cg: Float, cb: Float, mt: Float) =
    vb.put(r[q], r[q + 1], r[q + 2], r[q + 3], r[q + 4], r[q + 5], cr, cg, cb, mt)

private fun cap(vb: VB, r: FloatArray, d: FloatArray, o: Int, n: Int, nx: Float, ny: Float, nz: Float, flip: Boolean, mt: Float) {
    val cr = d[o + 5]; val cg = d[o + 6]; val cb = d[o + 7]
    for (k in 0 until n) {
        val q0 = (if (flip) k + 1 else k) * 6; val q1 = (if (flip) k else k + 1) * 6
        vb.put(d[o], d[o + 1], d[o + 2], nx, ny, nz, cr, cg, cb, mt)
        vb.put(r[q0], r[q0 + 1], r[q0 + 2], nx, ny, nz, cr, cg, cb, mt)
        vb.put(r[q1], r[q1 + 1], r[q1 + 2], nx, ny, nz, cr, cg, cb, mt)
    }
}

/**
 * Schlauch mit n Ecken durch die Ringe von [p], elliptischer Querschnitt, weiche Normalen (Verjüngung eingerechnet).
 * Winkel 0 = +x-Seite, n/4 = u × x (bei Pfaden in der y/z-Ebene nach oben/vorn: die Rückenseite).
 * Arbeitet ohne Speicheranforderung (für [legs] in jedem Bild).
 */
internal fun Models.loft(vb: VB, p: Path, n: Int, capA: Boolean = false, capB: Boolean = false) {
    val d = p.d; val m = p.m; val cs = tab(n); val mt = mat
    var a = RA; var b = RB
    val ke = if (p.k1 < 0) n else p.k1
    for (i in 0 until m) {
        val o = i * 8; val o0 = (if (i > 0) i - 1 else 0) * 8; val o1 = (if (i < m - 1) i + 1 else i) * 8
        var ux = d[o1] - d[o0]; var uy = d[o1 + 1] - d[o0 + 1]; var uz = d[o1 + 2] - d[o0 + 2]
        val len = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-6f)
        ux /= len; uy /= len; uz /= len
        val gx = (d[o1 + 3] - d[o0 + 3]) / len; val gy = (d[o1 + 4] - d[o0 + 4]) / len
        // Seite: x-Achse orthogonal zu u, sonst y
        var sx = 1f - ux * ux; var sy = -ux * uy; var sz = -ux * uz
        var sl = sx * sx + sy * sy + sz * sz
        if (sl < 0.04f) { sx = -uy * ux; sy = 1f - uy * uy; sz = -uy * uz; sl = sx * sx + sy * sy + sz * sz }
        sl = 1f / sqrt(sl); sx *= sl; sy *= sl; sz *= sl
        val tx = uy * sz - uz * sy; val ty = uz * sx - ux * sz; val tz = ux * sy - uy * sx
        val rx = d[o + 3]; val ry = d[o + 4]
        val ix = 1f / max(rx, 1e-4f); val iy = 1f / max(ry, 1e-4f)
        for (k in 0..n) {
            val c = cs[2 * k]; val s = cs[2 * k + 1]; val q = k * 6
            b[q] = d[o] + sx * rx * c + tx * ry * s
            b[q + 1] = d[o + 1] + sy * rx * c + ty * ry * s
            b[q + 2] = d[o + 2] + sz * rx * c + tz * ry * s
            var ex = c * ix; var ey = s * iy
            val el = 1f / sqrt(ex * ex + ey * ey); ex *= el; ey *= el
            val g = gx * c * c + gy * s * s
            val nx = sx * ex + tx * ey - ux * g; val ny = sy * ex + ty * ey - uy * g; val nz = sz * ex + tz * ey - uz * g
            val nl = 1f / sqrt(nx * nx + ny * ny + nz * nz)
            b[q + 3] = nx * nl; b[q + 4] = ny * nl; b[q + 5] = nz * nl
        }
        if (i > 0) {
            val oc = o - 8; val al = p.alt[i - 1]
            for (k in p.k0 until ke) {
                var cr = d[oc + 5]; var cg = d[oc + 6]; var cb = d[oc + 7]
                if (al != null && ((p.mask shr k) and 1) != 0) { cr = al[0]; cg = al[1]; cb = al[2] }
                val q = k * 6; val q1 = q + 6
                pv(vb, a, q, cr, cg, cb, mt); pv(vb, a, q1, cr, cg, cb, mt); pv(vb, b, q1, cr, cg, cb, mt)
                pv(vb, a, q, cr, cg, cb, mt); pv(vb, b, q1, cr, cg, cb, mt); pv(vb, b, q, cr, cg, cb, mt)
            }
        }
        if (i == 0 && capA) cap(vb, b, d, o, n, -ux, -uy, -uz, true, mt)
        if (i == m - 1 && capB) cap(vb, b, d, o, n, ux, uy, uz, false, mt)
        val t = a; a = b; b = t
    }
}

/** Rundes Rohr von a nach b mit den Radien ra, rb. */
internal fun Models.tube(vb: VB, ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float,
                         ra: Float, rb: Float, n: Int, col: FloatArray, caps: Boolean = false) {
    loft(vb, TP.clear().add(ax, ay, az, ra, ra, col).add(bx, by, bz, rb, rb, col), n, caps, caps)
}

/** Ellipsoid um c: halbe Länge len entlang der Achse u (Einheitsvektor), Halbachsen rx (quer) und ry. */
internal fun Models.ball(vb: VB, cx: Float, cy: Float, cz: Float, ux: Float, uy: Float, uz: Float,
                         len: Float, rx: Float, ry: Float, m: Int, n: Int, col: FloatArray) {
    val p = TP.clear()
    for (j in 0..m) {
        val f = PI.toFloat() * j / m; val c = -cos(f) * len; val s = max(sin(f), 0.03f)
        p.add(cx + ux * c, cy + uy * c, cz + uz * c, rx * s, ry * s, col)
    }
    loft(vb, p, n)
}

/** Ebenes Viereck o, o+a, o+a+b, o+b mit Normale a × b; ohne Speicheranforderung. */
internal fun Models.flat(vb: VB, ox: Float, oy: Float, oz: Float, ax: Float, ay: Float, az: Float,
                         bx: Float, by: Float, bz: Float, c: FloatArray) {
    var nx = ay * bz - az * by; var ny = az * bx - ax * bz; var nz = ax * by - ay * bx
    val l = 1f / sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-9f)
    nx *= l; ny *= l; nz *= l
    val mt = mat
    vb.put(ox, oy, oz, nx, ny, nz, c[0], c[1], c[2], mt)
    vb.put(ox + ax, oy + ay, oz + az, nx, ny, nz, c[0], c[1], c[2], mt)
    vb.put(ox + ax + bx, oy + ay + by, oz + az + bz, nx, ny, nz, c[0], c[1], c[2], mt)
    vb.put(ox, oy, oz, nx, ny, nz, c[0], c[1], c[2], mt)
    vb.put(ox + ax + bx, oy + ay + by, oz + az + bz, nx, ny, nz, c[0], c[1], c[2], mt)
    vb.put(ox + bx, oy + by, oz + bz, nx, ny, nz, c[0], c[1], c[2], mt)
}

/**
 * Drehkörper um die x-Achse durch (oy, oz): geschlossenes Profil aus Paaren (x, Radius), so umlaufen, dass
 * (dr, −dx) nach außen zeigt. [col] liefert die Farbe je Profilabschnitt j und Umfangsfeld k und darf [mat] setzen.
 */
internal fun Models.lathe(vb: VB, prof: FloatArray, n: Int, oy: Float, oz: Float, col: (Int, Int) -> FloatArray) {
    val cs = tab(n); val m = prof.size / 2
    for (j in 0 until m) {
        val j1 = (j + 1) % m
        val xa = prof[2 * j]; val ra = prof[2 * j + 1]; val xb = prof[2 * j1]; val rb = prof[2 * j1 + 1]
        var nx = rb - ra; var nr = xa - xb
        val l = sqrt(nx * nx + nr * nr).coerceAtLeast(1e-6f); nx /= l; nr /= l
        for (k in 0 until n) {
            val c = col(j, k); val mt = mat
            val c0 = cs[2 * k]; val s0 = cs[2 * k + 1]; val c1 = cs[2 * k + 2]; val s1 = cs[2 * k + 3]
            vb.put(xa, oy + ra * c0, oz + ra * s0, nx, nr * c0, nr * s0, c[0], c[1], c[2], mt)
            vb.put(xb, oy + rb * c0, oz + rb * s0, nx, nr * c0, nr * s0, c[0], c[1], c[2], mt)
            vb.put(xb, oy + rb * c1, oz + rb * s1, nx, nr * c1, nr * s1, c[0], c[1], c[2], mt)
            vb.put(xa, oy + ra * c0, oz + ra * s0, nx, nr * c0, nr * s0, c[0], c[1], c[2], mt)
            vb.put(xb, oy + rb * c1, oz + rb * s1, nx, nr * c1, nr * s1, c[0], c[1], c[2], mt)
            vb.put(xa, oy + ra * c1, oz + ra * s1, nx, nr * c1, nr * s1, c[0], c[1], c[2], mt)
        }
    }
}

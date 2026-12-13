package app.hausrunde.render

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// Modelle: Grundkörper

internal fun Models.add(p: FloatArray, x: Float, y: Float, z: Float) = floatArrayOf(p[0] + x, p[1] + y, p[2] + z)

/** Quader mit Mittelpunkt c und halben Kantenvektoren ex, ey, ez (rechtshändig). */
internal fun Models.obox(vb: VB, c: FloatArray, ex: FloatArray, ey: FloatArray, ez: FloatArray, col: FloatArray) {
    val v = Array(8) {
        val sx = if (it and 1 != 0) 1f else -1f; val sy = if (it and 2 != 0) 1f else -1f; val sz = if (it and 4 != 0) 1f else -1f
        floatArrayOf(c[0] + ex[0] * sx + ey[0] * sy + ez[0] * sz, c[1] + ex[1] * sx + ey[1] * sy + ez[1] * sz, c[2] + ex[2] * sx + ey[2] * sy + ez[2] * sz)
    }
    fun quad(a: Int, b: Int, cc: Int, d: Int) { vb.tri(v[a], v[b], v[cc], col[0], col[1], col[2], mat); vb.tri(v[a], v[cc], v[d], col[0], col[1], col[2], mat) }
    quad(0, 2, 3, 1); quad(4, 5, 7, 6); quad(0, 4, 6, 2); quad(1, 3, 7, 5); quad(0, 1, 5, 4); quad(2, 6, 7, 3)
}

/** Quader mit Größe und Neigung um die x-Achse (rad, positiv = Vorderseite nach unten). */
internal fun Models.box(vb: VB, cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float, pitch: Float, col: FloatArray) {
    val c = cos(pitch); val s = sin(pitch)
    obox(vb, floatArrayOf(cx, cy, cz), floatArrayOf(sx / 2, 0f, 0f), floatArrayOf(0f, c * sy / 2, s * sy / 2), floatArrayOf(0f, -s * sz / 2, c * sz / 2), col)
}

/** Quader zwischen a und b, Breite w (quer, möglichst entlang x) und Tiefe d. */
internal fun Models.seg(vb: VB, a: FloatArray, b: FloatArray, w: Float, d: Float, col: FloatArray) {
    var ux = b[0] - a[0]; var uy = b[1] - a[1]; var uz = b[2] - a[2]
    val len = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-5f)
    ux /= len; uy /= len; uz /= len
    // Seite: x-Achse orthogonal zu u, sonst y
    var sx = 1f - ux * ux; var sy = -ux * uy; var sz = -ux * uz
    var sl = sqrt(sx * sx + sy * sy + sz * sz)
    if (sl < 0.2f) { sx = -uy * ux; sy = 1f - uy * uy; sz = -uy * uz; sl = sqrt(sx * sx + sy * sy + sz * sz) }
    sx /= sl; sy /= sl; sz /= sl
    // dritte Achse t = u × s, damit s × t = u
    val tx = uy * sz - uz * sy; val ty = uz * sx - ux * sz; val tz = ux * sy - uy * sx
    val c = floatArrayOf((a[0] + b[0]) / 2, (a[1] + b[1]) / 2, (a[2] + b[2]) / 2)
    obox(vb, c, floatArrayOf(sx * w / 2, sy * w / 2, sz * w / 2), floatArrayOf(tx * d / 2, ty * d / 2, tz * d / 2),
        floatArrayOf(ux * len / 2, uy * len / 2, uz * len / 2), col)
}

/** Ring in der y/z-Ebene (Achse x) */
internal fun Models.ring(vb: VB, r0: Float, r1: Float, w: Float, n: Int, col: FloatArray) {
    for (k in 0 until n) {
        val a0 = 2 * PI.toFloat() * k / n; val a1 = 2 * PI.toFloat() * (k + 1) / n
        fun p(x: Float, r: Float, a: Float) = floatArrayOf(x, cos(a) * r, sin(a) * r)
        val h = w / 2
        // außen, innen
        vb.tri(p(-h, r1, a0), p(-h, r1, a1), p(h, r1, a1), col[0], col[1], col[2], mat); vb.tri(p(-h, r1, a0), p(h, r1, a1), p(h, r1, a0), col[0], col[1], col[2], mat)
        vb.tri(p(-h, r0, a0), p(h, r0, a1), p(-h, r0, a1), col[0], col[1], col[2], mat); vb.tri(p(-h, r0, a0), p(h, r0, a0), p(h, r0, a1), col[0], col[1], col[2], mat)
        // Seiten
        vb.tri(p(h, r0, a0), p(h, r1, a0), p(h, r1, a1), col[0], col[1], col[2], mat); vb.tri(p(h, r0, a0), p(h, r1, a1), p(h, r0, a1), col[0], col[1], col[2], mat)
        vb.tri(p(-h, r0, a0), p(-h, r1, a1), p(-h, r1, a0), col[0], col[1], col[2], mat); vb.tri(p(-h, r0, a0), p(-h, r0, a1), p(-h, r1, a1), col[0], col[1], col[2], mat)
    }
}

/** Scheibe (flacher Zylinder) mit Achse x */
internal fun Models.disc(vb: VB, x: Float, y: Float, z: Float, r: Float, w: Float, n: Int, col: FloatArray) {
    for (k in 0 until n) {
        val a0 = 2 * PI.toFloat() * k / n; val a1 = 2 * PI.toFloat() * (k + 1) / n
        val h = w / 2
        val o0 = floatArrayOf(x - h, y + cos(a0) * r, z + sin(a0) * r); val o1 = floatArrayOf(x - h, y + cos(a1) * r, z + sin(a1) * r)
        val p0 = floatArrayOf(x + h, y + cos(a0) * r, z + sin(a0) * r); val p1 = floatArrayOf(x + h, y + cos(a1) * r, z + sin(a1) * r)
        vb.tri(o0, o1, p1, col[0], col[1], col[2]); vb.tri(o0, p1, p0, col[0], col[1], col[2])
        vb.tri(floatArrayOf(x - h, y, z), o1, o0, col[0], col[1], col[2])
        vb.tri(floatArrayOf(x + h, y, z), p0, p1, col[0], col[1], col[2])
    }
}

/** Senkrechtes n-Eck-Prisma (Stamm) */
internal fun Models.prism(vb: VB, r0: Float, r1: Float, y0: Float, y1: Float, n: Int, col: FloatArray) {
    for (k in 0 until n) {
        val a0 = 2 * PI.toFloat() * k / n; val a1 = 2 * PI.toFloat() * (k + 1) / n
        val b0 = floatArrayOf(sin(a0) * r0, y0, cos(a0) * r0); val b1 = floatArrayOf(sin(a1) * r0, y0, cos(a1) * r0)
        val t0 = floatArrayOf(sin(a0) * r1, y1, cos(a0) * r1); val t1 = floatArrayOf(sin(a1) * r1, y1, cos(a1) * r1)
        vb.tri(b0, b1, t1, col[0], col[1], col[2]); vb.tri(b0, t1, t0, col[0], col[1], col[2])
    }
}

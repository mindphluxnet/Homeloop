package app.hausrunde.render

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Einfache Bauteile für Landschaftselemente (Zylinder, Kegel, Balken, Quader) in Weltkoordinaten.
 * Schreibt in Puffer beider Formate (bei [Gl.HOUSE_STRIDE] ohne Fassade).
 */
object Props {
    private fun put(vb: VB, x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, c: FloatArray, mat: Float) {
        vb.put(x, y, z, nx, ny, nz, c[0], c[1], c[2], mat)
        if (vb.stride == Gl.HOUSE_STRIDE) vb.wall(0f, 0f, 0f, 0f)
    }

    /** Kegelstumpf um die senkrechte Achse (x, z) von y0 (Radius r0) bis y1 (r1), weiche Normalen; mit Deckel oben */
    fun cylinder(vb: VB, x: Float, z: Float, y0: Float, y1: Float, r0: Float, r1: Float, seg: Int, c: FloatArray,
                 mat: Float = Gl.MAT_PLAIN, cap: FloatArray? = null) {
        val slope = (r0 - r1) / (y1 - y0).coerceAtLeast(0.01f)
        val ny = slope / sqrt(1 + slope * slope); val nh = 1 / sqrt(1 + slope * slope)
        for (k in 0 until seg) {
            val a0 = k * 2 * Math.PI.toFloat() / seg; val a1 = (k + 1) * 2 * Math.PI.toFloat() / seg
            val c0 = cos(a0); val s0 = sin(a0); val c1 = cos(a1); val s1 = sin(a1)
            put(vb, x + c0 * r0, y0, z + s0 * r0, c0 * nh, ny, s0 * nh, c, mat)
            put(vb, x + c1 * r0, y0, z + s1 * r0, c1 * nh, ny, s1 * nh, c, mat)
            put(vb, x + c1 * r1, y1, z + s1 * r1, c1 * nh, ny, s1 * nh, c, mat)
            put(vb, x + c0 * r0, y0, z + s0 * r0, c0 * nh, ny, s0 * nh, c, mat)
            put(vb, x + c1 * r1, y1, z + s1 * r1, c1 * nh, ny, s1 * nh, c, mat)
            put(vb, x + c0 * r1, y1, z + s0 * r1, c0 * nh, ny, s0 * nh, c, mat)
            if (cap != null && r1 > 0.01f) {
                put(vb, x, y1, z, 0f, 1f, 0f, cap, mat)
                put(vb, x + c0 * r1, y1, z + s0 * r1, 0f, 1f, 0f, cap, mat)
                put(vb, x + c1 * r1, y1, z + s1 * r1, 0f, 1f, 0f, cap, mat)
            }
        }
    }

    /** Balken mit quadratischem Querschnitt (Breite w) von a nach b */
    fun beam(vb: VB, a: FloatArray, b: FloatArray, w: Float, c: FloatArray, mat: Float = Gl.MAT_PLAIN) {
        val dx = b[0] - a[0]; val dy = b[1] - a[1]; val dz = b[2] - a[2]
        val l = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-4f)
        val ax = dx / l; val ay = dy / l; val az = dz / l
        // zwei Querachsen
        var ux: Float; var uy: Float; var uz: Float
        if (kotlin.math.abs(ay) < 0.9f) { ux = az; uy = 0f; uz = -ax } else { ux = 0f; uy = -az; uz = ay }
        val ul = sqrt(ux * ux + uy * uy + uz * uz); ux /= ul; uy /= ul; uz /= ul
        val vx = ay * uz - az * uy; val vy = az * ux - ax * uz; val vz = ax * uy - ay * ux
        val h = w / 2
        val cx = floatArrayOf(h, -h, -h, h); val cy = floatArrayOf(h, h, -h, -h)
        for (k in 0 until 4) {
            val q = (k + 1) % 4
            val ox0 = ux * cx[k] + vx * cy[k]; val oy0 = uy * cx[k] + vy * cy[k]; val oz0 = uz * cx[k] + vz * cy[k]
            val ox1 = ux * cx[q] + vx * cy[q]; val oy1 = uy * cx[q] + vy * cy[q]; val oz1 = uz * cx[q] + vz * cy[q]
            var nx = ox0 + ox1; var ny = oy0 + oy1; var nz = oz0 + oz1
            val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f); nx /= nl; ny /= nl; nz /= nl
            put(vb, a[0] + ox0, a[1] + oy0, a[2] + oz0, nx, ny, nz, c, mat)
            put(vb, a[0] + ox1, a[1] + oy1, a[2] + oz1, nx, ny, nz, c, mat)
            put(vb, b[0] + ox1, b[1] + oy1, b[2] + oz1, nx, ny, nz, c, mat)
            put(vb, a[0] + ox0, a[1] + oy0, a[2] + oz0, nx, ny, nz, c, mat)
            put(vb, b[0] + ox1, b[1] + oy1, b[2] + oz1, nx, ny, nz, c, mat)
            put(vb, b[0] + ox0, b[1] + oy0, b[2] + oz0, nx, ny, nz, c, mat)
        }
    }

    /** Pyramide/Quader-Stumpf mit quadratischem Grundriss (Achse ux, uz), halbe Seite s0 unten, s1 oben; Deckel bei s1 > 0 */
    fun block(vb: VB, x: Float, z: Float, ux: Float, uz: Float, y0: Float, y1: Float, s0: Float, s1: Float, c: FloatArray,
              mat: Float = Gl.MAT_PLAIN, top: FloatArray? = c) {
        val vx = -uz; val vz = ux
        val su = floatArrayOf(1f, -1f, -1f, 1f); val sv = floatArrayOf(1f, 1f, -1f, -1f)
        for (k in 0 until 4) {
            val q = (k + 1) % 4
            fun p(i: Int, s: Float, y: Float) = floatArrayOf(x + (ux * su[i] + vx * sv[i]) * s, y, z + (uz * su[i] + vz * sv[i]) * s)
            val a = p(k, s0, y0); val b = p(q, s0, y0); val cc = p(q, s1, y1); val d = p(k, s1, y1)
            // Normale: Mitte der Seite nach außen, geneigt
            val mx = (su[k] + su[q]) / 2; val mv = (sv[k] + sv[q]) / 2
            var nx = ux * mx + vx * mv; var nz = uz * mx + vz * mv
            val ny = (s0 - s1) / (y1 - y0).coerceAtLeast(0.01f)
            val nl = sqrt(nx * nx + ny * ny + nz * nz); nx /= nl; nz /= nl
            for (pt in arrayOf(a, b, cc, a, cc, d)) put(vb, pt[0], pt[1], pt[2], nx, ny / nl, nz, c, mat)
        }
        if (s1 > 0.01f && top != null) {
            fun p(i: Int) = floatArrayOf(x + (ux * su[i] + vx * sv[i]) * s1, y1, z + (uz * su[i] + vz * sv[i]) * s1)
            for (i in intArrayOf(0, 1, 2, 0, 2, 3)) { val pt = p(i); put(vb, pt[0], pt[1], pt[2], 0f, 1f, 0f, top, mat) }
        }
    }

    /** Fläche (Viereck, Punkte gegen den Uhrzeigersinn egal) mit fester Normale */
    fun quad(vb: VB, a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray, n: FloatArray, col: FloatArray, mat: Float = Gl.MAT_PLAIN) {
        for (pt in arrayOf(a, b, c, a, c, d)) put(vb, pt[0], pt[1], pt[2], n[0], n[1], n[2], col, mat)
    }

    /** Regelmäßiges Vieleck (n Ecken, Radius r) senkrecht, Mitte m, Normale (nx, 0, nz) */
    fun disc(vb: VB, m: FloatArray, nx: Float, nz: Float, r: Float, n: Int, col: FloatArray, rot: Float = 0f, mat: Float = Gl.MAT_PLAIN) {
        val rx = -nz; val rz = nx // waagrechte Achse in der Fläche
        for (k in 0 until n) {
            val a0 = rot + k * 2 * Math.PI.toFloat() / n; val a1 = rot + (k + 1) * 2 * Math.PI.toFloat() / n
            put(vb, m[0], m[1], m[2], nx, 0f, nz, col, mat)
            put(vb, m[0] + rx * cos(a0) * r, m[1] + sin(a0) * r, m[2] + rz * cos(a0) * r, nx, 0f, nz, col, mat)
            put(vb, m[0] + rx * cos(a1) * r, m[1] + sin(a1) * r, m[2] + rz * cos(a1) * r, nx, 0f, nz, col, mat)
        }
    }
}

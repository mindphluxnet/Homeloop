package app.hausrunde.render

import app.hausrunde.render.World.Companion.CELL
import app.hausrunde.render.World.Companion.N
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.floor

/** Dreiecksindizes (16 Bit) */
internal class ShortList {
    var a = ShortArray(2048); var n = 0
    fun add(x: Short, y: Short, z: Short) {
        if (n + 3 > a.size) a = a.copyOf(a.size * 2)
        a[n++] = x; a[n++] = y; a[n++] = z
    }
    fun buffer(): ByteBuffer { val b = Gl.direct(n * 2); for (i in 0 until n) b.putShort(a[i]); b.position(0); return b }
}

/** Fächer einer groben Zelle neben feinen: Randpunkte (u, v in 0..1 der Zelle), Höhen, Mitte */
internal class Fan(val u: FloatArray, val v: FloatArray, val h: FloatArray, val ch: Float)

/** Höhe auf dem gezeichneten Geländenetz einer Kachel (grob, fein oder Fächer) */
internal class TileMesh(val ox: Float, val oz: Float, val hs: FloatArray, val m: Int) {
    val fine = HashMap<Int, FloatArray>()
    val fans = HashMap<Int, Fan>()

    fun at(x: Float, z: Float): Float {
        val u = (x - ox) / CELL; val v = (z - oz) / CELL
        val i = floor(u).toInt(); val j = floor(v).toInt()
        if (i in 0 until N && j in 0 until N) {
            fine[j * N + i]?.let { f ->
                val su = ((u - i) * 4).coerceIn(0f, 3.999f); val sv = ((v - j) * 4).coerceIn(0f, 3.999f)
                val a = su.toInt(); val b = sv.toInt()
                val fx = su - a; val fz = sv - b
                val c00 = f[b * 5 + a]; val c10 = f[b * 5 + a + 1]; val c01 = f[(b + 1) * 5 + a]; val c11 = f[(b + 1) * 5 + a + 1]
                return if (fx + fz <= 1f) c00 + (c10 - c00) * fx + (c01 - c00) * fz else c11 + (c01 - c11) * (1 - fx) + (c10 - c11) * (1 - fz)
            }
            fans[j * N + i]?.let { fan ->
                val pu = u - i; val pv = v - j
                val k = fan.u.size
                for (q in 0 until k) {
                    val r = (q + 1) % k
                    // baryzentrisch im Dreieck (q, r, Mitte)
                    val x1 = fan.u[q]; val y1 = fan.v[q]; val x2 = fan.u[r]; val y2 = fan.v[r]; val x3 = 0.5f; val y3 = 0.5f
                    val den = (y2 - y3) * (x1 - x3) + (x3 - x2) * (y1 - y3)
                    if (abs(den) < 1e-9f) continue
                    val l1 = ((y2 - y3) * (pu - x3) + (x3 - x2) * (pv - y3)) / den
                    val l2 = ((y3 - y1) * (pu - x3) + (x1 - x3) * (pv - y3)) / den
                    val l3 = 1 - l1 - l2
                    if (l1 >= -1e-4f && l2 >= -1e-4f && l3 >= -1e-4f) return l1 * fan.h[q] + l2 * fan.h[r] + l3 * fan.ch
                }
            }
        }
        return meshHeight(hs, m, ox, oz, x, z)
    }
}

internal fun meshHeight(hs: FloatArray, m: Int, ox: Float, oz: Float, x: Float, z: Float): Float {
    val u = ((x - ox) / CELL + 1).coerceIn(0f, m - 1.001f); val v = ((z - oz) / CELL + 1).coerceIn(0f, m - 1.001f)
    val i = u.toInt(); val j = v.toInt()
    val fx = u - i; val fz = v - j
    val a = hs[j * m + i]; val b = hs[j * m + i + 1]; val c = hs[(j + 1) * m + i]; val d = hs[(j + 1) * m + i + 1]
    return if (fx + fz <= 1f) a + (b - a) * fx + (c - a) * fz
    else d + (c - d) * (1 - fx) + (b - d) * (1 - fz)
}

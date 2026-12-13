package app.hausrunde.render

import kotlin.math.floor

/** Wertrauschen mit fBm. */
object Noise {
    fun hash(x: Float, z: Float, seed: Int): Float = hashI(floor(x).toInt(), floor(z).toInt(), seed)

    private fun hashI(x: Int, z: Int, seed: Int): Float {
        var h = x * 374761393 + z * 668265263 + seed * 1442695041
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0xFFFFFF) / 16777215f
    }

    private fun value(x: Float, z: Float): Float {
        val ix = floor(x).toInt(); val iz = floor(z).toInt()
        val fx = x - ix; val fz = z - iz
        val ux = fx * fx * (3 - 2 * fx); val uz = fz * fz * (3 - 2 * fz)
        val a = hashI(ix, iz, 7); val b = hashI(ix + 1, iz, 7)
        val c = hashI(ix, iz + 1, 7); val d = hashI(ix + 1, iz + 1, 7)
        return (a + (b - a) * ux + (c - a) * uz + (a - b - c + d) * ux * uz) * 2 - 1
    }

    /** etwa −1 … 1 */
    fun fbm(x: Float, z: Float, oct: Int): Float {
        var s = 0f; var a = 0.5f; var f = 1f; var n = 0f
        for (o in 0 until oct) { s += a * value(x * f, z * f); n += a; a *= 0.5f; f *= 2.03f }
        return s / n
    }
}

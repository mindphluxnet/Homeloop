package app.hausrunde.route

import java.io.IOException

/** Minimaler FIT-Leser: nur `record`-Nachrichten (20) mit Position und Höhe. */
object FitParser {
    private class Def(val bigEndian: Boolean, val global: Int, val fields: IntArray, val sizes: IntArray, val devBytes: Int)

    fun parse(data: ByteArray): List<RawPoint> {
        if (data.size < 12) throw IOException("FIT zu kurz")
        val hs = data[0].toInt() and 0xFF
        if (hs < 12 || String(data, 8, 4, Charsets.US_ASCII) != ".FIT") throw IOException("keine FIT-Datei")
        val dataSize = u32le(data, 4).toInt()
        val end = minOf(data.size, hs + dataSize)
        val defs = arrayOfNulls<Def>(16)
        val out = ArrayList<RawPoint>()
        var i = hs
        while (i < end) {
            val h = data[i].toInt() and 0xFF
            i++
            if (h and 0x80 != 0) {
                // Compressed-Timestamp-Header: immer Datennachricht
                val d = defs[(h shr 5) and 0x03] ?: throw IOException("unbekannter Nachrichtentyp")
                i = readData(data, i, d, out)
            } else if (h and 0x40 != 0) {
                val local = h and 0x0F
                val hasDev = h and 0x20 != 0
                val big = data[i + 1].toInt() == 1
                val global = if (big) ((data[i + 2].toInt() and 0xFF) shl 8) or (data[i + 3].toInt() and 0xFF)
                else (data[i + 2].toInt() and 0xFF) or ((data[i + 3].toInt() and 0xFF) shl 8)
                val n = data[i + 4].toInt() and 0xFF
                i += 5
                val f = IntArray(n); val s = IntArray(n)
                for (k in 0 until n) {
                    f[k] = data[i].toInt() and 0xFF
                    s[k] = data[i + 1].toInt() and 0xFF
                    i += 3
                }
                var dev = 0
                if (hasDev) {
                    val nd = data[i].toInt() and 0xFF
                    i++
                    for (k in 0 until nd) { dev += data[i + 1].toInt() and 0xFF; i += 3 }
                }
                defs[local] = Def(big, global, f, s, dev)
            } else {
                val d = defs[h and 0x0F] ?: throw IOException("unbekannter Nachrichtentyp")
                i = readData(data, i, d, out)
            }
        }
        return out
    }

    private fun readData(b: ByteArray, start: Int, d: Def, out: MutableList<RawPoint>): Int {
        var i = start
        if (d.global != 20) {
            for (s in d.sizes) i += s
            return i + d.devBytes
        }
        var lat = 0x7FFFFFFF.toLong(); var lon = 0x7FFFFFFF.toLong()
        var alt = -1L; var enh = -1L
        for (k in d.fields.indices) {
            val s = d.sizes[k]
            when (d.fields[k]) {
                0 -> if (s == 4) lat = uint(b, i, 4, d.bigEndian).toInt().toLong()
                1 -> if (s == 4) lon = uint(b, i, 4, d.bigEndian).toInt().toLong()
                2 -> if (s == 2) uint(b, i, 2, d.bigEndian).let { if (it != 0xFFFFL) alt = it }
                78 -> if (s == 4) uint(b, i, 4, d.bigEndian).let { if (it != 0xFFFFFFFFL) enh = it }
            }
            i += s
        }
        i += d.devBytes
        if (lat != 0x7FFFFFFFL && lon != 0x7FFFFFFFL) {
            val ele = when {
                enh >= 0 -> enh / 5.0 - 500
                alt >= 0 -> alt / 5.0 - 500
                else -> Double.NaN
            }
            val k = 180.0 / 2147483648.0
            out.add(RawPoint(lat * k, lon * k, ele))
        }
        return i
    }

    private fun uint(b: ByteArray, i: Int, n: Int, big: Boolean): Long {
        var v = 0L
        for (k in 0 until n) {
            val byte = (b[if (big) i + k else i + n - 1 - k].toLong() and 0xFF)
            v = (v shl 8) or byte
        }
        return v
    }

    private fun u32le(b: ByteArray, i: Int): Long = uint(b, i, 4, false)
}

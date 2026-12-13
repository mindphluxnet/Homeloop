package app.hausrunde.geo

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater

/** Minimaler TIFF-Leser für einkanalige float32-Raster (Streifen, ohne/LZW/Deflate, Prädiktor 1 oder 3). */
object Tiff {
    class Raster(val w: Int, val h: Int, val v: FloatArray)

    fun readFloat(data: ByteArray): Raster {
        if (data.size < 8) throw IOException("TIFF zu kurz")
        val order = when {
            data[0] == 'I'.code.toByte() && data[1] == 'I'.code.toByte() -> ByteOrder.LITTLE_ENDIAN
            data[0] == 'M'.code.toByte() && data[1] == 'M'.code.toByte() -> ByteOrder.BIG_ENDIAN
            else -> throw IOException("kein TIFF")
        }
        val b = ByteBuffer.wrap(data).order(order)
        if (b.getShort(2).toInt() != 42) throw IOException("kein klassisches TIFF")
        val ifd = b.getInt(4)
        val n = b.getShort(ifd).toInt() and 0xFFFF
        val tags = HashMap<Int, IntArray>()
        for (i in 0 until n) {
            val e = ifd + 2 + i * 12
            val tag = b.getShort(e).toInt() and 0xFFFF
            val type = b.getShort(e + 2).toInt()
            val cnt = b.getInt(e + 4)
            val size = when (type) { 3 -> 2; 4 -> 4; else -> 0 }
            if (size == 0) continue
            val at = if (size * cnt <= 4) e + 8 else b.getInt(e + 8)
            tags[tag] = IntArray(cnt) { k -> if (size == 2) b.getShort(at + k * 2).toInt() and 0xFFFF else b.getInt(at + k * 4) }
        }
        val w = tags[256]?.get(0) ?: throw IOException("Breite fehlt")
        val h = tags[257]?.get(0) ?: throw IOException("Höhe fehlt")
        if (tags[258]?.get(0) != 32 || tags[339]?.get(0) != 3) throw IOException("kein float32")
        if ((tags[277]?.get(0) ?: 1) != 1) throw IOException("mehrere Kanäle")
        if (tags.containsKey(322)) throw IOException("Kacheln nicht unterstützt")
        val comp = tags[259]?.get(0) ?: 1
        val pred = tags[317]?.get(0) ?: 1
        val rps = tags[278]?.get(0) ?: h
        val offs = tags[273] ?: throw IOException("Streifen fehlen")
        val lens = tags[279] ?: throw IOException("Streifenlängen fehlen")
        val out = FloatArray(w * h)
        val row = w * 4
        for (s in offs.indices) {
            val raw = data.copyOfRange(offs[s], offs[s] + lens[s])
            val dec = when (comp) {
                1 -> raw
                5 -> lzw(raw)
                8, 32946 -> inflate(raw)
                else -> throw IOException("Kompression $comp")
            }
            val rows = minOf(rps, h - s * rps)
            for (r in 0 until rows) {
                val y = s * rps + r
                val line = if (pred == 3) floatPredictor(dec, r * row, w) else null
                val bb = ByteBuffer.wrap(line ?: dec).order(if (line != null) ByteOrder.BIG_ENDIAN else order)
                val base = if (line != null) 0 else r * row
                if (pred == 2) throw IOException("Prädiktor 2 bei float")
                for (x in 0 until w) out[y * w + x] = bb.getFloat(base + x * 4)
            }
        }
        return Raster(w, h, out)
    }

    /** Gleitkomma-Prädiktor (3): Bytes nach Ebenen getrennt und differenziert → zurück zu big-endian floats */
    private fun floatPredictor(d: ByteArray, at: Int, w: Int): ByteArray {
        val n = w * 4
        val t = d.copyOfRange(at, at + n)
        for (i in 1 until n) t[i] = (t[i] + t[i - 1]).toByte()
        val o = ByteArray(n)
        for (x in 0 until w) for (k in 0 until 4) o[x * 4 + k] = t[k * w + x]
        return o
    }

    private fun inflate(d: ByteArray): ByteArray {
        val inf = Inflater()
        inf.setInput(d)
        val bos = ByteArrayOutputStream(d.size * 3)
        val buf = ByteArray(65536)
        while (!inf.finished()) {
            val k = inf.inflate(buf)
            if (k == 0 && (inf.needsInput() || inf.needsDictionary())) break
            bos.write(buf, 0, k)
        }
        inf.end()
        return bos.toByteArray()
    }

    /** TIFF-LZW (MSB zuerst, 9–12 Bit, „early change“) */
    internal fun lzw(d: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(d.size * 3)
        val prefix = IntArray(4096); val suffix = ByteArray(4096); val length = IntArray(4096)
        for (i in 0 until 256) { suffix[i] = i.toByte(); length[i] = 1; prefix[i] = -1 }
        val tmp = ByteArray(4096)
        var next = 258; var width = 9
        var bitPos = 0L
        val total = d.size * 8L
        var old = -1
        fun read(): Int {
            if (bitPos + width > total) return 257
            var v = 0
            for (k in 0 until width) {
                val p = bitPos + k
                val bit = (d[(p shr 3).toInt()].toInt() shr (7 - (p and 7).toInt())) and 1
                v = (v shl 1) or bit
            }
            bitPos += width
            return v
        }
        fun emit(code: Int): Byte {
            var c = code
            val l = length[code]
            var i = l - 1
            while (c >= 0) { tmp[i--] = suffix[c]; c = prefix[c] }
            out.write(tmp, 0, l)
            return tmp[0]
        }
        while (true) {
            val code = read()
            if (code == 257) break
            if (code == 256) {
                next = 258; width = 9; old = -1
                continue
            }
            if (old < 0) {
                emit(code); old = code
            } else {
                if (code < next) {
                    val f = emit(code)
                    if (next < 4096) { prefix[next] = old; suffix[next] = f; length[next] = length[old] + 1; next++ }
                } else {
                    // code == next: alter Eintrag + sein erstes Zeichen
                    var c = old; while (prefix[c] >= 0) c = prefix[c]
                    val f = suffix[c]
                    if (next < 4096) { prefix[next] = old; suffix[next] = f; length[next] = length[old] + 1; next++ }
                    emit(code)
                }
                old = code
            }
            width = when {
                next + 1 >= 2048 -> 12
                next + 1 >= 1024 -> 11
                next + 1 >= 512 -> 10
                else -> 9
            }
        }
        return out.toByteArray()
    }
}

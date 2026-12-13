package app.hausrunde.render

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Speicher für die fertigen Puffer der Welt außerhalb des Java-Heaps. `allocateDirect` zählt unter Android zum
 * Heap (höchstens 512 MB), lange Strecken mit Abzweigen liefen dort voll. Stattdessen Stücke einer Datei in [dir]
 * einblenden; sie wird gleich wieder gelöscht, die Einblendung bleibt, bis niemand mehr einen Puffer daraus hält.
 */
class Arena(private val dir: File) {
    private var block: ByteBuffer? = null

    /** Kopie von Position 0 bis limit; [src] bleibt unverändert */
    fun keep(src: ByteBuffer): ByteBuffer {
        val from = src.duplicate().apply { position(0) }
        val n = from.remaining()
        if (n == 0) return src
        val to = take(n)
        to.put(from).flip()
        return to
    }

    @Synchronized
    private fun take(n: Int): ByteBuffer {
        var b = block
        if (b == null || b.remaining() < n) {
            b = map(maxOf(n, BLOCK))
            block = b
        }
        val at = b.position()
        // genau n Byte (auch capacity), nächstes Stück auf 4 Byte ausgerichtet
        val out = b.duplicate().apply { limit(at + n) }.slice().order(ByteOrder.nativeOrder())
        b.position(minOf(at + (n + 3 and 3.inv()), b.limit()))
        return out
    }

    private fun map(size: Int): ByteBuffer {
        val f = File.createTempFile("welt", null, dir)
        try {
            RandomAccessFile(f, "rw").use { r ->
                // Platz wirklich belegen: ein Schreibzugriff in eine Lücke bei vollem Speicher beendete die App
                val zero = ByteArray(1 shl 16)
                var left = size
                while (left > 0) { val k = minOf(left, zero.size); r.write(zero, 0, k); left -= k }
                return r.channel.map(FileChannel.MapMode.READ_WRITE, 0, size.toLong())
            }
        } finally {
            f.delete()
        }
    }

    private companion object { const val BLOCK = 16 shl 20 }
}

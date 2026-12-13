package app.hausrunde.render

import java.nio.ByteBuffer
import kotlin.math.max

/** Wachsende Float-Liste (Instanzdaten, Segmente) */
internal class FloatList(cap: Int = 64) {
    var a = FloatArray(cap); private set
    var n = 0; private set
    fun add(p: Float, q: Float, r: Float, s: Float) {
        if (n + 4 > a.size) a = a.copyOf(a.size * 2)
        a[n] = p; a[n + 1] = q; a[n + 2] = r; a[n + 3] = s; n += 4
    }
    fun addAll(o: FloatList) {
        if (n + o.n > a.size) a = a.copyOf(max(a.size * 2, n + o.n))
        System.arraycopy(o.a, 0, a, n, o.n); n += o.n
    }
    fun buffer(): ByteBuffer = Gl.direct(n * 4).also { b -> for (i in 0 until n) b.putFloat(a[i]); b.flip() }
}

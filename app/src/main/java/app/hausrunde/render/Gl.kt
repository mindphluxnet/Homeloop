package app.hausrunde.render

import android.opengl.GLES30.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Kleine GL-Hilfen: Shader, Vertexformat, Puffer. */
object Gl {
    /**
     * Vertexformat: Position 3×float, Normale 3×byte + Feldmaske (byte), Farbe 3×ubyte + Material (ubyte) = 20 Byte.
     * Material: [MAT_TERRAIN], [MAT_ASPHALT], [MAT_PLAIN].
     */
    const val STRIDE = 20
    const val MAT_TERRAIN = 0f
    /** Wasserspiegel: Maske = Uferabstand / [Water.R] (innen positiv) */
    const val MAT_WATER = 0.12f
    const val MAT_ASPHALT = 0.25f
    const val MAT_STREETLAMP = 0.42f // Laternenleuchte: tags grau, ab der Dämmerung hell
    const val MAT_LAMP = 0.5f      // leuchtet selbst
    const val MAT_REFLECT = 0.6f   // Rückstrahler: nachts hell
    const val MAT_FOLIAGE = 0.75f
    const val MAT_PLAIN = 1f
    /** Ampelleuchte: Shader schaltet nach Zustand */
    const val MAT_SIGNAL = 0.96f

    /** Gebäude: zusätzlich Fassadenkoordinaten (u, v, Wandlänge in 1/64 m, Code) als 4×short, siehe [VB.wall]. */
    const val HOUSE_STRIDE = STRIDE + 8

    fun program(vs: String, fs: String): Int {
        val p = glCreateProgram()
        glAttachShader(p, shader(GL_VERTEX_SHADER, vs))
        glAttachShader(p, shader(GL_FRAGMENT_SHADER, fs))
        glLinkProgram(p)
        val ok = IntArray(1)
        glGetProgramiv(p, GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw RuntimeException("Link: " + glGetProgramInfoLog(p))
        return p
    }

    private fun shader(type: Int, src: String): Int {
        val s = glCreateShader(type)
        glShaderSource(s, src)
        glCompileShader(s)
        val ok = IntArray(1)
        glGetShaderiv(s, GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) throw RuntimeException("Shader: " + glGetShaderInfoLog(s))
        return s
    }

    fun buffer(target: Int, data: ByteBuffer): Int {
        val id = IntArray(1)
        glGenBuffers(1, id, 0)
        glBindBuffer(target, id[0])
        data.position(0)
        glBufferData(target, data.limit(), data, GL_STATIC_DRAW)
        return id[0]
    }

    fun delete(id: Int) { if (id != 0) glDeleteBuffers(1, intArrayOf(id), 0) }

    /** Vertexattribute 0–2 für das gebundene VBO setzen. */
    fun bindVertex(stride: Int = STRIDE) {
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(0, 3, GL_FLOAT, false, stride, 0)
        glEnableVertexAttribArray(1)
        glVertexAttribPointer(1, 4, GL_BYTE, true, stride, 12)
        glEnableVertexAttribArray(2)
        glVertexAttribPointer(2, 4, GL_UNSIGNED_BYTE, true, stride, 16)
    }

    /** Wie [bindVertex], dazu Attribut 4 (Fassade) für Gebäudepuffer. */
    fun bindHouse() {
        bindVertex(HOUSE_STRIDE)
        glEnableVertexAttribArray(4)
        glVertexAttribPointer(4, 4, GL_SHORT, false, HOUSE_STRIDE, STRIDE)
    }

    fun direct(bytes: Int): ByteBuffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
}

/** Wachsender Vertexpuffer im Format von [Gl.STRIDE] (bzw. [Gl.HOUSE_STRIDE]: nach jedem [put] ein [wall]). */
class VB(initial: Int = 1024, val stride: Int = Gl.STRIDE) {
    var buf: ByteBuffer = Gl.direct(initial * stride); private set
    val count get() = buf.position() / stride

    fun put(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, r: Float, g: Float, b: Float,
            mat: Float = Gl.MAT_PLAIN, mask: Float = 0f) {
        if (buf.remaining() < stride) {
            val nb = Gl.direct(buf.capacity() * 2)
            buf.flip(); nb.put(buf); buf = nb
        }
        buf.putFloat(x).putFloat(y).putFloat(z)
        buf.put(sb(nx)).put(sb(ny)).put(sb(nz)).put(sb(mask))
        buf.put(ub(r)).put(ub(g)).put(ub(b)).put(ub(mat))
    }

    /** Fassadenkoordinaten zum zuletzt geschriebenen Punkt (nur bei [Gl.HOUSE_STRIDE]). */
    fun wall(u: Float, v: Float, len: Float, code: Float) {
        fun s(m: Float) = (m * 64f).coerceIn(-32767f, 32767f).toInt().toShort()
        buf.putShort(s(u)).putShort(s(v)).putShort(s(len)).putShort(code.toInt().toShort())
    }

    /** Dreieck mit eigener Normale je Punkt (n: 9 Werte) */
    fun triN(a: FloatArray, b: FloatArray, c: FloatArray, n: FloatArray, col: FloatArray, shade: FloatArray, mat: Float) {
        var k = 0
        for (p in arrayOf(a, b, c)) {
            put(p[0], p[1], p[2], n[k * 3], n[k * 3 + 1], n[k * 3 + 2], col[0] * shade[k], col[1] * shade[k], col[2] * shade[k], mat)
            k++
        }
    }

    /** Dreieck mit Flächennormale */
    fun tri(a: FloatArray, b: FloatArray, c: FloatArray, r: Float, g: Float, bl: Float, mat: Float = Gl.MAT_PLAIN) {
        val ux = b[0] - a[0]; val uy = b[1] - a[1]; val uz = b[2] - a[2]
        val vx = c[0] - a[0]; val vy = c[1] - a[1]; val vz = c[2] - a[2]
        var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
        val l = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-9f)
        nx /= l; ny /= l; nz /= l
        for (p in arrayOf(a, b, c)) put(p[0], p[1], p[2], nx, ny, nz, r, g, bl, mat)
    }

    /** Abschließen; deutlich zu großen Puffer (Wachstum durch Verdoppeln) auf Maß kopieren, er liegt im Java-Speicher */
    fun finish(): ByteBuffer {
        buf.flip()
        if (buf.capacity() - buf.limit() > 4096 && buf.limit() < buf.capacity() * 0.8) {
            val nb = Gl.direct(buf.limit()); nb.put(buf); nb.flip(); buf = nb
        }
        return buf
    }

    /** Für jedes Bild neu befüllte Puffer */
    fun reset() { buf.clear() }

    private fun sb(v: Float) = (v.coerceIn(-1f, 1f) * 127f).toInt().toByte()
    private fun ub(v: Float) = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
}

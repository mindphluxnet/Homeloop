package app.hausrunde.render

import app.hausrunde.geo.Pasture
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// Landschaft: Weidetiere aus Ellipsoiden und Kegelstümpfen. Eigene Grundkörper statt [Models.loft], weil die
// Kacheln nebenläufig gebaut werden (Models arbeitet mit gemeinsamen Zwischenpuffern).

/**
 * Zeichnet im Tiersystem (u rechts, y oben, f vorwärts) um den Standpunkt (x, y, z) mit Blick (fx, fz),
 * vergrößert um [s]. Farbflecken: [patch] ersetzt die Farbe dort, wo es anspricht.
 */
private class Body(val vb: VB, val x: Float, val y: Float, val z: Float, val fx: Float, val fz: Float, val s: Float) {
    private fun put(p: FloatArray, n: FloatArray, c: FloatArray) {
        vb.put(x + (-fz * p[0] + fx * p[2]) * s, y + p[1] * s, z + (fx * p[0] + fz * p[2]) * s,
            -fz * n[0] + fx * n[2], n[1], fx * n[0] + fz * n[2], c[0], c[1], c[2])
        if (vb.stride == Gl.HOUSE_STRIDE) vb.wall(0f, 0f, 0f, 0f)
    }

    /** Ellipsoid um (cu, cy, cf) mit Halbachsen (ru, ry, rf) */
    fun egg(cu: Float, cy: Float, cf: Float, ru: Float, ry: Float, rf: Float, c: FloatArray, seg: Int = 10, rings: Int = 6,
            patch: ((Float, Float, Float) -> FloatArray?)? = null) {
        fun pt(i: Int, j: Int): Pair<FloatArray, FloatArray> {
            val a = i * 2 * Math.PI.toFloat() / seg; val b = (j.toFloat() / rings - 0.5f) * Math.PI.toFloat()
            val du = cos(b) * cos(a); val dy = sin(b); val df = cos(b) * sin(a)
            val nu = du / ru; val ny = dy / ry; val nf = df / rf
            val l = sqrt(nu * nu + ny * ny + nf * nf)
            return floatArrayOf(cu + du * ru, cy + dy * ry, cf + df * rf) to floatArrayOf(nu / l, ny / l, nf / l)
        }
        for (j in 0 until rings) for (i in 0 until seg) {
            val q = arrayOf(pt(i, j), pt(i + 1, j), pt(i + 1, j + 1), pt(i, j + 1))
            val col = patch?.invoke((q[0].first[0] + q[2].first[0]) / 2, (q[0].first[1] + q[2].first[1]) / 2,
                (q[0].first[2] + q[2].first[2]) / 2) ?: c
            for (k in intArrayOf(0, 1, 2, 0, 2, 3)) put(q[k].first, q[k].second, col)
        }
    }

    /** Kegelstumpf von a nach b (u, y, f) mit Radien ra, rb */
    fun tube(a: FloatArray, b: FloatArray, ra: Float, rb: Float, c: FloatArray, seg: Int = 6) {
        var dx = b[0] - a[0]; var dy = b[1] - a[1]; var dz = b[2] - a[2]
        val l = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-4f)
        dx /= l; dy /= l; dz /= l
        // Querachse: senkrecht zur Achse und möglichst waagrecht quer
        var ux = 1f - dx * dx; var uy = -dx * dy; var uz = -dx * dz
        var ul = sqrt(ux * ux + uy * uy + uz * uz)
        if (ul < 0.2f) { ux = -dz * dx; uy = -dz * dy; uz = 1f - dz * dz; ul = sqrt(ux * ux + uy * uy + uz * uz) }
        ux /= ul; uy /= ul; uz /= ul
        val vx = dy * uz - dz * uy; val vy = dz * ux - dx * uz; val vz = dx * uy - dy * ux
        fun n(i: Int): FloatArray {
            val t = i * 2 * Math.PI.toFloat() / seg; val co = cos(t); val si = sin(t)
            return floatArrayOf(ux * co + vx * si, uy * co + vy * si, uz * co + vz * si)
        }
        for (i in 0 until seg) {
            val n0 = n(i); val n1 = n(i + 1)
            fun p(o: FloatArray, m: FloatArray, r: Float) = floatArrayOf(o[0] + m[0] * r, o[1] + m[1] * r, o[2] + m[2] * r)
            val a0 = p(a, n0, ra); val a1 = p(a, n1, ra); val b0 = p(b, n0, rb); val b1 = p(b, n1, rb)
            put(a0, n0, c); put(a1, n1, c); put(b1, n1, c); put(a0, n0, c); put(b1, n1, c); put(b0, n0, c)
        }
    }
}

/** Maße in m: Rumpfmitte, Halbachsen, Beinabstand, Beinstärke, Halsansatz, Kopf hoch/grasend, Kopfgröße */
private class Shape(val cy: Float, val ru: Float, val ry: Float, val rf: Float, val legU: Float, val legF: Float, val leg: Float,
                    val neck: Float, val headY: Float, val headF: Float, val grazeF: Float, val head: Float)

private val SHAPES = arrayOf(
    Shape(0.95f, 0.38f, 0.42f, 0.85f, 0.24f, 0.55f, 0.085f, 0.20f, 1.45f, 1.15f, 1.20f, 0.17f), // Rind
    Shape(1.15f, 0.31f, 0.37f, 0.78f, 0.19f, 0.55f, 0.065f, 0.18f, 1.95f, 1.15f, 1.18f, 0.13f), // Pferd
    Shape(0.60f, 0.28f, 0.29f, 0.48f, 0.15f, 0.28f, 0.040f, 0.12f, 0.95f, 0.65f, 0.68f, 0.11f), // Schaf
    Shape(0.75f, 0.18f, 0.23f, 0.50f, 0.11f, 0.34f, 0.035f, 0.09f, 1.35f, 0.72f, 0.74f, 0.08f), // Damhirsch
)

private fun rgb(r: Float, g: Float, b: Float) = floatArrayOf(r, g, b)
private val BLACK = rgb(0.07f, 0.065f, 0.06f)
private val WHITE = rgb(0.86f, 0.85f, 0.81f)
private val RED_BROWN = rgb(0.42f, 0.20f, 0.10f)
private val BAY = rgb(0.33f, 0.18f, 0.09f)
private val CHESTNUT = rgb(0.50f, 0.26f, 0.11f)
private val DARK_BROWN = rgb(0.18f, 0.12f, 0.08f)
private val GREY = rgb(0.58f, 0.57f, 0.55f)
private val WOOL = rgb(0.82f, 0.79f, 0.70f)
private val FAWN = rgb(0.52f, 0.34f, 0.18f)
private val MUZZLE = rgb(0.62f, 0.45f, 0.40f)
private val HORN = rgb(0.75f, 0.70f, 0.58f)

/**
 * Ein Weidetier. [breed] (je Herde gleich): Rinderrasse bzw. Schafe mit dunklem oder hellem Kopf;
 * [coat] (je Tier): Fellfarbe und Flecken; [grazing]: Kopf am Boden.
 */
internal fun animal(vb: VB, kind: Int, x: Float, y: Float, z: Float, fx: Float, fz: Float, size: Float,
                    grazing: Boolean, breed: Int, coat: Int) {
    val sh = SHAPES[kind - 1]
    val b = Body(vb, x, y, z, fx, fz, size)
    val body: FloatArray; var head: FloatArray; val legs: FloatArray; var patch: FloatArray? = null
    when (kind) {
        Pasture.COW -> {
            body = when (breed % 3) { 0 -> WHITE; 1 -> RED_BROWN; else -> BLACK }
            if (breed % 3 == 0) patch = BLACK
            head = if (breed % 3 == 0) BLACK else body; legs = if (breed % 3 == 0) WHITE else body
        }
        Pasture.HORSE -> {
            body = arrayOf(BAY, CHESTNUT, DARK_BROWN, BLACK, GREY, BAY)[coat % 6]
            head = body; legs = if (coat % 6 == 0 || coat % 6 == 5) BLACK else body
        }
        Pasture.SHEEP -> {
            body = WOOL; head = if (breed % 2 == 0) BLACK else WHITE; legs = head
        }
        else -> { body = if (coat % 7 == 0) WOOL else FAWN; head = body; legs = body }
    }
    // Rumpf (Rind: schwarzbunte Flecken), Schulter und Hinterteil etwas kräftiger
    val spots: ((Float, Float, Float) -> FloatArray?)? = patch?.let { c ->
        { u: Float, yy: Float, f: Float -> if (Noise.fbm(u * 2.3f + coat * 0.37f, (f + yy * 0.7f) * 2.3f - coat * 0.21f, 2) > 0.08f) c else null }
    }
    b.egg(0f, sh.cy, 0f, sh.ru, sh.ry, sh.rf, body, 12, 8, spots)
    b.egg(0f, sh.cy + sh.ry * 0.08f, sh.rf * 0.45f, sh.ru * 0.92f, sh.ry * 0.95f, sh.rf * 0.5f, body, 10, 6, spots)
    b.egg(0f, sh.cy + sh.ry * 0.05f, -sh.rf * 0.5f, sh.ru * 0.95f, sh.ry * 0.93f, sh.rf * 0.5f, body, 10, 6, spots)
    // Beine mit Hufen
    for (u in floatArrayOf(-sh.legU, sh.legU)) for (f in floatArrayOf(-sh.legF, sh.legF)) {
        val knee = floatArrayOf(u, sh.cy * 0.45f, f)
        b.tube(floatArrayOf(u, sh.cy - sh.ry * 0.4f, f * 0.95f), knee, sh.leg * 1.5f, sh.leg * 0.9f, legs)
        b.tube(knee, floatArrayOf(u, 0.09f, f), sh.leg * 0.9f, sh.leg * 0.7f, legs)
        b.tube(floatArrayOf(u, 0.09f, f), floatArrayOf(u, -0.05f, f + 0.01f), sh.leg * 0.85f, sh.leg * 0.95f, BLACK)
    }
    // Hals und Kopf
    val hy = if (grazing) sh.head * 1.5f else sh.headY
    val hf = if (grazing) sh.grazeF else sh.headF
    val root = floatArrayOf(0f, sh.cy + sh.ry * 0.25f, sh.rf * 0.75f)
    val nape = floatArrayOf(0f, hy + sh.head * 0.3f, hf - sh.head * 0.4f)
    b.tube(root, nape, sh.neck * 1.25f, sh.neck * 0.7f, if (kind == Pasture.SHEEP) body else head.takeIf { patch == null } ?: body, 8)
    val long = if (kind == Pasture.HORSE) 1.9f else 1.5f
    // Schnauze schräg nach unten (grasend fast senkrecht)
    val tip = floatArrayOf(0f, hy - sh.head * (if (grazing) long else long * 0.65f), hf + sh.head * (if (grazing) 0.5f else long * 0.85f))
    b.egg(0f, hy, hf, sh.head * 0.85f, sh.head, sh.head, head, 8, 6)
    b.tube(floatArrayOf(0f, hy, hf), tip, sh.head * 0.8f, sh.head * 0.45f, head, 8)
    b.egg(tip[0], tip[1], tip[2], sh.head * 0.46f, sh.head * 0.42f, sh.head * 0.46f, if (kind == Pasture.COW) MUZZLE else head, 8, 4)
    // Ohren
    for (sg in floatArrayOf(-1f, 1f)) {
        val base = floatArrayOf(sg * sh.head * 0.55f, hy + sh.head * 0.6f, hf - sh.head * 0.3f)
        val out = if (kind == Pasture.HORSE) 0.25f else 0.9f
        val up = if (kind == Pasture.HORSE) 1.1f else 0.35f
        b.tube(base, floatArrayOf(base[0] + sg * sh.head * out, base[1] + sh.head * up, base[2]), sh.head * 0.24f, 0.01f, head, 5)
        if (kind == Pasture.COW) b.tube(base, floatArrayOf(sg * sh.head * 1.0f, hy + sh.head * 1.35f, hf - sh.head * 0.2f), 0.035f, 0.008f, HORN, 5)
        // Geweih: Stange mit zwei Sprossen, nur bei Hirschen (etwa jedes dritte Tier)
        if (kind == Pasture.DEER && coat % 3 == 0) {
            val mid = floatArrayOf(sg * 0.16f, hy + 0.30f, hf - 0.10f)
            b.tube(base, mid, 0.022f, 0.017f, HORN, 4)
            b.tube(mid, floatArrayOf(sg * 0.28f, hy + 0.52f, hf - 0.06f), 0.017f, 0.006f, HORN, 4)
            b.tube(mid, floatArrayOf(sg * 0.18f, hy + 0.38f, hf + 0.08f), 0.013f, 0.005f, HORN, 4)
        }
    }
    // Schweif bzw. Schwanz; Pferd mit Mähne
    val rump = floatArrayOf(0f, sh.cy + sh.ry * 0.5f, -sh.rf * 0.93f)
    when (kind) {
        Pasture.HORSE -> {
            val mane = if (coat % 6 == 1) CHESTNUT else BLACK
            val back = floatArrayOf(0f, sh.cy - 0.05f, -sh.rf - 0.22f)
            b.tube(rump, back, 0.07f, 0.11f, mane)
            b.tube(back, floatArrayOf(0f, 0.45f, -sh.rf - 0.18f), 0.11f, 0.02f, mane)
            b.tube(floatArrayOf(0f, root[1] + sh.neck * 1.1f, root[2] - 0.08f),
                floatArrayOf(0f, nape[1] + sh.neck * 0.75f, nape[2]), 0.05f, 0.045f, mane)
        }
        Pasture.COW -> {
            val end = floatArrayOf(0f, 0.55f, -sh.rf - 0.08f)
            b.tube(rump, end, 0.04f, 0.022f, body)
            b.egg(end[0], end[1] - 0.08f, end[2], 0.05f, 0.12f, 0.05f, BLACK, 6, 4)
        }
        else -> b.egg(0f, rump[1] - 0.04f, rump[2] - 0.02f, 0.07f, 0.10f, 0.07f, if (kind == Pasture.DEER) WHITE else body, 6, 4)
    }
}

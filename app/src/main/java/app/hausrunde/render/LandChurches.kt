package app.hausrunde.render

import app.hausrunde.geo.Buildings
import app.hausrunde.geo.Features
import app.hausrunde.render.Land.Companion.SILO_COL
import app.hausrunde.render.Land.Companion.STEEPLE_WALL
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// Landschaft: Türme und Kirchtürme

// ---------------- Bauwerke ----------------

internal fun Land.tower(vb: VB, t: Features.Tower, tm: FloatArray) {
    val r = t.radius; val h = t.height
    val y0 = ground(t.x, t.z, r, tm) - 0.8f
    val hs = Noise.hash(t.x, t.z, 61)
    when (t.kind) {
        Features.WATER_TOWER -> {
            val c = floatArrayOf(0.74f, 0.72f, 0.68f); val c2 = floatArrayOf(0.80f, 0.78f, 0.74f)
            Props.cylinder(vb, t.x, t.z, y0, y0 + h * 0.66f, r * 0.38f, r * 0.32f, 12, c)
            Props.cylinder(vb, t.x, t.z, y0 + h * 0.66f, y0 + h * 0.8f, r * 0.32f, r, 14, c2)
            Props.cylinder(vb, t.x, t.z, y0 + h * 0.8f, y0 + h * 0.94f, r, r, 14, c2)
            Props.cylinder(vb, t.x, t.z, y0 + h * 0.94f, y0 + h, r * 1.04f, r * 0.15f, 14, floatArrayOf(0.30f, 0.31f, 0.33f))
        }
        Features.CHIMNEY -> {
            val c = if (hs < 0.55f) floatArrayOf(0.56f, 0.31f, 0.23f) else floatArrayOf(0.64f, 0.63f, 0.61f)
            Props.cylinder(vb, t.x, t.z, y0, y0 + h - 1.5f, r, r * 0.62f, 10, c)
            Props.cylinder(vb, t.x, t.z, y0 + h - 1.5f, y0 + h, r * 0.62f, r * 0.6f, 10, floatArrayOf(0.2f, 0.2f, 0.21f), cap = floatArrayOf(0.05f, 0.05f, 0.05f))
        }
        Features.SILO -> {
            val c = SILO_COL[(hs * SILO_COL.size).toInt() % SILO_COL.size]
            Props.cylinder(vb, t.x, t.z, y0, y0 + h * 0.86f, r, r, 12, c)
            Props.cylinder(vb, t.x, t.z, y0 + h * 0.86f, y0 + h, r, r * 0.15f, 12, floatArrayOf(c[0] * 0.85f, c[1] * 0.85f, c[2] * 0.85f), cap = c)
        }
        Features.TANK -> {
            val c = if (hs < 0.7f) floatArrayOf(0.82f, 0.82f, 0.80f) else floatArrayOf(0.40f, 0.50f, 0.42f)
            Props.cylinder(vb, t.x, t.z, y0, y0 + h, r, r, 16, c)
            Props.cylinder(vb, t.x, t.z, y0 + h, y0 + h + r * 0.12f, r, r * 0.2f, 16, c, cap = c)
        }
        Features.BELL_TOWER -> {
            val s = (r * 0.8f).coerceIn(2.2f, 5f)
            steeple(vb, t.x, t.z, 1f, 0f, s, y0, h + 0.8f, hs)
        }
        else -> {
            // Funk-/Aussichtsturm: schlanker Schaft, Plattform, Antenne
            val rr = r.coerceIn(1f, 3f)
            val c = floatArrayOf(0.70f, 0.70f, 0.69f)
            Props.cylinder(vb, t.x, t.z, y0, y0 + h * 0.82f, rr, rr * 0.6f, 10, c)
            Props.cylinder(vb, t.x, t.z, y0 + h * 0.78f, y0 + h * 0.84f, rr * 1.9f, rr * 1.9f, 12, floatArrayOf(0.55f, 0.56f, 0.58f), cap = c)
            Props.cylinder(vb, t.x, t.z, y0 + h * 0.84f, y0 + h, 0.35f, 0.15f, 6, floatArrayOf(0.82f, 0.30f, 0.24f))
        }
    }
}

private val CH_GOLD = floatArrayOf(0.78f, 0.64f, 0.22f)
private val CH_DARK = floatArrayOf(0.09f, 0.09f, 0.10f)
private const val CH_RAD = 0.017453292f

/** Fläche (Dreieck: c und d gleich) mit selbst berechneter, von der Turmachse weg zeigender Normale */
private fun chFace(vb: VB, cx: Float, cz: Float, a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray, col: FloatArray) {
    val nx = (b[1] - a[1]) * (c[2] - a[2]) - (b[2] - a[2]) * (c[1] - a[1])
    val ny = (b[2] - a[2]) * (c[0] - a[0]) - (b[0] - a[0]) * (c[2] - a[2])
    val nz = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
    val len = sqrt(nx * nx + ny * ny + nz * nz); if (len < 1e-6f) return
    val out = nx * ((a[0] + b[0] + c[0]) / 3f - cx) + nz * ((a[2] + b[2] + c[2]) / 3f - cz)
    val f = (if (out < 0f) -1f else 1f) / len
    Props.quad(vb, a, b, c, d, floatArrayOf(nx * f, ny * f, nz * f), col)
}

/**
 * Kirchturm: Sockel, Schaft mit Gurtgesimsen und Ecklisenen, Schallöffnungen mit Lamellen, Schlitzfenster,
 * Uhr auf allen vier Seiten; je Kirche Knickhelm (achtseitig), Rhombenhelm mit vier Giebeln oder welsche Haube
 * mit Laterne; Schiefer oder Kupferpatina; vergoldete Kugel mit Kreuz oder Wetterhahn. Höchstens rund 450 Dreiecke.
 */
internal fun Land.steeple(vb: VB, x: Float, z: Float, ux: Float, uz: Float, s: Float, y0: Float, h: Float, hs: Float) {
    val wall = STEEPLE_WALL[(hs * 7).toInt() % STEEPLE_WALL.size]
    // Backstein bekommt Sandsteingliederung, Sandstein/Putz eine dunklere
    val trim = if (wall[0] > wall[1] * 1.3f) floatArrayOf(0.77f, 0.71f, 0.58f) else floatArrayOf(wall[0] * 0.84f, wall[1] * 0.84f, wall[2] * 0.84f)
    val hr = Noise.hash(x, z, 65)
    val kind = if (hr < 0.45f) 0 else if (hr < 0.75f) 1 else 2
    val roof = if (Noise.hash(x, z, 62) < (if (kind == 2) 0.6f else 0.25f)) floatArrayOf(0.36f, 0.55f, 0.47f) else floatArrayOf(0.24f, 0.25f, 0.29f)
    val yb = y0 + h * (if (kind == 0) 0.54f else 0.62f) // Traufe
    val hh = yb - y0
    val ya = max(y0 + h - 2.2f, yb + 1f) // Helmspitze, darüber Kugel und Kreuz
    // Sockel, Schaft, zwei Gurtgesimse, Traufgesims (deckt den Schaft oben ab)
    val yp = y0 + min(2.4f, hh * 0.2f)
    Props.block(vb, x, z, ux, uz, y0, yp, s * 1.07f, s * 1.07f, trim)
    Props.block(vb, x, z, ux, uz, y0, yb, s, s, wall, top = null)
    val yc2 = y0 + hh * 0.68f
    Props.block(vb, x, z, ux, uz, y0 + hh * 0.36f, y0 + hh * 0.36f + 0.3f, s * 1.045f, s * 1.045f, trim)
    Props.block(vb, x, z, ux, uz, yc2, yc2 + 0.3f, s * 1.045f, s * 1.045f, trim)
    Props.block(vb, x, z, ux, uz, yb - 0.45f, yb, s * 1.09f, s * 1.09f, trim)
    // Ecklisenen
    val p = s * 0.13f; val pc = s - p + 0.1f
    for (k in 0 until 4) {
        val a = if (k % 2 == 0) pc else -pc; val c = if (k < 2) pc else -pc
        Props.block(vb, x + ux * a - uz * c, z + uz * a + ux * c, ux, uz, yp, yb - 0.45f, p, p, trim, top = null)
    }
    // Schallöffnungen (breite Türme: gekuppelt), Schlitzfenster, Uhr – auf allen vier Seiten
    val twin = s >= 3f
    val ow = if (twin) s * 0.19f else s * 0.3f
    val mids = if (twin) floatArrayOf(-s * 0.3f, s * 0.3f) else floatArrayOf(0f)
    val o0 = yc2 + 0.3f + (yb - yc2) * 0.14f; val oa = yb - 0.45f - (yb - yc2) * 0.1f // Sohlbank, Scheitel
    val o1 = max(oa - ow * 1.2f, o0 + 0.1f) // Kämpfer
    val om = o1 + (oa - o1) * 0.5f
    val louvre = floatArrayOf(0.31f, 0.29f, 0.26f)
    val rc = min(s * 0.4f, hh * 0.075f); val ycl = y0 + hh * 0.585f
    val white = Noise.hash(x, z, 66) < 0.5f
    val faceCol = if (white) floatArrayOf(0.90f, 0.89f, 0.84f) else floatArrayOf(0.10f, 0.11f, 0.17f)
    val handCol = if (white) CH_DARK else CH_GOLD
    val sh = min(1.5f, hh * 0.08f); val sw = max(0.18f, s * 0.06f)
    for (k in 0 until 4) {
        val nx = when (k) { 0 -> ux; 1 -> -uz; 2 -> -ux; else -> uz }
        val nz = when (k) { 0 -> uz; 1 -> ux; 2 -> -uz; else -> -ux }
        val n = floatArrayOf(nx, 0f, nz)
        // Punkt auf der Turmseite: a quer, y hoch, d vor der Wand
        fun fp(a: Float, y: Float, d: Float) = floatArrayOf(x + nx * (s + d) - nz * a, y, z + nz * (s + d) + nx * a)
        fun rect(a0: Float, a1: Float, ya0: Float, ya1: Float, d: Float, col: FloatArray) =
            Props.quad(vb, fp(a0, ya0, d), fp(a1, ya0, d), fp(a1, ya1, d), fp(a0, ya1, d), n, col)
        for (m in mids) {
            rect(m - ow, m + ow, o0, o1, 0.06f, CH_DARK)
            Props.quad(vb, fp(m - ow, o1, 0.06f), fp(m + ow, o1, 0.06f), fp(m + ow * 0.68f, om, 0.06f), fp(m - ow * 0.68f, om, 0.06f), n, CH_DARK)
            val top = fp(m, oa, 0.06f)
            Props.quad(vb, fp(m - ow * 0.68f, om, 0.06f), fp(m + ow * 0.68f, om, 0.06f), top, top, n, CH_DARK)
            for (j in 1..3) { val yl = o0 + (o1 - o0) * j / 4f; rect(m - ow, m + ow, yl, yl + (o1 - o0) * 0.1f, 0.1f, louvre) }
        }
        rect(-sw, sw, y0 + hh * 0.24f, y0 + hh * 0.24f + sh, 0.06f, CH_DARK)
        if (hh > 10f) rect(-sw, sw, y0 + hh * 0.42f, y0 + hh * 0.42f + sh, 0.06f, CH_DARK)
        // Zifferblatt mit Rand, Zeiger auf zehn nach zehn
        Props.disc(vb, fp(0f, ycl, 0.05f), nx, nz, rc * 1.14f, 10, handCol)
        Props.disc(vb, fp(0f, ycl, 0.09f), nx, nz, rc, 10, faceCol)
        for (j in 0..1) {
            val da = if (j == 0) -0.87f else 0.87f; val ln = rc * (if (j == 0) 0.55f else 0.85f); val wd = rc * 0.07f
            Props.quad(vb, fp(-0.5f * wd, ycl + da * wd, 0.13f), fp(0.5f * wd, ycl - da * wd, 0.13f),
                fp(da * ln + 0.5f * wd, ycl + 0.5f * ln - da * wd, 0.13f), fp(da * ln - 0.5f * wd, ycl + 0.5f * ln + da * wd, 0.13f), n, handCol)
        }
    }
    // Punkt im Turmgrundriss: a längs, c quer
    fun lp(a: Float, c: Float, y: Float) = floatArrayOf(x + ux * a - uz * c, y, z + uz * a + ux * c)
    val tip = floatArrayOf(x, ya, z)
    when (kind) {
        0 -> {
            // Knickhelm: achtseitige Pyramide, über den Ecken des Quadrats kleine Aufschieblinge
            val e = s * 1.08f; val r8 = e / 0.9239f
            for (i in 0 until 8) {
                val a0 = (i * 45f - 22.5f) * CH_RAD; val a1 = a0 + 45f * CH_RAD
                val p0 = lp(r8 * cos(a0), r8 * sin(a0), yb); val p1 = lp(r8 * cos(a1), r8 * sin(a1), yb)
                chFace(vb, x, z, p0, p1, tip, tip, roof)
                if (i % 2 == 1) {
                    val am = i * 45f * CH_RAD
                    val c = lp(e * 1.4142f * cos(am), e * 1.4142f * sin(am), yb)
                    val q = floatArrayOf((p0[0] + p1[0]) * 0.35f + x * 0.3f, yb + (ya - yb) * 0.3f, (p0[2] + p1[2]) * 0.35f + z * 0.3f)
                    chFace(vb, x, z, p0, c, q, q, roof); chFace(vb, x, z, c, p1, q, q, roof)
                }
            }
        }
        1 -> {
            // Rhombenhelm: vier Giebel, die Dachflächen laufen von den Ecken über die Giebelspitzen zur Spitze
            val yg = yb + min(s * 1.5f, (ya - yb) * 0.45f)
            for (k in 0 until 4) {
                val a = k * 90f * CH_RAD; val ca = cos(a); val sa = sin(a)
                val g0 = lp(s * ca, s * sa, yg); val g1 = lp(-s * sa, s * ca, yg)
                val c0 = lp(s * (ca + sa), s * (sa - ca), yb); val c1 = lp(s * (ca - sa), s * (sa + ca), yb)
                chFace(vb, x, z, c0, c1, g0, g0, wall)
                chFace(vb, x, z, c1, g0, tip, tip, roof); chFace(vb, x, z, c1, tip, g1, g1, roof)
            }
        }
        else -> {
            // Welsche Haube: geschweifter Fuß, offene Laterne, Zwiebel
            val d = ya - yb
            Props.block(vb, x, z, ux, uz, yb, yb + d * 0.14f, s * 1.08f, s * 0.92f, roof, top = null)
            Props.block(vb, x, z, ux, uz, yb + d * 0.14f, yb + d * 0.30f, s * 0.92f, s * 0.44f, roof)
            Props.cylinder(vb, x, z, yb + d * 0.30f, yb + d * 0.50f, s * 0.40f, s * 0.40f, 8, floatArrayOf(0.17f, 0.17f, 0.18f))
            Props.cylinder(vb, x, z, yb + d * 0.50f, yb + d * 0.60f, s * 0.46f, s * 0.58f, 8, roof)
            Props.cylinder(vb, x, z, yb + d * 0.60f, yb + d * 0.76f, s * 0.58f, s * 0.26f, 8, roof)
            Props.cylinder(vb, x, z, yb + d * 0.76f, ya, s * 0.26f, 0.06f, 8, roof)
        }
    }
    // Kugel, darüber Kreuz oder Wetterhahn
    val ob = (s * 0.11f).coerceIn(0.25f, 0.42f); val yt = ya + 2.2f
    Props.cylinder(vb, x, z, ya - 0.15f, ya + ob, 0.07f, ob, 6, CH_GOLD)
    Props.cylinder(vb, x, z, ya + ob, ya + 2f * ob, ob, 0.07f, 6, CH_GOLD)
    if (Noise.hash(x, z, 67) < 0.55f) {
        Props.beam(vb, floatArrayOf(x, ya + 2f * ob, z), floatArrayOf(x, yt, z), 0.12f, CH_GOLD)
        Props.beam(vb, floatArrayOf(x - uz * 0.45f, yt - 0.6f, z + ux * 0.45f), floatArrayOf(x + uz * 0.45f, yt - 0.6f, z - ux * 0.45f), 0.1f, CH_GOLD)
    } else {
        Props.beam(vb, floatArrayOf(x, ya + 2f * ob, z), floatArrayOf(x, yt - 0.5f, z), 0.08f, CH_GOLD)
        val n = floatArrayOf(-uz, 0f, ux)
        val head = lp(0.44f, 0f, yt - 0.02f); val tail = lp(-0.62f, 0f, yt - 0.05f)
        Props.quad(vb, lp(-0.3f, 0f, yt - 0.5f), lp(0.38f, 0f, yt - 0.5f), head, head, n, CH_GOLD)
        Props.quad(vb, lp(-0.3f, 0f, yt - 0.5f), lp(-0.05f, 0f, yt - 0.5f), tail, tail, n, CH_GOLD)
    }
}

/** Kirchenschiff: hohe Spitzbogenfenster mit Gewände an beiden Längsseiten, dazwischen Strebepfeiler (höchstens 200 Dreiecke) */
internal fun churchNave(vb: VB, b: Buildings.B, y0: Float, g: Float, ye: Float, wc: FloatArray) {
    if (b.eave < 2.5f || b.hl < 3f) return
    val vx = -b.uz; val vz = b.ux; val l = b.hl; val w = b.hw
    val n = ((2f * l - 2f) / 4f).toInt().coerceIn(1, 5); val bay = (2f * l - 2f) / n
    val hw = min(0.9f, min(bay * 0.2f, b.eave * 0.2f))
    val yA = ye - 0.5f - b.eave * 0.04f; val yS = yA - hw * 1.6f; val y1 = g + b.eave * 0.3f // Scheitel, Kämpfer, Sohlbank
    val yM = yS + (yA - yS) * 0.5f
    val stone = if (wc[0] > wc[1] * 1.3f) floatArrayOf(0.77f, 0.71f, 0.58f) else floatArrayOf(wc[0] * 0.8f, wc[1] * 0.8f, wc[2] * 0.8f)
    val pier = floatArrayOf(wc[0] * 0.9f, wc[1] * 0.9f, wc[2] * 0.9f)
    val glass = floatArrayOf(0.12f, 0.14f, 0.20f)
    for (sd in floatArrayOf(-1f, 1f)) {
        val nrm = floatArrayOf(vx * sd, 0f, vz * sd)
        fun sp(u: Float, y: Float, d: Float) = floatArrayOf(b.x + b.ux * u + vx * sd * (w + d), y, b.z + b.uz * u + vz * sd * (w + d))
        for (i in 0..n) {
            val ub = -l + 1f + bay * i
            Props.block(vb, b.x + b.ux * ub + vx * sd * (w + 0.2f), b.z + b.uz * ub + vz * sd * (w + 0.2f), b.ux, b.uz, y0, g + b.eave * 0.8f, 0.4f, 0.22f, pier)
            if (i == n) break
            val u = ub + bay * 0.5f; val f = hw + 0.14f
            // Gewände (5 cm vor der Wand), darauf das Glas
            val ft = sp(u, yA + 0.3f, 0.05f); val gt = sp(u, yA, 0.09f)
            Props.quad(vb, sp(u - f, y1 - 0.14f, 0.05f), sp(u + f, y1 - 0.14f, 0.05f), sp(u + f, yS, 0.05f), sp(u - f, yS, 0.05f), nrm, stone)
            Props.quad(vb, sp(u - f, yS, 0.05f), sp(u + f, yS, 0.05f), ft, ft, nrm, stone)
            Props.quad(vb, sp(u - hw, y1, 0.09f), sp(u + hw, y1, 0.09f), sp(u + hw, yS, 0.09f), sp(u - hw, yS, 0.09f), nrm, glass)
            Props.quad(vb, sp(u - hw, yS, 0.09f), sp(u + hw, yS, 0.09f), sp(u + hw * 0.6f, yM, 0.09f), sp(u - hw * 0.6f, yM, 0.09f), nrm, glass)
            Props.quad(vb, sp(u - hw * 0.6f, yM, 0.09f), sp(u + hw * 0.6f, yM, 0.09f), gt, gt, nrm, glass)
        }
    }
}

/** Kirchen ohne eigens kartierten Turm bekommen einen an einer Schmalseite; je Ort nur die größte */
internal fun Land.churches(bld: Buildings, towers: List<Features.Tower>) {
    val chosen = ArrayList<Buildings.B>()
    for (b in bld.list.filter { it.spire > 0f }.sortedByDescending { it.hl * it.hw }) {
        fun near(x: Float, z: Float) = (x - b.x) * (x - b.x) + (z - b.z) * (z - b.z) < 60f * 60f
        if (towers.any { (it.kind == Features.BELL_TOWER || it.kind == Features.TOWER) && near(it.x, it.z) }) continue
        if (chosen.any { near(it.x, it.z) }) continue
        chosen.add(b)
        val s = (b.hw * 0.72f).coerceIn(2.2f, 4.8f)
        val sg = if (Noise.hash(b.x, b.z, 63) < 0.5f) -1f else 1f
        val x = b.x + b.ux * (b.hl - s * 0.7f) * sg; val z = b.z + b.uz * (b.hl - s * 0.7f) * sg
        prop(x, z) { vb, tm ->
            // überdeckt die Strecke: weglassen (wie beim Haus)
            height(x, z, idx, tm)
            if (tm[1] >= idx.half(tm[4].toInt()) + s + 1f) steeple(vb, x, z, b.ux, b.uz, s, ground(x, z, s, tm) - 0.5f, b.spire, Noise.hash(b.x, b.z, 64))
        }
    }
}

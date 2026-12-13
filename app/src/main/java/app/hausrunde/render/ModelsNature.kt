package app.hausrunde.render

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// Modelle: Bäume (Höhe 1, per Instanz skaliert). Kronen als eine einzige sichtbare Hülle ohne innere Flächen:
// Fichte aus sternförmigen, hängenden Astquirlen, Laubbaum aus einer Hülle mit unregelmäßigen Laubballen.
// Weiche Normalen „aus der Krone heraus“ und eingebackene Verschattung (innen/unten dunkler, Triebspitzen
// heller und wärmer), Material Laub. lod 0: nah, lod 1: fern, lod 2: sehr fern – gleiche Umrisse und Farben.

private val BARK = floatArrayOf(0.36f, 0.27f, 0.19f)
private const val TAU = (2 * PI).toFloat()

/** Fichte. Dreiecke: lod 0 = 92, lod 1 = 19, lod 2 = 5. */
fun Models.conifer(lod: Int): VB {
    val vb = VB(if (lod == 0) 320 else 64)
    if (lod == 0) {
        trunk(vb, 0.034f, 0.02f, 0f, 0.4f, 4)
        val branches = intArrayOf(7, 7, 7, 6, 6, 5, 4)
        val n = branches.size
        for (i in 0 until n) {
            val f = i / (n - 1f)
            val yw = 0.19f + 0.109f * i
            // unterster Quirl etwas kürzer, oben läuft die Krone spitz aus
            val r = (0.055f + 0.235f * (1f - f).pow(0.9f)) * (if (i == 0) 0.93f else 1f)
            val k = 0.93f + 0.14f * rnd(i * 5 + 2)
            val col = floatArrayOf((0.115f + 0.03f * f) * k, (0.295f + 0.06f * f) * k, (0.155f + 0.02f * f) * k)
            whorl(vb, i + 1, yw, minOf(1f, yw + 0.18f), r, branches[i], true, 0.4f, 0.02f + 0.045f * (1f - f), f, col)
        }
    } else if (lod == 1) {
        trunk(vb, 0.034f, 0f, 0f, 0.3f, 3)
        whorl(vb, 11, 0.2f, 0.68f, 0.275f, 5, true, 0.62f, 0.04f, 0.45f, floatArrayOf(0.125f, 0.315f, 0.16f))
        whorl(vb, 12, 0.56f, 1f, 0.165f, 3, true, 0.62f, 0.03f, 0.9f, floatArrayOf(0.135f, 0.335f, 0.17f))
    } else {
        // sehr fern: nur ein schiefer Kegel ohne Stamm
        whorl(vb, 21, 0.13f, 1f, 0.27f, 5, false, 1f, 0.03f, 0.6f, floatArrayOf(0.115f, 0.29f, 0.15f))
    }
    return vb
}

/** Laubbaum (Buche/Eiche, auch Büsche und Obstbäume). Dreiecke: lod 0 = höchstens 250, lod 1 = 28, lod 2 = 9. */
fun Models.broadleaf(lod: Int): VB {
    val vb = VB(if (lod == 0) 768 else 128)
    val col = floatArrayOf(0.24f, 0.46f, 0.17f)
    if (lod == 0) {
        trunk(vb, 0.05f, 0.022f, 0f, 0.56f, 5)
        // Starkäste vom Stamm in die unteren Laubballen
        limb(vb, 0.40f, 0.16f, 0.60f, -0.10f, 0.024f)
        limb(vb, 0.44f, -0.15f, 0.60f, 0.07f, 0.022f)
        limb(vb, 0.36f, 0.05f, 0.58f, 0.17f, 0.024f)
        limb(vb, 0.45f, -0.08f, 0.64f, -0.17f, 0.022f)
        crown(vb, 10, 12, 0, col)
    } else if (lod == 1) {
        trunk(vb, 0.045f, 0f, 0f, 0.56f, 3)
        crown(vb, 3, 5, 1, col)
    } else {
        // sehr fern: nur eine grobe Krone ohne Stamm
        crown(vb, 2, 3, 2, col)
    }
    return vb
}

/** Fester Pseudozufall 0..1 – die Modelle sehen bei jedem Start gleich aus. */
private fun rnd(i: Int): Float {
    val s = sin(i * 12.9898f + 4.1f) * 43758.547f
    return s - floor(s)
}

/** Laubdreieck aus Punkten [x, y, z, nx, ny, nz, Helligkeit, Wärme]; Wärme verschiebt Grün nach Gelbgrün. */
private fun ft(vb: VB, a: FloatArray, b: FloatArray, c: FloatArray, col: FloatArray) {
    for (v in arrayOf(a, b, c)) {
        val l = sqrt(v[3] * v[3] + v[4] * v[4] + v[5] * v[5]).coerceAtLeast(1e-5f)
        val s = v[6]; val w = v[7]
        vb.put(v[0], v[1], v[2], v[3] / l, v[4] / l, v[5] / l,
            col[0] * s * (1f + w), col[1] * s * (1f + w * 0.4f), col[2] * s * (1f - w), Gl.MAT_FOLIAGE)
    }
}

/** Stamm mit weichen Normalen, unten dunkler; r1 = 0 ergibt eine Spitze (halb so viele Dreiecke). */
private fun trunk(vb: VB, r0: Float, r1: Float, y0: Float, y1: Float, n: Int) {
    fun pt(a: Float, r: Float, y: Float, sh: Float) =
        vb.put(sin(a) * r, y, cos(a) * r, sin(a), 0.12f, cos(a), BARK[0] * sh, BARK[1] * sh, BARK[2] * sh)
    for (k in 0 until n) {
        val a0 = TAU * k / n; val a1 = TAU * (k + 1) / n
        pt(a0, r0, y0, 0.8f); pt(a1, r0, y0, 0.8f); pt(a0, r1, y1, 1.05f)
        if (r1 <= 0f) continue
        pt(a1, r0, y0, 0.8f); pt(a1, r1, y1, 1.05f); pt(a0, r1, y1, 1.05f)
    }
}

/** Starkast: dreiseitige Spitze vom Stamm (Höhe y0) zum Punkt e in der Krone. */
private fun limb(vb: VB, y0: Float, ex: Float, ey: Float, ez: Float, r: Float) {
    val tip = floatArrayOf(ex, ey, ez)
    val q = Array(3) { k -> floatArrayOf(sin(TAU * k / 3) * r, y0, cos(TAU * k / 3) * r) }
    for (k in 0 until 3) vb.tri(q[k], q[(k + 1) % 3], tip, BARK[0] * 0.9f, BARK[1] * 0.9f, BARK[2] * 0.9f)
}

/**
 * Astquirl der Fichte: Fächer von der Stammachse (Höhe ya) zu einem Sternrand um die Höhe yw. Astspitzen sind
 * unregelmäßig lang, hängen durch und sind hell; die Buchten dazwischen liegen nah am Stamm und sind dunkel.
 * Ohne [star] nur Spitzen (ferner Kegel). Keine Unterseite – von unten sieht man in den Quirl hinein.
 */
private fun whorl(vb: VB, seed: Int, yw: Float, ya: Float, r: Float, nb: Int, star: Boolean, notch: Float,
                  droop: Float, f: Float, col: FloatArray) {
    val m = if (star) nb * 2 else nb
    val twist = rnd(seed * 7 + 1) * TAU
    val rim = Array(m) { k ->
        val tip = !star || k % 2 == 0
        val h = seed * 37 + k
        val a = twist + TAU * (k + (rnd(h) - 0.5f) * 0.5f) / m
        val rr = if (tip) r * (0.74f + 0.34f * rnd(h + 50)) else r * (notch + 0.16f * rnd(h + 50))
        val y = if (tip) yw - droop * (0.5f + rnd(h + 90)) else yw + droop * 0.6f
        val s = if (tip) 1f + 0.2f * rnd(h + 130) else 0.52f + 0.12f * rnd(h + 130)
        floatArrayOf(sin(a) * rr, y, cos(a) * rr, sin(a), if (tip) 0.55f else 0.25f, cos(a), s, if (tip) 0.1f else -0.03f)
    }
    for (k in 0 until m) {
        val p0 = rim[k]; val p1 = rim[(k + 1) % m]
        // Ansatz am Stamm: Normale zur Fächermitte, nach oben geneigt; unten im Baum dunkler
        val ap = floatArrayOf(0f, ya, 0f, (p0[3] + p1[3]) * 0.5f, 0.9f, (p0[5] + p1[5]) * 0.5f, 0.66f + 0.36f * f, 0f)
        ft(vb, p0, p1, ap, col)
    }
}

// Laubballen der Krone: Richtung (x, y, z) und Größe. Unregelmäßig verteilt → unsymmetrischer Umriss.
private val LOBES = floatArrayOf(
    0.15f, 1f, 0.1f, 1f,
    0.9f, 0.25f, 0.3f, 0.95f,
    -0.8f, 0.35f, -0.45f, 0.85f,
    0.1f, 0.15f, -1f, 0.9f,
    -0.35f, 0.1f, 0.95f, 1f,
    0.6f, 0.75f, -0.55f, 0.7f,
    -0.65f, 0.7f, 0.4f, 0.75f,
    0.75f, -0.45f, -0.5f, 0.8f,
    -0.7f, -0.5f, 0.3f, 0.85f,
    0.2f, -0.5f, 0.85f, 0.7f,
)

/**
 * Punkt der Kronenhülle in Richtung (t von oben, phi um die Achse). Der Abstand von der Kronenmitte folgt dem
 * stärksten Laubballen; in den Furchen dazwischen liegt die Hülle tiefer und ist dunkel. Die Normale kippt
 * vom Ballen weg, so wirkt jeder Ballen rund. Je Ballen eigene Helligkeit und Farbwärme.
 */
private fun crownPt(t: Float, phi: Float, h: Int, lod: Int, tip: Boolean): FloatArray {
    val dx = sin(t) * sin(phi); val dy = cos(t); val dz = sin(t) * cos(phi)
    var w = 0f; var kb = -1
    var lx = 0f; var ly = 0f; var lz = 0f
    for (k in 0 until LOBES.size / 4) {
        val ax = LOBES[k * 4]; val ay = LOBES[k * 4 + 1]; val az = LOBES[k * 4 + 2]
        val ll = sqrt(ax * ax + ay * ay + az * az)
        val s = (((dx * ax + dy * ay + dz * az) / ll - 0.7f) / 0.3f).coerceIn(0f, 1f)
        val v = LOBES[k * 4 + 3] * (1f - (1f - s) * (1f - s))
        if (v > w) { w = v; kb = k; lx = ax / ll; ly = ay / ll; lz = az / ll }
    }
    val tilt = if (kb >= 0) 0.9f else 0f
    // ferne Stufen: Furchen flacher, Büschel stumpfer und etwas größer, damit die grobe Hülle gleich groß wirkt
    val soft = if (lod > 0) 0.6f else 1f
    if (lod > 0) w = 0.4f + 0.6f * w
    var r = 0.14f + 0.1f * w + (rnd(h) - 0.5f) * 0.03f + (if (lod > 0) 0.03f else 0f)
    // Büschelspitze: ragt unregelmäßig weit aus der Hülle, die Nachbarpunkte bleiben als dunkle Kerben zurück
    if (tip) r += (0.07f + 0.05f * rnd(h + 300)) * soft
    r = (r * (1f + 0.05f * lod)).coerceAtMost(0.34f)
    // am unteren Rand hängen die Spitzen durch
    val y = 0.66f + dy * r * (if (dy < 0f) 0.9f else 1f) - (if (tip && dy < -0.2f) 0.03f else 0f)
    val up = ((y - 0.45f) / 0.5f).coerceIn(0f, 1f)
    val clump = 1f + ((if (tip) 1.32f + 0.2f * (rnd(h + 500) - 0.5f) else 0.74f) - 1f) * soft
    val shade = (0.5f + 0.28f * up + 0.2f * w) * clump * (1f + (rnd(kb * 7 + 30) - 0.5f) * 0.25f * w)
    val warm = (rnd(kb * 13 + 60) - 0.5f) * 0.3f * w + (if (tip) 0.12f else -0.05f)
    return floatArrayOf(dx * r, y, dz * r * 0.88f,
        dx + (dx - lx) * tilt, dy + (dy - ly) * tilt + (if (tip) 0.3f else 0.1f), dz + (dz - lz) * tilt, shade, warm)
}

/**
 * Kronenhülle aus versetzten Ringen, unten offen (dort sitzen Stamm und Starkäste). Jeder dritte Punkt des
 * Dreiecksgitters ist eine Büschelspitze, die übrigen Kerben → viele kleine spitze Laubbüschel. Der untere Rand
 * reicht auf einer Seite tiefer und ist ausgefranst; nah fehlen einzelne Büschel ganz (Lücken, durch die man
 * Äste sieht). Höchstens lon·(2·lat − 1) Dreiecke.
 */
private fun crown(vb: VB, lat: Int, lon: Int, lod: Int, col: FloatArray) {
    fun tip(i: Int, j: Int) = i == 0 || (j + 2 * i) % 3 == 0
    fun gone(i: Int, j: Int) = lod == 0 && i in 3 until lat && tip(i, j) && rnd(i * 31 + j + 400) < 0.12f
    val g = Array(lat + 1) { i ->
        Array(lon) { j ->
            val h = if (i == 0) 0 else i * 31 + j
            val phi = TAU * (j + 0.5f * i + (rnd(h + 200) - 0.5f) * 0.3f) / lon
            val tmax = PI.toFloat() * (0.72f + 0.14f * sin(phi + 1f))
            crownPt(tmax * (i.toFloat() / lat).pow(0.9f), phi, h, lod, tip(i, j))
        }
    }
    for (i in 0 until lat) for (j in 0 until lon) {
        val j1 = (j + 1) % lon
        val a = g[i][j]; val b = g[i + 1][j]; val c = g[i + 1][j1]; val d = g[i][j1]
        val gb = gone(i + 1, j); val gd = gone(i, j1)
        if (i > 0 && !gone(i, j) && !gb && !gd) ft(vb, a, b, d, col)
        // unterste Reihe: zwischen zwei Kerben bleibt eine Scharte offen
        val notch = lod == 0 && i == lat - 1 && !tip(i + 1, j) && !tip(i + 1, j1)
        if (!gb && !gd && !gone(i + 1, j1) && !notch) ft(vb, b, c, d, col)
    }
}

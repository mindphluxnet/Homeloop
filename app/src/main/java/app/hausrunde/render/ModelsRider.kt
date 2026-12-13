package app.hausrunde.render

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

// Modelle: Fahrer (Oberkörper starr, Beine je Bild)

/** Oberkörper, Becken, Kopf mit Helm, Arme – wird um [HIP] geschaukelt. */
fun Models.upper(): VB {
    val vb = VB(4096)
    val p = Path(16)
    // Rumpf vom Gesäß bis zum Kragen: Becken breit, Taille, breite Schultern, runder Rücken.
    // Weißer Rückenstreifen = Felder 3 und 4 des Umfangs (Rückenmitte), weißer Trikotsaum
    p.mask = (1 shl 3) or (1 shl 4)
    p.add(0f, 0.880f, -0.285f, 0.05f, 0.03f, SHORTS).add(0f, 0.895f, -0.265f, 0.145f, 0.085f, SHORTS)
        .add(0f, 0.945f, -0.205f, 0.175f, 0.115f, SHORTS).add(0f, 1.000f, -0.135f, 0.168f, 0.112f, JERSEY2)
        .add(0f, 1.022f, -0.107f, 0.162f, 0.108f, JERSEY, JERSEY2).add(0f, 1.100f, -0.028f, 0.152f, 0.104f, JERSEY, JERSEY2)
        .add(0f, 1.192f, 0.068f, 0.166f, 0.112f, JERSEY, JERSEY2).add(0f, 1.255f, 0.165f, 0.186f, 0.112f, JERSEY, JERSEY2)
        .add(0f, 1.283f, 0.243f, 0.188f, 0.098f, JERSEY, JERSEY2).add(0f, 1.305f, 0.295f, 0.125f, 0.075f, JERSEY, JERSEY2)
        .add(0f, 1.318f, 0.325f, 0.062f, 0.058f, JERSEY2).add(0f, 1.33f, 0.345f, 0.05f, 0.05f, JERSEY2)
    loft(vb, p, 16)
    tube(vb, 0f, 1.30f, 0.30f, 0f, 1.39f, 0.365f, 0.052f, 0.046f, 8, SKIN)                 // Hals
    ball(vb, 0f, 1.43f, 0.385f, 0f, 0.98f, 0.2f, 0.11f, 0.078f, 0.095f, 6, 10, SKIN)       // Kopf
    box(vb, 0f, 1.415f, 0.485f, 0.02f, 0.035f, 0.02f, 0f, SKIN)                            // Nase
    box(vb, 0f, 1.442f, 0.475f, 0.15f, 0.036f, 0.03f, 0f, DARK)                            // Brille
    for (i in 0..1) {
        val s = if (i == 0) 1f else -1f
        box(vb, s * 0.079f, 1.425f, 0.375f, 0.016f, 0.045f, 0.03f, 0f, SKIN)               // Ohr
        box(vb, s * 0.082f, 1.445f, 0.435f, 0.008f, 0.012f, 0.07f, 0f, DARK)               // Brillenbügel
    }
    // Helm: obere Halbschale eines Ellipsoids längs z, dunkle Lüftungsschlitze, rote Spitze hinten
    p.clear(); p.k1 = 10; p.mask = (1 shl 1) or (1 shl 3) or (1 shl 6) or (1 shl 8)
    for (j in 0..6) {
        val f = Math.PI.toFloat() * j / 6; val c = -cos(f); val sc = max(sin(f), 0.03f)
        p.add(0f, 1.468f - c * 0.004f, 0.375f + c * 0.145f, 0.104f * sc, 0.096f * sc,
            if (j == 0) JERSEY else JERSEY2, if (j in 1..4) DARK else null)
    }
    loft(vb, p, 20)
    // Arme: Schulter – kurzer Ärmel mit weißem Bund – Ellbogen – Unterarm – Handschuh auf dem Bremsgriff
    for (i in 0..1) {
        val s = if (i == 0) 1f else -1f
        loft(vb, p.clear().add(s * 0.150f, 1.288f, 0.228f, 0.03f, 0.03f, JERSEY).add(s * 0.172f, 1.262f, 0.238f, 0.054f, 0.056f, JERSEY)
            .add(s * 0.185f, 1.19f, 0.275f, 0.048f, 0.05f, JERSEY).add(s * 0.192f, 1.14f, 0.303f, 0.045f, 0.046f, JERSEY2)
            .add(s * 0.194f, 1.125f, 0.312f, 0.041f, 0.042f, SKIN).add(s * 0.2f, 1.04f, 0.36f, 0.036f, 0.038f, SKIN)
            .add(s * 0.2f, 0.98f, 0.412f, 0.037f, 0.038f, SKIN).add(s * 0.2f, 0.915f, 0.482f, 0.027f, 0.028f, SKIN)
            .add(s * 0.2f, 0.905f, 0.493f, 0.03f, 0.03f, DARK).add(s * 0.2f, 0.89f, 0.523f, 0.04f, 0.026f, DARK)
            .add(s * 0.2f, 0.876f, 0.558f, 0.03f, 0.02f, DARK).add(s * 0.2f, 0.868f, 0.578f, 0.01f, 0.008f, DARK), 8)
    }
    return vb
}

private val LP = Path(16)
private val HJ = FloatArray(3)
private val AN = FloatArray(3)

/** Ring auf der Strecke a→b bei Anteil f, um off nach hinten (Wade) versetzt. */
private fun lr(p: Path, a: FloatArray, b: FloatArray, f: Float, rx: Float, ry: Float, off: Float, c: FloatArray) {
    val dy = b[1] - a[1]; val dz = b[2] - a[2]; val l = sqrt(dy * dy + dz * dz).coerceAtLeast(1e-4f)
    p.add(a[0] + (b[0] - a[0]) * f, a[1] + dy * f - dz / l * off, a[2] + dz * f + dy / l * off, rx, ry, c)
}

/** Kurbeln, Kettenblattstern, Pedale, Schuhe und Beine für Kurbelwinkel [theta] (rad, 0 = rechtes Pedal oben). */
fun Models.legs(vb: VB, theta: Float) {
    val c0 = cos(theta); val s0 = sin(theta)
    val p = LP
    val by = BB[1]; val bz = BB[2]
    val t5 = tab(5)                                    // Stern des Kettenblatts, dreht mit
    for (j in 0 until 5) {
        val c = c0 * t5[2 * j] - s0 * t5[2 * j + 1]; val s = s0 * t5[2 * j] + c0 * t5[2 * j + 1]
        loft(vb, p.clear().add(0.068f, by + c * 0.02f, bz + s * 0.02f, 0.004f, 0.014f, METAL)
            .add(0.068f, by + c * 0.084f, bz + s * 0.084f, 0.004f, 0.009f, METAL), 4)
    }
    for (side in 0..1) {
        val s = if (side == 0) 1f else -1f
        val ca = c0 * s; val sa = s0 * s               // Winkel theta + side · π
        val py = by + ca * CRANK; val pz = bz + sa * CRANK
        val fx = 0.125f * s
        loft(vb, p.clear().add(0.08f * s, by, bz, 0.008f, 0.017f, METAL).add(0.084f * s, py, pz, 0.007f, 0.012f, METAL), 6, true, true) // Kurbel
        loft(vb, p.clear().add(0.088f * s, py, pz, 0.009f, 0.04f, DARK).add(0.165f * s, py, pz, 0.009f, 0.04f, DARK), 4, true, true)   // Pedal
        with(Gl.MAT_REFLECT) {                         // Pedalreflektoren nach hinten und vorn
            flat(vb, fx - 0.03f, py - 0.032f, pz - 0.046f, 0f, 0.02f, 0f, 0.06f, 0f, 0f, REFL_Y)
            flat(vb, fx - 0.03f, py - 0.032f, pz + 0.046f, 0.06f, 0f, 0f, 0f, 0.02f, 0f, REFL_Y)
        }
        // Schuh: Ferse wippt mit, dunkle Sohle (Felder 5 und 6 = unten)
        val hy = py + 0.047f + 0.015f * ca
        p.clear(); p.mask = (1 shl 5) or (1 shl 6)
        p.add(fx, hy, pz - 0.14f, 0.012f, 0.014f, JERSEY2, DARK).add(fx, hy, pz - 0.122f, 0.03f, 0.034f, JERSEY2, DARK)
            .add(fx, py + 0.044f + 0.007f * ca, pz - 0.06f, 0.036f, 0.04f, JERSEY2, DARK).add(fx, py + 0.036f, pz + 0.03f, 0.044f, 0.026f, JERSEY2, DARK)
            .add(fx, py + 0.026f, pz + 0.09f, 0.036f, 0.018f, JERSEY2, DARK).add(fx, py + 0.022f, pz + 0.116f, 0.012f, 0.008f, JERSEY2, DARK)
        loft(vb, p, 8)
        // Bein: Oberschenkel beginnt im Becken (gleiche Farbe, nahtlos), Hosenbund, Knie, Wade, Socke
        HJ[0] = 0.09f * s; HJ[1] = HIP[1]; HJ[2] = HIP[2]
        AN[0] = fx; AN[1] = py + 0.08f; AN[2] = pz - 0.06f
        val kn = knee(HJ, AN)
        p.clear()
        lr(p, HJ, kn, -0.08f, 0.05f, 0.055f, 0f, SHORTS)
        lr(p, HJ, kn, 0f, 0.082f, 0.09f, 0f, SHORTS)
        lr(p, HJ, kn, 0.3f, 0.076f, 0.084f, 0f, SHORTS)
        lr(p, HJ, kn, 0.62f, 0.064f, 0.07f, 0f, SHORTS)
        lr(p, HJ, kn, 0.70f, 0.059f, 0.064f, 0f, JERSEY2)
        lr(p, HJ, kn, 0.75f, 0.056f, 0.06f, 0f, SKIN)
        lr(p, HJ, kn, 0.92f, 0.05f, 0.054f, 0f, SKIN)
        lr(p, HJ, kn, 1f, 0.049f, 0.055f, 0f, SKIN)
        lr(p, kn, AN, 0.12f, 0.046f, 0.05f, 0.004f, SKIN)
        lr(p, kn, AN, 0.3f, 0.05f, 0.058f, 0.014f, SKIN)
        lr(p, kn, AN, 0.5f, 0.044f, 0.05f, 0.01f, SKIN)
        lr(p, kn, AN, 0.72f, 0.034f, 0.037f, 0.003f, SKIN)
        lr(p, kn, AN, 0.78f, 0.032f, 0.034f, 0f, JERSEY2)
        lr(p, kn, AN, 1f, 0.033f, 0.035f, 0f, JERSEY2)
        lr(p, kn, AN, 1.07f, 0.03f, 0.03f, 0f, JERSEY2)
        loft(vb, p, 10)
    }
}

/** Kniegelenk in der y/z-Ebene, Knie nach vorn. */
internal fun Models.knee(h: FloatArray, a: FloatArray): FloatArray {
    val dy = a[1] - h[1]; val dz = a[2] - h[2]
    var d = sqrt(dy * dy + dz * dz)
    d = d.coerceIn(0.05f, THIGH + SHIN - 0.001f)
    val l = (THIGH * THIGH - SHIN * SHIN + d * d) / (2 * d)
    val hh = sqrt(max(0f, THIGH * THIGH - l * l))
    val uy = dy / d; val uz = dz / d
    val py = h[1] + uy * l; val pz = h[2] + uz * l
    // senkrecht: (−uz, uy) bzw. (uz, −uy); nach vorn = größeres z
    val k1z = pz + uy * hh; val k2z = pz - uy * hh
    return if (k1z >= k2z) floatArrayOf((h[0] + a[0]) / 2, py - uz * hh, k1z)
    else floatArrayOf((h[0] + a[0]) / 2, py + uz * hh, k2z)
}

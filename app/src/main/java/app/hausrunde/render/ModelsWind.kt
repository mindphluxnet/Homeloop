package app.hausrunde.render

import kotlin.math.cos
import kotlin.math.sin

// Modelle: Windrad (Rotorradius 1, per Instanz skaliert; Nabe im Ursprung, Achse z)

private val TURBINE = floatArrayOf(0.90f, 0.91f, 0.92f)

/** Gondel hinter der Nabe */
fun Models.nacelle(): VB {
    val vb = VB(64)
    Props.beam(vb, floatArrayOf(0f, 0.005f, -0.17f), floatArrayOf(0f, 0.005f, 0.06f), 0.075f, TURBINE)
    return vb
}

/** Rotor: Nabe und drei Blätter in der x/y-Ebene (dreht um z) */
fun Models.rotor(): VB {
    val vb = VB(128)
    Props.beam(vb, floatArrayOf(0f, 0f, 0.05f), floatArrayOf(0f, 0f, 0.13f), 0.06f, TURBINE)
    val z = 0.09f
    val n = floatArrayOf(0f, 0f, 1f)
    for (k in 0 until 3) {
        val a = k * 2.0944f
        val dx = cos(a); val dy = sin(a); val px = -dy; val py = dx
        // Radius, Blatttiefe
        val st = floatArrayOf(0.04f, 0.06f, 0.25f, 0.075f, 1.0f, 0.016f)
        for (q in 0 until 2) {
            val r0 = st[q * 2]; val c0 = st[q * 2 + 1]; val r1 = st[q * 2 + 2]; val c1 = st[q * 2 + 3]
            Props.quad(vb,
                floatArrayOf(dx * r0 + px * c0 * 0.3f, dy * r0 + py * c0 * 0.3f, z), floatArrayOf(dx * r1 + px * c1 * 0.3f, dy * r1 + py * c1 * 0.3f, z),
                floatArrayOf(dx * r1 - px * c1 * 0.7f, dy * r1 - py * c1 * 0.7f, z), floatArrayOf(dx * r0 - px * c0 * 0.7f, dy * r0 - py * c0 * 0.7f, z),
                n, TURBINE)
        }
    }
    return vb
}

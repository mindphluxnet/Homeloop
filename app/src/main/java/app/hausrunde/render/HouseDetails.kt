package app.hausrunde.render

import app.hausrunde.geo.Buildings
import kotlin.math.floor
import kotlin.math.max

private val ZERO = FloatArray(8)

/**
 * Feinheiten am Haus mit Steildach (nicht an Hallen und Schuppen): dunkle Trauf- und Ortgangbretter geben dem
 * Dach eine Kante, manche Wohnhäuser bekommen ein Vordach über der Tür und Schleppgauben zur Strecke hin.
 * Alles liegt mindestens einige Zentimeter vor oder über den Flächen des Hauses (kein Flimmern).
 * Liefert true, wenn Gauben gesetzt wurden – der Schornstein gehört dann auf die andere Dachseite.
 */
internal fun houseDetails(vb: VB, b: Buildings.B, g: Float, ye: Float, yr: Float, rl: Float, hip: Boolean,
                          front: Float, dark: Int, wc: FloatArray, rc: FloatArray): Boolean {
    if (b.type == Buildings.INDUSTRY || b.type == Buildings.SMALL) return false
    val vx = -b.uz; val vz = b.ux
    fun pt(u: Float, v: Float, y: Float) = floatArrayOf(b.x + b.ux * u + vx * v, y, b.z + b.uz * u + vz * v)
    fun plain(p: Array<FloatArray>, c: FloatArray) = face(vb, p, ZERO, 0f, 0f, c)
    val l = b.hl; val w = b.hw
    val o = 0.5f // Dachüberstand wie in house
    val lo2 = l + o; val wo = w + o; val yb = ye - o * b.rise / w
    val t = 0.22f // Höhe der Bretter
    val ec = floatArrayOf(rc[0] * 0.55f + 0.03f, rc[1] * 0.55f + 0.03f, rc[2] * 0.55f + 0.03f)
    for (s in floatArrayOf(-1f, 1f)) {
        // Traufe (Rinne) an den Längsseiten
        plain(arrayOf(pt(-lo2, s * wo, yb - t), pt(lo2, s * wo, yb - t), pt(lo2, s * wo, yb), pt(-lo2, s * wo, yb)), ec)
        // Walm: Traufe auch an den Stirnseiten, sonst Ortgang entlang beider Dachschrägen
        if (hip) plain(arrayOf(pt(s * lo2, -wo, yb - t), pt(s * lo2, wo, yb - t), pt(s * lo2, wo, yb), pt(s * lo2, -wo, yb)), ec)
        else for (q in floatArrayOf(-1f, 1f))
            plain(arrayOf(pt(s * lo2, q * wo, yb - t), pt(s * lo2, 0f, yr - t), pt(s * lo2, 0f, yr), pt(s * lo2, q * wo, yb)), ec)
    }
    if (b.type != Buildings.HOUSE) return false
    // Vordach über der Haustür (Lage der Tür wie im Shader: mittlere Fensterachse der Vorderseite)
    if (b.eave > 2.9f && Noise.hash(b.x, b.z, 34) < 0.5f) {
        val n = max(1f, floor(2 * l / 3f + 0.5f)); val bw = 2 * l / n
        val ud = -front * ((floor(n * 0.5f) + 0.5f) * bw - l)
        val cc = if (dark != 0) floatArrayOf(0.24f, 0.24f, 0.26f) else rc
        plain(arrayOf(pt(ud - 0.85f, front * w, g + 2.5f), pt(ud + 0.85f, front * w, g + 2.5f),
            pt(ud + 0.85f, front * (w + 0.8f), g + 2.34f), pt(ud - 0.85f, front * (w + 0.8f), g + 2.34f)), cc)
    }
    // Schleppgauben: nur auf hohen, breiten Dächern und nur im Bereich des Firsts
    val lim = if (hip) rl else l
    if (b.rise < 3f || w < 3.2f || lim < 1.4f || Noise.hash(b.x, b.z, 35) > 0.22f) return false
    val vf = 0.7f * w; val hd = 1.3f; val hwD = 0.9f
    val bot = yr - vf / w * b.rise; val top = bot + hd; val yk = top + 0.25f
    val vk = vf - (hd + 0.25f) * w / b.rise // dort trifft das Gaubendach die Dachfläche
    val depth = vf - vk + 0.15f
    val us = if (lim >= 3.2f) floatArrayOf(-lim * 0.5f, lim * 0.5f) else floatArrayOf(0f)
    for (du in us) {
        val a = du - hwD; val e = du + hwD; val f = front
        // Stirn mit Fenster (Fassadenkoordinaten so gelegt, dass genau ein Fenster des Wohnhauses hineinfällt)
        face(vb, arrayOf(pt(a, f * vf, bot), pt(e, f * vf, bot), pt(e, f * vf, top), pt(a, f * vf, top)),
            floatArrayOf(0f, 0.75f, 1.8f, 0.75f, 1.8f, 2.45f, 0f, 2.45f), 1.8f, (9 + dark).toFloat(), wc)
        for (x in floatArrayOf(a, e)) plain(arrayOf(pt(x, f * vf, bot), pt(x, f * vf, top), pt(x, f * vk, yk)), wc)
        face(vb, arrayOf(pt(a - 0.12f, f * (vf + 0.15f), top - 0.03f), pt(e + 0.12f, f * (vf + 0.15f), top - 0.03f),
            pt(e + 0.12f, f * vk, yk), pt(a - 0.12f, f * vk, yk)),
            floatArrayOf(0f, 0f, 2.04f, 0f, 2.04f, depth, 0f, depth), 2.04f, 4f, rc)
    }
    return true
}

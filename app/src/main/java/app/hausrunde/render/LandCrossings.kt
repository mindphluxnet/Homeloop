package app.hausrunde.render

import app.hausrunde.geo.Crossing
import app.hausrunde.geo.Way
import app.hausrunde.render.Land.Companion.CROSSING_PANEL
import app.hausrunde.render.Land.Companion.LAMP_POLE
import app.hausrunde.render.Land.Companion.SIGN_RED
import app.hausrunde.render.Land.Companion.SIGN_WHITE
import app.hausrunde.render.Land.Companion.STEEL
import app.hausrunde.route.Route
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// Landschaft: Bahnübergänge

// ---------------- Bahnübergänge ----------------

/**
 * Wo ein Gleis die Strecke kreuzt (nicht auf Brücken): Schienen und Betonplatten über die Fahrbahn, davor in
 * beiden Fahrtrichtungen ein Andreaskreuz, mit Schranke bzw. Blinklicht, wenn der OSM-Knoten es angibt.
 * Mehrere Gleise dicht beieinander bilden einen Übergang.
 */
internal fun Land.levelCrossings(rails: List<Way>, nodes: List<Crossing>) {
    class Hit(val s: Float, val dx: Float, val dz: Float, val x: Float, val z: Float)
    val hits = ArrayList<Hit>()
    for (w in rails) {
        if (w.bridge) continue
        for (j in 0 until w.x.size - 1) {
            val ax = w.x[j]; val az = w.z[j]; val bx = w.x[j + 1]; val bz = w.z[j + 1]
            val ex = bx - ax; val ez = bz - az
            val len = sqrt(ex * ex + ez * ez)
            if (len < 1e-3f || idx.nearest((ax + bx) / 2, (az + bz) / 2) > len / 2 + 10f) continue
            val x0 = min(ax, bx); val x1 = maxOf(ax, bx); val z0 = min(az, bz); val z1 = maxOf(az, bz)
            for (i in 0 until route.n - 1) {
                if (!route.joined(i)) continue
                val px = route.x[i]; val pz = route.z[i]; val qx = route.x[i + 1]; val qz = route.z[i + 1]
                if (maxOf(px, qx) < x0 || min(px, qx) > x1 || maxOf(pz, qz) < z0 || min(pz, qz) > z1) continue
                val fx = qx - px; val fz = qz - pz
                val den = ex * fz - ez * fx
                if (kotlin.math.abs(den) < 1e-6f) continue
                val t = ((px - ax) * fz - (pz - az) * fx) / den   // auf dem Gleis
                val u = ((px - ax) * ez - (pz - az) * ex) / den   // auf der Strecke
                if (t < 0f || t > 1f || u < 0f || u > 1f) continue
                if (idx.bridge(i) || idx.bridge(i + 1)) continue
                hits.add(Hit(((i + u) * Route.STEP).toFloat(), ex / len, ez / len, ax + ex * t, az + ez * t))
            }
        }
    }
    hits.sortBy { it.s }
    var k = 0
    while (k < hits.size) {
        var e = k
        while (e + 1 < hits.size && hits[e + 1].s - hits[e].s < 15f) e++
        val group = hits.subList(k, e + 1).toList()
        k = e + 1
        val node = nodes.minByOrNull { n -> group.minOf { (it.x - n.x) * (it.x - n.x) + (it.z - n.z) * (it.z - n.z) } }
            ?.takeIf { n -> group.any { (it.x - n.x) * (it.x - n.x) + (it.z - n.z) * (it.z - n.z) < 25f * 25f } }
        val s0 = group.first().s; val s1 = group.last().s
        app.hausrunde.Hub.ble.log(String.format(java.util.Locale.GERMANY, "Bahnübergang bei %.2f km (%d Gleise%s%s)", s0 / 1000,
            group.size, if (node?.barrier == true) ", Schranke" else "", if (node?.light == true) ", Blinklicht" else ""))
        val p = route.at(s0.toDouble())
        prop(p.x, p.z) { vb, _ ->
            for (h in group) trackAcross(vb, h.s, h.dx, h.dz)
            // Andreaskreuz rechts vor dem Übergang, für die Gegenrichtung links dahinter
            for (dir in intArrayOf(1, -1)) {
                val q = route.at((if (dir > 0) s0 - 7f else s1 + 7f).toDouble())
                val fx = sin(q.heading) * dir; val fz = cos(q.heading) * dir
                val rx = -fz; val rz = fx
                val off = idx.half(q.index) + 1.1f
                val x = q.x + rx * off; val z = q.z + rz * off
                crossSign(vb, x, z, q.y, -fx, -fz, node?.light == true)
                if (node?.barrier == true) {
                    val bx = q.x + rx * (off + 0.9f) + fx * 2.5f; val bz = q.z + rz * (off + 0.9f) + fz * 2.5f
                    barrier(vb, bx, bz, q.y)
                }
            }
        }
    }
}

/** Ein Gleis quer über die Fahrbahn (Richtung (dx, dz)) an Streckenmeter s: Betonplatten und zwei Schienen */
internal fun Land.trackAcross(vb: VB, s: Float, dx: Float, dz: Float) {
    val p = route.at(s.toDouble())
    val fx = sin(p.heading); val fz = cos(p.heading)
    val sinA = kotlin.math.abs(dx * fz - dz * fx).coerceAtLeast(0.3f)
    val l = (idx.half(p.index) + 0.5f) / sinA
    val nx = -dz; val nz = dx
    // Punkt quer zum Gleis (o) und entlang (t): Höhe der Fahrbahn an seiner Stelle längs der Strecke
    fun pt(o: Float, t: Float, dy: Float): FloatArray {
        val x = p.x + nx * o + dx * t; val z = p.z + nz * o + dz * t
        val along = (x - p.x) * fx + (z - p.z) * fz
        return floatArrayOf(x, route.at((s + along).toDouble()).y + dy, z)
    }
    val up = floatArrayOf(0f, 1f, 0f)
    Props.quad(vb, pt(-1.1f, -l, 0.03f), pt(1.1f, -l, 0.03f), pt(1.1f, l, 0.03f), pt(-1.1f, l, 0.03f), up, CROSSING_PANEL)
    for (o in floatArrayOf(-0.72f, 0.72f))
        Props.quad(vb, pt(o - 0.04f, -l, 0.05f), pt(o + 0.04f, -l, 0.05f), pt(o + 0.04f, l, 0.05f), pt(o - 0.04f, l, 0.05f), up, STEEL)
}

/** Andreaskreuz am Mast (x, z), Vorderseite zeigt nach (nx, nz); mit Blinklicht darunter */
internal fun Land.crossSign(vb: VB, x: Float, z: Float, y0: Float, nx: Float, nz: Float, light: Boolean) {
    Props.beam(vb, floatArrayOf(x, y0 - 0.4f, z), floatArrayOf(x, y0 + 2.6f, z), 0.09f, LAMP_POLE)
    val ux = -nz; val uz = nx // waagrecht in der Schildebene
    val n = floatArrayOf(nx, 0f, nz)
    val cy = y0 + 2.15f
    val d = 0.7071f
    for ((k, diag) in floatArrayOf(1f, -1f).withIndex()) {
        val f = 0.08f + k * 0.01f // vor dem Mast, zweiter Balken etwas weiter vorn
        val cx = x + nx * f; val cz = z + nz * f
        // Richtung entlang des Balkens und quer dazu (in der Schildebene)
        val ax = ux * d; val ay = d * diag; val az = uz * d
        val px = -ux * d * diag; val py = d; val pz = -uz * d * diag
        val seg = 5; val half = 0.62f; val w = 0.085f
        for (q in 0 until seg) {
            val a = -half + 2 * half * q / seg; val b = -half + 2 * half * (q + 1) / seg
            fun c(t: Float, o: Float) = floatArrayOf(cx + ax * t + px * o, cy + ay * t + py * o, cz + az * t + pz * o)
            Props.quad(vb, c(a, -w), c(b, -w), c(b, w), c(a, w), n, if (q % 2 == 0) SIGN_RED else SIGN_WHITE, Gl.MAT_REFLECT)
        }
    }
    if (light) {
        val ly = y0 + 1.25f
        Props.block(vb, x + nx * 0.1f, z + nz * 0.1f, nx, nz, ly - 0.22f, ly + 0.22f, 0.2f, 0.2f, floatArrayOf(0.08f, 0.08f, 0.09f))
        Props.disc(vb, floatArrayOf(x + nx * 0.31f, ly, z + nz * 0.31f), nx, nz, 0.12f, 10, floatArrayOf(0.75f, 0.08f, 0.05f), mat = Gl.MAT_REFLECT)
    }
}

/** Halbschranke, Baum hochgeklappt (es kommt nie ein Zug) */
internal fun Land.barrier(vb: VB, x: Float, z: Float, y0: Float) {
    Props.block(vb, x, z, 1f, 0f, y0 - 0.3f, y0 + 1.1f, 0.22f, 0.2f, floatArrayOf(0.85f, 0.85f, 0.82f))
    val seg = 8
    for (q in 0 until seg) {
        val a = y0 + 1.0f + q * 0.55f; val b = a + 0.55f
        Props.beam(vb, floatArrayOf(x + 0.3f, a, z), floatArrayOf(x + 0.3f, b, z), 0.09f, if (q % 2 == 0) SIGN_RED else SIGN_WHITE, Gl.MAT_REFLECT)
    }
}

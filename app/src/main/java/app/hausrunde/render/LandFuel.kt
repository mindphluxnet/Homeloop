package app.hausrunde.render

import app.hausrunde.geo.Buildings
import app.hausrunde.geo.Features
import app.hausrunde.geo.Kind
import app.hausrunde.render.Land.Companion.ISLAND
import app.hausrunde.render.Land.Companion.LAMP_POLE
import app.hausrunde.render.Land.Companion.PRICE
import app.hausrunde.render.Land.Companion.PUMP
import app.hausrunde.render.Land.Companion.SIGN_RED
import app.hausrunde.render.Land.Companion.SIGN_WHITE
import app.hausrunde.route.Route
import kotlin.math.min

// Landschaft: Tankstellen

/**
 * Tankstelle: ist das Tankdach als building=roof kartiert, kommen nur Zapfsäulen darunter; sonst ein Dach
 * (18 × 11 m) längs der nächsten Straße. Dazu ein Preismast am Straßenrand.
 */
internal fun Land.fuel(fl: Features.Fuel, bld: Buildings?) {
    if (idx.nearest(fl.x, fl.z) > 400f) return
    val reach = maxOf(30f, fl.size + 10f)
    val roof = bld?.list?.filter { it.type == Buildings.ROOF && it.hl * it.hw * 4 > 60f }
        ?.minByOrNull { (it.x - fl.x) * (it.x - fl.x) + (it.z - fl.z) * (it.z - fl.z) }
        ?.takeIf { (it.x - fl.x) * (it.x - fl.x) + (it.z - fl.z) * (it.z - fl.z) < reach * reach }
    val foot = footOf(fl.x, fl.z, Kind.SERVICE)
    var cx: Float; var cz: Float; var ux: Float; var uz: Float; val hl: Float; val hw: Float
    if (roof != null) {
        cx = roof.x; cz = roof.z; ux = roof.ux; uz = roof.uz; hl = roof.hl; hw = roof.hw
    } else {
        hl = 9f; hw = 5.5f
        cx = fl.x; cz = fl.z
        if (foot != null) {
            ux = foot[2]; uz = foot[3]
            var side = sideOf(fl.x, fl.z, foot, 0.5f)
            if (side == 0f) side = 1f
            val off = maxOf(foot[5], foot[4] + hw + 3f)
            cx = foot[0] - uz * side * off; cz = foot[1] + ux * side * off
        } else { ux = 1f; uz = 0f }
        height(cx, cz, idx, tmp)
        if (tmp[1] < idx.half(tmp[4].toInt()) + hw + 1f) return
    }
    height(cx, cz, idx, tmp)
    app.hausrunde.Hub.ble.log(String.format(java.util.Locale.GERMANY, "Tankstelle bei %.2f km (%.0f m neben der Strecke%s)",
        tmp[4] * Route.STEP / 1000, tmp[1], if (roof != null) ", Dach kartiert" else ""))
    val b = Buildings.B(cx, cz, ux, uz, hl, hw, 4.8f, 0f, Buildings.ROOF)
    val withRoof = roof == null
    prop(cx, cz) { vb, tm ->
        var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
        for ((su, sv) in arrayOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f, 0f to 0f)) {
            val x = cx + ux * hl * su - uz * hw * sv; val z = cz + uz * hl * su + ux * hw * sv
            height(x, z, idx, tm); lo = min(lo, tm[0]); hi = maxOf(hi, tm[0])
        }
        if (withRoof) canopy(vb, b, lo, hi)
        // Zapfsäulen-Inseln quer unter dem Dach
        val n = maxOf(1, ((2 * hl) / 7f).toInt())
        for (k in 0 until n) {
            val u = -hl + (k + 0.5f) * 2 * hl / n
            val ix = cx + ux * u; val iz = cz + uz * u
            box(vb, ix, iz, -uz, ux, minOf(hw * 0.6f, 3.2f), 0.6f, hi - 0.3f, hi + 0.15f, ISLAND)
            for (o in floatArrayOf(-0.9f, 0.9f)) {
                val px = ix - uz * o; val pz = iz + ux * o
                Props.block(vb, px, pz, ux, uz, hi + 0.15f, hi + 1.55f, 0.32f, 0.32f, PUMP)
                Props.block(vb, px, pz, ux, uz, hi + 1.55f, hi + 1.85f, 0.32f, 0.32f, SIGN_RED)
            }
        }
    }
    // Preismast am Straßenrand vor der Tankstelle
    if (foot != null) {
        var side = sideOf(cx, cz, foot, 0.5f); if (side == 0f) side = 1f
        val nx = -foot[3] * side; val nz = foot[2] * side
        val px = foot[0] + nx * (foot[4] + 2.5f) + foot[2] * (hl + 4f); val pz = foot[1] + nz * (foot[4] + 2.5f) + foot[3] * (hl + 4f)
        height(px, pz, idx, tmp)
        if (tmp[1] >= idx.half(tmp[4].toInt()) + 1f && bld?.inside(px, pz, 0.5f) != true) prop(px, pz) { vb, tm ->
            val y0 = ground(px, pz, 0.5f, tm)
            val dx = foot[2]; val dz = foot[3] // Tafel quer zur Straße, Vorderseite längs
            fun c(u: Float, y: Float, f: Float) = floatArrayOf(px + nx * u + dx * f, y0 + y, pz + nz * u + dz * f)
            for (sg in floatArrayOf(-1f, 1f)) {
                val f = 0.13f * sg; val n = floatArrayOf(dx * sg, 0f, dz * sg)
                Props.quad(vb, c(-0.8f, 0.3f, f), c(0.8f, 0.3f, f), c(0.8f, 4.2f, f), c(-0.8f, 4.2f, f), n, SIGN_WHITE)
                Props.quad(vb, c(-0.8f, 4.2f, f), c(0.8f, 4.2f, f), c(0.8f, 5.2f, f), c(-0.8f, 5.2f, f), n, SIGN_RED)
                for (r in 0 until 3) Props.quad(vb, c(-0.6f, 1.0f + r * 1.0f, f * 1.1f), c(0.6f, 1.0f + r * 1.0f, f * 1.1f),
                    c(0.6f, 1.6f + r * 1.0f, f * 1.1f), c(-0.6f, 1.6f + r * 1.0f, f * 1.1f), n, PRICE)
            }
            for (u in floatArrayOf(-0.8f, 0.8f)) for (f in floatArrayOf(-0.13f, 0.13f)) {
                val a = c(u, -0.3f, f); val e = c(u, 5.2f, f)
                Props.beam(vb, a, e, 0.06f, LAMP_POLE)
            }
        }
    }
}

package app.hausrunde.render

import app.hausrunde.geo.Features
import app.hausrunde.geo.Kind
import app.hausrunde.render.Land.Companion.LAMP_POLE
import app.hausrunde.render.Land.Companion.MARK_WHITE
import app.hausrunde.render.Land.Companion.SIGNAL
import app.hausrunde.render.Land.Companion.SIGN_RED
import app.hausrunde.render.Land.Companion.SIGN_WHITE
import app.hausrunde.sim.Sim
import kotlin.math.cos
import kotlin.math.sin

// Landschaft: Schilder und Fahrbahnmarkierungen an der Strecke

// ---------------- Ampeln und Stoppschilder ----------------

internal fun Land.sign(vb: VB, s: Features.OnRoute) {
    val p = route.at(s.at - Sim.STOP_BACK)
    val fx = sin(p.heading); val fz = cos(p.heading)
    val rx = -fz; val rz = fx
    val half = idx.half(p.index)
    // Haltlinie (eigene Fahrbahnhälfte, auf schmalen Wegen ganz)
    val l0 = if (half > 2.5f) 0.1f else -half + 0.2f; val l1 = half - 0.25f
    val y = p.y + 0.035f
    val w = if (s.signal) 0.15f else 0.25f
    Props.quad(vb, floatArrayOf(p.x + rx * l0 - fx * w, y, p.z + rz * l0 - fz * w), floatArrayOf(p.x + rx * l1 - fx * w, y, p.z + rz * l1 - fz * w),
        floatArrayOf(p.x + rx * l1 + fx * w, y, p.z + rz * l1 + fz * w), floatArrayOf(p.x + rx * l0 + fx * w, y, p.z + rz * l0 + fz * w),
        floatArrayOf(0f, 1f, 0f), floatArrayOf(0.92f, 0.92f, 0.9f))
    // Mast rechts, etwas hinter der Linie
    val px = p.x + rx * (half + 0.9f) + fx * 0.8f; val pz = p.z + rz * (half + 0.9f) + fz * 0.8f
    val top = if (s.signal) 3.3f else 2.35f
    Props.beam(vb, floatArrayOf(px, p.y - 0.4f, pz), floatArrayOf(px, p.y + top, pz), 0.11f, floatArrayOf(0.50f, 0.51f, 0.53f))
    if (s.signal) {
        // Gehäuse, Leuchten zum Fahrer hin (rot oben)
        val yc = p.y + 2.75f
        Props.block(vb, px, pz, fx, fz, yc - 0.52f, yc + 0.52f, 0.17f, 0.17f, floatArrayOf(0.10f, 0.10f, 0.11f))
        for ((k, c) in SIGNAL.withIndex()) {
            val m = floatArrayOf(px - fx * 0.19f, yc + 0.32f - k * 0.32f, pz - fz * 0.19f)
            Props.disc(vb, m, -fx, -fz, 0.11f, 10, c, mat = Gl.MAT_SIGNAL)
        }
    } else {
        val m = floatArrayOf(px - fx * 0.08f, p.y + 2.0f, pz - fz * 0.08f)
        val oct = (Math.PI / 8).toFloat()
        Props.disc(vb, m, -fx, -fz, 0.43f, 8, floatArrayOf(0.95f, 0.95f, 0.95f), rot = oct, mat = Gl.MAT_REFLECT)
        Props.disc(vb, floatArrayOf(m[0] - fx * 0.04f, m[1], m[2] - fz * 0.04f), -fx, -fz, 0.385f, 8, floatArrayOf(0.78f, 0.06f, 0.06f), rot = oct, mat = Gl.MAT_REFLECT)
    }
}

// ---------------- Vorfahrt gewähren, Zebrastreifen ----------------

/**
 * Zebrastreifen bzw. Schild „Vorfahrt gewähren“ an der Strecke (nur auf Asphalt). Das Schild gilt in OSM
 * ohne Richtungsangabe für beide Richtungen; es steht für die Richtung, in der zuerst ein quer kreuzender Weg
 * kommt (der Knoten liegt kurz vor der Einmündung): rechts vor dem Knoten, zum Fahrer gewandt.
 */
internal fun Land.roadMark(m: Features.MarkOnRoute) {
    val p = route.at(m.at)
    val k = route.kind?.getOrNull(p.index)?.toInt()?.and(Kind.MASK)
    if (k != null && !Kind.PAVED[k]) return
    val half = idx.half(p.index)
    if (m.kind == Features.ZEBRA) {
        prop(p.x, p.z) { vb, _ ->
            var o = -half + 0.4f
            while (o + 0.5f <= half - 0.3f) {
                markQuad(vb, m.at, o, o + 0.5f, -1.5f, 1.5f)
                o += 1.0f
            }
        }
        return
    }
    // Abstand längs der Strecke bis zum ersten quer kreuzenden bzw. einmündenden Weg (parallele zählen nicht)
    fun crossing(sg: Int): Float {
        for (d in 2..45 step 1) {
            val q = route.at(m.at + sg * d)
            val w = nearWay(q.x, q.z, idx.half(q.index) + 2.5f, Kind.PATH) ?: continue
            if (kotlin.math.abs(w[2] * sin(q.heading) + w[3] * cos(q.heading)) < 0.8f) return d.toFloat()
        }
        return Float.MAX_VALUE
    }
    val dir = if (crossing(1) <= crossing(-1)) 1 else -1
    // in Deutschland nur das Schild, keine Markierung (Linie nur am Stoppschild)
    prop(p.x, p.z) { vb, _ ->
        val q = route.at(m.at - dir * 1.0)
        val fx = sin(q.heading) * dir; val fz = cos(q.heading) * dir
        val rx = -fz; val rz = fx
        val px = q.x + rx * (half + 0.9f); val pz = q.z + rz * (half + 0.9f)
        Props.beam(vb, floatArrayOf(px, q.y - 0.4f, pz), floatArrayOf(px, q.y + 2.45f, pz), 0.09f, LAMP_POLE)
        val c = floatArrayOf(px - fx * 0.08f, q.y + 2.0f, pz - fz * 0.08f)
        val down = -(Math.PI / 2).toFloat()
        Props.disc(vb, c, -fx, -fz, 0.52f, 3, SIGN_RED, rot = down, mat = Gl.MAT_REFLECT)
        Props.disc(vb, floatArrayOf(c[0] - fx * 0.04f, c[1] - 0.02f, c[2] - fz * 0.04f), -fx, -fz, 0.34f, 3, SIGN_WHITE, rot = down, mat = Gl.MAT_REFLECT)
    }
}

/** Punkt auf der Fahrbahn: seitlich o (rechts +), längs t Meter ab Streckenmeter s */
internal fun Land.onRoad(s: Double, o: Float, t: Float, dy: Float): FloatArray {
    val q = route.at(s + t)
    return floatArrayOf(q.x - cos(q.heading) * o, q.y + dy, q.z + sin(q.heading) * o)
}

/** weißes Rechteck auf der Fahrbahn: seitlich o0..o1, längs t0..t1 */
internal fun Land.markQuad(vb: VB, s: Double, o0: Float, o1: Float, t0: Float, t1: Float) {
    Props.quad(vb, onRoad(s, o0, t0, 0.035f), onRoad(s, o1, t0, 0.035f), onRoad(s, o1, t1, 0.035f), onRoad(s, o0, t1, 0.035f),
        floatArrayOf(0f, 1f, 0f), MARK_WHITE)
}

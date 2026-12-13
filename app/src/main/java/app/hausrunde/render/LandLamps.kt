package app.hausrunde.render

import app.hausrunde.geo.Buildings
import app.hausrunde.geo.Features
import app.hausrunde.geo.Kind
import app.hausrunde.geo.Way
import app.hausrunde.render.Land.Companion.LAMP_HEAD
import app.hausrunde.render.Land.Companion.LAMP_LENS
import app.hausrunde.render.Land.Companion.LAMP_POLE
import app.hausrunde.render.Land.Companion.LAMP_REACH
import kotlin.math.floor
import kotlin.math.sqrt

// Landschaft: Straßenlaternen

// ---------------- Straßenlaternen ----------------

/**
 * Kartierte Laternen stehen, wo sie eingetragen sind (Aufsatzleuchte, Richtung unbekannt). Entlang beleuchteter
 * Wege kommen Auslegerleuchten dazu: eine Straßenseite je Weg, fester Abstand, nicht auf Fahrbahnen, in
 * Häusern oder zu nah an einer anderen Laterne (so füllen sie nur Lücken zwischen kartierten).
 */
internal fun Land.streetLamps(mapped: List<Features.Lamp>, ways: List<Way>, bld: Buildings?, onRoad: (Float, Float, Float) -> Boolean) {
    val placed = HashMap<Long, FloatList>()
    fun cell(x: Float, z: Float) = key(floor(x / 16f).toInt(), floor(z / 16f).toInt())
    fun taken(x: Float, z: Float, r: Float): Boolean {
        val cx = floor(x / 16f).toInt(); val cz = floor(z / 16f).toInt()
        for (a in cx - 1..cx + 1) for (b in cz - 1..cz + 1) {
            val l = placed[key(a, b)] ?: continue
            var k = 0
            while (k < l.n) { val dx = l.a[k] - x; val dz = l.a[k + 1] - z; if (dx * dx + dz * dz < r * r) return true; k += 4 }
        }
        return false
    }
    fun mark(x: Float, z: Float) = placed.getOrPut(cell(x, z)) { FloatList(8) }.add(x, z, 0f, 0f)

    for (l in mapped) {
        height(l.x, l.z, idx, tmp)
        if (tmp[1] > LAMP_REACH || tmp[1] < idx.half(tmp[4].toInt()) + 0.3f) continue
        val y0 = tmp[0]; val h = l.height ?: 4.5f
        mark(l.x, l.z)
        lamps.add(l.x, y0 + h + 0.3f, l.z, 0f)
        prop(l.x, l.z) { vb, _ -> streetLamp(vb, l.x, l.z, y0, h, 0f, 0f) }
    }
    for (w in ways) {
        if (!w.lit || w.bridge) continue
        val step = when (w.kind) { Kind.MAJOR, Kind.SECONDARY -> 36f; Kind.MINOR, Kind.SERVICE -> 30f; else -> 26f }
        val h = when (w.kind) { Kind.MAJOR, Kind.SECONDARY -> 8f; Kind.MINOR, Kind.SERVICE -> 6f; else -> 4.5f }
        val side = if (Noise.hash(w.x[0], w.z[0], 91) < 0.5f) -1f else 1f
        var carry = step * Noise.hash(w.x[0], w.z[0], 92)
        for (j in 0 until w.x.size - 1) {
            val dx = w.x[j + 1] - w.x[j]; val dz = w.z[j + 1] - w.z[j]
            val len = sqrt(dx * dx + dz * dz)
            if (len < 1e-3f) continue
            val ux = dx / len; val uz = dz / len
            val nx = -uz * side; val nz = ux * side // zur Laterne hin
            var s = carry
            while (s < len) {
                var x = w.x[j] + ux * s + nx * (w.half + 0.7f); var z = w.z[j] + uz * s + nz * (w.half + 0.7f)
                s += step
                height(x, z, idx, tmp)
                if (tmp[1] > LAMP_REACH) continue
                // liegt der Weg unter der (anders breiten) Strecke: an deren Rand rücken
                val rh = idx.half(tmp[4].toInt())
                if (tmp[1] < rh + 0.6f) {
                    val push = rh + 0.7f - tmp[1]
                    x += nx * push; z += nz * push
                    height(x, z, idx, tmp)
                    if (tmp[1] < rh + 0.5f) continue
                }
                if (idx.bridge(tmp[4].toInt()) && tmp[1] < 20f) continue
                if (onRoad(x, z, 0.4f) || bld?.inside(x, z, 0.4f) == true || taken(x, z, step * 0.6f)) continue
                mark(x, z)
                val y0 = tmp[0]; val lx = x; val lz = z
                lamps.add(x - nx * 1.4f, y0 + h - 0.15f, z - nz * 1.4f, 0f)
                prop(x, z) { vb, _ -> streetLamp(vb, lx, lz, y0, h, -nx, -nz) }
            }
            carry = s - len
        }
    }
}

/** Mast mit Ausleger zur Straße (ax, az) und flachem Leuchtenkopf; ohne Richtung Aufsatzleuchte */
internal fun Land.streetLamp(vb: VB, x: Float, z: Float, y0: Float, h: Float, ax: Float, az: Float) {
    Props.cylinder(vb, x, z, y0 - 0.3f, y0 + h, 0.085f, 0.055f, 6, LAMP_POLE)
    if (ax == 0f && az == 0f) {
        Props.cylinder(vb, x, z, y0 + h, y0 + h + 0.55f, 0.17f, 0.24f, 8, LAMP_LENS, Gl.MAT_STREETLAMP)
        Props.cylinder(vb, x, z, y0 + h + 0.55f, y0 + h + 0.72f, 0.30f, 0.05f, 8, LAMP_POLE, cap = LAMP_POLE)
        return
    }
    val hx = x + ax * 1.4f; val hz = z + az * 1.4f
    Props.beam(vb, floatArrayOf(x, y0 + h - 0.05f, z), floatArrayOf(hx - ax * 0.25f, y0 + h + 0.05f, hz - az * 0.25f), 0.07f, LAMP_POLE)
    Props.block(vb, hx, hz, ax, az, y0 + h - 0.06f, y0 + h + 0.1f, 0.3f, 0.26f, LAMP_HEAD)
    val y = y0 + h - 0.07f
    val px = -az; val pz = ax
    fun c(u: Float, v: Float) = floatArrayOf(hx + ax * u + px * v, y, hz + az * u + pz * v)
    Props.quad(vb, c(-0.26f, -0.2f), c(0.26f, -0.2f), c(0.26f, 0.2f), c(-0.26f, 0.2f), floatArrayOf(0f, -1f, 0f), LAMP_LENS, Gl.MAT_STREETLAMP)
    // Leuchtkante ringsum: von der Seite und aus der Ferne als heller Strich zu sehen
    Props.block(vb, hx, hz, ax, az, y0 + h - 0.12f, y0 + h - 0.06f, 0.27f, 0.27f, LAMP_LENS, Gl.MAT_STREETLAMP, top = null)
}

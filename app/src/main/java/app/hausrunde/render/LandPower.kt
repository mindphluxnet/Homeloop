package app.hausrunde.render

import app.hausrunde.geo.Features
import app.hausrunde.render.Land.Companion.ENERCON
import app.hausrunde.render.Land.Companion.INSULATOR
import app.hausrunde.render.Land.Companion.MIRROR
import app.hausrunde.render.Land.Companion.POLE_WOOD
import app.hausrunde.render.Land.Companion.WHITE
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// Landschaft: Windräder, Leitungen und Masten

// ---------------- Windräder ----------------

internal fun Land.turbines(list: List<Features.Turbine>) {
    val inst = FloatList()
    for (t in list) {
        // weiter weg nie zu sehen (der Dunst endet bei 1,7 km)
        if (idx.nearest(t.x, t.z) > 1800f) continue
        val y0 = ground(t.x, t.z, 4f, tmp) - 1.5f
        val hub = y0 + t.hub
        val vb = farTris.getOrPut(farKey(t.x, t.z)) { VB(2048) }
        val rb = 0.025f * t.hub + 0.8f; val rt = 0.008f * t.hub + 0.8f
        var y = y0
        // viele Anlagen hier mit grün abgestuftem Turmfuß
        if (Noise.hash(t.x, t.z, 71) < 0.45f) for ((k, c) in ENERCON.withIndex()) {
            val y1 = y0 + 1.5f + 2.2f * (k + 1)
            Props.cylinder(vb, t.x, t.z, y, y1, rb + (rt - rb) * (y - y0) / t.hub, rb + (rt - rb) * (y1 - y0) / t.hub, 14, c)
            y = y1
        }
        Props.cylinder(vb, t.x, t.z, y, hub - t.radius * 0.03f, rb + (rt - rb) * (y - y0) / t.hub, rt, 14, WHITE)
        inst.add(t.x, hub, t.z, t.radius)
    }
    rotorCount = inst.n / 4
    if (rotorCount > 0) rotors = inst.buffer()
}

// ---------------- Hochspannungsleitungen ----------------

internal fun Land.powerLine(l: Features.Line) {
    if (l.minor) { minorLine(l); return }
    val n = l.x.size
    val ok = BooleanArray(n) { idx.nearest(l.x[it], l.z[it]) < 760f }
    if (ok.none { it }) return
    val h = l.height
    val att = arrayOfNulls<Array<FloatArray>>(n)
    val side = FloatArray(n * 2)
    for (j in 0 until n) {
        if (!ok[j]) continue
        val a = maxOf(j - 1, 0); val b = minOf(j + 1, n - 1)
        var dx = l.x[b] - l.x[a]; var dz = l.z[b] - l.z[a]
        val dl = sqrt(dx * dx + dz * dz).coerceAtLeast(0.01f); dx /= dl; dz /= dl
        val y0 = ground(l.x[j], l.z[j], h * 0.1f, tmp) - 0.6f
        val sx = -dz; val sz = dx
        side[j * 2] = sx; side[j * 2 + 1] = sz
        att[j] = pylon(farTris.getOrPut(farKey(l.x[j], l.z[j])) { VB(4096) }, l.x[j], l.z[j], y0, h, dx, dz, sx, sz)
    }
    for (j in 0 until n - 1) {
        val a = att[j] ?: continue; val b = att[j + 1] ?: continue
        // Querachsen gegenläufig: Seiten tauschen, sonst kreuzen die Seile
        val flip = side[j * 2] * side[j * 2 + 2] + side[j * 2 + 1] * side[j * 2 + 3] < 0
        val span = sqrt((l.x[j + 1] - l.x[j]).let { it * it } + (l.z[j + 1] - l.z[j]).let { it * it })
        val sag = 0.028f * span
        val vb = farLines.getOrPut(farKey((l.x[j] + l.x[j + 1]) / 2, (l.z[j] + l.z[j + 1]) / 2)) { VB(1024) }
        for (k in a.indices) {
            val p = a[k]; val q = b[if (flip) MIRROR[k] else k]
            val seg = 10
            for (s in 0 until seg) {
                for (t in floatArrayOf(s.toFloat() / seg, (s + 1f) / seg)) {
                    vb.put(p[0] + (q[0] - p[0]) * t, p[1] + (q[1] - p[1]) * t - 4 * sag * t * (1 - t), p[2] + (q[2] - p[2]) * t,
                        0f, 1f, 0f, 0.16f, 0.16f, 0.17f, Gl.MAT_PLAIN)
                }
            }
        }
    }
}

/**
 * Niederspannungsleitung: Holzmasten mit Querträger und drei Seilen. Sind nur die Eckpunkte kartiert, kommen
 * Zwischenmasten dazu (Spannweite höchstens 45 m); Masten auf der Fahrbahn rücken an den Rand.
 */
internal fun Land.minorLine(l: Features.Line) {
    val xs = ArrayList<Float>(); val zs = ArrayList<Float>()
    for (j in 0 until l.x.size - 1) {
        val dx = l.x[j + 1] - l.x[j]; val dz = l.z[j + 1] - l.z[j]
        val k = maxOf(1, kotlin.math.ceil(sqrt(dx * dx + dz * dz) / 45f).toInt())
        for (s in 0 until k) { xs.add(l.x[j] + dx * s / k); zs.add(l.z[j] + dz * s / k) }
    }
    xs.add(l.x.last()); zs.add(l.z.last())
    val n = xs.size
    val att = arrayOfNulls<Array<FloatArray>>(n)
    val side = FloatArray(n * 2)
    val h = l.height
    for (j in 0 until n) {
        var x = xs[j]; var z = zs[j]
        height(x, z, idx, tmp)
        if (tmp[1] > 500f) continue
        val rh = idx.half(tmp[4].toInt()) + 1.2f
        if (tmp[1] < rh) {
            val i = tmp[4].toInt()
            var ox = x - route.x[i]; var oz = z - route.z[i]
            val ol = sqrt(ox * ox + oz * oz)
            if (ol < 0.01f) { val hd = route.heading(i); ox = -kotlin.math.cos(hd); oz = kotlin.math.sin(hd) } else { ox /= ol; oz /= ol }
            x = route.x[i] + ox * rh; z = route.z[i] + oz * rh
            xs[j] = x; zs[j] = z
        }
        val a = maxOf(j - 1, 0); val b = minOf(j + 1, n - 1)
        var dx = xs[b] - xs[a]; var dz = zs[b] - zs[a]
        val dl = sqrt(dx * dx + dz * dz).coerceAtLeast(0.01f); dx /= dl; dz /= dl
        val sx = -dz; val sz = dx
        side[j * 2] = sx; side[j * 2 + 1] = sz
        val y0 = ground(x, z, 0.3f, tmp) - 0.5f
        val vb = farTris.getOrPut(farKey(x, z)) { VB(2048) }
        val top = y0 + h + 0.5f
        Props.cylinder(vb, x, z, y0, top, 0.14f, 0.11f, 6, POLE_WOOD, cap = POLE_WOOD)
        val ya = top - 0.45f
        Props.beam(vb, floatArrayOf(x - sx * 0.8f, ya, z - sz * 0.8f), floatArrayOf(x + sx * 0.8f, ya, z + sz * 0.8f), 0.1f, POLE_WOOD)
        val pts = ArrayList<FloatArray>()
        for (o in floatArrayOf(-0.65f, 0.65f)) {
            val ix = x + sx * o; val iz = z + sz * o
            Props.beam(vb, floatArrayOf(ix, ya + 0.05f, iz), floatArrayOf(ix, ya + 0.22f, iz), 0.07f, INSULATOR)
            pts.add(floatArrayOf(ix, ya + 0.22f, iz))
        }
        Props.beam(vb, floatArrayOf(x, top, z), floatArrayOf(x, top + 0.18f, z), 0.07f, INSULATOR)
        pts.add(floatArrayOf(x, top + 0.18f, z))
        att[j] = pts.toTypedArray()
    }
    for (j in 0 until n - 1) {
        val a = att[j] ?: continue; val b = att[j + 1] ?: continue
        val flip = side[j * 2] * side[j * 2 + 2] + side[j * 2 + 1] * side[j * 2 + 3] < 0
        val span = sqrt((xs[j + 1] - xs[j]).let { it * it } + (zs[j + 1] - zs[j]).let { it * it })
        val sag = 0.022f * span
        val vb = farLines.getOrPut(farKey((xs[j] + xs[j + 1]) / 2, (zs[j] + zs[j + 1]) / 2)) { VB(1024) }
        for (k in a.indices) {
            val p = a[k]; val q = b[if (flip && k < 2) 1 - k else k]
            val seg = 8
            for (s in 0 until seg) for (t in floatArrayOf(s.toFloat() / seg, (s + 1f) / seg))
                vb.put(p[0] + (q[0] - p[0]) * t, p[1] + (q[1] - p[1]) * t - 4 * sag * t * (1 - t), p[2] + (q[2] - p[2]) * t,
                    0f, 1f, 0f, 0.16f, 0.16f, 0.17f, Gl.MAT_PLAIN)
        }
    }
}

/**
 * Gittermast (Donaumast): vier Eckstiele, Kreuzverbände, zwei Traversen, Erdseilspitze.
 * Achse (dx, dz) entlang der Leitung, (sx, sz) quer. Liefert die Aufhängepunkte der Seile.
 */
internal fun Land.pylon(vb: VB, x: Float, z: Float, y0: Float, h: Float, dx: Float, dz: Float, sx: Float, sz: Float): Array<FloatArray> {
    val c = if (Noise.hash(x, z, 81) < 0.5f) floatArrayOf(0.56f, 0.58f, 0.59f) else floatArrayOf(0.45f, 0.51f, 0.47f)
    val lv = floatArrayOf(0f, 0.22f, 0.42f, 0.62f, 0.80f, 0.93f)
    val hw = floatArrayOf(0.10f, 0.075f, 0.052f, 0.032f, 0.026f, 0.012f)
    fun corner(k: Int, cu: Float, cv: Float) = floatArrayOf(x + (dx * cu + sx * cv) * hw[k] * h, y0 + lv[k] * h, z + (dz * cu + sz * cv) * hw[k] * h)
    val cs = arrayOf(1f to 1f, -1f to 1f, -1f to -1f, 1f to -1f)
    for (k in 0 until lv.size - 1) for ((cu, cv) in cs) Props.beam(vb, corner(k, cu, cv), corner(k + 1, cu, cv), 0.32f, c)
    // Kreuzverbände bis zur unteren Traverse
    for (k in 0 until 3) for (f in 0 until 4) {
        val (au, av) = cs[f]; val (bu, bv) = cs[(f + 1) % 4]
        Props.beam(vb, corner(k, au, av), corner(k + 1, bu, bv), 0.16f, c)
        Props.beam(vb, corner(k, bu, bv), corner(k + 1, au, av), 0.16f, c)
    }
    // Traversen: unten breit, oben schmaler
    val out = ArrayList<FloatArray>()
    for ((yl, len) in arrayOf(0.62f to 0.30f, 0.80f to 0.20f)) {
        val y = y0 + yl * h; val l = len * h
        for (sg in floatArrayOf(-1f, 1f)) {
            val tip = floatArrayOf(x + sx * l * sg, y, z + sz * l * sg)
            Props.beam(vb, floatArrayOf(x, y, z), tip, 0.4f, c)
            Props.beam(vb, tip, floatArrayOf(x + sx * 0.03f * h * sg, y + 0.07f * h, z + sz * 0.03f * h * sg), 0.18f, c)
            // Isolator
            val bot = floatArrayOf(tip[0], y - 3f, tip[2])
            Props.beam(vb, tip, bot, 0.22f, floatArrayOf(0.80f, 0.80f, 0.78f))
            out.add(bot)
        }
    }
    val peak = floatArrayOf(x, y0 + h, z)
    for ((cu, cv) in cs) Props.beam(vb, corner(5, cu, cv), peak, 0.2f, c)
    out.add(peak)
    return out.toTypedArray()
}

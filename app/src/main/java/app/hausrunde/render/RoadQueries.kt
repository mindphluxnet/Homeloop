package app.hausrunde.render

import app.hausrunde.render.Roads.Companion.CELL
import app.hausrunde.render.Roads.Companion.RAMP_REACH
import app.hausrunde.render.Roads.Companion.TILT_FADE
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// Straßennetz: Kantenenden, Neigung, Flächen und Höhenabfragen

/** Diagnose: gezeichnete Kanten bis [reach] m – Strecke ja/nein, Bandhöhe am Fußpunkt (mit Unterlegen) */
fun Roads.describe(x: Float, z: Float, reach: Float): List<String> {
    val best = HashMap<Int, FloatArray>()
    for (e in 0 until n) {
        if (!draw[e]) continue
        val xs = L.x[e]; val zs = L.z[e]
        for (i in 0 until xs.size - 1) {
            val ax = xs[i]; val az = zs[i]; val ex = xs[i + 1] - ax; val ez = zs[i + 1] - az
            val l2 = (ex * ex + ez * ez).coerceAtLeast(1e-6f)
            val t = (((x - ax) * ex + (z - az) * ez) / l2).coerceIn(0f, 1f)
            val px = ax + ex * t - x; val pz = az + ez * t - z
            val d = sqrt(px * px + pz * pz)
            if (d > reach || best[e]?.let { d >= it[0] } == true) continue
            val y = L.h[e][i] + (L.h[e][i + 1] - L.h[e][i]) * t + dy[e]
            best[e] = floatArrayOf(d, y, clamp(e, ax + ex * t, az + ez * t, y))
        }
    }
    return best.entries.sortedBy { it.value[0] }.map { (e, v) ->
        String.format(Locale.US, "Band Kante %d%s: Mitte %.1f m, Höhe %.2f, gezeichnet %.2f", e, if (onRoute[e]) " (Strecke)" else "", v[0], v[1], v[2])
    }
}

/** Richtung vom Knoten weg in die Kante hinein (über die ersten ~3 m) */
internal fun Roads.out(end: Int): FloatArray {
    val e = end / 2; val xs = L.x[e]; val zs = L.z[e]; val s = L.s[e]
    val m = xs.size
    val last = s[m - 1]
    val i0: Int; var i1: Int
    if (end % 2 == 0) {
        i0 = 0; i1 = 1
        while (i1 < m - 1 && s[i1] < min(3f, last)) i1++
    } else {
        i0 = m - 1; i1 = m - 2
        while (i1 > 0 && last - s[i1] < min(3f, last)) i1--
    }
    val dx = xs[i1] - xs[i0]; val dz = zs[i1] - zs[i0]
    val l = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-4f)
    return floatArrayOf(dx / l, dz / l)
}

/**
 * Abschluss am Kantenende: Querrichtung entlang [c] (null: senkrecht), so skaliert, dass die Breite senkrecht
 * zur Kante stimmt. false, wenn das zu schräg wäre (dann senkrecht).
 */
internal fun Roads.setEnd(end: Int, c: FloatArray?, minDot: Float = 0.5f): Boolean {
    val o = out(end)
    // Richtung der Kante (Anfang → Ende) an diesem Ende, rechts davon (−dz, dx)
    val dx = if (end % 2 == 0) o[0] else -o[0]; val dz = if (end % 2 == 0) o[1] else -o[1]
    val px = -dz; val pz = dx
    if (c != null) {
        val d = c[0] * px + c[1] * pz
        if (abs(d) >= minDot) { endX[end] = c[0] / d; endZ[end] = c[1] / d; return true }
    }
    endX[end] = px; endZ[end] = pz
    return c == null
}

/** Straßenhöhe der Kante am Ende [end] in [d] m Abstand vom Knoten */
internal fun Roads.heightAt(end: Int, d: Float): Float {
    val e = end / 2; val s = L.s[e]; val h = L.h[e]; val len = s.last()
    val p = (if (end % 2 == 0) d else len - d).coerceIn(0f, len)
    var i = 0
    while (i < s.size - 2 && s[i + 1] < p) i++
    val f = ((p - s[i]) / (s[i + 1] - s[i]).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
    return h[i] + (h[i + 1] - h[i]) * f
}

/** Absenkung der Kante [e] bei (x, z) durch ihre Neigung zu einmündenden Wegen ([tilts]) */
internal fun Roads.tilt(e: Int, x: Float, z: Float): Float {
    val t = tilts[e] ?: return 0f
    var r = 0f
    var p = 0
    while (p < t.size) {
        val dx = x - t[p]; val dz = z - t[p + 1]
        val along = dx * t[p + 2] + dz * t[p + 3]
        val across = dx * t[p + 4] + dz * t[p + 5]
        val d = abs(along - t[p + 6])
        val w = if (d <= t[p + 7]) 1f else (1f - (d - t[p + 7]) / TILT_FADE)
        if (w > 0f && across > 0f) r = max(r, t[p + 8] * w * (across / t[p + 9]).coerceAtMost(1f))
        p += 10
    }
    return r
}

internal fun Roads.addDash(dl: HashMap<Int, ArrayList<Float>>, end: Int, sideOut: Float, d0: Float, d1: Float) {
    val e = end / 2; val len = L.s[e].last()
    // Seite relativ zur Kantenrichtung: am Endknoten zeigt die Kante zum Knoten hin
    val side = if (end % 2 == 0) sideOut else -sideOut
    val s0 = if (end % 2 == 0) d0 else len - d1
    val s1 = if (end % 2 == 0) d1 else len - d0
    dl.getOrPut(e) { ArrayList(3) }.apply { add(side); add(s0.coerceIn(0f, len)); add(s1.coerceIn(0f, len)) }
}

internal fun Roads.addDisk(node: Int, anyEnd: Int, r: Float, top: Int) {
    val e = anyEnd / 2
    val h = if (anyEnd % 2 == 0) L.h[e][0] else L.h[e].last()
    disks.add(floatArrayOf(g.nx[node], g.nz[node], h, r, top.toFloat()))
}

/** Querrichtung (skaliert) am Punkt i der Kante e */
internal fun Roads.sideAt(e: Int, i: Int, out: FloatArray) {
    val xs = L.x[e]; val zs = L.z[e]; val m = xs.size
    if (i == 0) { out[0] = endX[2 * e]; out[1] = endZ[2 * e]; return }
    if (i == m - 1) { out[0] = endX[2 * e + 1]; out[1] = endZ[2 * e + 1]; return }
    var ax = xs[i] - xs[i - 1]; var az = zs[i] - zs[i - 1]
    var bx = xs[i + 1] - xs[i]; var bz = zs[i + 1] - zs[i]
    val la = sqrt(ax * ax + az * az).coerceAtLeast(1e-4f); ax /= la; az /= la
    val lb = sqrt(bx * bx + bz * bz).coerceAtLeast(1e-4f); bx /= lb; bz /= lb
    var tx = ax + bx; var tz = az + bz
    val tl = sqrt(tx * tx + tz * tz)
    if (tl < 1e-3f) { out[0] = -az; out[1] = ax; return }
    tx /= tl; tz /= tl
    val c = (tx * ax + tz * az).coerceAtLeast(0.5f)
    out[0] = -tz / c; out[1] = tx / c
}

/**
 * Fahrbahnhöhe der Kante [e] am Punkt (x, z) aus ihrer eigenen Höhe [y]: unter den Fahrbahnen mit Vorrang, wo sie
 * sie überdeckt (je Rang 1 cm tiefer – sonst flimmern zwei untergelegte Wege gegeneinander); daneben ansteigend,
 * an Einmündungen ([yieldTo]) mit 8 % bis 8 m weit (eine einmündende Straße mit Quergefälle sticht sonst durch die
 * durchgehende), sonst steil bis 2 m (Ecken schräg abzweigender Wege). Brücken bleiben, wie sie sind.
 * Das Gelände liegt unter dieser Höhe ([surface]).
 */
internal fun Roads.clamp(e: Int, x: Float, z: Float, y: Float): Float {
    if (L.bridge(e)) return y
    val yt = yieldTo[e]
    var r = y
    near(x, z, maxHalf + RAMP_REACH) { v ->
        val o = (v shr 32).toInt(); if (o == e) return@near
        val yields = yt != null && yt.contains(o)
        if (!yields && (onRoute[e] || prio[o] <= prio[e] || partner[e]?.contains(o) == true || yieldTo[o]?.contains(e) == true)) return@near
        val i = v.toInt()
        val xs = L.x[o]; val zs = L.z[o]
        val ax = xs[i]; val az = zs[i]; val ex = xs[i + 1] - ax; val ez = zs[i + 1] - az
        val l2 = (ex * ex + ez * ez).coerceAtLeast(1e-6f)
        val t = (((x - ax) * ex + (z - az) * ez) / l2).coerceIn(0f, 1f)
        val px = ax + ex * t - x; val pz = az + ez * t - z
        val gap = sqrt(px * px + pz * pz) - L.half(o)
        val reach = if (yields) RAMP_REACH else 2f
        if (gap > reach) return@near
        val ho = L.h[o][i] + (L.h[o][i + 1] - L.h[o][i]) * t + dy[o]
        if (ho < y - 1f) return@near
        val below = 0.04f + 0.01f * min(6, max(0, prio[o] - prio[e]))
        val top = ho - below + (if (yields) 0.08f else 0.3f) * max(0f, gap - 0.2f)
        if (top < r) r = top
        // unter der (zu ihm geneigten) durchgehenden Fahrbahn etwas tiefer als sie, sonst flimmern beide
        if (yields && gap < 0.3f) r = min(r, y - below * ((0.3f - gap) / 0.5f).coerceAtMost(1f))
    }
    return r
}

/** alle Segmente (Kante << 32 | Index) in den Zellen bis [r] m um (x, z) */
internal inline fun Roads.near(x: Float, z: Float, r: Float, f: (Long) -> Unit) {
    val x0 = floor((x - r) / CELL).toInt(); val x1 = floor((x + r) / CELL).toInt()
    val z0 = floor((z - r) / CELL).toInt(); val z1 = floor((z + r) / CELL).toInt()
    for (a in x0..x1) for (b in z0..z1) {
        val l = grid[key(a, b)] ?: continue
        for (q in 0 until l.n) f(l.a[q])
    }
}

/** Liegt (x, z) auf einer gezeichneten Fahrbahn (ohne Brücken) oder höchstens [margin] m neben ihr? */
fun Roads.covered(x: Float, z: Float, margin: Float): Boolean {
    near(x, z, maxHalf + margin) { v ->
        val o = (v shr 32).toInt(); val i = v.toInt()
        val xs = L.x[o]; val zs = L.z[o]
        val ax = xs[i]; val az = zs[i]; val ex = xs[i + 1] - ax; val ez = zs[i + 1] - az
        val l2 = (ex * ex + ez * ez).coerceAtLeast(1e-6f)
        val t = (((x - ax) * ex + (z - az) * ez) / l2).coerceIn(0f, 1f)
        val px = ax + ex * t - x; val pz = az + ez * t - z
        val r = L.half(o) + margin
        if (px * px + pz * pz <= r * r) return true
    }
    return false
}

/** Höchste Fahrbahn (ohne Brücken) bei (x, z), NaN neben allen Straßen (Gleise bleiben an Bahnübergängen darunter) */
fun Roads.top(x: Float, z: Float): Float {
    var r = Float.NaN
    near(x, z, maxHalf) { v ->
        val o = (v shr 32).toInt(); val i = v.toInt()
        val xs = L.x[o]; val zs = L.z[o]
        val ax = xs[i]; val az = zs[i]; val ex = xs[i + 1] - ax; val ez = zs[i + 1] - az
        val l2 = (ex * ex + ez * ez).coerceAtLeast(1e-6f)
        val t = (((x - ax) * ex + (z - az) * ez) / l2).coerceIn(0f, 1f)
        val px = ax + ex * t - x; val pz = az + ez * t - z
        val hw = L.half(o)
        if (px * px + pz * pz > hw * hw) return@near
        val y = L.h[o][i] + (L.h[o][i + 1] - L.h[o][i]) * t + dy[o] - tilt(o, x, z)
        if (r.isNaN() || y > r) r = y
    }
    return r
}

/** Oberfläche der Kante [e] bei (x, z) zur Straßenhöhe [h] (ohne Abstand der Fahrbahn), wie gezeichnet */
fun Roads.surface(e: Int, x: Float, z: Float, h: Float): Float = clamp(e, x, z, h + dy[e] - tilt(e, x, z)) - dy[e]

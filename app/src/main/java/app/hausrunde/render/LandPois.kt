package app.hausrunde.render

import app.hausrunde.geo.Buildings
import app.hausrunde.geo.Features
import app.hausrunde.geo.Kind
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// Landschaft: Einzelobjekte aus den Kartendaten und ihre Lage am Weg

// ---------------- Haltestellen, Bänke, Hütten, Wegkreuze ----------------

/**
 * Nächster Weg für ein Objekt: Strecke oder Kartenweg bis 30 m, Art höchstens [maxKind] (Haltestellen: nur
 * Fahrbahnen). Ergebnis wie [nearWay]: (Fußpunkt x, z, Richtung x, z, halbe Breite, Abstand) oder null.
 */
internal fun Land.footOf(x: Float, z: Float, maxKind: Int): FloatArray? {
    height(x, z, idx, tmp)
    val dr = tmp[1]; val ri = tmp[4].toInt()
    val rk = route.kind?.getOrNull(ri)?.toInt()?.and(Kind.MASK) ?: Kind.MINOR
    val nw = nearWay(x, z, 30f, maxKind)
    if (dr < 30f && rk <= maxKind && dr <= (nw?.get(5) ?: Float.MAX_VALUE)) {
        val hd = route.heading(ri)
        val dx = sin(hd); val dz = cos(hd)
        val t = (x - route.x[ri]) * dx + (z - route.z[ri]) * dz
        return floatArrayOf(route.x[ri] + dx * t, route.z[ri] + dz * t, dx, dz, idx.half(ri), dr)
    }
    return nw
}

/** Seite (±1) von (x, z) zum Weg [foot] bzw. 0, wenn der Punkt (fast) auf der Mittellinie liegt */
internal fun Land.sideOf(x: Float, z: Float, foot: FloatArray, min: Float): Float {
    val s = (x - foot[0]) * -foot[3] + (z - foot[1]) * foot[2]
    return if (kotlin.math.abs(s) < min) 0f else kotlin.math.sign(s)
}

/**
 * Ausrichtung: eingetragene Richtung (direction), sonst zum nächsten Weg hin. Haltestellen richten sich nur
 * nach Fahrbahnen und rücken an den Fahrbahnrand; liegt der Knoten auf der Straße, steht die Haltestelle
 * gegenüber einer gleichnamigen auf der anderen Seite. Ist das Wartehäuschen als eigene Fläche kartiert,
 * steht dort das Häuschen und am Haltestellenknoten nur das Schild.
 */
internal fun Land.pois(list: List<Features.Poi>, bld: Buildings?) {
    val mappedShelters = list.filter { it.kind == Features.SHELTER_PT }
    fun nearShelter(p: Features.Poi) = mappedShelters.any { (it.x - p.x) * (it.x - p.x) + (it.z - p.z) * (it.z - p.z) < 25f * 25f }
    // Haltestellen mit eindeutiger Seite zuerst, damit die anderen sich danach richten können
    val placedStops = ArrayList<FloatArray>() // x, z, Seite, Name-Hash
    val ordered = list.sortedBy { p ->
        if (p.kind != Features.BUS_SHELTER && p.kind != Features.BUS_SIGN) 0
        else footOf(p.x, p.z, Kind.SERVICE)?.let { f -> if (sideOf(p.x, p.z, f, f[4] * 0.5f) != 0f) 1 else 2 } ?: 1
    }
    for (p in ordered) {
        if (idx.nearest(p.x, p.z) > 400f) continue
        val bus = p.kind == Features.BUS_SHELTER || p.kind == Features.BUS_SIGN || p.kind == Features.SHELTER_PT
        val foot = footOf(p.x, p.z, if (bus) Kind.SERVICE else Kind.PATH)
        var x = p.x; var z = p.z
        var fx: Float; var fz: Float // Vorderseite zeigt dorthin
        var kind = p.kind
        if (kind == Features.BUS_SHELTER && nearShelter(p)) kind = Features.BUS_SIGN
        if (foot != null) {
            val dx = foot[2]; val dz = foot[3]; val half = foot[4]
            var side = sideOf(p.x, p.z, foot, if (bus) half * 0.5f else 0.3f)
            if (side == 0f && bus && p.name.isNotEmpty()) {
                // gleichnamige Haltestelle in der Nähe: auf die andere Seite
                val h = p.name.hashCode().toFloat()
                placedStops.firstOrNull { it[3] == h && (it[0] - p.x) * (it[0] - p.x) + (it[1] - p.z) * (it[1] - p.z) < 150f * 150f }
                    ?.let { o -> side = -sideOf(o[0], o[1], foot, 0f).let { if (it == 0f) o[2] else it } }
            }
            if (side == 0f) side = if (Noise.hash(p.x, p.z, 95) < 0.5f) -1f else 1f
            val nx = -dz * side; val nz = dx * side // vom Weg zum Objekt
            val off = when (kind) {
                Features.BUS_SHELTER, Features.SHELTER_PT -> half + 1.7f
                Features.BUS_SIGN -> half + 0.6f
                else -> maxOf(foot[5], half + if (kind == Features.BENCH) 1.1f else 2f + p.size)
            }
            if (bus || foot[5] < off) {
                // eingetragene Lage weiter draußen behalten (Wartehäuschen hinter Geh-/Radweg)
                val o = if (bus && sideOf(p.x, p.z, foot, 0f) == side) maxOf(off, minOf(foot[5], off + 4f)) else off
                x = foot[0] + nx * o; z = foot[1] + nz * o
                // nicht auf die Strecke (etwa einen Radweg neben der Fahrbahn): weiter nach außen rücken
                var push = 0f
                while (push < 6f) {
                    height(x + nx * push, z + nz * push, idx, tmp)
                    if (tmp[1] >= idx.half(tmp[4].toInt()) + if (kind == Features.BUS_SIGN) 0.5f else 1.3f) break
                    push += 0.5f
                }
                x += nx * push; z += nz * push
            }
            fx = -nx; fz = -nz
            if (bus) placedStops.add(floatArrayOf(x, z, side, p.name.hashCode().toFloat()))
        } else {
            val a = Noise.hash(p.x, p.z, 96) * 2 * Math.PI.toFloat()
            fx = sin(a); fz = cos(a)
        }
        if (!p.dir.isNaN() && (kind == Features.BENCH || kind == Features.HUT)) {
            val a = Math.toRadians(p.dir.toDouble())
            fx = sin(a).toFloat(); fz = -cos(a).toFloat() // z = −Nord
        }
        height(x, z, idx, tmp)
        if (tmp[1] < idx.half(tmp[4].toInt()) + 0.4f) continue
        if (bld?.inside(x, z, 0.3f) == true) continue
        val ox = x; val oz = z; val ofx = fx; val ofz = fz; val k = kind
        prop(x, z) { vb, tm ->
            val y0 = ground(ox, oz, 0.6f, tm)
            when (k) {
                Features.BUS_SHELTER -> { busShelter(vb, ox, oz, y0, ofx, ofz); busSign(vb, ox - ofz * 2.1f + ofx * 0.6f, oz + ofx * 2.1f + ofz * 0.6f, y0, -ofz, ofx) }
                Features.SHELTER_PT -> busShelter(vb, ox, oz, y0, ofx, ofz)
                Features.BUS_SIGN -> busSign(vb, ox, oz, y0, -ofz, ofx)
                Features.BENCH -> bench(vb, ox, oz, y0, ofx, ofz)
                Features.HUT -> hut(vb, ox, oz, y0, ofx, ofz, if (p.size > 0.8f) p.size.coerceIn(1.3f, 4f) else 1.8f)
                Features.CROSS -> wayCross(vb, ox, oz, y0, ofx, ofz)
                Features.SHRINE -> shrine(vb, ox, oz, y0, ofx, ofz)
            }
        }
    }
}

// ---------------- Tankstellen ----------------

/** Quader: Mitte (x, z), Längsachse (ux, uz), halbe Länge l und Breite w, von y0 bis y1 */
internal fun Land.box(vb: VB, x: Float, z: Float, ux: Float, uz: Float, l: Float, w: Float, y0: Float, y1: Float, c: FloatArray) {
    val vx = -uz; val vz = ux
    fun p(u: Float, v: Float, y: Float) = floatArrayOf(x + ux * u + vx * v, y, z + uz * u + vz * v)
    val cs = arrayOf(-l to -w, l to -w, l to w, -l to w)
    for (k in 0 until 4) {
        val (u0, v0) = cs[k]; val (u1, v1) = cs[(k + 1) % 4]
        val mu = (u0 + u1) / 2; val mv = (v0 + v1) / 2
        val nl = sqrt(mu * mu + mv * mv).coerceAtLeast(1e-3f)
        val n = floatArrayOf((ux * mu + vx * mv) / nl, 0f, (uz * mu + vz * mv) / nl)
        Props.quad(vb, p(u0, v0, y0), p(u1, v1, y0), p(u1, v1, y1), p(u0, v0, y1), n, c)
    }
    Props.quad(vb, p(-l, -w, y1), p(l, -w, y1), p(l, w, y1), p(-l, w, y1), floatArrayOf(0f, 1f, 0f), c)
}

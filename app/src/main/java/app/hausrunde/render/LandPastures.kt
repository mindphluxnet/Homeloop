package app.hausrunde.render

import app.hausrunde.geo.Buildings
import app.hausrunde.geo.Pasture
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// Landschaft: Weiden mit Zaun und Tieren

/** Zäune und Tiere nur so nah an der Strecke (weiter weg sind sie nicht zu erkennen) */
private const val FENCE_REACH = 400f
private const val ANIMAL_REACH = 350f

/** Zaunarten: Holzpfähle mit Draht, Pferdezaun mit hellem Band, hoher Gehegezaun */
private const val WIRE = 0
private const val TAPE = 1
private const val GAME = 2
/** Mauer (Steinmauer) und Zaun aus OSM-Linien */
private const val WALL = 3
private const val OSM_FENCE = 4
private val STONE = floatArrayOf(0.50f, 0.48f, 0.44f)

/** Fläche je Tier in m², nach Tierart ([Pasture.COW] …) */
private val SPACE = floatArrayOf(0f, 1800f, 1500f, 500f, 800f)
private const val MAX_ANIMALS = 14

private val POST = floatArrayOf(0.40f, 0.31f, 0.22f)
private val STRAND = floatArrayOf(0.45f, 0.45f, 0.43f)
private val TAPE_WHITE = floatArrayOf(0.85f, 0.85f, 0.80f)

/**
 * Zaun entlang der Umrisse (in Stücken von höchstens 3,2 m, nicht über Wege, durch Häuser oder doppelt an
 * gemeinsamen Grenzen) und Tiere an festen Zufallsplätzen in der Fläche.
 */
internal fun Land.pastures(list: List<Pasture>, bld: Buildings?, onRoad: (Float, Float, Float) -> Boolean) {
    val done = HashSet<Long>()
    var segments = 0; var animals = 0
    fun free(x: Float, z: Float, side: Float): Boolean {
        height(x, z, idx, tmp)
        return tmp[1] >= idx.half(tmp[4].toInt()) + side && !onRoad(x, z, side * 0.6f) && bld?.inside(x, z, 0.3f) != true
    }
    for (p in list) {
        val style = when (p.animal) { Pasture.HORSE -> TAPE; Pasture.DEER -> GAME; else -> WIRE }
        for ((xs, zs) in p.rings) fenceLine(xs, zs, ring = true, wrap = true, ok = { x, z -> free(x, z, 1.2f) }) { x0, z0, x1, z1 ->
            // Mitte auf 1 m gerundet: dieselbe Grenze zweier Weiden nur einmal
            val mx = (x0 + x1) / 2; val mz = (z0 + z1) / 2
            if (done.add(key(Math.round(mx), Math.round(mz)))) {
                val l = tile(fences, mx, mz)
                l.add(x0, z0, x1, z1); l.add(style.toFloat(), 0f, 0f, 0f)
                segments++
            }
        }
        animals += herd(p, bld, onRoad)
    }
    if (list.isNotEmpty()) android.util.Log.i("Hausrunde", "Weiden: ${list.size} Flächen, $segments Zaunstücke, $animals Tiere")
}

/** Tiere einer Weide: Anzahl nach Fläche, Plätze mit Abstand zu Zaun und untereinander; liefert die Anzahl */
private fun Land.herd(p: Pasture, bld: Buildings?, onRoad: (Float, Float, Float) -> Boolean): Int {
    if (p.animal == Pasture.NONE || p.rings.isEmpty()) return 0
    var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var z0 = Float.MAX_VALUE; var z1 = -Float.MAX_VALUE
    var area = 0f
    for ((xs, zs) in p.rings) {
        var a = 0f
        for (j in xs.indices) {
            val k = (j + 1) % xs.size
            a += (xs[j] - xs[0]) * (zs[k] - zs[0]) - (xs[k] - xs[0]) * (zs[j] - zs[0])
            x0 = minOf(x0, xs[j]); x1 = maxOf(x1, xs[j]); z0 = minOf(z0, zs[j]); z1 = maxOf(z1, zs[j])
        }
        // innere Ringe sind selten; ihr Anteil zählt bei der Anzahl mit
        area += abs(a) / 2
    }
    val want = (area / SPACE[p.animal]).toInt().coerceIn(1, MAX_ANIMALS)
    /** in der Fläche (gerade/ungerade) und mindestens [margin] vom Zaun */
    fun inside(x: Float, z: Float, margin: Float): Boolean {
        var inside = false
        for ((xs, zs) in p.rings) for (j in xs.indices) {
            val k = (j + 1) % xs.size
            val ax = xs[j]; val az = zs[j]; val dx = xs[k] - ax; val dz = zs[k] - az
            val t = (((x - ax) * dx + (z - az) * dz) / (dx * dx + dz * dz).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
            val qx = ax + dx * t - x; val qz = az + dz * t - z
            if (qx * qx + qz * qz < margin * margin) return false
            if ((az <= z) != (zs[k] <= z) && ax + (z - az) * dx / dz > x) inside = !inside
        }
        return inside
    }
    val rnd = java.util.Random(p.id)
    val placed = ArrayList<FloatArray>()
    // eine Herde hält zusammen: die meisten Plätze in der Nähe eines schon stehenden Tiers
    var tries = 0
    while (placed.size < want && tries++ < want * 40) {
        val near = if (placed.isNotEmpty() && rnd.nextFloat() < 0.6f) placed[rnd.nextInt(placed.size)] else null
        val x = if (near != null) near[0] + (rnd.nextFloat() - 0.5f) * 14f else x0 + rnd.nextFloat() * (x1 - x0)
        val z = if (near != null) near[1] + (rnd.nextFloat() - 0.5f) * 14f else z0 + rnd.nextFloat() * (z1 - z0)
        if (!inside(x, z, 1.8f) || placed.any { (it[0] - x) * (it[0] - x) + (it[1] - z) * (it[1] - z) < 10f }) continue
        if (idx.nearest(x, z) > ANIMAL_REACH) continue
        height(x, z, idx, tmp)
        if (tmp[1] < idx.half(tmp[4].toInt()) + 3f || onRoad(x, z, 2f) || bld?.inside(x, z, 1.5f) == true) continue
        placed.add(floatArrayOf(x, z))
        val yaw = rnd.nextFloat() * 2 * Math.PI.toFloat()
        val grazing = rnd.nextFloat() < 0.65f
        val coat = rnd.nextInt(1000)
        // Herde einheitlich in der Rasse, die Fellfarbe einzelner Tiere wechselt
        val breed = (((p.id * 40503L) ushr 7).toInt() and 0xFF)
        val size = 0.9f + 0.18f * rnd.nextFloat()
        prop(x, z) { vb, tm ->
            height(x, z, idx, tm)
            animal(vb, p.animal, x, tm[0], z, cos(yaw), sin(yaw), size, grazing, breed, coat)
        }
    }
    return placed.size
}

/** Mauern und Zäune aus OSM-Linien: Stücke von höchstens 3,2 m; weg von Wegen/Häusern (direkt an der Straße flimmert es nur) */
internal fun Land.barriers(walls: List<app.hausrunde.geo.Features.Path>, fenceWays: List<app.hausrunde.geo.Features.Path>, bld: Buildings?, onRoad: (Float, Float, Float) -> Boolean) {
    var n = 0
    fun free(x: Float, z: Float): Boolean {
        height(x, z, idx, tmp)
        return tmp[1] >= idx.half(tmp[4].toInt()) + 2.5f && !onRoad(x, z, 2.5f) && bld?.inside(x, z, 0.3f) != true
    }
    fun add(list: List<app.hausrunde.geo.Features.Path>, style: Int) {
        for (p in list) {
            val last = p.x.size - 1
            // geschlossener Weg (Einfriedung): Läufe auch über den Anfangspunkt hinweg
            val closed = last > 1 && abs(p.x[0] - p.x[last]) < 0.05f && abs(p.z[0] - p.z[last]) < 0.05f
            fenceLine(p.x, p.z, ring = false, wrap = closed, ok = ::free) { x0, z0, x1, z1 ->
                val l = tile(fences, (x0 + x1) / 2, (z0 + z1) / 2)
                l.add(x0, z0, x1, z1); l.add(style.toFloat(), 0f, 0f, 0f)
                n++
            }
        }
    }
    add(walls, WALL); add(fenceWays, OSM_FENCE)
    if (n > 0) android.util.Log.i("Hausrunde", "Mauern/Zäune aus OSM: $n Stücke")
}

/** Kürzester Zaunlauf in m: einzelne Reste zwischen Strecke, Wegen und Häusern sähen wie abgebrochene Zaunstücke aus */
private const val MIN_RUN = 8f

/**
 * Zaunlinie in Stücken von höchstens 3,2 m; [ok] prüft die Mitte jedes Stücks (dazu höchstens [FENCE_REACH] von
 * der Strecke). An [put] gehen nur zusammenhängende Läufe ab [MIN_RUN]: Wo der Zaun knapp an der Grenze zur
 * Straße entlangläuft, bleiben sonst einzelne Stücke stehen. [ring]: Kante vom letzten zum ersten Punkt dazu;
 * [wrap]: geschlossene Linie, ein Lauf geht über den Anfangspunkt hinweg.
 */
private fun Land.fenceLine(xs: FloatArray, zs: FloatArray, ring: Boolean, wrap: Boolean, ok: (Float, Float) -> Boolean,
                           put: (Float, Float, Float, Float) -> Unit) {
    val pcs = FloatList() // je Stück x0, z0, x1, z1; NaN = Lücke
    fun gap() = pcs.add(Float.NaN, Float.NaN, Float.NaN, Float.NaN)
    for (j in 0 until if (ring) xs.size else xs.size - 1) {
        val k = (j + 1) % xs.size
        val ax = xs[j]; val az = zs[j]; val bx = xs[k]; val bz = zs[k]
        val len = sqrt((bx - ax) * (bx - ax) + (bz - az) * (bz - az))
        if (len < 0.05f) continue
        if (idx.nearest((ax + bx) / 2, (az + bz) / 2) > FENCE_REACH + len / 2) { gap(); continue }
        val c = (len / 3.2f).toInt() + 1
        for (s in 0 until c) {
            val x0 = ax + (bx - ax) * s / c; val z0 = az + (bz - az) * s / c
            val x1 = ax + (bx - ax) * (s + 1) / c; val z1 = az + (bz - az) * (s + 1) / c
            val mx = (x0 + x1) / 2; val mz = (z0 + z1) / 2
            if (idx.nearest(mx, mz) > FENCE_REACH || !ok(mx, mz)) gap() else pcs.add(x0, z0, x1, z1)
        }
    }
    val n = pcs.n / 4
    val a = pcs.a
    // geschlossen: an einer Lücke beginnen, damit kein Lauf am Anfangspunkt zerschnitten wird
    val start = if (wrap) (0 until n).firstOrNull { a[it * 4].isNaN() } ?: 0 else 0
    var from = -1; var run = 0f
    fun flush(to: Int) {
        if (run >= MIN_RUN) for (t in from until to) { val i = (start + t) % n * 4; put(a[i], a[i + 1], a[i + 2], a[i + 3]) }
        from = -1; run = 0f
    }
    for (t in 0 until n) {
        val i = (start + t) % n * 4
        if (a[i].isNaN()) { if (from >= 0) flush(t); continue }
        if (from < 0) from = t
        run += sqrt((a[i + 2] - a[i]) * (a[i + 2] - a[i]) + (a[i + 3] - a[i + 1]) * (a[i + 3] - a[i + 1]))
    }
    if (from >= 0) flush(n)
}

/** Zaunstücke einer Kachel (ax, az, bx, bz, Zaunart, 3 × leer) auf dem Geländenetz: Pfahl am Anfang, Drähte bis zum Ende */
internal fun fences(vb: VB, l: FloatList, mesh: (Float, Float) -> Float) {
    var k = 0
    while (k < l.n) {
        val ax = l.a[k]; val az = l.a[k + 1]; val bx = l.a[k + 2]; val bz = l.a[k + 3]; val style = l.a[k + 4].toInt()
        k += 8
        val ya = mesh(ax, az); val yb = mesh(bx, bz)
        if (style == WALL) {
            // Mauer: zwei übereinander liegende Balken (0,4 m dick, ~0,9 m hoch), Fuß etwas im Boden
            for (at in floatArrayOf(0.2f, 0.65f))
                Props.beam(vb, floatArrayOf(ax, ya + at, az), floatArrayOf(bx, yb + at, bz), 0.45f, STONE)
            continue
        }
        val h = if (style == GAME) 2.0f else 1.15f
        fun post(x: Float, z: Float, y: Float) = Props.beam(vb, floatArrayOf(x, y - 0.3f, z), floatArrayOf(x, y + h, z), 0.11f, POST)
        post(ax, az, ya); post(bx, bz, yb)
        fun strand(at: Float, w: Float, c: FloatArray) = Props.beam(vb, floatArrayOf(ax, ya + at, az), floatArrayOf(bx, yb + at, bz), w, c)
        when (style) {
            TAPE -> { strand(0.65f, 0.045f, TAPE_WHITE); strand(1.05f, 0.045f, TAPE_WHITE) }
            GAME -> for (q in 1..4) strand(q * 0.47f, 0.022f, STRAND)
            OSM_FENCE -> { strand(0.5f, 0.03f, STRAND); strand(0.9f, 0.03f, STRAND) }
            else -> { strand(0.55f, 0.025f, STRAND); strand(0.98f, 0.025f, STRAND) }
        }
    }
}

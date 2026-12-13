package app.hausrunde.render

import app.hausrunde.geo.Buildings
import app.hausrunde.geo.Crossing
import app.hausrunde.geo.Features
import app.hausrunde.geo.Pasture
import app.hausrunde.geo.Way
import app.hausrunde.route.Route
import app.hausrunde.sim.Sim
import java.nio.ByteBuffer
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Landschaftselemente aus [Features] für [World]: Bäume und Hecken je Geländekachel, Bauwerke und Ampeln als
 * Bauaufträge je Kachel (landen im Gebäudepuffer), Windradtürme und Hochspannungsmasten als weit sichtbare
 * Stücke je Kilometerzelle, Gondeln/Rotoren als Instanzen (der Shader dreht sie). Straßenlaternen: kartierte
 * (highway=street_lamp) und entlang beleuchteter Wege (lit=yes) verteilte; [lamps] sind ihre Lichtpunkte.
 * [onRoad]: liegt der Punkt (mit Abstand) auf einem Kartenweg?
 */
internal class Land(internal val route: Route, internal val idx: RouteIndex, f: Features?, bld: Buildings?, stops: List<Features.OnRoute>,
                    litWays: List<Way>, rails: List<Way>, crossings: List<Crossing>, marks: List<Features.MarkOnRoute>,
                    internal val nearWay: (Float, Float, Float, Int) -> FloatArray?, onRoad: (Float, Float, Float) -> Boolean,
                    pastures: List<Pasture> = emptyList()) {
    /** je Kachel: (x, z, Art 0 Nadel/1 Laub, Größe) */
    val trees = HashMap<Long, FloatList>()
    /** je Kachel: Heckenstücke (ax, az, bx, bz) */
    val hedges = HashMap<Long, FloatList>()
    /** je Kachel: Weidezäune (ax, az, bx, bz, Zaunart, 3 × leer) */
    val fences = HashMap<Long, FloatList>()
    /** je Kachel: Bauaufträge in den Gebäudepuffer (Puffer, tmp mit 8 Werten) */
    val props = HashMap<Long, ArrayList<(VB, FloatArray) -> Unit>>()
    var rotors: ByteBuffer? = null; internal set
    var rotorCount = 0; internal set
    /** Lichtpunkte der Laternen (x, y, z, 0) */
    val lamps = FloatList()
    internal val farTris = HashMap<Long, VB>()
    internal val farLines = HashMap<Long, VB>()
    internal val tmp = FloatArray(8)

    init {
        if (f != null) {
            for (r in f.treeRows) along(r.x, r.z, 8f) { x, z, k ->
                val h = Noise.hash(x, z, 51)
                tile(trees, x, z).add(x + (h - 0.5f), z + (Noise.hash(x, z, 52) - 0.5f), 1f, 8f + 5f * h)
            }
            for (t in f.trees) tile(trees, t.x, t.z).add(t.x, t.z, if (t.conifer) 0f else 1f, (if (t.conifer) 10f else 8f) + 6f * Noise.hash(t.x, t.z, 53))
            for (h in f.hedges) for (j in 0 until h.x.size - 1) {
                val ax = h.x[j]; val az = h.z[j]; val bx = h.x[j + 1]; val bz = h.z[j + 1]
                val len = sqrt((bx - ax) * (bx - ax) + (bz - az) * (bz - az))
                val n = (len / 6f).toInt() + 1
                for (k in 0 until n) {
                    val t0 = k.toFloat() / n; val t1 = (k + 1f) / n
                    val x0 = ax + (bx - ax) * t0; val z0 = az + (bz - az) * t0
                    val x1 = ax + (bx - ax) * t1; val z1 = az + (bz - az) * t1
                    tile(hedges, (x0 + x1) / 2, (z0 + z1) / 2).add(x0, z0, x1, z1)
                }
            }
            for (t in f.towers) if (idx.nearest(t.x, t.z) < 900f) prop(t.x, t.z) { vb, tm -> tower(vb, t, tm) }
            turbines(f.turbines)
            for (l in f.lines) powerLine(l)
        }
        if (bld != null) churches(bld, f?.towers ?: emptyList())
        for (s in stops) {
            val p = route.at(s.at - Sim.STOP_BACK)
            prop(p.x, p.z) { vb, _ -> sign(vb, s) }
        }
        pastures(pastures, bld, onRoad)
        if (f != null) barriers(f.walls, f.fenceWays, bld, onRoad)
        streetLamps(f?.lamps ?: emptyList(), litWays, bld, onRoad)
        levelCrossings(rails, crossings)
        f?.pois?.let { pois(it, bld) }
        f?.fuels?.let { l -> for (fl in l) fuel(fl, bld) }
        for (m in marks) roadMark(m)
        if (marks.isNotEmpty()) app.hausrunde.Hub.ble.log("Markierungen: " + marks.joinToString {
            String.format(java.util.Locale.GERMANY, "%s %.2f km", if (it.kind == Features.ZEBRA) "Zebra" else "Vorfahrt", it.at / 1000) })
    }

    fun far(): List<World.Far> = (farTris.keys + farLines.keys).toSet().also {
        android.util.Log.i("Hausrunde", "Land: ${it.size} Fernzellen, ${farTris.values.sumOf { v -> v.count }} Dreiecks-Ecken, " +
            "${farLines.values.sumOf { v -> v.count }} Seil-Ecken, $rotorCount Rotoren, ${lamps.n / 4} Laternen, ${props.values.sumOf { v -> v.size }} Bauaufträge")
    }.map { k ->
        val t = farTris[k]; val l = farLines[k]
        // Anzahl vor finish() lesen (danach steht die Position auf 0)
        val tc = t?.count ?: 0; val lc = l?.count ?: 0
        World.Far(((k shr 32).toInt() + 0.5f) * FAR_CELL, (k.toInt() + 0.5f) * FAR_CELL,
            if (tc > 0) t!!.finish() else null, tc, if (lc > 0) l!!.finish() else null, lc)
    }

    internal fun key(a: Int, b: Int) = (a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)
    internal fun tile(m: HashMap<Long, FloatList>, x: Float, z: Float) =
        m.getOrPut(key(floor(x / World.TILE).toInt(), floor(z / World.TILE).toInt())) { FloatList() }
    internal fun prop(x: Float, z: Float, f: (VB, FloatArray) -> Unit) {
        props.getOrPut(key(floor(x / World.TILE).toInt(), floor(z / World.TILE).toInt())) { ArrayList() }.add(f)
    }
    internal fun farKey(x: Float, z: Float) = key(floor(x / FAR_CELL).toInt(), floor(z / FAR_CELL).toInt())

    /** Punkte alle [step] m entlang einer Linie */
    internal inline fun along(xs: FloatArray, zs: FloatArray, step: Float, f: (Float, Float, Int) -> Unit) {
        var carry = 0f; var k = 0
        for (j in 0 until xs.size - 1) {
            val dx = xs[j + 1] - xs[j]; val dz = zs[j + 1] - zs[j]
            val len = sqrt(dx * dx + dz * dz)
            var s = carry
            while (s < len) { f(xs[j] + dx * s / len, zs[j] + dz * s / len, k++); s += step }
            carry = s - len
        }
    }

    /** tiefster Geländepunkt unter einer Grundfläche mit Radius r */
    internal fun ground(x: Float, z: Float, r: Float, tm: FloatArray): Float {
        var lo = Float.MAX_VALUE
        for ((dx, dz) in arrayOf(0f to 0f, r to 0f, -r to 0f, 0f to r, 0f to -r)) {
            height(x + dx, z + dz, idx, tm); lo = min(lo, tm[0])
        }
        return lo
    }

    companion object {
        const val FAR_CELL = 1000f
        /** Laternen nur so weit neben der Strecke */
        internal const val LAMP_REACH = 300f
        internal val LAMP_POLE = floatArrayOf(0.36f, 0.38f, 0.39f)
        internal val LAMP_HEAD = floatArrayOf(0.30f, 0.31f, 0.33f)
        internal val LAMP_LENS = floatArrayOf(0.82f, 0.82f, 0.80f)
        internal val ISLAND = floatArrayOf(0.70f, 0.70f, 0.68f)
        internal val PUMP = floatArrayOf(0.88f, 0.88f, 0.86f)
        internal val PRICE = floatArrayOf(0.12f, 0.12f, 0.14f)
        internal val MARK_WHITE = floatArrayOf(0.92f, 0.92f, 0.9f)
        internal val FRAME = floatArrayOf(0.30f, 0.31f, 0.33f)
        internal val GLASS = floatArrayOf(0.55f, 0.64f, 0.68f)
        internal val ROOF_DARK = floatArrayOf(0.26f, 0.27f, 0.29f)
        internal val WOOD = floatArrayOf(0.50f, 0.36f, 0.22f)
        internal val WOOD_DARK = floatArrayOf(0.36f, 0.26f, 0.18f)
        internal val ROOF_HUT = floatArrayOf(0.30f, 0.22f, 0.18f)
        internal val STONE = floatArrayOf(0.62f, 0.60f, 0.56f)
        internal val BUS_GREEN = floatArrayOf(0.08f, 0.48f, 0.24f)
        internal val BUS_YELLOW = floatArrayOf(0.98f, 0.84f, 0.10f)
        internal val CROSSING_PANEL = floatArrayOf(0.44f, 0.44f, 0.43f)
        internal val STEEL = floatArrayOf(0.62f, 0.60f, 0.58f)
        internal val SIGN_RED = floatArrayOf(0.80f, 0.08f, 0.07f)
        internal val SIGN_WHITE = floatArrayOf(0.94f, 0.94f, 0.92f)
        /** Seil k ↔ Seil auf der anderen Seite (Reihenfolge wie in [pylon]) */
        internal val MIRROR = intArrayOf(1, 0, 3, 2, 4)
        internal val WHITE = floatArrayOf(0.88f, 0.89f, 0.90f)
        internal val POLE_WOOD = floatArrayOf(0.34f, 0.27f, 0.20f)
        internal val INSULATOR = floatArrayOf(0.85f, 0.85f, 0.82f)
        internal val ENERCON = arrayOf(
            floatArrayOf(0.14f, 0.36f, 0.22f), floatArrayOf(0.26f, 0.50f, 0.32f), floatArrayOf(0.46f, 0.66f, 0.48f), floatArrayOf(0.68f, 0.80f, 0.70f),
        )
        internal val SILO_COL = arrayOf(
            floatArrayOf(0.70f, 0.72f, 0.74f), floatArrayOf(0.25f, 0.38f, 0.30f), floatArrayOf(0.24f, 0.32f, 0.46f),
            floatArrayOf(0.66f, 0.64f, 0.60f), floatArrayOf(0.78f, 0.79f, 0.80f),
        )
        internal val STEEPLE_WALL = arrayOf(
            floatArrayOf(0.74f, 0.68f, 0.56f), floatArrayOf(0.58f, 0.34f, 0.26f), floatArrayOf(0.86f, 0.84f, 0.78f), floatArrayOf(0.66f, 0.62f, 0.54f),
        )
        internal val SIGNAL = arrayOf(floatArrayOf(1f, 0.10f, 0.06f), floatArrayOf(1f, 0.62f, 0.05f), floatArrayOf(0.10f, 1f, 0.45f))
    }
}

package app.hausrunde.render

import app.hausrunde.geo.Areas
import app.hausrunde.geo.Buildings
import app.hausrunde.geo.Dem
import app.hausrunde.geo.Features
import app.hausrunde.geo.Way
import app.hausrunde.route.Route
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.floor

/**
 * Erzeugt Gelände (Kacheln), Bäume (Instanzen) und Straße (Stücke) als CPU-Puffer.
 * Hochladen übernimmt [WorldRenderer].
 */
class World private constructor(
    val tiles: List<Tile>, val roads: List<Piece>,
    /** hohe Teile (Windradtürme, Masten mit Leitungen) je Kilometerzelle */
    val far: List<Far>,
    /** Windräder: Instanzen (Nabe x, y, z, Rotorradius) für Gondel und Rotor */
    val rotors: ByteBuffer?, val rotorCount: Int,
    /** Lichtpunkte der Straßenlaternen (x, y, z, 0) */
    val lamps: FloatArray,
) {
    /** Diagnose fürs Log */
    var info = ""

    /**
     * Diagnose: Höhen bei (x, z) – Gelände, Abstand zur Strecke, Fahrbahnhöhe dort, Höhenmodell roh und an die
     * Strecke angeglichen, Versatz Strecke − Modell (alles in Darstellungshöhen)
     */
    var probe: ((Float, Float) -> FloatArray)? = null
    /** Diagnose: gezeichnete Nebenwege um (x, z) bis r m (siehe [Net.describeNear]) */
    var roadsNear: ((Float, Float, Float) -> List<String>)? = null

    /** verts: Dreiecke; lines: Linienpaare (Leiterseile) */
    class Far(val cx: Float, val cz: Float, val verts: ByteBuffer?, val count: Int, val lines: ByteBuffer?, val lineCount: Int)

    /** Gelände- oder Straßenstück mit Mittelpunkt für die Sichtprüfung. */
    /**
     * trees[k]/treeCounts[k]: Instanzen (x, y, z, Größe) je Baumart (0 = Nadel-, 1 = Laubbaum); die ersten
     * treeBase[k] auch aus der Ferne, der Rest (dichter Wald) nur aus der Nähe
     */
    /** roads/roadCount: Nebenstraßen aus den Kartendaten in dieser Kachel (oder null) */
    class Tile(
        val cx: Float, val cy: Float, val cz: Float, val verts: ByteBuffer, val trees: Array<ByteBuffer?>, val treeCounts: IntArray, val treeBase: IntArray,
        val roads: ByteBuffer?, val roadCount: Int, val houses: ByteBuffer?, val houseCount: Int,
        /** Wasserspiegel (Dreiecke, [Gl.MAT_WATER]) oder null */
        val water: ByteBuffer? = null, val waterCount: Int = 0,
        /** Dreiecke des Geländes (Indizes in [verts], an Straßen verfeinert) */
        val index: ByteBuffer? = null, val indexCount: Int = 0,
        /** Fahrbahnen der Strecke (über den übrigen gezeichnet) */
        val main: ByteBuffer? = null, val mainCount: Int = 0,
    ) {
        /** dieselbe Kachel mit Puffern in [a] (außerhalb des Java-Heaps) */
        fun keptIn(a: Arena) = Tile(cx, cy, cz, a.keep(verts), Array(trees.size) { trees[it]?.let(a::keep) }, treeCounts, treeBase,
            roads?.let(a::keep), roadCount, houses?.let(a::keep), houseCount, water?.let(a::keep), waterCount,
            index?.let(a::keep), indexCount, main?.let(a::keep), mainCount)
    }
    class Piece(val cx: Float, val cy: Float, val cz: Float, val verts: ByteBuffer, val count: Int, val from: Double, val to: Double)

    companion object {
        const val TILE = 192f
        const val CELL = 12f
        const val N = (TILE / CELL).toInt() // Zellen je Kante
        internal const val REACH = 450f
        internal const val BUCKET = 64f
        internal const val ROAD_HALF = 3.5f
        /** Gitter für die Rohhöhen des Höhenmodells (m) und Blockgröße (2^RAW_SHIFT Punkte je Kante) */
        internal const val RAW_STEP = 8f
        internal const val RAW_SHIFT = 5

        /** dem/ways: echte Höhen bzw. Nebenstraßen (verdichtet, ohne die Strecke selbst), falls vorhanden */
        /** relief: Überhöhung, mit der [route] schon erzeugt wurde (siehe [Route.exaggerated]); gilt hier fürs Höhenmodell */
        /** litWays: beleuchtete Wege (alle, auch unter der Strecke) für Straßenlaternen */
        /** rails: Gleise (unverdichtet, für Bahnübergänge der Strecke); sie stecken verdichtet auch in [ways] */
        /** masts: eingetragene Oberleitungsmasten (x, z); dazwischen ergänzt [Net] welche */
        fun build(route: Route, dem: Dem?, ways: List<Way>, areas: Areas?, buildings: Buildings?, features: Features?,
                  stops: List<Features.OnRoute>, litWays: List<Way> = emptyList(), relief: Float = 1f,
                  rails: List<Way> = emptyList(), crossings: List<app.hausrunde.geo.Crossing> = emptyList(),
                  marks: List<Features.MarkOnRoute> = emptyList(), log: (String) -> Unit = {},
                  arena: Arena, graph: app.hausrunde.geo.RoadGraph? = null, edgeProf: ((Int) -> Pair<FloatArray, FloatArray>)? = null,
                  routeEdges: BooleanArray? = null, masts: List<FloatArray> = emptyList(),
                  progress: (Float) -> Unit): World {
            val t0 = System.currentTimeMillis()
            val rt = Runtime.getRuntime()
            fun mem(what: String) = log("Welt $what: ${(rt.totalMemory() - rt.freeMemory()) shr 20} MB belegt, ${(System.currentTimeMillis() - t0) / 1000} s")
            mem("Start")
            val idx = RouteIndex(route, dem, relief, areas?.tester(Areas.PARKING or Areas.RETAIL))
            // Netzkanten mit Darstellungshöhen (Fahrbahnen und Gelände aus denselben Linien)
            val lines = if (graph != null && edgeProf != null) {
                val r0 = route.minH
                RoadLines(graph, edgeProf) { h -> r0 + (h - r0) * relief }
            } else null
            if (lines != null) mem("nach Straßenlinien")
            // ein Straßennetz für alles (Strecke, Abzweige, Nebenstraßen); ohne Netz nur die Strecke
            val roads = if (graph != null && lines != null) Roads(graph, lines, routeEdges).also { log(it.stats); mem("nach Straßennetz") } else null
            // Gelände an allen Straßen (Netzkanten wie gezeichnet + die Strecke), nur mit Höhenmodell
            if (dem != null) {
                idx.ground = Ground(route, lines, roads?.let { r -> { e: Int, x: Float, z: Float, h: Float -> r.surface(e, x, z, h) } })
                mem("nach Gelände-Straßen")
            }
            // benötigte Kacheln
            // Gebäude je Kachel (nach Mittelpunkt)
            val houses = HashMap<Long, ArrayList<Buildings.B>>()
            buildings?.list?.forEach { b -> houses.getOrPut(key(floor(b.x / TILE).toInt(), floor(b.z / TILE).toInt())) { ArrayList() }.add(b) }
            val keys = HashSet<Long>()
            val r = REACH + TILE
            var i = 0
            while (i < route.n) {
                val x0 = floor((route.x[i] - r) / TILE).toInt(); val x1 = floor((route.x[i] + r) / TILE).toInt()
                val z0 = floor((route.z[i] - r) / TILE).toInt(); val z1 = floor((route.z[i] + r) / TILE).toInt()
                for (tx in x0..x1) for (tz in z0..z1) keys.add(key(tx, tz))
                i += 10
            }
            val want = keys.filter { k ->
                val cx = (k shr 32).toInt() * TILE + TILE / 2; val cz = k.toInt() * TILE + TILE / 2
                idx.nearest(cx, cz) < REACH + TILE * 0.71f
            }
            // Gewässer: Spiegelhöhe aus dem Gelände am Ufer, nur Uferpunkte bis zwei Kacheln um die Welt
            val around = HashSet<Long>()
            for (k in want) { val tx = (k shr 32).toInt(); val tz = k.toInt(); for (a in -2..2) for (b in -2..2) around.add(key(tx + a, tz + b)) }
            val water = areas?.let { a ->
                Water(a, { x, z -> key(floor(x / TILE).toInt(), floor(z / TILE).toInt()) in around }) { x, z ->
                    // Ufer aus dem Höhenmodell, nicht aus dem an Straßen angepassten Gelände (Dammböschungen an
                    // Brückenrampen höben den Spiegel sonst bis fast unter die Brücke)
                    val d = if (idx.ground != null) idx.dem(x, z) else Float.NaN
                    if (!d.isNaN()) d else FloatArray(8).also { t -> height(x, z, idx, t) }[0]
                }.takeIf { !it.isEmpty }
            }
            mem("nach Wasser")
            // ab hier liefert height() das Gelände mit Ufern (Wege, Bänke, Bäume, Brücken)
            idx.water = water
            val net = Net(ways, idx, masts)
            if (net.mastCount.any { it > 0 }) log("Oberleitung: ${net.mastCount[0]} eingetragene, ${net.mastCount[1]} ergänzte Masten")
            // Läden: Halle mit einem shop-Punkt darin oder auf einer Einzelhandelsfläche bekommt eine Ladenfront
            if (buildings != null) {
                features?.shops?.forEach { p -> buildings.at(p[0], p[1])?.let { if (it.type == Buildings.INDUSTRY) it.sub = Buildings.SUB_RETAIL } }
                if (areas != null) for (b in buildings.list) if (b.type == Buildings.INDUSTRY && b.sub == Buildings.SUB_HALL &&
                    areas.mask(b.x - 2f, b.z - 2f, 4f, 1).at(b.x, b.z) and Areas.RETAIL != 0) b.sub = Buildings.SUB_RETAIL
            }
            mem("nach Wegen")
            val land = Land(route, idx, features, buildings, stops, litWays, rails, crossings, marks, { x, z, r, k -> net.nearestWay(x, z, r, k) }, { x, z, m -> net.onRoad(x, z, m) },
                areas?.pastures ?: emptyList())
            mem("nach Landschaft (${want.size} Kacheln)")
            val total = want.size + 1
            val done = AtomicInteger()
            val pool = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceAtLeast(2))
            try {
                val futures = want.map { k ->
                    pool.submit<Tile> {
                        val t = buildTile((k shr 32).toInt(), k.toInt(), idx, net, roads, areas, buildings, houses[k], land, water).keptIn(arena)
                        val dn = done.incrementAndGet()
                        progress(dn.toFloat() / total)
                        t
                    }
                }
                val pieces = buildRoad(route, roads).map { Piece(it.cx, it.cy, it.cz, arena.keep(it.verts), it.count, it.from, it.to) }
                val far = land.far().map { f -> World.Far(f.cx, f.cz, f.verts?.let(arena::keep), f.count, f.lines?.let(arena::keep), f.lineCount) }
                val tiles = futures.map { it.get() }
                progress(1f)
                if (idx.ground != null) log("Gelände: ${refinedCells.getAndSet(0)} Zellen auf 3 m verfeinert")
                fun mb(f: (Tile) -> java.nio.Buffer?) = tiles.sumOf { (f(it)?.capacity() ?: 0).toLong() } shr 20
                log("Kacheln: Gelände ${mb { it.verts }} + ${mb { it.index }} MB, Straßen ${mb { it.roads }} + ${mb { it.main }} MB, " +
                    "Bäume ${tiles.sumOf { t -> t.trees.sumOf { (it?.capacity() ?: 0).toLong() } } shr 20} MB, Häuser ${mb { it.houses }} MB, Wasser ${mb { it.water }} MB")
                mem("fertig")
                // echter Bedarf: ohne noch nicht eingesammelten Müll (die Zahlen oben schwanken mit der Bereinigung)
                rt.gc()
                mem("fertig nach Bereinigung")
                return World(tiles, pieces, far, land.rotors, land.rotorCount, land.lamps.a.copyOf(land.lamps.n)).also { w ->
                    w.roadsNear = { x, z, r -> (roads?.describe(x, z, r) ?: emptyList()) + net.describeNear(x, z, r) }
                    w.probe = { x, z ->
                        val t = FloatArray(8); height(x, z, idx, t)
                        // Höhe des feinen Geländenetzes (3-m-Raster, Dreiecke wie in [TileMesh]), falls die Zelle verfeinert ist
                        val gr = idx.ground
                        val mesh = if (gr == null) Float.NaN else {
                            val g8 = FloatArray(8)
                            val i = floor(x / SUBC); val j = floor(z / SUBC)
                            val fx = x / SUBC - i; val fz = z / SUBC - j
                            fun gh(a: Float, b: Float) = groundHeight((i + a) * SUBC, (j + b) * SUBC, idx, gr, g8)
                            if (fx + fz <= 1f) { val c00 = gh(0f, 0f); c00 + (gh(1f, 0f) - c00) * fx + (gh(0f, 1f) - c00) * fz }
                            else { val c11 = gh(1f, 1f); c11 + (gh(0f, 1f) - c11) * (1 - fx) + (gh(1f, 0f) - c11) * (1 - fz) }
                        }
                        floatArrayOf(t[0], t[1], t[6], idx.dem(x, z), t[5], 0f, mesh)
                    }
                    w.info = "Wasser: ${water?.summary() ?: "keins"}, ${tiles.count { it.water != null }} Kacheln, ${tiles.sumOf { it.waterCount } / 3} Dreiecke; Welt in ${(System.currentTimeMillis() - t0) / 1000} s"
                }
            } finally {
                pool.shutdown()
            }
        }

        internal fun key(tx: Int, tz: Int) = (tx.toLong() shl 32) or (tz.toLong() and 0xFFFFFFFFL)

        /** Höhe des Geländenetzes (wie gezeichnet: Dreiecke a-c-b / b-c-d) aus dem Kachelraster mit Rand. */
        internal const val SUBC = CELL / 4
        /** verfeinerte 12-m-Zellen (Log) */
        internal val refinedCells = java.util.concurrent.atomic.AtomicInteger()

    }


}

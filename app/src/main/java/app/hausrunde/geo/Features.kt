package app.hausrunde.geo

import app.hausrunde.route.Route
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Einzelne Landschaftselemente aus OSM, alle mit echter Lage: Windräder, Hochspannungsleitungen (Masten = Knoten
 * der Leitung), Ampeln und Stoppschilder, Baumreihen, Hecken, Einzelbäume und markante Bauwerke
 * (Wassertürme, Schornsteine, Silos, Tanks, Türme), Straßenlaternen.
 */
class Features private constructor(
    val turbines: List<Turbine>,
    val lines: List<Line>,
    val stops: List<Stop>,
    val treeRows: List<Path>,
    val hedges: List<Path>,
    /** Mauern (barrier=wall, retaining_wall, city_wall) */
    val walls: List<Path>,
    /** Zäune (barrier=fence) */
    val fenceWays: List<Path>,
    val trees: List<Tree>,
    val towers: List<Tower>,
    val lamps: List<Lamp>,
    val pois: List<Poi>,
    val marks: List<Mark>,
    /** Läden (shop=*, Punkte): das Gebäude darum bekommt eine Ladenfront */
    val shops: List<FloatArray>,
    val fuels: List<Fuel>,
) {
    /** Tankstelle: Mitte und halbe Größe der Fläche (0 = nur Punkt) */
    class Fuel(val x: Float, val z: Float, val size: Float)

    /** Fahrbahnmarkierung: Vorfahrt gewähren ([GIVE_WAY]) oder Zebrastreifen ([ZEBRA]); [id]: OSM-Knoten */
    class Mark(val x: Float, val z: Float, val kind: Int, val id: Long = 0, val dir: Int = 0)
    /** Markierung auf der Strecke: Streckenmeter */
    class MarkOnRoute(val at: Double, val kind: Int)

    /**
     * Kleinigkeit am Wegrand: Bushaltestelle (mit/ohne Häuschen), Bank, Schutzhütte, Wegkreuz, Bildstock.
     * [dir]: Blickrichtung in Grad (OSM direction, 0 = Nord) oder NaN; [size]: halbe Größe bei Flächen (0 = Punkt).
     */
    class Poi(val x: Float, val z: Float, val kind: Int, val dir: Float, val size: Float = 0f, val name: String = "")

    /** Nabenhöhe und Rotorradius in m */
    class Turbine(val x: Float, val z: Float, val hub: Float, val radius: Float)
    /** Leitung: Mastpunkte und Masthöhe; [minor]: Niederspannung/Mittelspannung auf Holz- oder Betonmasten */
    class Line(val x: FloatArray, val z: FloatArray, val height: Float, val minor: Boolean = false)
    /**
     * Ampel bzw. Stoppschild; [id]: OSM-Knoten; [dir]: gilt nur in OSM-Wegrichtung (1, direction=forward), nur
     * dagegen (−1, backward) oder unbekannt/beide (0)
     */
    class Stop(val x: Float, val z: Float, val signal: Boolean, val id: Long = 0, val dir: Int = 0)
    class Path(val x: FloatArray, val z: FloatArray)
    class Tree(val x: Float, val z: Float, val conifer: Boolean)
    /** Bauwerk: Art, Höhe, Radius (halbe Breite) */
    class Tower(val x: Float, val z: Float, val kind: Int, val height: Float, val radius: Float)

    /** Straßenlaterne (highway=street_lamp); Höhe in m, falls angegeben */
    class Lamp(val x: Float, val z: Float, val height: Float?)

    /** Ampel bzw. Stoppschild auf der Strecke: Streckenmeter */
    class OnRoute(val at: Double, val signal: Boolean)

    val count get() = turbines.size + lines.size + stops.size + treeRows.size + hedges.size + walls.size + fenceWays.size + trees.size + towers.size + lamps.size + pois.size

    /**
     * Ampeln und Stoppschilder, die auf der Strecke liegen (die Strecke ist auf die OSM-Wege gelegt, Knoten auf
     * dem eigenen Weg liegen also fast genau darauf; ein Stoppschild der kreuzenden Nebenstraße liegt einige Meter
     * daneben). Mehrere Knoten derselben Kreuzung zählen einmal. Ein Stoppschild auf einem quer einmündenden
     * Weg ([ways]), das nur wenige Meter vor der Einmündung steht, gilt nicht für die Strecke.
     */
    fun onRoute(route: Route, ways: List<Way> = emptyList()): List<OnRoute> {
        val out = ArrayList<OnRoute>()
        val own = ownWay(ways, stops.filter { !it.signal }.associate { it.id to it.dir })
        along(route, stops.map { floatArrayOf(it.x, it.z) }) { k, at, hx, hz ->
            val s = stops[k]
            if (s.signal || own(s.id, hx, hz)) out.add(OnRoute(at, s.signal))
        }
        out.sortBy { it.at }
        val merged = ArrayList<OnRoute>()
        for (o in out) {
            val last = merged.lastOrNull()
            if (last != null && o.at - last.at < MERGE) {
                // Ampel schlägt Stoppschild; gehalten wird an der ersten Stelle
                if (o.signal && !last.signal) merged[merged.size - 1] = OnRoute(last.at, true)
                continue
            }
            merged.add(o)
        }
        return merged
    }

    /**
     * Markierungen auf der Strecke; an Ampeln und Stoppstellen keine Haifischzähne. „Vorfahrt gewähren“ einer
     * einmündenden Nebenstraße ([ways]) liegt oft nur 2–3 m neben der Hauptstraße und gilt nicht für die Strecke.
     */
    fun marksOnRoute(route: Route, stops: List<OnRoute>, ways: List<Way> = emptyList()): List<MarkOnRoute> {
        val out = ArrayList<MarkOnRoute>()
        val own = ownWay(ways, marks.filter { it.kind == GIVE_WAY }.associate { it.id to it.dir })
        along(route, marks.map { floatArrayOf(it.x, it.z) }) { k, at, hx, hz ->
            val m = marks[k]
            if (m.kind != GIVE_WAY || own(m.id, hx, hz)) out.add(MarkOnRoute(at, m.kind))
        }
        out.sortBy { it.at }
        val merged = ArrayList<MarkOnRoute>()
        for (o in out) {
            if (o.kind == GIVE_WAY && stops.any { kotlin.math.abs(it.at - o.at) < MERGE }) continue
            if (merged.any { it.kind == o.kind && o.at - it.at < 20.0 }) continue
            merged.add(o)
        }
        return merged
    }

    /**
     * Prüfung, ob ein Knoten auf einem Weg liegt, der an dieser Stelle längs der Strecke (Richtung hx, hz) verläuft
     * und – bei Schildern mit OSM-direction ([ids]: Knoten → Richtung) – in der Fahrtrichtung gilt.
     * Knoten, die in keinem Weg mit Knotenliste vorkommen (frei stehend, fehlende Daten), gelten als auf der Strecke.
     */
    private fun ownWay(ways: List<Way>, ids: Map<Long, Int>): (Long, Float, Float) -> Boolean {
        val want = ids.keys.filter { it != 0L }.toHashSet()
        if (want.isEmpty()) return { _, _, _ -> true }
        // je Knoten die Richtungen der anliegenden Wegstücke, jeweils in OSM-Wegrichtung
        val dirs = HashMap<Long, ArrayList<FloatArray>>()
        for (w in ways) {
            val nd = w.nodes ?: continue
            if (w.crossing) continue
            val sg = if (w.reversed) -1f else 1f
            for (j in nd.indices) {
                if (nd[j] !in want) continue
                val l = dirs.getOrPut(nd[j]) { ArrayList(2) }
                for (o in intArrayOf(j - 1, j + 1)) {
                    if (o < 0 || o >= nd.size) continue
                    val dx = w.x[o] - w.x[j]; val dz = w.z[o] - w.z[j]
                    val d = sqrt(dx * dx + dz * dz)
                    // Richtung des Wegstücks vom Knoten aus, bei o = j − 1 umgedreht
                    val f = sg * (o - j) / d
                    if (d > 0.01f) l.add(floatArrayOf(dx * f, dz * f))
                }
            }
        }
        return { id, hx, hz ->
            val l = dirs[id]
            val dir = ids[id] ?: 0
            l.isNullOrEmpty() || l.any {
                val c = it[0] * hx + it[1] * hz
                kotlin.math.abs(c) > ALONG_COS && (dir == 0 || c * dir > 0f)
            }
        }
    }

    /** Punkte, die auf der Strecke liegen (≤ [MAX_OFF]): je Durchfahrt f(Index, Streckenmeter, Richtung x, z) */
    private fun along(route: Route, pts: List<FloatArray>, f: (Int, Double, Float, Float) -> Unit) {
        for ((k, s) in pts.withIndex()) {
            val sx = s[0]; val sz = s[1]
            for (i in 0 until route.n - 1) {
                val ax = route.x[i]; val az = route.z[i]
                val dx = route.x[i + 1] - ax; val dz = route.z[i + 1] - az
                // grob vorsortieren
                if (kotlin.math.abs(sx - ax) > 12f || kotlin.math.abs(sz - az) > 12f) continue
                val l2 = dx * dx + dz * dz
                val t = if (l2 < 1e-6f) 0f else (((sx - ax) * dx + (sz - az) * dz) / l2).coerceIn(0f, 1f)
                val qx = ax + dx * t - sx; val qz = az + dz * t - sz
                val d = sqrt(qx * qx + qz * qz)
                // jede Durchfahrt (Runde, Hin und Zurück) einzeln
                if (d < MAX_OFF) {
                    val l = sqrt(l2).coerceAtLeast(1e-3f)
                    f(k, i * Route.STEP + t * Route.STEP, dx / l, dz / l)
                }
            }
        }
    }

    companion object {
        const val WATER_TOWER = 0
        const val CHIMNEY = 1
        const val SILO = 2
        const val TANK = 3
        const val TOWER = 4       // Funk-/Aussichtsturm
        const val BELL_TOWER = 5  // Kirchturm

        const val BUS_SHELTER = 0
        const val BUS_SIGN = 1
        const val BENCH = 2
        const val HUT = 3
        const val CROSS = 4
        const val SHRINE = 5
        /** eigens kartiertes Wartehäuschen (amenity=shelter, shelter_type=public_transport) */
        const val SHELTER_PT = 6

        const val GIVE_WAY = 0
        const val ZEBRA = 1

        /** Höchstabstand eines Ampel-/Stoppknotens von der Strecke in m */
        private val WALLS = setOf("wall", "retaining_wall", "city_wall")
        private const val MAX_OFF = 3.5f
        /** Weg verläuft längs der Strecke: Winkel unter etwa 35° */
        private const val ALONG_COS = 0.82f
        /** Knoten näher als das gelten als eine Kreuzung */
        private const val MERGE = 35.0

        /** Overpass-Anweisungen für ein Rechteck r (Korridor) */
        fun query(r: String): String {
            val mm = "[\"man_made\"~\"^(water_tower|chimney|silo|storage_tank|tower)$\"]"
            val cr = "node[\"highway\"=\"crossing\"]"
            return "node[\"highway\"~\"^(traffic_signals|stop|street_lamp|give_way)$\"]$r;node[\"crossing\"=\"traffic_signals\"]$r;" +
                "$cr[\"crossing_ref\"=\"zebra\"]$r;$cr[\"crossing\"=\"zebra\"]$r;$cr[\"crossing:markings\"=\"zebra\"]$r;" +
                "way[\"power\"~\"^(line|minor_line)$\"]$r;" +
                "way[\"natural\"=\"tree_row\"]$r;way[\"barrier\"~\"^(hedge|wall|retaining_wall|city_wall|fence)$\"]$r;node[\"natural\"=\"tree\"]$r;" +
                "node$mm$r;way$mm$r;way[\"building\"~\"^(silo|storage_tank)$\"]$r;" +
                "node[\"highway\"=\"bus_stop\"]$r;node[\"amenity\"=\"bench\"]$r;node[\"amenity\"=\"shelter\"]$r;way[\"amenity\"=\"shelter\"]$r;" +
                "node[\"historic\"~\"^(wayside_cross|wayside_shrine)$\"]$r;node[\"man_made\"=\"cross\"]$r;" +
                "node[\"shop\"]$r;node[\"amenity\"=\"fuel\"]$r;way[\"amenity\"=\"fuel\"]$r;"
        }

        /** Overpass-Anweisungen für Windräder (größerer Umkreis, sie sind weit zu sehen) */
        fun windQuery(r: String) = "node[\"generator:source\"=\"wind\"]$r;way[\"generator:source\"=\"wind\"]$r;"

        /** Rotordurchmesser aus der Typbezeichnung: Nordex N149, Enercon E-138, Vestas V112, Siemens SWT-3.6-120 … */
        private fun modelDiameter(model: String): Float? =
            Regex("""(?:^|[^A-Za-z])(?:[NEVnev]-?|SG ?\d+\.\d+-|SWT-\d+\.\d+-)(\d{2,3})""").find(model)
                ?.groupValues?.get(1)?.toFloatOrNull()?.takeIf { it in 40f..200f }

        /** OSM direction an Stopp-/Vorfahrtsknoten: 1 = forward, −1 = backward, sonst 0 (beide oder Grad) */
        private fun wayDir(tags: JSONObject): Int = when (tags.optString("direction").trim().lowercase()) {
            "forward" -> 1
            "backward" -> -1
            else -> 0
        }

        private fun num(v: String?): Float? = v?.replace(',', '.')?.trim()?.takeWhile { it.isDigit() || it == '.' }?.toFloatOrNull()

        fun parse(json: List<JSONObject>, route: Route): Features {
            val turbines = ArrayList<Turbine>(); val lines = ArrayList<Line>(); val stops = ArrayList<Stop>()
            val rows = ArrayList<Path>(); val hedges = ArrayList<Path>(); val walls = ArrayList<Path>(); val fenceWays = ArrayList<Path>(); val trees = ArrayList<Tree>(); val towers = ArrayList<Tower>()
            val lamps = ArrayList<Lamp>(); val pois = ArrayList<Poi>(); val marks = ArrayList<Mark>()
            val shops = ArrayList<FloatArray>(); val fuels = ArrayList<Fuel>()
            val p = FloatArray(2)
            val seen = HashSet<String>()
            fun geom(g: JSONArray): Path? {
                val xs = ArrayList<Float>(g.length()); val zs = ArrayList<Float>(g.length())
                for (j in 0 until g.length()) {
                    val pt = g.optJSONObject(j) ?: continue
                    route.project(pt.getDouble("lat"), pt.getDouble("lon"), p)
                    xs.add(p[0]); zs.add(p[1])
                }
                return if (xs.size < 2) null else Path(xs.toFloatArray(), zs.toFloatArray())
            }
            for (doc in json) {
                val els = doc.optJSONArray("elements") ?: continue
                for (i in 0 until els.length()) {
                    val e = els.getJSONObject(i)
                    val type = e.optString("type")
                    if (!seen.add(type + e.optLong("id"))) continue
                    val tags = e.optJSONObject("tags") ?: continue
                    if (type == "node") {
                        route.project(e.getDouble("lat"), e.getDouble("lon"), p)
                        val x = p[0]; val z = p[1]
                        val hw = tags.optString("highway")
                        if (tags.optString("amenity") == "fuel") { fuels.add(Fuel(x, z, 0f)); continue }
                        if (tags.has("shop") && !tags.has("highway")) shops.add(floatArrayOf(x, z))
                        when {
                            tags.optString("generator:source") == "wind" -> turbines.add(turbine(tags, x, z))
                            hw == "traffic_signals" || tags.optString("crossing") == "traffic_signals" -> stops.add(Stop(x, z, true, e.optLong("id")))
                            hw == "stop" -> stops.add(Stop(x, z, false, e.optLong("id"), wayDir(tags)))
                            hw == "give_way" -> marks.add(Mark(x, z, GIVE_WAY, e.optLong("id"), wayDir(tags)))
                            hw == "crossing" -> marks.add(Mark(x, z, ZEBRA))
                            hw == "street_lamp" -> lamps.add(Lamp(x, z, num(tags.optString("height"))?.takeIf { it in 2f..20f }))
                            tags.optString("natural") == "tree" -> trees.add(Tree(x, z, tags.optString("leaf_type") == "needleleaved"))
                            else -> poi(tags, x, z, 0f)?.let { pois.add(it) } ?: tower(tags, x, z, 0f)?.let { towers.add(it) }
                        }
                        continue
                    }
                    if (type != "way") continue
                    val g = geom(e.optJSONArray("geometry") ?: continue) ?: continue
                    when {
                        // Windrad als Fläche (Umriss des Turmfußes) eingetragen: Mitte
                        tags.optString("generator:source") == "wind" -> {
                            var n = g.x.size
                            if (n > 2 && g.x[0] == g.x[n - 1] && g.z[0] == g.z[n - 1]) n--
                            var cx = 0f; var cz = 0f
                            for (j in 0 until n) { cx += g.x[j]; cz += g.z[j] }
                            turbines.add(turbine(tags, cx / n, cz / n))
                        }
                        tags.optString("power") == "line" -> {
                            val v = tags.optString("voltage").split(';').mapNotNull { it.trim().toIntOrNull() }.maxOrNull() ?: 110000
                            val h = num(tags.optString("height")) ?: when {
                                v >= 220000 -> 55f
                                v >= 110000 -> 36f
                                else -> 22f
                            }
                            lines.add(Line(g.x, g.z, h.coerceIn(12f, 90f)))
                        }
                        tags.optString("power") == "minor_line" ->
                            lines.add(Line(g.x, g.z, (num(tags.optString("height")) ?: 8.5f).coerceIn(5f, 16f), minor = true))
                        tags.optString("natural") == "tree_row" -> rows.add(g)
                        tags.optString("amenity") == "shelter" || tags.optString("amenity") == "fuel" -> {
                            var n = g.x.size
                            if (n > 2 && g.x[0] == g.x[n - 1] && g.z[0] == g.z[n - 1]) n--
                            var cx = 0f; var cz = 0f
                            for (j in 0 until n) { cx += g.x[j]; cz += g.z[j] }
                            cx /= n; cz /= n
                            var r = 0f
                            for (j in 0 until n) { val dx = g.x[j] - cx; val dz = g.z[j] - cz; r += sqrt(dx * dx + dz * dz) }
                            if (tags.optString("amenity") == "fuel") fuels.add(Fuel(cx, cz, r / n))
                            else poi(tags, cx, cz, r / n)?.let { pois.add(it) }
                        }
                        tags.optString("barrier") == "hedge" -> hedges.add(g)
                        tags.optString("barrier") in WALLS -> walls.add(g)
                        tags.optString("barrier") == "fence" -> fenceWays.add(g)
                        else -> {
                            // Fläche: Mitte und mittlerer Radius
                            var n = g.x.size
                            if (n > 2 && g.x[0] == g.x[n - 1] && g.z[0] == g.z[n - 1]) n--
                            var cx = 0f; var cz = 0f
                            for (j in 0 until n) { cx += g.x[j]; cz += g.z[j] }
                            cx /= n; cz /= n
                            var r = 0f
                            for (j in 0 until n) { val dx = g.x[j] - cx; val dz = g.z[j] - cz; r += sqrt(dx * dx + dz * dz) }
                            tower(tags, cx, cz, r / n)?.let { towers.add(it) }
                        }
                    }
                }
            }
            return Features(turbines, lines, stops, rows, hedges, walls, fenceWays, trees, towers, lamps, pois, marks, shops, fuels)
        }

        private val COMPASS = mapOf("N" to 0f, "NNE" to 22.5f, "NE" to 45f, "ENE" to 67.5f, "E" to 90f, "ESE" to 112.5f, "SE" to 135f,
            "SSE" to 157.5f, "S" to 180f, "SSW" to 202.5f, "SW" to 225f, "WSW" to 247.5f, "W" to 270f, "WNW" to 292.5f, "NW" to 315f, "NNW" to 337.5f)

        /** OSM direction: Grad oder Himmelsrichtung, sonst NaN (Bereiche „90-180“: Mitte) */
        private fun direction(v: String): Float {
            val t = v.trim().uppercase()
            if (t.isEmpty()) return Float.NaN
            COMPASS[t]?.let { return it }
            val parts = t.split('-').mapNotNull { it.trim().toFloatOrNull() }
            return when (parts.size) {
                1 -> parts[0]
                2 -> { var d = parts[1] - parts[0]; if (d < 0) d += 360f; parts[0] + d / 2 }
                else -> Float.NaN
            }
        }

        private fun poi(tags: JSONObject, x: Float, z: Float, r: Float): Poi? {
            val dir = direction(tags.optString("direction"))
            return when {
                tags.optString("highway") == "bus_stop" ->
                    Poi(x, z, if (tags.optString("shelter") == "yes") BUS_SHELTER else BUS_SIGN, dir, name = tags.optString("name"))
                tags.optString("amenity") == "bench" -> Poi(x, z, BENCH, dir)
                tags.optString("amenity") == "shelter" -> when (tags.optString("shelter_type")) {
                    "public_transport" -> Poi(x, z, SHELTER_PT, dir)
                    "", "picnic_shelter", "weather_shelter", "basic_hut", "lean_to", "rock_shelter" -> Poi(x, z, HUT, dir, r)
                    else -> null // Sonnenschirme, Raucherunterstände, Feldscheunen …
                }
                tags.optString("historic") == "wayside_shrine" -> Poi(x, z, SHRINE, dir)
                tags.optString("historic") == "wayside_cross" || tags.optString("man_made") == "cross" -> Poi(x, z, CROSS, dir)
                else -> null
            }
        }

        private fun turbine(tags: JSONObject, x: Float, z: Float): Turbine {
            // ohne Angaben: übliche Anlage der letzten Jahre
            val d = num(tags.optString("rotor:diameter"))?.takeIf { it in 10f..200f }
                ?: modelDiameter(tags.optString("model"))
            var hub = num(tags.optString("height:hub"))?.takeIf { it in 20f..200f }
            val total = num(tags.optString("height"))?.takeIf { it in 30f..300f }
            val r = (d ?: if (hub != null && hub < 80f) hub * 0.6f else 110f) / 2
            if (hub == null) hub = if (total != null && total - r > 20f) total - r else max(r * 1.25f + 10f, 60f)
            return Turbine(x, z, hub, r)
        }

        private fun tower(tags: JSONObject, x: Float, z: Float, r0: Float): Tower? {
            val mm = tags.optString("man_made").ifEmpty { tags.optString("building") }
            val h = num(tags.optString("height"))?.takeIf { it in 3f..400f }
            val kind = when (mm) {
                "water_tower" -> WATER_TOWER
                "chimney" -> CHIMNEY
                "silo" -> SILO
                "storage_tank" -> TANK
                "tower" -> when (tags.optString("tower:type")) {
                    "bell_tower" -> BELL_TOWER
                    "communication", "observation", "lighting", "" -> TOWER
                    else -> return null // Kühltürme, Kletterturm usw.
                }
                else -> return null
            }
            val (dh, dr) = when (kind) {
                WATER_TOWER -> 30f to 6f
                CHIMNEY -> 45f to 1.6f
                SILO -> 18f to 3.5f
                TANK -> 10f to 8f
                BELL_TOWER -> 40f to 3.5f
                else -> 35f to 2.5f
            }
            val r = if (r0 > 0.5f) r0.coerceIn(1f, 30f) else dr
            return Tower(x, z, kind, h ?: dh, r)
        }
    }
}

package app.hausrunde.geo

import app.hausrunde.route.Route
import android.util.JsonReader
import android.util.JsonToken
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Gebäude aus OSM, vereinfacht zu gedrehten Rechtecken (Ausrichtung aus den Grundrisskanten).
 * Genug, um Ortschaften anzudeuten; Grundrissdetails gehen bewusst verloren.
 */
class Buildings private constructor(val list: List<B>) {
    /**
     * Mitte (x, z), Längsachse (ux, uz), halbe Länge/Breite, Traufhöhe über Grund, Dachhöhe (0 = flach),
     * Art (für Farben), Dachform ([ROOF_AUTO], [ROOF_GABLED], [ROOF_HIPPED]), Unterart bei Hallen ([SUB_HALL],
     * [SUB_RETAIL], [SUB_WAREHOUSE]), Fassaden-/Dachfarbe aus OSM als 0xRRGGBB (−1 = unbekannt).
     */
    class B(val x: Float, val z: Float, val ux: Float, val uz: Float, val hl: Float, val hw: Float,
            val eave: Float, val rise: Float, val type: Int, val roof: Int = ROOF_AUTO,
            var sub: Int = SUB_HALL, val wallColor: Int = -1, val roofColor: Int = -1,
            /** Kirche: Gesamthöhe des Turms (0 = kein Turm) */
            val spire: Float = 0f)

    private val grid = HashMap<Long, ArrayList<B>>()

    init {
        for (b in list) {
            val r = b.hl + b.hw
            for (cx in floor((b.x - r) / CELL).toInt()..floor((b.x + r) / CELL).toInt())
                for (cz in floor((b.z - r) / CELL).toInt()..floor((b.z + r) / CELL).toInt())
                    grid.getOrPut(key(cx, cz)) { ArrayList(4) }.add(b)
        }
    }

    /** Gebäude, in dem (x, z) liegt, oder null */
    fun at(x: Float, z: Float): B? {
        val l = grid[key(floor(x / CELL).toInt(), floor(z / CELL).toInt())] ?: return null
        for (b in l) {
            val dx = x - b.x; val dz = z - b.z
            if (abs(dx * b.ux + dz * b.uz) < b.hl + 0.5f && abs(-dx * b.uz + dz * b.ux) < b.hw + 0.5f) return b
        }
        return null
    }

    /** Liegt (x, z) in einem Gebäude (plus [margin] m)? */
    fun inside(x: Float, z: Float, margin: Float): Boolean {
        val l = grid[key(floor(x / CELL).toInt(), floor(z / CELL).toInt())] ?: return false
        for (b in l) {
            val dx = x - b.x; val dz = z - b.z
            if (abs(dx * b.ux + dz * b.uz) < b.hl + margin && abs(-dx * b.uz + dz * b.ux) < b.hw + margin) return true
        }
        return false
    }

    companion object {
        const val HOUSE = 0
        const val SMALL = 1     // Garage, Schuppen
        const val FARM = 2      // Scheune, Stall
        const val INDUSTRY = 3  // Halle, Gewerbe
        const val TALL = 4      // Wohnblock, Kirche, öffentliche Gebäude
        const val ROOF = 5      // nur Dach auf Stützen (Tankstelle, Carport, Unterstand)
        private const val CELL = 32f
        const val ROOF_AUTO = 0
        const val ROOF_GABLED = 1
        const val ROOF_HIPPED = 2
        const val SUB_HALL = 0
        const val SUB_RETAIL = 1     // Laden, Markt, Autohaus: Glasfront
        const val SUB_WAREHOUSE = 2  // Lager, Logistik: Laderampe

        /** gemischt: Long.hashCode (hi xor lo) kollidiert bei Nachbarzellen ständig */
        private fun key(a: Int, b: Int) = ((a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)) * -7046029254386353131L

        /** Overpass-Antwort (`out geom`) als Stream lesen: nur Gebäudeschlüssel und Geometrie werden behalten. */
        fun parse(files: List<File>, route: Route): Buildings {
            val out = ArrayList<B>()
            val ids = HashSet<Long>() // Gebäude an Abschnittsgrenzen kommen doppelt
            for (file in files) parseInto(file, route, out, ids)
            return Buildings(out)
        }

        private fun parseInto(file: File, route: Route, out: ArrayList<B>, ids: HashSet<Long>) {
            val p = FloatArray(2)
            var xs = FloatArray(64); var zs = FloatArray(64)
            val tags = HashMap<String, String>()
            JsonReader(file.inputStream().buffered(1 shl 16).reader(Charsets.UTF_8)).use { r ->
                r.beginObject()
                while (r.hasNext()) {
                    if (r.nextName() != "elements") { r.skipValue(); continue }
                    r.beginArray()
                    while (r.hasNext()) {
                        var isWay = false; var n = 0; var id = -1L
                        tags.clear()
                        r.beginObject()
                        while (r.hasNext()) {
                            when (r.nextName()) {
                                "type" -> isWay = r.nextString() == "way"
                                "id" -> id = r.nextLong()
                                "tags" -> {
                                    r.beginObject()
                                    while (r.hasNext()) {
                                        val k = r.nextName()
                                        if (k in KEYS) tags[k] = r.nextString() else r.skipValue()
                                    }
                                    r.endObject()
                                }
                                "geometry" -> {
                                    r.beginArray()
                                    while (r.hasNext()) {
                                        if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
                                        var lat = Double.NaN; var lon = Double.NaN
                                        r.beginObject()
                                        while (r.hasNext()) when (r.nextName()) {
                                            "lat" -> lat = r.nextDouble()
                                            "lon" -> lon = r.nextDouble()
                                            else -> r.skipValue()
                                        }
                                        r.endObject()
                                        if (lat.isNaN() || lon.isNaN()) continue
                                        if (n == xs.size) { xs = xs.copyOf(n * 2); zs = zs.copyOf(n * 2) }
                                        route.project(lat, lon, p)
                                        xs[n] = p[0]; zs[n] = p[1]; n++
                                    }
                                    r.endArray()
                                }
                                else -> r.skipValue()
                            }
                        }
                        r.endObject()
                        if (isWay && tags.containsKey("building") && (id < 0 || ids.add(id))) one(xs, zs, n, tags)?.let { out.add(it) }
                    }
                    r.endArray()
                }
                r.endObject()
            }
        }

        private val KEYS = setOf("building", "building:levels", "height", "roof:shape", "building:colour", "roof:colour", "shop", "man_made", "religion", "denomination")

        /** Ein Grundriss (Punkte xs/zs, n Stück) → gedrehtes Rechteck mit Höhe und Dach, oder null. */
        private fun one(xs: FloatArray, zs: FloatArray, n0: Int, tags: Map<String, String>): B? {
            var n = n0
            if (n < 4) return null
            if (n >= 2 && xs[0] == xs[n - 1] && zs[0] == zs[n - 1]) n--
            if (n < 3) return null
            // Ausrichtung: Kantenrichtungen modulo 90° mit Länge gewichtet
            var c4 = 0f; var s4 = 0f; var area = 0f
            for (j in 0 until n) {
                val q = (j + 1) % n
                val dx = xs[q] - xs[j]; val dz = zs[q] - zs[j]
                val len = sqrt(dx * dx + dz * dz)
                val a = atan2(dz, dx) * 4
                c4 += len * cos(a); s4 += len * sin(a)
                area += xs[j] * zs[q] - xs[q] * zs[j]
            }
            area = abs(area) / 2
            if (area < 6f) return null
            val th = atan2(s4, c4) / 4
            var ux = cos(th); var uz = sin(th)
            var u0 = Float.MAX_VALUE; var u1 = -Float.MAX_VALUE; var v0 = Float.MAX_VALUE; var v1 = -Float.MAX_VALUE
            for (j in 0 until n) {
                val u = xs[j] * ux + zs[j] * uz; val v = -xs[j] * uz + zs[j] * ux
                u0 = min(u0, u); u1 = max(u1, u); v0 = min(v0, v); v1 = max(v1, v)
            }
            var hl = (u1 - u0) / 2; var hw = (v1 - v0) / 2
            val cu = (u0 + u1) / 2; val cv = (v0 + v1) / 2
            val cx = cu * ux - cv * uz; val cz = cu * uz + cv * ux
            if (hw > hl) { val t = hl; hl = hw; hw = t; val ox = ux; ux = -uz; uz = ox }
            // Rechteck auf die echte Grundfläche bringen (schiefe, L- und U-förmige Grundrisse wären sonst zu groß);
            // Seitenverhältnis bleibt
            val fill = area / (4 * hl * hw)
            if (fill < 0.97f) { val s = sqrt(fill.coerceAtLeast(0.3f)); hl *= s; hw *= s }
            if (hl > 150f) return null

            val bt = (tags["building"] ?: "")
            // Türme, Silos, Tanks zeichnet Features als eigene Form
            if (tags["man_made"] in TOWER_MM || bt == "silo" || bt == "storage_tank") return null
            val type = when {
                bt == "roof" || bt == "carport" -> ROOF
                bt in SMALL_T || area < 30f -> SMALL
                bt in FARM_T -> FARM
                bt in IND_T || (bt == "yes" && area > 600f) -> INDUSTRY
                bt in TALL_T -> TALL
                else -> HOUSE
            }
            val levels = (tags["building:levels"] ?: "").replace(',', '.').toFloatOrNull()
            val height = (tags["height"] ?: "").replace(',', '.').takeWhile { it.isDigit() || it == '.' }.toFloatOrNull()
            val shape = (tags["roof:shape"] ?: "")
            val w = 2 * hw
            // Dachhöhe: Wohnhaus ~40°, Scheune ~35°, Halle flach geneigt, breite Gebäude flach
            var rise = when (type) {
                ROOF -> 0f
                SMALL -> if (shape == "gabled") hw * 0.6f else 0f
                INDUSTRY -> if (w < 30f) hw * 0.25f else 0f
                FARM -> hw * 0.75f
                TALL -> if (w < 16f) hw * 0.8f else 0f
                else -> if (w < 16f) hw * 0.85f else 0f
            }
            if (shape == "flat") rise = 0f
            else if (rise == 0f && (shape == "gabled" || shape == "hipped") && w < 24f) rise = hw * 0.7f
            val sub = when {
                type != INDUSTRY -> SUB_HALL
                bt in RETAIL_T || tags.containsKey("shop") -> SUB_RETAIL
                bt in WAREHOUSE_T -> SUB_WAREHOUSE
                else -> SUB_HALL
            }
            // fester Zufall je Gebäude (aus der Lage)
            val rnd = ((java.lang.Float.floatToIntBits(cx) * 73856093 xor java.lang.Float.floatToIntBits(cz) * 19349663) ushr 8 and 0xFFFF) / 65535f
            var eave = when {
                type == ROOF -> if (area > 80f) 4.8f else 2.4f
                levels != null -> levels.coerceIn(1f, 25f) * 2.9f + 0.4f
                type == SMALL -> 2.6f
                type == FARM -> 5.0f
                // große Hallen sind höher; Läden flacher
                type == INDUSTRY && sub == SUB_RETAIL -> 4.8f + 1.8f * rnd
                type == INDUSTRY -> 5.5f + 5f * min(area / 5000f, 1f) + 1.5f * rnd
                type == TALL -> 10f
                else -> 4.6f
            }
            // Kirche: oft ist die Turmhöhe als Gebäudehöhe eingetragen; dann bekommt das Schiff normale Höhe
            val church = bt == "church" && area > 120f && hasSteeple(tags)
            val spire = if (!church) 0f else max(height?.takeIf { it > 25f } ?: (32f + 18f * rnd), eave + 12f)
            if (height != null && height in 2f..200f && !(church && height > 25f) && !(type == ROOF && height > 12f)) {
                if (rise > 0f && height - rise > 2f) eave = height - rise else { eave = height; rise = 0f }
            }
            val roof = when (shape) {
                "hipped", "half-hipped", "pyramidal" -> ROOF_HIPPED
                "gabled" -> ROOF_GABLED
                else -> ROOF_AUTO
            }
            return B(cx, cz, ux, uz, hl, hw, eave, rise, type, roof, sub, color(tags["building:colour"]), color(tags["roof:colour"]), spire)
        }

        /**
         * Kirchtürme haben bei uns nur katholische, evangelische und anglikanische Kirchen, nicht etwa Bethäuser
         * von Mennoniten, Baptisten oder Neuapostolischen. Ohne Angabe wird ein Turm angenommen.
         * Eigens kartierte Türme zeichnet [Features] unabhängig davon.
         */
        private fun hasSteeple(tags: Map<String, String>): Boolean {
            val religion = tags["religion"]
            if (religion != null && !religion.startsWith("christian")) return false
            val d = tags["denomination"] ?: return true
            return d.split(';').any { it.trim() in STEEPLE_DENOMINATIONS }
        }

        private val STEEPLE_DENOMINATIONS = setOf("catholic", "roman_catholic", "old_catholic", "protestant", "evangelical",
            "lutheran", "old_lutheran", "reformed", "reform", "united", "anglican")

        /** OSM-Farbe („#rrggbb“, „#rgb“ oder Name) → 0xRRGGBB, gedämpft wie echte Fassaden; −1 = unbekannt */
        fun color(v: String?): Int {
            val s = v?.trim()?.lowercase() ?: return -1
            val c = when {
                s.startsWith("#") && s.length == 7 -> s.substring(1).toIntOrNull(16)
                s.startsWith("#") && s.length == 4 -> s.substring(1).toIntOrNull(16)?.let { ((it shr 8 and 15) * 0x110000) or ((it shr 4 and 15) * 0x1100) or ((it and 15) * 0x11) }
                else -> NAMES[s.replace("_", "").replace(" ", "")]
            } ?: return -1
            // knallige Werte (z. B. #ff0000) etwas zurücknehmen
            fun ch(x: Int) = (40 + x * 0.75f).toInt().coerceIn(0, 255)
            return (ch(c shr 16 and 255) shl 16) or (ch(c shr 8 and 255) shl 8) or ch(c and 255)
        }

        private val NAMES = mapOf(
            "white" to 0xF2F2EE, "grey" to 0x9A9A9A, "gray" to 0x9A9A9A, "lightgrey" to 0xC8C8C8, "lightgray" to 0xC8C8C8,
            "darkgrey" to 0x5A5A5C, "darkgray" to 0x5A5A5C, "silver" to 0xB8BABC, "black" to 0x2A2A2C, "anthracite" to 0x3A3C3F,
            "red" to 0xA0382C, "darkred" to 0x70241E, "maroon" to 0x70241E, "brown" to 0x7A5038, "beige" to 0xD8C8A4,
            "cream" to 0xEDE3C8, "tan" to 0xC8A878, "yellow" to 0xD8B840, "orange" to 0xD07830, "blue" to 0x3A5E90,
            "lightblue" to 0x8EB0CC, "darkblue" to 0x233A60, "green" to 0x4A7A4C, "darkgreen" to 0x2E4E36, "brick" to 0x9A4A34,
        )

        private val TOWER_MM = setOf("water_tower", "chimney", "silo", "storage_tank", "tower")
        private val SMALL_T = setOf("garage", "garages", "shed", "carport", "hut", "cabin", "roof", "kiosk", "transformer_tower", "service")
        private val FARM_T = setOf("barn", "farm_auxiliary", "stable", "cowshed", "sty", "greenhouse", "silo")
        private val RETAIL_T = setOf("retail", "supermarket", "kiosk")
        private val WAREHOUSE_T = setOf("warehouse", "logistics", "storage")
        private val IND_T = setOf("industrial", "warehouse", "retail", "commercial", "supermarket", "manufacture", "hangar", "sports_hall")
        private val TALL_T = setOf("apartments", "church", "chapel", "school", "public", "civic", "hospital", "office", "hotel", "townhall")
    }
}

package app.hausrunde.geo

import app.hausrunde.route.Route
import org.json.JSONObject

/** Straßenarten mit Breite und Aussehen. */
object Kind {
    const val MAJOR = 0      // Bundes-/Landstraße
    const val SECONDARY = 1  // Kreisstraße
    const val MINOR = 2      // Gemeinde-/Wohnstraße
    const val SERVICE = 3
    const val CYCLE = 4
    const val TRACK = 5      // Wirtschaftsweg
    const val PATH = 6
    /** keine Wege für die Strecke, nur Darstellung: Bahngleis (Schotterbett), Bach/Graben */
    const val RAIL = 7
    const val STREAM = 8
    /** Zusatzbit in [app.hausrunde.route.Route.kind]: Punkt liegt auf einer Brücke */
    const val BRIDGE = 16
    /** Zusatzbit in [app.hausrunde.route.Route.kind]: Stück ohne Weg im Netz (Lücke der Zuordnung) */
    const val OFF = 32
    const val MASK = 15

    /** halbe Breite in m */
    val HALF = floatArrayOf(3.8f, 3.2f, 2.6f, 1.8f, 1.3f, 1.5f, 0.7f, 1.9f, 0.9f)
    /** Asphalt (sonst Schotter/Erde) */
    val PAVED = booleanArrayOf(true, true, true, true, true, false, false, false, false)
    /** weiße Randlinien */
    val LINES = booleanArrayOf(true, true, false, false, false, false, false, false, false)
    val COLOR = arrayOf(
        floatArrayOf(0.24f, 0.24f, 0.26f), floatArrayOf(0.25f, 0.25f, 0.27f), floatArrayOf(0.27f, 0.27f, 0.28f),
        floatArrayOf(0.30f, 0.30f, 0.30f), floatArrayOf(0.33f, 0.31f, 0.31f),
        floatArrayOf(0.56f, 0.51f, 0.41f), floatArrayOf(0.48f, 0.42f, 0.32f),
        floatArrayOf(0.47f, 0.44f, 0.40f), floatArrayOf(0.17f, 0.27f, 0.32f),
    )

    /**
     * Halbe Breite eines Wegs: aus „width“, sonst aus der Spurzahl. Richtungsfahrbahnen (getrennte Fahrbahnen,
     * Abbiegespuren, Auffahrten) sind einspurig schmal statt so breit wie eine ganze Straße.
     */
    fun half(kind: Int, tags: JSONObject): Float {
        val base = HALF[kind]
        tags.optString("width").replace(',', '.').trim().takeWhile { it.isDigit() || it == '.' }.toFloatOrNull()
            ?.takeIf { it in 1.5f..30f }?.let { return (it / 2).coerceIn(0.6f, 9f) }
        if (kind > MINOR) return base
        val link = tags.optString("highway").endsWith("_link")
        val oneway = link || tags.optString("oneway") in setOf("yes", "-1", "1") ||
            tags.optString("highway") == "motorway" || tags.optString("junction") == "roundabout"
        // „lanes“ zählt Abbiegespuren mit: eine dritte Spur bei Gegenverkehr ist fast immer eine Abbiegespur
        // (nur an Kreuzungen da), Auffahrten haben selten mehr als zwei durchgehende Spuren
        val lanes = tags.optString("lanes").trim().toIntOrNull()?.takeIf { it in 1..8 }?.let { l ->
            when { link -> minOf(l, 2); !oneway && l == 3 -> 2; else -> l }
        }
        val lane = if (kind == MINOR) 1.35f else 1.65f
        return when {
            lanes != null -> (lanes * lane + if (oneway) 0.35f else 0.5f).coerceAtMost(9f)
            oneway -> lane + 0.4f
            else -> base
        }
    }

    fun of(highway: String, tags: JSONObject): Int {
        val k = when (highway) {
            "motorway", "trunk", "primary", "motorway_link", "trunk_link", "primary_link" -> MAJOR
            "secondary", "tertiary", "secondary_link", "tertiary_link" -> SECONDARY
            "unclassified", "residential", "living_street" -> MINOR
            "service" -> SERVICE
            "cycleway" -> CYCLE
            "track" -> TRACK
            "path", "bridleway", "footway", "pedestrian" -> PATH
            else -> -1
        }
        // befestigte Wirtschaftswege und Radwege auf Schotter
        val surface = tags.optString("surface")
        return when {
            k == TRACK && (surface == "asphalt" || surface == "concrete" || tags.optString("tracktype") == "grade1") -> CYCLE
            k == CYCLE && (surface == "gravel" || surface == "fine_gravel" || surface == "compacted" || surface == "ground") -> TRACK
            k == PATH && (surface == "asphalt" || surface == "paved") -> CYCLE
            else -> k
        }
    }
}

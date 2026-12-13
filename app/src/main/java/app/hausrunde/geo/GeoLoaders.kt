package app.hausrunde.geo

import app.hausrunde.R
import app.hausrunde.str
import app.hausrunde.route.Route
import java.io.File
import java.io.IOException
import org.json.JSONObject

// Kartendaten je Thema laden (mit Zwischenspeicher)

/**
 * Ampeln, Leitungen, Baumreihen, Hecken, Bäume, Türme (Korridor) und Windräder (weiter Umkreis); zwei kleine
 * Abfragen, einzeln gespeichert. Fehlt eine, gibt es eben nur die andere.
 */
internal fun Geo.loadFeatures(route: Route, dir: File, status: (String) -> Unit, log: (String) -> Unit): Features? {
    dir.mkdirs()
    val docs = ArrayList<JSONObject>()
    for ((suffix, what, q) in listOf(
        Triple("_features_v5.json", str(R.string.w_features), rectQuery(route) { r -> Features.query(r) }),
        Triple("_wind_v3.json", str(R.string.w_wind), rectQuery(route, WIND_RADIUS) { r -> Features.windQuery(r) }),
    )) {
        val cache = File(dir, cacheName(route) + suffix)
        try {
            val text = refreshed(cache, what, q, status, log) ?: continue
            docs.add(JSONObject(text))
        } catch (e: Exception) { log("$what: ${e.message}") }
    }
    if (docs.isEmpty()) return null
    return Features.parse(docs, route).also {
        log("Landschaft: ${it.turbines.size} Windräder, ${it.lines.size} Leitungen, ${it.stops.size} Ampeln/Stopps, " +
            "${it.treeRows.size} Baumreihen, ${it.hedges.size} Hecken, ${it.walls.size} Mauern, ${it.fenceWays.size} Zäune, ${it.trees.size} Bäume, ${it.towers.size} Türme, ${it.lamps.size} Laternen, ${it.pois.size} Haltestellen/Bänke/Kreuze, ${it.fuels.size} Tankstellen, ${it.shops.size} Läden")
    }
}

// ---------------- Bahn und Bäche ----------------

/** Gleise (ohne Tunnel, Abstell- und Rangiergleise), Bahnübergänge, Oberleitungsmasten, Bäche und Gräben (ohne Durchlässe) */
internal fun Geo.loadRailWater(route: Route, dir: File, status: (String) -> Unit, log: (String) -> Unit): RailWater? {
    dir.mkdirs()
    File(dir, cacheName(route) + "_railwater_v1.json").delete() // ohne Oberleitungsmasten
    val cache = File(dir, cacheName(route) + "_railwater_v2.json")
    val text = refreshed(cache, str(R.string.w_rail), rectQuery(route) { r ->
        "way[\"railway\"~\"^(rail|light_rail|narrow_gauge)$\"][\"tunnel\"!~\"^(yes|building_passage)$\"][\"service\"!~\"^(yard|siding|spur)$\"]$r;" +
            "node[\"railway\"~\"^(level_crossing|crossing)$\"]$r;node[\"power\"=\"catenary_mast\"]$r;" +
            "way[\"waterway\"~\"^(stream|ditch|drain)$\"][\"tunnel\"!~\"^(yes|culvert)$\"]$r;"
    }, status, log) ?: return null
    val els = JSONObject(text).getJSONArray("elements")
    val rails = ArrayList<Way>(); val streams = ArrayList<Way>(); val crossings = ArrayList<Crossing>(); val masts = ArrayList<FloatArray>()
    val p = FloatArray(2)
    for (i in 0 until els.length()) {
        val e = els.getJSONObject(i)
        val tags = e.optJSONObject("tags") ?: continue
        if (e.optString("type") == "node") {
            route.project(e.getDouble("lat"), e.getDouble("lon"), p)
            if (tags.optString("power") == "catenary_mast") { masts.add(floatArrayOf(p[0], p[1])); continue }
            val b = tags.optString("crossing:barrier")
            crossings.add(Crossing(p[0], p[1], b.isNotEmpty() && b != "no", tags.optString("crossing:light") == "yes" ||
                tags.optString("crossing:bell") == "yes" && b.isNotEmpty() && b != "no"))
            continue
        }
        val g = e.optJSONArray("geometry") ?: continue
        if (g.length() < 2) continue
        val xs = ArrayList<Float>(g.length()); val zs = ArrayList<Float>(g.length())
        for (j in 0 until g.length()) {
            val pt = g.optJSONObject(j) ?: continue
            route.project(pt.getDouble("lat"), pt.getDouble("lon"), p)
            xs.add(p[0]); zs.add(p[1])
        }
        if (xs.size < 2) continue
        val bridge = tags.optString("bridge").let { it.isNotEmpty() && it != "no" }
        val ww = tags.optString("waterway")
        if (ww.isNotEmpty()) {
            val w = tags.optString("width").replace(',', '.').trim().takeWhile { it.isDigit() || it == '.' }.toFloatOrNull()
                ?.takeIf { it in 0.3f..15f } ?: if (ww == "stream") 1.8f else 1.0f
            streams.add(Way(Kind.STREAM, xs.toFloatArray(), zs.toFloatArray(), false, (w / 2).coerceIn(0.4f, 4f), id = e.optLong("id")))
        } else {
            rails.add(Way(Kind.RAIL, xs.toFloatArray(), zs.toFloatArray(), bridge, Kind.HALF[Kind.RAIL], id = e.optLong("id"),
                electric = tags.optString("electrified") == "contact_line"))
        }
    }
    log("Bahn: ${rails.size} Gleise, ${crossings.size} Übergänge, ${masts.size} Oberleitungsmasten; Bäche/Gräben: ${streams.size}")
    return RailWater(rails, streams, crossings, masts)
}

// ---------------- Wald und Wasser ----------------

internal fun Geo.loadAreas(route: Route, dir: File, status: (String) -> Unit, log: (String) -> Unit): Areas? {
    dir.mkdirs()
    val docs = ArrayList<JSONObject>()
    try { docs.add(JSONObject(loadForest(route, dir, status, log))) } catch (e: Exception) { log("Wald/Wasser: ${e.message}") }
    // Felder, Wiesen, Obstwiesen: eigene Abfrage (groß; scheitert sie, bleibt Wald/Wasser)
    File(dir, cacheName(route) + "_landuse_v1.json").delete()
    File(dir, cacheName(route) + "_landuse_v2.json").delete()
    File(dir, cacheName(route) + "_landuse_v3.json").delete()
    File(dir, cacheName(route) + "_landuse_v4.json").delete()
    val cache = File(dir, cacheName(route) + "_landuse_v5.json")
    try {
        val lu = "[\"landuse\"~\"^(farmland|meadow|orchard|grass|residential|industrial|commercial|retail|quarry|cemetery|allotments|animal_keeping|pasture|paddock)$\"]"
        val nat = "[\"natural\"~\"^(scrub|heath)$\"]"
        val mp = "[\"type\"=\"multipolygon\"]"
        val park = "[\"amenity\"=\"parking\"][\"parking\"!~\"^(underground|multi-storey|rooftop)$\"]"
        val text = refreshed(cache, str(R.string.w_fields), rectQuery(route) { r ->
            "way$lu$r;relation$lu$mp$r;way$nat$r;relation$nat$mp$r;way$park$r;way[\"amenity\"=\"fuel\"]$r;"
        }, status, log)
        text?.let { docs.add(JSONObject(it)) }
    } catch (e: Exception) { log("Felder/Wiesen: ${e.message}") }
    if (docs.isEmpty()) return null
    return Areas.parse(docs, route).also { log("Flächen: ${it.count} (Wald, Wasser, Felder, Wiesen, Orte, Gebüsch)") }
}

internal fun Geo.loadForest(route: Route, dir: File, status: (String) -> Unit, log: (String) -> Unit): String {
    val cache = File(dir, cacheName(route) + "_areas_v1.json")
    // Schlüssel ausgeschrieben (kein Regex auf den Schlüssel): so nutzt Overpass seinen Tag-Index,
    // statt jedes Element im Korridor zu prüfen. Nur, was Areas.parse auch auswertet.
    val lu = "[\"landuse\"~\"^(forest|reservoir|water)$\"]"
    val nat = "[\"natural\"~\"^(wood|water)$\"]"
    val mp = "[\"type\"=\"multipolygon\"]"
    return refreshed(cache, str(R.string.w_forest), rectQuery(route) { r ->
        "way$lu$r;relation$lu$mp$r;way$nat$r;relation$nat$mp$r;" +
            "way[\"waterway\"~\"^(riverbank|river|canal)$\"]$r;relation[\"waterway\"=\"riverbank\"]$mp$r;"
    }, status, log) ?: throw IOException("übersprungen")
}

/**
 * Gebäude abschnittsweise: jede Abfrage bleibt klein (schnell, unter dem Zeitlimit), jeder Abschnitt wird sofort
 * gespeichert. Scheitert einer, fehlen nur dort die Häuser; beim nächsten Start wird nur er nachgeladen.
 * Gelesen wird als Stream (eine große Antwort als String plus JSONObject-Baum sprengt den Heap).
 */
internal fun Geo.loadBuildings(route: Route, dir: File, status: (String) -> Unit, log: (String) -> Unit): Buildings {
    dir.mkdirs()
    val name = cacheName(route)
    File(dir, name + "_buildings_v1.json").delete() // alte Gesamtdatei: wird abschnittsweise neu geladen
    val chunks = corridorChunks(route, BUILDING_RADIUS, BUILDING_CHUNK)
    val files = ArrayList<File>()
    var failed = 0
    for ((k, cells) in chunks.withIndex()) {
        val f = File(dir, name + "_buildings_v2_${k}.json")
        val old = f.exists()
        if (!old || System.currentTimeMillis() - f.lastModified() >= REFRESH_MS) {
            if (skipped) { if (old) files.add(f); continue }
            val tmp = File(dir, f.name + ".tmp")
            try {
                val what = str(R.string.w_buildings, k + 1, chunks.size).let { if (old) str(R.string.w_update, it) else it }
                fetchOverpass(what, cellQuery(route, cells) { r -> "way[\"building\"]$r;" }, status, log, tmp, quick = old)
                tmp.renameTo(f)
            } catch (e: Exception) {
                tmp.delete()
                if (old) log("Gebäude Abschnitt ${k + 1}: Aktualisierung fehlgeschlagen, alter Stand bleibt (${e.message})")
                else { failed++; log("Gebäude Abschnitt ${k + 1}: ${e.message}"); continue }
            }
        }
        files.add(f)
    }
    if (files.isEmpty()) throw IOException("keine Gebäude geladen")
    return Buildings.parse(files, route).also {
        log("Gebäude: ${it.list.size}" + if (failed > 0) " ($failed von ${chunks.size} Abschnitten fehlen, nächstes Mal neu)" else "")
    }
}

// ---------------- Orte ----------------

internal fun Geo.loadPlaces(route: Route, dir: File, status: (String) -> Unit, log: (String) -> Unit): Places {
    dir.mkdirs()
    val cache = File(dir, cacheName(route) + "_places_v1.json")
    val text = refreshed(cache, str(R.string.w_places),
        rectQuery(route, 2500f) { r -> "node[\"place\"~\"^(${Places.QUERY_TYPES})$\"][\"name\"]$r;" }, status, log)
        ?: throw IOException("übersprungen")
    return Places.parse(JSONObject(text), route).also { log("Orte: ${it.count}") }
}

/**
 * Zwischengespeicherte Abfrage: frisch → aus der Datei; älter als [REFRESH_MS] → neu holen (nur ein
 * Durchgang über die Server, ohne Pause), klappt das nicht, bleibt der alte Stand. Ohne Datei wie gewohnt
 * laden (Fehler gehen an den Aufrufer); null, wenn übersprungen und nichts da ist.
 */
internal fun Geo.refreshed(cache: File, what: String, q: String, status: (String) -> Unit, log: (String) -> Unit): String? {
    val old = cache.exists()
    if (old && System.currentTimeMillis() - cache.lastModified() < REFRESH_MS) return cache.readText()
    if (skipped) return if (old) cache.readText() else null
    return try {
        val t = fetchOverpass(if (old) str(R.string.w_update, what) else what, q, status, log, quick = old)
        JSONObject(t)
        File(cache.parentFile, cache.name + ".tmp").also { it.writeText(t); it.renameTo(cache) }
        if (old) log("$what aktualisiert")
        t
    } catch (e: Exception) {
        if (!old) throw e
        log("$what: Aktualisierung fehlgeschlagen, alter Stand bleibt (${e.message})")
        cache.readText()
    }
}

// ---------------- Straßen ----------------

internal fun Geo.loadWays(route: Route, dir: File, status: (String) -> Unit, log: (String) -> Unit): List<Way> {
    dir.mkdirs()
    val cache = File(dir, cacheName(route) + "_v4.json")
    File(dir, cacheName(route) + ".json").delete() // ohne Ids und Namen
    File(dir, cacheName(route) + "_v3.json").delete() // ohne gemeinsame Geh-/Radwege und Querungen
    val text = refreshed(cache, str(R.string.w_roads), query(route), status, log) ?: throw IOException("übersprungen")
    val ways = parse(text, route)
    log("Kartendaten: ${ways.size} Wege")
    try { bikeRoutes(route, dir, ways, status, log) } catch (e: Exception) { log("Radrouten: ${e.message}") }
    return ways
}

/** „L545“ → „L 545“ */
internal fun Geo.refName(ref: String): String =
    ref.split(';').first().trim().replace(Regex("^([ABLKS])\\s*(\\d+)"), "$1 $2")

/**
 * Radrouten (Relationen route=bicycle) im Korridor: nur Kopf und Mitglieder-Ids, keine Geometrie. Jeder Weg
 * bekommt die Namen seiner Routen, wichtigste zuerst (international, national, regional, lokal).
 */
internal fun Geo.bikeRoutes(route: Route, dir: File, ways: List<Way>, status: (String) -> Unit, log: (String) -> Unit) {
    val cache = File(dir, cacheName(route) + "_bikeroutes_v1.json")
    val text = refreshed(cache, str(R.string.w_cycle_routes), rectQuery(route, out = "out body qt;") { r -> "relation[\"route\"=\"bicycle\"]$r;" }, status, log) ?: return
    val els = JSONObject(text).getJSONArray("elements")
    val rank = mapOf("icn" to 0, "ncn" to 1, "rcn" to 2, "lcn" to 3)
    val byWay = HashMap<Long, ArrayList<Pair<Int, String>>>()
    for (i in 0 until els.length()) {
        val e = els.getJSONObject(i)
        val tags = e.optJSONObject("tags") ?: continue
        if (tags.optString("state") == "proposed") continue
        val name = tags.optString("name").trim().ifEmpty { tags.optString("ref").trim() }
        if (name.isEmpty()) continue
        val r = rank[tags.optString("network")] ?: 4
        val mem = e.optJSONArray("members") ?: continue
        for (m in 0 until mem.length()) {
            val mo = mem.optJSONObject(m) ?: continue
            if (mo.optString("type") != "way") continue
            byWay.getOrPut(mo.optLong("ref")) { ArrayList(2) }.add(r to name)
        }
    }
    var n = 0
    for (w in ways) {
        val l = byWay[w.id] ?: continue
        w.routes = l.sortedBy { it.first }.map { it.second }.distinct().joinToString(" · ")
        n++
    }
    log("Radrouten: ${els.length()} Routen, $n Wege")
}

internal fun Geo.cacheName(route: Route): String {
    var h = route.n.toLong()
    for (i in 0 until route.n step 20) h = h * 31 + (route.x[i] * 10).toInt() * 17 + (route.z[i] * 10).toInt()
    val safe = route.name.replace(Regex("[^A-Za-z0-9ÄÖÜäöüß_-]"), "_").take(40)
    return "${safe}_${java.lang.Long.toHexString(h and 0xFFFFFFFFFFFFL)}_v2"
}

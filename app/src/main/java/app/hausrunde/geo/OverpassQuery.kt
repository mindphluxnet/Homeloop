package app.hausrunde.geo

import app.hausrunde.route.Route
import kotlin.math.floor

// Overpass-Abfragen für den Korridor um die Strecke

/**
 * Overpass-Abfrage: Korridor um die Strecke als 500-m-Raster, Zellen je Zeile zu Rechtecken
 * zusammengefasst (Rechteckabfragen sind für die Server viel billiger als ein Umkreis um eine Linie).
 */
internal fun Geo.query(route: Route): String {
    val hw = "motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|service|" +
        "cycleway|track|path|bridleway|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link"
    val filter = "[\"highway\"~\"^($hw)$\"][\"area\"!=\"yes\"][\"tunnel\"!~\"^(yes|building_passage)$\"]" +
        "[\"service\"!~\"^(parking_aisle|driveway|drive-through)$\"]"
    // dazu gemeinsame Geh- und Radwege (Zeichen 240) und Fußweg-Querungen (verbinden Radweg und Fahrbahn im Netz)
    val shared = "[\"highway\"~\"^(footway|pedestrian)$\"][\"bicycle\"=\"designated\"][\"area\"!=\"yes\"]"
    val cross = "[\"highway\"=\"footway\"][\"footway\"=\"crossing\"]"
    return rectQuery(route) { r -> "way$filter$r;way$shared$r;way$cross$r;" }
}

/** Abfrage über alle Korridor-Rechtecke; [stmt] liefert die Anweisungen für ein Rechteck „(s,w,n,e)“. */
internal fun Geo.rectQuery(route: Route, radius: Float = RADIUS.toFloat(), out: String = "out geom qt;", stmt: (String) -> String): String =
    cellQuery(route, corridorChunks(route, radius, Double.MAX_VALUE)[0], out, stmt)

/** Korridorzellen (500 m) je Streckenabschnitt der Länge [chunk]; jede Zelle nur im ersten Abschnitt, der sie berührt. */
internal fun Geo.corridorChunks(route: Route, radius: Float, chunk: Double): List<Set<Long>> {
    val c = QCELL
    val seen = HashSet<Long>()
    val out = ArrayList<Set<Long>>()
    var cur = LinkedHashSet<Long>()
    var next = chunk
    for (i in 0 until route.n step 10) {
        if (i * Route.STEP >= next && cur.isNotEmpty()) { out.add(cur); cur = LinkedHashSet(); next += chunk }
        val x = route.x[i]; val z = route.z[i]
        for (cx in floor((x - radius) / c).toInt()..floor((x + radius) / c).toInt())
            for (cz in floor((z - radius) / c).toInt()..floor((z + radius) / c).toInt()) {
                val k = Dem.key(cx, cz)
                if (seen.add(k)) cur.add(k)
            }
    }
    if (cur.isNotEmpty() || out.isEmpty()) out.add(cur)
    return out
}

/** Abfrage über die Zellen, je Zeile zu Rechtecken zusammengefasst. */
internal fun Geo.cellQuery(route: Route, cells: Set<Long>, out: String = "out geom qt;", stmt: (String) -> String): String {
    val c = QCELL
    val rows = cells.groupBy({ it.toInt() }, { (it shr 32).toInt() })
    val q = StringBuilder("[out:json][timeout:180];(")
    for ((cz, xs) in rows) {
        val sorted = xs.sorted()
        var s0 = sorted[0]; var p = s0
        for (k in 1..sorted.size) {
            val x = sorted.getOrNull(k)
            if (x != null && x == p + 1) { p = x; continue }
            val sw = route.toLatLon(s0 * c, (cz + 1) * c) // Süd-West (z = −Nord)
            val ne = route.toLatLon((p + 1) * c, cz * c)
            q.append(stmt(String.format(java.util.Locale.US, "(%.5f,%.5f,%.5f,%.5f)", sw[0], sw[1], ne[0], ne[1])))
            if (x != null) { s0 = x; p = x }
        }
    }
    return q.append(");").append(out).toString()
}

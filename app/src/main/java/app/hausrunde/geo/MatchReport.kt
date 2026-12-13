package app.hausrunde.geo

import app.hausrunde.geo.Match.Leg
import app.hausrunde.geo.Match.Result
import app.hausrunde.route.Route
import java.util.Locale

// Netz-Zuordnung: Bericht und Prüfdatei

internal fun Match.report(route: Route, g: RoadGraph, legs: List<Leg>, dist: FloatArray, uturns: List<Int>, ms: Long): List<String> {
    val out = ArrayList<String>()
    val n = route.n
    fun km(t: Int) = String.format(Locale.GERMANY, "%.2f", t * Route.STEP / 1000)
    fun ll(t: Int): String { val p = route.toLatLon(route.x[t], route.z[t]); return String.format(Locale.US, "%.5f, %.5f", p[0], p[1]) }
    val valid = dist.filter { !it.isNaN() }
    var mx = 0; for (t in 0 until n) if (!dist[t].isNaN() && (dist[mx].isNaN() || dist[t] > dist[mx])) mx = t
    var cyc = 0f; var road = 0f; var gap = 0f
    for (l in legs) when {
        l.edge < 0 -> gap += l.length
        isCycle(g.ways[g.way[l.edge]].kind) -> cyc += l.length
        else -> road += l.length
    }
    val tot = (cyc + road + gap).coerceAtLeast(1f)
    out.add(String.format(Locale.GERMANY,
        "Netz-Zuordnung „%s“: %.0f %% der Punkte auf Wegen, Pfad %.1f km (Radweg/Weg %.0f %%, Fahrbahn %.0f %%, ohne Weg %.0f %%), Abstand zur Aufzeichnung Ø %.1f m, max. %.1f m bei %s km (%s), %d Wenden, %d ms",
        route.name, valid.size * 100.0 / n, tot / 1000, cyc * 100 / tot, road * 100 / tot, gap * 100 / tot,
        if (valid.isEmpty()) 0.0 else valid.average(), if (dist[mx].isNaN()) 0f else dist[mx], km(mx), ll(mx), uturns.size, ms))
    // Lücken
    val gaps = legs.filter { it.edge < 0 }
    if (gaps.isNotEmpty()) out.add("Ohne Weg: " + gaps.joinToString("; ") { l ->
        String.format(Locale.GERMANY, "%s–%s km (%.0f m, %s)", km(l.obsFrom), km(l.obsTo), l.length, ll((l.obsFrom + l.obsTo) / 2))
    })
    if (uturns.isNotEmpty()) out.add("Wenden bei " + uturns.joinToString { "${km(it)} km (${ll(it)})" })
    // weit von der Aufzeichnung (> 12 m über ≥ 30 m)
    val far = ArrayList<String>()
    var t = 0
    while (t < n) {
        if (dist[t].isNaN() || dist[t] <= 12f) { t++; continue }
        var e = t; var m = 0f
        while (e < n && !dist[e].isNaN() && dist[e] > 12f) { m = maxOf(m, dist[e]); e++ }
        if ((e - t) * Route.STEP >= 30) far.add(String.format(Locale.GERMANY, "%s–%s km bis %.0f m (%s)", km(t), km(e - 1), m, ll((t + e) / 2)))
        t = e
    }
    if (far.isNotEmpty()) out.add("Weit neben der Aufzeichnung: " + far.joinToString("; "))
    // Wegfolge (gleicher Name und gleiche Art zusammengefasst, Kilometer entlang des Pfads)
    val seq = ArrayList<String>()
    var pos = 0f; var start = 0f; var label: String? = null
    var lastCyc: Boolean? = null
    val switches = ArrayList<String>()
    fun flush(end: Float) { label?.let { seq.add(String.format(Locale.GERMANY, "%.2f–%.2f %s", start / 1000, end / 1000, it)) } }
    for (l in legs) {
        val lab: String; val cy: Boolean?
        if (l.edge < 0) { lab = "ohne Weg"; cy = null } else {
            val w = g.ways[g.way[l.edge]]
            lab = "${w.name ?: "–"} (${RoadGraph.KIND_NAMES.getOrElse(w.kind) { "?" }})"
            cy = isCycle(w.kind)
        }
        if (lab != label) { flush(pos); label = lab; start = pos }
        if (cy != null && lastCyc != null && cy != lastCyc)
            switches.add(String.format(Locale.GERMANY, "%.2f km %s", pos / 1000, if (cy) "→ Radweg/Weg" else "→ Fahrbahn"))
        if (cy != null) lastCyc = cy
        pos += l.length
    }
    flush(pos)
    if (switches.isNotEmpty()) out.add("Wechsel Fahrbahn/Radweg (Pfad-km): " + switches.joinToString("; "))
    seq.chunked(25).forEachIndexed { i, c -> out.add("Wegfolge${if (i > 0) " (Forts.)" else ""} (Pfad-km): " + c.joinToString(" · ")) }
    return out
}

/** Prüfdatei: Aufzeichnung und Pfad als zwei Tracks, Wegpunkte an Lücken und Wenden */
fun Match.gpx(route: Route, g: RoadGraph, res: Result): String {
    val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Homeloop\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
    fun pt(tag: String, x: Float, z: Float, inner: String = "") {
        val p = route.toLatLon(x, z)
        sb.append(String.format(Locale.US, "<%s lat=\"%.7f\" lon=\"%.7f\">%s</%s>\n", tag, p[0], p[1], inner, tag))
    }
    for (l in res.legs) if (l.edge < 0) {
        val t = (l.obsFrom + l.obsTo) / 2
        pt("wpt", route.x[t], route.z[t], String.format(Locale.GERMANY, "<name>ohne Weg %.0f m</name>", l.length))
    }
    sb.append("<trk><name>Aufzeichnung</name><trkseg>\n")
    for (t in 0 until route.n) pt("trkpt", route.x[t], route.z[t])
    sb.append("</trkseg></trk>\n<trk><name>Netz</name><trkseg>\n")
    val (xs, zs) = line(route, g, res.legs)
    for (i in xs.indices) pt("trkpt", xs[i], zs[i])
    sb.append("</trkseg></trk>\n</gpx>\n")
    return sb.toString()
}

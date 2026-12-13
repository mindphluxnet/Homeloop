package app.hausrunde.geo

import app.hausrunde.geo.Match.Leg
import app.hausrunde.geo.Match.Result
import app.hausrunde.route.Route
import kotlin.math.sqrt

// Netz-Zuordnung: Strecke und Nebenwege aus den befahrenen Kanten

/** Linie des Pfads (Lücken: die Aufzeichnung) */
fun Match.line(route: Route, g: RoadGraph, legs: List<Leg>): Pair<FloatArray, FloatArray> {
    val xs = ArrayList<Float>(); val zs = ArrayList<Float>()
    for (l in legs) {
        // kurze Lücken (Wechsel zwischen Wegen ohne kartierte Verbindung): direkt verbinden statt Zacke
        if (l.edge < 0) { if (l.length >= 15f) for (t in l.obsFrom..l.obsTo) { xs.add(route.x[t]); zs.add(route.z[t]) } }
        else g.appendLine(l.edge, l.a, l.b, xs, zs)
    }
    return xs.toFloatArray() to zs.toFloatArray()
}

/**
 * Befahrbare Strecke aus dem Pfad: alle [Route.STEP] m ein Punkt auf der OSM-Mitte, Art (+ Brücke) aus dem Weg,
 * Höhe aus [heights] (Straßenhöhen des Netzes; Lücken dazwischen linear), ohne aus der Aufzeichnung (nächster
 * Punkt). Lücken ab 15 m folgen der Aufzeichnung (als Nebenstraße), kürzere werden direkt verbunden.
 */
fun Match.toRoute(raw: Route, g: RoadGraph, res: Result, heights: RoadHeights? = null): Route {
    val xs = ArrayList<Float>(); val zs = ArrayList<Float>(); val ks = ArrayList<Int>(); val hs = ArrayList<Float>()
    val es = ArrayList<Int>()
    val ls = ArrayList<Float>()
    for (l in res.legs) {
        val before = xs.size
        val k: Int
        val lane: Float
        if (l.edge < 0) {
            if (l.length < 15f) continue
            for (t in l.obsFrom..l.obsTo) { xs.add(raw.x[t]); zs.add(raw.z[t]) }
            k = Kind.MINOR or Kind.OFF
            lane = 0f
        } else {
            g.appendLine(l.edge, l.a, l.b, xs, zs)
            val w = g.ways[g.way[l.edge]]
            k = w.kind or if (w.bridge) Kind.BRIDGE else 0
            lane = laneOf(w)
        }
        while (ls.size < xs.size) ls.add(lane)
        // Art gilt für das Segment, das zum neuen Punkt führt
        while (ks.size < xs.size) ks.add(k)
        while (es.size < xs.size) es.add(l.edge)
        while (hs.size < xs.size) hs.add(if (heights != null && l.edge >= 0) heights.onEdge(l.edge, xs[hs.size], zs[hs.size]) else Float.NaN)
        if (before == 0 && ks.isNotEmpty()) ks[0] = k
    }
    val m = xs.size
    if (m < 2) return raw
    val cum = DoubleArray(m)
    for (i in 1 until m) cum[i] = cum[i - 1] + sqrt(((xs[i] - xs[i - 1]) * (xs[i] - xs[i - 1]) + (zs[i] - zs[i - 1]) * (zs[i] - zs[i - 1])).toDouble())
    val cnt = (cum[m - 1] / Route.STEP).toInt() + 1
    val rx = FloatArray(cnt); val rz = FloatArray(cnt); val rk = ByteArray(cnt); val rh = DoubleArray(cnt)
    val rl = FloatArray(cnt)
    var seg = 0
    var p = 0
    for (i in 0 until cnt) {
        val d = i * Route.STEP
        while (seg < m - 2 && cum[seg + 1] < d) seg++
        val len = (cum[seg + 1] - cum[seg]).coerceAtLeast(1e-6)
        val f = ((d - cum[seg]) / len).coerceIn(0.0, 1.0).toFloat()
        rx[i] = xs[seg] + (xs[seg + 1] - xs[seg]) * f
        rz[i] = zs[seg] + (zs[seg + 1] - zs[seg]) * f
        rk[i] = ks[seg + 1].toByte()
        rl[i] = ls[seg + 1]
        // Höhe: nächster Punkt der Aufzeichnung (vorwärts gesucht, damit Hin- und Rückweg getrennt bleiben)
        var bi = p; var bd = Float.MAX_VALUE
        for (q in (p - 20).coerceAtLeast(0)..(p + 60).coerceAtMost(raw.n - 1)) {
            val dx = raw.x[q] - rx[i]; val dz = raw.z[q] - rz[i]
            val dd = dx * dx + dz * dz
            if (dd < bd) { bd = dd; bi = q }
        }
        p = bi
        val ha = hs[seg]; val hb = hs[seg + 1]
        val edge = es[seg + 1]
        rh[i] = when {
            heights == null -> raw.h[bi].toDouble()
            // an jedem Punkt aus den Straßenhöhen (nicht linear zwischen den Wegpunkten – lange gerade Stücke
            // haben keine, die Fahrbahn folgt aber den 4-m-Stützpunkten)
            edge >= 0 && !ha.isNaN() && !hb.isNaN() -> heights.onEdge(edge, rx[i], rz[i]).toDouble()
            !ha.isNaN() && !hb.isNaN() -> (ha + (hb - ha) * f).toDouble()
            else -> Double.NaN
        }
    }
    // Lücken (ohne Weg) linear zwischen den Netzhöhen; ganz ohne: Aufzeichnung
    if (heights != null) {
        val known = (0 until cnt).filter { !rh[it].isNaN() }
        if (known.isEmpty()) for (i in 0 until cnt) rh[i] = raw.h[0].toDouble() else {
            var k = 0
            for (i in 0 until cnt) {
                if (!rh[i].isNaN()) continue
                while (k < known.size - 1 && known[k + 1] < i) k++
                val a = known[k]; val b = known.firstOrNull { it > i }
                rh[i] = when {
                    a > i -> rh[a]
                    b == null -> rh[a]
                    else -> rh[a] + (rh[b] - rh[a]) * (i - a) / (b - a)
                }
            }
        }
    }
    return Route(raw.name, rx, rz, FloatArray(cnt) { rh[it].toFloat() }, Route.grades(rh), raw.lat0, raw.lon0, rk, lane = rl)
}

/**
 * Rechts fahren: Abstand der Spurmitte von der Wegmitte. Mit Gegenverkehr die Mitte der rechten Hälfte (bei
 * schmalen Straßen mindestens 1 m vom Rand), Einbahnstraßen knapp rechts, Rad-, Feld- und Fußwege auf der Mitte.
 */
fun Match.laneOf(w: Way): Float = when {
    w.kind > Kind.SERVICE -> 0f
    w.oneway && w.lanes < 2 -> (w.half - 1f).coerceIn(0f, 0.3f)
    else -> minOf(w.half / 2, w.half - 1f).coerceAtLeast(0f)
}

/**
 * Nebenstraßen: alle gezeichneten Wege ohne die Stücke, die der Pfad befährt (die Strecke zeichnet sie selbst).
 * Genau an den befahrenen Lagen geschnitten; Kreisel bleiben ganz (die Strecke liegt obendrauf), Querungen
 * werden nicht gezeichnet.
 */
fun Match.sideWays(g: RoadGraph, legs: List<Leg>): List<Way> {
    // befahrene Bereiche je Weg, in m ab Wegbeginn
    val cov = HashMap<Int, ArrayList<FloatArray>>()
    for (l in legs) {
        if (l.edge < 0) continue
        val wi = g.way[l.edge]
        val off = wayPos(g, l.edge)
        cov.getOrPut(wi) { ArrayList() }.add(floatArrayOf(off + minOf(l.a, l.b), off + maxOf(l.a, l.b)))
    }
    val out = ArrayList<Way>()
    for ((wi, w) in g.ways.withIndex()) {
        if (w.crossing) continue
        val c = cov[wi]
        if (c == null || (w.closed && w.kind <= Kind.MINOR)) { out.add(w); continue }
        c.sortBy { it[0] }
        val m = w.x.size
        val cum = FloatArray(m)
        for (j in 1 until m) cum[j] = cum[j - 1] + sqrt((w.x[j] - w.x[j - 1]) * (w.x[j] - w.x[j - 1]) + (w.z[j] - w.z[j - 1]) * (w.z[j] - w.z[j - 1]))
        // freie Bereiche = Rest
        var from = 0f
        val free = ArrayList<FloatArray>()
        for (iv in c) { if (iv[0] > from) free.add(floatArrayOf(from, iv[0])); from = maxOf(from, iv[1]) }
        if (cum[m - 1] > from) free.add(floatArrayOf(from, cum[m - 1]))
        for (iv in free) {
            if (iv[1] - iv[0] < 1f) continue
            val px = ArrayList<Float>(); val pz = ArrayList<Float>()
            fun at(s: Float) {
                var j = 0
                while (j < m - 2 && cum[j + 1] < s) j++
                val l = (cum[j + 1] - cum[j]).coerceAtLeast(1e-6f)
                val f = ((s - cum[j]) / l).coerceIn(0f, 1f)
                px.add(w.x[j] + (w.x[j + 1] - w.x[j]) * f); pz.add(w.z[j] + (w.z[j + 1] - w.z[j]) * f)
            }
            at(iv[0])
            for (j in 0 until m) if (cum[j] > iv[0] + 0.01f && cum[j] < iv[1] - 0.01f) { px.add(w.x[j]); pz.add(w.z[j]) }
            at(iv[1])
            out.add(w.copy(px.toFloatArray(), pz.toFloatArray()))
        }
    }
    return out
}

/** Lage des Anfangsknotens der Kante [e] auf ihrem Weg (m ab Wegbeginn) */
internal fun Match.wayPos(g: RoadGraph, e: Int): Float {
    val w = g.ways[g.way[e]]
    var s = 0f
    for (j in 0 until g.j0[e]) s += sqrt((w.x[j + 1] - w.x[j]) * (w.x[j + 1] - w.x[j]) + (w.z[j + 1] - w.z[j]) * (w.z[j + 1] - w.z[j]))
    return s
}

internal fun Match.isCycle(k: Int) = k == Kind.CYCLE || k == Kind.TRACK || k == Kind.PATH

package app.hausrunde.geo

import app.hausrunde.route.Route
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Map-Matching: welche zusammenhängende Folge von Wegen des [RoadGraph] wurde gefahren? Hidden-Markov-Modell nach
 * Newson/Krumm: je Streckenpunkt (alle 5 m) bis zu [K] Kandidaten (Kante, Richtung, Lage) bis [REACH] m plus ein
 * Zustand „kein Weg“ (OFF, für Plätze, Parkplätze, Lücken in OSM). Übergänge nur über echte Verbindungen im Netz;
 * Viterbi wählt die wahrscheinlichste Folge.
 */
object Match {
    internal const val REACH = 25f
    internal const val K = 8
    /** GPS-Streuung (m) */
    internal const val SIGMA = 5.0
    /** Toleranz Netzweg vs. Luftlinie (m) */
    internal const val BETA = 4.0
    /** OFF: Emission wie ein Kandidat in 22 m Abstand; Wechsel zu/von OFF */
    internal val OFF_EM = -(22.0 * 22.0) / (2 * SIGMA * SIGMA)
    internal const val OFF_SWITCH = -3.0
    /** Wende: an einer Stelle, an der die Aufzeichnung wirklich kehrt, sonst teuer */
    internal const val UTURN_REAL = -2.0
    internal const val UTURN_ELSE = -20.0
    /** Vorliebe je Wegart (Strafe): Radwege bevorzugt, Fahrbahn leicht, für Räder gesperrt stark */
    internal val KIND_COST = doubleArrayOf(1.0, 1.0, 0.8, 0.8, 0.0, 0.3, 0.5, 9.0, 9.0)
    internal const val NO_BIKE = 5.0

    /**
     * Stück des Pfads: auf Kante [edge] in Richtung [dir] (+1 = vom Anfangs- zum Endknoten) von Lage [a] bis [b]
     * (m ab Anfangsknoten). [edge] = −1: kein Weg, Aufzeichnung von Punkt [obsFrom] bis [obsTo].
     */
    class Leg(val edge: Int, val dir: Int, val a: Float, var b: Float, val obsFrom: Int, var obsTo: Int) {
        val length get() = if (edge < 0) (obsTo - obsFrom) * Route.STEP.toFloat() else abs(b - a)
    }

    class Result(val legs: List<Leg>, val dist: FloatArray, val onNet: Float, val report: List<String>, val ms: Long)

    internal class States(val e: IntArray, val d: IntArray, val s: FloatArray, val px: FloatArray, val pz: FloatArray, val em: DoubleArray) {
        val n get() = e.size // + OFF als Index n
    }

    fun run(route: Route, g: RoadGraph): Result {
        val t0 = System.currentTimeMillis()
        val n = route.n
        val head = FloatArray(n) { route.heading(it) }
        fun turn(a: Int, b: Int): Double {
            var d = (head[b.coerceIn(0, n - 1)] - head[a.coerceIn(0, n - 1)]).toDouble()
            while (d > PI) d -= 2 * PI
            while (d < -PI) d += 2 * PI
            return abs(d)
        }
        // 1) Kandidaten je Punkt
        val st = Array(n) { t ->
            val x = route.x[t]; val z = route.z[t]
            val fx = sin(head[t]); val fz = cos(head[t])
            val kh = if (turn(t - 2, t + 2) > PI / 4) 2.0 else 6.0
            val c = ArrayList<DoubleArray>()
            for (h in g.near(x, z, REACH)) {
                val w = g.ways[g.way[h.edge]]
                val base = -(h.dist.toDouble() * h.dist) / (2 * SIGMA * SIGMA) - KIND_COST.getOrElse(w.kind) { 9.0 } - if (w.noBike) NO_BIKE else 0.0
                val cs = (h.dx * fx + h.dz * fz).toDouble()
                for (d in intArrayOf(1, -1)) {
                    if (d < 0 && w.oneway) continue
                    val em = base - kh * (1 - cs * d)
                    c.add(doubleArrayOf(h.edge.toDouble(), d.toDouble(), h.along.toDouble(), h.x.toDouble(), h.z.toDouble(), em))
                }
            }
            c.sortByDescending { it[5] }
            val m = minOf(K, c.size)
            States(IntArray(m) { c[it][0].toInt() }, IntArray(m) { c[it][1].toInt() }, FloatArray(m) { c[it][2].toFloat() },
                FloatArray(m) { c[it][3].toFloat() }, FloatArray(m) { c[it][4].toFloat() }, DoubleArray(m) { c[it][5] })
        }
        val uturnOk = BooleanArray(n) { turn(it - 3, it + 3) > PI * 150 / 180 }

        // 2) Viterbi
        val back = arrayOfNulls<IntArray>(n)
        var score = DoubleArray(st[0].n + 1) { if (it < st[0].n) st[0].em[it] else OFF_EM }
        for (t in 1 until n) {
            val a = st[t - 1]; val b = st[t]
            val step = sqrt(((route.x[t] - route.x[t - 1]) * (route.x[t] - route.x[t - 1]) + (route.z[t] - route.z[t - 1]) * (route.z[t] - route.z[t - 1])).toDouble())
            val bound = (2 * step + 60).toFloat()
            val cache = HashMap<Int, HashMap<Int, Float>>()
            val ns = DoubleArray(b.n + 1) { Double.NEGATIVE_INFINITY }
            val bk = IntArray(b.n + 1) { -1 }
            val uPen = if (uturnOk[t]) UTURN_REAL else UTURN_ELSE
            for (j in 0..b.n) {
                val em = if (j < b.n) b.em[j] else OFF_EM
                for (i in 0..a.n) {
                    val si = score[i]
                    if (si == Double.NEGATIVE_INFINITY) continue
                    val tr = when {
                        i == a.n && j == b.n -> 0.0
                        i == a.n || j == b.n -> OFF_SWITCH
                        else -> {
                            val nd = netDist(g, a.e[i], a.d[i], a.s[i], b.e[j], b.d[j], b.s[j], bound, cache)
                            if (nd.isNaN()) continue
                            val ut = a.e[i] == b.e[j] && a.d[i] != b.d[j]
                            -abs(nd - step) / BETA + if (ut) uPen else 0.0
                        }
                    }
                    val v = si + tr + em
                    if (v > ns[j]) { ns[j] = v; bk[j] = i }
                }
            }
            back[t] = bk
            score = ns
        }
        // 3) Rückverfolgung
        val choice = IntArray(n)
        var best = 0
        for (j in score.indices) if (score[j] > score[best]) best = j
        choice[n - 1] = best
        for (t in n - 1 downTo 1) choice[t - 1] = back[t]!![choice[t]].coerceAtLeast(0)

        // 4) Pfad aus Kanten-Stücken
        val legs = ArrayList<Leg>()
        val dist = FloatArray(n) { Float.NaN }
        val uturns = ArrayList<Int>()
        var cur: Leg? = null
        for (t in 0 until n) {
            val s = st[t]; val c = choice[t]
            if (c >= s.n) {
                // kein Weg
                if (cur != null && cur.edge < 0) cur.obsTo = t else { cur = Leg(-1, 0, 0f, 0f, t, t); legs.add(cur) }
                continue
            }
            dist[t] = sqrt((s.px[c] - route.x[t]) * (s.px[c] - route.x[t]) + (s.pz[c] - route.z[t]) * (s.pz[c] - route.z[t]))
            val e = s.e[c]; val d = s.d[c]; val pos = s.s[c]
            val prev = if (t > 0 && cur != null && cur.edge >= 0) st[t - 1].let { p -> Triple(p.e[choice[t - 1]], p.d[choice[t - 1]], p.s[choice[t - 1]]) } else null
            if (prev == null) { cur = Leg(e, d, pos, pos, t, t); legs.add(cur); continue }
            val (pe, pd, ps) = prev
            val l = cur!!
            if (pe == e && pd == d && (pos - ps) * d >= -1f) { l.b = if ((pos - ps) * d >= 0) pos else l.b; l.obsTo = t; continue }
            if (pe == e && pd != d) {
                // Wende auf der Kante
                uturns.add(t)
                cur = Leg(e, d, l.b, pos, t, t); legs.add(cur); continue
            }
            // über Knoten: bis zum Ende der Kante, Zwischenkanten, dann ab Anfang der neuen
            val exit = if (pd > 0) g.to[pe] else g.from[pe]
            val entry = if (d > 0) g.from[e] else g.to[e]
            val via = path(g, exit, entry, 2000f)
            l.b = if (pd > 0) g.len[pe] else 0f
            if (via != null) for ((ve, vd) in via) legs.add(Leg(ve, vd, if (vd > 0) 0f else g.len[ve], if (vd > 0) g.len[ve] else 0f, t, t))
            if (e == pe) uturns.add(t)
            cur = Leg(e, d, if (d > 0) 0f else g.len[e], pos, t, t); legs.add(cur)
        }
        val ms = System.currentTimeMillis() - t0
        return Result(legs, dist, choice.indices.count { choice[it] < st[it].n }.toFloat() / n, report(route, g, legs, dist, uturns, ms), ms)
    }

}

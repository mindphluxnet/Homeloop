package app.hausrunde.geo

import java.util.PriorityQueue
import kotlin.math.abs

// Netz-Zuordnung: Wege im Netz

/** Netzweg von Zustand (e1, d1, s1) zu (e2, d2, s2) in m, NaN wenn nicht innerhalb [bound] erreichbar */
internal fun Match.netDist(g: RoadGraph, e1: Int, d1: Int, s1: Float, e2: Int, d2: Int, s2: Float, bound: Float,
                    cache: HashMap<Int, HashMap<Int, Float>>): Float {
    if (e1 == e2) {
        if (d1 == d2) { val diff = (s2 - s1) * d1; if (diff >= -1f) return maxOf(diff, 0f) }
        else return abs(s2 - s1) // Wende auf der Kante
    }
    val exit = if (d1 > 0) g.to[e1] else g.from[e1]
    val rem = if (d1 > 0) g.len[e1] - s1 else s1
    if (rem > bound) return Float.NaN
    val entry = if (d2 > 0) g.from[e2] else g.to[e2]
    val enter = if (d2 > 0) s2 else g.len[e2] - s2
    val dm = cache.getOrPut(exit) { dijkstra(g, exit, bound) }
    val dn = dm[entry] ?: return Float.NaN
    val tot = rem + dn + enter
    return if (tot > bound * 2) Float.NaN else tot
}

/** Entfernungen von Knoten [src] bis [bound] m (Einbahnen beachtet) */
internal fun Match.dijkstra(g: RoadGraph, src: Int, bound: Float): HashMap<Int, Float> {
    val dist = HashMap<Int, Float>()
    val q = PriorityQueue<Pair<Float, Int>>(compareBy { it.first })
    dist[src] = 0f; q.add(0f to src)
    while (q.isNotEmpty()) {
        val (du, u) = q.poll()!!
        if (du > (dist[u] ?: Float.MAX_VALUE)) continue
        for (e in g.adj[u]) {
            val v = when {
                g.from[e] == u -> g.to[e]
                g.to[e] == u && !g.oneway(e) -> g.from[e]
                else -> continue
            }
            val nd = du + g.len[e]
            if (nd > bound) continue
            if (nd < (dist[v] ?: Float.MAX_VALUE)) { dist[v] = nd; q.add(nd to v) }
        }
    }
    return dist
}

/** kürzester Weg von Knoten [a] nach [b] als (Kante, Richtung), leer wenn a == b, null wenn nicht erreichbar */
internal fun Match.path(g: RoadGraph, a: Int, b: Int, bound: Float): List<Pair<Int, Int>>? {
    if (a == b) return emptyList()
    val dist = HashMap<Int, Float>(); val pred = HashMap<Int, Int>()
    val q = PriorityQueue<Pair<Float, Int>>(compareBy { it.first })
    dist[a] = 0f; q.add(0f to a)
    while (q.isNotEmpty()) {
        val (du, u) = q.poll()!!
        if (u == b) break
        if (du > (dist[u] ?: Float.MAX_VALUE)) continue
        for (e in g.adj[u]) {
            val v = when {
                g.from[e] == u -> g.to[e]
                g.to[e] == u && !g.oneway(e) -> g.from[e]
                else -> continue
            }
            val nd = du + g.len[e]
            if (nd > bound) continue
            if (nd < (dist[v] ?: Float.MAX_VALUE)) { dist[v] = nd; pred[v] = e; q.add(nd to v) }
        }
    }
    if (b !in dist) return null
    val out = ArrayList<Pair<Int, Int>>()
    var v = b
    while (v != a) {
        val e = pred[v]!!
        val u = if (g.to[e] == v && g.from[e] != v) g.from[e] else if (g.from[e] == v) g.to[e] else g.from[e]
        out.add(e to if (g.to[e] == v) 1 else -1)
        v = u
    }
    out.reverse()
    return out
}

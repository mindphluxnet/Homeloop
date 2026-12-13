package app.hausrunde.route

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Abzweig: Stück [cFrom] … [cTo] einer anderen Strecke [src] (in der Projektion der Hauptstrecke), das die
 * Hauptstrecke nach Punkt [mFrom] verlässt und bei [mTo] wieder erreicht – bzw. heim führt (mTo = letzter Punkt).
 */
class Branch(val name: String, val src: Route, val cFrom: Int, val cTo: Int, val mFrom: Int, val mTo: Int) {
    val length get() = (cTo - cFrom) * Route.STEP
    /** Längenunterschied gegenüber dem ersetzten Stück der Hauptstrecke (m, negativ = Abkürzung) */
    val delta get() = length - (mTo - mFrom) * Route.STEP
}

/**
 * Sucht Gabelungen mit anderen Strecken: nur über die Geometrie (Punkte im Raster), ohne Kartendaten.
 * Eine andere Strecke gilt als „auf der Hauptstrecke“, wo sie näher als [ON] m in gleicher Richtung verläuft.
 */
object Branches {
    private const val ON = 25f
    private const val FAR = 80f
    private const val MIN_LEN = 500.0
    private const val MAX_LEN = 40000.0
    private const val MIN_DELTA = 1500.0
    private const val MAX_TOTAL = 60000.0
    /** Hauptstrecke und Abzweige zusammen (Speicher, Ladezeit) */
    private const val MAX_WORLD = 130000.0
    private const val MAX_COUNT = 4
    private const val MIN_GAP = 500.0

    fun find(main: Route, others: List<Route>, log: (String) -> Unit): List<Branch> {
        val near = Grid(main, ON)
        val far = Grid(main, FAR)
        val cands = ArrayList<Branch>()
        for (o in others) for (c in listOf(o, reversed(o))) {
            val on = IntArray(c.n) { j ->
                val i = near.nearest(c.x[j], c.z[j], ON)
                if (i < 0) -1 else {
                    val (mx, mz) = dir(main, i); val (cx, cz) = dir(c, j)
                    val l = sqrt((mx * mx + mz * mz) * (cx * cx + cz * cz))
                    if (l > 0 && (mx * cx + mz * cz) / l > 0.5f) i else -1
                }
            }
            var j = 0
            while (j < c.n) {
                if (on[j] >= 0) { j++; continue }
                var e = j
                while (e < c.n && on[e] < 0) e++
                if (j > 0) cand(main, c, on, j, e, far)?.let { cands.add(it) }
                j = e
            }
        }
        // Auswahl: beste Abkürzung, beste Verlängerung, dann nach Längenunterschied; Gabelungen nicht zu dicht,
        // keine zwei Abzweige über dieselben Straßen
        val ok = cands.filter { it.length in MIN_LEN..MAX_LEN && abs(it.delta) >= MIN_DELTA && it.mFrom * Route.STEP >= 300 }
        val order = ArrayList<Branch>()
        ok.minByOrNull { it.delta }?.takeIf { it.delta < 0 }?.let { order.add(it) }
        ok.maxByOrNull { it.delta }?.takeIf { it.delta > 0 }?.let { order.add(it) }
        order.addAll(ok.sortedByDescending { abs(it.delta) })
        val chosen = ArrayList<Branch>()
        var total = 0.0
        val budget = minOf(MAX_TOTAL, MAX_WORLD - main.length)
        for (b in order) {
            if (b in chosen || chosen.size >= MAX_COUNT) continue
            if (total + b.length > budget) continue
            if (chosen.any { abs(it.mFrom - b.mFrom) * Route.STEP < MIN_GAP }) continue
            if (chosen.any { overlap(it, b) > 0.5f }) continue
            chosen.add(b); total += b.length
        }
        log("Abzweige: ${cands.size} gefunden, ${chosen.size} gewählt" + chosen.joinToString("") {
            String.format(java.util.Locale.GERMANY, "; %s bei %.1f km → %s, %.1f km lang (%+.1f km)", it.name, it.mFrom * Route.STEP / 1000,
                if (it.mTo >= main.n - 1) "heim" else String.format(java.util.Locale.GERMANY, "%.1f km", it.mTo * Route.STEP / 1000),
                it.length / 1000, it.delta / 1000)
        })
        return chosen
    }

    /** Abseits-Stück j until e der Strecke c (davor auf der Hauptstrecke) → Abzweig oder null */
    private fun cand(main: Route, c: Route, on: IntArray, j: Int, e: Int, far: Grid): Branch? {
        if ((e - j) * Route.STEP < MIN_LEN) return null
        val a = on[j - 1]
        val r: Int
        val cTo: Int
        if (e < c.n) { r = on[e]; cTo = e } else {
            // bis zum Ende abseits: nur, wenn sie dort ankommt, wo auch die Hauptstrecke endet (zu Hause)
            val dx = c.x[c.n - 1] - main.x[main.n - 1]; val dz = c.z[c.n - 1] - main.z[main.n - 1]
            if (dx * dx + dz * dz > 150f * 150f) return null
            r = main.n - 1; cTo = c.n - 1
        }
        if (r <= a + 40) return null
        // wirklich woanders (nicht nur ein paar Meter neben der Hauptstrecke)
        var away = false
        var k = j
        while (k < e) { if (far.nearest(c.x[k], c.z[k], FAR) < 0) { away = true; break }; k += 4 }
        if (!away) return null
        return Branch(c.name, c, j - 1, cTo, a, r)
    }

    /** Anteil der Punkte von b, die näher als 30 m an a liegen */
    private fun overlap(a: Branch, b: Branch): Float {
        val g = Grid(a.src, 30f, a.cFrom, a.cTo)
        var n = 0; var hit = 0
        var k = b.cFrom
        while (k <= b.cTo) { n++; if (g.nearest(b.src.x[k], b.src.z[k], 30f) >= 0) hit++; k += 4 }
        return if (n == 0) 0f else hit.toFloat() / n
    }

    private fun reversed(r: Route): Route {
        val n = r.n
        val h = FloatArray(n) { r.h[n - 1 - it] }
        return Route(r.name, FloatArray(n) { r.x[n - 1 - it] }, FloatArray(n) { r.z[n - 1 - it] }, h,
            Route.grades(DoubleArray(n) { h[it].toDouble() }), r.lat0, r.lon0)
    }

    private fun dir(r: Route, i: Int): Pair<Float, Float> {
        val a = (i - 2).coerceAtLeast(0); val b = (i + 2).coerceAtMost(r.n - 1)
        return (r.x[b] - r.x[a]) to (r.z[b] - r.z[a])
    }

    /** Punkte from … to einer Strecke im Raster (Zellgröße = Suchradius) */
    internal class Grid(val r: Route, val cell: Float, from: Int = 0, to: Int = r.n - 1) {
        private val map = HashMap<Long, ArrayList<Int>>()
        init { for (i in from..to) map.getOrPut(key(cx(r.x[i]), cx(r.z[i]))) { ArrayList(4) }.add(i) }
        private fun cx(v: Float) = floor(v / cell).toInt()
        private fun key(a: Int, b: Int) = (a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)

        /** nächster Punkt bis [rad] (≤ Zellgröße) oder −1 */
        fun nearest(x: Float, z: Float, rad: Float): Int {
            var best = -1; var bd = rad * rad
            val a = cx(x); val b = cx(z)
            for (i in a - 1..a + 1) for (j in b - 1..b + 1) for (p in map[key(i, j)] ?: continue) {
                val dx = r.x[p] - x; val dz = r.z[p] - z
                val d = dx * dx + dz * dz
                if (d < bd) { bd = d; best = p }
            }
            return best
        }
    }
}

/**
 * Hauptstrecke mit vorbereiteten Abzweigen. [world] enthält Hauptstrecke (Teil 0, Punkte 0 until [mainN]) und
 * die Abzweige als weitere Teile – daraus wird die Welt gebaut. Die gefahrene Strecke ist eine Folge von
 * Ausschnitten daraus ([plan]), so passen Lage und Höhe immer genau zur Welt.
 */
class Detours(val world: Route, val mainN: Int, val forks: List<Fork>) {
    /**
     * Gabelung: Abzweig = Teil [from] … [to] von [world]; verlässt die Hauptstrecke nach Punkt [mFrom], kommt
     * bei [mTo] wieder (mTo = mainN − 1: führt heim). [side] −1 links, +1 rechts.
     */
    class Fork(val name: String, val from: Int, val to: Int, val mFrom: Int, val mTo: Int, val side: Int,
               val delta: Double, val climb: Float, val mainClimb: Float) {
        var via: String? = null
    }

    /** Teilstück der Hauptstrecke? */
    fun isMain(r: IntRange) = r.last < mainN

    /** gefahrene Strecke aus Ausschnitten von [src] (world oder ihre überhöhte Darstellung) */
    fun compose(plan: List<IntRange>, src: Route): Route =
        if (plan.size == 1 && plan[0].first == 0 && plan[0].last == src.n - 1 && src.parts == null) src
        else Route.slices(src.name, plan.map { src to it })

    /** Index der Gabelung [f] in der nach [plan] gefahrenen Strecke, oder −1 (liegt nicht mehr voraus) */
    fun forkIndex(plan: List<IntRange>, f: Fork): Int {
        val last = plan.last()
        if (!isMain(last) || f.mFrom <= last.first || f.mFrom > last.last) return -1
        return plan.dropLast(1).sumOf { it.last - it.first + 1 } + (f.mFrom - last.first)
    }

    /** neuer Plan: an [f] abbiegen */
    fun take(plan: List<IntRange>, f: Fork): List<IntRange> {
        val last = plan.last()
        val out = ArrayList(plan.dropLast(1))
        out.add(last.first until f.mFrom)
        out.add(f.from..f.to)
        if (f.mTo + 1 <= mainN - 1) out.add(f.mTo + 1 until mainN)
        return out
    }

    /** Halte der Hauptstrecke (Streckenmeter) auf die nach [plan] gefahrene Strecke umrechnen; Abzweige ohne */
    fun <T> mapStops(plan: List<IntRange>, stops: List<T>, at: (T) -> Double, moved: (T, Double) -> T): List<T> {
        val out = ArrayList<T>()
        var o = 0
        for (r in plan) {
            if (isMain(r)) for (s in stops) {
                val i = at(s) / Route.STEP
                if (i >= r.first && i < r.last + 1) out.add(moved(s, at(s) + (o - r.first) * Route.STEP))
            }
            o += r.last - r.first + 1
        }
        return out
    }

    companion object {
        /** Abstand zur Mittellinie der Strecke, ab dem ein Abzweig sie verlassen hat (m) */
        private const val LEAVE = 6f

        /**
         * [main]: eingepasste Hauptstrecke; [mainRaw]: dieselbe vor dem Einpassen (dort wurden die Gabelungen
         * gefunden); [snap] passt ein Abzweigstück ein (und nimmt dessen Wege aus den Nebenstraßen).
         */
        /**
         * [used]: Index (in [branches]) jedes Abzweigs, der in die Welt kommt (in Aufrufreihenfolge von [snap]).
         * [align]: Höhen an beiden Enden an die Hauptstrecke angleichen – nur nötig, wenn die Höhen aus verschiedenen
         * Aufzeichnungen stammen; mit DGM-Höhen auf denselben OSM-Wegen verschöbe es den Abzweig (Heimweg endet nicht
         * genau am Ende der Hauptstrecke → Versatz bis nach Hause).
         */
        fun build(main: Route, mainRaw: Route, branches: List<Branch>, snap: (Route) -> Route, log: (String) -> Unit,
                  used: (Int) -> Unit = {}, align: Boolean = true): Detours {
            val pieces = ArrayList<Route>()
            val idx = ArrayList<IntArray>()
            val names = ArrayList<String>()
            val scale = main.n.toDouble() / mainRaw.n
            for ((bi, b) in branches.withIndex()) {
                val home = b.mTo >= mainRaw.n - 1
                // mit 50 m Überlappung einpassen: dann liegt die Gabelung selbst auf der Karte. Geschnitten wird erst
                // danach, wo der Abzweig die Fahrbahn der Strecke wirklich verlässt – beide liegen dort auf derselben
                // Mittellinie. (Roh lag das Ende des gemeinsamen Stücks bis 25 m daneben → Sprung übers Feld.)
                val full = snap(b.src.slice((b.cFrom - 10).coerceAtLeast(0), if (home) b.cTo else (b.cTo + 10).coerceAtMost(b.src.n - 1)))
                // nur gegen die Strecke um die Gabelung bzw. die Rückkehr prüfen: eine Runde kommt am Ende über
                // Straßen vom Anfang zurück, dort würde der Abzweig sonst am falschen Ende geschnitten
                fun off(i: Int, around: Int): Boolean {
                    for (k in (around - 300).coerceAtLeast(0)..(around + 300).coerceAtMost(main.n - 1)) {
                        val dx = main.x[k] - full.x[i]; val dz = main.z[k] - full.z[i]
                        if (dx * dx + dz * dz < LEAVE * LEAVE) return false
                    }
                    return true
                }
                val a0 = (b.mFrom * scale).toInt(); val a1 = (b.mTo * scale).toInt()
                var s = 0
                while (s < full.n && !off(s, a0)) s++
                var e = full.n - 1
                if (!home) while (e > s && !off(e, a1)) e--
                val start = (s - 1).coerceAtLeast(0); val end = if (home) full.n - 1 else (e + 1).coerceAtMost(full.n - 1)
                if (end <= start + 20) { log("Abzweig ${b.name}: verlässt die Strecke nicht"); continue }
                val p = full.slice(start, end)
                val f = nearest(main, p.x[0], p.z[0], (b.mFrom * scale).toInt())
                val t = if (home) main.n - 1 else nearest(main, p.x[p.n - 1], p.z[p.n - 1], (b.mTo * scale).toInt())
                if (f < 1 || t <= f + 20) { log("Abzweig ${b.name}: Gabelung nicht wiedergefunden"); continue }
                // Höhe an beide Enden der Hauptstrecke angleichen (andere Aufzeichnung, anderer Höhenfehler)
                val o0 = if (align) main.h[f] - p.h[0] else 0f; val o1 = if (align) main.h[t] - p.h[p.n - 1] else 0f
                val nh = FloatArray(p.n) { p.h[it] + o0 + (o1 - o0) * it / (p.n - 1).coerceAtLeast(1) }
                pieces.add(p.withHeights(nh)); idx.add(intArrayOf(f, t)); names.add(b.name); used(bi)
            }
            if (pieces.isEmpty()) return Detours(main, main.n, emptyList())
            val world = Route.slices(main.name, listOf(main to (0 until main.n)) + pieces.map { it to (0 until it.n) }, keepParts = true)
            val forks = ArrayList<Fork>()
            for (k in pieces.indices) {
                val from = world.parts!![k + 1]; val to = from + pieces[k].n - 1
                val (f, t) = idx[k].let { it[0] to it[1] }
                // Seite: Abzweig 40 m nach der Gabelung gegenüber der Hauptstrecke
                val fx = main.x[f]; val fz = main.z[f]
                val bx = world.x[minOf(from + 8, to)] - fx; val bz = world.z[minOf(from + 8, to)] - fz
                val mx = main.x[minOf(f + 8, main.n - 1)] - fx; val mz = main.z[minOf(f + 8, main.n - 1)] - fz
                val side = if (bx * -mz + bz * mx > 0) 1 else -1
                forks.add(Fork(names[k], from, to, f, t, side, (to - from) * Route.STEP - (t - f) * Route.STEP,
                    climb(world, from, to), climb(main, f, t)))
            }
            log("Abzweige eingepasst: " + forks.joinToString { String.format(java.util.Locale.GERMANY, "%s %s bei %.2f km (%+.1f km, ↑ %.0f statt %.0f m)",
                it.name, if (it.side < 0) "links" else "rechts", it.mFrom * Route.STEP / 1000, it.delta / 1000, it.climb, it.mainClimb) })
            return Detours(world, main.n, forks.sortedBy { it.mFrom })
        }

        private fun climb(r: Route, a: Int, b: Int): Float {
            var s = 0f
            for (i in a + 1..b) { val d = r.h[i] - r.h[i - 1]; if (d > 0) s += d }
            return s
        }

        /** nächster Punkt zu (x, z), zuerst ±1,5 km um [around], sonst überall */
        private fun nearest(r: Route, x: Float, z: Float, around: Int): Int {
            fun scan(a: Int, b: Int): Pair<Int, Float> {
                var best = -1; var bd = Float.MAX_VALUE
                for (i in a.coerceAtLeast(0)..b.coerceAtMost(r.n - 1)) {
                    val dx = r.x[i] - x; val dz = r.z[i] - z
                    val d = dx * dx + dz * dz
                    if (d < bd) { bd = d; best = i }
                }
                return best to bd
            }
            val (i, d) = scan(around - 300, around + 300)
            return if (d < 40f * 40f) i else scan(0, r.n - 1).first
        }
    }
}

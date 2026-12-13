package app.hausrunde.render

import app.hausrunde.geo.Kind
import app.hausrunde.route.Route
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Gelände an allen Straßen (Darstellungshöhen): ausgehend vom Höhenmodell wird es für jede Fahrbahn bis [REACH] m
 * daneben angepasst –
 * - talseitig angehoben bis zur Dammböschung (1 : 1,5 ab Bankett),
 * - bergseitig abgesenkt bis zur Einschnittböschung (1 : 1 nach [BERM] m ebener Mulde),
 * - unter der Fahrbahn knapp darunter (sonst sticht es durch),
 * - unter Brücken mindestens [CLEAR] m unter der Platte.
 * Erst alle Dämme, dann alle Einschnitte: eine Straße liegt nie unter dem Damm einer anderen (Radweg am Fuß des
 * Damms der Schnellstraße: der Damm endet an seinem Einschnitt). Straßen: alle Kanten des Netzes mit ihren
 * Straßenhöhen und die Strecke selbst (auch ihre Stücke ohne Weg).
 */
class Ground(route: Route, lines: RoadLines?, private val surface: ((Int, Float, Float, Float) -> Float)? = null) {
    // Segmente: Endpunkte, Höhen, halbe Breite, Brücke
    private val ax: FloatArray; private val az: FloatArray; private val bx: FloatArray; private val bz: FloatArray
    private val ha: FloatArray; private val hb: FloatArray; private val half: FloatArray; private val bridge: BooleanArray
    /** Netzkante je Segment, −1 für die Strecke */
    private val segEdge: IntArray
    // Raster: Zelle → Segmente (CSR)
    private val cellStart: IntArray
    private val cellSegs: IntArray
    private val minCx: Int; private val minCz: Int; private val w: Int; private val h: Int

    init {
        val l = ArrayList<FloatArray>()
        val br = ArrayList<Boolean>()
        val ed = ArrayList<Int>()
        // Strecke (alle Teile)
        for (i in 0 until route.n - 1) {
            if (!route.joined(i)) continue
            val k = route.kind?.get(i)?.toInt() ?: -1
            val hw = if (k < 0) 3.5f else if ((k and Kind.OFF) != 0) OFF_HALF else Kind.HALF[k and Kind.MASK]
            l.add(floatArrayOf(route.x[i], route.z[i], route.x[i + 1], route.z[i + 1], route.h[i], route.h[i + 1], hw))
            br.add(k >= 0 && (k and Kind.BRIDGE) != 0)
            ed.add(-1)
        }
        // Netz (dieselben Linien wie die Fahrbahnen)
        if (lines != null) for (e in 0 until lines.g.edgeCount) {
            if (!lines.drawn(e)) continue
            val xs = lines.x[e]; val zs = lines.z[e]; val hs = lines.h[e]
            val hw = lines.half(e); val b = lines.bridge(e)
            for (j in 0 until xs.size - 1) {
                l.add(floatArrayOf(xs[j], zs[j], xs[j + 1], zs[j + 1], hs[j], hs[j + 1], hw))
                br.add(b)
                ed.add(e)
            }
        }
        val n = l.size
        ax = FloatArray(n) { l[it][0] }; az = FloatArray(n) { l[it][1] }; bx = FloatArray(n) { l[it][2] }; bz = FloatArray(n) { l[it][3] }
        ha = FloatArray(n) { l[it][4] }; hb = FloatArray(n) { l[it][5] }; half = FloatArray(n) { l[it][6] }
        bridge = BooleanArray(n) { br[it] }
        segEdge = IntArray(n) { ed[it] }
        var x0 = Int.MAX_VALUE; var x1 = Int.MIN_VALUE; var z0 = Int.MAX_VALUE; var z1 = Int.MIN_VALUE
        fun range(s: Int): IntArray {
            val r = REACH + half[s]
            return intArrayOf(cell(min(ax[s], bx[s]) - r), cell(max(ax[s], bx[s]) + r), cell(min(az[s], bz[s]) - r), cell(max(az[s], bz[s]) + r))
        }
        for (s in 0 until n) { val r = range(s); x0 = min(x0, r[0]); x1 = max(x1, r[1]); z0 = min(z0, r[2]); z1 = max(z1, r[3]) }
        if (n == 0) { x0 = 0; x1 = 0; z0 = 0; z1 = 0 }
        minCx = x0; minCz = z0; w = x1 - x0 + 1; h = z1 - z0 + 1
        val count = IntArray(w * h + 1)
        for (s in 0 until n) { val r = range(s); for (cz in r[2]..r[3]) for (cx in r[0]..r[1]) count[(cz - minCz) * w + (cx - minCx)]++ }
        cellStart = IntArray(w * h + 1)
        for (c in 0 until w * h) cellStart[c + 1] = cellStart[c] + count[c]
        cellSegs = IntArray(cellStart[w * h])
        val fill = IntArray(w * h)
        for (s in 0 until n) {
            val r = range(s)
            for (cz in r[2]..r[3]) for (cx in r[0]..r[1]) { val c = (cz - minCz) * w + (cx - minCx); cellSegs[cellStart[c] + fill[c]++] = s }
        }
    }

    private fun cell(v: Float) = floor(v / CS).toInt()

    /**
     * Angepasste Höhe bei (x, z) zum Höhenmodell [base]. [out] (optional): out[0] = Abstand zum nächsten Fahrbahnrand
     * (negativ auf der Fahrbahn, MAX_VALUE ohne Straße in Reichweite), out[1] = dessen halbe Breite.
     */
    fun apply(x: Float, z: Float, base: Float, out: FloatArray? = null): Float {
        out?.let { it[0] = Float.MAX_VALUE; it[1] = 0f }
        val cx = cell(x) - minCx; val cz = cell(z) - minCz
        if (cx < 0 || cz < 0 || cx >= w || cz >= h) return base
        val c = cz * w + cx
        var dam = Float.NEGATIVE_INFINITY; var cut = Float.POSITIVE_INFINITY; var surf = Float.POSITIVE_INFINITY
        var under = Float.POSITIVE_INFINITY
        var edge = Float.MAX_VALUE
        // Abstand vom Fuß der Dammböschung bzw. vom Beginn der Einschnittböschung der jeweils maßgeblichen Straße
        var damOff = 0f; var cutOff = 0f
        for (q in cellStart[c] until cellStart[c + 1]) {
            val s = cellSegs[q]
            val ex = bx[s] - ax[s]; val ez = bz[s] - az[s]
            val l2 = ex * ex + ez * ez
            val tr = if (l2 < 1e-6f) 0f else ((x - ax[s]) * ex + (z - az[s]) * ez) / l2
            val t = tr.coerceIn(0f, 1f)
            val px = ax[s] + ex * t - x; val pz = az[s] + ez * t - z
            val d = sqrt(px * px + pz * pz)
            val e = d - half[s]
            if (e > REACH) continue
            val hr = ha[s] + (hb[s] - ha[s]) * t
            if (bridge[s]) {
                // unter der Brücke: das echte Gelände (Tal, Bach, Straße), höchstens knapp unter der Platte und daneben
                // ansteigend – keine Dämme der Rampen darunter; nur echt darunter, nicht um das Brückenende herum
                if (e < 3f && tr > 0f && tr < 1f) under = min(under, hr - CLEAR + max(0f, e - 0.5f))
                continue
            }
            if (e < edge) { edge = e; out?.let { it[0] = e; it[1] = half[s] } }
            // unter der Fahrbahn zur Mitte hin tiefer: das Geländenetz liegt zwischen seinen Punkten bis ~12 cm über
            // [apply], und einmündende Straßen liegen dort nur wenige cm über der Straßenhöhe
            if (e <= 0.3f) surf = min(surf, (if (surface != null && segEdge[s] >= 0) surface.invoke(segEdge[s], x, z, hr) else hr) - 0.08f - 0.2f * ((0.3f - e) / 1f).coerceIn(0f, 1f))
            val off = max(0f, e - SHOULDER)
            val dm = hr - 0.1f - off / 1.5f
            if (dm > dam) { dam = dm; damOff = off }
            val ct = hr - 0.1f + max(0f, off - BERM)
            if (ct < cut) { cut = ct; cutOff = max(0f, off - BERM) }
        }
        // unter einer Fahrbahn gilt nur sie (die Böschungen anderer Straßen – etwa der tieferen Kehre einer
        // Serpentine – greifen nicht darunter)
        if (surf < Float.POSITIVE_INFINITY) return surf
        if (under < Float.POSITIVE_INFINITY) return min(min(base, under), cut)
        // Einschnitt der tieferen Straße unter dem Damm der höheren (zu wenig Platz für beide Böschungen): Gelände
        // linear zwischen beiden Böschungsanfängen statt Kante am Rand der höheren (Stichweg 5 m neben und 1,7 m
        // über der Strecke an der L 712n schwebte über dem Einschnitt der Strecke)
        if (cut < dam) {
            val t = cutOff / (cutOff + damOff).coerceAtLeast(1e-3f)
            return cut + (dam - cut) * t
        }
        return min(max(base, dam), cut)
    }

    companion object {
        /** Reichweite der Anpassung neben dem Fahrbahnrand (m) */
        const val REACH = 20f
        private const val CS = 32f
        private const val SHOULDER = 0.75f
        private const val BERM = 1f
        /** halbe Breite der Strecke, wo sie keinen Weg im Netz hat */
        const val OFF_HALF = 1.5f
        /** Mindestabstand Gelände – Brückenplatte */
        private const val CLEAR = 0.6f
    }
}

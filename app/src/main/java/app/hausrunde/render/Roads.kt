package app.hausrunde.render

import app.hausrunde.geo.Kind
import app.hausrunde.geo.RoadGraph
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Das Straßennetz als Bänder – alle Kanten gleich, auch die der Strecke und der Abzweige; Höhen aus [RoadLines].
 * Kreuzungen aus der Topologie (gemeinsame OSM-Knoten), nicht aus der Geometrie gezeichneter Bänder:
 * - Grad 2: Gehrung; scharfe Knicke bekommen eine runde Fläche.
 * - Grad ≥ 3: das durchgehende Paar (gleicher Weg, sonst gleicher Name und Art, sonst fast gerade; die höhere
 *   Straßenklasse zuerst) läuft durch, die übrigen enden an dessen Mittellinie (Abschluss entlang der Straße) und
 *   liegen unter ihm. Ihre Linien enden an seinem Rand; seine Randlinie ist nur auf ihrer Seite und nur über ihre
 *   Breite gestrichelt (Fuß- und Radwege unterbrechen sie nicht).
 * - Ohne durchgehendes Paar: runde Kreuzungsfläche, alle Linien enden davor.
 * Randlinien nach Klasse ([Kind.LINES]); Mittellinie nur mit Gegenverkehr, ≥ 5,5 m Breite, nicht bei lanes=1 und
 * nicht bei lane_markings=no (das heißt in OSM: keine Fahrstreifen – Randlinien kann es trotzdem geben).
 * Die Kanten der Strecke ([route]) liegen obendrauf (eigener Puffer mit stärkerem Tiefenversatz, Höhe genau die der
 * Strecke – der Fahrer sinkt nicht ein); alle anderen liegen darunter, wo sie sie überdecken.
 */
class Roads(internal val g: RoadGraph, internal val L: RoadLines, internal val route: BooleanArray?) {
    internal val n = g.edgeCount
    internal val draw = BooleanArray(n) { L.drawn(it) }
    internal val onRoute = BooleanArray(n) { route?.getOrNull(it) == true }
    /** Höhe der Fahrbahn über der Straßenhöhe */
    internal val dy = FloatArray(n) { if (onRoute[it]) 0f else 0.04f + (Kind.PATH - g.ways[g.way[it]].kind) * 0.012f }
    /** Vorrang beim Überdecken */
    internal val prio = IntArray(n) { if (onRoute[it]) 100 else Kind.PATH - g.ways[g.way[it]].kind }
    /** je Kantenende (2e, 2e+1): Querrichtung (Länge so, dass die Breite senkrecht zur Kante stimmt), Linienende */
    internal val endX = FloatArray(2 * n); internal val endZ = FloatArray(2 * n); internal val cut = FloatArray(2 * n)
    /** Kanten, unter denen diese an ihren Einmündungen liegt */
    internal val yieldTo = arrayOfNulls<IntArray>(n)
    /** durchgehende Gegenstücke an den Kreuzungen (liegen gleichauf, nie untereinander) */
    internal val partner = arrayOfNulls<IntArray>(n)
    /** gestrichelte Randlinie: (Seite ±1, s0, s1) hintereinander */
    internal val dash = arrayOfNulls<FloatArray>(n)
    /**
     * Neigung durchgehender Straßen zu abfallend einmündenden Wegen, je 10 Werte: Knoten x, z, Achse tx, tz,
     * Seite sx, sz, Lage der Einmündung entlang der Achse, deren halbe Länge am Rand, Absenkung am Rand, halbe Breite
     */
    internal val tilts = arrayOfNulls<FloatArray>(n)
    /** Kreuzungsflächen: x, z, h, Radius, oberste Kante */
    internal val disks = ArrayList<FloatArray>()
    /** Kachel → Segmente (Kante << 32 | Index) bzw. Kreuzungsflächen */
    internal val byTile = HashMap<Long, LongList>()
    internal val disksByTile = HashMap<Long, ArrayList<Int>>()
    /** 16-m-Zellen → Segmente, die sie berühren (für das Unterlegen), nur gezeichnete ohne Brücken */
    internal val grid = HashMap<Long, LongList>()
    var stats = ""; internal set
    /** größte halbe Breite (Reichweite der Rasterabfragen) */
    internal var maxHalf = 0f


    init {
        // Knoten → Kantenenden
        val cnt = IntArray(g.nodeCount)
        for (e in 0 until n) if (draw[e]) { cnt[g.from[e]]++; cnt[g.to[e]]++ }
        val start = IntArray(g.nodeCount + 1)
        for (i in 0 until g.nodeCount) start[i + 1] = start[i] + cnt[i]
        val ends = IntArray(start[g.nodeCount]); val fill = IntArray(g.nodeCount)
        for (e in 0 until n) if (draw[e]) {
            ends[start[g.from[e]] + fill[g.from[e]]++] = 2 * e
            ends[start[g.to[e]] + fill[g.to[e]]++] = 2 * e + 1
        }
        val yl = HashMap<Int, ArrayList<Int>>()
        val pl = HashMap<Int, ArrayList<Int>>()
        val dl = HashMap<Int, ArrayList<Float>>()
        val tiltL = HashMap<Int, ArrayList<Float>>()
        var through = 0; var open = 0; var dashed = 0
        val ox = FloatArray(64); val oz = FloatArray(64)
        for (node in 0 until g.nodeCount) {
            val k = start[node + 1] - start[node]
            if (k == 0) continue
            val list = IntArray(k) { ends[start[node] + it] }
            if (k > ox.size) { for (q in list) setEnd(q, null); continue }
            for (q in 0 until k) { val o = out(list[q]); ox[q] = o[0]; oz[q] = o[1] }
            if (k == 1) { setEnd(list[0], null); continue }
            // durchgehendes Paar
            var ba = -1; var bb = -1; var bKey = Long.MAX_VALUE
            for (a in 0 until k) for (b in a + 1 until k) {
                val ea = list[a] / 2; val eb = list[b] / 2
                val wa = g.ways[g.way[ea]]; val wb = g.ways[g.way[eb]]
                val c = ox[a] * ox[b] + oz[a] * oz[b]
                val type = when {
                    k == 2 -> 0
                    g.way[ea] == g.way[eb] && c < -0.5f -> 0
                    wa.name != null && wa.name == wb.name && wa.kind == wb.kind && c < -0.64f -> 1
                    c < -0.87f -> 2
                    else -> continue
                }
                val key = max(wa.kind, wb.kind) * 1_000_000L + type * 10_000L + ((c + 1f) * 1000f).toLong()
                if (key < bKey) { bKey = key; ba = a; bb = b }
            }
            if (ba < 0) {
                // ohne Vorrang: runde Fläche, Linien enden davor
                var r = 0f; var top = list[0] / 2
                for (q in 0 until k) { val e = list[q] / 2; r = max(r, L.half(e)); if (prio[e] > prio[top] || (prio[e] == prio[top] && dy[e] > dy[top])) top = e }
                for (q in 0 until k) { setEnd(list[q], null); cut[list[q]] = r + 0.5f }
                addDisk(node, list[0], r, top)
                open++
                continue
            }
            through++
            var tx = ox[bb] - ox[ba]; var tz = oz[bb] - oz[ba]
            val tl = sqrt(tx * tx + tz * tz).coerceAtLeast(1e-4f); tx /= tl; tz /= tl
            val nxv = -tz; val nzv = tx
            val sharpA = !setEnd(list[ba], floatArrayOf(nxv, nzv))
            val sharpB = !setEnd(list[bb], floatArrayOf(nxv, nzv))
            val ea = list[ba] / 2; val eb = list[bb] / 2
            if (ea != eb) { pl.getOrPut(ea) { ArrayList(2) }.add(eb); pl.getOrPut(eb) { ArrayList(2) }.add(ea) }
            val hwT = max(L.half(ea), L.half(eb))
            if (sharpA || sharpB) addDisk(node, list[ba], hwT, if (prio[ea] >= prio[eb]) ea else eb)
            for (q in 0 until k) {
                if (q == ba || q == bb) continue
                val end = list[q]; val e = end / 2
                // schräg einmündend: Abschluss entlang der Straße nur bis ~45°, sonst reicht seine Spitze weit hinaus
                setEnd(end, floatArrayOf(tx, tz), 0.7f)
                yl.getOrPut(e) { ArrayList(2) }.apply { add(ea); add(eb) }
                val cu = ox[q] * tx + oz[q] * tz; val cv = ox[q] * nxv + oz[q] * nzv
                val sn = abs(cv).coerceAtLeast(0.3f)
                val hwJ = L.half(e)
                cut[end] = (hwT / sn + hwJ * abs(cu) / sn + 0.3f).coerceAtMost(15f)
                // fällt der einmündende Weg von der Kreuzung weg ab, neigt sich die durchgehende Straße auf seiner
                // Seite zu ihm hin (Mitte bleibt): sonst steht ihr Rand als Stufe über ihm und man sieht darunter durch
                run {
                    val ce = (hwT * cu / sn).coerceIn(-15f, 15f)
                    val drop = (heightAt(end, 0f) - heightAt(end, hwT / sn)).coerceAtMost(0.25f * hwT)
                    if (drop > 0.03f) {
                        val sd = if (cv > 0f) 1f else -1f
                        val ent = floatArrayOf(g.nx[node], g.nz[node], tx, tz, nxv * sd, nzv * sd, ce, hwJ / sn, drop, hwT)
                        if (!L.bridge(ea)) tiltL.getOrPut(ea) { ArrayList() }.addAll(ent.toList())
                        if (eb != ea && !L.bridge(eb)) tiltL.getOrPut(eb) { ArrayList() }.addAll(ent.toList())
                    }
                }
                // Randlinie der durchgehenden Straße auf der Seite des einmündenden Wegs stricheln (nicht für Fuß-/Radwege)
                val kj = g.ways[g.way[e]].kind
                if (kj > Kind.TRACK || kj == Kind.CYCLE) continue
                val side = if (cv > 0f) 1f else -1f
                val c = (hwT * cu / sn).coerceIn(-15f, 15f)
                val r = hwJ / sn + FLARE
                // positiver Teil der Achse: Kante b, negativer: Kante a (Seite dort gespiegelt)
                if (c + r > 0f) addDash(dl, list[bb], side, max(0f, c - r), c + r)
                if (c - r < 0f) addDash(dl, list[ba], -side, max(0f, -(c + r)), -(c - r))
                dashed++
            }
        }
        for ((e, l) in yl) yieldTo[e] = l.toIntArray()
        for ((e, l) in pl) partner[e] = l.toIntArray()
        for ((e, l) in dl) dash[e] = l.toFloatArray()
        for ((e, l) in tiltL) tilts[e] = l.toFloatArray()
        // Kacheln und Raster
        for (e in 0 until n) if (draw[e]) {
            val xs = L.x[e]; val zs = L.z[e]; val hw = L.half(e)
            for (i in 0 until xs.size - 1) {
                val v = (e.toLong() shl 32) or i.toLong()
                val mx = (xs[i] + xs[i + 1]) / 2; val mz = (zs[i] + zs[i + 1]) / 2
                byTile.getOrPut(key(floor(mx / World.TILE).toInt(), floor(mz / World.TILE).toInt())) { LongList() }.add(v)
                if (L.bridge(e)) continue
                // nur die Zellen, die das Segment selbst berührt; Abfragen sehen sich die Nachbarn bis [reach] an
                maxHalf = max(maxHalf, hw)
                val x0 = floor(min(xs[i], xs[i + 1]) / CELL).toInt(); val x1 = floor(max(xs[i], xs[i + 1]) / CELL).toInt()
                val z0 = floor(min(zs[i], zs[i + 1]) / CELL).toInt(); val z1 = floor(max(zs[i], zs[i + 1]) / CELL).toInt()
                for (a in x0..x1) for (b in z0..z1) grid.getOrPut(key(a, b)) { LongList(4) }.add(v)
            }
        }
        for ((i, d) in disks.withIndex()) disksByTile.getOrPut(key(floor(d[0] / World.TILE).toInt(), floor(d[1] / World.TILE).toInt())) { ArrayList(2) }.add(i)
        stats = String.format(Locale.GERMANY, "Straßen: %d Kanten (%d der Strecke), %d Kreuzungen mit Vorrang (%d Einmündungen gestrichelt), %d ohne, %d Kreuzungsflächen",
            draw.count { it }, onRoute.count { it }, through, dashed, open, disks.size)
    }

    internal fun key(a: Int, b: Int) = ((a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)) * -7046029254386353131L

    internal companion object {
        const val CELL = 16f
        /** Reichweite des Anstiegs neben einer durchgehenden Straße für einmündende */
        const val RAMP_REACH = 8f
        /** Strichelung über die Breite des einmündenden Wegs hinaus (Ausrundung) */
        const val FLARE = 1.5f
        /** Auslauf der Neigung entlang der durchgehenden Straße neben der Einmündung (m) */
        const val TILT_FADE = 3f
        /** zulässige Abweichung beim Weglassen von Zeilen und Mittelspalte eines Bands (m) */
        const val TOL = 0.015f
        /** Böschungsstreifen: Breite nach außen (m), ab welcher Lücke zum Geländenetz (m) */
        internal const val SKIRT = 1.5f
        internal const val SKIRT_GAP = 0.5f
        internal const val SKIRT_SINK = 0.1f
        val WALL_DECK = floatArrayOf(0.62f, 0.62f, 0.60f)
    }
}

package app.hausrunde.render

import app.hausrunde.geo.Areas
import app.hausrunde.geo.Buildings
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// Putz in gedeckten Tönen und Klinker (rot > 1,35 · grün erkennt der Shader als Klinker und mauert ihn)
private val WALLS = arrayOf(
    floatArrayOf(0.60f, 0.32f, 0.24f), floatArrayOf(0.88f, 0.86f, 0.80f), floatArrayOf(0.86f, 0.82f, 0.72f),
    floatArrayOf(0.80f, 0.80f, 0.77f), floatArrayOf(0.50f, 0.27f, 0.21f), floatArrayOf(0.80f, 0.75f, 0.65f),
    floatArrayOf(0.86f, 0.80f, 0.62f), floatArrayOf(0.66f, 0.38f, 0.27f), floatArrayOf(0.91f, 0.90f, 0.87f),
    floatArrayOf(0.72f, 0.69f, 0.62f), floatArrayOf(0.76f, 0.64f, 0.44f), floatArrayOf(0.78f, 0.80f, 0.74f),
)

/** Hallenwände: Farbe und Häufigkeit */
private val IND_WALLS = arrayOf(
    floatArrayOf(0.74f, 0.75f, 0.76f, 0.22f), floatArrayOf(0.86f, 0.87f, 0.86f, 0.18f), floatArrayOf(0.62f, 0.64f, 0.66f, 0.12f),
    floatArrayOf(0.32f, 0.33f, 0.35f, 0.10f), floatArrayOf(0.26f, 0.40f, 0.60f, 0.09f), floatArrayOf(0.24f, 0.42f, 0.31f, 0.07f),
    floatArrayOf(0.54f, 0.24f, 0.19f, 0.06f), floatArrayOf(0.80f, 0.74f, 0.60f, 0.07f), floatArrayOf(0.56f, 0.67f, 0.77f, 0.05f),
    floatArrayOf(0.84f, 0.70f, 0.28f, 0.04f),
)

private val SHOP_WALLS = arrayOf(
    floatArrayOf(0.88f, 0.88f, 0.86f), floatArrayOf(0.82f, 0.79f, 0.72f), floatArrayOf(0.76f, 0.77f, 0.78f), floatArrayOf(0.70f, 0.52f, 0.40f),
)

private val IND_ROOFS = arrayOf(
    floatArrayOf(0.46f, 0.48f, 0.50f), floatArrayOf(0.34f, 0.35f, 0.37f), floatArrayOf(0.58f, 0.59f, 0.60f),
    floatArrayOf(0.48f, 0.26f, 0.20f),
)

private fun rgb(c: Int) = floatArrayOf((c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f)

// Hallenfassaden (Shader): 0 Wellblech, 1 Sandwichpaneele, 2 Trapezblech, 3 Laden, 4 Laderampe
private const val H_SHOP = 3

private const val H_DOCKS = 4

// Ziegel rot, dunkelrot, anthrazit (die ersten drei auch für Höfe), orangerot, braun, schwarz, verwittert, graubraun
private val ROOFS = arrayOf(
    floatArrayOf(0.48f, 0.21f, 0.16f), floatArrayOf(0.36f, 0.20f, 0.16f), floatArrayOf(0.24f, 0.24f, 0.26f),
    floatArrayOf(0.55f, 0.27f, 0.18f), floatArrayOf(0.40f, 0.26f, 0.20f), floatArrayOf(0.20f, 0.20f, 0.22f),
    floatArrayOf(0.44f, 0.30f, 0.25f), floatArrayOf(0.30f, 0.29f, 0.29f),
)

// Fassadenarten für den Shader (Code = Art + 8 · Geschosse mit Fenstern + 256 · Tür/Gaube + 512 · dunkle Rahmen)
private const val F_PLAIN = 0

private const val F_HOUSE = 1

private const val F_HALL = 2

private const val F_BARN = 3

private const val F_TILES = 4

private const val F_FLAT = 5

private const val F_GABLE = 6

private const val F_PLANKS = 7

/**
 * Haus als Quader mit Sattel-, Walm- oder Flachdach; Unterkante bis unter den tiefsten Geländepunkt.
 * Fenster, Türen, Ziegel usw. zeichnet der Shader aus den Fassadenkoordinaten (u entlang der Wand,
 * v über dem Boden bzw. am Giebel über der Traufe, am Dach von der Traufe zum First).
 */
internal fun house(vb: VB, b: Buildings.B, idx: RouteIndex, tmp: FloatArray, areas: Areas?) {
    val vx = -b.uz; val vz = b.ux // Querachse
    var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
    for (k in 0 until 5) {
        val su = if (k == 4) 0f else if (k % 2 == 0) -1f else 1f
        val sv = if (k == 4) 0f else if (k < 2) -1f else 1f
        val x = b.x + b.ux * b.hl * su + vx * b.hw * sv; val z = b.z + b.uz * b.hl * su + vz * b.hw * sv
        height(x, z, idx, tmp)
        // überdeckt die Strecke: weglassen (Grundriss oder Abgleich ungenau)
        if (tmp[1] < idx.half(tmp[4].toInt()) + 1f) return
        lo = min(lo, tmp[0]); hi = max(hi, tmp[0])
    }
    if (b.type == Buildings.ROOF) { canopy(vb, b, lo, hi); return }
    val y0 = lo - 0.5f
    // Erdgeschoss an der höchsten Ecke (am Hang sonst Fenster und Tür bergseitig im Boden, mit der
    // Überhöhung erst recht); talseitig wird der Sockel entsprechend höher – wie bei echten Hanghäusern
    val g = hi + 0.05f
    val ye = g + b.eave
    val h = Noise.hash(b.x, b.z, 7)
    val church = b.spire > 0f // Kirche: Mauerwerk ohne Wohnhausfassade, Fenster und Strebepfeiler als Geometrie
    var wc: FloatArray; var rc: FloatArray
    when (b.type) {
        Buildings.INDUSTRY -> {
            // überwiegend Grau/Weiß, aber auch Firmenfarben
            val hc = Noise.hash(b.x, b.z, 21)
            var acc = 0f; var k = 0
            while (k < IND_WALLS.size - 1) { acc += IND_WALLS[k][3]; if (hc < acc) break; k++ }
            wc = IND_WALLS[k].copyOf(3)
            // Läden meist hell verputzt oder verkleidet
            if (b.sub == Buildings.SUB_RETAIL) wc = SHOP_WALLS[(Noise.hash(b.x, b.z, 26) * SHOP_WALLS.size).toInt() % SHOP_WALLS.size]
            rc = IND_ROOFS[(Noise.hash(b.x, b.z, 22) * IND_ROOFS.size).toInt() % IND_ROOFS.size]
        }
        // Höfe: roter Klinker, Fachwerk (heller Putz, Balken im Shader) oder Bretter
        Buildings.FARM -> { wc = if (h < 0.4f) floatArrayOf(0.60f, 0.33f, 0.25f) else if (h < 0.65f) floatArrayOf(0.85f, 0.83f, 0.77f) else floatArrayOf(0.42f, 0.34f, 0.27f); rc = ROOFS[(h * 7).toInt() % 3] }
        Buildings.SMALL -> { wc = WALLS[(h * 13).toInt() % WALLS.size]; rc = floatArrayOf(0.34f, 0.34f, 0.35f) }
        else -> { wc = WALLS[(h * 13).toInt() % WALLS.size]; rc = ROOFS[(h * 29).toInt() % ROOFS.size] }
    }
    // je Haus etwas heller oder dunkler; aus der Wandfarbe leitet der Shader auch Fenster- und Türvarianten ab
    if (b.type != Buildings.INDUSTRY) {
        val j = (Noise.hash(b.x, b.z, 31) - 0.5f) * 0.06f; val jr = 0.93f + 0.14f * Noise.hash(b.x, b.z, 32)
        wc = floatArrayOf(wc[0] + j, wc[1] + j, wc[2] + j * 0.8f); rc = floatArrayOf(rc[0] * jr, rc[1] * jr, rc[2] * jr)
    }
    if (church) wc = Land.STEEPLE_WALL[(Noise.hash(b.x, b.z, 64) * 7).toInt() % Land.STEEPLE_WALL.size]
    // Farben aus OSM haben Vorrang
    if (b.wallColor >= 0) wc = rgb(b.wallColor)
    if (b.roofColor >= 0) rc = rgb(b.roofColor)
    fun pt(u: Float, v: Float, y: Float) = floatArrayOf(b.x + b.ux * u + vx * v, y, b.z + b.uz * u + vz * v)
    val l = b.hl; val w = b.hw
    val small = b.type == Buildings.SMALL
    val wallKind = when (b.type) { Buildings.INDUSTRY -> F_HALL; Buildings.FARM -> F_BARN; else -> F_HOUSE }
    val floors = if (small) 0 else ((b.eave - 0.6f) / 2.8f).toInt().coerceIn(0, 31)
    val dark = if (Noise.hash(b.x, b.z, 11) < 0.25f) 512 else 0
    // Hallen: Fassadenart (Bits 1024–4096) und Farbe des Firmenbands (Bits 8192–16384)
    val hall = b.type == Buildings.INDUSTRY
    val base = if (hall) (Noise.hash(b.x, b.z, 23) * 3).toInt().coerceIn(0, 2) else 0
    val accent = if (hall) (Noise.hash(b.x, b.z, 24) * 4).toInt().coerceIn(0, 3) else 0
    fun code(kind: Int, flag: Boolean, style: Int = base) =
        if (church) F_PLAIN.toFloat() else (kind + 8 * floors + (if (flag) 256 else 0) + dark + 1024 * style + 8192 * accent).toFloat()
    // Tür an der Längsseite zur Strecke hin, Scheunentor an einer Stirnseite
    val front = if (idx.nearest(b.x - vx * w, b.z - vz * w) <= idx.nearest(b.x + vx * w, b.z + vz * w)) -1f else 1f
    // Vorderseite einer Halle: Laden mit Glasfront, Lager (und manche lange Halle) mit Laderampe
    val frontStyle = when {
        !hall -> 0
        b.sub == Buildings.SUB_RETAIL -> H_SHOP
        b.sub == Buildings.SUB_WAREHOUSE || (l in 25f..60f && Noise.hash(b.x, b.z, 25) < 0.4f) -> H_DOCKS
        else -> base
    }
    fun wall(u0: Float, v0: Float, u1: Float, v1: Float, door: Boolean) {
        val len = if (u0 == u1) 2 * w else 2 * l
        val c = code(wallKind, door && !small, if (door) frontStyle else base)
        face(vb, arrayOf(pt(u0, v0, y0), pt(u1, v1, y0), pt(u1, v1, ye), pt(u0, v0, ye)),
            floatArrayOf(0f, y0 - g, len, y0 - g, len, ye - g, 0f, ye - g), len, c, wc)
    }
    val farm = b.type == Buildings.FARM
    // Laden: Glasfront zur Seite mit Parkplatz davor (0: −w, 1: +w, 2: +l, 3: −l), sonst zur Strecke
    var shop = if (front < 0) 0 else 1
    if (hall && b.sub == Buildings.SUB_RETAIL && areas != null) {
        val probe = arrayOf(0f to -(w + 8f), 0f to w + 8f, l + 8f to 0f, -(l + 8f) to 0f)
        for ((k, uv) in probe.withIndex()) {
            val q = pt(uv.first, uv.second, 0f)
            if (areas.mask(q[0] - 2f, q[2] - 2f, 4f, 1).at(q[0], q[2]) and Areas.PARKING != 0) { shop = k; break }
        }
    }
    wall(-l, -w, l, -w, !farm && shop == 0); wall(l, w, -l, w, !farm && shop == 1)
    wall(l, -w, l, w, farm || shop == 2); wall(-l, w, -l, -w, shop == 3)
    if (church) churchNave(vb, b, y0, g, ye, wc)
    if (b.rise <= 0f) {
        val c = floatArrayOf(rc[0] * 0.8f + 0.1f, rc[1] * 0.8f + 0.1f, rc[2] * 0.8f + 0.1f)
        face(vb, arrayOf(pt(-l, -w, ye), pt(l, -w, ye), pt(l, w, ye), pt(-l, w, ye)),
            floatArrayOf(0f, 0f, 2 * l, 0f, 2 * l, 2 * w, 0f, 2 * w), 2 * l, F_FLAT.toFloat(), c)
        return
    }
    val hip = !farm && b.type != Buildings.INDUSTRY && !small &&
        (b.roof == Buildings.ROOF_HIPPED || (b.roof == Buildings.ROOF_AUTO && b.type == Buildings.HOUSE && Noise.hash(b.x, b.z, 12) < 0.3f))
    val yr = ye + b.rise
    val o = 0.5f; val drop = o * b.rise / w
    val lo2 = l + o
    val rl = if (hip) max(0f, l - w) else lo2 // halbe Firstlänge
    val slope = sqrt((w + o) * (w + o) + (b.rise + drop) * (b.rise + drop))
    // Giebel
    if (!hip) for (s in floatArrayOf(-1f, 1f)) {
        val kind = when (b.type) { Buildings.INDUSTRY -> F_HALL; Buildings.FARM -> F_PLANKS; else -> F_GABLE }
        val vy = if (kind == F_GABLE) ye else g // Gaube: v über der Traufe
        face(vb, arrayOf(pt(s * l, -w, ye), pt(s * l, w, ye), pt(s * l, 0f, yr)),
            floatArrayOf(0f, ye - vy, 2 * w, ye - vy, w, yr - vy), 2 * w, code(kind, kind == F_GABLE && b.rise >= 2.6f), wc)
    }
    // Dachflächen mit Überstand
    val tiles = F_TILES.toFloat()
    for (s in floatArrayOf(-1f, 1f)) {
        face(vb, arrayOf(pt(-lo2, s * (w + o), ye - drop), pt(lo2, s * (w + o), ye - drop), pt(rl, 0f, yr), pt(-rl, 0f, yr)),
            floatArrayOf(0f, 0f, 2 * lo2, 0f, lo2 + rl, slope, lo2 - rl, slope), 2 * lo2, tiles, rc)
        if (hip) face(vb, arrayOf(pt(s * lo2, -w - o, ye - drop), pt(s * lo2, w + o, ye - drop), pt(s * rl, 0f, yr)),
            floatArrayOf(0f, 0f, 2 * (w + o), 0f, w + o, slope), 2 * (w + o), tiles, rc)
    }
    // Dachkanten, Vordach, Gauben (HouseDetails.kt)
    val dormer = !church && houseDetails(vb, b, g, ye, yr, rl, hip, front, dark, wc, rc)
    // Schornstein auf vielen Wohnhäusern
    if (!church && b.type == Buildings.HOUSE && b.rise > 1.5f && l > 3.5f && Noise.hash(b.x, b.z, 13) < 0.7f) {
        val cu = (Noise.hash(b.x, b.z, 14) - 0.5f) * 2f * min(l * 0.45f, rl + w * 0.2f)
        val cv = (if (dormer) -front else if (Noise.hash(b.x, b.z, 15) < 0.5f) -1f else 1f) * w * 0.3f
        val r = 0.3f
        fun roofY(u: Float, v: Float) = yr - max(abs(v), abs(u) - rl) / w * b.rise
        var bot = Float.MAX_VALUE
        for (su in floatArrayOf(-r, r)) for (sv in floatArrayOf(-r, r)) bot = min(bot, roofY(cu + su, cv + sv))
        val top = max(yr + 0.5f, roofY(cu, cv) + 1.1f)
        val cc = if (Noise.hash(b.x, b.z, 16) < 0.6f) floatArrayOf(0.55f, 0.30f, 0.24f) else floatArrayOf(0.40f, 0.40f, 0.42f)
        val c0 = floatArrayOf(-r, -r, r, -r, r, r, -r, r)
        for (k in 0 until 4) {
            val a = k * 2; val e = (k * 2 + 2) % 8
            face(vb, arrayOf(pt(cu + c0[a], cv + c0[a + 1], bot - 0.2f), pt(cu + c0[e], cv + c0[e + 1], bot - 0.2f),
                pt(cu + c0[e], cv + c0[e + 1], top), pt(cu + c0[a], cv + c0[a + 1], top)),
                floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f), 0f, F_PLAIN.toFloat(), cc)
        }
        val k = r + 0.07f // Abdeckplatte steht etwas über
        face(vb, arrayOf(pt(cu - k, cv - k, top), pt(cu + k, cv - k, top), pt(cu + k, cv + k, top), pt(cu - k, cv + k, top)),
            floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f), 0f, F_PLAIN.toFloat(), floatArrayOf(cc[0] * 0.5f, cc[1] * 0.5f, cc[2] * 0.5f))
    }
}

/**
 * Dach auf Stützen (building=roof/carport): Platte mit umlaufender Blende; große (Tankstelle) mit einer
 * Stützenreihe in der Mitte, kleine (Carport) mit Eckpfosten.
 */
internal fun canopy(vb: VB, b: Buildings.B, lo: Float, hi: Float) {
    val vx = -b.uz; val vz = b.ux
    val l = b.hl; val w = b.hw
    val big = l * w * 4 > 80f
    val top = hi + b.eave; val bot = top - if (big) 0.8f else 0.25f
    fun pt(u: Float, v: Float, y: Float) = floatArrayOf(b.x + b.ux * u + vx * v, y, b.z + b.uz * u + vz * v)
    val post = floatArrayOf(0.78f, 0.79f, 0.80f)
    val posts = if (big) {
        val n = maxOf(2, (2 * l / 9f).toInt() + 1)
        (0 until n).map { k -> (-l + 2.5f + (2 * l - 5f) * k / (n - 1)) to 0f }
    } else listOf(-l + 0.2f to -w + 0.2f, l - 0.2f to -w + 0.2f, l - 0.2f to w - 0.2f, -l + 0.2f to w - 0.2f)
    val r = if (big) 0.25f else 0.07f
    for ((u, v) in posts) {
        val c = pt(u, v, 0f)
        Props.block(vb, c[0], c[2], b.ux, b.uz, lo - 0.3f, bot, r, r, post, top = null)
    }
    val zero = FloatArray(8)
    val band = if (b.wallColor >= 0) rgb(b.wallColor) else if (big) floatArrayOf(0.92f, 0.92f, 0.90f) else floatArrayOf(0.45f, 0.40f, 0.34f)
    val roof = if (b.roofColor >= 0) rgb(b.roofColor) else floatArrayOf(0.55f, 0.56f, 0.57f)
    val cs = arrayOf(-l to -w, l to -w, l to w, -l to w)
    for (k in 0 until 4) {
        val (u0, v0) = cs[k]; val (u1, v1) = cs[(k + 1) % 4]
        face(vb, arrayOf(pt(u0, v0, bot), pt(u1, v1, bot), pt(u1, v1, top), pt(u0, v0, top)), zero, 0f, F_PLAIN.toFloat(), band)
    }
    face(vb, arrayOf(pt(-l, -w, top), pt(l, -w, top), pt(l, w, top), pt(-l, w, top)), zero, 0f, F_PLAIN.toFloat(), roof)
    face(vb, arrayOf(pt(-l, -w, bot), pt(l, -w, bot), pt(l, w, bot), pt(-l, w, bot)), zero, 0f, F_PLAIN.toFloat(),
        if (big) floatArrayOf(0.86f, 0.86f, 0.84f) else band)
}

/** Drei- oder Viereck mit Flächennormale und Fassadenkoordinaten (uv je Punkt); Seite egal (Shader dreht zur Kamera). */
internal fun face(vb: VB, p: Array<FloatArray>, uv: FloatArray, len: Float, code: Float, col: FloatArray) {
    val a = p[0]; val b = p[1]; val c = p[2]; val d = if (p.size == 4) p[3] else p[0]
    // Normale aus den Diagonalen (bzw. Kanten beim Dreieck), robust auch bei entarteter Firstkante
    val ux: Float; val uy: Float; val uz: Float; val wx: Float; val wy: Float; val wz: Float
    if (p.size == 4) { ux = c[0] - a[0]; uy = c[1] - a[1]; uz = c[2] - a[2]; wx = d[0] - b[0]; wy = d[1] - b[1]; wz = d[2] - b[2] }
    else { ux = b[0] - a[0]; uy = b[1] - a[1]; uz = b[2] - a[2]; wx = c[0] - a[0]; wy = c[1] - a[1]; wz = c[2] - a[2] }
    var nx = uy * wz - uz * wy; var ny = uz * wx - ux * wz; var nz = ux * wy - uy * wx
    val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-9f)
    nx /= nl; ny /= nl; nz /= nl
    val order = if (p.size == 4) QUAD else TRI
    for (k in order) {
        val q = p[k]
        vb.put(q[0], q[1], q[2], nx, ny, nz, col[0], col[1], col[2], Gl.MAT_PLAIN)
        vb.wall(uv[k * 2], uv[k * 2 + 1], len, code)
    }
}

private val QUAD = intArrayOf(0, 1, 2, 0, 2, 3)

private val TRI = intArrayOf(0, 1, 2)

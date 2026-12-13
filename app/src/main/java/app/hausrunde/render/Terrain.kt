package app.hausrunde.render

import kotlin.math.min

/** Höhe des Geländes mit [Ground] (wie [height], nur die Höhe; ohne Höhenmodell dort wie bisher) */
private val groundTmp = ThreadLocal.withInitial { FloatArray(8) }

internal fun groundHeight(x: Float, z: Float, idx: RouteIndex, gr: Ground, tmp: FloatArray): Float {
    val dem = idx.dem(x, z)
    if (dem.isNaN()) { height(x, z, idx, tmp); return tmp[0] }
    val g = groundTmp.get()!!
    var h = gr.apply(x, z, dem, g)
    // Ufer und Gewässergrund, nicht an Straßen
    idx.water?.let { w -> if (g[0] > 3f) h = w.lower(x, z, h) }
    return h
}

internal fun forest(x: Float, z: Float) = Noise.fbm(x * 0.004f + 17f, z * 0.004f - 5f, 3)

internal fun smooth(a: Float, b: Float, v: Float): Float {
    val t = ((v - a) / (b - a)).coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}

/**
 * Geländehöhe bei (x, z); out[0] = Höhe, out[1] = Abstand zur Strecke, out[4] = nächster Streckenpunkt,
 * out[5] = Höhenmodell (NaN ohne), out[6] = Fahrbahnhöhe der Strecke dort. out: 7 Werte.
 * Mit Höhenmodell: [Ground] (Gelände an allen Straßen). Ohne: Straßenhöhe der Strecke, ab 15 m Hügel aus Rauschen.
 */
internal fun height(x: Float, z: Float, idx: RouteIndex, out: FloatArray) {
    val dem = idx.dem(x, z)
    val gr = idx.ground
    if (!dem.isNaN() && gr != null) {
        val i = idx.nearestPoint(x, z, out)
        out[5] = dem; out[6] = idx.heightNear(i, x, z)
        out[0] = groundHeight(x, z, idx, gr, out)
        return
    }
    var road = idx.roadHeight(x, z, out)
    val d = out[1]
    val i = out[4].toInt()
    // direkt an der Straße die genaue Höhe des nächsten Streckenstücks (das gewichtete Mittel liegt auf
    // Kuppen zu tief), Übergang zum Mittel bis 25 m; nie über einer tieferen Kehre daneben
    val near = min(idx.heightNear(i, x, z), out[2])
    road = near + (min(road, out[2]) - near) * smooth(8f, 25f, d)
    out[5] = Float.NaN; out[6] = road
    var h = road - 0.15f
    if (d > 15f) {
        val t = ((d - 15f) / 60f).coerceIn(0f, 1f)
        val ramp = t * t * (3 - 2 * t)
        val amp = (6f + 40f * ((d - 15f) / 400f).coerceIn(0f, 1f)) * idx.relief
        val n = Noise.fbm(x * 0.0035f, z * 0.0035f, 4) * 0.8f + 0.35f
        h += ramp * amp * n
    }
    // Ufer und Gewässergrund (nicht an der Strecke)
    idx.water?.let { w -> if (d > idx.half(i) + 3f) h = w.lower(x, z, h) }
    out[0] = h
}

internal fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

package app.hausrunde.render

import app.hausrunde.geo.Areas

/** Feldfrüchte (Herbst/Winter): Wintergetreide, Stoppel, gepflügt, Zwischenfrucht, Grasacker */
private val CROPS = arrayOf(
    floatArrayOf(0.40f, 0.56f, 0.22f), floatArrayOf(0.35f, 0.51f, 0.20f), floatArrayOf(0.70f, 0.62f, 0.37f),
    floatArrayOf(0.45f, 0.35f, 0.25f), floatArrayOf(0.37f, 0.29f, 0.21f), floatArrayOf(0.60f, 0.55f, 0.36f),
    floatArrayOf(0.29f, 0.46f, 0.18f), floatArrayOf(0.34f, 0.53f, 0.21f),
)

/** Geländepunkt mit Farbe (Wiese, Wald, Nutzung, Fels am Hang, Bankett); d/ri: Abstand und nächster Punkt der Strecke */
internal fun terrainVertex(vb: VB, cover: TileCover, idx: RouteIndex, x: Float, z: Float, h: Float, nx: Float, ny: Float, nz: Float, d: Float, ri: Int) {
    // Farbe: Wiese mit Rauschen, Waldboden, Fels an steilen Hängen, Schotter am Straßenrand
    val v = Noise.fbm(x * 0.02f, z * 0.02f, 3) * 0.5f + 0.5f
    var r = 0.30f + 0.10f * v; var g = 0.48f + 0.12f * v; var b = 0.20f + 0.05f * v
    val forest = cover.forestAt(x, z)
    val ft = smooth(-0.02f, 0.12f, forest)
    r = mix(r, 0.19f, ft); g = mix(g, 0.31f, ft); b = mix(b, 0.13f, ft)
    var mask = (1f - smooth(-0.2f, 0f, forest)) * smooth(10f, 22f, d) * smooth(0.88f, 0.94f, ny)
    // Nutzung aus OSM: Acker mit fester Frucht je Feld (negative Maske = nur Reihen im Shader), Wiese ohne Feldmuster
    val lu = cover.mk?.at(x, z) ?: 0
    if (lu and (Areas.FOREST or Areas.WATER) == 0) {
        if (lu and Areas.FARMLAND != 0) {
            val cc = CROPS[(lu shr Areas.CROP_SHIFT) and 7]
            r = mix(r, cc[0] * (0.92f + 0.16f * v), mask); g = mix(g, cc[1] * (0.92f + 0.16f * v), mask); b = mix(b, cc[2], mask)
            mask = -mask
        } else if (lu and Areas.MEADOW != 0 && lu and (Areas.GRAZED or Areas.PADDOCK) != 0) {
            // Weide: kurz gefressen mit dunklen Grasbüscheln und offenen Stellen; Auslauf: überwiegend zertreten
            val tuft = smooth(0.05f, 0.35f, Noise.fbm(x * 0.17f + 5f, z * 0.17f - 2f, 2))
            val bare = smooth(if (lu and Areas.PADDOCK != 0) -0.25f else 0.12f, if (lu and Areas.PADDOCK != 0) 0.05f else 0.42f,
                Noise.fbm(x * 0.07f - 17f, z * 0.07f + 8f, 3))
            r = mix(0.38f + 0.07f * v, 0.25f, tuft); g = mix(0.49f + 0.08f * v, 0.39f, tuft); b = mix(0.21f + 0.04f * v, 0.14f, tuft)
            r = mix(r, 0.43f, bare); g = mix(g, 0.35f, bare); b = mix(b, 0.23f, bare); mask = 0f
        } else if (lu and Areas.PARKING != 0) {
            // Asphalt
            r = 0.31f + 0.03f * v; g = 0.31f + 0.03f * v; b = 0.32f + 0.03f * v; mask = 0f
        } else if (lu and Areas.QUARRY != 0) {
            // heller Fels und Schotter
            r = 0.60f + 0.10f * v; g = 0.57f + 0.09f * v; b = 0.51f + 0.08f * v; mask = 0f
        } else if (lu and Areas.INDUSTRIAL != 0) {
            // Schotter, Pflaster und Rasenreste
            val t = 0.55f + 0.35f * smooth(-0.2f, 0.3f, Noise.fbm(x * 0.05f + 3f, z * 0.05f, 2))
            r = mix(r, 0.50f, t); g = mix(g, 0.49f, t); b = mix(b, 0.46f, t); mask = 0f
        } else if (lu and (Areas.RESIDENTIAL or Areas.GARDEN) != 0) {
            // Rasen und Gärten: gleichmäßiger und etwas satter als Wiese
            r = 0.27f + 0.06f * v; g = 0.47f + 0.08f * v; b = 0.19f + 0.04f * v; mask = 0f
        } else if (lu and Areas.SCRUB != 0) {
            r = 0.26f + 0.06f * v; g = 0.34f + 0.06f * v; b = 0.16f + 0.03f * v; mask = 0f
        } else if (lu and Areas.HEATH != 0) {
            r = 0.40f + 0.06f * v; g = 0.36f + 0.05f * v; b = 0.26f + 0.04f * v; mask = 0f
        } else if (lu and (Areas.MEADOW or Areas.ORCHARD) != 0) mask = 0f
    }
    if (ny < 0.85f) { val t = ((0.85f - ny) / 0.15f).coerceIn(0f, 1f); r = mix(r, 0.50f, t); g = mix(g, 0.48f, t); b = mix(b, 0.45f, t) }
    // Gewässergrund (meist vom Wasserspiegel verdeckt; wo er herausragt: Schlick)
    if (cover.waterAt(x, z)) { r = 0.30f + 0.04f * v; g = 0.30f + 0.04f * v; b = 0.22f + 0.03f * v; mask = 0f }
    // Bankett: Breite nach Straßenart am nächsten Streckenpunkt
    val sh = idx.half(ri) + 5.5f
    if (d < sh) { val t = ((sh - d) / 6f).coerceIn(0f, 1f); r = mix(r, 0.52f, t); g = mix(g, 0.49f, t); b = mix(b, 0.42f, t); mask = 0f }
    vb.put(x, h, z, nx, ny, nz, r, g, b, Gl.MAT_TERRAIN, mask)
}

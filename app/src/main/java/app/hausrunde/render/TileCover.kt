package app.hausrunde.render

import app.hausrunde.geo.Areas
import app.hausrunde.render.World.Companion.CELL
import app.hausrunde.render.World.Companion.TILE

/** Wald, Wasser und Nutzung einer Kachel aus OSM; ohne Kartendaten Wald aus Rauschen */
internal class TileCover(areas: Areas?, ox: Float, oz: Float) {
    /** 4-m-Raster mit 12 m Rand um die Kachel; null ohne Kartendaten */
    val mk = areas?.mask(ox - CELL, oz - CELL, 4f, ((TILE + 2 * CELL) / 4f).toInt())
    fun forestAt(x: Float, z: Float): Float =
        if (mk == null) forest(x, z) else if (mk.at(x, z) and Areas.FOREST != 0) 0.3f else -0.25f
    fun waterAt(x: Float, z: Float) = mk != null && (mk.at(x, z) and Areas.WATER) != 0
    fun leafAt(x: Float, z: Float): Int =
        mk?.at(x, z)?.let { if (it and Areas.FOREST != 0) (it shr Areas.LEAF_SHIFT) and 3 else Areas.LEAF_UNKNOWN } ?: Areas.LEAF_UNKNOWN
}

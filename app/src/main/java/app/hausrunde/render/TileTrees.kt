package app.hausrunde.render

import app.hausrunde.geo.Areas
import app.hausrunde.geo.Buildings
import java.nio.ByteBuffer
import app.hausrunde.render.World.Companion.TILE
import app.hausrunde.render.World.Companion.key
import kotlin.math.min

/** Instanzen je Baumart: Puffer, Anzahl und davon in jeder Entfernung gezeichnet */
internal class TileTrees(val buffers: Array<ByteBuffer?>, val counts: IntArray, val base: IntArray)

/** Bäume und Sträucher einer Kachel; [dmin0]: kleinster Abstand der Kachel zum Fahrbahnrand */
internal fun placeTrees(tx: Int, tz: Int, cover: TileCover, idx: RouteIndex, net: Net, bld: Buildings?, land: Land, tmp: FloatArray, dmin0: Float): TileTrees {
    val ox = tx * TILE; val oz = tz * TILE
    val mk = cover.mk
    // Bäume. inst: in jeder Entfernung gezeichnet; fill: nur Waldbäume, die bloß aus der Nähe zu sehen sind
    // (in der Ferne überdecken sich die Kronen ohnehin, dort reicht etwa jeder dritte Baum)
    val inst = arrayOf(FloatList(), FloatList())
    val fill = arrayOf(FloatList(), FloatList())
    fun leafType(wx: Float, wz: Float, rnd: Float) = when (cover.leafAt(wx, wz)) {
        Areas.LEAF_NEEDLE -> 0
        Areas.LEAF_BROAD -> 1
        // Mischwald: kleine Gruppen (~50 m) statt großer Flecken
        Areas.LEAF_MIXED -> if (Noise.fbm(wx * 0.02f + 31f, wz * 0.02f - 7f, 2) + (rnd - 0.5f) * 0.8f > 0f) 1 else 0
        else -> if (Noise.fbm(wx * 0.003f + 40f, wz * 0.003f + 9f, 2) + (rnd - 0.5f) * 0.6f > 0f) 1 else 0
    }
    // Wald: gestreutes 8-m-Raster (~150 Bäume/ha), Kronen schließen sich; vereinzelt Lücken und Lichtungen
    val fs = 8f
    var gz = 0f
    while (gz < TILE) {
        var gx = 0f
        while (gx < TILE) {
            val wx = ox + gx + fs * 0.5f + (Noise.hash(ox + gx, oz + gz, 61) - 0.5f) * fs * 0.8f
            val wz = oz + gz + fs * 0.5f + (Noise.hash(ox + gx, oz + gz, 62) - 0.5f) * fs * 0.8f
            gx += fs
            if (cover.forestAt(wx, wz) <= 0.05f) continue
            val rnd = Noise.hash(wx, wz, 4)
            if (rnd < 0.08f || Noise.fbm(wx * 0.025f - 13f, wz * 0.025f + 21f, 2) > 0.55f || cover.waterAt(wx, wz)) continue
            height(wx, wz, idx, tmp)
            // Waldbäume bis an den Fahrbahnrand (Krone ragt höchstens etwas über das Bankett)
            if (tmp[1] < idx.half(tmp[4].toInt()) + 6f || !net.clear(wx, wz, 3f) || bld?.inside(wx, wz, 2.5f) == true) continue
            val type = leafType(wx, wz, rnd)
            val h = Noise.hash(wx, wz, 3)
            // gemischtes Alter: meist hohe Bäume, dazwischen jüngere
            val age = if (Noise.hash(wx, wz, 63) < 0.18f) 0.6f else 1f
            val sz = age * if (type == 0) 11f + 8f * h else 9f + 6f * h
            (if (age == 1f && Noise.hash(wx, wz, 64) < 0.34f) inst else fill)[type].add(wx, tmp[0] - 0.3f, wz, sz)
        }
        gz += fs
    }
    // Waldsaum: Sträucher und junge Bäume zwischen Bankett und Waldrand an der Strecke (5-m-Raster), sonst
    // steht dort kahler Waldboden, der aus Fahrerhöhe wie eine Wand wirkt
    if (dmin0 < 40f) {
        gz = 0f
        while (gz < TILE) {
            var gx = 0f
            while (gx < TILE) {
                val wx = ox + gx + Noise.hash(ox + gx, oz + gz, 65) * 5f
                val wz = oz + gz + Noise.hash(ox + gx, oz + gz, 66) * 5f
                gx += 5f
                if (cover.forestAt(wx, wz) <= 0.05f || Noise.hash(wx, wz, 67) > 0.5f || cover.waterAt(wx, wz)) continue
                height(wx, wz, idx, tmp)
                val e = tmp[1] - idx.half(tmp[4].toInt())
                if (e < 3.5f || e > 12f || !net.clear(wx, wz, 2f) || bld?.inside(wx, wz, 2f) == true) continue
                val h = Noise.hash(wx, wz, 68)
                inst[if (Noise.hash(wx, wz, 69) < 0.25f && cover.leafAt(wx, wz) != Areas.LEAF_BROAD) 0 else 1]
                    .add(wx, tmp[0] - 0.4f, wz, 2.2f + 2.8f * h * min(1f, (e - 3.5f) / 6f + 0.4f))
            }
            gz += 5f
        }
    }
    // vereinzelte Bäume außerhalb des Waldes: gestreutes Raster 20 m
    val step = 20f
    gz = 0f
    while (gz < TILE) {
        var gx = 0f
        while (gx < TILE) {
            val wx = ox + gx + Noise.hash(ox + gx, oz + gz, 1) * step
            val wz = oz + gz + Noise.hash(ox + gx, oz + gz, 2) * step
            val forest = cover.forestAt(wx, wz)
            val rnd = Noise.hash(wx, wz, 4)
            // in Gärten und auf Friedhöfen mehr, im Gewerbegebiet und Steinbruch kaum
            val single = forest <= 0.05f && forest > -0.3f && rnd < (if (mk == null) 0.035f else when {
                mk.at(wx, wz) and (Areas.RESIDENTIAL or Areas.GARDEN) != 0 -> 0.14f
                mk.at(wx, wz) and Areas.PARKING != 0 -> 0f
                mk.at(wx, wz) and (Areas.INDUSTRIAL or Areas.QUARRY) != 0 -> 0.005f
                else -> 0.02f
            })
            if (single && !cover.waterAt(wx, wz)) {
                height(wx, wz, idx, tmp)
                if (tmp[1] >= 14f && net.clear(wx, wz, 3f) && bld?.inside(wx, wz, 2.5f) != true)
                    inst[1].add(wx, tmp[0] - 0.3f, wz, 7f + 5f * Noise.hash(wx, wz, 3))
            }
            gx += step
        }
        gz += step
    }
    // Obstwiesen: Reihen kleiner Bäume (8 m)
    if (mk != null) {
        var oz2 = 0f
        while (oz2 < TILE) {
            var ox2 = 0f
            while (ox2 < TILE) {
                val wx = ox + ox2 + 4f + (Noise.hash(ox + ox2, oz + oz2, 31) - 0.5f) * 1.5f
                val wz = oz + oz2 + 4f + (Noise.hash(ox + ox2, oz + oz2, 32) - 0.5f) * 1.5f
                if (mk.at(wx, wz) and Areas.ORCHARD != 0 && Noise.hash(wx, wz, 33) < 0.85f) {
                    height(wx, wz, idx, tmp)
                    if (tmp[1] >= idx.half(tmp[4].toInt()) + 4f && net.clear(wx, wz, 2.5f) && bld?.inside(wx, wz, 2f) != true)
                        inst[1].add(wx, tmp[0] - 0.2f, wz, 4.5f + 2f * Noise.hash(wx, wz, 34))
                }
                ox2 += 8f
            }
            oz2 += 8f
        }
    }
    // Gebüsch und Heide: niedrige Sträucher (7-m-Raster)
    if (mk != null) {
        var bz2 = 0f
        while (bz2 < TILE) {
            var bx2 = 0f
            while (bx2 < TILE) {
                val wx = ox + bx2 + Noise.hash(ox + bx2, oz + bz2, 35) * 7f
                val wz = oz + bz2 + Noise.hash(ox + bx2, oz + bz2, 36) * 7f
                val a = mk.at(wx, wz)
                val p = if (a and (Areas.FOREST or Areas.WATER) != 0) 0f else if (a and Areas.SCRUB != 0) 0.55f else if (a and Areas.HEATH != 0) 0.12f else 0f
                if (p > 0f && Noise.hash(wx, wz, 37) < p) {
                    height(wx, wz, idx, tmp)
                    if (tmp[1] >= idx.half(tmp[4].toInt()) + 3f && net.clear(wx, wz, 1.5f) && bld?.inside(wx, wz, 1.5f) != true)
                        inst[1].add(wx, tmp[0] - 0.4f, wz, 2.2f + 2.3f * Noise.hash(wx, wz, 38))
                }
                bx2 += 7f
            }
            bz2 += 7f
        }
    }
    // Baumreihen und Einzelbäume aus OSM
    land.trees[key(tx, tz)]?.let { l ->
        var k = 0
        while (k < l.n) {
            val wx = l.a[k]; val wz = l.a[k + 1]; val type = l.a[k + 2].toInt(); val sz = l.a[k + 3]
            k += 4
            if (cover.waterAt(wx, wz)) continue
            height(wx, wz, idx, tmp)
            if (tmp[1] < idx.half(tmp[4].toInt()) + 2.5f || !net.clear(wx, wz, 1.8f) || bld?.inside(wx, wz, 1.5f) == true) continue
            inst[type].add(wx, tmp[0] - 0.3f, wz, sz)
        }
    }
    // erst die immer gezeichneten, dahinter die nur nahen Bäume (ein Puffer, ferne Kacheln zeichnen den Anfang)
    val base = IntArray(2) { inst[it].n / 4 }
    for (k in 0..1) inst[k].addAll(fill[k])
    val counts = IntArray(2) { inst[it].n / 4 }
    val trees = Array(2) { k -> if (counts[k] > 0) inst[k].buffer() else null }
    return TileTrees(trees, counts, base)
}

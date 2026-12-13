package app.hausrunde.geo

import app.hausrunde.R
import app.hausrunde.str
import app.hausrunde.route.Route
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

/**
 * Amtliches Geländemodell NRW (DGM1, ohne Bäume und Gebäude) über den offenen WCS von Geobasis NRW,
 * in Kacheln zu 2 × 2 km mit 8-m-Raster (UTM 32, ETRS89). Außerhalb von NRW: NaN.
 */
class Nrw private constructor(private val tiles: Map<Long, FloatArray>) {

    /** Höhe in m, NaN ohne Daten */
    fun at(lat: Double, lon: Double): Float {
        val e = DoubleArray(2)
        utm32(lat, lon, e)
        // Pixelmitten liegen bei x0 + (i + 0,5)·RES, Zeilen von oben (Nord) nach unten
        val fx = (e[0] / RES - 0.5); val fy = (e[1] / RES - 0.5)
        val ix = floor(fx).toLong(); val iy = floor(fy).toLong()
        val tx = (fx - ix).toFloat(); val ty = (fy - iy).toFloat()
        val a = pix(ix, iy); val b = pix(ix + 1, iy); val c = pix(ix, iy + 1); val d = pix(ix + 1, iy + 1)
        return (a * (1 - tx) + b * tx) * (1 - ty) + (c * (1 - tx) + d * tx) * ty
    }

    /** Wert am globalen Pixel (gx, gy) mit gy nach Norden wachsend */
    private fun pix(gx: Long, gy: Long): Float {
        val kx = Math.floorDiv(gx, PX.toLong()); val ky = Math.floorDiv(gy, PX.toLong())
        val t = tiles[key(kx.toInt(), ky.toInt())] ?: return Float.NaN
        val i = (gx - kx * PX).toInt(); val j = (gy - ky * PX).toInt()
        return t[(PX - 1 - j) * PX + i]
    }

    companion object {
        private const val SIZE = 2000.0
        private const val PX = 250
        private const val RES = SIZE / PX
        private const val WCS = "https://www.wcs.nrw.de/geobasis/wcs_nw_dgm?SERVICE=WCS&VERSION=2.0.1&REQUEST=GetCoverage" +
            "&COVERAGEID=nw_dgm&FORMAT=image/tiff"
        // Ausdehnung laut DescribeCoverage
        private const val MIN_E = 278000.0; private const val MAX_E = 536000.0
        private const val MIN_N = 5560000.0; private const val MAX_N = 5828000.0

        private fun key(a: Int, b: Int) = (a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)

        /** Lädt die Kacheln für den Korridor; null, wenn die Strecke nicht in NRW liegt oder nichts geladen werden konnte. */
        fun load(route: Route, dir: File, radius: Float, extra: List<FloatArray>, status: (String) -> Unit, log: (String) -> Unit): Nrw? {
            dir.mkdirs()
            val need = HashSet<Long>()
            val e = DoubleArray(2)
            // Streckenpunkte mit Umkreis, Einzelpunkte (Windräder) ohne
            val pts = (0 until route.n step 20).map { floatArrayOf(route.x[it], route.z[it], radius) } + extra.map { floatArrayOf(it[0], it[1], 0f) }
            for (q in pts) {
                val rr = q[2]
                for ((dx, dz) in arrayOf(-rr to -rr, rr to -rr, -rr to rr, rr to rr, 0f to 0f)) {
                    val ll = route.toLatLon(q[0] + dx, q[1] + dz)
                    utm32(ll[0], ll[1], e)
                    if (e[0] < MIN_E || e[0] > MAX_E || e[1] < MIN_N || e[1] > MAX_N) continue
                    need.add(key(floor(e[0] / SIZE).toInt(), floor(e[1] / SIZE).toInt()))
                }
            }
            if (need.isEmpty()) return null
            // nur Windräder in NRW, Strecke draußen: nicht laden
            if (pts.none { it[2] > 0f && inside(route, it, e) }) return null
            val missing = need.filter { !file(dir, it).exists() && !none(dir, it).exists() }
            if (missing.isNotEmpty()) {
                status(str(R.string.dem_nrw, missing.size))
                val pool = Executors.newFixedThreadPool(4)
                try {
                    val ok = missing.map { k -> pool.submit<Boolean> { download(dir, k, log) } }.count { it.get() }
                    log("DGM NRW: $ok/${missing.size} Kacheln geladen")
                } finally { pool.shutdown() }
            }
            val tiles = HashMap<Long, FloatArray>()
            for (k in need) {
                val f = file(dir, k)
                if (!f.exists()) continue
                try {
                    val r = Tiff.readFloat(f.readBytes())
                    if (r.w != PX || r.h != PX) throw IOException("Größe ${r.w}×${r.h}")
                    // Lücken (außerhalb NRW) als NaN
                    var valid = 0
                    for (i in r.v.indices) { val v = r.v[i]; if (v < -50f || v > 3000f || v.isNaN()) r.v[i] = Float.NaN else valid++ }
                    if (valid > 0) tiles[k] = r.v
                } catch (ex: Exception) {
                    log("DGM-Kachel ${f.name}: ${ex.message}"); f.delete()
                }
            }
            log("DGM NRW: ${tiles.size} Kacheln")
            return if (tiles.isEmpty()) null else Nrw(tiles)
        }

        private fun inside(route: Route, q: FloatArray, e: DoubleArray): Boolean {
            val ll = route.toLatLon(q[0], q[1]); utm32(ll[0], ll[1], e)
            return e[0] in MIN_E..MAX_E && e[1] in MIN_N..MAX_N
        }

        private fun file(dir: File, k: Long) = File(dir, "${(k shr 32).toInt()}_${k.toInt()}.tif")
        private fun none(dir: File, k: Long) = File(dir, "${(k shr 32).toInt()}_${k.toInt()}.none")

        private fun download(dir: File, k: Long, log: (String) -> Unit): Boolean {
            val x0 = (k shr 32).toInt() * SIZE; val y0 = k.toInt() * SIZE
            val url = String.format(java.util.Locale.US, "%s&SUBSET=x(%.0f,%.0f)&SUBSET=y(%.0f,%.0f)&SCALESIZE=x(%d),y(%d)",
                WCS, x0, x0 + SIZE, y0, y0 + SIZE, PX, PX)
            for (attempt in 0 until 3) {
                try {
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.connectTimeout = 15000; c.readTimeout = 60000
                    c.setRequestProperty("User-Agent", "Homeloop/1.0 (Android; +https://github.com/mindphluxnet/Homeloop)")
                    val code = c.responseCode
                    val bytes = (if (code == 200) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
                    val tiff = bytes.size > 4 && ((bytes[0] == 'I'.code.toByte() && bytes[1] == 'I'.code.toByte()) ||
                        (bytes[0] == 'M'.code.toByte() && bytes[1] == 'M'.code.toByte()))
                    if (code == 200 && tiff) {
                        val tmp = File(dir, file(dir, k).name + ".tmp")
                        tmp.writeBytes(bytes); tmp.renameTo(file(dir, k))
                        return true
                    }
                    // Dienst antwortet, aber keine Daten (z. B. außerhalb NRW): merken, nicht erneut fragen
                    if (code in 400..499 || (code == 200 && !tiff)) { none(dir, k).writeText(code.toString()); return false }
                    throw IOException("HTTP $code")
                } catch (ex: Exception) {
                    if (attempt == 2) log("DGM-Kachel $x0/$y0: ${ex.message}")
                }
            }
            return false
        }

        /** ETRS89/WGS84 → UTM Zone 32 (Krüger-Reihen), out = (Ost, Nord) */
        fun utm32(lat: Double, lon: Double, out: DoubleArray) {
            val a = 6378137.0; val f = 1 / 298.257222101; val k0 = 0.9996
            val n = f / (2 - f)
            val aa = a / (1 + n) * (1 + n * n / 4 + n * n * n * n / 64)
            val al1 = n / 2 - 2.0 / 3 * n * n + 5.0 / 16 * n * n * n
            val al2 = 13.0 / 48 * n * n - 3.0 / 5 * n * n * n
            val al3 = 61.0 / 240 * n * n * n
            val phi = Math.toRadians(lat); val dl = Math.toRadians(lon - 9.0)
            val c = 2 * sqrt(n) / (1 + n)
            val t = sinh(atanh(sin(phi)) - c * atanh(c * sin(phi)))
            val xi = atan(t / cos(dl))
            val eta = atanh(sin(dl) / sqrt(1 + t * t))
            out[0] = 500000.0 + k0 * aa * (eta + al1 * cos(2 * xi) * sinh(2 * eta) + al2 * cos(4 * xi) * sinh(4 * eta) + al3 * cos(6 * xi) * sinh(6 * eta))
            out[1] = k0 * aa * (xi + al1 * sin(2 * xi) * cosh(2 * eta) + al2 * sin(4 * xi) * cosh(4 * eta) + al3 * sin(6 * xi) * cosh(6 * eta))
        }

        private fun atanh(x: Double) = 0.5 * ln((1 + x) / (1 - x))
    }
}

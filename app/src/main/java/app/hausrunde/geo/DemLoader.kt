package app.hausrunde.geo

import app.hausrunde.R
import app.hausrunde.str
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.hausrunde.route.Route
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.tan

// Höhenkacheln laden

// ---------------- Höhen ----------------

internal fun Geo.loadDem(route: Route, dir: File, extra: List<FloatArray>, status: (String) -> Unit, log: (String) -> Unit): Map<Long, FloatArray> {
    dir.mkdirs()
    val need = HashSet<Long>()
    val n = 1 shl Dem.Z
    val r = RADIUS + 250f
    val pts = (0 until route.n step 20).map { floatArrayOf(route.x[it], route.z[it], r) } + extra.map { floatArrayOf(it[0], it[1], 0f) }
    for (q in pts) {
        for ((dx, dz) in arrayOf(-q[2] to -q[2], q[2] to -q[2], -q[2] to q[2], q[2] to q[2], 0f to 0f)) {
            val ll = route.toLatLon(q[0] + dx, q[1] + dz)
            val tx = floor((ll[1] + 180.0) / 360.0 * n).toInt()
            val ty = floor((1.0 - asinh(tan(Math.toRadians(ll[0]))) / PI) / 2.0 * n).toInt()
            need.add(Dem.key(tx, ty))
        }
    }
    val filled = need // Proben alle 100 m mit ±800 m, Kacheln ~3 km: lückenlos
    val missing = filled.filter { !file(dir, it).exists() }
    if (missing.isNotEmpty()) {
        status(str(R.string.dem_loading, missing.size))
        val pool = Executors.newFixedThreadPool(4)
        try {
            val res = missing.map { k -> pool.submit<Boolean> { download(k, file(dir, k), log) } }
            val ok = res.count { it.get() }
            log("Höhendaten: $ok/${missing.size} Kacheln geladen")
        } finally { pool.shutdown() }
    }
    val tiles = HashMap<Long, FloatArray>()
    val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888; inPremultiplied = false }
    val px = IntArray(256 * 256)
    for (k in filled) {
        val f = file(dir, k)
        if (!f.exists()) continue
        val bm = BitmapFactory.decodeFile(f.path, opts)
        if (bm == null || bm.width != 256 || bm.height != 256) { f.delete(); continue }
        bm.getPixels(px, 0, 256, 0, 0, 256, 256)
        bm.recycle()
        tiles[k] = FloatArray(256 * 256) { i ->
            val c = px[i]
            ((c shr 16) and 255) * 256f + ((c shr 8) and 255) + (c and 255) / 256f - 32768f
        }
    }
    if (tiles.isEmpty()) throw IOException("keine Kacheln")
    return tiles
}

internal fun Geo.file(dir: File, k: Long) = File(dir, "${Dem.Z}_${(k shr 32).toInt()}_${k.toInt()}.png")

internal fun Geo.download(k: Long, f: File, log: (String) -> Unit): Boolean {
    val url = "$TERRARIUM/${Dem.Z}/${(k shr 32).toInt()}/${k.toInt()}.png"
    for (attempt in 0 until 3) {
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 30000
            c.setRequestProperty("User-Agent", UA)
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val tmp = File(f.path + ".tmp")
            c.inputStream.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
            tmp.renameTo(f)
            return true
        } catch (e: Exception) {
            if (attempt == 2) log("Höhenkachel $url: ${e.message}")
        }
    }
    return false
}

package app.hausrunde.geo

import app.hausrunde.R
import app.hausrunde.str
import app.hausrunde.route.Route
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.floor

/**
 * Amtliches Geländemodell Niedersachsen (DGM1 des LGLN, OpenGeoData; ohne Bäume und Gebäude). Kacheln 1 × 1 km
 * (UTM 32, Name = linke untere Ecke in km) als GeoTIFF in einem S3-Speicher, verteilt auf Befliegungslose:
 * `L1603/Vollkacheln/dgm1_32_559_5827_1_ni_2016.tif` (an Losgrenzen zusätzlich `Randkacheln`, teils leer).
 * Einen Gesamtindex gibt es nicht: je Kachelspalte (Ostwert in km) werden alle Lose abgefragt und das Ergebnis
 * gespeichert. Geladen wird nur die im TIFF eingebaute 2-m-Übersicht (Bereichsabfrage, ~0,9 statt ~4 MB je km²),
 * gemittelt auf 8 m wie beim [Nrw]-Modell. Außerhalb Niedersachsens: NaN.
 */
class Ni private constructor(private val tiles: Map<Long, FloatArray>) {

    /** Höhe in m, NaN ohne Daten */
    fun at(lat: Double, lon: Double): Float {
        val e = DoubleArray(2)
        Nrw.utm32(lat, lon, e)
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
        private const val SIZE = 1000.0
        /** Pixel je Kachelkante nach dem Mitteln (8 m) */
        private const val PX = 125
        private const val RES = SIZE / PX
        private const val BASE = "https://dgm1.s3.eu-de.cloud-object-storage.appdomain.cloud"
        private const val UA = "Homeloop/1.0 (Android; +https://github.com/mindphluxnet/Homeloop)"
        /** Spaltenindex nach so vielen Tagen neu abfragen (neue Lose) */
        private const val INDEX_DAYS = 180L

        private fun key(a: Int, b: Int) = (a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)

        /** grob Niedersachsen (mit Rand); außerhalb wird gar nicht erst gefragt */
        private fun inBox(lat: Double, lon: Double) = lat in 51.25..54.0 && lon in 6.5..11.7

        /** Lädt die Kacheln für den Korridor; null, wenn die Strecke nicht in Niedersachsen liegt oder nichts kam. */
        /** nrw: schon geladenes DGM NRW – wo es Höhen hat, braucht es keine Kacheln aus Niedersachsen */
        fun load(route: Route, dir: File, radius: Float, extra: List<FloatArray>, nrw: Nrw?, status: (String) -> Unit, log: (String) -> Unit): Ni? {
            val e = DoubleArray(2)
            val need = HashSet<Long>()
            // Streckenpunkte mit Umkreis, Einzelpunkte (Windräder) ohne
            val pts = (0 until route.n step 20).map { floatArrayOf(route.x[it], route.z[it], radius) } + extra.map { floatArrayOf(it[0], it[1], 0f) }
            var onRoute = false
            for (q in pts) {
                val rr = q[2]
                for ((dx, dz) in arrayOf(-rr to -rr, rr to -rr, -rr to rr, rr to rr, 0f to 0f)) {
                    val ll = route.toLatLon(q[0] + dx, q[1] + dz)
                    // (der Rahmen reicht weit nach NRW hinein: Münsterland, Ostwestfalen)
                    if (!inBox(ll[0], ll[1]) || nrw?.at(ll[0], ll[1])?.isNaN() == false) continue
                    if (rr > 0f) onRoute = true
                    Nrw.utm32(ll[0], ll[1], e)
                    need.add(key(floor(e[0] / SIZE).toInt(), floor(e[1] / SIZE).toInt()))
                }
            }
            // nur Windräder in Niedersachsen, Strecke draußen: nicht laden
            if (need.isEmpty() || !onRoute) return null
            dir.mkdirs()
            val missing = need.filter { !file(dir, it).exists() && !none(dir, it).exists() }
            if (missing.isNotEmpty()) {
                val pool = Executors.newFixedThreadPool(8)
                try {
                    // Index der benötigten Spalten
                    val cols = missing.map { (it shr 32).toInt() }.toSortedSet()
                    val idx = HashMap<Int, List<String>>()
                    var lose: List<String>? = null
                    for (c in cols) {
                        val f = File(dir, "spalte_$c.txt")
                        if (f.exists() && System.currentTimeMillis() - f.lastModified() < INDEX_DAYS * 86400000L) {
                            idx[c] = f.readLines().filter { it.isNotBlank() }; continue
                        }
                        status(str(R.string.dem_ni_index, cols.indexOf(c) + 1, cols.size))
                        val l = lose ?: lots().also { lose = it }
                        val parts = l.flatMap { lot -> listOf("Vollkacheln", "Randkacheln").map { sub -> "$lot$sub/dgm1_32_${c}_" } }
                            .map { p -> pool.submit<List<String>> { list(p) } }.flatMap { it.get() }
                        File(dir, "spalte_$c.txt.tmp").apply { writeText(parts.joinToString("\n")); renameTo(f) }
                        idx[c] = parts
                    }
                    var done = 0
                    val ok = missing.map { k ->
                        pool.submit<Boolean> {
                            val r = download(dir, k, idx[(k shr 32).toInt()] ?: emptyList(), log)
                            synchronized(this) { done++; status(str(R.string.dem_ni, done, missing.size)) }
                            r
                        }
                    }.count { it.get() }
                    log("DGM NI: $ok/${missing.size} Kacheln geladen")
                } catch (ex: Exception) {
                    log("DGM NI: ${ex.message}")
                } finally { pool.shutdown() }
            }
            val tiles = HashMap<Long, FloatArray>()
            for (k in need) {
                val f = file(dir, k)
                if (!f.exists()) continue
                try {
                    DataInputStream(f.inputStream().buffered()).use { s -> tiles[k] = FloatArray(PX * PX) { s.readFloat() } }
                } catch (ex: Exception) {
                    log("DGM-NI-Kachel ${f.name}: ${ex.message}"); f.delete()
                }
            }
            log("DGM NI: ${tiles.size} Kacheln")
            return if (tiles.isEmpty()) null else Ni(tiles)
        }

        private fun file(dir: File, k: Long) = File(dir, "${(k shr 32).toInt()}_${k.toInt()}.f32")
        private fun none(dir: File, k: Long) = File(dir, "${(k shr 32).toInt()}_${k.toInt()}.none")

        /** Lose (oberste Ordner, z. B. „L1603/“) */
        private fun lots(): List<String> =
            Regex("<Prefix>(L[^<]*/)</Prefix>").findAll(String(get("$BASE/?list-type=2&delimiter=/"))).map { it.groupValues[1] }.toList()

        /** alle .tif-Schlüssel mit diesem Präfix (mit Fortsetzung bei mehr als 1000) */
        private fun list(prefix: String): List<String> {
            val out = ArrayList<String>()
            var token: String? = null
            do {
                var url = "$BASE/?list-type=2&prefix=" + java.net.URLEncoder.encode(prefix, "UTF-8")
                token?.let { url += "&continuation-token=" + java.net.URLEncoder.encode(it, "UTF-8") }
                val x = String(get(url))
                Regex("<Key>([^<]*\\.tif)</Key>").findAll(x).forEach { out.add(it.groupValues[1]) }
                token = if (x.contains("<IsTruncated>true</IsTruncated>")) Regex("<NextContinuationToken>([^<]*)<").find(x)?.groupValues?.get(1) else null
            } while (token != null)
            return out
        }

        /**
         * Kachel k: Kandidaten aus dem Index (Vollkacheln zuerst, dann die neueste), Lücken aus den weiteren füllen,
         * auf 8 m mitteln und speichern; ohne Daten eine .none-Datei.
         */
        private fun download(dir: File, k: Long, index: List<String>, log: (String) -> Unit): Boolean {
            val ex = (k shr 32).toInt(); val nz = k.toInt()
            val tag = "/dgm1_32_${ex}_${nz}_"
            val cands = index.filter { it.contains(tag) }
                .sortedWith(compareBy<String>({ !it.contains("/Vollkacheln/") }, { -(Regex("_(\\d{4})\\.tif$").find(it)?.groupValues?.get(1)?.toInt() ?: 0) }))
            if (cands.isEmpty()) { none(dir, k).writeText("0"); return false }
            val n = 500
            val acc = FloatArray(n * n) { Float.NaN }
            var any = false; var failed = false
            for (c in cands) {
                try {
                    val r = overview(c, n)
                    for (i in acc.indices) if (acc[i].isNaN() && !r[i].isNaN()) { acc[i] = r[i]; any = true }
                    if (acc.none { it.isNaN() }) break
                } catch (e: Exception) {
                    log("DGM NI $c: ${e.message}"); failed = true
                }
            }
            if (!any) {
                // nur bei echten Lücken merken; nach Fehlern beim nächsten Mal erneut versuchen
                if (!failed) none(dir, k).writeText("leer")
                return false
            }
            // 4 × 4 mitteln (nur gültige Werte)
            val f = n / PX
            val tmp = File(dir, file(dir, k).name + ".tmp")
            DataOutputStream(tmp.outputStream().buffered()).use { s ->
                for (j in 0 until PX) for (i in 0 until PX) {
                    var sum = 0f; var cnt = 0
                    for (b in 0 until f) for (a in 0 until f) {
                        val v = acc[(j * f + b) * n + i * f + a]
                        if (!v.isNaN()) { sum += v; cnt++ }
                    }
                    s.writeFloat(if (cnt > 0) sum / cnt else Float.NaN)
                }
            }
            tmp.renameTo(file(dir, k))
            return true
        }

        /** Übersichtsebene mit Breite [n] aus dem GeoTIFF (gekachelt, float32, ohne/LZW/Deflate) per Bereichsabfrage */
        private fun overview(path: String, n: Int): FloatArray {
            val url = "$BASE/$path"
            val head = get(url, 0, 16383)
            val order = if (head[0] == 'I'.code.toByte()) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
            val b = ByteBuffer.wrap(head).order(order)
            if (b.getShort(2).toInt() != 42) throw IOException("kein klassisches TIFF")
            var ifd = b.getInt(4)
            var tags: Map<Int, LongArray>? = null
            while (ifd in 1 until head.size - 2) {
                val t = ifdTags(b, ifd)
                if (t[256]?.get(0) == n.toLong()) { tags = t; break }
                val cnt = b.getShort(ifd).toInt() and 0xFFFF
                val next = ifd + 2 + cnt * 12
                if (next + 4 > head.size) break
                ifd = b.getInt(next)
            }
            val t = tags ?: throw IOException("keine ${n}er-Übersicht")
            val h = t[257]!![0].toInt()
            val tw = t[322]?.get(0)?.toInt() ?: throw IOException("nicht gekachelt")
            val tl = t[323]!![0].toInt()
            val offs = t[324]!!; val lens = t[325]!!
            val comp = t[259]?.get(0)?.toInt() ?: 1
            val pred = t[317]?.get(0)?.toInt() ?: 1
            if (t[258]?.get(0) != 32L || t[339]?.get(0) != 3L) throw IOException("kein float32")
            if (pred != 1) throw IOException("Prädiktor $pred")
            val lo = offs.min(); val hi = offs.indices.maxOf { offs[it] + lens[it] } - 1
            val data = get(url, lo, hi)
            val across = (n + tw - 1) / tw
            val out = FloatArray(n * h) { Float.NaN }
            for (q in offs.indices) {
                val raw = data.copyOfRange((offs[q] - lo).toInt(), (offs[q] - lo + lens[q]).toInt())
                val dec = when (comp) { 1 -> raw; 5 -> Tiff.lzw(raw); else -> throw IOException("Kompression $comp") }
                val bb = ByteBuffer.wrap(dec).order(order)
                val x0 = (q % across) * tw; val y0 = (q / across) * tl
                for (y in 0 until tl) {
                    val gy = y0 + y; if (gy >= h) break
                    for (x in 0 until tw) {
                        val gx = x0 + x; if (gx >= n) continue
                        val at = (y * tw + x) * 4
                        if (at + 4 > dec.size) continue
                        val v = bb.getFloat(at)
                        out[gy * n + gx] = if (v < -50f || v > 3000f || v.isNaN()) Float.NaN else v
                    }
                }
            }
            return out
        }

        /** Tags eines IFD (nur SHORT/LONG; Werte außerhalb des Kopfes fehlen) */
        private fun ifdTags(b: ByteBuffer, ifd: Int): Map<Int, LongArray> {
            val n = b.getShort(ifd).toInt() and 0xFFFF
            val out = HashMap<Int, LongArray>()
            for (i in 0 until n) {
                val e = ifd + 2 + i * 12
                val tag = b.getShort(e).toInt() and 0xFFFF
                val type = b.getShort(e + 2).toInt()
                val cnt = b.getInt(e + 4)
                val size = when (type) { 3 -> 2; 4 -> 4; else -> 0 }
                if (size == 0) continue
                val at = if (size * cnt <= 4) e + 8 else b.getInt(e + 8)
                if (at + size * cnt > b.capacity()) continue
                out[tag] = LongArray(cnt) { k -> if (size == 2) (b.getShort(at + k * 2).toLong() and 0xFFFF) else (b.getInt(at + k * 4).toLong() and 0xFFFFFFFFL) }
            }
            return out
        }

        /** GET (optional Bytebereich), drei Versuche */
        private fun get(url: String, from: Long = -1, to: Long = -1): ByteArray {
            var last: Exception? = null
            for (attempt in 0 until 3) {
                try {
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.connectTimeout = 15000; c.readTimeout = 60000
                    c.setRequestProperty("User-Agent", UA)
                    if (from >= 0) c.setRequestProperty("Range", "bytes=$from-$to")
                    val code = c.responseCode
                    if (code != 200 && code != 206) throw IOException("HTTP $code")
                    val bytes = c.inputStream.use { it.readBytes() }
                    // Server ohne Bereichsabfrage: Ausschnitt selbst nehmen
                    return if (from >= 0 && code == 200) bytes.copyOfRange(from.toInt(), minOf(bytes.size, to.toInt() + 1)) else bytes
                } catch (e: Exception) { last = e }
            }
            throw last ?: IOException("Download")
        }
    }
}

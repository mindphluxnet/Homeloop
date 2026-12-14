package app.hausrunde.geo

import app.hausrunde.R
import app.hausrunde.str
import app.hausrunde.route.Route
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

// Overpass-Server abfragen und Wege lesen

/**
 * Overpass-Abfrage mit verständlicher Anzeige: was geladen wird, wie lange schon, wie viel angekommen ist,
 * und bei Fehlern, was los ist. Zwei Server, je zwei Versuche.
 */
/** Antwort als Text, oder mit [to] direkt in diese Datei (Rückgabe dann leer). */
internal fun Geo.fetchOverpass(what: String, q: String, status: (String) -> Unit, log: (String) -> Unit, to: File? = null,
                          quick: Boolean = false): String {
    val body = "data=" + URLEncoder.encode(q, "UTF-8")
    var last: Exception? = null
    var note = ""
    val own = own()
    val servers = listOfNotNull(own) + PUBLIC
    // quick: Aktualisierung mit vorhandenem alten Stand – jeder Server einmal, keine Pause
    val attempts = if (quick) servers.size else servers.size * 2
    for (attempt in 0 until attempts) {
        if (skipped) throw IOException("übersprungen")
        val url = servers[attempt % servers.size]
        val t0 = System.currentTimeMillis()
        val got = java.util.concurrent.atomic.AtomicLong(-1)
        val tries = if (attempt > 0) str(R.string.of_try, attempt + 1, attempts) else ""
        val ticker = Thread {
            try {
                while (true) {
                    val sec = (System.currentTimeMillis() - t0) / 1000
                    val b = got.get()
                    val what2 = if (b < 0) str(R.string.of_computing, sec) else str(R.string.of_received, b / 1e6, sec)
                    status(str(R.string.of_loading, what) + "\n$what2$tries$note")
                    Thread.sleep(1000)
                }
            } catch (_: InterruptedException) {}
        }.apply { isDaemon = true; start() }
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = "POST"; c.doOutput = true
            // eigener Server: keine Warteschlange, aber evtl. langsame Platte → mehr Geduld
            c.connectTimeout = if (url == own) 5000 else 15000
            c.readTimeout = if (url == own) 300000 else 120000
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            if (code != 200) throw IOException(when (code) {
                429 -> str(R.string.of_busy)
                502, 503, 504 -> str(R.string.of_overloaded, code)
                else -> str(R.string.of_server_error, code)
            })
            val bytes = java.io.ByteArrayOutputStream()
            val out: java.io.OutputStream = to?.outputStream()?.buffered() ?: bytes
            out.use { o ->
                c.inputStream.use { ins ->
                    val buf = ByteArray(65536)
                    got.set(0)
                    while (true) { val n = ins.read(buf); if (n < 0) break; o.write(buf, 0, n); got.addAndGet(n.toLong()) }
                }
            }
            if (to != null) {
                // nur Anfang und Ende prüfen
                val head = to.inputStream().use { String(it.readNBytes(64), Charsets.UTF_8) }
                val tail = java.io.RandomAccessFile(to, "r").use { f ->
                    val n = minOf(f.length(), 4096L).toInt(); f.seek(f.length() - n)
                    ByteArray(n).also { f.readFully(it) }.toString(Charsets.UTF_8)
                }
                if (!head.trimStart().startsWith("{")) throw IOException(str(R.string.of_unexpected))
                if (tail.contains("\"remark\"") && tail.contains("runtime error")) throw IOException(str(R.string.of_aborted))
                return ""
            }
            val t = bytes.toString("UTF-8")
            if (!t.trimStart().startsWith("{")) throw IOException(str(R.string.of_unexpected))
            // Overpass meldet Zeitüberschreitung im Text, Daten sind dann unvollständig
            if (t.contains("\"remark\"") && t.contains("runtime error")) throw IOException(str(R.string.of_aborted))
            return t
        } catch (e: Exception) {
            if (skipped) throw IOException("übersprungen")
            val msg = when (e) {
                is java.net.SocketTimeoutException -> str(R.string.of_timeout)
                is java.net.UnknownHostException -> str(R.string.of_no_internet)
                else -> e.message ?: e.javaClass.simpleName
            }
            log("Overpass ${URL(url).host} ($what): $msg")
            last = IOException(msg)
            note = str(R.string.of_before, msg)
        } finally {
            ticker.interrupt(); conn = null
        }
        if (attempt == servers.size - 1 && !quick) {
            status(str(R.string.of_loading, what) + str(R.string.of_none_reachable) + note)
            Thread.sleep(5000)
        }
    }
    throw last ?: IOException(str(R.string.of_unreachable))
}

internal fun Geo.parse(text: String, route: Route): List<Way> {
    val els = JSONObject(text).getJSONArray("elements")
    val out = ArrayList<Way>(els.length())
    val p = FloatArray(2)
    for (i in 0 until els.length()) {
        val e = els.getJSONObject(i)
        val tags = e.optJSONObject("tags") ?: continue
        val kind = Kind.of(tags.optString("highway"), tags)
        if (kind < 0) continue
        val g = e.optJSONArray("geometry") ?: continue
        // Knoten-Ids (gleiche Reihenfolge wie die Geometrie); Punkte ohne Geometrie fallen samt Knoten weg
        val nd = e.optJSONArray("nodes")?.takeIf { it.length() == g.length() }
        val xl = ArrayList<Float>(g.length()); val zl = ArrayList<Float>(g.length()); val nl = ArrayList<Long>(g.length())
        for (j in 0 until g.length()) {
            val pt = g.optJSONObject(j) ?: continue
            route.project(pt.getDouble("lat"), pt.getDouble("lon"), p)
            xl.add(p[0]); zl.add(p[1]); if (nd != null) nl.add(nd.optLong(j))
        }
        if (xl.size < 2) continue
        val xs = xl.toFloatArray(); val zs = zl.toFloatArray()
        val nodes = if (nd != null) nl.toLongArray() else null
        val bridge = tags.optString("bridge").let { it.isNotEmpty() && it != "no" }
        val hw = tags.optString("highway")
        val oneway = tags.optString("oneway") in setOf("yes", "1") || tags.optString("junction") in setOf("roundabout", "circular") ||
            (hw.startsWith("motorway") && tags.optString("oneway") != "no")
        if (tags.optString("oneway") == "-1") { xs.reverse(); zs.reverse(); nodes?.reverse() }
        val layer = tags.optString("layer").trim().toIntOrNull() ?: 0
        val noBike = tags.optString("bicycle") in setOf("no", "use_sidepath") || hw.startsWith("motorway")
        val lit = tags.optString("lit").let { it.isNotEmpty() && it != "no" && it != "disused" }
        val ref = tags.optString("ref").trim()
        val name = tags.optString("name").trim().ifEmpty { if (ref.isNotEmpty()) refName(ref) else "" }.ifEmpty { null }
        out.add(Way(kind, xs, zs, bridge, Kind.half(kind, tags), oneway || tags.optString("oneway") == "-1", noBike, lit,
            name, e.optLong("id"), nodes = nodes, layer = layer,
            crossing = hw == "footway" && tags.optString("footway") == "crossing" && tags.optString("bicycle") != "designated",
            marked = tags.optString("lane_markings") != "no", lanes = tags.optString("lanes").trim().toIntOrNull()?.coerceIn(0, 8) ?: 0,
            reversed = tags.optString("oneway") == "-1"))
    }
    return out
}

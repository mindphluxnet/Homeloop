package app.hausrunde

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * Anbindung an einen Dienst mit Strava-API über eine eigene API-App: Strava selbst (strava.com/settings/api,
 * Einzelnutzer-Modus) oder ein eigener Rydr-Server (github.com/mindphluxnet/Rydr, Einstellungen → Apps).
 * Hochgeladen werden Fahrten aus [Rides] mit Status „wartet“. Netzprobleme lassen sie warten (neuer Versuch beim
 * nächsten Start), lehnt Strava die Datei ab, steht sie auf „fehler“ und wird nur per Hand erneut versucht.
 */
class Strava(
    ctx: Context, private val prefs: Prefs, private val rides: Rides,
    /** [STRAVA] oder [RYDR]; Präfix der Einstellungen und des Upload-Status der Fahrten */
    val id: String, val label: String, private val log: (String) -> Unit,
) {
    private val acct = prefs.Account(id)
    /** Serveradresse ohne „/“ am Ende: Strava fest, Rydr aus den Einstellungen */
    val server get() = if (id == STRAVA) "https://www.strava.com" else prefs.rydrUrl.trim().trimEnd('/')
    private val api get() = "$server/api/v3"
    /** Rücksprung nach der Anmeldung; Callback-Domain der API-App: localhost */
    val redirect get() = "hausrunde://localhost/$id"
    val auto get() = acct.auto
    val athlete get() = acct.athlete
    private fun k(key: String) = Rides.key(id, key)
    fun activityUrl(activityId: Long) = "$server/activities/$activityId"

    private val app = ctx.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    /** Eigener Faden fürs Stöbern, damit ein laufender Upload die Streckenauswahl nicht blockiert. */
    private val fetcher = Executors.newSingleThreadExecutor()

    /** Wird nach Statusänderungen (Verbindung, Warteschlange) auf dem Hauptthread aufgerufen. */
    var onChange: (() -> Unit)? = null
    @Volatile var busy = false; private set

    val configured get() = acct.clientId.isNotBlank() && acct.secret.isNotBlank() && server.startsWith("http")
    val connected get() = acct.refresh.isNotBlank()
    /** Ohne activity:read_all liefert Strava für eigene private Aktivitäten 404 → Typ lässt sich nicht ändern. */
    val needsReauth get() = connected && !acct.scope.contains("activity:read_all")
    fun pending() = rides.list().count { it.status(id) == Rides.PENDING }
    /** „read_all“ (nicht „activity:read_all“) braucht es für private gespeicherte Routen. */
    val seesPrivateRoutes get() = acct.scope.split(',').contains("read_all")

    init {
        // Aufräumen nach Abbruch mitten im Upload; alte Warteschlange (filesDir/upload) übernehmen
        for (r in rides.list()) if (r.status(id) == Rides.UPLOADING) rides.update(r.name) { it.put(k("status"), Rides.PENDING) }
        if (id == STRAVA) migrateOldQueue()
    }

    private fun migrateOldQueue() {
        val old = File(app.filesDir, "upload")
        for (f in old.listFiles() ?: emptyArray()) if (f.name.endsWith(".tcx")) {
            val t = File(old, f.name + ".title")
            rides.add(f.name, f.readBytes(), JSONObject().put("title", if (t.exists()) t.readText() else "Homeloop")
                .put("start", f.lastModified()).put(k("status"), Rides.PENDING))
        }
        old.deleteRecursively()
    }

    // ---------------- Anmeldung ----------------

    /** Seite, auf der man der App den Zugriff erlaubt; öffnet die Strava-App, falls installiert. */
    fun authorizeUri(): Uri = Uri.parse("$server/oauth/mobile/authorize").buildUpon()
        .appendQueryParameter("client_id", acct.clientId.trim())
        .appendQueryParameter("redirect_uri", redirect)
        .appendQueryParameter("response_type", "code")
        .appendQueryParameter("approval_prompt", "auto")
        .appendQueryParameter("scope", "activity:write,activity:read_all,read,read_all")
        .build()

    /** Rücksprung hausrunde://localhost/<id>?code=…&scope=… verarbeiten. */
    fun handleRedirect(uri: Uri) {
        val err = uri.getQueryParameter("error")
        val code = uri.getQueryParameter("code")
        if (err != null || code == null) { toast(str(R.string.st_access_denied, label, err ?: str(R.string.st_no_code))); return }
        if (uri.getQueryParameter("scope")?.contains("activity:write") != true) {
            toast(str(R.string.st_allow_upload, label)); return
        }
        worker.execute {
            try {
                val j = post("$server/oauth/token", mapOf(
                    "client_id" to acct.clientId.trim(), "client_secret" to acct.secret.trim(),
                    "code" to code, "grant_type" to "authorization_code"))
                storeTokens(j)
                acct.scope = uri.getQueryParameter("scope") ?: ""
                if (needsReauth) toast(str(R.string.st_read_all_missing, label))
                val a = j.optJSONObject("athlete")
                acct.athlete = listOfNotNull(a?.optString("firstname"), a?.optString("lastname")).joinToString(" ").trim()
                log(str(R.string.st_log_connected_as, label, acct.athlete))
                toast(str(R.string.st_connected, label))
                changed()
                uploadPendingNow()
            } catch (e: Exception) { log("$label: Anmeldung fehlgeschlagen: ${e.message}"); toast(str(R.string.st_login_failed, label, e.message.orEmpty())) }
        }
    }

    fun disconnect() {
        val token = acct.access
        acct.access = ""; acct.refresh = ""; acct.expires = 0L; acct.athlete = ""; acct.scope = ""
        changed()
        if (token.isNotBlank()) worker.execute {
            try { post("$server/oauth/deauthorize", mapOf("access_token" to token)) } catch (_: Exception) {}
        }
    }

    private fun storeTokens(j: JSONObject) {
        acct.access = j.getString("access_token")
        acct.refresh = j.getString("refresh_token")
        acct.expires = j.getLong("expires_at")
    }

    /** Gültiges Zugriffstoken, bei Bedarf erneuert (läuft nach 6 h ab). */
    @Synchronized private fun token(): String {
        if (System.currentTimeMillis() / 1000 < acct.expires - 300) return acct.access
        val j = post("$server/oauth/token", mapOf(
            "client_id" to acct.clientId.trim(), "client_secret" to acct.secret.trim(),
            "refresh_token" to acct.refresh, "grant_type" to "refresh_token"))
        storeTokens(j)
        return acct.access
    }

    // ---------------- Hochladen ----------------

    /** Fahrt zum Upload vormerken (auch nach Fehler) und, falls verbunden, gleich hochladen. */
    fun queue(name: String) {
        rides.update(name) { it.put(k("status"), Rides.PENDING).remove(k("error")) }
        changed()
        if (connected) uploadPendingNow() else toast(str(R.string.st_not_connected_waiting, label))
    }

    fun uploadPendingNow() {
        if (!connected) return
        worker.execute {
            val todo = rides.list().filter { it.status(id) == Rides.PENDING }.sortedBy { it.start }
            // Hochgeladene Fahrten, bei denen „Virtuelle Fahrt“/„kein Rad“ noch nicht gesetzt werden konnte
            // (ältere Uploads haben nur „virtual“ und hängen womöglich noch am Standardrad)
            val unmarked = rides.list().filter { it.status(id) == Rides.UPLOADED && it.activityId(id) != null && !it.meta.optBoolean(k("noGear")) }
            if (todo.isEmpty() && unmarked.isEmpty()) return@execute
            busy = true; changed()
            for (r in todo) {
                rides.update(r.name) { it.put(k("status"), Rides.UPLOADING) }; changed()
                log(str(R.string.st_log_uploading, label, r.name))
                try {
                    val test = Workouts.isTest(r)
                    val (aid, dup) = upload(r.tcx, if (test) str(R.string.ramp_test_name) else r.title, test)
                    val virtual = aid != null && markVirtual(aid) == true
                    rides.update(r.name) { it.put(k("status"), Rides.UPLOADED).put(k("activityId"), aid ?: 0L).put(k("duplicate"), dup).put(k("virtual"), virtual).put(k("noGear"), virtual).remove(k("error")) }
                    log("$label: fertig, Aktivität ${aid ?: "?"}${if (dup) " (war schon vorhanden)" else ""}")
                    toast(if (dup) str(R.string.st_already_there, label, r.title) else str(R.string.st_uploaded, label, r.title))
                } catch (e: IOException) {
                    // Netz weg o. Ä.: weiter warten, später erneut
                    rides.update(r.name) { it.put(k("status"), Rides.PENDING).put(k("error"), str(R.string.st_network_error, e.message.orEmpty())) }
                    log("$label: Netzwerkfehler ${e.message}")
                    toast(str(R.string.st_upload_failed_network, label))
                    break
                } catch (e: Exception) {
                    rides.update(r.name) { it.put(k("status"), Rides.FAILED).put(k("error"), e.message ?: e.toString()) }
                    log("$label: Fehler ${e.message}")
                    toast(str(R.string.st_upload_failed, label, e.message.orEmpty()))
                }
                changed()
            }
            for (r in unmarked) {
                try {
                    when (markVirtual(r.activityId(id)!!)) {
                        true -> rides.update(r.name) { it.put(k("virtual"), true).put(k("noGear"), true) }
                        null -> rides.update(r.name) {
                            it.put(k("status"), Rides.LOCAL).remove(k("activityId"))
                            it.put(k("error"), str(R.string.st_gone, label))
                        }
                        false -> {}
                    }
                    changed()
                } catch (e: Exception) { log("$label: ${e.message}"); break }
            }
            busy = false; changed()
        }
    }

    /** [indoor]: Position und Höhe weglassen (ältere Rampentests enthalten noch die Strecke) – sonst zeigt Strava eine Karte. Lädt eine TCX-Datei hoch; liefert Aktivitäts-ID (falls bekannt) und ob es ein Duplikat war. */
    private fun upload(f: File, title: String, indoor: Boolean): Pair<Long?, Boolean> {
        val tok = token()
        val boundary = "----hausrunde" + System.nanoTime()
        val c = URL("$api/uploads").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true
        c.connectTimeout = 15000; c.readTimeout = 60000
        c.setRequestProperty("Authorization", "Bearer $tok")
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        c.outputStream.use { o ->
            fun field(k: String, v: String) =
                o.write("--$boundary\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n$v\r\n".toByteArray())
            field("data_type", "tcx")
            field("name", title)
            field("external_id", f.name)
            o.write(("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"${f.name}\"\r\n" +
                "Content-Type: application/octet-stream\r\n\r\n").toByteArray())
            if (indoor) o.write(f.readText().replace(ROUTE_DATA, "").toByteArray()) else f.inputStream().use { it.copyTo(o) }
            o.write("\r\n--$boundary--\r\n".toByteArray())
        }
        var j = read(c)
        val uploadId = j.getLong("id")

        // Strava verarbeitet die Datei asynchron: nachfragen, bis die Aktivität da ist.
        val deadline = System.currentTimeMillis() + 120_000
        while (true) {
            val err = j.optString("error").takeIf { it.isNotBlank() && it != "null" }
            if (err != null) {
                if (err.contains("duplicate", ignoreCase = true))
                    return Pair(Regex("activities/(\\d+)").find(err)?.groupValues?.get(1)?.toLongOrNull(), true)
                throw RuntimeException(err)
            }
            if (!j.isNull("activity_id")) break
            if (System.currentTimeMillis() > deadline) throw IOException(str(R.string.st_still_processing, label))
            Thread.sleep(2500)
            j = read(open("$api/uploads/$uploadId", "GET", tok))
        }
        return Pair(j.getLong("activity_id"), false)
    }

    /**
     * Aktivität als virtuelle Radfahrt markieren (TCX kennt nur „Biking“) und vom Rad lösen – Strava hängt neue
     * Aktivitäten sonst ans Standardrad, das dann Kilometer bekommt, die es nie gefahren ist. Direkt nach dem Upload meldet Strava
     * manchmal noch 404, daher mehrere Versuche. Liefert true bei Erfolg, false wenn es (noch) nicht geklappt hat,
     * null wenn die Aktivität trotz vollen Rechten dauerhaft fehlt (auf Strava gelöscht).
     */
    private fun markVirtual(activityId: Long): Boolean? {
        for (attempt in 1..5) {
            val u = open("$api/activities/$activityId", "PUT", token())
            u.doOutput = true
            u.setRequestProperty("Content-Type", "application/json")
            u.outputStream.use { it.write(JSONObject().put("sport_type", "VirtualRide").put("trainer", true).put("gear_id", "none").toString().toByteArray()) }
            try {
                val j = read(u)
                val gear = j.optString("gear_id").takeIf { it.isNotBlank() && it != "null" }
                log("$label: Aktivität $activityId ist jetzt ${j.optString("sport_type", "?")}, Rad: ${gear ?: "keins"}")
                return j.optString("sport_type") == "VirtualRide" && gear == null
            } catch (e: IOException) { throw e
            } catch (e: Exception) {
                log("$label: „Virtuelle Fahrt“ Versuch $attempt: ${e.message}")
                if (e.message?.startsWith("HTTP 404") != true) return false
                Thread.sleep(3000L * attempt)
            }
        }
        if (needsReauth) { toast(str(R.string.st_virtual_not_set, label)); return false }
        log("$label: Aktivität $activityId gibt es nicht mehr")
        return null
    }

    // ---------------- Strecken holen ----------------

    /** Eintrag der Auswahlliste: eigene Fahrt (route = false) oder gespeicherte Route. */
    class Item(val id: String, val route: Boolean, val name: String, val date: String, val meters: Double, val climb: Double)

    /**
     * Eine Seite eigener Radfahrten draußen (neueste zuerst; ohne virtuelle/Trainer-Fahrten und ohne GPS) bzw.
     * gespeicherter Radrouten. Ergebnis auf dem Hauptthread: Einträge + ob es weitere Seiten gibt, oder Fehlertext.
     */
    fun browse(routes: Boolean, page: Int, done: (List<Item>, Boolean, String?) -> Unit) = fetcher.execute {
        try {
            val url = if (routes) "$api/athlete/routes?page=$page&per_page=$PER_PAGE" else "$api/athlete/activities?page=$page&per_page=$PER_PAGE"
            val a = JSONArray(String(bytes(open(url, "GET", token()))))
            val out = ArrayList<Item>()
            for (i in 0 until a.length()) {
                val j = a.getJSONObject(i)
                if (routes) {
                    if (j.optInt("type") != 1) continue  // 1 = Rad, 2 = Laufen
                    out.add(Item(j.optString("id_str", j.optLong("id").toString()), true, j.optString("name"),
                        day(j.optString("created_at")), j.optDouble("distance", 0.0), j.optDouble("elevation_gain", 0.0)))
                } else {
                    val sport = j.optString("sport_type", j.optString("type"))
                    val ll = j.optJSONArray("start_latlng")
                    if (!sport.endsWith("Ride") || sport == "VirtualRide" || j.optBoolean("trainer") || ll == null || ll.length() < 2) continue
                    out.add(Item(j.getLong("id").toString(), false, j.optString("name"),
                        day(j.optString("start_date_local")), j.optDouble("distance", 0.0), j.optDouble("total_elevation_gain", 0.0)))
                }
            }
            log("$label: ${if (routes) "Routen" else "Fahrten"} Seite $page: ${a.length()} Einträge, ${out.size} passend")
            // Strava liefert Seiten nicht immer voll – erst eine leere Seite heißt „Ende“
            main.post { done(out, a.length() > 0, null) }
        } catch (e: Exception) {
            log("$label: Liste fehlgeschlagen: ${e.message}")
            main.post { done(emptyList(), false, e.message ?: e.toString()) }
        }
    }

    /** GPX zu einem Eintrag: Routen exportiert Strava direkt, Fahrten werden aus den GPS-/Höhendaten gebaut. */
    fun gpx(item: Item, title: String, done: (ByteArray?, String?) -> Unit) = fetcher.execute {
        try {
            val data = if (item.route) bytes(open("$api/routes/${item.id}/export_gpx", "GET", token()))
            else {
                val s = JSONObject(String(bytes(open("$api/activities/${item.id}/streams?keys=latlng,altitude&key_by_type=true", "GET", token()))))
                val ll = s.optJSONObject("latlng")?.optJSONArray("data") ?: throw RuntimeException(str(R.string.st_no_gps))
                val alt = s.optJSONObject("altitude")?.optJSONArray("data")
                val esc = title.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                    .append("<gpx version=\"1.1\" creator=\"Homeloop ($label ${item.id})\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
                    .append("<trk><name>").append(esc).append("</name><trkseg>\n")
                for (i in 0 until ll.length()) {
                    val p = ll.getJSONArray(i)
                    sb.append("<trkpt lat=\"").append(p.getDouble(0)).append("\" lon=\"").append(p.getDouble(1)).append("\">")
                    if (alt != null && i < alt.length()) sb.append("<ele>").append(alt.getDouble(i)).append("</ele>")
                    sb.append("</trkpt>\n")
                }
                sb.append("</trkseg></trk>\n</gpx>\n").toString().toByteArray()
            }
            main.post { done(data, null) }
        } catch (e: Exception) {
            log("$label: Strecke ${item.id} fehlgeschlagen: ${e.message}")
            main.post { done(null, e.message ?: e.toString()) }
        }
    }

    /** "2026-11-20T08:12:33Z" → "20.11.2026" */
    private fun day(iso: String) = Regex("(\\d{4})-(\\d{2})-(\\d{2})").find(iso)?.destructured?.let { (y, m, d) ->
        java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.GregorianCalendar(y.toInt(), m.toInt() - 1, d.toInt()).time)
    } ?: ""

    // ---------------- HTTP ----------------

    private fun open(url: String, method: String, tok: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method; connectTimeout = 15000; readTimeout = 30000
        setRequestProperty("Authorization", "Bearer $tok")
    }

    private fun post(url: String, form: Map<String, String>): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15000; c.readTimeout = 30000
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        val body = form.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        c.outputStream.use { it.write(body.toByteArray()) }
        return read(c)
    }

    private fun read(c: HttpURLConnection): JSONObject {
        val text = String(bytes(c))
        return if (text.isBlank()) JSONObject() else JSONObject(text)
    }

    /** Antwortrumpf; Fehler wie bei [read]: Netz/Überlast → IOException, sonst RuntimeException mit Meldung. */
    private fun bytes(c: HttpURLConnection): ByteArray {
        val code = c.responseCode
        if (code !in 200..299) {
            val text = c.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code == 401) { acct.expires = 0L }
            if (code == 429 || code >= 500) throw IOException("HTTP $code")
            val msg = try { JSONObject(text).optString("message", text) } catch (_: Exception) { text }
            throw RuntimeException("HTTP $code ${msg.take(200)}")
        }
        return c.inputStream.use { it.readBytes() }
    }

    private fun changed() = main.post { onChange?.invoke() }
    private fun toast(s: String) = main.post { Toast.makeText(app, s, Toast.LENGTH_LONG).show() }

    companion object {
        private val ROUTE_DATA = Regex("<Position>.*?</Position>|<AltitudeMeters>[^<]*</AltitudeMeters>")
        private const val PER_PAGE = 50
        const val STRAVA = "strava"
        const val RYDR = "rydr"
    }
}

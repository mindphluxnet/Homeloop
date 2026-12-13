package app.hausrunde

import org.json.JSONObject
import java.io.File

/**
 * Gespeicherte Fahrten in filesDir/rides/: je Fahrt die TCX-Datei und daneben <name>.json mit Kennzahlen
 * und Upload-Status je Dienst (siehe [key]). Die Fahrten bleiben erhalten, egal ob der Upload klappt.
 */
class Rides(filesDir: File) {
    val dir = File(filesDir, "rides").apply { mkdirs() }

    class Ride(val tcx: File, val meta: JSONObject) {
        val name get() = tcx.name
        val title get() = meta.optString("title", "Homeloop")
        val start get() = meta.optLong("start")
        val distance get() = meta.optDouble("distance", 0.0)
        val time get() = meta.optDouble("time", 0.0)
        val avgPower get() = meta.optInt("avgPower")
        val avgHr get() = meta.optInt("avgHr")
        val ascent get() = meta.optDouble("ascent", 0.0)
        fun status(service: String) = meta.optString(key(service, "status"), LOCAL)
        fun error(service: String) = meta.optString(key(service, "error")).takeIf { it.isNotBlank() }
        fun activityId(service: String) = meta.optLong(key(service, "activityId"), 0L).takeIf { it > 0 }
        fun flag(service: String, name: String) = meta.optBoolean(key(service, name))
    }

    @Synchronized
    fun list(): List<Ride> = (dir.listFiles() ?: emptyArray())
        .filter { it.name.endsWith(".tcx") }
        .mapNotNull { f -> load(f) }
        .sortedByDescending { it.start }

    @Synchronized
    fun get(name: String): Ride? = load(File(dir, name))

    private fun load(f: File): Ride? {
        if (!f.exists()) return null
        val m = File(dir, f.name + ".json")
        val meta = try { JSONObject(m.readText()) } catch (_: Exception) { JSONObject().put("title", f.nameWithoutExtension).put("start", f.lastModified()) }
        return Ride(f, meta)
    }

    @Synchronized
    fun add(name: String, tcx: ByteArray, meta: JSONObject): Ride {
        val f = File(dir, name)
        f.writeBytes(tcx)
        File(dir, "$name.json").writeText(meta.toString())
        return Ride(f, meta)
    }

    /** Metadaten ändern (z. B. Strava-Status). */
    @Synchronized
    fun update(name: String, change: (JSONObject) -> Unit) {
        val r = load(File(dir, name)) ?: return
        change(r.meta)
        File(dir, "$name.json").writeText(r.meta.toString())
    }

    @Synchronized
    fun delete(name: String) {
        File(dir, name).delete()
        File(dir, "$name.json").delete()
    }

    companion object {
        /** Schlüssel des Upload-Status eines Dienstes: für Strava ohne Präfix (wie vor Rydr), sonst „rydr.status“ … */
        fun key(service: String, k: String) = if (service == Strava.STRAVA) k else "$service.$k"

        const val LOCAL = "lokal"          // nur gespeichert, nicht zum Upload vorgesehen
        const val PENDING = "wartet"       // soll hochgeladen werden
        const val UPLOADING = "lädt"
        const val UPLOADED = "hochgeladen"
        const val FAILED = "fehler"        // der Dienst hat die Datei abgelehnt; nur per Hand erneut
    }
}

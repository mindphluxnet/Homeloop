package app.hausrunde.sim

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Zeichnet die Fahrt sekundenweise auf und schreibt sie als TCX nach Download/Homeloop/ (Upload zu Strava: siehe Strava). */
class Recorder(private val sim: Sim) {
    private class Sample(
        val t: Long, val lat: Double, val lon: Double, val alt: Float, val dist: Double,
        val speed: Double, val power: Int, val hr: Int, val cad: Int,
    )

    private val samples = ArrayList<Sample>()
    private var lastT = 0L
    private val pos = app.hausrunde.route.Route.Pos()
    val count get() = samples.size

    /** Einmal pro Sekunde aufrufen (nur während gefahren wird). */
    fun sample() {
        if (sim.paused) return
        val now = System.currentTimeMillis()
        if (now - lastT < 1000) return
        if (sim.speed < 0.1 && sim.power <= 0 && samples.isNotEmpty()) return
        lastT = now
        sim.route.at(sim.distance, pos)
        val ll = sim.route.toLatLon(pos.x, pos.z)
        samples.add(Sample(now, ll[0], ll[1], pos.y, sim.total, sim.speed,
            sim.power.toInt(), sim.heartRate.toInt(), sim.cadence.toInt()))
    }

    /** Gespeicherte Fahrt: Dateiname, TCX-Inhalt und Kennzahlen (für die Fahrtenliste). */
    class Saved(val name: String, val tcx: ByteArray, val meta: org.json.JSONObject)

    /** Speichert die Fahrt; liefert Dateiname + Inhalt oder null, wenn es nichts zu speichern gibt. */
    fun save(ctx: Context): Saved? {
        if (samples.size < 2) return null
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val start = samples.first()
        val name = "Homeloop_" + SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date(start.t)) + "_" +
            sim.route.name.replace(Regex("[^\\p{L}\\p{N}]+"), "_") + ".tcx"
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>
<TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2" xmlns:ns3="http://www.garmin.com/xmlschemas/ActivityExtension/v2" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
<Activities><Activity Sport="Biking"><Id>${iso.format(Date(start.t))}</Id>
<Lap StartTime="${iso.format(Date(start.t))}"><TotalTimeSeconds>${"%.0f".format(Locale.US, sim.rideTime)}</TotalTimeSeconds>
<DistanceMeters>${"%.1f".format(Locale.US, samples.last().dist)}</DistanceMeters><Calories>${"%.0f".format(Locale.US, sim.kcal)}</Calories>
<Intensity>Active</Intensity><TriggerMethod>Manual</TriggerMethod><Track>
""")
        // Training ohne Position und Höhe: Strava zeigt dann statt der Karte die Leistungskurve einer Rollenfahrt
        val indoor = sim.session != null
        for (s in samples) {
            sb.append("<Trackpoint><Time>").append(iso.format(Date(s.t))).append("</Time>")
            if (!indoor) {
                sb.append("<Position><LatitudeDegrees>").append("%.7f".format(Locale.US, s.lat))
                    .append("</LatitudeDegrees><LongitudeDegrees>").append("%.7f".format(Locale.US, s.lon))
                    .append("</LongitudeDegrees></Position>")
                sb.append("<AltitudeMeters>").append("%.1f".format(Locale.US, s.alt)).append("</AltitudeMeters>")
            }
            sb.append("<DistanceMeters>").append("%.1f".format(Locale.US, s.dist)).append("</DistanceMeters>")
            if (s.hr > 0) sb.append("<HeartRateBpm><Value>").append(s.hr).append("</Value></HeartRateBpm>")
            sb.append("<Cadence>").append(s.cad.coerceIn(0, 254)).append("</Cadence>")
            sb.append("<Extensions><ns3:TPX><ns3:Speed>").append("%.2f".format(Locale.US, s.speed))
                .append("</ns3:Speed><ns3:Watts>").append(s.power).append("</ns3:Watts></ns3:TPX></Extensions>")
            sb.append("</Trackpoint>\n")
        }
        // Creator: Rydr zeigt den Namen als Gerät der Fahrt
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
        val major = version.substringBefore('.').toIntOrNull() ?: 0
        val minor = version.substringAfter('.', "").substringBefore('.').toIntOrNull() ?: 0
        sb.append("</Track></Lap><Creator xsi:type=\"Device_t\"><Name>Homeloop</Name><UnitId>0</UnitId><ProductID>0</ProductID>")
            .append("<Version><VersionMajor>").append(major).append("</VersionMajor><VersionMinor>").append(minor)
            .append("</VersionMinor></Version></Creator></Activity></Activities></TrainingCenterDatabase>\n")

        val cv = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/vnd.garmin.tcx+xml")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Homeloop")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return null
        val bytes = sb.toString().toByteArray()
        ctx.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
        var ascent = 0.0
        if (!indoor) for (i in 1 until samples.size) ascent += maxOf(0f, samples[i].alt - samples[i - 1].alt)
        val pw = samples.filter { it.power > 0 }; val hr = samples.filter { it.hr > 0 }
        val meta = org.json.JSONObject()
            .put("title", sim.route.name).put("start", start.t)
            .put("distance", samples.last().dist).put("time", sim.rideTime).put("ascent", ascent)
            .put("avgPower", if (pw.isEmpty()) 0 else pw.sumOf { it.power } / pw.size)
            .put("avgHr", if (hr.isEmpty()) 0 else hr.sumOf { it.hr } / hr.size)
            .put("kcal", sim.kcal.toInt())
            .apply { if (sim.weather !== Weather.CALM) put("weather", sim.weather.summary()) }
            .put("demo", sim.demo)
        return Saved(name, bytes, meta)
    }
}

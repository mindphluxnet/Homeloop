package app.hausrunde

import android.app.AlertDialog
import android.widget.Toast
import app.hausrunde.route.Route
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

// Fahrt: Testhilfen, Sprünge und Diagnose

/**
 * Diagnose beim Pausieren im Demo-Modus: Höhenschnitt quer zur Strecke (−30 … +30 m, + = rechts) und die
 * nächsten 150 m voraus. Spalten: Gelände, Fahrbahn, Modell roh, Modell angeglichen, Versatz, Abstand.
 */
internal fun RideActivity.heightReport(pr: (Float, Float) -> FloatArray, r: Route, d: Double) {
    val p = r.at(d)
    val ll = r.toLatLon(p.x, p.z)
    val sb = StringBuilder(String.format(Locale.US, "Höhenschnitt bei %.0f m (%.6f, %.6f), Strecke %.2f m, Überhöhung %.2f:",
        d, ll[0], ll[1], p.y, Hub.prefs.relief))
    fun row(label: String, x: Float, z: Float) {
        val v = pr(x, z)
        sb.append(String.format(Locale.US, "\n  %s: Gelände %.2f, Fahrbahn %.2f, DGM %.2f, DGM angegl. %.2f, Versatz %.2f, Abstand %.1f",
            label, v[0], v[2], v[3], v[4], v[5], v[1]))
    }
    val rx = -kotlin.math.cos(p.heading); val rz = kotlin.math.sin(p.heading)
    for (o in -30..30 step 3) row(String.format(Locale.US, "quer %+3d m", o), p.x + rx * o, p.z + rz * o)
    // fein quer (0,5 m): Gelände nach [Ground] und wie es das 3-m-Geländenetz zeichnet
    sb.append("\n  fein quer (Ground / Netz 3 m):")
    var o = -10f
    while (o <= 10f) {
        val v = pr(p.x + rx * o, p.z + rz * o)
        sb.append(String.format(Locale.US, "\n    %+5.1f m: %.2f / %.2f", o, v[0], v.getOrElse(6) { Float.NaN }))
        o += 0.5f
    }
    var a = 0
    while (a <= 150) {
        val q = r.at(d + a)
        val qx = -kotlin.math.cos(q.heading); val qz = kotlin.math.sin(q.heading)
        sb.append(String.format(Locale.US, "\n  +%d m: Strecke %.2f, Steigung %.1f %%", a, q.y, q.grade * 100))
        for (o in intArrayOf(-12, -6, 6, 12)) {
            val v = pr(q.x + qx * o, q.z + qz * o)
            sb.append(String.format(Locale.US, " | %+d: G %.2f DGM %.2f", o, v[0], v[3]))
        }
        a += 10
    }
    // Wege im Umkreis: Netz aus den Kartendaten (Knoten/Kanten) und gezeichnete Nebenwege (mit Bandhöhe)
    graph?.let { g ->
        sb.append("\n  Netz bis 20 m:")
        for (h in g.near(p.x, p.z, 20f)) sb.append(String.format(Locale.US, "\n    %.1f m: %s", h.dist, g.describe(h.edge)))
        val k = g.nearestNode(p.x, p.z, 15f)
        if (k >= 0) sb.append(String.format(Locale.US, "\n    nächster Knoten %d (Grad %d, %.1f m)", g.osm[k], g.degree[k],
            kotlin.math.hypot((g.nx[k] - p.x).toDouble(), (g.nz[k] - p.z).toDouble())))
    }
    renderer.world?.roadsNear?.let { rn ->
        sb.append("\n  gezeichnete Nebenwege bis 20 m (Höhen wie dargestellt):")
        for (l in rn(p.x, p.z, 20f)) sb.append("\n    ").append(l)
    }
    Hub.ble.log(sb.toString())
}

/** Textdatei nach Download/Homeloop/ (eine ältere gleichen Namens wird ersetzt) */
internal fun RideActivity.saveDownload(name: String, mime: String, text: String) {
    val cr = contentResolver
    val rel = android.os.Environment.DIRECTORY_DOWNLOADS + "/Homeloop/"
    try {
        cr.delete(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${android.provider.MediaStore.Downloads.DISPLAY_NAME} = ? AND ${android.provider.MediaStore.Downloads.RELATIVE_PATH} = ?", arrayOf(name, rel))
    } catch (_: Exception) {}
    val cv = android.content.ContentValues().apply {
        put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name)
        put(android.provider.MediaStore.Downloads.MIME_TYPE, mime)
        put(android.provider.MediaStore.Downloads.RELATIVE_PATH, rel)
    }
    val uri = cr.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return
    cr.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
}

/**
 * Testhilfen (demo_time, demo_cam, demo_start): im App-Ordner auf dem externen Speicher (per adb erreichbar:
 * /sdcard/Android/data/app.hausrunde/files/) oder im internen.
 */
internal fun RideActivity.testFile(name: String): File? =
    listOfNotNull(getExternalFilesDir(null), filesDir).map { File(it, name) }.firstOrNull { it.exists() }

/**
 * Sprungziel aus Text: „51.47800, 7.55500“ (Koordinate → nächster Punkt der gefahrenen Strecke),
 * „km 7,6“ / „7,6“ (Kilometer) oder eine ganze Zahl über 100 (Meter, wie früher in demo_start).
 */
internal fun RideActivity.jumpTarget(text: String): Double? {
    val r = sim?.route ?: return null
    val t = text.trim().lowercase(Locale.ROOT).removePrefix("km").trim()
    val parts = t.split(Regex("[,;\\s]+")).filter { it.isNotEmpty() }
    val nums = parts.mapNotNull { it.toDoubleOrNull() }
    if (nums.size == 2 && parts.size == 2 && kotlin.math.abs(nums[0]) >= 30 && t.contains('.')) {
        val p = FloatArray(2)
        r.project(nums[0], nums[1], p)
        var bi = 0; var bd = Float.MAX_VALUE
        for (i in 0 until r.n) {
            val dx = r.x[i] - p[0]; val dz = r.z[i] - p[1]
            val d = dx * dx + dz * dz
            if (d < bd) { bd = d; bi = i }
        }
        Hub.ble.log(String.format(Locale.GERMANY, "Sprung zu %.6f, %.6f: Streckenpunkt bei %.2f km, %.0f m entfernt",
            nums[0], nums[1], bi * Route.STEP / 1000, kotlin.math.sqrt(bd)))
        return bi * Route.STEP
    }
    val v = t.replace(',', '.').toDoubleOrNull() ?: return null
    return if (v > 100 && text.trim().all { it.isDigit() }) v else v * 1000
}

/** Demo: an Streckenmeter [d] springen (Abzweig-Auswahl wird zurückgesetzt) */
internal fun RideActivity.jumpTo(d: Double) {
    val s = sim ?: return
    if (!s.demo) return
    s.startAt(d)
    undoPlan = null; undoFork = null; offer = null
    Hub.ble.log(String.format(Locale.GERMANY, "Demo: Sprung zu %.2f km", s.distance / 1000))
    updateHud()
    if (s.paused) renderer.world?.probe?.let { pr -> thread(name = "diagnose") { heightReport(pr, renderer.route, s.distance) } }
}

internal fun RideActivity.askJump() {
    val input = android.widget.EditText(this).apply {
        hint = str(R.string.jump_hint)
        isSingleLine = true
    }
    AlertDialog.Builder(this).setTitle(str(R.string.jump_to)).setView(input)
        .setPositiveButton(str(R.string.jump)) { _, _ ->
            val d = jumpTarget(input.text.toString())
            if (d == null) Toast.makeText(this, str(R.string.not_understood), Toast.LENGTH_SHORT).show() else jumpTo(d)
        }
        .setNegativeButton(str(R.string.cancel), null).show()
}

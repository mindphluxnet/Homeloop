package app.hausrunde

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import app.hausrunde.MainActivity.Companion.CARD
import app.hausrunde.MainActivity.Companion.REQ_IMPORT
import app.hausrunde.route.Route
import java.io.File
import java.util.Locale

// Reiter „Strecken“

// ---------------- Seiten ----------------

internal fun MainActivity.routesPage(): View {
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(14), dp(18), dp(18)) }
    val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    bar.addView(text(str(R.string.tab_routes), 22f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
    demoBox = CheckBox(this).apply { text = str(R.string.demo_mode); setTextColor(Color.LTGRAY) }
    bar.addView(demoBox, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(12) })
    bar.addView(button(str(R.string.from_strava)) { stravaImport(Hub.strava) }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
    rydrImportBtn = button(str(R.string.from_rydr)) { stravaImport(Hub.rydr) }
    bar.addView(rydrImportBtn, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
    bar.addView(button(str(R.string.from_file)) {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }, REQ_IMPORT)
    })
    col.addView(bar)
    col.addView(text(str(R.string.routes_hint), 13f, Color.GRAY).apply { setPadding(0, 0, 0, dp(10)) })
    routeGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    col.addView(routeGrid)
    return ScrollView(this).apply { addView(col) }
}

// ---------------- Strecken ----------------

internal fun MainActivity.routeFiles() = (Hub.routesDir.listFiles() ?: emptyArray()).filter { it.isFile }.sortedBy { it.name.lowercase() }

/** Kennzahlen + grobes Höhenprofil (60 Werte) aus dem Zwischenspeicher, sonst im Hintergrund berechnen. */
internal fun MainActivity.meta(f: File, onReady: () -> Unit): Triple<Double, Double, FloatArray>? {
    val m = prefs.routeMeta(f.name)?.split(';')
    if (m != null && m.size == 4 && m[0] == f.length().toString()) {
        return Triple(m[1].toDouble(), m[2].toDouble(), m[3].split(',').map { it.toFloat() }.toFloatArray())
    }
    if (pending.add(f.name)) worker.execute {
        val res = try {
            Route.load(f).let { r ->
                val prof = (0 until 60).joinToString(",") { i -> "%.1f".format(Locale.US, r.h[(i.toLong() * (r.n - 1) / 59).toInt()]) }
                "${f.length()};${r.length};${r.ascent};$prof"
            }
        } catch (e: Exception) { null }
        main.post {
            pending.remove(f.name)
            if (res != null) { prefs.setRouteMeta(f.name, res); onReady() }
        }
    }
    return null
}

internal fun MainActivity.refreshRoutes() {
    rydrImportBtn.visibility = if (Hub.rydr.configured) View.VISIBLE else View.GONE
    routeGrid.removeAllViews()
    val files = routeFiles()
    if (files.isEmpty()) { routeGrid.addView(text(str(R.string.no_routes), 14f, Color.GRAY)); return }
    var row: LinearLayout? = null
    for ((i, f) in files.withIndex()) {
        if (i % 3 == 0) {
            row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            routeGrid.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }
        row!!.addView(routeCard(f), LinearLayout.LayoutParams(0, dp(150), 1f).apply {
            if (i % 3 != 0) leftMargin = dp(6); if (i % 3 != 2) rightMargin = dp(6)
        })
    }
    // letzte Zeile auffüllen, damit die Karten gleich breit bleiben
    val rest = (3 - files.size % 3) % 3
    repeat(rest) { row!!.addView(View(this), LinearLayout.LayoutParams(0, dp(150), 1f).apply { leftMargin = dp(6) }) }
}

internal fun MainActivity.routeCard(f: File): View {
    val m = meta(f) { refreshRoutes() }
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = round(CARD, 14)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        isClickable = true
        foreground = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), null, round(Color.WHITE, 14))
    }
    card.addView(text(Route.displayName(f.name), 16f, bold = true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; minLines = 2 })
    card.addView(text(if (m == null) "…" else str(R.string.km_ascent, m.first / 1000, m.second), 14f, Color.LTGRAY))
    card.addView(MiniProfile(this, m?.third), LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(6) })
    card.setOnClickListener { startRide(f) }
    card.setOnLongClickListener {
        AlertDialog.Builder(this).setMessage(str(R.string.delete_q, Route.displayName(f.name)))
            .setPositiveButton(str(R.string.delete)) { _, _ -> f.delete(); prefs.setRouteMeta(f.name, null); refreshRoutes() }
            .setNegativeButton(str(R.string.cancel), null).show()
        true
    }
    return card
}

internal fun MainActivity.startRide(f: File) = withTrainer { demo ->
    startActivity(Intent(this, RideActivity::class.java).putExtra("file", f.absolutePath).putExtra("demo", demo))
}

/** [go] mit Trainer starten, sonst (oder bei gesetztem Haken) als Demo */
internal fun MainActivity.withTrainer(go: (demo: Boolean) -> Unit) {
    if (demoBox.isChecked) go(true)
    else if (ble.trainerConnected()) go(false)
    else AlertDialog.Builder(this).setMessage(str(R.string.no_trainer_demo_q))
        .setPositiveButton(str(R.string.demo)) { _, _ -> go(true) }.setNegativeButton(str(R.string.cancel), null).show()
}

internal fun MainActivity.displayName(u: Uri): String {
    contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0)?.let { return it }
    }
    return u.lastPathSegment?.substringAfterLast('/') ?: "strecke.gpx"
}

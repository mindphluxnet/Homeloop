package app.hausrunde

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import app.hausrunde.MainActivity.Companion.ACCENT
import app.hausrunde.MainActivity.Companion.ACCENT_BG
import app.hausrunde.MainActivity.Companion.CARD
import app.hausrunde.MainActivity.Companion.TAB_SETTINGS
import app.hausrunde.route.Route
import java.io.File
import java.util.Locale

// Strecken aus Strava oder Rydr übernehmen

/** Auswahl eigener Fahrten bzw. gespeicherter Routen auf Strava oder Rydr; der Dateiimport bleibt daneben bestehen. */
internal fun MainActivity.stravaImport(st: Strava) {
    if (!st.connected) {
        AlertDialog.Builder(this).setMessage(str(R.string.svc_not_connected_long, st.label))
            .setPositiveButton(str(R.string.to_settings)) { _, _ -> showTab(TAB_SETTINGS) }.setNegativeButton(str(R.string.cancel), null).show()
        return
    }
    var routes = false
    var page = 1
    var gen = 0  // verwirft Antworten eines vorherigen Umschaltens
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(12), dp(18), 0) }
    val seg = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    val tabA = text(str(R.string.my_rides), 16f); val tabR = text(str(R.string.saved_routes), 16f)
    for (t in listOf(tabA, tabR)) { t.setPadding(dp(14), dp(6), dp(14), dp(6)); seg.addView(t, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) }) }
    box.addView(seg)
    val info = text("", 13f, Color.GRAY).apply { setPadding(0, dp(6), 0, dp(6)) }
    box.addView(info)
    val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val more = button(str(R.string.load_more)) {}
    box.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.5).toInt()))
    box.addView(more, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
    val dlg = AlertDialog.Builder(this).setView(box).setNegativeButton(str(R.string.close), null).create()

    // Lädt Seiten nach, bis mindestens 20 passende Einträge dazugekommen sind (der Filter wirft viel weg,
    // z. B. virtuelle Fahrten), höchstens 8 Seiten je Antippen.
    fun load(want: Int = 20, budget: Int = 8) {
        val g = ++gen
        more.visibility = View.GONE
        info.text = str(R.string.loading_from, st.label)
        st.browse(routes, page) { items, hasMore, err ->
            if (g != gen || !dlg.isShowing) return@browse
            if (err != null) { info.text = str(R.string.error_x, err); more.visibility = View.VISIBLE; return@browse }
            val done = prefs.imported(st.id)
            for (i in items) list.addView(stravaRow(i, (if (i.route) "r" else "a") + i.id in done) { stravaFetch(st, i) })
            if (hasMore) page++
            if (hasMore && items.size < want && budget > 1) { load(want - items.size, budget - 1); return@browse }
            more.visibility = if (hasMore) View.VISIBLE else View.GONE
            info.text = when {
                list.childCount == 0 && hasMore -> str(R.string.nothing_on_page)
                list.childCount == 0 -> if (routes) str(R.string.no_bike_routes) + (if (!st.seesPrivateRoutes) str(R.string.private_routes_reconnect) else "")
                    else str(R.string.no_gps_rides)
                routes -> str(R.string.tap_take_route) + (if (!st.seesPrivateRoutes) str(R.string.private_routes_reconnect_short) else "")
                else -> str(R.string.tap_take_ride)
            }
        }
    }
    fun select(r: Boolean) {
        routes = r; page = 1; list.removeAllViews()
        for ((t, on) in listOf(tabA to !r, tabR to r)) {
            t.background = if (on) round(ACCENT_BG, 10) else null
            t.setTextColor(if (on) ACCENT else Color.rgb(210, 210, 215))
            t.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        load()
    }
    tabA.setOnClickListener { if (routes) select(false) }
    tabR.setOnClickListener { if (!routes) select(true) }
    more.setOnClickListener { load() }
    dlg.show()
    select(false)
}

internal fun MainActivity.stravaRow(it: Strava.Item, imported: Boolean, onClick: () -> Unit): View {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = round(CARD, 10); setPadding(dp(12), dp(8), dp(12), dp(8))
        isClickable = true; setOnClickListener { onClick() }
    }
    row.addView(oneLine(text(it.name.ifBlank { str(R.string.unnamed) }, 15f, bold = true)))
    val facts = listOfNotNull(it.date.ifBlank { null }, str(R.string.km_1, it.meters / 1000),
        str(R.string.ascent_m, it.climb), if (imported) str(R.string.already_imported) else null).joinToString("  ·  ")
    row.addView(text(facts, 13f, if (imported) Color.rgb(90, 200, 110) else Color.LTGRAY))
    return LinearLayout(this).apply { setPadding(0, 0, 0, dp(6)); addView(row, LinearLayout.LayoutParams(-1, -2)) }
}

/** Namen bestätigen (Strava-Namen sind oft nur „Fahrt am Morgen“), dann GPX holen und wie eine Datei ablegen. */
internal fun MainActivity.stravaFetch(st: Strava, item: Strava.Item) {
    val suggest = item.name.ifBlank { "${st.label} ${item.id}" }.let { n ->
        if (!item.route && Regex("^(\\S*fahrt am \\S+|(Morning|Lunch|Afternoon|Evening|Night) Ride)$", RegexOption.IGNORE_CASE).matches(n) && item.date.isNotBlank()) "$n ${item.date}" else n
    }
    val edit = EditText(this).apply { setText(suggest); setSelectAllOnFocus(true); isSingleLine = true; setTextColor(Color.WHITE) }
    val wrap = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(edit) }
    AlertDialog.Builder(this).setTitle(str(R.string.import_route_as)).setView(wrap)
        .setPositiveButton(str(R.string.take_over)) { _, _ ->
            val title = edit.text.toString().trim().ifBlank { suggest }
            val target = File(Hub.routesDir, title.replace(Regex("[\\\\/:*?\"<>|]"), "-").replace(' ', '_') + ".gpx")
            val go = {
                toast(str(R.string.fetching_from, title, st.label))
                st.gpx(item, title) { data, err ->
                    if (data == null) { toast("${st.label}: $err"); return@gpx }
                    worker.execute {
                        try {
                            target.writeBytes(data)
                            prefs.setRouteMeta(target.name, null)
                            Route.load(target)
                            prefs.addImported(st.id, (if (item.route) "r" else "a") + item.id)
                            toast(str(R.string.route_imported, title))
                        } catch (e: Exception) { target.delete(); toast(str(R.string.x_unreadable, title, e.message.orEmpty())) }
                        main.post { refreshRoutes() }
                    }
                }
            }
            if (!target.exists()) go()
            else AlertDialog.Builder(this).setMessage(str(R.string.exists_replace_q, Route.displayName(target.name)))
                .setPositiveButton(str(R.string.replace)) { _, _ -> go() }.setNegativeButton(str(R.string.cancel), null).show()
        }
        .setNegativeButton(str(R.string.cancel), null).show()
}

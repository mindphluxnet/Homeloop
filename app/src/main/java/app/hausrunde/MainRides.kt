package app.hausrunde

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import app.hausrunde.MainActivity.Companion.CARD
import java.util.Locale

// Reiter „Fahrten“

internal fun MainActivity.ridesPage(): View {
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(14), dp(18), dp(18)) }
    val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    bar.addView(text(str(R.string.tab_rides), 22f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
    ridesUploadBtn = button(str(R.string.upload_now)) { for (st in Hub.services) st.uploadPendingNow() }
    bar.addView(ridesUploadBtn)
    col.addView(bar)
    ridesInfo = text("", 13f, Color.GRAY).apply { setPadding(0, 0, 0, dp(10)) }
    col.addView(ridesInfo)
    rideList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    col.addView(rideList)
    return ScrollView(this).apply { addView(col) }
}

internal fun MainActivity.refreshRides() {
    if (!ridesBuilt) return
    val all = Hub.rides.list()
    // Strava immer, Rydr nur, wenn eingerichtet
    ridesInfo.text = Hub.services.filter { it.id == Strava.STRAVA || it.configured }.joinToString(" · ") { st ->
        when {
            !st.configured -> str(R.string.svc_not_configured, st.label)
            !st.connected -> str(R.string.svc_not_connected, st.label)
            st.needsReauth -> str(R.string.svc_reauth, st.label)
            else -> st.athlete.takeIf { it.isNotBlank() }?.let { str(R.string.svc_connected_as, st.label, it) } ?: str(R.string.svc_connected, st.label)
        }
    } + "\n" + str(R.string.rides_hint)
    ridesUploadBtn.visibility = if (Hub.services.any { st -> st.connected && !st.busy && all.any { it.status(st.id) == Rides.PENDING } }) View.VISIBLE else View.GONE
    rideList.removeAllViews()
    if (all.isEmpty()) rideList.addView(text(str(R.string.no_rides), 14f, Color.GRAY))
    for (r in all) rideList.addView(rideCard(r))
}

internal fun MainActivity.rideCard(r: Rides.Ride): View {
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = round(CARD, 12); setPadding(dp(14), dp(10), dp(14), dp(10))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
    }
    val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val date = java.text.SimpleDateFormat(str(R.string.date_time_short), Locale.getDefault()).format(java.util.Date(r.start))
    // Kopfzeile: Titel links, Datum rechts
    val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
    head.addView(oneLine(text(r.title + if (r.meta.optBoolean("demo")) "  (Demo)" else "", 16f, bold = true)),
        LinearLayout.LayoutParams(0, -2, 1f))
    head.addView(oneLine(text(date, 13f, Color.GRAY)), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(12) })
    left.addView(head)
    // Zeile 1: Strecke, Zeile 2: Leistung/Puls/Kalorien
    val t = r.time.toLong()
    val route = listOf(str(R.string.km_1, r.distance / 1000),
        String.format(Locale.GERMANY, "%d:%02d:%02d h", t / 3600, t / 60 % 60, t % 60),
        str(R.string.ascent_m, r.ascent))
    val body = ArrayList<String>()
    if (r.avgPower > 0) body.add(str(R.string.avg_w, r.avgPower))
    if (r.avgHr > 0) body.add(str(R.string.avg_bpm, r.avgHr))
    r.meta.optInt("kcal").takeIf { it > 0 }?.let { body.add("$it kcal") }
    left.addView(oneLine(text(route.joinToString("  ·  "), 14f, Color.LTGRAY)).apply { setPadding(0, dp(3), 0, 0) })
    if (body.isNotEmpty()) left.addView(oneLine(text(body.joinToString("  ·  "), 14f, Color.LTGRAY)))
    r.meta.optString("weather").takeIf { it.isNotEmpty() }?.let { left.addView(oneLine(text(it, 12f, Color.GRAY))) }
    val shown = Hub.services.filter { it.configured || r.status(it.id) != Rides.LOCAL }
    val multi = shown.size > 1
    for (st in shown) r.error(st.id)?.let {
        left.addView(text(if (multi) "${st.label}: $it" else it, 12f, Color.rgb(230, 120, 100)).apply { maxLines = 3 })
    }
    card.addView(left, LinearLayout.LayoutParams(0, -2, 1f))

    // ein Schild je Dienst; „nur lokal“, wenn die Fahrt nirgends ist und nirgends hin soll
    val chips = shown.map { st ->
        val on = str(R.string.on_service, st.label)
        val pre = if (multi) "${st.label}: " else ""
        when (r.status(st.id)) {
            Rides.UPLOADED -> if (!r.flag(st.id, "virtual")) str(R.string.chip_not_virtual, on) to Color.rgb(230, 180, 60)
                else (if (r.flag(st.id, "duplicate")) str(R.string.chip_duplicate, on) else on) to Color.rgb(90, 200, 110)
            Rides.PENDING -> pre + str(R.string.chip_pending) to Color.rgb(230, 180, 60)
            Rides.UPLOADING -> pre + str(R.string.chip_uploading) to Color.rgb(120, 190, 255)
            Rides.FAILED -> pre + str(R.string.chip_failed) to Color.rgb(220, 90, 80)
            else -> null
        }
    }.filterNotNull().ifEmpty { listOf(str(R.string.chip_local) to Color.GRAY) }
    val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
    for ((label, color) in chips) right.addView(oneLine(text(label, 13f, color, bold = true)).apply {
        background = round(Color.argb(40, Color.red(color), Color.green(color), Color.blue(color)), 8)
        setPadding(dp(10), dp(4), dp(10), dp(4))
    }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = if (right.childCount > 0) dp(4) else 0 })
    card.addView(right, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(10) })

    card.setOnClickListener { rideActions(r) }
    card.setOnLongClickListener { rideActions(r); true }
    return card
}

internal fun MainActivity.rideActions(r: Rides.Ride) {
    val actions = ArrayList<Pair<String, () -> Unit>>()
    if (Workouts.hasChart(r)) actions.add(str(R.string.workout_chart) to { showWorkoutChart(r) })
    for (st in Hub.services) {
        val status = r.status(st.id)
        r.activityId(st.id)?.let { id -> actions.add(str(R.string.view_on, st.label) to { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(st.activityUrl(id)))) }) }
        if (status != Rides.UPLOADING && status != Rides.PENDING && st.configured)
            actions.add(str(if (status == Rides.UPLOADED) R.string.upload_again_to else R.string.upload_to, st.label) to { st.queue(r.name) })
        if (status == Rides.PENDING) actions.add(str(R.string.dont_upload_to, st.label) to {
            Hub.rides.update(r.name) { it.put(Rides.key(st.id, "status"), Rides.LOCAL) }; refreshRides(); refreshServices()
        })
    }
    actions.add(str(R.string.remove_from_list) to {
        AlertDialog.Builder(this).setMessage(str(R.string.remove_ride_q, r.title))
            .setPositiveButton(str(R.string.delete)) { _, _ -> Hub.rides.delete(r.name); refreshRides(); refreshServices() }
            .setNegativeButton(str(R.string.cancel), null).show()
    })
    AlertDialog.Builder(this).setTitle(r.title)
        .setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() }
        .setNegativeButton(str(R.string.cancel), null).show()
}

package app.hausrunde

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.text.InputType
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import app.hausrunde.MainActivity.Companion.CARD

// Reiter „Einstellungen“

internal fun MainActivity.settingsPage(): View {
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(14), dp(18), dp(18)) }
    col.addView(text(str(R.string.settings), 22f, bold = true).apply { setPadding(0, 0, 0, dp(12)) })
    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val a = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(CARD, 12); setPadding(dp(16), dp(10), dp(16), dp(10)) }
    val b = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(CARD, 12); setPadding(dp(16), dp(10), dp(16), dp(10)) }
    a.addView(sub(str(R.string.rider_bike)))
    a.addView(numberRow(str(R.string.rider_weight), prefs.riderKg.toString(), true) { it.toFloatOrNull()?.let { v -> prefs.riderKg = v } })
    a.addView(numberRow(str(R.string.bike_weight), prefs.bikeKg.toString(), true) { it.toFloatOrNull()?.let { v -> prefs.bikeKg = v } })
    a.addView(numberRow(str(R.string.chainring_teeth), prefs.chainring.toString(), false) { it.toIntOrNull()?.let { v -> if (v > 0) prefs.chainring = v } })
    a.addView(numberRow(str(R.string.cog_teeth), prefs.cog.toString(), false) { it.toIntOrNull()?.let { v -> if (v > 0) prefs.cog = v } })
    b.addView(sub(str(R.string.feel_controls)))
    b.addView(numberRow(str(R.string.difficulty_pct), prefs.difficulty.toString(), false) { it.toIntOrNull()?.let { v -> prefs.difficulty = v.coerceIn(0, 100) } })
    b.addView(CheckBox(this).apply {
        text = str(R.string.swap_buttons); setTextColor(Color.WHITE); textSize = 16f
        isChecked = prefs.swapButtons
        setOnCheckedChangeListener { _, c -> prefs.swapButtons = c }
    })
    b.addView(text(str(R.string.swap_buttons_hint), 13f, Color.GRAY))
    b.addView(CheckBox(this).apply {
        text = str(R.string.stops); setTextColor(Color.WHITE); textSize = 16f
        isChecked = prefs.stops
        setOnCheckedChangeListener { _, c -> prefs.stops = c }
    })
    b.addView(text(str(R.string.stops_hint), 13f, Color.GRAY))
    b.addView(CheckBox(this).apply {
        text = str(R.string.branches); setTextColor(Color.WHITE); textSize = 16f
        isChecked = prefs.branches
        setOnCheckedChangeListener { _, c -> prefs.branches = c }
    })
    b.addView(text(str(R.string.branches_hint), 13f, Color.GRAY))
    row.addView(a, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
    row.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
    col.addView(row)
    col.addView(weatherCard(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
    col.addView(reliefCard(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
    for (st in Hub.services) col.addView(serviceCard(st), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
    col.addView(mapCard(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
    return ScrollView(this).apply { addView(col) }
}

internal fun MainActivity.weatherCard(): View {
    val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(CARD, 12); setPadding(dp(16), dp(10), dp(16), dp(10)) }
    c.addView(sub(str(R.string.weather)))
    c.addView(android.widget.RadioGroup(this).apply {
        orientation = LinearLayout.HORIZONTAL
        for ((i, l) in listOf(str(R.string.weather_real), str(R.string.weather_simulated), str(R.string.weather_calm)).withIndex()) addView(android.widget.RadioButton(this@weatherCard).apply {
            id = 100 + i; text = l; setTextColor(Color.WHITE); textSize = 16f; isSingleLine = true
        }, android.widget.RadioGroup.LayoutParams(-2, -2).apply { rightMargin = dp(24) })
        check(100 + prefs.weatherMode)
        setOnCheckedChangeListener { _, id -> prefs.weatherMode = id - 100 }
    })
    c.addView(text(str(R.string.weather_hint), 13f, Color.GRAY))
    return c
}

internal fun MainActivity.mapCard(): View {
    val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(CARD, 12); setPadding(dp(16), dp(10), dp(16), dp(10)) }
    c.addView(sub(str(R.string.map_data)))
    c.addView(textRow(str(R.string.own_server), prefs.overpassUrl, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI) { prefs.overpassUrl = it.trim() })
    c.addView(text(str(R.string.own_server_hint), 13f, Color.GRAY))
    return c
}

internal fun MainActivity.reliefCard(): View {
    val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(CARD, 12); setPadding(dp(16), dp(10), dp(16), dp(10)) }
    c.addView(sub(str(R.string.relief)))
    val steps = listOf(1f, 1.5f, 2f, 2.5f)
    c.addView(android.widget.RadioGroup(this).apply {
        orientation = LinearLayout.HORIZONTAL
        for ((i, l) in listOf(str(R.string.weather_real), "1.5×", "2×", "2.5×").withIndex()) addView(android.widget.RadioButton(this@reliefCard).apply {
            id = 200 + i; text = l; setTextColor(Color.WHITE); textSize = 16f; isSingleLine = true
        }, android.widget.RadioGroup.LayoutParams(-2, -2).apply { rightMargin = dp(24) })
        check(200 + steps.indices.minBy { kotlin.math.abs(steps[it] - prefs.relief) })
        setOnCheckedChangeListener { _, id -> prefs.relief = steps[id - 200] }
    })
    c.addView(text(str(R.string.relief_hint), 13f, Color.GRAY))
    return c
}

/** Karte für Strava oder Rydr: Zugangsdaten links, Status und Knöpfe rechts. */
internal fun MainActivity.serviceCard(st: Strava): View {
    val acct = prefs.Account(st.id)
    val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(CARD, 12); setPadding(dp(16), dp(10), dp(16), dp(12)) }
    c.addView(sub(st.label))
    c.addView(text(str(if (st.id == Strava.STRAVA) R.string.strava_hint else R.string.rydr_hint),
        13f, Color.GRAY).apply { setPadding(0, 0, 0, dp(6)) })
    val cols = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    if (st.id == Strava.RYDR) left.addView(textRow(str(R.string.address), prefs.rydrUrl, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI) { prefs.rydrUrl = it.trim(); refreshServices() })
    left.addView(textRow(str(R.string.client_id), acct.clientId, InputType.TYPE_CLASS_NUMBER) { acct.clientId = it.trim(); refreshServices() })
    left.addView(textRow(str(R.string.client_secret), acct.secret, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD) { acct.secret = it.trim(); refreshServices() })
    cols.addView(left, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(16) })
    val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val status = text("", 15f)
    right.addView(status)
    right.addView(CheckBox(this).apply {
        text = str(R.string.auto_upload); setTextColor(Color.WHITE); textSize = 15f
        isChecked = acct.auto
        setOnCheckedChangeListener { _, v -> acct.auto = v }
    })
    val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val connect = button(str(R.string.connect)) {
        if (st.connected && !st.needsReauth) AlertDialog.Builder(this).setMessage(str(R.string.disconnect_q, st.label))
            .setPositiveButton(str(R.string.disconnect)) { _, _ -> st.disconnect() }.setNegativeButton(str(R.string.cancel), null).show()
        else startActivity(Intent(Intent.ACTION_VIEW, st.authorizeUri()))
    }
    btns.addView(connect)
    val upload = button(str(R.string.upload_now)) { st.uploadPendingNow() }
    btns.addView(upload, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
    right.addView(btns)
    cols.addView(right, LinearLayout.LayoutParams(0, -2, 1f))
    c.addView(cols)
    serviceViews[st.id] = Triple(status, connect, upload)
    return c
}

internal fun MainActivity.refreshServices() {
    for (st in Hub.services) {
        val (status, connect, upload) = serviceViews[st.id] ?: continue
        val n = st.pending()
        status.text = when {
            !st.configured -> str(R.string.not_configured)
            !st.connected -> str(R.string.not_connected)
            st.needsReauth -> str(R.string.needs_reauth)
            else -> st.athlete.takeIf { it.isNotBlank() }?.let { str(R.string.connected_as, it) } ?: str(R.string.connected)
        } + when {
            st.busy -> str(R.string.uploading_suffix)
            n > 0 -> str(R.string.rides_waiting, n)
            else -> ""
        }
        connect.text = when { st.needsReauth -> str(R.string.reconnect); st.connected -> str(R.string.disconnect); else -> str(R.string.connect) }
        connect.isEnabled = st.configured || st.connected
        upload.visibility = if (st.connected && n > 0 && !st.busy) View.VISIBLE else View.GONE
    }
}

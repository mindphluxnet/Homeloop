package app.hausrunde

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.hausrunde.MainActivity.Companion.CARD
import app.hausrunde.MainActivity.Companion.REQ_PERM
import app.hausrunde.ble.Ble

// Reiter „Geräte“

internal fun MainActivity.devicesPage(): View {
    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(18), dp(14), dp(18), dp(18)) }
    val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    bar.addView(text(str(R.string.tab_devices), 22f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
    scanBtn = button(str(R.string.scan)) { if (ble.scanning) ble.stopScan() else ble.startScan(); refreshDevices() }
    bar.addView(scanBtn)
    left.addView(bar)
    left.addView(text(str(R.string.devices_hint), 13f, Color.GRAY).apply { setPadding(0, 0, 0, dp(10)) })
    devList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    left.addView(devList)
    row.addView(ScrollView(this).apply { addView(left) }, LinearLayout.LayoutParams(0, -1, 1.1f))

    val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), 0, 0, 0) }
    right.addView(text(str(R.string.log), 22f, bold = true).apply { setPadding(0, dp(6), 0, dp(10)) })
    logView = TextView(this).apply {
        typeface = Typeface.MONOSPACE; textSize = 11f; setTextColor(Color.LTGRAY)
        background = round(CARD, 10); setPadding(dp(10), dp(8), dp(10), dp(8))
    }
    right.addView(ScrollView(this).apply { addView(logView) }, LinearLayout.LayoutParams(-1, -1))
    row.addView(right, LinearLayout.LayoutParams(0, -1, 1f))
    return row
}

// ---------------- Bluetooth ----------------

internal fun MainActivity.requestBt() {
    val perms = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    if (perms.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) ble.start()
    else requestPermissions(perms, REQ_PERM)
}

internal fun MainActivity.statusColor(s: String) = when (s) {
    str(R.string.status_connected) -> Color.rgb(90, 200, 110)
    str(R.string.status_disconnected) -> Color.rgb(200, 80, 70)
    else -> Color.rgb(230, 180, 60)
}

internal fun MainActivity.refreshDevices() {
    scanBtn.text = str(if (ble.scanning) R.string.stop_scan else R.string.scan)
    devList.removeAllViews()
    val known = HashSet<String>()
    for (role in Ble.ROLES) for (a in ble.remembered(role)) {
        known.add(a)
        val st = ble.status(a)
        val bat = ble.battery(a)
        val line = if (bat == null) st else str(R.string.battery, st, bat) + if (bat <= 20) str(R.string.battery_low) else ""
        val card = deviceCard(Ble.roleLabel(role), ble.nameOf(a), line, statusColor(st))
        card.setOnLongClickListener {
            AlertDialog.Builder(this).setMessage(str(R.string.forget_q, ble.nameOf(a)))
                .setPositiveButton(str(R.string.forget)) { _, _ -> ble.forget(a) }.setNegativeButton(str(R.string.cancel), null).show()
            true
        }
        devList.addView(card)
    }
    if (known.isEmpty()) devList.addView(text(str(R.string.no_devices), 14f, Color.GRAY))
    val others = ble.found.values.filter { it.address !in known }.sortedByDescending { it.rssi }
    if (others.isNotEmpty()) devList.addView(sub(str(R.string.found)).apply { setPadding(0, dp(14), 0, dp(6)) })
    for (f in others) {
        val card = deviceCard(Ble.roleLabel(f.role), f.name, str(R.string.tap_to_remember, f.rssi), Color.rgb(120, 190, 255))
        card.setOnClickListener { ble.remember(f) }
        devList.addView(card)
    }
}

internal fun MainActivity.deviceCard(role: String, name: String, status: String, color: Int): View {
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = round(CARD, 12); setPadding(dp(14), dp(10), dp(14), dp(10))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
    }
    card.addView(View(this).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
    }, LinearLayout.LayoutParams(dp(12), dp(12)).apply { rightMargin = dp(12) })
    val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    t.addView(text("$role · $name", 16f))
    t.addView(text(status, 13f, Color.LTGRAY))
    card.addView(t)
    return card
}

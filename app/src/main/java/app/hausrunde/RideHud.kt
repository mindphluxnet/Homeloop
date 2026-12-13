package app.hausrunde

import android.graphics.Color
import android.view.View
import app.hausrunde.route.Route
import app.hausrunde.sim.Weather
import java.util.Locale
import kotlin.concurrent.thread

// Fahrt: Anzeige auffrischen und Pause

internal fun RideActivity.updateHud() {
    val s = sim ?: return
    val gv = if (Hub.ble.clickConnected()) View.GONE else View.VISIBLE
    if (gearBtns.visibility != gv) gearBtns.visibility = gv
    tiles["p"]?.text = s.power.toInt().toString()
    tiles["c"]?.text = s.cadence.toInt().toString()
    tiles["hr"]?.text = if (s.heartRate > 0) s.heartRate.toInt().toString() else "–"
    tiles["v"]?.text = String.format(Locale.getDefault(), "%.1f", s.speed * 3.6)
    tiles["g"]?.text = String.format(Locale.getDefault(), "%.1f", s.grade * 100)
    tiles["gear"]?.text = (s.gear + 1).toString()
    tiles["kcal"]?.text = s.kcal.toInt().toString()
    tiles["wind"]?.text = (s.wind * 3.6).toInt().toString()
    windArrow?.set(s.windRel.toFloat(), s.headwind)
    val t = s.rideTime.toLong()
    val pos = s.route.at(s.distance)
    val trainer = when {
        s.demo -> str(R.string.demo)
        !Hub.ble.trainerConnected() -> str(R.string.trainer_disconnected)
        !Hub.ble.trainerControllable() -> str(R.string.trainer_no_control)
        Hub.ble.gradeResult > 1 -> str(R.string.trainer_rejects, Hub.ble.gradeResult)
        else -> String.format(Locale.getDefault(), "%.1f %%", s.trainerGrade * 100)
    }
    val w = s.weather
    val weather = if (w === Weather.CALM) "–" else String.format(Locale.getDefault(), "%.0f °C %s", w.tempC, w.description)
    tiles["dist"]?.text = String.format(Locale.getDefault(), "%.2f / %.1f", s.total / 1000, s.route.length / 1000)
    tiles["time"]?.text = String.format(Locale.getDefault(), "%d:%02d:%02d", t / 3600, t / 60 % 60, t % 60)
    tiles["alt"]?.text = String.format(Locale.getDefault(), "%.0f", pos.y)
    tiles["weather"]?.text = weather
    tiles["trainer"]?.text = trainer
    val note = if (s.paused) str(R.string.pause_caps) else s.stopText
    info.text = note
    info.visibility = if (note.isEmpty()) View.GONE else View.VISIBLE
    profile?.distance = s.distance
    updateFork()
    streets?.let { st ->
        val cur = st[(s.distance / Route.STEP).toInt().coerceIn(0, st.size - 1)]
        tiles["street"]?.text = cur?.name ?: "–"
        // Radroute statt „Straße“ als Beschriftung, die Farbe zeigt es an
        streetLabel?.text = cur?.routes ?: str(R.string.hud_street)
        streetLabel?.setTextColor(if (cur?.routes != null) Color.rgb(140, 210, 255) else Color.LTGRAY)
    }
    places?.let { pl ->
        val name = pl[(s.distance / Route.STEP).toInt().coerceIn(0, pl.size - 1)]
        if (name != lastPlace) {
            lastPlace = name
            if (name != null) sign?.let { v ->
                v.text = name
                v.animate().cancel()
                v.animate().alpha(1f).setStartDelay(0).setDuration(600).withEndAction {
                    v.animate().alpha(0f).setStartDelay(5000).setDuration(1200).start()
                }.start()
            }
        }
    }
}

internal fun RideActivity.togglePause() {
    val s = sim ?: return
    s.paused = !s.paused
    pauseBtn.text = str(if (s.paused) R.string.resume else R.string.pause)
    if (s.paused && s.demo) renderer.world?.probe?.let { pr -> thread(name = "diagnose") { heightReport(pr, renderer.route, s.distance) } }
    updateHud()
}

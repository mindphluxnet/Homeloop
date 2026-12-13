package app.hausrunde

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.opengl.GLSurfaceView
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.hausrunde.geo.Features
import app.hausrunde.render.RideView
import app.hausrunde.render.WorldRenderer
import app.hausrunde.route.Route
import app.hausrunde.sim.Recorder
import app.hausrunde.sim.Sim
import app.hausrunde.sim.Weather
import app.hausrunde.ui.ProfileView

// Fahrt: Simulation, 3D-Ansicht und HUD aufbauen

internal fun RideActivity.setupRide(route: Route, shown: Route, demo: Boolean, places: Array<String?>?, weather: Weather, stops: List<Features.OnRoute>) {
    this.places = places
    val s = Sim(route, Hub.ble, Hub.prefs, demo, weather)
    s.stops = stops
    // im Ort weniger Wind (Häuser, Hecken)
    s.shelter = { i -> val pl = this.places; if (pl != null && pl[i.coerceIn(0, pl.size - 1)] != null) 0.7 else 1.0 }
    sim = s
    rec = Recorder(s)
    Hub.ble.onShift = { d -> s.shift(d); updateHud() }
    Hub.ble.onTurn = { d -> main.post { turn(d) } }

    val root = FrameLayout(this)
    renderer = WorldRenderer(shown.laned(), object : RideView {
        override val distance get() = s.distance
        override val speed get() = s.speed
        // ohne Trittfrequenzsensor aus Tempo und Gang schätzen, damit die Beine sich bewegen; mit Sensor gilt nur dessen Wert
        // vor und an Ampel/Stoppschild, in der Pause und im Stand wird nicht getreten, auch wenn am Trainer weiter gekurbelt wird
        override val cadence get() = when {
            s.paused || s.stopping || s.speed < 0.3 -> 0.0
            s.cadenceMeasured || s.cadence > 5 || s.power < 5 -> s.cadence
            else -> s.speed / (s.gearRatio * Sim.WHEEL) * 60.0
        }
        override val power get() = s.power
        override val windX get() = s.windX
        override val windZ get() = s.windZ
        override val cloud get() = s.weather.cloud
        override val signalAt get() = s.signalAt
        override val signalState get() = s.signalState
    })
    // Testhilfe: files/demo_time enthält eine feste Ortszeit in Stunden (z. B. 19.5) für den Sonnenstand
    testFile("demo_time")?.readText()?.trim()?.toDoubleOrNull()?.let { renderer.hourOverride = it }
    // Testhilfe: files/demo_cam „zurück höhe voraus“ in m (Blick von oben auf die Strecke)
    testFile("demo_cam")?.readText()?.trim()?.split(' ')?.mapNotNull { it.toFloatOrNull() }
        ?.takeIf { it.size == 3 }?.let { renderer.camOverride = it.toFloatArray() }
    glView = GLSurfaceView(this).apply {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(MsaaChooser())
        preserveEGLContextOnPause = true
        setRenderer(renderer)
    }
    // 3D mit 80 % der Auflösung rendern (spart GPU, HUD bleibt scharf)
    val dm = resources.displayMetrics
    val big = maxOf(dm.widthPixels, dm.heightPixels); val small = minOf(dm.widthPixels, dm.heightPixels)
    glView!!.holder.setFixedSize((big * 0.8f).toInt(), (small * 0.8f).toInt())
    root.addView(glView)

    val hud = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(8), dp(8), 0) }
    for ((key, label) in listOf("p" to str(R.string.hud_watts), "c" to str(R.string.hud_rpm), "hr" to str(R.string.hud_hr), "v" to "km/h", "g" to str(R.string.hud_grade), "wind" to str(R.string.hud_wind), "kcal" to "kcal", "gear" to str(R.string.hud_gear))) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(Color.argb(140, 0, 0, 0)); cornerRadius = dp(8).toFloat() }
            setPadding(dp(4), dp(2), dp(4), dp(4))
        }
        val value = TextView(this).apply { textSize = 30f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; text = "–" }
        if (key == "wind") {
            // Pfeil (wohin der Wind weht, oben = Fahrtrichtung) neben der Zahl
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            windArrow = WindArrow(this)
            line.addView(windArrow, LinearLayout.LayoutParams(dp(26), dp(26)).apply { rightMargin = dp(4) })
            line.addView(value)
            box.addView(line)
        } else box.addView(value)
        box.addView(TextView(this).apply { textSize = 12f; setTextColor(Color.LTGRAY); text = label; gravity = Gravity.CENTER })
        tiles[key] = value
        row.addView(box, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
    }
    hud.addView(row)
    // Zweite Zeile: kleinere Karten mit fester Breite, damit nichts springt, wenn sich Texte ändern
    val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(6), dp(8), 0) }
    for ((key, label, weight) in listOf(Triple("dist", str(R.string.hud_dist), 1.3f), Triple("time", str(R.string.hud_time), 1f), Triple("alt", str(R.string.hud_alt), 0.8f),
            Triple("street", str(R.string.hud_street), 2.6f), Triple("weather", str(R.string.weather), 1.6f), Triple("trainer", str(R.string.role_trainer), 1.4f))) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(Color.argb(140, 0, 0, 0)); cornerRadius = dp(6).toFloat() }
            setPadding(dp(4), dp(1), dp(4), dp(2))
        }
        val value = TextView(this).apply {
            textSize = 16f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; text = "–"
            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; fontFeatureSettings = "tnum"
        }
        box.addView(value, LinearLayout.LayoutParams(-1, -2))
        val lab = TextView(this).apply {
            textSize = 10f; setTextColor(Color.LTGRAY); text = label; gravity = Gravity.CENTER
            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        box.addView(lab, LinearLayout.LayoutParams(-1, -2))
        if (key == "street") streetLabel = lab
        tiles[key] = value
        row2.addView(box, LinearLayout.LayoutParams(0, -2, weight).apply { setMargins(dp(3), 0, dp(3), 0) })
    }
    hud.addView(row2)
    // Hinweise (Pause, Ampel, Stoppschild) nur bei Bedarf
    info = TextView(this).apply {
        textSize = 17f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD; setShadowLayer(4f, 0f, 0f, Color.BLACK)
        setPadding(dp(14), dp(4), dp(14), 0); visibility = View.GONE
    }
    hud.addView(info)
    root.addView(hud, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

    // Ortsschild beim Wechsel in einen anderen Ort
    sign = TextView(this).apply {
        textSize = 22f; setTextColor(Color.BLACK); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            setColor(Color.rgb(250, 200, 20)); cornerRadius = dp(8).toFloat(); setStroke(dp(3), Color.BLACK)
        }
        setPadding(dp(18), dp(6), dp(18), dp(8)); alpha = 0f
    }
    hud.addView(sign, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10); leftMargin = dp(14) })

    // Hinweis auf eine Gabelung (Seite des Abzweigs); Antippen = abbiegen bzw. abwählen
    forkBox = TextView(this).apply {
        textSize = 18f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply { setColor(Color.argb(200, 20, 70, 140)); cornerRadius = dp(10).toFloat(); setStroke(dp(2), Color.WHITE) }
        setPadding(dp(16), dp(10), dp(16), dp(12)); visibility = View.GONE
        setOnClickListener { turn(0) }
    }
    root.addView(forkBox, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.START).apply { leftMargin = dp(16); rightMargin = dp(16) })

    profile = ProfileView(this, route)
    root.addView(profile, FrameLayout.LayoutParams(-1, dp(64), Gravity.BOTTOM))

    // Pause / Ende
    val ctl = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    pauseBtn = Button(this).apply { text = str(R.string.pause); setOnClickListener { togglePause() } }
    ctl.addView(pauseBtn)
    ctl.addView(Button(this).apply { text = str(R.string.end); setOnClickListener { askEnd() } })
    root.addView(ctl, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { bottomMargin = dp(70); rightMargin = dp(10) })

    // Schalten ohne Click (Batterie leer, nicht gekoppelt): große Knöpfe links unten, gegenüber Pause/Ende;
    // nebeneinander, damit sie nicht in die Abzweig-Auswahl links in der Mitte ragen
    gearBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
    for ((label, d) in listOf("−" to -1, "+" to 1)) gearBtns.addView(Button(this).apply {
        text = label; textSize = 28f; typeface = Typeface.DEFAULT_BOLD
        setOnClickListener { sim?.shift(d); updateHud() }
    }, LinearLayout.LayoutParams(dp(76), dp(68)).apply { if (d > 0) leftMargin = dp(8) })
    root.addView(gearBtns, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { bottomMargin = dp(70); leftMargin = dp(10) })

    (status.parent as? android.view.ViewGroup)?.removeView(status)
    root.addView(status, FrameLayout.LayoutParams(-1, -1))
    setContentView(root)
    if (demo) {
        Hub.ble.log("Demo-Modus")
        // Testhilfe: demo_start enthält die Startstelle (m, „km 7,6“ oder „lat, lon“)
        testFile("demo_start")?.readText()?.trim()?.let { t -> jumpTarget(t)?.let { s.startAt(it) } }
        // an eine Stelle springen: langes Tippen aufs Höhenprofil oder auf die Streckenanzeige
        profile?.onJump = { jumpTo(it) }
        (tiles["dist"]?.parent as? View)?.setOnLongClickListener { askJump(); true }
    }
}

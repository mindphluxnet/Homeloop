package app.hausrunde

import app.hausrunde.geo.gpx
import app.hausrunde.geo.sideWays
import app.hausrunde.geo.toRoute
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.hausrunde.geo.Features
import app.hausrunde.geo.Geo
import app.hausrunde.geo.GeoData
import app.hausrunde.geo.Match
import app.hausrunde.geo.RoadGraph
import app.hausrunde.geo.RoadHeights
import app.hausrunde.geo.Snap
import app.hausrunde.geo.Way
import app.hausrunde.render.Arena
import app.hausrunde.render.World
import app.hausrunde.render.WorldRenderer
import app.hausrunde.route.Branches
import app.hausrunde.route.Detours
import app.hausrunde.route.Route
import app.hausrunde.sim.Recorder
import app.hausrunde.sim.Sim
import app.hausrunde.sim.Weather
import app.hausrunde.ui.ProfileView
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

class RideActivity : Activity() {
    internal val main = Handler(Looper.getMainLooper())
    internal var sim: Sim? = null
    internal var rec: Recorder? = null
    internal var glView: GLSurfaceView? = null
    internal var profile: ProfileView? = null
    internal var places: Array<String?>? = null
    internal var lastPlace: String? = null
    /** Straße je Streckenpunkt (Name, Radrouten) */
    internal var streets: Array<Snap.Street?>? = null
    internal var streetLabel: TextView? = null
    internal var sign: TextView? = null
    internal lateinit var status: TextView
    internal lateinit var info: TextView
    internal lateinit var pauseBtn: Button
    /** Schaltknöpfe links, nur ohne verbundenen Click */
    internal lateinit var gearBtns: LinearLayout
    internal val tiles = HashMap<String, TextView>()
    internal var windArrow: WindArrow? = null
    internal var lastStep = 0L
    internal var lastHud = 0L
    internal var ending = false
    internal var finishShown = false

    // Abzweige
    internal var det: Detours? = null
    /** Weltgeometrie mit Darstellungshöhen (Quelle der gefahrenen Strecke für den Renderer) */
    internal var worldShown: Route? = null
    /** gefahrene Strecke als Ausschnitte aus [det] */
    internal var plan: List<IntRange> = emptyList()
    internal var mainStops: List<Features.OnRoute> = emptyList()
    internal var geo: GeoData? = null
    /** Straßennetz aus den Kartendaten (vorerst nur Diagnose) */
    internal var graph: RoadGraph? = null
    internal var forkBox: TextView? = null
    /** angebotene Gabelung (Hinweis sichtbar) */
    internal var offer: Detours.Fork? = null
    /** gewählter Abzweig, bis zur Gabelung (Streckenmeter [undoAt]) abwählbar: Plan davor */
    internal var undoPlan: List<IntRange>? = null
    internal var undoFork: Detours.Fork? = null
    internal var undoAt = 0.0
    /** ausgeschlagene Gabelungen (Gegenrichtung gedrückt) */
    internal val declined = HashSet<Detours.Fork>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Hub.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        status = TextView(this).apply {
            textSize = 22f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(40, 60, 90)); text = str(R.string.loading_route)
        }
        // Ladebildschirm: Status und – falls es hakt – „ohne Kartendaten weiter“
        val skip = Button(this).apply {
            text = str(R.string.skip_missing_map); visibility = android.view.View.GONE
            setOnClickListener { Geo.skip(); isEnabled = false; text = str(R.string.skipping) }
        }
        setContentView(FrameLayout(this).apply {
            addView(status, FrameLayout.LayoutParams(-1, -1))
            addView(skip, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(40) })
        })
        main.postDelayed({ skip.visibility = android.view.View.VISIBLE }, 10000)
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        val file = File(intent.getStringExtra("file")!!)
        val demo = intent.getBooleanExtra("demo", false)
        thread(name = "welt") {
            try {
                val raw = Route.load(file)
                // Wetter parallel zu den Kartendaten holen
                var weather: Weather = Weather.CALM
                val wt = thread(name = "wetter") { weather = loadWeather(raw) }
                val say: (String) -> Unit = { t -> main.post { status.text = t } }
                // Abzweige: Gabelungen mit den anderen Strecken (nur Geometrie)
                val branches = if (!Hub.prefs.branches) emptyList() else try {
                    say(str(R.string.searching_branches))
                    val origin = doubleArrayOf(raw.lat0, raw.lon0)
                    val others = (Hub.routesDir.listFiles() ?: emptyArray()).filter { it.isFile && it.canonicalPath != file.canonicalPath }
                        .parallelStream().map { f -> try { Route.load(f, origin) } catch (e: Exception) { null } }
                        .collect(java.util.stream.Collectors.toList()).filterNotNull()
                    Branches.find(raw, others) { Hub.ble.log(it) }
                } catch (e: Exception) { Hub.ble.log("Abzweige: $e"); emptyList() }
                // Kartendaten für Strecke und Abzweige zusammen
                val area = if (branches.isEmpty()) raw else
                    Route.slices(raw.name, listOf(raw to (0 until raw.n)) + branches.map { it.src to it.cFrom..it.cTo }, keepParts = true)
                // Karten- und Höhendaten (beim ersten Mal aus dem Netz, danach aus dem Zwischenspeicher)
                Geo.ownServer = Hub.prefs.overpassUrl
                val geo = try { Geo.load(area, filesDir, say) { Hub.ble.log(it) } } catch (e: Exception) {
                    Hub.ble.log("Kartendaten: ${e.message}"); null
                }
                main.post { (skip.parent as? android.view.ViewGroup)?.removeView(skip) }
                if (Geo.skipped) Hub.ble.log("Kartendaten übersprungen – fehlende werden beim nächsten Mal geladen")
                // Straßennetz (Knoten/Kanten) aus den unveränderten Kartenwegen
                val graph = geo?.ways?.takeIf { it.isNotEmpty() }?.let { ws ->
                    try {
                        val t = System.currentTimeMillis()
                        RoadGraph(ws).also { Hub.ble.log(it.summary() + " (${System.currentTimeMillis() - t} ms)") }
                    } catch (e: Exception) { Hub.ble.log("Straßennetz: $e"); null }
                }
                // Netz-Zuordnung: die Strecke liegt auf den OSM-Wegen, die sie befährt (Bericht + Prüfdatei)
                val match = if (graph == null) null else try {
                    say(str(R.string.matching_route))
                    Match.run(raw, graph).also { m ->
                        m.report.forEach { Hub.ble.log(it) }
                        val fn = raw.name.replace(Regex("[^\\p{L}\\p{N}]+"), "_") + "_match.gpx"
                        saveDownload(fn, "application/gpx+xml", Match.gpx(raw, graph, m))
                        Hub.ble.log("Prüfdatei: Download/Homeloop/$fn")
                    }
                } catch (e: Exception) { Hub.ble.log("Netz-Zuordnung: $e @ ${e.stackTrace.take(4).joinToString(" < ")}"); null }
                // Straßenhöhen für das ganze Netz (Strecke, Abzweige, Nebenstraßen aus derselben Rechnung)
                val heights = if (graph != null && geo?.dem != null) try {
                    say(str(R.string.computing_heights))
                    RoadHeights(graph, geo.dem, { x, z -> raw.toLatLon(x, z) }) { Hub.ble.log(it) }
                } catch (e: Exception) { Hub.ble.log("Straßenhöhen: $e"); null } else null
                var route = raw
                var ways = emptyList<Way>()
                // Strecke auf dem Netz: die Welt zeichnet alle Straßen aus dem Netz, Stücke ohne Weg als schmaler Weg.
                // Ohne Netz (keine Kartendaten): die Aufzeichnung, wie sie ist
                val onNet = graph != null && match != null
                if (graph != null && match != null) {
                    if (match.onNet < 0.5f) Hub.ble.log(String.format(Locale.GERMANY, "Strecke nur zu %.0f %% auf dem Netz", match.onNet * 100))
                    route = Match.toRoute(raw, graph, match, heights)
                }
                // Abzweige auf demselben Graphen wie die Strecke (mit allen Straßen, auch denen der Strecke)
                val branchLegs = ArrayList<List<Match.Leg>>()
                val usedLegs = ArrayList<Match.Leg>()
                val det = if (graph != null && match != null) {
                    Detours.build(route, raw, branches, { p ->
                        val m = Match.run(p, graph)
                        branchLegs.add(m.legs)
                        Hub.ble.log(m.report.first().substringBefore(", Pfad") + String.format(Locale.GERMANY, " (Abzweig, %d ms)", m.ms))
                        Match.toRoute(p, graph, m, heights)
                    }, { Hub.ble.log(it) }, { bi -> usedLegs.addAll(branchLegs[bi]) }, align = false)
                        // Nebenwege (ohne die befahrenen) nur noch für Abstände: Bäume, Hecken, Laternen
                        .also { ways = Snap.densify(Match.sideWays(graph, match.legs + usedLegs)) }
                } else Detours.build(route, raw, branches, { it }, { Hub.ble.log(it) }) // Aufzeichnungen: Höhen angleichen
                geo?.places?.let { pl ->
                    for (f in det.forks) {
                        val on = pl.along(route.slice(f.mFrom, f.mTo)).toSet()
                        f.via = pl.along(det.world.slice(f.from, f.to)).filterNotNull().filter { it !in on }
                            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
                    }
                }
                // Gleise und Bäche: nur Darstellung (die Strecke wird nicht auf sie gelegt)
                if (geo != null && (geo.rails.isNotEmpty() || geo.streams.isNotEmpty())) ways = ways + Snap.densify(geo.rails + geo.streams)
                val places = geo?.places?.along(route)
                streets = geo?.ways?.filter { !it.crossing }?.takeIf { it.isNotEmpty() }?.let { Snap.streets(route, it) }
                places?.let { pl ->
                    val sb = StringBuilder("Orte:")
                    for (i in pl.indices) if (pl[i] != null && (i == 0 || pl[i] != pl[i - 1]))
                        sb.append(String.format(Locale.GERMANY, " %s (%.1f km),", pl[i], i * Route.STEP / 1000))
                    Hub.ble.log(sb.toString().trimEnd(','))
                }
                wt.join()
                Hub.ble.log("Wetter: " + weather.summary())
                // Darstellung mit überhöhten Höhen (Steigungen sehen sonst flach aus), Physik mit den echten
                val relief = Hub.prefs.relief
                // gleiche Bezugshöhe für Welt und gefahrene Strecke, sonst passt die Überhöhung nicht zusammen
                val ref = det.world.minH
                val worldShown = det.world.exaggerated(relief, ref)
                val shown = route.exaggerated(relief, ref)
                val stops = geo?.features?.onRoute(route, geo.ways) ?: emptyList()
                if (stops.isNotEmpty()) Hub.ble.log("Auf der Strecke: ${stops.count { it.signal }} Ampeln, ${stops.count { !it.signal }} Stoppschilder (" +
                    stops.joinToString { String.format(Locale.GERMANY, "%s %.2f km", if (it.signal) "A" else "S", it.at / 1000) } + ")")
                main.post {
                    if (isDestroyed) return@post
                    this.det = det; this.worldShown = worldShown; this.geo = geo; this.graph = graph; mainStops = stops
                    plan = listOf(0 until det.mainN)
                    setupRide(route, shown, demo, places, weather, if (Hub.prefs.stops) stops else emptyList())
                }
                val world = World.build(worldShown, geo?.dem, ways, geo?.areas, geo?.buildings, geo?.features, stops, geo?.ways?.filter { it.lit } ?: emptyList(), relief,
                    geo?.rails ?: emptyList(), geo?.crossings ?: emptyList(), geo?.features?.marksOnRoute(route, stops, geo.ways) ?: emptyList(), { Hub.ble.log(it) },
                    Arena(cacheDir), graph, heights?.takeIf { onNet }?.let { hh -> { e: Int -> hh.samples(e) } },
                    graph?.takeIf { onNet }?.let { g -> BooleanArray(g.edgeCount).also { b -> for (l in match!!.legs + usedLegs) if (l.edge >= 0) b[l.edge] = true } },
                    masts = geo?.masts ?: emptyList()) { p -> main.post { status.text = str(R.string.building_world, p * 100) } }
                Hub.ble.log(world.info)
                main.post { if (!isDestroyed) worldReady(world) }
            } catch (e: Exception) {
                Hub.ble.log("Strecke nicht lesbar: $e @ ${e.stackTrace.take(4).joinToString(" < ")}")
                main.post { Toast.makeText(this, str(R.string.route_unreadable, e.message.orEmpty()), Toast.LENGTH_LONG).show(); finish() }
            }
        }
    }

    internal lateinit var renderer: WorldRenderer

    internal fun loadWeather(r: Route): Weather = when (Hub.prefs.weatherMode) {
        2 -> Weather.CALM
        1 -> Weather.simulated()
        else -> try {
            val ll = r.toLatLon(r.x[r.n / 2], r.z[r.n / 2])
            Weather.fetch(ll[0], ll[1])
        } catch (e: Exception) {
            Hub.ble.log("Wetter nicht abrufbar (${e.message}), simuliert"); Weather.simulated()
        }
    }

    internal fun worldReady(w: World) {
        renderer.world = w
        (status.parent as? FrameLayout)?.removeView(status)
        lastStep = SystemClock.elapsedRealtime()
        main.post(loop)
    }

    internal val loop = object : Runnable {
        override fun run() {
            val s = sim ?: return
            val now = SystemClock.elapsedRealtime()
            s.advance((now - lastStep) / 1000.0)
            lastStep = now
            rec?.sample()
            if (now - lastHud >= 250) { lastHud = now; updateHud() }
            if (s.finished && !finishShown) {
                finishShown = true
                AlertDialog.Builder(this@RideActivity).setTitle(str(R.string.finish_reached))
                    .setMessage(str(R.string.save_ride_q))
                    .setPositiveButton(str(R.string.save)) { _, _ -> end(true) }
                    .setNegativeButton(str(R.string.discard)) { _, _ -> end(false) }
                    .setCancelable(false).show()
            }
            main.postDelayed(this, 20)
        }
    }

    internal fun askEnd() {
        if (sim == null) { finish(); return }
        AlertDialog.Builder(this).setTitle(str(R.string.end_ride_q))
            .setPositiveButton(str(R.string.save)) { _, _ -> end(true) }
            .setNeutralButton(str(R.string.keep_riding), null)
            .setNegativeButton(str(R.string.discard)) { _, _ ->
                AlertDialog.Builder(this).setMessage(str(R.string.really_discard_q))
                    .setPositiveButton(str(R.string.discard)) { _, _ -> end(false) }.setNegativeButton(str(R.string.no), null).show()
            }.show()
    }

    internal fun end(save: Boolean) {
        if (ending) return
        ending = true
        main.removeCallbacks(loop)
        Hub.ble.setTrainerGrade(0.0)
        if (save) saveRide(rec, sim?.demo == true)
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = askEnd()

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> { turn(-1); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { turn(1); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onResume() { super.onResume(); glView?.onResume() }
    override fun onPause() { super.onPause(); glView?.onPause() }

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacksAndMessages(null)
        Hub.ble.onShift = null
        Hub.ble.onTurn = null
        Hub.ble.setTrainerGrade(0.0)
    }

    internal fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

}

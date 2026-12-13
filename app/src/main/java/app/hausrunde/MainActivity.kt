package app.hausrunde

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.hausrunde.route.Route
import java.io.File
import java.util.concurrent.Executors

/** Startbildschirm im Querformat: links Tabs, rechts Inhalt (Strecken, Geräte, Einstellungen). */
class MainActivity : Activity() {
    internal val ble get() = Hub.ble
    internal val prefs get() = Hub.prefs
    internal val main = Handler(Looper.getMainLooper())
    internal val worker = Executors.newSingleThreadExecutor()

    internal lateinit var content: FrameLayout
    internal val pages = ArrayList<View>()
    internal val tabs = ArrayList<TextView>()
    internal var tab = 0

    internal lateinit var devList: LinearLayout
    internal lateinit var routeGrid: LinearLayout
    internal lateinit var logView: TextView
    internal lateinit var scanBtn: Button
    internal lateinit var demoBox: CheckBox
    internal lateinit var rydrImportBtn: Button
    internal val pending = HashSet<String>()
    internal lateinit var ftpRow: LinearLayout
    internal lateinit var planList: LinearLayout
    internal lateinit var rideList: LinearLayout
    internal lateinit var ridesInfo: TextView
    internal lateinit var ridesUploadBtn: Button
    /** Einstellungs-Karten der Dienste (Strava, Rydr): Status, Verbinden-Knopf, Hochladen-Knopf */
    internal val serviceViews = HashMap<String, Triple<TextView, Button, Button>>()
    /** Reiter schon aufgebaut? (die Seiten stehen in eigenen Dateien) */
    internal val ridesBuilt get() = ::rideList.isInitialized

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Hub.init(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(BG)
            setOnApplyWindowInsetsListener { v, ins ->
                val b = ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom)
                ins
            }
        }

        // Seitenleiste
        val side = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SIDE)
            setPadding(dp(14), dp(16), dp(14), dp(14))
        }
        for ((i, name) in listOf(str(R.string.tab_routes), str(R.string.tab_training), str(R.string.tab_rides), str(R.string.tab_devices), str(R.string.settings)).withIndex()) {
            val t = text(name, 17f).apply {
                setPadding(dp(14), dp(11), dp(14), dp(11))
                setOnClickListener { showTab(i) }
            }
            tabs.add(t)
            side.addView(t, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
        }
        root.addView(side, LinearLayout.LayoutParams(dp(170), -1))

        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(0, -1, 1f))
        pages.add(routesPage()); pages.add(trainingPage()); pages.add(ridesPage()); pages.add(devicesPage()); pages.add(settingsPage())
        for (p in pages) content.addView(p, FrameLayout.LayoutParams(-1, -1))

        setContentView(root)
        showTab(0)
        requestBt()
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    internal fun handleIntent(i: Intent?) {
        val u = i?.data ?: return
        val service = Hub.services.firstOrNull { u.scheme == "hausrunde" && u.path == "/${it.id}" }
        if (service != null) { showTab(TAB_SETTINGS); service.handleRedirect(u) }
        i.data = null
    }

    override fun onResume() {
        super.onResume()
        ble.onChange = { main.removeCallbacks(refreshAll); main.postDelayed(refreshAll, 100) }
        for (st in Hub.services) st.onChange = { refreshServices(); refreshRides() }
        refreshAll.run()
        refreshRoutes()
        refreshTraining()
        refreshServices()
        refreshRides()
        for (st in Hub.services) st.uploadPendingNow()
    }

    override fun onPause() {
        super.onPause()
        ble.onChange = null
        for (st in Hub.services) st.onChange = null
    }

    internal val refreshAll = Runnable { refreshDevices(); logView.text = ble.logLines.joinToString("\n") }

    internal fun showTab(i: Int) {
        tab = i
        for ((k, p) in pages.withIndex()) p.visibility = if (k == i) View.VISIBLE else View.GONE
        for ((k, t) in tabs.withIndex()) {
            t.background = if (k == i) round(ACCENT_BG, 10) else null
            t.setTextColor(if (k == i) ACCENT else Color.rgb(210, 210, 215))
            t.typeface = if (k == i) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == REQ_PERM && grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) ble.start()
        else ble.log("Bluetooth-Berechtigung fehlt")
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_IMPORT || resultCode != RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        data.clipData?.let { c -> for (i in 0 until c.itemCount) uris.add(c.getItemAt(i).uri) } ?: data.data?.let { uris.add(it) }
        worker.execute {
            var ok = 0
            for (u in uris) {
                try {
                    val name = displayName(u)
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext != "gpx" && ext != "fit") { toast(str(R.string.import_only_gpx_fit, name)); continue }
                    val target = File(Hub.routesDir, name.replace('/', '_'))
                    contentResolver.openInputStream(u)!!.use { inp -> target.outputStream().use { inp.copyTo(it) } }
                    try { Route.load(target) } catch (e: Exception) { target.delete(); toast(str(R.string.import_unreadable, name, e.message.orEmpty())); continue }
                    ok++
                } catch (e: Exception) { toast(str(R.string.import_failed, e.message.orEmpty())) }
            }
            main.post { if (ok > 0) toast(str(R.string.routes_imported, ok)); refreshRoutes() }
        }
    }

    // ---------------- UI-Helfer ----------------

    internal fun toast(s: String) = main.post { Toast.makeText(this, s, Toast.LENGTH_LONG).show() }
    companion object {
        internal const val REQ_IMPORT = 1
        internal const val REQ_PERM = 2
        internal const val TAB_SETTINGS = 4
        internal val BG = Color.rgb(28, 30, 34)
        internal val SIDE = Color.rgb(20, 22, 25)
        internal val CARD = Color.rgb(42, 45, 51)
        internal val ACCENT = Color.rgb(255, 170, 60)
        internal val ACCENT_BG = Color.argb(40, 255, 170, 60)
    }
}

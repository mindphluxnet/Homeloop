package app.hausrunde.ble

import app.hausrunde.R
import app.hausrunde.str
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import app.hausrunde.Prefs
import java.util.UUID
import kotlin.math.roundToInt

/** Bluetooth: Suche, gemerkte Geräte, Verbindungen und die neuesten Messwerte. Nur Hauptthread. */
@SuppressLint("MissingPermission")
class Ble(internal val ctx: Context, internal val prefs: Prefs) : Conn.Listener {

    class Found(val address: String, var name: String, val role: String, var rssi: Int)

    /** Messwert mit Zeitstempel; älter als maxAge ms → 0. */
    class Value(private val maxAge: Long) {
        internal var v = 0.0
        internal var t = 0L
        fun set(x: Double) { v = x; t = SystemClock.elapsedRealtime() }
        fun get(): Double = if (SystemClock.elapsedRealtime() - t <= maxAge) v else 0.0
        fun fresh() = SystemClock.elapsedRealtime() - t <= maxAge
    }

    val power = Value(3000)
    /** Kadenz vom Trainer bzw. von einem eigenen Sensor (CSC oder Powermeter); der Sensor hat Vorrang. */
    val trainerCadence = Value(3000)
    val sensorCadence = Value(3000)
    fun cadence() = if (cadenceSensorActive()) sensorCadence.get() else trainerCadence.get()
    fun cadenceKnown() = cadenceSensorActive() || trainerCadence.fresh()
    /**
     * Kadenzsensor verbunden und hat Kurbeldaten geliefert. Viele Sensoren verstummen im Stillstand;
     * dann gilt 0 statt Rückfall auf den Trainer oder eine Schätzung aus dem Tempo.
     */
    fun cadenceSensorActive() = sensorCadence.fresh() ||
        conns.values.any { it.role == CADENCE && it.ready && it.device.address in cranks }
    /** Trainergeschwindigkeit in m/s */
    val trainerSpeed = Value(3000)
    val heartRate = Value(5000)

    /** +1 / −1 beim Schalten über Click */
    var onShift: ((Int) -> Unit)? = null
    /** Abbiegen: −1 links, +1 rechts, 0 andere freie Taste (A/B/X/Y …, Belegung noch nicht am Gerät geprüft) */
    var onTurn: ((Int) -> Unit)? = null
    var onChange: (() -> Unit)? = null

    val found = LinkedHashMap<String, Found>()
    val conns = HashMap<String, Conn>()
    val logLines = ArrayDeque<String>()

    internal val main = Handler(Looper.getMainLooper())
    internal val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    var scanning = false; internal set
    internal var started = false

    // FTMS-Steuerung
    internal var sentGrade = Double.NaN
    internal var wantGrade = 0.0
    internal var lastGradeSend = 0L
    internal var hasControl = false
    /** Zeitpunkt des letzten Gangwechsels; danach wird kurz gewartet und dann sofort gesendet. */
    internal var lastShift = 0L
    internal var shiftPending = false
    /** Ergebniscode der letzten Antwort auf den Steigungsbefehl (1 = ok, 0 = noch keine) */
    var gradeResult = 0; internal set

    /** ERG: Soll-Leistung in W; null = Steigung steuern */
    internal var wantPower: Int? = null
    internal var sentPower = -1
    /** Ergebniscode der letzten Antwort auf die Leistungsvorgabe (1 = ok, 0 = noch keine) */
    var powerResult = 0; internal set
    /** vom Trainer gemeldeter Regelbereich (W) */
    internal var powerRange: IntRange? = null
    /** Lesezugriffe („Adresse lesen xxxx“), die ein Gerät nicht beantwortet hat: bis zum Neustart nicht mehr versuchen */
    internal val stuckReads = HashSet<String>()

    /** Lesen, außer das Gerät hat genau diesen Zugriff schon einmal hängen lassen */
    private fun readSafe(c: Conn, s: java.util.UUID, ch: java.util.UUID) {
        if ("${c.device.address} ${Conn.readOp(ch)}" !in stuckReads) c.read(s, ch)
    }

    override fun onStuck(c: Conn, op: String) {
        if (op.startsWith("lesen ")) stuckReads.add("${c.device.address} $op")
    }

    // Kurbeldaten (Umdrehungen + Zeit in 1/1024 s) je Gerät
    internal class Crank { var revs = -1; var time = 0; var seen = 0L }
    internal val cranks = HashMap<String, Crank>()

    /** Batteriestand in % je Gerät (nur verbundene, die ihn melden) */
    internal val batteries = HashMap<String, Int>()
    internal var lastBatteryPoll = 0L
    fun battery(address: String): Int? = batteries[address]

    internal fun setBattery(c: Conn, percent: Int) {
        if (percent !in 0..100 || batteries[c.device.address] == percent) return
        batteries[c.device.address] = percent
        log(str(R.string.log_battery, c.name, percent))
        onChange?.invoke()
    }

    /** Geräte, die Änderungen nicht von selbst melden, alle 5 Minuten fragen */
    private fun pollBatteries() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastBatteryPoll < 300_000) return
        lastBatteryPoll = now
        for (c in conns.values) if (c.ready && c.char(BATTERY_SVC, BATTERY) != null) readSafe(c, BATTERY_SVC, BATTERY)
    }

    // Click
    internal val clickState = HashMap<String, Long>()
    /** je Taste: von welchem Gerät und wann zuletzt gedrückt */
    internal val clickPresses = HashMap<Long, Pair<String, Long>>()

    /**
     * Protokoll im externen App-Ordner (per adb lesbar, die App ist nicht debuggbar). Ältere Fassungen schrieben
     * nach filesDir: die Datei wird einmal hierher übernommen. Ab [LOG_MAX] Byte wird sie zu log.old.txt.
     */
    private val logFile: java.io.File by lazy {
        val f = java.io.File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "log.txt")
        val old = java.io.File(ctx.filesDir, "log.txt")
        if (old != f && old.exists()) try {
            java.io.File(f.parentFile, "log.vorher.txt").let { if (it.exists()) it.appendBytes(old.readBytes()) else old.copyTo(it) }
            old.delete()
        } catch (_: Exception) {}
        f
    }

    override fun log(s: String) {
        val now = java.util.Date()
        val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.GERMANY).format(now)
        logLines.addLast("$t $s")
        while (logLines.size > 40) logLines.removeFirst()
        android.util.Log.i("Hausrunde", s)
        try {
            val f = logFile
            if (f.length() > LOG_MAX) f.renameTo(java.io.File(f.parentFile, "log.old.txt"))
            // mit Datum: das Protokoll reicht über Tage
            f.appendText(java.text.SimpleDateFormat("dd.MM. ", java.util.Locale.GERMANY).format(now) + "$t $s\n")
        } catch (_: Exception) {}
        onChange?.invoke()
    }

    fun remembered(role: String) = prefs.devices(role)
    fun roleOf(address: String) = ROLES.firstOrNull { address in prefs.devices(it) }

    /** Gemerkte Geräte verbinden (einmalig nach Erteilung der Berechtigung). */
    fun start() {
        if (started) return
        if (adapter == null || !adapter.isEnabled) { log(str(R.string.log_bt_off)); return }
        started = true
        for (role in ROLES) for (a in prefs.devices(role)) connect(a, role)
        main.post(tick)
    }

    fun startScan() {
        if (scanning || adapter?.isEnabled != true) return
        val sc = adapter.bluetoothLeScanner ?: return
        sc.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCb)
        scanning = true
        seen.clear()
        log(str(R.string.log_scanning))
        main.postDelayed({ stopScan() }, 20000)
    }

    fun stopScan() {
        if (!scanning) return
        scanning = false
        try { adapter?.bluetoothLeScanner?.stopScan(scanCb) } catch (_: Exception) {}
        log(str(R.string.log_scan_done))
    }

    fun remember(f: Found) {
        prefs.setDevices(f.role, prefs.devices(f.role) + f.address)
        prefs.setDeviceName(f.address, f.name)
        connect(f.address, f.role)
        onChange?.invoke()
    }

    fun forget(address: String) {
        for (r in ROLES) prefs.setDevices(r, prefs.devices(r) - address)
        conns.remove(address)?.close()
        onChange?.invoke()
    }

    fun status(address: String): String {
        val c = conns[address] ?: return str(R.string.status_disconnected)
        return str(if (c.ready) R.string.status_connected else R.string.status_connecting)
    }

    fun nameOf(address: String) = found[address]?.name ?: prefs.deviceName(address) ?: conns[address]?.name ?: address

    fun trainerConnected() = conns.values.any { it.role == TRAINER && it.ready }
    fun trainerControllable() = hasControl
    /** Click verbunden und bereit (sonst schaltet die Fahrt über eingeblendete Knöpfe) */
    fun clickConnected() = conns.values.any { it.role == CLICK && it.ready }

    /** Gewünschte Steigung für den Trainer (Bruch, 0.05 = 5 %). */
    fun setTrainerGrade(g: Double) {
        wantGrade = g
        if (wantPower != null) { wantPower = null; resend() }
    }

    /** ERG: der Trainer hält [watts], unabhängig von Gang und Trittfrequenz. Gilt bis zur nächsten Steigung. */
    fun setTrainerPower(watts: Int) {
        if (wantPower == null) resend()
        wantPower = watts
    }

    /** nächsten Befehl auf jeden Fall und sofort senden (Wechsel der Betriebsart, neue Verbindung) */
    private fun resend() { sentGrade = Double.NaN; sentPower = -1; lastGradeSend = 0L }

    /** Gangwechsel: Widerstand erst senden, wenn [SHIFT_SETTLE] ms lang nicht mehr geschaltet wurde. */
    fun noteShift() { lastShift = SystemClock.elapsedRealtime(); shiftPending = true }

    internal fun connect(address: String, role: String, auto: Boolean = false) {
        if (conns.containsKey(address) || adapter?.isEnabled != true) return
        val dev = adapter.getRemoteDevice(address)
        val c = Conn(ctx, dev, role, nameOf(address), this)
        conns[address] = c
        log(str(R.string.log_connecting, nameOf(address)))
        c.connect(auto)
        onChange?.invoke()
    }

    internal val tick = object : Runnable {
        override fun run() {
            if (wantPower != null) sendPower() else sendGrade()
            pollBatteries()
            main.postDelayed(this, 50)
        }
    }

    internal fun sendGrade() {
        val c = conns.values.firstOrNull { it.role == TRAINER && it.ready && it.hasService(FTMS) } ?: return
        if (!hasControl) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastShift < SHIFT_SETTLE) return
        val urgent = shiftPending
        val g = (wantGrade * 10000).roundToInt() / 10000.0
        if (c.isQueued(GRADE_OP)) return
        if (!urgent && (g == sentGrade || now - lastGradeSend < 1000)) return
        shiftPending = false
        lastGradeSend = now
        sentGrade = g
        c.write(FTMS, FTMS_CP, GRADE_OP) {
            val v = (wantGrade * 10000).roundToInt().coerceIn(-32768, 32767)
            sentGrade = v / 10000.0
            val crr = (app.hausrunde.sim.Sim.TRAINER_CRR * 10000).roundToInt().toByte()
            val cw = (app.hausrunde.sim.Sim.TRAINER_CW * 100).roundToInt().toByte()
            byteArrayOf(0x11, 0, 0, (v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(), crr, cw)
        }
    }

    internal fun sendPower() {
        val c = conns.values.firstOrNull { it.role == TRAINER && it.ready && it.hasService(FTMS) } ?: return
        if (!hasControl) return
        val now = SystemClock.elapsedRealtime()
        val p = powerRange?.let { wantPower?.coerceIn(it.first, it.last) } ?: wantPower ?: return
        // unverändert alle 5 s wiederholen, falls ein Schreiben verloren ging
        if (c.isQueued(POWER_OP) || now - lastGradeSend < if (p == sentPower) 5000 else 1000) return
        lastGradeSend = now
        if (p != sentPower) log("${c.name} ERG: $p W")
        sentPower = p
        c.write(FTMS, FTMS_CP, POWER_OP) { byteArrayOf(0x05, (p and 0xFF).toByte(), ((p shr 8) and 0xFF).toByte()) }
    }

    // ---------------- Conn.Listener ----------------

    override fun onReady(c: Conn) {
        c.device.name?.let { if (prefs.deviceName(c.device.address) == null) { prefs.setDeviceName(c.device.address, it); onChange?.invoke() } }
        log(str(R.string.log_ready, c.name))
        when (c.role) {
            TRAINER -> if (c.hasService(FTMS)) {
                c.subscribe(FTMS, INDOOR_BIKE)
                c.subscribe(FTMS, FTMS_CP)
                c.write(FTMS, FTMS_CP) { byteArrayOf(0x00) }
                c.write(FTMS, FTMS_CP) { byteArrayOf(0x07) }
                // Regelbereich nur einmal je Gerät lesen und merken: der D100 lässt Lesezugriffe manchmal unbeantwortet,
                // und bis Android aufgibt, scheitert jeder Befehl (ERG kam so nie an)
                val known = prefs.powerRange(c.device.address)?.split('-')?.mapNotNull { it.toIntOrNull() }
                if (known?.size == 2) powerRange = known[0]..known[1] else readSafe(c, FTMS, FTMS_POWER_RANGE)
                resend()
            } else if (c.hasService(CPS)) {
                log(str(R.string.log_cp_only, c.name))
                c.subscribe(CPS, CPS_MEAS)
            } else log(str(R.string.log_no_ftms, c.name))
            HR -> c.subscribe(HRS, HR_MEAS)
            CADENCE -> when {
                c.hasService(CSC) -> c.subscribe(CSC, CSC_MEAS)
                c.hasService(CPS) -> c.subscribe(CPS, CPS_MEAS)
                else -> log(str(R.string.log_no_csc, c.name))
            }
            CLICK -> {
                val s = listOf(CLICK_SVC, CLICK_SVC2).firstOrNull { c.hasService(it) }
                if (s == null) log(str(R.string.log_no_click, c.name)) else {
                    c.subscribe(s, CLICK_ASYNC)
                    c.subscribe(s, CLICK_SYNC_TX)
                    c.write(s, CLICK_SYNC_RX) { "RideOn".toByteArray() }
                }
            }
        }
        // Batteriedienst haben Brustgurt, Sensoren und Click, der Trainer am Netzteil meist nicht
        if (c.char(BATTERY_SVC, BATTERY) != null) {
            readSafe(c, BATTERY_SVC, BATTERY)
            if (c.canNotify(BATTERY_SVC, BATTERY)) c.subscribe(BATTERY_SVC, BATTERY)
        }
        onChange?.invoke()
    }

    override fun onClosed(c: Conn) {
        if (conns[c.device.address] === c) conns.remove(c.device.address)
        if (c.role == TRAINER) { hasControl = false; gradeResult = 0; powerResult = 0; powerRange = null }
        cranks.remove(c.device.address)
        batteries.remove(c.device.address)
        val a = c.device.address
        val role = roleOf(a)
        if (role != null && started) main.postDelayed({ if (roleOf(a) != null) connect(a, role, auto = true) }, 3000)
        onChange?.invoke()
    }

    override fun onData(c: Conn, ch: UUID, v: ByteArray) {
        when (ch) {
            INDOOR_BIKE -> parseIndoorBike(v)
            FTMS_CP -> {
                val isGrade = v.size >= 3 && v[0] == 0x80.toByte() && v[1] == 0x11.toByte()
                if (isGrade) {
                    val r = v[2].toInt()
                    if (r != gradeResult) log(str(R.string.log_grade, c.name, if (r == 1) "ok" else str(R.string.rejected, r)))
                    gradeResult = r
                } else if (v.size >= 3 && v[0] == 0x80.toByte() && v[1] == 0x05.toByte()) {
                    val r = v[2].toInt()
                    if (r != powerResult) log(str(R.string.log_erg, c.name, if (r == 1) "ok" else str(R.string.rejected, r)))
                    powerResult = r
                } else log("${c.name} CP: ${hex(v)}")
                if (v.size >= 3 && v[0] == 0x80.toByte()) {
                    val ok = v[2].toInt() == 1
                    if (ok) hasControl = true
                    else if (v[2].toInt() == 5 || v[1] == 0x00.toByte()) {
                        // „Control Not Permitted“ → erneut anfordern
                        hasControl = false
                        resend()
                        main.postDelayed({ if (c.ready) { c.write(FTMS, FTMS_CP) { byteArrayOf(0x00) }; c.write(FTMS, FTMS_CP) { byteArrayOf(0x07) } } }, 2000)
                    }
                }
            }
            FTMS_FEATURE -> {
                // zweites Feld (Byte 4–7): Zielvorgaben, Bit 3 = Leistung
                val erg = v.size >= 8 && v[4].toInt() and 0x08 != 0
                log(str(R.string.log_features, c.name, hex(v), str(if (erg) R.string.reported else R.string.not_reported)))
            }
            FTMS_POWER_RANGE -> if (v.size >= 4) {
                val lo = u16(v, 0).toShort().toInt(); val hi = u16(v, 2).toShort().toInt()
                if (hi > lo) { powerRange = lo..hi; prefs.setPowerRange(c.device.address, "$lo-$hi") }
                log(str(R.string.log_power_range, c.name, lo, hi, hex(v)))
            }
            BATTERY -> if (v.isNotEmpty()) setBattery(c, v[0].toInt() and 0xFF)
            CPS_MEAS -> parseCyclingPower(c, v)
            CSC_MEAS -> parseCsc(c, v)
            HR_MEAS -> if (v.size >= 2) {
                val hr = if (v[0].toInt() and 1 != 0 && v.size >= 3) u16(v, 1) else v[1].toInt() and 0xFF
                heartRate.set(hr.toDouble())
            }
            CLICK_ASYNC, CLICK_SYNC_TX -> parseClick(c, ch, v)
        }
    }

    // ---------------- Suche ----------------

    /** in dieser Suche schon protokollierte Geräte */
    private val seen = HashSet<String>()

    internal val scanCb = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            val rec = r.scanRecord ?: return
            val uuids = rec.serviceUuids ?: emptyList()
            fun has(u: UUID) = uuids.contains(ParcelUuid(u))
            val a = r.device.address
            val named = rec.deviceName ?: r.device.name
            // Diagnose für nicht gefundene Sensoren: jedes Gerät mit Namen oder Dienst einmal je Suche (nur Logcat)
            if (named != null || uuids.isNotEmpty()) main.post {
                if (seen.add("$a $named $uuids")) android.util.Log.i("Hausrunde", "gesehen: $named $a ${r.rssi} dBm, Dienste $uuids")
            }
            val role = when {
                has(FTMS) -> TRAINER
                rec.getManufacturerSpecificData(0x094A) != null || has(CLICK_SVC2) -> CLICK
                has(HRS) -> HR
                has(CSC) || has(CPS) -> CADENCE
                else -> return
            }
            val name = named ?: a
            main.post {
                val f = found[a]
                if (f == null) found[a] = Found(a, name, role, r.rssi) else { f.rssi = r.rssi; f.name = name }
                if (roleOf(a) != null) { prefs.setDeviceName(a, name); connect(a, roleOf(a)!!) }
                onChange?.invoke()
            }
        }

        override fun onScanFailed(errorCode: Int) {
            main.post { scanning = false; log(str(R.string.log_scan_failed, errorCode)) }
        }
    }

    companion object {
        const val TRAINER = "trainer"
        const val CLICK = "click"
        const val HR = "hr"
        const val CADENCE = "cadence"
        val ROLES = listOf(TRAINER, CADENCE, HR, CLICK)
        fun roleLabel(r: String) = when (r) { TRAINER -> str(R.string.role_trainer); CLICK -> str(R.string.role_click); CADENCE -> str(R.string.role_cadence); else -> str(R.string.role_hr) }

        val FTMS = uuid16(0x1826)
        val INDOOR_BIKE = uuid16(0x2AD2)
        val FTMS_CP = uuid16(0x2AD9)
        val FTMS_FEATURE = uuid16(0x2ACC)
        val FTMS_POWER_RANGE = uuid16(0x2AD8)
        val CPS = uuid16(0x1818)
        val CPS_MEAS = uuid16(0x2A63)
        val CSC = uuid16(0x1816)
        val CSC_MEAS = uuid16(0x2A5B)
        val HRS = uuid16(0x180D)
        val HR_MEAS = uuid16(0x2A37)
        val BATTERY_SVC = uuid16(0x180F)
        val BATTERY = uuid16(0x2A19)
        val CLICK_SVC: UUID = UUID.fromString("00000001-19ca-4651-86e5-fa29dcdd09d1")
        val CLICK_SVC2 = uuid16(0xFC82)
        val CLICK_ASYNC: UUID = UUID.fromString("00000002-19ca-4651-86e5-fa29dcdd09d1")
        val CLICK_SYNC_RX: UUID = UUID.fromString("00000003-19ca-4651-86e5-fa29dcdd09d1")
        val CLICK_SYNC_TX: UUID = UUID.fromString("00000004-19ca-4651-86e5-fa29dcdd09d1")
        internal const val GRADE_OP = "steigung"
        internal const val POWER_OP = "Leistung"
        /** Wartezeit nach dem letzten Gangwechsel, bevor der neue Widerstand an den Trainer geht (ms) */
        const val SHIFT_SETTLE = 500L
        const val LOG_MAX = 8_000_000L

        fun u16(v: ByteArray, i: Int) = (v[i].toInt() and 0xFF) or ((v[i + 1].toInt() and 0xFF) shl 8)
        fun s16(v: ByteArray, i: Int) = u16(v, i).toShort().toInt()
        fun hex(v: ByteArray) = v.joinToString(" ") { String.format("%02x", it) }
    }
}

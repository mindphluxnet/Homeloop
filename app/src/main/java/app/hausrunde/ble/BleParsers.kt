package app.hausrunde.ble

import app.hausrunde.R
import app.hausrunde.str
import android.os.SystemClock
import app.hausrunde.ble.Ble
import app.hausrunde.ble.Ble.Companion.CADENCE
import app.hausrunde.ble.Ble.Companion.CSC
import app.hausrunde.ble.Ble.Companion.TRAINER
import app.hausrunde.ble.Ble.Companion.hex
import app.hausrunde.ble.Ble.Companion.s16
import app.hausrunde.ble.Ble.Companion.u16
import app.hausrunde.ble.Ble.Crank
import java.util.UUID

// Bluetooth: Nachrichten der Geräte auswerten

// ---------------- Parser ----------------

internal fun Ble.parseIndoorBike(v: ByteArray) {
    if (v.size < 2) return
    val f = u16(v, 0)
    var i = 2
    if (f and 0x1 == 0) { trainerSpeed.set(u16(v, i) / 100.0 / 3.6); i += 2 }
    if (f and 0x2 != 0) i += 2
    if (f and 0x4 != 0) { trainerCadence.set(u16(v, i) / 2.0); i += 2 }
    if (f and 0x8 != 0) i += 2
    if (f and 0x10 != 0) i += 3
    if (f and 0x20 != 0) i += 2
    if (f and 0x40 != 0 && i + 2 <= v.size) { power.set(s16(v, i).toDouble()); i += 2 }
}

internal fun Ble.parseCyclingPower(c: Conn, v: ByteArray) {
    if (v.size < 4) return
    val f = u16(v, 0)
    // Leistung nur vom Trainer; ein Powermeter in der Kadenz-Rolle liefert nur die Trittfrequenz
    if (c.role == TRAINER) power.set(s16(v, 2).toDouble())
    var i = 4
    if (f and 0x1 != 0) i += 1
    if (f and 0x4 != 0) i += 2
    if (f and 0x10 != 0) i += 6
    if (f and 0x20 != 0 && i + 4 <= v.size) crank(c, u16(v, i), u16(v, i + 2))
}

/** CSC Measurement: Flags, [Rad: u32 + u16], [Kurbel: u16 Umdrehungen + u16 Zeit] */
internal fun Ble.parseCsc(c: Conn, v: ByteArray) {
    if (v.isEmpty()) return
    val f = v[0].toInt()
    var i = 1
    if (f and 0x1 != 0) i += 6
    if (f and 0x2 != 0 && i + 4 <= v.size) crank(c, u16(v, i), u16(v, i + 2))
}

internal fun Ble.crank(c: Conn, revs: Int, t: Int) {
    val target = if (c.role == CADENCE) sensorCadence else trainerCadence
    val k = cranks.getOrPut(c.device.address) { Crank() }
    val now = SystemClock.elapsedRealtime()
    if (k.revs >= 0) {
        val dr = (revs - k.revs) and 0xFFFF
        val dt = (t - k.time) and 0xFFFF
        if (dr > 0 && dt > 0) {
            val rpm = dr * 60.0 * 1024.0 / dt
            if (rpm < 250) { target.set(rpm); k.seen = now }
        } else if (now - k.seen > 2500) target.set(0.0)
        // gleiche Zählerstände: letzten Wert halten (Sensoren senden öfter als pro Umdrehung)
        else if (target.fresh()) target.set(target.get())
    }
    k.revs = revs; k.time = t
}

internal fun Ble.parseClick(c: Conn, ch: UUID, v: ByteArray) {
    if (v.isEmpty()) return
    val type = v[0].toInt() and 0xFF
    if (String(v, Charsets.ISO_8859_1).startsWith("RideOn")) { log("${c.name}: Handshake ok"); return }
    val fields = try { protoVarints(v, 1) } catch (e: RuntimeException) {
        log(str(R.string.log_unreadable, c.name, Conn.short(ch), hex(v))); return
    }
    when (type) {
        0x37 -> {
            log("${c.name} Click: ${hex(v)}")
            // Click v1: Feld 1 Plus, Feld 2 Minus, 0 = gedrückt
            val mask = (if (fields[1] == 0L) 1L else 0L) or (if (fields[2] == 0L) 2L else 0L)
            edges(c, mask) { if (it and 1L != 0L) shift(+1); if (it and 2L != 0L) shift(-1) }
        }
        0x23 -> {
            // Ride / Click v2: Feld 1 Bitmaske, Bit 0 = gedrückt
            val raw = fields[1] ?: return
            log(str(R.string.log_key_raw, c.name, c.device.address.takeLast(5), hex(v)))
            val pressed = raw.inv() and 0xFFFFFL
            edges(c, pressed) { p ->
                var known = false
                // Rechte Seite (0x1000 / 0x2000) schwerer, linke Seite (0x100 / 0x200) leichter – wie bei Zwift.
                // Click v2 sendet nur 0x1000 (rechts, „+“) und 0x100 (links, „−“). Steuerkreuz hoch 0x2 / runter 0x8.
                if (p and (0x1000L or 0x2000L or 0x2L) != 0L) { shift(+1); known = true }
                if (p and (0x100L or 0x200L or 0x8L) != 0L) { shift(-1); known = true }
                // Steuerkreuz links 0x1 / rechts 0x4 (wie bei Zwift Ride/Play); alle übrigen Tasten als „frei“
                val rest = p and (0x1000L or 0x2000L or 0x2L or 0x100L or 0x200L or 0x8L).inv()
                if (rest != 0L) {
                    val dir = when { rest and 0x1L != 0L -> -1; rest and 0x4L != 0L -> 1; else -> 0 }
                    log(str(R.string.log_key, c.name, java.lang.Long.toHexString(rest), str(when (dir) { -1 -> R.string.left; 1 -> R.string.right; else -> R.string.free })))
                    onTurn?.invoke(dir)
                } else if (!known) log(str(R.string.log_unknown_key, c.name, java.lang.Long.toHexString(p)))
            }
        }
        // Batterie: Feld 2 = Prozent (nur wenn das Gerät keinen Batteriedienst hat)
        0x19 -> if (c.char(Ble.BATTERY_SVC, Ble.BATTERY) == null) fields[2]?.let { setBattery(c, it.toInt()) }
        0x15 -> {} // Leerlauf
        else -> log("${c.name} ${Conn.short(ch)}: ${hex(v)}")
    }
}

internal fun Ble.edges(c: Conn, pressed: Long, onPress: (Long) -> Unit) {
    val before = clickState[c.device.address] ?: 0L
    clickState[c.device.address] = pressed
    var newly = pressed and before.inv()
    // Sind beide Hälften des Click v2 verbunden, kommt ein Druck rechts doppelt an (direkt und über die linke):
    // dieselbe Taste kurz danach vom *anderen* Gerät zählt nicht
    val now = SystemClock.elapsedRealtime()
    for (bit in 0 until 64) {
        val m = 1L shl bit
        if (newly and m == 0L) continue
        val last = clickPresses[m]
        if (last != null && last.first != c.device.address && now - last.second < DOUBLE_PRESS) newly = newly and m.inv()
        else clickPresses[m] = c.device.address to now
    }
    if (newly != 0L) onPress(newly)
}

private const val DOUBLE_PRESS = 200L

internal fun Ble.shift(d: Int) {
    val dd = if (prefs.swapButtons) -d else d
    onShift?.invoke(dd)
}

/** Liest Varint-Felder einer flachen Protobuf-Nachricht; andere Typen werden übersprungen. */
internal fun Ble.protoVarints(v: ByteArray, start: Int): Map<Int, Long> {
    val out = HashMap<Int, Long>()
    var i = start
    fun varint(): Long {
        var r = 0L; var s = 0
        while (i < v.size) {
            val b = v[i++].toInt() and 0xFF
            r = r or ((b and 0x7F).toLong() shl s)
            if (b and 0x80 == 0) break
            s += 7
        }
        return r
    }
    while (i < v.size) {
        val key = varint().toInt()
        // unbekannt aufgebaute Nachrichten (z. B. A/B/X/Y am Click): Längen prüfen statt abzustürzen
        when (key and 7) {
            0 -> out[key shr 3] = varint()
            1 -> i += 8
            2 -> { val l = varint(); if (l < 0 || l > v.size - i) return out; i += l.toInt() }
            5 -> i += 4
            else -> return out
        }
    }
    return out
}

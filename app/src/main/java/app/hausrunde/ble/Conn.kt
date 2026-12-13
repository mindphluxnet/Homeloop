package app.hausrunde.ble

import app.hausrunde.R
import app.hausrunde.str
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.ArrayDeque
import java.util.UUID

fun uuid16(v: Int): UUID = UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", v))

/**
 * Eine GATT-Verbindung mit Warteschlange (Android verträgt nur eine Operation gleichzeitig).
 * Alle Rückrufe laufen auf dem Hauptthread.
 */
@SuppressLint("MissingPermission")
class Conn(
    private val ctx: Context,
    val device: BluetoothDevice,
    val role: String,
    val name: String,
    private val listener: Listener,
) {
    interface Listener {
        fun onReady(c: Conn)
        fun onData(c: Conn, ch: UUID, v: ByteArray)
        fun onClosed(c: Conn)
        /** [op] blieb unbeantwortet (die Verbindung wird danach geschlossen) */
        fun onStuck(c: Conn, op: String) {}
        fun log(s: String)
    }

    private class Op(val name: String, val run: () -> Boolean)

    private val main = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private val queue = ArrayDeque<Op>()
    private var busy: Op? = null
    private var closed = false
    var ready = false; private set

    /**
     * Unbeantwortete Operation: Android hält sie bis zu 30 s fest und lässt bis dahin jede weitere scheitern, dann
     * trennt es selbst (Status 133, dann 22). Der D100 beantwortet Lesezugriffe manchmal nie – so liefen ganze
     * Trainings ohne ERG. Lieber gleich neu verbinden.
     */
    private val timeout = Runnable {
        val op = busy ?: return@Runnable
        listener.log(str(R.string.log_timeout, name, op.name))
        listener.onStuck(this, op.name)
        close()
    }

    /** [auto]: Hintergrundverbindung (Android verbindet, sobald das Gerät wieder sendet; blockiert den Controller nicht) */
    fun connect(auto: Boolean = false) {
        gatt = device.connectGatt(ctx, auto, cb, BluetoothDevice.TRANSPORT_LE)
    }

    fun close() {
        if (closed) return
        closed = true
        ready = false
        main.removeCallbacksAndMessages(null)
        queue.clear()
        busy = null
        gatt?.let { it.disconnect(); it.close() }
        gatt = null
        listener.onClosed(this)
    }

    fun hasService(s: UUID) = gatt?.getService(s) != null
    fun char(s: UUID, c: UUID): BluetoothGattCharacteristic? = gatt?.getService(s)?.getCharacteristic(c)

    /** Meldet die Eigenschaft Änderungen von selbst? */
    fun canNotify(s: UUID, c: UUID) = (char(s, c)?.properties ?: 0) and
        (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0

    /** Abonnieren (notify oder indicate, je nach Eigenschaft). */
    fun subscribe(s: UUID, c: UUID) = enqueue("abonnieren ${short(c)}") {
        val g = gatt ?: return@enqueue false
        val ch = char(s, c) ?: return@enqueue false
        g.setCharacteristicNotification(ch, true)
        val d = ch.getDescriptor(CCCD) ?: return@enqueue false
        val v = if (ch.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0)
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        g.writeDescriptor(d, v) == BluetoothGatt.GATT_SUCCESS
    }

    /** Schreiben; der Wert wird erst bei Ausführung abgefragt (für „nur neuester Wert“). */
    fun write(s: UUID, c: UUID, opName: String = "schreiben ${short(c)}", value: () -> ByteArray?) = enqueue(opName) {
        val g = gatt ?: return@enqueue false
        val ch = char(s, c) ?: return@enqueue false
        val v = value() ?: return@enqueue false
        val type = if (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        g.writeCharacteristic(ch, v, type) == BluetoothGatt.GATT_SUCCESS
    }

    fun read(s: UUID, c: UUID) = enqueue(readOp(c)) {
        val g = gatt ?: return@enqueue false
        val ch = char(s, c) ?: return@enqueue false
        g.readCharacteristic(ch)
    }

    fun isQueued(opName: String) = queue.any { it.name == opName }

    private fun enqueue(name: String, run: () -> Boolean) {
        if (closed) return
        queue.add(Op(name, run))
        if (busy == null) next()
    }

    private fun next() {
        while (busy == null && queue.isNotEmpty()) {
            val op = queue.poll()!!
            busy = op
            val ok = try { op.run() } catch (e: Exception) { listener.log("$name: ${op.name}: $e"); false }
            if (ok) main.postDelayed(timeout, 5000)
            else {
                if (!closed) listener.log(str(R.string.log_op_failed, name, op.name))
                busy = null
            }
        }
    }

    private fun done() {
        main.removeCallbacks(timeout)
        busy = null
        next()
    }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) = main.post {
            if (closed) return@post
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                listener.log(str(R.string.log_gatt_connected, name))
                // Ausgewogen statt schnell: fünf Verbindungen mit 7,5–15 ms Intervall überlasten den Controller (Link-Verlust, Status 8)
                g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED)
                g.discoverServices()
            } else {
                listener.log(str(R.string.log_gatt_disconnected, name, status))
                close()
            }
        }.let { }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = main.post {
            if (closed) return@post
            if (status != BluetoothGatt.GATT_SUCCESS) { listener.log(str(R.string.log_discovery_failed, name)); close(); return@post }
            ready = true
            listener.onReady(this@Conn)
        }.let { }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = main.post {
            if (status != BluetoothGatt.GATT_SUCCESS) listener.log(str(R.string.log_subscribe_status, name, short(d.characteristic.uuid), status))
            done()
        }.let { }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = main.post {
            if (status != BluetoothGatt.GATT_SUCCESS) listener.log(str(R.string.log_write_status, name, short(c.uuid), status))
            done()
        }.let { }

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            val v = value.copyOf()
            main.post {
                if (closed) return@post
                if (status == BluetoothGatt.GATT_SUCCESS) listener.onData(this@Conn, c.uuid, v)
                else listener.log(str(R.string.log_read_status, name, short(c.uuid), status))
                done()
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            val v = value.copyOf()
            main.post { if (!closed) listener.onData(this@Conn, c.uuid, v) }
        }
    }

    companion object {
        val CCCD: UUID = uuid16(0x2902)
        fun readOp(c: UUID) = "lesen ${short(c)}"
        fun short(u: UUID): String = u.toString().let { if (it.endsWith("-0000-1000-8000-00805f9b34fb")) it.substring(4, 8) else it.substring(0, 8) }
    }
}

package app.hausrunde

import android.content.Context
import android.content.SharedPreferences

/** Einstellungen. */
class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("hausrunde", Context.MODE_PRIVATE)

    var riderKg: Float by FloatPref("riderKg", 75f)
    var bikeKg: Float by FloatPref("bikeKg", 8.5f)
    var chainring: Int by IntPref("chainring", 50)
    var cog: Int by IntPref("cog", 14)
    /** Schwellenleistung (W) für Trainings; 109 = alter, unsicherer Wert */
    var ftp: Int by IntPref("ftp", 200)
    /** Trainer-Schwierigkeit in Prozent */
    var difficulty: Int by IntPref("difficulty", 70)
    /** Wetter: 0 = echt (aktuell am Streckenort, sonst simuliert), 1 = simuliert, 2 = windstill */
    var weatherMode: Int by IntPref("weatherMode", 0)
    /** Überhöhung der Höhen in der 3D-Ansicht (nur Darstellung, Widerstand bleibt echt) */
    var relief: Float by FloatPref("relief", 2f)
    /** Eigener Overpass-Server (z. B. im Heimnetz), wird vor den öffentlichen gefragt; leer = keiner */
    var overpassUrl: String by StrPref("overpassUrl")
    /** An Ampeln (zufällig rot) und Stoppschildern aus OSM anhalten */
    var stops: Boolean
        get() = sp.getBoolean("stops", true)
        set(v) = sp.edit().putBoolean("stops", v).apply()
    /** Abzweige aus anderen Strecken anbieten (Abkürzung, Verlängerung) */
    var branches: Boolean
        get() = sp.getBoolean("branches", true)
        set(v) = sp.edit().putBoolean("branches", v).apply()
    var swapButtons: Boolean
        get() = sp.getBoolean("swapButtons", false)
        set(v) = sp.edit().putBoolean("swapButtons", v).apply()

    // Dienste mit Strava-API (eigene API-App, siehe Strava.kt): Strava und ein eigener Rydr-Server
    /** Adresse des Rydr-Servers, z. B. https://rydr.example.org */
    var rydrUrl: String by StrPref("rydrUrl")

    /** Zugangsdaten eines Dienstes; die Schlüssel für Strava („stravaClientId“ …) sind die bisherigen. */
    inner class Account(p: String) {
        var clientId: String by StrPref("${p}ClientId")
        var secret: String by StrPref("${p}Secret")
        var access: String by StrPref("${p}Access")
        var refresh: String by StrPref("${p}Refresh")
        var athlete: String by StrPref("${p}Athlete")
        var scope: String by StrPref("${p}Scope")
        private val expiresKey = "${p}Expires"
        var expires: Long
            get() = sp.getLong(expiresKey, 0L)
            set(v) = sp.edit().putLong(expiresKey, v).apply()
        private val autoKey = "${p}Auto"
        var auto: Boolean
            get() = sp.getBoolean(autoKey, true)
            set(v) = sp.edit().putBoolean(autoKey, v).apply()
    }

    /** Von einem Dienst übernommene Fahrten/Routen ("a123" bzw. "r456"), um sie in der Auswahl zu kennzeichnen */
    fun imported(service: String): Set<String> = sp.getStringSet("${service}Imported", emptySet())!!.toSet()
    fun addImported(service: String, key: String) = sp.edit().putStringSet("${service}Imported", imported(service) + key).apply()

    /** gemerkte Geräte je Rolle */
    fun devices(role: String): Set<String> = sp.getStringSet("dev_$role", emptySet())!!.toSet()
    fun setDevices(role: String, s: Set<String>) = sp.edit().putStringSet("dev_$role", s).apply()

    /** vom Trainer einmal gelesener Regelbereich „min–max“ in W */
    fun powerRange(address: String): String? = sp.getString("range_$address", null)
    fun setPowerRange(address: String, r: String) = sp.edit().putString("range_$address", r).apply()

    fun deviceName(address: String): String? = sp.getString("name_$address", null)
    fun setDeviceName(address: String, name: String) = sp.edit().putString("name_$address", name).apply()

    /** Zwischenspeicher für Streckenkennzahlen: "größe;länge;höhenmeter" */
    fun routeMeta(file: String): String? = sp.getString("meta_$file", null)
    fun setRouteMeta(file: String, v: String?) = sp.edit().apply { if (v == null) remove("meta_$file") else putString("meta_$file", v) }.apply()

    private inner class FloatPref(val key: String, val def: Float) {
        operator fun getValue(t: Any?, p: Any?) = sp.getFloat(key, def)
        operator fun setValue(t: Any?, p: Any?, v: Float) = sp.edit().putFloat(key, v).apply()
    }
    private inner class StrPref(val key: String) {
        operator fun getValue(t: Any?, p: Any?) = sp.getString(key, "")!!
        operator fun setValue(t: Any?, p: Any?, v: String) = sp.edit().putString(key, v).apply()
    }
    private inner class IntPref(val key: String, val def: Int) {
        operator fun getValue(t: Any?, p: Any?) = sp.getInt(key, def)
        operator fun setValue(t: Any?, p: Any?, v: Int) = sp.edit().putInt(key, v).apply()
    }
}

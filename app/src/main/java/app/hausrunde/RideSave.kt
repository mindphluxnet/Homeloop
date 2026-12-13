package app.hausrunde

import android.app.Activity
import android.widget.Toast
import app.hausrunde.sim.Recorder

// Fahrt oder Training speichern

/** Aufzeichnung sichern und gegebenenfalls zu Strava und Rydr schicken. [extra] ergänzt die Kennzahlen. */
internal fun Activity.saveRide(rec: Recorder?, demo: Boolean, extra: (org.json.JSONObject) -> Unit = {}) {
    val saved = try { rec?.save(this) } catch (e: Exception) { Toast.makeText(this, str(R.string.save_failed, e.message.orEmpty()), Toast.LENGTH_LONG).show(); null }
    if (saved == null) { Toast.makeText(this, str(R.string.nothing_to_save), Toast.LENGTH_SHORT).show(); return }
    Toast.makeText(this, str(R.string.saved_download, saved.name), Toast.LENGTH_LONG).show()
    extra(saved.meta)
    Hub.rides.add(saved.name, saved.tcx, saved.meta)
    // Demo-Fahrten nicht automatisch – lassen sich aber in „Fahrten“ per Hand hochladen
    if (!demo) for (st in Hub.services) if (st.configured && st.auto) st.queue(saved.name)
}

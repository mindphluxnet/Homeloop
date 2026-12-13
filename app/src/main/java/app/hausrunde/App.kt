package app.hausrunde

import android.app.Application
import android.content.Context

/** Prozessstart: merkt sich den App-Kontext, damit Texte auch außerhalb der Activities übersetzt werden können. */
class App : Application() {
    override fun onCreate() { super.onCreate(); ctx = this }

    companion object {
        lateinit var ctx: Context; private set
    }
}

/** Text in der Sprache des Geräts: values/ (englisch, Standard), values-de/ (deutsch) */
fun str(id: Int, vararg args: Any): String = if (args.isEmpty()) App.ctx.getString(id) else App.ctx.getString(id, *args)

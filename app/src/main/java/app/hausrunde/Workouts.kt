package app.hausrunde

import android.app.AlertDialog
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.widget.ImageView
import app.hausrunde.ui.WorkoutChart
import app.hausrunde.workout.WorkoutData
import java.util.Locale

// Trainingsgrafik gespeicherter Fahrten: ansehen und als Bild teilen

object Workouts {
    fun isTest(r: Rides.Ride) = r.meta.has("test") || r.title.startsWith("Rampentest")

    fun hasChart(r: Rides.Ride) = isTest(r) || r.meta.has("training")

    fun data(r: Rides.Ride): WorkoutData? =
        (r.meta.optJSONObject("test") ?: r.meta.optJSONObject("training"))?.let { WorkoutData.from(it) }
            ?: WorkoutData.fromTcx(r.tcx.readText())

    /**
     * Bild mit Kopfzeile (Ergebnis) und Grafik. Format wie im Strava-Feed (etwa 1,55 : 1; 16:9 wurde dort links und
     * rechts beschnitten), dazu ein Rand für Ansichten, die noch etwas enger schneiden.
     */
    fun image(r: Rides.Ride, d: WorkoutData): Bitmap {
        val b = Bitmap.createBitmap(1920, 1240, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(28, 30, 34))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 60f; typeface = Typeface.DEFAULT_BOLD }
        c.drawText(d.name ?: str(R.string.ramp_test), 120f, 130f, p)
        p.typeface = Typeface.DEFAULT; p.textSize = 34f; p.color = Color.LTGRAY
        c.drawText(java.text.SimpleDateFormat(str(R.string.date_time), Locale.getDefault()).format(java.util.Date(r.start)) +
            if (r.meta.optBoolean("demo")) "  (Demo)" else "", 120f, 180f, p)
        val maxHr = d.hr.maxOrNull() ?: 0
        val values = listOfNotNull(
            if (d.plan != null && d.avgPower > 0) str(R.string.avg_power) to "${d.avgPower} W" else null,
            if (d.plan != null && d.normalizedPower > 0) "Normalized Power" to "${d.normalizedPower} W" else null,
            if (d.result > 0) "FTP" to "${d.result} W" else null,
            if (d.best > 0) str(R.string.best_minute) to "${d.best} W" else null,
            if (maxHr > 0) str(R.string.max_hr) to "$maxHr" else null,
        )
        p.textAlign = Paint.Align.RIGHT
        var right = 1800f
        for ((label, value) in values.reversed()) {
            p.typeface = Typeface.DEFAULT_BOLD; p.textSize = 64f; p.color = Color.WHITE
            c.drawText(value, right, 134f, p)
            var width = p.measureText(value)
            p.typeface = Typeface.DEFAULT; p.textSize = 28f; p.color = Color.LTGRAY
            c.drawText(label, right, 180f, p)
            width = maxOf(width, p.measureText(label))
            right -= width + 70f
        }
        WorkoutChart.draw(c, RectF(90f, 230f, 1830f, 1170f), d, 2.4f)
        return b
    }

    /** nach Bilder/Homeloop/ speichern (ersetzt ein früheres Bild derselben Fahrt) */
    fun store(activity: android.app.Activity, name: String, image: Bitmap): Uri {
        val cr = activity.contentResolver
        val dir = Environment.DIRECTORY_PICTURES + "/Homeloop/"
        val all = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        try {
            cr.delete(all, "${MediaStore.Images.Media.DISPLAY_NAME} = ? AND ${MediaStore.Images.Media.RELATIVE_PATH} = ?", arrayOf(name, dir))
        } catch (_: Exception) {}
        val uri = cr.insert(all, ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, dir)
        }) ?: throw java.io.IOException(str(R.string.img_create_failed))
        cr.openOutputStream(uri)!!.use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return uri
    }
}

internal fun MainActivity.showWorkoutChart(r: Rides.Ride) {
    worker.execute {
        val image = try { Workouts.data(r)?.let { Workouts.image(r, it) } } catch (e: Exception) { ble.log("Trainingsgrafik: $e"); null }
        main.post {
            if (isDestroyed) return@post
            if (image == null) { toast(str(R.string.no_chart)); return@post }
            val view = ImageView(this).apply { setImageBitmap(image); adjustViewBounds = true; setPadding(dp(8), dp(8), dp(8), 0) }
            AlertDialog.Builder(this).setView(view)
                .setPositiveButton(str(if (r.activityId(Strava.STRAVA) != null) R.string.save_and_open else R.string.save_image)) { _, _ ->
                    saveImage(r, image)
                }
                .setNeutralButton(str(R.string.share)) { _, _ -> shareImage(imageName(r), image) }
                .setNegativeButton(str(R.string.close), null).show()
        }
    }
}

private fun imageName(r: Rides.Ride) = r.name.removeSuffix(".tcx") + ".png"

/**
 * In die Galerie speichern und die Aktivität auf Strava öffnen: dort „bearbeiten“ → Medien hinzufügen. (Über „Teilen“
 * legt Strava einen eigenen Beitrag an, statt das Bild an die Fahrt zu hängen.)
 */
private fun MainActivity.saveImage(r: Rides.Ride, image: Bitmap) {
    try {
        Workouts.store(this, imageName(r), image)
        val id = r.activityId(Strava.STRAVA)
        if (id == null) toast(str(R.string.saved_gallery))
        else {
            toast(str(R.string.image_saved_strava))
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Hub.strava.activityUrl(id))))
        }
    } catch (e: Exception) { toast(str(R.string.save_failed, e.message.orEmpty())) }
}

private fun MainActivity.shareImage(name: String, image: Bitmap) {
    try {
        val uri = Workouts.store(this, name, image)
        toast(str(R.string.saved_pictures, name))
        val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(name, uri)
        startActivity(Intent.createChooser(send, str(R.string.share_image)))
    } catch (e: Exception) { toast(str(R.string.share_failed, e.message.orEmpty())) }
}

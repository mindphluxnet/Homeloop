package app.hausrunde.route

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream

/** Rohpunkt einer Aufzeichnung; ele = NaN, wenn unbekannt. */
class RawPoint(val lat: Double, val lon: Double, val ele: Double)

object GpxParser {
    fun parse(input: InputStream): List<RawPoint> {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(input, null)
        val trk = ArrayList<RawPoint>()
        val rte = ArrayList<RawPoint>()
        var curLat = 0.0
        var curLon = 0.0
        var curEle = Double.NaN
        var inPoint: String? = null
        var inEle = false
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    val n = localName(p.name)
                    if (n == "trkpt" || n == "rtept") {
                        inPoint = n
                        curLat = p.getAttributeValue(null, "lat")?.toDoubleOrNull() ?: Double.NaN
                        curLon = p.getAttributeValue(null, "lon")?.toDoubleOrNull() ?: Double.NaN
                        curEle = Double.NaN
                    } else if (n == "ele" && inPoint != null) inEle = true
                }
                XmlPullParser.TEXT -> if (inEle) curEle = p.text.trim().toDoubleOrNull() ?: Double.NaN
                XmlPullParser.END_TAG -> {
                    val n = localName(p.name)
                    if (n == "ele") inEle = false
                    else if (n == inPoint) {
                        if (!curLat.isNaN() && !curLon.isNaN()) {
                            (if (n == "trkpt") trk else rte).add(RawPoint(curLat, curLon, curEle))
                        }
                        inPoint = null
                    }
                }
            }
            ev = p.next()
        }
        return if (trk.isNotEmpty()) trk else rte
    }

    private fun localName(n: String): String = n.substringAfter(':')
}

package app.hausrunde.render

/** Wachsende Liste ohne Boxing (Rasterzellen der Straßen- und Wegeindizes) */
internal class LongList(cap: Int = 8) {
    var a = LongArray(cap); var n = 0
    fun add(v: Long) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }
    val size get() = n
    operator fun iterator() = object : LongIterator() {
        var i = 0
        override fun hasNext() = i < n
        override fun nextLong() = a[i++]
    }
}

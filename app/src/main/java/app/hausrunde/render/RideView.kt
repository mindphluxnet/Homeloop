package app.hausrunde.render

/** Was der Renderer von der Fahrt wissen muss (wird vom GL-Thread gelesen). */
interface RideView {
    val distance: Double
    val speed: Double
    val cadence: Double
    val power: Double
    /** Wind in 10 m Höhe (m/s, x = Ost, z = Süd) */
    val windX: Double
    val windZ: Double
    /** Bewölkung 0..1 */
    val cloud: Double
    /** Ampel, auf die der Fahrer zufährt (Streckenmeter, NaN = keine), und ihr Zustand (0 grün, 1 rot, 2 rot-gelb) */
    val signalAt: Double get() = Double.NaN
    val signalState: Int get() = 0
}

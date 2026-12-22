package net.interstellarai.leavenow.tfl

/** The names are stored in the saved-stops database: renaming one needs a migration. */
enum class TransportMode(val tflId: String, val label: String, val defaultEntryOverheadSeconds: Int) {
    BUS("bus", "Bus", 0),
    TUBE("tube", "Tube", 90),
    OVERGROUND("overground", "Overground", 0),
    ELIZABETH_LINE("elizabeth-line", "Elizabeth line", 0),
    DLR("dlr", "DLR", 0),
}

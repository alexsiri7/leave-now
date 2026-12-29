package net.interstellarai.leavenow.tfl

/** The names are stored in the saved-stops database: renaming one needs a migration. */
enum class TransportMode(val tflId: String, val defaultEntryOverheadSeconds: Int) {
    BUS("bus", 0),
    TUBE("tube", 90),
    OVERGROUND("overground", 0),
    ELIZABETH_LINE("elizabeth-line", 0),
    DLR("dlr", 0),
}

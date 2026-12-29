package net.interstellarai.leavenow.map

import platform.UIKit.UIImage
import platform.UIKit.UIView

/** One MapLibre map. Made in Swift, because MapLibre is a Swift package, which Kotlin cannot use itself. */
interface IphoneMap {
    val view: UIView

    /** Takes the place of all that was shown. The map tells when it [IphoneMapListener.styleLoaded]. */
    fun showStyle(json: String)

    /** Of the style, which must have loaded. */
    fun fillSource(id: String, geoJson: String)

    /** Of the style, which must have loaded. */
    fun addImage(image: UIImage, id: String)

    /** Of the style, which must have loaded. */
    fun removeImage(id: String)

    /** Moves so that this area is clear of the edges, which are in points. */
    fun showArea(area: MapCamera, left: Double, top: Double, right: Double, bottom: Double)
}

interface IphoneMapListener {
    fun styleLoaded()

    fun movedByUser()
}

interface IphoneMaps {
    fun make(listener: IphoneMapListener, lowestZoom: Double, highestZoom: Double): IphoneMap
}

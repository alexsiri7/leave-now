import MapLibre
import Shared
import UIKit

/// Gives the shared code its maps. All that they draw is decided there.
final class Maps: IphoneMaps {
    func make(listener: IphoneMapListener, lowestZoom: Double, highestZoom: Double) -> IphoneMap {
        Map(listener: listener, lowestZoom: lowestZoom, highestZoom: highestZoom)
    }
}

private final class ResizingMapView: MLNMapView {
    var onResize: () -> Void = {}
    private var lastSize = CGSize.zero

    override func layoutSubviews() {
        super.layoutSubviews()
        if bounds.size == lastSize { return }
        lastSize = bounds.size
        onResize()
    }
}

private final class Map: NSObject, IphoneMap, MLNMapViewDelegate {
    /// Weak, because it keeps this map, and neither would go away.
    private weak var listener: IphoneMapListener?
    private let map: ResizingMapView
    /// Shows the area that was last asked for. Nil once the user has moved the map.
    private var fitArea: (() -> Void)?

    var view: UIView { map }

    init(listener: IphoneMapListener, lowestZoom: Double, highestZoom: Double) {
        self.listener = listener
        // Without a style of its own, MapLibre would ask its server for one.
        map = ResizingMapView(frame: .zero, styleJSON: #"{"version": 8, "sources": {}, "layers": []}"#)
        super.init()
        map.minimumZoomLevel = lowestZoom
        map.maximumZoomLevel = highestZoom
        // The shared code already counts the status bar in the edges that it gives.
        map.automaticallyAdjustsContentInset = false
        map.isRotateEnabled = false
        map.isPitchEnabled = false
        map.compassView.isHidden = true
        map.logoView.isHidden = true
        // The app has its own button for this.
        map.attributionButton.isHidden = true
        // Its own description is about MapLibre.
        map.accessibilityElementsHidden = true
        map.delegate = self
        // Its size decides the zoom, and Compose may give it one only after asking for the area.
        map.onResize = { [weak self] in self?.fitArea?() }
    }

    func showStyle(json: String) { map.styleJSON = json }

    func fillSource(id: String, geoJson: String) {
        let source = map.style?.source(withIdentifier: id) as? MLNShapeSource
        source?.shape = try? MLNShape(data: Data(geoJson.utf8), encoding: String.Encoding.utf8.rawValue)
    }

    func addImage(image: UIImage, id: String) { map.style?.setImage(image, forName: id) }

    func removeImage(id: String) { map.style?.removeImage(forName: id) }

    func showArea(area: MapCamera, left: Double, top: Double, right: Double, bottom: Double) {
        let bounds = MLNCoordinateBounds(
            sw: CLLocationCoordinate2D(latitude: area.southWest.latitude, longitude: area.southWest.longitude),
            ne: CLLocationCoordinate2D(latitude: area.northEast.latitude, longitude: area.northEast.longitude)
        )
        fitArea = { [weak map] in
            guard let map, !map.bounds.isEmpty else { return }
            map.setVisibleCoordinateBounds(
                bounds,
                edgePadding: UIEdgeInsets(top: top, left: left, bottom: bottom, right: right),
                animated: false,
                completionHandler: nil
            )
        }
        fitArea?()
    }

    func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
        // Not for the empty one that the map starts with.
        if !style.sources.isEmpty { listener?.styleLoaded() }
    }

    func mapView(_ mapView: MLNMapView, regionWillChangeWith reason: MLNCameraChangeReason, animated: Bool) {
        let byHand: MLNCameraChangeReason = [
            .gesturePan, .gesturePinch, .gestureZoomIn, .gestureZoomOut, .gestureOneFingerZoom,
        ]
        if reason.isDisjoint(with: byHand) { return }
        fitArea = nil
        listener?.movedByUser()
    }
}

import Testing

@testable import CarlosCore

struct MapGeometryTests {
    let lisbon = GeoPoint(lat: 38.7126, lng: -9.13)
    let belem = GeoPoint(lat: 38.6916, lng: -9.216)
    let sintra = GeoPoint(lat: 38.7876, lng: -9.3904)
    let tokyo = GeoPoint(lat: 35.6764, lng: 139.6993)
    let honolulu = GeoPoint(lat: 21.3069, lng: -157.8583)

    @Test func routeBendsBetweenStopsAndEndsOnThem() {
        let route = MapGeometry.route([lisbon, sintra, belem])
        #expect(route.count == 2)
        #expect(route[0].first == lisbon)
        #expect(route[0].last == sintra)
        let middle = route[0][route[0].count / 2]
        #expect(abs(middle.lat - (lisbon.lat + sintra.lat) / 2) > 0.001)
    }

    @Test func routeNeedsTwoDifferentPlaces() {
        #expect(MapGeometry.route([]).isEmpty)
        #expect(MapGeometry.route([lisbon]).isEmpty)
        #expect(MapGeometry.route([lisbon, lisbon]).isEmpty)
    }

    @Test func routeCrossesTheDateLineTheShortWay() {
        let curve = MapGeometry.route([tokyo, honolulu])[0]
        #expect(zip(curve, curve.dropFirst()).allSatisfy { $1.lng > $0.lng && $1.lng - $0.lng < 10 })
        #expect(abs(curve[curve.count - 1].lng - (honolulu.lng + 360)) < 1e-9)
    }

    @Test func framingKeepsToTheSideOfTheWorldWithTheStops() throws {
        let camera = try #require(MapGeometry.frame([tokyo, honolulu], width: 340, height: 390))
        #expect(abs(camera.lng) > 160)
        #expect(camera.zoom > 1)
    }

    @Test func framingOfOneSpotNoneAndHundreds() throws {
        #expect(MapGeometry.frame([], width: 340, height: 390) == nil)
        #expect(MapGeometry.frame([lisbon, lisbon], width: 340, height: 390)?.zoom == 13)
        let many = (0..<500).map { GeoPoint(lat: -80 + Double($0) * 0.3, lng: -180 + Double($0) * 0.7) }
        let camera = try #require(MapGeometry.frame(many, width: 340, height: 390))
        #expect((0...15).contains(camera.zoom))
        #expect((-85...85).contains(camera.lat))
        #expect((-180...180).contains(camera.lng))
        #expect(MapGeometry.frame([lisbon, sintra], width: 0, height: 0)?.zoom.isFinite == true)
    }

    @Test func nearbyStopsShareAStickerUntilCloserIn() {
        let points = [lisbon, belem, sintra]
        #expect(MapGeometry.group(points, zoom: 5) == [[0, 1, 2]])
        #expect(MapGeometry.group(points, zoom: 13).count == 3)
        #expect(MapGeometry.separable(points, zoom: 5))
        // The same hotel on two days cannot be told apart by coming closer.
        #expect(!MapGeometry.separable([lisbon, lisbon], zoom: 5))
        #expect(MapGeometry.group(points, zoom: 5, order: [2, 0, 1]) == [[2, 0, 1]])
    }

    @Test func groupingWorksAcrossTheDateLine() {
        let points = [GeoPoint(lat: 0, lng: 179.999), GeoPoint(lat: 0, lng: -179.999)]
        #expect(MapGeometry.group(points, zoom: 10).count == 1)
    }
}

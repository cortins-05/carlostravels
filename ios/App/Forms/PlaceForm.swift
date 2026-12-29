import CarlosCore
import CarlosStore
import CoreLocation
import SwiftUI

struct PlaceForm: View {
    let record: CarlosCore.Record<Place>?
    @Environment(AppModel.self) var model
    @State var name: String
    @State var comment: String
    @State var day: String
    @State var coordinate: CLLocationCoordinate2D?
    @State var location = LocationProvider()
    @State var locating = false
    @State var locationFailed = false
    /// Bumped to move the map to a coordinate not chosen by tapping it.
    @State var recentre = 0

    init(record: CarlosCore.Record<Place>?, day: String) {
        self.record = record
        _name = State(initialValue: record?.value.name ?? "")
        _comment = State(initialValue: record?.value.comment ?? "")
        _day = State(initialValue: record?.value.day ?? day)
        _coordinate = State(initialValue: record.map {
            CLLocationCoordinate2D(latitude: $0.value.lat, longitude: $0.value.lng)
        })
    }

    private var trimmed: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }

    private var startPoint: CLLocationCoordinate2D? {
        if let coordinate { return coordinate }
        guard let last = model.tripState.map(Stops.of)?.last else { return nil }
        return CLLocationCoordinate2D(latitude: last.lat, longitude: last.lng)
    }

    var body: some View {
        EditScaffold(
            title: record == nil ? "Nuevo lugar" : "Lugar", canSave: !trimmed.isEmpty && coordinate != nil,
            deleteLabel: record == nil ? nil : "Borrar el lugar", save: save, delete: delete
        ) {
            Section {
                TextField("Nombre del lugar", text: $name)
                TextField("Comentario (opcional)", text: $comment, axis: .vertical)
                DayPicker(title: "Día", day: $day)
            }
            Section {
                PointPickerMap(coordinate: $coordinate, start: startPoint, recentre: recentre)
                    .frame(height: 280)
                    .listRowInsets(EdgeInsets())
                Button(locating ? "Buscando..." : "Usar mi ubicación", action: locate).disabled(locating)
                if locationFailed {
                    Text("No se ha podido obtener tu ubicación. Toca el mapa para elegir el punto.")
                        .foregroundStyle(Theme.berry)
                }
            } header: {
                Text("Toca el mapa para marcar el sitio")
            } footer: {
                Text(coordinate.map {
                    String(format: "Punto elegido: %.5f, %.5f", $0.latitude, $0.longitude)
                } ?? "Sin punto elegido")
            }
        }
    }

    private func locate() {
        locating = true
        locationFailed = false
        Task {
            if let position = await location.current() {
                coordinate = CLLocationCoordinate2D(latitude: position.lat, longitude: position.lng)
                recentre += 1
            } else {
                locationFailed = true
            }
            locating = false
        }
    }

    private func save() -> Bool {
        guard let state = model.tripState, let coordinate else { return false }
        let note = comment.trimmingCharacters(in: .whitespacesAndNewlines)
        let place = Place(
            authorId: record?.value.authorId ?? state.myMemberId, name: trimmed,
            lat: coordinate.latitude, lng: coordinate.longitude,
            visitedAt: record?.value.visitedAt ?? instant(on: day), day: day,
            comment: note.isEmpty ? nil : note)
        return model.save {
            [try .put(EntityType.place, tripId: state.trip.id, id: record?.id ?? newID(), place)]
        }
    }

    private func delete() -> Bool {
        guard let record else { return false }
        return model.delete(EntityType.place, tripId: record.tripId, id: record.id)
    }
}

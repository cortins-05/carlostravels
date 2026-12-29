import CarlosCore
import CarlosStore
import CoreLocation
import PhotosUI
import SwiftUI
import UIKit

struct PlaceForm: View {
    let record: CarlosCore.Record<Place>?
    @Environment(\.colorScheme) private var colorScheme
    @Environment(AppModel.self) var model
    @State var name: String
    @State var comment: String
    @State var day: String
    @State var coordinate: CLLocationCoordinate2D?
    @State var location = LocationProvider()
    @State var locating = false
    @State var locationFailed: String?
    /// The point was filled in by the phone's own position.
    @State var here = false
    /// What the form offered by itself: leaving without touching it discards nothing.
    @State var offered: CLLocationCoordinate2D?
    @State var picked: [PhotosPickerItem] = []
    @State var shots: [FormShot] = []
    @State var takingPhoto = false
    @State var shotNotice: String?
    /// Bumped to move the map to a coordinate not chosen by tapping it.
    @State var recentre = 0
    private let initialDay: String

    init(record: CarlosCore.Record<Place>?, day: String) {
        self.record = record
        _name = State(initialValue: record?.value.name ?? "")
        _comment = State(initialValue: record?.value.comment ?? "")
        _day = State(initialValue: record?.value.day ?? day)
        initialDay = record?.value.day ?? day
        _coordinate = State(initialValue: Self.point(of: record))
    }

    /// Nil when the stored position cannot be shown on a map, as another phone may send.
    private static func point(of record: CarlosCore.Record<Place>?) -> CLLocationCoordinate2D? {
        guard let place = record?.value, PhotoMetadata.isRealPosition(lat: place.lat, lng: place.lng)
        else { return nil }
        return CLLocationCoordinate2D(latitude: place.lat, longitude: place.lng)
    }

    private var dirty: Bool {
        let initial = Self.point(of: record) ?? offered
        return name != (record?.value.name ?? "") || comment != (record?.value.comment ?? "") || day != initialDay
            || coordinate?.latitude != initial?.latitude || coordinate?.longitude != initial?.longitude
            || !picked.isEmpty || !shots.isEmpty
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
            deleteLabel: record == nil ? nil : "Borrar el lugar", dirty: dirty, save: save, delete: delete
        ) {
            Section {
                TextField("Nombre del lugar", text: $name)
                TextField("Comentario (opcional)", text: $comment, axis: .vertical)
                DayPicker(title: "Día", day: $day)
            }
            Section {
                PointPickerMap(
                    coordinate: $coordinate, start: startPoint, recentre: recentre, dark: colorScheme == .dark)
                    .frame(height: 280)
                    .listRowInsets(EdgeInsets())
                Button(locating ? "Buscando tu ubicación…" : "Usar mi ubicación actual", action: locate)
                    .disabled(locating)
                if let locationFailed {
                    Text(locationFailed).foregroundStyle(Theme.berryAccent)
                }
            } header: {
                Text("Toca el mapa para marcar el sitio")
            } footer: {
                Text(coordinate.map {
                    String(format: here ? "Tu ubicación actual: %.5f, %.5f" : "Punto elegido: %.5f, %.5f",
                           $0.latitude, $0.longitude)
                } ?? "Sin punto elegido")
            }
            photoSection
        }
        .onChange(of: coordinate?.latitude) { here = false }
        .task {
            // A new place suggests where the phone is.
            if record == nil && coordinate == nil { locate() }
        }
        .fullScreenCover(isPresented: $takingPhoto) {
            CameraView { data, ext in
                shots.append(FormShot(data: data, ext: ext))
                // In the library from the start, so that leaving the form does not lose it.
                Task {
                    if await !PhotoLibrary.save(data: data) {
                        shotNotice = "La foto no se ha podido copiar a tu fototeca: guarda el lugar para no perderla."
                    }
                }
            }
        }
    }

    private var existing: [CarlosCore.Record<Photo>] {
        guard let record else { return [] }
        return model.tripState?.photos(at: record.id) ?? []
    }

    private var photoSection: some View {
        Section("Fotos del lugar (opcional)") {
            if !existing.isEmpty || !picked.isEmpty || !shots.isEmpty {
                ScrollView(.horizontal) {
                    HStack(spacing: 10) {
                        ForEach(existing) { photo in
                            LocalImage(url: model.files.thumbnail(photo.value.mediaId), maxPixel: 240)
                                .modifier(SmallPrint(label: photo.value.caption ?? "Foto del lugar"))
                        }
                        ForEach(picked, id: \.self) { item in
                            PickedThumbnail(item: item).modifier(SmallPrint(label: "Foto por añadir"))
                                .overlay(alignment: .topTrailing) { drop { picked.removeAll { $0 == item } } }
                        }
                        ForEach(shots) { shot in
                            ShotThumbnail(data: shot.data).modifier(SmallPrint(label: "Foto por añadir"))
                                .overlay(alignment: .topTrailing) { drop { shots.removeAll { $0.id == shot.id } } }
                        }
                    }
                }
            }
            let count = picked.count + shots.count
            if count > 0 {
                Text(count == 1 ? "1 foto por añadir. Se guardará con el lugar."
                     : "\(count) fotos por añadir. Se guardarán con el lugar.")
                    .foregroundStyle(Theme.muted)
            }
            PhotosPicker(selection: $picked, matching: .images, preferredItemEncoding: .current) {
                Text("Elegir fotos")
            }
            Button("Hacer una foto") { takingPhoto = true }
            if let shotNotice { Text(shotNotice).foregroundStyle(Theme.berryAccent) }
        }
    }

    private func drop(_ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: "xmark.circle.fill").font(.title3).foregroundStyle(Theme.tealAccent)
                .frame(width: 44, height: 44)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Quitar esta foto")
    }

    private func locate() {
        locating = true
        locationFailed = nil
        let before = coordinate
        Task {
            let position = await location.current()
            locating = false
            // Never over a point the person chose meanwhile.
            guard coordinate?.latitude == before?.latitude, coordinate?.longitude == before?.longitude else { return }
            guard let position else {
                locationFailed = location.refused
                    ? "Sin permiso de ubicación. Marca el punto en el mapa o actívalo en Ajustes."
                    : "No se ha podido saber dónde estás: quizá la ubicación está apagada o no hay señal. Marca el punto en el mapa."
                return
            }
            let found = CLLocationCoordinate2D(latitude: position.lat, longitude: position.lng)
            if record == nil && before == nil { offered = found }
            coordinate = found
            recentre += 1
            // After the change handler of `coordinate`, which clears it.
            Task { here = true }
        }
    }

    private func save() -> Bool {
        guard let state = model.tripState, let coordinate else { return false }
        let note = comment.trimmingCharacters(in: .whitespacesAndNewlines)
        let place = Place(
            authorId: record?.value.authorId ?? state.myMemberId, name: trimmed,
            lat: coordinate.latitude, lng: coordinate.longitude,
            visitedAt: record.map { $0.value.day == day ? $0.value.visitedAt
                : CalendarDay.moving($0.value.visitedAt, to: day) } ?? instant(on: day),
            day: day, comment: note.isEmpty ? nil : note)
        let id = record?.id ?? newID()
        let tripId = state.trip.id
        // Its photos follow it to another day.
        var moved: [(String, Photo)] = []
        if let old = record, old.value.day != day {
            for item in state.photos(at: id) {
                var photo = item.value
                photo.move(to: day)
                moved.append((item.id, photo))
            }
        }
        let saved = model.save {
            [try .put(EntityType.place, tripId: tripId, id: id, place)]
                + (try moved.map { try .put(EntityType.photo, tripId: tripId, id: $0.0, $0.1) })
        }
        // Only once the place is stored: photos cannot belong to nothing.
        if saved {
            let spot = PhotoPlace(id: id, day: day, lat: place.lat, lng: place.lng)
            model.addPhotos(picked, tripId: tripId, day: day, place: spot)
            model.addFormShots(shots, tripId: tripId, place: spot)
        }
        return saved
    }

    private func delete() -> Bool {
        guard let record else { return false }
        return model.delete(EntityType.place, tripId: record.tripId, id: record.id)
    }
}

/// A small print with its white edge, like those of the diary.
private struct SmallPrint: ViewModifier {
    let label: String

    func body(content: Content) -> some View {
        content.frame(width: 92, height: 92).clipped()
            .padding(6)
            .background(Theme.photoFrame)
            .accessibilityElement()
            .accessibilityLabel(label)
    }
}

private struct PickedThumbnail: View {
    let item: PhotosPickerItem
    @State var image: UIImage?

    var body: some View {
        Theme.tabIdle
            .overlay { if let image { Image(uiImage: image).resizable().scaledToFill() } }
            .task {
                guard let data = try? await item.loadTransferable(type: Data.self) else { return }
                image = await UIImage(data: data)?.byPreparingThumbnail(ofSize: CGSize(width: 320, height: 320))
            }
    }
}

private struct ShotThumbnail: View {
    let data: Data
    @State var image: UIImage?

    var body: some View {
        Theme.tabIdle
            .overlay { if let image { Image(uiImage: image).resizable().scaledToFill() } }
            .task {
                image = await UIImage(data: data)?.byPreparingThumbnail(ofSize: CGSize(width: 320, height: 320))
            }
    }
}

import CarlosCore
import PhotosUI
import SwiftUI

/// "Añadir al diario": Foto, Nota, Lugar, Gasto.
struct AddSheet: View {
    let day: String
    @Binding var sheet: TripSheet?
    @Environment(AppModel.self) var model
    @Environment(\.dismiss) var dismiss
    @State var selection: [PhotosPickerItem] = []
    @State var takingPhoto = false
    @State var location = LocationProvider()

    var body: some View {
        NavigationStack {
            List {
                Group {
                    Section("Foto") {
                        // `.current` keeps the file as it is: HEIC is not converted.
                        PhotosPicker(selection: $selection, matching: .images, preferredItemEncoding: .current) {
                            Label("Elegir de la galería", systemImage: "photo.on.rectangle")
                        }
                        Button {
                            location.requestPermission()
                            takingPhoto = true
                        } label: {
                            row("Hacer una foto", "camera")
                        }
                    }
                    Section {
                        Button { sheet = .note(nil, day: day) } label: { row("Nota", "note.text") }
                        Button { sheet = .place(nil, day: day) } label: { row("Lugar", "mappin.and.ellipse") }
                        Button { sheet = .expense(ExpenseDraft(day: day)) } label: { row("Gasto", "eurosign.circle") }
                    }
                }
                .listRowBackground(Theme.cardRaised)
            }
            .themedForm()
            .navigationTitle("Añadir al diario")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } }
            }
        }
        .presentationDetents([.medium, .large])
        .onChange(of: selection) { _, items in
            guard !items.isEmpty, let tripId = model.openTripId else { return }
            model.addPhotos(items, tripId: tripId, day: day)
            dismiss()
        }
        .fullScreenCover(isPresented: $takingPhoto) {
            CameraView { data, ext in
                guard let tripId = model.openTripId else { return }
                // The photo is saved at once; the position joins it when it arrives.
                let position = Task { await location.current() }
                model.addCameraShot(data, ext: ext, position: position, tripId: tripId, day: day)
                dismiss()
            }
        }
    }

    private func row(_ title: String, _ symbol: String) -> some View {
        Label(title, systemImage: symbol).appFont(.bold, 17).foregroundStyle(Theme.ink)
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
    }
}

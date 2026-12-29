import PhotosUI
import SwiftUI

/// A photo of a ticket, from the camera or the library. Only the reduced version is kept.
struct TicketCapture: View {
    struct Shot {
        var data: Data
        var ext: String
    }

    @Environment(AppModel.self) var model
    @Environment(\.dismiss) var dismiss
    @State var item: PhotosPickerItem?
    @State var camera = false
    @State var working = false
    /// A camera shot exists nowhere else until it is saved.
    @State var shot: Shot?
    @State var failed = false
    @State var confirmingDiscard = false
    @State var libraryResult: String?

    var body: some View {
        NavigationStack {
            List {
                Group {
                    if failed {
                        Section {
                            Text(shot == nil
                                ? "No se ha podido guardar el ticket. Comprueba que queda espacio libre y vuelve a elegirlo."
                                : "No se ha podido guardar el ticket. La foto sigue aquí: libera espacio y reintenta.")
                                .foregroundStyle(Theme.berryAccent)
                            if let shot {
                                Button("Reintentar") { save(shot) }.frame(minHeight: 44)
                                Button("Guardar la foto en la fototeca") { copyToLibrary(shot) }.frame(minHeight: 44)
                                if let libraryResult { Text(libraryResult) }
                            }
                        }
                    }
                    if shot == nil {
                        Section {
                            Button { camera = true } label: {
                                Label("Hacer foto al ticket", systemImage: "camera").frame(minHeight: 44)
                            }
                            PhotosPicker(selection: $item, matching: .images, preferredItemEncoding: .current) {
                                Label("Elegir de la galería", systemImage: "photo").frame(minHeight: 44)
                            }
                        } footer: {
                            Text(ReceiptReader.isAvailable
                                ? "Se leerá en este iPhone y tú confirmarás el gasto."
                                : "Este iPhone no tiene IA: quedará pendiente y, al rellenarlo, se leerá el texto de la foto.")
                        }
                    }
                    if working { ProgressView("Guardando el ticket") }
                }
                .listRowBackground(Theme.cardRaised)
            }
            .themedForm()
            .disabled(working)
            .navigationTitle("Ticket")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancelar") {
                        if shot == nil { dismiss() } else { confirmingDiscard = true }
                    }
                    .disabled(working)
                    .confirmationDialog(
                        "¿Descartar la foto del ticket?", isPresented: $confirmingDiscard, titleVisibility: .visible
                    ) {
                        Button("Descartar", role: .destructive) { dismiss() }
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .interactiveDismissDisabled(working || shot != nil)
        .onChange(of: item) { _, value in
            guard let value else { return }
            add { try await value.loadTransferable(type: PickedFile.self) }
        }
        .fullScreenCover(isPresented: $camera) {
            CameraView { data, ext in
                let taken = Shot(data: data, ext: ext)
                shot = taken
                save(taken)
            }
        }
    }

    private func save(_ shot: Shot) {
        let files = model.files
        add { try await PhotoImporter.stage(shot.data, ext: shot.ext, files: files) }
    }

    private func copyToLibrary(_ shot: Shot) {
        Task {
            libraryResult = await PhotoLibrary.save(data: shot.data)
                ? "Foto guardada en tu fototeca."
                : "No se ha podido guardar. Revisa el permiso de fotos en Ajustes."
        }
    }

    private func add(_ load: @escaping @MainActor () async throws -> PickedFile?) {
        guard let tripId = model.openTripId else { return }
        working = true
        failed = false
        Task {
            var saved = false
            if let picked = try? await load() {
                saved = await model.addTicket(picked, tripId: tripId)
            }
            working = false
            if saved {
                dismiss()
            } else {
                failed = true
                item = nil
            }
        }
    }
}

import PhotosUI
import SwiftUI

/// A photo of a ticket, from the camera or the library. Only the reduced version is kept.
struct TicketCapture: View {
    @Environment(AppModel.self) var model
    @Environment(\.dismiss) var dismiss
    @State var item: PhotosPickerItem?
    @State var camera = false
    @State var working = false

    var body: some View {
        NavigationStack {
            List {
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
                        : "Este iPhone no lee tickets: quedará pendiente y puedes rellenarlo a mano.")
                }
                if working { ProgressView("Guardando el ticket") }
            }
            .disabled(working)
            .navigationTitle("Ticket")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } }
            }
        }
        .presentationDetents([.medium])
        .onChange(of: item) { _, value in
            guard let value else { return }
            add { try await value.loadTransferable(type: PickedFile.self) }
        }
        .fullScreenCover(isPresented: $camera) {
            CameraView { data, ext in
                let files = model.files
                add { try await PhotoImporter.stage(data, ext: ext, files: files) }
            }
        }
    }

    private func add(_ load: @escaping @MainActor () async throws -> PickedFile?) {
        guard let tripId = model.openTripId else { return }
        working = true
        Task {
            do {
                if let picked = try await load() {
                    await model.addTicket(picked, tripId: tripId)
                } else {
                    model.report("No se ha podido abrir la foto.")
                }
            } catch {
                model.report("No se ha podido abrir la foto.")
            }
            dismiss()
        }
    }
}

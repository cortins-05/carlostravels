import CarlosCore
import CarlosStore
import SwiftUI

struct PhotoDetail: View {
    let photoId: String
    @Environment(AppModel.self) var model
    @State var caption = ""
    @State var day = ""
    @State var loaded = false
    @State var viewingOriginal = false
    @State var fetching = false
    @State var fetchResult: String?
    @State var saveResult: String?

    private var record: CarlosCore.Record<Photo>? { model.tripState?.photos.first { $0.id == photoId } }

    private var dirty: Bool {
        guard loaded, let photo = record?.value else { return false }
        return caption != (photo.caption ?? "") || day != photo.day
    }

    var body: some View {
        EditScaffold(
            title: "Foto", canSave: record != nil, deleteLabel: "Borrar la foto", dirty: dirty,
            save: save, delete: delete
        ) {
            if let photo = record?.value {
                Section {
                    FittedImage(url: model.files.reduced(photo.mediaId))
                    TextField("Pie de foto", text: $caption)
                    DayPicker(title: "Día", day: $day)
                }
                originalSection(photo)
            }
        }
        .onAppear {
            guard !loaded, let photo = record?.value else { return }
            loaded = true
            caption = photo.caption ?? ""
            day = photo.day
        }
    }

    @ViewBuilder
    private func originalSection(_ photo: Photo) -> some View {
        Section("Original") {
            if let original = photo.original {
                let url = model.files.original(photo.mediaId, ext: original.ext)
                if FileManager.default.fileExists(atPath: url.path) {
                    Button("Ver en calidad original") { viewingOriginal = true }
                        .fullScreenCover(isPresented: $viewingOriginal) { OriginalViewer(url: url) }
                    Button("Guardar original") {
                        Task {
                            let saved = await PhotoLibrary.save(file: url)
                            saveResult = saved
                                ? "Original guardado en tu fototeca."
                                : "No se ha podido guardar. Revisa el permiso de fotos en Ajustes."
                        }
                    }
                    if let saveResult { Text(saveResult) }
                    Text(original.bytes.formatted(.byteCount(style: .file))).foregroundStyle(Theme.muted)
                } else if let status = model.status(ofTrip: model.openTripId), status.state.kind != .local {
                    Button(fetching ? "Descargando…" : "Descargar original") {
                        fetching = true
                        fetchResult = nil
                        Task {
                            do {
                                if try await !model.connection(status.id).fetchOriginal(photo.mediaId) {
                                    fetchResult = "Todavía no está subido: el móvil que hizo la foto aún no lo ha enviado."
                                }
                            } catch {
                                fetchResult = await model.connection(status.id).problem(of: error).spanish(status.group.kind)
                            }
                            fetching = false
                        }
                    }
                    .disabled(fetching)
                    if let fetchResult { Text(fetchResult) }
                } else {
                    Text("El original está en el móvil que añadió la foto. Comparte los viajes en Conexión para poder traerlo.")
                }
            } else {
                Text("Esta foto no tiene original guardado.")
            }
        }
    }

    private func save() -> Bool {
        guard let record else { return false }
        var photo = record.value
        let text = caption.trimmingCharacters(in: .whitespacesAndNewlines)
        photo.caption = text.isEmpty ? nil : text
        photo.move(to: day)
        return model.save { [try .put(EntityType.photo, tripId: record.tripId, id: record.id, photo)] }
    }

    /// Only marks the photo as deleted: its files, original included, stay.
    private func delete() -> Bool {
        guard let record else { return false }
        return model.delete(EntityType.photo, tripId: record.tripId, id: record.id)
    }
}

private struct FittedImage: View {
    let url: URL
    @State var image: UIImage?

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image).resizable().scaledToFit().accessibilityLabel("Foto")
            } else {
                Text("La foto todavía no está en este iPhone.").foregroundStyle(Theme.muted)
            }
        }
        .task(id: url) { image = await ImageLoader.load(url, maxPixel: 1600) }
    }
}

/// The original file at full resolution, with pinch to zoom.
struct OriginalViewer: View {
    let url: URL
    @Environment(\.dismiss) var dismiss
    @State var image: UIImage?
    @State var failed = false

    var body: some View {
        ZStack(alignment: .topLeading) {
            Color.black.ignoresSafeArea()
            if let image {
                ZoomableImage(image: image).ignoresSafeArea()
            } else if failed {
                Text("No se ha podido abrir el original.").foregroundStyle(.white)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ProgressView().tint(.white).frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            Button("Cerrar") { dismiss() }
                .appFont(.bold, 17)
                .frame(minWidth: 72, minHeight: 48)
                .foregroundStyle(Theme.teal)
                .background(Theme.onFill, in: Capsule())
                .padding()
        }
        .task {
            image = await Self.decode(url)
            failed = image == nil
        }
    }

    /// Not cached: the decoded original can be a hundred megabytes.
    private nonisolated static func decode(_ url: URL) async -> UIImage? {
        PhotoImporter.downsample(url, maxPixel: 8192).map { UIImage(cgImage: $0) }
    }
}

private struct ZoomableImage: UIViewRepresentable {
    let image: UIImage

    final class Coordinator: NSObject, UIScrollViewDelegate {
        let imageView = UIImageView()
        func viewForZooming(in scrollView: UIScrollView) -> UIView? { imageView }
    }

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> UIScrollView {
        let scroll = UIScrollView()
        scroll.delegate = context.coordinator
        scroll.maximumZoomScale = 12
        let view = context.coordinator.imageView
        view.image = image
        view.contentMode = .scaleAspectFit
        view.isAccessibilityElement = true
        view.accessibilityLabel = "Foto original"
        view.translatesAutoresizingMaskIntoConstraints = false
        scroll.addSubview(view)
        NSLayoutConstraint.activate([
            view.leadingAnchor.constraint(equalTo: scroll.contentLayoutGuide.leadingAnchor),
            view.trailingAnchor.constraint(equalTo: scroll.contentLayoutGuide.trailingAnchor),
            view.topAnchor.constraint(equalTo: scroll.contentLayoutGuide.topAnchor),
            view.bottomAnchor.constraint(equalTo: scroll.contentLayoutGuide.bottomAnchor),
            view.widthAnchor.constraint(equalTo: scroll.frameLayoutGuide.widthAnchor),
            view.heightAnchor.constraint(equalTo: scroll.frameLayoutGuide.heightAnchor),
        ])
        return scroll
    }

    func updateUIView(_ scroll: UIScrollView, context: Context) {}
}

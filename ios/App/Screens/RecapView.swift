import CarlosCore
import SwiftUI
import UIKit

struct SharedFile: Identifiable {
    let url: URL
    var id: URL { url }
}

private struct ShareSheet: UIViewControllerRepresentable {
    let url: URL

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [url], applicationActivities: nil)
    }

    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}

struct RecapView: View {
    let state: TripState
    @Binding var sheet: TripSheet?
    @Environment(AppModel.self) var model
    @State var exporting = false
    @State var shared: SharedFile?
    @State var showingAll = false

    var body: some View {
        ScrollView {
            VStack(spacing: 20) {
                header
                if state.photos.isEmpty {
                    EmptyState(
                        symbol: "photo.on.rectangle.angled", title: "El collage está por hacer",
                        message: "Las fotos del viaje aparecerán aquí.") {
                        Button("Añadir fotos") { sheet = .add(day: state.days.first ?? "") }
                            .buttonStyle(ActionButtonStyle())
                    }
                    .background(Theme.paper, in: RoundedRectangle(cornerRadius: 12))
                } else {
                    collage
                    Button(state.photos.count == 1 ? "Ver la foto" : "Ver las \(state.photos.count) fotos") {
                        showingAll = true
                    }
                    .buttonStyle(ActionButtonStyle(fill: Theme.sun, text: Theme.onSun))
                }
                stats
            }
            .padding(20)
        }
        .background(Theme.teal)
        .onAppear {
            if !state.photos.isEmpty { model.motion.markPlayed("recap") }
        }
        .sheet(isPresented: $showingAll) { AllPhotos(state: state) }
        .sheet(item: $shared) { ShareSheet(url: $0.url) }
    }

    private var header: some View {
        HStack(alignment: .top) {
            VStack(alignment: .leading) {
                Text("Nuestro recuerdo").appFont(.hand, 24).foregroundStyle(Theme.sunOnTeal)
                Text(state.trip.value.name).appFont(.title, 40).foregroundStyle(Theme.onFill)
                    .accessibilityAddTraits(.isHeader)
            }
            Spacer()
            Button(action: export) {
                Group {
                    if exporting {
                        ProgressView().tint(Theme.teal)
                    } else {
                        Image(systemName: "square.and.arrow.up").foregroundStyle(Theme.teal)
                    }
                }
                .frame(width: 48, height: 48)
                .background(Theme.onFill, in: Circle())
            }
            .disabled(exporting)
            .accessibilityLabel("Compartir el recuerdo en PDF")
        }
    }

    /// One picture per day, then the rest, up to six.
    private var highlights: [CarlosCore.Record<Photo>] {
        var seen: Set<String> = []
        let first = state.photos.filter { seen.insert($0.value.day).inserted }
        let ids = Set(first.map(\.id))
        return Array((first + state.photos.filter { !ids.contains($0.id) }).prefix(6))
    }

    /// Two columns, built all at once so that scrolling never creates a card that drops again.
    private var collage: some View {
        let shown = highlights
        let drop = model.motion.shouldPlay("recap")
        return Grid(horizontalSpacing: 14, verticalSpacing: 18) {
            ForEach(Array(stride(from: 0, to: shown.count, by: 2)), id: \.self) { start in
                GridRow {
                    ForEach(start..<min(start + 2, shown.count), id: \.self) { index in
                        Entrance(
                            .drop, fresh: drop,
                            delay: Stagger.delay(
                                index: index, count: shown.count,
                                total: MotionTiming.recap, item: MotionTiming.recapDrop)
                        ) { _ in
                            card(shown[index], index: index)
                        }
                        .id(shown[index].id)
                    }
                }
            }
        }
        .animation(Motion.remove, value: shown.map(\.id))
    }

    private func card(_ photo: CarlosCore.Record<Photo>, index: Int) -> some View {
        Button {
            sheet = .photo(id: photo.id)
        } label: {
            Polaroid(
                caption: photo.value.caption ?? CalendarDay.short(photo.value.day),
                angle: index.isMultiple(of: 2) ? -3 : 3, taped: index.isMultiple(of: 3)
            ) {
                Color.clear.aspectRatio(1.1, contentMode: .fit)
                    .overlay { LocalImage(url: model.files.thumbnail(photo.value.mediaId)) }
                    .clipped()
            }
        }
        .buttonStyle(.pressable)
        .photoSource(photo.id)
        .accessibilityLabel("Foto del \(CalendarDay.full(photo.value.day))")
    }

    private var stats: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 24) { statItems }
            VStack(spacing: 10) { statItems }
        }
        .foregroundStyle(Theme.ink)
        .padding(16)
        .frame(maxWidth: .infinity)
        .background(Theme.card, in: RoundedRectangle(cornerRadius: 14))
    }

    @ViewBuilder
    private var statItems: some View {
        let base = state.trip.value.baseCurrency
        stat("\(state.places.count)", state.places.count == 1 ? "lugar" : "lugares")
        stat("\(state.days.count)", state.days.count == 1 ? "día" : "días")
        stat(
            Money.format(state.totals.totalMinor, currency: base),
            state.totals.perPersonMinor.map { "\(Money.format($0, currency: base)) cada uno" } ?? "en total")
    }

    private func stat(_ value: String, _ label: String) -> some View {
        VStack {
            Text(value).appFont(.title, 24)
            Text(label).appFont(.bold, 13)
        }
        .accessibilityElement(children: .combine)
    }

    private func export() {
        exporting = true
        let files = model.files
        let state = state
        Task {
            do {
                shared = SharedFile(url: try await PDFExporter.export(state, files: files))
            } catch {
                model.report("No se ha podido crear el PDF. Comprueba que queda espacio libre.")
            }
            exporting = false
        }
    }
}

private struct AllPhotos: View {
    let state: TripState
    @Environment(AppModel.self) var model
    @Environment(\.dismiss) var dismiss
    @State var opened: CarlosCore.Record<Photo>?
    @Namespace var grid

    var body: some View {
        NavigationStack {
            ScrollView {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 4)], spacing: 4) {
                    ForEach(model.tripState?.photos ?? state.photos) { photo in
                        Button {
                            opened = photo
                        } label: {
                            Color.clear.aspectRatio(1, contentMode: .fit)
                                .overlay { LocalImage(url: model.files.thumbnail(photo.value.mediaId), maxPixel: 360) }
                                .clipped()
                        }
                        .buttonStyle(.pressable)
                        .photoSource(photo.id)
                        .accessibilityLabel("Foto del \(CalendarDay.full(photo.value.day))")
                    }
                }
                .padding(4)
            }
            .navigationTitle("Fotos")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } }
            }
            .environment(\.photoNamespace, grid)
            .sheet(item: $opened) { PhotoDetail(photoId: $0.id).photoDestination($0.id, in: grid) }
        }
    }
}

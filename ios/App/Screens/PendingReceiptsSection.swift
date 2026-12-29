import CarlosCore
import CarlosStore
import SwiftUI

struct PendingReceiptsSection: View {
    let state: TripState
    @Binding var sheet: TripSheet?
    @Environment(AppModel.self) var model
    @Environment(\.accessibilityReduceMotion) var reduceMotion

    var body: some View {
        if !state.pending.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                Text("Tickets pendientes").appFont(.title, 19).foregroundStyle(Theme.ink)
                    .accessibilityAddTraits(.isHeader)
                ForEach(state.pending) { item in
                    row(item).transition(Motion.peel(reduceMotion: reduceMotion))
                }
                if !ReceiptReader.isAvailable {
                    let group = model.status(ofTrip: state.trip.id)
                    Text((group?.state.kind ?? .local) == .local
                        ? "Este iPhone no tiene IA: al rellenar un ticket se lee el texto de la foto. Revisa los datos."
                        : "Este iPhone no tiene IA: al rellenar un ticket se lee el texto de la foto. Queda pendiente para que también pueda leerlo otro móvil \(group?.group.kind.ofThe ?? "de la familia").")
                        .appFont(.body, 13).foregroundStyle(Theme.muted)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .animation(Motion.remove, value: state.pending.map(\.id))
        }
    }

    private func status(_ state: PendingReceipt.State) -> String {
        switch state {
        case .waiting:
            ReceiptReader.isAvailable ? "Pendiente de leer" : "Sin leer por la IA"
        case .ready: "Listo para confirmar"
        case .failed: "No se ha podido leer"
        }
    }

    private func row(_ item: PendingReceipt) -> some View {
        HStack(alignment: .top, spacing: 12) {
            LocalImage(url: model.files.thumbnail(item.receipt.value.mediaId), maxPixel: 200)
                .frame(width: 56, height: 72)
                .modifier(ScanLine(active: model.readingReceiptId == item.id))
                .accessibilityLabel("Foto del ticket")
            VStack(alignment: .leading, spacing: 6) {
                Text(status(item.state)).appFont(.bold, 15).foregroundStyle(Theme.ink)
                Text(CalendarDay.full(item.receipt.value.day)).appFont(.body, 13).foregroundStyle(Theme.muted)
                if model.readingReceiptId != item.id, let note = model.readingNote(item.id)?.note {
                    ReadingLine(note: note)
                }
                if item.state == .ready {
                    action("Revisar y confirmar") {
                        sheet = .expense(ExpenseDraft(receipt: item.receipt, proposal: item.proposal))
                    }
                }
                action("Rellenar a mano") {
                    sheet = .expense(ExpenseDraft(receipt: item.receipt, proposal: nil))
                }
                if item.state != .waiting, ReceiptReader.isAvailable, model.readingReceiptId == nil {
                    action("Volver a leer") {
                        model.rereadTicket(tripId: item.receipt.tripId, receiptId: item.id)
                    }
                }
                action("Descartar ticket") {
                    model.delete(EntityType.receipt, tripId: item.receipt.tripId, id: item.receipt.id)
                }
            }
            Spacer(minLength: 0)
        }
        .padding(12)
        .background(Theme.card, in: RoundedRectangle(cornerRadius: 10))
    }

    private func action(_ title: String, perform: @escaping () -> Void) -> some View {
        Button(action: perform) {
            Text(title).appFont(.bold, 15).frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.borderless)
    }
}

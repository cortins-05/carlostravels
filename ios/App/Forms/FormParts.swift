import CarlosCore
import SwiftUI

/// A calendar day edited with the system date picker.
/// "Cambiar día": the days of the trip first, any other date after.
struct DayPicker: View {
    let title: String
    @Binding var day: String
    @Environment(AppModel.self) var model
    @State var choosingDate = false

    private var tripDays: [String] {
        guard let trip = model.tripState?.trip.value else { return [] }
        return CalendarDay.days(from: trip.startDate, to: trip.endDate)
    }

    var body: some View {
        let days = tripDays
        HStack {
            Text(title)
            Spacer()
            Menu {
                Picker("Días del viaje", selection: $day) {
                    ForEach(Array(days.enumerated()), id: \.element) { index, value in
                        Text("Día \(index + 1) · \(CalendarDay.short(value))").tag(value)
                    }
                }
                Button("Otra fecha…", systemImage: "calendar") { choosingDate = true }
            } label: {
                VStack(alignment: .trailing) {
                    Text(label(days)).foregroundStyle(Theme.muted)
                    Text("Cambiar día").appFont(.bold, 15).foregroundStyle(Theme.tealAccent)
                }
                .frame(minHeight: 44)
            }
            .accessibilityIdentifier("change-day")
        }
        if choosingDate || (!days.isEmpty && !days.contains(day)) {
            DatePicker(
                "Otra fecha",
                selection: Binding(
                    get: { CalendarDay(day)?.date() ?? Date() },
                    set: { day = CalendarDay(date: $0, timeZone: .current).text }),
                displayedComponents: .date)
        }
    }

    private func label(_ days: [String]) -> String {
        guard let index = days.firstIndex(of: day) else { return CalendarDay.full(day) }
        return "Día \(index + 1) · \(CalendarDay.short(day))"
    }
}

struct CurrencyPicker: View {
    let title: String
    @Binding var selection: String

    private static let common = [
        "EUR", "USD", "GBP", "CHF", "JPY", "MAD", "SEK", "NOK", "DKK", "PLN", "CZK", "HUF",
        "TRY", "CAD", "AUD", "MXN", "BRL", "ARS", "THB", "CNY", "KWD",
    ]

    var body: some View {
        Picker(title, selection: $selection) {
            ForEach(Self.common.contains(selection) ? Self.common : [selection] + Self.common, id: \.self) { code in
                Text(code).tag(code)
            }
        }
    }
}

/// Now, moved to the given day.
func instant(on day: String) -> Int64 {
    CalendarDay.moving(Int64(Date().timeIntervalSince1970 * 1000), to: day)
}

/// Cancel, save and, for existing entries, delete.
struct EditScaffold<Content: View>: View {
    let title: String
    let canSave: Bool
    var deleteLabel: String?
    /// Something was typed or changed that cancelling would lose.
    var dirty = false
    let save: @MainActor () -> Bool
    var delete: @MainActor () -> Bool = { false }
    @ViewBuilder var content: Content
    @Environment(\.dismiss) var dismiss
    @State var confirming = false
    @State var confirmingDiscard = false

    var body: some View {
        NavigationStack {
            Form {
                Group {
                    content
                    if let deleteLabel {
                        Section {
                            Button(deleteLabel, role: .destructive) { confirming = true }
                        }
                    }
                }
                .listRowBackground(Theme.cardRaised)
            }
            .themedForm()
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancelar") { if dirty { confirmingDiscard = true } else { dismiss() } }
                        .discardConfirmation(isPresented: $confirmingDiscard) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Guardar") { if save() { dismiss() } }.disabled(!canSave)
                        .tint(Theme.teal)
                }
            }
            .confirmationDialog("¿Seguro que quieres borrarlo?", isPresented: $confirming, titleVisibility: .visible) {
                Button("Borrar", role: .destructive) { if delete() { dismiss() } }
            }
        }
        .interactiveDismissDisabled(dirty)
    }
}

extension View {
    func discardConfirmation(isPresented: Binding<Bool>, discard: @escaping () -> Void) -> some View {
        confirmationDialog("¿Descartar los cambios?", isPresented: isPresented, titleVisibility: .visible) {
            Button("Descartar", role: .destructive, action: discard)
            Button("Seguir editando", role: .cancel) {}
        }
    }
}

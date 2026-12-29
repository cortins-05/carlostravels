import CarlosCore
import SwiftUI

/// A calendar day edited with the system date picker.
struct DayPicker: View {
    let title: String
    @Binding var day: String

    var body: some View {
        DatePicker(
            title,
            selection: Binding(
                get: { CalendarDay(day)?.date() ?? Date() },
                set: { day = CalendarDay(date: $0, timeZone: .current).text }),
            displayedComponents: .date)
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
    let now = Date()
    let calendar = Calendar.current
    guard let date = CalendarDay(day) else { return Int64(now.timeIntervalSince1970 * 1000) }
    let time = calendar.dateComponents([.hour, .minute, .second], from: now)
    let moved = calendar.date(from: DateComponents(
        year: date.year, month: date.month, day: date.day,
        hour: time.hour, minute: time.minute, second: time.second)) ?? now
    return Int64(moved.timeIntervalSince1970 * 1000)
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

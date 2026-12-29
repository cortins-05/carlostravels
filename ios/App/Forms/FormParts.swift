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
    let save: @MainActor () -> Bool
    var delete: @MainActor () -> Bool = { false }
    @ViewBuilder var content: Content
    @Environment(\.dismiss) var dismiss
    @State var confirming = false

    var body: some View {
        NavigationStack {
            Form {
                content
                if let deleteLabel {
                    Section {
                        Button(deleteLabel, role: .destructive) { confirming = true }
                    }
                }
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Guardar") { if save() { dismiss() } }.disabled(!canSave)
                }
            }
            .confirmationDialog("¿Seguro que quieres borrarlo?", isPresented: $confirming, titleVisibility: .visible) {
                Button("Borrar", role: .destructive) { if delete() { dismiss() } }
            }
        }
    }
}

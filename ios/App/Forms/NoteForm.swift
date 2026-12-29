import CarlosCore
import CarlosStore
import SwiftUI

struct NoteForm: View {
    let record: CarlosCore.Record<Note>?
    @Environment(AppModel.self) var model
    @State var text: String
    @State var day: String
    private let initialDay: String

    init(record: CarlosCore.Record<Note>?, day: String) {
        self.record = record
        _text = State(initialValue: record?.value.text ?? "")
        _day = State(initialValue: record?.value.day ?? day)
        initialDay = record?.value.day ?? day
    }

    private var trimmed: String { text.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        EditScaffold(
            title: record == nil ? "Nueva nota" : "Nota", canSave: !trimmed.isEmpty,
            deleteLabel: record == nil ? nil : "Borrar la nota",
            dirty: text != (record?.value.text ?? "") || day != initialDay, save: save, delete: delete
        ) {
            Section {
                TextField("¿Qué ha pasado?", text: $text, axis: .vertical).lineLimit(4...12)
                DayPicker(title: "Día", day: $day)
            }
        }
    }

    private func save() -> Bool {
        guard let state = model.tripState else { return false }
        var note = record?.value
            ?? Note(authorId: state.myMemberId, text: "", createdAt: instant(on: day), day: day)
        note.text = trimmed
        note.move(to: day)
        return model.save {
            [try .put(EntityType.note, tripId: state.trip.id, id: record?.id ?? newID(), note)]
        }
    }

    private func delete() -> Bool {
        guard let record else { return false }
        return model.delete(EntityType.note, tripId: record.tripId, id: record.id)
    }
}

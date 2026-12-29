import CarlosCore
import SwiftUI

/// Which day were these photos taken? They are already stored: this only moves them, and closing
/// it leaves them where they are.
struct PhotoDayQuestion: View {
    let state: TripState
    @Environment(AppModel.self) var model
    @State var oneByOne = false
    @State var choosingDate = false
    @State var other = Date()
    /// How many have been answered, to count them one by one.
    @State var answered = 0

    private var asked: [(question: DayQuestion, photo: Photo)] {
        model.dayQuestions.filter { $0.tripId == state.trip.id }.compactMap { question in
            state.photos.first { $0.id == question.id }.map { (question, $0.value) }
        }
    }

    var body: some View {
        let all = asked
        let together = all.count > 1 && !oneByOne
        let shown = together ? all : Array(all.prefix(1))
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    if all.count > 1 {
                        Picker("Cómo contestar", selection: $oneByOne) {
                            Text("Todas a la vez").tag(false)
                            Text("Una a una").tag(true)
                        }
                        .pickerStyle(.segmented)
                    }
                    thumbnails(shown.map(\.photo))
                    if oneByOne && answered + all.count > 1 {
                        Text("Foto \(answered + 1) de \(answered + all.count)")
                            .appFont(.hand, 21).foregroundStyle(Theme.berryAccent)
                    }
                    words(shown, together: together)
                    ForEach(Array(CalendarDay.days(from: state.trip.value.startDate, to: state.trip.value.endDate)
                        .enumerated()), id: \.element) { index, day in
                        Button {
                            choose(shown) { _ in day }
                        } label: {
                            Text("Día \(index + 1) · \(CalendarDay.short(day))").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(ActionButtonStyle(fill: Theme.card, text: Theme.tealAccent))
                    }
                    ownButton(shown)
                    DatePicker("Otra fecha", selection: $other, displayedComponents: .date)
                        .appFont(.body, 16)
                    Button {
                        let day = CalendarDay(date: other, timeZone: .current).text
                        choose(shown) { _ in day }
                    } label: {
                        Text("Usar esa fecha").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(ActionButtonStyle())
                }
                .foregroundStyle(Theme.ink)
                .padding(20)
            }
            .background(Theme.paper)
            .navigationTitle(together ? "¿De qué día son estas fotos?" : "¿De qué día es esta foto?")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cerrar") { model.dismissDayQuestions(tripId: state.trip.id) }
                }
            }
        }
    }

    private func thumbnails(_ photos: [Photo]) -> some View {
        ScrollView(.horizontal) {
            HStack(spacing: 10) {
                ForEach(photos, id: \.mediaId) { photo in
                    LocalImage(url: model.files.thumbnail(photo.mediaId), maxPixel: 320)
                        .frame(width: photos.count == 1 ? 132 : 84, height: photos.count == 1 ? 132 : 84)
                        .clipped()
                        .padding(6)
                        .background(Theme.photoFrame)
                        .accessibilityLabel(photo.caption ?? "Foto")
                }
            }
        }
    }

    @ViewBuilder
    private func words(_ shown: [(question: DayQuestion, photo: Photo)], together: Bool) -> some View {
        let said = Set(shown.map(\.question.said)).sorted().map(CalendarDay.full)
        let dates = said.count <= 1
            ? said.first ?? "" : said.dropLast().joined(separator: ", ") + " y " + (said.last ?? "")
        Text(together ? "Las fotos dicen \(dates), fuera del viaje." : "La foto dice \(dates), fuera del viaje.")
            .appFont(.body, 16)
        if !together, let current = shown.first?.photo.day {
            Text("Si lo cierras, se queda donde está: \(CalendarDay.short(current)).")
                .appFont(.body, 13).foregroundStyle(Theme.muted)
        } else {
            Text("Si lo cierras, se quedan donde están.").appFont(.body, 13).foregroundStyle(Theme.muted)
        }
    }

    private func ownButton(_ shown: [(question: DayQuestion, photo: Photo)]) -> some View {
        let dates = Set(shown.map(\.question.said))
        let title = dates.count == 1
            ? "La fecha de la foto: \(CalendarDay.full(dates.first ?? ""))" : "Cada una en su fecha"
        return Button {
            choose(shown) { $0.said }
        } label: {
            Text(title).frame(maxWidth: .infinity)
        }
        .buttonStyle(ActionButtonStyle(fill: Theme.teal))
    }

    private func choose(_ shown: [(question: DayQuestion, photo: Photo)], _ day: (DayQuestion) -> String) {
        answered += shown.count
        model.answerDayQuestions(
            tripId: state.trip.id,
            days: Dictionary(uniqueKeysWithValues: shown.map { ($0.question.id, day($0.question)) }))
    }
}

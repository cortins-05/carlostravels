import CarlosCore
import SwiftUI

private enum DiaryEntry: Identifiable {
    case photos([CarlosCore.Record<Photo>])
    case note(CarlosCore.Record<Note>)
    case place(CarlosCore.Record<Place>)
    case expense(CarlosCore.Record<Expense>)

    var id: String {
        switch self {
        case .photos(let list): "p" + (list.first?.id ?? "")
        case .note(let record): "n" + record.id
        case .place(let record): "l" + record.id
        case .expense(let record): "e" + record.id
        }
    }

    /// The day's entries in time order, photos in pairs. Expenses have no time: they go last.
    static func of(_ state: TripState, day: String) -> [DiaryEntry] {
        var timed: [(time: Int64, entry: DiaryEntry)] = []
        timed += state.photos.filter { $0.value.day == day }.map { (time: $0.value.takenAt, entry: DiaryEntry.photos([$0])) }
        timed += state.notes.filter { $0.value.day == day }.map { (time: $0.value.createdAt, entry: DiaryEntry.note($0)) }
        timed += state.places.filter { $0.value.day == day }.map { (time: $0.value.visitedAt, entry: DiaryEntry.place($0)) }
        var result: [DiaryEntry] = []
        for item in timed.sorted(by: { $0.time < $1.time }) {
            if case .photos(let next) = item.entry, case .photos(let last)? = result.last, last.count < 2 {
                result[result.count - 1] = .photos(last + next)
            } else {
                result.append(item.entry)
            }
        }
        result += state.expenses.filter { $0.value.day == day }.map { DiaryEntry.expense($0) }
        return result
    }
}

struct DiaryView: View {
    let state: TripState
    @Binding var day: String
    @Binding var sheet: TripSheet?
    @Environment(AppModel.self) var model
    @Environment(\.accessibilityReduceMotion) var reduceMotion
    /// Direction of the last day change.
    @State var forward = true

    private var selected: String {
        if state.days.contains(day) { return day }
        let today = CalendarDay(date: Date(), timeZone: .current).text
        return state.days.contains(today) ? today : (state.days.first ?? today)
    }

    var body: some View {
        let entries = DiaryEntry.of(state, day: selected)
        ScrollView {
            VStack(spacing: 14) {
                ScreenHeader(title: state.trip.value.name, subtitle: subtitle)
                dayTabs
                ZStack(alignment: .top) {
                    page(entries)
                        .id(selected)
                        .transition(pageTransition)
                }
            }
            .padding(.horizontal, 20)
            .padding(.bottom, 90)
        }
        .background(Theme.paper)
        .overlay(alignment: .bottom) {
            Button {
                sheet = .add(day: selected)
            } label: {
                Label("Añadir al diario", systemImage: "plus")
            }
            .buttonStyle(ActionButtonStyle())
            .shadow(color: Theme.berry.opacity(0.35), radius: 8, y: 6)
            .padding(.bottom, 12)
        }
    }

    private func page(_ entries: [DiaryEntry]) -> some View {
        VStack(spacing: 14) {
            dayTitle
            if entries.isEmpty {
                EmptyState(
                    symbol: "book", title: "Página en blanco",
                    message: "Añade una foto, una nota, un lugar o un gasto de este día.")
            }
            LazyVStack(spacing: 18) {
                ForEach(Array(entries.enumerated()), id: \.element.id) { index, entry in
                    row(entry, index: index).transition(Motion.peel(reduceMotion: reduceMotion))
                }
            }
            .animation(Motion.remove, value: entries.map(\.id))
        }
    }

    /// The new day slides in from its side; the old one fades away.
    private var pageTransition: AnyTransition {
        reduceMotion
            ? .opacity
            : .asymmetric(
                insertion: .move(edge: forward ? .trailing : .leading).combined(with: .opacity),
                removal: .opacity)
    }

    private var subtitle: String {
        let names = state.members.map(\.value.name)
        let list = ListFormatter.localizedString(byJoining: names)
        let dates = CalendarDay.range(state.trip.value.startDate, state.trip.value.endDate)
        return names.isEmpty ? dates : "\(dates) · \(list)"
    }

    private var dayTabs: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(state.days, id: \.self) { value in
                        dayTab(value).id(value)
                    }
                }
            }
            .onAppear { proxy.scrollTo(selected) }
        }
    }

    private func dayTab(_ value: String) -> some View {
        let isSelected = value == selected
        return Button {
            forward = value > selected
            withAnimation(reduceMotion ? Motion.fade : Motion.page) { day = value }
        } label: {
            VStack(spacing: 0) {
                Text(CalendarDay.short(value)).appFont(.bold, 15)
                Text(state.dayPlace(value) ?? " ").appFont(.body, 12).lineLimit(1)
            }
            .frame(minWidth: 82, maxWidth: 120, minHeight: 48)
            .foregroundStyle(Theme.ink)
            .background(isSelected ? Theme.paper : Theme.tabIdle, in: RoundedRectangle(cornerRadius: 10))
            .overlay(alignment: .bottom) { if isSelected { Theme.berryAccent.frame(height: 3) } }
        }
        .buttonStyle(.pressable)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }

    private var dayTitle: some View {
        let index = (state.days.firstIndex(of: selected) ?? 0) + 1
        let place = state.dayPlace(selected)
        let weekday = CalendarDay.weekday(selected)
        return HStack(alignment: .firstTextBaseline) {
            Text(place.map { "\(weekday) en \($0)" } ?? weekday).appFont(.title, 24).foregroundStyle(Theme.ink)
                .accessibilityAddTraits(.isHeader)
            Spacer()
            Text("página \(index) de \(state.days.count)").appFont(.hand, 21).foregroundStyle(Theme.berryAccent)
        }
    }

    @ViewBuilder
    private func row(_ entry: DiaryEntry, index: Int) -> some View {
        switch entry {
        case .photos(let photos):
            HStack(alignment: .top, spacing: 14) {
                ForEach(Array(photos.enumerated()), id: \.element.id) { position, photo in
                    entrance(.photo, photo.id) { landed in
                        PhotoCard(
                            photo: photo, author: state.name(of: photo.value.authorId),
                            angle: (position + index).isMultiple(of: 2) ? -2 : 2.5, landed: landed
                        ) { sheet = .photo(id: photo.id) }
                    }
                }
            }
            .padding(.top, 8)
        case .note(let note):
            entrance(.note, note.id) { _ in
                NoteCard(note: note.value, author: state.name(of: note.value.authorId)) {
                    sheet = .note(note, day: selected)
                }
            }
        case .place(let place):
            entrance(.stamp, place.id) { _ in
                PlaceCard(place: place.value, author: state.name(of: place.value.authorId)) {
                    sheet = .place(place, day: selected)
                }
            }
        case .expense(let expense):
            entrance(.ticket, expense.id) { _ in
                ExpenseCard(expense: expense.value, state: state) {
                    sheet = .expense(ExpenseDraft(record: expense))
                }
            }
        }
    }

    /// Animates only what has just been added.
    private func entrance<Content: View>(
        _ style: EntranceStyle, _ id: String, @ViewBuilder content: @escaping (Bool) -> Content
    ) -> Entrance<Content> {
        Entrance(
            style, fresh: model.motion.isFresh(id), delay: MotionTiming.afterSheet,
            entered: { model.motion.entered(id) }, content: content)
    }
}

func clockText(_ millis: Int64) -> String {
    Date(timeIntervalSince1970: Double(millis) / 1000)
        .formatted(.dateTime.hour().minute().locale(Locale(identifier: "es_ES")))
}

private struct PhotoCard: View {
    @Environment(AppModel.self) var model
    let photo: CarlosCore.Record<Photo>
    let author: String
    let angle: Double
    let landed: Bool
    let open: () -> Void

    var body: some View {
        let caption = photo.value.caption.map { "\($0) · \(author)" } ?? author
        Button(action: open) {
            Polaroid(caption: caption, angle: angle, landed: landed) {
                Color.clear.aspectRatio(1.15, contentMode: .fit)
                    .overlay { LocalImage(url: model.files.thumbnail(photo.value.mediaId)) }
                    .clipped()
            }
        }
        .buttonStyle(.pressable)
        .photoSource(photo.id)
        .accessibilityLabel("Foto de \(author). \(photo.value.caption ?? "")")
    }
}

private struct NoteCard: View {
    let note: Note
    let author: String
    let open: () -> Void

    var body: some View {
        Button(action: open) {
            VStack(alignment: .leading, spacing: 4) {
                Text(note.text).appFont(.hand, 23).foregroundStyle(Theme.onSun)
                Text("Nota de \(author) · \(clockText(note.createdAt))").appFont(.bold, 13)
                    .foregroundStyle(Theme.onSunMuted)
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(14)
            .background(Theme.sun)
            .rotationEffect(.degrees(-1))
        }
        .buttonStyle(.pressable)
    }
}

private struct PlaceCard: View {
    let place: Place
    let author: String
    let open: () -> Void
    @Environment(\.openURL) var openURL

    var body: some View {
        HStack(spacing: 12) {
            Button(action: open) {
                HStack(spacing: 12) {
                    Image(systemName: "mappin")
                        .foregroundStyle(Theme.tealAccent)
                        .frame(width: 44, height: 44)
                        .overlay { Circle().stroke(Theme.tealAccent, style: StrokeStyle(lineWidth: 2, dash: [4])) }
                        .accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(place.name).appFont(.bold, 16).foregroundStyle(Theme.ink)
                        Text("Lugar añadido por \(author) · \(clockText(place.visitedAt))")
                            .appFont(.bold, 13).foregroundStyle(Theme.muted)
                        if let comment = place.comment {
                            Text(comment).appFont(.body, 14).foregroundStyle(Theme.ink)
                        }
                    }
                    .multilineTextAlignment(.leading)
                    Spacer(minLength: 0)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            Menu {
                Button("Abrir en Mapas") {
                    if let url = MapLinks.apple(lat: place.lat, lng: place.lng, name: place.name) { openURL(url) }
                }
                Button("Abrir en Google Maps") {
                    if let url = MapLinks.google(lat: place.lat, lng: place.lng) { openURL(url) }
                }
            } label: {
                Image(systemName: "arrow.up.forward.square").frame(width: 44, height: 44)
            }
            .accessibilityLabel("Abrir \(place.name) en un mapa")
        }
        .padding(12)
        .background(Theme.card)
        .overlay { RoundedRectangle(cornerRadius: 6).stroke(Theme.tealAccent, lineWidth: 2) }
    }
}

private struct ExpenseCard: View {
    let expense: Expense
    let state: TripState
    let open: () -> Void

    var body: some View {
        Button(action: open) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(expense.title).appFont(.bold, 16).foregroundStyle(Theme.ink)
                    Text("Pagó \(state.name(of: expense.payerId)) · entre \(expense.participantIds.count)")
                        .appFont(.bold, 13).foregroundStyle(Theme.muted)
                }
                .multilineTextAlignment(.leading)
                Spacer()
                VStack(alignment: .trailing) {
                    Text(Money.format(expense.amountMinor, currency: expense.currency))
                        .appFont(.title, 22).foregroundStyle(Theme.ink)
                    if Ledger.baseAmount(expense, baseCurrency: state.trip.value.baseCurrency) == nil {
                        Text("sin cambio válido").appFont(.bold, 13).foregroundStyle(Theme.berryAccent)
                    }
                }
            }
            .padding(14)
            .background(Theme.sky, in: RoundedRectangle(cornerRadius: 12))
        }
        .buttonStyle(.pressable)
    }
}

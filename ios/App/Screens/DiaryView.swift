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
        // Those of a place are shown with it.
        timed += state.photos(on: day).filter { state.placeOf($0.value) == nil }.map { (time: $0.value.takenAt, entry: DiaryEntry.photos([$0])) }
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
    /// The page on screen.
    @State var pageId: String?
    @State var memory = ScrollMemory()

    init(state: TripState, day: Binding<String>, sheet: Binding<TripSheet?>) {
        self.state = state
        _day = day
        _sheet = sheet
        // Set from the start, so that the first layout does not report the first day.
        _pageId = State(initialValue: Self.shown(day.wrappedValue, in: state))
    }

    private static func shown(_ day: String, in state: TripState) -> String {
        if state.days.contains(day) { return day }
        let today = CalendarDay(date: Date(), timeZone: .current).text
        return state.days.contains(today) ? today : (state.days.first ?? today)
    }

    private var selected: String { Self.shown(day, in: state) }

    var body: some View {
        VStack(spacing: 14) {
            ScreenHeader(title: state.trip.value.name, subtitle: subtitle)
                .padding(.horizontal, 20)
            dayTabs
                .padding(.horizontal, 20)
            pages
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

    /// One page per day, turned by swiping. Only the neighbours of the one on screen are built.
    private var pages: some View {
        ScrollView(.horizontal) {
            LazyHStack(spacing: 0) {
                ForEach(state.days, id: \.self) { value in
                    DayPage(day: value, memory: memory) { page(value) }
                        .containerRelativeFrame([.horizontal, .vertical])
                }
            }
            .scrollTargetLayout()
        }
        .scrollTargetBehavior(.paging)
        .scrollIndicators(.hidden)
        .scrollPosition(id: $pageId)
        // Only once the page rests: a tap on a far tab passes over other days.
        .onScrollPhaseChange { _, phase in
            if phase == .idle, let pageId, pageId != selected { day = pageId }
        }
        .onChange(of: selected) { _, value in
            guard pageId != value else { return }
            withAnimation(reduceMotion ? nil : Motion.page) { pageId = value }
        }
    }

    private func page(_ value: String) -> some View {
        let entries = DiaryEntry.of(state, day: value)
        return VStack(spacing: 14) {
            dayTitle(value)
            if entries.isEmpty {
                EmptyState(
                    symbol: "book", title: "Página en blanco",
                    message: "Añade una foto, una nota, un lugar o un gasto de este día.")
            }
            LazyVStack(spacing: 18) {
                ForEach(Array(entries.enumerated()), id: \.element.id) { index, entry in
                    row(entry, index: index, day: value).transition(Motion.peel(reduceMotion: reduceMotion))
                }
            }
            .animation(Motion.remove, value: entries.map(\.id))
        }
    }

    /// Moves to the previous or next day, for VoiceOver.
    private func turn(_ step: Int) {
        guard let index = state.days.firstIndex(of: selected), state.days.indices.contains(index + step) else { return }
        day = state.days[index + step]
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
            .onChange(of: selected) { _, value in
                withAnimation(reduceMotion ? nil : Motion.page) { proxy.scrollTo(value, anchor: .center) }
            }
        }
    }

    private func dayTab(_ value: String) -> some View {
        let isSelected = value == selected
        return Button {
            day = value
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

    private func dayTitle(_ value: String) -> some View {
        let index = (state.days.firstIndex(of: value) ?? 0) + 1
        let place = state.dayPlace(value)
        let weekday = CalendarDay.weekday(value)
        return HStack(alignment: .firstTextBaseline) {
            Text(place.map { "\(weekday) en \($0)" } ?? weekday).appFont(.title, 24).foregroundStyle(Theme.ink)
                .accessibilityAddTraits(.isHeader)
                .accessibilityAction(named: "Día anterior") { turn(-1) }
                .accessibilityAction(named: "Día siguiente") { turn(1) }
            Spacer()
            Text("página \(index) de \(state.days.count)").appFont(.hand, 21).foregroundStyle(Theme.berryAccent)
        }
    }

    @ViewBuilder
    private func row(_ entry: DiaryEntry, index: Int, day: String) -> some View {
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
                    sheet = .note(note, day: day)
                }
            }
        case .place(let place):
            VStack(spacing: 12) {
                entrance(.stamp, place.id) { _ in
                    PlaceCard(place: place.value, author: state.name(of: place.value.authorId)) {
                        sheet = .place(place, day: day)
                    }
                }
                placePhotos(state.photos(at: place.id).sorted { $0.value.takenAt < $1.value.takenAt })
            }
        case .expense(let expense):
            entrance(.ticket, expense.id) { _ in
                ExpenseCard(expense: expense.value, state: state) {
                    sheet = .expense(ExpenseDraft(record: expense))
                }
            }
        }
    }

    private func placePhotos(_ photos: [CarlosCore.Record<Photo>]) -> some View {
        ForEach(Array(stride(from: 0, to: photos.count, by: 2)), id: \.self) { first in
            HStack(alignment: .top, spacing: 14) {
                ForEach(Array(photos[first..<min(first + 2, photos.count)].enumerated()), id: \.element.id) { position, photo in
                    entrance(.photo, photo.id) { landed in
                        PhotoCard(
                            photo: photo, author: state.name(of: photo.value.authorId),
                            angle: position == 0 ? -2 : 2.5, landed: landed
                        ) { sheet = .photo(id: photo.id) }
                    }
                }
                if first + 1 == photos.count { Color.clear.frame(height: 1) }
            }
            .padding(.top, 8)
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

/// Where each page was left, so that coming back to a day does not start at the top.
@MainActor
final class ScrollMemory {
    var offsets: [String: CGFloat] = [:]
}

private struct DayPage<Content: View>: View {
    let day: String
    let memory: ScrollMemory
    let content: Content
    /// Read before the new page reports its own position, which is the top.
    @State var saved: CGFloat
    @State var position = ScrollPosition()

    init(day: String, memory: ScrollMemory, @ViewBuilder content: () -> Content) {
        self.day = day
        self.memory = memory
        self.content = content()
        _saved = State(initialValue: memory.offsets[day] ?? 0)
    }

    var body: some View {
        ScrollView {
            content
                .padding(.horizontal, 20)
                .padding(.bottom, 90)
        }
        .scrollPosition($position)
        .onAppear { if saved > 0 { position.scrollTo(y: saved) } }
        .onScrollGeometryChange(for: CGFloat.self, of: { $0.contentOffset.y + $0.contentInsets.top }) { _, offset in
            memory.offsets[day] = offset
        }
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

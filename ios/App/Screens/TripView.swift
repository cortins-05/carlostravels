import CarlosCore
import CarlosStore
import SwiftUI

enum TripSheet: Identifiable {
    case add(day: String)
    case note(CarlosCore.Record<Note>?, day: String)
    case place(CarlosCore.Record<Place>?, day: String)
    case expense(ExpenseDraft)
    case photo(id: String)
    case ticket
    case editTrip

    var id: String {
        switch self {
        case .add: "add"
        case .note(let record, _): "note-\(record?.id ?? "new")"
        case .place(let record, _): "place-\(record?.id ?? "new")"
        case .expense(let draft): "expense-\(draft.recordId ?? draft.receipt?.id ?? "new")"
        case .photo(let id): "photo-\(id)"
        case .ticket: "ticket"
        case .editTrip: "trip"
        }
    }
}

struct TripView: View {
    @Environment(AppModel.self) var model
    @State var sheet: TripSheet?
    @State var day = ""
    @Namespace var photos

    var body: some View {
        Group {
            if let state = model.tripState {
                screen(state)
            } else {
                Theme.paper
            }
        }
        .safeAreaInset(edge: .top, spacing: 0) { TripGroupRow() }
        .modifier(SyncNotice(tripId: model.openTripId))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button("Editar") { sheet = .editTrip }
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) { TabBar() }
        .overlay(alignment: .top) { progress }
        .overlay {
            if let stamp = model.stamp {
                DoneStamp { model.clearStamp() }.id(stamp)
            }
        }
        .environment(\.photoNamespace, photos)
        .sheet(item: $sheet) { item in sheetContent(item) }
        .sheet(isPresented: asking) {
            if let state = model.tripState {
                PhotoDayQuestion(state: state)
            }
        }
        // Photos land on the day they were taken, which need not be the page that was open.
        .onChange(of: model.arrivedDay, initial: true) { _, arrived in
            guard let arrived, arrived.tripId == model.openTripId else { return }
            day = arrived.day
            model.arrivedDay = nil
        }
        #if DEBUG
        .onAppear {
            // The screenshots show the page of the design, the second day.
            if day.isEmpty, ProcessInfo.processInfo.arguments.contains("-sampleData") { day = "2026-10-10" }
        }
        #endif
    }

    /// Never over a form, and only once everything has been imported.
    private var asking: Binding<Bool> {
        Binding {
            guard sheet == nil, model.importProgress == nil, let tripId = model.openTripId,
                  let photos = model.tripState?.photos
            else { return false }
            return model.dayQuestions.contains { question in
                question.tripId == tripId && photos.contains { $0.id == question.id }
            }
        } set: { shown in
            if !shown, let tripId = model.openTripId { model.dismissDayQuestions(tripId: tripId) }
        }
    }

    @ViewBuilder
    private func screen(_ state: TripState) -> some View {
        switch model.tab {
        case .diario: DiaryView(state: state, day: $day, sheet: $sheet)
        case .mapa: MapScreen(state: state, sheet: $sheet)
        case .gastos: ExpensesView(state: state, sheet: $sheet)
        case .recuerdo: RecapView(state: state, sheet: $sheet)
        }
    }

    @ViewBuilder
    private var progress: some View {
        if let text = model.importProgress {
            HStack(spacing: 10) {
                ProgressView()
                Text(text).appFont(.bold, 14)
            }
            .padding(12)
            .background(Theme.cardRaised, in: Capsule())
            .shadow(color: Theme.shadow.opacity(0.3), radius: 4)
        }
    }

    @ViewBuilder
    private func sheetContent(_ item: TripSheet) -> some View {
        switch item {
        case .add(let day): AddSheet(day: day, sheet: $sheet)
        case .note(let record, let day): NoteForm(record: record, day: day)
        case .place(let record, let day): PlaceForm(record: record, day: day)
        case .expense(let draft): ExpenseForm(draft: draft)
        case .photo(let id): PhotoDetail(photoId: id).photoDestination(id, in: self.photos)
        case .ticket: TicketCapture()
        case .editTrip: TripFormView(editing: true)
        }
    }
}

/// Which group the open trip is of; for one that never had one, the way to give it one.
private struct TripGroupRow: View {
    @Environment(AppModel.self) var model
    @State var choosing = false

    var body: some View {
        if !model.groups.isEmpty, let tripId = model.openTripId {
            HStack {
                Text(verbatim: model.status(ofTrip: tripId)?.group.name ?? "Sin grupo")
                    .appFont(.hand, 20).foregroundStyle(Theme.muted)
                Spacer()
                if model.movableTrips.contains(tripId) {
                    Button("Pasar a un grupo") { choosing = true }
                        .appFont(.bold, 14).foregroundStyle(Theme.tealAccent).frame(minHeight: 44)
                }
            }
            .padding(.horizontal, 20)
            .background(Theme.paper)
            .confirmationDialog("¿A qué grupo?", isPresented: $choosing, titleVisibility: .visible) {
                ForEach(model.groups) { status in
                    Button(status.group.name) { model.move(trip: tripId, to: status.id) }
                }
            } message: {
                Text("Lo verá todo el grupo, con sus fotos. Solo se puede hacer una vez.")
            }
        }
    }
}

private struct TabBar: View {
    @Environment(AppModel.self) var model

    var body: some View {
        HStack(spacing: 4) {
            item(.diario, "Diario", "book.closed")
            item(.mapa, "Mapa", "map")
            item(.gastos, "Gastos", "eurosign")
            item(.recuerdo, "Recuerdo", "star")
        }
        .padding(.horizontal, 8)
        .padding(.top, 8)
        .background(Theme.card)
        .overlay(alignment: .top) { Theme.line.frame(height: 1) }
        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
    }

    private func item(_ tab: TripTab, _ title: String, _ symbol: String) -> some View {
        let selected = model.tab == tab
        return Button {
            model.tab = tab
        } label: {
            VStack(spacing: 2) {
                Image(systemName: symbol).font(.system(size: 20, weight: .semibold))
                    .frame(height: 24)
                Text(title).appFont(.bold, 13)
            }
            .frame(maxWidth: .infinity, minHeight: 54)
            .foregroundStyle(selected ? Theme.onFill : Theme.muted)
            .background(selected ? Theme.teal : Color.clear, in: RoundedRectangle(cornerRadius: 14))
            .overlay {
                if selected { RoundedRectangle(cornerRadius: 14).stroke(Theme.selectedRing, lineWidth: 1.5) }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressable)
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityIdentifier("tab-\(tab.rawValue)")
    }
}

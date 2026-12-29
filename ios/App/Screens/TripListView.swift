import CarlosCore
import CarlosStore
import SwiftUI

struct TripListView: View {
    @Environment(AppModel.self) var model
    @State var creating = false
    @State var showingGroups = false

    var body: some View {
        @Bindable var model = model
        NavigationStack(path: $model.path) {
            ScrollView {
                VStack(spacing: 14) {
                    ScreenHeader(title: "Tus viajes", subtitle: "Hola, \(model.profile?.name ?? "")")
                    if model.trips.isEmpty {
                        EmptyState(
                            symbol: "suitcase", title: "Todavía no hay viajes",
                            message: "Crea el primero y empieza el cuaderno.")
                    }
                    ForEach(sections, id: \.id) { section in
                        // A single block needs no heading.
                        if sections.count > 1 || model.groups.count > 1 {
                            Text(verbatim: section.name).appFont(.hand, 26).foregroundStyle(Theme.berryAccent)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .accessibilityAddTraits(.isHeader)
                        }
                        ForEach(section.trips) { trip in
                            NavigationLink(value: trip.id) { TripRow(trip: trip.value) }
                                .buttonStyle(.plain)
                        }
                    }
                    Button {
                        creating = true
                    } label: {
                        Label("Nuevo viaje", systemImage: "plus")
                    }
                    .buttonStyle(ActionButtonStyle())
                    .padding(.top, 8)
                    Button {
                        showingGroups = true
                    } label: {
                        Label("Grupos", systemImage: "person.3")
                    }
                    .buttonStyle(ActionButtonStyle(fill: Theme.card, text: Theme.tealAccent))
                    Text(model.groups.contains { $0.state.kind != .local }
                        ? "Los viajes de cada grupo que comparte van a su Drive o servidor. Lo que aún no se ha subido sigue solo en este iPhone."
                        : "Tus viajes se guardan solo en este iPhone. Se pueden compartir desde Grupos. Si borras la app, se borran con ella.")
                        .appFont(.body, 13).foregroundStyle(Theme.muted)
                        .multilineTextAlignment(.center)
                        .padding(.top, 8)
                }
                .padding(20)
            }
            .background(Theme.paper)
            .modifier(SyncNotice())
            .navigationDestination(for: String.self) { _ in TripView() }
            .sheet(isPresented: $creating) { TripFormView(editing: false) }
            .sheet(isPresented: $showingGroups) { GroupsView(firstRun: model.offersGroups) }
            .onAppear {
                if model.offersGroups { showingGroups = true }
            }
            .onChange(of: showingGroups) { _, shown in
                if !shown { model.offersGroups = false }
            }
        }
        .onChange(of: model.path, initial: true) { _, path in
            model.open(path.last)
        }
    }

    private struct TripSection {
        var id: String
        var name: String
        var trips: [CarlosCore.Record<Trip>]
    }

    /// One block for each group with trips, and the ones without group at the end.
    private var sections: [TripSection] {
        var result = model.groups.map { status in
            TripSection(
                id: status.id, name: status.group.name,
                trips: model.trips.filter { model.tripGroups[$0.id] == status.id })
        }
        result.append(TripSection(
            id: "", name: "Sin grupo", trips: model.trips.filter { model.tripGroups[$0.id] == nil }))
        return result.filter { !$0.trips.isEmpty }
    }
}

private struct TripRow: View {
    let trip: Trip

    var body: some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(trip.name).appFont(.title, 22).foregroundStyle(Theme.ink)
                Text(CalendarDay.range(trip.startDate, trip.endDate)).appFont(.bold, 14)
                    .foregroundStyle(Theme.muted)
            }
            Spacer()
            Image(systemName: "chevron.right").foregroundStyle(Theme.muted).accessibilityHidden(true)
        }
        .padding(16)
        .background(Theme.card, in: RoundedRectangle(cornerRadius: 12))
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}

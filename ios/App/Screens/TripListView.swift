import CarlosCore
import SwiftUI

struct TripListView: View {
    @Environment(AppModel.self) var model
    @State var creating = false
    @State var showingFamily = false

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
                    ForEach(model.trips) { trip in
                        NavigationLink(value: trip.id) { TripRow(trip: trip.value) }
                            .buttonStyle(.plain)
                    }
                    Button {
                        creating = true
                    } label: {
                        Label("Nuevo viaje", systemImage: "plus")
                    }
                    .buttonStyle(ActionButtonStyle())
                    .padding(.top, 8)
                    Button {
                        showingFamily = true
                    } label: {
                        Label("Mi familia", systemImage: "person.3")
                    }
                    .buttonStyle(ActionButtonStyle(fill: Theme.card, text: Theme.tealAccent))
                    Text(model.sharing.kind == .local
                        ? "Tus viajes se guardan solo en este iPhone. Se pueden compartir desde Mi familia, en Conexión. Si borras la app, se borran con ella."
                        : "Tus viajes se comparten con la familia. Lo que aún no se ha subido sigue solo en este iPhone.")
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
            .sheet(isPresented: $showingFamily) { FamilyView() }
        }
        .onChange(of: model.path, initial: true) { _, path in
            model.open(path.last)
        }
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

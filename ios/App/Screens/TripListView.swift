import CarlosCore
import SwiftUI

struct TripListView: View {
    @Environment(AppModel.self) var model
    @State var creating = false
    @State var showingFamily = false
    @State var showingSettings = false

    var body: some View {
        @Bindable var model = model
        NavigationStack(path: $model.path) {
            ScrollView {
                VStack(spacing: 14) {
                    HStack(alignment: .top) {
                        ScreenHeader(title: "Tus viajes", subtitle: "Hola, \(model.profile?.name ?? "")")
                        Button {
                            showingSettings = true
                        } label: {
                            Image(systemName: "gearshape").font(.system(size: 22, weight: .semibold))
                                .foregroundStyle(Theme.tealAccent)
                                .frame(width: 48, height: 48)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.pressable)
                        .accessibilityLabel("Ajustes")
                        .accessibilityIdentifier("settings")
                    }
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
                    Text("Tus viajes se guardan solo en este iPhone: todavía no se comparten con otros móviles. Si borras la app, se borran con ella.")
                        .appFont(.body, 13).foregroundStyle(Theme.muted)
                        .multilineTextAlignment(.center)
                        .padding(.top, 8)
                }
                .padding(20)
            }
            .background(Theme.paper)
            .navigationDestination(for: String.self) { _ in TripView() }
            .sheet(isPresented: $creating) { TripFormView(editing: false) }
            .sheet(isPresented: $showingFamily) { FamilyView() }
            .sheet(isPresented: $showingSettings) { SettingsView() }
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

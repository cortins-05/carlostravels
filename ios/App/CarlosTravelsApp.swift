import SwiftUI

@main
struct CarlosTravelsApp: App {
    @Environment(\.scenePhase) var scenePhase
    @State var model = AppModel.make()

    var body: some Scene {
        WindowGroup {
            Group {
                if let model {
                    RootView()
                        .environment(model)
                        .onChange(of: scenePhase, initial: true) { _, phase in
                            model.setForeground(phase == .active)
                        }
                } else {
                    EmptyState(
                        symbol: "externaldrive.badge.xmark",
                        title: "No se puede abrir el diario",
                        message: "No se ha podido leer el almacenamiento. Libera espacio en el iPhone y vuelve a abrir la app.")
                }
            }
            .tint(Theme.teal)
            .environment(\.locale, Locale(identifier: "es_ES"))
        }
    }
}

struct RootView: View {
    @Environment(AppModel.self) var model

    var body: some View {
        @Bindable var model = model
        Group {
            if model.profile == nil {
                FirstRunView()
            } else {
                TripListView()
            }
        }
        .alert("Algo ha fallado", isPresented: $model.showsError) {
            Button("Vale", role: .cancel) {}
        } message: {
            Text(model.errorMessage)
        }
    }
}

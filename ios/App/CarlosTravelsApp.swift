import CarlosCore
import SwiftUI

@main
struct CarlosTravelsApp: App {
    @Environment(\.scenePhase) var scenePhase
    @State var model = AppModel.make()
    @AppStorage(Appearance.storageKey) var appearance = Appearance.automatic.rawValue

    var body: some Scene {
        WindowGroup {
            Group {
                if let model {
                    RootView()
                        .environment(model)
                        // Both on a cold start and while running.
                        .onOpenURL { model.receive(link: $0.absoluteString) }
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
            .tint(Theme.tealAccent)
            .background(AppearanceApplier(appearance: Appearance(stored: appearance)))
            .environment(\.locale, Locale(identifier: "es_ES"))
        }
        .backgroundTask(.appRefresh(BackgroundSync.identifier)) { [model] in
            await model?.backgroundSync()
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
        .onChange(of: model.invitationPrompt, initial: true) { _, prompt in
            InvitationWindow.show(prompt, model: model)
        }
        .alert("Algo ha fallado", isPresented: $model.showsError) {
            Button("Vale", role: .cancel) {}
        } message: {
            Text(model.errorMessage)
        }
    }
}

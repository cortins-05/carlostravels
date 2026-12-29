import CarlosCore
import SwiftUI
import UIKit

/// The confirmation goes in its own window: a link can arrive while any sheet, camera or
/// full screen view is up, and it must always be seen.
@MainActor
enum InvitationWindow {
    private static var window: UIWindow?

    static func show(_ prompt: InvitationPrompt?, model: AppModel) {
        window?.isHidden = true
        window = nil
        guard let prompt, let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first
        else { return }
        let content = InvitationView(prompt: prompt)
            .environment(model)
            .environment(\.locale, Locale(identifier: "es_ES"))
            .tint(Theme.tealAccent)
        let host = UIHostingController(rootView: content)
        host.view.accessibilityViewIsModal = true
        let created = UIWindow(windowScene: scene)
        created.windowLevel = .alert
        created.overrideUserInterfaceStyle = Appearance.stored.style
        created.rootViewController = host
        created.makeKeyAndVisible()
        window = created
    }
}

private struct InvitationView: View {
    let prompt: InvitationPrompt
    @Environment(AppModel.self) var model

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                switch prompt {
                case .joined(let family):
                    title("Ya sois familia")
                    Entrance(.stamp, fresh: model.motion.enabled) { _ in
                        Text(verbatim: family.name).appFont(.title, 34).foregroundStyle(Theme.berryAccent)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 20)
                            .padding(.vertical, 10)
                            .overlay { RoundedRectangle(cornerRadius: 10).stroke(Theme.berryAccent, lineWidth: 4) }
                            .rotationEffect(.degrees(-5))
                    }
                    Button("Vale") { model.dismissInvitation() }.buttonStyle(ActionButtonStyle())
                case .rejected(let message):
                    title("Enlace no válido")
                    text(message)
                    Button("Vale") { model.dismissInvitation() }.buttonStyle(ActionButtonStyle())
                case .confirm(let family, .alreadyMember):
                    title("Ya estás en esta familia")
                    text("No cambia nada en \"\(model.family?.name ?? family.name)\".")
                    Button("Vale") { model.dismissInvitation() }.buttonStyle(ActionButtonStyle())
                case .confirm(let family, .join(let current, let sharesTrips)):
                    title("¿Unirte a esta familia?")
                    Text(verbatim: family.name).appFont(.title, 30).foregroundStyle(Theme.tealAccent)
                        .multilineTextAlignment(.center)
                    if let current {
                        text("Ahora estás en \"\(current.name)\" y pasarás a la nueva.")
                    }
                    if sharesTrips {
                        text("Los viajes que ya tienes en este iPhone pasarán a compartirse con esta familia. No se borra nada.")
                    }
                    text("Todavía no se comparte ningún viaje: falta conectar la sincronización.")
                    Button("Unirme") { model.join(family) }.buttonStyle(ActionButtonStyle())
                    Button("Cancelar") { model.dismissInvitation() }
                        .buttonStyle(ActionButtonStyle(fill: Theme.card, text: Theme.tealAccent))
                }
            }
            .padding(28)
            .padding(.top, 40)
            .frame(maxWidth: .infinity)
        }
        .background(Theme.paper)
    }

    private func title(_ value: String) -> some View {
        Text(value).appFont(.title, 28).foregroundStyle(Theme.ink).multilineTextAlignment(.center)
            .accessibilityAddTraits(.isHeader)
    }

    private func text(_ value: String) -> some View {
        Text(verbatim: value).appFont(.body, 17).foregroundStyle(Theme.ink).multilineTextAlignment(.center)
    }
}

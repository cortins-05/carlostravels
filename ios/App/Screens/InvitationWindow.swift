import CarlosCore
import CarlosStore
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
    @State var working = false
    @State var problem: Problem?

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                switch prompt {
                case .joined(let group):
                    title(group.kind == .friends ? "Ya estás en el grupo" : "Ya sois familia")
                    Entrance(.stamp, fresh: model.motion.enabled) { _ in
                        Text(verbatim: group.name).appFont(.title, 34).foregroundStyle(Theme.berryAccent)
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
                case .confirm(let invite):
                    confirm(invite)
                case .driveSignIn(let group):
                    title("Entra con la cuenta \(group.kind.ofThe)")
                    text("\(group.kind == .friends ? "Vuestro grupo" : "Vuestra familia") usa Google Drive: entra con su cuenta para ver los viajes de \"\(group.name)\".")
                    DriveSignInView(groupId: group.id) { _ in model.dismissInvitation() }
                    Button("Ahora no") { model.dismissInvitation() }
                        .buttonStyle(ActionButtonStyle(fill: Theme.card, text: Theme.tealAccent))
                }
            }
            .padding(28)
            .padding(.top, 40)
            .frame(maxWidth: .infinity)
        }
        .background(Theme.paper)
    }

    /// Accepting adds a group: it never replaces one nor moves a trip.
    @ViewBuilder
    private func confirm(_ invite: Invite) -> some View {
        let family = invite.family
        let friends = invite.kind == .friends
        let own = model.status(family.id)
        if let server = invite.server {
            if let state = own?.state, state.kind == .server, state.server == server.url,
               state.problem != .unauthorized {
                title("Ya estás conectado")
                text("Ya estás conectado a ese servidor. No cambia nada.")
                Button("Vale") { model.dismissInvitation() }.buttonStyle(ActionButtonStyle())
            } else {
                title("Esta invitación quiere copiar tus viajes en este servidor")
                Text(verbatim: ServerAddress.host(server.url)).appFont(.title, 30).foregroundStyle(Theme.berryAccent)
                    .multilineTextAlignment(.center)
                    .textSelection(.enabled)
                text(friends
                    ? "Sigue solo si es el servidor de vuestro grupo y te lo ha enviado alguien de él. Los viajes de este grupo, fotos incluidas, se subirán ahí."
                    : "Sigue solo si es el servidor de tu familia y te lo ha enviado alguien de ella. Los viajes de este grupo, fotos incluidas, se subirán ahí.")
                if let state = own?.state, state.kind != .local, state.server != server.url {
                    text("Ahora compartes en otro sitio (\(state.place)). Dejarás de hacerlo allí; no se borra nada.")
                }
                Text(verbatim: family.name).appFont(.title, 24).foregroundStyle(Theme.tealAccent)
                if let problem { text(problem.spanish(invite.kind)) }
                Button(working ? "Un momento…" : friends ? "Sí, es el de mi grupo" : "Sí, es el de mi familia") {
                    working = true
                    problem = nil
                    Task {
                        problem = await model.joinServer(invite)
                        working = false
                    }
                }
                .buttonStyle(ActionButtonStyle())
                .disabled(working)
                cancel
            }
        } else if let own, !(invite.drive && own.state.kind != .drive) {
            title(friends ? "Ya estás en este grupo" : "Ya estás en esta familia")
            text("No cambia nada en \"\(own.group.name)\".")
            Button("Vale") { model.dismissInvitation() }.buttonStyle(ActionButtonStyle())
        } else {
            title("¿Unirte \(friends ? "al grupo" : "a la familia") \"\(family.name)\"?")
            if !model.groups.isEmpty && own == nil { text("Tus otros grupos y sus viajes no cambian.") }
            text(friends
                ? "La invitación solo dice a qué grupo unirte; no da acceso a nada por sí sola. Únete solo si te la ha enviado alguien del grupo."
                : "La invitación solo dice a qué familia unirte; no da acceso a nada por sí sola. Únete solo si te la ha enviado alguien de tu familia.")
            if invite.drive {
                text("\(friends ? "Vuestro grupo" : "Vuestra familia") usa Google Drive: después te pediremos entrar con su cuenta.")
            }
            Button("Unirme") {
                working = true
                Task {
                    await model.join(invite)
                    working = false
                }
            }
            .buttonStyle(ActionButtonStyle())
            .disabled(working)
            cancel
        }
    }

    private var cancel: some View {
        Button("Cancelar") { model.dismissInvitation() }
            .buttonStyle(ActionButtonStyle(fill: Theme.card, text: Theme.tealAccent))
            .disabled(working)
    }

    private func title(_ value: String) -> some View {
        Text(value).appFont(.title, 28).foregroundStyle(Theme.ink).multilineTextAlignment(.center)
            .accessibilityAddTraits(.isHeader)
    }

    private func text(_ value: String) -> some View {
        Text(verbatim: value).appFont(.body, 17).foregroundStyle(Theme.ink).multilineTextAlignment(.center)
    }
}

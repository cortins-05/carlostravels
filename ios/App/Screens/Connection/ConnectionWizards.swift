import CarlosCore
import CarlosStore
import SwiftUI
import UIKit

private struct StepCard<Content: View>: View {
    let number: Int
    let total: Int
    let title: String
    let text: String
    @ViewBuilder var content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Paso \(number) de \(total)").appFont(.hand, 22).foregroundStyle(Theme.berryAccent)
            CardTitle(title)
            Text(text).appFont(.body, 16)
            content
        }
        .notebookCard()
    }
}

private struct NextButton: View {
    var title = "Hecho, siguiente"
    var disabled = false
    let action: () -> Void

    var body: some View {
        Button(action: action) { Text(title).frame(maxWidth: .infinity) }
            .buttonStyle(ActionButtonStyle())
            .disabled(disabled)
            .opacity(disabled ? 0.5 : 1)
    }
}

private struct PageLink: View {
    let title: String
    let address: String
    @Environment(\.openURL) var openURL

    var body: some View {
        Button {
            if let url = URL(string: address) { openURL(url) }
        } label: {
            Label(title, systemImage: "arrow.up.right.square").frame(maxWidth: .infinity)
        }
        .buttonStyle(ActionButtonStyle(fill: Theme.teal))
    }
}

/// The steps to prepare the family's Google project, done once per family. The iPhone needs an
/// OAuth client of its own in the same project the Android phones use.
struct DriveWizard: View {
    let groupId: String
    let step: Int
    let go: (Int) -> Void
    /// The group that ended up connected.
    let finished: (String) -> Void
    @Environment(AppModel.self) var model
    @State var copied = false

    private static let console = "https://console.developers.google.com/auth/"
    private var identifier: String { Bundle.main.bundleIdentifier ?? "" }
    private var kind: GroupKind { model.status(groupId)?.group.kind ?? .family }

    var body: some View {
        switch step {
        case 1:
            card(1, "Elegid una cuenta de Google \(kind.ofThe)",
                 "Todos los móviles entrarán con esta misma cuenta. Vale una que ya tengáis o una nueva solo para los viajes. Usadla en todos los pasos.")
        case 2:
            card(2, "Crea el proyecto",
                 "Abre la página, escribe «Carlos Travels» en «Project name» y toca «Create». Las páginas de Google pueden salir en inglés.",
                 link: ("Abrir «Create a project»", "https://console.cloud.google.com/projectcreate"))
        case 3:
            card(3, "Activa la API de Drive",
                 "Abre la página, comprueba que arriba pone tu proyecto y toca «Next» y «Enable».",
                 link: ("Activar Drive API", "https://console.cloud.google.com/apis/enableflow;apiid=drive.googleapis.com"))
        case 4:
            card(4, "Rellena la pantalla de permiso",
                 "Toca «Get Started». Nombre de la app: «Carlos Travels». Correo de ayuda y de contacto: \(kind == .friends ? "el tuyo o el del grupo" : "el de la familia"). En «Audience» elige «External». Acepta las condiciones y toca «Create».",
                 link: ("Abrir «Branding»", Self.console + "branding"))
        case 5:
            card(5, "Publícala «en producción»",
                 "En «Audience», toca «Publish app» y confirma. Debe quedar en «In production». Importante: en «Testing» el permiso caduca a los 7 días.",
                 link: ("Abrir «Audience»", Self.console + "audience"))
        case 6:
            StepCard(
                number: 6, total: 7, title: "Presenta esta app a Google",
                text: "Toca «Create client», en tipo elige «iOS», pega en «Bundle ID» el identificador de abajo y toca «Create». Copia el «Client ID» que aparece: lo pegarás en el paso siguiente. Hazlo en el mismo proyecto, aunque ya tenga el cliente de Android."
            ) {
                VStack(alignment: .leading, spacing: 4) {
                    Text("Identificador de esta app").appFont(.bold, 13).foregroundStyle(Theme.muted)
                    Text(verbatim: identifier).appFont(.bold, 15).textSelection(.enabled)
                    Button(copied ? "Copiado" : "Copiar") {
                        UIPasteboard.general.string = identifier
                        copied = true
                    }
                    .appFont(.bold, 15).foregroundStyle(Theme.tealAccent).frame(minHeight: 44)
                }
                PageLink(title: "Abrir «Clients»", address: Self.console + "clients")
                NextButton { go(7) }
            }
        case 7:
            VStack(alignment: .leading, spacing: 12) {
                Text("Paso 7 de 7").appFont(.hand, 22).foregroundStyle(Theme.berryAccent)
                CardTitle("Entra con la cuenta \(kind.ofThe)")
                DriveSignInView(groupId: groupId, onConnected: finished)
            }
            .notebookCard()
        default:
            VStack(alignment: .leading, spacing: 12) {
                CardTitle("¿Alguien \(kind.ofThe) ya ha preparado el «proyecto» de Google?")
                Text("Se prepara una sola vez y sirve para todos los grupos. Si ya está, en este móvil solo hay que entrar. Si se preparó desde un Android, falta crear el cliente de iPhone.")
                    .appFont(.body, 15)
                NextButton(title: "Sí, ya está preparado") { go(7) }
                Button {
                    go(6)
                } label: {
                    Text("Sí, pero solo para Android").frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle(fill: Theme.teal))
                Button {
                    go(1)
                } label: {
                    Text("No, hay que prepararlo").frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle(fill: Theme.card, text: Theme.tealAccent))
                if kind == .friends { FriendsWarning() }
            }
            .notebookCard()
        }
    }

    private func card(_ number: Int, _ title: String, _ text: String, link: (String, String)? = nil) -> some View {
        StepCard(number: number, total: 7, title: title, text: text) {
            if let link { PageLink(title: link.0, address: link.1) }
            NextButton { go(number + 1) }
        }
    }
}

/// Friends share one Google account, so it is better one made for them.
struct FriendsWarning: View {
    var body: some View {
        Text("En un grupo de amigos todos entran con la misma cuenta de Google: cread una solo para este grupo.")
            .appFont(.body, 15).foregroundStyle(Theme.onSun)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(12)
            .background(Theme.sun, in: RoundedRectangle(cornerRadius: 8))
    }
}

struct ServerWizard: View {
    let groupId: String
    let step: Int
    let go: (Int) -> Void
    let finished: (String) -> Void
    @Environment(AppModel.self) var model
    @AppStorage var address: String
    @State var code = ""
    @State var working = false
    @State var problem: Problem?

    init(groupId: String, step: Int, go: @escaping (Int) -> Void, finished: @escaping (String) -> Void) {
        self.groupId = groupId
        self.step = step
        self.go = go
        self.finished = finished
        _address = AppStorage(wrappedValue: "", "connection.address." + groupId)
    }

    private var normalised: String? { ServerAddress.normalise(address) }
    private var kind: GroupKind { model.status(groupId)?.group.kind ?? .family }

    var body: some View {
        switch step {
        case 1:
            StepCard(
                number: 2, total: 3, title: "¿Cuál es la dirección?",
                text: "El nombre del servidor y, si no es el normal, el puerto. Por ejemplo: viajes.midominio.es o viajes.midominio.es:8443."
            ) {
                field(TextField("Dirección del servidor", text: $address)
                    .keyboardType(.URL)
                    .textInputAutocapitalization(.never))
                if !address.isEmpty && normalised == nil {
                    Text("Escribe un nombre con dominio, sin «/» y sin direcciones de números.")
                        .appFont(.body, 14).foregroundStyle(Theme.berryAccent)
                }
                failure
                NextButton(title: working ? "Un momento…" : "Comprobar", disabled: working || normalised == nil) {
                    guard let server = normalised else { return }
                    run {
                        try await model.connection(groupId).probe(server)
                        go(2)
                    }
                }
            }
        case 2:
            StepCard(
                number: 3, total: 3, title: "Escribe el código",
                text: "Son 32 letras y números, de «carlos-server bootstrap» (el primer móvil) o de una invitación. Sirve una sola vez."
            ) {
                field(TextField("Código de emparejamiento", text: $code, axis: .vertical)
                    .textInputAutocapitalization(.characters))
                failure
                NextButton(title: working ? "Un momento…" : "Conectar", disabled: working || code.isEmpty) {
                    guard let server = normalised else { return go(1) }
                    run {
                        let joined = try await model.connection(groupId).connectServer(
                            server, code: code, kind: kind)
                        model.reload()
                        model.syncNow(group: joined.id)
                        finished(joined.id)
                    }
                }
            }
        default:
            StepCard(
                number: 1, total: 3, title: "Necesitas el servidor en marcha",
                text: "Se instala una vez en un ordenador, con su guía. Necesitarás su dirección y un código de emparejamiento o una invitación."
            ) {
                PageLink(
                    title: "Abrir la guía del servidor",
                    address: "https://github.com/cortins-05/carlostravels/blob/main/docs/servidor.md")
                NextButton { go(1) }
            }
        }
    }

    @ViewBuilder
    private var failure: some View {
        if let problem { Text(problem.spanish(kind)).appFont(.body, 15).foregroundStyle(Theme.berryAccent) }
    }

    private func field(_ content: some View) -> some View {
        content.autocorrectionDisabled()
            .appFont(.body, 16)
            .padding(.horizontal, 12)
            .frame(minHeight: 48)
            .background(Theme.paper, in: RoundedRectangle(cornerRadius: 8))
    }

    private func run(_ work: @escaping @MainActor () async throws -> Void) {
        working = true
        problem = nil
        Task {
            do {
                try await work()
            } catch {
                problem = await model.connection(groupId).problem(of: error)
            }
            working = false
        }
    }
}

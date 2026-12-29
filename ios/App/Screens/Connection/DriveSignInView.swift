import AuthenticationServices
import CarlosCore
import CarlosStore
import SwiftUI

/// The last step on every iPhone: the client ID if it is not known yet, Google's own sign-in page
/// in the system browser and, when there is a doubt, which family's trips to join.
struct DriveSignInView: View {
    let groupId: String
    /// The group that ended up connected: this one, or the one found in that account.
    let onConnected: (String) -> Void
    @Environment(AppModel.self) var model
    @Environment(\.webAuthenticationSession) var web
    @State var typed = ""
    @State var editing = false
    @State var working = false
    @State var problem: Problem?
    @State var otherAccount: String?
    @State var found: [Family]?

    private var status: GroupStatus? { model.status(groupId) }
    private var kind: GroupKind { status?.group.kind ?? .family }
    private var connection: Connection { model.connection(groupId) }
    private var clientId: String? { status?.state.iosClientId }
    private var trimmed: String { typed.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if kind == .friends { FriendsWarning() }
            if clientId == nil || editing {
                clientField
            } else if let found {
                pick(found)
            } else {
                Text("Google puede avisar de que no ha verificado la app: es vuestro propio proyecto, toca «Advanced» y continúa. Solo se pide ver los archivos que crea esta app.")
                    .appFont(.body, 15)
                Button {
                    signIn()
                } label: {
                    Text(working ? "Un momento…" : "Entrar con Google").frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle())
                .disabled(working)
                Button("Cambiar el ID de cliente") {
                    typed = clientId ?? ""
                    editing = true
                }
                .appFont(.bold, 14).foregroundStyle(Theme.tealAccent).frame(minHeight: 44)
            }
            if let message = otherAccount ?? problem?.spanish(kind) {
                Text(message).appFont(.body, 15).foregroundStyle(Theme.berryAccent)
            }
        }
        .foregroundStyle(Theme.ink)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var clientField: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Pega el «Client ID» del cliente iOS. Termina en .apps.googleusercontent.com y no es secreto.")
                .appFont(.body, 15)
            TextField("ID de cliente de iOS", text: $typed, axis: .vertical)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.URL)
                .appFont(.body, 15)
                .padding(.horizontal, 12)
                .frame(minHeight: 48)
                .background(Theme.paper, in: RoundedRectangle(cornerRadius: 8))
            PasteButton(payloadType: String.self) { @Sendable strings in
                guard let text = strings.first else { return }
                Task { @MainActor in typed = text }
            }
            Button {
                let value = trimmed
                editing = false
                found = nil
                Task { await connection.setClientId(value) }
            } label: {
                Text("Guardar").frame(maxWidth: .infinity)
            }
            .buttonStyle(ActionButtonStyle())
            .disabled(!IOSClientID.isValid(trimmed))
            .opacity(IOSClientID.isValid(trimmed) ? 1 : 0.5)
        }
    }

    @ViewBuilder
    private func pick(_ families: [Family]) -> some View {
        let own = status?.group.family
        Text("En este Drive ya hay viajes").appFont(.title, 19)
        Text("¿A cuál quieres unirte?").appFont(.body, 15)
        ForEach(families, id: \.id) { family in
            Button {
                connect(family)
            } label: {
                Text("Unirme a «\(family.name)»").frame(maxWidth: .infinity)
            }
            .buttonStyle(ActionButtonStyle())
            .disabled(working)
        }
        if let own, !families.contains(where: { $0.id == own.id }) {
            Button {
                connect(own)
            } label: {
                Text("Guardar aquí «\(own.name)»").frame(maxWidth: .infinity)
            }
            .buttonStyle(ActionButtonStyle(fill: Theme.teal))
            .disabled(working)
        }
        Button("Usar otra cuenta") {
            found = nil
            Task {
                await connection.discardSignIn()
                signIn()
            }
        }
        .appFont(.bold, 14).foregroundStyle(Theme.tealAccent).frame(minHeight: 44)
    }

    private func signIn() {
        guard let clientId, !working else { return }
        working = true
        problem = nil
        otherAccount = nil
        Task {
            defer { working = false }
            do {
                // A connected group only renews its own account.
                let account = status?.state.kind == .drive ? status?.state.account : nil
                let request = OAuthRequest(clientId: clientId, account: account)
                let callback = try await web.authenticate(
                    using: request.url, callbackURLScheme: request.callbackScheme)
                try await connection.signIn(request, callback: callback)
                // Those this phone is already in have their own page.
                let families = try await connection.driveFamilies().filter { family in
                    family.id == groupId || !model.groups.contains { $0.id == family.id }
                }
                if let own = status?.group.family, families.isEmpty || families.contains(where: { $0.id == own.id }) {
                    try await finish(own)
                } else {
                    found = families
                }
            } catch let error as ASWebAuthenticationSessionError where error.code == .canceledLogin {
                // Closing the browser is not a failure.
            } catch let error as OtherAccount {
                otherAccount = error.message
            } catch {
                problem = await connection.problem(of: error)
            }
        }
    }

    private func connect(_ family: Family) {
        working = true
        problem = nil
        otherAccount = nil
        Task {
            defer { working = false }
            do {
                try await finish(family)
            } catch let error as OtherAccount {
                otherAccount = error.message
            } catch {
                problem = await connection.problem(of: error)
            }
        }
    }

    private func finish(_ family: Family) async throws {
        try await connection.connectDrive(family)
        model.reload()
        model.syncNow(group: family.id)
        onConnected(family.id)
    }
}

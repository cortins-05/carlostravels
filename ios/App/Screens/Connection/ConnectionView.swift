import CarlosCore
import CarlosStore
import SwiftUI

/// Where the trips are shared: the state, the choice of place and leaving it.
struct ConnectionView: View {
    enum Page: Equatable {
        case home, choose, change, done
        case drive(Int)
        case server(Int)
    }

    let groupId: String
    /// What was connected turned out to be another group: its id.
    let onOther: (String) -> Void
    @Environment(AppModel.self) var model
    @State var page: Page = .home
    /// The wizard left half done, to take it up again.
    @AppStorage var saved: String
    @State var tested: String?
    @State var testing = false
    @State var devices: [ServerDevice]?
    @State var revoking: ServerDevice?
    @State var stopping = false
    @State var missing = 0
    @State var downloading: String?
    @State var changeResult: String?

    init(groupId: String, onOther: @escaping (String) -> Void) {
        self.groupId = groupId
        self.onOther = onOther
        _saved = AppStorage(wrappedValue: "", "connection.wizard." + groupId)
    }

    private var state: ConnectionState { model.status(groupId)?.state ?? ConnectionState() }
    private var kind: GroupKind { model.status(groupId)?.group.kind ?? .family }
    private var connection: Connection { model.connection(groupId) }

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                switch page {
                case .home:
                    if state.kind == .local { choose } else { home }
                case .choose: choose
                case .change: change
                case .drive(let step):
                    DriveWizard(groupId: groupId, step: step, go: { show(.drive($0)) }, finished: { finish($0) })
                case .server(let step):
                    ServerWizard(groupId: groupId, step: step, go: { show(.server($0)) }, finished: { finish($0) })
                case .done: done
                }
            }
            .foregroundStyle(Theme.ink)
            .padding(20)
        }
        .background(Theme.paper)
        .scrollDismissesKeyboard(.interactively)
        .navigationTitle("Conexión")
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(page != .home)
        .toolbar {
            if page != .home {
                ToolbarItem(placement: .topBarLeading) { Button("Atrás") { back() } }
            }
        }
    }

    private func show(_ next: Page) {
        switch next {
        case .drive(let step): saved = "drive:\(step)"
        case .server(let step): saved = "server:\(step)"
        default: break
        }
        page = next
    }

    private func back() {
        switch page {
        case .drive(let step) where step > 0: show(.drive(step - 1))
        case .server(let step) where step > 0: show(.server(step - 1))
        case .drive, .server: page = state.kind == .local ? .home : .choose
        default: page = .home
        }
    }

    private func finish(_ connected: String) {
        saved = ""
        if connected == groupId { page = .done } else { onOther(connected) }
    }

    private var resume: Page? {
        let parts = saved.split(separator: ":")
        guard parts.count == 2, let step = Int(parts[1]), step > 0 else { return nil }
        return parts[0] == "drive" ? .drive(step) : .server(step)
    }

    // MARK: State

    @ViewBuilder
    private var home: some View {
        VStack(alignment: .leading, spacing: 10) {
            CardTitle(state.place)
            Text(state.summary).appFont(.bold, 16).foregroundStyle(Theme.tealAccent)
            if state.syncing { ProgressView() }
            if let problem = state.problem {
                Text(problem.spanish(kind)).appFont(.body, 15).foregroundStyle(Theme.berryAccent)
                if problem == .signInNeeded {
                    Button {
                        show(.drive(7))
                    } label: {
                        Text("Entrar con Google").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(ActionButtonStyle())
                }
            }
            ForEach(state.details(kind), id: \.self) { line in
                Text(line).appFont(.body, 14).foregroundStyle(Theme.muted)
            }
            NavigationLink {
                SyncScreen(only: groupId)
            } label: {
                LinkRow(title: "Sincronización")
            }
            .buttonStyle(.pressable)
            Button {
                model.syncNow(group: groupId)
            } label: {
                Text("Sincronizar ahora").frame(maxWidth: .infinity)
            }
            .buttonStyle(ActionButtonStyle())
            .disabled(state.syncing)
            Button {
                testing = true
                tested = nil
                Task {
                    let problem = await connection.test()
                    tested = problem?.spanish(kind) ?? "Todo correcto: se llega y este móvil tiene permiso."
                    testing = false
                }
            } label: {
                Text(testing ? "Un momento…" : "Probar conexión").frame(maxWidth: .infinity)
            }
            .buttonStyle(ActionButtonStyle(fill: Theme.teal))
            .disabled(testing)
            if let tested { Text(tested).appFont(.body, 15) }
            Text("Con la app cerrada, iOS decide cuándo deja sincronizar: puede tardar horas o no hacerlo. Al abrirla se sincroniza siempre que haya red.")
                .appFont(.body, 13).foregroundStyle(Theme.muted)
        }
        .notebookCard()
        if state.kind == .server { deviceCard }
        VStack(alignment: .leading, spacing: 0) {
            Button {
                changeResult = nil
                page = .change
                Task { missing = await connection.missingOriginals() }
            } label: {
                LinkRow(title: "Cambiar de sitio")
            }
            .buttonStyle(.pressable)
            Button("Dejar de compartir en este móvil") { stopping = true }
                .appFont(.bold, 15).foregroundStyle(Theme.berryAccent).frame(minHeight: 48)
        }
        .notebookCard()
        .confirmationDialog("Dejar de compartir en este móvil", isPresented: $stopping, titleVisibility: .visible) {
            Button("Dejar de compartir", role: .destructive) {
                devices = nil
                Task { await connection.disconnect() }
            }
        } message: {
            Text("Los viajes se quedan en este móvil y lo que ya está subido no se borra.")
        }
    }

    private var deviceCard: some View {
        VStack(alignment: .leading, spacing: 8) {
            CardTitle("Móviles \(kind.ofThe)")
            if let devices {
                ForEach(devices) { device in
                    HStack {
                        Text(deviceTitle(device)).appFont(.body, 15)
                        Spacer()
                        if device.current != true && device.revokedAt == nil {
                            Button("Quitar acceso") { revoking = device }
                                .appFont(.bold, 14).foregroundStyle(Theme.berryAccent)
                        }
                    }
                    .frame(minHeight: 44)
                    Theme.dotted.frame(height: 1)
                }
            }
            Button("Ver los móviles") { loadDevices() }
                .appFont(.bold, 15).foregroundStyle(Theme.tealAccent).frame(minHeight: 48)
        }
        .notebookCard()
        .confirmationDialog(
            "¿Quitar el acceso a \(revoking?.name ?? "")?",
            isPresented: Binding(get: { revoking != nil }, set: { if !$0 { revoking = nil } }),
            titleVisibility: .visible, presenting: revoking
        ) { device in
            Button("Quitar acceso", role: .destructive) {
                Task {
                    do {
                        try await connection.revoke(device.deviceId)
                        loadDevices()
                    } catch {
                        tested = await connection.problem(of: error).spanish(kind)
                    }
                }
            }
        } message: { _ in
            Text("Dejará de sincronizar. Lo que ya tiene guardado se queda en ese móvil.")
        }
    }

    private func deviceTitle(_ device: ServerDevice) -> String {
        if device.current == true { return "\(device.name) (este)" }
        return device.revokedAt == nil ? device.name : "\(device.name) · sin acceso"
    }

    private func loadDevices() {
        Task {
            do {
                devices = try await connection.devices()
            } catch {
                tested = await connection.problem(of: error).spanish(kind)
            }
        }
    }

    // MARK: Choosing and changing

    @ViewBuilder
    private var choose: some View {
        ScreenHeader(title: "Conexión", subtitle: "¿Dónde queréis guardar vuestros viajes?")
        option(
            "Solo en este móvil",
            "No se comparte nada y no hay que preparar nada. Si desinstalas la app, se borra.",
            current: state.kind == .local, action: nil)
        option(
            "Google Drive",
            "En el Drive de una cuenta de Google \(kind.ofThe). Se prepara una vez, con calma.",
            current: state.kind == .drive) { show(.drive(0)) }
        option(
            "Servidor propio",
            "En un ordenador de casa o un servidor vuestro. Para quien ya tenga uno.",
            current: state.kind == .server) { show(.server(0)) }
        if let resume {
            Button("Seguir donde lo dejaste") { page = resume }.buttonStyle(ActionButtonStyle())
        }
    }

    @ViewBuilder
    private func option(_ title: String, _ text: String, current: Bool, action: (() -> Void)?) -> some View {
        let card = VStack(alignment: .leading, spacing: 6) {
            CardTitle(title)
            Text(text).appFont(.body, 15).multilineTextAlignment(.leading)
            if current { Text("Lo que usas ahora").appFont(.hand, 22).foregroundStyle(Theme.berryAccent) }
        }
        .notebookCard()
        if let action {
            Button(action: action) { card }.buttonStyle(.pressable)
        } else {
            card
        }
    }

    @ViewBuilder
    private var change: some View {
        VStack(alignment: .leading, spacing: 10) {
            CardTitle("Cambiar de sitio no borra nada")
            Text("Todo lo que hay en este móvil se subirá otra vez al sitio nuevo. En el sitio anterior no se borra nada. Los demás móviles también tienen que cambiar para seguir compartiendo.")
                .appFont(.body, 15)
            if missing > 0 {
                Text(missing == 1
                    ? "Hay 1 original que solo está en el sitio anterior. Descárgalo antes, para que también llegue al nuevo."
                    : "Hay \(missing) originales que solo están en el sitio anterior. Descárgalos antes, para que también lleguen al nuevo.")
                    .appFont(.body, 15)
                Button {
                    download()
                } label: {
                    Text(downloading ?? "Descargar originales").frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle(fill: Theme.teal))
                .disabled(downloading != nil)
            }
            if let changeResult { Text(changeResult).appFont(.body, 15) }
            Button {
                page = .choose
            } label: {
                Text("Continuar").frame(maxWidth: .infinity)
            }
            .buttonStyle(ActionButtonStyle())
            .disabled(downloading != nil)
        }
        .notebookCard()
    }

    private func download() {
        downloading = "Un momento…"
        changeResult = nil
        Task {
            do {
                let failed = try await connection.downloadOriginals { done, total in
                    Task { @MainActor in downloading = "Descargando \(done) de \(total)…" }
                }
                if failed > 0 {
                    changeResult = failed == 1
                        ? "No se ha podido descargar 1 original. Sigue en el sitio anterior."
                        : "No se han podido descargar \(failed) originales. Siguen en el sitio anterior."
                }
            } catch {
                changeResult = await connection.problem(of: error).spanish(kind)
            }
            missing = await connection.missingOriginals()
            downloading = nil
        }
    }

    private var done: some View {
        VStack(alignment: .leading, spacing: 10) {
            CardTitle("Listo, ya se comparte")
            Text("La primera subida puede tardar. Puedes seguir usando la app, también sin conexión.")
                .appFont(.body, 16)
            Button {
                page = .home
            } label: {
                Text("Ver cómo va").frame(maxWidth: .infinity)
            }
            .buttonStyle(ActionButtonStyle())
        }
        .notebookCard()
    }
}

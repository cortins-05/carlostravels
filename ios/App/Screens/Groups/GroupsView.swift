import CarlosCore
import CarlosStore
import SwiftUI

/// The pages reached from "Grupos".
enum GroupRoute: Hashable {
    case group(String)
    case invite(String)
    case connection(String)
    case sync(String)
}

/// "Grupos": a card for each group of this iPhone, how to get into another one and what belongs
/// only to this phone.
struct GroupsView: View {
    /// Right after the name, at first use: there is a way to go on without a group.
    var firstRun = false
    @Environment(AppModel.self) var model
    @Environment(\.dismiss) var dismiss
    @State var path: [GroupRoute] = []
    @State var creating = false
    @State var name = ""
    @State var kind = GroupKind.family
    @State var pasted = ""
    @State var scanning = false
    @State var myName = ""
    @State var myColor = ""
    @AppStorage(Appearance.storageKey) var appearance = Appearance.automatic.rawValue

    private var trimmedName: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        NavigationStack(path: $path) {
            ScrollView {
                VStack(spacing: 18) {
                    ScreenHeader(title: "Grupos", subtitle: "Con quién compartes cada viaje")
                    if model.groups.isEmpty {
                        Text("Un grupo junta los móviles que comparten unos viajes: la familia, unos amigos… Cada uno tiene los suyos, separados de los demás.")
                            .appFont(.body, 15).foregroundStyle(Theme.muted)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    ForEach(Array(model.groups.enumerated()), id: \.element.id) { index, status in
                        groupCard(status, tilt: index % 2 == 0 ? -0.6 : 0.6)
                    }
                    createCard
                    joinCard
                    heading("En este móvil")
                    profileCard
                    appearanceCard
                    dataCard
                    aboutCard
                    if firstRun && model.groups.isEmpty {
                        Button("Ahora no") { dismiss() }
                            .appFont(.bold, 16).foregroundStyle(Theme.tealAccent).frame(minHeight: 48)
                    }
                }
                .foregroundStyle(Theme.ink)
                .padding(20)
            }
            .background(Theme.paper)
            .scrollDismissesKeyboard(.interactively)
            .navigationTitle("Grupos")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } }
            }
            .navigationDestination(for: GroupRoute.self) { route in
                switch route {
                case .group(let id): GroupView(groupId: id, path: $path)
                case .invite(let id): InviteView(groupId: id)
                case .connection(let id):
                    // What was connected may turn out to be another group: its page then.
                    ConnectionView(groupId: id, onOther: { path = [.group($0)] })
                case .sync(let id): SyncScreen(only: id)
                }
            }
            .fullScreenCover(isPresented: $scanning) {
                QRScanner { model.receive(link: $0) }
            }
            .onAppear {
                myName = model.profile?.name ?? ""
                myColor = model.profile?.color ?? Theme.memberColors[0]
            }
        }
    }

    private func heading(_ text: String) -> some View {
        Text(text).appFont(.hand, 26).foregroundStyle(Theme.berryAccent)
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityAddTraits(.isHeader)
    }

    private func groupCard(_ status: GroupStatus, tilt: Double) -> some View {
        Button {
            path.append(.group(status.id))
        } label: {
            VStack(alignment: .leading, spacing: 4) {
                Text(verbatim: status.group.name).appFont(.title, 24).multilineTextAlignment(.leading)
                Text(status.group.kind.name).appFont(.hand, 20).foregroundStyle(Theme.berryAccent)
                Text(status.state.place).appFont(.body, 15).multilineTextAlignment(.leading)
                if status.state.kind != .local {
                    Text(status.state.summary).appFont(.body, 13).foregroundStyle(Theme.muted)
                        .multilineTextAlignment(.leading)
                }
            }
            .notebookCard()
            .overlay(alignment: .top) { Tape().offset(y: -9) }
            .rotationEffect(.degrees(tilt))
        }
        .buttonStyle(.pressable)
        .accessibilityIdentifier("group-\(status.group.name)")
    }

    @ViewBuilder
    private var createCard: some View {
        if creating {
            VStack(alignment: .leading, spacing: 10) {
                KindPicker(selection: $kind)
                field(TextField(kind.nameField, text: $name))
                Button {
                    guard let group = model.createGroup(name: name, kind: kind) else { return }
                    creating = false
                    name = ""
                    path.append(.group(group.id))
                } label: {
                    Text("Crear").frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle())
                .disabled(!Invitation.isValidName(trimmedName))
                .opacity(Invitation.isValidName(trimmedName) ? 1 : 0.5)
            }
            .notebookCard()
        } else {
            Button {
                creating = true
            } label: {
                Label("Crear un grupo", systemImage: "plus").frame(maxWidth: .infinity)
            }
            .buttonStyle(ActionButtonStyle())
        }
    }

    private var joinCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            CardTitle("Unirme con una invitación")
            Button {
                scanning = true
            } label: {
                Label("Escanear QR", systemImage: "qrcode.viewfinder").frame(maxWidth: .infinity)
            }
            .buttonStyle(ActionButtonStyle(fill: Theme.teal))
            field(
                TextField("Enlace de invitación", text: $pasted, axis: .vertical)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.URL))
            PasteButton(payloadType: String.self) { @Sendable strings in
                guard let link = strings.first else { return }
                Task { @MainActor in pasted = link }
            }
            .accessibilityLabel("Pegar el enlace de invitación")
            Button {
                model.receive(link: pasted)
            } label: {
                Text("Continuar con el enlace").appFont(.bold, 15).foregroundStyle(Theme.tealAccent)
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.pressable)
            .disabled(pasted.isEmpty)
            .opacity(pasted.isEmpty ? 0.5 : 1)
        }
        .notebookCard()
    }

    private var profileCard: some View {
        let typed = myName.trimmingCharacters(in: .whitespacesAndNewlines)
        let changed = !typed.isEmpty && (typed != model.profile?.name || myColor != model.profile?.color)
        return VStack(alignment: .leading, spacing: 10) {
            CardTitle("Tu nombre y color")
            field(TextField("Tu nombre", text: $myName).textContentType(.givenName))
            ColorSwatches(selection: $myColor)
            if changed {
                Button {
                    model.saveProfile(Profile(name: typed, color: myColor))
                } label: {
                    Text("Guardar").frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle(fill: Theme.teal))
            }
        }
        .notebookCard()
    }

    private func field(_ content: some View) -> some View {
        content.appFont(.body, 16)
            .padding(.horizontal, 12)
            .frame(minHeight: 48)
            .background(Theme.paper, in: RoundedRectangle(cornerRadius: 8))
    }

    private var appearanceCard: some View {
        VStack(alignment: .leading, spacing: 0) {
            CardTitle("Apariencia")
            ForEach(Appearance.allCases, id: \.rawValue) { option in
                choice(option)
            }
        }
        .notebookCard()
    }

    private func choice(_ option: Appearance) -> some View {
        let selected = Appearance(stored: appearance) == option
        return Button {
            appearance = option.rawValue
        } label: {
            VStack(spacing: 0) {
                HStack {
                    Text(option.spanishName).appFont(selected ? .bold : .body, 16)
                    Spacer()
                    if selected {
                        Image(systemName: "checkmark").font(.headline).foregroundStyle(Theme.tealAccent)
                    }
                }
                .frame(minHeight: 48)
                Theme.dotted.frame(height: 1)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressable)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private var dataCard: some View {
        VStack(alignment: .leading, spacing: 6) {
            CardTitle("Dónde están tus datos")
            Text(model.groups.contains { $0.state.kind != .local }
                ? "En este iPhone y, los de cada grupo que comparte, también en su Drive o servidor. Lo que falte por subir se pierde si borras la app."
                : "De momento tus viajes solo están en este iPhone. Si borras la app, se borran.")
                .appFont(.body, 15)
        }
        .notebookCard()
    }

    private var aboutCard: some View {
        let info = Bundle.main.infoDictionary
        let version = info?["CFBundleShortVersionString"] as? String ?? ""
        let build = info?["CFBundleVersion"] as? String ?? ""
        return VStack(alignment: .leading, spacing: 0) {
            CardTitle("Acerca de")
            HStack {
                Text("Versión").appFont(.body, 15)
                Spacer()
                Text("\(version) (\(build))").appFont(.bold, 15)
            }
            .frame(minHeight: 44)
            .accessibilityElement(children: .combine)
            Theme.dotted.frame(height: 1)
            NavigationLink {
                AttributionsView()
            } label: {
                LinkRow(title: "Atribuciones")
            }
            .buttonStyle(.pressable)
        }
        .notebookCard()
    }
}

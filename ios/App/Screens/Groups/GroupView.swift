import CarlosCore
import CarlosStore
import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit

/// Everything about one group: its name, where it is shared, who to invite and how to leave.
struct GroupView: View {
    let groupId: String
    @Binding var path: [GroupRoute]
    @Environment(AppModel.self) var model
    @State var editing = false
    @State var name = ""
    @State var kind = GroupKind.family
    @State var leaving = false
    @State var unsent = Unsent()

    var body: some View {
        ScrollView {
            // Gone once it has been left.
            if let status = model.status(groupId) {
                VStack(spacing: 18) {
                    Text(verbatim: status.group.name).appFont(.title, 32).multilineTextAlignment(.center)
                        .accessibilityAddTraits(.isHeader)
                    Text(status.group.kind.name).appFont(.hand, 22).foregroundStyle(Theme.berryAccent)
                    rename(status.group)
                    connectionCard(status.state)
                    Button {
                        path.append(.invite(groupId))
                    } label: {
                        Label("Invitar", systemImage: "qrcode").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(ActionButtonStyle())
                    if status.state.kind != .local {
                        Button {
                            path.append(.sync(groupId))
                        } label: {
                            Text("Ver la sincronización").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(ActionButtonStyle(fill: Theme.card, text: Theme.tealAccent))
                        originalsCard(status.state)
                    }
                    leave(status.group)
                }
                .foregroundStyle(Theme.ink)
                .padding(20)
            }
        }
        .background(Theme.paper)
        .scrollDismissesKeyboard(.interactively)
        .navigationTitle("Grupo")
        .navigationBarTitleDisplayMode(.inline)
    }

    @ViewBuilder
    private func rename(_ group: TravelGroup) -> some View {
        if editing {
            let typed = name.trimmingCharacters(in: .whitespacesAndNewlines)
            VStack(alignment: .leading, spacing: 10) {
                KindPicker(selection: $kind)
                TextField(kind.nameField, text: $name)
                    .appFont(.body, 16)
                    .padding(.horizontal, 12)
                    .frame(minHeight: 48)
                    .background(Theme.paper, in: RoundedRectangle(cornerRadius: 8))
                Button {
                    model.rename(TravelGroup(id: group.id, name: typed, kind: kind))
                    editing = false
                } label: {
                    Text("Guardar el nombre").frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle(fill: Theme.teal))
                .disabled(!Invitation.isValidName(typed))
                .opacity(Invitation.isValidName(typed) ? 1 : 0.5)
            }
            .notebookCard()
        } else {
            Button("Cambiar nombre o tipo") {
                name = group.name
                kind = group.kind
                editing = true
            }
            .appFont(.bold, 15).foregroundStyle(Theme.tealAccent).frame(minHeight: 44)
        }
    }

    private func connectionCard(_ state: ConnectionState) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            CardTitle("Conexión")
            if state.kind == .local {
                Text("Los viajes de este grupo están solo en este móvil. Toca para compartirlos.").appFont(.body, 15)
            } else {
                Text(state.place).appFont(.bold, 15)
                Text(state.summary).appFont(.body, 14).foregroundStyle(Theme.muted)
            }
            Button {
                path.append(.connection(groupId))
            } label: {
                LinkRow(title: "Abrir Conexión")
            }
            .buttonStyle(.pressable)
        }
        .notebookCard()
    }

    private func originalsCard(_ state: ConnectionState) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            CardTitle("Fotos originales")
            ForEach([true, false], id: \.self) { wifiOnly in
                let selected = state.wifiOnly == wifiOnly
                Button {
                    Task { await model.connection(groupId).setWifiOnly(wifiOnly) }
                } label: {
                    VStack(spacing: 0) {
                        HStack {
                            Text(wifiOnly ? "Solo con wifi" : "También con datos").appFont(selected ? .bold : .body, 16)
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
        }
        .notebookCard()
    }

    private func leave(_ group: TravelGroup) -> some View {
        Button("Salir del grupo") {
            Task {
                unsent = await model.connection(groupId).unsent()
                leaving = true
            }
        }
        .appFont(.bold, 15).foregroundStyle(Theme.berryAccent).frame(minHeight: 48)
        .confirmationDialog("Salir de «\(group.name)»", isPresented: $leaving, titleVisibility: .visible) {
            Button("Salir y conservar los viajes") { go(removeTrips: false) }
            // Only when nothing of them would be lost.
            if unsent.nothing {
                Button("Salir y quitarlos de este móvil", role: .destructive) { go(removeTrips: true) }
            }
        } message: {
            Text(verbatim: leaveText)
        }
    }

    private var leaveText: String {
        var text = "No se borra nada del Drive, del servidor ni de los demás móviles."
        if !unsent.nothing {
            text += " Para quitarlos tiene que estar todo subido. Falta: \(unsent.words)."
        }
        return text
    }

    private func go(removeTrips: Bool) {
        Task {
            if await model.leave(groupId, removeTrips: removeTrips) { path = [] }
        }
    }
}

struct InviteView: View {
    let groupId: String
    @Environment(AppModel.self) var model
    @State var code: UIImage?
    @State var link: String?
    @State var problem: Problem?
    /// Each server invitation serves one phone: a new one on demand.
    @State var round = 0

    private var status: GroupStatus? { model.status(groupId) }
    private var kind: ConnectionKind { status?.state.kind ?? .local }

    var body: some View {
        ScrollView {
            if let group = status?.group {
                VStack(spacing: 18) {
                    Text(verbatim: group.name).appFont(.title, 28).foregroundStyle(Theme.ink)
                        .multilineTextAlignment(.center)
                    if link != nil, let code {
                        Entrance(
                            .card, fresh: model.motion.shouldPlay("qr:\(group.id)"),
                            entered: { model.motion.markPlayed("qr:\(group.id)") }
                        ) { _ in
                            Image(uiImage: code).interpolation(.none).resizable().scaledToFit()
                                .padding(20)
                                .background(Theme.onFill, in: RoundedRectangle(cornerRadius: 16))
                                .accessibilityLabel("Código QR para unirse a \(group.name)")
                        }
                    } else if let problem {
                        note(problem.spanish(group.kind))
                    } else {
                        ProgressView()
                    }
                    Text("Que la otra persona escanee este código con Carlos Travels, o mándale el enlace.")
                        .appFont(.body, 16).foregroundStyle(Theme.ink).multilineTextAlignment(.center)
                    if let link, let url = URL(string: link) {
                        ShareLink(item: url) {
                            Label("Compartir el enlace", systemImage: "square.and.arrow.up")
                        }
                        .buttonStyle(ActionButtonStyle())
                    }
                    switch kind {
                    case .server:
                        note("Sirve para un solo móvil y caduca en 10 minutos. Para otro móvil, crea otra.")
                        Button("Crear otra invitación") { round += 1 }
                            .buttonStyle(ActionButtonStyle(fill: Theme.card, text: Theme.tealAccent))
                    case .drive:
                        note("La invitación dice a qué grupo unirse; no da acceso a nada. El otro móvil tendrá que entrar con la cuenta de Google \(group.kind.ofThe).")
                    case .local:
                        note("La invitación dice a qué grupo unirse; no da acceso a tus datos. Sus viajes no se comparten todavía: se activa en Conexión.")
                    }
                }
                .padding(24)
            }
        }
        .background(Theme.paper)
        .navigationTitle("Invitar")
        .task(id: "\(kind.rawValue) \(round)") { await make() }
    }

    private func note(_ text: String) -> some View {
        Text(verbatim: text).appFont(.body, 14).foregroundStyle(Theme.muted).multilineTextAlignment(.center)
    }

    private func make() async {
        link = nil
        problem = nil
        guard let group = status?.group else { return }
        let made: String
        switch kind {
        case .server:
            let connection = model.connection(groupId)
            do {
                made = try await connection.serverInvitation()
            } catch {
                problem = await connection.problem(of: error)
                return
            }
        case .drive:
            made = Invitation.webLink(
                group.family, kind: group.kind, drive: true, iosClientId: status?.state.iosClientId)
        case .local:
            made = Invitation.webLink(group.family, kind: group.kind)
        }
        code = Self.qrCode(made)
        link = made
    }

    private static func qrCode(_ text: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage?.transformed(by: CGAffineTransform(scaleX: 10, y: 10)),
              let image = CIContext().createCGImage(output, from: output.extent)
        else { return nil }
        return UIImage(cgImage: image)
    }
}

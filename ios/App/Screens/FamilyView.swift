import CarlosCore
import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit

private let notShared = "Los viajes todavía no se comparten entre móviles: falta conectar la sincronización."

/// "Mi familia", the one place for settings: what belongs to the family (create it, invite, join)
/// and what stays on this phone.
struct FamilyView: View {
    @Environment(AppModel.self) var model
    @Environment(\.dismiss) var dismiss
    @State var name = ""
    @State var pasted = ""
    @State var inviting = false
    @State var scanning = false
    @AppStorage(Appearance.storageKey) var appearance = Appearance.automatic.rawValue

    private var trimmedName: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 18) {
                    ScreenHeader(title: "Mi familia", subtitle: "Quién comparte el cuaderno y cómo lo ves tú")
                    heading("Nuestra familia")
                    familyCard
                    joinCard
                    Text(notShared).appFont(.body, 14).foregroundStyle(Theme.muted)
                        .multilineTextAlignment(.center)
                    heading("En este móvil")
                    appearanceCard
                    dataCard
                    aboutCard
                }
                .foregroundStyle(Theme.ink)
                .padding(20)
            }
            .background(Theme.paper)
            .scrollDismissesKeyboard(.interactively)
            .navigationTitle("Mi familia")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } }
            }
            .navigationDestination(isPresented: $inviting) {
                if let family = model.family { InviteView(family: family) }
            }
            .fullScreenCover(isPresented: $scanning) {
                QRScanner { model.receive(link: $0) }
            }
        }
    }

    private func heading(_ text: String) -> some View {
        Text(text).appFont(.hand, 26).foregroundStyle(Theme.berryAccent)
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityAddTraits(.isHeader)
    }

    @ViewBuilder
    private var familyCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            if let family = model.family {
                Text(family.name).appFont(.title, 24)
                Button {
                    inviting = true
                } label: {
                    Label("Invitar", systemImage: "qrcode").frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle())
            } else {
                CardTitle("Crear")
                field(TextField("Nombre de la familia", text: $name))
                Button {
                    model.createFamily(name: name)
                } label: {
                    Text("Crear familia").frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle())
                .disabled(!Invitation.isValidName(trimmedName))
                .opacity(Invitation.isValidName(trimmedName) ? 1 : 0.5)
                Text("Hasta 40 caracteres. Hazlo solo en el primer móvil; los demás se unen.")
                    .appFont(.body, 13).foregroundStyle(Theme.muted)
            }
        }
        .notebookCard()
    }

    private var joinCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            CardTitle("Unirse")
            Button {
                scanning = true
            } label: {
                Label("Escanear un código QR", systemImage: "qrcode.viewfinder").frame(maxWidth: .infinity)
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
            Text("Los viajes, las fotos y los gastos se guardan solo en este iPhone. Si borras la app, se borran con ella.")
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

private struct InviteView: View {
    let family: Family
    @Environment(AppModel.self) var model
    @State var code: UIImage?

    var body: some View {
        let link = Invitation.webLink(family)
        ScrollView {
            VStack(spacing: 18) {
                Text(family.name).appFont(.title, 28).foregroundStyle(Theme.ink).multilineTextAlignment(.center)
                if let code {
                    Entrance(
                        .card, fresh: model.motion.shouldPlay("qr:\(family.id)"),
                        entered: { model.motion.markPlayed("qr:\(family.id)") }
                    ) { _ in
                        Image(uiImage: code).interpolation(.none).resizable().scaledToFit()
                            .padding(20)
                            .background(Theme.onFill, in: RoundedRectangle(cornerRadius: 16))
                            .accessibilityLabel("Código QR de la invitación a \(family.name)")
                    }
                }
                Text("Que lo escaneen desde \"Mi familia\" en Carlos Travels o con la cámara del móvil.")
                    .appFont(.body, 16).foregroundStyle(Theme.ink).multilineTextAlignment(.center)
                if let url = URL(string: link) {
                    ShareLink(item: url) {
                        Label("Compartir el enlace", systemImage: "square.and.arrow.up")
                    }
                    .buttonStyle(ActionButtonStyle())
                }
                Text("La invitación dice a qué familia unirse; no da acceso a tus datos. \(notShared)")
                    .appFont(.body, 14).foregroundStyle(Theme.muted).multilineTextAlignment(.center)
            }
            .padding(24)
        }
        .background(Theme.paper)
        .navigationTitle("Invitar")
        .task(id: link) { code = Self.qrCode(link) }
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

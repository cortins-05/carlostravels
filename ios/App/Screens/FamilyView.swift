import CarlosCore
import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit

private let notShared = "Los viajes todavía no se comparten entre móviles: falta conectar la sincronización."

/// "Mi familia": create it and invite, or join with a QR code or a link.
struct FamilyView: View {
    @Environment(AppModel.self) var model
    @Environment(\.dismiss) var dismiss
    @State var name = ""
    @State var pasted = ""
    @State var inviting = false
    @State var scanning = false

    private var trimmedName: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        NavigationStack {
            Form {
                Group {
                    if let family = model.family {
                        Section("Tu familia") {
                            Text(family.name).appFont(.title, 24).foregroundStyle(Theme.ink)
                            Button {
                                inviting = true
                            } label: {
                                Label("Invitar", systemImage: "qrcode").frame(minHeight: 44)
                            }
                        }
                    } else {
                        Section {
                            TextField("Nombre de la familia", text: $name)
                            Button("Crear familia") { model.createFamily(name: name) }
                                .disabled(!Invitation.isValidName(trimmedName))
                                .frame(minHeight: 44)
                        } header: {
                            Text("Crear")
                        } footer: {
                            Text("Hasta 40 caracteres. Hazlo solo en el primer móvil; los demás se unen.")
                        }
                    }
                    joinSection
                    Section { Text(notShared).foregroundStyle(Theme.muted) }
                }
                .listRowBackground(Theme.cardRaised)
            }
            .themedForm()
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

    private var joinSection: some View {
        Section("Unirse") {
            Button {
                scanning = true
            } label: {
                Label("Escanear un código QR", systemImage: "qrcode.viewfinder").frame(minHeight: 44)
            }
            TextField("Enlace de invitación", text: $pasted, axis: .vertical)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.URL)
            PasteButton(payloadType: String.self) { @Sendable strings in
                guard let link = strings.first else { return }
                Task { @MainActor in pasted = link }
            }
            .accessibilityLabel("Pegar el enlace de invitación")
            Button("Continuar con el enlace") { model.receive(link: pasted) }
                .disabled(pasted.isEmpty)
                .frame(minHeight: 44)
        }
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

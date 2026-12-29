import CarlosCore
import SwiftUI

struct SettingsView: View {
    @Environment(\.dismiss) var dismiss
    @AppStorage(Appearance.storageKey) var appearance = Appearance.automatic.rawValue
    @State var showingFamily = false

    var body: some View {
        NavigationStack {
            Form {
                Group {
                    Section("Apariencia") {
                        Picker("Apariencia", selection: $appearance) {
                            ForEach(Appearance.allCases, id: \.rawValue) { Text($0.spanishName).tag($0.rawValue) }
                        }
                        .pickerStyle(.inline)
                        .labelsHidden()
                    }
                    Section("Familia") {
                        Button {
                            showingFamily = true
                        } label: {
                            Label("Mi familia", systemImage: "person.3").frame(minHeight: 44)
                        }
                    }
                    Section("Tus datos") {
                        Text("Los viajes, las fotos y los gastos se guardan solo en este iPhone: todavía no se comparten con otros móviles. Si borras la app, se borran con ella.")
                    }
                    Section("Acerca de") {
                        LabeledContent("Versión", value: version)
                        NavigationLink("Atribuciones") { AttributionsView() }
                    }
                }
                .listRowBackground(Theme.cardRaised)
            }
            .themedForm()
            .navigationTitle("Ajustes")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } }
            }
            .sheet(isPresented: $showingFamily) { FamilyView() }
        }
    }

    private var version: String {
        let info = Bundle.main.infoDictionary
        let number = info?["CFBundleShortVersionString"] as? String ?? ""
        let build = info?["CFBundleVersion"] as? String ?? ""
        return "\(number) (\(build))"
    }
}

private struct AttributionsView: View {
    private let fonts = [
        ("Bricolage Grotesque", "OFL-BricolageGrotesque"), ("Nunito Sans", "OFL-NunitoSans"), ("Caveat", "OFL-Caveat"),
    ]

    var body: some View {
        Form {
            Group {
                Section("Mapa") {
                    Text("OpenFreeMap © OpenMapTiles · Datos de OpenStreetMap")
                    Text("MapLibre Native, licencia BSD de 2 cláusulas.")
                }
                Section("Base de datos") {
                    Text("GRDB.swift, licencia MIT.")
                }
                Section("Tipografías (SIL Open Font License)") {
                    ForEach(fonts, id: \.1) { name, file in
                        NavigationLink(name) { LicenseText(title: name, file: file) }
                    }
                }
            }
            .listRowBackground(Theme.cardRaised)
        }
        .themedForm()
        .navigationTitle("Atribuciones")
    }
}

private struct LicenseText: View {
    let title: String
    let file: String

    var body: some View {
        ScrollView {
            Text(verbatim: text).appFont(.body, 14).foregroundStyle(Theme.ink)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(20)
        }
        .background(Theme.paper)
        .navigationTitle(title)
    }

    private var text: String {
        Bundle.main.url(forResource: file, withExtension: "txt")
            .flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? ""
    }
}

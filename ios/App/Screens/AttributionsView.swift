import SwiftUI

/// Who made what the app is built with.
struct AttributionsView: View {
    private let fonts = [
        ("Bricolage Grotesque", "OFL-BricolageGrotesque"), ("Nunito Sans", "OFL-NunitoSans"), ("Caveat", "OFL-Caveat"),
    ]

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                VStack(alignment: .leading, spacing: 6) {
                    CardTitle("Mapa")
                    Text("OpenFreeMap © OpenMapTiles · Datos de OpenStreetMap").appFont(.body, 15)
                    Text("MapLibre Native, licencia BSD de 2 cláusulas.").appFont(.body, 15)
                }
                .notebookCard()
                VStack(alignment: .leading, spacing: 6) {
                    CardTitle("Base de datos")
                    Text("GRDB.swift, licencia MIT.").appFont(.body, 15)
                }
                .notebookCard()
                VStack(alignment: .leading, spacing: 0) {
                    CardTitle("Tipografías (SIL Open Font License)")
                    ForEach(fonts, id: \.1) { name, file in
                        NavigationLink {
                            LicenseText(title: name, file: file)
                        } label: {
                            LinkRow(title: name)
                        }
                        .buttonStyle(.pressable)
                    }
                }
                .notebookCard()
            }
            .foregroundStyle(Theme.ink)
            .padding(20)
        }
        .background(Theme.paper)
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

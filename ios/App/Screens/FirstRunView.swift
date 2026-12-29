import CarlosStore
import SwiftUI

struct FirstRunView: View {
    @Environment(AppModel.self) var model
    @State var name = ""
    @State var color = Theme.memberColors[0]

    private var trimmed: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }

    @State var showingFamily = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                Text("Carlos Travels").appFont(.title, 36).foregroundStyle(Theme.ink)
                    .accessibilityAddTraits(.isHeader)
                Text("¿Cómo te llamas? Tu nombre y tu color firman las fotos, las notas y los gastos.")
                    .appFont(.body, 17).foregroundStyle(Theme.muted)
                TextField("Tu nombre", text: $name)
                    .appFont(.bold, 20)
                    .textContentType(.givenName)
                    .padding(14)
                    .background(Theme.card, in: RoundedRectangle(cornerRadius: 12))
                Text("Tu color").appFont(.bold, 16).foregroundStyle(Theme.ink)
                ColorSwatches(selection: $color)
                Button("Empezar") {
                    model.saveProfile(Profile(name: trimmed, color: color))
                }
                .buttonStyle(ActionButtonStyle())
                .disabled(trimmed.isEmpty)
                .opacity(trimmed.isEmpty ? 0.5 : 1)
                .frame(maxWidth: .infinity)
                Button {
                    showingFamily = true
                } label: {
                    Label("Mi familia", systemImage: "person.3").frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle(fill: Theme.card, text: Theme.tealAccent))
            }
            .padding(24)
        }
        .background(Theme.paper)
        .sheet(isPresented: $showingFamily) { FamilyView() }
    }
}

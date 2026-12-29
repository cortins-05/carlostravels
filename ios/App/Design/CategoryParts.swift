import CarlosCore
import SwiftUI

/// The symbol of each icon code, and what VoiceOver calls it. An unknown code is a label.
enum CategoryIcon {
    private static let all: [String: (symbol: String, name: String)] = [
        "food": ("fork.knife", "Comida"), "coffee": ("cup.and.saucer", "Café"), "drink": ("wineglass", "Bebida"),
        "groceries": ("basket", "Cesta"), "transport": ("tram", "Tranvía"), "car": ("car", "Coche"),
        "fuel": ("fuelpump", "Gasolina"), "plane": ("airplane", "Avión"), "boat": ("ferry", "Barco"),
        "lodging": ("bed.double", "Cama"), "activities": ("ticket", "Entrada"),
        "museum": ("building.columns", "Museo"), "beach": ("beach.umbrella", "Playa"),
        "sport": ("figure.run", "Deporte"), "shopping": ("bag", "Bolsa"), "gift": ("gift", "Regalo"),
        "health": ("cross.case", "Salud"), "phone": ("phone", "Teléfono"), "pet": ("pawprint", "Mascota"),
        "child": ("figure.and.child.holdinghands", "Niños"), "money": ("banknote", "Dinero"),
        "label": ("tag", "Etiqueta"),
    ]

    static func symbol(_ code: String) -> String { all[code]?.symbol ?? "tag" }
    static func name(_ code: String) -> String { all[code]?.name ?? "Etiqueta" }
}

/// The colour and icon of a category. Always shown beside its name.
struct CategoryBadge: View {
    let category: TripCategory
    var size: CGFloat = 32

    var body: some View {
        Image(systemName: CategoryIcon.symbol(category.icon))
            .font(.system(size: size * 0.48, weight: .semibold))
            .foregroundStyle(Theme.onFill)
            .frame(width: size, height: size)
            .background(Color(hex: category.color), in: Circle())
            .overlay { Circle().stroke(Theme.memberRing, lineWidth: 1) }
            .accessibilityHidden(true)
    }
}

/// A paper label with the name of a category.
struct CategoryTag: View {
    let category: TripCategory?
    let text: String

    var body: some View {
        HStack(spacing: 8) {
            if let category { CategoryBadge(category: category, size: 26) }
            Text(text).appFont(.bold, 15).foregroundStyle(Theme.ink).lineLimit(1)
            Image(systemName: "chevron.up.chevron.down").font(.caption2)
                .foregroundStyle(Theme.muted).accessibilityHidden(true)
        }
        .padding(.horizontal, 10)
        .frame(minHeight: 44)
        .background(Theme.paper, in: RoundedRectangle(cornerRadius: 8))
        .overlay { RoundedRectangle(cornerRadius: 8).stroke(Theme.line, lineWidth: 1) }
        .contentShape(Rectangle())
    }
}

/// Chooses a category for an expense or a line, with "Nueva" at the end.
struct CategoryMenu: View {
    /// A category id, a draft id or empty.
    @Binding var selection: String
    @Binding var drafts: [Categories.Item]
    let emptyLabel: String
    /// Whether empty can be chosen again ("La del gasto").
    let offersEmpty: Bool
    /// What an empty selection stands for.
    var fallback = ""
    @Environment(AppModel.self) var model
    @State var editing: Categories.Item?

    private var saved: Categories { model.tripState?.categories ?? Categories() }

    var body: some View {
        let all = saved.adding(drafts)
        let draft = drafts.first { $0.id == selection }
        let shown = selection.isEmpty ? nil : all.category(selection)
        Menu {
            // A menu shows the name and its symbol; the label below also shows the colour.
            Picker("Categoría", selection: Binding(
                get: { selection.isEmpty || draft != nil ? selection : all.resolve(selection) },
                set: { selection = $0 })
            ) {
                if offersEmpty || selection.isEmpty { Text(emptyLabel).tag("") }
                ForEach(all.active) { item in
                    Label(title(item), systemImage: CategoryIcon.symbol(item.value.icon)).tag(item.id)
                }
            }
            if let draft {
                Button("Cambiar el nombre", systemImage: "pencil") { editing = draft }
            }
            if all.canCreate {
                Button("Nueva", systemImage: "plus") {
                    editing = Categories.Item(id: newID(), value: all.proposed(name: ""))
                }
            }
        } label: {
            if let draft {
                CategoryTag(category: draft.value, text: "Nueva: \(draft.value.name)")
            } else {
                CategoryTag(
                    category: shown ?? (fallback.isEmpty ? nil : all.category(fallback)),
                    text: shown?.name ?? emptyLabel)
            }
        }
        .accessibilityIdentifier("category-menu")
        .sheet(item: $editing) { item in
            CategoryEditor(
                title: drafts.contains { $0.id == item.id } ? "Cambiar la nueva" : "Nueva categoría",
                item: item,
                // Its own draft does not count as taken.
                others: saved.adding(drafts.filter { $0.id != item.id })
            ) { value in
                if let index = drafts.firstIndex(where: { $0.id == item.id }) {
                    drafts[index].value = value
                } else {
                    drafts.append(Categories.Item(id: item.id, value: value))
                }
                selection = item.id
            }
        }
    }

    private func title(_ item: Categories.Item) -> String {
        drafts.contains { $0.id == item.id } ? "Nueva: \(item.value.name)" : item.value.name
    }
}

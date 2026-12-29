import CarlosCore
import CarlosStore
import SwiftUI

/// "Categorías" of the open trip: one paper label each.
struct CategoriesView: View {
    @Environment(AppModel.self) var model
    @Environment(\.dismiss) var dismiss
    @State var editing: Categories.Item?
    /// What the last deletion replaced, to undo it.
    @State var deleted: Categories.Item?

    private var categories: Categories { model.tripState?.categories ?? Categories() }
    private var expenses: [Expense] { model.tripState?.expenses.map(\.value) ?? [] }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 14) {
                    ScreenHeader(
                        title: "Categorías",
                        subtitle: "De \(model.tripState?.trip.value.name ?? "este viaje"), para todos los que viajan")
                    ForEach(categories.active) { item in
                        row(item)
                    }
                    if categories.canCreate {
                        Button {
                            editing = Categories.Item(id: newID(), value: categories.proposed(name: ""))
                        } label: {
                            Label("Nueva categoría", systemImage: "plus").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(ActionButtonStyle())
                        .accessibilityIdentifier("new-category")
                    } else {
                        Text("Hay \(Categories.maxActive) categorías: borra alguna para crear otra.")
                            .appFont(.body, 14).foregroundStyle(Theme.muted)
                    }
                }
                .padding(20)
            }
            .background(Theme.paper)
            .safeAreaInset(edge: .bottom) { undo }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } }
            }
            .sheet(item: $editing) { item in editor(item) }
        }
    }

    private func row(_ item: Categories.Item) -> some View {
        let usage = categories.usage(of: item.id, in: expenses)
        return Button {
            editing = item
        } label: {
            HStack(spacing: 12) {
                CategoryBadge(category: item.value, size: 40)
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.value.name).appFont(.title, 19).foregroundStyle(Theme.ink)
                    Text(Self.count(usage)).appFont(.bold, 13).foregroundStyle(Theme.muted)
                }
                .multilineTextAlignment(.leading)
                Spacer()
                Image(systemName: "pencil").foregroundStyle(Theme.tealAccent).accessibilityHidden(true)
            }
            .notebookCard()
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressable)
        .accessibilityElement(children: .combine)
        .accessibilityHint("Cambiar o borrar")
    }

    static func count(_ usage: (expenses: Int, lines: Int)) -> String {
        var parts: [String] = []
        if usage.expenses > 0 { parts.append("\(usage.expenses) \(usage.expenses == 1 ? "gasto" : "gastos")") }
        if usage.lines > 0 { parts.append("\(usage.lines) \(usage.lines == 1 ? "línea" : "líneas")") }
        return parts.isEmpty ? "Sin gastos" : parts.joined(separator: " y ")
    }

    private func editor(_ item: Categories.Item) -> some View {
        let existing = categories.active.contains { $0.id == item.id }
        return CategoryEditor(
            title: existing ? "Cambiar categoría" : "Nueva categoría", item: item, others: categories,
            deletion: existing && item.id != Categories.otherId
                ? CategoryEditor.Deletion(
                    usage: categories.usage(of: item.id, in: expenses),
                    destinations: categories.active.filter { $0.id != item.id },
                    delete: { destination in delete(item, into: destination) })
                : nil
        ) { value in
            save(item.id, value)
        }
    }

    @discardableResult
    private func save(_ id: String, _ value: TripCategory) -> Bool {
        guard let tripId = model.openTripId else { return false }
        return model.save { [try .put(EntityType.category, tripId: tripId, id: id, value)] }
    }

    /// Nothing is removed: the category now points to another one.
    private func delete(_ item: Categories.Item, into destination: String) {
        var value = item.value
        value.replacedBy = destination
        if save(item.id, value) { withAnimation(Motion.fade) { deleted = item } }
    }

    @ViewBuilder
    private var undo: some View {
        if let deleted {
            HStack {
                Text("\"\(deleted.value.name)\" borrada").appFont(.bold, 15)
                Spacer()
                Button("Deshacer") {
                    if save(deleted.id, deleted.value) { withAnimation(Motion.fade) { self.deleted = nil } }
                }
                .appFont(.bold, 15)
                .frame(minWidth: 48, minHeight: 48)
            }
            .foregroundStyle(Theme.onSun)
            .tint(Theme.onSun)
            .padding(.horizontal, 16)
            .background(Theme.sun, in: RoundedRectangle(cornerRadius: 8))
            .padding(.horizontal, 20)
        }
    }
}

/// Name, icon and colour of a category, and its deletion with a destination.
struct CategoryEditor: View {
    struct Deletion {
        var usage: (expenses: Int, lines: Int)
        var destinations: [Categories.Item]
        var delete: (String) -> Void
    }

    let title: String
    let item: Categories.Item
    /// Against which the name must be new.
    let others: Categories
    var deletion: Deletion?
    let save: (TripCategory) -> Void
    @Environment(\.dismiss) var dismiss
    @State var name: String
    @State var icon: String
    @State var color: String
    @State var choosing = false
    @State var destination = Categories.otherId

    init(
        title: String, item: Categories.Item, others: Categories, deletion: Deletion? = nil,
        save: @escaping (TripCategory) -> Void
    ) {
        self.title = title
        self.item = item
        self.others = others
        self.deletion = deletion
        self.save = save
        _name = State(initialValue: item.value.name)
        _icon = State(initialValue: item.value.icon)
        _color = State(initialValue: item.value.color)
    }

    private var cleaned: String? { Categories.clean(name) }
    private var taken: Bool { others.match(name, excluding: item.id) != nil }
    private var valid: Bool { cleaned != nil && !taken }

    var body: some View {
        ScrollView {
            VStack(spacing: 16) {
                ScreenHeader(title: title, subtitle: "Una etiqueta para vuestros gastos")
                VStack(alignment: .leading, spacing: 10) {
                    HStack(spacing: 12) {
                        CategoryBadge(category: TripCategory(name: name, icon: icon, color: color), size: 44)
                        TextField("Nombre", text: $name)
                            .appFont(.bold, 20)
                            .padding(.horizontal, 12)
                            .frame(minHeight: 48)
                            .background(Theme.paper, in: RoundedRectangle(cornerRadius: 8))
                            .accessibilityIdentifier("category-name")
                    }
                    if taken {
                        Text("Ya hay una categoría con ese nombre.").appFont(.bold, 13)
                            .foregroundStyle(Theme.berryAccent)
                    }
                    Text("Icono").appFont(.bold, 13).foregroundStyle(Theme.muted)
                    icons
                    Text("Color").appFont(.bold, 13).foregroundStyle(Theme.muted)
                    ColorSwatches(selection: $color)
                }
                .notebookCard()
                Button {
                    guard let cleaned else { return }
                    save(TripCategory(name: cleaned, icon: icon, color: color))
                    dismiss()
                } label: {
                    Text("Guardar").frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle())
                .disabled(!valid)
                .opacity(valid ? 1 : 0.5)
                Button {
                    dismiss()
                } label: {
                    Text("Cancelar").frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle(fill: Theme.card, text: Theme.tealAccent))
                if let deletion { removal(deletion) }
            }
            .padding(20)
        }
        .background(Theme.paper)
        .scrollDismissesKeyboard(.interactively)
        .onChange(of: name) { _, value in
            // The limit counts code points, as on the other platform.
            if value.unicodeScalars.count > Categories.maxNameLength {
                name = String(String.UnicodeScalarView(value.unicodeScalars.prefix(Categories.maxNameLength)))
            }
        }
    }

    private var icons: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 48))], spacing: 8) {
            ForEach(Categories.icons, id: \.self) { code in
                let selected = icon == code
                Button {
                    icon = code
                } label: {
                    Image(systemName: CategoryIcon.symbol(code))
                        .foregroundStyle(selected ? Theme.onFill : Theme.tealAccent)
                        .frame(width: 48, height: 48)
                        .background(selected ? Theme.teal : Theme.paper, in: Circle())
                        .overlay { Circle().stroke(Theme.selectedRing, lineWidth: selected ? 1.5 : 0) }
                }
                .buttonStyle(.pressable)
                .accessibilityLabel(CategoryIcon.name(code))
                .accessibilityAddTraits(selected ? .isSelected : [])
            }
        }
    }

    @ViewBuilder
    private func removal(_ deletion: Deletion) -> some View {
        if choosing {
            VStack(alignment: .leading, spacing: 8) {
                Text("Tiene \(CategoriesView.count(deletion.usage)). ¿A qué categoría pasan?")
                    .appFont(.title, 19).foregroundStyle(Theme.ink)
                Text("No se borra ningún gasto.").appFont(.body, 14).foregroundStyle(Theme.muted)
                ForEach(deletion.destinations) { other in
                    let selected = destination == other.id
                    Button {
                        destination = other.id
                    } label: {
                        VStack(spacing: 0) {
                            HStack(spacing: 10) {
                                CategoryBadge(category: other.value, size: 28)
                                Text(other.value.name).appFont(selected ? .bold : .body, 16)
                                    .foregroundStyle(Theme.ink)
                                Spacer()
                                if selected {
                                    Image(systemName: "checkmark").foregroundStyle(Theme.tealAccent)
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
                Button {
                    deletion.delete(destination)
                    dismiss()
                } label: {
                    Text("Borrar y pasar los gastos").frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle())
            }
            .notebookCard()
        } else {
            Button("Borrar categoría", role: .destructive) {
                // With nothing in it there is nothing to ask; it can be undone.
                if deletion.usage.expenses == 0 && deletion.usage.lines == 0 {
                    deletion.delete(Categories.otherId)
                    dismiss()
                } else {
                    withAnimation(Motion.fade) { choosing = true }
                }
            }
            .appFont(.bold, 15).foregroundStyle(Theme.berryAccent)
            .frame(minHeight: 48)
        }
    }
}

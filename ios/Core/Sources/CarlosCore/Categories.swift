import Foundation

/// A `category` entity of a trip. With `replacedBy` it is deleted.
public struct TripCategory: Codable, Sendable, Hashable {
    public var name: String
    public var icon: String
    /// "#RRGGBB"
    public var color: String
    public var replacedBy: String?

    public init(name: String, icon: String, color: String, replacedBy: String? = nil) {
        self.name = name
        self.icon = icon
        self.color = color
        self.replacedBy = replacedBy
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        let name = try values.decode(String.self, forKey: .name)
        guard Invitation.isValidName(name, maxLength: Categories.maxNameLength) else {
            throw DecodingError.dataCorruptedError(forKey: .name, in: values, debugDescription: "name")
        }
        self.init(
            name: name,
            icon: try values.decode(String.self, forKey: .icon),
            color: try values.decode(String.self, forKey: .color),
            replacedBy: try values.decodeIfPresent(String.self, forKey: .replacedBy))
    }
}

/// What the reader, or the person, means for an expense or a line.
public enum CategoryChoice: Sendable, Hashable {
    case existing(String)
    /// Created only when the expense is saved.
    case new(String)
}

/// The categories of a trip: the six of always plus what the trip stores, with the rules of
/// docs/categorias.md. The same on both platforms (docs/vectores/categorias.json).
public struct Categories: Sendable, Hashable {
    public static let maxActive = 40
    public static let maxNameLength = 24
    public static let maxProposals = 3
    public static let otherId = "other"

    public static let icons = [
        "food", "coffee", "drink", "groceries", "transport", "car", "fuel", "plane", "boat", "lodging",
        "activities", "museum", "beach", "sport", "shopping", "gift", "health", "phone", "pet", "child",
        "money", "label",
    ]

    public static let builtIn: [Item] = [
        Item(id: "food", value: TripCategory(name: "Comida", icon: "food", color: "#A34E0E")),
        Item(id: "transport", value: TripCategory(name: "Transporte", icon: "transport", color: "#2E6FA7")),
        Item(id: "lodging", value: TripCategory(name: "Alojamiento", icon: "lodging", color: "#8A4FBF")),
        Item(id: "activities", value: TripCategory(name: "Actividades", icon: "activities", color: "#3D6B2C")),
        Item(id: "shopping", value: TripCategory(name: "Compras", icon: "shopping", color: "#B01E52")),
        Item(id: otherId, value: TripCategory(name: "Otros", icon: "label", color: "#22262B")),
    ]

    public struct Item: Sendable, Hashable, Identifiable {
        public var id: String
        public var value: TripCategory

        public init(id: String, value: TripCategory) {
            self.id = id
            self.value = value
        }
    }

    public let stored: [String: TripCategory]
    private let table: [String: TripCategory]

    public init(stored: [String: TripCategory] = [:]) {
        self.stored = stored
        var table = Dictionary(uniqueKeysWithValues: Self.builtIn.map { ($0.id, $0.value) })
        table.merge(stored) { _, saved in saved }
        table[Self.otherId]?.replacedBy = nil
        self.table = table
    }

    /// Follows `replacedBy` to an active category; a missing id, a cycle or too long a chain is "other".
    public func resolve(_ id: String) -> String {
        var current = id
        var seen: Set<String> = []
        for _ in 0...Self.maxActive {
            guard let entry = table[current], seen.insert(current).inserted else { return Self.otherId }
            guard let next = entry.replacedBy else { return current }
            current = next
        }
        return Self.otherId
    }

    /// The category to draw for a stored id.
    public func category(_ id: String) -> TripCategory {
        table[resolve(id)] ?? Self.builtIn[Self.builtIn.count - 1].value
    }

    /// The six of always in their order, then the others by id.
    public var active: [Item] {
        let fixed = Self.builtIn.map(\.id)
        let others = table.keys.filter { !fixed.contains($0) }.sorted(by: Ledger.ordered)
        return (fixed + others).compactMap { id in
            table[id].flatMap { $0.replacedBy == nil ? Item(id: id, value: $0) : nil }
        }
    }

    public var canCreate: Bool { active.count < Self.maxActive }

    /// The name as it may be saved, or nil when nothing is left of it.
    public static func clean(_ raw: String) -> String? {
        var scalars = String.UnicodeScalarView()
        for scalar in raw.unicodeScalars where !scalar.properties.isBidiControl {
            let breaks = scalar.properties.generalCategory == .control || scalar.value == 0x2028
                || scalar.value == 0x2029
            scalars.append(breaks ? " " : scalar)
        }
        var cut = String.UnicodeScalarView()
        cut.append(contentsOf: trimmed(scalars).prefix(maxNameLength))
        let result = String(String.UnicodeScalarView(trimmed(cut)))
        return result.isEmpty ? nil : result
    }

    private static func trimmed(_ scalars: String.UnicodeScalarView) -> String.UnicodeScalarView.SubSequence {
        var result = scalars[...]
        while result.first?.properties.generalCategory == .spaceSeparator { result = result.dropFirst() }
        while result.last?.properties.generalCategory == .spaceSeparator { result = result.dropLast() }
        return result
    }

    /// Two names with the same key are the same name: case, accents and outer spaces do not count.
    static func key(_ name: String) -> String {
        var scalars = String.UnicodeScalarView()
        scalars.append(contentsOf: name.lowercased().decomposedStringWithCanonicalMapping.unicodeScalars
            .filter { !(0x300...0x36F).contains($0.value) })
        return String(String.UnicodeScalarView(trimmed(scalars)))
    }

    /// The first active category with that name.
    public func match(_ name: String, excluding: String? = nil) -> String? {
        guard let cleaned = Self.clean(name) else { return nil }
        let key = Self.key(cleaned)
        return active.first { $0.id != excluding && Self.key($0.value.name) == key }?.id
    }

    /// What a reader means by a category: the name of an active one, or a known id.
    public func id(for raw: String?) -> String? {
        guard let text = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !text.isEmpty else { return nil }
        if table[text.lowercased()] != nil { return resolve(text.lowercased()) }
        return match(text)
    }

    /// The main field first and then the lines. At most three new names, told apart by key.
    public func proposals(_ entries: [(category: String?, suggested: String?)]) -> [CategoryChoice?] {
        let limit = max(0, min(Self.maxProposals, Self.maxActive - active.count))
        var new: [String: String] = [:]
        return entries.map { entry in
            if let name = entry.suggested.flatMap(Self.clean), name.lowercased() != "null" {
                if let found = match(name) { return .existing(found) }
                let key = Self.key(name)
                if !key.isEmpty {
                    if let first = new[key] { return .new(first) }
                    guard new.count < limit else { return nil }
                    new[key] = name
                    return .new(name)
                }
            }
            guard let id = entry.category, table[id] != nil else { return nil }
            return .existing(resolve(id))
        }
    }

    /// What a new trip starts with: what is stored here, with new ids for the own categories.
    public func copy(newId: (String) -> String) -> [String: TripCategory] {
        let fixed = Set(Self.builtIn.map(\.id))
        var ids: [String: String] = [:]
        for item in active where !fixed.contains(item.id) { ids[item.id] = newId(item.id) }
        var result: [String: TripCategory] = [:]
        for (id, value) in table {
            if value.replacedBy != nil {
                guard fixed.contains(id) else { continue }
                var deleted = value
                let target = resolve(id)
                deleted.replacedBy = ids[target] ?? target
                result[id] = deleted
            } else if let new = ids[id] {
                result[new] = value
            } else if stored[id] != nil {
                result[id] = value
            }
        }
        return result
    }

    /// How many expenses and ticket lines are in a category.
    public func usage(of id: String, in expenses: [Expense]) -> (expenses: Int, lines: Int) {
        var result = (expenses: 0, lines: 0)
        for expense in expenses {
            if resolve(expense.category) == id { result.expenses += 1 }
            result.lines += expense.items?.filter { $0.category.map(resolve) == id }.count ?? 0
        }
        return result
    }
}

// MARK: Forms
// A category proposed or typed while filling in an expense is only a draft: it has its id, so the
// expense and its lines can point at it, and it is written together with the expense.

extension Categories {
    public struct Prepared: Sendable, Equatable {
        /// Empty when the person has to choose.
        public var category: String
        public var items: [ExpenseItem]?
        public var drafts: [Item]
    }

    /// The categories as a form shows them, drafts included.
    public func adding(_ drafts: [Item]) -> Categories {
        var all = stored
        for draft in drafts { all[draft.id] = draft.value }
        return Categories(stored: all)
    }

    /// A new category with the look the app gives it: the colour used least.
    public func proposed(name: String) -> TripCategory {
        let used = Dictionary(grouping: active, by: { $0.value.color.uppercased() }).mapValues(\.count)
        let color = Palette.memberColors.min { used[$0, default: 0] < used[$1, default: 0] } ?? "#22262B"
        return TripCategory(name: name, icon: "label", color: color)
    }

    /// What a reading becomes in the form that confirms it.
    public func prepare(
        category: String?, suggested: String?, items: [ExpenseItem]?, newId: () -> String
    ) -> Prepared {
        let entries = [(category: category, suggested: suggested)]
            + (items ?? []).map { (category: $0.category, suggested: $0.suggestedCategory) }
        var drafts: [Item] = []
        let ids = proposals(entries).map { choice -> String? in
            switch choice {
            case .existing(let id): return id
            case .new(let name):
                if let draft = drafts.first(where: { $0.value.name == name }) { return draft.id }
                let draft = Item(id: newId(), value: adding(drafts).proposed(name: name))
                drafts.append(draft)
                return draft.id
            case nil: return nil
            }
        }
        let lines = items.map { items in
            zip(items, ids.dropFirst()).map { item, id in
                var line = item
                line.category = id
                line.suggestedCategory = nil
                return line
            }
        }
        return Prepared(category: ids.first.flatMap { $0 } ?? "", items: lines, drafts: drafts)
    }

    /// The expense as it is saved and the categories to create with it: only the drafts it uses.
    /// A draft whose name exists by now becomes that category.
    public func commit(_ expense: Expense, drafts: [Item]) -> (expense: Expense, create: [Item]) {
        let used = Set([expense.category] + (expense.items ?? []).compactMap(\.category))
        var replaced: [String: String] = [:]
        var create: [Item] = []
        for draft in drafts where used.contains(draft.id) {
            if let existing = match(draft.value.name) {
                replaced[draft.id] = existing
            } else if let same = create.first(where: { Self.key($0.value.name) == Self.key(draft.value.name) }) {
                replaced[draft.id] = same.id
            } else if active.count + create.count < Self.maxActive {
                create.append(draft)
            } else {
                replaced[draft.id] = Self.otherId
            }
        }
        var saved = expense
        saved.category = replaced[expense.category] ?? expense.category
        saved.items = expense.items?.map { item in
            var line = item
            line.category = item.category.map { replaced[$0] ?? $0 }
            return line
        }
        return (saved, create)
    }
}

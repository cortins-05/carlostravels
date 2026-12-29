import Foundation
import Testing

@testable import CarlosCore

private struct CategoryFile: Decodable {
    struct BuiltIn: Decodable { let id, name, icon, color: String }
    struct Codec: Decodable { let name: String; let data: [String: JSONValue]; let category: TripCategory? }
    struct Resolve: Decodable { let name: String; let stored: Stored; let expect: [String: String] }
    struct Active: Decodable { let name: String; let stored: Stored; let active: [String]; let canCreate: Bool }
    struct Clean: Decodable { let raw: String; let name: String? }
    struct Duplicate: Decodable {
        let name: String; let stored: Stored; let candidate: String; let excluding: String?; let match: String?
    }
    struct Entry: Decodable { let category: String?; let suggestedCategory: String? }
    struct Choice: Decodable {
        let id: String?
        let new: String?
        var value: CategoryChoice? { id.map { .existing($0) } ?? new.map { .new($0) } }
    }
    struct Suggestion: Decodable {
        struct Expected: Decodable { let main: Choice?; let lines: [Choice?] }
        let name: String; let stored: Stored; let main: Entry; let lines: [Entry]; let expect: Expected
    }
    struct NewTrip: Decodable { let name: String; let stored: Stored; let newIds: [String: String]; let expect: Stored }
    struct Merged: Decodable {
        struct Expected: Decodable { let stored: Stored; let resolved: [String: String] }
        let name: String; let events: [Event]; let expect: [String: Expected]
    }
    struct Totalled: Decodable {
        let name: String; let stored: Stored; let baseCurrency: String; let memberIds: [String]
        let expenses: [Expense]; let byCategory: [String: Int64]
    }
    let builtIn: [BuiltIn]
    let icons, colors: [String]
    let codec: [Codec]
    let resolve: [Resolve]
    let active: [Active]
    let clean: [Clean]
    let duplicates: [Duplicate]
    let suggestions: [Suggestion]
    let newTrip: [NewTrip]
    let merge: [Merged]
    let totals: [Totalled]
}

/// The `data` of each stored entity, read as the apps read them.
private struct Stored: Decodable, Equatable {
    let values: [String: TripCategory]

    init(from decoder: any Decoder) throws {
        let raw = try [String: [String: JSONValue]](from: decoder)
        values = raw.compactMapValues { JSONCoding.entity(TripCategory.self, from: $0) }
    }

    var categories: Categories { Categories(stored: values) }
}

private func load() throws -> CategoryFile { try Vectors.load("categorias.json", as: CategoryFile.self) }

@Suite struct CategoryVectors {
    @Test func commonLists() throws {
        let file = try load()
        #expect(Categories.icons == file.icons)
        #expect(Palette.memberColors == file.colors)
        #expect(Categories.builtIn.map(\.id) == file.builtIn.map(\.id))
        #expect(Categories.builtIn.map(\.value)
            == file.builtIn.map { TripCategory(name: $0.name, icon: $0.icon, color: $0.color) })
    }

    @Test func codec() throws {
        // A rejected entity and an accepted one look the same to `decodeIfPresent`: compare by hand.
        for item in try load().codec {
            #expect(JSONCoding.entity(TripCategory.self, from: item.data) == item.category, "\(item.name)")
        }
    }

    @Test func resolving() throws {
        for item in try load().resolve {
            for (id, expected) in item.expect {
                #expect(item.stored.categories.resolve(id) == expected, "\(item.name): \(id)")
            }
        }
    }

    @Test func activeOnes() throws {
        for item in try load().active {
            #expect(item.stored.categories.active.map(\.id) == item.active, "\(item.name)")
            #expect(item.stored.categories.canCreate == item.canCreate, "\(item.name)")
        }
    }

    @Test func names() throws {
        let file = try load()
        for item in file.clean { #expect(Categories.clean(item.raw) == item.name, "\(item.raw.debugDescription)") }
        for item in file.duplicates {
            let found = item.stored.categories.match(item.candidate, excluding: item.excluding)
            #expect(found == item.match, "\(item.name)")
        }
    }

    @Test func suggestions() throws {
        for item in try load().suggestions {
            let entries = ([item.main] + item.lines).map { (category: $0.category, suggested: $0.suggestedCategory) }
            let expected = ([item.expect.main] + item.expect.lines).map { $0?.value }
            #expect(item.stored.categories.proposals(entries) == expected, "\(item.name)")
        }
    }

    @Test func newTrips() throws {
        for item in try load().newTrip {
            let copy = item.stored.categories.copy { item.newIds[$0] ?? "missing" }
            #expect(copy == item.expect.values, "\(item.name)")
        }
    }

    @Test func merging() throws {
        for item in try load().merge {
            for events in [item.events, item.events.reversed()] {
                let states = Merge.applyAll([:], events).values
                for (tripId, expected) in item.expect {
                    var stored: [String: TripCategory] = [:]
                    for state in states where state.tripId == tripId && !state.deleted {
                        stored[state.entityId] = JSONCoding.entity(TripCategory.self, from: state.data)
                    }
                    #expect(stored == expected.stored.values, "\(item.name)")
                    for (id, resolved) in expected.resolved {
                        #expect(Categories(stored: stored).resolve(id) == resolved, "\(item.name): \(id)")
                    }
                }
            }
        }
    }

    @Test func totals() throws {
        for item in try load().totals {
            let totals = Ledger.totals(
                item.expenses, baseCurrency: item.baseCurrency, memberIds: item.memberIds,
                categories: item.stored.categories)
            #expect(totals.byCategory == item.byCategory, "\(item.name)")
        }
    }
}

@Suite struct CategoryDrafts {
    private let categories = Categories(stored: ["c1": TripCategory(name: "Farmacia", icon: "health", color: "#2E6FA7")])

    private func line(_ id: String, category: String? = nil, suggested: String? = nil) -> ExpenseItem {
        ExpenseItem(id: id, name: id, amountMinor: 100, category: category, suggestedCategory: suggested)
    }

    @Test func aReadingBecomesDraftsThatAreNotYetCategories() {
        var next = 0
        let prepared = categories.prepare(
            category: "other", suggested: "Recuerdos",
            items: [line("a", suggested: "recuerdos"), line("b", suggested: "farmacia"), line("c", category: "food"), line("d")],
            newId: { next += 1; return "n\(next)" })
        #expect(prepared.drafts.map(\.value.name) == ["Recuerdos"])
        #expect(prepared.category == "n1")
        #expect(prepared.items?.map(\.category) == ["n1", "c1", "food", nil])
        #expect(prepared.items?.allSatisfy { $0.suggestedCategory == nil } == true)
        #expect(categories.resolve("n1") == "other")
        #expect(categories.adding(prepared.drafts).resolve("n1") == "n1")
    }

    @Test func onlyUsedDraftsAreCreatedAndExistingNamesAreReused() {
        let drafts = [
            Categories.Item(id: "n1", value: categories.proposed(name: "Recuerdos")),
            Categories.Item(id: "n2", value: categories.proposed(name: "FARMACIA")),
            Categories.Item(id: "n3", value: categories.proposed(name: "Sin usar")),
        ]
        let expense = Expense(
            authorId: "a", payerId: "a", title: "x", amountMinor: 200, currency: "EUR", category: "n2", day: "",
            participantIds: ["a"], items: [line("x", category: "n1"), line("y")])
        let (saved, create) = categories.commit(expense, drafts: drafts)
        #expect(create.map(\.id) == ["n1"])
        #expect(saved.category == "c1")
        #expect(saved.items?.map(\.category) == ["n1", nil])
    }

    @Test func nothingIsCreatedBeyondTheLimit() {
        let full = Categories(stored: Dictionary(uniqueKeysWithValues: (0..<34).map {
            ("c\($0)", TripCategory(name: "N\($0)", icon: "label", color: "#0B5D53"))
        }))
        let expense = Expense(
            authorId: "a", payerId: "a", title: "x", amountMinor: 1, currency: "EUR", category: "n", day: "",
            participantIds: ["a"])
        let (saved, create) = full.commit(expense, drafts: [.init(id: "n", value: full.proposed(name: "Una más"))])
        #expect(create.isEmpty)
        #expect(saved.category == "other")
    }

    @Test func aDeletedCategoryKeepsItsExpensesCounted() {
        let stored = ["c1": TripCategory(name: "A", icon: "label", color: "#0B5D53", replacedBy: "food")]
        let expense = Expense(
            authorId: "a", payerId: "a", title: "x", amountMinor: 100, currency: "EUR", category: "c1", day: "",
            participantIds: ["a"], items: [line("x", category: "c1"), line("y")])
        let usage = Categories(stored: stored).usage(of: "food", in: [expense])
        #expect(usage.expenses == 1 && usage.lines == 1)
    }
}

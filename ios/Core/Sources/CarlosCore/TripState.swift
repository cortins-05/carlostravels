/// Everything a screen needs about one trip.
public struct TripState: Sendable, Equatable {
    public var trip: Record<Trip>
    public var members: [Record<Member>]
    public var photos: [Record<Photo>]
    public var notes: [Record<Note>]
    public var places: [Record<Place>]
    public var expenses: [Record<Expense>]
    public var receipts: [Record<Receipt>]
    public var readings: [Record<ReceiptReading>]
    public var myMemberId: String
    public let categories: Categories

    public let membersById: [String: Member]
    /// The trip's calendar days plus any other day that has content.
    public let days: [String]
    public let pending: [PendingReceipt]
    public let duplicatedReceipts: Set<String>
    public let totals: Totals

    public init(
        trip: Record<Trip>, members: [Record<Member>] = [], photos: [Record<Photo>] = [],
        notes: [Record<Note>] = [], places: [Record<Place>] = [], expenses: [Record<Expense>] = [],
        receipts: [Record<Receipt>] = [], readings: [Record<ReceiptReading>] = [], myMemberId: String = "",
        categories: Categories = Categories()
    ) {
        self.trip = trip
        self.members = members
        self.photos = photos
        self.notes = notes
        self.places = places
        self.expenses = expenses
        self.receipts = receipts
        self.readings = readings
        self.myMemberId = myMemberId
        self.categories = categories
        membersById = Dictionary(members.map { ($0.id, $0.value) }, uniquingKeysWith: { first, _ in first })
        var content: Set<String> = Set(CalendarDay.days(from: trip.value.startDate, to: trip.value.endDate))
        content.formUnion(photos.map { $0.value.day })
        content.formUnion(notes.map { $0.value.day })
        content.formUnion(places.map { $0.value.day })
        content.formUnion(expenses.map { $0.value.day })
        content.remove("")
        days = content.sorted()
        pending = Receipts.pending(receipts: receipts, readings: readings, expenses: expenses)
        duplicatedReceipts = Receipts.duplicatedConfirmations(expenses)
        totals = Ledger.totals(
            expenses.map { $0.value }, baseCurrency: trip.value.baseCurrency, memberIds: members.map { $0.id },
            categories: categories)
    }

    public func photos(on day: String) -> [Record<Photo>] { photos.filter { $0.value.day == day } }

    public func placeOf(_ photo: Photo) -> String? { Photo.place(of: photo, among: places) }
    public func photos(at placeId: String) -> [Record<Photo>] { photos.filter { placeOf($0.value) == placeId } }

    /// The pictures of the recap: one per day, then the rest.
    public func highlights(_ count: Int) -> [Record<Photo>] {
        var seen: Set<String> = []
        let first = photos.filter { seen.insert($0.value.day).inserted }
        let ids = Set(first.map(\.id))
        return Array((first + photos.filter { !ids.contains($0.id) }).prefix(count))
    }

    public func name(of memberId: String) -> String { membersById[memberId]?.name ?? "Alguien" }

    /// A short label for a day: the name of the first place visited, if any.
    public func dayPlace(_ day: String) -> String? {
        places.filter { $0.value.day == day }.min { $0.value.visitedAt < $1.value.visitedAt }?.value.name
    }

    public func isMemberInUse(_ id: String) -> Bool {
        expenses.contains { $0.value.payerId == id || $0.value.participantIds.contains(id) }
    }
}

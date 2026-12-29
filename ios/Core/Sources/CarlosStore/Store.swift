import CarlosCore
import Foundation
import GRDB

/// A change to be turned into an event.
public struct Change: Sendable {
    public var entity: String
    public var entityId: String
    public var tripId: String
    /// Nil deletes the entity.
    public var data: [String: JSONValue]?

    public static func put<T: Encodable>(_ entity: String, tripId: String, id: String, _ value: T) throws -> Change {
        Change(entity: entity, entityId: id, tripId: tripId, data: try JSONCoding.object(value))
    }

    public static func delete(_ entity: String, tripId: String, id: String) -> Change {
        Change(entity: entity, entityId: id, tripId: tripId, data: nil)
    }
}

/// Who uses this phone. Never synchronised as such: each trip gets a `member` for them.
public struct Profile: Sendable, Hashable {
    public var name: String
    public var color: String

    public init(name: String, color: String) {
        self.name = name
        self.color = color
    }
}

/// Event log plus materialised state in SQLite; each change updates both in one transaction.
public final class Store: Sendable {
    private let database: DatabaseQueue
    private let now: @Sendable () -> Int64
    public let deviceId: String

    public static func systemNow() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

    /// A nil path gives a private in-memory database, for tests and previews.
    public init(path: String? = nil, now: @escaping @Sendable () -> Int64 = { Store.systemNow() }) throws {
        let database = try path.map { try DatabaseQueue(path: $0) } ?? DatabaseQueue()
        self.database = database
        self.now = now
        var migrator = DatabaseMigrator()
        migrator.registerMigration("v1") { db in
            try db.execute(sql: """
                CREATE TABLE events (
                    id TEXT PRIMARY KEY, entity TEXT NOT NULL, entityId TEXT NOT NULL,
                    tripId TEXT NOT NULL, op TEXT NOT NULL, hlc TEXT NOT NULL,
                    data TEXT NOT NULL, outbox INTEGER NOT NULL);
                CREATE INDEX events_outbox ON events(outbox);
                CREATE INDEX events_hlc ON events(hlc);
                CREATE TABLE entities (
                    entity TEXT NOT NULL, entityId TEXT NOT NULL, tripId TEXT NOT NULL,
                    hlc TEXT NOT NULL, deleted INTEGER NOT NULL, data TEXT NOT NULL,
                    PRIMARY KEY (entity, entityId));
                CREATE INDEX entities_trip ON entities(tripId);
                CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL);
                """)
        }
        try migrator.migrate(database)
        deviceId = try database.write { db in
            if let existing = try Self.meta(db, "deviceId") { return existing }
            let created = newID()
            try Self.setMeta(db, "deviceId", created)
            return created
        }
    }

    // MARK: Writing

    /// Writes every change as an event and applies it, all in one transaction.
    public func write(_ changes: [Change]) throws {
        try database.write { db in
            var clock = HLCClock(deviceId: deviceId)
            if let latest = try String.fetchOne(db, sql: "SELECT MAX(hlc) FROM events") {
                clock.observe(latest)
            }
            for change in changes {
                let event = Event(
                    id: newID(), entity: change.entity, entityId: change.entityId, tripId: change.tripId,
                    op: change.data == nil ? EventOp.delete : EventOp.put,
                    hlc: clock.tick(now: now()), data: change.data ?? [:])
                try Self.store(db, event, outbox: true)
            }
        }
    }

    public func put<T: Encodable>(_ entity: String, tripId: String, id: String, _ value: T) throws {
        try write([.put(entity, tripId: tripId, id: id, value)])
    }

    public func delete(_ entity: String, tripId: String, id: String) throws {
        try write([.delete(entity, tripId: tripId, id: id)])
    }

    /// Applies events written by other devices. Repeated or old events change nothing, and
    /// events with a malformed stamp are ignored. The local clock follows the accepted ones because
    /// it is read from the newest event of the log.
    ///
    /// Returns how many were left for later because their stamp is too far ahead of this phone's
    /// clock: the caller must offer them again.
    @discardableResult
    public func applyRemote(_ events: [Event]) throws -> Int {
        let current = now()
        return try database.write { db in
            var deferred = 0
            for event in events {
                guard let stamp = HLC(event.hlc) else { continue }
                if stamp.isTooFarAhead(now: current) {
                    deferred += 1
                    continue
                }
                try Self.store(db, event, outbox: false)
            }
            return deferred
        }
    }

    private static func store(_ db: Database, _ event: Event, outbox: Bool) throws {
        // The table is keyed by entity and id: a category also needs its trip (see `EntityKey`).
        let key = EntityKey(event.entity, event.entityId, tripId: event.tripId).entityId
        try db.execute(
            sql: """
                INSERT OR IGNORE INTO events (id, entity, entityId, tripId, op, hlc, data, outbox)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
            arguments: [
                event.id, event.entity, event.entityId, event.tripId, event.op, event.hlc,
                try JSONCoding.string(event.data), outbox,
            ])
        guard db.changesCount > 0 else { return }
        let row = try Row.fetchOne(
            db, sql: "SELECT * FROM entities WHERE entity = ? AND entityId = ?",
            arguments: [event.entity, key])
        guard let next = Merge.apply(try row.map { try state($0) }, event) else { return }
        try db.execute(
            sql: """
                INSERT OR REPLACE INTO entities (entity, entityId, tripId, hlc, deleted, data)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
            arguments: [
                next.entity, key, next.tripId, next.hlc, next.deleted,
                try JSONCoding.string(next.data),
            ])
    }

    private static func state(_ row: Row) throws -> EntityState {
        let entity: String = row["entity"]
        let tripId: String = row["tripId"]
        var id: String = row["entityId"]
        if entity == EntityType.category { id = String(id.dropFirst(tripId.count + 1)) }
        return EntityState(
            entity: entity, entityId: id, tripId: tripId, hlc: row["hlc"],
            deleted: row["deleted"],
            data: try JSONCoding.decode([String: JSONValue].self, from: row["data"]))
    }

    // MARK: Outbox and settings

    public func outbox() throws -> [Event] {
        try database.read { db in
            try Row.fetchAll(db, sql: "SELECT * FROM events WHERE outbox = 1 ORDER BY hlc").map { row in
                Event(
                    id: row["id"], entity: row["entity"], entityId: row["entityId"], tripId: row["tripId"],
                    op: row["op"], hlc: row["hlc"],
                    data: try JSONCoding.decode([String: JSONValue].self, from: row["data"]))
            }
        }
    }

    public func markSent(_ ids: [String]) throws {
        try database.write { db in
            for id in ids {
                try db.execute(sql: "UPDATE events SET outbox = 0 WHERE id = ?", arguments: [id])
            }
        }
    }

    /// Everything in the log goes out again: the destination does not have it any more.
    public func requeueAll() throws {
        try database.write { db in try db.execute(sql: "UPDATE events SET outbox = 1") }
    }

    /// All in one transaction: a process death leaves either the old values or the new ones.
    public func setMetas(_ values: [String: String]) throws {
        try database.write { db in
            for (key, value) in values { try Self.setMeta(db, key, value) }
        }
    }

    private static func meta(_ db: Database, _ key: String) throws -> String? {
        try String.fetchOne(db, sql: "SELECT value FROM meta WHERE key = ?", arguments: [key])
    }

    private static func setMeta(_ db: Database, _ key: String, _ value: String) throws {
        try db.execute(sql: "INSERT OR REPLACE INTO meta (key, value) VALUES (?, ?)", arguments: [key, value])
    }

    public func meta(_ key: String) throws -> String? {
        try database.read { db in try Self.meta(db, key) }
    }

    public func setMeta(_ key: String, _ value: String) throws {
        try database.write { db in try Self.setMeta(db, key, value) }
    }

    public func profile() throws -> Profile? {
        guard let name = try meta("name"), let color = try meta("color") else { return nil }
        return Profile(name: name, color: color)
    }

    public func saveProfile(_ profile: Profile) throws {
        try database.write { db in
            try Self.setMeta(db, "name", profile.name)
            try Self.setMeta(db, "color", profile.color)
        }
    }

    public func family() throws -> Family? {
        try database.read { db in
            guard let id = try Self.meta(db, "familyId"), let name = try Self.meta(db, "familyName")
            else { return nil }
            return Family(id: id, name: name)
        }
    }

    /// Replaces the family. Trips are left as they are.
    public func saveFamily(_ family: Family) throws {
        try database.write { db in
            try Self.setMeta(db, "familyId", family.id)
            try Self.setMeta(db, "familyName", family.name)
        }
    }

    public func setMyMember(tripId: String, memberId: String) throws {
        try setMeta("me:\(tripId)", memberId)
    }

    // MARK: Reading

    private func records<T: Decodable & Sendable & Hashable>(
        _ type: T.Type, _ states: [EntityState]
    ) -> [CarlosCore.Record<T>] {
        states.compactMap { state in
            JSONCoding.entity(type, from: state.data).map {
                CarlosCore.Record(id: state.entityId, tripId: state.tripId, value: $0, hlc: state.hlc)
            }
        }
    }

    public func trips() throws -> [CarlosCore.Record<Trip>] {
        let states = try database.read { db in
            try Row.fetchAll(
                db, sql: "SELECT * FROM entities WHERE entity = ? AND deleted = 0",
                arguments: [EntityType.trip]
            ).map { try Self.state($0) }
        }
        return records(Trip.self, states).sorted {
            $0.value.startDate != $1.value.startDate ? $0.value.startDate > $1.value.startDate : $0.id < $1.id
        }
    }

    /// Nil when the trip does not exist or was deleted.
    public func tripState(_ tripId: String) throws -> TripState? {
        let states = try database.read { db in
            try Row.fetchAll(
                db, sql: "SELECT * FROM entities WHERE tripId = ? AND deleted = 0 ORDER BY hlc",
                arguments: [tripId]
            ).map { try Self.state($0) }
        }
        let byType = Dictionary(grouping: states, by: \.entity)
        func of<T: Decodable & Sendable & Hashable>(_ name: String, _ type: T.Type) -> [CarlosCore.Record<T>] {
            records(type, byType[name] ?? [])
        }
        guard let trip = of(EntityType.trip, Trip.self).first else { return nil }
        let members = of(EntityType.member, Member.self)
        let stored = try meta("me:\(tripId)")
        let name = try profile()?.name
        let mine = members.first { $0.id == stored }
            ?? members.first { $0.value.name.lowercased() == name?.lowercased() }
            ?? members.first
        return TripState(
            trip: trip,
            members: members,
            photos: of(EntityType.photo, Photo.self).sorted { $0.value.takenAt < $1.value.takenAt },
            notes: of(EntityType.note, Note.self).sorted { $0.value.createdAt < $1.value.createdAt },
            places: of(EntityType.place, Place.self).sorted { $0.value.visitedAt < $1.value.visitedAt },
            expenses: of(EntityType.expense, Expense.self).sorted {
                $0.value.day != $1.value.day ? $0.value.day < $1.value.day : $0.hlc < $1.hlc
            },
            receipts: of(EntityType.receipt, Receipt.self),
            readings: of(EntityType.receiptReading, ReceiptReading.self),
            myMemberId: mine?.id ?? "",
            categories: Categories(stored: Dictionary(
                of(EntityType.category, TripCategory.self).map { ($0.id, $0.value) },
                uniquingKeysWith: { first, _ in first })))
    }
}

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

/// A group this phone belongs to. `id` and `name` are the `familyId` and `familyName` of the
/// shared format.
public struct TravelGroup: Sendable, Hashable, Identifiable {
    public var id: String
    public var name: String
    public var kind: GroupKind

    public init(id: String, name: String, kind: GroupKind = .family) {
        self.id = id
        self.name = name
        self.kind = kind
    }

    public var family: Family { Family(id: id, name: name) }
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
        // Which group each trip belongs to is local to this phone: it is never in the events.
        migrator.registerMigration("v2") { db in
            try db.execute(sql: """
                CREATE TABLE groups (id TEXT PRIMARY KEY, name TEXT NOT NULL, kind TEXT NOT NULL);
                CREATE TABLE tripGroups (tripId TEXT PRIMARY KEY, groupId TEXT NOT NULL);
                """)
            try Self.convertFamily(db)
        }
        try migrator.migrate(database)
        deviceId = try database.write { db in
            if let existing = try Self.meta(db, "deviceId") { return existing }
            let created = newID()
            try Self.setMeta(db, "deviceId", created)
            return created
        }
    }

    /// What version 0.2 kept for its only family becomes the first group, with its trips, its
    /// connection and its place in the mailbox. Without a family the trips belong to no group.
    private static func convertFamily(_ db: Database) throws {
        guard let id = try meta(db, "familyId"), let name = try meta(db, "familyName") else { return }
        try db.execute(sql: "INSERT INTO groups (id, name, kind) VALUES (?, ?, 'family')", arguments: [id, name])
        try db.execute(
            sql: "INSERT INTO tripGroups (tripId, groupId) SELECT DISTINCT tripId, ? FROM events", arguments: [id])
        if let epoch = try meta(db, "syncEpoch") { try setMeta(db, "epochCount", epoch) }
        let moved = [
            "conn.kind", "conn.server", "conn.account", "conn.wifiOnly", "conn.lastSync", "conn.problem",
            "conn.needsUpdate", "conn.used", "conn.quota", "syncEpoch", "syncHistory", "syncCursor",
            "syncDestination",
        ]
        for key in moved {
            try db.execute(sql: "UPDATE meta SET key = ? WHERE key = ?", arguments: [groupKey(id, key), key])
        }
        try db.execute(sql: "DELETE FROM meta WHERE key IN ('familyId', 'familyName', 'conn.familyId')")
        // The keys of the secret store are moved by whoever has it.
        try setMeta(db, "convertedGroup", id)
    }

    /// The meta key of something kept once for each group.
    static func groupKey(_ group: String, _ key: String) -> String { "g:\(group):\(key)" }

    // MARK: Writing

    /// Writes every change as an event and applies it, all in one transaction. `newTrip` also
    /// records the group of a trip being created, in the same transaction.
    public func write(_ changes: [Change], newTrip: (id: String, group: String)? = nil) throws {
        try database.write { db in
            if let newTrip {
                try db.execute(
                    sql: "INSERT OR REPLACE INTO tripGroups (tripId, groupId) VALUES (?, ?)",
                    arguments: [newTrip.id, newTrip.group])
            }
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
    /// With a `group`, what arrived through it cannot touch anything of outside it: events about
    /// a trip of another group, or about one this phone already had without a group, are dropped,
    /// and so is whatever would take over an entity or a picture of another trip.
    ///
    /// Returns how many were left for later because their stamp is too far ahead of this phone's
    /// clock: the caller must offer them again.
    @discardableResult
    public func applyRemote(_ events: [Event], group: String? = nil) throws -> Int {
        let current = now()
        return try database.write { db in
            var deferred = 0
            for event in events {
                guard let stamp = HLC(event.hlc) else { continue }
                if stamp.isTooFarAhead(now: current) {
                    deferred += 1
                    continue
                }
                if let group {
                    guard try Self.mayApply(db, event, from: group) else { continue }
                    try db.execute(
                        sql: "INSERT OR IGNORE INTO tripGroups (tripId, groupId) VALUES (?, ?)",
                        arguments: [event.tripId, group])
                }
                try Self.store(db, event, outbox: false)
            }
            return deferred
        }
    }

    private static func mayApply(_ db: Database, _ event: Event, from group: String) throws -> Bool {
        if let owner = try String.fetchOne(
            db, sql: "SELECT groupId FROM tripGroups WHERE tripId = ?", arguments: [event.tripId]) {
            if owner != group { return false }
        } else if try Bool.fetchOne(
            db, sql: "SELECT EXISTS (SELECT 1 FROM events WHERE tripId = ?)", arguments: [event.tripId]) == true {
            return false
        }
        if event.entity == EntityType.trip && event.entityId != event.tripId { return false }
        let key = EntityKey(event.entity, event.entityId, tripId: event.tripId).entityId
        if let trip = try String.fetchOne(
            db, sql: "SELECT tripId FROM entities WHERE entity = ? AND entityId = ?",
            arguments: [event.entity, key]), trip != event.tripId {
            return false
        }
        // Naming another group's picture would send its file through this group.
        if case .string(let mediaId)? = event.data["mediaId"] {
            let foreign = try Bool.fetchOne(
                db, sql: """
                    SELECT EXISTS (SELECT 1 FROM entities e LEFT JOIN tripGroups g ON g.tripId = e.tripId
                        WHERE json_extract(e.data, '$.mediaId') = ? AND e.tripId <> ?
                        AND (g.groupId IS NULL OR g.groupId <> ?))
                    """,
                arguments: [mediaId, event.tripId, group])
            if foreign == true { return false }
        }
        return true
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

    /// What waits to be sent; with a `group`, only of its trips.
    public func outbox(group: String? = nil) throws -> [Event] {
        let filter = group == nil ? "" : " AND tripId IN (SELECT tripId FROM tripGroups WHERE groupId = ?)"
        return try database.read { db in
            try Row.fetchAll(
                db, sql: "SELECT * FROM events WHERE outbox = 1\(filter) ORDER BY hlc",
                arguments: StatementArguments(group.map { [$0] } ?? [])
            ).map { row in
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
    public func requeueAll(group: String? = nil) throws {
        let filter = group == nil ? "" : " WHERE tripId IN (SELECT tripId FROM tripGroups WHERE groupId = ?)"
        try database.write { db in
            try db.execute(sql: "UPDATE events SET outbox = 1\(filter)",
                           arguments: StatementArguments(group.map { [$0] } ?? []))
        }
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

    // MARK: Groups

    /// In the order they were added.
    public func groups() throws -> [TravelGroup] {
        try database.read { db in
            try Row.fetchAll(db, sql: "SELECT * FROM groups ORDER BY rowid").map { row in
                TravelGroup(
                    id: row["id"], name: row["name"], kind: GroupKind(rawValue: row["kind"]) ?? .family)
            }
        }
    }

    public func group(_ id: String) throws -> TravelGroup? { try groups().first { $0.id == id } }

    /// Adds a group. One already here keeps its name and kind.
    public func addGroup(_ group: TravelGroup) throws {
        try database.write { db in
            try db.execute(
                sql: "INSERT OR IGNORE INTO groups (id, name, kind) VALUES (?, ?, ?)",
                arguments: [group.id, group.name, group.kind.rawValue])
        }
    }

    /// The group becomes the one kept where it has just been connected: same trips, same settings.
    public func replaceGroup(_ old: String, with new: Family) throws {
        try database.write { db in
            try db.execute(
                sql: "UPDATE groups SET id = ?, name = ? WHERE id = ?", arguments: [new.id, new.name, old])
            if old == new.id { return }
            try db.execute(sql: "UPDATE tripGroups SET groupId = ? WHERE groupId = ?", arguments: [new.id, old])
            try db.execute(
                sql: "UPDATE meta SET key = ? || substr(key, ?) WHERE substr(key, 1, ?) = ?",
                arguments: [
                    Self.groupKey(new.id, ""), Self.groupKey(old, "").count + 1, Self.groupKey(old, "").count,
                    Self.groupKey(old, ""),
                ])
        }
    }

    /// The group of each trip that has one. A group that was left is no longer listed, so its
    /// trips are without group until it is joined again.
    public func tripGroups() throws -> [String: String] {
        try database.read { db in
            let rows = try Row.fetchAll(
                db, sql: "SELECT tripId, groupId FROM tripGroups WHERE groupId IN (SELECT id FROM groups)")
            return Dictionary(uniqueKeysWithValues: rows.map { ($0["tripId"], $0["groupId"]) })
        }
    }

    /// The trips of a group, newest first; nil gives the ones without group.
    public func trips(group: String?) throws -> [CarlosCore.Record<Trip>] {
        let owners = try tripGroups()
        return try trips().filter { owners[$0.id] == group }
    }

    /// Puts a trip without group into one. A trip of a group does not change.
    public func move(trip tripId: String, to group: String) throws {
        try database.write { db in
            let owner = try String.fetchOne(
                db, sql: "SELECT id FROM groups WHERE id = (SELECT groupId FROM tripGroups WHERE tripId = ?)",
                arguments: [tripId])
            let exists = try Bool.fetchOne(
                db, sql: "SELECT EXISTS (SELECT 1 FROM groups WHERE id = ?)", arguments: [group])
            guard owner == nil, exists == true else { return }
            try db.execute(
                sql: "INSERT OR REPLACE INTO tripGroups (tripId, groupId) VALUES (?, ?)",
                arguments: [tripId, group])
            // The new group has seen nothing of it.
            try db.execute(sql: "UPDATE events SET outbox = 1 WHERE tripId = ?", arguments: [tripId])
            try Self.forgetMarks(db, tripId)
        }
    }

    private static func forgetMarks(_ db: Database, _ tripId: String) throws {
        try db.execute(
            sql: """
                DELETE FROM meta WHERE (key LIKE 'up:%' OR key LIKE 'applied:%')
                AND instr(key, ?) > 0
                """,
            arguments: [tripId + "/"])
    }

    /// Takes a group off this phone, with what it remembered about its mailbox. Its trips stay,
    /// without group, unless `removeTrips`. Returns the pictures that no trip uses any more.
    @discardableResult
    public func removeGroup(_ id: String, removeTrips: Bool) throws -> [String] {
        try database.write { db in
            var pictures: [String] = []
            if removeTrips {
                let trips = try String.fetchAll(
                    db, sql: "SELECT tripId FROM tripGroups WHERE groupId = ?", arguments: [id])
                for tripId in trips {
                    // From the log too: a picture replaced or deleted long ago is also a file here.
                    pictures += try String.fetchAll(
                        db, sql: """
                            SELECT DISTINCT json_extract(data, '$.mediaId') FROM events
                            WHERE tripId = ? AND json_extract(data, '$.mediaId') IS NOT NULL
                            """,
                        arguments: [tripId])
                    for table in ["events", "entities", "tripGroups"] {
                        try db.execute(sql: "DELETE FROM \(table) WHERE tripId = ?", arguments: [tripId])
                    }
                    try db.execute(sql: "DELETE FROM meta WHERE key = ?", arguments: ["me:" + tripId])
                    try Self.forgetMarks(db, tripId)
                }
                pictures = try pictures.filter { mediaId in
                    try Bool.fetchOne(
                        db, sql: """
                            SELECT EXISTS (SELECT 1 FROM events WHERE json_extract(data, '$.mediaId') = ?)
                            """,
                        arguments: [mediaId]) != true
                }
            }
            try db.execute(
                sql: "DELETE FROM meta WHERE substr(key, 1, ?) = ?",
                arguments: [Self.groupKey(id, "").count, Self.groupKey(id, "")])
            try db.execute(sql: "DELETE FROM groups WHERE id = ?", arguments: [id])
            return pictures
        }
    }

    /// A number never given before, so that what was marked as sent long ago never counts again.
    func nextEpoch() throws -> Int {
        try database.write { db in
            let next = (try Self.meta(db, "epochCount").flatMap { Int($0) } ?? 0) + 1
            try Self.setMeta(db, "epochCount", String(next))
            return next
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

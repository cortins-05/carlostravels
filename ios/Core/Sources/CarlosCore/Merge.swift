/// Materialised state of one entity: the result of its newest event.
public struct EntityState: Sendable, Hashable {
    public var entity: String
    public var entityId: String
    public var tripId: String
    public var hlc: String
    public var deleted: Bool
    public var data: [String: JSONValue]

    public init(entity: String, entityId: String, tripId: String, hlc: String, deleted: Bool,
                data: [String: JSONValue]) {
        self.entity = entity
        self.entityId = entityId
        self.tripId = tripId
        self.hlc = hlc
        self.deleted = deleted
        self.data = data
    }
}

public struct EntityKey: Sendable, Hashable {
    public var entity: String
    public var entityId: String

    /// The six categories of always have the same id in every trip, so a category is told apart by
    /// its trip too.
    public init(_ entity: String, _ entityId: String, tripId: String = "") {
        self.entity = entity
        self.entityId = entity == EntityType.category ? "\(tripId)/\(entityId)" : entityId
    }
}

/// Last writer wins, per whole entity. Applying events is idempotent and the result does not
/// depend on the order in which they arrive.
public enum Merge {
    /// The new state, or nil when the event changes nothing.
    public static func apply(_ current: EntityState?, _ event: Event) -> EntityState? {
        guard event.op == EventOp.put || event.op == EventOp.delete else { return nil }
        if let current, !HLC.isNewer(event.hlc, than: current.hlc) { return nil }
        return EntityState(
            entity: event.entity, entityId: event.entityId, tripId: event.tripId, hlc: event.hlc,
            deleted: event.op == EventOp.delete, data: event.data)
    }

    public static func applyAll(
        _ initial: [EntityKey: EntityState] = [:], _ events: some Sequence<Event>
    ) -> [EntityKey: EntityState] {
        var result = initial
        for event in events {
            let key = EntityKey(event.entity, event.entityId, tripId: event.tripId)
            if let next = apply(result[key], event) { result[key] = next }
        }
        return result
    }
}

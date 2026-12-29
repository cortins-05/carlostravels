import Foundation

public enum EventOp {
    public static let put = "put"
    public static let delete = "delete"
}

public struct Event: Codable, Sendable, Hashable {
    public var id: String
    public var entity: String
    public var entityId: String
    public var tripId: String
    public var op: String
    public var hlc: String
    public var data: [String: JSONValue]

    public init(id: String, entity: String, entityId: String, tripId: String, op: String, hlc: String,
                data: [String: JSONValue] = [:]) {
        self.id = id
        self.entity = entity
        self.entityId = entityId
        self.tripId = tripId
        self.op = op
        self.hlc = hlc
        self.data = data
    }

    public init(from decoder: any Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        id = try container.decode(String.self, forKey: .id)
        entity = try container.decode(String.self, forKey: .entity)
        entityId = try container.decode(String.self, forKey: .entityId)
        tripId = try container.decode(String.self, forKey: .tripId)
        op = try container.decode(String.self, forKey: .op)
        hlc = try container.decode(String.self, forKey: .hlc)
        data = try container.decodeIfPresent([String: JSONValue].self, forKey: .data) ?? [:]
    }
}

public struct EventBatch: Codable, Sendable, Hashable {
    public static let version = 1

    public var v: Int
    public var deviceId: String
    public var seq: Int64
    public var events: [Event]

    public init(deviceId: String, seq: Int64, events: [Event], v: Int = EventBatch.version) {
        self.v = v
        self.deviceId = deviceId
        self.seq = seq
        self.events = events
    }
}

public enum BatchDecodeResult: Sendable, Equatable {
    case ok(EventBatch)
    /// Written by a newer app: neither applied nor discarded.
    case needsUpdate(Int)
    case invalid
}

public enum EventCodec {
    public static func encode(_ batch: EventBatch) throws -> Data {
        try JSONCoding.encode(batch)
    }

    public static func decode(_ data: Data) -> BatchDecodeResult {
        struct Header: Decodable { let v: Int }
        guard let header = try? JSONDecoder().decode(Header.self, from: data) else { return .invalid }
        guard header.v == EventBatch.version else { return .needsUpdate(header.v) }
        guard let batch = try? JSONDecoder().decode(EventBatch.self, from: data) else { return .invalid }
        return .ok(batch)
    }
}

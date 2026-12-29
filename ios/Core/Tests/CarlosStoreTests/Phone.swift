import CarlosCore
import CarlosStore
import Foundation

final class FakeNetwork: NetworkStatus, @unchecked Sendable {
    var online = true
    var unmetered = true
}

final class FakeScheduler: SyncScheduler, @unchecked Sendable {
    var asked: [String] = []
    func changed() { asked.append("changed") }
    func originalsWaiting() { asked.append("originalsWaiting") }
    func start() { asked.append("start") }
    func stop() { asked.append("stop") }
}

final class FakeSecrets: SecretStore, @unchecked Sendable {
    var values: [String: String] = [:]
    func read(_ name: String) -> String? { values[name] }
    func write(_ name: String, _ value: String?) -> Bool {
        values[name] = value
        return true
    }
}

/// One phone with its own database and files.
struct Phone {
    let store: Store
    let files: MediaFiles
    let network = FakeNetwork()
    let scheduler = FakeScheduler()
    let secrets = FakeSecrets()
    let connection: Connection

    init(_ folder: URL, http: any HTTPClient, server: URL? = nil) throws {
        let root = folder.appendingPathComponent(newID(), isDirectory: true)
        files = MediaFiles(root: root)
        try files.prepare()
        store = try Store()
        connection = Connection(
            store: store, files: files, secrets: secrets, http: http, network: network, scheduler: scheduler,
            serverURL: { address in server ?? URL(string: address)! })
    }

    func trip(_ id: String) throws {
        try store.put(EntityType.trip, tripId: id, id: id, Trip(
            name: "Viaje", startDate: "2026-10-09", endDate: "2026-10-12", baseCurrency: "EUR"))
    }

    func note(_ trip: String, _ id: String, _ text: String) throws {
        try store.put(EntityType.note, tripId: trip, id: id,
                      Note(authorId: "m", text: text, createdAt: 1, day: "2026-10-09"))
    }

    func notes(_ trip: String) throws -> [String] {
        try store.tripState(trip)?.notes.map(\.value.text).sorted() ?? []
    }

    /// A photo with its two files, of the given size.
    func photo(_ trip: String, bytes: Int) throws -> String {
        let mediaId = newID()
        try Data([0xFF, 0xD8, 1, 0xFF, 0xD9]).write(to: files.reduced(mediaId))
        let original = files.original(mediaId, ext: "heic")
        try Data((0..<bytes).map { UInt8(truncatingIfNeeded: $0 &* 31) }).write(to: original)
        let found = try MediaFiles.digest(of: original)
        try store.put(EntityType.photo, tripId: trip, id: newID(), Photo(
            mediaId: mediaId, authorId: "m", takenAt: 1, day: "2026-10-09", width: 1, height: 1,
            original: PhotoOriginal(ext: "heic", mime: "image/heic", bytes: found.bytes, sha256: found.sha256)))
        return mediaId
    }
}

func temporaryFolder() throws -> URL {
    let url = FileManager.default.temporaryDirectory.appendingPathComponent("carlos-" + newID(), isDirectory: true)
    try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
    return url
}

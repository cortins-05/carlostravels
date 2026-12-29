import CarlosCore
import CarlosStore
import Foundation
import Testing

private struct FixedTokens: TokenProvider {
    func token() async throws -> String { "token-1" }
    func invalidate(_ token: String) async {}
}

private actor Sessions: UploadSessions {
    var values: [String: String] = [:]
    func load(_ key: String) -> String? { values[key] }
    func save(_ key: String, _ value: String) { values[key] = value }
}

@Suite struct DriveTests {
    private let family = Family(id: "3f2b8c1a-9d4e-4a6b-8c2f-1e5d7a9b0c3d", name: "Casa de Ñ")

    private func api(_ drive: FakeDrive) -> DriveAPI {
        DriveAPI(http: drive, tokens: FixedTokens(), backoffNanoseconds: 1)
    }

    private func transport(_ drive: FakeDrive, _ sessions: Sessions = Sessions(), chunk: Int = 1 << 20,
                           wifi: Bool = true) -> DriveTransport {
        DriveTransport(api: api(drive), family: family, sessions: sessions,
                       mayContinueOriginal: { wifi }, chunkBytes: chunk)
    }

    private func problem(_ work: () async throws -> Void) async -> Problem? {
        do {
            try await work()
            return nil
        } catch {
            return (error as? SyncError)?.problem
        }
    }

    private func engine(_ phone: Phone, _ drive: FakeDrive) -> SyncEngine {
        let files = phone.files
        return SyncEngine(
            store: phone.store, transport: transport(drive), mediaURL: { files.reduced($0) },
            originalURL: { files.original($0, ext: $1) }, destination: "drive:\(family.id)")
    }

    @Test func threePhonesConvergeWithTheAndroidLayout() async throws {
        let folder = try temporaryFolder()
        defer { try? FileManager.default.removeItem(at: folder) }
        let drive = FakeDrive()
        drive.pageSize = 3
        let phones = try (0..<3).map { _ in try Phone(folder, http: drive) }
        try phones[0].trip("t")
        let mediaId = try phones[0].photo("t", bytes: 50_000)
        _ = try await engine(phones[0], drive).sync(originals: true)
        for (index, phone) in phones.enumerated() {
            _ = try await engine(phone, drive).sync()
            try phone.note("t", "n\(index)", "nota \(index)")
            // The same built in category in one trip, from all three: the last one wins.
            try phone.store.put(EntityType.category, tripId: "t", id: "food",
                                TripCategory(name: "Comer \(index)", icon: "food", color: "#A34E0E"))
        }
        for _ in 0..<2 { for phone in phones { _ = try await engine(phone, drive).sync() } }
        for phone in phones {
            #expect(try phone.notes("t") == ["nota 0", "nota 1", "nota 2"])
            #expect(try phone.store.tripState("t")?.categories.stored["food"]?.name == "Comer 2")
            #expect(FileManager.default.fileExists(atPath: phone.files.reduced(mediaId).path))
        }
        let properties = drive.items.values.map(\.properties)
        #expect(properties.allSatisfy { $0["app"] == "carlostravels" && $0["familyId"] == family.id })
        #expect(Set(properties.compactMap { $0["folder"] })
            == ["root", "trips", "trip", "events", "media", "originals"])
        #expect(Set(properties.compactMap { $0["kind"] }) == ["folder", "batch", "media", "original"])
        #expect(try await DriveTransport.families(api(drive)) == [family])

        // Another phone fetches the original when asked, and checks it.
        let photo = try #require(try phones[1].store.tripState("t")?.photos.first?.value.original)
        #expect(try await engine(phones[1], drive).fetchOriginal(tripId: "t", mediaId: mediaId, original: photo))
        #expect(try MediaFiles.digest(of: phones[1].files.original(mediaId, ext: "heic")).sha256 == photo.sha256)
    }

    @Test func aFolderDeletedByHandIsUploadedAgain() async throws {
        let folder = try temporaryFolder()
        defer { try? FileManager.default.removeItem(at: folder) }
        let drive = FakeDrive()
        let phone = try Phone(folder, http: drive)
        try phone.trip("t")
        try phone.note("t", "n", "hola")
        _ = try await engine(phone, drive).sync()
        for id in drive.items.keys { drive.items[id]?.trashed = true }
        let report = try await engine(phone, drive).sync()
        #expect(report.sentEvents == 2)
        #expect(drive.items.values.contains { !$0.trashed && $0.properties["kind"] == "batch" })
    }

    @Test func aCutUploadGoesOnWhereItWas() async throws {
        let folder = try temporaryFolder()
        defer { try? FileManager.default.removeItem(at: folder) }
        let source = folder.appendingPathComponent("big")
        let content = Data((0..<900_000).map { UInt8(truncatingIfNeeded: $0 &* 7) })
        try content.write(to: source)
        let drive = FakeDrive()
        let sessions = Sessions()
        drive.dropAfterPieces = 2
        #expect(await problem {
            try await transport(drive, sessions, chunk: 256 * 1024)
                .writeOriginal(tripId: "t", mediaId: "m", ext: "heic", source: source)
        } == .unreachable)
        drive.dropAfterPieces = .max
        try await transport(drive, sessions, chunk: 256 * 1024)
            .writeOriginal(tripId: "t", mediaId: "m", ext: "heic", source: source)
        #expect(drive.pieces == 4)
        #expect(drive.items.values.first { $0.properties["kind"] == "original" }?.content == content)
    }

    @Test func faultsBecomeTheSameProblemsAsOnAndroid() async throws {
        let drive = FakeDrive()
        drive.failures = [(500, "backendError"), (429, "rateLimitExceeded"), (403, "userRateLimitExceeded")]
        #expect(try await api(drive).account().email == "familia@example.org")
        drive.full = true
        let ref = BatchRef(tripId: "t", deviceId: "d", seq: 1)
        #expect(await problem { try await transport(drive).writeBatch(ref, content: Data("{}".utf8)) } == .noSpace)
        drive.full = false
        drive.apiDisabled = true
        #expect(await problem { _ = try await api(drive).account() } == .apiDisabled)
        drive.apiDisabled = false
        drive.validTokens = []
        #expect(await problem { _ = try await api(drive).account() } == .signInNeeded)
        drive.validTokens = ["token-1"]
        try await transport(drive).writeBatch(ref, content: Data("{}".utf8))
        // The same again is a lost answer; other content under the same name is a conflict.
        try await transport(drive).writeBatch(ref, content: Data("{}".utf8))
        #expect(await problem { try await transport(drive).writeBatch(ref, content: Data("{ }".utf8)) } == .conflict)
        let source = try temporaryFolder().appendingPathComponent("o")
        try Data("x".utf8).write(to: source)
        #expect(await problem {
            try await transport(drive, wifi: false).writeOriginal(tripId: "t", mediaId: "m", ext: "heic", source: source)
        } == .waitingWifi)
    }
}

@Suite struct UnknownEntityTests {
    @Test func kindsOfANewerAppAreKeptAndForwarded() throws {
        let store = try Store()
        let event = Event(id: "e1", entity: "playlist", entityId: "p", tripId: "t", op: "put",
                          hlc: "000000000001000-0000-other", data: ["songs": .array([.string("a")])])
        try store.applyRemote([event])
        #expect(try store.outbox().isEmpty)
        try store.requeueAll()
        #expect(try store.outbox() == [event])
    }
}

import CarlosCore
import Foundation
import Testing

@testable import CarlosStore

/// What the reviewer of the Android app found, checked here.
@Suite struct ReviewTests {
    private let family = Family(id: "3f2b8c1a-9d4e-4a6b-8c2f-1e5d7a9b0c3d", name: "Casa")

    private func connected(_ folder: URL, _ drive: FakeDrive) async throws -> Phone {
        let phone = try Phone(folder, http: OAuthAndDrive(drive: drive))
        let clientId = "123-abc.apps.googleusercontent.com"
        await phone.connection.setClientId(clientId)
        let request = OAuthRequest(clientId: clientId)
        let state = URLComponents(url: request.url, resolvingAgainstBaseURL: false)?
            .queryItems?.first { $0.name == "state" }?.value ?? ""
        let callback = try #require(URL(
            string: "com.googleusercontent.apps.123-abc:/oauth2redirect?state=\(state)&code=c"))
        try await phone.connection.signIn(request, callback: callback)
        try await phone.connection.connectDrive(family)
        return phone
    }

    @Test func anOriginalHalfSentToADeletedFolderStartsAgainInTheNewOne() async throws {
        let folder = try temporaryFolder()
        defer { try? FileManager.default.removeItem(at: folder) }
        let drive = FakeDrive()
        let phone = try await connected(folder, drive)
        try phone.trip("t")
        _ = try phone.photo("t", bytes: 20_000_000)
        // The first piece of the original arrives and no more.
        drive.dropAfterPieces = 1
        await phone.connection.sync()
        #expect(await phone.connection.state().problem == .unreachable)
        drive.dropAfterPieces = .max
        let root = try #require(drive.items.values.first { $0.properties["folder"] == "root" })
        drive.items[root.id]?.trashed = true
        await phone.connection.sync()
        #expect(await phone.connection.state().problem == nil)
        #expect(await phone.connection.state().pending == 0)
        #expect(drive.items.values.contains { $0.properties["kind"] == "original" && !drive.gone($0) })
    }

    @Test func connectingToAnotherFamilyAddsItAsItsOwnGroup() async throws {
        let folder = try temporaryFolder()
        defer { try? FileManager.default.removeItem(at: folder) }
        let phone = try await connected(folder, FakeDrive())
        try phone.trip("t")
        try phone.note("t", "n", "de antes")
        await phone.connection.sync()
        #expect(await phone.connection.state().pending == 0)
        let other = Family(id: "33333333-3333-4333-8333-333333333333", name: "Otra")
        try await phone.connection.connectDrive(other)
        // It is another group: the one here keeps its trip and stays where it was.
        #expect(try phone.store.groups().map(\.id) == [Phone.home.id, other.id])
        #expect(try phone.store.trips(group: Phone.home.id).map(\.id) == ["t"])
        #expect(await phone.sharing.connection(other.id).state().kind == .drive)
        #expect(await phone.connection.state().pending == 0)
    }

    @Test func nothingIsSaidToBeSentBeforeCounting() async throws {
        let folder = try temporaryFolder()
        defer { try? FileManager.default.removeItem(at: folder) }
        let phone = try await connected(folder, FakeDrive())
        try phone.trip("t")
        await phone.connection.sync()
        phone.network.online = false
        try phone.note("t", "n", "sin red")
        // What a screen opened now is told, before any progress has arrived.
        #expect(syncAnswer(await phone.connection.state(), SyncProgress()) == .later)
    }

    @Test func aRunCutShortIsAskedForAgain() async throws {
        let folder = try temporaryFolder()
        defer { try? FileManager.default.removeItem(at: folder) }
        let phone = try await connected(folder, FakeDrive())
        try phone.trip("t")
        phone.scheduler.asked = []
        let connection = phone.connection
        let run = Task {
            withUnsafeCurrentTask { $0?.cancel() }
            await connection.sync()
        }
        await run.value
        #expect(phone.scheduler.asked.contains("changed"))
    }
}

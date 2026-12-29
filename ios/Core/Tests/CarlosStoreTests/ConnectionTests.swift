import CarlosCore
import CarlosStore
import Foundation
import Testing
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

private final class Seen: @unchecked Sendable {
    private let lock = NSLock()
    private var values: [SyncProgress] = []
    func add(_ value: SyncProgress) { lock.withLock { values.append(value) } }
    var all: [SyncProgress] { lock.withLock { values } }
    var last: SyncProgress { all.last ?? SyncProgress() }
}

struct OAuthAndDrive: HTTPClient {
    let drive: FakeDrive

    func send(_ request: URLRequest, download: URL?, followRedirects: Bool) async throws -> HTTPResponse {
        if request.url?.host == "oauth2.googleapis.com" {
            let form = String(decoding: request.httpBody ?? Data(), as: UTF8.self)
            if form.contains("refresh_token=revoked") {
                return HTTPResponse(status: 400, body: Data(#"{"error":"invalid_grant"}"#.utf8))
            }
            return HTTPResponse(status: 200, body: Data(
                #"{"access_token":"token-1","refresh_token":"r1","expires_in":3600}"#.utf8))
        }
        return try await drive.send(request, download: download, followRedirects: followRedirects)
    }
}

@Suite struct ConnectionTests {
    private let clientId = "123-abc.apps.googleusercontent.com"
    private let family = Family(id: "3f2b8c1a-9d4e-4a6b-8c2f-1e5d7a9b0c3d", name: "Casa")

    private func signIn(_ phone: Phone) async throws {
        await phone.connection.setClientId(clientId)
        let request = OAuthRequest(clientId: clientId)
        let state = URLComponents(url: request.url, resolvingAgainstBaseURL: false)?
            .queryItems?.first { $0.name == "state" }?.value ?? ""
        let callback = try #require(URL(
            string: "com.googleusercontent.apps.123-abc:/oauth2redirect?state=\(state)&code=c"))
        try await phone.connection.tokens.finish(request, callback: callback)
    }

    @Test func driveFromOfflineToSharedAndBack() async throws {
        let folder = try temporaryFolder()
        defer { try? FileManager.default.removeItem(at: folder) }
        let http = OAuthAndDrive(drive: FakeDrive())
        let a = try Phone(folder, http: http)
        let b = try Phone(folder, http: http)
        try a.trip("t")
        let mediaId = try a.photo("t", bytes: 1000)
        await a.connection.localChanged()
        // Alone on this phone: nothing is asked of the network or the system.
        #expect(a.scheduler.asked.isEmpty)

        try await signIn(a)
        try await a.connection.connectDrive(family)
        var state = await a.connection.state()
        #expect(state.kind == .drive && state.account == "familia@example.org" && state.pending > 0)
        #expect(a.scheduler.asked.contains("start"))

        // On mobile data everything goes but the original.
        a.network.unmetered = false
        let seen = Seen()
        await a.connection.observeProgress { seen.add($0) }
        let before = seen.last
        #expect(!before.running && before.up(.photos).total == 1 && before.up(.originals) == SyncAmount(0, 1, 0, 1000))
        await a.connection.sync()
        state = await a.connection.state()
        // The run counted up to its totals; only the original is left.
        #expect(seen.all.contains { $0.running && $0.up(.photos).total == 1 })
        #expect(seen.last.up(.originals) == before.up(.originals) && seen.last.up(.changes).total == 0)
        #expect(state.problem == nil && state.pending == 1 && state.lastSync != nil)
        #expect(a.scheduler.asked.contains("originalsWaiting"))
        a.network.unmetered = true
        await a.connection.sync()
        #expect(await a.connection.state().pending == 0)

        try await signIn(b)
        #expect(try await b.connection.driveFamilies() == [family])
        try await b.connection.connectDrive(family)
        await b.connection.sync()
        #expect(try b.store.tripState("t")?.photos.count == 1)
        #expect(await b.connection.missingOriginals() == 1)
        #expect(try await b.connection.fetchOriginal(mediaId))
        #expect(await b.connection.missingOriginals() == 0)

        // Without network the change waits.
        a.network.online = false
        http.drive.failures = []
        try a.note("t", "n", "sin red")
        #expect(await a.connection.state().pending == 1)
        a.network.online = true
        await a.connection.sync()
        await b.connection.sync()
        #expect(try b.notes("t") == ["sin red"])

        a.secrets.values["googleRefreshToken.\(family.id)"] = "revoked"
        await a.connection.tokens.invalidate("token-1")
        await a.connection.disconnect()
        #expect(await a.connection.state().kind == .local)
        #expect(a.secrets.values.isEmpty)
        #expect(try a.notes("t") == ["sin red"])
    }

    @Test func theSignInAnswerMustBeForThisRequest() throws {
        let request = OAuthRequest(clientId: clientId)
        let items = URLComponents(url: request.url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        #expect(items.first { $0.name == "scope" }?.value == "https://www.googleapis.com/auth/drive.file")
        #expect(items.first { $0.name == "code_challenge_method" }?.value == "S256")
        #expect(!items.contains { $0.name == "client_secret" })
        #expect(throws: SyncError(.signInNeeded)) {
            try request.code(from: URL(string: "com.googleusercontent.apps.123-abc:/oauth2redirect?state=x&code=c")!)
        }
    }
}

/// Against the server of `server/`, when its binary is given in CARLOS_SERVER.
@Suite(.enabled(if: ProcessInfo.processInfo.environment["CARLOS_SERVER"] != nil))
struct RealServerTests {
    @Test func threePhonesThroughTheRealServer() async throws {
        let folder = try temporaryFolder()
        defer { try? FileManager.default.removeItem(at: folder) }
        let binary = try #require(ProcessInfo.processInfo.environment["CARLOS_SERVER"])
        let port = Int.random(in: 20_000..<60_000)
        func command(_ argument: String, output: Pipe?) throws -> Process {
            let process = Process()
            process.executableURL = URL(fileURLWithPath: binary)
            process.arguments = [argument]
            process.environment = [
                "CARLOS_DATA_DIR": folder.appendingPathComponent("server").path,
                "CARLOS_ADDR": "127.0.0.1:\(port)", "CARLOS_MIN_FREE_GB": "0",
            ]
            process.standardOutput = output ?? FileHandle.nullDevice
            process.standardError = output ?? FileHandle.nullDevice
            try process.run()
            return process
        }
        try FileManager.default.createDirectory(
            at: folder.appendingPathComponent("server"), withIntermediateDirectories: true)
        let server = try command("serve", output: nil)
        defer { server.terminate() }
        let base = try #require(URL(string: "http://127.0.0.1:\(port)"))
        let http = URLSessionHTTP()
        for _ in 0..<200 {
            if (try? await ServerAPI(base: base, http: http).info()) != nil { break }
            try await Task.sleep(nanoseconds: 25_000_000)
        }
        let pipe = Pipe()
        try command("bootstrap", output: pipe).waitUntilExit()
        let printed = String(decoding: pipe.fileHandleForReading.readDataToEndOfFile(), as: UTF8.self)
        let code = try #require(printed.range(of: "([A-Z2-7]{4}-){7}[A-Z2-7]{4}", options: .regularExpression))
            .lowerBound
        let typed = String(printed[code...].prefix(39))

        let address = "https://casa.example.org"
        let a = try Phone(folder, http: http, server: base)
        let trip = newID()
        try a.trip(trip)
        try a.note(trip, "n", "de A")
        // Twelve megabytes: two pieces.
        let mediaId = try a.photo(trip, bytes: 12_000_000)
        let family = Family(id: "3f2b8c1a-9d4e-4a6b-8c2f-1e5d7a9b0c3d", name: "Casa")
        #expect(try await a.connection.connectServer(address, code: typed) == family)
        await a.connection.sync()
        let state = await a.connection.state()
        #expect(state.problem == nil && state.pending == 0 && (state.used ?? 0) > 12_000_000)
        #expect(await a.connection.test() == nil)

        var others: [Phone] = []
        for _ in 0..<2 {
            let link = try await a.connection.serverInvitation()
            let invite = try Invitation.read(link)
            let phone = try Phone(folder, http: http, server: base)
            _ = try await phone.connection.connectServer(
                address, code: try #require(invite.server).code, invited: invite.family)
            await phone.connection.sync()
            #expect(try phone.notes(trip) == ["de A"])
            others.append(phone)
        }
        try others[0].note(trip, "n", "de B")
        await others[0].connection.sync()
        await a.connection.sync()
        await others[1].connection.sync()
        for phone in [a] + others { #expect(try phone.notes(trip) == ["de B"]) }
        #expect(try await others[1].connection.fetchOriginal(mediaId))

        #expect(try await a.connection.devices().count == 3)
        try await a.connection.revoke(others[1].store.deviceId)
        await others[1].connection.sync()
        #expect(await others[1].connection.state().problem == .unauthorized)
        await #expect(throws: SyncError(.badCode)) {
            _ = try await Phone(folder, http: http, server: base).connection
                .connectServer(address, code: typed, invited: family)
        }

        // A second group on the same server, with its own initial code, on two of those phones.
        let second = Pipe()
        try command("bootstrap", output: second).waitUntilExit()
        let answer = String(decoding: second.fileHandleForReading.readDataToEndOfFile(), as: UTF8.self)
        let start = try #require(answer.range(of: "([A-Z2-7]{4}-){7}[A-Z2-7]{4}", options: .regularExpression))
        let friends = TravelGroup(
            id: "7c1d2e3f-4a5b-4c6d-8e7f-9a0b1c2d3e4f", name: "Cuadrilla", kind: .friends)
        try a.store.addGroup(friends)
        let other = a.sharing.connection(friends.id)
        #expect(try await other.connectServer(address, code: String(answer[start.lowerBound...].prefix(39)))
            == friends.family)
        let outing = newID()
        try a.trip(outing, group: friends.id)
        try a.note(outing, "n2", "solo amigos")
        let invite = try Invitation.read(try await other.serverInvitation())
        #expect(invite.kind == .friends && invite.family == friends.family)
        let guest = try Phone(folder, http: http, server: base, groups: [])
        #expect(try await guest.sharing.join(invite) == friends)
        _ = try await guest.sharing.connection(friends.id).connectServer(
            address, code: try #require(invite.server).code, invited: invite.family)
        await a.sharing.sync()
        await guest.sharing.sync()
        await others[0].sharing.sync()
        #expect(try guest.store.trips().map(\.id) == [outing])
        #expect(try guest.notes(outing) == ["solo amigos"])
        #expect(try others[0].store.trips().map(\.id) == [trip])
        #expect(try a.store.trips().count == 2)
    }
}

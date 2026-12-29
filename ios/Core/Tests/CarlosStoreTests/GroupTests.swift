import CarlosCore
import CarlosStore
import Foundation
import GRDB
import Testing
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// Two Google accounts, each with its own Drive: who signs in decides which one is reached.
private struct TwoAccounts: HTTPClient {
    let family = FakeDrive()
    let friends = FakeDrive()

    init() {
        family.validTokens = ["token-family"]
        friends.validTokens = ["token-friends"]
        friends.email = "cuadrilla@example.org"
        friends.permissionId = "permission-friends"
    }

    func send(_ request: URLRequest, download: URL?, followRedirects: Bool) async throws -> HTTPResponse {
        if request.url?.host == "oauth2.googleapis.com" {
            let form = String(decoding: request.httpBody ?? Data(), as: UTF8.self)
            if form.contains("refresh_token=revoked") {
                return HTTPResponse(status: 400, body: Data(#"{"error":"invalid_grant"}"#.utf8))
            }
            // The code of the browser, or later the refresh token, says which account it is.
            let account = form.contains("friends") ? "friends" : "family"
            return HTTPResponse(status: 200, body: Data(
                #"{"access_token":"token-\#(account)","refresh_token":"r-\#(account)","expires_in":3600}"#.utf8))
        }
        let friendly = request.value(forHTTPHeaderField: "Authorization") == "Bearer token-friends"
        return try await (friendly ? friends : family).send(
            request, download: download, followRedirects: followRedirects)
    }
}

@Suite struct GroupTests {
    private let clientId = "123-abc.apps.googleusercontent.com"
    private let home = Phone.home
    private let pals = TravelGroup(id: "7c1d2e3f-4a5b-4c6d-8e7f-9a0b1c2d3e4f", name: "Cuadrilla", kind: .friends)

    private func connect(_ phone: Phone, _ group: TravelGroup) async throws {
        try phone.store.addGroup(group)
        let connection = phone.sharing.connection(group.id)
        await connection.setClientId(clientId)
        let request = OAuthRequest(clientId: clientId)
        let items = URLComponents(url: request.url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        #expect(items.first { $0.name == "prompt" }?.value == "select_account")
        let state = items.first { $0.name == "state" }?.value ?? ""
        let code = group.kind == .friends ? "friends" : "family"
        let callback = try #require(URL(
            string: "com.googleusercontent.apps.123-abc:/oauth2redirect?state=\(state)&code=\(code)"))
        try await connection.signIn(request, callback: callback)
        try await connection.connectDrive(group.family)
    }

    private func trips(_ phone: Phone) throws -> [String] { try phone.store.trips().map(\.id).sorted() }

    /// Everything a Drive holds, as text, to look for what must not be there.
    private func contents(_ drive: FakeDrive) -> String {
        drive.items.values.map {
            "\($0.name) \($0.properties.values.joined(separator: " ")) \(String(decoding: $0.content, as: UTF8.self))"
        }.joined(separator: "\n")
    }

    private struct World {
        let folder: URL
        let a, b, c: Phone
        let http: TwoAccounts
    }

    /// `a` is in both groups, `b` only in the family and `c` only among friends.
    private func world() async throws -> World {
        let http = TwoAccounts()
        let folder = try temporaryFolder()
        let a = try Phone(folder, http: http, groups: [])
        let b = try Phone(folder, http: http, groups: [])
        let c = try Phone(folder, http: http, groups: [])
        try await connect(a, home)
        try await connect(a, pals)
        try await connect(b, home)
        try await connect(c, pals)
        try a.trip("trip-home", group: home.id)
        try a.note("trip-home", "note-home", "de casa")
        try a.trip("trip-pals", group: pals.id)
        try a.note("trip-pals", "note-pals", "de amigos")
        await a.sharing.sync()
        await b.sharing.sync()
        await c.sharing.sync()
        return World(folder: folder, a: a, b: b, c: c, http: http)
    }

    @Test func eachGroupSeesOnlyItsOwn() async throws {
        let w = try await world()
        defer { try? FileManager.default.removeItem(at: w.folder) }
        #expect(try trips(w.b) == ["trip-home"] && (try trips(w.c)) == ["trip-pals"])
        #expect(try w.b.store.tripGroups() == ["trip-home": home.id])
        #expect(!contents(w.http.family).contains("trip-pals"))
        #expect(!contents(w.http.friends).contains("trip-home"))
        let status = await w.a.sharing.status()
        #expect(status.map(\.state.account) == ["familia@example.org", "cuadrilla@example.org"])
        #expect(status.allSatisfy { $0.state.problem == nil && $0.state.pending == 0 })
        #expect(w.a.secrets.values.keys.sorted()
            == ["googleRefreshToken.\(home.id)", "googleRefreshToken.\(pals.id)"])
    }

    private func signIn(_ phone: Phone, _ group: TravelGroup, code: String) async throws {
        let request = OAuthRequest(clientId: clientId)
        let items = URLComponents(url: request.url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        let state = items.first { $0.name == "state" }?.value ?? ""
        let callback = try #require(URL(
            string: "com.googleusercontent.apps.123-abc:/oauth2redirect?state=\(state)&code=\(code)"))
        try await phone.sharing.connection(group.id).signIn(request, callback: callback)
    }

    @Test func aConnectedGroupOnlyRenewsItsOwnAccount() async throws {
        let w = try await world()
        defer { try? FileManager.default.removeItem(at: w.folder) }
        let connection = w.b.sharing.connection(home.id)
        let secrets = w.b.secrets.values
        let friends = contents(w.http.friends)

        let refused = await #expect(throws: OtherAccount.self) { try await signIn(w.b, home, code: "friends") }
        #expect(refused?.message == "Has entrado con otra cuenta. Este grupo usa familia@example.org.")
        #expect(w.b.secrets.values == secrets)
        #expect(await connection.state().account == "familia@example.org")
        try w.b.note("trip-home", "note-after", "sigue en casa")
        await w.b.sharing.sync()
        #expect(contents(w.http.family).contains("note-after"))
        #expect(contents(w.http.friends) == friends)

        try await signIn(w.b, home, code: "family")
        #expect(w.b.secrets.values == secrets)

        // On purpose: by changing the connection.
        await connection.disconnect()
        try await signIn(w.b, home, code: "friends")
        try await connection.connectDrive(home.family)
        #expect(await connection.state().account == "cuadrilla@example.org")
    }

    @Test func renewingAccessNeverCrossesGroups() async throws {
        let w = try await world()
        defer { try? FileManager.default.removeItem(at: w.folder) }
        await w.a.sharing.connection(home.id).tokens.invalidate("token-family")
        await w.a.sharing.connection(pals.id).tokens.invalidate("token-friends")
        try w.a.note("trip-home", "note-home-2", "de casa")
        try w.a.note("trip-pals", "note-pals-2", "de amigos")
        await w.a.sharing.sync()
        #expect(contents(w.http.family).contains("note-home-2"))
        #expect(!contents(w.http.family).contains("note-pals-2"))
        #expect(contents(w.http.friends).contains("note-pals-2"))
        #expect(!contents(w.http.friends).contains("note-home-2"))
    }

    @Test func whatComesThroughOneGroupCannotTouchAnother() async throws {
        let w = try await world()
        defer { try? FileManager.default.removeItem(at: w.folder) }
        let mediaId = try w.a.photo("trip-home", bytes: 100)
        await w.a.sharing.sync()

        // A hostile phone among friends claims the family trip as one of theirs.
        let note = Note(authorId: "x", text: "colado", createdAt: 9, day: "2026-10-09")
        try w.c.store.write(
            [.put(EntityType.note, tripId: "trip-home", id: "note-intruder", note)],
            newTrip: ("trip-home", pals.id))
        // And takes over, from a trip of its own, an entity and a picture of the family.
        try w.c.note("trip-pals", "note-home", "robada")
        try w.c.store.put(EntityType.photo, tripId: "trip-pals", id: "stolen", Photo(
            mediaId: mediaId, authorId: "x", takenAt: 1, day: "2026-10-09", width: 1, height: 1))
        await w.c.sharing.sync()
        await w.a.sharing.sync()

        #expect(try w.a.notes("trip-home") == ["de casa"])
        #expect(try w.a.notes("trip-pals") == ["de amigos"])
        #expect(try w.a.store.tripState("trip-pals")?.photos.isEmpty == true)
        #expect(try w.a.store.tripGroups()["trip-home"] == home.id)
        #expect(!w.http.friends.items.values.contains { $0.name.contains(mediaId) })

        // A trip without group cannot be reached from any either.
        try w.a.trip("trip-alone", group: nil)
        try w.c.store.write(
            [.put(EntityType.note, tripId: "trip-alone", id: "n", note)], newTrip: ("trip-alone", pals.id))
        await w.c.sharing.sync()
        await w.a.sharing.sync()
        #expect(try w.a.notes("trip-alone").isEmpty)
        #expect(try w.a.store.tripGroups()["trip-alone"] == nil)
    }

    @Test func aFailingGroupDoesNotStopTheOthers() async throws {
        let w = try await world()
        defer { try? FileManager.default.removeItem(at: w.folder) }
        w.a.secrets.values["googleRefreshToken.\(home.id)"] = "revoked"
        await w.a.sharing.connection(home.id).tokens.invalidate("token-family")
        try w.a.note("trip-home", "note-home", "casa, cambiada")
        try w.a.note("trip-pals", "note-pals", "amigos, cambiada")
        await w.a.sharing.sync()
        await w.c.sharing.sync()
        #expect(try w.c.notes("trip-pals") == ["amigos, cambiada"])
        let status = await w.a.sharing.status()
        #expect(status.map(\.state.problem) == [.signInNeeded, nil])
        #expect(status.map(\.state.pending) == [1, 0])
    }

    @Test func leavingAndJoiningAgain() async throws {
        let w = try await world()
        defer { try? FileManager.default.removeItem(at: w.folder) }
        let driveBefore = w.http.friends.items.count

        // Not even a local group can lose what was never sent.
        let fresh = try #require(try w.a.sharing.create(name: "Nueva", kind: .friends))
        try w.a.trip("trip-fresh", group: fresh.id)
        #expect(await w.a.sharing.leave(fresh.id, removeTrips: true) == false)
        #expect(await w.a.sharing.leave(fresh.id, removeTrips: false))
        try w.a.store.move(trip: "trip-fresh", to: home.id)
        #expect(try w.a.store.tripGroups()["trip-fresh"] == nil)
        #expect(try w.a.store.movableTrips().isEmpty)
        try w.a.store.delete(EntityType.trip, tripId: "trip-fresh", id: "trip-fresh")

        // Keeping the trips: they stay on the phone, without group, and travel nowhere.
        #expect(await w.a.sharing.leave(pals.id, removeTrips: false))
        #expect(try w.a.store.groups() == [home])
        #expect(try trips(w.a) == ["trip-home", "trip-pals"])
        #expect(try w.a.store.trips(group: nil).map(\.id) == ["trip-pals"])
        #expect(w.a.secrets.values.keys.sorted() == ["googleRefreshToken.\(home.id)"])
        try w.a.note("trip-pals", "note-after", "escrita fuera")
        await w.a.sharing.sync()
        #expect(w.http.friends.items.count == driveBefore)
        // Joining again, the trip goes back to its group and what was written outside is sent.
        try await connect(w.a, pals)
        #expect(try w.a.store.trips(group: pals.id).map(\.id) == ["trip-pals"])
        await w.a.sharing.sync()
        await w.c.sharing.sync()
        #expect(try w.c.notes("trip-pals") == ["de amigos", "escrita fuera"])

        // Removing them is refused while something has not been sent.
        let mediaId = try w.a.photo("trip-pals", bytes: 500)
        #expect(await w.a.sharing.connection(pals.id).unsent().photos == 1)
        #expect(await w.a.sharing.leave(pals.id, removeTrips: true) == false)
        #expect(try w.a.store.groups().count == 2)
        await w.a.sharing.sync()
        #expect(await w.a.sharing.connection(pals.id).unsent().nothing)
        let driveFull = w.http.friends.items.count
        #expect(await w.a.sharing.leave(pals.id, removeTrips: true))
        #expect(try trips(w.a) == ["trip-home"])
        #expect(!FileManager.default.fileExists(atPath: w.a.files.reduced(mediaId).path))
        #expect(!FileManager.default.fileExists(atPath: w.a.files.original(mediaId, ext: "heic").path))
        #expect(w.http.friends.items.count == driveFull)

        try await connect(w.a, pals)
        await w.a.sharing.sync()
        #expect(try w.a.notes("trip-pals") == ["de amigos", "escrita fuera"])
        #expect(FileManager.default.fileExists(atPath: w.a.files.reduced(mediaId).path))
    }

    @Test func aTripWithoutGroupMovesOnce() async throws {
        let w = try await world()
        defer { try? FileManager.default.removeItem(at: w.folder) }
        try w.a.trip("trip-alone", group: nil)
        try w.a.note("trip-alone", "n", "antes sola")
        await w.a.sharing.sync()
        await w.c.sharing.sync()
        #expect(try trips(w.c) == ["trip-pals"])
        try w.a.store.move(trip: "trip-alone", to: pals.id)
        try w.a.store.move(trip: "trip-alone", to: home.id)
        #expect(try w.a.store.tripGroups()["trip-alone"] == pals.id)
        await w.a.sharing.sync()
        await w.b.sharing.sync()
        await w.c.sharing.sync()
        #expect(try w.c.notes("trip-alone") == ["antes sola"])
        #expect(try trips(w.b) == ["trip-home"])
    }

    /// The database of version 0.2, with its only family shared through Drive.
    @Test func theFamilyOfTheOldVersionBecomesTheFirstGroup() async throws {
        let folder = try temporaryFolder()
        defer { try? FileManager.default.removeItem(at: folder) }
        let path = folder.appendingPathComponent("carlos.sqlite").path
        do {
            let database = try DatabaseQueue(path: path)
            var migrator = DatabaseMigrator()
            migrator.registerMigration("v1") { db in
                try db.execute(sql: """
                    CREATE TABLE events (
                        id TEXT PRIMARY KEY, entity TEXT NOT NULL, entityId TEXT NOT NULL,
                        tripId TEXT NOT NULL, op TEXT NOT NULL, hlc TEXT NOT NULL,
                        data TEXT NOT NULL, outbox INTEGER NOT NULL);
                    CREATE TABLE entities (
                        entity TEXT NOT NULL, entityId TEXT NOT NULL, tripId TEXT NOT NULL,
                        hlc TEXT NOT NULL, deleted INTEGER NOT NULL, data TEXT NOT NULL,
                        PRIMARY KEY (entity, entityId));
                    CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL);
                    INSERT INTO events VALUES ('e', 'trip', 't', 't', 'put', 'x', '{}', 0);
                    INSERT INTO meta VALUES ('familyId', '\(home.id)'), ('familyName', 'Casa'),
                        ('conn.kind', 'drive'), ('conn.familyId', '\(home.id)'), ('conn.iosClientId', '\(clientId)'),
                        ('conn.account', 'familia@example.org'), ('syncEpoch', '3'),
                        ('syncDestination', 'drive:\(home.id)');
                    """)
            }
            try migrator.migrate(database)
            try database.close()
        }
        let store = try Store(path: path)
        #expect(try store.groups() == [home])
        #expect(try store.tripGroups() == ["t": home.id])
        let secrets = FakeSecrets()
        secrets.values["googleRefreshToken"] = "r-family"
        let sharing = Sharing(
            store: store, files: MediaFiles(root: folder), secrets: secrets, http: TwoAccounts(),
            network: FakeNetwork(), scheduler: FakeScheduler())
        #expect(secrets.values == ["googleRefreshToken.\(home.id)": "r-family"])
        let state = await sharing.connection(home.id).state()
        #expect(state.kind == .drive && state.account == "familia@example.org" && state.iosClientId == clientId)
        // Same place in the mailbox: nothing is queued to be sent again.
        #expect(state.pending == 0)
    }
}

@Suite struct GroupWordsTests {
    private func status(_ name: String, pending: Int, running: Bool = false) -> GroupStatus {
        var state = ConnectionState()
        state.kind = .drive
        state.lastSync = 1
        state.pending = pending
        return GroupStatus(
            group: TravelGroup(id: name, name: name), state: state, progress: SyncProgress(running: running))
    }

    @Test func thePhoneIsDoneOnlyWhenEveryGroupIs() {
        let done = status("Casa", pending: 0)
        let waiting = status("Cuadrilla", pending: 2)
        #expect(behind([done, waiting])?.group.name == "Cuadrilla")
        #expect(behind([done])?.group.name == "Casa")
        #expect(behind([]) == nil)
        #expect(phoneNoticeText([done, waiting]) == "«Cuadrilla»: 2 cosas por subir")
        #expect(phoneNoticeText([waiting]) == "2 cosas por subir")
        #expect(phoneNoticeText([done]) == nil)
    }
}

import CarlosCore
import Foundation

/// A group kept in Drive was offered another account than its own.
public struct OtherAccount: Error, Equatable {
    public var expected: String
    public var message: String { "Has entrado con otra cuenta. Este grupo usa \(expected)." }
}

public enum ConnectionKind: String, Sendable, CaseIterable {
    case local, drive, server
}

/// What the screens show about the connection.
public struct ConnectionState: Sendable, Equatable {
    public var kind: ConnectionKind = .local
    public var server: String?
    public var account: String?
    public var iosClientId: String?
    public var syncing = false
    public var online = true
    public var lastSync: Int64?
    public var problem: Problem?
    /// Things on this phone that the mailbox has not confirmed.
    public var pending = 0
    public var used: Int64?
    public var quota: Int64?
    public var needsUpdate = false
    public var wifiOnly = true
    /// On a network paid by volume, where originals wait if `wifiOnly`.
    public var metered = false

    public init() {}
}

/// What the phone's connection allows right now.
public protocol NetworkStatus: Sendable {
    var online: Bool { get }
    /// Wifi or anything else that is not paid by volume.
    var unmetered: Bool { get }
}

/// Synchronisations asked of the system, to run by itself when it sees fit.
public protocol SyncScheduler: Sendable {
    /// Something changed here: send it soon.
    func changed()
    /// Originals are waiting for wifi.
    func originalsWaiting()
    func start()
    func stop()
}

/// What has not reached the mailbox, as counted before leaving a group.
public struct Unsent: Sendable, Equatable {
    public var changes: Int
    public var photos: Int
    public var originals: Int

    public init(changes: Int = 0, photos: Int = 0, originals: Int = 0) {
        self.changes = changes
        self.photos = photos
        self.originals = originals
    }

    public var nothing: Bool { changes == 0 && photos == 0 && originals == 0 }
}

/// Where the trips of one group are shared, and the running of it. Everything local works
/// without this class: a failure here is recorded and shown, never thrown at the screens that
/// edit trips. Every group has its own, with its own keys, account and place in the mailbox.
public actor Connection {
    static let tokenName = "serverToken"
    /// One iOS client of Google for the whole app, whatever the group.
    static let clientIdKey = "conn.iosClientId"

    /// Meta keys, kept for each group. None of them is secret.
    private enum Key {
        static let kind = "conn.kind", server = "conn.server"
        static let account = "conn.account", accountId = "conn.accountId", wifiOnly = "conn.wifiOnly"
        static let lastSync = "conn.lastSync", problem = "conn.problem", update = "conn.needsUpdate"
        static let used = "conn.used", quota = "conn.quota"
    }

    private let group: String
    private let store: Store
    private let files: MediaFiles
    private let secrets: any SecretStore
    private let http: any HTTPClient
    private let network: any NetworkStatus
    private let scheduler: any SyncScheduler
    public nonisolated let tokens: GoogleTokens
    /// A sign-in just made, for which no account is noted yet.
    private var offered: GoogleTokens?
    private let tokenEndpoint: URL
    /// The connection of another group of this phone.
    private let sibling: @Sendable (String) -> Connection?
    private let deviceName: String
    private let driveBase: URL
    private let serverURL: @Sendable (String) -> URL
    private let now: @Sendable () -> Int64

    private var syncing = false
    /// The run in course; its progress also reaches the screens when the system started it.
    private var tracker: SyncTracker?
    private var progressObserver: @Sendable (SyncProgress) -> Void = { _ in }
    private let changed: @Sendable () -> Void
    private var busy = false
    private var waiters: [CheckedContinuation<Void, Never>] = []

    public init(
        group: String, store: Store, files: MediaFiles, secrets: any SecretStore, http: any HTTPClient,
        network: any NetworkStatus, scheduler: any SyncScheduler, deviceName: String = "iPhone",
        tokenEndpoint: URL = URL(string: "https://oauth2.googleapis.com/token")!,
        driveBase: URL = URL(string: "https://www.googleapis.com/")!,
        serverURL: @escaping @Sendable (String) -> URL = { URL(string: $0)! },
        now: @escaping @Sendable () -> Int64 = { Store.systemNow() },
        changed: @escaping @Sendable () -> Void = {},
        sibling: @escaping @Sendable (String) -> Connection? = { _ in nil }
    ) {
        self.group = group
        self.changed = changed
        self.sibling = sibling
        self.tokenEndpoint = tokenEndpoint
        self.store = store
        self.files = files
        self.secrets = secrets
        self.http = http
        self.network = network
        self.scheduler = scheduler
        self.deviceName = deviceName
        self.driveBase = driveBase
        self.serverURL = serverURL
        self.now = now
        tokens = GoogleTokens(
            secrets: secrets, name: Self.secretName(GoogleTokens.refreshName, group), http: http,
            clientId: { [store] in (try? store.meta(Self.clientIdKey)).flatMap { $0 } }, endpoint: tokenEndpoint)
    }

    static func secretName(_ name: String, _ group: String) -> String { "\(name).\(group)" }
    private var tokenName: String { Self.secretName(Self.tokenName, group) }

    // MARK: State

    private func text(_ key: String) -> String? { Self.text(store, Store.groupKey(group, key)) }

    private static func text(_ store: Store, _ key: String) -> String? {
        (try? store.meta(key)).flatMap { $0 }.flatMap { $0.isEmpty ? nil : $0 }
    }

    private func set(_ values: [String: String?]) {
        try? store.setMetas(Dictionary(uniqueKeysWithValues: values.map {
            (Store.groupKey(group, $0.key), $0.value ?? "")
        }))
    }

    static func kind(_ store: Store, _ group: String) -> ConnectionKind {
        text(store, Store.groupKey(group, Key.kind)).flatMap(ConnectionKind.init) ?? .local
    }

    private var kind: ConnectionKind { Self.kind(store, group) }
    private var server: String? { text(Key.server) }
    private var wifiOnly: Bool { text(Key.wifiOnly) != "0" }
    private var clientId: String? { Self.text(store, Self.clientIdKey) }
    private var family: Family? { (try? store.group(group))?.family }

    public func state() -> ConnectionState {
        var state = ConnectionState()
        state.kind = kind
        state.server = server
        state.account = text(Key.account)
        state.iosClientId = clientId
        state.syncing = syncing
        state.online = network.online
        state.lastSync = text(Key.lastSync).flatMap { Int64($0) }
        state.problem = text(Key.problem).flatMap(Problem.init)
        state.pending = kind == .local ? 0 : (try? engine(InMemoryTransport()).pending()) ?? 0
        state.metered = !network.unmetered
        state.used = text(Key.used).flatMap { Int64($0) }
        state.quota = text(Key.quota).flatMap { Int64($0) }
        state.needsUpdate = text(Key.update) == "1"
        state.wifiOnly = wifiOnly
        return state
    }

    /// The run in course, or what is left for the next one.
    public func progress() -> SyncProgress {
        if let tracker { return tracker.snapshot() }
        return SyncTracker.waiting(kind == .local ? [] : (try? engine(InMemoryTransport()).remaining()) ?? [])
    }

    public func observeProgress(_ observer: @escaping @Sendable (SyncProgress) -> Void) {
        progressObserver = observer
        publish()
    }

    private func publish() {
        // What was added during a run joins its totals.
        if let tracker {
            tracker.include(kind == .local ? [] : (try? engine(InMemoryTransport()).remaining()) ?? [])
        } else {
            progressObserver(progress())
        }
        changed()
    }

    /// The network or something else outside changed.
    public func refresh() { publish() }

    /// Something was saved on this phone.
    public func localChanged() {
        guard kind != .local else { return }
        if (try? store.outbox(group: group).isEmpty) == false { scheduler.changed() }
        publish()
    }

    public func setWifiOnly(_ value: Bool) {
        set([Key.wifiOnly: value ? "1" : "0"])
        if kind != .local { scheduler.changed() }
        publish()
    }

    public func setClientId(_ value: String) {
        try? store.setMeta(Self.clientIdKey, value)
        publish()
    }

    // MARK: One at a time

    private func lock() async {
        if !busy {
            busy = true
            return
        }
        await withCheckedContinuation { waiters.append($0) }
    }

    private func unlock() {
        if waiters.isEmpty { busy = false } else { waiters.removeFirst().resume() }
    }

    // MARK: Synchronising

    private var destination: String {
        switch kind {
        case .local: ""
        case .drive: "drive:\(group)"
        case .server: "server:\(server ?? ""):\(group)"
        }
    }

    private func engine(_ transport: any SyncTransport, _ counter: SyncTracker = SyncTracker()) -> SyncEngine {
        let files = files
        return SyncEngine(
            store: store, transport: transport, mediaURL: { files.reduced($0) },
            originalURL: { files.original($0, ext: $1) }, destination: destination, tracker: counter,
            group: group)
    }

    private var originalsAllowed: Bool { !wifiOnly || network.unmetered }

    private var originalsCheck: @Sendable () -> Bool {
        let wifiOnly = wifiOnly
        let network = network
        return { !wifiOnly || network.unmetered }
    }

    private func serverAPI(_ address: String, token: String?) -> ServerAPI {
        ServerAPI(base: serverURL(address), http: http, token: token)
    }

    private var driveAPI: DriveAPI { DriveAPI(http: http, tokens: tokens, base: driveBase) }
    /// For looking around and connecting. Synchronising never uses a sign-in not yet taken.
    private var signInAPI: DriveAPI { DriveAPI(http: http, tokens: offered ?? tokens, base: driveBase) }

    // MARK: Signing in

    private var offeredName: String { Self.secretName(GoogleTokens.refreshName, group) + ".new" }

    /// Ends the sign-in the browser started. A group not yet in Drive keeps the account only once
    /// it is connected, so that looking around with another one changes nothing. A group already
    /// there only renews its own: another is refused and nothing of it is kept.
    public func signIn(_ request: OAuthRequest, callback: URL) async throws {
        await lock()
        defer { unlock() }
        let store = store
        let made = GoogleTokens(
            secrets: secrets, name: offeredName, http: http,
            clientId: { (try? store.meta(Self.clientIdKey)).flatMap { $0 } }, endpoint: tokenEndpoint)
        try await made.finish(request, callback: callback)
        guard kind == .drive else {
            offered = made
            return
        }
        defer { discardSignIn() }
        let account = try await DriveAPI(http: http, tokens: made, base: driveBase).account()
        try refuseOther(account)
        guard let refresh = secrets.read(offeredName),
              secrets.write(Self.secretName(GoogleTokens.refreshName, group), refresh)
        else { throw SyncError(.phoneFull) }
        await tokens.clear()
        set([Key.account: account.email, Key.accountId: account.id, Key.problem: nil])
        scheduler.changed()
        publish()
    }

    private func refuseOther(_ account: DriveAccount) throws {
        guard kind == .drive else { return }
        let known = DriveAccount(id: text(Key.accountId), email: text(Key.account))
        if !account.isSame(as: known) { throw OtherAccount(expected: known.email ?? "otra cuenta") }
    }

    public func discardSignIn() {
        offered = nil
        secrets.write(offeredName, nil)
    }

    /// A new one for each use; nil when this phone shares with nobody.
    private func transport() throws -> (any SyncTransport)? {
        switch kind {
        case .local:
            return nil
        case .drive:
            guard let family else { return nil }
            return DriveTransport(
                api: driveAPI, family: family, sessions: MetaSessions(store: store),
                mayContinueOriginal: originalsCheck)
        case .server:
            guard let server, let token = secrets.read(tokenName) else { throw SyncError(.unauthorized) }
            return ServerTransport(api: serverAPI(server, token: token), mayContinueOriginal: originalsCheck)
        }
    }

    /// Sends and receives. Safe to call at any time and from anywhere: runs one at a time, and a
    /// run cut short is finished by the next.
    public func sync() async {
        await lock()
        defer { unlock() }
        if kind == .local { return }
        syncing = true
        publish()
        do {
            if let transport = try transport() {
                let observer = progressObserver
                let changed = changed
                let counter = SyncTracker(publish: {
                    observer($0)
                    changed()
                })
                tracker = counter
                let report = try await engine(transport, counter).sync(originals: originalsAllowed)
                set([
                    Key.lastSync: String(now()), Key.problem: report.problem?.rawValue,
                    Key.update: report.needsUpdate ? "1" : "0",
                ])
                if let space = try await transport.space() {
                    set([Key.used: String(space.used), Key.quota: space.total.map { String($0) }])
                }
            }
        } catch is CancellationError {
            // Stopped by the system: the next run finishes it.
        } catch {
            set([Key.problem: problem(of: error).rawValue])
        }
        syncing = false
        tracker = nil
        // Usually the app has just been left: the system does the rest.
        if Task.isCancelled && kind != .local { scheduler.changed() }
        if wifiOnly && !network.unmetered && state().pending > 0 { scheduler.originalsWaiting() }
        publish()
    }

    /// Never carries addresses, tokens or contents: only what kind of failure it was.
    public func problem(of error: any Error) -> Problem {
        let problem = (error as? SyncError)?.problem ?? .unknown
        let lost = problem == .unreachable || problem == .badAddress
        return lost && !network.online ? .noInternet : problem
    }

    // MARK: Connecting

    private func use(_ kind: ConnectionKind, server: String? = nil) {
        set([
            Key.kind: kind.rawValue, Key.server: server, Key.lastSync: nil, Key.problem: nil,
            Key.used: nil, Key.quota: nil, Key.update: nil,
        ])
    }

    /// Is there a Carlos Travels server at this address?
    public func probe(_ address: String) async throws {
        try await serverAPI(address, token: nil).info()
    }

    /// Exchanges a single use code for this phone's own key. `invited` is the family named by an
    /// invitation, when there was one. A typed code may turn out to be of another group of that
    /// server: then it is that one this phone joins, and this one stays as it was.
    @discardableResult
    public func connectServer(
        _ address: String, code typed: String, invited: Family? = nil, kind invitedKind: GroupKind = .family
    ) async throws -> Family {
        guard invited == nil || invited?.id == group else { throw SyncError(.badRequest) }
        await lock()
        defer { unlock() }
        // As printed by the server, in groups with hyphens; spaces or lowercase are fine too.
        let code = typed.uppercased().filter { ($0 >= "A" && $0 <= "Z") || ($0 >= "2" && $0 <= "7") }
        let api = serverAPI(address, token: nil)
        try await api.info()
        let current = family
        if kind == .server, server == address, let current, try await stillPaired(address) {
            return current
        }
        let paired: Paired
        // Only the first phone of a server names the family: its code is refused without.
        // Any other code must arrive without one, so that it can join a different family.
        do {
            paired = try await api.pair(code: code, deviceId: store.deviceId, deviceName: deviceName, family: invited)
        } catch let error as SyncError where error.problem == .badRequest && invited == nil {
            guard let current else { throw SyncError(.needsFamily) }
            paired = try await api.pair(code: code, deviceId: store.deviceId, deviceName: deviceName, family: current)
        }
        let joined = Family(id: paired.familyId, name: paired.familyName)
        try await other(joined).adoptServer(
            address, token: paired.token, as: TravelGroup(id: joined.id, name: joined.name, kind: invitedKind),
            locking: joined.id != group)
        return joined
    }

    private func stillPaired(_ address: String) async throws -> Bool {
        guard let token = secrets.read(tokenName) else { return false }
        do {
            _ = try await serverAPI(address, token: token).family()
            return true
        } catch let error as SyncError where error.problem == .unauthorized {
            return false
        }
    }

    /// The families already kept in the Google account that has just agreed.
    public func driveFamilies() async throws -> [Family] { try await DriveTransport.families(signInAPI) }

    /// Keeps `target` in that account: this group, or one found there.
    public func connectDrive(_ target: Family) async throws {
        await lock()
        defer { unlock() }
        let account = try await signInAPI.account()
        // Proves that the API is enabled and files can be listed before anything changes.
        _ = try await DriveTransport.families(signInAPI)
        let refresh = offered == nil ? nil : secrets.read(offeredName)
        try await other(target).adoptDrive(account, refresh: refresh, as: target, locking: target.id != group)
        discardSignIn()
    }

    private func other(_ target: Family) throws -> Connection {
        if target.id == group { return self }
        guard let found = sibling(target.id) else { throw SyncError(.unknown) }
        return found
    }

    /// `locking` when asked by another group's connection, which holds only its own turn.
    private func adoptServer(_ address: String, token: String, as named: TravelGroup, locking: Bool) async throws {
        if locking { await lock() }
        defer { if locking { unlock() } }
        await leave(next: address)
        guard secrets.write(tokenName, token) else { throw SyncError(.phoneFull) }
        use(.server, server: address)
        try store.addGroup(named)
        try connected()
    }

    private func adoptDrive(_ account: DriveAccount, refresh: String?, as named: Family, locking: Bool) async throws {
        if locking { await lock() }
        defer { if locking { unlock() } }
        try refuseOther(account)
        await leave(next: nil)
        if let refresh {
            guard secrets.write(Self.secretName(GoogleTokens.refreshName, group), refresh) else {
                throw SyncError(.phoneFull)
            }
            await tokens.clear()
        }
        secrets.write(tokenName, nil)
        use(.drive)
        set([Key.account: account.email, Key.accountId: account.id])
        try store.addGroup(TravelGroup(id: named.id, name: named.name))
        try connected()
    }



    private func connected() throws {
        try engine(InMemoryTransport()).prepare()
        scheduler.start()
        publish()
    }

    /// Stops sharing from this phone. Nothing is deleted anywhere.
    public func disconnect() async {
        await lock()
        defer { unlock() }
        await leave(next: nil)
        await forget()
        publish()
    }

    private func forget() async {
        discardSignIn()
        secrets.write(tokenName, nil)
        await tokens.forget()
        set([Key.account: nil, Key.accountId: nil])
        use(.local)
        // Other groups may still be shared.
        let others = (try? store.groups()) ?? []
        if !others.contains(where: { Self.kind(store, $0.id) != .local }) { scheduler.stop() }
    }

    /// What would be lost by taking the trips of this group off this phone.
    public func unsent() -> Unsent {
        do {
            let engine = engine(InMemoryTransport())
            try engine.prepare()
            let items = try engine.remaining().filter(\.up)
            func count(_ load: SyncLoad) -> Int { items.count { $0.load == load } }
            return Unsent(changes: count(.changes), photos: count(.photos), originals: count(.originals))
        } catch {
            return Unsent(changes: 1)
        }
    }

    /// Takes the group off this phone. Nothing is deleted from Drive, the server or other phones.
    /// Returns false, changing nothing, when its trips were to be removed and not all of them is
    /// confirmed yet.
    public func leaveGroup(removeTrips: Bool) async -> Bool {
        await lock()
        defer { unlock() }
        if removeTrips && !unsent().nothing { return false }
        await leave(next: nil)
        await forget()
        guard let pictures = try? store.removeGroup(group, removeTrips: removeTrips) else { return false }
        for mediaId in pictures { files.delete(mediaId) }
        changed()
        return true
    }

    /// Gives up this phone's key of the server being left, so that it can be paired again later.
    /// Best effort: without network the key just stays unused on that server.
    private func leave(next: String?) async {
        guard let old = server, kind == .server, old != next, let token = secrets.read(tokenName) else { return }
        try? await serverAPI(old, token: token).revoke(store.deviceId)
    }

    /// "Probar conexión": nil when everything works, else what fails.
    public func test() async -> Problem? {
        do {
            switch kind {
            case .local:
                break
            case .drive:
                _ = try await driveAPI.account()
                _ = try await DriveTransport.families(driveAPI)
            case .server:
                guard let server else { throw SyncError(.unauthorized) }
                try await serverAPI(server, token: nil).info()
                _ = try await paired().family()
            }
            return nil
        } catch {
            return problem(of: error)
        }
    }

    private func paired() throws -> ServerAPI {
        guard let server, let token = secrets.read(tokenName) else { throw SyncError(.unauthorized) }
        return serverAPI(server, token: token)
    }

    public func devices() async throws -> [ServerDevice] { try await paired().devices() }
    public func revoke(_ deviceId: String) async throws { try await paired().revoke(deviceId) }

    /// A single use link to the family server.
    public func serverInvitation() async throws -> String {
        guard let found = try store.group(group), let server else { throw SyncError(.unauthorized) }
        let invite = try await paired().invite()
        // Built here: the server's own link is not trusted to say where to go.
        return Invitation.webLink(
            found.family, kind: found.kind, server: ServerInvitation(url: server, code: invite.code))
    }

    // MARK: Originals

    private func missingList() throws -> [(tripId: String, photo: Photo)] {
        try store.trips(group: group).flatMap { trip in
            (try store.tripState(trip.id)?.photos ?? []).compactMap { record in
                guard let original = record.value.original,
                      !FileManager.default.fileExists(
                          atPath: files.original(record.value.mediaId, ext: original.ext).path)
                else { return nil }
                return (trip.id, record.value)
            }
        }
    }

    public func missingOriginals() -> Int { (try? missingList().count) ?? 0 }

    /// One original, when someone asks to see it. False when the mailbox does not have it.
    public func fetchOriginal(_ mediaId: String) async throws -> Bool {
        guard let missing = try missingList().first(where: { $0.photo.mediaId == mediaId }) else { return true }
        guard let transport = try transport(), let original = missing.photo.original else { return false }
        return try await engine(transport).fetchOriginal(tripId: missing.tripId, mediaId: mediaId, original: original)
    }

    /// Before leaving a place: brings here what only it has. Returns how many could not come.
    public func downloadOriginals(progress: @Sendable (Int, Int) -> Void = { _, _ in }) async throws -> Int {
        await lock()
        defer { unlock() }
        let missing = try missingList()
        guard let transport = try transport() else { return missing.count }
        let engine = engine(transport)
        var failed = 0
        for (index, item) in missing.enumerated() {
            progress(index + 1, missing.count)
            guard let original = item.photo.original else { continue }
            if try await !engine.fetchOriginal(tripId: item.tripId, mediaId: item.photo.mediaId, original: original) {
                failed += 1
            }
        }
        return failed
    }
}

private struct MetaSessions: UploadSessions {
    let store: Store
    func load(_ key: String) async throws -> String? { try store.meta(key).flatMap { $0.isEmpty ? nil : $0 } }
    func save(_ key: String, _ value: String) async throws { try store.setMeta(key, value) }
}

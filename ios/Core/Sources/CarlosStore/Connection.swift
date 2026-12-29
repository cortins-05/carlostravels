import CarlosCore
import Foundation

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

/// Where this phone's trips are shared, and the running of it. Everything local works without
/// this class: a failure here is recorded and shown, never thrown at the screens that edit trips.
public actor Connection {
    static let tokenName = "serverToken"

    /// Meta keys. None of them is secret.
    private enum Key {
        static let kind = "conn.kind", server = "conn.server", family = "conn.familyId"
        static let account = "conn.account", clientId = "conn.iosClientId", wifiOnly = "conn.wifiOnly"
        static let lastSync = "conn.lastSync", problem = "conn.problem", update = "conn.needsUpdate"
        static let used = "conn.used", quota = "conn.quota"
    }

    private let store: Store
    private let files: MediaFiles
    private let secrets: any SecretStore
    private let http: any HTTPClient
    private let network: any NetworkStatus
    private let scheduler: any SyncScheduler
    public nonisolated let tokens: GoogleTokens
    private let deviceName: String
    private let driveBase: URL
    private let serverURL: @Sendable (String) -> URL
    private let now: @Sendable () -> Int64

    private var syncing = false
    /// The run in course; its progress also reaches the screens when the system started it.
    private var tracker: SyncTracker?
    private var progressObserver: @Sendable (SyncProgress) -> Void = { _ in }
    private var observer: (@Sendable (ConnectionState) -> Void)?
    private var busy = false
    private var waiters: [CheckedContinuation<Void, Never>] = []

    public init(
        store: Store, files: MediaFiles, secrets: any SecretStore, http: any HTTPClient,
        network: any NetworkStatus, scheduler: any SyncScheduler, deviceName: String = "iPhone",
        tokenEndpoint: URL = URL(string: "https://oauth2.googleapis.com/token")!,
        driveBase: URL = URL(string: "https://www.googleapis.com/")!,
        serverURL: @escaping @Sendable (String) -> URL = { URL(string: $0)! },
        now: @escaping @Sendable () -> Int64 = { Store.systemNow() }
    ) {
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
            secrets: secrets, http: http,
            clientId: { [store] in (try? store.meta("conn.iosClientId")).flatMap { $0 } }, endpoint: tokenEndpoint)
    }

    // MARK: State

    private func text(_ key: String) -> String? {
        (try? store.meta(key)).flatMap { $0 }.flatMap { $0.isEmpty ? nil : $0 }
    }

    private func set(_ values: [String: String?]) {
        try? store.setMetas(values.mapValues { $0 ?? "" })
    }

    private var kind: ConnectionKind { text(Key.kind).flatMap(ConnectionKind.init) ?? .local }
    private var server: String? { text(Key.server) }
    private var familyId: String? { text(Key.family) }
    private var wifiOnly: Bool { text(Key.wifiOnly) != "0" }

    public func state() -> ConnectionState {
        var state = ConnectionState()
        state.kind = kind
        state.server = server
        state.account = text(Key.account)
        state.iosClientId = text(Key.clientId)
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

    public func observe(_ observer: @escaping @Sendable (ConnectionState) -> Void) {
        self.observer = observer
        publish()
    }

    /// The run in course, or what is left for the next one.
    public func observeProgress(_ observer: @escaping @Sendable (SyncProgress) -> Void) {
        progressObserver = observer
        publish()
    }

    private func publish() {
        let items = kind == .local ? [] : (try? engine(InMemoryTransport()).remaining()) ?? []
        // What was added during a run joins its totals.
        if let tracker {
            tracker.include(items)
        } else {
            progressObserver(SyncTracker.waiting(items))
        }
        observer?(state())
    }

    /// The network or something else outside changed.
    public func refresh() { publish() }

    /// Something was saved on this phone.
    public func localChanged() {
        guard kind != .local else { return }
        if (try? store.outbox().isEmpty) == false { scheduler.changed() }
        publish()
    }

    public func setWifiOnly(_ value: Bool) {
        set([Key.wifiOnly: value ? "1" : "0"])
        if kind != .local { scheduler.changed() }
        publish()
    }

    public func setClientId(_ value: String) {
        set([Key.clientId: value])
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
        case .drive: "drive:\(familyId ?? "")"
        case .server: "server:\(server ?? ""):\(familyId ?? "")"
        }
    }

    private func engine(_ transport: any SyncTransport, _ counter: SyncTracker = SyncTracker()) -> SyncEngine {
        let files = files
        return SyncEngine(
            store: store, transport: transport, mediaURL: { files.reduced($0) },
            originalURL: { files.original($0, ext: $1) }, destination: destination, tracker: counter)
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

    /// A new one for each use; nil when this phone shares with nobody.
    private func transport() throws -> (any SyncTransport)? {
        switch kind {
        case .local:
            return nil
        case .drive:
            guard let family = try store.family() else { return nil }
            return DriveTransport(
                api: driveAPI, family: family, sessions: MetaSessions(store: store),
                mayContinueOriginal: originalsCheck)
        case .server:
            guard let server, let token = secrets.read(Self.tokenName) else { throw SyncError(.unauthorized) }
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
                let counter = SyncTracker(publish: progressObserver)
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

    /// The family changed on this phone.
    public func familyChanged() async {
        guard kind != .local else { return }
        await lock()
        defer { unlock() }
        // Read again: connecting, which also holds the lock, may have changed it meanwhile.
        guard let family = try? store.family(), kind != .local else { return }
        let moved = familyId != family.id
        if moved {
            switch kind {
            // The new family's things go to its own space in the same Drive.
            case .drive: use(.drive, family: family.id)
            // The server's key belongs to the family that was left.
            case .server: await forget()
            case .local: break
            }
        }
        // Queued at once, and also here: a change of place may have been cut before this.
        try? engine(InMemoryTransport()).prepare()
        publish()
        if moved && kind != .local { scheduler.changed() }
    }

    private func use(_ kind: ConnectionKind, family: String?, server: String? = nil) {
        set([
            Key.kind: kind.rawValue, Key.family: family, Key.server: server, Key.lastSync: nil, Key.problem: nil,
            Key.used: nil, Key.quota: nil, Key.update: nil,
        ])
    }

    /// Is there a Carlos Travels server at this address?
    public func probe(_ address: String) async throws {
        try await serverAPI(address, token: nil).info()
    }

    /// Exchanges a single use code for this phone's own key. The family becomes the server's one.
    /// `invited` is the family named by an invitation, when there was one.
    @discardableResult
    public func connectServer(_ address: String, code typed: String, invited: Family? = nil) async throws -> Family {
        await lock()
        defer { unlock() }
        // As printed by the server, in groups with hyphens; spaces or lowercase are fine too.
        let code = typed.uppercased().filter { ($0 >= "A" && $0 <= "Z") || ($0 >= "2" && $0 <= "7") }
        let api = serverAPI(address, token: nil)
        try await api.info()
        let current = try store.family()
        if kind == .server, server == address, let current, invited.map({ $0.id == current.id }) ?? true,
           try await stillPaired(address) {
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
        await leave(next: address)
        let family = Family(id: paired.familyId, name: paired.familyName)
        guard secrets.write(Self.tokenName, paired.token) else { throw SyncError(.phoneFull) }
        use(.server, family: family.id, server: address)
        try store.saveFamily(family)
        try connected()
        return family
    }

    private func stillPaired(_ address: String) async throws -> Bool {
        guard let token = secrets.read(Self.tokenName) else { return false }
        do {
            _ = try await serverAPI(address, token: token).family()
            return true
        } catch let error as SyncError where error.problem == .unauthorized {
            return false
        }
    }

    /// The families already kept in the Google account that has just agreed.
    public func driveFamilies() async throws -> [Family] { try await DriveTransport.families(driveAPI) }

    public func connectDrive(_ family: Family) async throws {
        await lock()
        defer { unlock() }
        let account = try await driveAPI.account()
        // Proves that the API is enabled and files can be listed before anything changes.
        _ = try await DriveTransport.families(driveAPI)
        await leave(next: nil)
        secrets.write(Self.tokenName, nil)
        use(.drive, family: family.id)
        set([Key.account: account])
        try store.saveFamily(family)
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
        secrets.write(Self.tokenName, nil)
        await tokens.forget()
        set([Key.account: nil])
        use(.local, family: nil)
        scheduler.stop()
    }

    /// Gives up this phone's key of the server being left, so that it can be paired again later.
    /// Best effort: without network the key just stays unused on that server.
    private func leave(next: String?) async {
        guard let old = server, kind == .server, old != next, let token = secrets.read(Self.tokenName) else { return }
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
        guard let server, let token = secrets.read(Self.tokenName) else { throw SyncError(.unauthorized) }
        return serverAPI(server, token: token)
    }

    public func devices() async throws -> [ServerDevice] { try await paired().devices() }
    public func revoke(_ deviceId: String) async throws { try await paired().revoke(deviceId) }

    /// A single use link to the family server.
    public func serverInvitation() async throws -> String {
        guard let family = try store.family(), let server else { throw SyncError(.unauthorized) }
        let invite = try await paired().invite()
        // Built here: the server's own link is not trusted to say where to go.
        return Invitation.webLink(family, server: ServerInvitation(url: server, code: invite.code))
    }

    // MARK: Originals

    private func missingList() throws -> [(tripId: String, photo: Photo)] {
        try store.trips().flatMap { trip in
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

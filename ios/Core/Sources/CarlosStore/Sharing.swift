import CarlosCore
import Foundation

/// One group and how sharing it is going.
public struct GroupStatus: Sendable, Equatable, Identifiable {
    public var group: TravelGroup
    public var state: ConnectionState
    public var progress: SyncProgress

    public var id: String { group.id }

    public init(group: TravelGroup, state: ConnectionState = ConnectionState(), progress: SyncProgress = SyncProgress()) {
        self.group = group
        self.state = state
        self.progress = progress
    }
}

/// The groups of this phone and the connection of each. Groups are independent: each one is
/// synchronised on its own, one after another, and the failure of one does not stop the rest.
public final class Sharing: @unchecked Sendable {
    private let store: Store
    private let files: MediaFiles
    private let secrets: any SecretStore
    private let scheduler: any SyncScheduler
    private let make: (Sharing, String) -> Connection
    private let changed: @Sendable () -> Void
    private let lock = NSLock()
    private var connections: [String: Connection] = [:]
    private let turn = Turn()

    public init(
        store: Store, files: MediaFiles, secrets: any SecretStore, http: any HTTPClient,
        network: any NetworkStatus, scheduler: any SyncScheduler, deviceName: String = "iPhone",
        tokenEndpoint: URL = URL(string: "https://oauth2.googleapis.com/token")!,
        driveBase: URL = URL(string: "https://www.googleapis.com/")!,
        serverURL: @escaping @Sendable (String) -> URL = { URL(string: $0)! },
        now: @escaping @Sendable () -> Int64 = { Store.systemNow() },
        changed: @escaping @Sendable () -> Void = {}
    ) {
        self.store = store
        self.files = files
        self.secrets = secrets
        self.scheduler = scheduler
        self.changed = changed
        make = { sharing, group in
            Connection(
                group: group, store: store, files: files, secrets: secrets, http: http, network: network,
                scheduler: scheduler, deviceName: deviceName, tokenEndpoint: tokenEndpoint, driveBase: driveBase,
                serverURL: serverURL, now: now, changed: changed,
                moved: { [weak sharing] old, new in sharing?.move(old, new) })
        }
        moveConvertedKeys()
    }

    /// The keys of the only family of version 0.2 become those of the group it turned into.
    private func moveConvertedKeys() {
        guard let group = (try? store.meta("convertedGroup")) ?? nil, !group.isEmpty else { return }
        for name in [Connection.tokenName, GoogleTokens.refreshName] {
            guard let value = secrets.read(name) else { continue }
            // Tried again next time when it cannot be written.
            guard secrets.write(Connection.secretName(name, group), value) else { return }
            secrets.write(name, nil)
        }
        try? store.setMeta("convertedGroup", "")
    }

    public func connection(_ group: String) -> Connection {
        lock.withLock {
            if let found = connections[group] { return found }
            let made = make(self, group)
            connections[group] = made
            return made
        }
    }

    private func move(_ old: String, _ new: String) {
        lock.withLock { connections[new] = connections.removeValue(forKey: old) }
    }

    private var groups: [TravelGroup] { (try? store.groups()) ?? [] }

    public func status() async -> [GroupStatus] {
        var result: [GroupStatus] = []
        for group in groups {
            let connection = connection(group.id)
            result.append(GroupStatus(
                group: group, state: await connection.state(), progress: await connection.progress()))
        }
        return result
    }

    /// Every group that is shared, one after another.
    public func sync() async {
        await turn.take()
        for group in groups where !Task.isCancelled {
            await connection(group.id).sync()
        }
        await turn.give()
        // Cut by the system: what was not reached is asked for again.
        if Task.isCancelled && groups.contains(where: { Connection.kind(store, $0.id) != .local }) {
            scheduler.changed()
        }
    }

    public func localChanged() async {
        for group in groups { await connection(group.id).localChanged() }
    }

    public func refresh() async {
        for group in groups { await connection(group.id).refresh() }
    }

    /// A new group, which starts only on this phone. Nil when the name is not valid.
    @discardableResult
    public func create(name: String, kind: GroupKind) throws -> TravelGroup? {
        let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard Invitation.isValidName(name) else { return nil }
        let group = TravelGroup(id: newID(), name: name, kind: kind)
        try store.addGroup(group)
        changed()
        return group
    }

    /// Accepting an invitation adds its group. Nothing changes when this phone is already in it.
    /// Connecting it is the next step.
    @discardableResult
    public func join(_ invite: Invite) async throws -> TravelGroup {
        let invited = TravelGroup(id: invite.family.id, name: invite.family.name, kind: invite.kind)
        try store.addGroup(invited)
        // One client for the whole app: an invitation never changes the one already in use.
        if let id = invite.iosClientId, (try store.meta(Connection.clientIdKey) ?? "").isEmpty {
            await connection(invited.id).setClientId(id)
        }
        changed()
        return try store.group(invited.id) ?? invited
    }

    public func leave(_ group: String, removeTrips: Bool) async -> Bool {
        let left = await connection(group).leaveGroup(removeTrips: removeTrips)
        if left { _ = lock.withLock { connections.removeValue(forKey: group) } }
        return left
    }
}

/// Lets one synchronisation of all the groups happen at a time.
private actor Turn {
    private var busy = false
    private var waiters: [CheckedContinuation<Void, Never>] = []

    func take() async {
        if !busy {
            busy = true
            return
        }
        await withCheckedContinuation { waiters.append($0) }
    }

    func give() {
        if waiters.isEmpty { busy = false } else { waiters.removeFirst().resume() }
    }
}

import BackgroundTasks
import CarlosCore
import CarlosStore
import Foundation
import Network
import Security
import UIKit

/// Keys that stay on this iPhone: they are not in backups and do not move to another phone.
struct KeychainSecrets: SecretStore {
    private func query(_ name: String) -> [CFString: Any] {
        [
            kSecClass: kSecClassGenericPassword, kSecAttrService: "com.cortins.carlostravels",
            kSecAttrAccount: name,
        ]
    }

    func read(_ name: String) -> String? {
        var request = query(name)
        request[kSecReturnData] = true
        request[kSecMatchLimit] = kSecMatchLimitOne
        var result: CFTypeRef?
        guard SecItemCopyMatching(request as CFDictionary, &result) == errSecSuccess, let data = result as? Data
        else { return nil }
        return String(data: data, encoding: .utf8)
    }

    func write(_ name: String, _ value: String?) -> Bool {
        let removed = SecItemDelete(query(name) as CFDictionary)
        guard let value else { return removed == errSecSuccess || removed == errSecItemNotFound }
        var item = query(name)
        item[kSecValueData] = Data(value.utf8)
        // Readable by a background refresh while the phone is locked.
        item[kSecAttrAccessible] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(item as CFDictionary, nil) == errSecSuccess
    }
}

final class PathNetwork: NetworkStatus, @unchecked Sendable {
    private let monitor = NWPathMonitor()
    private let lock = NSLock()
    // Until the system says otherwise: try to connect, and hold the originals.
    private var current = (online: true, unmetered: false)
    private var listener: (@Sendable (Bool) -> Void)?

    var online: Bool { lock.withLock { current.online } }
    var unmetered: Bool { lock.withLock { current.unmetered } }

    /// `changed` is called on every change; its argument is true when the network has returned or
    /// stopped being paid by volume.
    func start(_ changed: @escaping @Sendable (Bool) -> Void) {
        lock.withLock { listener = changed }
        monitor.pathUpdateHandler = { [weak self] path in
            self?.update(
                online: path.status == .satisfied,
                unmetered: path.status == .satisfied && !path.isExpensive && !path.isConstrained)
        }
        monitor.start(queue: .global(qos: .utility))
    }

    private func update(online: Bool, unmetered: Bool) {
        let (listener, improved) = lock.withLock {
            let improved = (online && !current.online) || (unmetered && !current.unmetered)
            let changed = online != current.online || unmetered != current.unmetered
            current = (online, unmetered)
            return (changed ? self.listener : nil, improved)
        }
        listener?(improved)
    }
}

/// A few seconds after the last change while the app is open, and a request to iOS to wake the
/// app later. iOS decides when, or whether, that happens.
final class BackgroundSync: SyncScheduler, @unchecked Sendable {
    static let identifier = "com.cortins.carlostravels.sync"
    private let lock = NSLock()
    private var waiting: Task<Void, Never>?
    private var action: (@Sendable () async -> Void)?

    func onChange(_ action: @escaping @Sendable () async -> Void) {
        lock.withLock { self.action = action }
    }

    func changed() {
        lock.withLock {
            waiting?.cancel()
            let action = action
            waiting = Task {
                guard (try? await Task.sleep(for: .seconds(4))) != nil else { return }
                // Detached from the wait: a newer change must not cancel a run in course.
                Task { await action?() }
            }
        }
        Self.ask(after: 15 * 60)
    }

    func originalsWaiting() { Self.ask(after: 60 * 60) }
    func start() { Self.ask(after: 4 * 60 * 60) }

    func stop() {
        lock.withLock { waiting?.cancel() }
        BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.identifier)
    }

    static func ask(after seconds: TimeInterval) {
        let request = BGAppRefreshTaskRequest(identifier: identifier)
        request.earliestBeginDate = Date(timeIntervalSinceNow: seconds)
        // Fails when background refresh is off in Settings: syncing on open still works.
        try? BGTaskScheduler.shared.submit(request)
    }
}

/// The short time iOS gives to finish what was going on when the app is left.
@MainActor
final class BackgroundHold {
    private var identifier = UIBackgroundTaskIdentifier.invalid
    private var work: Task<Void, Never>?

    func run(_ operation: @escaping @Sendable () async -> Void) {
        guard identifier == .invalid else { return }
        identifier = UIApplication.shared.beginBackgroundTask(withName: "sync") { [weak self] in
            MainActor.assumeIsolated { self?.end() }
        }
        work = Task {
            await operation()
            self.end()
        }
    }

    private func end() {
        work?.cancel()
        work = nil
        guard identifier != .invalid else { return }
        UIApplication.shared.endBackgroundTask(identifier)
        identifier = .invalid
    }
}

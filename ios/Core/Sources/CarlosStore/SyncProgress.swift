import Foundation

/// What travels, in the words of the screen.
public enum SyncLoad: Int, Sendable, CaseIterable {
    case changes, photos, originals
}

/// One thing still to travel. `bytes` is zero when its size is not known, as with downloads.
public struct SyncItem: Sendable, Hashable {
    public var up: Bool
    public var load: SyncLoad
    public var key: String
    public var bytes: Int64

    public init(up: Bool, load: SyncLoad, key: String, bytes: Int64 = 0) {
        self.up = up
        self.load = load
        self.key = key
        self.bytes = bytes
    }
}

public struct SyncAmount: Sendable, Equatable {
    public var done: Int
    public var total: Int
    public var doneBytes: Int64
    public var bytes: Int64

    public init(_ done: Int = 0, _ total: Int = 0, _ doneBytes: Int64 = 0, _ bytes: Int64 = 0) {
        self.done = done
        self.total = total
        self.doneBytes = doneBytes
        self.bytes = bytes
    }

    public var left: Int { total - done }
    public var leftBytes: Int64 { bytes - doneBytes }

    public static func + (a: SyncAmount, b: SyncAmount) -> SyncAmount {
        SyncAmount(a.done + b.done, a.total + b.total, a.doneBytes + b.doneBytes, a.bytes + b.bytes)
    }
}

/// While `running` it describes this run; otherwise, what is left for the next one.
public struct SyncProgress: Sendable, Equatable {
    public var running: Bool
    public var up: [SyncLoad: SyncAmount]
    public var down: [SyncLoad: SyncAmount]
    /// How full the bars are. They never go back during a run; nil when there is nothing to measure.
    public var upFraction: Double?
    public var downFraction: Double?

    public init(running: Bool = false, up: [SyncLoad: SyncAmount] = [:], down: [SyncLoad: SyncAmount] = [:],
                upFraction: Double? = nil, downFraction: Double? = nil) {
        self.running = running
        self.up = up
        self.down = down
        self.upFraction = upFraction
        self.downFraction = downFraction
    }

    public func up(_ load: SyncLoad) -> SyncAmount { up[load] ?? SyncAmount() }
    public func down(_ load: SyncLoad) -> SyncAmount { down[load] ?? SyncAmount() }

    var upLeft: Int { up(.changes).left + up(.photos).left }
    var originalsLeft: Int { up(.originals).left }
    var downLeft: Int { down.values.reduce(0) { $0 + $1.left } }
    public var somethingLeft: Bool { upLeft + originalsLeft + downLeft > 0 }
    /// Only things of others are still moving.
    public var onlyDown: Bool { upLeft + originalsLeft == 0 && downLeft > 0 }
}

/// Counts a run. Things found while it goes are added to the totals, which never shrink, and news
/// are passed on at most every `interval` milliseconds, however many photos there are.
public final class SyncTracker: @unchecked Sendable {
    static let interval: Int64 = 250

    private struct Key: Hashable {
        let up: Bool
        let load: SyncLoad
        let key: String
    }

    private struct Entry {
        let bytes: Int64
        var sent: Int64 = 0
        var done = false
    }

    private let lock = NSLock()
    private let publish: @Sendable (SyncProgress) -> Void
    private let running: Bool
    private let now: @Sendable () -> Int64
    private var entries: [Key: Entry] = [:]
    private var published: Int64 = 0
    private var upFraction: Double?
    private var downFraction: Double?

    public init(
        publish: @escaping @Sendable (SyncProgress) -> Void = { _ in }, running: Bool = true,
        now: @escaping @Sendable () -> Int64 = { Int64(DispatchTime.now().uptimeNanoseconds / 1_000_000) }
    ) {
        self.publish = publish
        self.running = running
        self.now = now
        publish(SyncProgress(running: running))
    }

    public func include(_ items: [SyncItem]) {
        lock.withLock {
            var added = false
            for item in items {
                let key = Key(up: item.up, load: item.load, key: item.key)
                if entries[key] == nil {
                    entries[key] = Entry(bytes: item.bytes)
                    added = true
                }
            }
            if added { emit(true) }
        }
    }

    /// The mailbox has confirmed this much of a file going up, counted from its start.
    public func sent(_ load: SyncLoad, _ key: String, offset: Int64) {
        lock.withLock {
            let id = Key(up: true, load: load, key: key)
            guard var entry = entries[id] else { return }
            let value = min(max(offset, 0), entry.bytes)
            if value <= entry.sent { return }
            // Where a resumed file starts from is worth telling at once.
            let first = entry.sent == 0
            entry.sent = value
            entries[id] = entry
            emit(first)
        }
    }

    public func done(up: Bool, _ load: SyncLoad, _ key: String) {
        lock.withLock {
            let id = Key(up: up, load: load, key: key)
            guard var entry = entries[id], !entry.done else { return }
            entry.done = true
            entry.sent = entry.bytes
            entries[id] = entry
            emit(entries.values.allSatisfy(\.done))
        }
    }

    public func snapshot() -> SyncProgress { lock.withLock { measure() } }

    private func measure() -> SyncProgress {
        func amounts(_ up: Bool) -> [SyncLoad: SyncAmount] {
            var result: [SyncLoad: SyncAmount] = [:]
            for (key, entry) in entries where key.up == up {
                result[key.load, default: SyncAmount()] = result[key.load, default: SyncAmount()]
                    + SyncAmount(entry.done ? 1 : 0, 1, entry.sent, entry.bytes)
            }
            return result
        }
        let up = amounts(true)
        let down = amounts(false)
        upFraction = fraction(Array(up.values), upFraction)
        downFraction = fraction(Array(down.values), downFraction)
        return SyncProgress(running: running, up: up, down: down, upFraction: upFraction, downFraction: downFraction)
    }

    /// By size when every size is known, by number otherwise.
    private func fraction(_ amounts: [SyncAmount], _ before: Double?) -> Double? {
        let all = amounts.reduce(SyncAmount(), +)
        if all.total == 0 { return before }
        let bySize = all.bytes > 0 && !entries.contains { $0.key.load != .changes && $0.key.up && $0.value.bytes == 0 }
        let value = bySize && amounts.contains { $0.bytes > 0 }
            ? Double(all.doneBytes) / Double(all.bytes)
            : Double(all.done) / Double(all.total)
        return max(value, before ?? 0)
    }

    private func emit(_ force: Bool) {
        let time = now()
        if !force && time - published < Self.interval { return }
        published = time
        publish(measure())
    }

    /// What is waiting while nothing runs.
    public static func waiting(_ items: [SyncItem]) -> SyncProgress {
        let tracker = SyncTracker(running: false)
        tracker.include(items)
        var progress = tracker.snapshot()
        progress.upFraction = nil
        progress.downFraction = nil
        return progress
    }
}

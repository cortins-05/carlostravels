import CarlosCore

/// Whether the person may switch the wifi off, which is what the progress screen is for. The
/// same answers, words and order of precedence as on Android.
public enum SyncAnswer: Sendable, Equatable {
    case keepWifi, keep, done, later, waitingWifi, checking, never
}

private func originalsHeld(_ state: ConnectionState) -> Bool { state.wifiOnly && state.metered }

private func photos(_ count: Int) -> String { count == 1 ? "1 foto" : "\(count) fotos" }
private func originals(_ count: Int) -> String { count == 1 ? "1 original" : "\(count) originales" }
private func changes(_ count: Int) -> String { count == 1 ? "1 cambio" : "\(count) cambios" }

public func pendingWords(_ count: Int) -> String { count == 1 ? "1 cosa por subir" : "\(count) cosas por subir" }

/// "Ya puedes desconectar" needs everything confirmed and nothing known to be coming.
public func syncAnswer(_ state: ConnectionState, _ progress: SyncProgress) -> SyncAnswer {
    let up = progress.upLeft
    let left = progress.originalsLeft
    let down = progress.downLeft
    let nothing = up == 0 && left == 0 && down == 0 && state.pending == 0
    if nothing && progress.running { return .checking }
    if nothing && state.lastSync == nil { return .never }
    // Changes dated ahead are waiting on the other side.
    if nothing && state.problem != .clock { return .done }
    if !state.online { return .later }
    if up == 0 && down == 0 && left > 0 && originalsHeld(state) { return .waitingWifi }
    if !progress.running && state.problem != nil { return .later }
    return state.metered ? .keep : .keepWifi
}

/// "36 fotos (180 MB)": what is moving, leaving out originals that wait for wifi.
private func missing(_ state: ConnectionState, _ progress: SyncProgress, _ size: (Int64) -> String) -> String {
    let moving = originalsHeld(state) ? SyncAmount() : progress.up(.originals)
    let pictures = progress.up(.photos).left + progress.down(.photos).left
    let what =
        if pictures > 0 { photos(pictures) }
        else if moving.left > 0 { originals(moving.left) }
        else { changes(max(progress.up(.changes).left, state.pending, 1)) }
    let bytes = progress.up(.photos).leftBytes + moving.leftBytes
    return bytes > 0 ? "\(what) (\(size(bytes)))" : what
}

public func syncAnswerText(_ state: ConnectionState, _ progress: SyncProgress, size: (Int64) -> String) -> String {
    switch syncAnswer(state, progress) {
    case .keepWifi: return "No apagues el wifi todavía: faltan \(missing(state, progress, size))."
    case .keep: return "No desconectes todavía: faltan \(missing(state, progress, size))."
    case .done: return "Ya puedes desconectar. Todo está subido."
    case .later:
        let left = progress.originalsLeft
        let only = left > 0 && progress.upLeft == 0 && progress.downLeft == 0
        return "Puedes desconectar: lo que falta seguirá cuando vuelva la red."
            + (only ? " Quedan \(originals(left))." : "")
    case .waitingWifi: return "Esperando wifi para \(originals(progress.originalsLeft))."
    case .checking: return "Mirando si hay novedades…"
    case .never: return "Todavía no se ha sincronizado."
    }
}

/// The few words of the small notice; nil while nothing moves or waits.
public func syncNoticeText(_ state: ConnectionState, _ progress: SyncProgress) -> String? {
    if state.kind == .local { return nil }
    let held = originalsHeld(state)
    let up = progress.up.filter { !(held && $0.key == .originals) }.values.reduce(SyncAmount(), +)
    let down = progress.down.values.reduce(SyncAmount(), +)
    if progress.running {
        if up.left > 0 { return "Subiendo \(up.done) de \(up.total)" }
        if down.left > 0 { return "Bajando \(down.done) de \(down.total)" }
        return nil
    }
    if state.pending > 0 && !state.online { return "Sin conexión · \(pendingWords(state.pending))" }
    if held && progress.upLeft == 0 && progress.originalsLeft > 0 {
        return "Esperando wifi para \(originals(progress.originalsLeft))."
    }
    if state.pending > 0 { return pendingWords(state.pending) }
    if down.left > 0 { return "Por bajar: \(photos(down.left))" }
    return nil
}

// MARK: Several groups

/// From the answer that least allows switching the wifi off to the one that does.
private let urgency: [SyncAnswer] = [.keepWifi, .keep, .checking, .later, .waitingWifi, .never, .done]

private func shared(_ groups: [GroupStatus]) -> [GroupStatus] { groups.filter { $0.state.kind != .local } }

/// The group that says whether the wifi may go: the worst off of those that share. "Ya puedes
/// desconectar" is only said when that one is done, so all are. Nil when none shares.
public func behind(_ groups: [GroupStatus]) -> GroupStatus? {
    func rank(_ status: GroupStatus) -> Int {
        urgency.firstIndex(of: syncAnswer(status.state, status.progress)) ?? 0
    }
    return shared(groups).min { rank($0) < rank($1) }
}

/// What is moving in every shared group, for the drawing and the bars.
public func totalProgress(_ groups: [GroupStatus]) -> SyncProgress {
    let all = shared(groups).map(\.progress)
    func sum(_ parts: [[SyncLoad: SyncAmount]]) -> [SyncLoad: SyncAmount] {
        parts.reduce(into: [:]) { result, part in
            for (load, amount) in part { result[load] = (result[load] ?? SyncAmount()) + amount }
        }
    }
    // Never more than what the least advanced one says.
    return SyncProgress(
        running: all.contains(where: \.running), up: sum(all.map(\.up)), down: sum(all.map(\.down)),
        upFraction: all.compactMap(\.upFraction).min(), downFraction: all.compactMap(\.downFraction).min())
}

/// With several groups that share, what is said names the one it is about.
public func named(_ status: GroupStatus, among groups: [GroupStatus], _ text: String) -> String {
    shared(groups).count > 1 ? "«\(status.group.name)»: \(text)" : text
}

/// The small notice for the whole phone: the first group that has something to say.
public func phoneNoticeText(_ groups: [GroupStatus]) -> String? {
    for status in shared(groups) {
        if let text = syncNoticeText(status.state, status.progress) { return named(status, among: groups, text) }
    }
    return nil
}

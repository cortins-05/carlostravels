import CarlosCore
import CarlosStore
import Foundation
import Testing

private final class Box: @unchecked Sendable {
    var seen: [SyncProgress] = []
    var time: Int64 = 0
}

/// The cases of Android's SyncTrackerTest and SyncScreenTest.
@Suite struct SyncProgressTests {
    private func photo(_ n: Int) -> SyncItem { SyncItem(up: true, load: .photos, key: "p\(n)", bytes: 100) }

    private func tracker(_ box: Box, step: Int64) -> SyncTracker {
        SyncTracker(publish: { box.seen.append($0) }, now: {
            defer { box.time += step }
            return box.time
        })
    }

    @Test func totalsOnlyGrowAndTheBarNeverGoesBack() {
        let box = Box()
        let tracker = tracker(box, step: 1000)
        tracker.include([photo(1), photo(2)])
        tracker.done(up: true, .photos, "p1")
        tracker.include([photo(1), photo(2), photo(3), photo(4)])
        tracker.done(up: true, .photos, "p1")
        let now = tracker.snapshot()
        #expect(now.up(.photos).done == 1 && now.up(.photos).total == 4 && now.upFraction == 0.5)
        #expect(box.seen.map { $0.up(.photos).total } == box.seen.map { $0.up(.photos).total }.sorted())
        #expect(box.seen.compactMap(\.upFraction) == box.seen.compactMap(\.upFraction).sorted())
    }

    @Test func hundredsOfPhotosAreToldAFewTimes() {
        let box = Box()
        let tracker = tracker(box, step: 0)
        tracker.include((1...600).map(photo))
        for n in 1...600 {
            box.time += 1
            tracker.done(up: true, .photos, "p\(n)")
        }
        #expect(box.seen.count < 8 && box.seen.last?.up(.photos).done == 600)
    }

    @Test func aResumedFileStartsWhereTheMailboxHadItAndUnknownSizesAreNotInvented() {
        let box = Box()
        let tracker = tracker(box, step: 0)
        tracker.include([
            SyncItem(up: true, load: .originals, key: "o", bytes: 1000), SyncItem(up: false, load: .photos, key: "d"),
        ])
        tracker.sent(.originals, "o", offset: 800)
        let last = box.seen.last
        #expect(last?.up(.originals).doneBytes == 800 && last?.upFraction == 0.8)
        #expect(last?.down(.photos).bytes == 0 && last?.downFraction == 0)
        #expect(SyncTracker.waiting([]).upFraction == nil)
    }

    @Test func eachSituationHasItsAnswer() {
        func shared(_ pending: Int = 0, online: Bool = true, metered: Bool = false,
                    problem: Problem? = nil) -> ConnectionState {
            var state = ConnectionState()
            state.kind = .server
            state.lastSync = 1
            state.pending = pending
            state.online = online
            state.metered = metered
            state.problem = problem
            return state
        }
        func says(_ text: String, _ state: ConnectionState, _ progress: SyncProgress, _ small: String?) {
            #expect(syncAnswerText(state, progress) { "\($0 / 1_000_000) MB" } == text)
            #expect(syncNoticeText(state, progress) == small)
        }
        let uploading = SyncProgress(
            running: true,
            up: [.changes: SyncAmount(3, 3), .photos: SyncAmount(12, 48, 60_000_000, 240_000_000)],
            down: [.photos: SyncAmount(1, 4)])
        let originals = SyncProgress(up: [.originals: SyncAmount(0, 20, 0, 90_000_000)])
        says("Ya puedes desconectar. Todo está subido.", shared(), SyncProgress(), nil)
        says("No apagues el wifi todavía: faltan 39 fotos (180 MB).", shared(36), uploading, "Subiendo 15 de 51")
        says("Esperando wifi para 20 originales.", shared(20, metered: true), originals,
             "Esperando wifi para 20 originales.")
        says("Puedes desconectar: lo que falta seguirá cuando vuelva la red. Quedan 20 originales.",
             shared(20, online: false), originals, "Sin conexión · 20 cosas por subir")
        says("Puedes desconectar: lo que falta seguirá cuando vuelva la red.", shared(4, problem: .unreachable),
             SyncProgress(up: [.changes: SyncAmount(0, 4)]), "4 cosas por subir")
        says("Mirando si hay novedades…", shared(), SyncProgress(running: true), nil)
        // A known download still to come is not "all done".
        let coming = SyncProgress(down: [.photos: SyncAmount(0, 2)])
        #expect(syncAnswer(shared(), coming) != .done)
        #expect(syncNoticeText(shared(), coming) == "Por bajar: 2 fotos")
    }
}

import CarlosCore
import CarlosStore
import Foundation
import Observation
import PhotosUI
import SwiftUI

enum TripTab: String, CaseIterable {
    case diario, mapa, gastos, recuerdo
}

/// What a link that has just arrived asks the person.
enum InvitationPrompt: Equatable {
    case confirm(Invite)
    case joined(TravelGroup)
    /// Joined a group that shares through Drive: its account is still needed.
    case driveSignIn(TravelGroup)
    case rejected(String)
}

/// A photo just added whose own date, `said`, is outside the trip: someone has to say the day.
struct DayQuestion: Identifiable, Equatable {
    let id: String
    let tripId: String
    let said: String
}

/// The place photos are being added to; they share its day and, without their own, its spot.
struct PhotoPlace {
    let id: String
    let day: String
    let lat: Double
    let lng: Double
}

/// A shot taken inside a form that is not saved yet; the photo library already has it.
struct FormShot: Identifiable {
    let id = UUID()
    let data: Data
    let ext: String
}

struct ArrivedDay: Equatable {
    var tripId: String
    var day: String
}

@MainActor
@Observable
final class AppModel {
    private(set) var dayQuestions: [DayQuestion] = []
    /// The day where photos have just arrived, for the diary to open on it.
    var arrivedDay: ArrivedDay?
    let store: Store
    let files: MediaFiles

    private(set) var profile: Profile?
    private(set) var trips: [CarlosCore.Record<Trip>] = []
    /// Every group of this iPhone, oldest first, with how its sharing is going.
    private(set) var groups: [GroupStatus] = []
    /// The group of each trip that has one.
    private(set) var tripGroups: [String: String] = [:]
    /// Trips that never had a group, which can still be put in one.
    private(set) var movableTrips: Set<String> = []
    /// Set at the end of the first use, to offer a group.
    var offersGroups = false
    private(set) var invitationPrompt: InvitationPrompt?
    /// State of the open trip.
    private(set) var tripState: TripState?
    private(set) var openTripId: String?
    /// Text shown while photos are being added.
    private(set) var importProgress: String?
    var tab: TripTab = .diario
    var path: [String] = []
    var showsError = false
    private(set) var errorMessage = ""

    /// What has already been animated; changing it redraws nothing.
    @ObservationIgnored var motion = MotionMemory()
    /// The ticket being read right now.
    var readingReceiptId: String?
    /// Who read each ticket and why not, to tell the person. Kept on this iPhone only.
    private(set) var readingNotes: [String: String] =
        UserDefaults.standard.dictionary(forKey: "readingNotes") as? [String: String] ?? [:]
    /// Changes each time a ticket is confirmed, to stamp it.
    private(set) var stamp: Int?

    @ObservationIgnored let exchangeRates = ExchangeRates(
        load: { UserDefaults.standard.string(forKey: "rate:" + $0) },
        store: { UserDefaults.standard.set($1, forKey: "rate:" + $0) })
    @ObservationIgnored private lazy var receiptQueue = ReceiptQueue(model: self)
    @ObservationIgnored private var importTask: Task<Void, Never>?
    @ObservationIgnored private let network = PathNetwork()
    @ObservationIgnored private let scheduler = BackgroundSync()
    @ObservationIgnored private let hold = BackgroundHold()
    @ObservationIgnored private var foreground = false
    @ObservationIgnored let sharing: Sharing
    @ObservationIgnored private let signals: AsyncStream<Void>

    init(store: Store, files: MediaFiles) {
        self.store = store
        self.files = files
        let (signals, continuation) = AsyncStream.makeStream(of: Void.self, bufferingPolicy: .bufferingNewest(1))
        self.signals = signals
        sharing = Sharing(
            store: store, files: files, secrets: KeychainSecrets(), http: URLSessionHTTP(), network: network,
            scheduler: scheduler, changed: { continuation.yield() })
        reload()
        startSharing()
    }

    private func startSharing() {
        let sharing = sharing
        scheduler.onChange { await sharing.sync() }
        network.start { [weak self] better in
            Task { @MainActor [weak self] in
                await sharing.refresh()
                if better, self?.foreground == true { await sharing.sync() }
            }
        }
        let signals = signals
        Task { [weak self] in
            for await _ in signals {
                let groups = await sharing.status()
                self?.apply(groups)
            }
        }
        Task { await sharing.refresh() }
    }

    private func apply(_ value: [GroupStatus]) {
        let running = Set(groups.filter(\.state.syncing).map(\.id))
        let finished = value.contains { running.contains($0.id) && !$0.state.syncing }
        groups = value
        // What arrived from other phones shows up.
        if finished {
            reload()
            receiptQueue.wake()
        }
    }

    /// Every group, or only one.
    func syncNow(group: String? = nil) {
        let sharing = sharing
        Task {
            if let group {
                await sharing.connection(group).sync()
            } else {
                await sharing.sync()
            }
        }
    }

    /// Called by iOS when it wakes the app by itself.
    func backgroundSync() async {
        BackgroundSync.ask(after: 4 * 60 * 60)
        await sharing.sync()
    }

    static func make() -> AppModel? {
        do {
            #if DEBUG
            if ProcessInfo.processInfo.arguments.contains("-sampleData") {
                let model = try SampleData.model()
                model.motion.enabled = !ProcessInfo.processInfo.arguments.contains("-noAnimations")
                return model
            }
            #endif
            let root = try FileManager.default.url(
                for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
            let files = MediaFiles(root: root)
            try files.prepare()
            files.cleanUpPartial()
            let store = try Store(path: root.appendingPathComponent("carlos.sqlite").path)
            return AppModel(store: store, files: files)
        } catch {
            return nil
        }
    }

    func report(_ message: String) {
        errorMessage = message
        showsError = true
    }

    func reload() {
        do {
            profile = try store.profile()
            trips = try store.trips()
            // What the connections say arrives apart; the groups themselves show at once.
            groups = try store.groups().map { group in
                var status = groups.first { $0.id == group.id } ?? GroupStatus(group: group)
                status.group = group
                return status
            }
            tripGroups = try store.tripGroups()
            movableTrips = try store.movableTrips()
            tripState = try openTripId.flatMap { try store.tripState($0) }
        } catch {
            report("No se han podido leer los datos.")
        }
    }

    func stampDone() {
        stamp = (stamp ?? 0) + 1
    }

    func clearStamp() {
        stamp = nil
    }

    func open(_ tripId: String?) {
        if tripId != openTripId { motion.startVisit() }
        openTripId = tripId
        reload()
    }

    /// Writes the changes in one transaction. False when nothing was saved.
    @discardableResult
    func save(newTrip: (id: String, group: String)? = nil, _ changes: () throws -> [Change]) -> Bool {
        do {
            try store.write(try changes(), newTrip: newTrip)
        } catch {
            report("No se ha podido guardar. Comprueba que queda espacio libre.")
            return false
        }
        let before = tripState
        reload()
        if let before, let after = tripState, before.trip.id == after.trip.id {
            motion.added(before: MotionMemory.entryIds(before), after: MotionMemory.entryIds(after))
        }
        receiptQueue.wake()
        let sharing = sharing
        Task { await sharing.localChanged() }
        return true
    }

    @discardableResult
    func delete(_ entity: String, tripId: String, id: String) -> Bool {
        save { [.delete(entity, tripId: tripId, id: id)] }
    }

    func saveProfile(_ profile: Profile) {
        do {
            try store.saveProfile(profile)
        } catch {
            report("No se ha podido guardar tu nombre.")
        }
        reload()
    }

    func setForeground(_ active: Bool) {
        receiptQueue.setActive(active)
        let left = foreground && !active
        foreground = active
        if active {
            syncNow()
        } else if left && groups.contains(where: { $0.state.kind != .local }) {
            let sharing = sharing
            hold.run { await sharing.sync() }
        }
    }

    // MARK: Groups

    func status(_ group: String) -> GroupStatus? { groups.first { $0.id == group } }

    func status(ofTrip trip: String?) -> GroupStatus? { trip.flatMap { tripGroups[$0] }.flatMap(status) }

    func connection(_ group: String) -> Connection { sharing.connection(group) }

    /// The new group, or nil when the name is not valid or it could not be saved.
    func createGroup(name: String, kind: GroupKind) -> TravelGroup? {
        do {
            let group = try sharing.create(name: name, kind: kind)
            reload()
            return group
        } catch {
            report("No se ha podido guardar el grupo.")
            return nil
        }
    }

    func rename(_ group: TravelGroup) {
        do {
            try store.renameGroup(group)
        } catch {
            report("No se ha podido guardar el grupo.")
        }
        reload()
        refreshSharing()
    }

    /// False when nothing was done: its trips were to be removed and not all is uploaded.
    func leave(_ group: String, removeTrips: Bool) async -> Bool {
        let left = await sharing.leave(group, removeTrips: removeTrips)
        reload()
        if !left {
            report("Todavía queda algo por subir: no se ha quitado nada.")
        } else if openTripId != nil && tripState == nil {
            path = []
        }
        return left
    }

    /// Puts a trip that never had a group into one.
    func move(trip: String, to group: String) {
        do {
            try store.move(trip: trip, to: group)
        } catch {
            report("No se ha podido pasar el viaje al grupo.")
        }
        reload()
        let sharing = sharing
        Task { await sharing.localChanged() }
        syncNow(group: group)
    }

    private func refreshSharing() {
        let sharing = sharing
        Task { await sharing.refresh() }
    }

    /// Every way in (scanned, opened or pasted) ends here. Nothing changes without confirming.
    func receive(link: String) {
        do {
            invitationPrompt = .confirm(try Invitation.read(link))
        } catch {
            invitationPrompt = .rejected(Self.message(for: error))
        }
    }

    func dismissInvitation() {
        invitationPrompt = nil
    }

    /// Accepting adds a group: it never replaces one nor moves a trip.
    func join(_ invite: Invite) async {
        do {
            let group = try await sharing.join(invite)
            reload()
            invitationPrompt = invite.drive && status(group.id)?.state.kind != .drive
                ? .driveSignIn(group) : .joined(group)
        } catch {
            invitationPrompt = nil
            report("No se ha podido guardar el grupo.")
        }
    }

    /// Only after the person has seen the server's name and agreed.
    func joinServer(_ invite: Invite) async -> Problem? {
        guard let server = invite.server else { return nil }
        let target = connection(invite.family.id)
        do {
            let joined = try await target.connectServer(
                server.url, code: server.code, invited: invite.family, kind: invite.kind)
            reload()
            syncNow(group: joined.id)
            invitationPrompt = status(joined.id).map { InvitationPrompt.joined($0.group) }
            return nil
        } catch {
            return await target.problem(of: error)
        }
    }

    private static func message(for error: any Error) -> String {
        switch error as? InvitationError {
        case .version: "Esta invitación es de otra versión de Carlos Travels. Actualiza la app y vuelve a intentarlo."
        case .name, .familyId, .duplicate, .encoding, .server, .code:
            "La invitación está mal formada. Pide que te la envíen otra vez."
        case .notInvitation, nil: "Esto no es una invitación de Carlos Travels."
        }
    }

    // MARK: Photos

    /// Runs here, not in the sheet, so that closing the sheet does not cancel it.
    func addPhotos(_ items: [PhotosPickerItem], tripId: String, day: String, place: PhotoPlace? = nil) {
        guard !items.isEmpty, let author = tripState?.myMemberId else { return }
        let previous = importTask
        importTask = Task {
            await previous?.value
            var failed = 0
            var questions: [DayQuestion] = []
            var first: String?
            for (index, item) in items.enumerated() {
                importProgress = "Añadiendo foto \(index + 1) de \(items.count)"
                do {
                    guard let picked = try await item.loadTransferable(type: PickedFile.self) else {
                        failed += 1
                        continue
                    }
                    let files = self.files
                    let imported = try await PhotoImporter.importPhoto(picked, files: files)
                    let recorded = record(
                        imported, tripId: tripId, authorId: author, day: day, place: place,
                        keepOriginalOnFailure: false)
                    if let recorded {
                        // The diary opens where the first one landed.
                        if first == nil {
                            first = recorded.day
                            arrivedDay = ArrivedDay(tripId: tripId, day: recorded.day)
                        }
                        if let said = recorded.said { questions.append(.init(id: recorded.id, tripId: tripId, said: said)) }
                    } else {
                        failed += 1
                    }
                } catch {
                    failed += 1
                }
            }
            importProgress = nil
            dayQuestions += questions
            if failed > 0 {
                report("No se han podido añadir \(failed) fotos. Comprueba que queda espacio libre y vuelve a elegirlas.")
            }
        }
    }

    /// The shots of a place's form, once the place is stored.
    func addFormShots(_ shots: [FormShot], tripId: String, place: PhotoPlace) {
        guard !shots.isEmpty, let author = tripState?.myMemberId else { return }
        let previous = importTask
        importTask = Task {
            await previous?.value
            var failed = 0
            for shot in shots {
                importProgress = "Guardando la foto"
                do {
                    let files = self.files
                    let picked = try await PhotoImporter.stage(shot.data, ext: shot.ext, files: files)
                    let imported = try await PhotoImporter.importPhoto(picked, files: files)
                    if record(imported, tripId: tripId, authorId: author, day: place.day, place: place,
                              keepOriginalOnFailure: false) == nil {
                        failed += 1
                    }
                } catch {
                    failed += 1
                }
            }
            importProgress = nil
            if failed > 0 {
                report("No se han podido añadir \(failed) fotos al lugar. Las tienes en tu fototeca.")
            }
        }
    }

    func dismissDayQuestions(tripId: String) {
        dayQuestions.removeAll { $0.tripId == tripId }
    }

    /// Each photo goes to its day in `days`, keeping its time of day.
    func answerDayQuestions(tripId: String, days: [String: String]) {
        dayQuestions.removeAll { days[$0.id] != nil }
        guard let state = try? store.tripState(tripId) else { return }
        let changes: [(String, Photo)] = state.photos.compactMap { record in
            guard let day = days[record.id], day != record.value.day else { return nil }
            var photo = record.value
            photo.move(to: day)
            return (record.id, photo)
        }
        if changes.isEmpty { return }
        save { try changes.map { try .put(EntityType.photo, tripId: tripId, id: $0.0, $0.1) } }
        if let day = days.values.first { arrivedDay = ArrivedDay(tripId: tripId, day: day) }
    }

    /// A shot of the in-app camera: the photo library gets the same bytes. The photo is saved
    /// before anything that can take long, and the position is added when it is known.
    func addCameraShot(
        _ data: Data, ext: String, position: Task<(lat: Double, lng: Double)?, Never>, tripId: String, day: String
    ) {
        guard let author = tripState?.myMemberId else { return }
        Task {
            importProgress = "Guardando la foto"
            var saved: (id: String, photo: ImportedPhoto)?
            var orphan: ImportedPhoto?
            do {
                let files = self.files
                let picked = try await PhotoImporter.stage(data, ext: ext, files: files)
                let imported = try await PhotoImporter.importPhoto(picked, files: files)
                // Until the library has its copy, ours is the only one: it is never removed.
                if let recorded = record(
                    imported, tripId: tripId, authorId: author, day: day, place: nil, keepOriginalOnFailure: true) {
                    saved = (recorded.id, imported)
                } else {
                    // Nothing refers to this original; the shot itself is still in memory.
                    orphan = imported
                }
            } catch {}
            importProgress = nil
            guard let saved else {
                let inLibrary = await PhotoLibrary.save(data: data)
                if inLibrary, let orphan {
                    files.discardFailedImport(mediaId: orphan.mediaId, originalExtension: orphan.original.ext)
                }
                report(inLibrary
                    ? "No se ha podido guardar la foto en el viaje, pero está en tu fototeca. Libera espacio y añádela desde ahí."
                    : "No se ha podido guardar la foto. Comprueba que queda espacio libre.")
                return
            }
            if await !PhotoLibrary.save(data: data) {
                report("La foto no se ha podido copiar a tu fototeca. Revisa el permiso en Ajustes.")
            }
            if saved.photo.lat == nil, let location = await position.value {
                addLocation(location, toPhoto: saved.id, tripId: tripId)
            }
        }
    }

    /// Unless the photo was deleted, or got a position, while the fix was on its way.
    private func addLocation(_ location: (lat: Double, lng: Double), toPhoto id: String, tripId: String) {
        guard let record = (try? store.tripState(tripId))?.photos.first(where: { $0.id == id }),
              record.value.lat == nil
        else { return }
        var photo = record.value
        photo.lat = location.lat
        photo.lng = location.lng
        save { [try .put(EntityType.photo, tripId: tripId, id: id, photo)] }
    }

    /// `said` is the photo's own date when it falls outside the trip.
    private func record(
        _ imported: ImportedPhoto, tripId: String, authorId: String, day: String, place: PhotoPlace?,
        keepOriginalOnFailure: Bool
    ) -> (id: String, day: String, said: String?)? {
        let now = Store.systemNow()
        let landing: PhotoDay.Landing
        var said: String?
        if let place {
            let takenAt = imported.takenAt ?? now
            landing = .init(
                day: place.day,
                takenAt: imported.day == place.day ? takenAt : CalendarDay.moving(takenAt, to: place.day),
                outsideTrip: false)
        } else {
            let trip = (try? store.tripState(tripId))?.trip.value
            landing = PhotoDay.of(
                photoDay: imported.day, takenAt: imported.takenAt, start: trip?.startDate ?? "",
                end: trip?.endDate ?? "", openDay: day, now: now)
            if landing.outsideTrip { said = imported.day }
        }
        let located = imported.lat != nil && imported.lng != nil
        let photo = Photo(
            mediaId: imported.mediaId, authorId: authorId, takenAt: landing.takenAt, day: landing.day,
            lat: located ? imported.lat : place?.lat, lng: located ? imported.lng : place?.lng,
            width: imported.width, height: imported.height, original: imported.original, placeId: place?.id)
        let id = newID()
        let saved = save { [try .put(EntityType.photo, tripId: tripId, id: id, photo)] }
        if !saved {
            files.discardFailedImport(
                mediaId: imported.mediaId,
                originalExtension: keepOriginalOnFailure ? nil : imported.original.ext)
        }
        return saved ? (id, landing.day, said) : nil
    }

    // MARK: Tickets

    func noteReading(_ receiptId: String, _ result: ReadResult) {
        guard let note = ReadingNote.after(result, before: readingNotes[receiptId]) else { return }
        readingNotes[receiptId] = note
        UserDefaults.standard.set(readingNotes, forKey: "readingNotes")
    }

    func readingNote(_ receiptId: String) -> (note: ReadingNote, doubtfulTotal: Bool)? {
        readingNotes[receiptId].flatMap(ReadingNote.decode)
    }

    func rereadTicket(tripId: String, receiptId: String) {
        receiptQueue.reread(tripId: tripId, receiptId: receiptId)
    }

    /// Creates a `receipt` from a picture; only the reduced version is kept.
    /// False when nothing was saved: the caller must keep the picture.
    func addTicket(_ source: PickedFile, tripId: String) async -> Bool {
        guard let author = tripState?.myMemberId else { return false }
        do {
            let files = self.files
            let image = try await PhotoImporter.importTicket(source, files: files)
            let now = Store.systemNow()
            let receipt = Receipt(
                mediaId: image, authorId: author, createdAt: now,
                day: CalendarDay(date: Date(), timeZone: .current).text)
            if !save({ [try .put(EntityType.receipt, tripId: tripId, id: newID(), receipt)] }) {
                files.discardFailedImport(mediaId: image, originalExtension: nil)
                return false
            }
            return true
        } catch {
            return false
        }
    }
}

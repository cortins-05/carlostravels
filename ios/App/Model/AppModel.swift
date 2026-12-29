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
    case confirm(Invite, JoinEffect)
    case joined(Family)
    /// Joined a family that shares through Drive: its account is still needed.
    case driveSignIn(Family)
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
    private(set) var family: Family?
    private(set) var invitationPrompt: InvitationPrompt?
    /// Where the trips are shared and how that is going.
    private(set) var sharing = ConnectionState()
    /// The run in course, or what is left for the next one.
    private(set) var progress = SyncProgress()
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
    @ObservationIgnored let connection: Connection

    init(store: Store, files: MediaFiles) {
        self.store = store
        self.files = files
        connection = Connection(
            store: store, files: files, secrets: KeychainSecrets(), http: URLSessionHTTP(), network: network,
            scheduler: scheduler)
        reload()
        startSharing()
    }

    private func startSharing() {
        let connection = connection
        scheduler.onChange { await connection.sync() }
        network.start { [weak self] better in
            Task { @MainActor [weak self] in
                await connection.refresh()
                if better, self?.foreground == true { await connection.sync() }
            }
        }
        let (runs, progressContinuation) = AsyncStream.makeStream(
            of: SyncProgress.self, bufferingPolicy: .bufferingNewest(1))
        Task { await connection.observeProgress { progressContinuation.yield($0) } }
        Task { [weak self] in
            for await value in runs { self?.progress = value }
        }
        let (states, continuation) = AsyncStream.makeStream(
            of: ConnectionState.self, bufferingPolicy: .bufferingNewest(1))
        Task { await connection.observe { continuation.yield($0) } }
        Task { [weak self] in
            for await state in states { self?.apply(state) }
        }
    }

    private func apply(_ state: ConnectionState) {
        let finished = sharing.syncing && !state.syncing
        sharing = state
        // What arrived from other phones shows up.
        if finished {
            reload()
            receiptQueue.wake()
        }
    }

    func syncNow() {
        Task { await connection.sync() }
    }

    /// Called by iOS when it wakes the app by itself.
    func backgroundSync() async {
        BackgroundSync.ask(after: 4 * 60 * 60)
        await connection.sync()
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
            family = try store.family()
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
    func save(_ changes: () throws -> [Change]) -> Bool {
        do {
            try store.write(try changes())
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
        Task { await connection.localChanged() }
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
        } else if left && sharing.kind != .local {
            let connection = connection
            hold.run { await connection.sync() }
        }
    }

    // MARK: Family

    /// Every way in (scanned, opened or pasted) ends here. Nothing changes without confirming.
    func receive(link: String) {
        do {
            let invite = try Invitation.read(link)
            invitationPrompt = .confirm(
                invite, JoinEffect.of(invite.family, current: family, hasTrips: !trips.isEmpty))
        } catch {
            invitationPrompt = .rejected(Self.message(for: error))
        }
    }

    func dismissInvitation() {
        invitationPrompt = nil
    }

    func join(_ invite: Invite) {
        let invited = invite.family
        if family?.id != invited.id { saveFamily(invited) }
        guard family?.id == invited.id else {
            invitationPrompt = nil
            return
        }
        guard invite.drive else {
            invitationPrompt = .joined(invited)
            return
        }
        if let id = invite.iosClientId { Task { await connection.setClientId(id) } }
        invitationPrompt = sharing.kind == .drive ? .joined(invited) : .driveSignIn(invited)
    }

    /// Only after the person has seen the server's name and agreed.
    func joinServer(_ invite: Invite) async -> Problem? {
        guard let server = invite.server else { return nil }
        do {
            let joined = try await connection.connectServer(server.url, code: server.code, invited: invite.family)
            reload()
            syncNow()
            invitationPrompt = .joined(joined)
            return nil
        } catch {
            return await connection.problem(of: error)
        }
    }

    func createFamily(name: String) {
        let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard family == nil, Invitation.isValidName(name) else { return }
        saveFamily(Family(id: newID(), name: name))
    }

    private func saveFamily(_ value: Family) {
        do {
            try store.saveFamily(value)
        } catch {
            report("No se ha podido guardar la familia.")
        }
        reload()
        Task { await connection.familyChanged() }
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

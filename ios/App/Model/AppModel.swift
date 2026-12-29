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
    case confirm(Family, JoinEffect)
    case joined(Family)
    case rejected(String)
}

@MainActor
@Observable
final class AppModel {
    let store: Store
    let files: MediaFiles

    private(set) var profile: Profile?
    private(set) var trips: [CarlosCore.Record<Trip>] = []
    private(set) var family: Family?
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
    /// Changes each time a ticket is confirmed, to stamp it.
    private(set) var stamp: Int?

    @ObservationIgnored private lazy var receiptQueue = ReceiptQueue(model: self)
    @ObservationIgnored private var importTask: Task<Void, Never>?

    init(store: Store, files: MediaFiles) {
        self.store = store
        self.files = files
        reload()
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
    }

    // MARK: Family

    /// Every way in (scanned, opened or pasted) ends here. Nothing changes without confirming.
    func receive(link: String) {
        do {
            let invited = try Invitation.parse(link)
            invitationPrompt = .confirm(invited, JoinEffect.of(invited, current: family, hasTrips: !trips.isEmpty))
        } catch {
            invitationPrompt = .rejected(Self.message(for: error))
        }
    }

    func dismissInvitation() {
        invitationPrompt = nil
    }

    func join(_ invited: Family) {
        if family?.id != invited.id { saveFamily(invited) }
        invitationPrompt = family?.id == invited.id ? .joined(invited) : nil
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
    }

    private static func message(for error: any Error) -> String {
        switch error as? InvitationError {
        case .version: "Esta invitación es de otra versión de Carlos Travels. Actualiza la app y vuelve a intentarlo."
        case .name, .familyId, .duplicate, .encoding:
            "La invitación está mal formada. Pide que te la envíen otra vez."
        case .notInvitation, nil: "Esto no es una invitación de Carlos Travels."
        }
    }

    // MARK: Photos

    /// Runs here, not in the sheet, so that closing the sheet does not cancel it.
    func addPhotos(_ items: [PhotosPickerItem], tripId: String) {
        guard !items.isEmpty, let author = tripState?.myMemberId else { return }
        let previous = importTask
        importTask = Task {
            await previous?.value
            var failed = 0
            for (index, item) in items.enumerated() {
                importProgress = "Añadiendo foto \(index + 1) de \(items.count)"
                do {
                    guard let picked = try await item.loadTransferable(type: PickedFile.self) else {
                        failed += 1
                        continue
                    }
                    let files = self.files
                    let imported = try await PhotoImporter.importPhoto(picked, files: files)
                    if record(imported, tripId: tripId, authorId: author, keepOriginalOnFailure: false) == nil {
                        failed += 1
                    }
                } catch {
                    failed += 1
                }
            }
            importProgress = nil
            if failed > 0 {
                report("No se han podido añadir \(failed) fotos. Comprueba que queda espacio libre y vuelve a elegirlas.")
            }
        }
    }

    /// A shot of the in-app camera: the photo library gets the same bytes. The photo is saved
    /// before anything that can take long, and the position is added when it is known.
    func addCameraShot(
        _ data: Data, ext: String, position: Task<(lat: Double, lng: Double)?, Never>, tripId: String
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
                if let id = record(imported, tripId: tripId, authorId: author, keepOriginalOnFailure: true) {
                    saved = (id, imported)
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

    private func record(
        _ imported: ImportedPhoto, tripId: String, authorId: String, keepOriginalOnFailure: Bool
    ) -> String? {
        let photo = Photo(
            mediaId: imported.mediaId, authorId: authorId, takenAt: imported.takenAt, day: imported.day,
            lat: imported.lat, lng: imported.lng, width: imported.width, height: imported.height,
            original: imported.original)
        let id = newID()
        let saved = save { [try .put(EntityType.photo, tripId: tripId, id: id, photo)] }
        if !saved {
            files.discardFailedImport(
                mediaId: imported.mediaId,
                originalExtension: keepOriginalOnFailure ? nil : imported.original.ext)
        }
        return saved ? id : nil
    }

    // MARK: Tickets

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

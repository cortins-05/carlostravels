import CarlosCore
import CarlosStore
import Foundation

/// Reads pending tickets one at a time, only while the app is on screen.
@MainActor
final class ReceiptQueue {
    private unowned let model: AppModel
    private var task: Task<Void, Never>?
    private var active = false
    /// Tried since the app came to the foreground: not again until next time.
    private var attempted: Set<String> = []

    init(model: AppModel) { self.model = model }

    func setActive(_ value: Bool) {
        guard value != active else { return }
        active = value
        if value {
            attempted = []
            wake()
        } else {
            task?.cancel()
            task = nil
            model.readingReceiptId = nil
        }
    }

    func wake() {
        guard active, task == nil, ReceiptReader.isAvailable else { return }
        task = Task { await drain() }
    }

    private func next() -> (TripState, PendingReceipt)? {
        do {
            for trip in try model.store.trips() {
                guard let state = try model.store.tripState(trip.id) else { continue }
                // A ticket whose photo has not arrived yet is not an attempt.
                let present = state.pending.filter {
                    FileManager.default.fileExists(atPath: model.files.reduced($0.receipt.value.mediaId).path)
                }
                if let item = Receipts.nextToRead(
                    pending: present, readings: state.readings, deviceId: model.store.deviceId, skip: attempted) {
                    return (state, item)
                }
            }
        } catch {
            return nil
        }
        return nil
    }

    private func drain() async {
        while !Task.isCancelled, let found = next() {
            let (state, item) = found
            model.readingReceiptId = item.id
            let result = await ReceiptReader.read(
                model.files.reduced(item.receipt.value.mediaId), baseCurrency: state.trip.value.baseCurrency,
                categories: state.categories)
            // Cancelled means a newer task may already be running: leave `task` alone.
            if Task.isCancelled { return }
            model.readingReceiptId = nil
            let proposal: ReceiptProposal?
            let ok: Bool
            switch result {
            case .read(let value): (proposal, ok) = (value, true)
            case .failed(let value): (proposal, ok) = (value, false)
            case .deferred:
                task = nil
                return
            }
            attempted.insert(item.id)
            let reading = ReceiptReading(
                receiptId: item.id, readerDeviceId: model.store.deviceId, readAt: Store.systemNow(), ok: ok,
                merchant: proposal?.merchant, date: proposal?.date, amountMinor: proposal?.amountMinor,
                currency: proposal?.currency, category: proposal?.category,
                suggestedCategory: proposal?.suggestedCategory, items: proposal?.items)
            let saved = model.save {
                [try .put(EntityType.receiptReading, tripId: state.trip.id, id: newID(), reading)]
            }
            if !saved { break }
        }
        if !Task.isCancelled { task = nil }
    }
}

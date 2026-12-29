#if DEBUG
import CarlosCore
import CarlosStore
import UIKit

/// The design's example trip, for previews and CI screenshots. Not compiled in release builds.
/// Launch arguments: `-sampleData -screen viajes|diario|mapa|gastos|recuerdo`, and `-groups`
/// for a family and a group of friends, each with its trip.
@MainActor
enum SampleData {
    static func model() throws -> AppModel {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("sample-\(newID())")
        let files = MediaFiles(root: root)
        try files.prepare()
        let store = try Store()
        try store.saveProfile(Profile(name: "Ana", color: "#B01E52"))
        let tripId = newID()
        var newTrip: (id: String, group: String)?
        if ProcessInfo.processInfo.arguments.contains("-groups") {
            let family = TravelGroup(id: newID(), name: "Casa")
            let friends = TravelGroup(id: newID(), name: "Cuadrilla", kind: .friends)
            try store.addGroup(family)
            try store.addGroup(friends)
            newTrip = (tripId, family.id)
            let other = newID()
            try store.write(
                [.put(EntityType.trip, tripId: other, id: other, Trip(
                    name: "Picos de Europa", startDate: "2026-07-03", endDate: "2026-07-06", baseCurrency: "EUR"))],
                newTrip: (other, friends.id))
        }
        try store.write(try changes(tripId: tripId, files: files), newTrip: newTrip)
        let model = AppModel(store: store, files: files)
        let arguments = ProcessInfo.processInfo.arguments
        if let index = arguments.firstIndex(of: "-screen"), index + 1 < arguments.count,
           let tab = TripTab(rawValue: arguments[index + 1]) {
            model.tab = tab
        }
        // "viajes" stays on the list of trips.
        if !arguments.contains("viajes") {
            model.path = [tripId]
            model.open(tripId)
        }
        return model
    }

    private static func changes(tripId: String, files: MediaFiles) throws -> [Change] {
        let people = [("Ana", "#B01E52"), ("Marta", "#2E6FA7"), ("Luis", "#0B5D53"), ("Pablo", "#A34E0E")]
        let ids = people.map { _ in newID() }
        var changes = [
            try Change.put(EntityType.trip, tripId: tripId, id: tripId, Trip(
                name: "Lisboa y Sintra", startDate: "2026-10-09", endDate: "2026-10-12", baseCurrency: "EUR"))
        ]
        for (index, person) in people.enumerated() {
            changes.append(try .put(
                EntityType.member, tripId: tripId, id: ids[index], Member(name: person.0, color: person.1)))
        }
        let days = ["2026-10-09", "2026-10-10", "2026-10-11", "2026-10-12"]
        func time(_ day: Int, _ hour: Int) -> Int64 {
            Int64(CalendarDay(days[day])!.date().timeIntervalSince1970 * 1000) + Int64(hour - 12) * 3_600_000
        }
        let photos: [(Int, Int, Double, Double, String, String)] = [
            (0, 11, 38.7118, -9.1300, "Tranvía", "#E7A93B"),
            (1, 10, 38.6916, -9.2160, "La torre", "#2D6F95"),
            (1, 11, 38.6919, -9.2158, "Azulejos", "#2E6FA7"),
            (2, 12, 38.7876, -9.3906, "El palacio", "#C8473A"),
            (3, 13, 38.6968, -9.4215, "La playa", "#1F8AA8"),
        ]
        for (index, item) in photos.enumerated() {
            let mediaId = newID()
            try picture(color: item.5, to: files.reduced(mediaId))
            try picture(color: item.5, to: files.thumbnail(mediaId))
            changes.append(try .put(EntityType.photo, tripId: tripId, id: newID(), Photo(
                mediaId: mediaId, authorId: ids[index % 4], takenAt: time(item.0, item.1), day: days[item.0],
                lat: item.2, lng: item.3, caption: item.4, width: 800, height: 600)))
        }
        changes.append(try .put(EntityType.note, tripId: tripId, id: newID(), Note(
            authorId: ids[1], text: "Cola de 20 minutos, pero los pasteles calientes lo valen.",
            createdAt: time(1, 11) + 1, day: days[1])))
        changes.append(try .put(EntityType.place, tripId: tripId, id: newID(), Place(
            authorId: ids[2], name: "Pastéis de Belém", lat: 38.6975, lng: -9.2033,
            visitedAt: time(1, 12), day: days[1])))
        let expenses: [(Int, String, Int, Int64)] = [
            (0, "Apartamento en Alfama", 0, 42000), (0, "Cena en Alfama", 2, 8640),
            (1, "Tranvía y metro", 1, 2720), (1, "Pastéis de Belém", 3, 1560),
            (1, "Comida en Belém", 1, 7280), (2, "Tren a Sintra", 3, 1840),
            (2, "Entradas Palacio da Pena", 0, 8000), (2, "Comida en Sintra", 2, 6400),
            (3, "Marisco en Cascais", 1, 9600), (3, "Taxi al aeropuerto", 3, 2200),
        ]
        // Only for the screenshots of the breakdown: the other ones keep the accounts of the design.
        let lines: [(String, Int64, String, [Int])] = [
            ("Bacalhau à brás", 1850, "food", [0]), ("Sardinas asadas", 2400, "food", [1, 2]),
            ("Vinho verde", 1600, "food", [0, 2, 3]), ("Pastéis de nata", 640, "food", []),
            ("Azulejo de recuerdo", 900, "shopping", [3]),
        ]
        let breakdown = ProcessInfo.processInfo.arguments.contains("-breakdown")
            ? lines.map { line in
                ExpenseItem(
                    id: newID(), name: line.0, amountMinor: line.1, category: line.2,
                    participantIds: line.3.isEmpty ? nil : line.3.map { ids[$0] })
            }
            : []
        for item in expenses {
            changes.append(try .put(EntityType.expense, tripId: tripId, id: newID(), Expense(
                authorId: ids[item.2], payerId: ids[item.2], title: item.1, amountMinor: item.3,
                currency: "EUR", category: "other", day: days[item.0], participantIds: ids,
                items: item.1 == "Comida en Belém" && !breakdown.isEmpty ? breakdown : nil)))
        }
        // Only for the screenshots of the categories: an own one and a ticket with a proposal.
        if ProcessInfo.processInfo.arguments.contains("-categories") {
            changes.append(try .put(EntityType.category, tripId: tripId, id: newID(), TripCategory(
                name: "Recuerdos", icon: "gift", color: "#8C2F39")))
            let mediaId = newID()
            try picture(color: "#F6EFDF", to: files.reduced(mediaId))
            try picture(color: "#F6EFDF", to: files.thumbnail(mediaId))
            let receiptId = newID()
            changes.append(try .put(EntityType.receipt, tripId: tripId, id: receiptId, Receipt(
                mediaId: mediaId, authorId: ids[0], createdAt: time(1, 13), day: days[1])))
            changes.append(try .put(EntityType.receiptReading, tripId: tripId, id: newID(), ReceiptReading(
                receiptId: receiptId, readerDeviceId: "sample", readAt: time(1, 13), ok: true,
                merchant: "Farmácia Central", amountMinor: 1250, currency: "EUR", category: "other",
                suggestedCategory: "Farmacia")))
        }
        return changes
    }

    private static func picture(color: String, to url: URL) throws {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let size = CGSize(width: 800, height: 600)
        let data = UIGraphicsImageRenderer(size: size, format: format).jpegData(withCompressionQuality: 0.8) { context in
            UIColor(hex: color).setFill()
            context.fill(CGRect(origin: .zero, size: size))
            UIColor(hex: "#F4D35E").setFill()
            context.cgContext.fillEllipse(in: CGRect(x: 560, y: 90, width: 130, height: 130))
            UIColor(hex: "#F6EFDF").setFill()
            context.fill(CGRect(x: 250, y: 200, width: 220, height: 280))
            UIColor(hex: "#16302B").withAlphaComponent(0.35).setFill()
            context.fill(CGRect(x: 0, y: 470, width: 800, height: 130))
        }
        try data.write(to: url)
    }
}
#endif

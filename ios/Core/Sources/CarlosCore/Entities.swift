import Foundation

/// Entity names as they travel in events.
public enum EntityType {
    public static let trip = "trip"
    public static let member = "member"
    public static let photo = "photo"
    public static let note = "note"
    public static let place = "place"
    public static let expense = "expense"
    public static let receipt = "receipt"
    public static let receiptReading = "receiptReading"
    public static let category = "category"
}

public struct Trip: Codable, Sendable, Hashable {
    public var name: String
    public var startDate: String
    public var endDate: String
    public var baseCurrency: String
    public var closedAt: Int64?

    public init(name: String, startDate: String, endDate: String, baseCurrency: String, closedAt: Int64? = nil) {
        self.name = name
        self.startDate = startDate
        self.endDate = endDate
        self.baseCurrency = baseCurrency
        self.closedAt = closedAt
    }
}

public struct Member: Codable, Sendable, Hashable {
    public var name: String
    /// "#RRGGBB"
    public var color: String

    public init(name: String, color: String) {
        self.name = name
        self.color = color
    }
}

/// The untouched file the system delivered for a photo.
public struct PhotoOriginal: Codable, Sendable, Hashable {
    public var ext: String
    public var mime: String
    public var bytes: Int64
    /// Lowercase hexadecimal.
    public var sha256: String

    public init(ext: String, mime: String, bytes: Int64, sha256: String) {
        self.ext = ext
        self.mime = mime
        self.bytes = bytes
        self.sha256 = sha256
    }
}

public struct Photo: Codable, Sendable, Hashable {
    public var mediaId: String
    public var authorId: String
    public var takenAt: Int64
    public var day: String
    public var lat: Double?
    public var lng: Double?
    public var caption: String?
    public var width: Int
    public var height: Int
    public var original: PhotoOriginal?
    /// The place this photo was added to, when it was added from one.
    public var placeId: String?

    public init(mediaId: String, authorId: String, takenAt: Int64, day: String, lat: Double? = nil,
                lng: Double? = nil, caption: String? = nil, width: Int, height: Int,
                original: PhotoOriginal? = nil, placeId: String? = nil) {
        self.mediaId = mediaId
        self.authorId = authorId
        self.takenAt = takenAt
        self.day = day
        self.lat = lat
        self.lng = lng
        self.caption = caption
        self.width = width
        self.height = height
        self.original = original
        self.placeId = placeId
    }
}

public struct Note: Codable, Sendable, Hashable {
    public var authorId: String
    public var text: String
    public var createdAt: Int64
    public var day: String

    public init(authorId: String, text: String, createdAt: Int64, day: String) {
        self.authorId = authorId
        self.text = text
        self.createdAt = createdAt
        self.day = day
    }
}

public struct Place: Codable, Sendable, Hashable {
    public var authorId: String
    public var name: String
    public var lat: Double
    public var lng: Double
    public var visitedAt: Int64
    public var day: String
    public var comment: String?

    public init(authorId: String, name: String, lat: Double, lng: Double, visitedAt: Int64, day: String,
                comment: String? = nil) {
        self.authorId = authorId
        self.name = name
        self.lat = lat
        self.lng = lng
        self.visitedAt = visitedAt
        self.day = day
        self.comment = comment
    }
}

public struct Expense: Codable, Sendable, Hashable {
    public var authorId: String
    public var payerId: String
    public var title: String
    public var amountMinor: Int64
    public var currency: String
    public var rateToBase: String
    public var category: String
    public var day: String
    public var participantIds: [String]
    public var receiptMediaId: String?
    /// The lines of the ticket, when there is a breakdown.
    public var items: [ExpenseItem]?

    public init(authorId: String, payerId: String, title: String, amountMinor: Int64, currency: String,
                rateToBase: String = "1", category: String = "other", day: String,
                participantIds: [String], receiptMediaId: String? = nil, items: [ExpenseItem]? = nil) {
        self.authorId = authorId
        self.payerId = payerId
        self.title = title
        self.amountMinor = amountMinor
        self.currency = currency
        self.rateToBase = rateToBase
        self.category = category
        self.day = day
        self.participantIds = participantIds
        self.receiptMediaId = receiptMediaId
        self.items = items
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        self.init(
            authorId: try values.decode(String.self, forKey: .authorId),
            payerId: try values.decode(String.self, forKey: .payerId),
            title: try values.decode(String.self, forKey: .title),
            amountMinor: try values.decode(Int64.self, forKey: .amountMinor),
            currency: try values.decode(String.self, forKey: .currency),
            rateToBase: try values.decode(String.self, forKey: .rateToBase),
            category: try values.decode(String.self, forKey: .category),
            day: try values.decode(String.self, forKey: .day),
            participantIds: try values.decode([String].self, forKey: .participantIds),
            receiptMediaId: try values.decodeIfPresent(String.self, forKey: .receiptMediaId),
            // A broken breakdown is dropped; the expense and its total stay.
            items: Itemization.usable((try? values.decodeIfPresent([ExpenseItem].self, forKey: .items)) ?? nil)?.map {
                // Only a reading carries proposals: an expense has its category already.
                var item = $0
                item.suggestedCategory = nil
                return item
            })
    }
}

public struct Receipt: Codable, Sendable, Hashable {
    public var mediaId: String
    public var authorId: String
    public var createdAt: Int64
    public var day: String

    public init(mediaId: String, authorId: String, createdAt: Int64, day: String) {
        self.mediaId = mediaId
        self.authorId = authorId
        self.createdAt = createdAt
        self.day = day
    }
}

public struct ReceiptReading: Codable, Sendable, Hashable {
    public var receiptId: String
    public var readerDeviceId: String
    public var readAt: Int64
    public var ok: Bool
    public var merchant: String?
    public var date: String?
    public var amountMinor: Int64?
    public var currency: String?
    public var category: String?
    /// A name the reader proposes when no category fits.
    public var suggestedCategory: String?
    public var items: [ExpenseItem]?

    public init(receiptId: String, readerDeviceId: String, readAt: Int64, ok: Bool,
                merchant: String? = nil, date: String? = nil, amountMinor: Int64? = nil,
                currency: String? = nil, category: String? = nil, suggestedCategory: String? = nil,
                items: [ExpenseItem]? = nil) {
        self.receiptId = receiptId
        self.readerDeviceId = readerDeviceId
        self.readAt = readAt
        self.ok = ok
        self.merchant = merchant
        self.date = date
        self.amountMinor = amountMinor
        self.currency = currency
        self.category = category
        self.suggestedCategory = suggestedCategory
        self.items = items
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        let items = Itemization.usable((try? values.decodeIfPresent([ExpenseItem].self, forKey: .items)) ?? nil)
        self.init(
            receiptId: try values.decode(String.self, forKey: .receiptId),
            readerDeviceId: try values.decode(String.self, forKey: .readerDeviceId),
            readAt: try values.decode(Int64.self, forKey: .readAt),
            ok: try values.decode(Bool.self, forKey: .ok),
            merchant: try values.decodeIfPresent(String.self, forKey: .merchant),
            date: try values.decodeIfPresent(String.self, forKey: .date),
            amountMinor: try values.decodeIfPresent(Int64.self, forKey: .amountMinor),
            currency: try values.decodeIfPresent(String.self, forKey: .currency),
            category: try values.decodeIfPresent(String.self, forKey: .category),
            suggestedCategory: (try? values.decodeIfPresent(String.self, forKey: .suggestedCategory)) ?? nil,
            // Who consumed what is decided on the expense, not by the reader.
            items: items?.map {
                var item = $0
                item.participantIds = nil
                return item
            })
    }
}

// A person may correct the day of anything. The time of day stays, so the order within the new day is
// the expected one; the picture's file and its original are not touched.

extension Photo {
    /// The place a photo is shown with: one that still exists, on the same day.
    public static func place(of photo: Photo, among places: [Record<Place>]) -> String? {
        guard let id = photo.placeId, places.first(where: { $0.id == id })?.value.day == photo.day else { return nil }
        return id
    }

    public mutating func move(to newDay: String, timeZone: TimeZone = .current) {
        guard newDay != day else { return }
        takenAt = CalendarDay.moving(takenAt, to: newDay, timeZone: timeZone)
        day = newDay
    }
}

extension Note {
    public mutating func move(to newDay: String, timeZone: TimeZone = .current) {
        guard newDay != day else { return }
        createdAt = CalendarDay.moving(createdAt, to: newDay, timeZone: timeZone)
        day = newDay
    }
}

/// A live entity together with its identity and the clock of the event that produced it.
public struct Record<Value: Sendable & Hashable>: Sendable, Hashable, Identifiable {
    public var id: String
    public var tripId: String
    public var value: Value
    public var hlc: String

    public init(id: String, tripId: String, value: Value, hlc: String = "") {
        self.id = id
        self.tripId = tripId
        self.value = value
        self.hlc = hlc
    }
}

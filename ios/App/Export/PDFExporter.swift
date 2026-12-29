import CarlosCore
import UIKit

/// The keepsake as an A4 PDF. Written page by page to disk; only one picture is decoded at a time.
enum PDFExporter {
    private static let page = CGRect(x: 0, y: 0, width: 595, height: 842)
    private static let margin: CGFloat = 40

    /// Cursor that opens a new page when the next block does not fit.
    private final class Cursor {
        let context: UIGraphicsPDFRendererContext
        var y: CGFloat = 0

        init(_ context: UIGraphicsPDFRendererContext) { self.context = context }

        func newPage() {
            context.beginPage()
            y = PDFExporter.margin
        }

        func reserve(_ height: CGFloat) {
            if y + height > PDFExporter.page.height - PDFExporter.margin { newPage() }
        }

        func text(_ string: String, _ face: AppFace, _ size: CGFloat, color: String = "#16302B") {
            let value = NSAttributedString(string: string, attributes: [
                .font: face.uiFont(size: size), .foregroundColor: UIColor(hex: color),
            ])
            let width = PDFExporter.page.width - 2 * PDFExporter.margin
            let limit = PDFExporter.page.height - 2 * PDFExporter.margin
            let bounds = value.boundingRect(
                with: CGSize(width: width, height: limit), options: [.usesLineFragmentOrigin], context: nil)
            let height = min(ceil(bounds.height), limit)
            reserve(height)
            value.draw(
                with: CGRect(x: PDFExporter.margin, y: y, width: width, height: height),
                options: [.usesLineFragmentOrigin, .truncatesLastVisibleLine], context: nil)
            y += height + 6
        }
    }

    static func export(_ state: TripState, files: MediaFiles) async throws -> URL {
        let safe = state.trip.value.name.components(separatedBy: CharacterSet(charactersIn: "/\\:"))
            .joined(separator: "-")
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("Recuerdo \(safe.prefix(60)).pdf")
        try UIGraphicsPDFRenderer(bounds: page).writePDF(to: url) { context in
            let cursor = Cursor(context)
            cover(state, cursor)
            for day in state.days { section(day, state, files, cursor) }
            accounts(state, cursor)
        }
        return url
    }

    private static func cover(_ state: TripState, _ cursor: Cursor) {
        let trip = state.trip.value
        cursor.newPage()
        cursor.y = 260
        cursor.text("Nuestro recuerdo", .hand, 30, color: "#B01E52")
        cursor.text(trip.name, .title, 44, color: "#0B5D53")
        cursor.text(CalendarDay.range(trip.startDate, trip.endDate), .bold, 16)
        cursor.text(state.members.map(\.value.name).joined(separator: ", "), .body, 16)
        cursor.text(
            "Fotos: \(state.photos.count) · Lugares: \(state.places.count) · Total: "
                + Money.format(state.totals.totalMinor, currency: trip.baseCurrency), .bold, 14)
    }

    private static func section(_ day: String, _ state: TripState, _ files: MediaFiles, _ cursor: Cursor) {
        let photos = state.photos.filter { $0.value.day == day }
        let notes = state.notes.filter { $0.value.day == day }
        let places = state.places.filter { $0.value.day == day }
        if photos.isEmpty && notes.isEmpty && places.isEmpty { return }
        cursor.newPage()
        cursor.text("\(CalendarDay.weekday(day)) · \(CalendarDay.full(day))", .title, 24)
        for place in places {
            cursor.text(place.value.comment.map { "\(place.value.name): \($0)" } ?? place.value.name, .bold, 13)
        }
        for note in notes {
            cursor.text("\(note.value.text) (\(state.name(of: note.value.authorId)))", .hand, 18)
        }
        let cell = CGSize(width: (page.width - 2 * margin - 16) / 2, height: 190)
        var column = 0
        for photo in photos {
            if column == 0 { cursor.reserve(cell.height + 20) }
            let origin = CGPoint(x: margin + CGFloat(column) * (cell.width + 16), y: cursor.y)
            draw(photo.value, author: state.name(of: photo.value.authorId), in: CGRect(origin: origin, size: cell), files)
            column = (column + 1) % 2
            if column == 0 { cursor.y += cell.height + 30 }
        }
        if column != 0 { cursor.y += cell.height + 30 }
    }

    private static func draw(_ photo: Photo, author: String, in rect: CGRect, _ files: MediaFiles) {
        autoreleasepool {
            // Re-encoded as JPEG so that the PDF embeds it compressed.
            guard let decoded = PhotoImporter.downsample(files.reduced(photo.mediaId), maxPixel: 900),
                  let data = UIImage(cgImage: decoded).jpegData(compressionQuality: 0.8),
                  let image = UIImage(data: data)
            else { return }
            let scale = min(rect.width / image.size.width, rect.height / image.size.height)
            let size = CGSize(width: image.size.width * scale, height: image.size.height * scale)
            image.draw(in: CGRect(
                x: rect.midX - size.width / 2, y: rect.midY - size.height / 2,
                width: size.width, height: size.height))
        }
        let caption = photo.caption.map { "\($0) · \(author)" } ?? author
        NSAttributedString(string: caption, attributes: [
            .font: AppFace.hand.uiFont(size: 14), .foregroundColor: UIColor(hex: "#16302B"),
        ]).draw(
            with: CGRect(x: rect.minX, y: rect.maxY + 2, width: rect.width, height: 20),
            options: [.usesLineFragmentOrigin, .truncatesLastVisibleLine], context: nil)
    }

    private static func accounts(_ state: TripState, _ cursor: Cursor) {
        guard !state.expenses.isEmpty else { return }
        let base = state.trip.value.baseCurrency
        cursor.newPage()
        cursor.text("La cuenta", .title, 24)
        for record in state.expenses {
            let expense = record.value
            cursor.text(
                "\(CalendarDay.short(expense.day)) · \(expense.title) — \(state.name(of: expense.payerId)) · "
                    + Money.format(expense.amountMinor, currency: expense.currency)
                    + (Ledger.baseAmount(expense, baseCurrency: base) == nil ? " (sin cambio válido)" : ""),
                .body, 12)
        }
        cursor.text("Total: \(Money.format(state.totals.totalMinor, currency: base))", .title, 20)
        for member in state.members {
            cursor.text(
                "\(member.value.name) ha consumido "
                    + Money.format(state.totals.consumedByMember[member.id] ?? 0, currency: base), .body, 12)
        }
        for transfer in state.totals.transfers {
            cursor.text(
                "\(state.name(of: transfer.fromId)) da a \(state.name(of: transfer.toId)): "
                    + Money.format(transfer.amountMinor, currency: base), .bold, 13)
        }
    }
}

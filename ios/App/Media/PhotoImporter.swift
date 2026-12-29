import CarlosCore
import CoreTransferable
import Foundation
import ImageIO
import UniformTypeIdentifiers

enum ImportError: Error {
    case noSpace, unreadable
}

/// A file copied byte for byte into the staging folder.
struct PickedFile: Transferable, Sendable {
    var url: URL
    var ext: String
    var copied: MediaFiles.Copied

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(importedContentType: .image) { received in
            guard let root = FileManager.default.urls(
                for: .applicationSupportDirectory, in: .userDomainMask).first
            else { throw ImportError.unreadable }
            return try PhotoImporter.stage(received.file, files: MediaFiles(root: root))
        }
    }
}

struct ImportedPhoto: Sendable {
    var mediaId: String
    var takenAt: Int64
    var day: String
    var lat: Double?
    var lng: Double?
    var width: Int
    var height: Int
    var original: PhotoOriginal
}

enum PhotoImporter {
    static let thumbnailSide = 480
    private static let spareBytes: Int64 = 50 * 1024 * 1024

    private static func checkSpace(for bytes: Int64, at url: URL) throws {
        let values = try? url.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey])
        if let free = values?.volumeAvailableCapacityForImportantUsage, free > 0, free < bytes + spareBytes {
            throw ImportError.noSpace
        }
    }

    static func stage(_ source: URL, files: MediaFiles) throws -> PickedFile {
        try files.prepare()
        let size = (try FileManager.default.attributesOfItem(atPath: source.path)[.size] as? NSNumber)?.int64Value ?? 0
        try checkSpace(for: size, at: files.root)
        let ext = MediaFiles.safeExtension(source.pathExtension)
        let staged = files.stagingDirectory.appendingPathComponent("\(newID()).\(ext)")
        let copied = try files.copy(from: source, to: staged)
        return PickedFile(url: staged, ext: ext, copied: copied)
    }

    static func stage(_ data: Data, ext: String, files: MediaFiles) async throws -> PickedFile {
        try files.prepare()
        try checkSpace(for: Int64(data.count), at: files.root)
        let ext = MediaFiles.safeExtension(ext)
        let staged = files.stagingDirectory.appendingPathComponent("\(newID()).\(ext)")
        try data.write(to: staged, options: .atomic)
        return PickedFile(url: staged, ext: ext, copied: try MediaFiles.digest(of: staged))
    }

    /// Makes the reduced copy and the thumbnail and moves the untouched original in place.
    static func importPhoto(_ picked: PickedFile, files: MediaFiles) async throws -> ImportedPhoto {
        let mediaId = newID()
        defer { try? FileManager.default.removeItem(at: picked.url) }
        let properties = imageProperties(picked.url)
        do {
            let size = try writeReduced(picked.url, mediaId: mediaId, files: files)
            try FileManager.default.moveItem(at: picked.url, to: files.original(mediaId, ext: picked.ext))
            let capture = captureData(properties)
            return ImportedPhoto(
                mediaId: mediaId, takenAt: capture.takenAt, day: capture.day, lat: capture.lat,
                lng: capture.lng, width: size.width, height: size.height,
                original: PhotoOriginal(
                    ext: picked.ext, mime: MediaFiles.mimeType(ext: picked.ext),
                    bytes: picked.copied.bytes, sha256: picked.copied.sha256))
        } catch {
            files.discardFailedImport(mediaId: mediaId, originalExtension: nil)
            throw error
        }
    }

    static func importTicket(_ picked: PickedFile, files: MediaFiles) async throws -> String {
        let mediaId = newID()
        defer { try? FileManager.default.removeItem(at: picked.url) }
        do {
            _ = try writeReduced(picked.url, mediaId: mediaId, files: files)
            return mediaId
        } catch {
            files.discardFailedImport(mediaId: mediaId, originalExtension: nil)
            throw error
        }
    }

    private static func writeReduced(_ url: URL, mediaId: String, files: MediaFiles) throws -> (width: Int, height: Int) {
        try autoreleasepool {
            guard let reduced = downsample(url, maxPixel: PhotoMetadata.maxSide) else { throw ImportError.unreadable }
            try writeJPEG(reduced, to: files.reduced(mediaId), quality: 0.85)
            guard let small = downsample(files.reduced(mediaId), maxPixel: thumbnailSide) else {
                throw ImportError.unreadable
            }
            try writeJPEG(small, to: files.thumbnail(mediaId), quality: 0.8)
            return (reduced.width, reduced.height)
        }
    }

    /// Decodes at most `maxPixel` on the longest side, already rotated. Never decodes full size first.
    static func downsample(_ url: URL, maxPixel: Int) -> CGImage? {
        let sourceOptions = [kCGImageSourceShouldCache: false] as CFDictionary
        guard let source = CGImageSourceCreateWithURL(url as CFURL, sourceOptions) else { return nil }
        let options = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixel,
        ] as CFDictionary
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options)
    }

    private static func writeJPEG(_ image: CGImage, to url: URL, quality: Double) throws {
        // Written aside and renamed: a file under its final name is always whole.
        let part = MediaFiles.partial(url)
        try? FileManager.default.removeItem(at: part)
        defer { try? FileManager.default.removeItem(at: part) }
        guard let destination = CGImageDestinationCreateWithURL(
            part as CFURL, UTType.jpeg.identifier as CFString, 1, nil)
        else { throw ImportError.unreadable }
        CGImageDestinationAddImage(
            destination, image, [kCGImageDestinationLossyCompressionQuality: quality] as CFDictionary)
        guard CGImageDestinationFinalize(destination) else { throw ImportError.noSpace }
        try FileManager.default.moveItem(at: part, to: url)
    }

    private static func imageProperties(_ url: URL) -> [CFString: Any] {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any]
        else { return [:] }
        return properties
    }

    /// Date and place from EXIF. A picture without date counts as taken now.
    private static func captureData(_ properties: [CFString: Any])
        -> (takenAt: Int64, day: String, lat: Double?, lng: Double?) {
        let exif = properties[kCGImagePropertyExifDictionary] as? [CFString: Any]
        let gps = properties[kCGImagePropertyGPSDictionary] as? [CFString: Any]
        let taken = (exif?[kCGImagePropertyExifDateTimeOriginal] as? String).flatMap {
            PhotoMetadata.takenAt(
                $0, offset: exif?[kCGImagePropertyExifOffsetTimeOriginal] as? String, fallback: .current)
        }
        let place = PhotoMetadata.coordinate(
            lat: gps?[kCGImagePropertyGPSLatitude] as? Double,
            latRef: gps?[kCGImagePropertyGPSLatitudeRef] as? String,
            lng: gps?[kCGImagePropertyGPSLongitude] as? Double,
            lngRef: gps?[kCGImagePropertyGPSLongitudeRef] as? String)
        let now = Date()
        return (
            taken?.millis ?? Int64(now.timeIntervalSince1970 * 1000),
            taken?.day ?? CalendarDay(date: now, timeZone: .current).text,
            place?.lat, place?.lng)
    }
}

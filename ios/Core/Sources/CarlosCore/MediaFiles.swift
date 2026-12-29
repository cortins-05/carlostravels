import Foundation
#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif

/// Where the pictures live, and the only code that writes originals. Originals are copied byte
/// for byte, in chunks, and are never deleted once their photo has been saved.
public struct MediaFiles: Sendable {
    public struct Copied: Sendable, Equatable {
        public var bytes: Int64
        public var sha256: String
    }

    public enum CopyError: Error, Equatable {
        case alreadyExists
        case sizeMismatch
    }

    static let chunkSize = 1 << 20

    public let root: URL

    public init(root: URL) { self.root = root }

    public var mediaDirectory: URL { root.appendingPathComponent("media", isDirectory: true) }
    public var originalsDirectory: URL { root.appendingPathComponent("originals", isDirectory: true) }
    public var thumbnailsDirectory: URL { root.appendingPathComponent("thumbs", isDirectory: true) }
    public var stagingDirectory: URL { root.appendingPathComponent("staging", isDirectory: true) }

    /// Suffix of a file that is still being written.
    public static let partialExtension = "part"

    public func reduced(_ mediaId: String) -> URL {
        mediaDirectory.appendingPathComponent("\(Self.safeName(mediaId)).jpg")
    }
    public func thumbnail(_ mediaId: String) -> URL {
        thumbnailsDirectory.appendingPathComponent("\(Self.safeName(mediaId)).jpg")
    }
    public func original(_ mediaId: String, ext: String) -> URL {
        originalsDirectory.appendingPathComponent("\(Self.safeName(mediaId)).\(Self.safeExtension(ext))")
    }

    /// Removes every file of a picture. Only for pictures that no trip uses any more.
    public func delete(_ mediaId: String) {
        let name = Self.safeName(mediaId)
        if name.isEmpty { return }
        let files = FileManager.default
        try? files.removeItem(at: reduced(mediaId))
        try? files.removeItem(at: thumbnail(mediaId))
        for found in (try? files.contentsOfDirectory(atPath: originalsDirectory.path)) ?? []
        where found.hasPrefix(name + ".") {
            try? files.removeItem(at: originalsDirectory.appendingPathComponent(found))
        }
    }

    /// The identifier can come from another device: it must not be able to name another folder.
    static func safeName(_ mediaId: String) -> String {
        mediaId.filter { $0.isASCII && ($0.isLetter || $0.isNumber || $0 == "-") }
    }

    /// Where `file` is written before it takes its name.
    public static func partial(_ file: URL) -> URL { file.appendingPathExtension(partialExtension) }

    /// The mailbox has no digest of reduced pictures. They are JPEG, so one that starts as such
    /// but lacks the closing marker was cut; an empty file is never a picture.
    public static func looksWhole(_ file: URL) throws -> Bool {
        let input = try FileHandle(forReadingFrom: file)
        defer { try? input.close() }
        let length = try input.seekToEnd()
        if length == 0 { return false }
        if length < 2 { return true }
        try input.seek(toOffset: 0)
        guard try input.read(upToCount: 2) == Data([0xFF, 0xD8]) else { return true }
        try input.seek(toOffset: length - 2)
        return try input.read(upToCount: 2) == Data([0xFF, 0xD9])
    }

    /// Keeps only letters and digits: the extension can come from another device.
    public static func safeExtension(_ ext: String) -> String {
        let clean = ext.lowercased().filter { $0.isASCII && ($0.isLetter || $0.isNumber) }
        // "part" is reserved: the start up cleanup removes files with that suffix.
        return clean.isEmpty || clean.count > 8 || clean == partialExtension ? "bin" : clean
    }

    public static func mimeType(ext: String) -> String {
        switch safeExtension(ext) {
        case "jpg", "jpeg": "image/jpeg"
        case "heic": "image/heic"
        case "heif": "image/heif"
        case "png": "image/png"
        case "gif": "image/gif"
        case "webp": "image/webp"
        case "avif": "image/avif"
        case "tif", "tiff": "image/tiff"
        case "dng": "image/x-adobe-dng"
        default: "application/octet-stream"
        }
    }

    public func prepare() throws {
        for directory in [mediaDirectory, originalsDirectory, thumbnailsDirectory, stagingDirectory] {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        }
    }

    /// Removes half copied files left behind if the app was killed. Never touches an original.
    public func clearStaging() {
        let files = (try? FileManager.default.contentsOfDirectory(
            at: stagingDirectory, includingPropertiesForKeys: nil)) ?? []
        for file in files { try? FileManager.default.removeItem(at: file) }
    }

    /// Removes every file that a killed app left half written. Only finished files are ever
    /// referenced, and they never carry the partial suffix.
    public func cleanUpPartial() {
        clearStaging()
        for directory in [mediaDirectory, originalsDirectory, thumbnailsDirectory] {
            let files = (try? FileManager.default.contentsOfDirectory(
                at: directory, includingPropertiesForKeys: nil)) ?? []
            for file in files where file.pathExtension == Self.partialExtension {
                try? FileManager.default.removeItem(at: file)
            }
        }
    }

    /// Copies without loading the file in memory, hashing what is read. The destination appears
    /// only when complete; on any failure nothing is left behind.
    @discardableResult
    public func copy(
        from source: URL, to destination: URL, beforeChunk: (Int64) throws -> Void = { _ in }
    ) throws -> Copied {
        guard !FileManager.default.fileExists(atPath: destination.path) else { throw CopyError.alreadyExists }
        try prepare()
        let temporary = stagingDirectory.appendingPathComponent(newID() + ".part")
        do {
            let input = try FileHandle(forReadingFrom: source)
            defer { try? input.close() }
            try Data().write(to: temporary, options: .withoutOverwriting)
            let output = try FileHandle(forWritingTo: temporary)
            defer { try? output.close() }
            var hasher = SHA256()
            var total: Int64 = 0
            var finished = false
            while !finished {
                try withAutoreleasePool {
                    guard let chunk = try input.read(upToCount: Self.chunkSize), !chunk.isEmpty else {
                        finished = true
                        return
                    }
                    try beforeChunk(total)
                    try output.write(contentsOf: chunk)
                    hasher.update(data: chunk)
                    total += Int64(chunk.count)
                }
            }
            try output.synchronize()
            let written = try FileManager.default.attributesOfItem(atPath: temporary.path)[.size] as? NSNumber
            guard written?.int64Value == total else { throw CopyError.sizeMismatch }
            try FileManager.default.moveItem(at: temporary, to: destination)
            return Copied(bytes: total, sha256: Self.hex(hasher.finalize()))
        } catch {
            try? FileManager.default.removeItem(at: temporary)
            throw error
        }
    }

    /// Size and hash of a file, read in chunks. Used to verify originals.
    public static func digest(of file: URL) throws -> Copied {
        let input = try FileHandle(forReadingFrom: file)
        defer { try? input.close() }
        var hasher = SHA256()
        var total: Int64 = 0
        var finished = false
        while !finished {
            try withAutoreleasePool {
                guard let chunk = try input.read(upToCount: chunkSize), !chunk.isEmpty else {
                    finished = true
                    return
                }
                hasher.update(data: chunk)
                total += Int64(chunk.count)
            }
        }
        return Copied(bytes: total, sha256: hex(hasher.finalize()))
    }

    private static func hex(_ digest: SHA256.Digest) -> String {
        let digits = Array("0123456789abcdef".utf8)
        var result: [UInt8] = []
        for byte in digest {
            result.append(digits[Int(byte >> 4)])
            result.append(digits[Int(byte & 15)])
        }
        return String(decoding: result, as: UTF8.self)
    }

    /// Only for an import that did not end in a saved photo: the source still has the picture.
    public func discardFailedImport(mediaId: String, originalExtension: String?) {
        var files = [reduced(mediaId), thumbnail(mediaId)]
        if let originalExtension { files.append(original(mediaId, ext: originalExtension)) }
        for file in files { try? FileManager.default.removeItem(at: file) }
    }
}

private func withAutoreleasePool(_ body: () throws -> Void) rethrows {
    #if canImport(ObjectiveC)
    try autoreleasepool(invoking: body)
    #else
    try body()
    #endif
}

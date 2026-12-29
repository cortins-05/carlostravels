import Foundation
import Testing

@testable import CarlosCore

private func temporaryDirectory() throws -> URL {
    let url = FileManager.default.temporaryDirectory.appendingPathComponent("carlos-" + newID(), isDirectory: true)
    try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
    return url
}

private func exists(_ url: URL) -> Bool { FileManager.default.fileExists(atPath: url.path) }

private func stagedFiles(_ files: MediaFiles) -> [String] {
    (try? FileManager.default.contentsOfDirectory(atPath: files.stagingDirectory.path)) ?? []
}

@Suite struct MediaFilesTests {
    @Test(arguments: [0, 1, 3, MediaFiles.chunkSize - 1, MediaFiles.chunkSize, MediaFiles.chunkSize * 5 + 17])
    func originalIsByteIdentical(size: Int) throws {
        let root = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        var generator = SystemRandomNumberGenerator()
        let bytes = Data((0..<size).map { _ in UInt8.random(in: 0...255, using: &generator) })
        let source = root.appendingPathComponent("IMG.HEIC")
        try bytes.write(to: source)

        let files = MediaFiles(root: root)
        let destination = files.original("m1", ext: "HEIC")
        let copied = try files.copy(from: source, to: destination)

        #expect(try Data(contentsOf: destination) == bytes)
        #expect(try Data(contentsOf: source) == bytes)
        #expect(copied.bytes == Int64(size))
        #expect(try MediaFiles.digest(of: destination) == copied)
        #expect(destination.lastPathComponent == "m1.heic")
        #expect(stagedFiles(files).isEmpty)
    }

    @Test func knownHash() throws {
        let root = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        let source = root.appendingPathComponent("abc")
        try Data("abc".utf8).write(to: source)
        #expect(
            try MediaFiles.digest(of: source).sha256
                == "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    }

    @Test func failureHalfWayLeavesNothing() throws {
        struct DiskFull: Error {}
        let root = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        let source = root.appendingPathComponent("big")
        try Data(repeating: 7, count: MediaFiles.chunkSize * 3).write(to: source)
        let files = MediaFiles(root: root)
        let destination = files.original("m1", ext: "jpg")
        #expect(throws: DiskFull.self) {
            try files.copy(from: source, to: destination) { written in
                if written > 0 { throw DiskFull() }
            }
        }
        #expect(!exists(destination))
        #expect(stagedFiles(files).isEmpty)
        #expect(exists(source))
    }

    @Test func neverOverwritesAnOriginal() throws {
        let root = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        let first = root.appendingPathComponent("a")
        let second = root.appendingPathComponent("b")
        try Data("first".utf8).write(to: first)
        try Data("second".utf8).write(to: second)
        let files = MediaFiles(root: root)
        let destination = files.original("m1", ext: "jpg")
        try files.copy(from: first, to: destination)
        #expect(throws: MediaFiles.CopyError.alreadyExists) { try files.copy(from: second, to: destination) }
        #expect(try Data(contentsOf: destination) == Data("first".utf8))
    }

    @Test func missingSourceAndCleanup() throws {
        let root = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        let files = MediaFiles(root: root)
        #expect(throws: (any Error).self) {
            try files.copy(from: root.appendingPathComponent("nope"), to: files.original("m1", ext: "jpg"))
        }
        #expect(!exists(files.original("m1", ext: "jpg")))

        try files.prepare()
        try Data().write(to: files.stagingDirectory.appendingPathComponent("x.part"))
        try Data().write(to: files.original("keep", ext: "jpg"))
        files.clearStaging()
        #expect(stagedFiles(files).isEmpty)
        #expect(exists(files.original("keep", ext: "jpg")))
    }

    @Test func extensionFromAnotherDeviceCannotEscape() {
        let files = MediaFiles(root: URL(fileURLWithPath: "/tmp/x"))
        #expect(files.original("m", ext: "../../etc").lastPathComponent == "m.etc")
        #expect(files.original("m", ext: "").lastPathComponent == "m.bin")
    }
}

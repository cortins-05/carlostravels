import Foundation
import Testing

@testable import CarlosCore

@Suite struct HalfWrittenFiles {
    @Test func cleanUpRemovesOnlyUnfinishedFiles() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("carlos-" + newID())
        defer { try? FileManager.default.removeItem(at: root) }
        let files = MediaFiles(root: root)
        try files.prepare()
        let finished = [files.reduced("m"), files.thumbnail("m"), files.original("m", ext: "heic"),
                        files.original("m", ext: "part")]
        let unfinished = [MediaFiles.partial(files.reduced("x")), MediaFiles.partial(files.thumbnail("x")),
                          files.stagingDirectory.appendingPathComponent("x.jpg")]
        for file in finished + unfinished { try Data([1]).write(to: file) }
        files.cleanUpPartial()
        for file in finished { #expect(FileManager.default.fileExists(atPath: file.path), "\(file.lastPathComponent)") }
        for file in unfinished { #expect(!FileManager.default.fileExists(atPath: file.path), "\(file.lastPathComponent)") }
    }

    @Test func cutPicturesAreNotWhole() throws {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("carlos-" + newID())
        defer { try? FileManager.default.removeItem(at: file) }
        for (bytes, whole) in [
            ([], false), ([0xFF, 0xD8, 1, 0xFF, 0xD9], true), ([0xFF, 0xD8, 1, 2], false), ([1, 2, 3], true),
        ] as [([UInt8], Bool)] {
            try Data(bytes).write(to: file)
            #expect(try MediaFiles.looksWhole(file) == whole, "\(bytes)")
        }
    }

    @Test func identifiersCannotLeaveTheFolder() {
        let files = MediaFiles(root: URL(fileURLWithPath: "/root"))
        #expect(files.reduced("../../x").deletingLastPathComponent().path == files.mediaDirectory.path)
    }
}

import Foundation
import Photos

/// Add-only access to the photo library. Kept outside the main actor because Photos calls back
/// on its own queue.
enum PhotoLibrary {
    private static func authorised() async -> Bool {
        let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        return status == .authorized || status == .limited
    }

    static func save(data: Data) async -> Bool {
        guard await authorised() else { return false }
        do {
            try await PHPhotoLibrary.shared().performChanges {
                PHAssetCreationRequest.forAsset().addResource(with: .photo, data: data, options: nil)
            }
            return true
        } catch {
            return false
        }
    }

    static func save(file: URL) async -> Bool {
        guard await authorised() else { return false }
        do {
            try await PHPhotoLibrary.shared().performChanges {
                PHAssetCreationRequest.forAsset().addResource(with: .photo, fileURL: file, options: nil)
            }
            return true
        } catch {
            return false
        }
    }
}

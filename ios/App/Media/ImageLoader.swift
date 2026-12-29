import SwiftUI
import UIKit

enum ImageLoader {
    private nonisolated(unsafe) static let cache: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.totalCostLimit = 80 * 1024 * 1024
        return cache
    }()

    static func load(_ url: URL, maxPixel: Int) async -> UIImage? {
        let key = "\(url.path)#\(maxPixel)" as NSString
        if let cached = cache.object(forKey: key) { return cached }
        guard let image = PhotoImporter.downsample(url, maxPixel: maxPixel) else { return nil }
        let result = UIImage(cgImage: image)
        cache.setObject(result, forKey: key, cost: image.bytesPerRow * image.height)
        return result
    }
}

/// A picture from disk that fills its frame.
struct LocalImage: View {
    let url: URL
    var maxPixel = 600
    @State var image: UIImage?

    var body: some View {
        Color(uiColor: Theme.tabIdle)
            .overlay {
                if let image {
                    Image(uiImage: image).resizable().scaledToFill()
                } else {
                    Image(systemName: "photo").foregroundStyle(Theme.muted)
                }
            }
            .clipped()
            .contentShape(Rectangle())
            .task(id: url) { image = await ImageLoader.load(url, maxPixel: maxPixel) }
    }
}

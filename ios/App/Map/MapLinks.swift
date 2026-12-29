import Foundation

enum MapLinks {
    static func apple(lat: Double, lng: Double, name: String?) -> URL? {
        var components = URLComponents(string: "https://maps.apple.com/")
        components?.queryItems = [
            URLQueryItem(name: "ll", value: "\(lat),\(lng)"),
            URLQueryItem(name: "q", value: name ?? "\(lat),\(lng)"),
        ]
        return components?.url
    }

    static func google(lat: Double, lng: Double) -> URL? {
        var components = URLComponents(string: "https://www.google.com/maps/search/")
        components?.queryItems = [
            URLQueryItem(name: "api", value: "1"),
            URLQueryItem(name: "query", value: "\(lat),\(lng)"),
        ]
        return components?.url
    }
}

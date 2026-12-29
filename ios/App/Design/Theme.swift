import CoreText
import SwiftUI
import UIKit

extension UIColor {
    /// "#RRGGBB"; teal when the text is not a colour.
    convenience init(hex: String) {
        let value = UInt32(hex.trimmingCharacters(in: CharacterSet(charactersIn: "#")), radix: 16) ?? 0x0B5D53
        self.init(
            red: CGFloat((value >> 16) & 0xFF) / 255, green: CGFloat((value >> 8) & 0xFF) / 255,
            blue: CGFloat(value & 0xFF) / 255, alpha: 1)
    }
}

extension Color {
    init(hex: String) { self.init(uiColor: UIColor(hex: hex)) }
}

enum Theme {
    static let paper = Color(hex: "#EAF2EE")
    static let ink = Color(hex: "#16302B")
    static let teal = Color(hex: "#0B5D53")
    static let berry = Color(hex: "#B01E52")
    static let sun = Color(hex: "#F4D35E")
    static let sky = Color(hex: "#CDE5F0")
    static let muted = Color(hex: "#455F59")
    static let tabIdle = UIColor(hex: "#CFE0D9")
    static let line = Color(hex: "#C5D8D0")
    static let dotted = Color(hex: "#B9CCC5")

    static let memberColors = [
        "#0B5D53", "#B01E52", "#2E6FA7", "#8A4FBF", "#A34E0E", "#3D6B2C", "#22262B", "#8C2F39",
    ]
}

enum AppFace {
    /// Bricolage Grotesque 800
    case title
    /// Nunito Sans 500
    case body
    /// Nunito Sans 800
    case bold
    /// Caveat 600
    case hand

    func uiFont(size: CGFloat) -> UIFont {
        let (name, weight): (String, Int) = switch self {
        case .title: ("BricolageGrotesque-96ptExtraBold", 800)
        case .body: ("NunitoSans-12ptExtraLight", 500)
        case .bold: ("NunitoSans-12ptExtraLight", 800)
        case .hand: ("Caveat-Regular", 600)
        }
        // Variable fonts: the weight (and optical size) are axes of a single file.
        var axes: [Int: CGFloat] = [0x7767_6874: CGFloat(weight)]
        if self == .title { axes[0x6F70_737A] = min(max(size, 12), 96) }
        let descriptor = UIFontDescriptor(fontAttributes: [
            .name: name,
            UIFontDescriptor.AttributeName(rawValue: kCTFontVariationAttribute as String): axes,
        ])
        return UIFont(descriptor: descriptor, size: size)
    }
}

private struct AppFontModifier: ViewModifier {
    @Environment(\.dynamicTypeSize) var typeSize
    let face: AppFace
    let size: CGFloat

    func body(content: Content) -> some View {
        let traits = UITraitCollection(preferredContentSizeCategory: UIContentSizeCategory(typeSize))
        let style: UIFont.TextStyle = size >= 28 ? .title1 : (size >= 20 ? .title3 : .body)
        let font = UIFontMetrics(forTextStyle: style)
            .scaledFont(for: face.uiFont(size: size), compatibleWith: traits)
        return content.font(Font(font as CTFont))
    }
}

extension View {
    /// Design font that follows the system text size.
    func appFont(_ face: AppFace = .body, _ size: CGFloat = 16) -> some View {
        modifier(AppFontModifier(face: face, size: size))
    }
}

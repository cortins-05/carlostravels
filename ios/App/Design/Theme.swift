import CarlosCore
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

/// The colours of `Palette`, which follow the theme of the window. A view that needs to know the
/// theme (the map) reads `@Environment(\.colorScheme)`: it is already the one chosen in Settings.
enum Theme {
    static let paper = color(Palette.paper)
    static let card = color(Palette.card)
    static let cardRaised = color(Palette.cardRaised)
    static let ink = color(Palette.ink)
    static let muted = color(Palette.muted)
    static let teal = color(Palette.teal)
    static let tealAccent = color(Palette.tealAccent)
    static let berry = color(Palette.berry)
    static let berryAccent = color(Palette.berryAccent)
    static let sun = color(Palette.sun)
    static let onSun = color(Palette.onSun)
    static let onSunMuted = color(Palette.onSunMuted)
    static let sunOnTeal = color(Palette.sunOnTeal)
    static let sky = color(Palette.sky)
    static let photoFrame = color(Palette.photoFrame)
    static let onPhotoFrame = color(Palette.onPhotoFrame)
    static let line = color(Palette.line)
    static let dotted = color(Palette.dotted)
    static let tabIdle = color(Palette.tabIdle)
    static let onFill = color(Palette.onFill)
    static let shadow = color(Palette.shadow)

    static let formBackground = Color(uiColor: UIColor { traits in
        traits.userInterfaceStyle == .dark ? UIColor(hex: Palette.paper.dark) : .systemGroupedBackground
    })

    /// Only in the dark theme: a light edge for what is filled with a member or brand colour.
    static let memberRing = Color(uiColor: UIColor { traits in
        traits.userInterfaceStyle == .dark ? UIColor(hex: Palette.ink.dark) : .clear
    })
    static let selectedRing = Color(uiColor: UIColor { traits in
        traits.userInterfaceStyle == .dark ? UIColor(hex: Palette.tealAccent.dark) : .clear
    })

    static let memberColors = Palette.memberColors

    private static func color(_ shade: Shade) -> Color {
        let light = UIColor(hex: shade.light)
        let dark = UIColor(hex: shade.dark)
        return Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? dark : light })
    }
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

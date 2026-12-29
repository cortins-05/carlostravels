import Foundation

/// The colours of docs/modo-oscuro.md as data, so that their contrast can be tested.

/// One colour with its value in the light and in the dark theme, as "#RRGGBB".
public struct Shade: Sendable, Equatable {
    public let light: String
    public let dark: String

    public init(_ light: String, _ dark: String) {
        self.light = light
        self.dark = dark
    }

    /// The same in both themes.
    public init(_ both: String) { self.init(both, both) }
}

public enum Palette {
    public static let paper = Shade("#EAF2EE", "#0F1F1C")
    public static let card = Shade("#FFFFFF", "#1B302C")
    /// Sheets, dialogs and whatever floats over a card.
    public static let cardRaised = Shade("#FFFFFF", "#24403A")
    public static let ink = Shade("#16302B", "#EAF2EE")
    public static let muted = Shade("#455F59", "#A9C2BA")
    /// Fill under white text. For text, icons and borders there is `tealAccent`.
    public static let teal = Shade("#0B5D53")
    public static let tealAccent = Shade("#0B5D53", "#6CC7B5")
    /// Fill under white text. For text and lines there is `berryAccent`.
    public static let berry = Shade("#B01E52")
    public static let berryAccent = Shade("#B01E52", "#FF8FB3")
    public static let sun = Shade("#F4D35E", "#E3C04A")
    public static let onSun = Shade("#16302B")
    public static let onSunMuted = Shade("#455F59", "#35504A")
    /// Handwriting on the teal of the recap.
    public static let sunOnTeal = Shade("#F4D35E")
    public static let sky = Shade("#CDE5F0", "#1D3D4C")
    public static let photoFrame = Shade("#FFFFFF", "#E6E9E4")
    public static let onPhotoFrame = Shade("#16302B")
    public static let line = Shade("#C5D8D0", "#35504A")
    public static let dotted = Shade("#B9CCC5", "#3F5C55")
    public static let controlBorder = Shade("#455F59", "#6F8F86")
    /// The day tabs that are not chosen, and the place of a picture that is loading.
    public static let tabIdle = Shade("#CFE0D9", "#1B302C")
    /// Text on a teal or berry button; also the paper that stays white (QR, initials).
    public static let onFill = Shade("#FFFFFF")
    public static let shadow = Shade("#16302B", "#000000")

    public static let memberColors = [
        "#0B5D53", "#B01E52", "#2E6FA7", "#8A4FBF", "#A34E0E", "#3D6B2C", "#22262B", "#8C2F39",
    ]
}

public enum Contrast {
    /// WCAG 2 contrast ratio of two "#RRGGBB" colours, from 1 to 21.
    public static func ratio(_ first: String, _ second: String) -> Double {
        let a = luminance(first), b = luminance(second)
        return (max(a, b) + 0.05) / (min(a, b) + 0.05)
    }

    private static func luminance(_ hex: String) -> Double {
        let value = UInt32(hex.dropFirst(), radix: 16) ?? 0
        func channel(_ shift: UInt32) -> Double {
            let part = Double((value >> shift) & 0xFF) / 255
            return part <= 0.04045 ? part / 12.92 : pow((part + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }
}

/// Chosen in Settings and kept on this device only.
public enum Appearance: String, CaseIterable, Sendable {
    case automatic, light, dark

    public static let storageKey = "appearance"

    public init(stored: String?) { self = stored.flatMap(Appearance.init(rawValue:)) ?? .automatic }

    public var spanishName: String {
        switch self {
        case .automatic: "Automático (como el móvil)"
        case .light: "Claro"
        case .dark: "Oscuro"
        }
    }
}

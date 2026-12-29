import CarlosCore
import Testing

@Suite struct PaletteTests {
    private static let surfaces = [Palette.paper, Palette.card, Palette.cardRaised]

    /// Every pair the app draws as text, and the minimum of WCAG AA.
    private static let text: [(Shade, [Shade])] = [
        (Palette.ink, surfaces + [Palette.sky, Palette.tabIdle]),
        (Palette.muted, surfaces + [Palette.sky, Palette.tabIdle]),
        (Palette.tealAccent, surfaces),
        (Palette.berryAccent, surfaces + [Palette.sky]),
        (Palette.onFill, [Palette.teal, Palette.berry]),
        (Palette.onSun, [Palette.sun]),
        (Palette.onSunMuted, [Palette.sun]),
        (Palette.sunOnTeal, [Palette.teal]),
        (Palette.onPhotoFrame, [Palette.photoFrame]),
    ]

    @Test func textReads() {
        for (color, backgrounds) in Self.text {
            for background in backgrounds {
                #expect(Contrast.ratio(color.light, background.light) >= 4.5, "\(color.light) / \(background.light)")
                #expect(Contrast.ratio(color.dark, background.dark) >= 4.5, "\(color.dark) / \(background.dark)")
            }
        }
    }

    @Test func iconsAndControlBordersStandOut() {
        for color in [Palette.controlBorder, Palette.tealAccent, Palette.berryAccent] {
            for background in Self.surfaces {
                #expect(Contrast.ratio(color.light, background.light) >= 3)
                #expect(Contrast.ratio(color.dark, background.dark) >= 3)
            }
        }
    }

    /// Initials are drawn on white, and white initials on the colour.
    @Test func memberColorsReadOnWhite() {
        for hex in Palette.memberColors {
            #expect(Contrast.ratio(hex, Palette.onFill.light) >= 4.5, "\(hex)")
        }
    }

    @Test func knownRatios() {
        #expect(Contrast.ratio("#000000", "#FFFFFF") == 21)
        #expect(Contrast.ratio("#FFFFFF", "#FFFFFF") == 1)
    }

    @Test func storedAppearance() {
        #expect(Appearance(stored: nil) == .automatic)
        #expect(Appearance(stored: "purple") == .automatic)
        #expect(Appearance(stored: "dark") == .dark)
        #expect(Appearance.allCases.map(\.spanishName) == ["Automático (como el móvil)", "Claro", "Oscuro"])
    }
}

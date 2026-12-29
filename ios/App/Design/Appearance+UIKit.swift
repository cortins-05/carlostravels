import CarlosCore
import SwiftUI
import UIKit

extension Appearance {
    static var stored: Appearance { Appearance(stored: UserDefaults.standard.string(forKey: storageKey)) }

    var style: UIUserInterfaceStyle {
        switch self {
        case .automatic: .unspecified
        case .light: .light
        case .dark: .dark
        }
    }
}

/// Puts the chosen theme on the windows themselves, so that sheets, alerts, the keyboard and the
/// status bar follow it without rebuilding any view. `preferredColorScheme` does not go back to
/// automatic reliably while a sheet is open.
struct AppearanceApplier: UIViewRepresentable {
    let appearance: Appearance

    final class Probe: UIView {
        var style: UIUserInterfaceStyle = .unspecified

        /// Before the first frame.
        override func didMoveToWindow() {
            super.didMoveToWindow()
            apply()
        }

        func apply() {
            for window in window?.windowScene?.windows ?? [] { window.overrideUserInterfaceStyle = style }
        }
    }

    func makeUIView(context: Context) -> Probe {
        let probe = Probe()
        probe.style = appearance.style
        return probe
    }

    func updateUIView(_ probe: Probe, context: Context) {
        probe.style = appearance.style
        probe.apply()
    }
}

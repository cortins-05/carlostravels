import CarlosStore
import CarlosCore
import SwiftUI

/// The words that depend on the kind of group, the same as on Android.
extension GroupKind {
    var name: String { self == .friends ? "Amigos" : "Familia" }
    var nameField: String { self == .friends ? "Nombre del grupo" : "Nombre de la familia" }
    /// "la familia" or "el grupo".
    var the: String { self == .friends ? "el grupo" : "la familia" }
    /// "de la familia" or "del grupo".
    var ofThe: String { self == .friends ? "del grupo" : "de la familia" }
}

extension Unsent {
    /// "2 cambios, 1 foto".
    var words: String {
        var parts: [String] = []
        if changes > 0 { parts.append(changes == 1 ? "1 cambio" : "\(changes) cambios") }
        if photos > 0 { parts.append(photos == 1 ? "1 foto" : "\(photos) fotos") }
        if originals > 0 { parts.append(originals == 1 ? "1 original" : "\(originals) originales") }
        return parts.joined(separator: ", ")
    }
}

/// Family or friends, to make a group or to change one.
struct KindPicker: View {
    @Binding var selection: GroupKind

    var body: some View {
        HStack(spacing: 8) {
            ForEach(GroupKind.allCases, id: \.self) { kind in
                Button {
                    selection = kind
                } label: {
                    Text(kind.name).frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle(
                    fill: selection == kind ? Theme.teal : Theme.paper,
                    text: selection == kind ? Theme.onFill : Theme.tealAccent))
                .accessibilityAddTraits(selection == kind ? .isSelected : [])
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Tipo de grupo")
    }
}

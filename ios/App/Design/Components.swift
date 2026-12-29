import CarlosCore
import CoreText
import SwiftUI

struct ScreenHeader: View {
    let title: String
    let subtitle: String

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).appFont(.title, 32).foregroundStyle(Theme.ink)
            Text(subtitle).appFont(.bold, 14).foregroundStyle(Theme.muted)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }
}

/// The berry pill of the design.
struct ActionButtonStyle: ButtonStyle {
    var fill: Color = Theme.berry
    var text: Color = Theme.onFill

    func makeBody(configuration: Configuration) -> some View {
        Pill(configuration: configuration, fill: fill, text: text)
    }

    private struct Pill: View {
        let configuration: Configuration
        let fill: Color
        let text: Color
        @Environment(\.accessibilityReduceMotion) var reduceMotion

        var body: some View {
            configuration.label
                .appFont(.bold, 17)
                .foregroundStyle(text)
                .padding(.horizontal, 20)
                .frame(minHeight: 52)
                .background(fill, in: Capsule())
                .scaleEffect(configuration.isPressed && !reduceMotion ? 0.96 : 1)
                .opacity(configuration.isPressed ? 0.85 : 1)
                .animation(Motion.press, value: configuration.isPressed)
        }
    }
}

/// A person as a dot of their colour with their initial: filled when chosen.
struct MemberDot: View {
    let member: Member
    var selected = true
    var size: CGFloat = 28

    var body: some View {
        let color = Color(hex: member.color)
        Text(String(member.name.prefix(1)).uppercased())
            .font(Font(AppFace.bold.uiFont(size: size * 0.48) as CTFont))
            .foregroundStyle(selected ? Theme.onFill : color)
            .frame(width: size, height: size)
            .background(selected ? color : Theme.onFill, in: Circle())
            .overlay { Circle().stroke(color, lineWidth: 2) }
            .overlay { Circle().inset(by: -1.5).stroke(Theme.memberRing, lineWidth: 1) }
            .accessibilityLabel(member.name)
    }
}

/// Washi tape on top of a polaroid.
struct Tape: View {
    var body: some View {
        Rectangle().fill(Theme.sun.opacity(0.9))
            .frame(width: 64, height: 18)
            .rotationEffect(.degrees(-4))
            .accessibilityHidden(true)
    }
}

struct Polaroid<Content: View>: View {
    var caption: String
    var angle: Double = 0
    var taped = true
    /// The tape goes on once the photo has landed.
    var landed = true
    @ViewBuilder var content: Content
    @Environment(\.accessibilityReduceMotion) var reduceMotion

    var body: some View {
        VStack(spacing: 2) {
            content
            Text(caption).appFont(.hand, 19).foregroundStyle(Theme.onPhotoFrame).lineLimit(2)
                .multilineTextAlignment(.center)
        }
        .padding([.top, .horizontal], 7)
        .padding(.bottom, 4)
        .background(Theme.photoFrame)
        .overlay(alignment: .top) {
            if taped {
                Tape().offset(y: -9)
                    .scaleEffect(x: landed || reduceMotion ? 1 : 0.4)
                    .opacity(landed ? 1 : 0)
                    .animation(Motion.tape.delay(MotionTiming.afterSheet + MotionTiming.photo), value: landed)
            }
        }
        .shadow(color: Theme.shadow.opacity(0.18), radius: 7, y: 6)
        .rotationEffect(.degrees(angle))
    }
}

struct EmptyState<Actions: View>: View {
    let symbol: String
    let title: String
    let message: String
    @ViewBuilder var actions: Actions

    var body: some View {
        VStack(spacing: 12) {
            Image(systemName: symbol).font(.system(size: 40)).foregroundStyle(Theme.tealAccent)
                .accessibilityHidden(true)
            Text(title).appFont(.title, 22).foregroundStyle(Theme.ink)
            Text(message).appFont(.body, 16).foregroundStyle(Theme.muted)
            actions
        }
        .multilineTextAlignment(.center)
        .padding(24)
        .frame(maxWidth: .infinity)
    }
}

extension EmptyState where Actions == EmptyView {
    init(symbol: String, title: String, message: String) {
        self.init(symbol: symbol, title: title, message: message) { EmptyView() }
    }
}

struct ColorSwatches: View {
    @Binding var selection: String

    var body: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 52))], spacing: 8) {
            ForEach(Array(Theme.memberColors.enumerated()), id: \.element) { index, hex in
                Button {
                    selection = hex
                } label: {
                    Circle().fill(Color(hex: hex)).frame(width: 40, height: 40)
                        .overlay { Circle().stroke(Theme.memberRing, lineWidth: 1) }
                        .overlay {
                            if selection == hex {
                                Image(systemName: "checkmark").font(.headline).foregroundStyle(Theme.onFill)
                            }
                        }
                        .frame(width: 48, height: 48)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Color \(index + 1)")
                .accessibilityAddTraits(selection == hex ? .isSelected : [])
            }
        }
    }
}

extension View {
    /// A form keeps its usual look in the light theme and goes over the paper in the dark one.
    func themedForm() -> some View {
        scrollContentBackground(.hidden).background(Theme.formBackground)
    }
}

extension View {
    /// A sheet of the notebook lying on the paper.
    func notebookCard() -> some View {
        frame(maxWidth: .infinity, alignment: .leading)
            .padding(16)
            .background(Theme.card)
            .shadow(color: Theme.shadow.opacity(0.14), radius: 8, y: 6)
    }
}

struct CardTitle: View {
    let title: String
    init(_ title: String) { self.title = title }

    var body: some View {
        Text(title).appFont(.title, 19).accessibilityAddTraits(.isHeader).padding(.bottom, 4)
    }
}

/// A row of a card that opens another page.
struct LinkRow: View {
    let title: String

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text(title).appFont(.bold, 15)
                Spacer()
                Image(systemName: "chevron.right").foregroundStyle(Theme.muted).accessibilityHidden(true)
            }
            .frame(minHeight: 48)
            Theme.dotted.frame(height: 1)
        }
        .contentShape(Rectangle())
    }
}

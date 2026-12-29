import CarlosCore
import SwiftUI

/// Every curve of the app. Paper: springs with little bounce; only transforms and opacity move.
enum Motion {
    static let press = Animation.spring(duration: MotionTiming.press, bounce: 0)
    static let photo = Animation.spring(duration: MotionTiming.photo, bounce: 0.15)
    static let tape = Animation.easeOut(duration: MotionTiming.tape)
    static let note = Animation.spring(duration: MotionTiming.note, bounce: 0.2)
    static let stamp = Animation.spring(duration: MotionTiming.stamp, bounce: 0.15)
    static let expense = Animation.easeOut(duration: MotionTiming.expense)
    static let page = Animation.spring(duration: MotionTiming.page, bounce: 0)
    static let card = Animation.spring(duration: MotionTiming.card, bounce: 0.1)
    static let drop = Animation.spring(duration: MotionTiming.recapDrop, bounce: 0.1)
    static let remove = Animation.spring(duration: MotionTiming.remove, bounce: 0)
    /// Used instead of any movement when Reduce Motion is on.
    static let fade = Animation.easeInOut(duration: 0.2)

    /// How a deleted entry comes off the page.
    static func peel(reduceMotion: Bool) -> AnyTransition {
        reduceMotion
            ? .opacity
            : .asymmetric(
                insertion: .opacity,
                removal: .scale(scale: 0.9).combined(with: .opacity).combined(with: .offset(x: 30, y: -10)))
    }
}

enum EntranceStyle {
    case photo, note, stamp, ticket, drop, card
}

/// Plays once when `fresh` is true at creation; otherwise shows the final state directly. The
/// content receives whether it has landed.
struct Entrance<Content: View>: View {
    let style: EntranceStyle
    let delay: Double
    let entered: () -> Void
    let content: (Bool) -> Content
    @State var landed: Bool
    @State var feedback = 0
    @Environment(\.accessibilityReduceMotion) var reduceMotion

    init(
        _ style: EntranceStyle, fresh: Bool, delay: Double = 0, entered: @escaping () -> Void = {},
        @ViewBuilder content: @escaping (Bool) -> Content
    ) {
        self.style = style
        self.delay = delay
        self.entered = entered
        self.content = content
        _landed = State(initialValue: !fresh)
    }

    private var moving: Bool { !landed && !reduceMotion }

    var body: some View {
        content(landed)
            .mask(alignment: .top) {
                // The ticket comes out from the top; the others are never clipped.
                if style == .ticket {
                    Rectangle().scaleEffect(y: moving ? 0.05 : 1, anchor: .top)
                } else {
                    Rectangle().padding(-40)
                }
            }
            .scaleEffect(moving ? scale : 1)
            .rotationEffect(.degrees(moving ? angle : 0))
            .offset(y: moving ? drop : 0)
            .opacity(landed ? 1 : 0)
            .sensoryFeedback(.impact(weight: .medium), trigger: feedback)
            .onAppear {
                guard !landed else { return }
                entered()
                withAnimation((reduceMotion ? Motion.fade : animation).delay(delay)) {
                    landed = true
                } completion: {
                    if style == .stamp { feedback += 1 }
                }
            }
    }

    private var scale: CGFloat {
        switch style {
        case .photo, .drop: 1.12
        case .note: 1.06
        case .stamp: 1.6
        case .ticket: 1
        case .card: 0.9
        }
    }

    private var angle: Double {
        switch style {
        case .photo, .drop: 7
        case .note: -3
        case .stamp: -8
        case .ticket, .card: 0
        }
    }

    private var drop: CGFloat {
        switch style {
        case .photo, .drop: -46
        case .note: -10
        case .ticket: -8
        case .stamp, .card: 0
        }
    }

    private var animation: Animation {
        switch style {
        case .photo: Motion.photo
        case .note: Motion.note
        case .stamp: Motion.stamp
        case .ticket: Motion.expense
        case .drop: Motion.drop
        case .card: Motion.card
        }
    }
}

/// The light press of tabs, cards and buttons. It answers the touch at once.
struct PressStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        Pressed(configuration: configuration)
    }

    private struct Pressed: View {
        let configuration: Configuration
        @Environment(\.accessibilityReduceMotion) var reduceMotion

        var body: some View {
            configuration.label
                .scaleEffect(configuration.isPressed && !reduceMotion ? 0.96 : 1)
                .opacity(configuration.isPressed ? 0.85 : 1)
                .animation(Motion.press, value: configuration.isPressed)
        }
    }
}

extension ButtonStyle where Self == PressStyle {
    static var pressable: PressStyle { PressStyle() }
}

/// An amount that counts towards its value. VoiceOver only ever hears the final figure.
struct CountingAmount: View {
    let target: Int64
    let currency: String
    /// Where the count starts from.
    let previous: Int64
    let shownNow: () -> Void
    @State var shown: Double
    @Environment(\.accessibilityReduceMotion) var reduceMotion

    init(target: Int64, currency: String, previous: Int64, shownNow: @escaping () -> Void) {
        self.target = target
        self.currency = currency
        self.previous = previous
        self.shownNow = shownNow
        _shown = State(initialValue: Double(previous))
    }

    var body: some View {
        CountingText(value: shown, target: target, currency: currency)
            .accessibilityElement()
            .accessibilityLabel(Money.format(target, currency: currency))
            .onAppear { move(delay: MotionTiming.afterSheet) }
            .onChange(of: target) { _, _ in move(delay: MotionTiming.afterSheet) }
    }

    private func move(delay: Double) {
        shownNow()
        if reduceMotion || shown == Double(target) {
            shown = Double(target)
        } else {
            withAnimation(Motion.expense.delay(delay)) { shown = Double(target) }
        }
    }
}

private struct CountingText: View, Animatable {
    var value: Double
    let target: Int64
    let currency: String

    nonisolated var animatableData: Double {
        get { value }
        set { value = newValue }
    }

    var body: some View {
        Text(Money.format(CountUp.display(value, target: target), currency: currency)).monospacedDigit()
    }
}

/// "Hecho", stamped over the screen after confirming a ticket. It takes no touches.
struct DoneStamp: View {
    let finished: () -> Void
    @State var visible = true
    @Environment(\.accessibilityReduceMotion) var reduceMotion

    var body: some View {
        Entrance(.stamp, fresh: true, delay: MotionTiming.afterSheet) { _ in
            Text("Hecho")
                .appFont(.title, 44)
                .foregroundStyle(Theme.berryAccent)
                .padding(.horizontal, 24)
                .padding(.vertical, 8)
                .background(Theme.cardRaised.opacity(0.92), in: RoundedRectangle(cornerRadius: 10))
                .overlay { RoundedRectangle(cornerRadius: 10).stroke(Theme.berryAccent, lineWidth: 4) }
                .rotationEffect(.degrees(-8))
        }
        .opacity(visible ? 1 : 0)
        .allowsHitTesting(false)
        .task {
            AccessibilityNotification.Announcement("Gasto confirmado").post()
            try? await Task.sleep(for: .seconds(1.4))
            withAnimation(Motion.fade) { visible = false } completion: { finished() }
        }
    }
}

/// A line that runs over a ticket while it is really being read: the only looping movement.
struct ScanLine: ViewModifier {
    let active: Bool
    @Environment(\.accessibilityReduceMotion) var reduceMotion

    func body(content: Content) -> some View {
        content.overlay {
            if active {
                if reduceMotion {
                    ProgressView()
                } else {
                    GeometryReader { area in
                        Rectangle().fill(Theme.berryAccent)
                            .frame(height: 2)
                            .phaseAnimator([false, true]) { line, down in
                                line.offset(y: down ? area.size.height - 2 : 0)
                            } animation: { _ in
                                .easeInOut(duration: 0.9)
                            }
                    }
                    .allowsHitTesting(false)
                }
            }
        }
        .accessibilityValue(active ? "Leyendo el ticket" : "")
    }
}

extension EnvironmentValues {
    /// Set by a screen whose photos grow from their place when opened.
    @Entry var photoNamespace: Namespace.ID? = nil
}

extension View {
    /// Where a photo grows from and returns to.
    func photoSource(_ id: String) -> some View {
        modifier(PhotoSource(id: id))
    }

    /// The opened photo, zooming from `photoSource` unless Reduce Motion is on.
    func photoDestination(_ id: String, in namespace: Namespace.ID) -> some View {
        modifier(PhotoDestination(id: id, namespace: namespace))
    }
}

private struct PhotoSource: ViewModifier {
    let id: String
    @Environment(\.photoNamespace) var namespace

    func body(content: Content) -> some View {
        if let namespace {
            content.matchedTransitionSource(id: id, in: namespace)
        } else {
            content
        }
    }
}

private struct PhotoDestination: ViewModifier {
    let id: String
    let namespace: Namespace.ID
    @Environment(\.accessibilityReduceMotion) var reduceMotion

    func body(content: Content) -> some View {
        if reduceMotion {
            content
        } else {
            content.navigationTransition(.zoom(sourceID: id, in: namespace))
        }
    }
}

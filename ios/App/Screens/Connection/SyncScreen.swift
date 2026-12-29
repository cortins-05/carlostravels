import CarlosCore
import CarlosStore
import SwiftUI

/// Photos on their way from this iPhone to the shared notebook, and the answer to whether it is
/// safe to disconnect. The same words as on Android.
struct SyncScreen: View {
    /// From a group only its own is seen; nil is every group of the phone.
    var only: String?
    @Environment(AppModel.self) var model

    private var groups: [GroupStatus] {
        model.groups.filter { $0.state.kind != .local && (only == nil || $0.id == only) }
    }

    var body: some View {
        // The worst off says whether the wifi may go; the drawing and the bars add them all.
        let worst = behind(groups)
        let state = worst?.state ?? ConnectionState()
        let answer = syncAnswer(state, worst?.progress ?? SyncProgress())
        let progress = totalProgress(groups)
        let words = syncAnswerText(state, worst?.progress ?? SyncProgress(), size: fileSizeText)
        ScrollView {
            VStack(spacing: 14) {
                Text(verbatim: answer == .done ? words : worst.map { named($0, among: groups, words) } ?? words)
                    .appFont(.title, 22).foregroundStyle(Theme.onSun)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(16)
                    .background(Theme.sun)
                    .shadow(color: Theme.shadow.opacity(0.14), radius: 8, y: 6)
                    .overlay(alignment: .top) { Tape().offset(y: -9) }
                    .rotationEffect(.degrees(-0.8))
                    .padding(.top, 8)
                Text(label(answer)).appFont(.hand, 22).foregroundStyle(Theme.berryAccent)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityAddTraits(.updatesFrequently)
                Journey(progress: progress, done: answer == .done)
                direction("Subiendo", progress.up, progress.upFraction)
                direction("Bajando", progress.down, progress.downFraction)
                ForEach(groups) { status in
                    if let problem = status.state.problem, !status.progress.running {
                        Text(verbatim: named(status, among: groups, problem.spanish(status.group.kind)))
                            .appFont(.body, 15).foregroundStyle(Theme.muted)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
                if answer != .done {
                    Text("Si desconectas a medias no se estropea nada: seguirá donde iba.")
                        .appFont(.bold, 13).foregroundStyle(Theme.muted)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                Button {
                    model.syncNow(group: only)
                } label: {
                    Text("Sincronizar ahora").frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle())
                .disabled(progress.running)
                .opacity(progress.running ? 0.5 : 1)
            }
            .foregroundStyle(Theme.ink)
            .padding(20)
        }
        .background(Theme.paper)
        .navigationTitle("Sincronización")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func label(_ answer: SyncAnswer) -> String {
        switch answer {
        case .done: "Terminado"
        case .keep, .keepWifi, .checking: "En marcha"
        case .later, .waitingWifi, .never: "En espera"
        }
    }

    @ViewBuilder
    private func direction(_ title: String, _ amounts: [SyncLoad: SyncAmount], _ fraction: Double?) -> some View {
        let shown = SyncLoad.allCases.filter { (amounts[$0]?.total ?? 0) > 0 }
        if !shown.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                CardTitle(title)
                if let fraction {
                    GeometryReader { space in
                        ZStack(alignment: .leading) {
                            Capsule().fill(Theme.line)
                            Rectangle().fill(Theme.teal).frame(width: space.size.width * min(max(fraction, 0), 1))
                        }
                        .clipShape(Capsule())
                    }
                    .frame(height: 12)
                    .accessibilityElement()
                    .accessibilityLabel(title)
                    .accessibilityValue(fraction.formatted(.percent.precision(.fractionLength(0))))
                }
                ForEach(shown, id: \.self) { load in
                    Text(verbatim: row(load, amounts[load] ?? SyncAmount())).appFont(.body, 15)
                }
            }
            .notebookCard()
        }
    }

    private func row(_ load: SyncLoad, _ amount: SyncAmount) -> String {
        let name =
            switch load {
            case .changes: "Cambios"
            case .photos: "Fotos"
            case .originals: "Originales"
            }
        let bytes = amount.bytes > 0
            ? " · \(fileSizeText(amount.doneBytes)) de \(fileSizeText(amount.bytes))" : ""
        return "\(name): \(amount.done) de \(amount.total)\(bytes)"
    }
}

/// Photo stickers on their way, and a stamp at the end. Decoration: the words around say the same.
private struct Journey: View {
    let progress: SyncProgress
    let done: Bool
    @Environment(AppModel.self) var model
    @Environment(\.accessibilityReduceMotion) var reduceMotion

    var body: some View {
        VStack(spacing: 4) {
            GeometryReader { space in
                if done {
                    Entrance(.stamp, fresh: model.motion.enabled) { _ in
                        Text("Todo subido").appFont(.title, 24).foregroundStyle(Theme.berryAccent)
                            .padding(.horizontal, 18).padding(.vertical, 8)
                            .overlay { RoundedRectangle(cornerRadius: 10).stroke(Theme.berryAccent, lineWidth: 3) }
                            .rotationEffect(.degrees(-6))
                    }
                    .frame(width: space.size.width, height: space.size.height)
                } else {
                    let moving = progress.running && progress.somethingLeft && !reduceMotion
                    TimelineView(.animation(paused: !moving)) { context in
                        let travel = moving
                            ? context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 2) / 2
                            : 0.25
                        ZStack(alignment: .topLeading) {
                            ForEach(0..<3, id: \.self) { index in
                                let at = (travel + Double(index) / 3).truncatingRemainder(dividingBy: 1)
                                sticker
                                    .rotationEffect(.degrees(Double(index * 9 - 8)))
                                    .offset(
                                        x: (space.size.width - 44) * (progress.onlyDown ? 1 - at : at),
                                        y: CGFloat(14 + 10 * (index % 2)))
                            }
                        }
                        .frame(width: space.size.width, height: space.size.height, alignment: .topLeading)
                    }
                }
            }
            .frame(height: 72)
            HStack {
                Text("Este móvil")
                Spacer()
                Text("El cuaderno común")
            }
            .appFont(.hand, 20).foregroundStyle(Theme.muted)
        }
        .accessibilityHidden(true)
    }

    private var sticker: some View {
        Theme.sky
            .padding([.top, .horizontal], 4)
            .padding(.bottom, 10)
            .background(Theme.photoFrame)
            .frame(width: 40, height: 46)
            .shadow(color: Theme.shadow.opacity(0.18), radius: 3, y: 2)
    }
}

/// The small notice above the trips, only while something is moving or waiting.
struct SyncNotice: ViewModifier {
    /// Inside a trip only its group is spoken of, and a trip without one says nothing.
    var tripId: String?
    @Environment(AppModel.self) var model
    @State var open = false

    private var status: GroupStatus? { model.status(ofTrip: tripId) }

    private var text: String? {
        if tripId == nil { return phoneNoticeText(model.groups) }
        return status.flatMap { syncNoticeText($0.state, $0.progress) }
    }

    func body(content: Content) -> some View {
        content
            .safeAreaInset(edge: .top, spacing: 0) {
                if let text {
                    Button {
                        open = true
                    } label: {
                        Text(verbatim: text).appFont(.bold, 13).foregroundStyle(Theme.ink)
                            .padding(.horizontal, 20)
                            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                            .background(Theme.card)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.pressable)
                    .accessibilityHint("Ver la sincronización")
                }
            }
            .sheet(isPresented: $open) {
                NavigationStack {
                    SyncScreen(only: status?.id)
                        .toolbar {
                            ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { open = false } }
                        }
                }
            }
    }
}

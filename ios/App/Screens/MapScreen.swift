import CarlosCore
import Network
import SwiftUI

struct MapScreen: View {
    let state: TripState
    @Binding var sheet: TripSheet?
    @Environment(AppModel.self) var model
    @Environment(\.openURL) var openURL
    @State var selected: Int?
    @State var focusDay: String?
    @State var failed = false
    @State var offline = false
    @State var crowd: [Int] = []
    @Environment(\.accessibilityReduceMotion) var reduceMotion
    @Environment(\.colorScheme) var colorScheme

    var body: some View {
        let stops = Stops.of(state)
        ScrollView {
            VStack(spacing: 14) {
                ScreenHeader(title: "El mapa plegado", subtitle: subtitle(stops))
                mapCard(stops)
                if !crowd.isEmpty { crowdCard(stops.filter { crowd.contains($0.number) }) }
                if let stop = stops.first(where: { $0.number == selected }) { stopCard(stop) }
                if stops.isEmpty {
                    EmptyState(
                        symbol: "map", title: "Sin paradas todavía",
                        message: "Aparecen con las fotos que tienen ubicación y con los lugares que añadas.") {
                        Button("Añadir un lugar") {
                            sheet = .place(nil, day: state.days.first ?? "")
                        }
                        .buttonStyle(ActionButtonStyle())
                    }
                }
                ForEach(state.days.filter { day in stops.contains { $0.day == day } }, id: \.self) { day in
                    dayRow(day, stops: stops.filter { $0.day == day })
                }
            }
            .padding(20)
        }
        .background(Theme.paper)
        // The map library does not report missing tiles, so the phone is asked.
        .task {
            for await path in NWPathMonitor() { offline = path.status != .satisfied }
        }
    }

    private func subtitle(_ stops: [Stop]) -> String {
        let days = Set(stops.map(\.day)).count
        return "\(stops.count) \(stops.count == 1 ? "parada" : "paradas") en \(days) \(days == 1 ? "día" : "días")"
    }

    private func mapCard(_ stops: [Stop]) -> some View {
        let files = model.files
        let animated = model.motion.enabled && !reduceMotion
        return TripMap(
            stops: stops, focusDay: focusDay, thumbnail: { files.thumbnail($0) },
            animated: animated, reveal: animated && model.motion.shouldPlay("route"),
            revealed: { model.motion.markPlayed("route") },
            selected: $selected, crowd: $crowd, failed: $failed, dark: colorScheme == .dark)
            .frame(height: 380)
            .overlay { folds }
            .overlay(alignment: .top) {
                if failed || offline {
                    Text("Sin conexión: puede faltar el fondo del mapa.")
                        .appFont(.bold, 14)
                        .foregroundStyle(Theme.onSun)
                        .padding(10)
                        .background(Theme.sun, in: RoundedRectangle(cornerRadius: 8))
                        .padding(8)
                        .padding(.trailing, 32)
                }
            }
            .padding(8)
            .padding(.bottom, 20)
            // Printed on the sheet, which stays paper at night.
            .overlay(alignment: .bottom) {
                Text("OpenFreeMap © OpenMapTiles · Datos de OpenStreetMap")
                    .appFont(.bold, 11)
                    .foregroundStyle(Theme.onPhotoFrame)
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
                    .padding(.horizontal, 8)
                    .padding(.bottom, 7)
            }
            // The sheet is slightly crooked; the map itself stays straight.
            .background {
                Rectangle()
                    .fill(Theme.photoFrame)
                    .shadow(color: Theme.shadow.opacity(0.18), radius: 9, y: 8)
                    .rotationEffect(.degrees(-0.8))
            }
    }

    /// The creases of a map folded in three and then in half. Only paint: no touches, no words
    /// for VoiceOver, too faint to hide a name.
    private var folds: some View {
        Canvas { context, size in
            let shade = Color(hex: "#16302B").opacity(0.08)
            let light = Color.white.opacity(0.2)
            for x in [size.width / 3, size.width * 2 / 3] {
                context.fill(Path(CGRect(x: x - 1, y: 0, width: 1, height: size.height)), with: .color(shade))
                context.fill(Path(CGRect(x: x, y: 0, width: 1, height: size.height)), with: .color(light))
            }
            let y = size.height / 2
            context.fill(Path(CGRect(x: 0, y: y - 1, width: size.width, height: 1)), with: .color(shade))
            context.fill(Path(CGRect(x: 0, y: y, width: size.width, height: 1)), with: .color(light))
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    private func crowdCard(_ stops: [Stop]) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text("\(stops.count) paradas aquí").appFont(.title, 19)
                Spacer()
                Button("Cerrar") { crowd = [] }.frame(minHeight: 44)
            }
            ForEach(stops) { stop in
                Button {
                    selected = stop.number
                    crowd = []
                } label: {
                    HStack(spacing: 12) {
                        Text("Día \(stop.dayNumber)").foregroundStyle(Theme.berryAccent)
                        Text(stop.name ?? CalendarDay.full(stop.day)).multilineTextAlignment(.leading)
                        Spacer()
                    }
                    .frame(minHeight: 44)
                }
                .buttonStyle(.pressable)
            }
        }
        .appFont(.bold, 16)
        .foregroundStyle(Theme.ink)
        .padding(14)
        .background(Theme.card, in: RoundedRectangle(cornerRadius: 12))
    }

    private func stopCard(_ stop: Stop) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Día \(stop.dayNumber) · \(stop.name ?? CalendarDay.full(stop.day))").appFont(.title, 19)
                .foregroundStyle(Theme.ink)
            Button("Abrir en Mapas") {
                if let url = MapLinks.apple(lat: stop.lat, lng: stop.lng, name: stop.name) { openURL(url) }
            }
            .frame(minHeight: 44)
            Button("Abrir en Google Maps") {
                if let url = MapLinks.google(lat: stop.lat, lng: stop.lng) { openURL(url) }
            }
            .frame(minHeight: 44)
        }
        .appFont(.bold, 16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(Theme.card, in: RoundedRectangle(cornerRadius: 12))
    }

    private func dayRow(_ day: String, stops: [Stop]) -> some View {
        let number = (state.days.firstIndex(of: day) ?? 0) + 1
        let names = stops.compactMap(\.name)
        let title = names.isEmpty ? CalendarDay.weekday(day) : names.joined(separator: " y ")
        let photos = stops.reduce(0) { $0 + $1.photoMediaIds.count }
        return Button {
            focusDay = focusDay == day ? nil : day
        } label: {
            HStack(spacing: 14) {
                VStack {
                    Text("Día \(number)").appFont(.bold, 15).foregroundStyle(Theme.berryAccent)
                    Text(CalendarDay.short(day)).appFont(.bold, 15)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).appFont(.bold, 16).lineLimit(2)
                    Text("\(stops.count) \(stops.count == 1 ? "parada" : "paradas") · \(photos) \(photos == 1 ? "foto" : "fotos")")
                        .appFont(.bold, 13).foregroundStyle(Theme.muted)
                }
                .multilineTextAlignment(.leading)
                Spacer()
            }
            .foregroundStyle(Theme.ink)
            .padding(14)
            .background(Theme.card, in: RoundedRectangle(cornerRadius: 12))
            .overlay {
                if focusDay == day { RoundedRectangle(cornerRadius: 12).stroke(Theme.tealAccent, lineWidth: 2) }
            }
        }
        .buttonStyle(.pressable)
        .accessibilityHint("Encuadra el mapa en este día")
    }
}

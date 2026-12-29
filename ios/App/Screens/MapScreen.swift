import CarlosCore
import SwiftUI

struct MapScreen: View {
    let state: TripState
    @Binding var sheet: TripSheet?
    @Environment(AppModel.self) var model
    @Environment(\.openURL) var openURL
    @State var selected: Int?
    @State var focusDay: String?
    @State var failed = false
    @Environment(\.accessibilityReduceMotion) var reduceMotion

    var body: some View {
        let stops = Stops.of(state)
        ScrollView {
            VStack(spacing: 14) {
                ScreenHeader(title: "El mapa plegado", subtitle: subtitle(stops))
                mapCard(stops)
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
            selected: $selected, failed: $failed)
            .frame(height: 380)
            .overlay(alignment: .top) {
                if failed {
                    Text("Sin conexión: el mapa de fondo no se puede cargar.")
                        .appFont(.bold, 14)
                        .padding(10)
                        .background(Theme.sun, in: RoundedRectangle(cornerRadius: 8))
                        .padding(8)
                }
            }
            .overlay(alignment: .bottomTrailing) {
                Text("OpenFreeMap © OpenMapTiles · Datos de OpenStreetMap")
                    .font(.system(size: 10))
                    .foregroundStyle(Theme.ink)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(.white.opacity(0.85))
                    .padding(.trailing, 36)
                    .allowsHitTesting(false)
            }
            .padding(8)
            .background(.white)
            .shadow(color: Theme.ink.opacity(0.18), radius: 9, y: 8)
    }

    private func stopCard(_ stop: Stop) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("\(stop.number). \(stop.name ?? CalendarDay.full(stop.day))").appFont(.title, 19)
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
        .background(.white, in: RoundedRectangle(cornerRadius: 12))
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
                    Text("Día \(number)").appFont(.bold, 15).foregroundStyle(Theme.berry)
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
            .background(.white, in: RoundedRectangle(cornerRadius: 12))
            .overlay {
                if focusDay == day { RoundedRectangle(cornerRadius: 12).stroke(Theme.teal, lineWidth: 2) }
            }
        }
        .buttonStyle(.pressable)
        .accessibilityHint("Encuadra el mapa en este día")
    }
}

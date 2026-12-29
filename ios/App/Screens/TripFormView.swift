import CarlosCore
import CarlosStore
import SwiftUI

struct MemberDraft: Identifiable, Equatable {
    var id: String
    var name: String
    var color: String
    var isNew: Bool
}

/// Creates a trip, or edits the open one.
struct TripFormView: View {
    struct Fields: Equatable {
        var name, currency: String
        var start, end: Date
        var members: [MemberDraft]
    }

    let editing: Bool
    @Environment(AppModel.self) var model
    @Environment(\.dismiss) var dismiss
    @State var name = ""
    @State var start = Date()
    @State var end = Date()
    @State var currency = "EUR"
    @State var members: [MemberDraft] = []
    @State var removed: [String] = []
    @State var myId = ""
    /// The group of a new trip, chosen only when there is more than one.
    @State var groupId: String?
    @State var loaded = false
    @State var confirmingDelete = false
    @State var confirmingDiscard = false
    /// The fields as the form opened.
    @State var initial: Fields?

    var fields: Fields {
        Fields(name: name, currency: currency, start: start, end: end, members: members)
    }
    private var dirty: Bool { initial != nil && initial != fields }

    private var trimmedName: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var valid: Bool {
        !trimmedName.isEmpty && members.allSatisfy { !$0.name.trimmingCharacters(in: .whitespaces).isEmpty }
    }

    /// Once there are expenses or tickets, their exchange rates refer to this currency.
    private var currencyLocked: Bool {
        guard editing, let state = model.tripState else { return false }
        return !state.expenses.isEmpty || !state.receipts.isEmpty
    }

    var body: some View {
        NavigationStack {
            Form {
                Group {
                    Section("Viaje") {
                        TextField("Nombre del viaje", text: $name)
                        DatePicker("Desde", selection: $start, displayedComponents: .date)
                        DatePicker("Hasta", selection: $end, in: start..., displayedComponents: .date)
                        CurrencyPicker(title: "Moneda de las cuentas", selection: $currency)
                            .disabled(currencyLocked)
                        if !editing && model.groups.count > 1 {
                            Picker("Grupo del viaje", selection: $groupId) {
                                ForEach(model.groups) { status in
                                    Text(verbatim: status.group.name).tag(Optional(status.id))
                                }
                            }
                        }
                    }
                    membersSection
                    if editing {
                        Section {
                            Button("Borrar el viaje", role: .destructive) { confirmingDelete = true }
                        }
                    }
                }
                .listRowBackground(Theme.cardRaised)
            }
            .themedForm()
            .navigationTitle(editing ? "Editar viaje" : "Nuevo viaje")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancelar") { if dirty { confirmingDiscard = true } else { dismiss() } }
                        .discardConfirmation(isPresented: $confirmingDiscard) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Guardar") { save() }.disabled(!valid)
                        .tint(Theme.teal)
                }
            }
            .confirmationDialog("¿Borrar este viaje?", isPresented: $confirmingDelete, titleVisibility: .visible) {
                Button("Borrar el viaje", role: .destructive) { deleteTrip() }
            }
            .onAppear(perform: load)
        }
        .interactiveDismissDisabled(dirty)
    }

    private var membersSection: some View {
        Section {
            ForEach($members) { $member in
                HStack {
                    Circle().fill(Color(hex: member.color)).frame(width: 20, height: 20)
                        .overlay { Circle().stroke(Theme.memberRing, lineWidth: 1) }
                        .accessibilityHidden(true)
                    TextField("Nombre", text: $member.name)
                    if member.id == myId {
                        Text("Tú").foregroundStyle(Theme.muted)
                    } else if !(model.tripState?.isMemberInUse(member.id) ?? false) {
                        Button {
                            if !member.isNew { removed.append(member.id) }
                            members.removeAll { $0.id == member.id }
                        } label: {
                            Image(systemName: "minus.circle.fill").frame(width: 44, height: 44)
                        }
                        .buttonStyle(.borderless)
                        .foregroundStyle(Theme.berryAccent)
                        .accessibilityLabel("Quitar a \(member.name)")
                    }
                }
            }
            Button("Añadir persona") {
                let color = Theme.memberColors[members.count % Theme.memberColors.count]
                members.append(MemberDraft(id: newID(), name: "", color: color, isNew: true))
            }
        } header: {
            Text("Quién viaja")
        } footer: {
            Text("Quien aparece en algún gasto no se puede quitar.")
        }
    }

    private func load() {
        guard !loaded else { return }
        loaded = true
        groupId = model.groups.first?.id
        defer { initial = fields }
        if editing, let state = model.tripState {
            let trip = state.trip.value
            name = trip.name
            start = CalendarDay(trip.startDate)?.date() ?? Date()
            end = CalendarDay(trip.endDate)?.date() ?? start
            currency = trip.baseCurrency
            members = state.members.map {
                MemberDraft(id: $0.id, name: $0.value.name, color: $0.value.color, isNew: false)
            }
            myId = state.myMemberId
        } else if let profile = model.profile {
            myId = newID()
            members = [MemberDraft(id: myId, name: profile.name, color: profile.color, isNew: true)]
        }
    }

    private func save() {
        let tripId = editing ? (model.tripState?.trip.id ?? newID()) : newID()
        let trip = Trip(
            name: trimmedName,
            startDate: CalendarDay(date: start, timeZone: .current).text,
            endDate: CalendarDay(date: max(start, end), timeZone: .current).text,
            baseCurrency: currency,
            closedAt: editing ? model.tripState?.trip.value.closedAt : nil)
        let existing = model.tripState?.membersById ?? [:]
        let group = editing ? nil : groupId ?? model.groups.first?.id
        let saved = model.save(newTrip: group.map { (id: tripId, group: $0) }) {
            var changes = [try Change.put(EntityType.trip, tripId: tripId, id: tripId, trip)]
            for member in members {
                let value = Member(name: member.name.trimmingCharacters(in: .whitespaces), color: member.color)
                if member.isNew || existing[member.id] != value {
                    changes.append(try .put(EntityType.member, tripId: tripId, id: member.id, value))
                }
            }
            changes += removed.map { Change.delete(EntityType.member, tripId: tripId, id: $0) }
            // A new trip starts with the categories of the latest one of its group, and of no other.
            if !editing, let latest = try model.store.trips(group: group).first, let previous = try model.store.tripState(latest.id) {
                for (id, category) in previous.categories.copy(newId: { _ in newID() }) {
                    changes.append(try .put(EntityType.category, tripId: tripId, id: id, category))
                }
            }
            return changes
        }
        guard saved else { return }
        if !editing {
            do {
                try model.store.setMyMember(tripId: tripId, memberId: myId)
            } catch {
                model.report("El viaje se ha creado, pero no se ha podido recordar quién eres en él.")
            }
            model.tab = .diario
            model.path = [tripId]
        }
        dismiss()
    }

    private func deleteTrip() {
        guard let trip = model.tripState?.trip else { return }
        if model.delete(EntityType.trip, tripId: trip.id, id: trip.id) {
            dismiss()
            model.path = []
        }
    }
}

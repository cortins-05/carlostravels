import CarlosCore
import SwiftUI

/// The lines of a ticket, on a slip of paper taped to the page. The total stays what it was:
/// whatever the lines do not add up to is shown as "Sin desglosar".
struct BreakdownView: View {
    @Binding var items: [ExpenseItem]
    let title: String
    let currency: String
    /// Nil while the amount of the expense is not a valid number.
    let total: Int64?
    let category: String
    /// The members taking part in the expense.
    let people: [CarlosCore.Record<Member>]
    let playKey: String
    @Environment(AppModel.self) var model
    @Environment(\.dismiss) var dismiss
    @Environment(\.accessibilityReduceMotion) var reduceMotion
    @State var expanded: String?

    private var participantIds: [String] { people.map(\.id) }
    private var difference: Int64 { (total ?? 0) - items.reduce(0) { $0 + $1.amountMinor } }

    /// What each one consumes, in the currency of the ticket.
    private var shares: [String: Int64] {
        guard let total, !items.isEmpty else { return [:] }
        let expense = Expense(
            authorId: "", payerId: "", title: "", amountMinor: total, currency: currency, day: "",
            participantIds: participantIds, items: items)
        return Ledger.shares(expense, baseCurrency: currency) ?? [:]
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 16) {
                HStack(alignment: .top) {
                    ScreenHeader(title: "Desglose", subtitle: title.isEmpty ? "Toca una línea para cambiarla" : title)
                    Button("Listo") { dismiss() }
                        .buttonStyle(ActionButtonStyle(fill: Theme.teal))
                }
                slip
                if total != nil, !items.isEmpty, difference != 0 {
                    Text("Sin desglosar: \(Money.format(difference, currency: currency))")
                        .appFont(.hand, 24).foregroundStyle(Theme.berryAccent)
                        .monospacedDigit()
                        .rotationEffect(.degrees(-2))
                        .frame(maxWidth: .infinity, alignment: .trailing)
                }
                let parts = shares
                if !parts.isEmpty { eachOne(parts) }
            }
            .padding(20)
        }
        .background(Theme.paper)
        .scrollDismissesKeyboard(.interactively)
    }

    private var slip: some View {
        let fresh = model.motion.shouldPlay(playKey)
        return VStack(alignment: .leading, spacing: 0) {
            if items.isEmpty {
                Text("Todavía no hay líneas. Añade lo que pone el ticket.")
                    .appFont(.body, 15).foregroundStyle(Theme.muted)
                    .padding(.vertical, 8)
            }
            ForEach($items) { $item in
                let index = items.firstIndex { $0.id == item.id } ?? 0
                Entrance(
                    .ticket, fresh: fresh,
                    delay: MotionTiming.afterSheet
                        + Stagger.delay(index: index, count: items.count, total: 0.7, item: MotionTiming.expense)
                ) { _ in
                    line($item)
                }
                .transition(Motion.peel(reduceMotion: reduceMotion))
            }
            Button {
                let item = ExpenseItem(id: newID(), name: "", amountMinor: 0)
                items.append(item)
                expanded = item.id
            } label: {
                Label("Añadir línea", systemImage: "plus")
                    .appFont(.bold, 15).foregroundStyle(Theme.tealAccent)
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.pressable)
            .disabled(items.count >= Itemization.maxLines)
            if let total {
                Theme.ink.frame(height: 2)
                HStack(alignment: .firstTextBaseline) {
                    Text("Total").appFont(.bold, 15)
                    Spacer()
                    Text(Money.format(total, currency: currency)).appFont(.title, 28).monospacedDigit()
                }
                .padding(.top, 8)
                .accessibilityElement(children: .combine)
            }
        }
        .foregroundStyle(Theme.ink)
        .padding(16)
        .background(Theme.card)
        .overlay(alignment: .top) { Tape().offset(y: -9) }
        .shadow(color: Theme.shadow.opacity(0.14), radius: 8, y: 6)
        .animation(Motion.remove, value: items.map(\.id))
        .onAppear { model.motion.markPlayed(playKey) }
    }

    private func line(_ item: Binding<ExpenseItem>) -> some View {
        let value = item.wrappedValue
        let open = expanded == value.id
        let chosen = Itemization.participants(of: value, in: participantIds)
        return VStack(alignment: .leading, spacing: 8) {
            Button {
                withAnimation(reduceMotion ? Motion.fade : Motion.card) { expanded = open ? nil : value.id }
            } label: {
                HStack(alignment: .top, spacing: 8) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text((value.quantity.map { "\($0) × " } ?? "") + (value.name.isEmpty ? "Línea nueva" : value.name))
                            .appFont(.body, 15)
                            .multilineTextAlignment(.leading)
                        HStack(spacing: 5) {
                            ForEach(people.filter { chosen.contains($0.id) }) { person in
                                MemberDot(member: person.value, size: 22)
                            }
                        }
                    }
                    Spacer()
                    VStack(alignment: .trailing, spacing: 2) {
                        Text(Money.formatNumber(value.amountMinor, currency: currency))
                            .appFont(.bold, 15).monospacedDigit()
                        if value.amountMinor == 0 {
                            Text("Revisar").appFont(.hand, 19).foregroundStyle(Theme.berryAccent)
                        }
                    }
                }
                .frame(minHeight: 48)
                .contentShape(Rectangle())
            }
            .buttonStyle(.pressable)
            .accessibilityIdentifier("line")
            .accessibilityHint("Cambiar la línea y quién la consumió")
            if open {
                LineEditor(item: item, currency: currency, fallbackCategory: category, people: people) {
                    items.removeAll { $0.id == value.id }
                }
            }
            Theme.dotted.frame(height: 1)
        }
    }

    private func eachOne(_ shares: [String: Int64]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("A cada uno").appFont(.title, 19).accessibilityAddTraits(.isHeader)
            ForEach(people) { person in
                HStack(spacing: 8) {
                    MemberDot(member: person.value)
                    Text(person.value.name).appFont(.bold, 16)
                    Spacer()
                    Text(Money.format(shares[person.id] ?? 0, currency: currency))
                        .appFont(.bold, 16).monospacedDigit()
                }
                .frame(minHeight: 32)
                .accessibilityElement(children: .combine)
            }
        }
        .foregroundStyle(Theme.onSun)
        .padding(16)
        .background(Theme.sun, in: RoundedRectangle(cornerRadius: 4))
    }
}

/// Name, amount, category and who had it, written on the slip itself.
private struct LineEditor: View {
    @Binding var item: ExpenseItem
    let currency: String
    let fallbackCategory: String
    let people: [CarlosCore.Record<Member>]
    let delete: () -> Void
    @State var amount: String
    @State var discount: Bool

    init(
        item: Binding<ExpenseItem>, currency: String, fallbackCategory: String,
        people: [CarlosCore.Record<Member>], delete: @escaping () -> Void
    ) {
        _item = item
        self.currency = currency
        self.fallbackCategory = fallbackCategory
        self.people = people
        self.delete = delete
        let value = item.wrappedValue.amountMinor
        _amount = State(initialValue: value == 0 ? "" : Money.input(abs(value), currency: currency))
        _discount = State(initialValue: value < 0)
    }

    private var participantIds: [String] { people.map(\.id) }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            field(TextField("Qué es", text: $item.name))
            HStack(spacing: 8) {
                field(TextField("Importe", text: $amount).keyboardType(.decimalPad).monospacedDigit())
                Button {
                    discount.toggle()
                } label: {
                    pill("Descuento", selected: discount)
                }
                .buttonStyle(.pressable)
                .accessibilityAddTraits(discount ? .isSelected : [])
            }
            Menu {
                Picker("Categoría", selection: Binding(
                    get: { item.category ?? "" },
                    set: { item.category = $0.isEmpty ? nil : $0 })
                ) {
                    Text("La del gasto").tag("")
                    ForEach(ExpenseCategory.allCases, id: \.rawValue) { Text($0.spanishName).tag($0.rawValue) }
                }
            } label: {
                let code = item.category ?? fallbackCategory
                pill(ExpenseCategory(rawValue: code)?.spanishName ?? "Categoría", selected: false)
            }
            Text("Quién lo consumió").appFont(.bold, 13).foregroundStyle(Theme.muted)
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 64))], spacing: 8) {
                ForEach(people) { person in
                    chooser(person)
                }
            }
            Button("Borrar línea", role: .destructive, action: delete)
                .appFont(.bold, 15).foregroundStyle(Theme.berryAccent)
                .frame(minHeight: 44)
                .buttonStyle(.pressable)
        }
        .padding(.bottom, 4)
        .onChange(of: amount) { update() }
        .onChange(of: discount) { update() }
    }

    private func update() {
        let value = Money.parse(amount, currency: currency) ?? 0
        item.amountMinor = discount ? -value : value
    }

    private func field(_ content: some View) -> some View {
        content.appFont(.body, 16)
            .padding(.horizontal, 12)
            .frame(minHeight: 44)
            .background(Theme.paper, in: RoundedRectangle(cornerRadius: 8))
    }

    private func pill(_ text: String, selected: Bool) -> some View {
        Text(text).appFont(.bold, 14)
            .foregroundStyle(selected ? Theme.onFill : Theme.tealAccent)
            .padding(.horizontal, 14)
            .frame(minHeight: 44)
            .background(selected ? Theme.teal : Theme.card, in: Capsule())
            .overlay { Capsule().stroke(Theme.tealAccent, lineWidth: 2) }
    }

    /// At least one person keeps every line; choosing everyone is the same as not choosing.
    private func chooser(_ person: CarlosCore.Record<Member>) -> some View {
        let chosen = Itemization.participants(of: item, in: participantIds)
        let selected = chosen.contains(person.id)
        return Button {
            var next = chosen
            if selected { next.remove(person.id) } else { next.insert(person.id) }
            guard !next.isEmpty else { return }
            item.participantIds = next.count == participantIds.count ? nil : next.sorted()
        } label: {
            VStack(spacing: 2) {
                MemberDot(member: person.value, selected: selected, size: 40)
                Text(person.value.name).appFont(.bold, 12).foregroundStyle(Theme.ink).lineLimit(1)
            }
            .frame(maxWidth: .infinity, minHeight: 60)
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressable)
        .accessibilityLabel(person.value.name)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

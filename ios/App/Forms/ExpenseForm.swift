import CarlosCore
import CarlosStore
import SwiftUI

/// What the expense form starts with: an existing expense, a ticket, or nothing.
struct ExpenseDraft {
    var recordId: String?
    var expense: Expense?
    var receipt: CarlosCore.Record<Receipt>?
    var proposal: ReceiptReading?
    var day: String

    init(day: String) { self.day = day }

    init(record: CarlosCore.Record<Expense>) {
        recordId = record.id
        expense = record.value
        day = record.value.day
    }

    init(receipt: CarlosCore.Record<Receipt>, proposal: ReceiptReading?) {
        self.receipt = receipt
        self.proposal = proposal
        day = proposal?.date ?? receipt.value.day
    }
}

struct ExpenseForm: View {
    struct Fields: Equatable {
        var title, amount, currency, rate, category, day, payerId: String
        var participants: Set<String>
        var items: [ExpenseItem]
        var drafts: [Categories.Item]
    }

    let draft: ExpenseDraft
    @Environment(AppModel.self) var model
    @State var title = ""
    @State var amount = ""
    @State var currency = "EUR"
    @State var rate = ""
    @State var category = ""
    @State var day = ""
    @State var payerId = ""
    @State var participants: Set<String> = []
    @State var items: [ExpenseItem] = []
    /// Categories proposed or typed here; created only when the expense is saved.
    @State var drafts: [Categories.Item] = []
    @State var showingBreakdown = false
    @State var loaded = false
    /// The fields as the form opened.
    @State var initial: Fields?
    /// Fields of a read ticket shown so far; they appear one after another.
    @State var filled: Int?
    @Environment(\.accessibilityReduceMotion) var reduceMotion

    private var base: String { model.tripState?.trip.value.baseCurrency ?? "EUR" }
    private var amountMinor: Int64? { Money.parse(amount, currency: currency) }
    private var rateText: String? { currency == base ? "1" : Money.parseRate(rate) }
    private var trimmed: String { title.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var mediaId: String? { draft.receipt?.value.mediaId ?? draft.expense?.receiptMediaId }

    var fields: Fields {
        Fields(
            title: title, amount: amount, currency: currency, rate: rate, category: category, day: day,
            payerId: payerId, participants: participants, items: items,
            drafts: drafts)
    }

    private var canSave: Bool {
        !trimmed.isEmpty && (amountMinor ?? 0) > 0 && rateText != nil && !payerId.isEmpty
            && !participants.isEmpty && !category.isEmpty
    }

    var body: some View {
        EditScaffold(
            title: draft.recordId != nil ? "Gasto" : (draft.receipt != nil ? "Confirmar ticket" : "Nuevo gasto"),
            canSave: canSave, deleteLabel: draft.recordId == nil ? nil : "Borrar el gasto",
            dirty: initial != nil && initial != fields, save: save, delete: delete
        ) {
            if let mediaId {
                Section("Ticket") {
                    TicketImage(url: model.files.reduced(mediaId))
                }
            }
            amountSection
            breakdownSection
            peopleSection
        }
        .onAppear(perform: load)
    }

    /// Faint, never invisible: every field can be touched from the start.
    private func fieldOpacity(_ index: Int) -> Double {
        filled.map { index < $0 ? 1 : 0.05 } ?? 1
    }

    /// Only the first time the reading of a ticket is opened.
    private func startFilling() {
        guard let receipt = draft.receipt, draft.proposal != nil, !reduceMotion,
              model.motion.shouldPlay("fields:\(receipt.id)")
        else { return }
        model.motion.markPlayed("fields:\(receipt.id)")
        filled = 0
        Task {
            for count in 1...5 {
                try? await Task.sleep(for: .seconds(MotionTiming.field))
                withAnimation(Motion.fade) { filled = count }
            }
        }
    }

    private var amountSection: some View {
        Section {
            TextField("Concepto", text: $title).opacity(fieldOpacity(0))
            TextField("Importe", text: $amount).keyboardType(.decimalPad).opacity(fieldOpacity(1))
            CurrencyPicker(title: "Moneda", selection: Binding(get: { currency }, set: { changeCurrency(to: $0) }))
                .opacity(fieldOpacity(2))
            if currency != base {
                TextField("Cuántos \(base) es 1 \(currency)", text: $rate).keyboardType(.decimalPad)
            }
            HStack {
                Text("Categoría")
                Spacer()
                CategoryMenu(selection: $category, drafts: $drafts, emptyLabel: "Elegir", offersEmpty: false)
            }
            .opacity(fieldOpacity(3))
            DayPicker(title: "Día", day: $day).opacity(fieldOpacity(4))
        } footer: {
            if draft.proposal != nil {
                Text("Leído del ticket. Compruébalo antes de guardar: lo dudoso está en blanco.")
            }
        }
    }

    /// The total first; its lines, one tap below.
    private var breakdownSection: some View {
        Section {
            Button {
                showingBreakdown = true
            } label: {
                Label(items.isEmpty ? "Añadir desglose" : "Ver desglose", systemImage: "list.bullet.rectangle")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(ActionButtonStyle(fill: Theme.cardRaised, text: Theme.tealAccent))
            .accessibilityIdentifier("breakdown")
            .listRowInsets(EdgeInsets())
            .listRowBackground(Color.clear)
            .sheet(isPresented: $showingBreakdown) {
                BreakdownView(
                    items: $items, title: trimmed, currency: currency, total: amountMinor, category: category,
                    people: (model.tripState?.members ?? []).filter { participants.contains($0.id) },
                    drafts: $drafts,
                    playKey: "lines:\(draft.recordId ?? draft.receipt?.id ?? "new")")
            }
        } footer: {
            if let amountMinor, !items.isEmpty {
                let difference = amountMinor - items.reduce(0) { $0 + $1.amountMinor }
                if difference != 0 {
                    Text("Sin desglosar: \(Money.format(difference, currency: currency))")
                        .appFont(.hand, 19).foregroundStyle(Theme.berryAccent)
                }
            }
        }
    }

    /// The lines keep the figures written on them when the number of decimals changes.
    private func changeCurrency(to new: String) {
        let change = Money.decimals(new) - Money.decimals(currency)
        for index in items.indices {
            var value = items[index].amountMinor
            for _ in 0..<abs(change) { value = change > 0 ? value * 10 : value / 10 }
            items[index].amountMinor = min(max(value, -Money.maxMinor), Money.maxMinor)
        }
        currency = new
    }

    private var peopleSection: some View {
        Section("Quién") {
            Picker("Pagó", selection: $payerId) {
                ForEach(model.tripState?.members ?? []) { member in
                    Text(member.value.name).tag(member.id)
                }
            }
            ForEach(model.tripState?.members ?? []) { member in
                Toggle("Participa \(member.value.name)", isOn: Binding(
                    get: { participants.contains(member.id) },
                    set: { on in
                        if on { participants.insert(member.id) } else { participants.remove(member.id) }
                    }))
            }
        }
    }

    private func load() {
        guard !loaded, let state = model.tripState else { return }
        loaded = true
        defer { initial = fields }
        startFilling()
        day = draft.day
        currency = base
        payerId = state.myMemberId
        participants = Set(state.members.map(\.id))
        items = draft.expense?.items ?? []
        if let expense = draft.expense {
            title = expense.title
            currency = expense.currency
            amount = Money.input(expense.amountMinor, currency: expense.currency)
            rate = expense.currency == base ? "" : expense.rateToBase
            category = expense.category
            payerId = expense.payerId
            participants = Set(expense.participantIds)
        } else if let proposal = draft.proposal {
            title = proposal.merchant ?? ""
            currency = proposal.currency ?? base
            amount = proposal.amountMinor.map { Money.input($0, currency: currency) } ?? ""
            let prepared = state.categories.prepare(
                category: proposal.category, suggested: proposal.suggestedCategory, items: proposal.items,
                newId: newID)
            category = prepared.category
            items = prepared.items ?? []
            drafts = prepared.drafts
            payerId = draft.receipt?.value.authorId ?? state.myMemberId
        } else {
            if let author = draft.receipt?.value.authorId { payerId = author }
            category = Categories.otherId
        }
    }

    private func save() -> Bool {
        guard let state = model.tripState, let amountMinor, let rateText else { return false }
        // A line left blank is not a line.
        let lines = items.filter { !$0.name.trimmingCharacters(in: .whitespaces).isEmpty || $0.amountMinor != 0 }
        let expense = Expense(
            authorId: draft.expense?.authorId ?? state.myMemberId, payerId: payerId, title: trimmed,
            amountMinor: amountMinor, currency: currency, rateToBase: rateText, category: category,
            day: day, participantIds: participants.sorted(), receiptMediaId: mediaId,
            items: lines.isEmpty ? nil : lines)
        // The new categories and the expense go in the same transaction.
        let (stored, create) = state.categories.commit(expense, drafts: drafts)
        let saved = model.save {
            try create.map { try Change.put(EntityType.category, tripId: state.trip.id, id: $0.id, $0.value) }
                + [.put(EntityType.expense, tripId: state.trip.id, id: draft.recordId ?? newID(), stored)]
        }
        if saved && draft.recordId == nil && draft.receipt != nil { model.stampDone() }
        return saved
    }

    private func delete() -> Bool {
        guard let id = draft.recordId, let tripId = model.openTripId else { return false }
        return model.delete(EntityType.expense, tripId: tripId, id: id)
    }
}

private struct TicketImage: View {
    let url: URL
    @State var image: UIImage?

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image).resizable().scaledToFit().frame(maxHeight: 320)
                    .accessibilityLabel("Foto del ticket")
            } else {
                Text("La foto del ticket no está en este iPhone.").foregroundStyle(Theme.muted)
            }
        }
        .task(id: url) { image = await ImageLoader.load(url, maxPixel: 1400) }
    }
}

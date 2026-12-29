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
    /// What was read on the ticket, to mark what is missing; nil without a ticket or not yet.
    @State var reading: ReceiptProposal?
    @State var looking = false
    /// The fields the person has used: nothing that arrives later replaces them.
    @State var touched: Set<String> = []
    /// The day of the rate filled in by itself; nil when there is none.
    @State var rateDate: String?
    /// The currency whose decimals the lines are written with: the last valid one.
    @State var linesCurrency = "EUR"
    @State var enlarged = false
    @Environment(\.accessibilityReduceMotion) var reduceMotion

    private var base: String { model.tripState?.trip.value.baseCurrency ?? "EUR" }
    /// A figure without a currency was counted in the trip's.
    private var counted: String { Money.isCurrency(currency) ? currency : base }
    private var amountMinor: Int64? { Money.parse(amount, currency: counted) }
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
        !trimmed.isEmpty && (amountMinor ?? 0) > 0 && Money.isCurrency(currency) && rateText != nil
            && !payerId.isEmpty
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
                    if let id = draft.receipt?.id, let note = model.readingNote(id)?.note {
                        ReadingLine(note: note)
                    }
                    Button { enlarged = true } label: { TicketImage(url: model.files.reduced(mediaId)) }
                        .buttonStyle(.plain)
                        .accessibilityHint("Ver el ticket en grande")
                        .fullScreenCover(isPresented: $enlarged) {
                            OriginalViewer(url: model.files.reduced(mediaId))
                        }
                }
            }
            amountSection
            breakdownSection
            peopleSection
        }
        .onAppear(perform: load)
        .task(id: "\(currency) \(day)") { await fillRate() }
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
            TextField("Concepto", text: used("title", $title)).opacity(fieldOpacity(0))
            if let reading, reading.merchant == nil, !touched.contains("title") { review(Self.unread) }
            TextField("Importe", text: used("amount", $amount)).keyboardType(.decimalPad).opacity(fieldOpacity(1))
            if let reading, !touched.contains("amount") {
                if reading.amountMinor == nil {
                    review(Self.unread)
                } else if reading.doubtfulTotal {
                    review("Revisar: en el ticket se leen importes distintos")
                }
            }
            currencyRows
            HStack {
                Text("Categoría")
                Spacer()
                CategoryMenu(
                    selection: used("category", $category), drafts: $drafts, emptyLabel: "Elegir",
                    offersEmpty: false)
            }
            .opacity(fieldOpacity(3))
            if let reading, reading.category == nil, reading.suggestedCategory == nil,
               !touched.contains("category") {
                review("Revisar: no se ha podido leer; se ha puesto «Otros»")
            }
            DayPicker(title: "Día", day: used("day", $day)).opacity(fieldOpacity(4))
            if let reading, reading.date == nil, !touched.contains("day") {
                review("Revisar: no se ha podido leer; se ha puesto el día de la foto")
            }
        } footer: {
            if draft.proposal != nil {
                Text("Leído del ticket. Compruébalo antes de guardar.")
            } else if looking {
                Text("Buscando datos en la foto…")
            } else if reading != nil {
                Text("Datos orientativos leídos sin IA: revísalos todos.")
            }
        }
    }

    @ViewBuilder private var currencyRows: some View {
        CurrencyPicker(
            title: "Moneda", selection: Binding(get: { currency }, set: { chooseCurrency($0) }),
            first: tripCurrencies)
            .opacity(fieldOpacity(2))
        TextField(
            "Otra moneda (código de 3 letras)",
            text: Binding(
                get: { currency },
                set: { chooseCurrency(String($0.filter(\.isLetter).prefix(3)).uppercased()) }))
            .textInputAutocapitalization(.characters)
            .autocorrectionDisabled()
        if let reading, reading.currency == nil, !touched.contains("currency") { review(Self.unread) }
        if currency != base && Money.isCurrency(currency) {
            TextField("Cuántos \(base) es 1 \(currency)", text: typedRate).keyboardType(.decimalPad)
            if let line = rateLine {
                Text(line).appFont(.bold, 15).foregroundStyle(Theme.ink)
            }
        }
    }

    private static let unread = "Revisar: no se ha podido leer"

    /// A field the reading could not fill: it must not pass for one it did.
    private func review(_ text: String) -> some View {
        Text(text).appFont(.body, 13).foregroundStyle(Theme.berryAccent)
    }

    private func used(_ name: String, _ value: Binding<String>) -> Binding<String> {
        Binding(
            get: { value.wrappedValue },
            set: {
                if $0 != value.wrappedValue { touched.insert(name) }
                value.wrappedValue = $0
            })
    }

    private var typedRate: Binding<String> {
        Binding(
            get: { rate },
            set: {
                if $0 != rate {
                    touched.insert("rate")
                    rateDate = nil
                }
                rate = $0
            })
    }

    private var tripCurrencies: [String] {
        let counts = Dictionary(grouping: model.tripState?.expenses ?? [], by: { $0.value.currency })
        return counts.sorted { ($0.value.count, $1.key) > ($1.value.count, $0.key) }.map(\.key) + [base]
    }

    private var rateLine: String? {
        guard let amountMinor, let rateText,
              let converted = Money.toBase(
                amountMinor: amountMinor, currency: currency, rateToBase: rateText, baseCurrency: base)
        else { return nil }
        let total = Money.format(converted, currency: base)
        guard let rateDate else { return "Son \(total)" }
        return "Cambio del \(CalendarDay.short(rateDate)) · \(Money.format(amountMinor, currency: currency)) = \(total)"
    }

    /// The rate of the day of the expense, unless one was typed or stored.
    private func fillRate() async {
        guard loaded, currency != base, Money.isCurrency(currency), !touched.contains("rate"),
              rate.isEmpty || rateDate != nil else { return }
        let asked = currency
        guard let found = await model.exchangeRates.rate(day: day, from: asked, to: base),
              !Task.isCancelled, asked == currency, !touched.contains("rate") else { return }
        rate = found.rate.replacingOccurrences(of: ".", with: ",")
        rateDate = found.date
        if touched.isEmpty { initial = fields }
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
                    items: $items, title: trimmed, currency: counted, total: amountMinor, category: category,
                    people: (model.tripState?.members ?? []).filter { participants.contains($0.id) },
                    drafts: $drafts,
                    playKey: "lines:\(draft.recordId ?? draft.receipt?.id ?? "new")")
            }
        } footer: {
            if let amountMinor, !items.isEmpty {
                let difference = amountMinor - items.reduce(0) { $0 + $1.amountMinor }
                if difference != 0 {
                    Text("Sin desglosar: \(Money.format(difference, currency: counted))")
                        .appFont(.hand, 19).foregroundStyle(Theme.berryAccent)
                }
            }
        }
    }

    private func chooseCurrency(_ new: String) {
        // Choosing the currency already there must not erase the rate.
        guard new != currency else { return }
        touched.insert("currency")
        currency = new
        // A rate for the other currency is not one for this.
        rate = ""
        rateDate = nil
        touched.remove("rate")
        rewriteLines(new)
    }

    /// The lines keep the figures written on them when the number of decimals changes.
    private func rewriteLines(_ new: String) {
        guard Money.isCurrency(new) else { return }
        let change = Money.decimals(new) - Money.decimals(linesCurrency)
        for index in items.indices {
            var value = items[index].amountMinor
            for _ in 0..<abs(change) { value = change > 0 ? value * 10 : value / 10 }
            items[index].amountMinor = min(max(value, -Money.maxMinor), Money.maxMinor)
        }
        linesCurrency = new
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
        linesCurrency = base
        payerId = state.myMemberId
        participants = Set(state.members.map(\.id))
        items = draft.expense?.items ?? []
        if let expense = draft.expense {
            title = expense.title
            currency = expense.currency
            linesCurrency = expense.currency
            amount = Money.input(expense.amountMinor, currency: expense.currency)
            rate = expense.currency == base ? "" : expense.rateToBase
            category = expense.category
            payerId = expense.payerId
            participants = Set(expense.participantIds)
        } else if let stored = draft.proposal {
            let doubtful = draft.receipt.flatMap { model.readingNote($0.id)?.doubtfulTotal } ?? false
            let proposal = ReceiptProposal(stored, doubtfulTotal: doubtful)
            reading = proposal
            title = proposal.merchant ?? ""
            // Not read is not the trip's currency: it is left to be chosen.
            currency = proposal.currency ?? ""
            linesCurrency = proposal.currency ?? base
            amount = proposal.amountMinor.map { Money.input($0, currency: proposal.currency ?? base) } ?? ""
            let prepared = state.categories.prepare(
                category: proposal.category, suggested: proposal.suggestedCategory, items: proposal.items,
                newId: newID)
            category = prepared.category.isEmpty ? Categories.otherId : prepared.category
            items = prepared.items ?? []
            drafts = prepared.drafts
            payerId = draft.receipt?.value.authorId ?? state.myMemberId
        } else {
            category = Categories.otherId
            if let receipt = draft.receipt {
                payerId = receipt.value.authorId
                currency = ""
                looking = true
                Task { await lookAtTicket(receipt) }
            }
        }
    }

    /// Without a reading by a model, the text of the photo fills what it can, on any iPhone.
    /// Nothing is published: the ticket stays pending until it is saved.
    private func lookAtTicket(_ receipt: CarlosCore.Record<Receipt>) async {
        let texts = await ReceiptOCR.texts(model.files.reduced(receipt.value.mediaId))
        guard let state = model.tripState else { return }
        // What a model did make out goes first.
        let partial = state.pending.first { $0.id == receipt.id }?.partial.map { ReceiptProposal($0) }
        let hint = ReceiptProposal.completed(
            partial, with: ReceiptTextParser.parse(texts: texts, baseCurrency: base), baseCurrency: base)
            ?? ReceiptProposal()
        if !touched.contains("title"), title.isEmpty { title = hint.merchant ?? "" }
        if !touched.contains("currency"), let code = hint.currency {
            currency = code
            rewriteLines(code)
        }
        // An amount only makes sense in its own currency.
        if !touched.contains("amount"), amount.isEmpty, let minor = hint.amountMinor,
           hint.currency == nil || hint.currency == currency {
            amount = Money.input(minor, currency: hint.currency ?? base)
        }
        if !touched.contains("day"), let date = hint.date { day = date }
        if !touched.contains("category"), hint.category != nil || hint.suggestedCategory != nil {
            let prepared = state.categories.prepare(
                category: hint.category, suggested: hint.suggestedCategory, items: nil, newId: newID)
            if !prepared.category.isEmpty { category = prepared.category }
            drafts += prepared.drafts
        }
        reading = hint
        looking = false
        if touched.isEmpty { initial = fields }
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

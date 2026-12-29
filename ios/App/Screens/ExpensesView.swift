import CarlosCore
import SwiftUI

struct ExpensesView: View {
    let state: TripState
    @Binding var sheet: TripSheet?
    @Environment(AppModel.self) var model
    @Environment(\.accessibilityReduceMotion) var reduceMotion

    private var base: String { state.trip.value.baseCurrency }

    private var subtitle: String {
        if state.totals.perPersonMinor != nil { return "Se reparte todo entre los \(state.members.count)" }
        return "Cada gasto entre quienes participan"
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 14) {
                ScreenHeader(title: "La cuenta", subtitle: subtitle)
                if !state.duplicatedReceipts.isEmpty {
                    Label("Hay un ticket confirmado dos veces. Revisa si el gasto está duplicado.",
                          systemImage: "exclamationmark.triangle")
                        .appFont(.bold, 14)
                        .padding(12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(Theme.sun, in: RoundedRectangle(cornerRadius: 8))
                }
                bill
                if !state.totals.transfers.isEmpty { settlement }
                PendingReceiptsSection(state: state, sheet: $sheet)
                Button {
                    sheet = .ticket
                } label: {
                    Label("Fotografiar un ticket", systemImage: "camera").frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle())
                Button {
                    sheet = .expense(ExpenseDraft(day: CalendarDay(date: Date(), timeZone: .current).text))
                } label: {
                    Label("Añadir gasto a mano", systemImage: "plus").frame(maxWidth: .infinity)
                }
                .buttonStyle(ActionButtonStyle(fill: .white, text: Theme.teal))
            }
            .padding(20)
        }
        .background(Theme.paper)
    }

    private var bill: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .firstTextBaseline) {
                Text("Total del viaje").appFont(.bold, 15)
                Spacer()
                total
            }
            .accessibilityElement(children: .combine)
            if let share = state.totals.perPersonMinor {
                Text("\(Money.format(share, currency: base)) por persona").appFont(.bold, 13)
                    .foregroundStyle(Theme.muted)
            }
            if !state.pending.isEmpty {
                Text("Tickets pendientes sin sumar: \(state.pending.count)").appFont(.bold, 13)
                    .foregroundStyle(Theme.berry)
            }
            if state.expenses.isEmpty {
                Text("Aún no hay gastos.").appFont(.body, 15).foregroundStyle(Theme.muted)
            }
            ForEach(state.expenses) { record in
                Entrance(
                    .ticket, fresh: model.motion.isFresh(record.id), delay: MotionTiming.afterSheet,
                    entered: { model.motion.entered(record.id) }
                ) { _ in
                    ExpenseLine(record: record, state: state) { sheet = .expense(ExpenseDraft(record: record)) }
                }
                .transition(Motion.peel(reduceMotion: reduceMotion))
            }
            if !state.expenses.isEmpty { paid }
        }
        .foregroundStyle(Theme.ink)
        .padding(16)
        .background(.white)
        .shadow(color: Theme.ink.opacity(0.14), radius: 8, y: 6)
        .animation(Motion.remove, value: state.expenses.map(\.id))
    }

    private var total: some View {
        let key = state.trip.id
        let value = state.totals.totalMinor
        return CountingAmount(
            target: value, currency: base, previous: model.motion.previousTotal(key, current: value),
            shownNow: { model.motion.showTotal(key, value) }
        )
        .appFont(.title, 34).minimumScaleFactor(0.5).lineLimit(1)
    }

    private var paid: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 76))], spacing: 8) {
            ForEach(state.members) { member in
                VStack {
                    Text("\(member.value.name) pagó").appFont(.bold, 13).foregroundStyle(Theme.muted)
                    Text(Money.formatNumber(state.totals.paidByMember[member.id] ?? 0, currency: base))
                        .appFont(.bold, 16)
                }
                .multilineTextAlignment(.center)
                .accessibilityElement(children: .combine)
            }
        }
        .padding(.top, 8)
    }

    private var settlement: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Para quedar en paz").appFont(.title, 19).accessibilityAddTraits(.isHeader)
            ForEach(state.totals.transfers, id: \.self) { transfer in
                HStack {
                    Text("\(state.name(of: transfer.fromId)) da a \(state.name(of: transfer.toId))")
                        .appFont(.bold, 16)
                    Spacer()
                    Text(Money.format(transfer.amountMinor, currency: base)).appFont(.bold, 16)
                }
                .frame(minHeight: 32)
                .accessibilityElement(children: .combine)
            }
        }
        .foregroundStyle(Theme.ink)
        .padding(16)
        .background(Theme.sun, in: RoundedRectangle(cornerRadius: 4))
    }
}

private struct ExpenseLine: View {
    let record: CarlosCore.Record<Expense>
    let state: TripState
    let open: () -> Void

    var body: some View {
        let expense = record.value
        let amount = expense.currency == state.trip.value.baseCurrency
            ? Money.formatNumber(expense.amountMinor, currency: expense.currency)
            : Money.format(expense.amountMinor, currency: expense.currency)
        Button(action: open) {
            VStack(spacing: 0) {
                HStack(spacing: 8) {
                    Text("\(CalendarDay.short(expense.day)) · \(expense.title)").appFont(.body, 14)
                        .multilineTextAlignment(.leading)
                    Spacer()
                    VStack(alignment: .trailing) {
                        Text("\(state.name(of: expense.payerId)) · \(amount)").appFont(.bold, 14)
                        if Ledger.baseAmount(expense, baseCurrency: state.trip.value.baseCurrency) == nil {
                            Text("sin cambio válido").appFont(.bold, 13).foregroundStyle(Theme.berry)
                        }
                    }
                }
                .frame(minHeight: 44)
                Theme.dotted.frame(height: 1)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressable)
    }
}

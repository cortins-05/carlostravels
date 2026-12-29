package com.cortins.carlostravels.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Invented tickets, laid out like real ones. */
class TicketTextTest {
    private fun parse(text: String, base: String = "EUR") = OcrReceiptParser.parse(text.trimIndent(), base)

    private fun check(
        result: ReceiptProposal,
        merchant: String?,
        amount: Long?,
        currency: String?,
        date: String?,
        category: String?,
    ) {
        assertEquals(
            listOf(merchant, amount, currency, date, category),
            listOf(result.merchant, result.amountMinor, result.currency, result.date, result.category),
        )
    }

    /** The layout of the slip the owner could not read, with invented numbers. */
    private val slip = """
        富友支付
        Fuiou Pay
        POS签购单
        持卡人存根
        商户名称:上海日泊酒店管理有限公
        司
        商户编号:100000000000001
        终端编号:00000001
        发卡行:00000000
        卡号:4000 00** **** 1111
        交易类型:消费
        批次号:000012
        凭证号:000345
        参考号:000000123456
        授权码:123456
        日期/时间:2026/12/29 09:53:43
        金额:RMB 380.00
        国际卡组织:MCC
        AID:A0000000041010
        TC:9F3A27C1B04D55E8
        TVR:0000008000 TSI:E800
        DEBIT MASTERCARD
    """.trimIndent()

    @Test
    fun `a Chinese card slip`() {
        check(parse(slip), "上海日泊酒店管理有限公司", 38000, "CNY", "2026-12-29", Category.LODGING)
        assertTrue(parse(slip).totalByWord)
    }

    @Test
    fun `the same slip with the amount in the line below`() = check(
        parse(slip.replace("金额:RMB 380.00", "金额:\nRMB 380.00")),
        "上海日泊酒店管理有限公司", 38000, "CNY", "2026-12-29", Category.LODGING,
    )

    @Test
    fun `a Chinese restaurant with items and a total`() = check(
        parse(
            """
            老张面馆
            发票
            日期:2026年12月28日
            牛肉面 2 56.00
            凉菜 1 18.00
            小计 74.00
            优惠 4.00
            合计 ¥70.00
            支付宝 70.00
            """,
        ),
        "老张面馆", 7000, "CNY", "2026-12-28", Category.FOOD,
    )

    @Test
    fun `a taxi in yuan`() = check(
        parse("出租车发票\n车号 A12345\n日期 2026-12-27\n单价 2.50元\n里程 8.2\n金额 35元"),
        null, 3500, "CNY", "2026-12-27", Category.TRANSPORT,
    )

    @Test
    fun `an amount with the yuan sign after it and no total word`() = check(
        parse("星光超市\n2026/12/26 18:02\n订单号 88421190023\n28元"),
        "星光超市", 2800, "CNY", "2026-12-26", Category.SHOPPING,
    )

    @Test
    fun `full width figures and punctuation`() = check(
        parse("静安宾馆\n合计：￥１，２８０．００\n２０２６／１２／２５"),
        "静安宾馆", 128000, "CNY", "2026-12-25", Category.LODGING,
    )

    @Test
    fun `yen in Japan has no decimals`() = check(
        parse("喫茶さくら\n2026年11月3日\nコーヒー ¥450\n合計 ¥1,100\n税込"),
        "喫茶さくら", 1100, "JPY", "2026-11-03", null,
    )

    @Test
    fun `a yen sign with nothing to tell which is not decided`() {
        val result = parse("CORNER SHOP\nTOTAL ¥120.00")
        assertNull(result.currency)
        assertEquals(12000L, result.amountMinor)
    }

    @Test
    fun `a Spanish ticket`() = check(
        parse("MERCADONA S.A.\n24/12/2026 11:20\nOP: 123456\nTOTAL (€) 23,45\nTARJETA **** 1111 23,45"),
        "MERCADONA S.A.", 2345, "EUR", "2026-12-24", Category.SHOPPING,
    )

    @Test
    fun `English with tax and tip`() = check(
        parse(
            """
            THE BLUE DOOR BISTRO
            12/20/2026
            Subtotal $40.00
            Tax $3.20
            Total $43.20
            Tip $6.00
            Grand Total USD 49.20
            """,
        ),
        // The date is month first: left for the person.
        "THE BLUE DOOR BISTRO", 4920, "USD", null, Category.FOOD,
    )

    @Test
    fun `a French ticket`() = check(
        parse("BRASSERIE DU PORT\nLe 19/12/2026\nSOUS-TOTAL 30,00\nTVA 10% 2,73\nTOTAL TTC 30,00 €"),
        "BRASSERIE DU PORT", 3000, "EUR", "2026-12-19", Category.FOOD,
    )

    @Test
    fun `a Swiss ticket`() = check(
        parse("Café Alpina\n18.12.2026\n2x Schoggi CHF 11.00\nMwSt 2.6% 0.28\nTotal CHF 11.00"),
        "Café Alpina", 1100, "CHF", "2026-12-18", Category.FOOD,
    )

    @Test
    fun `no total word and two amounts with a sign stay empty`() = check(
        parse("Tienda Sol\n17/12/2026\nPostal 1,50 €\nImán 4,00 €"),
        "Tienda Sol", null, "EUR", "2026-12-17", Category.SHOPPING,
    )

    @Test
    fun `codes, cards and references are never amounts`() {
        val result = parse(
            """
            UnionPay
            卡号:4000 00** **** 1111
            参考号:000000123456
            授权码:123456
            终端编号:00000001
            TC:9F3A27C1B04D55E8
            A0000000041010
            RMB
            """,
        )
        assertNull(result.amountMinor)
        assertNull(result.merchant)
    }

    @Test
    fun `more currencies than the usual ones`() {
        assertEquals("HKD", parse("TOTAL HK$ 88.00").currency)
        assertEquals("KRW", parse("TOTAL ₩ 12,000").currency)
        assertEquals("THB", parse("TOTAL 350.00 THB").currency)
        assertEquals("GBP", parse("TOTAL £9.99").currency)
    }

    @Test
    fun `tolerates what the model writes`() {
        fun read(answer: String) = ModelAnswerParser.parse(answer, "EUR")!!
        for (total in listOf("380", "\"RMB 380.00\"", "\"¥380\"", "\"380,00\"", "\"380.00元\"", "380.00")) {
            assertEquals(total, 38000L, read("""{"total": $total, "currency": "RMB"}""").amountMinor)
        }
        for (currency in listOf("RMB", "¥", "人民币", "Yuan", "cny")) {
            assertEquals(currency, "CNY", read("""{"total":"1","currency":"$currency"}""").currency)
        }
        assertEquals("2026-12-29", read("""{"date":"2026/12/29 09:53:43"}""").date)
        // Cut short: what is complete is kept, a number half written is not.
        val cut = read("""Aquí: ```json {"merchant": "Hotel 上海日泊", "date": "2026-12-29", "total": 38""")
        assertEquals("Hotel 上海日泊", cut.merchant)
        assertEquals("2026-12-29", cut.date)
        assertNull(cut.amountMinor)
        assertEquals(38000L, read("""{"total": "380.00", "merchant": "Hot""").amountMinor)
    }

    @Test
    fun `the text completes the model, and a printed total wins a disagreement`() {
        val text = parse(slip)
        val model = ReceiptProposal(merchant = "Hotel · 上海日泊", category = Category.LODGING)
        val filled = completed(model, text, "EUR")!!
        check(filled, "Hotel · 上海日泊", 38000, "CNY", "2026-12-29", Category.LODGING)
        assertTrue(!filled.doubtfulTotal)
        val wrong = completed(ReceiptProposal(amountMinor = 33000, currency = "CNY"), text, "EUR")!!
        assertEquals(38000L, wrong.amountMinor)
        assertTrue(wrong.doubtfulTotal)
        // The decimals follow the currency that wins.
        val yen = completed(ReceiptProposal(amountMinor = 1100, currency = "JPY"), ReceiptProposal(amountMinor = 110000), "EUR")!!
        assertEquals(1100L, yen.amountMinor)
    }

    @Test
    fun `thousands with an apostrophe are one figure`() {
        assertEquals(123450L, parse("Hotel Alpina\nTotal CHF 1'234.50").amountMinor)
        assertEquals(123450L, parse("Hotel Alpina\nTotal CHF 1’234.50").amountMinor)
        assertEquals(123450L, ModelAnswerParser.parse("""{"total":"1'234.50","currency":"CHF"}""", "EUR")!!.amountMinor)
    }

    @Test
    fun `a slip number next to the word sale is not an amount`() {
        assertNull(parse("SALE 000123\nUSD").amountMinor)
        assertNull(parse("SALE INVOICE 004512").amountMinor)
    }

    @Test
    fun `one Japanese letter in a Chinese shop does not make it yen`() {
        val result = parse("优の良品\n合计 ¥35.00")
        assertEquals("CNY", result.currency)
        assertEquals(3500L, result.amountMinor)
    }

    @Test
    fun `a currency the ticket contradicts is left to the person`() {
        val text = parse("Bar Sol\nTOTAL 23,45 €")
        val both = completed(ReceiptProposal(amountMinor = 2345, currency = "USD"), text, "EUR")!!
        assertNull(both.currency)
        assertEquals(2345L, both.amountMinor)
    }

    @Test
    fun `a doubtful total stays doubtful when it completes an empty reading`() {
        val text = ReceiptProposal(amountMinor = 100, currency = "EUR", totalByWord = true, doubtfulTotal = true)
        assertTrue(completed(ReceiptProposal(merchant = "Bar"), text, "EUR")!!.doubtfulTotal)
    }
}

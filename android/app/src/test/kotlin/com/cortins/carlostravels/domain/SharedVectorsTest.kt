package com.cortins.carlostravels.domain

import java.io.File
import kotlin.random.Random
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cases in docs/vectores, which the iOS app must pass as well. */
class SharedVectorsTest {
    private fun load(name: String): JsonObject =
        EventCodec.json.parseToJsonElement(File(System.getProperty("vectorsDir"), name).readText()).jsonObject

    private fun JsonElement.text(key: String): String? =
        jsonObject[key]?.takeIf { it != JsonNull }?.jsonPrimitive?.content

    private fun JsonElement.number(key: String): Long? =
        jsonObject[key]?.takeIf { it != JsonNull }?.jsonPrimitive?.long

    private fun JsonElement.list(key: String): JsonArray = jsonObject.getValue(key).jsonArray

    private fun JsonElement.obj(key: String): JsonObject = jsonObject.getValue(key).jsonObject

    private fun JsonElement.strings(key: String) = list(key).map { it.jsonPrimitive.content }

    private fun JsonElement.amounts(key: String) = obj(key).mapValues { it.value.jsonPrimitive.long }

    @Test
    fun hlc() {
        val vectors = load("hlc.json")
        vectors.list("format").forEach {
            val hlc = Hlc(it.number("millis")!!, it.number("counter")!!.toInt(), it.text("deviceId")!!)
            assertEquals(it.text("text"), hlc.encode())
            assertEquals(hlc, Hlc.parse(it.text("text")!!))
        }
        vectors.strings("invalid").forEach { assertEquals(it, null, Hlc.parse(it)) }
        val ascending = vectors.strings("ascending")
        assertEquals(ascending, ascending.shuffled(Random(1)).sorted())
        vectors.list("clock").forEach { case ->
            var now = 0L
            val clock = HlcClock(case.text("deviceId")!!) { now }
            case.list("steps").forEach { step ->
                val observed = step.text("observe")
                if (observed != null) {
                    clock.observe(observed)
                } else {
                    now = step.number("tick")!!
                    assertEquals(case.text("name"), step.text("expect"), clock.tick())
                }
            }
        }
    }

    @Test
    fun merge() {
        val vectors = load("merge.json")
        vectors.list("cases").forEach { case ->
            val events = case.list("events").map { EventCodec.json.decodeFromJsonElement(Event.serializer(), it) }
            val expected = case.list("expected").associate {
                (it.text("entity")!! to it.text("entityId")!!) to
                    Triple(it.text("hlc"), it.jsonObject.getValue("deleted").jsonPrimitive.boolean, it.jsonObject["data"])
            }
            val random = Random(5)
            repeat(20) {
                val order = (events + events.shuffled(random).take(2)).shuffled(random)
                val actual = Merge.applyAll(emptyMap(), order)
                assertEquals(case.text("name"), expected.keys, actual.keys)
                expected.forEach { (key, value) ->
                    val state = actual.getValue(key)
                    assertEquals(case.text("name"), value.first, state.hlc)
                    assertEquals(case.text("name"), value.second, state.deleted)
                    // What a deleted entity still holds does not matter.
                    if (!value.second) assertEquals(case.text("name"), value.third, state.data)
                }
            }
        }
        vectors.list("batches").forEach {
            val result = EventCodec.decodeBatch(it.text("json")!!)
            when (it.text("result")) {
                "ok" -> assertEquals(
                    it.text("name"), it.number("events")!!.toInt(), (result as BatchDecodeResult.Ok).batch.events.size,
                )
                "needsUpdate" -> assertTrue(it.text("name"), result is BatchDecodeResult.NeedsUpdate)
                else -> assertEquals(it.text("name"), BatchDecodeResult.Invalid, result)
            }
        }
    }

    @Test
    fun money() {
        val vectors = load("money.json")
        vectors.list("decimals").forEach {
            val currency = it.text("currency")!!
            assertEquals(currency, it.number("decimals")!!.toInt(), Money.decimals(currency))
        }
        vectors.list("parse").forEach {
            assertEquals("$it", it.number("minor"), Money.parse(it.text("text")!!, it.text("currency")!!))
        }
        vectors.list("rate").forEach { assertEquals("$it", it.text("value"), Money.parseRate(it.text("text")!!)) }
        vectors.list("convert").forEach {
            val actual = Money.toBase(
                it.number("amountMinor")!!, it.text("currency")!!, it.text("rateToBase")!!, it.text("baseCurrency")!!,
            )
            assertEquals("$it", it.number("expected"), actual)
        }
        vectors.list("split").forEach {
            assertEquals("$it", it.amounts("expected"), Ledger.split(it.number("totalMinor")!!, it.strings("participantIds")))
        }
    }

    @Test
    fun settlement() {
        load("settlement.json").list("cases").forEach { case ->
            val name = case.text("name")
            val expenses = case.list("expenses").map { EventCodec.json.decodeFromJsonElement(Expense.serializer(), it) }
            val totals = Ledger.totals(expenses, case.text("baseCurrency")!!, case.strings("memberIds"))
            val expected = case.obj("expected")
            fun Map<String, Long>.withoutZeros() = filterValues { it != 0L }
            assertEquals(name, expected.number("totalMinor"), totals.totalMinor)
            assertEquals(name, expected.amounts("paid").withoutZeros(), totals.paidByMember.withoutZeros())
            assertEquals(name, expected.amounts("balances").withoutZeros(), totals.balances.withoutZeros())
            assertEquals(
                name,
                expected.list("transfers").map {
                    Transfer(it.text("fromId")!!, it.text("toId")!!, it.number("amountMinor")!!)
                },
                totals.transfers,
            )
            assertEquals(name, expected.number("perPersonMinor"), totals.perPersonMinor)
        }
    }

    @Test
    fun `breakdown codec`() {
        load("desglose.json").list("codec").forEach { case ->
            val name = case.text("name")
            val expected = (case.jsonObject.getValue("items") as? JsonArray)?.map {
                EventCodec.json.decodeFromJsonElement(ReceiptItem.serializer(), it)
            }.orEmpty()
            val data = case.obj("data")
            // The expense or reading is read whatever happens to its lines.
            val actual = when (case.text("entity")) {
                EntityType.EXPENSE -> EventCodec.decodeData(Expense.serializer(), data)!!.items
                else -> EventCodec.decodeData(ReceiptReading.serializer(), data)!!.items
            }
            assertEquals(name, expected, actual.orEmpty())
        }
    }

    @Test
    fun breakdown() {
        load("desglose.json").list("cases").forEach { case ->
            val name = case.text("name")
            val base = case.text("baseCurrency")!!
            val expenses = case.list("expenses").map { EventCodec.json.decodeFromJsonElement(Expense.serializer(), it) }
            val totals = Ledger.totals(expenses, base, case.strings("memberIds"))
            val expected = case.obj("expected")
            fun Map<String, Long>.withoutZeros() = filterValues { it != 0L }

            val unitemized = expected.list("unitemized").map { if (it == JsonNull) null else it.jsonPrimitive.long }
            assertEquals(name, unitemized, expenses.map { Breakdown.unitemized(it) })
            expected.list("shares").zip(expenses).forEach { (want, expense) ->
                val amount = Ledger.baseAmount(expense, base)!!
                if (want == JsonNull) return@forEach
                assertEquals(
                    name, want.jsonObject.mapValues { it.value.jsonPrimitive.long },
                    Ledger.shares(expense, amount),
                )
            }
            assertEquals(name, expected.number("totalMinor"), totals.totalMinor)
            assertEquals(name, expected.amounts("paid").withoutZeros(), totals.paidByMember.withoutZeros())
            assertEquals(name, expected.amounts("consumed").withoutZeros(), totals.consumedByMember.withoutZeros())
            assertEquals(name, expected.amounts("balances").withoutZeros(), totals.balances.withoutZeros())
            assertEquals(name, expected.amounts("byCategory").withoutZeros(), totals.byCategory.withoutZeros())
            assertEquals(
                name,
                expected.list("transfers").map {
                    Transfer(it.text("fromId")!!, it.text("toId")!!, it.number("amountMinor")!!)
                },
                totals.transfers,
            )
            assertEquals(name, expected.number("perPersonMinor"), totals.perPersonMinor)
        }
    }

    @Test
    fun receipts() {
        fun <T> JsonElement.records(key: String, serializer: kotlinx.serialization.KSerializer<T>) = list(key).map {
            Record(
                it.text("id")!!, "t",
                EventCodec.json.decodeFromJsonElement(serializer, it.obj("data")),
                it.text("hlc").orEmpty(),
            )
        }
        load("receipts.json").list("cases").forEach { case ->
            val name = case.text("name")
            val receipts = case.records("receipts", Receipt.serializer())
            val readings = case.records("readings", ReceiptReading.serializer())
            val expenses = case.list("expenses").mapIndexed { index, it ->
                val data = it.jsonObject["data"] ?: it
                Record("e$index", "t", EventCodec.json.decodeFromJsonElement(Expense.serializer(), data))
            }
            val pending = Receipts.pending(receipts, readings, expenses)
            val expected = case.list("expected")
            assertEquals(name, expected.map { it.text("receiptId") }, pending.map { it.receipt.id })
            assertEquals(name, expected.map { it.text("state") }, pending.map { it.state.name.lowercase() })
            expected.zip(pending).forEach { (want, got) ->
                val reading = want.text("proposalReadingId")?.let { id -> readings.single { it.id == id }.value }
                assertEquals(name, reading, got.proposal)
            }
            val next = Receipts.nextToRead(pending, readings, case.text("deviceId")!!, emptySet())
            assertEquals(name, case.text("next"), next?.receipt?.id)
            assertEquals(
                name, case.strings("duplicatedMediaIds").toSet(), Receipts.duplicatedConfirmations(expenses),
            )
        }
    }

    @Test
    fun invitations() {
        val vectors = load("invitaciones.json")
        vectors.list("valid").forEach {
            val family = Group(it.text("familyId")!!, it.text("familyName")!!)
            assertEquals(it.text("name"), Invitation.Result.Ok(family), Invitation.parse(it.text("link")!!))
        }
        vectors.list("invalid").forEach {
            val error = Invitation.Error.valueOf(it.text("error")!!.uppercase())
            assertEquals(it.text("name"), Invitation.Result.Rejected(error), Invitation.parse(it.text("link")!!))
        }
        vectors.list("build").forEach {
            val family = Group(it.text("familyId")!!, it.text("familyName")!!)
            assertEquals(it.text("https"), Invitation.https(family))
            assertEquals(it.text("app"), Invitation.app(family))
        }
    }

    /** Version 2 and the mark of a Drive family. */
    @Test
    fun invitationsWithAServer() {
        val vectors = load("invitaciones-v2.json")
        fun kotlinx.serialization.json.JsonElement.server() = text("server")?.let { ServerInvitation(it, text("code")!!) }
        vectors.list("valid").forEach {
            val expected = Invitation.Result.Ok(
                Group(it.text("familyId")!!, it.text("familyName")!!), it.server(), it.text("drive") == "true",
            )
            assertEquals(it.text("name"), expected, Invitation.parse(it.text("link")!!))
        }
        vectors.list("invalid").forEach {
            val error = Invitation.Error.valueOf(it.text("error")!!.uppercase())
            assertEquals(it.text("name"), Invitation.Result.Rejected(error), Invitation.parse(it.text("link")!!))
        }
        vectors.list("build").forEach {
            val family = Group(it.text("familyId")!!, it.text("familyName")!!)
            val drive = it.text("drive") == "true"
            assertEquals(it.text("https"), Invitation.https(family, it.server(), drive))
            assertEquals(it.text("app"), Invitation.app(family, it.server(), drive))
        }
    }

    /** The iOS client that travels with a Drive family. */
    @Test
    fun invitationsWithAnIosClient() {
        val vectors = load("invitaciones-ios.json")
        vectors.list("valid").forEach {
            val expected = Invitation.Result.Ok(
                Group(it.text("familyId")!!, it.text("familyName")!!),
                drive = it.text("drive") == "true", iosClientId = it.text("iosClientId"),
            )
            assertEquals(it.text("name"), expected, Invitation.parse(it.text("link")!!))
        }
        vectors.list("invalid").forEach {
            val error = Invitation.Error.valueOf(it.text("error")!!.uppercase())
            assertEquals(it.text("name"), Invitation.Result.Rejected(error), Invitation.parse(it.text("link")!!))
        }
        vectors.list("build").forEach {
            val family = Group(it.text("familyId")!!, it.text("familyName")!!)
            val client = it.text("iosClientId")
            assertEquals(it.text("https"), Invitation.https(family, drive = true, iosClientId = client))
            assertEquals(it.text("app"), Invitation.app(family, drive = true, iosClientId = client))
        }
    }

    /** What the rules must read on a ticket; only the expected keys are compared. */
    @Test
    fun tickets() {
        load("tickets.json").list("cases").forEach { case ->
            val name = case.text("name")!!
            val text = case.jsonObject.getValue("text").jsonArray.joinToString("\n") { it.jsonPrimitive.content }
            val read = OcrReceiptParser.parse(text, case.text("base")!!)
            val actual = mapOf(
                "merchant" to read.merchant, "date" to read.date, "amountMinor" to read.amountMinor?.toString(),
                "currency" to read.currency, "category" to read.category,
                "totalByWord" to read.totalByWord.toString(),
            )
            for ((key, value) in case.jsonObject.getValue("expected").jsonObject) {
                assertEquals("$name: $key", value.jsonPrimitive.contentOrNull, actual.getValue(key))
            }
        }
    }

    /** The kind of group, always last in the link. */
    @Test
    fun invitationsWithAGroupKind() {
        val vectors = load("invitaciones-grupos.json")
        fun kotlinx.serialization.json.JsonElement.group() = Group(
            text("familyId")!!, text("familyName")!!,
            if (text("kind") == "friends") GroupKind.FRIENDS else GroupKind.FAMILY,
        )
        fun kotlinx.serialization.json.JsonElement.server() = text("server")?.let { ServerInvitation(it, text("code")!!) }
        vectors.list("valid").forEach {
            val expected = Invitation.Result.Ok(it.group(), it.server(), it.text("drive") == "true", it.text("iosClientId"))
            assertEquals(it.text("name"), expected, Invitation.parse(it.text("link")!!))
        }
        vectors.list("invalid").forEach {
            val error = Invitation.Error.valueOf(it.text("error")!!.uppercase())
            assertEquals(it.text("name"), Invitation.Result.Rejected(error), Invitation.parse(it.text("link")!!))
        }
        vectors.list("build").forEach {
            val drive = it.text("drive") == "true"
            val client = it.text("iosClientId")
            assertEquals(it.text("https"), Invitation.https(it.group(), it.server(), drive, client))
            assertEquals(it.text("app"), Invitation.app(it.group(), it.server(), drive, client))
        }
    }

    @Test
    fun `no invitation text can crash the parser`() {
        val random = Random(11)
        val alphabet = "v=1&f=n%#?:/.+-_ \t\u0000é\uD83D0123456789abcdefABCDEF"
        val prefixes = listOf("", "carlostravels://unirse?", "https://cortins-05.github.io/carlostravels/unirse/#")
        repeat(20_000) {
            val tail = String(CharArray(random.nextInt(0, 80)) { alphabet.random(random) })
            val result = Invitation.parse(prefixes.random(random) + tail)
            if (result is Invitation.Result.Ok) assertTrue(Invitation.isValidName(result.family.name))
        }
    }
}

package com.cortins.carlostravels.domain

import java.io.File
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** docs/vectores/categorias.json, which the iOS app must pass as well. */
class CategoryVectorsTest {
    private val vectors = EventCodec.json.parseToJsonElement(
        File(System.getProperty("vectorsDir"), "categorias.json").readText(),
    ).jsonObject

    private fun cases(name: String) = vectors.getValue(name).jsonArray.map { it.jsonObject }

    private fun JsonObject.obj(key: String) = getValue(key).jsonObject

    private fun JsonElement?.textOrNull() = this?.takeIf { it != JsonNull }?.jsonPrimitive?.content

    private fun JsonObject.text(key: String) = get(key).textOrNull()

    private fun categories(data: JsonObject): Map<String, Category> =
        data.entries.mapNotNull { (id, value) -> Category.decode(value.jsonObject)?.let { id to it } }.toMap()

    private fun JsonObject.set() = CategorySet(categories(obj("stored")))

    @Test
    fun builtIn() {
        val expected = cases("builtIn").map {
            it.text("id") to Category(it.text("name")!!, it.text("icon")!!, it.text("color")!!)
        }
        assertEquals(expected, Category.builtIn.toList())
        assertEquals(vectors.getValue("icons").jsonArray.map { it.textOrNull() }, Category.icons)
    }

    @Test
    fun codec() {
        for (case in cases("codec")) {
            val expected = (case["category"] as? JsonObject)?.let {
                Category(it.text("name")!!, it.text("icon")!!, it.text("color")!!, it.text("replacedBy"))
            }
            assertEquals(case.text("name"), expected, Category.decode(case.obj("data")))
        }
    }

    @Test
    fun resolve() {
        for (case in cases("resolve")) {
            val set = case.set()
            for ((id, expected) in case.obj("expect")) assertEquals(case.text("name"), expected.textOrNull(), set.resolve(id))
        }
    }

    @Test
    fun active() {
        for (case in cases("active")) {
            val set = case.set()
            assertEquals(case.text("name"), case.getValue("active").jsonArray.map { it.textOrNull() }, set.active)
            assertEquals(case.text("name"), case.getValue("canCreate").jsonPrimitive.boolean, set.canCreate)
        }
    }

    @Test
    fun clean() {
        for (case in cases("clean")) {
            assertEquals(case.text("raw"), case.text("name"), Category.clean(case.text("raw")!!))
        }
    }

    @Test
    fun duplicates() {
        for (case in cases("duplicates")) {
            assertEquals(
                case.text("name"),
                case.text("match"),
                case.set().match(case.text("candidate")!!, case.text("excluding")),
            )
        }
    }

    @Test
    fun suggestions() {
        fun hint(it: JsonObject) = CategoryHint(it.text("category"), it.text("suggestedCategory"))
        fun choice(it: JsonElement): CategoryChoice? = (it as? JsonObject)?.let { found ->
            found.text("id")?.let(CategoryChoice::Existing) ?: CategoryChoice.New(found.text("new")!!)
        }
        for (case in cases("suggestions")) {
            val expected = case.obj("expect")
            assertEquals(
                case.text("name"),
                listOf(choice(expected.getValue("main"))) + expected.getValue("lines").jsonArray.map(::choice),
                case.set().suggest(hint(case.obj("main")), case.getValue("lines").jsonArray.map { hint(it.jsonObject) }),
            )
        }
    }

    @Test
    fun newTrip() {
        for (case in cases("newTrip")) {
            val ids = case.obj("newIds").mapValues { it.value.textOrNull()!! }
            assertEquals(
                case.text("name"),
                categories(case.obj("expect")),
                case.set().forNewTrip { ids.getValue(it) },
            )
        }
    }

    @Test
    fun merge() {
        for (case in cases("merge")) {
            val events = case.getValue("events").jsonArray
                .map { EventCodec.json.decodeFromJsonElement(Event.serializer(), it) }
            val merged = Merge.applyAll(emptyMap(), events).values
            for ((tripId, expected) in case.obj("expect")) {
                val wanted = expected.jsonObject
                // Entities do not say their trip: it is found again through the events that won.
                val stored = events.filter { it.tripId == tripId }
                    .associateBy { it.entityId }.keys
                    .mapNotNull { id ->
                        val state = Merge.applyAll(emptyMap(), events.filter { it.tripId == tripId })[EntityType.CATEGORY to "$tripId/$id"]!!
                        Category.decode(state.data).takeUnless { state.deleted }?.let { id to it }
                    }.toMap()
                assertEquals(case.text("name"), categories(wanted.obj("stored")), stored)
                for ((id, resolved) in wanted.obj("resolved")) {
                    assertEquals(case.text("name"), resolved.textOrNull(), CategorySet(stored).resolve(id))
                }
            }
            // Two trips never share one entry.
            assertEquals(case.text("name"), events.map { it.tripId to it.entityId }.distinct().size, merged.size)
        }
    }

    @Test
    fun totals() {
        val amounts = MapSerializer(String.serializer(), Long.serializer())
        for (case in cases("totals")) {
            val expenses = case.getValue("expenses").jsonArray
                .map { EventCodec.json.decodeFromJsonElement(Expense.serializer(), it) }
            val totals = Ledger.totals(
                expenses,
                case.text("baseCurrency")!!,
                case.getValue("memberIds").jsonArray.map { it.textOrNull()!! },
                case.set(),
            )
            assertEquals(
                case.text("name"),
                EventCodec.json.decodeFromJsonElement(amounts, case.obj("byCategory")).filterValues { it != 0L },
                totals.byCategory.filterValues { it != 0L },
            )
        }
    }
}

package com.cortins.carlostravels.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.data.db.KeepingOpenHelperFactory
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.EventCodec
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A database as version 0.1.0 left it, built from its exported schema and its JSON. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpgradeTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private val stored = mapOf(
        EntityType.TRIP to
            """{"name":"Lisboa","startDate":"2026-10-09","endDate":"2026-10-12","baseCurrency":"EUR"}""",
        EntityType.MEMBER to """{"name":"Ana","color":"#0B5D53"}""",
        EntityType.EXPENSE to
            """{"authorId":"e","payerId":"e","title":"Cena","amountMinor":1000,"currency":"EUR",""" +
            """"rateToBase":"1","category":"food","day":"2026-10-09","participantIds":["e"]}""",
        EntityType.RECEIPT to """{"mediaId":"m","authorId":"e","createdAt":1,"day":"2026-10-09"}""",
        EntityType.RECEIPT_READING to
            """{"receiptId":"e","readerDeviceId":"d","readAt":2,"ok":true,"amountMinor":500}""",
    )

    private fun create() {
        val file = context.getDatabasePath("old.db").apply { parentFile!!.mkdirs() }
        val folder = File(System.getProperty("schemasDir")!!, "com.cortins.carlostravels.data.db.AppDatabase")
        val schema = EventCodec.json.parseToJsonElement(File(folder, "1.json").readText())
            .jsonObject.getValue("database").jsonObject
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            for (table in schema.getValue("entities").jsonArray.map { it.jsonObject }) {
                val name = table.getValue("tableName").jsonPrimitive.content
                fun sql(of: kotlinx.serialization.json.JsonElement) =
                    of.jsonPrimitive.content.replace("\${TABLE_NAME}", name)
                db.execSQL(sql(table.getValue("createSql")))
                table["indices"]?.jsonArray?.forEach { db.execSQL(sql(it.jsonObject.getValue("createSql"))) }
            }
            schema.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.version = schema.getValue("version").jsonPrimitive.int
            for ((entity, data) in stored) {
                db.execSQL(
                    "INSERT INTO entities VALUES (?, ?, 't', '001800000000000-0000-d', 0, ?)",
                    arrayOf(entity, if (entity == EntityType.TRIP) "t" else "e", data),
                )
            }
        }
    }

    @Test
    fun `what 0_1_0 stored opens unchanged`() = runBlocking {
        create()
        val damaged = mutableListOf<File>()
        val db = KeepingOpenHelperFactory.open(context, "old.db") { damaged += it }
        val state = TripRepository(db, "d").tripStateNow("t")!!
        assertEquals("Lisboa", state.trip.value.name)
        val expense = state.expenses.single().value
        assertEquals(1000L, expense.amountMinor)
        assertNull(expense.items)
        assertNull(state.readings.single().value.items)
        assertEquals(mapOf("e" to 1000L), state.totals.consumedByMember)
        // The six categories are there without anything having been stored.
        assertEquals(Category.all, state.categories.active)
        assertEquals(mapOf(Category.FOOD to 1000L), state.totals.byCategory)
        // Saving it again writes the same text, and nothing was rewritten by opening.
        assertEquals(stored[EntityType.EXPENSE], EventCodec.encodeData(expense).toString())
        for ((entity, data) in stored) {
            assertEquals(data, db.dao().entity(entity, if (entity == EntityType.TRIP) "t" else "e")!!.data)
        }
        assertEquals(emptyList<File>(), damaged)
        db.close()
    }
}

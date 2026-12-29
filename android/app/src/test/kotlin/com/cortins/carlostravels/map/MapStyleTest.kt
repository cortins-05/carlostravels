package com.cortins.carlostravels.map

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The style and glyphs in docs/mapa/assets as the app reads them. */
@RunWith(RobolectricTestRunner::class)
class MapStyleTest {
    private val assets = ApplicationProvider.getApplicationContext<Context>().assets

    private fun style(name: String): JsonObject =
        Json.parseToJsonElement(assets.open("mapa/$name.json").bufferedReader().use { it.readText() }).jsonObject

    /** The style without its colours, to compare the two themes. */
    private fun shape(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.filterKeys { it != "name" }.mapValues { shape(it.value) })
        is JsonArray -> JsonArray(element.map(::shape))
        is JsonPrimitive ->
            if (element.isString && element.content.startsWith("#")) JsonPrimitive("colour") else element
    }

    @Test
    fun nightIsTheSameMapInOtherColours() {
        val light = style("claro")
        val night = style("noche")
        assertEquals(shape(light), shape(night))
        assertTrue(light != night)
    }

    @Test
    fun everyFontOfTheStyleHasEveryGlyphBlock() {
        val style = style("claro")
        assertEquals("asset://mapa/glifos/{fontstack}/{range}.pbf", style.getValue("glyphs").jsonPrimitive.content)
        val stacks = style.getValue("layers").jsonArray.mapNotNull { layer ->
            layer.jsonObject["layout"]?.jsonObject?.get("text-font")?.jsonArray?.single()?.jsonPrimitive?.content
        }.toSet()
        assertEquals(3, stacks.size)
        for (stack in stacks) {
            // A missing block would leave a whole tile without names.
            val present = assets.list("mapa/glifos/$stack")!!.toSet()
            val wanted = (0 until 256).map { "${it * 256}-${it * 256 + 255}.pbf" }.toSet()
            assertEquals(stack, wanted, present)
        }
    }
}

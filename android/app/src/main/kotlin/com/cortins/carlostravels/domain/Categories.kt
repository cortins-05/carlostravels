package com.cortins.carlostravels.domain

import java.text.Normalizer
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A category of one trip. The six of always exist without being stored; to change one, an entity
 * with its id is stored. See docs/categorias.md.
 */
@Serializable
data class Category(
    val name: String,
    val icon: String,
    val color: String,
    /** The category that takes its place: with this, it is deleted. */
    val replacedBy: String? = null,
) {
    companion object {
        const val FOOD = "food"
        const val TRANSPORT = "transport"
        const val LODGING = "lodging"
        const val ACTIVITIES = "activities"
        const val SHOPPING = "shopping"
        const val OTHER = "other"

        const val MAX_ACTIVE = 40
        const val MAX_NAME_POINTS = 24
        const val MAX_PROPOSALS = 3

        val builtIn: Map<String, Category> = linkedMapOf(
            FOOD to Category("Comida", "food", "#A34E0E"),
            TRANSPORT to Category("Transporte", "transport", "#2E6FA7"),
            LODGING to Category("Alojamiento", "lodging", "#8A4FBF"),
            ACTIVITIES to Category("Actividades", "activities", "#3D6B2C"),
            SHOPPING to Category("Compras", "shopping", "#B01E52"),
            OTHER to Category("Otros", "label", "#22262B"),
        )

        /** The ids of the six, in their order. */
        val all: List<String> = builtIn.keys.toList()

        /** The common list; an unknown icon is drawn as `label`. */
        val icons = listOf(
            "food", "coffee", "drink", "groceries", "transport", "car", "fuel", "plane", "boat", "lodging",
            "activities", "museum", "beach", "sport", "shopping", "gift", "health", "phone", "pet", "child",
            "money", "label",
        )

        /** Null when the data is not a category: it is then as if it did not exist. */
        fun decode(data: JsonObject): Category? {
            fun text(key: String) = (data[key] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content
            val name = text("name")?.takeIf(::isValidName) ?: return null
            val icon = text("icon") ?: return null
            val color = text("color") ?: return null
            val replacedBy = data["replacedBy"]?.takeIf { it != JsonNull }
            if (replacedBy != null && text("replacedBy") == null) return null
            return Category(name, icon, color, text("replacedBy"))
        }

        fun isValidName(name: String): Boolean {
            val points = name.codePoints().toArray()
            return points.size in 1..MAX_NAME_POINTS && points.any { !isSpace(it) } &&
                points.none { isLineBreaking(it) || isDirectional(it) || it in 0xD800..0xDFFF }
        }

        /** What a person or a model wrote, made into a name; null when nothing is left. */
        fun clean(raw: String): String? {
            val points = raw.codePoints().toArray()
                .filterNot { isDirectional(it) || it in 0xD800..0xDFFF }
                .map { if (isLineBreaking(it)) ' '.code else it }
                .dropWhile(::isSpace).dropLastWhile(::isSpace)
                .take(MAX_NAME_POINTS).dropLastWhile(::isSpace)
            if (points.isEmpty()) return null
            return String(points.toIntArray(), 0, points.size)
        }

        /** Two names with the same key are the same name: no case, no accents (so ñ is n). */
        fun key(name: String): String =
            Normalizer.normalize(name.lowercase(Locale.ROOT), Normalizer.Form.NFD)
                .filterNot { it in '\u0300'..'\u036F' }
                .trim { isSpace(it.code) }

        private fun isSpace(point: Int) = Character.getType(point) == Character.SPACE_SEPARATOR.toInt()
        private fun isLineBreaking(point: Int) = Character.isISOControl(point) || point == 0x2028 || point == 0x2029
        private fun isDirectional(point: Int) =
            point == 0x061C || point == 0x200E || point == 0x200F || point in 0x202A..0x202E || point in 0x2066..0x2069
    }
}

/** What a reading says about one category: an id, or a name none of the trip's has. */
data class CategoryHint(val category: String? = null, val suggestedCategory: String? = null)

sealed interface CategoryChoice {
    data class Existing(val id: String) : CategoryChoice
    data class New(val name: String) : CategoryChoice
}

/** The categories of one trip: the [stored] ones over the six of always. */
class CategorySet(val stored: Map<String, Category> = emptyMap()) {
    private val entities: Map<String, Category> = LinkedHashMap<String, Category>().apply {
        putAll(Category.builtIn)
        putAll(stored)
        // "other" is where everything else ends up: it cannot be deleted.
        put(Category.OTHER, getValue(Category.OTHER).copy(replacedBy = null))
    }

    /** The ones that can be chosen: the six in their order, then the rest by id. */
    val active: List<String> =
        (Category.all + (entities.keys - Category.all.toSet()).sorted()).filter { entities[it]?.replacedBy == null }

    val canCreate: Boolean get() = active.size < Category.MAX_ACTIVE

    /** The id as stored, deleted or not; null when unknown. */
    fun entity(id: String): Category? = entities[id]

    /** The active category that [id] stands for today. */
    fun resolve(id: String): String {
        var current = id
        val seen = HashSet<String>()
        while (true) {
            val next = (entities[current] ?: return Category.OTHER).replacedBy ?: return current
            if (!seen.add(current) || seen.size > Category.MAX_ACTIVE) return Category.OTHER
            current = next
        }
    }

    /** How [id] is shown. */
    operator fun get(id: String): Category = entities.getValue(resolve(id))

    /** The active category with the same name, if any; [excluding] is the one being renamed. */
    fun match(name: String, excluding: String? = null): String? {
        val wanted = Category.key(Category.clean(name) ?: return null)
        return active.firstOrNull { it != excluding && Category.key(entities.getValue(it).name) == wanted }
    }

    /** What the next trip starts with: the active ones, with new ids for those of this trip. */
    fun forNewTrip(newId: (String) -> String): Map<String, Category> {
        val ids = active.associateWith { if (it in Category.builtIn) it else newId(it) }
        val result = LinkedHashMap<String, Category>()
        for ((id, category) in stored) {
            if (id in active) {
                result[ids.getValue(id)] = category
            } else if (id in Category.builtIn) {
                result[id] = category.copy(replacedBy = ids.getValue(resolve(id)))
            }
        }
        return result
    }

    /**
     * The choices for a ticket, the expense first and then its lines. A suggested name wins over
     * the category; no more than three new ones, nor more than there is room for.
     */
    fun suggest(main: CategoryHint, lines: List<CategoryHint>): List<CategoryChoice?> {
        val new = LinkedHashMap<String, String>()
        val room = minOf(Category.MAX_PROPOSALS, Category.MAX_ACTIVE - active.size)
        return (listOf(main) + lines).map { hint ->
            val name = hint.suggestedCategory?.let(Category::clean)?.takeUnless { it.equals("null", ignoreCase = true) }
            if (name == null) {
                return@map hint.category?.takeIf { entity(it) != null }?.let { CategoryChoice.Existing(resolve(it)) }
            }
            match(name)?.let { return@map CategoryChoice.Existing(it) }
            val key = Category.key(name)
            if (key !in new && new.size < room) new[key] = name
            new[key]?.let(CategoryChoice::New)
        }
    }
}

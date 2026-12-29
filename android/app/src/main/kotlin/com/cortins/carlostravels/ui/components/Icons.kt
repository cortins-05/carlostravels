package com.cortins.carlostravels.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** The line icons of the design. */
object AppIcons {
    val Diary by lazy { line("M4 5a2 2 0 0 1 2-2h13v16H6a2 2 0 0 0-2 2zm0 16V5") }
    val Map by lazy { line("M9 4L3 6v14l6-2 6 2 6-2V4l-6 2-6-2zm0 0v14m6-12v14") }
    val Euro by lazy { line("M17 6a7 7 0 1 0 0 12M4 10h9M4 14h9") }
    val Star by lazy { line("M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1-5.4-2.9-5.4 2.9 1-6.1L3.2 9.5l6.1-.9z") }
    val Plus by lazy { line("M12 5v14M5 12h14", 3f) }
    val Pin by lazy { line("M12 21s-7-6.2-7-11.5a7 7 0 0 1 14 0C19 14.8 12 21 12 21zm0-9a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5z") }
    val Camera by lazy { line("M4 8h3l2-3h6l2 3h3v11H4zM12 16.5a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7z") }
    val Share by lazy { line("M12 15V3m0 0L8 7m4-4l4 4M6 11H5v10h14V11h-1") }
    val Back by lazy { line("M15 5l-7 7 7 7") }
    val Pencil by lazy { line("M4 20h4L19 9l-4-4L4 16zM13.5 6.5l4 4") }
    val Close by lazy { line("M6 6l12 12M18 6L6 18") }
    val Trash by lazy { line("M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13") }
    val Note by lazy { line("M5 4h14v12l-4 4H5zM15 20v-4h4M8 9h8M8 13h5") }
    val Image by lazy { line("M4 5h16v14H4zM4 17l5-5 4 4 3-3 4 4M15.5 10a1.5 1.5 0 1 0 0-3 1.5 1.5 0 0 0 0 3z") }
    val Person by lazy { line("M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21c0-4 4-6 8-6s8 2 8 6") }

    private val categoryPaths by lazy {
        mapOf(
            "food" to "M7 3v7a2 2 0 0 0 4 0V3M9 12v9M17 3c-2 0-3 3-3 6s1 4 3 4v8",
            "coffee" to "M5 9h11v5a5 5 0 0 1-5 5h-1a5 5 0 0 1-5-5zM16 10h2a2.5 2.5 0 0 1 0 5h-2M8 3v3M12 3v3",
            "drink" to "M6 4h12l-1.5 16h-9zM6.5 9h11",
            "groceries" to "M4 9h16l-2 11H6zM8 9l4-6 4 6",
            "transport" to "M5 17V6a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v11zM5 11h14M8 20v-3M16 20v-3",
            "car" to "M4 16v-4l2-5h12l2 5v4zM4 12h16M7 19v-3M17 19v-3",
            "fuel" to "M5 21V4h9v17M4 21h11M5 10h9M14 8h3l2 2v8a1.5 1.5 0 0 1-3 0v-4h-2",
            "plane" to "M21 14l-8-3V5a1.5 1.5 0 0 0-3 0v6l-8 3v2l8-2v4l-2 2v1l3.5-1 3.5 1v-1l-2-2v-4l8 2z",
            "boat" to "M4 15h16l-2 5H6zM12 15V3l6 9h-6",
            "lodging" to "M3 6v14M3 16h18v4M3 12h13a5 5 0 0 1 5 4M7 9.5h.5",
            "activities" to "M3 7h18v3a2 2 0 0 0 0 4v3H3v-3a2 2 0 0 0 0-4zM14 7v10",
            "museum" to "M3 9l9-6 9 6zM5 10v8M10 10v8M14 10v8M19 10v8M3 21h18",
            "beach" to "M3 12a9 9 0 0 1 18 0zM12 12v7a2 2 0 0 0 4 0",
            "sport" to "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM3 12h18M12 3c4 4 4 14 0 18M12 3c-4 4-4 14 0 18",
            "shopping" to "M5 8h14l-1 13H6zM9 8V6a3 3 0 0 1 6 0v2",
            "gift" to "M4 10h16v11H4zM3 7h18v3H3zM12 7v14M12 7C9 7 7 3 9.5 3S12 7 12 7s0-4 2.5-4S15 7 12 7",
            "health" to "M9 3h6v6h6v6h-6v6H9v-6H3V9h6z",
            "phone" to "M7 3h10v18H7zM11 18h2",
            "pet" to "M12 13c-3 0-5 3-5 5s2 2 5 1c3 1 5 1 5-1s-2-5-5-5zM5 11h.5M9 6h.5M14.5 6h.5M18.5 11h.5",
            "child" to "M12 9a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM8 21l1-7-3-2M16 21l-1-7 3-2M9 14h6",
            "money" to "M3 6h18v12H3zM12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6z",
            "label" to "M3 12V3h9l9 9-9 9zM8 8h.5",
        )
    }
    private val categories = HashMap<String, ImageVector>()

    /** The drawing of a category's icon; one from a newer app is drawn as `label`. */
    fun category(code: String): ImageVector {
        val known = if (code in categoryPaths) code else "label"
        return categories.getOrPut(known) { line(categoryPaths.getValue(known)) }
    }

    private fun line(path: String, width: Float = 2f): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = PathParser().parsePathString(path).toNodes(),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()
}

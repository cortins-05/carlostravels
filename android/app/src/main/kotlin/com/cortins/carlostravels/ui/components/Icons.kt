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

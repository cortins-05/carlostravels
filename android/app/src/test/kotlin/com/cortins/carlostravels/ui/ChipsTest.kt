package com.cortins.carlostravels.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.ui.components.Chips
import com.cortins.carlostravels.ui.components.ColorPicker
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import com.cortins.carlostravels.ui.theme.Palette
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Chips that wrap onto a second row must not touch those above. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class ChipsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun apart(bounds: List<DpRect>, gap: Int) {
        assertTrue("they must wrap", bounds.map { it.top }.distinct().size > 1)
        for (first in bounds) {
            for (second in bounds.filter { it.top > first.top }) {
                assertTrue("$first touches $second", second.top - first.bottom >= gap.dp)
            }
        }
    }

    private fun bounds() = compose.onAllNodes(isSelectable()).let { nodes ->
        List(nodes.fetchSemanticsNodes().size) { nodes[it].getUnclippedBoundsInRoot() }
    }

    @Test
    fun `wrapped chips do not touch`() {
        compose.setContent { CarlosTravelsTheme {
            Box(Modifier.width(220.dp)) {
                Chips("Moneda", listOf("EUR", "USD", "GBP", "CHF", "JPY", "MAD"), { it == "EUR" }, { it }, {})
            }
        } }
        val chips = bounds()
        chips.forEach { assertTrue(it.bottom - it.top >= 48.dp) }
        apart(chips, 8)
    }

    @Test
    fun `wrapped colours do not touch`() {
        compose.setContent { CarlosTravelsTheme { Box(Modifier.width(220.dp)) { ColorPicker(Palette.members[0]) {} } } }
        apart(bounds(), 4)
    }
}

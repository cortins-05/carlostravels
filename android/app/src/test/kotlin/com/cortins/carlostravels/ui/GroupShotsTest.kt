package com.cortins.carlostravels.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.cortins.carlostravels.data.Profile
import com.cortins.carlostravels.data.connection.ConnectionState
import com.cortins.carlostravels.data.connection.GroupStatus
import com.cortins.carlostravels.data.connection.Kind
import com.cortins.carlostravels.domain.Group
import com.cortins.carlostravels.domain.GroupKind
import com.cortins.carlostravels.domain.Record
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.ui.groups.GroupActions
import com.cortins.carlostravels.ui.groups.GroupScreen
import com.cortins.carlostravels.ui.groups.GroupsActions
import com.cortins.carlostravels.ui.groups.GroupsScreen
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import com.cortins.carlostravels.ui.trips.MemberDraft
import com.cortins.carlostravels.ui.trips.TripDraft
import com.cortins.carlostravels.ui.trips.TripFormScreen
import com.cortins.carlostravels.ui.trips.TripListScreen
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The screens about groups, on light and dark paper. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h1100dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private var dark by mutableStateOf(false)
    private val family = Group("f", "Los Muñoz")
    private val friends = Group("a", "La pandilla", GroupKind.FRIENDS)
    private val overview = listOf(
        GroupStatus(family, ConnectionState(Kind.DRIVE, account = "munoz@example.org", lastSync = 1)),
        GroupStatus(friends, ConnectionState()),
    )

    private fun both(name: String, content: @Composable () -> Unit) {
        compose.setContent { CarlosTravelsTheme(dark) { content() } }
        for (mode in listOf(false, true)) {
            dark = mode
            compose.waitForIdle()
            val suffix = if (mode) "oscuro" else "claro"
            compose.onRoot().captureRoboImage("${System.getProperty("shotsDir")}/grupos-$name-$suffix.png")
        }
    }

    @Test
    fun `the list of groups`() = both("lista") {
        GroupsScreen(overview, null, GroupsActions(), profile = Profile("Ana", "#0B5D53"), version = "0.3.0")
    }

    @Test
    fun `a group page`() = both("pagina") { GroupScreen(overview[0], GroupActions()) }

    @Test
    @Config(qualifiers = "es-rES-w390dp-h844dp-xhdpi")
    fun `first use`() = both("primer-uso") {
        GroupsScreen(emptyList(), null, GroupsActions(), profile = Profile("Ana", "#0B5D53"), firstRun = true, version = "0.3.0")
    }

    @Test
    @Config(qualifiers = "es-rES-w390dp-h844dp-xhdpi")
    fun `a new trip asks for its group`() = both("viaje-nuevo") {
        TripFormScreen(
            TripDraft("", "2026-10-09", "2026-10-12", "EUR", listOf(MemberDraft(null, "Ana", "#0B5D53", isMe = true))),
            editing = false, currencyLocked = false, onSave = {}, onDelete = null, onClose = {},
            groups = listOf(family, friends), groupId = "a",
        )
    }

    @Test
    @Config(qualifiers = "es-rES-w390dp-h844dp-xhdpi")
    fun `trips of two groups`() = both("viajes") {
        fun trip(id: String, name: String) = Record(id, id, Trip(name, "2026-10-09", "2026-10-12", "EUR"))
        TripListScreen(
            listOf(trip("1", "Lisboa"), trip("2", "Oporto"), trip("3", "Sierra")), {}, {}, {},
            groups = listOf(family, friends), tripGroups = mapOf("1" to "f", "2" to "a"),
        )
    }
}

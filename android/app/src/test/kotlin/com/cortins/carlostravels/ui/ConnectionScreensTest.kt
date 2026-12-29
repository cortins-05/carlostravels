package com.cortins.carlostravels.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.CarlosTravelsApp
import com.cortins.carlostravels.data.connection.ConnectionState
import com.cortins.carlostravels.data.connection.Kind
import com.cortins.carlostravels.data.connection.WizardProgress
import com.cortins.carlostravels.data.sync.Problem
import com.cortins.carlostravels.data.sync.ServerDevice
import com.cortins.carlostravels.domain.Family
import com.cortins.carlostravels.domain.Invitation
import com.cortins.carlostravels.domain.ServerInvitation
import com.cortins.carlostravels.ui.connection.AppIdentity
import com.cortins.carlostravels.ui.connection.Busy
import com.cortins.carlostravels.ui.connection.ConnectionEntry
import com.cortins.carlostravels.ui.connection.ConnectionRoute
import com.cortins.carlostravels.ui.connection.ConnectionScreen
import com.cortins.carlostravels.ui.connection.DRIVE_SIGN_IN_STEP
import com.cortins.carlostravels.ui.connection.FamilySharing
import com.cortins.carlostravels.ui.connection.OriginalsSetting
import com.cortins.carlostravels.ui.connection.Page
import com.cortins.carlostravels.ui.family.FamilyActions
import com.cortins.carlostravels.ui.family.FamilyScreen
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConnectionScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val family = Family("3f2b8c1a-9d4e-4a6b-8c2f-1e5d7a9b0c3d", "Los Muñoz")
    private val identity = AppIdentity(
        "com.cortins.carlostravels", "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD",
    )
    private val offline = ConnectionState(
        kind = Kind.SERVER, server = "https://viajes.midominio.es", online = false, pending = 4,
        problem = Problem.NO_INTERNET, lastSync = System.currentTimeMillis() - 3 * 86_400_000L,
        used = 734_000_000, quota = 20L * 1024 * 1024 * 1024,
    )

    private var dark by mutableStateOf(false)

    private fun show(content: @Composable () -> Unit) = compose.setContent { CarlosTravelsTheme(dark) { content() } }

    /** By day and by night. */
    private fun shoot(name: String) {
        for (night in listOf(false, true)) {
            dark = night
            compose.waitForIdle()
            val suffix = if (night) "-oscuro" else ""
            compose.onRoot().captureRoboImage("${System.getProperty("shotsDir")}/$name$suffix.png")
        }
        dark = false
    }

    private fun screen(
        name: String,
        page: Page,
        state: ConnectionState = ConnectionState(),
        busy: Busy = Busy(),
    ) {
        show { ConnectionScreen(state, page, busy, family, null, identity, com.cortins.carlostravels.ui.connection.ConnectionActions()) }
        shoot(name)
    }

    private fun wizard(kind: Kind, step: Int, address: String = "") = Page.Wizard(WizardProgress(kind, step, address))

    @Test
    fun choosing() {
        screen("conexion-elegir", Page.Home)
        compose.onNodeWithText("Solo en este móvil").assertExists()
    }

    @Test
    fun `the state without network is quiet and truthful`() {
        screen("conexion-estado-sin-red", Page.Home, offline)
        compose.onNodeWithText("Sin conexión · 4 cosas por subir").assertExists()
        compose.onAllNodesWithText("Todo subido", substring = true).assertCountEquals(0)
    }

    @Test
    fun `the state up to date with devices`() {
        val state = offline.copy(online = true, pending = 0, problem = null, lastSync = System.currentTimeMillis())
        screen(
            "conexion-estado", Page.Home, state,
            Busy(tested = true, devices = listOf(ServerDevice("a", "Móvil de Ana", current = true), ServerDevice("b", "Móvil de Luis"))),
        )
        compose.onNodeWithText("Todo subido").assertExists()
    }

    @Test
    fun `drive asks first whether the project exists`() = screen("drive-pregunta", wizard(Kind.DRIVE, 0))

    @Test
    fun `drive publishing step warns about seven days`() {
        screen("drive-publicar", wizard(Kind.DRIVE, 5))
        compose.onNodeWithText("caduca a los 7 días", substring = true).assertExists()
    }

    @Test
    fun `drive client step shows package and fingerprint to copy`() {
        screen("drive-cliente", wizard(Kind.DRIVE, 6))
        compose.onNodeWithText(identity.packageName).assertExists()
        compose.onNodeWithText(identity.sha1!!).assertExists()
    }

    @Test
    fun `drive sign in`() = screen("drive-entrar", wizard(Kind.DRIVE, DRIVE_SIGN_IN_STEP))

    @Test
    fun `server address`() =
        screen("servidor-direccion", wizard(Kind.SERVER, 1, "https://viajes.midominio.es"))

    @Test
    fun `server code with the reason it failed`() =
        screen("servidor-codigo", wizard(Kind.SERVER, 2, "https://viajes.midominio.es"), busy = Busy(problem = Problem.BAD_CODE))

    @Test
    fun `changing explains first and offers the missing originals`() {
        screen("conexion-cambiar", Page.Change(Kind.DRIVE), offline, Busy(missingOriginals = 3))
        compose.onNodeWithText("Descargar originales").assertExists()
    }

    @Test
    fun `the family screen with both entries`() {
        show {
            FamilyScreen(
                family, null, true, FamilyActions(),
                sharing = FamilySharing(
                    state = offline,
                    entry = { ConnectionEntry(offline, {}) },
                    phone = { OriginalsSetting(true, {}) },
                ),
            )
        }
        shoot("familia-conexion")
    }

    @Test
    fun `a server invitation names the host and waits for a yes`() {
        var joined: ServerInvitation? = null
        val server = ServerInvitation("https://otro-sitio.example.org:8443", "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567")
        show {
            FamilyScreen(
                null, Invitation.app(family, server), true, FamilyActions(),
                sharing = FamilySharing(joinServer = { _, s -> joined = s; null }),
            )
        }
        compose.onNodeWithText("otro-sitio.example.org:8443").assertExists()
        assertNull(joined)
        shoot("familia-unirse-servidor")
        compose.onNodeWithText("Sí, es el de mi familia").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(server, joined)
    }

    @Test
    fun `the wizard is found again where it was left`() {
        val container = ApplicationProvider.getApplicationContext<CarlosTravelsApp>().container
        show { ConnectionRoute(container, {}) }
        compose.onNodeWithText("Google Drive").performClick()
        compose.onNodeWithText("No, hay que prepararlo").performScrollTo().performClick()
        compose.onNodeWithText("Hecho, siguiente").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(WizardProgress(Kind.DRIVE, 2, "", false), container.connectionStore.wizard)
    }
}

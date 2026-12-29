package com.cortins.carlostravels.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import com.cortins.carlostravels.data.connection.ConnectionState
import com.cortins.carlostravels.data.connection.Kind
import com.cortins.carlostravels.data.sync.Amount
import com.cortins.carlostravels.data.sync.Load
import com.cortins.carlostravels.data.sync.Problem
import com.cortins.carlostravels.data.sync.SyncProgress
import com.cortins.carlostravels.ui.connection.SyncNotice
import com.cortins.carlostravels.ui.connection.SyncScreen
import com.cortins.carlostravels.data.connection.GroupStatus
import com.cortins.carlostravels.domain.Group
import com.cortins.carlostravels.ui.connection.noticeText
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the progress screen and the small notice say in each situation. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SyncScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var dark by mutableStateOf(false)
    private var state by mutableStateOf(shared())
    private var progress by mutableStateOf(SyncProgress())
    private var notice: String? = null

    private fun shared(
        pending: Int = 0,
        online: Boolean = true,
        metered: Boolean = false,
        problem: Problem? = null,
    ) = ConnectionState(
        Kind.SERVER, "https://viajes.example.org", lastSync = 1L, pending = pending, online = online,
        metered = metered, problem = problem,
    )

    private fun show() = compose.setContent {
        CarlosTravelsTheme(dark) {
            notice = noticeText(state, progress)
            SyncScreen(listOf(GroupStatus(Group("g", "Casa"), state, progress)), {}, {})
        }
    }

    private fun says(text: String, now: ConnectionState, moving: SyncProgress, small: String?) {
        state = now
        progress = moving
        compose.onNodeWithText(text).assertExists()
        assert(notice == small) { "notice: $notice" }
    }

    private fun shoot(name: String) {
        for (night in listOf(false, true)) {
            dark = night
            compose.waitForIdle()
            val suffix = if (night) "-oscuro" else ""
            compose.onRoot().captureRoboImage("${System.getProperty("shotsDir")}/$name$suffix.png")
        }
        dark = false
    }

    private val uploading = SyncProgress(
        running = true,
        up = mapOf(Load.CHANGES to Amount(3, 3), Load.PHOTOS to Amount(12, 48, 60_000_000, 240_000_000)),
        down = mapOf(Load.PHOTOS to Amount(1, 4)),
        upFraction = 0.25f, downFraction = 0.25f,
    )
    private val originals = SyncProgress(up = mapOf(Load.ORIGINALS to Amount(0, 20, 0, 90_000_000)))

    @Test
    fun `each situation has its answer`() {
        show()
        says("Ya puedes desconectar. Todo está subido.", shared(), SyncProgress(), null)
        shoot("sincronizacion-hecha")
        says(
            "No apagues el wifi todavía: faltan 39 fotos (180 MB).", shared(pending = 36), uploading,
            "Subiendo 15 de 51",
        )
        shoot("sincronizacion-subiendo")
        says("Esperando wifi para 20 originales.", shared(20, metered = true), originals, "Esperando wifi para 20 originales.")
        shoot("sincronizacion-wifi")
        says(
            "Puedes desconectar: lo que falta seguirá cuando vuelva la red. Quedan 20 originales.",
            shared(20, online = false), originals, "Sin conexión · 20 cosas por subir",
        )
        says(
            "Puedes desconectar: lo que falta seguirá cuando vuelva la red.", shared(4, problem = Problem.UNREACHABLE),
            SyncProgress(up = mapOf(Load.CHANGES to Amount(0, 4))), "4 cosas por subir",
        )
        shoot("sincronizacion-error")
        says("Mirando si hay novedades…", shared(), SyncProgress(running = true), null)
        // A known download still to come is not "all done".
        state = shared()
        progress = SyncProgress(down = mapOf(Load.PHOTOS to Amount(0, 2)))
        compose.onNodeWithText("Ya puedes desconectar. Todo está subido.").assertDoesNotExist()
        compose.runOnIdle { assert(notice == "Por bajar: 2 fotos") }
    }

    @Test
    fun `the small notice`() {
        compose.setContent { CarlosTravelsTheme(dark) { SyncNotice("Subiendo 12 de 48") {} } }
        compose.onNodeWithText("Subiendo 12 de 48").assertExists()
        shoot("sincronizacion-aviso")
    }
}
